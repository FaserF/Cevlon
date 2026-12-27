import { useCallback, useEffect, useState } from "react";
import { BookOpen, Brain, Pin, RefreshCw, RotateCcw, Search } from "lucide-react";
import { apiJson } from "../../lib/api";

interface MemoryEntry {
  id: string;
  title: string;
  content: string;
  pinned?: boolean;
}

interface WikiPage {
  repo: string;
  title: string;
  summary?: string;
  markdown?: string;
}

interface ReceiptItem {
  receipt_id?: string;
  id?: string;
  action: string;
  summary?: string;
  status?: string;
}

type MemoryTab = "search" | "pinned" | "wiki" | "receipts";

export function MemoryWikiPanel() {
  const [tab, setTab] = useState<MemoryTab>("search");
  const [query, setQuery] = useState("");
  const [entries, setEntries] = useState<MemoryEntry[]>([]);
  const [wikiPages, setWikiPages] = useState<WikiPage[]>([]);
  const [receipts, setReceipts] = useState<ReceiptItem[]>([]);
  const [noteTitle, setNoteTitle] = useState("");
  const [noteContent, setNoteContent] = useState("");
  const [wikiRepo, setWikiRepo] = useState("");
  const [notice, setNotice] = useState("");

  const searchMemory = useCallback(async (q: string) => {
    try {
      const res = await apiJson<{ entries?: MemoryEntry[]; receipts?: ReceiptItem[] }>("/api/v1/memory/search", {
        method: "POST",
        body: JSON.stringify({ query: q }),
      });
      setEntries(Array.isArray(res.entries) ? res.entries : []);
      if (Array.isArray(res.receipts)) setReceipts(res.receipts);
    } catch {
      setNotice("Memory search unavailable.");
    }
  }, []);

  const loadWiki = useCallback(async () => {
    try {
      const res = await apiJson<{ pages?: WikiPage[] }>("/api/v1/memory/wiki");
      setWikiPages(Array.isArray(res.pages) ? res.pages : []);
    } catch {
      setNotice("OpenWiki unavailable.");
    }
  }, []);

  const loadReceipts = useCallback(async () => {
    try {
      const res = await apiJson<{ receipts?: ReceiptItem[] }>("/api/v1/receipts");
      setReceipts(Array.isArray(res.receipts) ? res.receipts : []);
    } catch {
      setNotice("Action receipts unavailable.");
    }
  }, []);

  useEffect(() => {
    void searchMemory("");
    void loadWiki();
    void loadReceipts();
  }, [searchMemory, loadWiki, loadReceipts]);

  const addNote = async () => {
    if (!noteContent.trim()) return;
    try {
      await apiJson("/api/v1/memory/notes", {
        method: "POST",
        body: JSON.stringify({ title: noteTitle.trim() || "Note", content: noteContent.trim(), pinned: true }),
      });
      setNoteTitle("");
      setNoteContent("");
      setNotice("Saved note.");
      void searchMemory(query);
    } catch {
      setNotice("Failed saving note.");
    }
  };

  const togglePin = async (entry: MemoryEntry) => {
    try {
      await apiJson(`/api/v1/memory/notes/${encodeURIComponent(entry.id)}/pin`, {
        method: "POST",
        body: JSON.stringify({ pinned: !entry.pinned }),
      });
      setEntries((prev) => prev.map((e) => (e.id === entry.id ? { ...e, pinned: !e.pinned } : e)));
    } catch {
      setNotice("Failed updating pin.");
    }
  };

  const synthesizeWiki = async () => {
    if (!wikiRepo.includes("/")) {
      setNotice("Use owner/repo format.");
      return;
    }
    try {
      await apiJson("/api/v1/memory/wiki/synthesize", {
        method: "POST",
        body: JSON.stringify({ repo: wikiRepo.trim() }),
      });
      setWikiRepo("");
      setNotice("Synthesized OpenWiki page.");
      void loadWiki();
    } catch {
      setNotice("Failed synthesizing wiki.");
    }
  };

  const rollback = async (id: string) => {
    try {
      await apiJson(`/api/v1/receipts/${encodeURIComponent(id)}/rollback`, { method: "POST" });
      setNotice(`Rolled back ${id}.`);
      void loadReceipts();
    } catch {
      setNotice("Rollback failed.");
    }
  };

  const visibleEntries = tab === "pinned" ? entries.filter((e) => e.pinned) : entries;

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Brain className="h-4 w-4 text-accent" aria-hidden="true" />
          <h2 className="text-base font-semibold text-text">Memory, OpenWiki &amp; Receipts</h2>
        </div>
        <button
          type="button"
          onClick={() => {
            void searchMemory(query);
            void loadWiki();
            void loadReceipts();
          }}
          className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text"
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" /> Refresh
        </button>
      </div>

      <div className="flex flex-wrap gap-2" role="tablist" aria-label="Memory tabs">
        {([
          ["search", "Search & Notes"],
          ["pinned", "Pinned"],
          ["wiki", "OpenWiki"],
          ["receipts", "Action Receipts"],
        ] as const).map(([id, label]) => (
          <button
            key={id}
            type="button"
            role="tab"
            aria-selected={tab === id}
            onClick={() => setTab(id)}
            className={`rounded-full border px-3 py-1 text-xs transition focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent ${
              tab === id ? "border-accent bg-accent/15 text-text" : "border-border bg-surface text-text-muted hover:text-text"
            }`}
          >
            {label}
          </button>
        ))}
      </div>

      {notice && <p className="text-xs text-text-muted">{notice}</p>}

      {(tab === "search" || tab === "pinned") && (
        <div className="space-y-3">
          {tab === "search" && (
            <div className="grid gap-2 rounded-2xl border border-border bg-surface/50 p-3 sm:grid-cols-[1fr_auto]">
              <input
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Search memory notes…"
                className="rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text"
              />
              <button
                type="button"
                onClick={() => void searchMemory(query)}
                className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text"
              >
                <Search className="h-3.5 w-3.5" aria-hidden="true" /> Search
              </button>
              <input
                value={noteTitle}
                onChange={(e) => setNoteTitle(e.target.value)}
                placeholder="New note title"
                className="rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text sm:col-span-2"
              />
              <input
                value={noteContent}
                onChange={(e) => setNoteContent(e.target.value)}
                placeholder="Durable fact or note…"
                className="rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text"
              />
              <button
                type="button"
                onClick={() => void addNote()}
                className="rounded-xl bg-accent px-3 py-1.5 text-xs font-medium text-white"
              >
                Save Note
              </button>
            </div>
          )}

          {visibleEntries.length === 0 ? (
            <div className="rounded-2xl border border-border bg-surface/50 p-4 text-xs text-text-muted">
              No memory entries found.
            </div>
          ) : (
            visibleEntries.map((entry) => (
              <div key={entry.id} className="flex items-start justify-between gap-3 rounded-2xl border border-border bg-surface/60 p-4">
                <div>
                  <div className="text-sm font-semibold text-text">{entry.title}</div>
                  <p className="mt-1 text-xs text-text-muted">{entry.content}</p>
                </div>
                <button
                  type="button"
                  onClick={() => void togglePin(entry)}
                  aria-label={entry.pinned ? "Unpin note" : "Pin note"}
                  className="rounded-lg border border-border bg-surface p-1.5 text-text-muted hover:text-text"
                >
                  <Pin className={`h-3.5 w-3.5 ${entry.pinned ? "text-accent" : ""}`} aria-hidden="true" />
                </button>
              </div>
            ))
          )}
        </div>
      )}

      {tab === "wiki" && (
        <div className="space-y-3">
          <div className="flex gap-2">
            <input
              value={wikiRepo}
              onChange={(e) => setWikiRepo(e.target.value)}
              placeholder="owner/repo (e.g. FaserF/smarthome-launcher)"
              className="flex-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text"
            />
            <button
              type="button"
              onClick={() => void synthesizeWiki()}
              className="rounded-xl bg-accent px-3 py-1.5 text-xs font-medium text-white"
            >
              Synthesize
            </button>
          </div>
          {wikiPages.length === 0 ? (
            <div className="rounded-2xl border border-border bg-surface/50 p-4 text-xs text-text-muted">
              No OpenWiki pages yet. Synthesize a repository above.
            </div>
          ) : (
            wikiPages.map((page) => (
              <div key={page.repo} className="rounded-2xl border border-border bg-surface/60 p-4">
                <div className="flex items-center gap-2 text-sm font-semibold text-text">
                  <BookOpen className="h-4 w-4 text-accent" aria-hidden="true" /> {page.title}
                </div>
                <p className="mt-1 text-xs text-text-muted">{page.summary || page.repo}</p>
              </div>
            ))
          )}
        </div>
      )}

      {tab === "receipts" && (
        <div className="space-y-2">
          {receipts.length === 0 ? (
            <div className="rounded-2xl border border-border bg-surface/50 p-4 text-xs text-text-muted">
              No action receipts recorded yet.
            </div>
          ) : (
            receipts.map((r) => {
              const rid = r.receipt_id || r.id || "";
              return (
                <div key={rid || r.action} className="flex items-center justify-between gap-3 rounded-2xl border border-border bg-surface/60 px-4 py-3">
                  <div>
                    <div className="text-xs font-semibold text-text">{r.action}</div>
                    <div className="text-[11px] text-text-muted">{r.summary || r.status || "applied"}</div>
                  </div>
                  {rid && (
                    <button
                      type="button"
                      onClick={() => void rollback(rid)}
                      className="inline-flex items-center gap-1 rounded-lg border border-border bg-surface px-2.5 py-1 text-xs text-text"
                    >
                      <RotateCcw className="h-3 w-3" aria-hidden="true" /> Undo
                    </button>
                  )}
                </div>
              );
            })
          )}
        </div>
      )}
    </div>
  );
}
