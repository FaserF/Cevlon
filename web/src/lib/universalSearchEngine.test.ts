// SPDX-License-Identifier: GPL-3.0-only
import { describe, expect, it } from "vitest";
import {
  cleanMediaSubtitle,
  isSearchableHaEntity,
  parseSearchQuery,
  rankMediaScore,
  recommendSearchActions,
  scoreCusmMatch,
  shouldTriggerExternalSearch,
} from "./universalSearchEngine";

describe("universalSearchEngine", () => {
  it("gates external search below 4 chars and allows explicit slash commands at 2+ chars", () => {
    expect(shouldTriggerExternalSearch(parseSearchQuery("hom"))).toBe(false);
    expect(shouldTriggerExternalSearch(parseSearchQuery("home"))).toBe(true);
    expect(shouldTriggerExternalSearch(parseSearchQuery("/jf ho"))).toBe(true);
    expect(shouldTriggerExternalSearch(parseSearchQuery("/jf h"))).toBe(false);
    expect(shouldTriggerExternalSearch(parseSearchQuery("/scrum"))).toBe(true);
  });

  it("strictly filters hidden, disabled, config, diagnostic, and Infisical switches", () => {
    expect(isSearchableHaEntity({ entity_id: "light.living", name: "Wohnzimmer" })).toBe(true);
    expect(isSearchableHaEntity({ entity_id: "switch.infisical_prod", name: "Infisical (prod:/homeassistant)" })).toBe(false);
    expect(isSearchableHaEntity({ entity_id: "light.secret", hidden_by: "user" })).toBe(false);
    expect(isSearchableHaEntity({ entity_id: "switch.diag", entity_category: "diagnostic" })).toBe(false);
    expect(isSearchableHaEntity({ entity_id: "switch.cfg", entity_category: "config" })).toBe(false);
  });

  it("ranks movies above episodes and removes duplicate Cinema labels", () => {
    expect(rankMediaScore("home", "Home", "Movie")).toBeGreaterThan(rankMediaScore("home", "Home", "Episode", "Echoes"));
    expect(cleanMediaSubtitle("Cinema", "Episode", 2022)).toBe("Episode · 2022");
  });

  it("routes short, fresh, home command, and complex queries smartly", () => {
    expect(recommendSearchActions(parseSearchQuery("hom"), true, false).showBar).toBe(false);
    expect(recommendSearchActions(parseSearchQuery("spotify"), true, false).actions).not.toContain("gemini");
    expect(recommendSearchActions(parseSearchQuery("wetter heute"), true, false).primary).toBe("google_web");
    expect(recommendSearchActions(parseSearchQuery("schalte licht an"), true, false).primary).toBe("ha_assist");
    const complex = recommendSearchActions(parseSearchQuery("vergleiche kotlin multiplatform und flutter für apps"), true, false);
    expect(complex.primary).toBe("gemini");
    expect(complex.actions).toContain("hermes_chat");
  });

  it("supports bilingual synonyms and typo-tolerant matching", () => {
    expect(scoreCusmMatch("licht", "Wohnzimmer Light")).toBeGreaterThan(0);
    expect(scoreCusmMatch("setings", "Settings")).toBeGreaterThan(0);
  });
});
