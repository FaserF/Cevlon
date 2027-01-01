// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useRef, useState } from "react";
import {
  CheckCircle2,
  Copy,
  ExternalLink,
  Github,
  Globe,
  KeyRound,
  LogOut,
  Music2,
  PlaySquare,
  RefreshCw,
  Shield,
  Sparkles,
  Unlink,
} from "lucide-react";
import {
  connectGitHubToken,
  connectProviderSession,
  disconnectSyncedProvider,
  fetchAccountsHubStatus,
  initiateHaOidcLogin,
  pollGitHubDeviceFlow,
  pollYouTubeDeviceFlow,
  startGitHubDeviceFlow,
  startSpotifyOAuth,
  startYouTubeDeviceFlow,
  type AccountProviderId,
  type AccountsHubStatus,
} from "../../media/accountSyncApi";
import type { VaultEntryView } from "../../media/mediaTypes";
import { OAuthClientSetupCard } from "./OAuthClientSetupCard";
import { ProviderVaultPanel } from "./ProviderVaultPanel";

const PROVIDER_META: Record<
  AccountProviderId,
  { label: string; subtitle: string; openUrl: string; hint: string; placeholder: string }
> = {
  spotify: {
    label: "Spotify",
    subtitle: "Library, playlists, and cross-device Connect sync",
    openUrl: "https://open.spotify.com",
    hint: "Open open.spotify.com → DevTools (F12) → Application → Cookies → copy sp_dc (or paste the full Cookie header).",
    placeholder: "Paste sp_dc value or full Cookie header…",
  },
  youtube_music: {
    label: "YouTube Music",
    subtitle: "Home shelves, liked music, playlists, and playback",
    openUrl: "https://music.youtube.com",
    hint: "Open music.youtube.com → DevTools (F12) → Network → copy the Cookie request header (containing SAPISID / LOGIN_INFO) or OAuth JSON.",
    placeholder: "Paste Cookie header (SAPISID / LOGIN_INFO) or OAuth JSON…",
  },
  youtube: {
    label: "YouTube",
    subtitle: "Subscriptions, Watch Later, history, and 4K playback",
    openUrl: "https://www.youtube.com",
    hint: "Open youtube.com → DevTools (F12) → Network → copy the Cookie request header (SAPISID / LOGIN_INFO) or OAuth JSON.",
    placeholder: "Paste Cookie header (SAPISID / LOGIN_INFO) or OAuth JSON…",
  },
  github: {
    label: "GitHub",
    subtitle: "Device Login, issue tracker, and synced error reporting",
    openUrl: "https://github.com/login/device",
    hint: "Use 1-click GitHub Device Login above (no token needed), or optionally paste a Personal Access Token.",
    placeholder: "Paste GitHub token (optional fallback)…",
  },
};

const ORDER: AccountProviderId[] = ["spotify", "youtube_music", "youtube", "github"];

function ProviderIcon({ id }: { id: AccountProviderId }) {
  if (id === "github") return <Github className="h-4 w-4 text-text" />;
  if (id === "youtube") return <PlaySquare className="h-4 w-4 text-err" />;
  if (id === "youtube_music") return <Music2 className="h-4 w-4 text-err" />;
  return <Music2 className="h-4 w-4 text-ok" />;
}

export interface ConnectedAccountsHubProps {
  initialProvider?: AccountProviderId | null;
  compact?: boolean;
  onAccountsChanged?: (status: AccountsHubStatus) => void;
  vaultEntries?: ReadonlyArray<VaultEntryView>;
  onSaveVault?: (provider: string, value: string) => Promise<void> | void;
  onDeleteVault?: (provider: string) => Promise<void> | void;
}

