package com.example

import com.example.data.remote.ColabCommandProvider
import com.example.data.remote.ColabLinkParser
import com.example.ui.components.TimelineSnapEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GhostEraserLogicTest {

    @Test
    fun colabCommand_isCleanTwoLineGitHubRunner() {
        val cmd = ColabCommandProvider.COLAB_CELL_COMMAND
        assertEquals(2, cmd.lines().size)
        assertTrue(cmd.length < 250)
        assertTrue(
            cmd.contains(
                "https://raw.githubusercontent.com/buildbyhammad/Ghost-Eraser-Mobile-App/main/backend/colab/ghosteraser_colab_server.py"
            )
        )
        assertTrue(cmd.startsWith("import urllib.request\nexec("))
    }

    @Test
    fun colabCommand_resolvesGitHubNotebookUrlAndCustomRepoCommand() {
        val repoUrl = "https://github.com/buildbyhammad/Ghost-Eraser-Mobile-App.git"
        assertEquals(
            "https://colab.research.google.com/github/buildbyhammad/Ghost-Eraser-Mobile-App/blob/main/backend/colab/GhostEraser_Colab_T4.ipynb",
            ColabCommandProvider.resolveColabLaunchUrl(repoUrl)
        )
        assertEquals(ColabCommandProvider.COLAB_CELL_COMMAND, ColabCommandProvider.commandForNotebook(repoUrl))
        assertEquals(
            ColabCommandProvider.COLAB_CELL_COMMAND,
            ColabCommandProvider.commandForNotebook("https://colab.research.google.com/drive/1QBiSIsZoIQ_ItCpw0zaLvWpWnbpKSu0P")
        )
    }

    @Test
    fun colabParser_parsesDeepLinkWithEncodedUrlAndKey() {
        val raw = "ghosteraser://connect?url=https%3A%2F%2Fdemo-t4.trycloudflare.com%2F&key=secret_key_42"
        val parsed = ColabLinkParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("https://demo-t4.trycloudflare.com", parsed!!.tunnelUrl)
        assertEquals("secret_key_42", parsed.sessionKey)
    }

    @Test
    fun colabParser_parsesAndroidIntentUri() {
        val raw = "intent://connect?url=https%3A%2F%2Falpha-gpu.trycloudflare.com&key=k99#Intent;scheme=ghosteraser;package=com.aistudio.ghosteraser.kxmzqv;end"
        val parsed = ColabLinkParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("https://alpha-gpu.trycloudflare.com", parsed!!.tunnelUrl)
        assertEquals("k99", parsed.sessionKey)
    }

    @Test
    fun colabParser_parsesHttpsConnectBridgeButtonUrl() {
        val raw = "https://t4-live-node.trycloudflare.com/connect?key=bridge_tok_77"
        val parsed = ColabLinkParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("https://t4-live-node.trycloudflare.com", parsed!!.tunnelUrl)
        assertEquals("bridge_tok_77", parsed.sessionKey)
    }

    @Test
    fun colabParser_parsesMultiLinePastedColabCard() {
        val raw = """
            GhostEraser Colab T4 Ready
            Tunnel: https://fresh-node.trycloudflare.com/
            Session Key: tok_AbC_123
        """.trimIndent()
        val parsed = ColabLinkParser.parse(raw)
        assertNotNull(parsed)
        assertEquals("https://fresh-node.trycloudflare.com", parsed!!.tunnelUrl)
        assertEquals("tok_AbC_123", parsed.sessionKey)
    }

    @Test
    fun colabParser_rejectsInsecureOrLocalHosts() {
        assertNull(ColabLinkParser.parse("http://demo.trycloudflare.com"))
        assertNull(ColabLinkParser.parse("https://localhost:7860"))
        assertNull(ColabLinkParser.parse("https://127.0.0.1:7860"))
        assertNull(ColabLinkParser.parse("https://192.168.1.50/api"))
    }

    @Test
    fun timelineSnap_snapsPointToNearestMarkerWhenEnabled() {
        val markers = listOf(1000L, 3500L, 7000L)
        val result = TimelineSnapEngine.snapPoint(
            rawMs = 3420L,
            targets = markers,
            thresholdMs = 150L,
            minMs = 0L,
            maxMs = 10000L,
            isSnapEnabled = true
        )
        assertEquals(3500L, result.snappedMs)
        assertEquals(3500L, result.guideMs)
    }

    @Test
    fun timelineSnap_doesNotSnapWhenDisabled() {
        val markers = listOf(1000L, 3500L, 7000L)
        val result = TimelineSnapEngine.snapPoint(
            rawMs = 3420L,
            targets = markers,
            thresholdMs = 150L,
            minMs = 0L,
            maxMs = 10000L,
            isSnapEnabled = false
        )
        assertEquals(3420L, result.snappedMs)
        assertNull(result.guideMs)
    }

    @Test
    fun timelineSnap_snapsDraggedClipTrailingEdgeToMarkerAndPreservesSpan() {
        val markers = listOf(5000L)
        // Clip of length 1500ms dragged to 3420..4920 -> trailing edge 4920 is within 120ms of marker 5000!
        val result = TimelineSnapEngine.snapRange(
            rawStartMs = 3420L,
            spanMs = 1500L,
            targets = markers,
            thresholdMs = 120L,
            durationMs = 10000L,
            isSnapEnabled = true
        )
        assertEquals(3500L, result.startMs)
        assertEquals(5000L, result.endMs)
        assertEquals(5000L, result.guideMs)
    }

    @Test
    fun timelineSnap_findsNearestMarkerWithinTolerance() {
        val markers = listOf(1200L, 4800L)
        assertEquals(4800L, TimelineSnapEngine.findNearestMarker(4650L, markers, toleranceMs = 200L))
        assertNull(TimelineSnapEngine.findNearestMarker(2500L, markers, toleranceMs = 200L))
    }

    @Test
    fun timelineTimeScale_expandsTimeToFramePrecisionWithoutChangingDuration() {
        val durationMs = 20_000L
        val viewportDp = 300f
        val minDp = com.example.ui.components.TimelineTimeScale.minDpPerSec(viewportDp, durationMs)
        val maxDp = com.example.ui.components.TimelineTimeScale.MAX_DP_PER_SEC
        val fitWidth = com.example.ui.components.TimelineTimeScale.trackWidthDp(durationMs, minDp)
        val frameWidth = com.example.ui.components.TimelineTimeScale.trackWidthDp(durationMs, maxDp)

        assertTrue(fitWidth in 280f..300f)
        assertTrue(frameWidth >= 7000f) // 20s * 360dp/s = 7200dp (12dp per 30fps frame)
        assertEquals(0.1f, com.example.ui.components.TimelineTimeScale.computeMajorStepSec(720f), 0.001f)
        assertEquals(3, com.example.ui.components.TimelineTimeScale.minorSubdivisions(0.1f))
        assertEquals("1.2s", com.example.ui.components.TimelineTimeScale.formatRulerLabel(1.2f, 0.1f))
    }

    @Test
    fun timelineTimeScale_anchorsPlayheadScreenPositionDuringPinchZoom() {
        // Playhead at 5s of 10s video (frac = 0.5). Before zoom: leadPad=24, oldTrack=400, scroll=0 -> needle at screen X = 224.
        // After zooming 3x to newTrack=1200 -> new needle content X = 624 -> scroll should become 400 so screen X stays 224!
        val scroll = com.example.ui.components.TimelineTimeScale.anchoredScrollForZoom(
            playheadMs = 5000L,
            durationMs = 10000L,
            leadPadPx = 24f,
            oldTrackPx = 400f,
            newTrackPx = 1200f,
            currentScrollPx = 0f,
            viewportWidthPx = 360f,
            trailPadPx = 76f
        )
        assertEquals(400, scroll)
    }

    @Test
    fun resilientHostDns_fallsBackToCachedIpWhenScreenOffDnsFails() {
        var shouldFail = false
        val fakeIp = java.net.InetAddress.getByAddress("demo-t4.trycloudflare.com", byteArrayOf(104, 16, 1, 2))
        val dns = com.example.data.remote.ResilientHostDns(
            delegate = object : okhttp3.Dns {
                override fun lookup(hostname: String): List<java.net.InetAddress> {
                    if (shouldFail) throw java.net.UnknownHostException("No address associated with hostname: $hostname")
                    return listOf(fakeIp)
                }
            }
        )

        val initial = dns.lookup("demo-t4.trycloudflare.com")
        assertEquals(listOf(fakeIp), initial)

        // Simulate Android screen-off DNS drop
        shouldFail = true
        val fallback = dns.lookup("demo-t4.trycloudflare.com")
        assertEquals(listOf(fakeIp), fallback)
    }

    @Test(expected = java.net.UnknownHostException::class)
    fun resilientHostDns_rethrowsWhenHostWasNeverResolved() {
        val dns = com.example.data.remote.ResilientHostDns(
            delegate = object : okhttp3.Dns {
                override fun lookup(hostname: String): List<java.net.InetAddress> {
                    throw java.net.UnknownHostException("No address associated with hostname: $hostname")
                }
            }
        )
        dns.lookup("never-seen.trycloudflare.com")
    }

    @Test
    fun mediaSniffer_detectsYouTubeShortsAndExtractsVideoId() {
        val shortsUrl = "https://youtube.com/shorts/dQw4w9WgXcQ?si=abc123"
        assertEquals("YouTube", com.example.media.MediaSnifferParser.detectPlatform(shortsUrl))
        assertTrue(com.example.media.MediaSnifferParser.isYouTubeUrl(shortsUrl))
        assertEquals("dQw4w9WgXcQ", com.example.media.MediaSnifferParser.extractYouTubeVideoId(shortsUrl))
        assertEquals("dQw4w9WgXcQ", com.example.media.MediaSnifferParser.extractYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ?t=5"))
        assertEquals("dQw4w9WgXcQ", com.example.media.MediaSnifferParser.extractYouTubeVideoId("https://m.youtube.com/watch?v=dQw4w9WgXcQ&feature=share"))
    }

    @Test
    fun mediaSniffer_detectsUniversalPlatforms() {
        assertEquals("Facebook", com.example.media.MediaSnifferParser.detectPlatform("https://fb.watch/abc123/"))
        assertEquals("Reddit", com.example.media.MediaSnifferParser.detectPlatform("https://www.reddit.com/r/videos/comments/xyz/"))
        assertEquals("Vimeo", com.example.media.MediaSnifferParser.detectPlatform("https://vimeo.com/123456789"))
        assertEquals("Pinterest", com.example.media.MediaSnifferParser.detectPlatform("https://pin.it/abc123"))
        assertEquals("TikTok", com.example.media.MediaSnifferParser.detectPlatform("https://vm.tiktok.com/ZM8abc/"))
    }
}
