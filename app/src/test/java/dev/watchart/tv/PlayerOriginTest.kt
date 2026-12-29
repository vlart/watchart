package dev.watchart.tv

import org.junit.Assert.*
import org.junit.Test

class PlayerOriginTest {
    @Test fun canonicalOrigin() {
        assertEquals("https://player.example", playerOrigin(" HTTPS://Player.Example:443/ "))
        assertEquals("https://player.example:8443", playerOrigin("https://player.example:8443"))
    }

    @Test fun upgradeOnlyConfiguredViewers() {
        val player = WebPlayer("https://view.example", "https://alt.example", "", "", "")
        assertEquals("https://alt.example/x?q=2", player.secureViewer("http://alt.example/x?q=2"))
        for (url in listOf("https://view.example/", "http://view.example.evil/", "http://view.example@other.example/",
            "http://alt.example:8080/")) assertNull(player.secureViewer(url))
    }

    @Test fun rejectNonOrigins() {
        for (s in listOf("", "http://player.example", "https://*.example", "https://a@player.example",
            "https://player.example/movie", "https://player.example?token=1", "https://player.example#x",
            "https://player.example:65536", "https://player.example:0", "https://player..example",
            "https://player.example\\@other.example", "https://a.example//")) assertNull(s, playerOrigin(s))
    }
}
