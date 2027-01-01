# SPDX-License-Identifier: GPL-3.0-only
"""Zero-monkey-patch ASGI bridge mounting aiohttp.web handlers & RouteTableDefs onto FastAPI."""

from __future__ import annotations

import asyncio
import json
import logging
import re
from collections.abc import AsyncIterator, Callable, Iterable, MutableMapping
from typing import Any

import aiohttp
from aiohttp import WSMsgType, web
from fastapi import APIRouter, Request, WebSocket
from fastapi.responses import FileResponse, JSONResponse, Response, StreamingResponse
from multidict import CIMultiDict, CIMultiDictProxy, MultiDict, MultiDictProxy
from starlette.websockets import WebSocketDisconnect, WebSocketState
from yarl import URL

log = logging.getLogger("server.common.aiohttp_bridge")

_PATH_REGEX_RE = re.compile(r"\{([a-zA-Z_][a-zA-Z0-9_]*):([^}]+)\}")


def aiohttp_path_to_fastapi(path: str) -> str:
    """Convert aiohttp regex path params (e.g. ``/{tail:.*}``) into FastAPI/Starlette format."""

    def _repl(match: re.Match[str]) -> str:
        name, pattern = match.group(1), match.group(2)
        if ".*" in pattern or ".+" in pattern:
            return f"{{{name}:path}}"
        return f"{{{name}}}"

    return _PATH_REGEX_RE.sub(_repl, path)


class _DummyTransport:
    def __init__(self, is_closed_fn: Callable[[], bool]) -> None:
        self._is_closed_fn = is_closed_fn

    def is_closing(self) -> bool:
        return self._is_closed_fn()


class AiohttpRequestAdapter(MutableMapping[str, Any]):
    """Lightweight aiohttp.web.Request-compatible facade over a Starlette Request or WebSocket."""

    def __init__(
        self,
        conn: Request | WebSocket,
        *,
        app_state: dict[str, Any],
        match_info: dict[str, str] | None = None,
        is_ws: bool = False,
    ) -> None:
        self._conn = conn
        self._is_ws = is_ws
        self._starlette_ws: WebSocket | None = conn if is_ws else None  # type: ignore[assignment]
        self._state: dict[str, Any] = {}
        self.app = app_state
        self.match_info: dict[str, str] = dict(match_info or getattr(conn, "path_params", {}) or {})
        self._body_cache: bytes | None = None
        self._post_cache: MultiDictProxy[Any] | None = None
        self._headers_proxy = CIMultiDictProxy(CIMultiDict(conn.headers.items()))
        self._query_proxy = MultiDictProxy(MultiDict(conn.query_params.multi_items()))
        url_str = str(conn.url)
        self.url = URL(url_str)
        self.rel_url = self.url.relative()
        self.method = "GET" if is_ws else getattr(conn, "method", "GET")
        self.path = conn.url.path
        self.raw_path = conn.scope.get("raw_path", self.path.encode("utf-8")).decode("latin-1")
        self.query_string = conn.url.query
        self.cookies = conn.cookies
        self.scheme = conn.url.scheme or "http"
        self.host = conn.headers.get("host", conn.url.netloc or "localhost")
        client = getattr(conn, "client", None)
        self.remote = getattr(client, "host", None)
        cl = conn.headers.get("content-length", "").strip()
        te = conn.headers.get("transfer-encoding", "").strip().lower()
        if is_ws:
            self.can_read_body = False
        elif te and te != "identity":
            self.can_read_body = True
        elif cl:
            self.can_read_body = cl.isascii() and cl.isdigit() and int(cl) > 0
        else:
            self.can_read_body = self.method not in ("GET", "HEAD", "DELETE", "OPTIONS")
        self.content_type = conn.headers.get("content-type", "").split(";", 1)[0].strip().lower()
        self.transport = _DummyTransport(lambda: False)

    @property
    def version(self) -> aiohttp.HttpVersion:
        return aiohttp.HttpVersion11

    @property
    def secure(self) -> bool:
        return self.scheme in ("https", "wss")

    async def read(self) -> bytes:
        if self._is_ws:
            return b""
        if self._body_cache is None:
            self._body_cache = await self._conn.body()  # type: ignore[union-attr]
        return self._body_cache

    async def text(self) -> str:
        raw = await self.read()
        return raw.decode("utf-8", errors="replace")

    async def json(self, *, loads: Callable[[str], Any] = json.loads) -> Any:
        raw = await self.read()
        return loads(raw.decode("utf-8"))

    async def post(self) -> MultiDictProxy[Any]:
        if self._post_cache is None:
            form = await self._conn.form()  # type: ignore[union-attr]
            self._post_cache = MultiDictProxy(MultiDict(form.multi_items()))
        return self._post_cache

    @property
    def headers(self) -> CIMultiDictProxy[str]:
        return self._headers_proxy

    @property
    def query(self) -> MultiDictProxy[str]:
        return self._query_proxy

    def __getitem__(self, key: str) -> Any:
        return self._state[key]

    def __setitem__(self, key: str, value: Any) -> None:
        self._state[key] = value

    def __delitem__(self, key: str) -> None:
        del self._state[key]

    def __iter__(self) -> Any:
        return iter(self._state)

    def __len__(self) -> int:
        return len(self._state)


