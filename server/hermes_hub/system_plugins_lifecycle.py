# SPDX-License-Identifier: GPL-3.0-only
"""Topological initialization ordering and lifecycle hook manager for core system plugins."""

from __future__ import annotations

import heapq
import inspect
import logging
import os
import time
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import yaml

log = logging.getLogger("hub.system_plugins_lifecycle")

HookFn = Callable[[str, dict[str, Any]], Any | Awaitable[Any]]


@dataclass
class SystemPluginSpec:
    """Lifecycle descriptor parsed from a plugin's config.yaml."""

    slug: str
    initialization_order: int = 100
    required_for_startup: bool = False
    system_dependencies: list[str] = field(default_factory=list)
    lifecycle_hooks: dict[str, str] = field(default_factory=dict)
    status: str = "pending"
    error: str | None = None
    last_transition_at: float | None = None

    def to_dict(self) -> dict[str, Any]:
        return {
            "slug": self.slug,
            "initialization_order": self.initialization_order,
            "required_for_startup": self.required_for_startup,
            "system_dependencies": list(self.system_dependencies),
            "lifecycle_hooks": dict(self.lifecycle_hooks),
            "status": self.status,
            "error": self.error,
            "last_transition_at": self.last_transition_at,
        }


def default_plugins_dir() -> Path:
    override = os.environ.get("CEVLON_PLUGINS_DIR", "").strip()
    if override:
        return Path(override)
    return Path(__file__).resolve().parents[2] / "plugins"


def load_system_plugin_specs(plugins_dir: Path | None = None) -> dict[str, SystemPluginSpec]:
    """Load lifecycle specs for all core_system or system_component-annotated plugins."""
    pdir = plugins_dir or default_plugins_dir()
    if not pdir.is_dir():
        return {}
    specs: dict[str, SystemPluginSpec] = {}
    for cfg_file in sorted(pdir.glob("*/config.yaml")):
        slug = cfg_file.parent.name
        if slug in {"examples", "audio-extensions"}:
            continue
        try:
            cfg = yaml.safe_load(cfg_file.read_text(encoding="utf-8")) or {}
        except (OSError, yaml.YAMLError) as exc:
            log.warning("Failed reading lifecycle metadata from %s: %s", cfg_file, exc)
            continue
        sc = cfg.get("system_component") if isinstance(cfg.get("system_component"), dict) else None
        if cfg.get("integration_type") != "core_system" and sc is None:
            continue
        sc = sc or {}
        raw_order = sc.get("initialization_order", 100)
        order = raw_order if isinstance(raw_order, int) and not isinstance(raw_order, bool) else 100
        deps = [str(d).strip() for d in (sc.get("system_dependencies") or []) if str(d).strip()]
        raw_hooks = sc.get("lifecycle_hooks") if isinstance(sc.get("lifecycle_hooks"), dict) else {}
        hooks = {str(k): str(v) for k, v in raw_hooks.items() if str(v).strip()}
        specs[slug] = SystemPluginSpec(
            slug=slug,
            initialization_order=max(0, min(999, order)),
            required_for_startup=bool(sc.get("required_for_startup", False)),
            system_dependencies=deps,
            lifecycle_hooks=hooks,
        )
    return specs


def resolve_boot_order(specs: dict[str, SystemPluginSpec]) -> list[SystemPluginSpec]:
    """Kahn topological sort ordered by (initialization_order, slug)."""
    in_degree: dict[str, int] = {slug: 0 for slug in specs}
    dependents: dict[str, list[str]] = {slug: [] for slug in specs}
    for slug, spec in specs.items():
        for dep in spec.system_dependencies:
            if dep in specs:
                in_degree[slug] += 1
                dependents[dep].append(slug)

    heap: list[tuple[int, str]] = [
        (specs[slug].initialization_order, slug) for slug, deg in in_degree.items() if deg == 0
    ]
    heapq.heapify(heap)
    ordered: list[SystemPluginSpec] = []
    while heap:
        _, slug = heapq.heappop(heap)
        ordered.append(specs[slug])
        for child in dependents[slug]:
            in_degree[child] -= 1
            if in_degree[child] == 0:
                heapq.heappush(heap, (specs[child].initialization_order, child))

    if len(ordered) != len(specs):
        stuck = sorted(set(specs) - {s.slug for s in ordered})
        raise ValueError(f"Cycle detected in system plugin dependencies: {stuck}")
    return ordered


