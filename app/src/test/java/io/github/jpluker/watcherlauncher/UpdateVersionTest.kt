package io.github.jpluker.watcherlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateVersionTest {
    @Test fun comparesSemanticVersions() {
        assertTrue(ReleaseVersion.parse("v0.10.0")!! > ReleaseVersion.parse("v0.9.9")!!)
        assertTrue(ReleaseVersion.parse("v0.2.0")!! > ReleaseVersion.parse("v0.2.0-rc.2")!!)
        assertTrue(ReleaseVersion.parse("v0.2.0-rc.1")!! > ReleaseVersion.parse("v0.2.0-beta.4")!!)
        assertTrue(ReleaseVersion.parse("v0.2.0-beta.2")!! > ReleaseVersion.parse("v0.2.0-beta.1")!!)
    }

    @Test fun doesNotParseUntestedLabels() {
        assertNull(ReleaseVersion.parse("v0.2.0-untested-androidtv"))
        assertNull(ReleaseVersion.parse("v0.2.0-alpha.1"))
        assertNull(ReleaseVersion.parse("garbage"))
    }

    @Test fun matchesChecksumsOnlyByExactFilename() {
        val hash = "a".repeat(64)
        val correct = "WatcherLauncher-0.2.0-AndroidTV-universal.apk"
        val list = "${hash}  ${correct}\n" + "b".repeat(64) + "  other.apk\n"
        assertEquals(hash, Sha256Sums.lookup(list, correct))
        assertNull(Sha256Sums.lookup(list, "other-name.apk"))
        assertNull(Sha256Sums.lookup(list, "../other.apk"))
        assertNull(Sha256Sums.lookup(list + "${hash}  ${correct}\n", correct))
    }
}