class AiohttpStreamAdapter:
    """Queue-backed StreamResponse adapter for SSE and chunked streaming over FastAPI."""

    def __init__(self, *, status: int = 200, reason: str | None = None, headers: Any = None) -> None:
        self.status = status
        self.reason = reason
        self.headers = CIMultiDict(headers or {})
        self.prepared = False
        self._queue: asyncio.Queue[bytes | None] = asyncio.Queue()
        self._ready = asyncio.Event()
        self._eof = False

    async def prepare(self, request: Any) -> AiohttpStreamAdapter:
        self.prepared = True
        if isinstance(request, AiohttpRequestAdapter):
            request._state["_active_stream"] = self
        self._ready.set()
        return self

    async def write(self, data: bytes) -> None:
        if not self._eof:
            await self._queue.put(bytes(data))

    async def write_eof(self, data: bytes = b"") -> None:
        if data:
            await self.write(data)
        if not self._eof:
            self._eof = True
            await self._queue.put(None)

    def enable_compression(self, *_args: Any, **_kwargs: Any) -> None:
        return

    async def iter_chunks(self) -> AsyncIterator[bytes]:
        while True:
            chunk = await self._queue.get()
            if chunk is None:
                break
            yield chunk


class _WsMessage:
    def __init__(self, msg_type: WSMsgType, data: Any = None) -> None:
        self.type = msg_type
        self.data = data

    def json(self, *, loads: Callable[[str], Any] = json.loads) -> Any:
        return loads(self.data)


class AiohttpWebSocketAdapter:
    """Minimal aiohttp.web.WebSocketResponse facade over Starlette WebSocket."""

    def __init__(self, ws: WebSocket) -> None:
        self._ws = ws
        self.closed = False
        self.prepared = False
        self._exc: BaseException | None = None

    async def prepare(self, _request: Any) -> AiohttpWebSocketAdapter:
        await self._ws.accept()
        self.prepared = True
        return self

    def exception(self) -> BaseException | None:
        return self._exc

    async def send_str(self, data: str) -> None:
        if not self.closed:
            await self._ws.send_text(data)

    async def send_bytes(self, data: bytes) -> None:
        if not self.closed:
            await self._ws.send_bytes(data)

    async def send_json(self, data: Any, *, dumps: Callable[[Any], str] = json.dumps) -> None:
        if not self.closed:
            await self._ws.send_text(dumps(data))

    async def ping(self, _message: bytes = b"") -> None:
        # Starlette/uvicorn handle protocol-level keepalive frames transparently.
        return

    async def close(self, *, code: int = 1000, message: bytes = b"") -> bool:
        if not self.closed:
            self.closed = True
            await self._ws.close(code=code, reason=message.decode("utf-8", errors="ignore"))
        return True

    def __aiter__(self) -> AiohttpWebSocketAdapter:
        return self

    async def __anext__(self) -> _WsMessage:
        if self.closed:
            raise StopAsyncIteration
        try:
            frame = await self._ws.receive()
        except WebSocketDisconnect:
            self.closed = True
            raise StopAsyncIteration from None
        except Exception as exc:  # noqa: BLE001
            self._exc = exc
            self.closed = True
            return _WsMessage(WSMsgType.ERROR, exc)
        ftype = frame.get("type")
        if ftype == "websocket.disconnect":
            self.closed = True
            raise StopAsyncIteration
        if "text" in frame and frame["text"] is not None:
            return _WsMessage(WSMsgType.TEXT, frame["text"])
        if "bytes" in frame and frame["bytes"] is not None:
            return _WsMessage(WSMsgType.BINARY, frame["bytes"])
        return _WsMessage(WSMsgType.CLOSE)


