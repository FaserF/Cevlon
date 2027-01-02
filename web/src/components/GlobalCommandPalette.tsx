// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Mic, MicOff, Search, X } from "lucide-react";
import { GlobalCommandPaletteResults, type PaletteResultItem } from "./GlobalCommandPaletteResults";
import { fetchLiveTvChannels, searchCinemaCatalog } from "../media/cinemaApi";
import { searchMediaCatalog } from "../media/mediaHubApi";
import { searchVideos } from "../media/videoApi";
import type { MediaTrack } from "../media/mediaTypes";
import { apiFetch } from "../lib/api";
import { useDialogA11y } from "../lib/useDialogA11y";
import { shouldTriggerEmptyBackspace, useEdgeBump, useRejectShake } from "../lib/useQolMotion";
import type { MediaSuiteTab } from "../lib/routeResolver";
import {
  buildInAppDeepSearchItems,
  cleanMediaSubtitle,
  evaluateLocalInstantAnswer,
  externalDebounceMsFor,
  fetchLiveInstantAnswer,
  looksLikeMathExpression,
  parseSearchQuery,
  rankMediaScore,
  rankSearchState,
  readLocalHabitBoost,
  recommendSearchActions,
  recordSearchSelectionSignal,
  scoreCusmMatch,
  shouldTriggerExternalSearch,
  SLASH_COMMANDS,
  webSearchPersonalizer,
  type SearchActionKind,
  type UniversalSearchItem,
} from "../lib/universalSearchEngine";

export interface PaletteNavCommand {
  id: string;
  title: string;
  group: string;
  onSelect: () => void;
}

