package app.lawnchair.ui.preferences.destinations

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import android.content.ClipData
import android.content.ClipboardManager
import app.lawnchair.bugreport.PrimeIconAudit
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.android.launcher3.PrimeDebugLog
import com.android.launcher3.R

@Composable
fun PrimeDiagnosticLogsPreference() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val query = remember { mutableStateOf("") }
    val audit = remember { mutableStateOf("") }
    val auditing = remember { mutableStateOf(false) }
    val logs = remember { mutableStateOf(PrimeDebugLog.getText()) }
    val iconsOnly = remember { mutableStateOf(false) }
    val noIconDiagnostics = stringResource(R.string.prime_diag_no_icons)
    val visibleLogs = if (iconsOnly.value) {
        logs.value.lineSequence().filter { it.contains("PrimeIconCompare") }.joinToString("\n")
            .ifEmpty { noIconDiagnostics }
    } else {
        logs.value
    }

    PreferenceLayout(
        label = stringResource(R.string.prime_diagnostic_logs),
        backArrowVisible = true,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Text(stringResource(R.string.prime_icon_audit_title), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = query.value,
                onValueChange = { query.value = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.prime_icon_audit_query)) },
                enabled = !auditing.value,
            )
            Row {
                Button(
                    enabled = query.value.isNotBlank() && !auditing.value,
                    onClick = {
                        val requested = query.value
                        auditing.value = true
                        scope.launch {
                            try {
                                val report = withContext(Dispatchers.IO) {
                                    val shape = PreferenceManager2.getInstance(context).iconShape.firstCached()
                                    PrimeIconAudit.inspect(context, requested, shape)
                                }
                                audit.value = report
                            } catch (e: Exception) {
                                audit.value = e.toString()
                            } finally {
                                auditing.value = false
                            }
                        }
                    },
                ) {
                    Text(stringResource(if (auditing.value) R.string.prime_icon_audit_running else R.string.prime_icon_audit_run))
                }
                Button(
                    enabled = audit.value.isNotBlank(),
                    onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Prime icon audit", audit.value))
                    },
                ) { Text(stringResource(R.string.prime_diag_copy)) }
            }
            if (audit.value.isNotBlank()) {
                SelectionContainer {
                    Text(audit.value, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row {
                Button(onClick = { logs.value = PrimeDebugLog.getText() }) {
                    Text(stringResource(R.string.prime_diag_refresh))
                }
                Button(
                onClick = {
                    PrimeDebugLog.clear()
                    logs.value = PrimeDebugLog.getText()
                },
            ) {
                Text(stringResource(R.string.prime_diagnostic_logs_clear))
                }
            }
            Row {
                Button(onClick = { iconsOnly.value = true }) { Text(stringResource(R.string.prime_diag_icons)) }
                Button(onClick = { iconsOnly.value = false }) { Text(stringResource(R.string.prime_diag_all)) }
            }
            SelectionContainer {
                Text(
                    text = visibleLogs,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
            }
        }
    }
}
