package com.gardavo.sensors

import com.sun.jna.FunctionMapper
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

private const val MUTTER = "org.gnome.Mutter.IdleMonitor"
private const val CORE = "/org/gnome/Mutter/IdleMonitor/Core"
private const val DBUS = "org.freedesktop.DBus"
private const val CALL_TIMEOUT_MICROS = 1_000_000L

/** Mutter owns the one-shot watch for the lifetime of this private session bus connection. */
internal fun openGnomeInputWatch(): InputWatch? = try {
    val api = systemd
    val connection = PointerByReference()
    check(api.sdBusOpenUser(connection) >= 0)
    val bus = connection.value
    try {
        GnomeInputWatch(api, bus)
    } catch (failure: Throwable) {
        api.sdBusCloseUnref(bus)
        throw failure
    }
} catch (_: LinkageError) {
    null
} catch (_: Exception) {
    null
}

private class GnomeInputWatch(
    private val api: Systemd,
    private val bus: Pointer,
) : InputWatch {
    private val owner: String
    private val watchId: Int

    init {
        check(api.sdBusSetMethodCallTimeout(bus, CALL_TIMEOUT_MICROS) >= 0)
        // Subscribe first so activity between registration and the method reply stays queued.
        subscribe("sender='$MUTTER',path='$CORE',interface='$MUTTER',member='WatchFired'")
        subscribe("sender='$DBUS',interface='$DBUS',member='NameOwnerChanged',arg0='$MUTTER'")
        val reply = PointerByReference()
        check(api.sdBusCallMethod(bus, MUTTER, CORE, MUTTER, "AddUserActiveWatch", null, reply, null) >= 0)
        try {
            owner = checkNotNull(api.sdBusMessageGetSender(reply.value))
            watchId = readWatchId(reply.value)
            check(watchId != 0)
        } finally {
            api.sdBusMessageUnref(reply.value)
        }
    }

    private fun subscribe(rule: String) {
        check(api.sdBusAddMatch(bus, null, "type='signal',$rule", null, null) >= 0)
    }

    override suspend fun awaitActivity() {
        val message = PointerByReference()
        while (true) {
            currentCoroutineContext().ensureActive()
            val result = api.sdBusProcess(bus, message)
            check(result >= 0) { "Lost the session bus" }
            val signal = message.value
            if (signal != null) {
                try {
                    if (isActivity(signal)) return
                } finally {
                    api.sdBusMessageUnref(signal)
                    message.value = null
                }
            }
            if (result == 0) delay(100L)
        }
    }

    private fun isActivity(message: Pointer): Boolean {
        val sender = api.sdBusMessageGetSender(message)
        if (sender == DBUS && api.sdBusMessageIsSignal(message, DBUS, "NameOwnerChanged") > 0) {
            val name = readString(message)
            val previousOwner = readString(message)
            check(name != MUTTER || previousOwner != owner) { "Lost the GNOME idle monitor" }
            return false
        }
        return sender == owner && api.sdBusMessageIsSignal(message, MUTTER, "WatchFired") > 0 && readWatchId(message) == watchId
    }

    private fun readString(message: Pointer): String {
        val value = PointerByReference()
        check(api.sdBusMessageReadBasic(message, 's'.code.toByte(), value.pointer) > 0)
        return value.value.getString(0)
    }

    private fun readWatchId(message: Pointer): Int {
        val id = IntByReference()
        check(api.sdBusMessageReadBasic(message, 'u'.code.toByte(), id.pointer) > 0)
        return id.value
    }

    override fun close() {
        api.sdBusCloseUnref(bus)
    }
}

private val systemd: Systemd by lazy {
    val snakeCase = FunctionMapper { _, method -> method.name.replace(Regex("[A-Z]")) { match -> "_${match.value.lowercase()}" } }
    Native.load("libsystemd.so.0", Systemd::class.java, mapOf(Library.OPTION_FUNCTION_MAPPER to snakeCase))
}

/** Only the session bus calls used by the one-shot watch. JNA maps these names to snake case. */
private interface Systemd : Library {
    fun sdBusOpenUser(bus: PointerByReference): Int
    fun sdBusSetMethodCallTimeout(bus: Pointer, timeoutMicros: Long): Int
    fun sdBusAddMatch(
        bus: Pointer,
        slot: Pointer?,
        match: String,
        callback: Pointer?,
        userdata: Pointer?,
    ): Int

    fun sdBusCallMethod(
        bus: Pointer,
        destination: String,
        path: String,
        iface: String,
        member: String,
        error: Pointer?,
        reply: PointerByReference,
        types: String?,
        vararg arguments: Any,
    ): Int

    fun sdBusProcess(bus: Pointer, message: PointerByReference): Int
    fun sdBusMessageGetSender(message: Pointer): String?
    fun sdBusMessageIsSignal(
        message: Pointer,
        iface: String,
        member: String,
    ): Int

    fun sdBusMessageReadBasic(
        message: Pointer,
        type: Byte,
        value: Pointer,
    ): Int

    fun sdBusMessageUnref(message: Pointer): Pointer?
    fun sdBusCloseUnref(bus: Pointer): Pointer?
}
