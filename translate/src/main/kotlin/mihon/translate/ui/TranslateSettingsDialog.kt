package mihon.translate.ui

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import mihon.translate.LlmProviderType
import mihon.translate.LocalModelStatus
import mihon.translate.R
import mihon.translate.TranslateEngineMode
import mihon.translate.TranslateGraph
import mihon.translate.TranslatePreferences
import mihon.translate.TranslateSourceLanguage
import mihon.translate.TranslationTone
import tachiyomi.presentation.core.util.collectAsState
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TranslateSettingsDialog(
    onDismissRequest: () -> Unit,
    initialTab: Int = 0,
) {
    val context = LocalContext.current
    val graph = remember(context) { context.metroGraph<TranslateGraph>() }
    val preferences = graph.translatePreferences
    val modelManager = graph.translateModelManager
    val llmClient = graph.llmTranslationClient
    val localModelManager = graph.localModelManager
    val diskCache = graph.pageTranslationEngine.diskCache
    val scope = rememberCoroutineScope()

    val enabled by preferences.enabled.collectAsState()
    val engineMode by preferences.engineMode.collectAsState()
    val sourceLang by preferences.sourceLanguage.collectAsState()
    val targetLang by preferences.targetLanguage.collectAsState()
    val llmProvider by preferences.llmProvider.collectAsState()
    val llmBaseUrl by preferences.llmBaseUrl.collectAsState()
    val llmApiKey by preferences.llmApiKey.collectAsState()
    val llmModel by preferences.llmModel.collectAsState()
    val translationTone by preferences.translationTone.collectAsState()
    val customPrompt by preferences.customPrompt.collectAsState()
    val wifiOnly by preferences.requireWifiForModelDownload.collectAsState()
    val fontScale by preferences.fontScalePercent.collectAsState()
    val maxCacheMb by preferences.maxCacheSizeMb.collectAsState()

    val downloadedModels by modelManager.downloadedModels.collectAsState()
    val downloadingModels by modelManager.downloadingModels.collectAsState()
    val localModelStatus by localModelManager.status.collectAsState()

    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    var cacheSizeBytes by remember { mutableLongStateOf(diskCache.totalSizeBytes()) }
    var showSourcePicker by remember { mutableStateOf(false) }
    var showTargetPicker by remember { mutableStateOf(false) }
    var enableAfterTargetSelect by remember { mutableStateOf(false) }
    var showApiKey by remember { mutableStateOf(false) }
    var isTestingLlm by remember { mutableStateOf(false) }
    var llmTestResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var modelError by remember { mutableStateOf<String?>(null) }

    val availableTargets = remember { TranslatePreferences.availableTargetLanguages() }
    val targetLabel = remember(targetLang, availableTargets) {
        availableTargets.firstOrNull { it.first == targetLang }?.second
    }

    LaunchedEffect(Unit) {
        val _ = runCatching { modelManager.refreshDownloadedModels() }
        localModelManager.refresh()
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(R.string.translate_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 540.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PrimaryTabRow(selectedTabIndex = selectedTab) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text(stringResource(R.string.translate_tab_general)) },
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text(stringResource(R.string.translate_tab_local_model)) },
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (selectedTab == 1) {
                        LocalModelTabContent()
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (!enabled && targetLang.isBlank()) {
                                        enableAfterTargetSelect = true
                                        showTargetPicker = true
                                    } else {
                                        preferences.enabled.set(!enabled)
                                    }
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.translate_enabled),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = if (targetLang.isBlank()) {
                                        stringResource(R.string.translate_select_target_prompt)
                                    } else {
                                        stringResource(R.string.translate_enabled_summary)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = enabled && targetLang.isNotBlank(),
                                onCheckedChange = { checked ->
                                    if (checked && targetLang.isBlank()) {
                                        enableAfterTargetSelect = true
                                        showTargetPicker = true
                                    } else {
                                        preferences.enabled.set(checked)
                                    }
                                },
                            )
                        }

                        HorizontalDivider()

                        Text(
                            text = stringResource(R.string.translate_engine_mode),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TranslateEngineMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = mode == engineMode,
                                    onClick = { preferences.engineMode.set(mode) },
                                    label = { Text(engineModeLabel(mode)) },
                                )
                            }
                        }

                        if (engineMode == TranslateEngineMode.LOCAL_VOXNEXUS &&
                            localModelStatus !is LocalModelStatus.Installed
                        ) {
                            Text(
                                text = stringResource(R.string.translate_local_model_missing),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            OutlinedButton(
                                onClick = { selectedTab = 1 },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.translate_local_model_open_tab))
                            }
                        }

                        if (engineMode == TranslateEngineMode.LLM_VISION ||
                            engineMode == TranslateEngineMode.LLM_TEXT
                        ) {
                            HorizontalDivider()
                            Text(
                                text = stringResource(R.string.translate_byom_header),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = stringResource(R.string.translate_provider_format),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = llmProvider == LlmProviderType.OPENAI_COMPATIBLE,
                                    onClick = {
                                        preferences.llmProvider.set(LlmProviderType.OPENAI_COMPATIBLE)
                                        if (llmBaseUrl == LlmProviderType.GEMINI_NATIVE.defaultBaseUrl) {
                                            preferences.llmBaseUrl.set(LlmProviderType.OPENAI_COMPATIBLE.defaultBaseUrl)
                                        }
                                    },
                                    label = { Text(stringResource(R.string.translate_provider_openai)) },
                                )
                                FilterChip(
                                    selected = llmProvider == LlmProviderType.GEMINI_NATIVE,
                                    onClick = {
                                        preferences.llmProvider.set(LlmProviderType.GEMINI_NATIVE)
                                        preferences.llmBaseUrl.set(LlmProviderType.GEMINI_NATIVE.defaultBaseUrl)
                                        if (llmModel.isBlank()) {
                                            preferences.llmModel.set("gemini-2.5-flash")
                                        }
                                    },
                                    label = { Text(stringResource(R.string.translate_provider_gemini)) },
                                )
                            }

                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PresetChip("OpenAI") {
                                    preferences.llmProvider.set(LlmProviderType.OPENAI_COMPATIBLE)
                                    preferences.llmBaseUrl.set("https://api.openai.com/v1")
                                    if (llmModel.isBlank()) preferences.llmModel.set("gpt-4o-mini")
                                }
                                PresetChip("OpenRouter") {
                                    preferences.llmProvider.set(LlmProviderType.OPENAI_COMPATIBLE)
                                    preferences.llmBaseUrl.set("https://openrouter.ai/api/v1")
                                    if (llmModel.isBlank()) preferences.llmModel.set("google/gemini-2.5-flash")
                                }
                                PresetChip("Groq") {
                                    preferences.llmProvider.set(LlmProviderType.OPENAI_COMPATIBLE)
                                    preferences.llmBaseUrl.set("https://api.groq.com/openai/v1")
                                }
                                PresetChip("Ollama") {
                                    preferences.llmProvider.set(LlmProviderType.OPENAI_COMPATIBLE)
                                    preferences.llmBaseUrl.set("http://127.0.0.1:11434/v1")
                                }
                            }

                            OutlinedTextField(
                                value = llmBaseUrl,
                                onValueChange = { preferences.llmBaseUrl.set(it) },
                                label = { Text(stringResource(R.string.translate_base_url)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = llmModel,
                                onValueChange = { preferences.llmModel.set(it) },
                                label = { Text(stringResource(R.string.translate_model_name)) },
                                placeholder = { Text(stringResource(R.string.translate_model_hint)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            @Suppress("DEPRECATION")
                            OutlinedTextField(
                                value = llmApiKey,
                                onValueChange = { preferences.llmApiKey.set(it) },
                                label = { Text(stringResource(R.string.translate_api_key)) },
                                singleLine = true,
                                visualTransformation = if (showApiKey) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                trailingIcon = {
                                    TextButton(onClick = { showApiKey = !showApiKey }) {
                                        Text(if (showApiKey) "Hide" else "Show")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )

                            if (llmBaseUrl.isBlank() || llmModel.isBlank()) {
                                Text(
                                    text = stringResource(R.string.translate_missing_model),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }

                            OutlinedButton(
                                enabled = !isTestingLlm && llmBaseUrl.isNotBlank() && llmModel.isNotBlank(),
                                onClick = {
                                    isTestingLlm = true
                                    llmTestResult = null
                                    scope.launch {
                                        val result = llmClient.testConnection()
                                        llmTestResult = result.fold(
                                            onSuccess = { true to it },
                                            onFailure = { false to (it.localizedMessage ?: it.javaClass.simpleName) },
                                        )
                                        isTestingLlm = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    if (isTestingLlm) {
                                        stringResource(R.string.translate_testing)
                                    } else {
                                        stringResource(R.string.translate_test_connection)
                                    },
                                )
                            }

                            llmTestResult?.let { (ok, message) ->
                                Text(
                                    text = if (ok) {
                                        stringResource(R.string.translate_test_ok, message)
                                    } else {
                                        stringResource(R.string.translate_test_failed, message)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (ok) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    },
                                )
                            }
                        }

                        HorizontalDivider()

                        Text(
                            text = stringResource(R.string.translate_tone_header),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val isOfflineNonLlm = engineMode == TranslateEngineMode.ML_KIT_OFFLINE ||
                                engineMode == TranslateEngineMode.LOCAL_VOXNEXUS
                            val availableTones = if (isOfflineNonLlm) {
                                listOf(TranslationTone.NATURAL, TranslationTone.FORMAL)
                            } else {
                                TranslationTone.entries
                            }
                            availableTones.forEach { tone ->
                                FilterChip(
                                    selected = tone == translationTone,
                                    onClick = { preferences.translationTone.set(tone) },
                                    label = { Text(toneLabel(tone)) },
                                )
                            }
                        }
                        if (engineMode != TranslateEngineMode.ML_KIT_OFFLINE &&
                            engineMode != TranslateEngineMode.LOCAL_VOXNEXUS &&
                            translationTone == TranslationTone.CUSTOM
                        ) {
                            OutlinedTextField(
                                value = customPrompt,
                                onValueChange = { preferences.customPrompt.set(it) },
                                label = { Text(stringResource(R.string.translate_custom_prompt)) },
                                minLines = 2,
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showSourcePicker = true }
                                .padding(vertical = 4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.translate_source_lang),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = sourceLanguageLabel(sourceLang),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    enableAfterTargetSelect = false
                                    showTargetPicker = true
                                }
                                .padding(vertical = 4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.translate_target_lang),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = targetLabel ?: targetLang.ifBlank {
                                    stringResource(R.string.translate_target_not_set)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (targetLang.isBlank()) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            )
                        }

                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.translate_font_scale),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = stringResource(R.string.translate_font_scale_value, fontScale),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            @Suppress("DEPRECATION")
                            Slider(
                                value = fontScale.toFloat(),
                                onValueChange = { preferences.fontScalePercent.set(it.roundToInt()) },
                                valueRange = 60f..160f,
                                steps = 9,
                            )
                        }

                        if (engineMode == TranslateEngineMode.ML_KIT_OFFLINE) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { preferences.requireWifiForModelDownload.set(!wifiOnly) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.translate_wifi_only),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                Switch(
                                    checked = wifiOnly,
                                    onCheckedChange = { preferences.requireWifiForModelDownload.set(it) },
                                )
                            }

                            HorizontalDivider()

                            Text(
                                text = stringResource(R.string.translate_models_header),
                                style = MaterialTheme.typography.titleSmall,
                            )

                            ModelRow(
                                label = sourceLanguageLabel(sourceLang),
                                langCode = sourceLang.mlKitCode,
                                isDownloaded = sourceLang.mlKitCode in downloadedModels,
                                isDownloading = sourceLang.mlKitCode in downloadingModels,
                                onDownload = {
                                    modelError = null
                                    scope.launch {
                                        val _ = runCatching {
                                            modelManager.downloadModel(sourceLang.mlKitCode, wifiOnly)
                                        }
                                            .onFailure { modelError = it.localizedMessage ?: it.javaClass.simpleName }
                                    }
                                },
                                onDelete = {
                                    scope.launch {
                                        val _ = runCatching { modelManager.deleteModel(sourceLang.mlKitCode) }
                                    }
                                },
                            )

                            if (targetLang.isNotBlank() && targetLang != sourceLang.mlKitCode) {
                                ModelRow(
                                    label = targetLabel ?: targetLang,
                                    langCode = targetLang,
                                    isDownloaded = targetLang in downloadedModels,
                                    isDownloading = targetLang in downloadingModels,
                                    onDownload = {
                                        modelError = null
                                        scope.launch {
                                            val _ = runCatching { modelManager.downloadModel(targetLang, wifiOnly) }
                                                .onFailure {
                                                    modelError = it.localizedMessage ?: it.javaClass.simpleName
                                                }
                                        }
                                    },
                                    onDelete = {
                                        scope.launch {
                                            val _ = runCatching { modelManager.deleteModel(targetLang) }
                                        }
                                    },
                                )
                            }

                            modelError?.let { error ->
                                Text(
                                    text = stringResource(R.string.translate_model_error, error),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }

                        HorizontalDivider()

                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.translate_cache_limit),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = stringResource(R.string.translate_cache_limit_value, maxCacheMb),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            @Suppress("DEPRECATION")
                            Slider(
                                value = maxCacheMb.toFloat(),
                                onValueChange = { preferences.maxCacheSizeMb.set(it.roundToInt()) },
                                valueRange = 128f..2048f,
                                steps = 14,
                            )
                            OutlinedButton(
                                onClick = {
                                    diskCache.clear()
                                    cacheSizeBytes = diskCache.totalSizeBytes()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                val sizeText = Formatter.formatFileSize(context, cacheSizeBytes)
                                Text(text = "${stringResource(R.string.translate_clear_cache)} ($sizeText)")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.translate_close))
            }
        },
    )

    if (showSourcePicker) {
        SourceLanguagePickerDialog(
            current = sourceLang,
            onSelect = {
                preferences.sourceLanguage.set(it)
                showSourcePicker = false
            },
            onDismiss = { showSourcePicker = false },
        )
    }

    if (showTargetPicker) {
        TargetLanguagePickerDialog(
            languages = availableTargets,
            currentCode = targetLang,
            onSelect = { code ->
                preferences.targetLanguage.set(code)
                if (enableAfterTargetSelect) {
                    preferences.enabled.set(true)
                    enableAfterTargetSelect = false
                }
                showTargetPicker = false
            },
            onDismiss = {
                enableAfterTargetSelect = false
                showTargetPicker = false
            },
        )
    }
}

