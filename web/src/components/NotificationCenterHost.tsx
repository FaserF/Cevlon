import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Bell, BellRing } from "lucide-react";
import {
  Android18NotificationOverlay,
  NotificationCenterDrawer,
  WebPushManager,
  type NotificationEnvelope,
  type NotifyAction,
} from "@faserf/notifications";
import {
  ackWellbeingKind,
  dispatchMeshAction,
  enableWebPushNotifications,
  fetchMeshNotifications,
  respondToMeshReflex,
  sendMeshDraftReply,
  snoozeWellbeingKind,
  updateMeshNotificationState,
  type WebPushEnableStatus,
} from "../lib/notificationsMesh";
import { hasSessionAuth } from "../lib/sessionAuth";
import { DND_UPDATED_EVENT, fetchDndStatus, type DndStatus } from "../lib/dndApi";

const OVERLAY_TIERS = new Set(["nagging", "critical_overlay"]);

function bypassesActiveFocus(env: NotificationEnvelope, dnd: DndStatus): boolean {
  if (env.escalation?.tier === "critical_overlay") return true;
  if (env.triage_tier === "critical") return true;
  const prio = (env as { priority?: unknown }).priority;
  if (typeof prio === "number" && prio >= (dnd.config.bypass_min_priority ?? 5)) return true;
  const cats = new Set((dnd.config.bypass_categories ?? []).map((c) => c.toLowerCase()));
  const topic = String(env.topic ?? "").toLowerCase();
  const source = String(env.source ?? "").toLowerCase();
  return cats.has(topic) || cats.has(source);
}

export type NotificationSourceChipId =
  | "all"
  | "ha"
  | "mail"
  | "mydealz"
  | "foodsharing"
  | "kadermanager"
  | "redroid"
  | "windows"
  | "phone";

const SOURCE_FILTER_CHIPS: ReadonlyArray<{ id: NotificationSourceChipId; label: string }> = [
  { id: "all", label: "All Sources" },
  { id: "ha", label: "HA" },
  { id: "mail", label: "MAIL" },
  { id: "mydealz", label: "MYDEALZ" },
  { id: "foodsharing", label: "FOODSHARING" },
  { id: "kadermanager", label: "KADERMANAGER" },
  { id: "redroid", label: "REDROID" },
  { id: "windows", label: "WINDOWS" },
  { id: "phone", label: "PHONE" },
];

function matchesSourceChip(env: NotificationEnvelope, chip: NotificationSourceChipId): boolean {
  if (chip === "all") return true;
  const source = String(env.source ?? "").toLowerCase();
  const pluginId = String(env.source_plugin_id ?? "").toLowerCase();
  switch (chip) {
    case "ha":
      return source === "ha" || pluginId.startsWith("ha-") || pluginId === "homeassistant";
    case "mail":
      return source === "mail" || pluginId.includes("mail");
    case "mydealz":
      return pluginId.includes("mydealz");
    case "foodsharing":
      return pluginId.includes("foodsharing");
    case "kadermanager":
      return pluginId.includes("kadermanager");
    case "redroid":
      return source === "redroid" || pluginId.includes("redroid");
    case "windows":
      return source === "windows" || pluginId.includes("windows");
    case "phone":
      return source === "native" || source === "phone" || pluginId.includes("phone");
  }
}

function pickActiveOverlay(items: NotificationEnvelope[]): NotificationEnvelope | null {
  const active = items.filter((n) => (n.sync_state ?? "active") === "active");
  const critical = active.find((n) => n.escalation?.tier === "critical_overlay");
  if (critical) return critical;
  const nagging = active.find((n) => n.escalation?.tier && OVERLAY_TIERS.has(n.escalation.tier));
  if (nagging) return nagging;
  const live = active.find((n) => Boolean(n.live_card) && n.triage_tier !== "silent");
  return live ?? null;
}

