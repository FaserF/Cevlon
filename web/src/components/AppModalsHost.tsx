// SPDX-License-Identifier: GPL-3.0-only
import { GlobalCommandPalette, type PaletteNavCommand } from "./GlobalCommandPalette";
import { MoreNavigationSheet } from "./MoreNavigationSheet";
import { HandoffPickerModal } from "./handoff/HandoffPickerModal";
import { WanApprovalDialog } from "./handoff/WanApprovalDialog";
import { ImmersivePlayerOverlay } from "./media/ImmersivePlayerOverlay";
import { MediaRightDrawer } from "./media/MediaRightDrawer";
import { MediaCastModal } from "./media/MediaCastModal";
import { ShortcutsModal } from "./media/ShortcutsModal";
import { GlobalShortcutsModal } from "./pwa/GlobalShortcutsModal";
import { SetupWizardModal } from "./SetupWizardModal";
import { UpdateNotificationBanner } from "./UpdateNotificationBanner";
import type { AppRouteId, MediaSuiteTab } from "../lib/routeResolver";
import type { ThemeMode } from "../lib/theme";
import type { PresetId, SetupConfig } from "../lib/api";
import type { HandoffApprovalRequest, HandoffTargetInfo, UniversalHandoffPayload } from "../lib/handoffTypes";
import type { MediaTrack } from "../media/mediaTypes";

export interface AppModalsHostProps {
  currentVersion: string;
  route: AppRouteId;
  setRoute: (r: AppRouteId) => void;
  goMedia: (tab: MediaSuiteTab) => void;
  moreOpen: boolean;
  setMoreOpen: (v: boolean) => void;
  paletteOpen: boolean;
  setPaletteOpen: (v: boolean) => void;
  commands: PaletteNavCommand[];
  globalShortcutsOpen: boolean;
  setGlobalShortcutsOpen: (v: boolean) => void;
  shortcutsOpen: boolean;
  setShortcutsOpen: (v: boolean) => void;
  showWizard: boolean;
  setupStatus: SetupConfig | null;
  activePreset: PresetId;
  closeWizard: () => void;
  handleSetupCompleted: (next: SetupConfig) => void;
  theme: ThemeMode;
  onThemeChange: (next: ThemeMode) => void;
  meshEnabled: boolean;
  onToggleMesh: () => void;
  isPlaying: boolean;
  playTrack: (track: MediaTrack) => void;
  pickerPayload: UniversalHandoffPayload | null;
  setPickerPayload: (p: UniversalHandoffPayload | null) => void;
  onOpenHandoff: () => void;
  handoffTargets: HandoffTargetInfo[];
  localDeviceId: string;
  onRefreshTargets: () => void;
  onDispatchHandoff: (opts: { targetIds: string[]; targetName?: string; protocol?: string; payload: UniversalHandoffPayload }) => Promise<unknown>;
  onPullHandoff: (srcId: string) => Promise<unknown>;
  pendingApproval: HandoffApprovalRequest | null;
  onApprovePending: () => void;
  onRejectPending: () => void;
}

export function AppModalsHost(p: AppModalsHostProps) {
  return (
    <>
      <MoreNavigationSheet
        open={p.moreOpen}
        onClose={() => p.setMoreOpen(false)}
        activeRoute={p.route}
        onNavigate={p.setRoute}
        onOpenHandoff={p.onOpenHandoff}
        theme={p.theme}
        onThemeChange={p.onThemeChange}
        meshEnabled={p.meshEnabled}
        onToggleMesh={p.onToggleMesh}
      />
      <GlobalCommandPalette
        open={p.paletteOpen}
        onClose={() => p.setPaletteOpen(false)}
        navCommands={p.commands}
        onGoMedia={p.goMedia}
        onPlayMusicTrack={p.playTrack}
      />
      <HandoffPickerModal
        open={p.pickerPayload !== null}
        payload={p.pickerPayload}
        targets={p.handoffTargets}
        localDeviceId={p.localDeviceId}
        onClose={() => p.setPickerPayload(null)}
        onRefresh={p.onRefreshTargets}
        onDispatch={p.onDispatchHandoff as never}
        onPull={p.onPullHandoff as never}
      />
      <WanApprovalDialog
        request={p.pendingApproval}
        onApprove={p.onApprovePending}
        onReject={p.onRejectPending}
      />
      <ImmersivePlayerOverlay />
      <MediaRightDrawer />
      <MediaCastModal />
      <ShortcutsModal open={p.shortcutsOpen} onClose={() => p.setShortcutsOpen(false)} />
      <GlobalShortcutsModal open={p.globalShortcutsOpen} onClose={() => p.setGlobalShortcutsOpen(false)} />
      <SetupWizardModal
        open={p.showWizard}
        initialConfig={p.setupStatus ?? { preset: p.activePreset }}
        onClose={p.closeWizard}
        onCompleted={p.handleSetupCompleted}
      />
      <UpdateNotificationBanner
        currentVersion={p.currentVersion}
        isMediaPlaying={p.isPlaying}
        onOpenUpdates={() => p.setRoute("smarthome")}
      />
    </>
  );
}
