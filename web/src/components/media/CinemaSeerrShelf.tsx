// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { AlertTriangle, Film, Search, Sparkles } from "lucide-react";
import { ArtworkCard, HorizontalShelf } from "@faserf/addon-ui";
import {
  normalizeSeerrImageUrl,
  searchSeerrCatalog,
  type SeerrDiscoverItem,
  type SeerrRequestItem,
} from "../../media/cinemaApi";
import type { EveningRecommendationItem } from "../../media/cinemaRecommendationsTypes";

export interface CinemaSeerrShelfProps {
  title?: string;
  kind: "trending" | "movies" | "tv";
  items: SeerrDiscoverItem[];
  requests: SeerrRequestItem[];
  recommendedPicks?: EveningRecommendationItem[];
  error?: string | null;
  configured?: boolean | null;
  onKindChange: (kind: "trending" | "movies" | "tv") => void;
  onRequest: (item: SeerrDiscoverItem) => void;
}

export function CinemaSeerrShelf({
  title = "Explore & Requests",
  kind,
  items,
  requests,
  recommendedPicks = [],
  error = null,
  configured = null,
  onKindChange,
  onRequest,
}: CinemaSeerrShelfProps) {
  const [searchQuery, setSearchQuery] = useState("");
  const [searchItems, setSearchItems] = useState<SeerrDiscoverItem[] | null>(null);
  const [searchError, setSearchError] = useState<string | null>(null);
  const [searching, setSearching] = useState(false);

  const handleSeerrSearch = async (e: React.FormEvent) => {
    e.preventDefault();
    const term = searchQuery.trim();
    if (!term) {
      setSearchItems(null);
      setSearchError(null);
      return;
    }
    setSearching(true);
    setSearchError(null);
    try {
      const res = await searchSeerrCatalog(term);
      setSearchItems(res.results ?? []);
      if (res.configured === false) {
        setSearchError("Seerr is not configured on Media Hub.");
      }
    } catch (err) {
      setSearchItems([]);
      setSearchError(err instanceof Error ? err.message : "Seerr search failed.");
    } finally {
      setSearching(false);
    }
  };

  const activeError = searchError ?? error;
  const activeItems = searchItems ?? items;
  const showRecommended = searchItems === null && recommendedPicks.length > 0;

  return (
    <HorizontalShelf
      title={title}
      subtitle={requests.length > 0 ? `${requests.length} active requests · Seerr` : "Jellyseerr / Seerr Discovery"}
      headerAction={
        <div className="flex flex-wrap items-center gap-1.5">
          <form onSubmit={(e) => void handleSeerrSearch(e)} className="relative flex items-center gap-1">
            <Search className="pointer-events-none absolute left-2.5 h-3 w-3 text-[var(--faserf-text-muted)]" />
            <input
              type="search"
              value={searchQuery}
              onChange={(e) => {
                setSearchQuery(e.target.value);
                if (!e.target.value.trim()) {
                  setSearchItems(null);
                  setSearchError(null);
                }
              }}
              aria-label="Search Seerr"
              placeholder="Search Seerr…"
              className="w-32 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] py-1 pl-7 pr-2.5 text-[11px] text-[var(--faserf-text)] placeholder-[var(--faserf-text-subtle)] focus:border-[var(--faserf-accent)] focus:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] sm:w-40"
            />
            <button
              type="submit"
              disabled={searching}
              className="rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-2.5 py-1 text-[11px] font-semibold text-[var(--faserf-text)] disabled:opacity-50"
            >
              {searching ? "…" : "Go"}
            </button>
          </form>
          <div className="flex gap-1">
            {(["trending", "movies", "tv"] as const).map((k) => (
              <button
                key={k}
                type="button"
                onClick={() => {
                  setSearchItems(null);
                  setSearchError(null);
                  onKindChange(k);
                }}
                className={`rounded-full px-3 py-1 text-[11px] font-semibold capitalize ${
                  searchItems === null && kind === k
                    ? "bg-[var(--faserf-accent)] text-on-accent"
                    : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)]"
                }`}
              >
                {k}
              </button>
            ))}
          </div>
        </div>
      }
    >
      {activeError && (
        <div
          role="alert"
          className="flex w-full items-center gap-2 rounded-2xl border border-err/40 bg-err-soft p-3 text-xs text-err"
        >
          <AlertTriangle className="h-4 w-4 shrink-0" />
          <span>{activeError}</span>
        </div>
      )}
      {showRecommended &&
        recommendedPicks.map((rec) => {
          const providers = rec.streamingProviders ?? [];
          const badge = rec.matchPercent != null
            ? `${rec.matchPercent}%`
            : rec.bayesianRating != null
              ? `★ ${rec.bayesianRating.toFixed(1)}`
              : undefined;
          const asDiscover: SeerrDiscoverItem = {
            id: rec.tmdbId ?? Number(rec.id) ?? 0,
            media_type: rec.mediaType === "movie" ? "movie" : "tv",
            title: rec.title,
            poster_url: rec.posterUrl ?? undefined,
          };
          return (
            <div key={`sh-seerr-${rec.id}`} className="w-40 shrink-0 space-y-1.5">
              <ArtworkCard
                title={rec.title}
                subtitle={rec.reason || (rec.year ? String(rec.year) : rec.mediaType.toUpperCase())}
                artwork={rec.posterUrl ?? undefined}
                shape="square"
                badge={badge}
                fallbackIcon={<Sparkles className="h-5 w-5" />}
                onClick={() => onRequest(asDiscover)}
              />
              {providers.length > 0 && (
                <div className="flex flex-wrap gap-1">
                  {providers.slice(0, 2).map((prov) => (
                    <span
                      key={prov}
                      className="rounded-full bg-[var(--faserf-glass-surface-2)] px-2 py-0.5 text-[10px] font-medium text-[var(--faserf-text-muted)]"
                    >
                      {prov}
                    </span>
                  ))}
                </div>
              )}
              <button
                type="button"
                disabled={!asDiscover.id}
                onClick={() => onRequest(asDiscover)}
                className="w-full rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] py-1 text-[11px] font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)] disabled:opacity-50"
              >
                + Request
              </button>
            </div>
          );
        })}
      {!showRecommended && activeItems.length === 0 && !activeError ? (
        <div className="w-full rounded-2xl border border-dashed border-[var(--faserf-glass-border)] p-4 text-xs text-[var(--faserf-text-muted)]">
          {configured === false
            ? "Connect Jellyseerr / Overseerr to discover and request movies & shows."
            : searchItems !== null
              ? `No Seerr results for "${searchQuery.trim()}".`
              : "Connect Jellyseerr / Overseerr to discover and request movies & shows."}
        </div>
      ) : (
        activeItems.map((item) => {
          const poster = normalizeSeerrImageUrl(item.poster_url, item.posterPath, "w500")
            || normalizeSeerrImageUrl(item.backdrop_url, item.backdropPath, "w1280");
          const mType = String(item.media_type || item.mediaType || "movie");
          return (
            <div key={`${mType}-${item.id}`} className="w-40 shrink-0 space-y-1.5">
              <ArtworkCard
                title={item.title}
                subtitle={mType.toUpperCase()}
                artwork={poster}
                shape="square"
                badge={item.status && item.status >= 3 ? "Requested" : undefined}
                fallbackIcon={<Film className="h-5 w-5" />}
                onClick={() => onRequest({ ...item, media_type: mType })}
              />
              <button
                type="button"
                onClick={() => onRequest({ ...item, media_type: mType })}
                className="w-full rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] py-1 text-[11px] font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
              >
                + Request
              </button>
            </div>
          );
        })
      )}
    </HorizontalShelf>
  );
}
