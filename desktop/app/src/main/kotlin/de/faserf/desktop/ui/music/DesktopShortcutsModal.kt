package de.faserf.desktop.ui.music

import androidx.compose.runtime.Composable
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfShortcutsModal
import de.faserf.desktop.shell.ShortcutEntry

@Composable
fun DesktopShortcutsModal(open: Boolean, onClose: () -> Unit) {
    if (!open) return
    val entries = listOf(
        ShortcutEntry("Playback", "Play / Pause", "Space"),
        ShortcutEntry("Playback", "Seek -10s / +30s", "Left / Right"),
        ShortcutEntry("Playback", "Next / Previous track", "N / P"),
        ShortcutEntry("Audio", "Mute / Unmute", "M"),
        ShortcutEntry("Window", "Toggle Fullscreen", "F"),
        ShortcutEntry("Global", "Keyboard Shortcuts", "?"),
    )
    FaserfShortcutsModal(
        title = tr("desk_shortcuts_title"),
        entries = entries,
        onDismiss = onClose,
    )
}
