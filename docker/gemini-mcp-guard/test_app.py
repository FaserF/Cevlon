"""Unit tests for domain-scoped gemini-mcp-guard proxy."""

from __future__ import annotations

import json
import re
from pathlib import Path
from typing import Any

import jwt
from aiohttp import web
from aiohttp.test_utils import AioHTTPTestCase, TestServer
from domain_router import load_gateway_policy

from app import JwksVerifier, create_app


class _FakeVerifier:
    def __init__(self, allowed_subs: set[str]) -> None:
        self.allowed_subs = allowed_subs

    async def verify(self, _session: Any, token: str) -> dict[str, Any]:
        if token == "owner-token":
            return {"sub": "owner", "email": "owner@example.com", "azp": "claude-web"}
        if token == "other-token":
            return {"sub": "intruder", "email": "other@example.com", "azp": "unknown"}
        raise jwt.InvalidTokenError("bad token")

    def is_authorized(self, claims: dict[str, Any]) -> bool:
        return str(claims.get("sub", "")) in self.allowed_subs


class GuardProxyTests(AioHTTPTestCase):
    async def get_application(self) -> web.Application:
        upstream = web.Application()
        self._last_upstream_payload: Any = None

        async def handle_mcp(request: web.Request) -> web.Response:
            assert (
                request.headers.get("Authorization") == "Bearer secret-upstream-token"
            )
            payload = await request.json()
            self._last_upstream_payload = payload
            if isinstance(payload, dict) and payload.get("method") == "tools/list":
                data = {
                    "jsonrpc": "2.0",
                    "id": payload.get("id"),
                    "result": {
                        "tools": [
                            {"name": "search_tools", "description": "search"},
                            {"name": "describe_tool", "description": "describe"},
                            {"name": "call_tool", "description": "raw"},
                        ]
                    },
                }
                return web.Response(
                    text=f"event: message\ndata: {json.dumps(data)}\n\n",
                    content_type="text/event-stream",
                )
            if isinstance(payload, dict) and payload.get("method") == "initialize":
                return web.json_response(
                    {
                        "jsonrpc": "2.0",
                        "id": payload.get("id"),
                        "result": {"serverInfo": {"name": "mcphub", "version": "1.3"}},
                    }
                )
            return web.json_response(
                {
                    "jsonrpc": "2.0",
                    "id": payload.get("id") if isinstance(payload, dict) else 1,
                    "result": {"ok": True},
                }
            )

        upstream.router.add_post("/mcp/$smart", handle_mcp)
        self._upstream_server = TestServer(upstream)
        await self._upstream_server.start_server()
        upstream_url = str(self._upstream_server.make_url("")).rstrip("/")

        return create_app(
            {
                "upstream_base": upstream_url,
                "upstream_token": "secret-upstream-token",
                "public_base": "https://mcp.example.com",
                "oidc_issuer": "https://ha.example.com/oidc",
                "verifier": _FakeVerifier({"owner"}),
                "rate_limit": 20,
                "denylist_patterns": [
                    re.compile(
                        r"(infisical|secret|delete_stack|ssh_exec)", re.IGNORECASE
                    )
                ],
                "gateway_policy": load_gateway_policy(
                    Path(__file__).parent / "domains.yaml"
                ),
            }
        )

    async def asyncTearDown(self) -> None:
        await self._upstream_server.close()
        await super().asyncTearDown()

    async def test_fail_closed_empty_allowlist_and_token(self) -> None:
        v = JwksVerifier(
            "https://ha.example.com/oidc",
            "https://ha.example.com/oidc/jwks",
            set(),
            set(),
        )
        self.assertFalse(v.is_authorized({"sub": "anyone"}))
        with self.assertRaises(RuntimeError):
            create_app({"upstream_token": ""})

    async def test_initialize_adds_title_and_instructions(self) -> None:
        resp = await self.client.post(
            "/mcp/$smart",
            headers={"Authorization": "Bearer owner-token"},
            json={"jsonrpc": "2.0", "method": "initialize", "id": 0},
        )
        data = await resp.json()
        self.assertEqual(data["result"]["serverInfo"]["title"], "MCPHub Smart Gateway")
        self.assertIn("search_tools", data["result"]["instructions"])

    async def test_tools_list_sse_returns_12_annotated_domain_tools(self) -> None:
        resp = await self.client.post(
            "/mcp/$smart",
            headers={"Authorization": "Bearer owner-token"},
            json={"jsonrpc": "2.0", "method": "tools/list", "id": 1},
        )
        self.assertEqual(resp.status, 200)
        text = await resp.text()
        data_line = next(
            line[6:] for line in text.splitlines() if line.startswith("data: ")
        )
        tools = json.loads(data_line)["result"]["tools"]
        names = [t["name"] for t in tools]
        self.assertEqual(len(tools), 12)
        self.assertNotIn("call_tool", names)
        read_tools = [t for t in tools if t["annotations"]["readOnlyHint"]]
        write_tools = [t for t in tools if t["annotations"]["destructiveHint"]]
        self.assertEqual(len(read_tools), 7)
        self.assertEqual(len(write_tools), 5)

    async def test_domain_read_write_and_denylist_enforcement(self) -> None:
        headers = {"Authorization": "Bearer owner-token"}
        # Allowed read-only in Smart Home -> rewritten to call_tool with camelCase toolName
        r_ok = await self.client.post(
            "/mcp/$smart",
            headers=headers,
            json={
                "jsonrpc": "2.0",
                "method": "tools/call",
                "id": 1,
                "params": {
                    "name": "smart_home_read",
                    "arguments": {
                        "toolName": "home-assistant__get_state",
                        "arguments": {"entity_id": "light.desk"},
                    },
                },
            },
        )
        self.assertEqual(r_ok.status, 200)
        self.assertEqual(self._last_upstream_payload["params"]["name"], "call_tool")
        self.assertEqual(
            self._last_upstream_payload["params"]["arguments"]["toolName"],
            "home-assistant__get_state",
        )

        # Finance Hub read allowed via productivity_read
        r_fin = await self.client.post(
            "/mcp/$smart",
            headers=headers,
            json={
                "jsonrpc": "2.0",
                "method": "tools/call",
                "id": 11,
                "params": {
                    "name": "productivity_read",
                    "arguments": {
                        "toolName": "finance-hub-finance_get_net_worth",
                        "arguments": {},
                    },
                },
            },
        )
        self.assertIn("result", await r_fin.json())
        self.assertEqual(
            self._last_upstream_payload["params"]["arguments"]["toolName"],
            "finance-hub-finance_get_net_worth",
        )

        # Write verb blocked on *_read gateway with MCP isError: true
        r_verb = await self.client.post(
            "/mcp/$smart",
            headers=headers,
            json={
                "jsonrpc": "2.0",
                "method": "tools/call",
                "id": 2,
                "params": {
                    "name": "smart_home_read",
                    "arguments": {"toolName": "home-assistant__turn_on_light"},
                },
            },
        )
        p_verb = await r_verb.json()
        self.assertTrue(p_verb["result"]["isError"])
        self.assertIn("smart_home_write", p_verb["result"]["content"][0]["text"])

        # Wrong domain returns MCP isError: true with actionable target-domain hint
        r_dom = await self.client.post(
            "/mcp/$smart",
            headers=headers,
            json={
                "jsonrpc": "2.0",
                "method": "tools/call",
                "id": 3,
                "params": {
                    "name": "smart_home_read",
                    "arguments": {"toolName": "github__list_repos"},
                },
            },
        )
        p_dom = await r_dom.json()
        self.assertTrue(p_dom["result"]["isError"])
        self.assertIn("dev_read", p_dom["result"]["content"][0]["text"])

        # Finance Hub routed from wrong domain hints productivity_read
        r_fdom = await self.client.post(
            "/mcp/$smart",
            headers=headers,
            json={
                "jsonrpc": "2.0",
                "method": "tools/call",
                "id": 12,
                "params": {
                    "name": "dev_read",
                    "arguments": {"toolName": "finance-hub-finance_get_accounts"},
                },
            },
        )
        p_fdom = await r_fdom.json()
        self.assertTrue(p_fdom["result"]["isError"])
        self.assertIn("productivity_read", p_fdom["result"]["content"][0]["text"])

        # Write verb allowed on *_write gateway
        r_wr = await self.client.post(
            "/mcp/$smart",
            headers=headers,
            json={
                "jsonrpc": "2.0",
                "method": "tools/call",
                "id": 4,
                "params": {
                    "name": "smart_home_write",
                    "arguments": {"toolName": "home-assistant__turn_on_light"},
                },
            },
        )
        self.assertIn("result", await r_wr.json())

        # Real-money trade order blocked even on *_write gateway (using real denylist.yaml)
        from app import load_denylist

        real_deny = load_denylist(Path(__file__).parent / "denylist.yaml")
        self.assertTrue(
            any(
                p.search("finance-hub-finance_t212_place_market_order")
                for p in real_deny
            )
        )
        self.assertTrue(any(p.search("vault-autofill-login") for p in real_deny))

        # Denylist still blocks even on *_write gateway
        r_deny = await self.client.post(
            "/mcp/$smart",
            headers=headers,
            json={
                "jsonrpc": "2.0",
                "method": "tools/call",
                "id": 5,
                "params": {
                    "name": "infra_write",
                    "arguments": {"toolName": "infisical_get_secret"},
                },
            },
        )
        self.assertTrue((await r_deny.json())["result"]["isError"])

        # Raw call_tool blocked with MCP isError: true
        r_raw = await self.client.post(
            "/mcp/$smart",
            headers=headers,
            json={
                "jsonrpc": "2.0",
                "method": "tools/call",
                "id": 6,
                "params": {
                    "name": "call_tool",
                    "arguments": {"toolName": "home-assistant__get_state"},
                },
            },
        )
        self.assertTrue((await r_raw.json())["result"]["isError"])

    async def test_all_55_non_secret_live_servers_mapped(self) -> None:
        policy = load_gateway_policy(Path(__file__).parent / "domains.yaml")
        servers = [
            "github",
            "shielddns",
            "home-assistant",
            "omniroute",
            "komodo",
            "m365",
            "google",
            "aegisbot",
            "paperless",
            "cloudflare",
            "media-arr",
            "jellyfin",
            "playwright",
            "mcphub",
            "paseo",
            "gitguardian",
            "tavily",
            "gaming-pc",
            "sqlite",
            "linkedin",
            "google-keep",
            "google-news",
            "postgres",
            "youtube",
            "steam",
            "signal",
            "rocketchat",
            "blackboard",
            "printer",
            "windows-mcp",
            "social-poster",
            "viral-assets",
            "firecrawl",
            "sports-streams",
            "sequential-thinking",
            "context7",
            "compute-workers",
            "google-colab",
            "colab-worker",
            "searxng",
            "screenpipe",
            "shiori",
            "notebook-worker",
            "home-assistant-father",
            "music-assistant",
            "rea",
            "antigravity-remote",
            "freepi-search",
            "openwrt",
            "home-assistant-dev",
            "agx",
            "wikijs",
            "finance-hub",
            "agy-fleet",
            "cevlon",
        ]
        self.assertEqual(len(servers), 55)
        unmapped = [
            s
            for s in servers
            if not any(
                c.prefix_regex.search(f"{s}-test") for c in policy.domains.values()
            )
        ]
        self.assertEqual(unmapped, [])
