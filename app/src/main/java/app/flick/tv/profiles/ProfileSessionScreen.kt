package app.flick.tv.profiles

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import app.flick.tv.home.HomeActions
import app.flick.tv.home.HomeState
import app.flick.tv.ui.components.TvMessage
import app.flick.tv.ui.components.navigationFeedback

/** No launcher content or controls exist behind the startup picker. Back returns here from the PIN. */
@Composable
internal fun ProfileSessionScreen(state: HomeState, actions: HomeActions) {
    var selected by remember(state.profileSession.generation) { mutableStateOf<Profile?>(null) }
    val reducedMotion = de.faserf.designsystem.dpad.rememberIsReducedMotion()
    val pinBackScrub = de.faserf.designsystem.motion.rememberPredictiveBackScrubState(enabled = selected != null) {
        actions.cancelProfileSelection(); selected = null; actions.clearProfileError()
    }
    BackHandler(enabled = selected == null) { actions.cancelProfileSelection() }
    val chooserContent: @Composable () -> Unit = {
        ProfileChooser(state.settings.profiles, state.settings.activeProfileId,
            showActive = false, onChoose = { profile ->
                actions.dismissMessage()
                actions.clearProfileError()
                if (!profile.child && profile.pinHash != null) selected = profile
                else actions.chooseProfile(profile, "") { result ->
                    result.fold(onSuccess = { actions.dismissMessage() }, onFailure = {
                        actions.showMessage(it.message?.take(160) ?: "This profile could not be opened")
                    })
                }
            })
    }
    Box(Modifier.fillMaxSize().navigationFeedback()) {
        val target = selected?.let { chosen -> state.settings.profiles.find { it.id == chosen.id } }
        if (target == null) chooserContent()
        else de.faserf.designsystem.motion.PredictiveLayerPeekContainer(
            progress = pinBackScrub.progress,
            swipeEdge = pinBackScrub.swipeEdge,
            reducedMotion = reducedMotion,
            underneathContent = chooserContent,
            foregroundContent = {
                Box(Modifier.fillMaxSize()) {
                    ProfilePickerBackdrop()
                    ProfilePin(target, state.profileError.takeIf { state.profileErrorTarget == target.id },
                        onBack = { actions.cancelProfileSelection(); selected = null; actions.clearProfileError() }, onSuccess = {},
                        onConfirm = { pin, complete -> actions.chooseProfile(target, pin, complete) })
                }
            },
        )
        TvMessage(state.message, actions.dismissMessage)
    }
}
