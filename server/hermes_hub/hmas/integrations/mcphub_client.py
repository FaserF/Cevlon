"""MCPHub Dynamic Tool Client with Smart & Search Modes and Watchdog Interceptor."""

from __future__ import annotations

import json
import logging
import time
from collections.abc import Awaitable, Callable
from typing import Any

import aiohttp
from server.common.log_utils import format_exception_detail

from ...upstream import upstream
from ..core.config import MCPHUB_TIMEOUT, MCPHUB_TOKEN, MCPHUB_URL

log = logging.getLogger("hmas.mcphub")

WatchdogHook = Callable[[str, dict[str, Any], str], Awaitable[bool]]


class MCPHubClient:
    """Client for dynamic tool discovery and execution via central MCPHub."""

    def __init__(self, base_url: str = MCPHUB_URL, token: str = MCPHUB_TOKEN) -> None:
        self.base_url = base_url.rstrip("/")
        self.token = token
        self._watchdog_hook: WatchdogHook | None = None
        self._search_neg_cache_until = 0.0
        self._search_neg_logged = False

    def set_watchdog_interceptor(self, hook: WatchdogHook) -> None:
        """Register the governance watchdog hook."""
        self._watchdog_hook = hook

    def _get_headers(self, smart_mode: bool = True, search_mode: bool = True) -> dict[str, str]:
        headers = {"Content-Type": "application/json"}
        if self.token:
            headers["Authorization"] = f"Bearer {self.token}"
        if smart_mode:
            headers["X-MCPHub-Smart-Routing"] = "true"
        if search_mode:
            headers["X-MCPHub-Search-Mode"] = "true"
        return headers

    async def _post(self, url: str, headers: dict[str, str], payload: dict[str, Any]) -> tuple[int, Any]:
        timeout = aiohttp.ClientTimeout(total=MCPHUB_TIMEOUT)
        if upstream.http and not upstream.http.closed:
            async with upstream.http.post(url, headers=headers, json=payload, timeout=timeout) as resp:
                return resp.status, (await resp.json(content_type=None) if resp.status < 400 else await resp.text())
        async with (
            aiohttp.ClientSession(timeout=timeout) as session,
            session.post(url, headers=headers, json=payload) as resp,
        ):
            return resp.status, (await resp.json(content_type=None) if resp.status < 400 else await resp.text())

    @staticmethod
    def _extract_mcp_tools(data: Any) -> list[dict[str, Any]] | None:
        if isinstance(data, str):
            for ln in reversed(data.splitlines()):
                line = ln.strip()
                if line.startswith("data:"):
                    try:
                        data = json.loads(line[5:].strip())
                        break
                    except ValueError:
                        continue
            else:
                try:
                    data = json.loads(data)
                except ValueError:
                    return None
        if not isinstance(data, dict):
            return None
        if isinstance(data.get("tools"), list):
            return data["tools"]
        result = data.get("result")
        if isinstance(result, dict):
            sc = result.get("structuredContent")
            if isinstance(sc, dict) and isinstance(sc.get("tools"), list):
                return sc["tools"]
            content = result.get("content")
            if isinstance(content, list) and content and isinstance(content[0], dict):
                try:
                    parsed = json.loads(str(content[0].get("text") or "{}"))
                    if isinstance(parsed, dict) and isinstance(parsed.get("tools"), list):
                        return parsed["tools"]
                except ValueError:
                    return None
        return None

    async def search_tools(
        self,
        query: str,
        server: str | None = None,
        limit: int = 10,
        smart_mode: bool = True,
        search_mode: bool = True,
    ) -> list[dict[str, Any]]:
        """Dynamic zero-token tool discovery via MCPHub ``/mcp`` JSON-RPC with REST fallback."""
        now = time.monotonic()
        if now < self._search_neg_cache_until:
            log.debug("Skipping MCPHub search (negative cache active)")
            return []
        headers = self._get_headers(smart_mode=smart_mode, search_mode=search_mode)
        headers["Accept"] = "application/json, text/event-stream"
        payload: dict[str, Any] = {"query": query, "limit": limit}
        if server:
            payload["server"] = server
        rpc_body = {
            "jsonrpc": "2.0",
            "id": 1,
            "method": "tools/call",
            "params": {"name": "search_tools", "arguments": payload},
        }
        try:
            mcp_status, mcp_data = await self._post(f"{self.base_url}/mcp", headers, rpc_body)
            if mcp_status == 200:
                tools = self._extract_mcp_tools(mcp_data)
                if tools is not None:
                    self._search_neg_cache_until = 0.0
                    self._search_neg_logged = False
                    return tools
            status, data = (mcp_status, mcp_data)
            if mcp_status in (400, 404, 405):
                status, data = await self._post(f"{self.base_url}/api/tools/search", headers, payload)
                if status == 200 and isinstance(data, dict):
                    self._search_neg_cache_until = 0.0
                    self._search_neg_logged = False
                    return data.get("tools", [])
            if status in (400, 401, 403, 404):
                self._search_neg_cache_until = time.monotonic() + 300.0
                if not self._search_neg_logged:
                    self._search_neg_logged = True
                    log.info("MCPHub search unavailable (HTTP %s); suppressing retries for 5m", status)
                else:
                    log.debug("MCPHub search returned HTTP %s", status)
                return []
            log.warning("MCPHub search returned HTTP %s", status)
            return []
        except Exception as exc:
            log.warning("MCPHub tool search failed: %s", format_exception_detail(exc))
            return []

    async def call_tool(
        self,
        tool_name: str,
        arguments: dict[str, Any],
        caller_agent_id: str,
    ) -> dict[str, Any]:
        """Execute a tool through MCPHub with mandatory Watchdog interception."""
        if self._watchdog_hook:
            allowed = await self._watchdog_hook(tool_name, arguments, caller_agent_id)
            if not allowed:
                log.warning("Watchdog BLOCKED tool execution: %s by %s", tool_name, caller_agent_id)
                raise PermissionError(f"Action '{tool_name}' was blocked by the Watchdog Governance Policy.")

        url = f"{self.base_url}/api/tools/call"
        headers = self._get_headers()
        payload = {"name": tool_name, "arguments": arguments, "caller": caller_agent_id}
        try:
            status, data = await self._post(url, headers, payload)
            if status >= 400:
                raise RuntimeError(f"MCPHub call error ({status}): {str(data)[:200]}")
            return data if isinstance(data, dict) else {"result": data}
        except aiohttp.ClientError as exc:
            log.error("MCPHub network error for %s: %s", tool_name, exc)
            raise RuntimeError(f"MCPHub unreachable: {exc}") from exc


mcphub_client = MCPHubClient()
