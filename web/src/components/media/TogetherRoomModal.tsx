// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, useState } from "react";
import { Users, X } from "lucide-react";
import { computeDriftCorrection, estimateClockOffsetMs } from "../../media/togetherSync";
import { getOrCreateWebDeviceId } from "../../lib/handoffTypes";
import { buildWsUrl } from "../../lib/handoffBusHelpers";

export interface TogetherRemoteRoomState {
  room_id: string;
  track_id?: string;
  track_title?: string;
  track_artist?: string;
  artwork_url?: string;
  position_ms?: number;
  position_sec?: number;
  is_playing?: boolean;
  playing?: boolean;
  members?: string[];
  participants?: string[];
  participant_count?: number;
  server_ts_ms?: number;
}

interface TogetherRoomModalProps {
  open: boolean;
  onClose: () => void;
  trackId?: string;
  trackTitle?: string;
  trackArtist?: string;
  artworkUrl?: string;
  positionSec?: number;
  isPlaying?: boolean;
  initialRoomCode?: string;
  onRemoteSync?: (room: TogetherRemoteRoomState) => void;
}

export function TogetherRoomModal({
  open,
  onClose,
  trackId = "",
  trackTitle = "",
  trackArtist = "",
  artworkUrl = "",
  positionSec = 0,
  isPlaying = false,
  initialRoomCode = "",
  onRemoteSync,
}: TogetherRoomModalProps) {
  const [roomId, setRoomId] = useState(initialRoomCode);
  const [activeRoom, setActiveRoom] = useState("");
  const [peers, setPeers] = useState<string[]>([]);
  const [lastReaction, setLastReaction] = useState<string>("");
  const [status, setStatus] = useState("Disconnected");
  const [syncHint, setSyncHint] = useState<string | null>(null);
  const wsRef = useRef<WebSocket | null>(null);
  const lastSendMsRef = useRef<number>(0);
  const clientIdRef = useRef<string>(getOrCreateWebDeviceId());
  const remoteSyncRef = useRef(onRemoteSync);
  remoteSyncRef.current = onRemoteSync;
  const lastSentSigRef = useRef<string>("");
  const dialogRef = useRef<HTMLDivElement>(null);
  const liveRef = useRef({ trackId, trackTitle, trackArtist, artworkUrl, positionSec, isPlaying });
  liveRef.current = { trackId, trackTitle, trackArtist, artworkUrl, positionSec, isPlaying };

  useEffect(() => {
    if (!open) return;
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    dialogRef.current?.focus();
    return () => window.removeEventListener("keydown", onKey);
  }, [open, onClose]);

  const disconnect = () => {
    wsRef.current?.close();
    wsRef.current = null;
    lastSentSigRef.current = "";
    setActiveRoom("");
    setPeers([]);
    setLastReaction("");
    setSyncHint(null);
    setStatus("Disconnected");
  };

  useEffect(() => {
    if (!open) disconnect();
  }, [open]);

  useEffect(() => {
    return () => {
      wsRef.current?.close();
      wsRef.current = null;
      lastSentSigRef.current = "";
    };
  }, []);

  useEffect(() => {
    if (!activeRoom || wsRef.current?.readyState !== WebSocket.OPEN) return;
    const sig = `${trackId}|${isPlaying ? 1 : 0}|${Math.round(positionSec / 2)}`;
    if (sig === lastSentSigRef.current) return;
    lastSentSigRef.current = sig;
    lastSendMsRef.current = Date.now();
    wsRef.current.send(
      JSON.stringify({
        action: "sync",
        type: "sync",
        track_id: trackId,
        track_title: trackTitle,
        track_artist: trackArtist,
        artwork_url: artworkUrl,
        position_sec: positionSec,
        position_ms: Math.round(positionSec * 1000),
        playing: isPlaying,
        is_playing: isPlaying,
      }),
    );
  }, [activeRoom, artworkUrl, isPlaying, positionSec, trackArtist, trackId, trackTitle]);

  if (!open) return null;

  const connect = (targetId: string) => {
    const clean = targetId.trim().toUpperCase() || Math.random().toString(36).slice(2, 8).toUpperCase();
    disconnect();
    const wsUrl = buildWsUrl(`/api/ws/together/${encodeURIComponent(clean)}?client_id=${encodeURIComponent(clientIdRef.current)}`);
    if (!wsUrl) { setStatus("WebSocket unavailable"); return; }
    setStatus("Connecting…");
    try {
      const ws = new WebSocket(wsUrl);
      wsRef.current = ws;
      ws.onopen = () => {
        if (wsRef.current !== ws) return;
        const s = liveRef.current;
        setActiveRoom(clean);
        setStatus("Connected");
        lastSentSigRef.current = `${s.trackId}|${s.isPlaying ? 1 : 0}|${Math.round(s.positionSec / 2)}`;
        lastSendMsRef.current = Date.now();
        ws.send(
          JSON.stringify({
            action: "sync",
            type: "sync",
            track_id: s.trackId,
            track_title: s.trackTitle,
            track_artist: s.trackArtist,
            artwork_url: s.artworkUrl,
            position_sec: s.positionSec,
            position_ms: Math.round(s.positionSec * 1000),
            playing: s.isPlaying,
            is_playing: s.isPlaying,
          }),
        );
      };
      ws.onmessage = (ev) => {
        if (wsRef.current !== ws) return;
        try {
          const msg = JSON.parse(String(ev.data)) as {
            type?: string;
            sender?: string;
            room?: TogetherRemoteRoomState;
            event?: { emoji?: string };
          };
          if (msg.type === "react" && msg.event?.emoji) {
            setLastReaction(msg.event.emoji);
            return;
          }
          const room = msg.room;
          if (!room) return;
          const list = room.members ?? room.participants ?? [];
          if (Array.isArray(list)) setPeers(list);
          if (msg.type === "sync" && msg.sender !== clientIdRef.current) {
            const targetMs = typeof room.position_ms === "number" ? room.position_ms : Math.round(Number(room.position_sec ?? 0) * 1000);
            if (typeof room.server_ts_ms === "number" && lastSendMsRef.current > 0) {
              const { offsetMs, rttMs } = estimateClockOffsetMs({
                clientSendMs: lastSendMsRef.current,
                serverTsMs: room.server_ts_ms,
                clientRecvMs: Date.now(),
              });
              if (rttMs >= 0 && rttMs < 5_000) {
                const driftMs = targetMs - Math.round(liveRef.current.positionSec * 1000) + offsetMs;
                const correction = computeDriftCorrection(driftMs);
                setSyncHint(`RTT ${rttMs}ms · drift ${driftMs}ms${correction.shouldHardSeek ? " (seek)" : ` (${correction.playbackRate}x)`}`);
              }
            }
            const syncedPosSec = typeof room.position_sec === "number" ? room.position_sec : targetMs / 1000;
            const syncedPlaying = typeof room.is_playing === "boolean" ? room.is_playing : Boolean(room.playing);
            const syncedTrack = String(room.track_id ?? liveRef.current.trackId ?? "");
            lastSentSigRef.current = `${syncedTrack}|${syncedPlaying ? 1 : 0}|${Math.round(syncedPosSec / 2)}`;
            remoteSyncRef.current?.(room);
          }
        } catch {
          // ignore malformed frame
        }
      };
      ws.onerror = () => { if (wsRef.current === ws) setStatus("Connection error"); };
      ws.onclose = () => {
        if (wsRef.current !== ws) return;
        wsRef.current = null;
        lastSentSigRef.current = "";
        setPeers([]);
        setSyncHint(null);
        setStatus("Disconnected");
        setActiveRoom("");
      };
    } catch {
      setStatus("WebSocket unavailable");
    }
  };

  const broadcastSync = () => {
    const ws = wsRef.current;
    if (!ws || ws.readyState !== WebSocket.OPEN) return;
    lastSendMsRef.current = Date.now();
    ws.send(
      JSON.stringify({
        action: "sync",
        type: "sync",
        track_id: trackId,
        track_title: trackTitle,
        track_artist: trackArtist,
        artwork_url: artworkUrl,
        position_sec: positionSec,
        position_ms: Math.round(positionSec * 1000),
        playing: isPlaying,
        is_playing: isPlaying,
      }),
    );
  };

  const sendReaction = (emoji: string) => {
    const ws = wsRef.current;
    if (!ws || ws.readyState !== WebSocket.OPEN) return;
    ws.send(JSON.stringify({ action: "react", user_id: clientIdRef.current, emoji }));
  };

  return (
    // @allow-inline-overlay — room modal overlay scoped inside media player shell
    <div
      className="fixed inset-0 z-50 grid place-items-center bg-black/60 p-4 backdrop-blur-md"
      onClick={(e) => { if (e.target === e.currentTarget) onClose(); }}
    >
      <div
        ref={dialogRef}
        role="dialog"
        aria-modal="true"
        aria-label="Listen Together"
        tabIndex={-1}
        className="w-full max-w-md space-y-4 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] p-6 shadow-2xl focus:outline-none"
      >
        <div className="flex items-center justify-between">
          <h3 className="flex items-center gap-2 text-base font-bold text-[var(--faserf-text)]">
            <Users className="h-4 w-4 text-[var(--faserf-accent)]" /> Listen Together
          </h3>
          <button type="button" onClick={onClose} aria-label="Close" className="rounded-full p-1 text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]">
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="text-xs text-[var(--faserf-text-muted)]">
          Status: {status}{syncHint ? ` · ${syncHint}` : ""}{lastReaction ? ` · ${lastReaction}` : ""}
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
            </div>
            <div className="flex items-center justify-center gap-2">
              {["🔥", "❤️", "🎵", "👏"].map((em) => (
                <button key={em} type="button" onClick={() => sendReaction(em)} className="rounded-full bg-[var(--faserf-glass-surface-2)] px-3 py-1 text-base">
                  {em}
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
