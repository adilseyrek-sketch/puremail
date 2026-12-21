package app.puremail.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.puremail.PureMailApp
import app.puremail.data.MessageEntity
import app.puremail.friendly
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** accountId == null bedeutet: gemeinsamer Posteingang aller Konten. */
data class Sel(val accountId: Long?, val folder: String)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    val repo = (app as PureMailApp).repo

    val selection = MutableStateFlow<Sel?>(null)

    // Suche: hier statt in der Liste, damit sie beim Zurückkommen aus einer geöffneten Mail erhalten bleibt
    val searchingState = mutableStateOf(false)
    val queryState = mutableStateOf("")
    val serverHits = mutableStateListOf<Long>()
    val serverStateState = mutableStateOf(0) // 0 bereit, 1 sucht, 2 fertig
    val serverErrorState = mutableStateOf<String?>(null)
    val localHitsState = mutableStateOf<Set<Long>>(emptySet())
    var hitsKey: String? = null
    var focusSearch by mutableStateOf(false)

    /** Suchbegriff in die Liste der letzten 5 Suchen aufnehmen. */
    fun rememberSearch(term: String) {
        val t = term.trim()
        if (t.isEmpty()) return
        val old = recentSearches()
        val list = (listOf(t) + old.filter { !it.equals(t, ignoreCase = true) }).take(5)
        repo.prefs.recentSearches.set(list.joinToString("\n"))
    }

    fun forgetSearch(term: String) {
        repo.prefs.recentSearches.set(recentSearches().filter { it != term }.joinToString("\n"))
    }

    fun recentSearches(): List<String> =
        repo.prefs.recentSearches.flow.value.split('\n').filter { it.isNotBlank() }
    val refreshing = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    private val windows = HashMap<String, Int>()
    private val foldersDone = HashSet<Long>()
    private var lastUnified: Boolean? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val messages: StateFlow<List<MessageEntity>> = selection.flatMapLatest { s ->
        if (s == null) {
            flowOf(emptyList<MessageEntity>())
        } else if (s.accountId == null) {
            repo.db.messages().allInboxes()
        } else {
            repo.db.messages().forFolder(s.accountId, s.folder)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            selection.filterNotNull().collectLatest { doRefresh() }
        }
    }

    fun select(s: Sel) {
        selection.value = s
    }

    fun ensureSelection(ids: List<Long>, unified: Boolean) {
        val previous = lastUnified
        lastUnified = unified
        val default = if (unified) Sel(null, "INBOX") else Sel(ids.first(), "INBOX")
        val cur = selection.value
        if (cur == null || (previous != null && previous != unified)) {
            selection.value = default
            return
        }
        val valid = if (cur.accountId == null) unified else ids.contains(cur.accountId)
        if (!valid) selection.value = default
    }

    private fun key(accountId: Long, path: String) = "$accountId|$path"

    fun refresh() {
        viewModelScope.launch { doRefresh() }
    }

    fun loadMore() {
        viewModelScope.launch {
            val s = selection.value ?: return@launch
            val accs = repo.db.accounts().allNow()
            val targets = if (s.accountId == null) accs.map { it.id } else listOf(s.accountId)
            for (id in targets) {
                val k = key(id, if (s.accountId == null) "INBOX" else s.folder)
                windows[k] = (windows[k] ?: 100) + 100
            }
            doRefresh()
        }
    }

    private suspend fun doRefresh() {
        val s = selection.value ?: return
        refreshing.value = true
        error.value = null
        try {
            val accs = repo.db.accounts().allNow()
            val targets = if (s.accountId == null) {
                accs.map { Pair(it.id, "INBOX") }
            } else {
                accs.filter { it.id == s.accountId }.map { Pair(it.id, s.folder) }
            }
            val errors = ArrayList<String>()
            for (t in targets) {
                val label = accs.firstOrNull { it.id == t.first }?.email ?: ""
                try {
                    if (foldersDone.add(t.first)) {
                        try {
                            repo.refreshFolders(t.first)
                        } catch (e: CancellationException) {
                            foldersDone.remove(t.first)
                            throw e
                        } catch (e: Exception) {
                            foldersDone.remove(t.first)
                        }
                    }
                    repo.syncFolder(t.first, t.second, windows[key(t.first, t.second)] ?: 100)
                    repo.prefetchBodies(t.first, t.second)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errors.add(label + ": " + friendly(e))
                }
            }
            if (errors.isNotEmpty()) error.value = errors.joinToString("\n")
        } finally {
            refreshing.value = false
        }
    }
}
