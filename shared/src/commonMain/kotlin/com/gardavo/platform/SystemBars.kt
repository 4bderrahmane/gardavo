package com.gardavo.platform

fun interface SystemBars {
    /** Uses light icons when [darkTheme] is true and dark icons otherwise. */
    fun matchTheme(darkTheme: Boolean)
}

object NoOpSystemBars : SystemBars {
    override fun matchTheme(darkTheme: Boolean) = Unit
}
