// SPDX-License-Identifier: GPL-3.0-only
import { AnimatePresence, motion } from "framer-motion";
import { Play, SkipForward, X } from "lucide-react";

export interface UpNextItemMeta {
  id: string;
  title: string;
  subtitle?: string;
  badge?: string;
  overview?: string;
  backdropUrl?: string;
  durationLabel?: string;
}

export interface NetflixUpNextOverlayProps {
  visible: boolean;
  item: UpNextItemMeta | null;
  countdownSec: number;
  countdownProgress: number; // 0..1
  onPlayNow: () => void;
  onWatchCredits: () => void;
}

export function NetflixUpNextOverlay({
  visible,
  item,
  countdownSec,
  countdownProgress,
  onPlayNow,
  onWatchCredits,
}: NetflixUpNextOverlayProps) {
  const radius = 18;
  const circumference = 2 * Math.PI * radius;
  const dashOffset = circumference * (1 - Math.max(0, Math.min(1, countdownProgress)));

  return (
    <AnimatePresence>
      {visible && item && (
        <motion.div
          key={item.id}
          initial={{ opacity: 0 }}
          animate={{ opacity: 1 }}
          exit={{ opacity: 0 }}
          transition={{ duration: 0.3, ease: [0.22, 1, 0.36, 1] }}
          className="absolute inset-0 z-20 overflow-hidden rounded-xl bg-slate-950/92"
          data-testid="netflix-up-next-overlay"
        >
          {item.backdropUrl && (
            <img
              src={item.backdropUrl}
              alt=""
              aria-hidden="true"
              className="absolute inset-0 h-full w-full object-cover opacity-35 blur-md scale-105"
            />
          )}
          <div className="absolute inset-0 bg-gradient-to-tr from-slate-950/95 via-slate-950/75 to-slate-900/50" />

          <div className="relative z-10 flex h-full flex-col justify-end gap-4 p-5 sm:flex-row sm:items-end sm:justify-between sm:p-7">
            <motion.div
              initial={{ opacity: 0, y: 18 }}
              animate={{ opacity: 1, y: 0 }}
              transition={{ delay: 0.08, type: "spring", stiffness: 260, damping: 24 }}
              className="max-w-lg space-y-2"
            >
              <div className="inline-flex items-center gap-2 text-xs font-bold uppercase tracking-wider text-sky-300">
                <span>Up Next</span>
                {item.badge && (
                  <span className="rounded bg-white/15 px-1.5 py-0.5 text-[10px] text-white">{item.badge}</span>
                )}
                {item.durationLabel && <span className="text-slate-300 font-medium">{item.durationLabel}</span>}
              </div>
              <h3 className="text-xl sm:text-2xl font-bold tracking-tight text-white">{item.title}</h3>
              {item.subtitle && <p className="text-xs font-medium text-slate-300">{item.subtitle}</p>}
              {item.overview && <p className="line-clamp-2 text-xs text-slate-200/85">{item.overview}</p>}

              <div className="flex flex-wrap items-center gap-2.5 pt-2">
                <button
                  type="button"
                  data-testid="up-next-play-now"
                  onClick={onPlayNow}
                  className="inline-flex items-center gap-2 rounded-full bg-white px-5 py-2.5 text-sm font-bold text-slate-950 shadow-lg hover:scale-[1.03] active:scale-[0.98] transition-transform"
                >
                  <svg className="h-5 w-5 -rotate-90" viewBox="0 0 44 44" aria-hidden="true">
                    <circle cx="22" cy="22" r={radius} fill="none" stroke="rgba(15,23,42,0.18)" strokeWidth="3.5" />
                    <circle
                      cx="22"
                      cy="22"
                      r={radius}
                      fill="none"
                      stroke="var(--faserf-accent)"
                      strokeWidth="3.5"
                      strokeLinecap="round"
                      strokeDasharray={circumference}
                      strokeDashoffset={dashOffset}
                    />
                  </svg>
                  <Play className="h-4 w-4 fill-current" aria-hidden="true" />
                  <span>Play Next ({countdownSec}s)</span>
                </button>
                <button
                  type="button"
                  data-testid="up-next-watch-credits"
                  onClick={onWatchCredits}
                  className="inline-flex items-center gap-1.5 rounded-full border border-white/25 bg-white/10 px-4 py-2.5 text-sm font-semibold text-white backdrop-blur-md hover:bg-white/20 transition-colors"
                >
                  <X className="h-4 w-4" aria-hidden="true" />
                  Watch Credits
                </button>
              </div>
            </motion.div>

            {item.backdropUrl && (
              <motion.img
                initial={{ opacity: 0, scale: 0.94 }}
                animate={{ opacity: 1, scale: 1 }}
                transition={{ delay: 0.1, duration: 0.28 }}
                src={item.backdropUrl}
                alt={item.title}
                className="hidden sm:block h-32 w-56 rounded-xl border border-white/20 object-cover shadow-2xl"
              />
            )}
          </div>
        </motion.div>
      )}
    </AnimatePresence>
  );
}

export function SkipMarkerPill({
  label,
  onSkip,
}: {
  label: string | null;
  onSkip: () => void;
}) {
  return (
    <AnimatePresence>
      {label && (
        <motion.button
          key={label}
          type="button"
          data-testid="skip-marker-pill"
          initial={{ opacity: 0, y: 12, scale: 0.94 }}
          animate={{ opacity: 1, y: 0, scale: 1 }}
          exit={{ opacity: 0, y: 8, scale: 0.94 }}
          transition={{ type: "spring", stiffness: 360, damping: 26 }}
          onClick={onSkip}
          className="absolute bottom-14 right-4 z-30 inline-flex items-center gap-1.5 rounded-full border border-white/30 bg-white px-4 py-2 text-xs font-bold text-slate-950 shadow-xl hover:scale-105 transition-transform"
        >
          <SkipForward className="h-3.5 w-3.5" aria-hidden="true" />
          {label}
        </motion.button>
      )}
    </AnimatePresence>
  );
}

export function EpisodeTitleCard({
  visible,
  badge,
  title,
  subtitle,
}: {
  visible: boolean;
  badge?: string;
  title: string;
  subtitle?: string;
}) {
  return (
    <AnimatePresence>
      {visible && (
        <motion.div
          key={title}
          initial={{ opacity: 0, y: -12 }}
          animate={{ opacity: 1, y: 0 }}
          exit={{ opacity: 0, y: -8 }}
          transition={{ duration: 0.35, ease: [0.22, 1, 0.36, 1] }}
          className="pointer-events-none absolute top-4 left-4 z-30 max-w-sm rounded-2xl border border-white/15 bg-black/60 px-4 py-2.5 text-white backdrop-blur-md shadow-lg"
          data-testid="episode-title-card"
        >
          {badge && <p className="text-[10px] font-bold uppercase tracking-widest text-sky-300">{badge}</p>}
          <p className="text-sm font-bold leading-snug">{title}</p>
          {subtitle && <p className="text-[11px] text-slate-300">{subtitle}</p>}
        </motion.div>
      )}
    </AnimatePresence>
  );
}
