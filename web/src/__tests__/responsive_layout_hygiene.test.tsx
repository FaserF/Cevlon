// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { CinemaScrubTimeline } from "../components/media/CinemaScrubTimeline";
import { UpdatesHubItemRow } from "../components/UpdatesHubItemRow";
import { AppHeaderActions } from "../components/AppHeaderActions";
import type { ManagedUpdateItem } from "../lib/ecosystemApi";

describe("responsive layout & accessibility hygiene", () => {
  it("CinemaScrubTimeline exposes aria-valuetext, focus ring, and keyboard seeking", () => {
    const onSeek = vi.fn();
    render(
      <CinemaScrubTimeline
        currentSec={30}
        durationSec={120}
        chapters={[{ title: "Intro", startSec: 10 }]}
        onSeek={onSeek}
      />,
    );
    const slider = screen.getByRole("slider", { name: "Cinema scrub timeline" });
    expect(slider.getAttribute("aria-valuetext")).toContain("0:30");
    expect(slider.className).toContain("focus-visible:ring-2");

    fireEvent.keyDown(slider, { key: "ArrowRight" });
    expect(onSeek).toHaveBeenLastCalledWith(40);
    fireEvent.keyDown(slider, { key: "ArrowLeft" });
    expect(onSeek).toHaveBeenLastCalledWith(20);
    fireEvent.keyDown(slider, { key: "Home" });
    expect(onSeek).toHaveBeenLastCalledWith(0);
    fireEvent.keyDown(slider, { key: "End" });
    expect(onSeek).toHaveBeenLastCalledWith(120);
  });

  it("UpdatesHubItemRow prevents mid-word button wrap and provides focus rings", () => {
    const item: ManagedUpdateItem = {
      provider_id: "update-source-jellyfin",
      id: "jellyfin-core",
      title: "Jellyfin Media Server",
      category: "media",
      installed_version: "10.10.0",
      latest_version: "10.11.0",
      has_update: true,
      supports_remote_trigger: true,
      supports_release_notes: true,
      supports_skip: true,
      supports_backup: true,
      phase: "RESTART_REQUIRED",
    };
    const onInstall = vi.fn();
    const onRestart = vi.fn();
    const onToggleNotes = vi.fn();
    render(
      <ul>
        <UpdatesHubItemRow
          item={item}
          isOpen={false}
          changelog=""
          aggregated={null}
          backupChecked={false}
          onBackupChange={vi.fn()}
          onInstall={onInstall}
          onRestartJellyfin={onRestart}
          onToggleNotes={onToggleNotes}
          onSkip={vi.fn()}
          onClearSkip={vi.fn()}
          onRefresh={vi.fn()}
        />
      </ul>,
    );
    const updateBtn = screen.getByRole("button", { name: "Update" });
    const restartBtn = screen.getByRole("button", { name: "Restart Jellyfin" });
    const changelogBtn = screen.getByRole("button", { name: "Changelog" });
    for (const btn of [updateBtn, restartBtn, changelogBtn]) {
      expect(btn.className).toContain("whitespace-nowrap");
      expect(btn.className).toContain("focus-visible:ring-2");
    }
    fireEvent.click(updateBtn);
    fireEvent.click(restartBtn);
    expect(onInstall).toHaveBeenCalledWith(item);
    expect(onRestart).toHaveBeenCalledWith(item);
  });

  it("AppHeaderActions enforces 44px touch targets and focus rings", () => {
    const onOpenPalette = vi.fn();
    const onOpenSettings = vi.fn();
    const onOpenHandoff = vi.fn();
    render(
      <AppHeaderActions
        uiModeResolved="desktop"
        onChangeUiMode={vi.fn()}
        compact={false}
        statusItems={[]}
        settingsLabel="Settings"
        handoffLabel="Handoff"
        onOpenPalette={onOpenPalette}
        onOpenSettings={onOpenSettings}
        onOpenHandoff={onOpenHandoff}
      />,
    );
    const searchBtn = screen.getByRole("button", { name: /Search/i });
    const settingsBtn = screen.getByRole("button", { name: "Settings" });
    const handoffBtn = screen.getByRole("button", { name: "Handoff" });
    for (const btn of [searchBtn, settingsBtn, handoffBtn]) {
      expect(btn.className).toContain("min-h-[44px]");
      expect(btn.className).toContain("min-w-[44px]");
      expect(btn.className).toContain("focus-visible:ring-2");
    }
    fireEvent.click(searchBtn);
    fireEvent.click(settingsBtn);
    fireEvent.click(handoffBtn);
    expect(onOpenPalette).toHaveBeenCalledTimes(1);
    expect(onOpenSettings).toHaveBeenCalledTimes(1);
    expect(onOpenHandoff).toHaveBeenCalledTimes(1);
  });
});
