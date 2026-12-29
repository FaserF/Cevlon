// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { AlertTriangle, Disc3, ExternalLink, ListPlus, Loader2, Play, Shuffle, Users, X } from "lucide-react";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import {
  deepLinkTracks,
  isCollectionKind,
  isSafeHttpUrl,
  joinSpotifyJamHybrid,
  resolveDeepLink,
  type ResolvedDeepLink,
  type SpotifyJamJoinResponse,
} from "../../media/deepLink";

export interface DeepLinkPreviewModalProps {
  rawUrl: string | null;
  onClose: () => void;
  onJoinedTogether?: (roomCode: string, res: SpotifyJamJoinResponse) => void;
}

/**
 * Non-autoplaying preview modal for Spotify, YouTube Music, `spotify.link`, and Jam/Blend invite links.
 * Playback or room joining only starts after explicit user interaction.
 */
export function DeepLinkPreviewModal({ rawUrl, onClose, onJoinedTogether }: DeepLinkPreviewModalProps) {
  const mp = useMediaPlayer();
  const [loading, setLoading] = useState(false);
  const [preview, setPreview] = useState<ResolvedDeepLink | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [joining, setJoining] = useState(false);
  const [joinedInfo, setJoinedInfo] = useState<SpotifyJamJoinResponse | null>(null);

  useEffect(() => {
    if (!rawUrl) {
      setPreview(null);
      setError(null);
      setJoinedInfo(null);
      return;
    }
    let cancelled = false;
    setLoading(true);
    setError(null);
    setPreview(null);
    setJoinedInfo(null);
    void resolveDeepLink(rawUrl)
      .then((res) => {
        if (!cancelled) setPreview(res);
      })
      .catch((err) => {
        if (!cancelled) setError(err instanceof Error ? err.message : "Could not resolve link.");
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [rawUrl]);

  useEffect(() => {
    if (!rawUrl) return;
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [rawUrl, onClose]);

  if (!rawUrl) return null;

  const tracks = preview ? deepLinkTracks(preview) : [];
  const isCollection = preview ? isCollectionKind(preview.kind) : false;
  const isSessionInvite = Boolean(preview?.is_session_invite);
  const providerLabel = preview
    ? `${preview.provider.replace(/_/g, " ").toUpperCase()} · ${preview.kind.replace(/_/g, " ").toUpperCase()}`
    : "";

  const handlePlayNow = () => {
    if (!tracks[0]) return;
    void mp.playTrack(tracks[0], tracks);
    onClose();
  };

  const handleShuffle = () => {
    if (tracks.length === 0) return;
    const shuffled = [...tracks].sort(() => Math.random() - 0.5);
    void mp.playTrack(shuffled[0], shuffled);
    onClose();
  };

  const handleAddToQueue = () => {
    for (const track of tracks) mp.enqueueTrack(track);
    onClose();
  };

  const handleJoinSession = async () => {
    if (!preview) return;
    setJoining(true);
    setError(null);
    try {
      const res = await joinSpotifyJamHybrid({
        session_id: preview.id,
        raw_url: rawUrl,
        title: preview.title,
        kind: preview.kind,
      });
      setJoinedInfo(res);
      onJoinedTogether?.(res.room_code, res);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Could not join Jam session.");
    } finally {
      setJoining(false);
    }
  };

  return (
    <div
      // @allow-inline-overlay — deep-link preview modal overlay scoped inside media hub
      className="fixed inset-0 z-50 grid place-items-center bg-black/60 p-4 backdrop-blur-md"
      role="dialog"
      aria-modal="true"
      aria-label="Music link preview"
      onClick={onClose}
    >
      <div
        className="w-full max-w-md space-y-4 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] p-5 text-[var(--faserf-text)] shadow-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">
            <h3 className="text-base font-bold">
              {isSessionInvite ? "Session Invite Preview" : "Link Preview"}
            </h3>
            <p className="truncate text-[11px] text-[var(--faserf-text-muted)]">{rawUrl}</p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close preview"
            className="rounded-full p-1.5 text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)]"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {loading && (
          <div className="flex items-center gap-2 rounded-2xl bg-[var(--faserf-glass-surface-2)] p-4 text-xs text-[var(--faserf-text-muted)]">
            <Loader2 className="h-4 w-4 faserf-nonlinear-spin text-[var(--faserf-accent)]" />
            <span>Resolving link metadata…</span>
          </div>
        )}

        {error && (
          <div role="alert" className="flex items-start gap-2 rounded-2xl border border-err/40 bg-err-soft p-3 text-xs text-err">
            <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
            <span>{error}</span>
          </div>
        )}

        {preview && !loading && (
          <div className="flex items-center gap-3.5 rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] p-3">
            {preview.artwork_url ? (
              <img src={preview.artwork_url} alt={preview.title} className="h-16 w-16 shrink-0 rounded-xl object-cover" />
            ) : (
              <div className="grid h-16 w-16 shrink-0 place-items-center rounded-xl bg-[color-mix(in_oklch,var(--faserf-accent)_18%,transparent)] text-[var(--faserf-accent)]">
                <Disc3 className="h-7 w-7" />
              </div>
            )}
            <div className="min-w-0 flex-1 space-y-0.5">
              <div className="text-[10px] font-bold tracking-wider text-[var(--faserf-accent)] uppercase">
                {providerLabel}
              </div>
              <div className="truncate text-sm font-bold">{preview.title}</div>
              {preview.artist && (
                <div className="truncate text-xs text-[var(--faserf-text-muted)]">{preview.artist}</div>
              )}
              {isCollection && tracks.length > 0 && (
                <div className="text-[11px] text-[var(--faserf-text-muted)]">
                  {tracks.length} track{tracks.length === 1 ? "" : "s"} ready
                </div>
              )}
            </div>
          </div>
        )}

        {joinedInfo && (
          <div role="status" className="rounded-2xl border border-ok/40 bg-ok-soft p-3 text-xs text-ok">
            Joined room <span className="font-mono font-bold">{joinedInfo.room_code}</span> (
            {joinedInfo.mode === "hybrid_connected" ? "Spotify Bridge + Together" : "Cevlon Together fallback"})
          </div>
        )}

        {preview && !loading && (
          <div className="flex flex-wrap gap-2 text-xs">
            {isSessionInvite ? (
              <button
                type="button"
                disabled={joining || Boolean(joinedInfo)}
                onClick={() => void handleJoinSession()}
                className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 py-2 font-semibold text-on-accent disabled:opacity-50"
              >
                <Users className="h-3.5 w-3.5" />
                {joining ? "Joining…" : joinedInfo ? "Joined" : "Join Jam / Together"}
              </button>
            ) : (
              <>
                <button
                  type="button"
                  onClick={handlePlayNow}
                  className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-full bg-[var(--faserf-accent)] px-4 py-2 font-semibold text-on-accent"
                >
                  <Play className="h-3.5 w-3.5" /> Play Now
                </button>
                {isCollection && tracks.length > 1 && (
                  <button
                    type="button"
                    onClick={handleShuffle}
                    className="inline-flex items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 py-2 font-semibold hover:bg-[var(--faserf-glass-surface-3)]"
                  >
                    <Shuffle className="h-3.5 w-3.5" /> Shuffle
                  </button>
                )}
                <button
                  type="button"
                  onClick={handleAddToQueue}
                  className="inline-flex items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 py-2 font-semibold hover:bg-[var(--faserf-glass-surface-3)]"
                >
                  <ListPlus className="h-3.5 w-3.5" /> Queue
                </button>
              </>
            )}
            {isSafeHttpUrl(preview.canonical_url) && (
              <a
                href={preview.canonical_url}
                target="_blank"
                rel="noopener noreferrer"
                className="inline-flex items-center gap-1 rounded-full border border-[var(--faserf-glass-border)] px-3 py-2 text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
              >
                <ExternalLink className="h-3.5 w-3.5" /> Open
              </a>
            )}
            <button
              type="button"
              onClick={onClose}
              className="rounded-full border border-[var(--faserf-glass-border)] px-3.5 py-2 font-medium text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
            >
              Dismiss
            </button>
          </div>
        )}

        {!preview && !loading && (
          <div className="flex justify-end">
            <button
              type="button"
              onClick={onClose}
              className="rounded-full border border-[var(--faserf-glass-border)] px-4 py-1.5 text-xs font-medium text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
            >
              Close
            </button>
          </div>
        )}
      </div>
    </div>
  );
}