def create_ws_response(request: Any, **kwargs: Any) -> Any:
    """Return an ASGI WebSocket adapter when bridged, or native web.WebSocketResponse in aiohttp."""
    if isinstance(request, AiohttpRequestAdapter) and request._starlette_ws is not None:
        return AiohttpWebSocketAdapter(request._starlette_ws)
    return web.WebSocketResponse(**kwargs)


def create_stream_response(
    request: Any,
    *,
    status: int = 200,
    reason: str | None = None,
    headers: Any = None,
) -> Any:
    """Return a queue-backed stream adapter when bridged, or native web.StreamResponse in aiohttp."""
    if isinstance(request, AiohttpRequestAdapter):
        return AiohttpStreamAdapter(status=status, reason=reason, headers=headers)
    return web.StreamResponse(status=status, reason=reason, headers=headers)


def _copy_headers(aio_headers: Any, starlette_resp: Response) -> None:
    skip = {"content-length", "transfer-encoding", "content-encoding"}
    for key, val in aio_headers.items():
        if key.lower() not in skip:
            starlette_resp.headers.append(key, val)


def _to_starlette_response(resp: Any) -> Response:
    if isinstance(resp, web.FileResponse):
        out: Response = FileResponse(path=str(resp._path))
        _copy_headers(resp.headers, out)
        return out
    if isinstance(resp, web.HTTPException):
        body = resp.body if resp.body is not None else (resp.text.encode("utf-8") if resp.text else b"")
        out = Response(content=body, status_code=resp.status, media_type=resp.content_type)
        _copy_headers(resp.headers, out)
        return out
    if isinstance(resp, web.Response):
        body = resp.body if isinstance(resp.body, (bytes, bytearray, memoryview)) else b""
        out = Response(content=bytes(body), status_code=resp.status, media_type=resp.content_type)
        _copy_headers(resp.headers, out)
        return out
    return JSONResponse({"error": "invalid_handler_response"}, status_code=500)


def _compose_middlewares(
    handler: Callable[[Any], Any],
    middlewares: Iterable[Callable[[Any, Any], Any]],
) -> Callable[[Any], Any]:
    wrapped = handler
    for mw in reversed(tuple(middlewares)):
        prev = wrapped

        async def _layer(req: Any, _mw: Any = mw, _next: Any = prev) -> Any:
            return await _mw(req, _next)

        wrapped = _layer
    return wrapped


