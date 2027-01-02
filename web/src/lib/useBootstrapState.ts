// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useState } from "react";
import {
  fetchClientBootstrap,
  fetchSetupStatus,
  readHideUnavailable,
  saveSetupConfig,
  writeHideUnavailable,
  type ClientBootstrapPayload,
  type PresetId,
  type SetupConfig,
} from "./api";
import { hasSessionAuth } from "./sessionAuth";

const SETUP_DONE_KEY = "cevlon.setupDone";

function readSetupDone(): boolean {
  try {
    return typeof localStorage !== "undefined" && localStorage.getItem(SETUP_DONE_KEY) === "1";
  } catch {
    return false;
  }
}

function writeSetupDone(): void {
  try {
    if (typeof localStorage !== "undefined") localStorage.setItem(SETUP_DONE_KEY, "1");
  } catch {
    // Ignore storage errors in restricted contexts
  }
}

export function useBootstrapState(refreshHealth: () => void) {
  const [setupStatus, setSetupStatus] = useState<SetupConfig | null>(null);
  const [bootstrap, setBootstrap] = useState<ClientBootstrapPayload | null>(null);
  const [activePreset, setActivePreset] = useState<PresetId>("default");
  const [hideUnavailableFeatures, setHideUnavailableFeatures] = useState<boolean>(() => readHideUnavailable());
  const [wizardDismissed, setWizardDismissed] = useState<boolean>(() => readSetupDone());
  const [wizardOpen, setWizardOpen] = useState(false);

  const loadBootstrapState = useCallback(async () => {
    const authed = await hasSessionAuth();
    const [setupRes, bootRes] = await Promise.allSettled([
      fetchSetupStatus(),
      authed ? fetchClientBootstrap() : Promise.resolve(null),
    ]);
    if (setupRes.status === "fulfilled" && setupRes.value) {
      setSetupStatus(setupRes.value);
      if (setupRes.value.preset) setActivePreset(setupRes.value.preset);
    }
    if (bootRes.status === "fulfilled" && bootRes.value) {
      setBootstrap(bootRes.value);
      if (bootRes.value.preset) setActivePreset(bootRes.value.preset);
      const webHide = bootRes.value.client_defaults?.web?.hide_unavailable_features;
      let storedHide: string | null = null;
      try { storedHide = localStorage.getItem("shl.hideUnavailableFeatures"); } catch { storedHide = null; }
      if (typeof webHide === "boolean" && storedHide === null) {
        setHideUnavailableFeatures(webHide);
      }
    }
  }, []);

  const handleHideUnavailableChange = useCallback((next: boolean) => {
    setHideUnavailableFeatures(next);
    writeHideUnavailable(next);
  }, []);

  const handlePresetChange = useCallback(
    async (preset: PresetId) => {
      setActivePreset(preset);
      try {
        await saveSetupConfig({ preset, setup_completed: true });
        await loadBootstrapState();
        refreshHealth();
      } catch {
        // Keep local selection active in offline/standalone mode
      }
    },
    [loadBootstrapState, refreshHealth],
  );

  const handleSetupCompleted = useCallback(
    (cfg: SetupConfig) => {
      setSetupStatus(cfg);
      if (cfg.preset) setActivePreset(cfg.preset);
      writeSetupDone();
      setWizardOpen(false);
      setWizardDismissed(true);
      void loadBootstrapState();
      refreshHealth();
    },
    [loadBootstrapState, refreshHealth],
  );

  const showWizard = wizardOpen || (setupStatus?.setup_completed === false && !wizardDismissed);

  return {
    setupStatus,
    bootstrap,
    activePreset,
    hideUnavailableFeatures,
    showWizard,
    openWizard: () => setWizardOpen(true),
    closeWizard: () => {
      writeSetupDone();
      setWizardOpen(false);
      setWizardDismissed(true);
    },
    loadBootstrapState,
    handleHideUnavailableChange,
    handlePresetChange,
    handleSetupCompleted,
  };
}
