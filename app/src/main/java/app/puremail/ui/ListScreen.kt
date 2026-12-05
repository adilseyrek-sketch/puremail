@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package app.puremail.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import app.puremail.data.Account
import app.puremail.data.MailRepository
import app.puremail.data.MessageEntity
import app.puremail.formatDate
import app.puremail.normalizeSubject
import kotlinx.coroutines.launch

sealed interface ListRow {
    data class Header(val text: String) : ListRow
    data class Item(val m: MessageEntity, val indent: Boolean, val count: Int, val key: String) : ListRow
}

fun buildRows(
    msgs: List<MessageEntity>,
    threads: Boolean,
    vipFirst: Boolean,
    vips: Set<String>,
    expanded: Set<String>
): List<ListRow> {
    fun group(list: List<MessageEntity>): List<ListRow> {
        if (!threads) return list.map { ListRow.Item(it, false, 1, "") }
        val groups = LinkedHashMap<String, MutableList<MessageEntity>>()
        for (m in list) {
            val norm = normalizeSubject(m.subject)
            val k = m.accountId.toString() + "|" + (if (norm.isEmpty()) "#" + m.id else norm)
            groups.getOrPut(k) { ArrayList() }.add(m)
        }
        val out = ArrayList<ListRow>()
        for ((k, g) in groups) {
            out.add(ListRow.Item(g.first(), false, g.size, k))
            if (g.size > 1 && expanded.contains(k)) {
                for (c in g.drop(1)) out.add(ListRow.Item(c, true, 1, k))
            }
        }
        return out
    }

    if (!vipFirst) return group(msgs)
    val important = msgs.filter { vips.contains(it.fromAddr.lowercase()) }
    if (important.isEmpty()) return group(msgs)
    val rest = msgs.filter { !vips.contains(it.fromAddr.lowercase()) }
    val out = ArrayList<ListRow>()
    out.add(ListRow.Header("Wichtige Absender"))
    out.addAll(group(important))
    out.add(ListRow.Header("Übrige"))
    out.addAll(group(rest))
    return out
}

