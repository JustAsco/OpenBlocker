package org.openblocker.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openblocker.android.Blocker
import org.openblocker.android.R
import org.openblocker.android.core.AppState
import org.openblocker.android.core.Category
import org.openblocker.android.core.Domains
import org.openblocker.android.core.Lock
import org.openblocker.android.core.SiteInput

@Composable
fun SitesScreen(blocker: Blocker, state: AppState, now: Long, padding: PaddingValues) {
    val locked = state.isLocked(now)
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(padding),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.tab_websites), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        if (locked) {
            val block = state.activeBlock(now)
            IconText(
                R.drawable.ic_lock,
                if (block?.lock == Lock.TIMER) {
                    stringResource(R.string.locked_list, formatTime(LocalContext.current, block.endsAt!!))
                } else {
                    stringResource(R.string.locked_list_text)
                },
                Amber,
            )
        }
        Card {
            Text(stringResource(R.string.your_websites), Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            AddSite { domain -> blocker.update { it.addSite(domain) } }
            if (state.sites.isEmpty()) {
                Text(
                    stringResource(R.string.no_own_sites),
                    Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            for (site in state.sites) {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(Domains.display(site), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { blocker.update { it.removeSite(site, System.currentTimeMillis()) } }, enabled = !locked) {
                        Icon(
                            painterResource(if (locked) R.drawable.ic_lock else R.drawable.ic_close),
                            stringResource(R.string.remove_site, Domains.display(site)),
                            Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
        Card {
            Text(stringResource(R.string.categories), Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            blocker.catalog.categories.forEachIndexed { i, category ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val on = category.id in state.categories
                CategoryRow(category, on, enabled = !(locked && on)) { new ->
                    blocker.update { it.setCategory(category.id, new, System.currentTimeMillis()) }
                }
            }
        }
    }
}

@Composable
private fun AddSite(onAdd: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf<SiteInput?>(null) }

    fun add(domain: String) {
        onAdd(domain)
        text = ""
        problem = null
    }

    fun submit() {
        when (val input = Domains.parse(text)) {
            is SiteInput.Site -> add(input.domain)
            else -> problem = input
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                problem = null
            },
            modifier = Modifier.weight(1f),
            placeholder = { Text(stringResource(R.string.add_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            isError = problem != null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Uri, ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) submit() }),
        )
        Button(onClick = ::submit, enabled = text.isNotBlank()) { Text(stringResource(R.string.add)) }
    }
    when (val p = problem) {
        is SiteInput.PartOfSite -> {
            Text(stringResource(R.string.part_of_site), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = Amber)
            TextButton(onClick = { add(p.domain) }) { Text(stringResource(R.string.block_all_of, Domains.display(p.domain))) }
        }
        SiteInput.Invalid -> Text(
            stringResource(R.string.invalid_site),
            Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        else -> {}
    }
}

@Composable
private fun CategoryRow(category: Category, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(category.icon, style = MaterialTheme.typography.titleLarge)
        Column(Modifier.weight(1f)) {
            Text(category.label(), style = MaterialTheme.typography.bodyLarge)
            Text(
                category.sites.joinToString { it.name },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(checked = on, onCheckedChange = null, enabled = enabled)
    }
}
