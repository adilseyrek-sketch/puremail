@file:OptIn(ExperimentalMaterial3Api::class)

package app.puremail.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import app.puremail.SyncScheduler
import app.puremail.data.Account
import app.puremail.data.MailRepository
import kotlinx.coroutines.launch

@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp)
    )
}

@Composable
fun SettingsScreen(repo: MailRepository, nav: NavHostController) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = repo.prefs
    val unified = p.unifiedInbox.flow.collectAsState().value
    val threads = p.threads.flow.collectAsState().value
    val vipFirst = p.vipFirst.flow.collectAsState().value
    val autoTr = p.autoTranslate.flow.collectAsState().value
    val target = p.translateTarget.flow.collectAsState().value
    val images = p.loadImages.flow.collectAsState().value
    val minutes = p.syncMinutes.flow.collectAsState().value
    val notif = p.notifications.flow.collectAsState().value
    val accounts = repo.accountsState.collectAsState().value ?: emptyList()
    val vips = repo.vips.collectAsState(initial = emptyList()).value

    var removing by remember { mutableStateOf<Account?>(null) }
    var syncMenu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Einstellungen") },
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionTitle("Posteingang")
            SwitchRow(
                "Posteingänge gemeinsam anzeigen",
                "Aus: jedes Konto getrennt. Ein: zusätzlich eine gemeinsame Ansicht aller Posteingänge.",
                unified
            ) { p.unifiedInbox.set(it) }
            SwitchRow(
                "Nachrichten zu Unterhaltungen gruppieren",
                "Aus (Standard): jede Nachricht einzeln, chronologisch.",
                threads
            ) { p.threads.set(it) }
            SwitchRow(
                "Wichtige Absender zuerst",
                "Aus (Standard). Wichtig ist nur, was du selbst in der Nachricht über das Menü als „Wichtiger Absender“ festlegst.",
                vipFirst
            ) { p.vipFirst.set(it) }
            if (vips.isNotEmpty()) {
                for (v in vips) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(v.address, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { scope.launch { repo.toggleVip(v.address) } }) { Text("Entfernen") }
                    }
                }
            }

            SectionTitle("Inhalte")
            SwitchRow(
                "Bilder und externe Inhalte laden",
                "Aus (Standard): Fremdinhalte in HTML-Mails sind blockiert, pro Nachricht ladbar.",
                images
            ) { p.loadImages.set(it) }

            SectionTitle("Übersetzung")
            SwitchRow(
                "Fremdsprachige Nachrichten automatisch übersetzen",
                "Aus (Standard). Übersetzung erfolgt auf dem Gerät (Google ML Kit); je Sprache wird einmalig ein Modell geladen.",
                autoTr
            ) { p.autoTranslate.set(it) }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                LanguageDropdown("Zielsprache", target) { p.translateTarget.set(it) }
            }

            SectionTitle("Abruf")
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    OutlinedButton(onClick = { syncMenu = true }) {
                        Text("Hintergrundabruf: " + if (minutes <= 0) "aus" else "alle $minutes Min.")
                    }
                    DropdownMenu(expanded = syncMenu, onDismissRequest = { syncMenu = false }) {
                        for (opt in listOf(0, 15, 30, 60, 120)) {
                            DropdownMenuItem(
                                text = { Text(if (opt == 0) "Aus" else "Alle $opt Minuten") },
                                onClick = {
                                    syncMenu = false
                                    p.syncMinutes.set(opt)
                                    SyncScheduler.apply(ctx, opt)
                                }
                            )
                        }
                    }
                }
            }
            SwitchRow("Benachrichtigungen bei neuen Nachrichten", null, notif) { p.notifications.set(it) }

            SectionTitle("Konten")
            for (a in accounts) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(a.email, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            a.imapHost,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { removing = a }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Konto entfernen")
                    }
                }
            }
            TextButton(onClick = { nav.navigate("add") }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text("Konto hinzufügen")
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(
                "PUREMAIL 0.2.1",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }
    }

    val rm = removing
    if (rm != null) {
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Konto entfernen?") },
            text = { Text(rm.email + " und alle lokal gespeicherten Nachrichten dieses Kontos werden von diesem Gerät entfernt. Auf dem Server bleibt alles unverändert.") },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.launch { repo.removeAccount(rm.id) }
                }) { Text("Entfernen") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Abbrechen") } }
        )
    }
}
