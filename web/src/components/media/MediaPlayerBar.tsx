import { useEffect, useState } from "react";
import { motion } from "framer-motion";
import { Cast, Heart, ListMusic, PlaySquare, Sliders, Tv, Volume2, VolumeX } from "lucide-react";
import { FloatingMiniPlayer } from "@faserf/addon-ui";
import { useMediaPlaybackTime, useMediaPlayer } from "../../media/MediaPlayerContext";
import { sendTvRemoteCommand } from "../../lib/ecosystemApi";
import { controlHandoff, fetchHandoffTargets, type HandoffControlAction } from "../../lib/handoffApi";
import { FloatingRemoteDrawer } from "../remote/FloatingRemoteDrawer";

const HANDOFF_CMD_MAP: Record<string, HandoffControlAction> = {
  play: "play",
  pause: "pause",
  stop: "stop",
  next: "next",
  previous: "previous",
  media_play: "play",
  media_pause: "pause",
  media_stop: "stop",
  media_next: "next",
  media_previous: "previous",
};

export function MediaPlayerBar({ variant = "pill" }: { variant?: "pill" | "bar" }) {
  const mp = useMediaPlayer();
  const { positionSec, durationSec } = useMediaPlaybackTime();
  const [remoteOpen, setRemoteOpen] = useState(false);
  const [tvEntity, setTvEntity] = useState("remote.living_room_tv");
  const [handoffTargetId, setHandoffTargetId] = useState("");

  useEffect(() => {
    if (!remoteOpen) return;
    let cancelled = false;
    void fetchHandoffTargets()
      .then((res) => {
        if (cancelled || !res?.targets?.length) return;
        const tv =
          res.targets.find((t) => (t.device_type || "").toLowerCase().includes("tv") && t.online !== false) ??
          res.targets.find((t) => (t.device_type || "").toLowerCase().includes("tv")) ??
          res.targets.find((t) => t.online !== false) ??
          res.targets[0];
        if (!tv) return;
        if (tv.id) setHandoffTargetId(tv.id);
        const maybeEntity = typeof tv.active_state?.entity_id === "string" ? tv.active_state.entity_id : "";
        if (maybeEntity) setTvEntity(maybeEntity);
      })
      .catch(() => undefined);
    return () => {
      cancelled = true;
    };
  }, [remoteOpen]);

  if (!mp.currentTrack) return null;

  const isLiked = mp.likedIds.has(mp.currentTrack.id);
  const isRadio = mp.currentTrack.type === "radio";
  const progressRatio = isRadio ? 0 : durationSec > 0 ? positionSec / durationSec : 0;
  const glowColor = mp.artworkPalette?.vibrant || mp.artworkPalette?.dominant || "";

  return (
    <motion.div
      key={mp.currentTrack.id}
      initial={{ opacity: 0.85, y: 3 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.24, ease: [0.22, 1, 0.36, 1] }}
      style={glowColor ? { boxShadow: `0 0 28px -8px ${glowColor}` } : undefined}
      className="rounded-full"
    >
    <FloatingMiniPlayer
      dataTestId="media-player-bar"
      variant={variant}
      title={mp.currentTrack.title}
      subtitle={mp.currentTrack.artist}
      artwork={mp.currentTrack.artwork}
      isPlaying={mp.isPlaying}
      isLive={isRadio}
      progressRatio={progressRatio}
      onExpand={() => mp.setImmersiveOpen(true)}
      onTogglePlayPause={mp.togglePlayPause}
      onPrevious={mp.prevTrack}
      onNext={mp.nextTrack}
      trailingActions={
        <>
          <button
            type="button"
            aria-label="Toggle like"
            onClick={() => void mp.toggleLike(mp.currentTrack!)}
            className={`grid min-h-[44px] min-w-[44px] place-items-center rounded-full transition hover:bg-[var(--faserf-glass-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] ${
              isLiked ? "text-err" : "text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
            }`}
          >
            <Heart className="h-4 w-4" fill={isLiked ? "currentColor" : "none"} />
          </button>
          {!isRadio && (
            <button
              type="button"
              aria-label="Switch to Video"
              title="Switch to Video at current timestamp"
              onClick={() => mp.switchToVideoAt(positionSec)}
              className={`${variant === "pill" ? "hidden md:grid" : "grid"} min-h-[44px] min-w-[44px] place-items-center rounded-full text-[var(--faserf-text-muted)] transition hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-accent)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]`}
            >
              <PlaySquare className="h-4 w-4" />
            </button>
          )}
          <button
            type="button"
            aria-label="Open Audio Lab"
            onClick={() => mp.openDrawer("audiolab")}
            className={`${variant === "pill" ? "hidden md:grid" : "grid"} min-h-[44px] min-w-[44px] place-items-center rounded-full text-[var(--faserf-text-muted)] transition hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]`}
          >
            <Sliders className="h-4 w-4" />
          </button>
          <button
            type="button"
            aria-label="Open Queue"
            onClick={() => mp.openDrawer("queue")}
            className={`${variant === "pill" ? "hidden md:grid" : "grid"} min-h-[44px] min-w-[44px] place-items-center rounded-full text-[var(--faserf-text-muted)] transition hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]`}
          >
            <ListMusic className="h-4 w-4" />
          </button>
          <button
            type="button"
            aria-label="Open Quick Remote"
            onClick={() => setRemoteOpen(true)}
            className={`${variant === "pill" ? "hidden md:grid" : "grid"} min-h-[44px] min-w-[44px] place-items-center rounded-full text-[var(--faserf-text-muted)] transition hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]`}
          >
            <Tv className="h-4 w-4" />
          </button>
          <button
            type="button"
            aria-label="Cast"
            onClick={() => mp.setCastModalOpen(true)}
            className={`${variant === "pill" ? "hidden md:grid" : "grid"} min-h-[44px] min-w-[44px] place-items-center rounded-full text-[var(--faserf-text-muted)] transition hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]`}
          >
            <Cast className="h-4 w-4" />
          </button>
          <button
            type="button"
            aria-label={mp.muted ? "Unmute" : "Mute"}
            onClick={mp.toggleMute}
            className={`${variant === "pill" ? "hidden md:grid" : "grid"} min-h-[44px] min-w-[44px] place-items-center rounded-full text-[var(--faserf-text-muted)] transition hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]`}
          >
            {mp.muted || mp.volume === 0 ? <VolumeX className="h-4 w-4" /> : <Volume2 className="h-4 w-4" />}
          </button>
          <input
            aria-label="Volume"
            type="range"
            min={0}
            max={1}
            step={0.02}
            value={mp.muted ? 0 : mp.volume}
            onChange={(e) => mp.setVolume(Number(e.target.value))}
            className={`${variant === "pill" ? "hidden md:block" : "block"} h-1 w-20 cursor-pointer accent-[var(--faserf-accent)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]`}
          />
        </>
      }
    />
    <FloatingRemoteDrawer
      open={remoteOpen}
      onClose={() => setRemoteOpen(false)}
      tvEntity={tvEntity}
      onChangeTvEntity={setTvEntity}
      onTvCommand={(command) => {
        const mapped = HANDOFF_CMD_MAP[command.toLowerCase()];
        if (mapped && handoffTargetId) {
          void controlHandoff(handoffTargetId, mapped).then((r) => {
            if (!r.ok) void sendTvRemoteCommand(command, tvEntity).catch(() => undefined);
          });
          return;
        }
        void sendTvRemoteCommand(command, tvEntity).catch(() => undefined);
      }}
    />
    </motion.div>
  );
}
