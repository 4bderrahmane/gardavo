package com.gardavo.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier

/** Reads a pairing code with a camera. Where there is none, the owner enters the code as text instead. */
interface CodeScanner {
    /** False where this device cannot scan, so the screens offer only the text field. */
    val available: Boolean

    /**
     * Shows what the camera sees and reports the text of each QR code it reads, once until a different code
     * comes into view. Asks for camera access when first shown, and calls [onUnavailable] with a reason the
     * owner can read if the camera cannot be used.
     */
    @Composable
    fun Viewfinder(
        onCode: (String) -> Unit,
        onUnavailable: (String) -> Unit,
        modifier: Modifier,
    )
}

object UnavailableCodeScanner : CodeScanner {
    override val available: Boolean = false

    @Composable
    override fun Viewfinder(
        onCode: (String) -> Unit,
        onUnavailable: (String) -> Unit,
        modifier: Modifier,
    ) {
        LaunchedEffect(Unit) { onUnavailable("This device cannot scan codes. Enter the code as text instead.") }
    }
}
