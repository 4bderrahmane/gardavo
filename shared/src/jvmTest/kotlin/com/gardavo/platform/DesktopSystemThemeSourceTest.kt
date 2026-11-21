package com.gardavo.platform

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DesktopSystemThemeSourceTest {
    @Test
    fun portalRepliesMapPreferDarkToDarkAndEverythingElseToLight() {
        assertEquals(true, parsePortalColorScheme("(<uint32 1>,)"))
        assertEquals(false, parsePortalColorScheme("(<uint32 2>,)"))
        assertEquals(false, parsePortalColorScheme("(<uint32 0>,)"))
    }

    @Test
    fun olderPortalReadRepliesNestTheValueOnceMore() {
        assertEquals(true, parsePortalColorScheme("(<<uint32 1>>,)"))
        assertEquals(false, parsePortalColorScheme("(<<uint32 2>>,)"))
    }

    @Test
    fun unknownOrMissingValuesAreNotGuessed() {
        assertNull(parsePortalColorScheme("(<uint32 7>,)"))
        assertNull(parsePortalColorScheme(""))
    }

    @Test
    fun monitorReportsOnlyColorSchemeChanges() {
        val path = "/org/freedesktop/portal/desktop: org.freedesktop.portal.Settings.SettingChanged"
        assertEquals(true, parseColorSchemeChange("$path ('org.freedesktop.appearance', 'color-scheme', <uint32 1>)"))
        assertEquals(false, parseColorSchemeChange("$path ('org.freedesktop.appearance', 'color-scheme', <uint32 2>)"))
        assertNull(parseColorSchemeChange("$path ('org.freedesktop.appearance', 'accent-color', <(0.2, 0.5, 0.9)>)"))
        assertNull(parseColorSchemeChange("$path ('org.gnome.desktop.interface', 'cursor-size', <uint32 1>)"))
        assertNull(parseColorSchemeChange("The name org.freedesktop.portal.Desktop is owned by :1.87"))
    }
}
