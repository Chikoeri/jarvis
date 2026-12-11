package com.jarvis.app.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.jarvis.core.models.CachedModelList
import com.jarvis.core.models.ModelInfo
import java.text.DateFormat
import java.util.Date

/** UI state of one list: the cached list, a fetch in flight, the last fetch error. */
data class ListUi(val cached: CachedModelList? = null, val loading: Boolean = false, val error: String? = null)

/** Case-insensitive filter over id, display name and note. */
fun filterModels(all: List<ModelInfo>, query: String): List<ModelInfo> {
    val q = query.trim()
    if (q.isEmpty()) return all
    return all.filter { it.id.contains(q, true) || it.label.contains(q, true) || it.note.contains(q, true) }
}

/**
 * A model field the owner can type into freely (any id) or fill from the provider's fetched list
 * through a searchable picker. Whatever is in the field is what the clients use.
 */
@Composable
fun ModelPicker(
    label: String,
    value: String,
    list: ListUi?,
    canFetch: Boolean,
    onChange: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedTextField(
            value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
            supportingText = { Text("Type any id, or choose from the provider's list.") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text), modifier = Modifier.fillMaxWidth(),
        )
        if (canFetch) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val count = list?.cached?.list?.models?.size
                TextButton(enabled = count != null && count > 0, onClick = { open = true }) {
                    Text(if (count != null) "Choose from list ($count)" else "Choose from list")
                }
                TextButton(enabled = list?.loading != true, onClick = onRefresh) { Text("Refresh") }
                if (list?.loading == true) CircularProgressIndicator(modifier = Modifier.padding(start = 4.dp).size(20.dp))
            }
            list?.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            list?.cached?.let { c ->
                val note = c.list.filterNote.ifBlank { "models" }
                val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(c.fetchedAtMillis))
                Text(
                    "${c.list.models.size} $note (of ${c.list.totalListed} listed) · fetched $time",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    if (open) {
        val models = list?.cached?.list?.models.orEmpty()
        PickerDialog(label, models, value, onPick = { onChange(it); open = false }, onDismiss = { open = false })
    }
}

@Composable
private fun PickerDialog(title: String, models: List<ModelInfo>, current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    label = { Text("Search") }, modifier = Modifier.fillMaxWidth(),
                )
                val shown = filterModels(models, query)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    val typed = query.trim()
                    if (typed.isNotEmpty() && models.none { it.id == typed }) {
                        item {
                            Text(
                                "Use \"$typed\" as typed",
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.fillMaxWidth().clickable { onPick(typed) }.padding(vertical = 10.dp),
                            )
                            HorizontalDivider()
                        }
                    }
                    items(shown, key = { it.id }) { m ->
                        Column(Modifier.fillMaxWidth().clickable { onPick(m.id) }.padding(vertical = 8.dp)) {
                            Text(m.label, fontWeight = if (m.id == current) FontWeight.Bold else FontWeight.Normal)
                            if (m.label != m.id) Text(m.id, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (m.note.isNotBlank()) Text(m.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider()
                    }
                }
                if (shown.isEmpty()) Text("No model matches \"${query.trim()}\".", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    }
}
