package app.timeeconomy.core

/** Maps a foreground app or a browser URL to the reward it belongs to. */
class RewardMatcher(rewards: List<Reward>) {
    private val active = rewards.filter { !it.archived }

    fun forPackage(packageName: String): Reward? = active.firstOrNull { packageName in it.packages }

    /** Accepts a full URL or a bare host as shown in a browser's address bar. */
    fun forUrl(url: String): Reward? {
        val host = hostOf(url) ?: return null
        return active.firstOrNull { r -> r.domains.any { d -> matches(host, d) } }
    }

    companion object {
        fun hostOf(url: String): String? {
            var s = url.trim().lowercase()
            if (s.isEmpty() || s.contains(' ')) return null
            s = s.substringAfter("://")
            s = s.substringBefore('/').substringBefore('?').substringBefore('#')
            s = s.substringAfterLast('@').substringBefore(':')
            return s.removePrefix("www.").ifEmpty { null }
        }

        fun matches(host: String, domain: String): Boolean {
            val d = domain.trim().lowercase().removePrefix("www.")
            return host == d || host.endsWith(".$d")
        }
    }
}
