import { useEffect, useState } from "react";
import { Heart, HardDrive, FolderOpen, Clock, Play, Pin, Search, ArrowLeftRight } from "lucide-react";
import { fetchRecentHistory, fetchUserLikes } from "../../media/mediaHubApi";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import type { MediaTrack } from "../../media/mediaTypes";
import {
  arrangeLibraryItems,
  loadLibraryOrderState,
  matchesFindInList,
  saveLibraryOrderState,
  type LibrarySortMode,
} from "../../media/musicParityKit";
import { OfflineModeBanner } from "./OfflineModeBanner";
import { PlaylistPortabilityModal } from "./PlaylistPortabilityModal";

type LibTab = "liked" | "offline" | "local" | "recent";

export function MediaLibraryView() {
  const mp = useMediaPlayer();
  const [tab, setTab] = useState<LibTab>("liked");
  const [liked, setLiked] = useState<MediaTrack[]>([]);
  const [recent, setRecent] = useState<MediaTrack[]>([]);
  const [localTracks, setLocalTracks] = useState<MediaTrack[]>([]);
  const [findQuery, setFindQuery] = useState("");
  const [sortMode, setSortMode] = useState<LibrarySortMode>(() => loadLibraryOrderState().sort);
  const [pinnedIds, setPinnedIds] = useState<string[]>(() => loadLibraryOrderState().pinnedIds);
  const [portabilityOpen, setPortabilityOpen] = useState(false);

  useEffect(() => {
    void fetchUserLikes().then((r) => setLiked(r.items ?? [])).catch(() => undefined);
    void fetchRecentHistory().then((r) => setRecent(r.items ?? [])).catch(() => undefined);
  }, []);

  const togglePin = (id: string) => {
    setPinnedIds((prev) => {
      const next = prev.includes(id) ? prev.filter((x) => x !== id) : [id, ...prev];
      saveLibraryOrderState(sortMode, next);
      return next;
    });
  };

  const changeSort = (next: LibrarySortMode) => {
    setSortMode(next);
    saveLibraryOrderState(next, pinnedIds);
  };

  const handleLocalFiles = (files: FileList | null) => {
    if (!files) return;
    const loaded: MediaTrack[] = Array.from(files)
      .filter((f) => f.type.startsWith("audio/") || /\.(mp3|flac|m4a|ogg|wav|opus)$/i.test(f.name))
      .map((f, idx) => ({
        id: `local:${f.name}:${idx}`,
        title: f.name.replace(/\.[^.]+$/, ""),
        artist: "Local Device File",
        provider: "local_file",
        type: "track",
        stream_url: URL.createObjectURL(f),
      }));
    setLocalTracks((prev) => [...loaded, ...prev]);
    setTab("local");
  };

  const rawList = tab === "liked" ? liked : tab === "recent" ? recent : tab === "local" ? localTracks : [];
  const list = arrangeLibraryItems(
    rawList.filter((t) => matchesFindInList(findQuery, t.title, t.artist, t.album)),
    sortMode,
    new Set(pinnedIds),
  );

  return (
    <div className="space-y-4">
      <OfflineModeBanner />
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap gap-1.5 text-xs">
          {([
            ["liked", "Liked", Heart],
            ["offline", "Offline", HardDrive],
            ["local", "Local Files", FolderOpen],
            ["recent", "Recent", Clock],
          ] as const).map(([id, label, Icon]) => (
            <button
              key={id}
              type="button"
              onClick={() => setTab(id)}
              className={`flex items-center gap-1.5 rounded-full px-3 py-1 font-medium ${tab === id ? "bg-ok text-on-accent" : "bg-surface-2 text-text"}`}
            >
              <Icon className="h-3.5 w-3.5" /> {label}
            </button>
          ))}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => setPortabilityOpen(true)}
            className="inline-flex items-center gap-1 rounded-lg border border-border-strong bg-surface-2/70 px-2.5 py-1.5 text-xs hover:bg-surface-3/80"
          >
            <ArrowLeftRight className="h-3.5 w-3.5" /> CSV / M3U / JSON
          </button>
          <label className="cursor-pointer rounded-lg border border-border-strong bg-surface-2/70 px-3 py-1.5 text-xs hover:bg-surface-3/80">
            Add Local Audio
            <input type="file" accept="audio/*" multiple className="hidden" onChange={(e) => handleLocalFiles(e.target.files)} />
          </label>
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-2 text-xs">
        <div className="relative flex-1 min-w-[180px]">
          <Search className="pointer-events-none absolute left-2.5 top-2 h-3.5 w-3.5 text-text-muted" />
          <input
            value={findQuery}
            onChange={(e) => setFindQuery(e.target.value)}
            placeholder="Find in library…"
            className="w-full rounded-lg border border-border bg-surface-2/70 py-1.5 pl-8 pr-3 text-xs text-text"
          />
        </div>
        <select
          aria-label="Sort library"
          value={sortMode}
          onChange={(e) => changeSort(e.target.value as LibrarySortMode)}
          className="rounded-lg border border-border bg-surface-2/70 px-2.5 py-1.5 text-xs text-text"
        >
          <option value="custom">Custom</option>
          <option value="recents">Recents</option>
          <option value="recently_added">Recently Added</option>
          <option value="alphabetical">A–Z</option>
          <option value="creator">Creator</option>
        </select>
      </div>

      {tab === "offline" && (
        <div className="rounded-xl border border-border bg-surface-2/70 p-4 text-xs text-text-muted">
          Offline OPFS audio storage is ready. Tracks cached for offline playback in this browser appear here automatically.
        </div>
      )}

      {tab !== "offline" && list.length === 0 && (
        <div className="rounded-xl border border-border bg-surface-2/70 p-4 text-xs text-text-muted">
          No items in {tab} yet.
        </div>
      )}

      <div className="space-y-1.5">
        {list.map((track, idx) => {
          const pinned = pinnedIds.includes(track.id);
          return (
            <div key={`${track.id}-${idx}`} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-surface-2/70 px-3 py-2 text-xs">
              <div className="min-w-0 flex-1">
                <div className="truncate font-semibold text-text">{track.title}</div>
                <div className="truncate text-text-muted">{track.artist}</div>
              </div>
              <button
                type="button"
                onClick={() => togglePin(track.id)}
                aria-label={pinned ? `Unpin ${track.title}` : `Pin ${track.title}`}
                className={`rounded-lg p-1.5 ${pinned ? "bg-ok-soft text-ok" : "text-text-muted hover:bg-surface-3/80"}`}
              >
                <Pin className="h-3.5 w-3.5" />
              </button>
              <button type="button" onClick={() => void mp.playTrack(track, list)} className="rounded-lg bg-ok p-1.5 text-on-accent" aria-label={`Play ${track.title}`}>
                <Play className="h-3.5 w-3.5" />
              </button>
            </div>
          );
        })}
      </div>

      <PlaylistPortabilityModal
        open={portabilityOpen}
        tracks={list}
        playlistName={`Cevlon ${tab}`}
        onClose={() => setPortabilityOpen(false)}
        onImportTracks={(imported) => {
          setLocalTracks((prev) => [...imported, ...prev]);
          setTab("local");
        }}
      />
    </div>
  );
}