@Composable
private fun PresetChip(label: String, onClick: () -> Unit) {
    FilterChip(
        selected = false,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
    )
}

@Composable
private fun ModelRow(
    label: String,
    langCode: String,
    isDownloaded: Boolean,
    isDownloading: Boolean,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = "$label ($langCode)", style = MaterialTheme.typography.bodyMedium)
            Text(
                text = when {
                    isDownloading -> stringResource(R.string.translate_model_downloading)
                    isDownloaded -> stringResource(R.string.translate_model_downloaded)
                    else -> stringResource(R.string.translate_model_not_downloaded)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when {
            isDownloading -> CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            isDownloaded -> TextButton(onClick = onDelete) {
                Text(stringResource(R.string.translate_model_delete))
            }
            else -> TextButton(onClick = onDownload) {
                Text(stringResource(R.string.translate_model_download))
            }
        }
    }
}

@Composable
internal fun SourceLanguagePickerDialog(
    current: TranslateSourceLanguage,
    onSelect: (TranslateSourceLanguage) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.translate_source_lang)) },
        text = {
            Column {
                TranslateSourceLanguage.entries.forEach { lang ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(lang) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = lang == current, onClick = { onSelect(lang) })
                        Spacer(Modifier.width(8.dp))
                        Text(sourceLanguageLabel(lang))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.translate_close))
            }
        },
    )
}

