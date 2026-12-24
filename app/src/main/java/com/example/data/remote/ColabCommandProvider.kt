package com.example.data.remote

/**
 * Provides the clean 2-line GitHub Python runner command and 1-click Colab notebook URL
 * for the GhostEraser T4 GPU backend hosted in `buildbyhammad/Ghost-Eraser-Mobile-App`.
 *
 * Used identically by both the "Run in Colab" button and the "Copy Command" button in the app.
 */
object ColabCommandProvider {

    const val GITHUB_OWNER = "buildbyhammad"
    const val GITHUB_REPO = "Ghost-Eraser-Mobile-App"
    const val GITHUB_BRANCH = "main"

    const val DEFAULT_NOTEBOOK_HINT =
        "https://colab.research.google.com/github/$GITHUB_OWNER/$GITHUB_REPO/blob/$GITHUB_BRANCH/backend/colab/GhostEraser_Colab_T4.ipynb"

    const val GITHUB_RAW_SERVER_URL =
        "https://raw.githubusercontent.com/$GITHUB_OWNER/$GITHUB_REPO/$GITHUB_BRANCH/backend/colab/ghosteraser_colab_server.py"

    val COLAB_CELL_COMMAND: String =
        buildGitHubRunCommand(GITHUB_OWNER, GITHUB_REPO, GITHUB_BRANCH)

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
            val branch = m.groupValues[3].ifBlank { GITHUB_BRANCH }
            return GitHubRef(m.groupValues[1], m.groupValues[2], branch)
        }
        return null
    }

    private fun buildGitHubRunCommand(owner: String, repo: String, branch: String): String {
        val rawUrl =
            "https://raw.githubusercontent.com/$owner/$repo/$branch/backend/colab/ghosteraser_colab_server.py"
        return "import urllib.request\nexec(urllib.request.urlopen(\"$rawUrl\").read().decode(\"utf-8\"))"
    }

    /**
     * Converts a pasted GitHub repo URL into a direct 1-click Google Colab notebook link;
     * preserves existing Colab Drive/GitHub URLs.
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
            ?: DEFAULT_NOTEBOOK_HINT
    }

    /**
     * Returns the clean 2-line GitHub Python runner command for both "Run in Colab"
     * and "Copy Command" buttons.
     */
    fun commandForNotebook(notebookUrl: String): String {
        val ref = parseGitHubRef(notebookUrl)
        return if (ref != null) {
            buildGitHubRunCommand(ref.owner, ref.repo, ref.branch)
        } else {
            COLAB_CELL_COMMAND
        }
    }
}
