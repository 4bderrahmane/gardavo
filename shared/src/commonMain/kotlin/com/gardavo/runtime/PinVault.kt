package com.gardavo.runtime

import com.gardavo.protocol.SessionKey
import com.gardavo.protocol.constantTimeEquals
import kotlinx.coroutines.sync.Mutex
import org.kotlincrypto.macs.hmac.sha2.HmacSHA256

/**
 * Uses one in-memory HMAC-SHA256 key per vault. The active PIN digest stays fixed for the session,
 * even if the configured PIN changes.
 */
internal class PinVault {
    private val lock = Any()
    private val saltKey = SessionKey.generate()
    private var configuredDigest: ByteArray? = null
    private var activeDigest: ByteArray? = null
    private var stagedDigest: ByteArray? = null

    /** True when a PIN is available for the next session. */
    val isConfigured: Boolean
        get() = synchronized(lock) { configuredDigest != null }

    /** Replaces the configured PIN with [pin]. An active session keeps its own PIN. */
    fun configure(pin: String) {
        synchronized(lock) {
            configuredDigest?.fill(0)
            configuredDigest = digestOf(pin)
        }
    }

    /**
     * Holds an arm request's PIN until accepted or discarded. The first PIN also becomes the configured
     * default immediately.
     */
    fun stage(pin: String) {
        synchronized(lock) {
            val digest = digestOf(pin)
            if (configuredDigest == null) {
                configuredDigest = digest.copyOf()
            }
            stagedDigest?.fill(0)
            stagedDigest = digest
        }
    }

    /**
     * Makes the staged PIN both the configured and the active PIN. Returns `false` if nothing is
     * staged.
     */
    fun activateStaged(): Boolean =
        synchronized(lock) {
            val staged = stagedDigest ?: return false
            stagedDigest = null
            configuredDigest?.fill(0)
            configuredDigest = staged.copyOf()
            activeDigest?.fill(0)
            activeDigest = staged
            true
        }

    /** Forgets the staged PIN of an arm request that was not accepted. */
    fun discardStaged() {
        synchronized(lock) {
            stagedDigest?.fill(0)
            stagedDigest = null
        }
    }

    /** Makes the configured PIN the active PIN. Returns `false` if no PIN is configured. */
    fun activateConfigured(): Boolean =
        synchronized(lock) {
            val configured = configuredDigest ?: return false
            activeDigest?.fill(0)
            activeDigest = configured.copyOf()
            true
        }

    /** Fixes the PIN for a session that is starting, keeping one that was already activated. */
    fun beginSession() {
        synchronized(lock) {
            if (activeDigest == null) {
                activeDigest = configuredDigest?.copyOf()
            }
        }
    }

    /** Forgets the session's PIN when it ends. The configured PIN stays for the next session. */
    fun endSession() {
        synchronized(lock) {
            activeDigest?.fill(0)
            activeDigest = null
        }
    }

    /** Checks the active PIN, falling back to the configured PIN. Returns null if neither exists. */
    fun matches(candidate: String): Boolean? =
        synchronized(lock) {
            val expected = activeDigest ?: configuredDigest ?: return null
            val candidateDigest = digestOf(candidate)
            try {
                constantTimeEquals(candidateDigest, expected)
            } finally {
                candidateDigest.fill(0)
            }
        }

    /** Clears all digests and the salt, retiring this vault. */
    fun clear() {
        synchronized(lock) {
            configuredDigest?.fill(0)
            configuredDigest = null
            activeDigest?.fill(0)
            activeDigest = null
            stagedDigest?.fill(0)
            stagedDigest = null
            saltKey.clear()
        }
    }

    private fun digestOf(pin: String): ByteArray = HmacSHA256(saltKey.toByteArray()).doFinal(pin.encodeToByteArray())
}
