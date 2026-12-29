// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useId } from "react";
import { createPortal } from "react-dom";
import { X } from "lucide-react";
import type { AccountProviderId, AccountsHubStatus } from "../../media/accountSyncApi";
import { ConnectedAccountsHub } from "./ConnectedAccountsHub";

export function ProviderLoginModal({
  open,
  onClose,
  initialProvider = null,
  onAccountsChanged,
}: {
  open: boolean;
  onClose: () => void;
  initialProvider?: AccountProviderId | null;
  onAccountsChanged?: (status: AccountsHubStatus) => void;
}) {
  const titleId = useId();

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [open, onClose]);

  if (!open || typeof document === "undefined") return null;

  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={onClose}
      className="fixed inset-0 z-50 flex items-center justify-center bg-overlay p-4 backdrop-blur-sm"
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="max-h-[90dvh] w-full max-w-3xl space-y-4 overflow-y-auto rounded-2xl border border-[var(--faserf-border-strong)] bg-[var(--faserf-surface)] p-5 text-[var(--faserf-text)] shadow-2xl"
      >
        <div className="flex items-center justify-between">
          <h2 id={titleId} className="text-base font-semibold">
            Connect Music, Video &amp; GitHub Accounts
          </h2>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close accounts modal"
            className="rounded-lg p-1.5 hover:bg-[var(--faserf-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
          >
            <X className="h-4 w-4" />
          </button>
        </div>
        <ConnectedAccountsHub initialProvider={initialProvider} onAccountsChanged={onAccountsChanged} />
      </div>
    </div>,
    document.body,
  );
}
