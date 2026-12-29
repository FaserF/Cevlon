// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Clapperboard, Compass, Disc3, ListChecks, Mic, MicOff, PlaySquare, Radio, Search, Sparkles, X } from "lucide-react";
import { fetchLiveTvChannels, searchCinemaCatalog } from "../media/cinemaApi";
import { searchMediaCatalog } from "../media/mediaHubApi";
import { searchVideos } from "../media/videoApi";
import type { MediaTrack } from "../media/mediaTypes";
import { apiFetch } from "../lib/api";
import { useDialogA11y } from "../lib/useDialogA11y";
import { shouldTriggerEmptyBackspace, useEdgeBump, useRejectShake } from "../lib/useQolMotion";
import type { MediaSuiteTab } from "../lib/routeResolver";
import {
  cleanMediaSubtitle,
  externalDebounceMsFor,
  parseSearchQuery,
  rankMediaScore,
  readLocalHabitBoost,
  recommendSearchActions,
  recordSearchSelectionSignal,
  scoreCusmMatch,
  shouldTriggerExternalSearch,
  SLASH_COMMANDS,
  type SearchActionKind,
} from "../lib/universalSearchEngine";

export interface PaletteNavCommand {
  id: string;
  title: string;
  group: string;
  onSelect: () => void;
}

interface PaletteResultItem {
  id: string;
  title: string;
  subtitle?: string;
  group: string;
  kind: "cinema" | "video" | "music" | "livetv" | "scrum" | "hermes" | "nav";
  score: number;
  imageUrl?: string;
  onSelect: () => void;
}

export interface GlobalCommandPaletteProps {
  open: boolean;
  onClose: () => void;
  navCommands: PaletteNavCommand[];
  onGoMedia: (tab: MediaSuiteTab) => void;
  onPlayMusicTrack?: (track: MediaTrack) => void;
}

const GROUP_ICON = {
  cinema: Clapperboard,
  video: PlaySquare,
  music: Disc3,
  livetv: Radio,
  scrum: ListChecks,
  hermes: Sparkles,
  nav: Compass,
} as const;

const ACTION_LABELS: Record<SearchActionKind, string> = {
  ha_assist: "HA Assist",
  google_ai: "Google AI",
  google_web: "Web",
  gemini: "Gemini",
  hermes_chat: "Hermes",
};

