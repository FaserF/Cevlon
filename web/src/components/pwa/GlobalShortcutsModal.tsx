import { useMemo } from "react";
import { KeyboardShortcutsModal, type ShortcutItem } from "@faserf/addon-ui";
import { formatShortcutKeycaps, type ShortcutDefinition } from "@faserf/pwa-core";

export const DEFAULT_PWA_SHORTCUTS: ShortcutDefinition[] = [
  { id: "help", category: "Global", label: "Keyboard Shortcuts", combo: "?", description: "Toggle this cheat sheet" },
  { id: "palette", category: "Global", label: "Command Palette", combo: "Ctrl+K", description: "Search views, media & actions" },
  { id: "notifications", category: "Global", label: "Notification Center", combo: "Ctrl+Alt+N", description: "Open unified notification drawer" },
  { id: "home", category: "Navigation", label: "Overview", combo: "Ctrl+Alt+H" },
  { id: "media", category: "Navigation", label: "Media Hub", combo: "Ctrl+Alt+M" },
  { id: "smarthome", category: "Navigation", label: "Smart Home", combo: "Ctrl+Alt+S" },
  { id: "settings", category: "Navigation", label: "Settings", combo: "Ctrl+," },
  { id: "play", category: "Media Player", label: "Play / Pause", combo: "Space" },
  { id: "seek-back", category: "Media Player", label: "Seek -10s", combo: "J" },
  { id: "seek-fwd", category: "Media Player", label: "Seek +10s", combo: "L" },
  { id: "mute", category: "Media Player", label: "Toggle Mute", combo: "M" },
  { id: "pip", category: "Media Player", label: "Picture-in-Picture", combo: "P" },
];

export function GlobalShortcutsModal({
  open,
  onClose,
  extraShortcuts = [],
}: {
  open: boolean;
  onClose: () => void;
  extraShortcuts?: ShortcutDefinition[];
}) {
  const shortcuts = useMemo<ShortcutItem[]>(() => {
    const seen = new Set<string>();
    return [...DEFAULT_PWA_SHORTCUTS, ...extraShortcuts]
      .filter((s) => (seen.has(s.id) ? false : (seen.add(s.id), true)))
      .map((s) => ({
        keys: formatShortcutKeycaps(s.combo),
        description: s.description ? `${s.label} — ${s.description}` : s.label,
        group: s.category,
      }));
  }, [extraShortcuts]);

  return (
    <KeyboardShortcutsModal
      open={open}
      onClose={onClose}
      shortcuts={shortcuts}
      title="Keyboard Shortcuts"
      enableGlobalHotkey={false}
      searchable={true}
      searchPlaceholder="Filter shortcuts..."
    />
  );
}
