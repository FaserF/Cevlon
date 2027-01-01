// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { CouchGuestControllerShell, SmartAndroidJoinBanner, triggerCouchHaptic } from "@faserf/addon-ui";
import { apiUrl } from "../../lib/api";

interface SeatInfo {
  seatId: string;
  displayName: string;
  role: "host_stage" | "vip_controller" | "player_seat" | "spectator";
  connected: boolean;
  emoji?: string;
}

interface GuestRoomView {
  roomCode: string;
  gameId: string;
  interactionMode: "private_hand_or_move" | "vip_remote_and_spectator";
  seats: SeatInfo[];
  publicState: Record<string, unknown>;
  privateSeatState: Record<string, unknown>;
}

export interface CouchGuestControllerViewProps {
  roomCode: string;
  guestToken: string;
  apiBase?: string;
  ownerRepo?: string;
}

/** Zero-install smartphone Couch Controller mounted when `?nexscore_room=&guest_token=` is opened. */
export function CouchGuestControllerView({
  roomCode,
  guestToken,
  apiBase = "",
  ownerRepo = "FaserF/Cevlon",
}: CouchGuestControllerViewProps) {
  const [name, setName] = useState("");
  const [emoji, setEmoji] = useState("🎮");
  const [seat, setSeat] = useState<SeatInfo | null>(null);
  const [room, setRoom] = useState<GuestRoomView | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [connected, setConnected] = useState(false);

  const encCode = encodeURIComponent(roomCode.trim().toUpperCase());
  const encTok = encodeURIComponent(guestToken.trim());
  const nativeDeepLink = `faserf-app://nexscore?room=${encCode}&guest_token=${encTok}`;
  const latestApkUrl = `https://github.com/${ownerRepo}/releases/latest`;

  const resolveUrl = useCallback(
    (path: string) => (apiBase ? `${apiBase.replace(/\/$/, "")}${path}` : apiUrl(path)),
    [apiBase],
  );

  const fetchInfo = useCallback(async (seatId?: string) => {
    try {
      const sq = seatId ? `&seat_id=${encodeURIComponent(seatId)}` : "";
      const res = await fetch(resolveUrl(`/api/v1/nexscore/couch/rooms/${encCode}/guest-info?guest_token=${encTok}${sq}`));
      if (!res.ok) {
        setError(res.status === 401 ? "This room link expired or was rotated by the host." : "Room unavailable.");
        setConnected(false);
        return;
      }
      const data = (await res.json()) as GuestRoomView;
      setRoom(data);
      setConnected(true);
      setError(null);
    } catch {
      setConnected(false);
    }
  }, [resolveUrl, encCode, encTok]);

  useEffect(() => {
    void fetchInfo(seat?.seatId);
    const id = window.setInterval(() => void fetchInfo(seat?.seatId), 1500);
    return () => window.clearInterval(id);
  }, [fetchInfo, seat?.seatId]);

  const claimSeat = async () => {
    const sid = `web_${typeof crypto !== "undefined" && typeof crypto.randomUUID === "function" ? crypto.randomUUID().slice(0, 8) : Math.random().toString(36).slice(2, 9)}`;
    try {
      const res = await fetch(resolveUrl(`/api/v1/nexscore/couch/rooms/${encCode}/seat-claim?guest_token=${encTok}`), {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ seat_id: sid, display_name: name.trim() || "Guest", emoji }),
      });
      if (!res.ok) {
        setError("Could not claim seat in this room.");
        return;
      }
      const data = (await res.json()) as { seat: SeatInfo };
      triggerCouchHaptic(28);
      setSeat(data.seat);
      void fetchInfo(data.seat.seatId);
    } catch {
      setError("Network error while joining room.");
    }
  };

  const sendAction = async (actionType: string, payload: Record<string, unknown> = {}) => {
    if (!seat) return;
    triggerCouchHaptic(20);
    try {
      const res = await fetch(resolveUrl(`/api/v1/nexscore/couch/rooms/${encCode}/action?guest_token=${encTok}`), {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ seat_id: seat.seatId, action_type: actionType, payload }),
      });
      if (!res.ok && res.status === 403) setError("Spectator view is read-only.");
    } catch {
      setConnected(false);
    }
  };

  const banner = (
    <SmartAndroidJoinBanner nativeAppDeepLink={nativeDeepLink} latestAndroidApkUrl={latestApkUrl} />
  );

  if (!seat) {
    return (
      <CouchGuestControllerShell roomCode={roomCode} seatName="Join Room" role="player_seat" connected={connected} banner={banner}>
        <div className="space-y-3 rounded-2xl border border-border bg-surface p-4">
          <h2 className="text-base font-bold">Enter Your Couch Name</h2>
          {error && <p className="text-xs text-danger">{error}</p>}
          <input
            aria-label="Display name"
            value={name}
            onChange={(e) => setName(e.target.value)}
            placeholder="Your nickname..."
            className="w-full rounded-xl border border-border bg-bg px-3 py-2 text-sm text-text"
          />
          <div className="flex flex-wrap gap-1.5">
            {["🎮", "🔥", "⚡", "👑", "🍀", "🎲", "🦊", "🚀"].map((em) => (
              <button
                key={em}
                type="button"
                onClick={() => setEmoji(em)}
                className={`rounded-xl px-2.5 py-1.5 text-lg ${emoji === em ? "bg-accent-soft ring-1 ring-accent" : "bg-surface-2"}`}
              >
                {em}
              </button>
            ))}
          </div>
          <button
            type="button"
            onClick={() => void claimSeat()}
            className="w-full rounded-xl bg-accent py-2.5 text-sm font-bold text-on-accent"
          >
            Join Game
          </button>
        </div>
      </CouchGuestControllerShell>
    );
  }

  const myHand = Array.isArray(room?.privateSeatState?.myHand) ? (room?.privateSeatState.myHand as string[]) : [];
  const isVipRemote = room?.interactionMode === "vip_remote_and_spectator";
  const isReadOnlySpectator = seat.role === "spectator";

  return (
    <CouchGuestControllerShell roomCode={roomCode} seatName={seat.displayName} emoji={seat.emoji} role={seat.role} connected={connected} banner={banner}>
      {error && <div className="rounded-xl border border-danger/30 bg-danger-soft px-3 py-2 text-xs text-danger">{error}</div>}
      <div className="rounded-2xl border border-border bg-surface p-3.5 text-xs">
        <div className="font-semibold text-text">Active Game: {room?.gameId ?? "Lobby"}</div>
        <div className="text-text-muted">
          {isVipRemote
            ? isReadOnlySpectator
              ? "Live spectator view — follow the stage on the TV."
              : "VIP Remote — control prompts & scoreboard from your phone."
            : room?.privateSeatState?.isMyTurn
              ? "It's your turn! Tap a card or move below."
              : "Waiting for other players..."}
        </div>
      </div>

      {isVipRemote ? (
        isReadOnlySpectator ? (
          <div className="rounded-2xl border border-dashed border-border p-6 text-center text-xs text-text-muted">
            Eyes on the big screen! You&apos;ll see live updates here.
          </div>
        ) : (
          <div className="grid grid-cols-2 gap-2.5">
            <button type="button" onClick={() => void sendAction("next_card")} className="rounded-2xl bg-accent py-4 text-sm font-bold text-on-accent">Next Card</button>
            <button type="button" onClick={() => void sendAction("skip")} className="rounded-2xl bg-surface-2 py-4 text-sm font-bold text-text">Skip / Undo</button>
            <button type="button" onClick={() => void sendAction("score_plus")} className="rounded-2xl bg-ok-soft py-4 text-sm font-bold text-ok">+1 Point</button>
            <button type="button" onClick={() => void sendAction("buzz")} className="rounded-2xl bg-warn-soft py-4 text-sm font-bold text-warn">Buzz / Alert</button>
          </div>
        )
      ) : myHand.length > 0 ? (
        <div className="flex flex-wrap justify-center gap-2">
          {myHand.map((card, i) => (
            <button
              key={`${card}-${i}`}
              type="button"
              onClick={() => void sendAction("play_card", { card, index: i })}
              className="flex h-20 w-14 items-center justify-center rounded-xl border border-accent/60 bg-slate-50 text-sm font-black text-slate-900 shadow-lg active:scale-95"
            >
              {card}
            </button>
          ))}
        </div>
      ) : (
        <div className="grid grid-cols-2 gap-2.5">
          <button type="button" onClick={() => void sendAction("move_confirm")} className="col-span-2 rounded-2xl bg-accent py-4 text-sm font-bold text-on-accent">Confirm Move / Action</button>
          <button type="button" onClick={() => void sendAction("pass")} className="rounded-2xl bg-surface-2 py-3 text-xs font-semibold text-text">Pass</button>
          <button type="button" onClick={() => void sendAction("undo")} className="rounded-2xl bg-surface-2 py-3 text-xs font-semibold text-text">Undo</button>
        </div>
      )}
    </CouchGuestControllerShell>
  );
}
