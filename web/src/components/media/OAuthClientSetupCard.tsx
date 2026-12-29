// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Check, Copy, Settings2 } from "lucide-react";
import { saveProviderOAuthConfig } from "../../media/accountSyncApi";

export function OAuthClientSetupCard({
  spotifyConfigured,
  youtubeConfigured,
  redirectUri,
  onSaved,
}: {
  spotifyConfigured: boolean;
  youtubeConfigured: boolean;
  redirectUri: string;
  onSaved: () => void;
}) {
  const [open, setOpen] = useState(false);
  const [spId, setSpId] = useState("");
  const [spSecret, setSpSecret] = useState("");
  const [gId, setGId] = useState("");
  const [gSecret, setGSecret] = useState("");
  const [saving, setSaving] = useState(false);
  const [copied, setCopied] = useState(false);
  const [msg, setMsg] = useState("");

  const handleSave = async () => {
    setSaving(true);
    setMsg("");
    const patch: Record<string, string> = {};
    if (spId.trim()) patch.spotify_client_id = spId.trim();
    if (spSecret.trim()) patch.spotify_client_secret = spSecret.trim();
    if (gId.trim()) patch.google_oauth_client_id = gId.trim();
    if (gSecret.trim()) patch.google_oauth_client_secret = gSecret.trim();
    if (Object.keys(patch).length === 0) {
      setSaving(false);
      setMsg("Enter at least one Client ID to update.");
      return;
    }
    const res = await saveProviderOAuthConfig(patch);
    setSaving(false);
    if (res.ok) {
      setSpId("");
      setSpSecret("");
      setGId("");
      setGSecret("");
      setMsg("OAuth Client IDs saved on Hub.");
      onSaved();
    } else {
      setMsg(res.error ?? "Could not save OAuth configuration.");
    }
  };

  return (
    <div className="rounded-2xl border border-border bg-surface-2/50 p-3 text-xs">
      <button
        type="button"
        onClick={() => setOpen((v) => !v)}
        className="flex w-full items-center justify-between gap-2 font-medium text-text"
      >
        <span className="flex items-center gap-1.5">
          <Settings2 className="h-3.5 w-3.5 text-text-muted" />
          Optional: OAuth Client ID Setup (Spotify PKCE &amp; Google Device Flow)
        </span>
        <span className="text-[11px] text-text-muted">
          Spotify: {spotifyConfigured ? "ready" : "optional"} · Google: {youtubeConfigured ? "ready" : "optional"}
        </span>
      </button>
      {open && (
        <div className="mt-3 space-y-3 border-t border-border pt-3">
          <div className="flex flex-wrap items-center gap-2 rounded-lg bg-overlay/50 px-2.5 py-1.5 font-mono text-[11px]">
            <span className="truncate text-text-muted">Redirect URI: {redirectUri}</span>
            <button
              type="button"
              onClick={() => {
                void navigator.clipboard?.writeText(redirectUri);
                setCopied(true);
                window.setTimeout(() => setCopied(false), 1800);
              }}
              className="ml-auto inline-flex items-center gap-1 rounded border border-border px-2 py-0.5 text-[10px] font-sans text-text hover:bg-surface-2"
            >
              {copied ? <Check className="h-3 w-3 text-ok" /> : <Copy className="h-3 w-3" />}
              {copied ? "Copied" : "Copy"}
            </button>
          </div>
          <div className="grid gap-2 sm:grid-cols-2">
            <input
              type="text"
              value={spId}
              onChange={(e) => setSpId(e.target.value)}
              placeholder="Spotify Client ID"
              className="rounded-lg border border-border bg-overlay/60 px-2.5 py-1.5 text-xs text-text"
            />
            <input
              type="password"
              value={spSecret}
              onChange={(e) => setSpSecret(e.target.value)}
              placeholder="Spotify Client Secret (optional)"
              className="rounded-lg border border-border bg-overlay/60 px-2.5 py-1.5 text-xs text-text"
            />
            <input
              type="text"
              value={gId}
              onChange={(e) => setGId(e.target.value)}
              placeholder="Google OAuth Client ID (TV/Limited Input)"
              className="rounded-lg border border-border bg-overlay/60 px-2.5 py-1.5 text-xs text-text"
            />
            <input
              type="password"
              value={gSecret}
              onChange={(e) => setGSecret(e.target.value)}
              placeholder="Google Client Secret (optional)"
              className="rounded-lg border border-border bg-overlay/60 px-2.5 py-1.5 text-xs text-text"
            />
          </div>
          <div className="flex items-center justify-between gap-2">
            <button
              type="button"
              disabled={saving}
              onClick={() => void handleSave()}
              className="rounded-lg bg-accent px-3 py-1.5 font-semibold text-on-accent hover:brightness-110 disabled:opacity-50"
            >
              {saving ? "Saving…" : "Save OAuth Config"}
            </button>
            {msg && <span className="text-[11px] text-text-muted">{msg}</span>}
          </div>
        </div>
      )}
    </div>
  );
}
