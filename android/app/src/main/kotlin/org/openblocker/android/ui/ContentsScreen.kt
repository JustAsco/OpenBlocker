package org.openblocker.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.openblocker.android.Blocker
import org.openblocker.android.R
import org.openblocker.android.apps.AppAccess
import org.openblocker.android.apps.InstalledApp
import org.openblocker.android.core.BlockList
import org.openblocker.android.core.Category
import org.openblocker.android.core.Domains
import org.openblocker.android.core.Lock
import org.openblocker.android.core.Service
import org.openblocker.android.core.SiteInput

/** What a block covers: single websites and apps, and whole categories. */
@Composable
fun ContentsScreen(
    blocker: Blocker,
    list: BlockList,
    access: AppAccess,
    now: Long,
    padding: PaddingValues,
    onPickApps: () -> Unit,
    onClose: () -> Unit,
) {
    val installed by blocker.apps.collectAsStateWithLifecycle()
    val running = list.activeBlock(now)
    val locked = list.isLocked(now)
    BackHandler(onBack = onClose)
    val direction = LocalLayoutDirection.current
    val sides = Modifier.padding(start = padding.calculateStartPadding(direction), end = padding.calculateEndPadding(direction))
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        // On a phone held sideways, the keyboard only leaves room for the text field and what it found.
        val cramped = maxHeight < 300.dp
        Column {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).then(sides).padding(top = if (cramped) 0.dp else padding.calculateTopPadding()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!cramped) ScreenTitle(stringResource(R.string.what_to_block), onClose)
                if (running != null && locked && !cramped) {
                    IconText(
                        R.drawable.ic_lock,
                        if (running.lock == Lock.TIMER) {
                            stringResource(R.string.locked_list, formatTime(LocalContext.current, running.endsAt!!))
                        } else {
                            stringResource(R.string.locked_list_text)
                        },
                        Amber,
                    )
                }
                Card {
                    if (!cramped) Title(stringResource(R.string.websites_and_apps), Modifier.padding(bottom = 12.dp))
                    AddField(blocker, list, installed)
                    Entries(blocker, list, installed, locked)
                    OutlinedButton(onClick = onPickApps, Modifier.padding(top = 12.dp)) { Text(stringResource(R.string.choose_apps)) }
                }
                if (!access.granted && blocker.blockedApps(listOf(list), installed).isNotEmpty()) AppAccessCard(access, onWebsitesOnly = null)
                Card {
                    Title(stringResource(R.string.categories), Modifier.padding(bottom = 4.dp))
                    blocker.catalog.categories.forEachIndexed { i, category ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        key(category.id) { CategoryRow(blocker, list, category, installed, locked) }
                    }
                }
            }
            if (!cramped) {
                Button(
                    onClick = onClose,
                    modifier = sides.padding(top = 12.dp, bottom = padding.calculateBottomPadding()).fillMaxWidth().heightIn(min = 48.dp),
                    enabled = running != null || !list.isEmpty,
                ) { Text(stringResource(if (running == null) R.string.continue_button else R.string.done)) }
            }
        }
    }
}

