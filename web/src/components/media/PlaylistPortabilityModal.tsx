// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { createPortal } from "react-dom";
import { Download, Upload, X } from "lucide-react";
import type { MediaTrack } from "../../media/mediaTypes";
import {
  formatExportifyCsv,
  formatM3u,
  formatPlaylistJson,
  parseExportifyCsv,
  planPlaylistMerge,
  type PlaylistMergePlan,
} from "../../media/musicParityKit";

interface Props {
  open: boolean;
  tracks: MediaTrack[];
  playlistName?: string;
  onClose: () => void;
  onImportTracks: (tracks: MediaTrack[]) => void;
}

function triggerDownload(filename: string, content: string, mime: string) {
  const blob = new Blob([content], { type: mime });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = filename;
  a.click();
  URL.revokeObjectURL(url);
}

export function PlaylistPortabilityModal({
  open,
  tracks,
  playlistName = "Cevlon Playlist",
  onClose,
  onImportTracks,
}: Props) {
  const [status, setStatus] = useState("");
  const [dragging, setDragging] = useState(false);
  const [pendingPlan, setPendingPlan] = useState<{ plan: PlaylistMergePlan; incoming: MediaTrack[] } | null>(null);
  if (!open || typeof document === "undefined") return null;

  const handleFile = async (file: File | undefined) => {
    if (!file) return;
    const text = await file.text();
    let incoming: MediaTrack[] = [];
    if (file.name.toLowerCase().endsWith(".json")) {
      try {
        const obj = JSON.parse(text) as { tracks?: Array<Record<string, unknown>> };
        incoming = (obj.tracks ?? []).map((t, i) => ({
          id: String(t.id || t.uri || `json:${i}`),
          title: String(t.title || "Track"),
          artist: String(t.artist || ""),
          album: String(t.album || ""),
          stream_url: String(t.uri || t.stream_url || ""),
          duration_s: Math.round(Number(t.duration_ms ?? 0) / 1000) || undefined,
          provider: "imported",
          type: "track",
        }));
      } catch {
        setStatus("Invalid JSON playlist file.");
        return;
      }
    } else {
      incoming = parseExportifyCsv(text).map((t, i) => ({
        id: t.uri || `csv:${i}:${t.title}`,
        title: t.title,
        artist: t.artist,
        album: t.album,
        stream_url: t.uri.startsWith("http") ? t.uri : undefined,
        duration_s: t.duration_ms > 0 ? Math.round(t.duration_ms / 1000) : undefined,
        provider: "imported",
        type: "track",
      }));
    }
    const plan = planPlaylistMerge(
      tracks.map((t) => t.stream_url || t.id),
      incoming.map((t) => t.stream_url || t.id),
    );
    if (plan.hasDuplicates) {
      setPendingPlan({ plan, incoming });
      setStatus(`Found ${plan.duplicateCount} duplicate(s) out of ${incoming.length} track(s).`);
    } else {
      onImportTracks(incoming);
      setStatus(`Imported ${incoming.length} track(s).`);
    }
  };

  return createPortal(
    <div className="fixed inset-0 z-50 grid place-items-center bg-black/60 p-4 backdrop-blur-sm">
      <div className="w-full max-w-md space-y-4 rounded-2xl border border-border bg-surface-1 p-5 text-xs text-text shadow-2xl">
        <div className="flex items-center justify-between">
          <h3 className="text-sm font-semibold">Playlist Portability</h3>
          <button type="button" onClick={onClose} aria-label="Close portability dialog" className="rounded-lg p-1 hover:bg-surface-2">
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            onClick={() => {
              triggerDownload("playlist.csv", formatExportifyCsv(tracks), "text/csv;charset=utf-8");
              setStatus(`Exported ${tracks.length} track(s) to CSV.`);
            }}
            className="inline-flex items-center gap-1.5 rounded-lg bg-ok px-3 py-1.5 font-semibold text-on-accent"
          >
            <Download className="h-3.5 w-3.5" /> CSV (Exportify)
          </button>
          <button
            type="button"
            onClick={() => {
              triggerDownload("playlist.m3u", formatM3u(tracks), "audio/x-mpegurl;charset=utf-8");
              setStatus(`Exported ${tracks.length} track(s) to M3U.`);
            }}
            className="inline-flex items-center gap-1.5 rounded-lg border border-border bg-surface-2 px-3 py-1.5"
          >
            <Download className="h-3.5 w-3.5" /> M3U
          </button>
          <button
            type="button"
            onClick={() => {
              triggerDownload("playlist.json", formatPlaylistJson(playlistName, tracks), "application/json;charset=utf-8");
              setStatus(`Exported ${tracks.length} track(s) to JSON.`);
            }}
            className="inline-flex items-center gap-1.5 rounded-lg border border-border bg-surface-2 px-3 py-1.5"
          >
            <Download className="h-3.5 w-3.5" /> JSON
          </button>
        </div>

        <label
          onDragOver={(e) => {
            e.preventDefault();
            setDragging(true);
          }}
          onDragLeave={() => setDragging(false)}
          onDrop={(e) => {
            e.preventDefault();
            setDragging(false);
            void handleFile(e.dataTransfer.files?.[0]);
          }}
          className={`inline-flex cursor-pointer items-center gap-1.5 rounded-lg border border-dashed px-3 py-2 transition-colors ${
            dragging ? "border-ok bg-ok/10 text-ok" : "border-border-strong bg-surface-2/60 hover:bg-surface-2"
          }`}
        >
          <Upload className="h-3.5 w-3.5" /> Import CSV or JSON (click or drop)
          <input type="file" accept=".csv,.json,text/csv,application/json" className="hidden" onChange={(e) => void handleFile(e.target.files?.[0])} />
        </label>

        {pendingPlan && (
          <div className="space-y-2 rounded-xl border border-warn/40 bg-warn-soft p-3">
            <div className="font-medium">
              {pendingPlan.plan.allDuplicate
                ? "All imported tracks are already in the list."
                : `${pendingPlan.plan.fresh.length} new track(s), ${pendingPlan.plan.duplicateCount} duplicate(s).`}
            </div>
            <div className="flex gap-2">
              {!pendingPlan.plan.allDuplicate && (
                <button
                  type="button"
                  onClick={() => {
                    const freshSet = new Set(pendingPlan.plan.fresh);
                    onImportTracks(pendingPlan.incoming.filter((t) => freshSet.has(t.stream_url || t.id)));
                    setPendingPlan(null);
                    setStatus(`Added ${pendingPlan.plan.fresh.length} new track(s).`);
                  }}
                  className="rounded-lg bg-ok px-2.5 py-1 font-semibold text-on-accent"
                >
                  Add new ones
                </button>
              )}
              <button
                type="button"
                onClick={() => {
                  onImportTracks(pendingPlan.incoming);
                  setPendingPlan(null);
                  setStatus(`Added all ${pendingPlan.incoming.length} track(s).`);
                }}
                className="rounded-lg border border-border bg-surface-2 px-2.5 py-1"
              >
                Add all
              </button>
              <button type="button" onClick={() => setPendingPlan(null)} className="rounded-lg px-2.5 py-1 text-text-muted">
                Cancel
              </button>
            </div>
          </div>
        )}

        {status && <div className="text-ok">{status}</div>}
      </div>
    </div>,
    document.body,
  );
}
