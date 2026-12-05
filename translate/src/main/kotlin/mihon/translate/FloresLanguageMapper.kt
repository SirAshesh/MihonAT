package mihon.translate

/**
 * Maps standard BCP-47 / ML Kit language tags to the FLORES codes expected by VoxNexus-MT-0.6B.
 */
object FloresLanguageMapper {

    private val TO_FLORES = mapOf(
        "en" to "eng_Latn",
        "zh" to "zho_Hans",
        "zh-cn" to "zho_Hans",
        "zh-hans" to "zho_Hans",
        "zh-tw" to "zho_Hant",
        "zh-hant" to "zho_Hant",
        "hi" to "hin_Deva",
        "es" to "spa_Latn",
        "ar" to "arb_Arab",
        "fr" to "fra_Latn",
        "bn" to "ben_Beng",
        "pt" to "por_Latn",
        "id" to "ind_Latn",
        "ur" to "urd_Arab",
        "ru" to "rus_Cyrl",
        "de" to "deu_Latn",
        "ja" to "jpn_Jpan",
        "mr" to "mar_Deva",
        "vi" to "vie_Latn",
        "te" to "tel_Telu",
        "tr" to "tur_Latn",
        "tl" to "tgl_Latn",
        "ta" to "tam_Taml",
        "fa" to "pes_Arab",
        "ko" to "kor_Hang",
        "th" to "tha_Thai",
        "it" to "ita_Latn",
        "gu" to "guj_Gujr",
        "pl" to "pol_Latn",
        "my" to "mya_Mymr",
        "uk" to "ukr_Cyrl",
        "ms" to "zsm_Latn",
        "nl" to "nld_Latn",
        "km" to "khm_Khmr",
        "cs" to "ces_Latn",
        "he" to "heb_Hebr",
    )

    fun toFloresCode(tag: String): String? {
        val normalized = tag.trim().lowercase().replace('_', '-')
        if (normalized.isEmpty()) return null
        return TO_FLORES[normalized] ?: TO_FLORES[normalized.substringBefore('-')]
    }

    fun isSupported(tag: String): Boolean = toFloresCode(tag) != null

    fun supportedSourceOrTargetTags(): List<String> = listOf(
        "id",
        "en",
        "ja",
        "ko",
        "zh",
        "ms",
        "ar",
        "bn",
        "cs",
        "de",
        "es",
        "fa",
        "fr",
        "gu",
        "he",
        "hi",
        "it",
        "km",
        "mr",
        "my",
        "nl",
        "pl",
        "pt",
        "ru",
        "ta",
        "te",
        "th",
        "tl",
        "tr",
        "uk",
        "ur",
        "vi",
    )
}
