package com.aifilmflix.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Jy987PlayerTest {
    private val embedHtml = """
        <main class="player-shell">
          <iframe
            id="external-player"
            class="player-frame"
            src="https://video.abplayer.vip/?key=abc&amp;url=https%3A%2F%2Fcdn.example%2Fplayback%2Fsmart.m3u8"
            allow="autoplay 'none'; fullscreen"
            referrerpolicy="no-referrer"
            allowfullscreen
          ></iframe>
        </main>
    """.trimIndent()

    @Test fun parsesAbPlayerStreamUrl() {
        assertEquals(
            "https://cdn.example/playback/smart.m3u8",
            parseJy987StreamUrl(embedHtml)
        )
    }

    @Test fun ignoresEmbedsWithoutStream() {
        assertNull(parseJy987StreamUrl("<iframe src=\"https://jy987.com/other\"></iframe>"))
        assertNull(parseJy987StreamUrl(""))
    }
}
