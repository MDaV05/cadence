package com.cadence.music.data.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** downloadFileName must never let a hostile server/source id escape the downloads dir or collide. */
class DownloadFileNameTest {

    @Test
    fun plainIdsMapToHumanReadablePrefixPlusDeterministicHash() {
        val first = downloadFileName("subsonic", "primary:track-7")
        val second = downloadFileName("subsonic", "primary:track-7")
        assertEquals(first, second)
        assertTrue(first, first.matches(Regex("""^primary_track-7_[0-9a-f]{12}\.audio$""")))
    }

    @Test
    fun pathSeparatorsAndDotsAreSanitized() {
        val name = downloadFileName("x", "a/../../etc/passwd")
        assertTrue(name, name.matches(Regex("""^a_______etc_passwd_[0-9a-f]{12}\.audio$""")))
        assertFalse(name, name.contains('/'))
        assertFalse(name, name.contains(".."))
    }

    @Test
    fun percentEncodingIsSanitized() {
        val name = downloadFileName("x", "%2e%2e%2ff")
        assertFalse(name, name.contains('%'))
        assertFalse(name, name.contains('/'))
        assertTrue(name, name.matches(Regex("""^_2e_2e_2ff_[0-9a-f]{12}\.audio$""")))
    }

    @Test
    fun blankServerIdFallsBackToSourceId() {
        val name = downloadFileName("primary", "")
        assertTrue(name, name.matches(Regex("""^primary_[0-9a-f]{12}\.audio$""")))
    }

    @Test
    fun punctuationAndSourceCollisionsArePrevented() {
        assertNotEquals(downloadBaseName("x", "a/b"), downloadBaseName("x", "a:b"))
        assertNotEquals(downloadBaseName("x", "a.b"), downloadBaseName("x", "a?b"))
        assertNotEquals(downloadBaseName("src1", "42"), downloadBaseName("src2", "42"))
        assertNotEquals(downloadBaseName("ab", "c"), downloadBaseName("a", "bc"))
    }

    @Test
    fun baseNameContainsNoDotsAndBoundsLongIds() {
        val base = downloadBaseName("subsonic", "x".repeat(300))
        assertFalse(base, base.contains('.'))
        assertTrue("expected bounded length, got ${base.length}", base.length <= 140)
    }

    @Test
    fun siblingCleanupMatchesExactBaseOnlyAndSkipsPartialsAndKeptFile() {
        val outBase = downloadBaseName("subsonic", "s1:2")
        val oldBase = downloadBaseName("subsonic", "s1:1")
        val otherBase = downloadBaseName("subsonic", "s1:20")
        val kept = "$outBase.opus"

        assertTrue(isAudioSiblingForBases("$outBase.mp3", kept, outBase, oldBase))
        assertTrue(isAudioSiblingForBases("$oldBase.audio", kept, outBase, oldBase))
        assertFalse(isAudioSiblingForBases(kept, kept, outBase, oldBase))
        assertFalse(isAudioSiblingForBases("$outBase.part", kept, outBase, oldBase))
        assertFalse(isAudioSiblingForBases("$outBase.part.meta", kept, outBase, oldBase))
        assertFalse(isAudioSiblingForBases("$otherBase.mp3", kept, outBase, oldBase))
    }
}
