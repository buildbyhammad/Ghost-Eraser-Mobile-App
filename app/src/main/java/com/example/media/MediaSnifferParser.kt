package com.example.media

import android.net.Uri

data class SniffedMediaCandidate(
    val url: String,
    val title: String,
    val platform: String,
    val mimeType: String,
    val referer: String,
    val cookieHeader: String,
    val userAgent: String,
    val isHls: Boolean,
    val qualityLabel: String = MediaSnifferParser.inferQualityLabel(url),
    val formatLabel: String = MediaSnifferParser.inferFormatLabel(url, mimeType),
    val estimatedBytes: Long = -1L,
    val detectedAt: Long = System.currentTimeMillis(),
    val formatId: String = "",
    val sourcePageUrl: String = "",
    val thumbnailUrl: String = "",
    val requiresColabDownload: Boolean = false
)

object MediaSnifferParser {

    const val MOBILE_CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val urlRegex = Regex("""https?://[^\s"'<>\]\)]+""", RegexOption.IGNORE_CASE)
    private val ytShortsRegex = Regex("""(?:youtube\.com)/(?:shorts|embed|live)/([A-Za-z0-9_-]{11})""", RegexOption.IGNORE_CASE)
    private val ytShortLinkRegex = Regex("""youtu\.be/([A-Za-z0-9_-]{11})""", RegexOption.IGNORE_CASE)
    private val ytWatchRegex = Regex("""[?&]v=([A-Za-z0-9_-]{11})""", RegexOption.IGNORE_CASE)

    /**
     * Extracts the clean URL even from messy Douyin / Kuaishou / RedNote / YouTube share text,
     * e.g. "7.45 复制打开抖音... https://v.douyin.com/iRNBho6M/ 12/08"
     */
    fun extractCleanUrl(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return null
        val match = urlRegex.find(trimmed)?.value ?: run {
            if (trimmed.contains('.') && !trimmed.contains(' ')) "https://$trimmed" else return null
        }
        val cleaned = match.trimEnd(',', '.', ';', '!', '?', ')', ']', '，', '。')
        val parsed = runCatching { Uri.parse(cleaned) }.getOrNull() ?: return null
        val scheme = parsed.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (parsed.host.isNullOrBlank()) return null
        return cleaned
    }

    fun extractYouTubeVideoId(url: String): String? {
        val trimmed = url.trim()
        ytShortsRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        ytShortLinkRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        if (trimmed.contains("youtube.com", ignoreCase = true)) {
            ytWatchRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        }
        return null
    }

