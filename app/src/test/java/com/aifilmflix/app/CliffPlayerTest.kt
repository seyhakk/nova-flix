package com.aifilmflix.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CliffPlayerTest {
    private val playbackJson = """
        {"data":{"episodeId":"47675dbb-7139-493e-9467-d918d07eba61",
        "source":{"kind":"MUX","url":"https://stream.mux.com/abc123.m3u8?token=signed"}}}
    """.trimIndent()

    @Test fun parsesMuxStreamUrl() {
        assertEquals(
            "https://stream.mux.com/abc123.m3u8?token=signed",
            parseCliffPlaybackUrl(playbackJson)
        )
    }

    @Test fun ignoresOtherSourceKindsAndMalformedJson() {
        assertNull(parseCliffPlaybackUrl("""{"data":{"source":{"kind":"YOUTUBE","url":"https://youtube.com/watch?v=x"}}}"""))
        assertNull(parseCliffPlaybackUrl("""{"error":{"code":"INPUT_INVALID"}}"""))
        assertNull(parseCliffPlaybackUrl("not json"))
    }
}
