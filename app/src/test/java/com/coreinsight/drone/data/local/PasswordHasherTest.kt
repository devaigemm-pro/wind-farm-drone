package com.coreinsight.drone.data.local

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PasswordHasherTest {
    private val salt = ByteArray(16) { it.toByte() }

    @Test fun samePasswordAndSaltGiveSameHash() =
        assertArrayEquals(PasswordHasher.hash("Clave#2026", salt), PasswordHasher.hash("Clave#2026", salt))

    @Test fun differentPasswordGivesDifferentHash() =
        assertFalse(PasswordHasher.hash("Clave#2026", salt).contentEquals(PasswordHasher.hash("clave#2026", salt)))

    @Test fun differentSaltGivesDifferentHash() =
        assertFalse(PasswordHasher.hash("x", salt).contentEquals(PasswordHasher.hash("x", ByteArray(16))))
}