@Composable
internal fun TargetLanguagePickerDialog(
    languages: List<Pair<String, String>>,
    currentCode: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, languages) {
        if (query.isBlank()) {
            languages
        } else {
            val q = query.trim().lowercase()
            languages.filter { (code, name) ->
                code.lowercase().contains(q) || name.lowercase().contains(q)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.translate_target_lang)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("Indonesia, English, …") },
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                    items(filtered, key = { it.first }) { (code, name) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(code) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = code == currentCode,
                                onClick = { onSelect(code) },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(text = "$name ($code)")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.translate_close))
            }
        },
    )
}

@Composable
internal fun engineModeLabel(mode: TranslateEngineMode): String {
    return when (mode) {
        TranslateEngineMode.LLM_VISION -> stringResource(R.string.translate_engine_llm_vision)
        TranslateEngineMode.LLM_TEXT -> stringResource(R.string.translate_engine_llm_text)
        TranslateEngineMode.LOCAL_VOXNEXUS -> stringResource(R.string.translate_engine_local_voxnexus)
        TranslateEngineMode.ML_KIT_OFFLINE -> stringResource(R.string.translate_engine_mlkit)
    }
}

@Composable
private fun toneLabel(tone: TranslationTone): String {
    return when (tone) {
        TranslationTone.NATURAL -> stringResource(R.string.translate_tone_natural)
        TranslationTone.FORMAL -> stringResource(R.string.translate_tone_formal)
        TranslationTone.CUSTOM -> stringResource(R.string.translate_tone_custom)
    }
}

@Composable
internal fun sourceLanguageLabel(language: TranslateSourceLanguage): String {
    return when (language) {
        TranslateSourceLanguage.JAPANESE -> stringResource(R.string.translate_lang_ja)
        TranslateSourceLanguage.KOREAN -> stringResource(R.string.translate_lang_ko)
        TranslateSourceLanguage.CHINESE -> stringResource(R.string.translate_lang_zh)
        TranslateSourceLanguage.ENGLISH -> stringResource(R.string.translate_lang_en)
    }
}
