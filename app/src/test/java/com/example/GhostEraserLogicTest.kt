package com.example

import com.example.data.remote.ColabCommandProvider
import com.example.data.remote.ColabLinkParser
import com.example.ui.components.TimelineSnapEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Inflater

class GhostEraserLogicTest {

    @Test
    fun colabCommand_isCompactShortLinedAndDecompressesCleanly() {
        val cmd = ColabCommandProvider.COLAB_CELL_COMMAND
        assertTrue("Command must stay well below 20k mobile paste limit", cmd.length < 12_000)
        assertTrue("Every line should be <= 80 chars", cmd.lines().all { it.length <= 80 })
        val b64 = cmd.substringAfter("'''\n").substringBefore("\n'''").replace("\n", "")
        val compressed = Base64.getDecoder().decode(b64)
        val inflater = Inflater()
        inflater.setInput(compressed)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!inflater.finished()) {
            val n = inflater.inflate(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        inflater.end()
        val pySource = out.toString("UTF-8")
        assertTrue(pySource.contains("@app.get(\"/connect\""))
        assertTrue(pySource.contains("target=\"_blank\""))
        assertFalse(pySource.contains("target=\"_top\""))
        assertTrue(pySource.contains("trim_start_ms"))
    }

    @Test
    fun colabCommand_generatesTwoLineLoaderAndLaunchUrlForGitHubRepo() {
        val repoUrl = "https://github.com/buildbyhammad/GhostEraser"
        assertEquals(
            "https://colab.research.google.com/github/buildbyhammad/GhostEraser/blob/main/backend/colab/GhostEraser_Colab_T4.ipynb",
            ColabCommandProvider.resolveColabLaunchUrl(repoUrl)
        )
        val cmd = ColabCommandProvider.commandForNotebook(repoUrl)
        assertEquals(2, cmd.lines().size)
        assertTrue(cmd.contains("raw.githubusercontent.com/buildbyhammad/GhostEraser/main/backend/colab/ghosteraser_colab_server.py"))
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
}
