package com.gardavo

import com.gardavo.resources.Res
import com.gardavo.resources.gardavo_icon
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getDrawableResourceBytes
import org.jetbrains.compose.resources.getSystemResourceEnvironment
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopIconTest {
    @Test
    fun windowIconIsASquareImageWithTransparentRoundedCorners() {
        val bytes = runBlocking { getDrawableResourceBytes(getSystemResourceEnvironment(), Res.drawable.gardavo_icon) }
        val image = assertNotNull(ImageIO.read(bytes.inputStream()))

        assertEquals(image.width, image.height)
        assertTrue(image.width >= 256, "A ${image.width} px icon blurs on high-density screens")
        assertEquals(0, image.getRGB(0, 0) ushr 24)
        assertEquals(255, image.getRGB(image.width / 2, image.height / 2) ushr 24)
    }
}
