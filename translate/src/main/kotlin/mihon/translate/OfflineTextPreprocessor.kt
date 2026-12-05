package mihon.translate

import java.util.Locale

/**
 * Cleans comic OCR text before ML Kit translation and polishes offline machine-translation output
 * into cleaner, more readable dialogue.
 */
object OfflineTextPreprocessor {

    private val CJK_SPACE_BETWEEN =
        Regex(
            "([\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}ー!?！？…「」『』])\\s+" +
                "(?=[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}ー!?！？…「」『』])",
        )
    private val MULTI_SPACE = Regex("\\s+")
    private val SPACE_BEFORE_PUNCT = Regex("\\s+([,.!?;:…])")
    private val MULTIPLE_DOTS = Regex("\\.{2,}")
    private val STRAY_EDGE_QUOTES = Regex("^[「」『』\"']+|[「」『』\"']+$")

    fun preprocessSource(
        text: String,
        sourceLanguage: TranslateSourceLanguage,
    ): String {
        var cleaned = text.trim()
        if (cleaned.isEmpty()) return ""

        cleaned = cleaned
            .replace('！', '!')
            .replace('？', '?')
            .replace('…', '…')
            .replace("...", "…")
            .replace(MULTI_SPACE, " ")

        return when (sourceLanguage) {
            TranslateSourceLanguage.ENGLISH -> normalizeEnglishComicCaps(cleaned)
            TranslateSourceLanguage.JAPANESE, TranslateSourceLanguage.CHINESE -> {
                cleaned
                    .replace(CJK_SPACE_BETWEEN, "$1")
                    .replace(STRAY_EDGE_QUOTES, "")
                    .trim()
            }
            TranslateSourceLanguage.KOREAN -> {
                cleaned.replace(STRAY_EDGE_QUOTES, "").trim()
            }
        }
    }

    fun postprocessTarget(
        text: String,
        targetLanguageCode: String,
        tone: TranslationTone,
    ): String {
        var result = text.trim()
            .replace(SPACE_BEFORE_PUNCT, "$1")
            .replace(MULTIPLE_DOTS, "…")
            .replace(MULTI_SPACE, " ")
            .trim()

        if (result.isEmpty()) return ""

        if (targetLanguageCode.equals("id", ignoreCase = true) && tone == TranslationTone.NATURAL) {
            result = polishIndonesianDialogue(result)
        }

        // Restore readable sentence capitalization if result became all-lowercase
        if (result.firstOrNull()?.isLowerCase() == true) {
            result = result.replaceFirstChar { it.titlecase(Locale.getDefault()) }
        }
        return result
    }

    /**
     * ML Kit treats ALL-CAPS English comic lettering as acronyms or proper nouns.
     * Converting to sentence case while preserving standalone "I" pronouns drastically improves accuracy.
     */
    private fun normalizeEnglishComicCaps(text: String): String {
        val letters = text.filter { it.isLetter() }
        if (letters.length < 3) return text
        val uppercaseRatio = letters.count { it.isUpperCase() }.toFloat() / letters.length
        if (uppercaseRatio < 0.75f) return text

        val lowered = text.lowercase(Locale.ENGLISH)
        val sb = StringBuilder(lowered.length)
        var capitalizeNext = true

        for (i in lowered.indices) {
            val ch = lowered[i]
            if (capitalizeNext && ch.isLetter()) {
                sb.append(ch.uppercaseChar())
                capitalizeNext = false
            } else {
                sb.append(ch)
            }
            if (ch == '.' || ch == '!' || ch == '?' || ch == '…') {
                capitalizeNext = true
            }
        }

        return sb.toString()
            .replace(Regex("\\bi\\b"), "I")
            .replace(Regex("\\bi'(m|ve|ll|d)\\b")) { match -> "I'${match.groupValues[1]}" }
    }

    private fun polishIndonesianDialogue(text: String): String {
        return text
            .replace(Regex("\\bAnda\\b"), "kamu")
            .replace(Regex("\\banda\\b"), "kamu")
            .replace(Regex("\\bSaya\\b"), "Aku")
            .replace(Regex("\\bsaya\\b"), "aku")
            .replace(Regex("\\bMengapa\\b"), "Kenapa")
            .replace(Regex("\\bmengapa\\b"), "kenapa")
            .replace(Regex("\\bApakah kamu\\b"), "Apa kamu")
            .replace(Regex("\\bapakah kamu\\b"), "apa kamu")
            .replace(Regex("\\s+([!?])"), "$1")
    }
}
