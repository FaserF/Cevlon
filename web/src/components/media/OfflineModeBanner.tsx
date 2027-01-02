// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { WifiOff, X } from "lucide-react";

export function OfflineModeBanner() {
  const [online, setOnline] = useState(() => (typeof navigator === "undefined" ? true : navigator.onLine));
  const [dismissed, setDismissed] = useState(false);

  useEffect(() => {
    const onOnline = () => {
      setOnline(true);
      setDismissed(false);
    };
    const onOffline = () => setOnline(false);
    window.addEventListener("online", onOnline);
    window.addEventListener("offline", onOffline);
    return () => {
      window.removeEventListener("online", onOnline);
      window.removeEventListener("offline", onOffline);
    };
  }, []);

  if (online || dismissed) return null;

  return (
    <div
      role="status"
      className="flex items-center gap-2 rounded-xl border border-warn/40 bg-warn-soft px-3 py-2 text-xs text-text"
    >
      <WifiOff className="h-3.5 w-3.5 shrink-0 text-warn" aria-hidden="true" />
      <span className="flex-1">Offline Mode — cached &amp; local audio remain available.</span>
      <button
        type="button"
        onClick={() => setDismissed(true)}
        aria-label="Dismiss offline banner"
        className="grid min-h-[36px] min-w-[36px] place-items-center rounded-full p-1 hover:bg-surface-2 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
      >
        <X className="h-3.5 w-3.5" />
      </button>
    </div>
  );
}
