package com.gardavo.runtime

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Configured, staged, and active PIN lifetimes. */
class PinVaultTest {
    /** Only the latest configured PIN matches outside a session. */
    @Test
    fun configuredPinMatchesOnlyItselfAndAnEmptyVaultHasNothingToCompare() {
        val vault = PinVault()
        assertFalse(vault.isConfigured)
        assertNull(vault.matches("1234"))
        vault.beginSession()
        assertNull(vault.matches("1234"))

        vault.configure("1234")
        assertTrue(vault.isConfigured)
        assertEquals(true, vault.matches("1234"))
        assertEquals(false, vault.matches("4321"))

        vault.configure("5678")
        assertEquals(false, vault.matches("1234"))
        assertEquals(true, vault.matches("5678"))
    }

    /** A staged PIN replaces an existing one only once its arm request is accepted. */
    @Test
    fun stagedPinReplacesTheConfiguredPinOnlyWhenActivated() {
        val vault = PinVault()
        vault.configure("1111")
        vault.stage("2222")
        assertEquals(true, vault.matches("1111"))
        assertEquals(false, vault.matches("2222"))

        assertTrue(vault.activateStaged())
        assertEquals(true, vault.matches("2222"))
        assertEquals(false, vault.matches("1111"))
        assertFalse(vault.activateStaged())

        // The activated PIN is also the configured one, so it survives the end of the session.
        vault.endSession()
        assertEquals(true, vault.matches("2222"))
    }

    /** A discarded arm request keeps the PIN that was configured before it. */
    @Test
    fun discardedStagedPinLeavesTheConfiguredPinInPlace() {
        val vault = PinVault()
        vault.configure("1111")
        vault.stage("2222")
        vault.discardStaged()

        assertFalse(vault.activateStaged())
        assertEquals(true, vault.matches("1111"))
        assertEquals(false, vault.matches("2222"))
    }

    /** The first PIN offered with an arm request is configured straight away. */
    @Test
    fun stagingOnAnEmptyVaultConfiguresThatPinEvenIfTheRequestIsDiscarded() {
        val vault = PinVault()
        vault.stage("1111")
        assertTrue(vault.isConfigured)
        assertEquals(true, vault.matches("1111"))

        vault.discardStaged()
        assertTrue(vault.isConfigured)
        assertEquals(true, vault.matches("1111"))
    }

    /** The configured PIN can be activated and is then fixed until the session ends. */
    @Test
    fun activatedConfiguredPinIsFixedUntilTheSessionEnds() {
        assertFalse(PinVault().activateConfigured())

        val vault = PinVault()
        vault.configure("1111")
        assertTrue(vault.activateConfigured())
        vault.configure("2222")
        vault.beginSession()
        assertEquals(true, vault.matches("1111"))
        assertEquals(false, vault.matches("2222"))

        vault.endSession()
        assertEquals(true, vault.matches("2222"))
        assertEquals(false, vault.matches("1111"))
    }

    /** A session started without an activated PIN fixes the configured one. */
    @Test
    fun beginningASessionFixesTheConfiguredPinAgainstLateChanges() {
        val vault = PinVault()
        vault.configure("1111")
        vault.beginSession()
        vault.configure("2222")
        assertEquals(true, vault.matches("1111"))
        assertEquals(false, vault.matches("2222"))

        vault.endSession()
        assertEquals(true, vault.matches("2222"))
    }

    /** Clearing forgets every digest and the salt. */
    @Test
    fun clearForgetsEveryPinAndTheSalt() {
        val vault = PinVault()
        vault.configure("1111")
        vault.activateConfigured()
        vault.stage("2222")

        vault.clear()
        assertFalse(vault.isConfigured)
        assertNull(vault.matches("1111"))
        assertFalse(vault.activateStaged())
        assertFalse(vault.activateConfigured())
        assertFailsWith<IllegalStateException> { vault.configure("3333") }
    }
}
