package mihon.translate.ui

import android.os.SystemClock
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import mihon.translate.LocalModelManager
import mihon.translate.LocalModelStatus
import mihon.translate.R
import mihon.translate.TranslateEngineMode
import mihon.translate.TranslateGraph
import tachiyomi.presentation.core.util.collectAsState

@Composable
internal fun LocalModelTabContent() {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val graph = remember(context) { context.metroGraph<TranslateGraph>() }
    val preferences = graph.translatePreferences
    val localModelManager = graph.localModelManager
    val voxNexusTranslator = graph.voxNexusLocalTranslator
    val scope = rememberCoroutineScope()

    val status by localModelManager.status.collectAsState()
    val hfToken by preferences.hfToken.collectAsState()
    val targetLang by preferences.targetLanguage.collectAsState()

    var showHfToken by remember { mutableStateOf(false) }
    var isTesting by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Triple<Boolean, Long, String>?>(null) }

    val ggufPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            testResult = null
            scope.launch {
                val res = localModelManager.importLocalGguf(uri)
                if (res.isSuccess) {
                    preferences.engineMode.set(TranslateEngineMode.LOCAL_VOXNEXUS)
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        localModelManager.refresh()
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.translate_local_model_header),
            style = MaterialTheme.typography.titleSmall,
        )

        if (!voxNexusTranslator.isEngineAvailable()) {
            Text(
                text = stringResource(R.string.translate_local_model_unsupported_abi),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "voxnexusai/VoxNexus-MT-0.6B (Q4_0)",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = stringResource(R.string.translate_local_model_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                when (val s = status) {
                    LocalModelStatus.NotInstalled -> {
                        Text(
                            text = stringResource(R.string.translate_model_not_downloaded),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    is LocalModelStatus.Downloading -> {
                        val dl = Formatter.formatFileSize(context, s.downloadedBytes)
                        val tot = if (s.totalBytes > 0L) Formatter.formatFileSize(context, s.totalBytes) else "346 MB"
                        Text(
                            text = stringResource(R.string.translate_local_downloading, dl, tot),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (s.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { (s.downloadedBytes.toFloat() / s.totalBytes).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                    LocalModelStatus.Importing -> {
                        Text(
                            text = stringResource(R.string.translate_local_importing),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    is LocalModelStatus.Installed -> {
                        val sizeStr = Formatter.formatFileSize(context, s.metadata.sizeBytes)
                        Text(
                            text = stringResource(R.string.translate_local_installed, s.metadata.displayName, sizeStr),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    is LocalModelStatus.Error -> {
                        Text(
                            text = s.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }

        Text(
            text = stringResource(R.string.translate_local_model_gated_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        @Suppress("DEPRECATION")
        OutlinedTextField(
            value = hfToken,
            onValueChange = { preferences.hfToken.set(it) },
            label = { Text(stringResource(R.string.translate_hf_token)) },
            singleLine = true,
            visualTransformation = if (showHfToken) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                TextButton(onClick = { showHfToken = !showHfToken }) {
                    Text(if (showHfToken) "Hide" else "Show")
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )

        val isBusy = status is LocalModelStatus.Downloading || status is LocalModelStatus.Importing

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                enabled = !isBusy,
                onClick = {
                    testResult = null
                    scope.launch {
                        val res = localModelManager.downloadVoxNexusFromHuggingFace(hfToken)
                        if (res.isSuccess) {
                            preferences.engineMode.set(TranslateEngineMode.LOCAL_VOXNEXUS)
                        }
                    }
                },
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.translate_model_download))
            }

            OutlinedButton(
                enabled = !isBusy,
                onClick = { ggufPickerLauncher.launch(arrayOf("*/*")) },
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.translate_import_gguf))
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = { uriHandler.openUri(LocalModelManager.VOXNEXUS_PAGE_URL) }) {
                Text(stringResource(R.string.translate_open_hf_page))
            }

            if (status is LocalModelStatus.Installed) {
                TextButton(
                    enabled = !isBusy,
                    onClick = {
                        testResult = null
                        voxNexusTranslator.unloadModel()
                        localModelManager.deleteInstalledModel()
                    },
                ) {
                    Text(
                        text = stringResource(R.string.translate_model_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        if (status is LocalModelStatus.Installed && voxNexusTranslator.isEngineAvailable()) {
            OutlinedButton(
                enabled = !isTesting,
                onClick = {
                    isTesting = true
                    testResult = null
                    scope.launch {
                        val t0 = SystemClock.elapsedRealtime()
                        val effectiveTarget = targetLang.ifBlank { "id" }
                        val res = voxNexusTranslator.testSample(
                            sampleText = "こんにちは、元気ですか？",
                            sourceCode = "ja",
                            targetCode = effectiveTarget,
                        )
                        val elapsed = SystemClock.elapsedRealtime() - t0
                        testResult = res.fold(
                            onSuccess = { Triple(true, elapsed, it) },
                            onFailure = { Triple(false, elapsed, it.localizedMessage ?: it.javaClass.simpleName) },
                        )
                        isTesting = false
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (isTesting) {
                        stringResource(R.string.translate_testing)
                    } else {
                        stringResource(R.string.translate_test_local)
                    },
                )
            }

            testResult?.let { (ok, elapsedMs, message) ->
                Text(
                    text = if (ok) {
                        stringResource(R.string.translate_local_test_result, elapsedMs, message)
                    } else {
                        message
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
