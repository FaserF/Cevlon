// SPDX-License-Identifier: GPL-3.0-only
/**
 * `@faserf/ai-core` Spec v2.1 offline fallback & SWR cache mirror (ADR-002).
 *
 * Aligns 1:1 with `repo-template/frontend-template/ai-core` (`SwrTtlCache`,
 * `DEFAULT_EVENING_PRESETS`, `normalizeEveningPresetId`) so Web PWA continues
 * serving cached or deterministic preset-filtered recommendations when
 * StreamHub or the hub backend is unreachable.
 */

import {
  EVENING_QUICK_PICKER_PRESETS,
  normalizeEveningPresetId,
  type EveningFeedResponse,
  type EveningRecommendationItem,
  type WeeklyDigestResponse,
} from "./cinemaRecommendationsTypes";

const CACHE_PREFIX = "faserf:ai-core:cinema:";
const DEFAULT_TTL_MS = 5 * 60_000;
const DEFAULT_STALE_MS = 24 * 60 * 60_000;

interface CacheEnvelope<T> {
  value: T;
  storedAt: number;
  expiresAt: number;
  staleUntil: number;
}

const memoryCache = new Map<string, CacheEnvelope<unknown>>();

function getStorage(): Storage | null {
  try {
    return typeof globalThis !== "undefined" && "localStorage" in globalThis ? globalThis.localStorage : null;
  } catch {
    return null;
  }
}

export function writeAiCoreCache<T>(key: string, value: T, ttlMs = DEFAULT_TTL_MS, staleMs = DEFAULT_STALE_MS): void {
  const now = Date.now();
  const env: CacheEnvelope<T> = {
    value,
    storedAt: now,
    expiresAt: now + Math.max(0, ttlMs),
    staleUntil: now + Math.max(0, ttlMs) + Math.max(0, staleMs),
  };
  const fk = `${CACHE_PREFIX}${key}`;
  memoryCache.set(fk, env);
  const store = getStorage();
  if (store) {
    try {
      store.setItem(fk, JSON.stringify(env));
    } catch {
      // Quota errors leave in-memory entry intact.
    }
  }
}

export function readAiCoreCache<T>(key: string): { value: T; isStale: boolean } | null {
  const fk = `${CACHE_PREFIX}${key}`;
  let env = memoryCache.get(fk) as CacheEnvelope<T> | undefined;
  if (!env) {
    const store = getStorage();
    if (store) {
      try {
        const raw = store.getItem(fk);
        if (raw) {
          env = JSON.parse(raw) as CacheEnvelope<T>;
          memoryCache.set(fk, env);
        }
      } catch {
        store.removeItem(fk);
        return null;
      }
    }
  }
  if (!env) return null;
  const now = Date.now();
  if (now >= env.staleUntil) {
    memoryCache.delete(fk);
    getStorage()?.removeItem(fk);
    return null;
  }
  return { value: env.value, isStale: now >= env.expiresAt };
}

export function filterItemsByPresetV21(
  items: EveningRecommendationItem[],
  presetId: string,
): EveningRecommendationItem[] {
  const normalized = normalizeEveningPresetId(presetId);
  const preset = EVENING_QUICK_PICKER_PRESETS.find((p) => p.id === normalized) ?? EVENING_QUICK_PICKER_PRESETS[0];
  return items
    .filter((item) => preset.mediaTypes.includes(item.mediaType))
    .filter((item) => (!preset.animeOnly ? true : item.isAnime))
    .filter((item) => (preset.minEpisodeCount == null ? true : (item.episodeCount ?? 0) >= preset.minEpisodeCount))
    .filter((item) => (preset.minBayesianRating == null ? true : (item.bayesianRating ?? 0) >= preset.minBayesianRating))
    .sort((a, b) => (b.score ?? 0) - (a.score ?? 0));
}

export function buildOfflineEveningFeed(presetId: string, cacheKey: string): EveningFeedResponse {
  const normalized = normalizeEveningPresetId(presetId);
  const exact = readAiCoreCache<EveningFeedResponse>(cacheKey);
  if (exact) {
    return {
      ...exact.value,
      presetId: normalized,
      fromCache: true,
      stale: true,
      fallback: true,
    };
  }
  const allSnap = readAiCoreCache<EveningFeedResponse>("evening:all");
  const baseItems = allSnap?.value.items ?? [];
  const filtered = filterItemsByPresetV21(baseItems, normalized);
  return {
    configured: false,
    plugin_available: false,
    fallback: true,
    fromCache: baseItems.length > 0,
    stale: true,
    generatedAt: new Date().toISOString(),
    presetId: normalized,
    availablePresets: [...EVENING_QUICK_PICKER_PRESETS],
    items: filtered,
    localLibraryPicks: filtered.filter((i) => i.isLocalLibrary !== false),
    seerrDiscoveryPicks: filtered.filter((i) => i.isLocalLibrary === false),
    catchUpEpisodes: normalized === "catch_up_new" || normalized === "all" ? (allSnap?.value.catchUpEpisodes ?? []) : [],
  };
}

export function buildOfflineWeeklyDigest(cacheKey: string): WeeklyDigestResponse {
  const cached = readAiCoreCache<WeeklyDigestResponse>(cacheKey);
  if (cached) {
    return { ...cached.value, fallback: true };
  }
  return {
    configured: false,
    plugin_available: false,
    fallback: true,
    generatedAt: new Date().toISOString(),
    headline: "Offline Fallback",
    summary: "StreamHub Weekly Digest is currently unreachable.",
    topPicks: [],
    catchUpHighlights: [],
    activityTier: "dormant",
  };
}
