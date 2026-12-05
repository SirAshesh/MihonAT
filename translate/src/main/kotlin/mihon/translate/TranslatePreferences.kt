package mihon.translate

import com.google.mlkit.nl.translate.TranslateLanguage
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import java.util.Locale

enum class TranslateSourceLanguage(
    val mlKitCode: String,
) {
    JAPANESE(TranslateLanguage.JAPANESE),
    KOREAN(TranslateLanguage.KOREAN),
    CHINESE(TranslateLanguage.CHINESE),
    ENGLISH(TranslateLanguage.ENGLISH),
}

@Inject
@SingleIn(AppScope::class)
class TranslatePreferences(
    preferenceStore: PreferenceStore,
) {
    val enabled: Preference<Boolean> = preferenceStore.getBoolean("pref_translate_enabled", false)

    val sourceLanguage: Preference<TranslateSourceLanguage> = preferenceStore.getEnum(
        "pref_translate_source_lang",
        TranslateSourceLanguage.JAPANESE,
    )

    // Intentionally empty by default so the user explicitly picks their target language.
    val targetLanguage: Preference<String> = preferenceStore.getString("pref_translate_target_lang", "")

    val requireWifiForModelDownload: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_translate_wifi_only",
        true,
    )

    val maxCacheSizeMb: Preference<Int> = preferenceStore.getInt("pref_translate_cache_mb", 512)

    val fontScalePercent: Preference<Int> = preferenceStore.getInt("pref_translate_font_scale", 100)

    fun isConfiguredAndEnabled(): Boolean {
        return enabled.get() && targetLanguage.get().isNotBlank()
    }

    companion object {
        fun availableTargetLanguages(): List<Pair<String, String>> {
            val displayLocale = Locale.getDefault()
            return TranslateLanguage.getAllLanguages()
                .map { code ->
                    val locale = Locale.forLanguageTag(code)
                    val label = locale.getDisplayName(displayLocale)
                        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(displayLocale) else it.toString() }
                    code to label
                }
                .sortedBy { it.second }
        }
    }
}
