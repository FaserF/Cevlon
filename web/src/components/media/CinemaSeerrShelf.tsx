// SPDX-License-Identifier: GPL-3.0-only
import { Film, Sparkles } from "lucide-react";
import { ArtworkCard, HorizontalShelf } from "@faserf/addon-ui";
import type { SeerrDiscoverItem, SeerrRequestItem } from "../../media/cinemaApi";
import type { EveningRecommendationItem } from "../../media/cinemaRecommendationsTypes";

export interface CinemaSeerrShelfProps {
  title?: string;
  kind: "trending" | "movies" | "tv";
  items: SeerrDiscoverItem[];
  requests: SeerrRequestItem[];
  recommendedPicks?: EveningRecommendationItem[];
  onKindChange: (kind: "trending" | "movies" | "tv") => void;
  onRequest: (item: SeerrDiscoverItem) => void;
}

export function CinemaSeerrShelf({
  title = "Explore & Requests",
  kind,
  items,
  requests,
  recommendedPicks = [],
  onKindChange,
  onRequest,
}: CinemaSeerrShelfProps) {
  const showRecommended = recommendedPicks.length > 0;
  return (
    <HorizontalShelf
      title={title}
      subtitle={requests.length > 0 ? `${requests.length} active requests · Seerr` : "Jellyseerr / Seerr Discovery"}
      headerAction={
        <div className="flex gap-1">
          {(["trending", "movies", "tv"] as const).map((k) => (
            <button
              key={k}
              type="button"
              onClick={() => onKindChange(k)}
              className={`rounded-full px-3 py-1 text-[11px] font-semibold capitalize ${
                kind === k
                  ? "bg-[var(--faserf-accent)] text-on-accent"
                  : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)]"
              }`}
            >
              {k}
            </button>
          ))}
        </div>
      }
    >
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
      {!showRecommended && items.length === 0 ? (
        <div className="w-full rounded-2xl border border-dashed border-[var(--faserf-glass-border)] p-4 text-xs text-[var(--faserf-text-muted)]">
          Connect Jellyseerr / Overseerr to discover and request movies &amp; shows.
        </div>
      ) : (
        items.map((item) => (
          <div key={`${item.media_type}-${item.id}`} className="w-40 shrink-0 space-y-1.5">
            <ArtworkCard
              title={item.title}
              subtitle={item.media_type.toUpperCase()}
              artwork={item.poster_url || item.backdrop_url}
              shape="square"
              badge={item.status && item.status >= 3 ? "Requested" : undefined}
              fallbackIcon={<Film className="h-5 w-5" />}
              onClick={() => onRequest(item)}
            />
            <button
              type="button"
              onClick={() => onRequest(item)}
              className="w-full rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] py-1 text-[11px] font-semibold text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
            >
              + Request
            </button>
          </div>
        ))
      )}
    </HorizontalShelf>
  );
}
