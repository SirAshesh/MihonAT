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
    val displayName: String,
) {
    JAPANESE(TranslateLanguage.JAPANESE, "Japanese"),
    KOREAN(TranslateLanguage.KOREAN, "Korean"),
    CHINESE(TranslateLanguage.CHINESE, "Chinese"),
    ENGLISH(TranslateLanguage.ENGLISH, "English"),
}

enum class TranslateEngineMode {
    LLM_VISION,
    LLM_TEXT,
    LOCAL_VOXNEXUS,
    ML_KIT_OFFLINE,
}

enum class LlmProviderType(val defaultBaseUrl: String) {
    OPENAI_COMPATIBLE("https://api.openai.com/v1"),
    GEMINI_NATIVE("https://generativelanguage.googleapis.com/v1beta"),
}

enum class TranslationTone {
    NATURAL,
    FORMAL,
    CUSTOM,
}

@Inject
@SingleIn(AppScope::class)
class TranslatePreferences(
    preferenceStore: PreferenceStore,
) {
    val enabled: Preference<Boolean> = preferenceStore.getBoolean("pref_translate_enabled", false)

    val engineMode: Preference<TranslateEngineMode> = preferenceStore.getEnum(
        "pref_translate_engine_mode",
        TranslateEngineMode.ML_KIT_OFFLINE,
    )

    val sourceLanguage: Preference<TranslateSourceLanguage> = preferenceStore.getEnum(
        "pref_translate_source_lang",
        TranslateSourceLanguage.JAPANESE,
    )

    // Intentionally empty by default so the user explicitly picks their target language.
    val targetLanguage: Preference<String> = preferenceStore.getString("pref_translate_target_lang", "")

    val llmProvider: Preference<LlmProviderType> = preferenceStore.getEnum(
        "pref_translate_llm_provider",
        LlmProviderType.OPENAI_COMPATIBLE,
    )

    val llmBaseUrl: Preference<String> = preferenceStore.getString(
        "pref_translate_llm_base_url",
        LlmProviderType.OPENAI_COMPATIBLE.defaultBaseUrl,
    )

    val llmApiKey: Preference<String> = preferenceStore.getString("pref_translate_llm_api_key", "")

    val llmModel: Preference<String> = preferenceStore.getString("pref_translate_llm_model", "")

    val translationTone: Preference<TranslationTone> = preferenceStore.getEnum(
        "pref_translate_tone",
        TranslationTone.NATURAL,
    )

    val customPrompt: Preference<String> = preferenceStore.getString("pref_translate_custom_prompt", "")

    val hfToken: Preference<String> = preferenceStore.getString("pref_translate_hf_token", "")

    val requireWifiForModelDownload: Preference<Boolean> = preferenceStore.getBoolean(
        "pref_translate_wifi_only",
        true,
    )

    val maxCacheSizeMb: Preference<Int> = preferenceStore.getInt("pref_translate_cache_mb", 512)

    val fontScalePercent: Preference<Int> = preferenceStore.getInt("pref_translate_font_scale", 100)

    fun isConfiguredAndEnabled(): Boolean {
        if (!enabled.get() || targetLanguage.get().isBlank()) return false
        return when (engineMode.get()) {
            TranslateEngineMode.ML_KIT_OFFLINE -> true
            TranslateEngineMode.LOCAL_VOXNEXUS -> FloresLanguageMapper.isSupported(targetLanguage.get())
            TranslateEngineMode.LLM_VISION, TranslateEngineMode.LLM_TEXT ->
                llmBaseUrl.get().isNotBlank() && llmModel.get().isNotBlank()
        }
    }

    fun targetLanguageDisplayName(code: String = targetLanguage.get()): String {
        if (code.isBlank()) return ""
        val displayLocale = Locale.getDefault()
        val locale = Locale.forLanguageTag(code)
        val resolved = locale.getDisplayName(displayLocale)
        return if (resolved.isNotBlank() && !resolved.equals(code, ignoreCase = true)) {
            resolved.replaceFirstChar { if (it.isLowerCase()) it.titlecase(displayLocale) else it.toString() }
        } else {
            code
        }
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
