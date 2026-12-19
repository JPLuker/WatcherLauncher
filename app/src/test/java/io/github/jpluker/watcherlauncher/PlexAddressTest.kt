package io.github.jpluker.watcherlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PlexAddressTest {
    @Test fun acceptsPrivateLanAndHttps() {
        assertEquals("http://192.168.1.10:32400", PlexAddress.normalize("http://192.168.1.10:32400/"))
        assertEquals("https://plex.example.com", PlexAddress.normalize("https://plex.example.com"))
    }

    @Test fun rejectsPublicPlaintextHttp() {
        assertThrows(IllegalArgumentException::class.java) {
            PlexAddress.normalize("http://example.com:32400")
        }
    }

    @Test fun rejectsEmbeddedCredentialsOrUnexpectedPath() {
        assertThrows(IllegalArgumentException::class.java) {
            PlexAddress.normalize("https://user:pass@plex.example.com")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PlexAddress.normalize("https://plex.example.com/other")
        }
    }

    @Test fun forbidsOffServerMediaUrls() {
        val config = PlexConfig("http://192.168.1.10:32400", "dummy-token")
        assertThrows(IllegalArgumentException::class.java) {
            PlexClient.partUri(config, "https://bad.example.com/video.mp4")
        }
    }
}
