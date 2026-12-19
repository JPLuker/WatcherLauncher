package io.github.jpluker.watcherlauncher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexPathsTest {
    @Test fun acceptsKnownCatalogEndpoints() {
        assertTrue(PlexPaths.safeMetadata("/library/sections"))
        assertTrue(PlexPaths.safeMetadata("/library/sections/8/all"))
        assertTrue(PlexPaths.safeMetadata("/library/metadata/81"))
        assertTrue(PlexPaths.safeMetadata("/library/metadata/81/children"))
        assertTrue(PlexPaths.safeMetadata("/hubs/continueWatching/items"))
    }

    @Test fun refusesArbitraryEndpointsAndEncodedPaths() {
        assertFalse(PlexPaths.safeMetadata("/status/sessions"))
        assertFalse(PlexPaths.safeMetadata("/library/metadata/81/../../:/settings"))
        assertFalse(PlexPaths.safeMetadata("/library/metadata/%2fusers"))
        assertFalse(PlexPaths.safeMetadata("/library/metadata/81?X-Plex-Token=secret"))
        assertFalse(PlexPaths.safeMetadata("//otherhost/library/metadata/81"))
    }

    @Test fun acceptsKnownArtworkAndBlocksOffServerUrls() {
        assertTrue(PlexPaths.safeArtwork("/library/metadata/81/thumb/1712345"))
        assertTrue(PlexPaths.safeArtwork("/library/metadata/81/art/1712345"))
        assertTrue(PlexPaths.safeArtwork("/:/resources/movie.png"))
        assertFalse(PlexPaths.safeArtwork("https://evil.example/art.png"))
        assertFalse(PlexPaths.safeArtwork("/library/metadata/81/thumb/../../other"))
    }

    @Test fun restrictsMediaPartPaths() {
        assertTrue(PlexPaths.safePart("/library/parts/7/8/file.mkv"))
        assertFalse(PlexPaths.safePart("http://evil.example/file.mkv"))
        assertFalse(PlexPaths.safePart("/library/parts/7/8/file.mkv?token=secret"))
    }
}
