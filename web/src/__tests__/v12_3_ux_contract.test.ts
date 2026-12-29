// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it } from "vitest";
import { buildSidebarNavGroups } from "../lib/appNavBuilder";
import { UNIFIED_WEB_SETTINGS_GROUPS, classifyLegacySectionId } from "@faserf/ui-core";
import { ECOSYSTEM_LOOKS, applyTheme, readStoredSpatialDepth } from "../lib/theme";

const t = (key: string) => key;

describe("FaserF v12.3 UI/UX contract", () => {
  it("exposes at most 4 primary nav destinations and hides unavailable features", () => {
    const groups = buildSidebarNavGroups({
      t,
      route: "home",
      mediaTab: "discover",
      mediaEnabled: false,
      hermesEnabled: false,
      appsEnabled: false,
      commsEnabled: false,
      switchcraftEnabled: false,
      nexscoreEnabled: false,
      hideUnavailableFeatures: true,
      setRoute: () => {},
      goMedia: () => {},
    });
    const primary = groups.find((g) => g.id === "primary");
    expect(primary).toBeDefined();
    expect(primary!.items.length).toBeLessThanOrEqual(4);
    expect(primary!.items.some((i) => i.id === "media")).toBe(false);
    expect(groups.some((g) => g.id === "system")).toBe(true);
  });

  it("maps legacy settings sections into the 5 unified groups", () => {
    expect(UNIFIED_WEB_SETTINGS_GROUPS.map((g) => g.id)).toEqual([
      "general",
      "appearance",
      "connections",
      "plugins_updates",
      "advanced",
    ]);
    expect(classifyLegacySectionId("launcher_settings")).toBe("general");
    expect(classifyLegacySectionId("in_app_settings")).toBe("appearance");
    expect(classifyLegacySectionId("tv_remote")).toBe("connections");
    expect(classifyLegacySectionId("media_hub")).toBe("connections");
    expect(classifyLegacySectionId("updates_about")).toBe("advanced");
  });

  it("uses sober brand-clean look names, disables ambient mesh, and defaults spatial depth off", () => {
    expect(ECOSYSTEM_LOOKS.liquid_glass.label).toBe("Standard");
    expect(ECOSYSTEM_LOOKS.immersive_mesh.label).toBe("Tinted");
    expect(ECOSYSTEM_LOOKS.oled_blackout.label).toBe("Pure Black (OLED)");
    expect(ECOSYSTEM_LOOKS.classic_expressive.label).toBe("Solid");
    for (const look of Object.values(ECOSYSTEM_LOOKS)) {
      expect(look.usesAmbientMesh).toBe(false);
    }
    expect(readStoredSpatialDepth()).toBe("off");
  });

  it("applies Pure Black (OLED) mode with zero glass blur", () => {
    const resolved = applyTheme("oled");
    expect(resolved).toBe("oled");
    expect(document.documentElement.dataset.theme).toBe("oled");
    expect(document.documentElement.dataset.faserfOled).toBe("");
    expect(document.documentElement.style.getPropertyValue("--faserf-glass-blur")).toBe("0px");
  });
});
