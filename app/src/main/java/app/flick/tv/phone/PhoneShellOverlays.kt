// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.apps.AppActionUtils
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ForceStopOutcome
import kotlinx.coroutines.launch
import app.flick.tv.home.PixelPhoneDefaults
import de.faserf.designsystem.motion.SharedContainerMorphHost
import de.faserf.hamqtt.PhoneNotificationBadge

data class PhonePopupTarget(val app: AppEntry, val anchor: Rect?)

sealed interface PhoneOpenFolderTarget {
    val anchorRect: Rect?

    data class Grid(
        val tile: PhoneGridItem.FolderTile,
        override val anchorRect: Rect? = null,
    ) : PhoneOpenFolderTarget

    data class Dock(
        val slot: PhoneDockItem.Folder,
        val index: Int,
        override val anchorRect: Rect? = null,
    ) : PhoneOpenFolderTarget
}

/**
 * Extracted overlay host for the smartphone launcher shell (shortcut popup,
 * folder sheet, widget picker, settings sheet, and double-tap lock opt-in)
 * with continuous origin-Rect morphing and Predictive Back scrubbing.
 */
@Composable
fun PhoneShellOverlays(
    context: Context,
    view: View,
    apps: List<AppEntry>,
    appsByPkg: Map<String, AppEntry>,
    badges: Map<String, PhoneNotificationBadge>,
    phoneCfg: PhoneLauncherConfig,
    workspace: PhoneWorkspaceState,
    currentWorkspacePage: Int,
    popupTarget: PhonePopupTarget?,
    openFolder: PhoneOpenFolderTarget?,
    showWidgetPicker: Boolean,
    widgetFilterPkg: String?,
    showLockOptIn: Boolean,
    prefsStore: PhoneLauncherPrefsStore,
    workspaceStore: PhoneWorkspaceStore,
    onSetPopup: (PhonePopupTarget?) -> Unit,
    onSetFolder: (PhoneOpenFolderTarget?) -> Unit,
    onOpenWidgetsForApp: (String?) -> Unit,
    onDismissWidgetPicker: () -> Unit,
    onPickWidget: (AppWidgetProviderInfo, Int, Int) -> Unit,
    onOpenFullSettings: () -> Unit,
    onDismissLockOptIn: () -> Unit,
    onLaunchWithReveal: (AppEntry, Rect?) -> Unit,
    folderColumns: Int = 3,
    backTarget: PhoneBackTarget = PhoneBackTarget.NONE,
    predictiveBackProgress: () -> Float = { 0f },
    appsByRef: Map<PhoneAppRef, AppEntry> = emptyMap(),
    onRequestMoveToPage: ((itemId: String, currentPage: Int) -> Unit)? = null,
    onShortcutLaunched: (() -> Unit)? = null,
) {
    val actionScope = rememberCoroutineScope()
    var retainedPopup by remember { mutableStateOf<PhonePopupTarget?>(popupTarget) }
    LaunchedEffect(popupTarget) { if (popupTarget != null) retainedPopup = popupTarget }

    SharedContainerMorphHost(
        visible = popupTarget != null,
        originRectInRoot = (popupTarget ?: retainedPopup)?.anchor,
        predictiveBackProgress = { if (backTarget == PhoneBackTarget.POPUP) predictiveBackProgress() else 0f },
        maxScrimAlpha = 0.28f,
        collapsedCornerRadius = 24.dp,
        onDismissComplete = { if (popupTarget == null) retainedPopup = null },
    ) {
        val target = popupTarget ?: retainedPopup ?: return@SharedContainerMorphHost
        val targetUs = target.app.userSerial.coerceAtLeast(0L)
        val homeTile = workspace.items.firstOrNull {
            it is PhoneGridItem.AppTile && it.packageName == target.app.packageName && it.userSerial == targetUs
        }
        val isHome = homeTile != null
        val isDock = workspace.dock.any {
            it is PhoneDockItem.App && it.packageName == target.app.packageName && it.userSerial == targetUs
        }
        PhoneAnchoredShortcutPopup(
            app = target.app,
            anchorBounds = target.anchor,
            badge = if (target.app.isWorkProfile) null else badges[target.app.packageName],
            isPinnedHome = isHome,
            isPinnedDock = isDock,
            onLaunchShortcut = { sc ->
                val ok = PhoneShortcuts.launch(context, sc, view, target.anchor)
                if (ok) onShortcutLaunched?.invoke()
                else android.widget.Toast.makeText(context, context.getString(R.string.phone_shortcut_open_failed, sc.shortLabel), android.widget.Toast.LENGTH_SHORT).show()
            },
            onPinShortcut = { sc ->
                workspaceStore.update {
                    PhoneWorkspaceOps.pinShortcutToHome(
                        state = it,
                        packageName = sc.packageName,
                        shortcutId = sc.id,
                        label = sc.shortLabel,
                        intentUri = sc.intentUri,
                        cols = phoneCfg.gridColumns,
                        rows = phoneCfg.gridRows,
                        preferredPage = currentWorkspacePage,
                        userSerial = targetUs,
                    )
                }
                android.widget.Toast.makeText(context, context.getString(R.string.phone_item_pinned_home, sc.shortLabel), android.widget.Toast.LENGTH_SHORT).show()
            },
            onToggleHome = {
                val removing = isHome
                workspaceStore.update { st ->
                    val existing = st.items.firstOrNull {
                        it is PhoneGridItem.AppTile && it.packageName == target.app.packageName && it.userSerial == targetUs
                    }
                    if (existing != null) PhoneWorkspaceOps.removeItem(st, existing.id)
                    else PhoneWorkspaceOps.addAppToHome(st, target.app.packageName, phoneCfg.gridColumns, phoneCfg.gridRows, currentWorkspacePage, targetUs)
                }
                val msg = context.getString(if (removing) R.string.phone_item_removed_home else R.string.phone_item_pinned_home, target.app.name)
                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            },
            onToggleDock = {
                val unpinning = isDock
                workspaceStore.update { PhoneWorkspaceOps.toggleDockPin(it, target.app.packageName, targetUs) }
                val msg = context.getString(if (unpinning) R.string.phone_item_unpinned_dock else R.string.phone_item_pinned_dock, target.app.name)
                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            },
            onOpenWidgetsForApp = { onOpenWidgetsForApp(target.app.packageName) },
            onHideApp = {
                prefsStore.update { it.copy(hiddenPackages = it.hiddenPackages + target.app.packageName) }
                android.widget.Toast.makeText(context, context.getString(R.string.phone_app_hidden, target.app.name), android.widget.Toast.LENGTH_SHORT).show()
            },
            onLockApp = {
                prefsStore.update { it.copy(lockedPackages = it.lockedPackages + target.app.packageName) }
                workspaceStore.update { st ->
                    val existing = st.items.firstOrNull {
                        it is PhoneGridItem.AppTile && it.packageName == target.app.packageName && it.userSerial == targetUs
                    }
                    val trimmed = if (existing != null) PhoneWorkspaceOps.removeItem(st, existing.id) else st
                    trimmed.copy(dock = trimmed.dock.map { slot ->
                        if (slot is PhoneDockItem.App && slot.packageName == target.app.packageName && slot.userSerial == targetUs) PhoneDockItem.Empty else slot
                    })
                }
                android.widget.Toast.makeText(context, context.getString(R.string.phone_app_locked, target.app.name), android.widget.Toast.LENGTH_SHORT).show()
            },
            onAppInfo = { PixelPhoneDefaults.openAppInfo(context, target.app.packageName) },
            onUninstall = {
                val pkg = target.app.packageName
                val isVirtual = app.flick.tv.apps.VirtualAppCatalogueBuilder.isVirtualPackage(pkg)
                if (isVirtual) {
                    // Virtual Apps uninstall cleanly by hiding them from Home, Dock & Drawer.
                    prefsStore.update { it.copy(hiddenPackages = it.hiddenPackages + pkg) }
                    workspaceStore.update { st ->
                        val existing = st.items.firstOrNull { it is PhoneGridItem.AppTile && it.packageName == pkg }
                        val trimmed = if (existing != null) PhoneWorkspaceOps.removeItem(st, existing.id) else st
                        trimmed.copy(dock = trimmed.dock.map { slot -> if (slot is PhoneDockItem.App && slot.packageName == pkg) PhoneDockItem.Empty else slot })
                    }
                    android.widget.Toast.makeText(
                        context,
                        context.getString(R.string.vault_virtual_removed_msg, target.app.name),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    PixelPhoneDefaults.uninstallApp(context, pkg)
                }
            },
            onDismiss = { onSetPopup(null) },
            onMoveToPage = if (homeTile != null && onRequestMoveToPage != null) {
                { onRequestMoveToPage(homeTile.id, homeTile.page) }
            } else null,
            onForceStop = {
                val pkg = target.app.packageName
                val name = target.app.name
                actionScope.launch {
                    when (AppActionUtils.forceStopApp(context, pkg) { PixelPhoneDefaults.openAppInfo(context, pkg) }) {
                        is ForceStopOutcome.StoppedSilently -> {
                            android.widget.Toast.makeText(
                                context,
                                context.getString(R.string.app_action_force_stopped_toast, name),
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                        ForceStopOutcome.OpenedAppInfoFallback -> {
                            android.widget.Toast.makeText(
                                context,
                                context.getString(R.string.app_action_force_stop_fallback_toast, name),
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                        }
                        ForceStopOutcome.Skipped -> Unit
                    }
                }
            },
            onOpenStore = {
                val pkg = target.app.packageName
                val opened = AppActionUtils.openInSmartStore(context, pkg)
                if (!opened) {
                    android.widget.Toast.makeText(
                        context,
                        context.getString(R.string.app_action_store_unavailable, target.app.name),
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
            },
            selectedSwipeShortcutId = (homeTile as? PhoneGridItem.AppTile)?.swipeShortcutId,
            onSetSwipeShortcut = if (homeTile != null) {
                { sc ->
                    workspaceStore.update { st -> PhoneWorkspaceWidgetOps.setAppSwipeShortcut(st, homeTile.id, sc?.id) }
                    val msg = if (sc != null) context.getString(R.string.phone_swipe_up_set, sc.shortLabel) else context.getString(R.string.phone_swipe_up_cleared)
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
            } else null,
        )
    }

    var retainedFolder by remember { mutableStateOf<PhoneOpenFolderTarget?>(openFolder) }
    LaunchedEffect(openFolder) { if (openFolder != null) retainedFolder = openFolder }

    SharedContainerMorphHost(
        visible = openFolder != null,
        originRectInRoot = (openFolder ?: retainedFolder)?.anchorRect,
        predictiveBackProgress = { if (backTarget == PhoneBackTarget.FOLDER) predictiveBackProgress() else 0f },
        maxScrimAlpha = 0.56f,
        onDismissComplete = { if (openFolder == null) retainedFolder = null },
    ) {
        when (val folder = openFolder ?: retainedFolder) {
            is PhoneOpenFolderTarget.Grid -> PhoneFolderSheet(
                title = folder.tile.title,
                packages = folder.tile.packages,
                swipeFirstApp = folder.tile.swipeFirstApp,
                allApps = apps,
                appsByPkg = appsByPkg,
                badges = badges,
                config = phoneCfg,
                folderColumns = folderColumns,
                isLocked = folder.tile.id in phoneCfg.lockedFolderIds,
                onToggleLock = {
                    val fid = folder.tile.id
                    prefsStore.update {
                        val next = if (fid in it.lockedFolderIds) it.lockedFolderIds - fid else it.lockedFolderIds + fid
                        it.copy(lockedFolderIds = next)
                    }
                },
                onRename = { t ->
                    workspaceStore.update { st -> st.copy(items = st.items.map { if (it.id == folder.tile.id && it is PhoneGridItem.FolderTile) it.copy(title = t) else it }) }
                    onSetFolder(PhoneOpenFolderTarget.Grid(folder.tile.copy(title = t), folder.anchorRect))
                },
                onToggleSwipeFirst = { v ->
                    workspaceStore.update { st -> st.copy(items = st.items.map { if (it.id == folder.tile.id && it is PhoneGridItem.FolderTile) it.copy(swipeFirstApp = v) else it }) }
                    onSetFolder(PhoneOpenFolderTarget.Grid(folder.tile.copy(swipeFirstApp = v), folder.anchorRect))
                },
                onToggleMember = { pkg ->
                    val next = if (pkg in folder.tile.packages) folder.tile.packages - pkg else folder.tile.packages + pkg
                    if (next.isNotEmpty()) {
                        workspaceStore.update { st -> st.copy(items = st.items.map { if (it.id == folder.tile.id && it is PhoneGridItem.FolderTile) it.copy(packages = next) else it }) }
                        onSetFolder(PhoneOpenFolderTarget.Grid(folder.tile.copy(packages = next), folder.anchorRect))
                    }
                },
                onLaunchApp = onLaunchWithReveal,
                onExtractApp = { refKey ->
                    workspaceStore.update { PhoneWorkspaceOps.extractFromFolder(it, folder.tile.id, refKey, phoneCfg.gridColumns, phoneCfg.gridRows) }
                    onSetFolder(null)
                },
                onDismiss = { onSetFolder(null) },
                appsByRef = appsByRef,
            )
            is PhoneOpenFolderTarget.Dock -> PhoneFolderSheet(
                title = folder.slot.title,
                packages = folder.slot.packages,
                swipeFirstApp = folder.slot.swipeFirstApp,
                allApps = apps,
                appsByPkg = appsByPkg,
                badges = badges,
                config = phoneCfg,
                folderColumns = folderColumns,
                isLocked = "dock_folder_${folder.index}" in phoneCfg.lockedFolderIds,
                onToggleLock = {
                    val fid = "dock_folder_${folder.index}"
                    prefsStore.update {
                        val next = if (fid in it.lockedFolderIds) it.lockedFolderIds - fid else it.lockedFolderIds + fid
                        it.copy(lockedFolderIds = next)
                    }
                },
                onRename = { t ->
                    workspaceStore.update { st ->
                        val d = st.dock.toMutableList()
                        if (folder.index in d.indices) d[folder.index] = folder.slot.copy(title = t)
                        st.copy(dock = d)
                    }
                    onSetFolder(PhoneOpenFolderTarget.Dock(folder.slot.copy(title = t), folder.index, folder.anchorRect))
                },
                onToggleSwipeFirst = { v ->
                    workspaceStore.update { st ->
                        val d = st.dock.toMutableList()
                        if (folder.index in d.indices) d[folder.index] = folder.slot.copy(swipeFirstApp = v)
                        st.copy(dock = d)
                    }
                    onSetFolder(PhoneOpenFolderTarget.Dock(folder.slot.copy(swipeFirstApp = v), folder.index, folder.anchorRect))
                },
                onToggleMember = { pkg ->
                    val next = if (pkg in folder.slot.packages) folder.slot.packages - pkg else folder.slot.packages + pkg
                    if (next.isNotEmpty()) {
                        workspaceStore.update { st ->
                            val d = st.dock.toMutableList()
                            if (folder.index in d.indices) d[folder.index] = folder.slot.copy(packages = next)
                            st.copy(dock = d)
                        }
                        onSetFolder(PhoneOpenFolderTarget.Dock(folder.slot.copy(packages = next), folder.index, folder.anchorRect))
                    }
                },
                onLaunchApp = onLaunchWithReveal,
                onExtractApp = { refKey ->
                    val parsed = PhoneAppRef.parse(refKey)
                    workspaceStore.update { st ->
                        val d = st.dock.toMutableList()
                        if (folder.index !in d.indices) return@update st
                        val rem = folder.slot.packages.filterNot { it == refKey || PhoneAppRef.matches(parsed.packageName, parsed.userSerial, it) }
                        d[folder.index] = when {
                            rem.size == 1 -> {
                                val r = PhoneAppRef.parse(rem.first())
                                PhoneDockItem.App(r.packageName, r.userSerial)
                            }
                            rem.isEmpty() -> PhoneDockItem.Empty
                            else -> folder.slot.copy(packages = rem)
                        }
                        PhoneWorkspaceOps.addAppToHome(st.copy(dock = d), parsed.packageName, phoneCfg.gridColumns, phoneCfg.gridRows, currentWorkspacePage, parsed.userSerial)
                    }
                    onSetFolder(null)
                },
                onDismiss = { onSetFolder(null) },
                appsByRef = appsByRef,
            )
            null -> Unit
        }
    }

    val sheetBackProgress: () -> Float = {
        if (backTarget == PhoneBackTarget.SHEET) predictiveBackProgress() else 0f
    }
    SharedContainerMorphHost(visible = showWidgetPicker, predictiveBackProgress = sheetBackProgress, maxScrimAlpha = 0.45f) {
        PhoneWidgetPickerSheet(
            initialFilterPackage = widgetFilterPkg,
            gridColumns = phoneCfg.gridColumns,
            gridRows = phoneCfg.gridRows,
            onPickWidget = onPickWidget,
            onDismiss = onDismissWidgetPicker,
            topHeaderActive = phoneCfg.showTopSmartSpace,
            onPickSmartWidget = { widgetId, spanX, spanY ->
                workspaceStore.update { st ->
                    val sx = spanX.coerceIn(1, phoneCfg.gridColumns)
                    val sy = spanY.coerceIn(1, phoneCfg.gridRows)
                    val (targetPage, cx, cy) = PhoneWorkspaceOps.findFirstFreeSlot(st, sx, sy, phoneCfg.gridColumns, phoneCfg.gridRows, currentWorkspacePage)
                    val newItem = PhoneGridItem.SmartWidgetTile(
                        id = "sw_${System.currentTimeMillis()}_${widgetId.lowercase()}",
                        widgetId = widgetId,
                        page = targetPage,
                        cellX = cx,
                        cellY = cy,
                        spanX = sx,
                        spanY = sy,
                    )
                    st.copy(items = st.items + newItem, pageCount = maxOf(st.pageCount, targetPage + 1))
                }
            },
        )
    }
    SharedContainerMorphHost(visible = showLockOptIn, predictiveBackProgress = sheetBackProgress, maxScrimAlpha = 0.45f) {
        PhoneLockOptInSheet(
            onEnableAccessibility = { PhoneSystemActions.openAccessibilitySettings(context) },
            onUseAiInstead = { prefsStore.update { it.copy(doubleTapAction = PhoneDoubleTapAction.HERMES_AI) } },
            onDismiss = onDismissLockOptIn,
        )
    }
}
