# SPDX-License-Identifier: GPL-3.0-only
"""SwitchCraft backend package integrated into Cevlon Hub."""

from .core_loader import is_switchcraft_enabled, load_packaging_core
from .routes import build_switchcraft_router

__all__ = [
    "build_switchcraft_router",
    "is_switchcraft_enabled",
    "load_packaging_core",
]
