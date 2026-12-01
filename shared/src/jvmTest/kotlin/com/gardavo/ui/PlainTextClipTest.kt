package com.gardavo.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlainTextClipTest {
    @Test
    fun pairingCodeTextSurvivesTheRoundTripThroughAClipEntry() {
        val code = "GARDAVO:1:GUARDED:192.168.1.20:8947:4C6170746F70:ABCD:1234"

        assertEquals(code, plainTextClipEntry(code).plainText())
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun entryWithoutTextReadsAsNoText() {
        val image =
            object : Transferable {
                override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.imageFlavor)

                override fun isDataFlavorSupported(flavor: DataFlavor?): Boolean = flavor == DataFlavor.imageFlavor

                override fun getTransferData(flavor: DataFlavor?): Any = throw UnsupportedFlavorException(flavor)
            }

        assertNull(ClipEntry(image).plainText())
    }
}
