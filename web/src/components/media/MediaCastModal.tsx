import { useCallback, useEffect, useId, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { X, Cast, Link2, QrCode, RefreshCw, Tv } from "lucide-react";
import { approveTvQrCode, createPassQr, mintSignedCastUrl } from "../../media/mediaHubApi";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import { useDialogA11y } from "../../lib/useDialogA11y";
import { castToTarget, fetchCastDevices, type CastDevice } from "../../lib/ecosystemApi";

export function MediaCastModal() {
  const mp = useMediaPlayer();
  const [includeVirtual, setIncludeVirtual] = useState(false);
  const [devices, setDevices] = useState<CastDevice[]>([]);
  const [loadingDevices, setLoadingDevices] = useState(false);
  const [castingId, setCastingId] = useState<string | null>(null);
  const reqGenRef = useRef(0);
  const castGenRef = useRef(0);
  const [signedUrl, setSignedUrl] = useState<string | null>(null);
  const [signedUrlTrackId, setSignedUrlTrackId] = useState<string | null>(null);
  const [passQr, setPassQr] = useState<string | null>(null);
  const [tvCode, setTvCode] = useState("");
  const titleId = useId();
  const [feedback, setFeedback] = useState<string | null>(null);

  const dialogRef = useDialogA11y({ open: mp.castModalOpen, onClose: () => mp.setCastModalOpen(false) });

  const loadDevices = useCallback(async (refresh = false) => {
    const gen = ++reqGenRef.current;
    setLoadingDevices(true);
    try {
      const list = await fetchCastDevices(refresh, includeVirtual);
      if (gen === reqGenRef.current) {
        setDevices(Array.isArray(list) ? list : []);
        setFeedback((cur) => (cur === "Could not load cast devices." ? null : cur));
      }
    } catch {
      if (gen === reqGenRef.current) {
        setDevices([]);
        setFeedback("Could not load cast devices.");
      }
    } finally {
      if (gen === reqGenRef.current) setLoadingDevices(false);
    }
  }, [includeVirtual]);

  useEffect(() => {
    if (!mp.castModalOpen) {
      reqGenRef.current += 1;
      return;
    }
    setDevices([]);
    void loadDevices(false);
    return () => {
      reqGenRef.current += 1;
    };
  }, [mp.castModalOpen, loadDevices]);

  if (!mp.castModalOpen) return null;

  const handleCastDevice = async (device: CastDevice) => {
    if (!mp.currentTrack) {
      setFeedback("No active track selected to cast.");
      return;
    }
    const gen = ++castGenRef.current;
    setCastingId(device.id);
    try {
      const rawUrl = mp.currentTrack.stream_url;
      const trackSignedUrl = signedUrlTrackId === mp.currentTrack.id ? signedUrl : null;
      const absStreamUrl = rawUrl && /^https?:\/\//i.test(rawUrl) ? rawUrl : (trackSignedUrl ?? undefined);
      await castToTarget(device, mp.currentTrack.title || "Cevlon", absStreamUrl);
      if (gen === castGenRef.current) setFeedback(`Casting to ${device.name}.`);
    } catch {
      if (gen === castGenRef.current) setFeedback(`Could not cast to ${device.name}.`);
    } finally {
      setCastingId((cur) => (cur === device.id ? null : cur));
    }
  };

  const handleMintUrl = async () => {
    if (!mp.currentTrack) return;
    try {
      const targetId = mp.currentTrack.id;
      const res = await mintSignedCastUrl({
        title: mp.currentTrack.title,
        stream_url: mp.currentTrack.stream_url ?? "",
        artwork: mp.currentTrack.artwork,
      });
      const minted = res.stream_url ?? res.url ?? null;
      setSignedUrl(minted);
      setSignedUrlTrackId(minted ? targetId : null);
      setFeedback(minted ? "Signed remote cast URL generated." : res.error || "Failed to generate URL.");
    } catch {
      setFeedback("Signed URL endpoint unavailable.");
    }
  };

  const handleCreatePass = async () => {
    try {
      const res = await createPassQr();
      setPassQr(res.qr_png_base64 ?? null);
      const passUri = res.invite_uri ?? res.uri;
      setFeedback(passUri ? "Scan this Pass QR from your mobile app." : "Could not create Pass QR.");
    } catch {
      setFeedback("Pass QR requires admin authentication.");
    }
  };

  const handleApproveTv = async () => {
    if (!tvCode.trim()) return;
    try {
      const res = await approveTvQrCode(tvCode.trim());
      setFeedback(res.ok ? "TV sign-in approved." : "Approval failed.");
      if (res.ok) setTvCode("");
    } catch {
      setFeedback("Could not approve TV code.");
    }
  };

  if (typeof document === "undefined") return null;

  return createPortal(
    <div
      ref={dialogRef}
      tabIndex={-1}
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={() => mp.setCastModalOpen(false)}
      className="fixed inset-0 z-50 flex items-center justify-center bg-overlay p-4 backdrop-blur-sm"
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="max-h-[90dvh] w-full max-w-lg space-y-4 overflow-y-auto rounded-2xl border border-[var(--faserf-border-strong)] bg-[var(--faserf-surface)] p-5 text-xs text-[var(--faserf-text)] shadow-2xl"
      >
        <div className="flex items-center justify-between">
          <h3 id={titleId} className="flex items-center gap-2 text-sm font-semibold"><Cast className="h-4 w-4 text-ok" /> Cast, AirPlay &amp; Device Pairing</h3>
          <button type="button" onClick={() => mp.setCastModalOpen(false)} aria-label="Close cast modal" className="rounded p-1 hover:bg-[var(--faserf-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"><X className="h-4 w-4" /></button>
        </div>

        <label className="flex items-center gap-2 rounded-xl bg-surface-2/70 px-3 py-2">
          <input type="checkbox" checked={includeVirtual} onChange={(e) => setIncludeVirtual(e.target.checked)} />
          <span>Show virtual Home Assistant media players</span>
        </label>

        <div className="space-y-2 rounded-xl bg-surface-2/70 p-3">
          <div className="flex items-center justify-between gap-2">
            <span className="font-semibold">Cast Targets</span>
            <button
              type="button"
              onClick={() => void loadDevices(true)}
              disabled={loadingDevices}
              className="flex items-center gap-1 rounded-lg bg-overlay/60 px-2.5 py-1 text-[11px] hover:bg-surface-3 disabled:opacity-50"
            >
              <RefreshCw className={`h-3 w-3 ${loadingDevices ? "faserf-nonlinear-spin" : ""}`} /> Refresh
            </button>
          </div>
          {loadingDevices && devices.length === 0 ? (
            <div className="text-[11px] text-[var(--faserf-text-muted)]">Scanning cast targets…</div>
          ) : devices.length === 0 ? (
            <div className="text-[11px] text-[var(--faserf-text-muted)]">No cast targets found.</div>
          ) : (
            <ul className="max-h-44 space-y-1.5 overflow-y-auto">
              {devices.map((d) => (
                <li key={d.id} className="flex items-center justify-between gap-2 rounded-lg bg-overlay/50 px-2.5 py-1.5">
                  <div className="min-w-0">
                    <div className="truncate font-medium">{d.name}</div>
                    <div className="flex items-center gap-1.5 text-[10px] text-[var(--faserf-text-muted)]">
                      <span>{d.kind || "device"}</span>
                      {d.virtual && <span className="rounded bg-surface-3 px-1 py-0.5 text-[9px] uppercase">Virtual</span>}
                    </div>
                  </div>
                  <button
                    type="button"
                    disabled={castingId === d.id}
                    onClick={() => void handleCastDevice(d)}
                    className="shrink-0 rounded-lg bg-ok px-2.5 py-1 text-[11px] font-semibold text-on-accent disabled:opacity-50"
                  >
                    {castingId === d.id ? "Casting…" : "Cast"}
                  </button>
                </li>
              ))}
            </ul>
          )}
        </div>

        <div className="grid gap-2 sm:grid-cols-2">
          <button type="button" onClick={() => void handleMintUrl()} className="flex items-center justify-center gap-1.5 rounded-xl bg-surface-2 px-3 py-2 font-medium hover:bg-surface-3">
            <Link2 className="h-3.5 w-3.5" /> Mint Signed Cast URL
          </button>
          <button type="button" onClick={() => void handleCreatePass()} className="flex items-center justify-center gap-1.5 rounded-xl bg-surface-2 px-3 py-2 font-medium hover:bg-surface-3">
            <QrCode className="h-3.5 w-3.5" /> Show PassSender QR
          </button>
        </div>

        {signedUrl && (
          <div className="break-all rounded-lg bg-overlay/60 p-2 font-mono text-[11px] text-ok">{signedUrl}</div>
        )}

        {passQr && (
          <div className="flex justify-center rounded-xl bg-white p-3">
            <img src={`data:image/png;base64,${passQr}`} alt="Pass QR" className="h-40 w-40" />
          </div>
        )}

        <div className="space-y-2 rounded-xl bg-surface-2/70 p-3">
          <div className="flex items-center gap-1.5 font-semibold"><Tv className="h-3.5 w-3.5 text-ok" /> Approve TV QR Sign-In</div>
          <div className="flex gap-2">
            <input
              type="text"
              value={tvCode}
              onChange={(e) => setTvCode(e.target.value.toUpperCase())}
              placeholder="Enter TV code (e.g. ABCD-1234)"
              aria-label="TV sign-in pairing code"
              className="flex-1 rounded-lg border border-border bg-overlay/60 px-2.5 py-1.5 font-mono text-xs"
            />
            <button type="button" onClick={() => void handleApproveTv()} className="rounded-lg bg-ok px-3 py-1.5 font-semibold text-on-accent">
              Approve
            </button>
          </div>
        </div>

        {feedback && <div role="status" className="rounded-lg bg-ok-soft px-3 py-2 text-ok">{feedback}</div>}
      </div>
    </div>,
    document.body,
  );
}
