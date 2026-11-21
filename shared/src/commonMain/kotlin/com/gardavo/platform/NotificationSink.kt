package com.gardavo.platform

fun interface NotificationSink {
    fun notify(text: String)
}