export function ConnectedAccountsHub({
  initialProvider = null,
  compact = false,
  onAccountsChanged,
  vaultEntries,
  onSaveVault,
  onDeleteVault,
}: ConnectedAccountsHubProps) {
  const [status, setStatus] = useState<AccountsHubStatus | null>(null);
  const [loading, setLoading] = useState(true);
  const [expanded, setExpanded] = useState<AccountProviderId | null>(initialProvider);
  const [linkBothYt, setLinkBothYt] = useState(true);
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState<string | null>(null);
  const [notice, setNotice] = useState<{ kind: "ok" | "err"; text: string } | null>(null);
  const [device, setDevice] = useState<{ provider: "github" | "youtube"; userCode: string; url: string } | null>(null);
  const [showVault, setShowVault] = useState(false);
  const pollTimerRef = useRef<number | null>(null);

  const stopPolling = () => {
    if (pollTimerRef.current !== null) {
      window.clearTimeout(pollTimerRef.current);
      pollTimerRef.current = null;
    }
  };

  const refresh = useCallback(async () => {
    setLoading(true);
    try {
      const next = await fetchAccountsHubStatus();
      if (next && typeof next === "object" && "providers" in next) {
        setStatus(next);
        onAccountsChanged?.(next);
      }
    } catch {
      setNotice({ kind: "err", text: "Could not reach Hub accounts endpoint." });
    } finally {
      setLoading(false);
    }
  }, [onAccountsChanged]);

  useEffect(() => {
    void refresh();
    const onMsg = (ev: MessageEvent) => {
      if (ev.origin !== window.location.origin) return;
      const d = ev.data as Record<string, unknown> | null;
      if (d && (d.type === "cevlon-account-linked" || d.type === "hermes-account-linked")) {
        setNotice({ kind: "ok", text: `${String(d.provider ?? "Provider")} connected and synced across devices.` });
        void refresh();
      }
    };
    window.addEventListener("message", onMsg);
    return () => {
      stopPolling();
      window.removeEventListener("message", onMsg);
    };
  }, [refresh]);

  useEffect(() => {
    if (initialProvider) setExpanded(initialProvider);
  }, [initialProvider]);

  const handleOidcSignIn = async () => {
    setNotice(null);
    const res = await initiateHaOidcLogin();
    if (!res.ok) setNotice({ kind: "err", text: res.error ?? "OIDC login unavailable." });
  };

  const handleSessionSave = async (provider: AccountProviderId) => {
    const val = (drafts[provider] ?? "").trim();
    if (!val) {
      setNotice({ kind: "err", text: `Paste your ${PROVIDER_META[provider].label} session value first.` });
      return;
    }
    setBusy(provider);
    setNotice(null);
    const res =
      provider === "github"
        ? await connectGitHubToken(val)
        : await connectProviderSession({
            provider,
            cookie: val.startsWith("{") ? "" : val,
            token_json: val.startsWith("{") ? val : "",
            link_both_youtube: linkBothYt,
          });
    setBusy(null);
    if (res.ok) {
      setDrafts((p) => ({ ...p, [provider]: "" }));
      const linked = res.linked_providers?.join(" & ") || PROVIDER_META[provider].label;
      setNotice({
        kind: "ok",
        text: res.warning ? `Saved ${linked}. ${res.warning}` : `${linked} connected and synced to your Launcher user.`,
      });
      await refresh();
    } else {
      setNotice({ kind: "err", text: res.error ?? "Verification failed." });
    }
  };

  const handleDisconnect = async (provider: AccountProviderId) => {
    setBusy(provider);
    const res = await disconnectSyncedProvider(provider);
    setBusy(null);
    if (res.ok) {
      setNotice({ kind: "ok", text: `${PROVIDER_META[provider].label} disconnected from all synced devices.` });
      await refresh();
    } else {
      setNotice({ kind: "err", text: res.error ?? "Could not disconnect provider." });
    }
  };

  const handleSpotifyOAuth = async () => {
    setBusy("spotify_oauth");
    const res = await startSpotifyOAuth();
    setBusy(null);
    if (!res.ok || !res.auth_url) {
      setNotice({ kind: "err", text: res.error ?? "Spotify OAuth unavailable. Use quick sp_dc session import or configure a Client ID below." });
      return;
    }
    if (/^https?:\/\//i.test(res.auth_url)) {
      window.open(res.auth_url, "_blank", "noopener,noreferrer");
    } else {
      setNotice({ kind: "err", text: "Blocked unsafe OAuth redirect URL." });
      return;
    }
    setNotice({ kind: "ok", text: "Complete Spotify sign-in in the opened window." });
  };

  const startDeviceFlow = async (provider: "github" | "youtube") => {
    stopPolling();
    setBusy(`${provider}_device`);
    setNotice(null);
    const start = provider === "github" ? await startGitHubDeviceFlow() : await startYouTubeDeviceFlow();
    setBusy(null);
    const code = start.user_code ?? "";
    const devCode = start.device_code ?? "";
    const url = start.verification_uri ?? start.verification_url ?? (provider === "github" ? "https://github.com/login/device" : "https://www.google.com/device");
    if (!start.ok || !code || !devCode) {
      setNotice({ kind: "err", text: start.error ?? `Could not start ${provider} Device Login.` });
      return;
    }
    setDevice({ provider, userCode: code, url });
    if (/^https?:\/\//i.test(url)) {
      window.open(url, "_blank", "noopener,noreferrer");
    }
    const intervalMs = Math.max(5, Number(start.interval ?? 5)) * 1000;
    const deadline = Date.now() + Number(start.expires_in ?? 900) * 1000;
    const tick = async () => {
      if (Date.now() > deadline) {
        setDevice(null);
        setNotice({ kind: "err", text: "Device Login expired. Start again." });
        return;
      }
      const pd = provider === "github" ? await pollGitHubDeviceFlow(devCode) : await pollYouTubeDeviceFlow(devCode, linkBothYt);
      if (pd.ok && pd.status === "authorized") {
        setDevice(null);
        setNotice({ kind: "ok", text: `${provider === "github" ? "GitHub" : "YouTube"} linked (${pd.display_name || pd.username || "connected"}) and synced.` });
        await refresh();
        return;
      }
      if (pd.status === "authorization_pending" || pd.status === "slow_down") {
        pollTimerRef.current = window.setTimeout(() => void tick(), pd.status === "slow_down" ? intervalMs + 5000 : intervalMs);
      } else {
        setDevice(null);
        setNotice({ kind: "err", text: pd.error ?? pd.status ?? "Device Login cancelled." });
      }
    };
    pollTimerRef.current = window.setTimeout(() => void tick(), intervalMs);
  };

  const connectedCount = status?.connected_count ?? 0;

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-border bg-surface-2/70 p-4">
        <div className="space-y-0.5">
          <h3 className="flex items-center gap-2 text-sm font-semibold text-text">
            <KeyRound className="h-4 w-4 text-[var(--faserf-accent)]" />
            Connected Accounts
            <span className={`rounded-full px-2 py-0.5 text-[11px] font-semibold ${connectedCount > 0 ? "bg-ok/20 text-ok" : "bg-surface-3 text-text-muted"}`}>
              {connectedCount} / 4
            </span>
          </h3>
          <p className="text-xs text-text-muted">
            {status?.authenticated
              ? `Synced to Launcher user ${status.user?.display_name || status.user?.user_id} across Web, Android, TV & Desktop.`
              : "Sign in with Home Assistant (OIDC) once to bind and sync all provider accounts to your Launcher user."}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {!status?.authenticated && (
            <button
              type="button"
              onClick={() => void handleOidcSignIn()}
              className="inline-flex items-center gap-1.5 rounded-xl bg-[var(--faserf-accent)] px-3.5 py-2 text-xs font-semibold text-on-accent hover:brightness-110"
            >
              <Globe className="h-3.5 w-3.5" /> Sign in with Home Assistant
            </button>
          )}
          <button
            type="button"
            onClick={() => void refresh()}
            className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-overlay/50 px-3 py-2 text-xs font-medium text-text hover:bg-surface-3"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} /> Sync
          </button>
        </div>
      </div>

      {notice && (
        <div role="status" className={`rounded-xl border px-3.5 py-2.5 text-xs ${notice.kind === "ok" ? "border-ok/30 bg-ok/10 text-ok" : "border-err/30 bg-err/10 text-err"}`}>
          {notice.text}
        </div>
      )}

      {device && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-[var(--faserf-accent)]/40 bg-[color-mix(in_oklch,var(--faserf-accent)_10%,transparent)] p-4 text-xs">
          <div>
            <div className="text-[11px] text-text-muted">Enter this code at {device.url}:</div>
            <div className="font-mono text-2xl font-bold tracking-widest text-text">{device.userCode}</div>
          </div>
          <div className="flex gap-2">
            <button type="button" onClick={() => void navigator.clipboard?.writeText(device.userCode)} className="inline-flex items-center gap-1 rounded-lg border border-border bg-overlay/60 px-3 py-1.5 font-medium text-text">
              <Copy className="h-3.5 w-3.5" /> Copy Code
            </button>
            {/^https?:\/\//i.test(device.url) && (
              <a href={device.url} target="_blank" rel="noopener noreferrer" className="inline-flex items-center gap-1 rounded-lg bg-[var(--faserf-accent)] px-3 py-1.5 font-semibold text-on-accent">
                <ExternalLink className="h-3.5 w-3.5" /> Open
              </a>
            )}
            <button type="button" onClick={() => { stopPolling(); setDevice(null); }} className="inline-flex items-center gap-1 rounded-lg px-2 py-1.5 text-text-muted hover:text-text">
              <LogOut className="h-3.5 w-3.5" /> Cancel
            </button>
          </div>
        </div>
      )}

      <div className={`grid gap-3 ${compact ? "sm:grid-cols-2" : "md:grid-cols-2"}`}>
        {ORDER.map((id) => {
          const meta = PROVIDER_META[id];
          const p = status?.providers?.[id];
          const connected = Boolean(p?.connected);
          const isOpen = expanded === id;
          return (
            <div key={id} className="space-y-3 rounded-2xl border border-border bg-surface-2/60 p-4 text-xs">
              <div className="flex items-start justify-between gap-2">
                <div className="flex items-center gap-2.5">
                  <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-overlay/60"><ProviderIcon id={id} /></div>
                  <div>
                    <div className="flex items-center gap-1.5 font-semibold text-text">
                      {meta.label}
                      {connected && <CheckCircle2 className="h-3.5 w-3.5 text-ok" />}
                    </div>
                    <div className="text-[11px] text-text-muted">
                      {connected ? `${p?.display_name || p?.username || "Connected"} · ${p?.auth_mode || "synced"}` : meta.subtitle}
                    </div>
                  </div>
                </div>
                <span className={`rounded-full px-2 py-0.5 text-[10px] font-semibold ${connected ? "bg-ok/20 text-ok" : "bg-surface-3 text-text-muted"}`}>
                  {connected ? "Synced" : "Not linked"}
                </span>
              </div>

              <div className="flex flex-wrap gap-2">
                {id === "github" && (
                  <button type="button" disabled={busy === "github_device" || !status?.authenticated} onClick={() => void startDeviceFlow("github")} className="inline-flex items-center gap-1.5 rounded-xl bg-[var(--faserf-accent)] px-3 py-1.5 font-semibold text-on-accent disabled:opacity-50">
                    <Github className="h-3.5 w-3.5" /> GitHub Device Login
                  </button>
                )}
                {id === "spotify" && status?.oauth_configured?.spotify && (
                  <button type="button" disabled={busy === "spotify_oauth" || !status?.authenticated} onClick={() => void handleSpotifyOAuth()} className="inline-flex items-center gap-1.5 rounded-xl bg-ok px-3 py-1.5 font-semibold text-on-accent disabled:opacity-50">
                    <Sparkles className="h-3.5 w-3.5" /> Spotify OAuth
                  </button>
                )}
                {(id === "youtube_music" || id === "youtube") && status?.oauth_configured?.youtube && (
                  <button type="button" disabled={busy === "youtube_device" || !status?.authenticated} onClick={() => void startDeviceFlow("youtube")} className="inline-flex items-center gap-1.5 rounded-xl bg-ok px-3 py-1.5 font-semibold text-on-accent disabled:opacity-50">
                    <Sparkles className="h-3.5 w-3.5" /> Google Device Code
                  </button>
                )}
                <button type="button" onClick={() => setExpanded(isOpen ? null : id)} className="rounded-xl border border-border-strong bg-overlay/50 px-3 py-1.5 font-medium text-text hover:bg-surface-3">
                  {connected ? "Update Session" : id === "github" ? "Use Token" : "Quick Session Login"}
                </button>
                {connected && (
                  <button type="button" disabled={busy === id} onClick={() => void handleDisconnect(id)} className="inline-flex items-center gap-1 rounded-xl px-2.5 py-1.5 text-err hover:bg-err/10">
                    <Unlink className="h-3.5 w-3.5" /> Disconnect
                  </button>
                )}
              </div>

              {isOpen && (
                <div className="space-y-2.5 rounded-xl border border-border bg-overlay/40 p-3">
                  <div className="flex items-start justify-between gap-2 text-[11px] text-text-muted">
                    <span>{meta.hint}</span>
                    <a href={meta.openUrl} target="_blank" rel="noreferrer" className="inline-flex shrink-0 items-center gap-1 text-[var(--faserf-accent)] hover:underline">
                      Open <ExternalLink className="h-3 w-3" />
                    </a>
                  </div>
                  {(id === "youtube_music" || id === "youtube") && (
                    <label className="flex cursor-pointer items-center gap-2 text-[11px] text-text">
                      <input type="checkbox" checked={linkBothYt} onChange={(e) => setLinkBothYt(e.target.checked)} className="rounded border-border" />
                      Link both YouTube &amp; YouTube Music together (1 login)
                    </label>
                  )}
                  <textarea
                    rows={3}
                    value={drafts[id] ?? ""}
                    onChange={(e) => setDrafts((prev) => ({ ...prev, [id]: e.target.value }))}
                    placeholder={meta.placeholder}
                    className="w-full rounded-lg border border-border bg-overlay/70 p-2 font-mono text-[11px] text-text"
                  />
                  <button type="button" disabled={busy === id || !status?.authenticated} onClick={() => void handleSessionSave(id)} className="w-full rounded-lg bg-ok py-1.5 font-semibold text-on-accent disabled:opacity-50">
                    {busy === id ? "Verifying…" : `Verify & Connect ${meta.label}`}
                  </button>
                </div>
              )}
            </div>
          );
        })}
      </div>

      {!compact && status?.oauth_configured && (
        <OAuthClientSetupCard
          spotifyConfigured={Boolean(status.oauth_configured.spotify)}
          youtubeConfigured={Boolean(status.oauth_configured.youtube)}
          redirectUri={status.spotify_redirect_uri ?? ""}
          onSaved={() => void refresh()}
        />
      )}

      {!compact && vaultEntries && onSaveVault && onDeleteVault && (
        <div className="space-y-3">
          <button type="button" onClick={() => setShowVault((v) => !v)} className="inline-flex items-center gap-1.5 text-xs font-medium text-text-muted hover:text-text">
            <Shield className="h-3.5 w-3.5" /> {showVault ? "Hide" : "Show"} Advanced Provider Vault (Last.fm, ListenBrainz, Jellyfin, Subsonic…)
          </button>
          {showVault && <ProviderVaultPanel entries={vaultEntries} onSave={onSaveVault} onDelete={onDeleteVault} />}
        </div>
      )}
    </div>
  );
}
