package com.gardavo.sensors

import com.sun.jna.FunctionMapper
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

internal data class JackControl(
    val card: Int,
    val name: String,
    val plugged: Boolean,
)

/**
 * The headphone jacks that have a plug in them, or null when no sound card reports a headphone jack. Phantom jacks
 * stand for fixed connections and always read as plugged, so they are left out.
 */
internal fun pluggedHeadphonesFrom(jacks: List<JackControl>): Set<String>? {
    val headphoneJacks = jacks.filter { it.isHeadphoneJack() }
    if (headphoneJacks.isEmpty()) return null
    return headphoneJacks.filter { it.plugged }.mapTo(linkedSetOf()) { "card ${it.card}: ${it.name}" }
}

private fun JackControl.isHeadphoneJack(): Boolean =
    name.endsWith(JACK_SUFFIX) && "Phantom" !in name && ("Headphone" in name || "Headset" in name)

/** Reads the wired headphone jacks of every sound card. Null when the system has no ALSA library or no such jack. */
internal fun readAlsaPluggedHeadphones(): Set<String>? = alsa?.let { pluggedHeadphonesFrom(readJackControls(it)) }

private fun readJackControls(alsa: AlsaLibrary): List<JackControl> {
    val jacks = mutableListOf<JackControl>()
    val card = IntByReference(-1)
    while (true) {
        check(alsa.sndCardNext(card) >= 0) { "Cannot list sound cards" }
        if (card.value < 0) return jacks
        jacks += readCardJackControls(alsa, card.value)
    }
}

/** A card that cannot be opened, for example one removed a moment ago, has no jacks. A failed read throws. */
private fun readCardJackControls(
    alsa: AlsaLibrary,
    card: Int,
): List<JackControl> {
    val handle = PointerByReference()
    if (alsa.sndCtlOpen(handle, "hw:$card", 0) < 0) return emptyList()
    val ctl = handle.value
    val listHandle = PointerByReference()
    val valueHandle = PointerByReference()
    try {
        check(alsa.sndCtlElemListMalloc(listHandle) >= 0 && alsa.sndCtlElemValueMalloc(valueHandle) >= 0) {
            "Cannot allocate ALSA control buffers"
        }
        val list = listHandle.value
        val value = valueHandle.value
        check(alsa.sndCtlElemList(ctl, list) >= 0) { "Cannot count the controls of card $card" }
        check(alsa.sndCtlElemListAllocSpace(list, alsa.sndCtlElemListGetCount(list)) >= 0) {
            "Cannot allocate the control list of card $card"
        }
        check(alsa.sndCtlElemList(ctl, list) >= 0) { "Cannot list the controls of card $card" }
        return (0 until alsa.sndCtlElemListGetUsed(list)).mapNotNull { index ->
            val name = alsa.sndCtlElemListGetName(list, index)?.takeIf { it.endsWith(JACK_SUFFIX) } ?: return@mapNotNull null
            alsa.sndCtlElemValueClear(value)
            alsa.sndCtlElemValueSetNumid(value, alsa.sndCtlElemListGetNumid(list, index))
            check(alsa.sndCtlElemRead(ctl, value) >= 0) { "Cannot read $name on card $card" }
            JackControl(card = card, name = name, plugged = alsa.sndCtlElemValueGetBoolean(value, 0) != 0)
        }
    } finally {
        listHandle.value?.let { list ->
            alsa.sndCtlElemListFreeSpace(list)
            alsa.sndCtlElemListFree(list)
        }
        valueHandle.value?.let(alsa::sndCtlElemValueFree)
        alsa.sndCtlClose(ctl)
    }
}

private const val JACK_SUFFIX = " Jack"

private val alsa: AlsaLibrary? by lazy {
    if (!Platform.isLinux()) return@lazy null
    val snakeCase = FunctionMapper { _, method -> method.name.replace(Regex("[A-Z]")) { "_" + it.value.lowercase() } }
    runCatching {
        Native.load("libasound.so.2", AlsaLibrary::class.java, mapOf(Library.OPTION_FUNCTION_MAPPER to snakeCase))
    }.getOrNull()
}

/** The libasound control functions used to read jack detection. Each name maps to its C name in snake case. */
private interface AlsaLibrary : Library {
    fun sndCardNext(card: IntByReference): Int

    fun sndCtlOpen(
        ctl: PointerByReference,
        name: String,
        mode: Int,
    ): Int

    fun sndCtlClose(ctl: Pointer): Int

    fun sndCtlElemListMalloc(list: PointerByReference): Int

    fun sndCtlElemListFree(list: Pointer)

    fun sndCtlElemList(
        ctl: Pointer,
        list: Pointer,
    ): Int

    fun sndCtlElemListGetCount(list: Pointer): Int

    fun sndCtlElemListAllocSpace(
        list: Pointer,
        entries: Int,
    ): Int

    fun sndCtlElemListFreeSpace(list: Pointer)

    fun sndCtlElemListGetUsed(list: Pointer): Int

    fun sndCtlElemListGetNumid(
        list: Pointer,
        index: Int,
    ): Int

    fun sndCtlElemListGetName(
        list: Pointer,
        index: Int,
    ): String?

    fun sndCtlElemValueMalloc(value: PointerByReference): Int

    fun sndCtlElemValueFree(value: Pointer)

    fun sndCtlElemValueClear(value: Pointer)

    fun sndCtlElemValueSetNumid(
        value: Pointer,
        numid: Int,
    )

    fun sndCtlElemRead(
        ctl: Pointer,
        value: Pointer,
    ): Int

    fun sndCtlElemValueGetBoolean(
        value: Pointer,
        index: Int,
    ): Int
}
