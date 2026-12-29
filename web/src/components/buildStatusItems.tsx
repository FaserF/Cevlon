// SPDX-License-Identifier: GPL-3.0-only
import { ActiveHandoffBar } from "./handoff/ActiveHandoffBar";
import { ContinuityDockBar } from "./handoff/ContinuityDockBar";
import { ProximityHandoffBanner } from "./handoff/ProximityHandoffBanner";
import { DndStatusPanel } from "./dnd/DndStatusPanel";
import { PwaStatusBanners } from "./pwa/PwaStatusBanners";
import type { StatusPillItem } from "./StatusPillHub";
import type { DndStatus } from "../lib/dndApi";
import type { ActiveHandoffSession, LiveActivityRecord, ProximitySuggestion, UniversalHandoffPayload } from "../lib/handoffTypes";
import { payloadFromActivity, resolveRouteFromPayload } from "../lib/appShellHelpers";
import type { AppRouteId } from "../lib/routeResolver";
import type { usePwaRuntime } from "../lib/usePwaRuntime";
import type { useClipboardSync } from "../lib/useClipboardSync";

export interface BuildStatusItemsInput {
  activeSession: ActiveHandoffSession | null;
  proximitySuggestion: ProximitySuggestion | null;
  liveActivities: LiveActivityRecord[];
  connected: boolean;
  pwaRuntime: ReturnType<typeof usePwaRuntime>;
  clipboard: ReturnType<typeof useClipboardSync>;
  onControl: (action: string, extra?: Record<string, unknown>) => void;
  onPullHere: (targetId: string, payload?: UniversalHandoffPayload) => void;
  onDisconnect: () => void;
  onAcceptProximity: (s: ProximitySuggestion) => void;
  onDismissProximity: () => void;
  onSetRoomAutoSwitch: (room: string, targetId: string, enabled: boolean) => void;
  onSetRoute: (route: AppRouteId) => void;
  onOpenHandoffPicker: (payload?: UniversalHandoffPayload) => void;
  dndStatus?: DndStatus | null;
  onDndRefresh?: () => void;
}

export function buildStatusItems(p: BuildStatusItemsInput): StatusPillItem[] {
  const items: StatusPillItem[] = [];
  if (p.dndStatus?.enabled) {
    const modeLabel = (p.dndStatus.focus_mode ?? p.dndStatus.config.focus_mode ?? "dnd").toUpperCase();
    items.push({
      id: "focus_dnd",
      label: p.dndStatus.active ? `Focus: ${modeLabel}` : p.dndStatus.in_wind_down ? "Wind-Down" : "Focus Ready",
      tone: p.dndStatus.active ? "info" : p.dndStatus.in_wind_down ? "warn" : "neutral",
      content: <DndStatusPanel status={p.dndStatus} onRefresh={p.onDndRefresh} />,
    });
  }
  if (p.activeSession) {
    items.push({
      id: "handoff",
      label: "Active Handoff",
      tone: "info",
      content: (
        <ActiveHandoffBar
          session={p.activeSession}
          onControl={p.onControl as never}
          onPullHere={(targetId) => p.onPullHere(targetId)}
          onSyncVirtualApp={(s) => p.onSetRoute(resolveRouteFromPayload(s.payload))}
          onDisconnect={p.onDisconnect}
        />
      ),
    });
  }
  if (p.proximitySuggestion && !p.dndStatus?.active) {
    items.push({
      id: "proximity",
      label: "Nearby Device",
      tone: "info",
      content: (
        <ProximityHandoffBanner
          suggestion={p.proximitySuggestion}
          onAccept={p.onAcceptProximity}
          onDismiss={p.onDismissProximity}
          onToggleAutoSwitch={p.onSetRoomAutoSwitch}
        />
      ),
    });
  }
  if (!p.pwaRuntime.isOnline || p.pwaRuntime.needRefresh) {
    items.push({
      id: "pwa",
      label: p.pwaRuntime.needRefresh ? "Update Ready" : "Offline",
      tone: "warn",
      content: <PwaStatusBanners runtime={p.pwaRuntime} />,
    });
  }
  if (p.liveActivities.length > 0 || p.clipboard.entries.length > 0) {
    items.push({
      id: "continuity",
      label: "Continuity",
      tone: "neutral",
      content: (
        <ContinuityDockBar
          activities={p.liveActivities}
          clipboardEntries={p.clipboard.entries}
          filterWarning={p.clipboard.filterWarning}
          lastCopiedId={p.clipboard.lastCopiedId}
          connected={p.connected}
          onPullActivity={(act) => act.device_id && p.onPullHere(act.device_id, payloadFromActivity(act))}
          onPushActivity={(act) => p.onOpenHandoffPicker(payloadFromActivity(act))}
          onCoUseActivity={(act) =>
            p.onOpenHandoffPicker({
              ...payloadFromActivity(act),
              together_room_id: act.id.slice(0, 8).toUpperCase(),
            })
          }
          onCopyClip={(entry) => void p.clipboard.copyEntry(entry)}
          onPushClipText={(text) => void p.clipboard.pushText(text)}
          onDeleteClip={(id) => void p.clipboard.removeEntry(id)}
          onClearClip={() => void p.clipboard.clearAll()}
          onSendClipToPicker={(pl) => p.onOpenHandoffPicker(pl)}
        />
      ),
    });
  }
  return items;
}
