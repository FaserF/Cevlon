// SPDX-License-Identifier: GPL-3.0-only
import { useMemo } from "react";
import { encodeQrMatrix } from "@faserf/addon-ui";
import {
  Check, Copy, RefreshCw, Trash2, UserCheck, UserMinus, UserX, Users,
} from "lucide-react";
import {
  PERMISSION_META,
  type SharedSessionPermissions,
  type SharedSessionState,
} from "../../lib/sharedSessionTypes";

const QUICK_PERM_KEYS: Array<keyof SharedSessionPermissions> = [
  "queueAdd",
  "queueRemoveOwn",
  "playbackPlayPause",
  "playbackSkip",
];

export function SessionHostActivePanel({
  session,
  shareUrl,
  busy,
  copied,
  onCopy,
  onRotate,
  onEnd,
  onApprove,
  onKick,
  onToggleGuestPerm,
}: {
  session: SharedSessionState;
  shareUrl: string;
  busy: boolean;
  copied: boolean;
  onCopy: () => void;
  onRotate: () => void;
  onEnd: () => void;
  onApprove: (participantId: string, approve: boolean) => void;
  onKick: (participantId: string) => void;
  onToggleGuestPerm: (participantId: string, key: keyof SharedSessionPermissions, next: boolean) => void;
}) {
  const qrMatrix = useMemo(() => (shareUrl ? encodeQrMatrix(shareUrl) : []), [shareUrl]);
  const qrQuiet = 4;
  const qrTotal = qrMatrix.length + qrQuiet * 2;
  const pendingGuests = session.participants.filter((p) => p.status === "pending");
  const activeGuests = session.participants.filter((p) => p.status === "active" && p.role !== "host");

  return (
    <div className="space-y-4">
      <div className="flex flex-col gap-3 rounded-2xl border border-border bg-surface/70 p-4 sm:flex-row sm:items-center">
        <div className="shrink-0 self-center rounded-2xl border border-border bg-white p-2 sm:self-auto" aria-label="Session QR code preview">
          {qrMatrix.length > 0 && (
            <svg
              viewBox={`0 0 ${qrTotal} ${qrTotal}`}
              className="h-28 w-28"
              role="img"
              aria-label="QR code"
              shapeRendering="crispEdges"
              data-qr-iso="true"
            >
              <rect width={qrTotal} height={qrTotal} fill="#ffffff" />
              {qrMatrix.map((row, y) =>
                row.map((on, x) =>
                  on ? (
                    <rect
                      key={`${x}-${y}`}
                      x={x + qrQuiet}
                      y={y + qrQuiet}
                      width={1}
                      height={1}
                      fill="#0f172a"
                    />
                  ) : null,
                ),
              )}
            </svg>
          )}
        </div>
        <div className="min-w-0 flex-1 space-y-2.5">
          <div className="text-xs font-medium text-text-muted">Guest Share Link (No Login Required)</div>
          <div className="flex items-center gap-2">
            <input
              readOnly
              aria-label="Share URL"
              value={shareUrl}
              className="min-w-0 flex-1 rounded-xl border border-border bg-bg px-3 py-2 font-mono text-xs text-text"
            />
            <button
              type="button"
              onClick={onCopy}
              className="inline-flex shrink-0 items-center gap-1.5 rounded-xl bg-[var(--faserf-accent)] px-3 py-2 text-xs font-semibold text-on-accent"
            >
              {copied ? <Check className="h-3.5 w-3.5" aria-hidden="true" /> : <Copy className="h-3.5 w-3.5" aria-hidden="true" />}
              {copied ? "Copied" : "Copy Link"}
            </button>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              disabled={busy}
              onClick={onRotate}
              className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg px-3 py-1.5 text-xs font-medium text-text hover:bg-surface-2 disabled:opacity-50"
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" /> Rotate Link
            </button>
            <button
              type="button"
              disabled={busy}
              onClick={onEnd}
              className="inline-flex items-center gap-1.5 rounded-xl border border-err/30 bg-err-soft px-3 py-1.5 text-xs font-medium text-err hover:bg-err/25 disabled:opacity-50"
            >
              <Trash2 className="h-3.5 w-3.5" aria-hidden="true" /> End Session
            </button>
          </div>
        </div>
      </div>

      {pendingGuests.length > 0 && (
        <div className="space-y-2 rounded-2xl border border-warn/30 bg-warn-soft p-3.5">
          <div className="text-xs font-semibold text-warn">Waiting Approval ({pendingGuests.length})</div>
          {pendingGuests.map((guest) => (
            <div key={guest.id} className="flex items-center justify-between gap-2 rounded-xl bg-bg/80 px-3 py-2 text-xs">
              <span className="font-medium text-text">{guest.displayName}</span>
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  aria-label={`Approve ${guest.displayName}`}
                  onClick={() => onApprove(guest.id, true)}
                  className="inline-flex items-center gap-1 rounded-lg bg-ok-soft px-2.5 py-1 text-ok hover:bg-ok/30"
                >
                  <UserCheck className="h-3.5 w-3.5" aria-hidden="true" /> Approve
                </button>
                <button
                  type="button"
                  aria-label={`Reject ${guest.displayName}`}
                  onClick={() => onApprove(guest.id, false)}
                  className="inline-flex items-center gap-1 rounded-lg bg-err-soft px-2.5 py-1 text-err hover:bg-err/30"
                >
                  <UserX className="h-3.5 w-3.5" aria-hidden="true" /> Reject
                </button>
              </div>
            </div>
          ))}
        </div>
      )}

      <div className="space-y-2 rounded-2xl border border-border bg-surface/60 p-3.5">
        <div className="flex items-center gap-1.5 text-xs font-semibold text-text">
          <Users className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
          <span>Active Guests ({activeGuests.length})</span>
        </div>
        {activeGuests.length === 0 ? (
          <p className="text-xs text-text-subtle">No guests connected yet. Share the link above to invite friends.</p>
        ) : (
          <ul className="space-y-2">
            {activeGuests.map((guest) => (
              <li key={guest.id} className="space-y-2 rounded-xl border border-border bg-bg/70 p-2.5 text-xs">
                <div className="flex items-center justify-between gap-2">
                  <span className="font-medium text-text">{guest.displayName}</span>
                  <button
                    type="button"
                    aria-label={`Kick ${guest.displayName}`}
                    onClick={() => onKick(guest.id)}
                    className="inline-flex items-center gap-1 rounded-lg border border-err/30 bg-err-soft px-2 py-1 text-[11px] text-err"
                  >
                    <UserMinus className="h-3 w-3" aria-hidden="true" /> Kick
                  </button>
                </div>
                <div className="flex flex-wrap gap-1.5">
                  {QUICK_PERM_KEYS.map((key) => {
                    const meta = PERMISSION_META.find((m) => m.key === key);
                    const enabled = guest.permissions[key];
                    return (
                      <button
                        key={key}
                        type="button"
                        onClick={() => onToggleGuestPerm(guest.id, key, !enabled)}
                        className={`rounded-full border px-2 py-0.5 text-[10px] font-medium transition ${
                          enabled
                            ? "border-[var(--faserf-accent)]/60 bg-[var(--faserf-accent-soft)] text-text"
                            : "border-border bg-surface text-text-subtle"
                        }`}
                      >
                        {meta?.shortLabel ?? key}
                      </button>
                    );
                  })}
                </div>
              </li>
            ))}
          </ul>
        )}
      </div>
    </div>
  );
}
