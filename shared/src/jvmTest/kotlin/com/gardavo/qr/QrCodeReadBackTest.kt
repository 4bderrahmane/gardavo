package com.gardavo.qr

import com.gardavo.engine.Role
import com.gardavo.protocol.DeviceIdentity
import com.gardavo.protocol.PairingToken
import com.gardavo.transport.PairingDetails
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.Decoder
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Checks the common encoder against ZXing, an independent implementation that the Android scanner also
 * uses to decode.
 */
class QrCodeReadBackTest {
    @Test
    fun symbolsMatchZxingModuleForModuleForEveryLevelMaskAndMode() {
        val texts = listOf(1, 20, 60, 150, 400, 900).flatMap { listOf(alphanumericText(it), lowerCaseText(it)) }

        for (level in QrErrorCorrection.entries) {
            for (text in texts) {
                for (mask in 0 until 8) {
                    val ours = QrCode.encode(text, level, mask)
                    assertMatchesZxing(ours, text, level, "$level, mask $mask, ${text.length} characters")
                }
            }
        }
    }

    @Test
    fun randomPairingCodesMatchZxingAndDecodeToTheSameText() {
        repeat(100) { index ->
            val code =
                PairingDetails(
                    host = "192.168.${index % 250}.${(index * 7) % 250 + 2}",
                    port = 8947 + index,
                    listenerKey = DeviceIdentity.generate().publicKey,
                    token = PairingToken.generate(),
                    listenerRole = Role.entries[index % 2],
                    listenerName = "Device $index",
                ).toPairingCode()
            val symbol = QrCode.encode(code)

            assertMatchesZxing(symbol, code, QrErrorCorrection.MEDIUM, code)
            assertEquals(code, Decoder().decode(symbol.toBitMatrix()).text)
        }
    }

    @Test
    fun pairingCodesForBothRolesAreFoundInAnImageAndReadBack() {
        for (role in listOf("G", "W")) {
            val code = "GARDAVO:1:$role:192.168.1.25:8947:5468696E6B506164:02${"5A".repeat(32)}:${"C3".repeat(16)}"
            assertEquals(code, PairingDetails.parseCode(code).toPairingCode())

            for (pixelsPerModule in listOf(3, 5, 8)) {
                assertEquals(code, readFromImage(QrCode.encode(code), pixelsPerModule))
            }
        }
    }

    @Test
    fun pairingCodesAreFoundInImagesAtEverySize() {
        val random = Random(2026)
        repeat(250) {
            val code = randomPairingCode(random)
            val symbol = QrCode.encode(code)
            for (pixelsPerModule in IMAGE_SCALES) {
                assertEquals(code, readFromImage(symbol, pixelsPerModule), "$code at $pixelsPerModule px per module")
            }
        }
    }

    @Test
    fun aMaskWithADecoyHidesTheSymbolThatTheChosenMaskShows() {
        val code =
            "GARDAVO:1:G:192.168.26.138:20929:022ABA8ABDC608F7D17F4EAA5BF348F14E352B091C9C411FC4FDD92236F916742E:" +
                "9B5EBFE9760BBBAE84DD6C76DBDE388A"
        val withDecoy = QrCode.encode(code, QrErrorCorrection.MEDIUM, mask = 1)

        assertTrue(runCatching { readFromImage(withDecoy, 6) }.isFailure)
        for (pixelsPerModule in IMAGE_SCALES) {
            assertEquals(code, readFromImage(QrCode.encode(code), pixelsPerModule))
        }
    }

    @Test
    fun pairingCodesWithADecoyUnderEveryMaskAreFoundInImagesAtEverySizeAndTurn() {
        for ((code, earlierMask) in CODES_WITH_A_DECOY_UNDER_EVERY_MASK) {
            val earlier = QrCode.encode(code, QrErrorCorrection.MEDIUM, earlierMask)
            assertTrue((0 until 4).any { quarterTurns -> runCatching { readFromImageOfWidth(earlier, 196, quarterTurns) }.isFailure })

            val symbol = QrCode.encode(code)
            for (width in listOf(196, 245, 280, 392)) {
                for (quarterTurns in 0 until 4) {
                    assertEquals(code, readFromImageOfWidth(symbol, width, quarterTurns), "$code at $width px, $quarterTurns quarter turns")
                }
            }
        }
    }

    @Test
    fun randomPairingCodesWithADecoyUnderEveryMaskAreFoundInImagesTurnedEveryWay() {
        val random = Random(2027)
        var checked = 0
        while (checked < 40) {
            val code = randomPairingCode(random)
            if ((0 until 8).any { mask -> QrCode.encode(code, QrErrorCorrection.MEDIUM, mask).decoys().isEmpty() }) continue
            checked++

            val symbol = QrCode.encode(code)
            for (pixelsPerModule in IMAGE_SCALES) {
                for (quarterTurns in 0 until 4) {
                    val width = (symbol.size + 2 * QrCode.QUIET_ZONE_MODULES) * pixelsPerModule
                    assertEquals(
                        code,
                        readFromImageOfWidth(symbol, width, quarterTurns),
                        "$code at $pixelsPerModule px per module, $quarterTurns quarter turns",
                    )
                }
            }
        }
    }

