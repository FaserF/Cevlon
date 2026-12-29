// SPDX-License-Identifier: GPL-3.0-only
/**
 * Cinema recommendation feed DTOs and quick-picker presets used by
 * `cinemaApi.ts` and `CinemaEveningSection.tsx`.
 */

export type RecommendationMediaType = "movie" | "series";

export interface EveningPreset {
  id: string;
  label: string;
  mediaTypes: RecommendationMediaType[];
  animeOnly: boolean;
  maxEpisodeRuntimeMin: number | null;
  minEpisodeCount: number | null;
  minBayesianRating: number | null;
}

export function normalizeEveningPresetId(id: string | undefined | null): string {
  const key = (id ?? "").trim().toLowerCase();
  if (key === "quick_anime") return "anime";
  return key || "all";
}

export const EVENING_QUICK_PICKER_PRESETS: readonly EveningPreset[] = [
  { id: "all", label: "Alle", mediaTypes: ["movie", "series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: null },
  { id: "catch_up_new", label: "Neue Folgen", mediaTypes: ["series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: null },
  { id: "anime", label: "Anime", mediaTypes: ["movie", "series"], animeOnly: true, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: null },
  { id: "binge_series", label: "Binge-Serie", mediaTypes: ["series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: 8, minBayesianRating: null },
  { id: "movie_night", label: "Filmabend", mediaTypes: ["movie"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: 7.0 },
  { id: "hidden_gems", label: "Hidden Gems", mediaTypes: ["movie", "series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: 7.2 },
  { id: "surprise", label: "Überraschung", mediaTypes: ["movie", "series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: null },
];

export interface EveningRecommendationItem {
  id: string;
  title: string;
  mediaType: RecommendationMediaType;
  score: number;
  bayesianRating?: number | null;
  matchPercent?: number | null;
  streamingProviders?: string[];
  subscribedProviders?: string[];
  year?: number | null;
  genres: string[];
  isAnime: boolean;
  isLocalLibrary?: boolean;
  episodeCount?: number | null;
  episodeRuntimeMin?: number | null;
  runtimeMinutes?: number | null;
  posterUrl?: string | null;
  reason?: string;
  tmdbId?: number | null;
}

export interface CatchUpEpisodeItem {
  seriesId: string;
  seriesTitle: string;
  seasonNumber: number;
  episodeNumber: number;
  episodeTitle?: string | null;
  newEpisodeCount: number;
  windowDays: 30 | 60;
  isAnime: boolean;
  isFavorite?: boolean;
  addedAt?: string | null;
  posterUrl?: string | null;
  latestSeason?: number | null;
  latestEpisode?: number | null;
  latestAddedUtc?: string | null;
}

export interface EveningFeedResponse {
  configured?: boolean;
  plugin_available?: boolean;
  fallback?: boolean;
  generatedAt?: string;
  presetId: string;
  availablePresets?: EveningPreset[];
  items: EveningRecommendationItem[];
  localLibraryPicks?: EveningRecommendationItem[];
  seerrDiscoveryPicks?: EveningRecommendationItem[];
  catchUpEpisodes: CatchUpEpisodeItem[];
  totalCandidates?: number;
  fromCache?: boolean;
  stale?: boolean;
}

export interface WeeklyDigestResponse {
  configured?: boolean;
  plugin_available?: boolean;
  fallback?: boolean;
  weekStart?: string;
  weekEnd?: string;
  generatedAt?: string;
  headline: string;
  summary: string;
  topPicks: EveningRecommendationItem[];
  catchUpHighlights: CatchUpEpisodeItem[];
  activityTier?: "active" | "moderate" | "low" | "dormant";
}

export interface CinemaNewsletterPrefs {
  configured?: boolean;
  plugin_available?: boolean;
  fallback?: boolean;
  includeWatchedOrInProgress: boolean;
  [key: string]: unknown;
}