export function GlobalCommandPalette({
  open,
  onClose,
  navCommands,
  onGoMedia,
  onPlayMusicTrack,
}: GlobalCommandPaletteProps) {
  const [query, setQuery] = useState("");
  const [activeIdx, setActiveIdx] = useState(0);
  const [loading, setLoading] = useState(false);
  const [listening, setListening] = useState(false);
  const [remoteItems, setRemoteItems] = useState<PaletteResultItem[]>([]);
  const recognitionRef = useRef<{ stop: () => void } | null>(null);
  const inputRef = useRef<HTMLInputElement | null>(null);
  const dialogRef = useDialogA11y({ open, onClose, initialFocusRef: inputRef });
  const rejectShake = useRejectShake();
  const edgeBump = useEdgeBump();

  const parsed = useMemo(() => parseSearchQuery(query), [query]);
  const speechSupported =
    typeof window !== "undefined" &&
    Boolean(
      (window as unknown as Record<string, unknown>).SpeechRecognition ||
        (window as unknown as Record<string, unknown>).webkitSpeechRecognition,
    );

  function toggleVoiceSearch() {
    if (listening) {
      recognitionRef.current?.stop();
      setListening(false);
      return;
    }
    const w = window as unknown as {
      SpeechRecognition?: new () => { lang: string; interimResults: boolean; onresult: ((ev: { results: ArrayLike<ArrayLike<{ transcript: string }>> }) => void) | null; onerror: (() => void) | null; onend: (() => void) | null; start: () => void; stop: () => void };
      webkitSpeechRecognition?: new () => { lang: string; interimResults: boolean; onresult: ((ev: { results: ArrayLike<ArrayLike<{ transcript: string }>> }) => void) | null; onerror: (() => void) | null; onend: (() => void) | null; start: () => void; stop: () => void };
    };
    const Ctor = w.SpeechRecognition || w.webkitSpeechRecognition;
    if (!Ctor) return;
    const rec = new Ctor();
    rec.lang = navigator.language || "de-DE";
    rec.interimResults = true;
    rec.onresult = (ev) => {
      const text = ev.results?.[ev.results.length - 1]?.[0]?.transcript?.trim() ?? "";
      if (text) setQuery(text);
    };
    rec.onerror = () => setListening(false);
    rec.onend = () => setListening(false);
    recognitionRef.current = rec;
    setListening(true);
    rec.start();
  }

  useEffect(() => {
    if (!open) return;
    setQuery("");
    setActiveIdx(0);
    setRemoteItems([]);
    window.setTimeout(() => inputRef.current?.focus(), 0);
  }, [open]);

  useEffect(() => {
    if (!open) return;
    if (!shouldTriggerExternalSearch(parsed)) {
      setRemoteItems([]);
      setLoading(false);
      return;
    }

    let cancelled = false;
    setLoading(true);
    const timer = window.setTimeout(async () => {
      const q = parsed.cleanQuery;
      const lower = q.toLowerCase();
      const wantMedia = parsed.scope === "all" || parsed.scope === "media";
      const wantMusic = parsed.scope === "all" || parsed.scope === "music";
      const wantScrum = parsed.scope === "all" || parsed.scope === "scrum";
      const wantHermes = parsed.scope === "all" || parsed.scope === "hermes";

      const [cinemaRes, videoRes, musicRes, tvRes, scrumRes, semRes] = await Promise.allSettled([
        wantMedia && q.length >= 2 ? searchCinemaCatalog(q, { limit: 6 }) : Promise.resolve({ items: [] }),
        wantMedia && q.length >= 2 ? searchVideos(q, 4) : Promise.resolve({ items: [] }),
        wantMusic && q.length >= 2 ? searchMediaCatalog(q, { limit: 4 }) : Promise.resolve({ items: [] }),
        wantMedia && q.length >= 2 ? fetchLiveTvChannels(60) : Promise.resolve({ channels: [], items: [] }),
        wantScrum ? apiFetch(`/api/scrum/tasks${q ? `?q=${encodeURIComponent(q)}` : ""}`).then((r) => (r.ok ? r.json() : { tasks: [] })) : Promise.resolve({ tasks: [] }),
        wantHermes && q.length >= 2 ? apiFetch(`/api/v1/search/semantic?q=${encodeURIComponent(q)}&explicit=${parsed.isExplicitCommand ? "1" : "0"}&limit=5`).then((r) => (r.ok ? r.json() : { items: [] })) : Promise.resolve({ items: [] }),
      ]);
      if (cancelled) return;

      const out: PaletteResultItem[] = [];
      if (cinemaRes.status === "fulfilled") {
        for (const item of (cinemaRes.value.items ?? []).slice(0, 6)) {
          out.push({
            id: `cinema:${item.id}`,
            title: item.title,
            subtitle: cleanMediaSubtitle(item.series_name, item.type, item.production_year),
            group: item.type === "Movie" ? "Movie" : item.type === "Series" ? "Series" : "Media",
            kind: "cinema",
            score: rankMediaScore(q, item.title, item.type, item.series_name),
            onSelect: () => {
              if (typeof window !== "undefined") {
                const url = new URL(window.location.href);
                url.searchParams.set("route", "media");
                url.searchParams.set("tab", "cinema");
                url.searchParams.set("item", item.id);
                window.history.replaceState({}, "", url.toString());
              }
              onGoMedia("cinema");
            },
          });
        }
      }
      if (videoRes.status === "fulfilled") {
        for (const item of (videoRes.value.items ?? []).slice(0, 4)) {
          out.push({
            id: `video:${item.video_id}`,
            title: item.title,
            subtitle: item.channel_name,
            group: "Video",
            kind: "video",
            score: scoreCusmMatch(q, item.title, item.channel_name) || 52,
            onSelect: () => onGoMedia("video"),
          });
        }
      }
      if (musicRes.status === "fulfilled") {
        for (const track of (musicRes.value.items ?? []).slice(0, 4)) {
          out.push({
            id: `music:${track.id}`,
            title: track.title,
            subtitle: track.artist,
            group: "Music",
            kind: "music",
            score: scoreCusmMatch(q, track.title, track.artist) || 55,
            onSelect: () => { onGoMedia("discover"); onPlayMusicTrack?.(track); },
          });
        }
      }
      if (tvRes.status === "fulfilled") {
        const channels = tvRes.value.channels ?? tvRes.value.items ?? [];
        for (const ch of channels.filter((c) => c.name.toLowerCase().includes(lower) || (c.program_title ?? "").toLowerCase().includes(lower)).slice(0, 3)) {
          out.push({ id: `tv:${ch.id}`, title: ch.name, subtitle: ch.program_title || "Live TV", group: "Live TV", kind: "livetv", score: 66, onSelect: () => onGoMedia("live_offline") });
        }
      }
      if (scrumRes.status === "fulfilled") {
        const tasks = (scrumRes.value as { tasks?: Array<{ id?: string; title?: string; status?: string; sprint?: string }> }).tasks ?? [];
        for (const t of tasks.slice(0, 5)) {
          if (!t.id || !t.title) continue;
          const sc = q ? scoreCusmMatch(q, t.title, `${t.status ?? ""} ${t.sprint ?? ""}`) : 75;
          if (sc <= 0) continue;
          out.push({ id: `scrum:${t.id}`, title: t.title, subtitle: [t.status, t.sprint].filter(Boolean).join(" · "), group: "Scrum", kind: "scrum", score: sc, onSelect: () => { window.location.hash = "#/scrum"; } });
        }
      }
      if (semRes.status === "fulfilled") {
        const semItems = (semRes.value as { items?: Array<{ id: string; title: string; subtitle?: string; score?: number }> }).items ?? [];
        for (const s of semItems.slice(0, 5)) {
          out.push({ id: `hermes:${s.id}`, title: s.title, subtitle: s.subtitle || "Hermes Vector Recall", group: "Hermes", kind: "hermes", score: 60 + (s.score ?? 0.5) * 40, onSelect: () => { window.location.hash = "#/hermes"; } });
        }
      }

      setRemoteItems(out.sort((a, b) => b.score + readLocalHabitBoost(b.id) - (a.score + readLocalHabitBoost(a.id))));
      setLoading(false);
    }, externalDebounceMsFor(parsed));

    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [open, parsed, onGoMedia, onPlayMusicTrack]);

  const items = useMemo<PaletteResultItem[]>(() => {
    const q = parsed.cleanQuery.trim();
    if (parsed.showCommandPalette) {
      const t = query.trim().toLowerCase();
      return SLASH_COMMANDS.filter((c) => t === "/" || c.command.startsWith(t)).map((c) => ({
        id: `cmd:${c.command}`,
        title: c.command,
        subtitle: c.desc,
        group: "Command",
        kind: "nav" as const,
        score: 100,
        onSelect: () => setQuery(`${c.command} `),
      }));
    }
    const matchedNav: PaletteResultItem[] = navCommands
      .map((c) => ({ c, s: q ? scoreCusmMatch(q, c.title, c.group) : 50 }))
      .filter(({ s }) => s > 0)
      .map(({ c, s }) => ({ id: c.id, title: c.title, group: c.group, kind: "nav" as const, score: s + readLocalHabitBoost(c.id), onSelect: c.onSelect }));
    return [...remoteItems, ...matchedNav].sort((a, b) => b.score - a.score);
  }, [navCommands, parsed, query, remoteItems]);

  const actionRec = useMemo(
    () => recommendSearchActions(parsed, items.length > 0, loading),
    [parsed, items.length, loading],
  );

  useEffect(() => { setActiveIdx(0); }, [query, remoteItems.length]);

  if (!open || typeof document === "undefined") return null;

  const choose = (item: PaletteResultItem | undefined) => {
    if (!item) return;
    if (item.id.startsWith("cmd:")) {
      item.onSelect();
      return;
    }
    recordSearchSelectionSignal(item, parsed.cleanQuery);
    item.onSelect();
    onClose();
  };

  return createPortal(
    <div
      className="fixed inset-0 z-50 flex items-start justify-center bg-black/60 p-4 pt-20 backdrop-blur-sm"
      role="dialog" aria-modal="true" aria-label="Global Command Palette"
      onClick={(e) => { if (e.target === e.currentTarget) onClose(); }}
    >
      <div ref={dialogRef} className={`w-full max-w-xl overflow-hidden rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] shadow-2xl ${edgeBump.className}`.trim()}>
        <div className={`flex items-center gap-2 border-b border-[var(--faserf-glass-border)] px-4 py-3 ${rejectShake.className}`.trim()}>
          <Search className="h-4 w-4 shrink-0 text-[var(--faserf-accent)]" aria-hidden="true" />
          <input
            ref={inputRef} type="search" role="combobox" aria-expanded="true" aria-controls="global-palette-list" aria-activedescendant={items[activeIdx]?.id}
            value={query} onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Escape") onClose();
              else if (shouldTriggerEmptyBackspace(e.key, query)) { rejectShake.trigger(true); }
              else if (e.key === "ArrowDown") {
                e.preventDefault();
                if (items.length === 0 || activeIdx >= items.length - 1) edgeBump.bump("down");
                else setActiveIdx((i) => Math.min(items.length - 1, i + 1));
              }
              else if (e.key === "ArrowUp") {
                e.preventDefault();
                if (items.length === 0 || activeIdx <= 0) edgeBump.bump("up");
                else setActiveIdx((i) => Math.max(0, i - 1));
              }
              else if (e.key === "Enter") {
                e.preventDefault();
                if (!items[activeIdx]) rejectShake.trigger();
                else choose(items[activeIdx]);
              }
            }}
            placeholder="Search apps, /ha, /scrum, /hermes, /med, or navigate…"
            className="w-full rounded-md bg-transparent text-sm text-[var(--faserf-text)] placeholder-[var(--faserf-text-subtle)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
          />
          {query && (
            <button type="button" aria-label="Clear search" onClick={() => { setQuery(""); inputRef.current?.focus(); }} className="faserf-pressable grid h-7 w-7 shrink-0 place-items-center rounded-full text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)]">
              <X className="h-3.5 w-3.5" aria-hidden="true" />
            </button>
          )}
          {speechSupported && (
            <button type="button" aria-label={listening ? "Stop voice search" : "Start voice search"} onClick={toggleVoiceSearch} className={`grid h-7 w-7 shrink-0 place-items-center rounded-full transition ${listening ? "bg-err/20 text-err ring-2 ring-err/50" : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)]"}`}>
              {listening ? <MicOff className="h-4 w-4" aria-hidden="true" /> : <Mic className="h-4 w-4" aria-hidden="true" />}
            </button>
          )}
          <button type="button" aria-label="Close command palette" onClick={onClose} className="grid h-7 w-7 shrink-0 place-items-center rounded-full text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)]">
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>

        <div id="global-palette-list" role="listbox" className="max-h-80 overflow-y-auto p-2">
          {loading && <div className="px-3 py-2 text-xs text-[var(--faserf-text-muted)]">Searching…</div>}
          {!loading && items.length === 0 && <div className="px-3 py-4 text-center text-xs text-[var(--faserf-text-muted)]">No matching results.</div>}
          {items.map((item, idx) => {
            const Icon = GROUP_ICON[item.kind];
            const selected = idx === activeIdx;
            return (
              <button
                key={item.id} id={item.id} role="option" aria-selected={selected} type="button"
                onMouseEnter={() => setActiveIdx(idx)} onClick={() => choose(item)}
                className={`flex w-full items-center justify-between gap-3 rounded-2xl px-3 py-2 text-left text-xs transition ${selected ? "bg-[color-mix(in_oklch,var(--faserf-accent)_18%,transparent)] text-[var(--faserf-text)]" : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)]"}`}
              >
                <span className="flex min-w-0 items-center gap-2.5">
                  <Icon className="h-3.5 w-3.5 shrink-0 text-[var(--faserf-accent)]" aria-hidden="true" />
                  <span className="min-w-0">
                    <span className="block truncate font-semibold text-[var(--faserf-text)]">{item.title}</span>
                    {item.subtitle && <span className="block truncate text-[11px] text-[var(--faserf-text-subtle)]">{item.subtitle}</span>}
                  </span>
                </span>
                <span className="shrink-0 rounded-full bg-[var(--faserf-glass-surface-2)] px-2 py-0.5 text-[10px] font-medium">{item.group}</span>
              </button>
            );
          })}
        </div>

        {actionRec.showBar && (
          <div className="flex flex-wrap items-center gap-1.5 border-t border-[var(--faserf-glass-border)] px-3 py-2">
            {actionRec.actions.map((kind, i) => (
              <button
                key={kind} type="button"
                onClick={() => {
                  const enc = encodeURIComponent(parsed.cleanQuery);
                  if (kind === "google_web") window.open(`https://www.google.com/search?q=${enc}`, "_blank", "noopener");
                  else if (kind === "google_ai") window.open(`https://www.google.com/search?udm=50&q=${enc}`, "_blank", "noopener");
                  else if (kind === "gemini") window.open(`https://gemini.google.com/app?q=${enc}`, "_blank", "noopener");
                  else if (kind === "hermes_chat") window.location.hash = "#/hermes";
                  onClose();
                }}
                className={`rounded-full px-3 py-1 text-[11px] font-semibold transition ${i === 0 ? "bg-[var(--faserf-accent)] text-white" : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] hover:opacity-85"}`}
              >
                {ACTION_LABELS[kind]}
              </button>
            ))}
          </div>
        )}
      </div>
    </div>,
    document.body,
  );
}
