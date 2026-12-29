// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useMemo, useRef, useState } from "react";
import { Users, X } from "lucide-react";
import { getOrCreateWebDeviceId } from "../../lib/handoffTypes";
import { computeDriftCorrection, estimateClockOffsetMs } from "../../media/togetherSync";
import type { RemoteJamSyncPayload } from "../../media/useWebHandoffAndJam";

interface TogetherRoomModalProps {
  open: boolean;
  onClose: () => void;
  trackId?: string;
  trackTitle?: string;
  trackArtist?: string;
  artworkUrl?: string;
  streamUrl?: string;
  queue?: Array<Record<string, unknown>>;
  positionSec?: number;
  isPlaying?: boolean;
  onRemoteSync?: (sync: RemoteJamSyncPayload) => void;
}

const REACTION_EMOJIS = ["🔥", "❤️", "🎉"] as const;

export function TogetherRoomModal({
  open,
  onClose,
  trackId = "",
  trackTitle = "",
  trackArtist = "",
  artworkUrl = "",
  streamUrl = "",
  queue = [],
  positionSec = 0,
  isPlaying = false,
  onRemoteSync,
}: TogetherRoomModalProps) {
  const clientId = useMemo(() => getOrCreateWebDeviceId(), []);
  const [roomId, setRoomId] = useState("");
  const [activeRoom, setActiveRoom] = useState("");
  const [peers, setPeers] = useState<string[]>([]);
  const [status, setStatus] = useState("Disconnected");
  const [syncHint, setSyncHint] = useState<string | null>(null);
  const [reactions, setReactions] = useState<string[]>([]);
  const wsRef = useRef<WebSocket | null>(null);
  const lastSendMsRef = useRef<number>(0);
  const onRemoteSyncRef = useRef(onRemoteSync);
  onRemoteSyncRef.current = onRemoteSync;

  const disconnect = () => {
    wsRef.current?.close();
    wsRef.current = null;
    setActiveRoom("");
    setPeers([]);
    setSyncHint(null);
    setReactions([]);
    setStatus("Disconnected");
  };

  useEffect(() => {
    return () => {
      wsRef.current?.close();
      wsRef.current = null;
    };
  }, []);

  if (!open) return null;

  const buildSyncFrame = () => ({
    action: "sync",
    type: "sync",
    track_id: trackId,
    track_title: trackTitle,
    track_artist: trackArtist,
    artwork_url: artworkUrl,
    track_uri: streamUrl,
    position_sec: positionSec,
    position_ms: Math.round(positionSec * 1000),
    playing: isPlaying,
    is_playing: isPlaying,
    queue,
  });

  const connect = (targetId: string) => {
    const clean = targetId.trim().toUpperCase() || `JAM-${Math.random().toString(36).slice(2, 8).toUpperCase()}`;
    disconnect();
    const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
    const wsUrl = `${proto}//${window.location.host}/api/ws/together/${encodeURIComponent(clean)}?client_id=${encodeURIComponent(clientId)}`;
    setStatus("Connecting…");
    try {
      const ws = new WebSocket(wsUrl);
      wsRef.current = ws;
      ws.onopen = () => {
        setActiveRoom(clean);
        setStatus("Connected");
        if (trackId) {
          lastSendMsRef.current = Date.now();
          ws.send(JSON.stringify(buildSyncFrame()));
        }
      };
      ws.onmessage = (ev) => {
        try {
          const msg = JSON.parse(String(ev.data)) as {
            type?: string;
            sender?: string;
            event?: { emoji?: string; user_id?: string };
            room?: {
              members?: string[];
              peers?: string[];
              participants?: string[];
              track_id?: string;
              track_title?: string;
              track_artist?: string;
              artwork_url?: string;
              track_uri?: string;
              position_sec?: number;
              position_ms?: number;
              playing?: boolean;
              is_playing?: boolean;
              queue?: Array<Record<string, unknown>>;
            };
            server_ts_ms?: number;
            position_ms?: number;
          };
          if (msg.type === "react" && msg.event?.emoji) {
            const label = `${msg.event.emoji} ${msg.event.user_id ?? ""}`.trim();
            setReactions((prev) => [label, ...prev].slice(0, 6));
            return;
          }
          const r = msg.room;
          const list = r?.members ?? r?.participants ?? r?.peers ?? [];
          if (Array.isArray(list)) setPeers(list);
          const remotePosSec =
            typeof r?.position_sec === "number"
              ? r.position_sec
              : typeof r?.position_ms === "number"
                ? r.position_ms / 1000
                : typeof msg.position_ms === "number"
                  ? msg.position_ms / 1000
                  : positionSec;
          if (r && msg.sender && msg.sender !== clientId) {
            const remotePlaying = Boolean(r.playing ?? r.is_playing ?? false);
            onRemoteSyncRef.current?.({
              trackId: r.track_id || undefined,
              title: r.track_title || undefined,
              artist: r.track_artist || undefined,
              artworkUrl: r.artwork_url || undefined,
              streamUrl: r.track_uri || undefined,
              positionSec: remotePosSec,
              isPlaying: remotePlaying,
              queue: Array.isArray(r.queue) ? r.queue : undefined,
            });
          }
          if (typeof msg.server_ts_ms === "number" && lastSendMsRef.current > 0) {
            const { offsetMs, rttMs } = estimateClockOffsetMs({
              clientSendMs: lastSendMsRef.current,
              serverTsMs: msg.server_ts_ms,
              clientRecvMs: Date.now(),
            });
            const driftMs = Math.round(remotePosSec * 1000) - Math.round(positionSec * 1000) + offsetMs;
            const correction = computeDriftCorrection(driftMs);
            setSyncHint(`RTT ${rttMs}ms · drift ${driftMs}ms${correction.shouldHardSeek ? " (seek)" : ` (${correction.playbackRate}x)`}`);
          }
        } catch {
          // ignore malformed frame
        }
      };
      ws.onerror = () => setStatus("Connection error");
      ws.onclose = () => {
        setStatus("Disconnected");
        setActiveRoom("");
      };
    } catch {
      setStatus("WebSocket unavailable");
    }
  };

  const broadcastSync = () => {
    lastSendMsRef.current = Date.now();
    wsRef.current?.send(JSON.stringify(buildSyncFrame()));
  };

  const sendReaction = (emoji: string) => {
    wsRef.current?.send(JSON.stringify({ action: "react", type: "react", emoji, user_id: clientId }));
  };

  return (
    // @allow-inline-overlay — room modal overlay scoped inside media player shell
    <div className="fixed inset-0 z-50 grid place-items-center bg-black/60 p-4 backdrop-blur-md">
      <div className="w-full max-w-md space-y-4 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] p-6 shadow-2xl">
        <div className="flex items-center justify-between">
          <h3 className="flex items-center gap-2 text-base font-bold text-[var(--faserf-text)]">
            <Users className="h-4 w-4 text-[var(--faserf-accent)]" /> Listen Together
          </h3>
          <button type="button" onClick={onClose} aria-label="Close" className="rounded-full p-1 text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]">
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="text-xs text-[var(--faserf-text-muted)]">
          Status: {status}{syncHint ? ` · ${syncHint}` : ""}
        </div>

        {!activeRoom ? (
          <div className="flex gap-2">
            <input
              value={roomId}
              onChange={(e) => setRoomId(e.target.value)}
              placeholder="Room code (blank to create)"
              className="flex-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)] px-4 py-2 text-xs text-[var(--faserf-text)]"
            />
            <button
              type="button"
              onClick={() => connect(roomId)}
              className="rounded-full bg-[var(--faserf-accent)] px-4 py-2 text-xs font-semibold text-on-accent"
            >
              Join / Create
            </button>
          </div>
        ) : (
          <div className="space-y-3 text-xs">
            <div className="rounded-2xl bg-[var(--faserf-glass-surface-2)] p-3">
              <div className="font-bold text-[var(--faserf-accent)]">Room: {activeRoom}</div>
              <div className="mt-1 text-[var(--faserf-text-muted)]">
                Peers ({peers.length}): {peers.length > 0 ? peers.join(", ") : "Waiting for friends…"}
              </div>
              {reactions.length > 0 && (
                <div className="mt-2 flex flex-wrap gap-1.5 text-[11px]">
                  {reactions.map((item, i) => (
                    <span key={`${item}-${i}`} className="rounded-full bg-[var(--faserf-bg)] px-2 py-0.5">{item}</span>
                  ))}
                </div>
              )}
            </div>
            <div className="flex items-center gap-2">
              {REACTION_EMOJIS.map((emoji) => (
                <button
                  key={emoji}
                  type="button"
                  onClick={() => sendReaction(emoji)}
                  aria-label={`React ${emoji}`}
                  className="rounded-full border border-[var(--faserf-glass-border)] px-3 py-1.5 hover:bg-[var(--faserf-glass-surface-2)]"
                >
                  {emoji}
                </button>
              ))}
            </div>
            <div className="flex gap-2">
              <button
                type="button"
                onClick={broadcastSync}
                className="flex-1 rounded-full bg-[var(--faserf-accent)] py-2 font-semibold text-on-accent"
              >
                Sync Current Track
              </button>
              <button
                type="button"
                onClick={disconnect}
                className="rounded-full border border-[var(--faserf-glass-border)] px-4 py-2 font-semibold text-[var(--faserf-text)]"
              >
                Leave
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
