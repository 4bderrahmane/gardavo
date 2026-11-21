package com.gardavo.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The operating system's light or dark preference, for platforms where Compose cannot read it. */
interface SystemThemeSource {
    /** True when the system prefers dark, false when it prefers light, and null when this source cannot tell. */
    val prefersDark: StateFlow<Boolean?>
}

/** Leaves the reading to Compose's `isSystemInDarkTheme`, which follows Android, macOS, and Windows. */
object ComposeSystemThemeSource : SystemThemeSource {
    override val prefersDark: StateFlow<Boolean?> = MutableStateFlow<Boolean?>(null).asStateFlow()
}
