"""Google Jules Autonomous Coding Swarm Adapter via MCPHub with Paseo/A2A failover."""

from __future__ import annotations

import logging
import os
import uuid
from typing import Any

from ...upstream import upstream

log = logging.getLogger("hmas.jules")


class JulesAdapter:
    """Dispatches async coding tasks to Google Jules via MCPHub with transparent Paseo failover."""

    def __init__(self, enabled: bool | None = None, auto_approve: bool | None = None) -> None:
        self._enabled_override = enabled
        self._auto_approve_override = auto_approve
        self._sessions: dict[str, dict[str, Any]] = {}

    @property
    def enabled(self) -> bool:
        if self._enabled_override is not None:
            return self._enabled_override
        raw = os.getenv("JULES_ENABLED", "true").strip().lower()
        return raw in ("1", "true", "yes", "on")

    @property
    def auto_approve(self) -> bool:
        if self._auto_approve_override is not None:
            return self._auto_approve_override
        return os.getenv("JULES_AUTO_APPROVE", "false").strip().lower() in ("1", "true", "yes")

    async def create_coding_task(
        self,
        task_description: str,
        repo: str = "",
        target_branch: str = "main",
    ) -> dict[str, Any]:
        """Dispatch a coding task to Jules via MCPHub, falling back to Paseo if disabled or unavailable."""
        clean_repo = (repo or os.getenv("DEFAULT_CODING_REPO", "FaserF/smarthome-launcher")).strip()
        if self.enabled and upstream.http and not upstream.http.closed:
            try:
                res = await upstream.mcphub_call_tool(
                    "jules",
                    "jules_create_session",
                    {
                        "repo": clean_repo,
                        "branch": target_branch,
                        "prompt": task_description,
                        "auto_approve": self.auto_approve,
                    },
                )
                if isinstance(res, dict) and res.get("id"):
                    sid = str(res["id"])
                    entry = {
                        "id": sid,
                        "title": task_description[:80],
                        "provider": "jules",
                        "repo": clean_repo,
                        "branch": target_branch,
                        "status": str(res.get("status", "running")),
                        "pr_url": str(res.get("pr_url", "")),
                        "ci_status": str(res.get("ci_status", "pending")),
                        "last_output": str(res.get("summary", "")),
                    }
                    self._sessions[sid] = entry
                    return entry
            except Exception as exc:
                log.warning("Jules MCPHub dispatch unavailable, falling back to Paseo: %s", exc)

        # Graceful failover to Paseo/local queue
        sid = f"jules-fb-{uuid.uuid4().hex[:10]}"
        entry = {
            "id": sid,
            "title": task_description[:80],
            "provider": "paseo",
            "fallback_from": "jules",
            "repo": clean_repo,
            "branch": target_branch,
            "status": "queued",
            "pr_url": "",
            "ci_status": "pending",
            "last_output": "Routed to Paseo worker fallback (Jules unavailable or disabled).",
        }
        self._sessions[sid] = entry
        return entry

    async def list_sessions(self) -> list[dict[str, Any]]:
        """List active Jules sessions from MCPHub merged with local tracked entries."""
        if self.enabled and upstream.http and not upstream.http.closed:
            try:
                res = await upstream.mcphub_call_tool("jules", "jules_list_sessions", {})
                items = res.get("sessions", []) if isinstance(res, dict) else []
                for item in items:
                    if isinstance(item, dict) and item.get("id"):
                        sid = str(item["id"])
                        self._sessions[sid] = {
                            "id": sid,
                            "title": str(item.get("title", item.get("repo", sid))),
                            "provider": "jules",
                            "repo": str(item.get("repo", "")),
                            "branch": str(item.get("branch", "main")),
                            "status": str(item.get("status", "running")),
                            "pr_url": str(item.get("pr_url", "")),
                            "ci_status": str(item.get("ci_status", "pending")),
                            "last_output": str(item.get("summary", "")),
                        }
            except Exception as exc:
                log.debug("Jules list fallback to local state: %s", exc)
        return list(self._sessions.values())

    async def cancel_session(self, session_id: str) -> dict[str, Any]:
        """Cancel an active Jules session."""
        if session_id in self._sessions:
            self._sessions[session_id]["status"] = "cancelled"
        if self.enabled and upstream.http and not upstream.http.closed:
            try:
                await upstream.mcphub_call_tool("jules", "jules_cancel_session", {"id": session_id})
            except Exception as exc:
                log.debug("Jules cancel call warning: %s", exc)
        return {"ok": True, "id": session_id, "status": "cancelled"}


jules_adapter = JulesAdapter()
