package mihon.translate.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import mihon.core.metro.metroGraph
import mihon.translate.LocalModelStatus
import mihon.translate.R
import mihon.translate.TranslateEngineMode
import mihon.translate.TranslateGraph
import mihon.translate.TranslatePreferences
import mihon.translate.TranslateSourceLanguage
import tachiyomi.presentation.core.util.collectAsState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TranslateReaderDialog(
    onDismissRequest: () -> Unit,
    onApplyAndReload: () -> Unit,
) {
    val context = LocalContext.current
    val graph = remember(context) { context.metroGraph<TranslateGraph>() }
    val preferences = graph.translatePreferences
    val localModelManager = graph.localModelManager

    val enabled by preferences.enabled.collectAsState()
    val engineMode by preferences.engineMode.collectAsState()
    val sourceLang by preferences.sourceLanguage.collectAsState()
    val targetLang by preferences.targetLanguage.collectAsState()
    val llmModel by preferences.llmModel.collectAsState()
    val localModelStatus by localModelManager.status.collectAsState()

    val availableTargets = remember { TranslatePreferences.availableTargetLanguages() }
    val targetLabel = remember(targetLang, availableTargets) {
        availableTargets.firstOrNull { it.first == targetLang }?.second
    }

    var showTargetPicker by remember { mutableStateOf(false) }
    var enableAfterTargetSelect by remember { mutableStateOf(false) }
    var fullSettingsTab by remember { mutableIntStateOf(-1) }

    val needsLlmSetup = (engineMode == TranslateEngineMode.LLM_VISION || engineMode == TranslateEngineMode.LLM_TEXT) &&
        llmModel.isBlank()
    val needsLocalModelSetup = engineMode == TranslateEngineMode.LOCAL_VOXNEXUS &&
        localModelStatus !is LocalModelStatus.Installed

    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(R.string.translate_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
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
                    Text(
                        text = stringResource(R.string.translate_enabled),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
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

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                    if (needsLlmSetup) {
                        Text(
                            text = stringResource(R.string.translate_missing_model),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (needsLocalModelSetup) {
                        Text(
                            text = stringResource(R.string.translate_local_model_missing),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.translate_source_lang),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TranslateSourceLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = lang == sourceLang,
                                onClick = { preferences.sourceLanguage.set(lang) },
                                label = { Text(sourceLanguageLabel(lang)) },
                            )
                        }
                    }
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
                        text = targetLabel ?: targetLang.ifBlank { stringResource(R.string.translate_target_not_set) },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (targetLang.isBlank()) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { fullSettingsTab = 0 }) {
                        Text(stringResource(R.string.translate_byom_header))
                    }
                    TextButton(onClick = { fullSettingsTab = 1 }) {
                        Text(stringResource(R.string.translate_tab_local_model))
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(R.string.translate_close))
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (enabled && targetLang.isBlank()) {
                        enableAfterTargetSelect = true
                        showTargetPicker = true
                    } else if (enabled && needsLlmSetup) {
                        fullSettingsTab = 0
                    } else if (enabled && needsLocalModelSetup) {
                        fullSettingsTab = 1
                    } else {
                        onDismissRequest()
                        onApplyAndReload()
                    }
                },
            ) {
                Text(stringResource(R.string.translate_quick_apply))
            }
        },
    )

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

    if (fullSettingsTab >= 0) {
        TranslateSettingsDialog(
            initialTab = fullSettingsTab,
            onDismissRequest = { fullSettingsTab = -1 },
        )
    }
}
