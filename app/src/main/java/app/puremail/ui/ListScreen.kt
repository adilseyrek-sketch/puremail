@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package app.puremail.ui

import app.puremail.R
import app.puremail.T
import app.puremail.folderLabel
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.MoveToInbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.Drafts
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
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
    out.add(ListRow.Header(T.s(R.string.important_senders)))
    out.addAll(group(important))
    out.add(ListRow.Header(T.s(R.string.others)))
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
    val drawerLayout = repo.prefs.drawerLayout.flow.collectAsState().value
    val sel = vm.selection.collectAsState().value
    val msgs = vm.messages.collectAsState().value
    val refreshing = vm.refreshing.collectAsState().value
    val error = vm.error.collectAsState().value

    val drawer = rememberDrawerState(DrawerValue.Closed)
    var confirmExit by remember { mutableStateOf(false) }
    val drawerOpen = remember { mutableStateListOf<String>() }
    // Mehrfachauswahl: IDs der markierten Nachrichten
    val picked = remember { mutableStateListOf<Long>() }
    val selecting = picked.isNotEmpty()
    var confirmBulkDelete by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val activity = LocalContext.current as? android.app.Activity
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var searching by vm.searchingState
    var query by vm.queryState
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

    LaunchedEffect(sel) { picked.clear() }
    // Benachrichtigung angetippt: passenden Posteingang zeigen
    val openInbox = app.puremail.OpenInbox.request.collectAsState().value
    LaunchedEffect(openInbox) {
        val r = openInbox ?: return@LaunchedEffect
        app.puremail.OpenInbox.request.value = null
        searching = false
        query = ""
        vm.select(Sel(r.first, "INBOX"))
    }
    // Cursor ins Suchfeld nur beim Antippen der Lupe, nicht beim Zurückkommen aus einer Mail
    LaunchedEffect(vm.focusSearch) {
        if (vm.focusSearch) {
            vm.focusSearch = false
            searchFocus.requestFocus()
            keyboard?.show()
        }
    }

    // Suche auf dem Server: Treffer-IDs; zurückgesetzt bei neuer Eingabe oder anderem Ordner
    val serverHits = vm.serverHits
    var serverState by vm.serverStateState
    var serverError by vm.serverErrorState
    LaunchedEffect(query, sel) {
        val key = query + "|" + sel
        if (vm.hitsKey == key) return@LaunchedEffect
        vm.hitsKey = key
        serverHits.clear()
        serverState = 0
        serverError = null
    }
    // Suche auf dem Gerät auch im Mailtext und bei den Empfängern (kurz verzögert beim Tippen)
    var localHits by vm.localHitsState
    val recentVersion = repo.prefs.recentSearches.flow.collectAsState().value.length
    LaunchedEffect(query, sel) {
        val s = sel
        if (query.isBlank() || s == null) {
            localHits = emptySet()
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(250)
        localHits = try {
            repo.searchLocal(s.accountId, s.folder, query).toSet()
        } catch (e: Exception) {
            emptySet()
        }
    }

    val vipSet = vips.map { it.address }.toSet()
    val expandedSet = expanded.toSet()
    val hitSet = serverHits.toSet()
    val filtered = if (query.isBlank()) msgs else msgs.filter {
        hitSet.contains(it.id) || localHits.contains(it.id) ||
        it.toText.contains(query, ignoreCase = true) ||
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
        sel.accountId == null -> T.s(R.string.all_inboxes)
        else -> folders.firstOrNull { it.accountId == sel.accountId && it.path == sel.folder }?.let { folderLabel(it.role, it.name) } ?: T.s(R.string.folder_inbox)
    }
    // Bei mehreren Konten steht unter dem Ordnernamen, zu welchem Konto er gehört
    val titleAccount = if (accounts.size > 1 && sel != null && sel.accountId != null) {
        accounts.firstOrNull { it.id == sel.accountId }?.email
    } else null

    fun unreadCount(accountId: Long?, folder: String): Int =
        unreadRows.filter { (accountId == null || it.accountId == accountId) && it.folder == folder }.sumOf { it.n }

    // Zurück-Taste: Menü schließen, Suche schließen, sonst vor dem Beenden nachfragen
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    BackHandler(enabled = !drawer.isOpen && searching) {
        searching = false
        query = ""
    }
    BackHandler(enabled = !drawer.isOpen && !searching) { confirmExit = true }
    BackHandler(enabled = selecting) { picked.clear() }
    if (confirmBulkDelete) {
        val toDelete = vm.messages.value.filter { picked.contains(it.id) }
        AlertDialog(
            onDismissRequest = { confirmBulkDelete = false },
            title = { Text(T.p(R.plurals.delete_n, toDelete.size)) },
            text = { Text(T.s(R.string.delete_hint)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmBulkDelete = false
                    repo.deleteMany(toDelete)
                    picked.clear()
                }) { Text(T.s(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmBulkDelete = false }) { Text(T.s(R.string.cancel)) } }
        )
    }
    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            icon = { LogoBadge(40.dp) },
            title = { Text(T.s(R.string.exit_title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmExit = false
                    activity?.finish()
                }) { Text(T.s(R.string.exit)) }
            },
            dismissButton = { TextButton(onClick = { confirmExit = false }) { Text(T.s(R.string.stay)) } }
        )
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                // Ordner scrollen; „Konto hinzufügen“ und „Einstellungen“ stehen fest darunter
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    BrandHeader(
                        when (accounts.size) {
                            1 -> accounts.first().email
                            else -> T.p(R.plurals.n_accounts, accounts.size)
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    val pick: (Long?, String) -> Unit = { acc, path ->
                        vm.select(Sel(acc, path))
                        scope.launch { drawer.close() }
                    }
                    val multi = accounts.size > 1

                    if (drawerLayout == "accounts") {
                    // Darstellung „Nach Konten“ (wie Version 0.5): je Konto alle Ordner untereinander
                    if (unified && multi) {
                        NavigationDrawerItem(
                            label = { Text(T.s(R.string.all_inboxes)) },
                            selected = sel != null && sel.accountId == null,
                            badge = {
                                val n = unreadCount(null, "INBOX")
                                if (n > 0) Text(n.toString())
                            },
                            onClick = { pick(null, "INBOX") },
                            modifier = Modifier.padding(horizontal = 12.dp)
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
                                label = { Text(T.s(R.string.folder_inbox)) },
                                selected = sel != null && sel.accountId == a.id && sel.folder == "INBOX",
                                onClick = { pick(a.id, "INBOX") },
                                modifier = Modifier.padding(horizontal = 12.dp)
                            )
                        }
                        for (f in own) {
                            NavigationDrawerItem(
                                label = { Text(folderLabel(f.role, f.name)) },
                                selected = sel != null && sel.accountId == a.id && sel.folder == f.path,
                                badge = {
                                    val n = unreadCount(a.id, f.path)
                                    if (n > 0) Text(n.toString())
                                },
                                onClick = { pick(a.id, f.path) },
                                modifier = Modifier.padding(horizontal = 12.dp)
                            )
                        }
                    }
                    } else {
                    // Darstellung „Nach Ordnertyp“ (wie Version 0.6)
                    // 1) Posteingänge aller Konten ganz oben
                    DrawerSection(T.s(R.string.inboxes))
                    if (unified && multi) {
                        DrawerFolder(
                            title = T.s(R.string.all_inboxes),
                            subtitle = null,
                            color = null,
                            selected = sel != null && sel.accountId == null,
                            unread = unreadCount(null, "INBOX"),
                            onClick = { pick(null, "INBOX") }
                        )
                    }
                    for (a in accounts) {
                        DrawerFolder(
                            title = T.s(R.string.folder_inbox),
                            subtitle = if (multi) a.email else null,
                            color = if (multi) Color(a.color) else null,
                            selected = sel != null && sel.accountId == a.id && sel.folder == "INBOX",
                            unread = unreadCount(a.id, "INBOX"),
                            onClick = { pick(a.id, "INBOX") }
                        )
                    }

                    // 2) Gleichartige Ordner aller Konten gebündelt: Gesendet, Entwürfe, Spam, Papierkorb, Archiv
                    val roleTitles = listOf(
                        "SENT" to T.s(R.string.folder_sent),
                        "DRAFTS" to T.s(R.string.folder_drafts),
                        "SPAM" to T.s(R.string.folder_spam),
                        "TRASH" to T.s(R.string.folder_trash),
                        "ARCHIVE" to T.s(R.string.folder_archive)
                    )
                    for ((role, title) in roleTitles) {
                        val list = accounts.flatMap { a ->
                            folders.filter { it.accountId == a.id && it.role == role }.map { a to it }
                        }
                        if (list.isEmpty()) continue
                        val key = "role:$role"
                        val open = drawerOpen.contains(key) || list.any { (a, f) -> sel != null && sel.accountId == a.id && sel.folder == f.path }
                        DrawerSection(title, expandable = true, expanded = open, count = list.size) {
                            if (drawerOpen.contains(key)) drawerOpen.remove(key) else drawerOpen.add(key)
                        }
                        if (open) {
                            for ((a, f) in list) {
                                val sameRole = list.count { it.first.id == a.id } > 1
                                DrawerFolder(
                                    title = if (sameRole) f.path else title,
                                    subtitle = if (multi) a.email else null,
                                    color = if (multi) Color(a.color) else null,
                                    selected = sel != null && sel.accountId == a.id && sel.folder == f.path,
                                    unread = unreadCount(a.id, f.path),
                                    onClick = { pick(a.id, f.path) }
                                )
                            }
                        }
                    }

                    // 3) Alle übrigen Ordner je Konto, standardmäßig zugeklappt
                    for (a in accounts) {
                        val others = folders.filter { it.accountId == a.id && it.role == "OTHER" }
                        if (others.isEmpty()) continue
                        val key = "acc:" + a.id
                        val open = drawerOpen.contains(key) || others.any { sel != null && sel.accountId == a.id && sel.folder == it.path }
                        DrawerSection(
                            if (multi) T.s(R.string.more_folders_of, a.email) else T.s(R.string.more_folders),
                            expandable = true,
                            expanded = open,
                            count = others.size
                        ) {
                            if (drawerOpen.contains(key)) drawerOpen.remove(key) else drawerOpen.add(key)
                        }
                        if (open) {
                            for (f in others) {
                                DrawerFolder(
                                    title = f.path.removePrefix("[Gmail]/").removePrefix("[Google Mail]/"),
                                    subtitle = null,
                                    color = null,
                                    selected = sel != null && sel.accountId == a.id && sel.folder == f.path,
                                    unread = unreadCount(a.id, f.path),
                                    onClick = { pick(a.id, f.path) }
                                )
                            }
                        }
                    }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(
                    Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                        .padding(vertical = 8.dp)
                ) {
                    NavigationDrawerItem(
                        icon = { Icon(Icons.Filled.PersonAdd, contentDescription = null) },
                        label = { Text(T.s(R.string.add_account)) },
                        selected = false,
                        onClick = {
                            scope.launch { drawer.close() }
                            nav.navigate("add")
                        },
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    NavigationDrawerItem(
                        icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                        label = { Text(T.s(R.string.settings)) },
                        selected = false,
                        onClick = {
                            scope.launch { drawer.close() }
                            nav.navigate("settings")
                        },
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                }
            }
        }
    ) {
        Scaffold(
            topBar = {
                val visibleItems = rows.filterIsInstance<ListRow.Item>().map { it.m }
                val pickedMsgs = visibleItems.filter { picked.contains(it.id) }
                if (selecting) {
                    TopAppBar(
                        title = { Text(T.s(R.string.selected_count, picked.size), maxLines = 1) },
                        navigationIcon = {
                            IconButton(onClick = { picked.clear() }) {
                                Icon(Icons.Filled.Close, contentDescription = T.s(R.string.close))
                            }
                        },
                        actions = {
                            val allPicked = visibleItems.isNotEmpty() && visibleItems.all { picked.contains(it.id) }
                            IconButton(onClick = {
                                if (allPicked) {
                                    picked.clear()
                                } else {
                                    for (m in visibleItems) if (!picked.contains(m.id)) picked.add(m.id)
                                }
                            }) {
                                Icon(
                                    if (allPicked) Icons.Filled.Deselect else Icons.Filled.SelectAll,
                                    contentDescription = T.s(if (allPicked) R.string.deselect_all else R.string.select_all)
                                )
                            }
                            val anyUnread = pickedMsgs.any { !it.seen }
                            IconButton(onClick = {
                                repo.setSeenMany(pickedMsgs, anyUnread)
                                picked.clear()
                            }) {
                                Icon(
                                    if (anyUnread) Icons.Filled.Drafts else Icons.Filled.MarkEmailUnread,
                                    contentDescription = T.s(if (anyUnread) R.string.mark_read else R.string.mark_unread)
                                )
                            }
                            val anyUnflagged = pickedMsgs.any { !it.flagged }
                            IconButton(onClick = {
                                repo.setFlaggedMany(pickedMsgs, anyUnflagged)
                                picked.clear()
                            }) {
                                Icon(
                                    if (anyUnflagged) Icons.Filled.Star else Icons.Filled.StarBorder,
                                    contentDescription = T.s(if (anyUnflagged) R.string.star else R.string.unstar)
                                )
                            }
                            if (currentRole == "SPAM") {
                                IconButton(onClick = {
                                    repo.moveToInbox(pickedMsgs)
                                    picked.clear()
                                }) {
                                    Icon(Icons.Filled.MoveToInbox, contentDescription = T.s(R.string.not_spam))
                                }
                            }
                            IconButton(onClick = { confirmBulkDelete = true }) {
                                Icon(Icons.Filled.Delete, contentDescription = T.s(R.string.delete))
                            }
                        }
                    )
                } else
                TopAppBar(
                    title = {
                        if (searching) {
                            TextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                placeholder = { Text(T.s(R.string.search)) },
                                keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = {
                                    vm.rememberSearch(query)
                                    keyboard?.hide()
                                }),
                                modifier = Modifier.fillMaxWidth().focusRequester(searchFocus)
                            )
                        } else {
                            Column {
                                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (titleAccount != null) {
                                    Text(
                                        titleAccount,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { if (drawer.isClosed && !drawer.isAnimationRunning) scope.launch { drawer.open() } }) {
                            Icon(Icons.Filled.Menu, contentDescription = T.s(R.string.menu))
                        }
                    },
                    actions = {
                        if (searching) {
                            IconButton(onClick = {
                                searching = false
                                query = ""
                            }) { Icon(Icons.Filled.Close, contentDescription = T.s(R.string.close_search)) }
                        } else {
                            IconButton(onClick = {
                                searching = true
                                vm.focusSearch = true
                            }) {
                                Icon(Icons.Filled.Search, contentDescription = T.s(R.string.search))
                            }
                            IconButton(onClick = { vm.refresh() }) {
                                Icon(Icons.Filled.Refresh, contentDescription = T.s(R.string.refresh))
                            }
                        }
                    }
                )
            },
            floatingActionButton = {
                if (!selecting) FloatingActionButton(onClick = {
                    val acc = sel?.accountId ?: -1L
                    nav.navigate("compose?mode=new&acc=$acc")
                }) { Icon(Icons.Filled.Edit, contentDescription = T.s(R.string.new_message)) }
            },
            snackbarHost = { SnackbarHost(snack) }
        ) { padding ->
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = { vm.refresh() },
                modifier = Modifier.padding(padding).fillMaxSize()
            ) {
                LazyColumn(Modifier.fillMaxSize()) {
                    // Letzte Suchbegriffe, solange das Suchfeld leer ist
                    if (searching && query.isBlank()) {
                        val recents = vm.recentSearches()
                        if (recentVersion >= 0 && recents.isNotEmpty()) {
                            item {
                                Text(
                                    T.s(R.string.recent_searches),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp)
                                )
                            }
                            items(recents, key = { "recent_" + it }) { term ->
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable { query = term }
                                        .padding(start = 16.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Filled.History, contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(16.dp))
                                    Text(term, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    IconButton(onClick = { vm.forgetSearch(term) }) {
                                        Icon(Icons.Filled.Close, contentDescription = T.s(R.string.remove_search), modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            item { HorizontalDivider(Modifier.padding(top = 4.dp)) }
                        }
                    }
                    if (rows.isEmpty()) {
                        item {
                            EmptyState(
                                if (refreshing) T.s(R.string.loading)
                                else if (query.isNotBlank()) T.s(R.string.no_results_device)
                                else T.s(R.string.no_messages)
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
                                selecting = selecting,
                                isPicked = picked.contains(r.m.id),
                                onTogglePick = {
                                    if (picked.contains(r.m.id)) picked.remove(r.m.id) else picked.add(r.m.id)
                                },
                                onOpen = {
                                    if (r.count > 1 && !r.indent) {
                                        if (expanded.contains(r.key)) expanded.remove(r.key) else expanded.add(r.key)
                                    } else {
                                        if (searching && query.isNotBlank()) vm.rememberSearch(query)
                                        if (currentRole == "DRAFTS") {
                                            nav.navigate("compose?mode=draft&msgId=" + r.m.id)
                                        } else {
                                            nav.navigate("message/" + r.m.id)
                                        }
                                    }
                                },
                                onOpenNewest = { nav.navigate("message/" + r.m.id) },
                                onToggleSeen = { repo.setSeen(r.m, !r.m.seen) },
                                onToggleFlag = { repo.toggleFlag(r.m) },
                                onDelete = { repo.delete(r.m) }
                            )
                        }
                    }
                    if (searching && query.isNotBlank()) {
                        item {
                            Column(
                                Modifier.fillMaxWidth().padding(8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (serverState == 1) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(10.dp))
                                        Text(T.s(R.string.searching_server))
                                    }
                                } else {
                                    if (serverState == 2 && serverHits.isEmpty()) {
                                        Text(
                                            T.s(R.string.no_server_results),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(8.dp)
                                        )
                                    }
                                    val err = serverError
                                    if (err != null) {
                                        Text(err, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp))
                                    }
                                    TextButton(onClick = {
                                        val s = sel ?: return@TextButton
                                        val q = query.trim()
                                        vm.rememberSearch(q)
                                        serverState = 1
                                        serverError = null
                                        scope.launch {
                                            try {
                                                val ids = repo.searchServer(s.accountId, s.folder, q)
                                                if (query.trim() == q) {
                                                    serverHits.clear()
                                                    serverHits.addAll(ids)
                                                    serverState = 2
                                                }
                                            } catch (e: kotlinx.coroutines.CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                if (query.trim() == q) {
                                                    serverError = T.s(R.string.server_search_failed, app.puremail.friendly(e))
                                                    serverState = 0
                                                }
                                            }
                                        }
                                    }) {
                                        Icon(Icons.Filled.CloudQueue, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(T.s(R.string.search_server))
                                    }
                                }
                            }
                        }
                    }
                    if (rows.isNotEmpty() && !searching) {
                        item {
                            TextButton(
                                onClick = { vm.loadMore() },
                                modifier = Modifier.fillMaxWidth().padding(8.dp)
                            ) { Text(T.s(R.string.load_older)) }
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
    selecting: Boolean,
    isPicked: Boolean,
    onTogglePick: () -> Unit,
    onOpen: () -> Unit,
    onOpenNewest: () -> Unit,
    onToggleSeen: () -> Unit,
    onToggleFlag: () -> Unit,
    onDelete: () -> Unit
) {
    val m = item.m
    var menu by remember { mutableStateOf(false) }
    val sender = if (showTo) {
        m.toText.ifBlank { T.s(R.string.no_recipient) }
    } else {
        m.fromName.ifBlank { m.fromAddr.ifBlank { T.s(R.string.unknown) } }
    }
    // Ungelesen: kräftig und volle Farbe; gelesen: dünn und etwas blasser
    val weight = if (m.seen) FontWeight.Light else FontWeight.ExtraBold
    val textColor = if (m.seen) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface

    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (isPicked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f) else Color.Transparent)
                // Langes Antippen startet die Mehrfachauswahl; im Auswahlmodus markiert ein Tipp
                .combinedClickable(
                    onClick = if (selecting) onTogglePick else onOpen,
                    onLongClick = onTogglePick
                )
                .padding(start = if (item.indent) 40.dp else 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top
        ) {
            val avatarSize = if (item.indent) 32.dp else 40.dp
            if (selecting) {
                // Auswahlkreis statt Absender-Kreis
                Box(
                    Modifier.size(avatarSize).clip(CircleShape)
                        .background(if (isPicked) MaterialTheme.colorScheme.primary else Color.Transparent)
                        .border(2.dp, if (isPicked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (isPicked) Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
                }
            } else if (showTo) {
                val first = m.toText.split(',').firstOrNull()?.trim() ?: ""
                SenderAvatar("", first, avatarSize)
            } else {
                SenderAvatar(m.fromName, m.fromAddr, avatarSize)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        sender,
                        fontWeight = weight,
                        color = textColor,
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
                        m.subject.ifBlank { T.s(R.string.no_subject) },
                        fontWeight = weight,
                        color = textColor,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (m.flagged) {
                        Icon(Icons.Filled.Star, contentDescription = T.s(R.string.flagged), modifier = Modifier.size(16.dp), tint = Color(0xFFFFB300))
                    }
                    if (m.hasAttachments) {
                        Icon(Icons.Filled.AttachFile, contentDescription = T.s(R.string.attachment), modifier = Modifier.size(16.dp))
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
                DropdownMenuItem(text = { Text(T.s(R.string.open_newest)) }, onClick = {
                    menu = false
                    onOpenNewest()
                })
            }
            DropdownMenuItem(
                text = { Text(if (m.seen) T.s(R.string.mark_unread) else T.s(R.string.mark_read)) },
                onClick = {
                    menu = false
                    onToggleSeen()
                }
            )
            DropdownMenuItem(
                text = { Text(if (m.flagged) T.s(R.string.unstar) else T.s(R.string.star)) },
                onClick = {
                    menu = false
                    onToggleFlag()
                }
            )
            DropdownMenuItem(text = { Text(T.s(R.string.delete)) }, onClick = {
                menu = false
                onDelete()
            })
        }
    }
}

@Composable
private fun DrawerSection(
    title: String,
    expandable: Boolean = false,
    expanded: Boolean = false,
    count: Int = 0,
    onToggle: () -> Unit = {}
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (expandable) Modifier.clickable { onToggle() } else Modifier)
            .padding(start = 28.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (expandable) {
            if (count > 0) {
                Text(
                    count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
            Icon(
                if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (expanded) T.s(R.string.collapse) else T.s(R.string.expand),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DrawerFolder(
    title: String,
    subtitle: String?,
    color: Color?,
    selected: Boolean,
    unread: Int,
    onClick: () -> Unit
) {
    NavigationDrawerItem(
        label = {
            Column {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        icon = if (color != null) {
            { Box(Modifier.size(10.dp).clip(CircleShape).background(color)) }
        } else null,
        badge = { if (unread > 0) Text(unread.toString()) },
        selected = selected,
        onClick = onClick,
        modifier = Modifier.padding(horizontal = 12.dp)
    )
}
