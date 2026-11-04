package app.vpn.core

/** Сведения о проекте и документы из бота. Поля из редактора важнее них. */
data class LegalDocs(
    val siteUrl: String = "",
    val supportUrl: String = "",
    val privacyUrl: String = "",
    val offerUrl: String = "",
    val privacyText: String = "",
    val offerText: String = "",
) {
    companion object {
        private fun safeUrl(value: String) = value.trim().takeIf { it.startsWith("https://") || it.startsWith("tg://") }.orEmpty()

        fun stealthnet(config: Any?): LegalDocs {
            val o = config.asObj()
            return LegalDocs(
                siteUrl = safeUrl(o.str("publicAppUrl")),
                supportUrl = safeUrl(o.str("supportLink")),
                privacyUrl = safeUrl(o.str("agreementLink")),
                offerUrl = safeUrl(o.str("offerLink")),
            )
        }

        fun bedolaga(privacy: Any?, offer: Any?) = LegalDocs(
            privacyText = NewsMapper.plainText(privacy.asObj().str("content")),
            offerText = NewsMapper.plainText(offer.asObj().str("content")),
        )
    }
}
