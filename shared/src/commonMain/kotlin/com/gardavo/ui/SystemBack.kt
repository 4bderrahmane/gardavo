package com.gardavo.ui

import androidx.compose.runtime.Composable
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

/**
 * Runs [onBack] on the system back action: the back button or gesture on Android, and Esc on the desktop.
 * While [enabled] is false the platform handles back itself, which on Android puts the app in the background.
 * A screen passes an empty [onBack] to keep back from leaving it.
 */
@Composable
internal fun SystemBackHandler(
    enabled: Boolean = true,
    onBack: () -> Unit,
) {
    // Offscreen renders have no back dispatcher, and so no back action to handle.
    if (LocalNavigationEventDispatcherOwner.current == null) return
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = enabled,
        onBackCompleted = onBack,
    )
}