@Composable
fun ListScreen(repo: MailRepository, nav: NavHostController) {
    val vm: MainViewModel = viewModel()
    val accounts = repo.accountsState.collectAsState().value ?: emptyList()
    val folders = repo.allFolders.collectAsState(initial = emptyList()).value
    val unreadRows = repo.unread.collectAsState(initial = emptyList()).value
    val vips = repo.vips.collectAsState(initial = emptyList()).value
    val unified = repo.prefs.unifiedInbox.flow.collectAsState().value
    val threads = repo.prefs.threads.flow.collectAsState().value
    val vipFirst = repo.prefs.vipFirst.flow.collectAsState().value
    val sel = vm.selection.collectAsState().value
    val msgs = vm.messages.collectAsState().value
    val refreshing = vm.refreshing.collectAsState().value
    val error = vm.error.collectAsState().value

    val drawer = rememberDrawerState(DrawerValue.Closed)
    var confirmExit by remember { mutableStateOf(false) }
    val activity = LocalContext.current as? android.app.Activity
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val expanded = remember { mutableStateListOf<String>() }

    val ids = accounts.map { it.id }
    LaunchedEffect(ids, unified) {
        if (ids.isNotEmpty()) vm.ensureSelection(ids, unified)
    }
    LaunchedEffect(error) {
        if (error != null) {
            snack.showSnackbar(error)
            vm.error.value = null
        }
    }

    val vipSet = vips.map { it.address }.toSet()
    val expandedSet = expanded.toSet()
    val filtered = if (query.isBlank()) msgs else msgs.filter {
        it.subject.contains(query, ignoreCase = true) ||
            it.fromName.contains(query, ignoreCase = true) ||
            it.fromAddr.contains(query, ignoreCase = true)
    }
    val rows = remember(filtered, threads, vipFirst, vipSet, expandedSet) {
        buildRows(filtered, threads, vipFirst, vipSet, expandedSet)
    }

    val currentRole = folders.firstOrNull {
        sel != null && it.accountId == sel.accountId && it.path == sel.folder
    }?.role
    val showTo = currentRole == "SENT" || currentRole == "DRAFTS"
    val title = when {
        sel == null -> "PUREMAIL"
        sel.accountId == null -> "Alle Posteingänge"
        else -> folders.firstOrNull { it.accountId == sel.accountId && it.path == sel.folder }?.name ?: "Posteingang"
    }

    fun unreadCount(accountId: Long?, folder: String): Int =
        unreadRows.filter { (accountId == null || it.accountId == accountId) && it.folder == folder }.sumOf { it.n }

    // Zurück-Taste: Menü schließen, Suche schließen, sonst vor dem Beenden nachfragen
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    BackHandler(enabled = !drawer.isOpen && searching) {
        searching = false
        query = ""
    }
    BackHandler(enabled = !drawer.isOpen && !searching) { confirmExit = true }
    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            icon = { LogoBadge(40.dp) },
            title = { Text("PUREMAIL verlassen?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmExit = false
                    activity?.finish()
                }) { Text("Verlassen") }
            },
            dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Bleiben") } }
        )
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BrandHeader(
                        when (accounts.size) {
                            1 -> accounts.first().email
                            else -> accounts.size.toString() + " Konten"
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    if (unified) {
                        NavigationDrawerItem(
                            label = { Text("Alle Posteingänge") },
                            selected = sel != null && sel.accountId == null,
                            badge = {
                                val n = unreadCount(null, "INBOX")
                                if (n > 0) Text(n.toString())
                            },
                            onClick = {
                                vm.select(Sel(null, "INBOX"))
                                scope.launch { drawer.close() }
                            }
                        )
                    }
                    for (a in accounts) {
                        Row(
                            Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(a.color)))
                            Spacer(Modifier.width(8.dp))
                            Text(a.email, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val own = folders.filter { it.accountId == a.id }
                        if (own.isEmpty()) {
                            NavigationDrawerItem(
                                label = { Text("Posteingang") },
                                selected = sel != null && sel.accountId == a.id && sel.folder == "INBOX",
                                onClick = {
                                    vm.select(Sel(a.id, "INBOX"))
                                    scope.launch { drawer.close() }
                                }
                            )
                        }
                        for (f in own) {
                            NavigationDrawerItem(
                                label = { Text(f.name) },
                                selected = sel != null && sel.accountId == a.id && sel.folder == f.path,
                                badge = {
                                    val n = unreadCount(a.id, f.path)
                                    if (n > 0) Text(n.toString())
                                },
                                onClick = {
                                    vm.select(Sel(a.id, f.path))
                                    scope.launch { drawer.close() }
                                }
                            )
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    NavigationDrawerItem(
                        label = { Text("Konto hinzufügen") },
                        selected = false,
                        onClick = {
                            scope.launch { drawer.close() }
                            nav.navigate("add")
                        }
                    )
                    NavigationDrawerItem(
                        label = { Text("Einstellungen") },
                        selected = false,
                        onClick = {
                            scope.launch { drawer.close() }
                            nav.navigate("settings")
                        }
                    )
                }
            }
        }
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        if (searching) {
                            TextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                placeholder = { Text("Suchen") },
                                keyboardOptions = KeyboardOptions.Default,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawer.open() } }) {
                            Icon(Icons.Filled.Menu, contentDescription = "Menü")
                        }
                    },
                    actions = {
                        if (searching) {
                            IconButton(onClick = {
                                searching = false
                                query = ""
                            }) { Icon(Icons.Filled.Close, contentDescription = "Suche schließen") }
                        } else {
                            IconButton(onClick = { searching = true }) {
                                Icon(Icons.Filled.Search, contentDescription = "Suchen")
                            }
                            IconButton(onClick = { vm.refresh() }) {
                                Icon(Icons.Filled.Refresh, contentDescription = "Aktualisieren")
                            }
                        }
                    }
                )
            },
            floatingActionButton = {
                FloatingActionButton(onClick = {
                    val acc = sel?.accountId ?: -1L
                    nav.navigate("compose?mode=new&acc=$acc")
                }) { Icon(Icons.Filled.Edit, contentDescription = "Neue Nachricht") }
            },
            snackbarHost = { SnackbarHost(snack) }
        ) { padding ->
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = { vm.refresh() },
                modifier = Modifier.padding(padding).fillMaxSize()
            ) {
                LazyColumn(Modifier.fillMaxSize()) {
                    if (rows.isEmpty()) {
                        item {
                            EmptyState(
                                if (refreshing) "Wird geladen …"
                                else if (query.isNotBlank()) "Keine Treffer"
                                else "Keine Nachrichten"
                            )
                        }
                    }
                    items(
                        rows,
                        key = { r ->
                            when (r) {
                                is ListRow.Header -> "h" + r.text
                                is ListRow.Item -> "m" + r.m.id
                            }
                        }
                    ) { r ->
                        when (r) {
                            is ListRow.Header -> Text(
                                r.text,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                            is ListRow.Item -> MessageRow(
                                item = r,
                                account = accounts.firstOrNull { it.id == r.m.accountId },
                                showAccount = sel != null && sel.accountId == null,
                                showTo = showTo,
                                onOpen = {
                                    if (r.count > 1 && !r.indent) {
                                        if (expanded.contains(r.key)) expanded.remove(r.key) else expanded.add(r.key)
                                    } else {
                                        nav.navigate("message/" + r.m.id)
                                    }
                                },
                                onOpenNewest = { nav.navigate("message/" + r.m.id) },
                                onToggleSeen = { repo.setSeen(r.m, !r.m.seen) },
                                onToggleFlag = { repo.toggleFlag(r.m) },
                                onDelete = { repo.delete(r.m) }
                            )
                        }
                    }
                    if (rows.isNotEmpty() && !searching) {
                        item {
                            TextButton(
                                onClick = { vm.loadMore() },
                                modifier = Modifier.fillMaxWidth().padding(8.dp)
                            ) { Text("Ältere Nachrichten laden") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageRow(
    item: ListRow.Item,
    account: Account?,
    showAccount: Boolean,
    showTo: Boolean,
    onOpen: () -> Unit,
    onOpenNewest: () -> Unit,
    onToggleSeen: () -> Unit,
    onToggleFlag: () -> Unit,
    onDelete: () -> Unit
) {
    val m = item.m
    var menu by remember { mutableStateOf(false) }
    val sender = if (showTo) {
        m.toText.ifBlank { "(kein Empfänger)" }
    } else {
        m.fromName.ifBlank { m.fromAddr.ifBlank { "(unbekannt)" } }
    }
    val weight = if (m.seen) FontWeight.Normal else FontWeight.Bold

    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
                .padding(start = if (item.indent) 40.dp else 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (showTo) {
                val first = m.toText.split(',').firstOrNull()?.trim() ?: ""
                SenderAvatar("", first, if (item.indent) 32.dp else 40.dp)
            } else {
                SenderAvatar(m.fromName, m.fromAddr, if (item.indent) 32.dp else 40.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        sender,
                        fontWeight = weight,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (!m.seen) {
                        Box(
                            Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                    Text(
                        formatDate(m.date),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (m.seen) FontWeight.Normal else FontWeight.Bold,
                        color = if (m.seen) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        m.subject.ifBlank { "(kein Betreff)" },
                        fontWeight = weight,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (m.flagged) {
                        Icon(Icons.Filled.Star, contentDescription = "Markiert", modifier = Modifier.size(16.dp), tint = Color(0xFFFFB300))
                    }
                    if (m.hasAttachments) {
                        Icon(Icons.Filled.AttachFile, contentDescription = "Anhang", modifier = Modifier.size(16.dp))
                    }
                    if (item.count > 1 && !item.indent) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            item.count.toString(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (showAccount && account != null) {
                    Text(
                        account.email,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(account.color),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (item.count > 1 && !item.indent) {
                DropdownMenuItem(text = { Text("Neueste öffnen") }, onClick = {
                    menu = false
                    onOpenNewest()
                })
            }
            DropdownMenuItem(
                text = { Text(if (m.seen) "Als ungelesen markieren" else "Als gelesen markieren") },
                onClick = {
                    menu = false
                    onToggleSeen()
                }
            )
            DropdownMenuItem(
                text = { Text(if (m.flagged) "Markierung entfernen" else "Mit Stern markieren") },
                onClick = {
                    menu = false
                    onToggleFlag()
                }
            )
            DropdownMenuItem(text = { Text("Löschen") }, onClick = {
                menu = false
                onDelete()
            })
        }
    }
}
