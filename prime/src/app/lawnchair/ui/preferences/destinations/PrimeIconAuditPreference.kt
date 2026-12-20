package app.lawnchair.ui.preferences.destinations

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.bugreport.PrimeIconAudit
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.ui.preferences.components.layout.PreferenceLayout
import com.android.launcher3.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PrimeIconAuditPreference() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var audit by remember { mutableStateOf("") }
    var auditing by remember { mutableStateOf(false) }

    PreferenceLayout(
        label = stringResource(R.string.prime_icon_audit_title),
        backArrowVisible = true,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.prime_icon_audit_description),
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.prime_icon_audit_query)) },
                enabled = !auditing,
            )
            Button(
                modifier = Modifier.fillMaxWidth(),
                enabled = query.isNotBlank() && !auditing,
                onClick = {
                    val requested = query
                    auditing = true
                    audit = ""
                    scope.launch {
                        try {
                            audit = withContext(Dispatchers.IO) {
                                val shape = PreferenceManager2.getInstance(context).iconShape.firstCached()
                                PrimeIconAudit.inspect(context, requested, shape)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            audit = e.toString()
                        } finally {
                            auditing = false
                        }
                    }
                },
            ) {
                Text(stringResource(if (auditing) R.string.prime_icon_audit_running else R.string.prime_icon_audit_run))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = audit.isNotBlank() && !auditing,
                    onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Prime icon audit", audit))
                    },
                ) { Text(stringResource(R.string.prime_diag_copy)) }
                Button(
                    enabled = audit.isNotBlank() && !auditing,
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, audit)
                        }
                        context.startActivity(Intent.createChooser(intent, context.getString(R.string.prime_diag_share_title)))
                    },
                ) { Text(stringResource(R.string.prime_diag_share)) }
            }
            if (audit.isNotBlank()) {
                SelectionContainer {
                    Text(audit, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
