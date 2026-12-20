package id.jplb.absensi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkVerifierTest {

    @Test
    fun fingerprint_isSha256Hex() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ApkVerifier.fingerprint("abc".toByteArray())
        )
    }

    @Test
    fun sameSigner_acceptsMatchingFingerprint() {
        assertTrue(ApkVerifier.sameSigner(listOf("AAA", "BBB"), listOf("BBB")))
    }

    @Test
    fun sameSigner_rejectsDifferentFingerprint() {
        assertFalse(ApkVerifier.sameSigner(listOf("AAA"), listOf("BBB")))
    }

    @Test
    fun sameSigner_rejectsEmptyDownloadedCertificate() {
        assertFalse(ApkVerifier.sameSigner(listOf("AAA"), emptyList()))
    }

    @Test
    fun matchesDigest_acceptsSha256PrefixedValue() {
        assertTrue(ApkVerifier.matchesDigest("sha256:abc123", "abc123"))
    }

    @Test
    fun matchesDigest_rejectsMismatch() {
        assertFalse(ApkVerifier.matchesDigest("sha256:abc123", "def456"))
    }

    @Test
    fun matchesDigest_skipsWhenDigestUnavailable() {
        assertTrue(ApkVerifier.matchesDigest(null, "abc123"))
    }
}
