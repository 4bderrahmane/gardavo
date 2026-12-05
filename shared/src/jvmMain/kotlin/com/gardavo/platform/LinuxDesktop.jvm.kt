package com.gardavo.platform

/** True when [currentDesktop], the colon-separated `XDG_CURRENT_DESKTOP`, names GNOME. */
internal fun isGnomeDesktop(currentDesktop: String?): Boolean =
    currentDesktop.orEmpty().split(':').any { it.equals("GNOME", ignoreCase = true) }