export function NotificationCenterHost() {
  const [open, setOpen] = useState(false);
  const [items, setItems] = useState<NotificationEnvelope[]>([]);
  const [sourceChip, setSourceChip] = useState<NotificationSourceChipId>("all");
  const [dismissedOverlayIds, setDismissedOverlayIds] = useState<Record<string, boolean>>({});
  const [pushStatus, setPushStatus] = useState<WebPushEnableStatus | "idle">(() => {
    if (typeof window === "undefined" || !WebPushManager.isSupported()) return "unsupported";
    return typeof Notification !== "undefined" && Notification.permission === "granted"
      ? "enabled"
      : "idle";
  });
  const [pushBusy, setPushBusy] = useState(false);
  const [dndStatus, setDndStatus] = useState<DndStatus | null>(null);
  const shownNativeIds = useRef<Set<string>>(new Set());

  const loadDnd = useCallback(async () => {
    try {
      if (!(await hasSessionAuth())) return;
      const next = await fetchDndStatus();
      setDndStatus(next);
    } catch {
      // Fail open when DND endpoint is unavailable
      setDndStatus(null);
    }
  }, []);

  const loadMesh = useCallback(async () => {
    try {
      if (!(await hasSessionAuth())) return;
      const next = await fetchMeshNotifications({ includeDismissed: true, limit: 60 });
      setItems(next);
    } catch {
      // Offline or mesh endpoint not yet enabled on hub
    }
  }, []);

  useEffect(() => {
    void loadMesh();
    void loadDnd();
    const onDndUpdated = () => void loadDnd();
    window.addEventListener(DND_UPDATED_EVENT, onDndUpdated);
    const stopListen = WebPushManager.listenServiceWorkerMessages((payload) => {
      if (payload.type !== "hermes.notification_click") return;
      const nid = payload.notificationId;
      if (!nid) {
        setOpen(true);
        return;
      }
      if (payload.replyText) {
        void sendMeshDraftReply(nid, payload.replyText).catch(() => undefined);
      } else if (payload.action) {
        void dispatchMeshAction(nid, payload.action).catch(() => undefined);
      } else {
        setOpen(true);
      }
      void loadMesh();
    });
    return () => {
      stopListen();
      window.removeEventListener(DND_UPDATED_EVENT, onDndUpdated);
    };
  }, [loadDnd, loadMesh]);

  const activeCount = useMemo(
    () => items.filter((n) => (n.sync_state ?? "active") === "active").length,
    [items],
  );

  const drawerItems = useMemo(
    () => items.filter((n) => matchesSourceChip(n, sourceChip)),
    [items, sourceChip],
  );

  const aiSummaryText = useMemo(() => {
    const digestItems = drawerItems.filter(
      (n) => (n.sync_state ?? "active") === "ai_digest" || Boolean(n.ai_draft_reply) || Boolean(n.ai_reflex_prompt),
    );
    if (digestItems.length === 0) return null;
    const sources = Array.from(new Set(digestItems.map((d) => String(d.source ?? "native").toUpperCase())));
    const drafts = digestItems.filter((d) => Boolean(d.ai_draft_reply)).length;
    const parts = [`${digestItems.length} item${digestItems.length === 1 ? "" : "s"} across ${sources.slice(0, 3).join(", ")}`];
    if (drafts > 0) parts.push(`${drafts} AI draft${drafts === 1 ? "" : "s"} ready for review`);
    return parts.join(" · ");
  }, [drawerItems]);

  useEffect(() => {
    void WebPushManager.syncAppBadge(activeCount);
  }, [activeCount]);

  const nativePermissionGranted =
    pushStatus === "enabled" && typeof Notification !== "undefined" && Notification.permission === "granted";

  const overlayCandidate = useMemo(() => {
    const candidate = pickActiveOverlay(items);
    if (!candidate || dismissedOverlayIds[candidate.id]) return null;
    if (dndStatus?.active && !bypassesActiveFocus(candidate, dndStatus)) return null;
    return candidate;
  }, [dismissedOverlayIds, dndStatus, items]);

  useEffect(() => {
    if (!overlayCandidate || !nativePermissionGranted) return;
    if (shownNativeIds.current.has(overlayCandidate.id)) return;
    shownNativeIds.current.add(overlayCandidate.id);
    const actions = (overlayCandidate.actions ?? []).slice(0, 3).map((a) => ({ action: a.id, title: a.label }));
    void WebPushManager.showNativeNotification({
      title: overlayCandidate.title ?? overlayCandidate.topic ?? "Notification",
      body: overlayCandidate.message ?? "",
      tag: overlayCandidate.id,
      requireInteraction: overlayCandidate.escalation?.tier === "critical_overlay",
      actions,
      data: { notificationId: overlayCandidate.id, url: "./" },
    });
  }, [nativePermissionGranted, overlayCandidate]);

  const overlayEnvelope = useMemo(() => {
    if (!overlayCandidate) return null;
    if (nativePermissionGranted && WebPushManager.shouldSuppressInAppOverlay(Notification.permission)) {
      return null;
    }
    return overlayCandidate;
  }, [nativePermissionGranted, overlayCandidate]);

  const handleAction = useCallback((env: NotificationEnvelope, action: NotifyAction) => {
    if (action.id.startsWith("wb:ack:")) {
      const kind = action.id.slice("wb:ack:".length) as Parameters<typeof ackWellbeingKind>[0];
      void ackWellbeingKind(kind).catch(() => undefined);
      setDismissedOverlayIds((p) => ({ ...p, [env.id]: true }));
      setItems((prev) => prev.map((n) => (n.id === env.id ? { ...n, sync_state: "dismissed_user" } : n)));
      return;
    }
    if (action.id.startsWith("wb:snooze:")) {
      const kind = action.id.slice("wb:snooze:".length) as Parameters<typeof snoozeWellbeingKind>[0];
      void snoozeWellbeingKind(kind, 5).catch(() => undefined);
      setDismissedOverlayIds((p) => ({ ...p, [env.id]: true }));
      setItems((prev) => prev.map((n) => (n.id === env.id ? { ...n, sync_state: "snoozed" } : n)));
      return;
    }
    void dispatchMeshAction(env.id, action.id, { source: env.source }).catch(() => undefined);
  }, []);

  const handleDismiss = useCallback((env: NotificationEnvelope) => {
    setDismissedOverlayIds((p) => ({ ...p, [env.id]: true }));
    setItems((prev) => prev.map((n) => (n.id === env.id ? { ...n, sync_state: "dismissed_user" } : n)));
    void updateMeshNotificationState(env.id, "dismissed_user").catch(() => undefined);
  }, []);

  const handleRestore = useCallback((env: NotificationEnvelope) => {
    setDismissedOverlayIds((p) => {
      const copy = { ...p };
      delete copy[env.id];
      return copy;
    });
    setItems((prev) => prev.map((n) => (n.id === env.id ? { ...n, sync_state: "active" } : n)));
    void updateMeshNotificationState(env.id, "active").catch(() => undefined);
  }, []);

  const handleSendDraft = useCallback((env: NotificationEnvelope, text: string) => {
    void sendMeshDraftReply(env.id, text, env.source).catch(() => undefined);
    setItems((prev) => prev.map((n) => (n.id === env.id ? { ...n, ai_draft_reply: null } : n)));
  }, []);

  const handleApproveReflex = useCallback((env: NotificationEnvelope, approved: boolean) => {
    const patternId = env.ai_reflex_prompt?.pattern_id ?? env.id;
    void respondToMeshReflex(env.id, patternId, approved).catch(() => undefined);
    setItems((prev) => prev.map((n) => (n.id === env.id ? { ...n, ai_reflex_prompt: null } : n)));
  }, []);

  const handleReply = useCallback((env: NotificationEnvelope, text: string) => {
    void sendMeshDraftReply(env.id, text, env.source).catch(() => undefined);
    setDismissedOverlayIds((p) => ({ ...p, [env.id]: true }));
  }, []);

  const handleEnablePush = useCallback(async () => {
    setPushBusy(true);
    const status = await enableWebPushNotifications();
    setPushStatus(status);
    setPushBusy(false);
  }, []);

  const pushLabel =
    pushStatus === "enabled"
      ? "Push Enabled"
      : pushStatus === "denied"
        ? "Push Blocked"
        : pushStatus === "unsupported"
          ? "Push Unavailable"
          : pushStatus === "error"
            ? "Retry Push"
            : "Enable Push";

  const portalContent = (
    <>
      {open && (
        <div className="fixed bottom-0 right-0 z-[9995] flex w-[min(460px,100vw)] flex-col gap-2 border-t border-[var(--faserf-border)] bg-[var(--faserf-surface)]/95 px-4 py-2.5 shadow-[0_-8px_24px_rgba(0,0,0,0.28)] backdrop-blur-xl">
          <div
            role="group"
            aria-label="Filter notifications by source"
            className="flex flex-nowrap gap-1 overflow-x-auto pb-0.5"
          >
            {SOURCE_FILTER_CHIPS.map((chip) => {
              const selected = sourceChip === chip.id;
              return (
                <button
                  key={chip.id}
                  type="button"
                  aria-pressed={selected}
                  onClick={() => setSourceChip(chip.id)}
                  className={`shrink-0 rounded-full border px-2.5 py-1 text-[10px] font-semibold tracking-wide transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] ${
                    selected
                      ? "border-[var(--faserf-accent)] bg-[var(--faserf-accent-soft)] text-[var(--faserf-accent-text)]"
                      : "border-[var(--faserf-border)] text-[var(--faserf-text-muted)] hover:border-[var(--faserf-accent)]/50 hover:text-[var(--faserf-text)]"
                  }`}
                >
                  {chip.label}
                </button>
              );
            })}
          </div>
          <div className="flex items-center justify-between gap-2 text-xs text-[var(--faserf-text)]">
            <span className="inline-flex items-center gap-1.5 text-[var(--faserf-text-muted)]">
              <BellRing className="h-3.5 w-3.5 text-[var(--faserf-accent-text)]" aria-hidden="true" />
              <span>Browser Push</span>
            </span>
            <button
              type="button"
              disabled={pushBusy || pushStatus === "enabled" || pushStatus === "unsupported"}
              onClick={() => void handleEnablePush()}
              className="min-h-[32px] rounded-lg px-2 py-1 font-semibold text-[var(--faserf-accent-text)] hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)] disabled:opacity-60"
            >
              {pushBusy ? "Enabling..." : pushLabel}
            </button>
          </div>
        </div>
      )}
      <NotificationCenterDrawer
        open={open}
        items={drawerItems}
        aiSummaryText={aiSummaryText}
        onClose={() => setOpen(false)}
        onAction={handleAction}
        onDismiss={handleDismiss}
        onRestore={handleRestore}
        onSendDraft={handleSendDraft}
        onApproveReflex={handleApproveReflex}
      />
      <Android18NotificationOverlay
        envelope={overlayEnvelope}
        onAction={handleAction}
        onDismiss={handleDismiss}
        onReply={handleReply}
      />
    </>
  );

  return (
    <>
      <button
        type="button"
        onClick={() => {
          setOpen(true);
          void loadMesh();
        }}
        aria-label={activeCount > 0 ? `Notification Center (${activeCount} active)` : "Notification Center"}
        title="Notification Center"
        className="relative grid min-h-[44px] min-w-[44px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] backdrop-blur-xl transition hover:border-[var(--faserf-accent)]/50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"
      >
        <Bell className="h-4 w-4" aria-hidden="true" />
        {activeCount > 0 && (
          <span
            data-testid="notification-bell-badge"
            className="absolute -right-0.5 -top-0.5 grid min-h-[18px] min-w-[18px] place-items-center rounded-full bg-accent px-1 text-[10px] font-bold text-on-accent"
          >
            {activeCount > 99 ? "99+" : activeCount}
          </span>
        )}
      </button>
      {typeof document !== "undefined" ? createPortal(portalContent, document.body) : null}
    </>
  );
}