async def _run_http_adapter(
    req: AiohttpRequestAdapter,
    wrapped_handler: Callable[[Any], Any],
) -> Response:
    handed_off = False

    async def _invoke() -> Any:
        try:
            return await wrapped_handler(req)
        except web.HTTPException as exc:
            return exc
        except asyncio.CancelledError:
            raise
        except Exception:
            stream = req._state.get("_active_stream")
            if handed_off and stream is not None and stream.prepared:
                log.exception("Unhandled error in bridged streaming handler for %s", req.path)
                return stream
            raise
        finally:
            stream = req._state.get("_active_stream")
            if handed_off and stream is not None and stream.prepared and not stream._eof:
                await stream.write_eof()

    task = asyncio.create_task(_invoke())
    try:
        while not task.done():
            stream: AiohttpStreamAdapter | None = req._state.get("_active_stream")
            if stream is not None and stream.prepared:

                async def _gen(_s: AiohttpStreamAdapter = stream, _t: asyncio.Task[Any] = task) -> AsyncIterator[bytes]:
                    import contextlib

                    try:
                        async for chunk in _s.iter_chunks():
                            yield chunk
                    finally:
                        if not _t.done():
                            _t.cancel()
                        with contextlib.suppress(BaseException):
                            await _t

                headers = {k: v for k, v in stream.headers.items() if k.lower() != "content-length"}
                handed_off = True
                return StreamingResponse(_gen(), status_code=stream.status, headers=headers)
            await asyncio.sleep(0.005)
    finally:
        if not handed_off and not task.done():
            import contextlib

            task.cancel()
            with contextlib.suppress(BaseException):
                await task
    result = task.result()
    if isinstance(result, AiohttpStreamAdapter):
        return StreamingResponse(
            result.iter_chunks(),
            status_code=result.status,
            headers={k: v for k, v in result.headers.items() if k.lower() != "content-length"},
        )
    return _to_starlette_response(result)


def mount_aiohttp_handler(
    router: APIRouter,
    method: str,
    path: str,
    handler: Callable[[Any], Any],
    *,
    app_state: dict[str, Any],
    middlewares: Iterable[Callable[[Any, Any], Any]] = (),
    is_ws: bool = False,
    feature_guard: Callable[[], dict[str, Any] | tuple[dict[str, Any], int] | None] | None = None,
) -> None:
    """Mount a single aiohttp handler onto a FastAPI APIRouter."""
    fast_path = aiohttp_path_to_fastapi(path)
    wrapped = _compose_middlewares(handler, middlewares)

    if is_ws:

        async def _ws_endpoint(websocket: WebSocket) -> None:
            if feature_guard is not None and feature_guard() is not None:
                await websocket.close(code=1008)
                return
            req = AiohttpRequestAdapter(websocket, app_state=app_state, is_ws=True)
            try:
                result = await wrapped(req)
            except web.HTTPException as exc:
                if websocket.application_state == WebSocketState.CONNECTING:
                    await websocket.close(code=1008, reason=str(exc.reason or ""))
                return
            if websocket.application_state == WebSocketState.CONNECTING:
                code = 1008 if isinstance(result, web.Response) and result.status in (401, 403) else 1011
                await websocket.close(code=code)

        router.add_api_websocket_route(fast_path, _ws_endpoint)
        return

    async def _http_endpoint(request: Request) -> Response:
        if feature_guard is not None:
            blocked = feature_guard()
            if blocked is not None:
                if isinstance(blocked, tuple):
                    payload, status_code = blocked
                    return JSONResponse(payload, status_code=status_code)
                return JSONResponse(blocked, status_code=200)
        req = AiohttpRequestAdapter(request, app_state=app_state, is_ws=False)
        return await _run_http_adapter(req, wrapped)

    router.add_api_route(fast_path, _http_endpoint, methods=[method.upper()], include_in_schema=False)


def mount_route_table(
    router: APIRouter,
    table: web.RouteTableDef,
    *,
    app_state: dict[str, Any],
    middlewares: Iterable[Callable[[Any, Any], Any]] = (),
    ws_paths: frozenset[str] = frozenset(),
    skip: frozenset[tuple[str, str]] = frozenset(),
    feature_guard: Callable[[], dict[str, Any] | tuple[dict[str, Any], int] | None] | None = None,
) -> None:
    """Mount all RouteDef entries of an aiohttp RouteTableDef onto a FastAPI APIRouter."""
    for item in table:
        if not isinstance(item, web.RouteDef):
            continue
        method = item.method.upper()
        path = item.path
        if (method, path) in skip:
            continue
        is_ws = path in ws_paths
        mount_aiohttp_handler(
            router,
            method,
            path,
            item.handler,
            app_state=app_state,
            middlewares=middlewares,
            is_ws=is_ws,
            feature_guard=feature_guard,
        )