class SystemPluginLifecycleManager:
    """Manages deterministic startup/shutdown ordering and lifecycle hooks."""

    def __init__(
        self,
        specs: dict[str, SystemPluginSpec] | None = None,
        *,
        plugins_dir: Path | None = None,
    ) -> None:
        self._specs: dict[str, SystemPluginSpec] = (
            dict(specs) if specs is not None else load_system_plugin_specs(plugins_dir)
        )
        self._hooks: dict[str, dict[str, HookFn]] = {}
        self._boot_order: list[str] = []
        self._started: bool = False
        self._events: list[dict[str, Any]] = []

    def register_hook(self, slug: str, hook_name: str, fn: HookFn) -> None:
        self._hooks.setdefault(slug, {})[hook_name] = fn

    def get_boot_order(self) -> list[dict[str, Any]]:
        ordered = resolve_boot_order(self._specs)
        return [s.to_dict() for s in ordered]

    def get_spec(self, slug: str) -> SystemPluginSpec | None:
        return self._specs.get(slug)

    async def _run_hook(self, spec: SystemPluginSpec, phase: str) -> None:
        fn = self._hooks.get(spec.slug, {}).get(phase)
        if fn is None:
            return
        res = fn(spec.slug, spec.to_dict())
        if inspect.isawaitable(res):
            await res
        self._events.append({"slug": spec.slug, "phase": phase, "ts": time.time()})

    async def startup(self) -> list[str]:
        """Run pre_init -> post_init in topological order."""
        ordered = resolve_boot_order(self._specs)
        self._boot_order = [s.slug for s in ordered]
        started_slugs: list[str] = []
        for spec in ordered:
            spec.status = "starting"
            spec.error = None
            spec.last_transition_at = time.time()
            try:
                await self._run_hook(spec, "pre_init")
                await self._run_hook(spec, "post_init")
                spec.status = "running"
                spec.last_transition_at = time.time()
                started_slugs.append(spec.slug)
            except Exception as exc:
                spec.status = "failed"
                spec.error = str(exc)
                spec.last_transition_at = time.time()
                log.warning("System plugin '%s' startup failed: %s", spec.slug, exc)
                if spec.required_for_startup:
                    raise RuntimeError(f"Required system plugin '{spec.slug}' failed startup") from exc
        self._started = True
        return started_slugs

    async def shutdown(self) -> list[str]:
        """Run pre_shutdown -> post_shutdown in reverse topological order."""
        order = self._boot_order or [s.slug for s in resolve_boot_order(self._specs)]
        stopped: list[str] = []
        for slug in reversed(order):
            spec = self._specs.get(slug)
            if spec is None:
                continue
            spec.status = "stopping"
            spec.last_transition_at = time.time()
            try:
                await self._run_hook(spec, "pre_shutdown")
                await self._run_hook(spec, "post_shutdown")
                spec.status = "stopped"
                stopped.append(slug)
            except Exception as exc:
                spec.status = "failed"
                spec.error = str(exc)
                log.warning("System plugin '%s' shutdown error: %s", slug, exc)
            finally:
                spec.last_transition_at = time.time()
        self._started = False
        return stopped

    def get_lifecycle_status(self) -> dict[str, Any]:
        return {
            "started": self._started,
            "boot_order": list(self._boot_order or [s.slug for s in resolve_boot_order(self._specs)]),
            "plugins": {slug: spec.to_dict() for slug, spec in sorted(self._specs.items())},
            "events": list(self._events[-50:]),
        }


_DEFAULT_MANAGER: SystemPluginLifecycleManager | None = None


def get_lifecycle_manager() -> SystemPluginLifecycleManager:
    global _DEFAULT_MANAGER
    if _DEFAULT_MANAGER is None:
        _DEFAULT_MANAGER = SystemPluginLifecycleManager()
    return _DEFAULT_MANAGER