@Composable
private fun Title(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

/** Takes the address of a website, or the name of anything OpenBlocker or the phone knows. */
@Composable
private fun AddField(blocker: Blocker, list: BlockList, installed: List<InstalledApp>) {
    var text by rememberSaveable { mutableStateOf("") }
    var problem by remember { mutableStateOf<Int?>(null) }
    var partOf by remember { mutableStateOf<String?>(null) }
    val wanted = text.trim()
    val matches = remember(wanted, list, installed) { matches(blocker, list, installed, wanted) }

    fun add(change: (BlockList) -> BlockList?) {
        blocker.edit(list.id, change)
        text = ""
        problem = null
        partOf = null
    }

    fun add(match: Match) = when (match) {
        is Match.OfService -> add { it.setService(match.service.id, true, System.currentTimeMillis()) }
        is Match.OfApp -> {
            blocker.addApp(list.id, match.app.packageName)
            add { it }
        }
    }

    fun submit() {
        when (val input = Domains.parse(text)) {
            is SiteInput.Site -> add { it.addSite(input.domain) }
            is SiteInput.PartOfSite -> {
                problem = R.string.part_of_site
                partOf = input.domain
            }
            SiteInput.Invalid -> {
                // Only what can't be meant any other way: a locked block doesn't let go of it again.
                val match = matches.find { it.name.equals(wanted, ignoreCase = true) } ?: matches.singleOrNull()
                when {
                    match != null && !match.covered -> add(match)
                    match == null && matches.any { !it.covered } -> problem = R.string.pick_one
                    matches.isNotEmpty() -> problem = R.string.already_blocked
                    else -> problem = R.string.invalid_site
                }
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                problem = null
                partOf = null
            },
            modifier = Modifier.weight(1f),
            placeholder = { Text(stringResource(R.string.add_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            isError = problem != null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, KeyboardType.Text, ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (wanted.isNotEmpty()) submit() }),
        )
        Button(onClick = ::submit, enabled = wanted.isNotEmpty()) { Text(stringResource(R.string.add)) }
    }
    problem?.let {
        Text(
            stringResource(it),
            Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodySmall,
            color = if (it == R.string.invalid_site) MaterialTheme.colorScheme.error else Amber,
        )
    }
    partOf?.let { domain ->
        TextButton(onClick = { add { it.addSite(domain) } }) { Text(stringResource(R.string.block_all_of, Domains.display(domain))) }
    }
    val suggestions = matches.filter { !it.covered }
    for (match in suggestions.filterIsInstance<Match.OfService>().take(4)) {
        Suggestion(match.name, serviceKind(match.service, installed), onAdd = { add(match) }) { ServiceIcon(blocker, match.service, installed) }
    }
    for (match in suggestions.filterIsInstance<Match.OfApp>().take(3)) {
        Suggestion(match.name, stringResource(R.string.kind_app), onAdd = { add(match) }) { AppIcon(blocker, match.app.packageName, 28.dp) }
    }
}

/** Something whose name (or address) contains what was typed. [covered] is what the block has already. */
private sealed class Match(val name: String, val covered: Boolean) {
    class OfService(val service: Service, covered: Boolean) : Match(service.name, covered)

    class OfApp(val app: InstalledApp, covered: Boolean) : Match(app.name, covered)
}

/** The best matches first. An app that belongs to a service isn't listed on its own. */
private fun matches(blocker: Blocker, list: BlockList, installed: List<InstalledApp>, wanted: String): List<Match> {
    if (wanted.isEmpty()) return emptyList()
    val services = blocker.catalog.search(wanted)
    val covered = list.services + list.categories.mapNotNull(blocker.catalog::category).flatMap { it.services }.map { it.id }
    val apps = installed
        .filter { app -> app.name.contains(wanted, ignoreCase = true) && services.none { app.packageName in it.apps } }
        .sortedByDescending { it.name.startsWith(wanted, ignoreCase = true) }
    return services.map { Match.OfService(it, it.id in covered) } +
        apps.map { Match.OfApp(it, list.blocksApp(it.packageName, it.isGame, blocker.catalog)) }
}

@Composable
private fun Suggestion(name: String, kind: String, onAdd: () -> Unit, icon: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.add), role = Role.Button, onClick = onAdd).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon()
        NameAndKind(name, kind, Modifier.weight(1f))
        Icon(painterResource(R.drawable.ic_plus), null, Modifier.padding(end = 14.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun NameAndKind(name: String, kind: String, modifier: Modifier) = Column(modifier) {
    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(kind, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun serviceKind(service: Service, installed: List<InstalledApp>): String =
    stringResource(if (installed.any { it.packageName in service.apps }) R.string.kind_both else R.string.kind_website)

@Composable
private fun ServiceIcon(blocker: Blocker, service: Service, installed: List<InstalledApp>) {
    val app = installed.find { it.packageName in service.apps }
    if (app != null) AppIcon(blocker, app.packageName, 28.dp) else SiteIcon()
}

@Composable
private fun SiteIcon() = Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
    Icon(painterResource(R.drawable.ic_globe), null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** What the user put on the list one by one. */
@Composable
private fun Entries(blocker: Blocker, list: BlockList, installed: List<InstalledApp>, locked: Boolean) {
    if (list.services.isEmpty() && list.sites.isEmpty() && list.apps.isEmpty()) {
        Text(
            stringResource(R.string.nothing_added),
            Modifier.padding(top = 12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    for (service in list.services.map(blocker.catalog::service).sortedBy { it.name.lowercase() }) {
        key(service.id) {
            Entry(
                service.name, serviceKind(service, installed), locked,
                onRemove = { blocker.edit(list.id) { it.setService(service.id, false, System.currentTimeMillis()) } },
            ) { ServiceIcon(blocker, service, installed) }
        }
    }
    for (site in list.sites) {
        key("site", site) {
            Entry(
                Domains.display(site), stringResource(R.string.kind_website), locked,
                onRemove = { blocker.edit(list.id) { it.removeSite(site, System.currentTimeMillis()) } },
            ) { SiteIcon() }
        }
    }
    val names = remember(list.apps, installed) { list.apps.associateWith(blocker.installed::name) }
    for ((app, name) in names.entries.sortedBy { it.value.lowercase() }) {
        key("app", app) {
            Entry(
                name, stringResource(R.string.kind_app), locked,
                onRemove = { blocker.edit(list.id) { it.removeApp(app, System.currentTimeMillis()) } },
            ) { AppIcon(blocker, app, 28.dp) }
        }
    }
}

/** Something the user put on the list, with a button to take it off again. */
@Composable
private fun Entry(name: String, kind: String, locked: Boolean, onRemove: () -> Unit, icon: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        icon()
        NameAndKind(name, kind, Modifier.weight(1f))
        IconButton(onClick = onRemove, enabled = !locked) {
            Icon(
                painterResource(if (locked) R.drawable.ic_lock else R.drawable.ic_close),
                stringResource(R.string.remove_entry, name),
                Modifier.size(18.dp),
            )
        }
    }
}

/** Switches a whole category on, or unfolds to pick single websites from it. */
@Composable
private fun CategoryRow(blocker: Blocker, list: BlockList, category: Category, installed: List<InstalledApp>, locked: Boolean) {
    val on = category.id in list.categories
    val name = categoryName(LocalContext.current, category)
    var open by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier
                .weight(1f)
                .clickable(onClickLabel = stringResource(if (open) R.string.show_less else R.string.show_more)) { open = !open }
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(category.icon, style = MaterialTheme.typography.titleLarge)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                if (!open) Small(category.services.map { it.name }.ifEmpty { category.programs }.joinToString(), maxLines = 1)
            }
            Icon(
                painterResource(R.drawable.ic_chevron), null,
                Modifier.size(18.dp).rotate(if (open) 180f else 0f),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = on,
            onCheckedChange = { new -> blocker.edit(list.id) { it.setCategory(category, new, System.currentTimeMillis()) } },
            modifier = Modifier.semantics { contentDescription = name },
            enabled = !(locked && on),
        )
    }
    if (!open) return
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        for (service in category.services) {
            val chosen = on || service.id in list.services
            val enabled = !on && !(locked && chosen)
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(chosen, enabled = enabled, role = Role.Checkbox) { new ->
                        blocker.edit(list.id) { it.setService(service.id, new, System.currentTimeMillis()) }
                    }
                    .padding(start = 40.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(service.name, Modifier.weight(1f))
                Checkbox(checked = chosen, onCheckedChange = null, enabled = enabled)
            }
        }
        // What else comes with the whole category.
        val inServices = category.services.flatMap { it.apps }
        val apps = installed.filter { it.packageName !in inServices && (it.packageName in category.apps || (it.isGame && category.includesGames)) }
        if (apps.isNotEmpty()) Small(stringResource(R.string.apps_on_phone, apps.joinToString { it.name }))
        else if (category.services.isEmpty()) Small(category.programs.joinToString())
    }
}

@Composable
private fun Small(text: String, maxLines: Int = Int.MAX_VALUE) = Text(
    text,
    Modifier.padding(top = 2.dp),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
)