    @Test
    fun nonAsciiTextMatchesZxingWithUtf8AndReadsBackOnAReaderThatAssumesLatin1() {
        for (text in listOf("é", "Gardavo – sécurité", "日本語", "Привет", "naïve café 😀")) {
            val symbol = QrCode.encode(text)
            assertMatchesZxing(symbol, text, QrErrorCorrection.MEDIUM, text, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))

            val latin1Reader = mapOf(DecodeHintType.CHARACTER_SET to "ISO-8859-1")
            assertEquals(text, Decoder().decode(symbol.toBitMatrix(), latin1Reader).text)
        }
    }

    @Test
    fun theLargestVersionMatchesZxingAndDecodes() {
        val text = lowerCaseText(2331)
        val symbol = QrCode.encode(text)

        assertEquals(40, symbol.version)
        assertMatchesZxing(symbol, text, QrErrorCorrection.MEDIUM, "version 40")
        assertEquals(text, Decoder().decode(symbol.toBitMatrix()).text)
    }

    private fun assertMatchesZxing(
        ours: QrCode,
        text: String,
        level: QrErrorCorrection,
        label: String,
        hints: Map<EncodeHintType, Any> = emptyMap(),
    ) {
        val theirs = Encoder.encode(text, level.toZxing(), hints + (EncodeHintType.QR_MASK_PATTERN to ours.mask))
        assertEquals(theirs.version.versionNumber, ours.version, label)
        val matrix = theirs.matrix
        val differing =
            (0 until ours.size).sumOf { y -> (0 until ours.size).count { x -> (matrix.get(x, y).toInt() == 1) != ours.isDark(x, y) } }
        assertTrue(differing == 0, "$label: $differing modules differ")
    }

    private fun QrErrorCorrection.toZxing(): ErrorCorrectionLevel =
        when (this) {
            QrErrorCorrection.LOW -> ErrorCorrectionLevel.L
            QrErrorCorrection.MEDIUM -> ErrorCorrectionLevel.M
            QrErrorCorrection.QUARTILE -> ErrorCorrectionLevel.Q
            QrErrorCorrection.HIGH -> ErrorCorrectionLevel.H
        }

    private fun QrCode.decoys(): Set<FinderDecoy> = finderDecoys(BooleanArray(size * size) { isDark(it % size, it / size) }, size)

    private fun QrCode.toBitMatrix(): BitMatrix =
        BitMatrix(size).also { matrix ->
            for (y in 0 until size) {
                for (x in 0 until size) {
                    if (isDark(x, y)) matrix.set(x, y)
                }
            }
        }

    private fun randomPairingCode(random: Random): String {
        fun hex(bytes: Int) = (0 until bytes).joinToString("") { random.nextInt(256).toString(16).padStart(2, '0') }
        val role = if (random.nextBoolean()) "G" else "W"
        val host = "192.168.${random.nextInt(256)}.${random.nextInt(1, 255)}"
        val name = listOf("ThinkPad", "Pixel 8", "Office Mac", "sdk_gphone64")[random.nextInt(4)].encodeToByteArray().toHexString()
        val key = (if (random.nextBoolean()) "02" else "03") + hex(32)
        return PairingDetails.parseCode("GARDAVO:1:$role:$host:${random.nextInt(1024, 65536)}:$name:$key:${hex(16)}").toPairingCode()
    }

    private fun alphanumericText(length: Int): String =
        (0 until length).map { ALPHANUMERIC_CHARACTERS[(it * 7 + 10) % ALPHANUMERIC_CHARACTERS.length] }.joinToString("")

    // Lower-case ASCII needs byte mode and reads the same in ISO-8859-1, ZXing's default, and UTF-8.
    private fun lowerCaseText(length: Int): String = (0 until length).map { 'a' + (it * 5) % 26 }.joinToString("")

    private fun readFromImage(
        code: QrCode,
        pixelsPerModule: Int,
    ): String = readFromImageOfWidth(code, (code.size + 2 * QrCode.QUIET_ZONE_MODULES) * pixelsPerModule)

    // Lays the symbol out as QrCodeImage does: whole pixels per module, centred, the rest of the image light.
    // Each quarter turn rotates the symbol clockwise, as a phone held sideways would see it.
    private fun readFromImageOfWidth(
        code: QrCode,
        width: Int,
        quarterTurns: Int = 0,
    ): String {
        val last = code.size - 1
        val pixelsPerModule = width / (code.size + 2 * QrCode.QUIET_ZONE_MODULES)
        val origin = (width - code.size * pixelsPerModule) / 2
        val pixels =
            IntArray(width * width) { index ->
                val x = Math.floorDiv(index % width - origin, pixelsPerModule)
                val y = Math.floorDiv(index / width - origin, pixelsPerModule)
                val dark =
                    x in 0..last &&
                        y in 0..last &&
                        when (quarterTurns % 4) {
                            0 -> code.isDark(x, y)
                            1 -> code.isDark(y, last - x)
                            2 -> code.isDark(last - x, last - y)
                            else -> code.isDark(last - y, x)
                        }
                if (dark) BLACK else WHITE
            }
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, width, pixels)))).text
    }

    private companion object {
        const val BLACK = 0xFF000000.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
        val IMAGE_SCALES = listOf(3, 4, 5, 6, 8, 10)
    }
}
