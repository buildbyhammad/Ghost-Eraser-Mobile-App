package com.example.data.remote

/**
 * Self-contained single-cell Google Colab T4 GPU backend launcher.
 *
 * Uses a compact zlib+base64 payload (~10.7 KB, wrapped at 76 columns) generated from
 * `backend/colab/ghosteraser_colab_server.py`. Staying well below mobile Colab's 20,000-char
 * clipboard paste limit and avoiding raw quotes/f-strings inside the pasted text guarantees
 * zero truncation or SyntaxError when pasted on Android browsers.
 *
 * Server capabilities:
 * - Kills stale cloudflared tunnels and binds FastAPI/Uvicorn to a fresh ephemeral port
 * - Disables Uvicorn signal handlers inside background thread (Colab-safe)
 * - Drains cloudflared stdout continuously in a daemon thread (prevents 64KB pipe deadlock)
 * - Serves an unsandboxed top-level HTTPS `/connect` bridge page opened via `target="_blank"`
 * - Runs RapidOCR (PP-OCRv4), Big-LaMa / Telea / NS inpainting, outer-ring feathering & trim
 */
object ColabCommandProvider {

    const val DEFAULT_NOTEBOOK_HINT =
        "https://colab.research.google.com/drive/1QBiSIsZoIQ_ItCpw0zaLvWpWnbpKSu0P"

    private const val PAYLOAD_PART_1 =
        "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"

    private const val PAYLOAD_PART_2 =
        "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"

    private const val PAYLOAD_PART_3 =
        "hE/SszUxLC92FfHhEVG56h+gDmq0E5cc0S8SO6CmvJFb1O+h6aVLecs1O2vg496pWbgNjdY9yh+FWuEuLNW9JgpE771yyHko/fF2UQL8//+x4f9GbFik8NW2hiqmbGwC8ZQetAodcZUVmBu32yjyqfLC8PrE8FUJV6+7nC7SyuRFpwDdLXrXqHxiwVsuoDcXxNXf5jVQ+WIH1f1eUfF2u+44yLBYe0yDdU5CPTKux7llYNwIdNOgdHLRw9wqnN1S0DEBdU1CfNljMJQ3Nwv515f85oa4r6sTwl6EoasB+9I+c2UuXrkX/EUQWSvfXHj5rQVkNtQz8kEPROalZw6GtJeXgYEArax+9VwK0/fKKUHr5fnUFd+SmitiznjpAbaXZ4OqbNGcTf3BKE36IbCotA1J4ZdKWrCL+4ZgMaA1JTA2TmHqr0+0WvieCO68i2dFxB9QWPjFsDm421rjRROwBK2L88tr2QXJiX/pSSh92r8RHQu1R/QywSfCx2SKieMLIai0xYuIRsjuTTZnEKlghdSVRSX4ePVK/JCXez1M6ZYPhhnHUejxWw3Wt63gRMcNnDFzc4xIgzaLbk0fAPpjVW74F3onmdfgXeFLJIkGg5S1hnzpz0z5Lbgl5swKXZ8ldPmMkqpHVViPaKInaOKrZb6JL+v4DK9xARh65ATfr2mVbzYa1/RNk3kgBb2AGy0WRKHQpeLUUMOXlrhJnEFvM/n4VBgIjFndTRv21t0bJAu7+kIc2VyvOIYsqTZ6RHo9FWfG1YnGgOxyMlq2iYkhBB1jv0FvzcZHHW2c0DNGeNn3rIDRu0upz1gMUeBW+eJeCVtuC5JUXYon4yboeGrqKb0/I9+yUmgRCu8T7LliRxHa0PLVsmF3WDb2+ZzhPqikifK3v/4XuSoYjB2Xh7UkxVdKRukS4h2zbOlI64KITShOn3/DUBVgxFkU+usYWm1Yo8Lhh5YwUBY5kV+8fjQoT7esPIvy2AUjocpTrdWHMi9OLibrXsm8un5//vm6cb5l5x5mlYz77ZbeinPbtKMHsrAitkBBeBKy78JihIXkI6NixhKluheHU6N6YCphFWfra3ejAvHuWcqsBCxGUp6DT63Ob4ed/+h19jo3b34xGkfpv9BZeptGX/HnglVuXcIDXBIDXX5gO32z3NJcN0jtkozu9CpD2Byrds5fCkSD7beJ4oBSs19LQBLdV7MUqHm5CDVMtno1e9TQGC9rDcoJWtURw3U64rV6YtUf36wOlmhTPqDzfF4DIP2atIZassQ3pjaIBBNqKShVtPimIUXOn4bZClqZZfndeQsCx2YXUfa9iQ4w42ZLovvapkiPRtMGIVa6FN5qoax/CY/Pgd+Pr5XTk7OfR0qRWflLeHhxUZS5Pvz+eTK5UK5/OrlSrg+PlPOLyZnyl5/whdjPVydnH5Xaw4/Fm6oi7Mxw88D3MfZY1kh1/gPRrO7hyTdcj6Pcd+WbXha+D1pZDGkrlAvaOwSd1gHLr2QzGMNhvo8o/A9VELeY"

