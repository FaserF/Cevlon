import { useCallback, useEffect, useState } from "react";
import { Bookmark, BookmarkCheck, ExternalLink, Newspaper, RefreshCw, Brain } from "lucide-react";
import { apiJson } from "../../lib/api";
import { safeExternalLinkProps } from "../../lib/urlSafety";

interface NewsItem {
  id: string;
  title: string;
  source?: string;
  category?: string;
  summary?: string;
  url?: string;
  saved?: boolean;
}

const CATEGORIES = ["all", "saved", "tech", "home", "finance"];

export function NewsReaderPanel() {
  const [category, setCategory] = useState("all");
  const [articles, setArticles] = useState<NewsItem[]>([]);
  const [selected, setSelected] = useState<NewsItem | null>(null);
  const [loading, setLoading] = useState(false);
  const [notice, setNotice] = useState("");

  const load = useCallback(async (cat: string) => {
    setLoading(true);
    try {
      const qs = cat === "all" ? "" : `?category=${encodeURIComponent(cat)}`;
      const res = await apiJson<{ articles?: NewsItem[] }>(`/api/v1/news${qs}`);
      setArticles(Array.isArray(res.articles) ? res.articles : []);
      setNotice("");
    } catch {
      setNotice("News feed unavailable.");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load(category);
  }, [category, load]);

  const toggleBookmark = async (item: NewsItem) => {
    const nextSaved = !item.saved;
    try {
      await apiJson("/api/v1/news/bookmarks", {
        method: "POST",
        body: JSON.stringify({ article_id: item.id, saved: nextSaved, title: item.title, url: item.url || "" }),
      });
      setArticles((prev) => prev.map((a) => (a.id === item.id ? { ...a, saved: nextSaved } : a)));
      setNotice(nextSaved ? "Saved bookmark." : "Removed bookmark.");
    } catch {
      setNotice("Could not update bookmark.");
    }
  };

  const saveToMemory = async (item: NewsItem) => {
    try {
      await apiJson("/api/v1/memory/notes", {
        method: "POST",
        body: JSON.stringify({
          title: item.title,
          content: item.summary || item.url || item.title,
          pinned: true,
          tags: ["news"],
        }),
      });
      setNotice("Saved summary to Hermes Memory.");
    } catch {
      setNotice("Could not save to Memory.");
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Newspaper className="h-4 w-4 text-accent" aria-hidden="true" />
          <h2 className="text-base font-semibold text-text">News &amp; Briefings</h2>
        </div>
        <button
          type="button"
          onClick={() => void load(category)}
          disabled={loading}
          className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" /> Refresh
        </button>
      </div>

      <div className="flex flex-wrap gap-2" role="tablist" aria-label="News categories">
        {CATEGORIES.map((cat) => (
          <button
            key={cat}
            type="button"
            role="tab"
            aria-selected={category === cat}
            onClick={() => setCategory(cat)}
            className={`rounded-full border px-3 py-1 text-xs capitalize transition focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent ${
              category === cat ? "border-accent bg-accent/15 text-text" : "border-border bg-surface text-text-muted hover:text-text"
            }`}
          >
            {cat}
          </button>
        ))}
      </div>

      {notice && <p className="text-xs text-text-muted">{notice}</p>}

      {selected && (
        <article className="rounded-2xl border border-accent/40 bg-surface p-4 space-y-2">
          <div className="flex items-start justify-between gap-2">
            <h3 className="text-sm font-semibold text-text">{selected.title}</h3>
            <button type="button" onClick={() => setSelected(null)} className="text-xs text-text-muted hover:text-text">
              Close
            </button>
          </div>
          <p className="text-xs text-text-muted">{selected.summary || "Open the original article for full content."}</p>
          {(() => {
            const linkProps = safeExternalLinkProps(selected.url);
            return linkProps ? (
              <a
                {...linkProps}
                className="inline-flex items-center gap-1 text-xs font-medium text-accent hover:underline"
              >
                Read original <ExternalLink className="h-3 w-3" aria-hidden="true" />
              </a>
            ) : null;
          })()}
        </article>
      )}

      {articles.length === 0 ? (
        <div className="rounded-2xl border border-border bg-surface/50 p-4 text-xs text-text-muted">
          No articles in this category yet.
        </div>
      ) : (
        <div className="space-y-2">
          {articles.map((item) => (
            <div key={item.id} className="flex flex-wrap items-start justify-between gap-3 rounded-2xl border border-border bg-surface/60 p-4">
              <div className="min-w-0 flex-1">
                <button
                  type="button"
                  onClick={() => setSelected(item)}
                  className="text-left text-sm font-semibold text-text hover:text-accent focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent"
                >
                  {item.title}
                </button>
                <p className="mt-1 text-xs text-text-muted">{item.source || "Feed"} · {item.summary || ""}</p>
              </div>
              <div className="flex gap-2">
                <button
                  type="button"
                  onClick={() => void toggleBookmark(item)}
                  aria-label={item.saved ? "Remove bookmark" : "Bookmark article"}
                  className="rounded-lg border border-border bg-surface p-1.5 text-text-muted hover:text-text focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent"
                >
                  {item.saved ? (
                    <BookmarkCheck className="h-3.5 w-3.5 text-accent" aria-hidden="true" />
                  ) : (
                    <Bookmark className="h-3.5 w-3.5" aria-hidden="true" />
                  )}
                </button>
                <button
                  type="button"
                  onClick={() => void saveToMemory(item)}
                  aria-label="Save article to Memory"
                  className="rounded-lg border border-border bg-surface p-1.5 text-text-muted hover:text-text focus-visible:outline focus-visible:outline-2 focus-visible:outline-accent"
                >
                  <Brain className="h-3.5 w-3.5" aria-hidden="true" />
                </button>
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
