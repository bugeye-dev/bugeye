package dev.bugeye.runtime.storage

import java.util.Base64
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedPrefsTest {
    private val random = Random(7)
    private val hexName = "90bd96d1c0b3dbe341cc5a33f37a1b2c"

    private fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)

    private fun cipher(): String = Base64.getEncoder().encodeToString(bytes(33)).let {
        if (looksOk(it)) it else cipher()
    }

    private fun looksOk(s: String) = EncryptedPrefs.looksLikeCiphertext(s)

    private fun opaqueKey(): String = Base64.getEncoder().withoutPadding().encodeToString(bytes(18)).let {
        if (EncryptedPrefs.looksOpaque(it)) it else opaqueKey()
    }

    private fun ciphertexts(n: Int, key: (Int) -> String) = (0 until n).associate { key(it) to cipher() as Any }

    @Test
    fun aHexNamedFileOfBase64ValuesIsOpaque() {
        val file = ciphertexts(263) { "k$it" }
        assertTrue(EncryptedPrefs.isOpaque(hexName, file))
    }

    @Test
    fun base64KeysWithBase64ValuesAreOpaqueUnderAReadableName() {
        val file = ciphertexts(20) { opaqueKey() }
        assertTrue(EncryptedPrefs.isOpaque("sdk_store", file))
    }

    @Test
    fun readableKeysBelowNinetyPercentOpaqueUnderAReadableNameDoNotFold() {
        val file =
            ciphertexts(17) { opaqueKey() } + mapOf("session" to cipher(), "device" to cipher(), "user" to cipher())
        assertFalse(EncryptedPrefs.isOpaque("sdk_store", file))
    }

    @Test
    fun aFileWithAJwtAndAFewTokensAmongReadableKeysIsNotOpaque() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dBjftJeZ4CVPmB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val file = mapOf(
            "auth_jwt" to jwt,
            "refresh_token" to cipher(),
            "device_token" to cipher(),
            "api_key" to cipher(),
            "user_name" to "naitik",
            "theme" to "dark",
            "launch_count" to 12,
            "onboarded" to true,
            "last_sync" to 1_767_225_600_000L,
        )
        assertFalse(EncryptedPrefs.isOpaque("settings", file))
        assertFalse(EncryptedPrefs.isOpaque(hexName, file))
    }

    @Test
    fun aHexNamedFileOfBooleansAndIntsIsNotOpaque() {
        val file = (0 until 20).associate { "flag_$it" to (if (it % 2 == 0) true else it) as Any }
        assertFalse(EncryptedPrefs.isOpaque(hexName, file))
    }

    @Test
    fun plainStringsUuidsHexUrlsAndJsonAreNotCiphertext() {
        listOf(
            "authentication",
            "CamelCaseWordsHere",
            "1234567890123456",
            "123e4567-e89b-12d3-a456-426614174000",
            "d41d8cd98f00b204e9800998ecf8427e",
            "https://example.com/path",
            "{\"a\":\"Bb1Cc2Dd3Ee4Ff5Gg6\"}",
            "true",
            "Ab1 Cd2 Ef3 Gh4 Ij5 Kl6",
            "Ab9/xQ==",
        ).forEach { assertFalse(it, EncryptedPrefs.looksLikeCiphertext(it)) }
        assertFalse(EncryptedPrefs.looksLikeCiphertext(42))
    }

    @Test
    fun readableKeysAreNotOpaque() {
        listOf("last_sync_time", "lastSyncTimestamp", "feature2FlagEnabled", "com.example.key", "auth_token_value")
            .forEach { assertFalse(it, EncryptedPrefs.looksOpaque(it)) }
        assertTrue(EncryptedPrefs.looksOpaque(hexName))
        assertTrue(EncryptedPrefs.looksOpaque("XlQ8dZ0Pm31KvR2/Ab9xQw=="))
    }

    @Test
    fun theEntryThresholdIsEight() {
        assertTrue(EncryptedPrefs.isOpaque(hexName, ciphertexts(8) { "k$it" }))
        assertFalse(EncryptedPrefs.isOpaque(hexName, ciphertexts(7) { "k$it" }))
    }

    @Test
    fun theCiphertextShareNeedsNinetyPercent() {
        val nine = ciphertexts(9) { "k$it" } + mapOf("plain" to "hello")
        assertTrue(EncryptedPrefs.isOpaque(hexName, nine))
        val eight = ciphertexts(8) { "k$it" } + mapOf("plain" to "hello", "other" to 5)
        assertFalse(EncryptedPrefs.isOpaque(hexName, eight))
        assertEquals(10, nine.size)
    }
}
