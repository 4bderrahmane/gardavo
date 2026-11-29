package com.gardavo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.gardavo.qr.QRCode
import kotlin.math.floor

/**
 * Draws [text] as a QR code, black on white in either theme because many readers expect dark modules on a
 * light ground. Modules are snapped to whole pixels so that no seams appear between them.
 */
@Composable
internal fun QRCodeImage(
    text: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val code = remember(text) { QRCode.encode(text) }
    Canvas(modifier = modifier.aspectRatio(1f).semantics { this.contentDescription = contentDescription }) {
        drawRect(Color.White)
        val modulesAcross = code.size + 2 * QRCode.QUIET_ZONE_MODULES
        val moduleSize = floor(size.minDimension / modulesAcross).coerceAtLeast(1f)
        val origin = floor((size.minDimension - code.size * moduleSize) / 2f)
        for (y in 0 until code.size) {
            var x = 0
            while (x < code.size) {
                if (!code.isDark(x, y)) {
                    x++
                    continue
                }
                val runStart = x
                while (x < code.size && code.isDark(x, y)) x++
                drawRect(
                    color = Color.Black,
                    topLeft = Offset(origin + runStart * moduleSize, origin + y * moduleSize),
                    size = Size((x - runStart) * moduleSize, moduleSize),
                )
            }
        }
    }
}

/** Content description of the pairing QR code, also used by UI tests to find it. */
internal const val PAIRING_QR_DESCRIPTION = "Pairing QR code"