export interface GlobalCommandPaletteProps {
  open: boolean;
  onClose: () => void;
  navCommands: PaletteNavCommand[];
  onGoMedia: (tab: MediaSuiteTab) => void;
  onPlayMusicTrack?: (track: MediaTrack) => void;
}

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
  const [instantItem, setInstantItem] = useState<PaletteResultItem | null>(null);
  const [expandedSections, setExpandedSections] = useState<Record<string, boolean>>({});
  const [showHiddenSections, setShowHiddenSections] = useState(false);
  const [recents, setRecents] = useState<string[]>(() => webSearchPersonalizer.getRecentQueries(5));
  const recognitionRef = useRef<{ stop: () => void } | null>(null);
  const inputRef = useRef<HTMLInputElement | null>(null);
  const dialogRef = useDialogA11y({ open, onClose, initialFocusRef: inputRef });
  const rejectShake = useRejectShake();
  const edgeBump = useEdgeBump();
  const parsed = useMemo(() => parseSearchQuery(query), [query]);

  useEffect(() => {
    if (!open) return;
    setRecents(webSearchPersonalizer.getRecentQueries(5));
    void webSearchPersonalizer.pullRemoteProfile().then((ok) => {
      if (ok) setRecents(webSearchPersonalizer.getRecentQueries(5));
    });
  }, [open]);

  useEffect(() => {
    setExpandedSections({});
    setShowHiddenSections(false);
    const q = query.trim();
    if (!open || q.length < 4 || parsed.isExplicitCommand) {
      setInstantItem(null);
      return;
    }
    let cancelled = false;
    const t = window.setTimeout(() => {
      void fetchLiveInstantAnswer(q, true).then((hit) => {
        if (cancelled || !hit) return;
        const copyVal = (hit.payload as { copyValue?: string } | undefined)?.copyValue ?? hit.title;
        setInstantItem({
          id: hit.id,
          title: hit.title,
          subtitle: hit.subtitle,
          group: hit.badge ?? "Instant Answer",
          kind: "nav",
          score: hit.baseScore,
          onSelect: () => { void navigator.clipboard?.writeText(copyVal); },
        });
      });
    }, 260);
    return () => { cancelled = true; window.clearTimeout(t); };
  }, [open, query, parsed.isExplicitCommand]);

  const speechSupported =
    typeof window !== "undefined" &&
    Boolean(
      (window as unknown as Record<string, unknown>).SpeechRecognition ||
        (window as unknown as Record<string, unknown>).webkitSpeechRecognition,
    );

  useEffect(() => {
    if (!open && recognitionRef.current) { recognitionRef.current.stop(); recognitionRef.current = null; setListening(false); }
  }, [open]);
  useEffect(() => () => { recognitionRef.current?.stop(); recognitionRef.current = null; }, []);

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
    try {
      rec.start();
      setListening(true);
    } catch {
      recognitionRef.current = null;
      setListening(false);
    }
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
                window.history.replaceState(window.history.state, "", url.toString());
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
        const tasks = (scrumRes.value as { tasks?: Array<{ id?: string; task_id?: string; issue_key?: string; title?: string; status?: string; sprint?: string; repo_full_name?: string; priority?: string }> }).tasks ?? [];
        for (const t of tasks.slice(0, 5)) {
          const key = t.issue_key || t.task_id || t.id;
          if (!key || !t.title) continue;
          const sc = q ? scoreCusmMatch(q, t.title, `${t.status ?? ""} ${t.repo_full_name ?? ""} ${t.priority ?? ""} ${t.sprint ?? ""}`) : 75;
          if (sc <= 0) continue;
          out.push({ id: `scrum:${key}`, title: t.title, subtitle: [t.status, t.repo_full_name || t.priority || t.sprint].filter(Boolean).join(" · "), group: "Scrum", kind: "scrum", score: sc, onSelect: () => { window.location.hash = `#/scrum/${encodeURIComponent(key)}`; } });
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

  const isShortAppOnly = !parsed.isExplicitCommand && parsed.scope === "all" && parsed.cleanQuery.trim().length >= 1 && parsed.cleanQuery.trim().length <= 2 && !looksLikeMathExpression(parsed.cleanQuery);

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
    const localInstant = q.length >= 2 ? evaluateLocalInstantAnswer(q, true) : null;
    const localInstantEntry: PaletteResultItem[] = localInstant
      ? [{
          id: localInstant.id,
          title: localInstant.title,
          subtitle: localInstant.subtitle,
          group: localInstant.badge ?? "Instant",
          kind: "nav",
          score: localInstant.baseScore,
          onSelect: () => {
            const p = localInstant.payload as { url?: string; copyValue?: string } | undefined;
            if (p?.url) window.open(p.url, "_blank", "noopener");
            else if (p?.copyValue) void navigator.clipboard?.writeText(p.copyValue);
          },
        }]
      : [];
    const matchedNav: PaletteResultItem[] = navCommands
      .map((c) => ({ c, s: q ? scoreCusmMatch(q, c.title, c.group) : 50 }))
      .filter(({ s }) => s > 0)
      .map(({ c, s }) => ({ id: c.id, title: c.title, group: c.group, kind: "nav" as const, score: s + readLocalHabitBoost(c.id), onSelect: c.onSelect }));
    if (isShortAppOnly) return matchedNav.sort((a, b) => b.score - a.score);
    const liveInstant = instantItem ? [instantItem] : [];
    const merged = [...localInstantEntry, ...liveInstant, ...remoteItems, ...matchedNav];
    return merged.sort((a, b) => b.score - a.score);
  }, [navCommands, parsed, query, remoteItems, instantItem, isShortAppOnly]);

  const rankedState = useMemo(() => {
    const byId = new Map(items.map((it) => [it.id, it]));
    const usItems: UniversalSearchItem<PaletteResultItem>[] = items.map((it) => ({
      id: it.id,
      kind: it.kind === "cinema" || it.kind === "video" || it.kind === "livetv" ? "media_item"
        : it.kind === "music" ? "music_track"
        : it.kind === "scrum" ? "scrum_task"
        : it.kind === "hermes" ? "hermes_memory"
        : it.id.startsWith("calc:") ? "calculator_converter"
        : it.id.startsWith("url:") ? "direct_url"
        : it.id.startsWith("instant:") || it.id.startsWith("clock:") ? "instant_answer"
        : "app",
      scope: it.kind === "cinema" || it.kind === "video" || it.kind === "livetv" ? "media"
        : it.kind === "music" ? "music"
        : it.kind === "scrum" ? "scrum"
        : it.kind === "hermes" ? "hermes"
        : it.id.startsWith("calc:") || it.id.startsWith("url:") || it.id.startsWith("instant:") || it.id.startsWith("clock:") ? "system"
        : "apps",
      title: it.title,
      subtitle: it.subtitle,
      badge: it.group,
      baseScore: it.score,
      payload: it,
    }));
    const state = rankSearchState(query, usItems, webSearchPersonalizer, {
      zeroQueryApps: usItems.filter((x) => x.scope === "apps"),
    });
    return { state, byId };
  }, [items, query]);

  const navItems = useMemo(() => {
    if (parsed.showCommandPalette) return items;
    const out: PaletteResultItem[] = [];
    if (rankedState.state.topHit?.payload) out.push(rankedState.state.topHit.payload);
    const sections = showHiddenSections
      ? [...rankedState.state.sections, ...rankedState.state.hiddenSections]
      : rankedState.state.sections;
    for (const sec of sections) {
      const list = expandedSections[sec.scope] ? [...sec.items, ...sec.overflowItems] : sec.items;
      for (const u of list) if (u.payload) out.push(u.payload);
    }
    return out.length > 0 ? out : items;
  }, [parsed.showCommandPalette, items, rankedState.state, showHiddenSections, expandedSections]);

  const inAppChips = useMemo(
    () => (isShortAppOnly || parsed.showCommandPalette || parsed.cleanQuery.trim().length < 3 ? [] : buildInAppDeepSearchItems(parsed.cleanQuery, true, 5)),
    [isShortAppOnly, parsed, query],
  );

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
    const shownTop = rankedState.state.topHit;
    const clean = parsed.cleanQuery.trim();
    if (shownTop && shownTop.id !== item.id && clean.length >= 2) {
      webSearchPersonalizer.recordImpressionSkip(shownTop.id, item.id, clean);
    }
    webSearchPersonalizer.recordSelection(
      { id: item.id, scope: item.kind === "nav" ? "apps" : item.kind === "livetv" ? "media" : item.kind === "video" ? "media" : item.kind === "cinema" ? "media" : item.kind, title: item.title, subtitle: item.subtitle },
      clean,
    );
    setRecents(webSearchPersonalizer.getRecentQueries(5));
    recordSearchSelectionSignal(item, clean);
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
            ref={inputRef} type="search" role="combobox" aria-label="Search commands and apps" aria-expanded="true" aria-controls="global-palette-list" aria-activedescendant={navItems[activeIdx]?.id}
            value={query} onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === "Escape") onClose();
              else if (shouldTriggerEmptyBackspace(e.key, query)) { rejectShake.trigger(true); }
              else if (e.key === "ArrowDown") {
                e.preventDefault();
                if (navItems.length === 0 || activeIdx >= navItems.length - 1) edgeBump.bump("down");
                else setActiveIdx((i) => Math.min(navItems.length - 1, i + 1));
              }
              else if (e.key === "ArrowUp") {
                e.preventDefault();
                if (navItems.length === 0 || activeIdx <= 0) edgeBump.bump("up");
                else setActiveIdx((i) => Math.max(0, i - 1));
              }
              else if (e.key === "Enter") {
                e.preventDefault();
                if (!navItems[activeIdx]) rejectShake.trigger();
                else choose(navItems[activeIdx]);
              }
            }}
            placeholder="Search apps, /ha, /scrum, /hermes, /med, or navigate…"
            className="w-full rounded-md bg-transparent text-sm text-[var(--faserf-text)] placeholder-[var(--faserf-text-subtle)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
          />
          {query && (
            <button type="button" aria-label="Clear search" onClick={() => { setQuery(""); inputRef.current?.focus(); }} className="faserf-pressable grid min-h-[36px] min-w-[36px] shrink-0 place-items-center rounded-full text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]">
              <X className="h-3.5 w-3.5" aria-hidden="true" />
            </button>
          )}
          {speechSupported && (
            <button type="button" aria-label={listening ? "Stop voice search" : "Start voice search"} onClick={toggleVoiceSearch} className={`grid min-h-[36px] min-w-[36px] shrink-0 place-items-center rounded-full transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] ${listening ? "bg-err/20 text-err ring-2 ring-err/50" : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)]"}`}>
              {listening ? <MicOff className="h-4 w-4" aria-hidden="true" /> : <Mic className="h-4 w-4" aria-hidden="true" />}
            </button>
          )}
          <button type="button" aria-label="Close command palette" onClick={onClose} className="grid min-h-[36px] min-w-[36px] shrink-0 place-items-center rounded-full text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]">
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>

        <GlobalCommandPaletteResults
          loading={loading}
          isShortAppOnly={isShortAppOnly}
          showZeroQuery={!query.trim() && !parsed.isExplicitCommand}
          showCommandPalette={parsed.showCommandPalette}
          speechSupported={speechSupported}
          recents={recents}
          items={items}
          activeIdx={activeIdx}
          rankedState={rankedState.state}
          activeItemId={navItems[activeIdx]?.id}
          expandedSections={expandedSections}
          showHiddenSections={showHiddenSections}
          inAppChips={inAppChips}
          onSetActiveIdx={setActiveIdx}
          onChoose={choose}
          onSetQuery={setQuery}
          onToggleVoice={toggleVoiceSearch}
          onClearRecents={() => { webSearchPersonalizer.clearRecentQueries(); setRecents([]); }}
          onToggleSection={(scope) => setExpandedSections((p) => ({ ...p, [scope]: !p[scope] }))}
          onToggleHiddenSections={() => setShowHiddenSections((v) => !v)}
          onClose={onClose}
        />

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
                  else if (kind === "ha_assist") window.location.hash = parsed.cleanQuery ? `#/smarthome?assist=${enc}` : "#/smarthome";
                  else if (kind === "hermes_chat") window.location.hash = parsed.cleanQuery ? `#/hermes?q=${enc}` : "#/hermes";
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