    private val PAYLOAD_B64: String = PAYLOAD_PART_1 + PAYLOAD_PART_2 + PAYLOAD_PART_3

    val COLAB_CELL_COMMAND: String by lazy {
        buildString {
            appendLine("#@title Run ▶ GhostEraser T4 GPU Server (RapidOCR + Big-LaMa)")
            appendLine("import base64, zlib")
            appendLine("exec(zlib.decompress(base64.b64decode('''")
            appendLine(PAYLOAD_B64.chunked(76).joinToString("\n"))
            appendLine("''')).decode('utf-8'))")
        }.trimEnd()
    }

    private val GITHUB_COLAB_REGEX = Regex(
        """^https://colab\.research\.google\.com/github/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)/blob/([A-Za-z0-9_.-]+)/.*""",
        RegexOption.IGNORE_CASE
    )
    private val GITHUB_REPO_REGEX = Regex(
        """^https://github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+?)(?:\.git)?(?:/(?:tree|blob)/([A-Za-z0-9_.-]+)(?:/.*)?)?/?$""",
        RegexOption.IGNORE_CASE
    )

    private data class GitHubRef(val owner: String, val repo: String, val branch: String)

    private fun parseGitHubRef(url: String): GitHubRef? {
        val clean = url.trim()
        GITHUB_COLAB_REGEX.matchEntire(clean)?.let { m ->
            return GitHubRef(m.groupValues[1], m.groupValues[2], m.groupValues[3])
        }
        GITHUB_REPO_REGEX.matchEntire(clean)?.let { m ->
            val branch = m.groupValues[3].ifBlank { "main" }
            return GitHubRef(m.groupValues[1], m.groupValues[2], branch)
        }
        return null
    }

    /**
     * Converts a pasted GitHub repo URL into a direct 1-click Google Colab notebook link;
     * keeps existing Colab Drive/GitHub URLs intact.
     */
    fun resolveColabLaunchUrl(notebookUrl: String): String {
        val clean = notebookUrl.trim()
        if (clean.startsWith("https://colab.research.google.com/", ignoreCase = true)) {
            return clean
        }
        parseGitHubRef(clean)?.let { ref ->
            return "https://colab.research.google.com/github/${ref.owner}/${ref.repo}/blob/${ref.branch}/backend/colab/GhostEraser_Colab_T4.ipynb"
        }
        return clean.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: "https://colab.research.google.com/"
    }

    /**
     * Returns a 2-line GitHub loader when the user linked a GitHub repo/Colab notebook,
     * or the compact 143-line self-contained launcher for Google Drive notebooks.
     */
    fun commandForNotebook(notebookUrl: String): String {
        parseGitHubRef(notebookUrl)?.let { ref ->
            val rawUrl =
                "https://raw.githubusercontent.com/${ref.owner}/${ref.repo}/${ref.branch}/backend/colab/ghosteraser_colab_server.py"
            return "import urllib.request\nexec(urllib.request.urlopen(\"$rawUrl\").read().decode(\"utf-8\"))"
        }
        return COLAB_CELL_COMMAND
    }
}
