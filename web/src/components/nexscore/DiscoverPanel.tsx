// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { apiFetch } from "../../lib/api";

interface DiscoverItem {
  id: string;
  title: string;
  platform: string;
  price?: number;
  discount_percent?: number;
  source?: string;
  url?: string;
  cover_url?: string;
}

/** Native NexScore Game Discovery, Open-Source Android Games, Wishlist & optional Prowlarr/SABnzbd requests. */
export function DiscoverPanel() {
  const [query, setQuery] = useState("");
  const [items, setItems] = useState<DiscoverItem[]>([]);
  const [openSource, setOpenSource] = useState<DiscoverItem[]>([]);
  const [wishlist, setWishlist] = useState<DiscoverItem[]>([]);
  const [indexerEnabled, setIndexerEnabled] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  const loadTrending = async () => {
    try {
      const [tRes, wRes] = await Promise.all([
        apiFetch("/api/v1/nexscore/discover/trending"),
        apiFetch("/api/v1/nexscore/discover/wishlist"),
      ]);
      if (tRes.ok) {
        const d = (await tRes.json()) as { results?: DiscoverItem[]; opensource_android?: DiscoverItem[]; indexer_requests_enabled?: boolean };
        setItems(d.results ?? []);
        setOpenSource(d.opensource_android ?? []);
        setIndexerEnabled(Boolean(d.indexer_requests_enabled));
      }
      if (wRes.ok) {
        const w = (await wRes.json()) as { items?: DiscoverItem[] };
        setWishlist(w.items ?? []);
      }
    } catch {
      setNotice("Offline — open-source catalog available when connected.");
    }
  };

  useEffect(() => { void loadTrending(); }, []);

  const searchGames = async () => {
    if (!query.trim()) { void loadTrending(); return; }
    try {
      const res = await apiFetch(`/api/v1/nexscore/discover/search?q=${encodeURIComponent(query.trim())}`);
      if (res.ok) {
        const d = (await res.json()) as { results?: DiscoverItem[] };
        setItems(d.results ?? []);
      }
    } catch {
      setNotice("Search unavailable offline.");
    }
  };

  const addWish = async (item: DiscoverItem) => {
    try {
      const res = await apiFetch("/api/v1/nexscore/discover/wishlist", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ id: item.id, title: item.title, platform: item.platform, cover_url: item.cover_url ?? "" }),
      });
      if (res.ok) {
        setNotice(`Saved "${item.title}" to wishlist`);
        void loadTrending();
      }
    } catch {
      setNotice("Failed saving wishlist item.");
    }
  };

  const requestRelease = async (item: DiscoverItem) => {
    const res = await apiFetch("/api/v1/nexscore/discover/request", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ title: item.title, platform: item.platform }),
    });
    setNotice(res.ok ? `Requested "${item.title}"` : "Indexer request unavailable.");
  };

  return (
    <div className="space-y-4">
      <div className="flex gap-2">
        <input
          aria-label="Search games"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          onKeyDown={(e) => { if (e.key === "Enter") void searchGames(); }}
          placeholder="Search PC, Steam, or open-source Android games..."
          className="flex-1 rounded-xl border border-border bg-bg px-3 py-2 text-xs text-text"
        />
        <button type="button" onClick={() => void searchGames()} className="rounded-xl bg-accent px-4 py-2 text-xs font-semibold text-on-accent">Search</button>
      </div>
      {notice && <div className="rounded-xl border border-ok/30 bg-ok-soft px-3 py-1.5 text-xs text-ok">{notice}</div>}

      <section className="space-y-2">
        <h3 className="text-xs font-bold uppercase tracking-wider text-text-muted">Open-Source Android Games (F-Droid &amp; GitHub)</h3>
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-3">
          {openSource.map((g) => (
            <div key={g.id} className="flex items-center justify-between gap-2 rounded-2xl border border-border bg-surface p-3 text-xs">
              <div>
                <div className="font-semibold text-text">{g.title}</div>
                <div className="text-text-muted">{g.platform} · {g.source?.toUpperCase()}</div>
              </div>
              <button type="button" onClick={() => void addWish(g)} className="rounded-lg bg-surface-2 px-2.5 py-1 text-[11px] font-medium">+ Wishlist</button>
            </div>
          ))}
        </div>
      </section>

      {wishlist.length > 0 && (
        <section className="space-y-2">
          <h3 className="text-xs font-bold uppercase tracking-wider text-text-muted">Wishlist ({wishlist.length})</h3>
          <div className="flex flex-wrap gap-2">
            {wishlist.map((w) => (
              <span key={w.id} className="rounded-full border border-border bg-surface-2 px-3 py-1 text-xs text-text">{w.title}</span>
            ))}
          </div>
        </section>
      )}

      <section className="space-y-2">
        <h3 className="text-xs font-bold uppercase tracking-wider text-text-muted">Trending &amp; Search Results</h3>
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
          {items.map((g) => (
            <div key={g.id} className="flex items-center justify-between gap-3 rounded-2xl border border-border bg-surface p-3 text-xs">
              <div className="min-w-0">
                <div className="truncate font-semibold text-text">{g.title}</div>
                <div className="text-text-muted">
                  {g.platform}
                  {typeof g.price === "number" && g.price > 0 ? ` · ${g.price.toFixed(2)}€` : " · Free / TBD"}
                  {g.discount_percent ? ` (-${g.discount_percent}%)` : ""}
                </div>
              </div>
              <div className="flex shrink-0 gap-1.5">
                <button type="button" onClick={() => void addWish(g)} className="rounded-lg border border-border px-2 py-1">Save</button>
                {indexerEnabled && (
                  <button type="button" onClick={() => void requestRelease(g)} className="rounded-lg bg-accent px-2 py-1 font-semibold text-on-accent">Request</button>
                )}
              </div>
            </div>
          ))}
        </div>
      </section>
    </div>
  );
}
