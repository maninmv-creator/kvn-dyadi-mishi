package app.vpn.core

/** Запись из вкладки редактора «Новости и уведомления». */
data class AdminPost(val id: Long, val title: String, val text: String, val url: String, val notify: Boolean, val news: Boolean, val createdAt: String?) {
    fun toNews() = NewsItem("post-$id", title, text.take(160), createdAt, null, text, url.ifEmpty { null })

    companion object {
        fun parseList(body: Any?): List<AdminPost> = body.asObj()["items"].asList().map { it.asObj() }.mapNotNull { o ->
            val id = o.long("id")
            if (id <= 0 || o.str("title").isBlank()) return@mapNotNull null
            val url = o.str("url").takeIf { it.startsWith("https://") || it.startsWith("tg://") }.orEmpty()
            AdminPost(id, o.str("title"), o.str("text"), url, o.bool("notify"), o.bool("news"), o.strOrNull("createdAt"))
        }

        /** При первом запуске старые записи не показываем уведомлениями: новый пользователь увидит их на вкладке «Новости». */
        fun unseen(posts: List<AdminPost>, lastSeen: Long?): List<AdminPost> =
            if (lastSeen == null) emptyList() else posts.filter { it.notify && it.id > lastSeen }.sortedBy { it.id }
    }
}

data class NewsItem(val id: String, val title: String, val summary: String, val date: String?, val slug: String?, val body: String?, val link: String?)

object NewsMapper {
    private val BLOCK = Regex("(?i)</(p|div|li|h[1-6])>|<br\\s*/?>")
    private val TAG = Regex("<[^>]*>")
    private val SPACES = Regex("\\n{3,}")
    private val ENTITIES = mapOf("&nbsp;" to " ", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'")

    fun plainText(html: String): String {
        var text = TAG.replace(BLOCK.replace(html, "\n"), "")
        for ((k, v) in ENTITIES) text = text.replace(k, v)
        return SPACES.replace(text.replace("&amp;", "&"), "\n\n").trim()
    }

    fun bedolagaList(body: Any?): List<NewsItem> = body.asObj()["items"].asList().map { it.asObj() }.map { o ->
        NewsItem("bot-${o.long("id")}", o.str("title"), plainText(o.str("excerpt")), o.strOrNull("published_at"), o.str("slug"), null, null)
    }

    fun bedolagaBody(body: Any?): String = plainText(body.asObj().str("content"))

    fun stealthnetList(body: Any?): List<NewsItem> = body.asObj()["items"].asList().map { it.asObj() }.map { o ->
        NewsItem("bot-${o.str("id").ifEmpty { o.str("slug") }}", o.str("title"), plainText(o.str("excerpt")), o.strOrNull("publishedAt"), o.str("slug"), null, null)
    }

    fun stealthnetBody(body: Any?): String = plainText(body.asObj().str("content"))

    /** Новые записи сверху. Дата есть не у всех, такие идут в конец. */
    fun merge(posts: List<AdminPost>, bot: List<NewsItem>): List<NewsItem> =
        (posts.filter { it.news }.map { it.toNews() } + bot).sortedByDescending { parseIsoEpochSeconds(it.date) ?: Long.MIN_VALUE }
}