    fun isYouTubeUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("youtube.com") || lower.contains("youtu.be") || lower.contains("googlevideo.com")
    }

    fun detectPlatform(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("youtube.com") || lower.contains("youtu.be") || lower.contains("googlevideo.com") -> "YouTube"
            lower.contains("douyin") || lower.contains("iesdouyin") || lower.contains("douyinvod") -> "Douyin"
            lower.contains("xiaohongshu") || lower.contains("xhslink") || lower.contains("xhscdn") -> "RedNote"
            lower.contains("kuaishou") || lower.contains("kwimgs") || lower.contains("kwaicdn") -> "Kuaishou"
            lower.contains("tiktok") || lower.contains("tiktokcdn") || lower.contains("tiktokv") -> "TikTok"
            lower.contains("instagram") || lower.contains("cdninstagram") || lower.contains("instagr.am") -> "Instagram"
            lower.contains("facebook") || lower.contains("fb.watch") || lower.contains("fbcdn.net") -> "Facebook"
            lower.contains("bilibili") || lower.contains("b23.tv") -> "Bilibili"
            lower.contains("x.com") || lower.contains("twitter") || lower.contains("twimg") -> "X"
            lower.contains("reddit.com") || lower.contains("redd.it") -> "Reddit"
            lower.contains("vimeo.com") || lower.contains("vimeocdn") -> "Vimeo"
            lower.contains("pinterest") || lower.contains("pin.it") || lower.contains("pinimg") -> "Pinterest"
            lower.contains("twitch.tv") -> "Twitch"
            lower.contains("dailymotion") || lower.contains("dai.ly") -> "Dailymotion"
            lower.contains("snapchat") -> "Snapchat"
            isDirectVideoExtension(lower) -> "Direct"
            else -> "Web"
        }
    }

    fun isDirectVideoExtension(url: String): Boolean {
        val path = url.substringBefore("?").substringBefore("#").lowercase()
        return path.endsWith(".mp4") ||
            path.endsWith(".m4v") ||
            path.endsWith(".mov") ||
            path.endsWith(".webm") ||
            path.endsWith(".m3u8")
    }

    fun isHlsUrl(url: String): Boolean {
        val path = url.substringBefore("?").substringBefore("#").lowercase()
        return path.endsWith(".m3u8") || url.lowercase().contains(".m3u8?")
    }

    fun inferQualityLabel(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("2160") || lower.contains("4k") -> "4K UHD"
            lower.contains("1440") || lower.contains("2k") -> "1440p QHD"
            lower.contains("1080") || lower.contains("fhd") -> "1080p HD"
            lower.contains("720") || lower.contains("hd") -> "720p HD"
            lower.contains("540") -> "540p"
            lower.contains("480") || lower.contains("sd") -> "480p SD"
            lower.contains("360") -> "360p"
            isHlsUrl(lower) -> "Auto HLS"
            else -> "Original HD"
        }
    }

    fun inferFormatLabel(url: String, mime: String? = null): String {
        val path = url.substringBefore("?").substringBefore("#").lowercase()
        val m = mime?.lowercase().orEmpty()
        return when {
            isHlsUrl(url) || m.contains("mpegurl") -> "HLS M3U8"
            path.endsWith(".webm") || m.contains("webm") -> "WEBM"
            path.endsWith(".mov") || m.contains("quicktime") -> "MOV"
            path.endsWith(".m4v") -> "M4V"
            else -> "MP4"
        }
    }

    fun isLikelyVideoStream(url: String, acceptHeader: String? = null): Boolean {
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        if (lower.startsWith("blob:") || lower.startsWith("data:")) return false

        val path = lower.substringBefore("?").substringBefore("#")
        val ignoredExts = listOf(
            ".js", ".css", ".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg",
            ".ico", ".woff", ".woff2", ".ttf", ".json", ".html", ".htm", ".xml", ".vtt"
        )
        if (ignoredExts.any { path.endsWith(it) }) return false

        // Exclude YouTube tiny audio-only/range-sliced MSE chunks from spamming direct sniff list
        if (lower.contains("googlevideo.com/videoplayback")) {
            val isAudio = lower.contains("mime=audio") || lower.contains("mime%3daudio")
            val isChunked = lower.contains("&range=") || lower.contains("?range=")
            return !isAudio && !isChunked && (lower.contains("mime=video") || lower.contains("mime%3dvideo"))
        }

        if (isDirectVideoExtension(lower)) return true
        if (acceptHeader?.contains("video/", ignoreCase = true) == true) return true

        val videoCdnHints = listOf(
            "aweme/v1/play",
            "aweme/v1/playwm",
            "douyinvod.com",
            "v26-web.douyinvod",
            "v3-web.douyinvod",
            "sns-video",
            "xhscdn.com/stream",
            "kwaicdn.com",
            "kwimgs.com",
            "video_mp4",
            "mime_type=video",
            "video/mp4",
            "v16-webapp",
            "tiktokv.com",
            "cdninstagram.com/o1/v/t16",
            "video.twimg.com",
            "fbcdn.net/v/",
            "v.redd.it/",
            "vimeocdn.com",
            "v1.pinimg.com/videos"
        )
        return videoCdnHints.any { lower.contains(it) }
    }

    const val SNIFFER_JS: String = """
        (function() {
            if (window.__ghostSnifferInstalled) {
                if (window.__ghostScanNow) window.__ghostScanNow();
                return;
            }
            window.__ghostSnifferInstalled = true;
            var seen = {};
            var lastHref = location.href;
            function notifyUrl() {
                try {
                    if (location.href && location.href !== lastHref) {
                        lastHref = location.href;
                        if (window.GhostIdmBridge && window.GhostIdmBridge.onUrlChanged) {
                            window.GhostIdmBridge.onUrlChanged(location.href, document.title || '');
                        }
                    }
                } catch(e) {}
            }
            function emit(u, mime) {
                if (!u || typeof u !== 'string') return;
                var clean = u.replace(/\\u002F/g, '/').replace(/\\\//g, '/').trim();
                if (clean.indexOf('//') === 0) clean = 'https:' + clean;
                if (clean.indexOf('http://') !== 0 && clean.indexOf('https://') !== 0) return;
                if (seen[clean]) return;
                seen[clean] = true;
                try {
                    if (window.GhostIdmBridge && window.GhostIdmBridge.onMediaFound) {
                        window.GhostIdmBridge.onMediaFound(clean, document.title || '', mime || 'video/mp4');
                    }
                } catch(e) {}
            }
            function scanDom() {
                notifyUrl();
                try {
                    var vids = document.querySelectorAll('video, source');
                    for (var i = 0; i < vids.length; i++) {
                        var el = vids[i];
                        if (el.currentSrc) emit(el.currentSrc, 'video/mp4');
                        if (el.src) emit(el.src, el.type || 'video/mp4');
                    }
                    var scripts = document.querySelectorAll('script');
                    var re = /https?:\\?\/\\?\/[^"'\s<>\\]+(?:\.mp4|\.m3u8|aweme\/v1\/play|sns-video|douyinvod|kwaicdn|video\.twimg\.com|v1\.pinimg\.com\/videos)[^"'\s<>\\]*/gi;
                    for (var s = 0; s < Math.min(scripts.length, 25); s++) {
                        var txt = scripts[s].textContent || '';
                        if (txt.length > 40 && txt.length < 300000) {
                            var matches = txt.match(re);
                            if (matches) {
                                for (var m = 0; m < Math.min(matches.length, 10); m++) {
                                    emit(matches[m], 'video/mp4');
                                }
                            }
                        }
                    }
                } catch(e) {}
            }
            window.__ghostScanNow = scanDom;
            scanDom();
            setTimeout(scanDom, 900);
            setTimeout(scanDom, 2400);
            setInterval(notifyUrl, 900);
            try {
                var mo = new MutationObserver(function() { scanDom(); });
                mo.observe(document.documentElement || document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['src'] });
            } catch(e) {}
        })();
    """
}
