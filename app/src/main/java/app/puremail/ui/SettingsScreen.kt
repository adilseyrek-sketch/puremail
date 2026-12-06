@file:OptIn(ExperimentalMaterial3Api::class)

package app.puremail.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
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
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import app.puremail.langName
import app.puremail.mail.TranslationService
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
    val exclude = p.translateExclude.flow.collectAsState().value
    val themeMode = p.themeMode.flow.collectAsState().value
    val darkMail = p.darkMail.flow.collectAsState().value
    val drawerLayout = p.drawerLayout.flow.collectAsState().value
    var excludeDialog by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    var autostartDialog by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        tick++ // Status nach Rückkehr aus den Systemeinstellungen neu prüfen
        onPauseOrDispose { }
    }
    // Schritt 3: nur auf Xiaomi/Redmi/POCO – Autostart erlauben
    val afterBattery = {
        tick++
        if (isXiaomi() && !p.autostartHinted.flow.value) autostartDialog = true
    }
    // Schritt 2: Akku-Optimierung für PUREMAIL ausschalten (Systemdialog)
    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { afterBattery() }
    val askBattery = {
        if (!ignoresBatteryOptimizations(ctx)) {
            try {
                batteryLauncher.launch(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))
                )
            } catch (e: Exception) {
                afterBattery()
            }
        } else {
            afterBattery()
        }
    }
    // Schritt 1: Benachrichtigungen erlauben (Android 13+)
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { askBattery() }
    val pushToggle: (Long, Boolean) -> Unit = { id, on ->
        scope.launch { repo.setPush(id, on) }
        if (on) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                askBattery()
            }
        }
    }
    val images = p.loadImages.flow.collectAsState().value
    val minutes = p.syncMinutes.flow.collectAsState().value
    val notif = p.notifications.flow.collectAsState().value
    val accounts = repo.accountsState.collectAsState().value ?: emptyList()
    val vips = repo.vips.collectAsState(initial = emptyList()).value

    var removing by remember { mutableStateOf<Account?>(null) }
    var renaming by remember { mutableStateOf<Account?>(null) }
    var nameDraft by remember { mutableStateOf("") }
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
            SectionTitle("Darstellung")
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = themeMode == "system", onClick = { p.themeMode.set("system") }, label = { Text("Wie System") })
                FilterChip(selected = themeMode == "light", onClick = { p.themeMode.set("light") }, label = { Text("Hell") })
                FilterChip(selected = themeMode == "dark", onClick = { p.themeMode.set("dark") }, label = { Text("Dunkel") })
            }
            SwitchRow(
                "Mails im dunklen Design ebenfalls dunkel",
                "Gilt für HTML-Mails, wenn PUREMAIL dunkel dargestellt wird. Bilder behalten ihre Farben.",
                darkMail
            ) { p.darkMail.set(it) }

            Text(
                "Seitenmenü",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)
            )
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = drawerLayout == "accounts", onClick = { p.drawerLayout.set("accounts") }, label = { Text("Nach Konten") })
                FilterChip(selected = drawerLayout == "grouped", onClick = { p.drawerLayout.set("grouped") }, label = { Text("Nach Ordnertyp") })
            }
            Text(
                if (drawerLayout == "accounts") "Je Konto alle Ordner untereinander."
                else "Alle Posteingänge oben, darunter Gesendet, Spam usw. gebündelt und aufklappbar.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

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
                LanguageDropdown("Übersetzen nach", target) { p.translateTarget.set(it) }
            }
            val excludedList = exclude.split(',').filter { it.isNotBlank() }
            Column(
                Modifier.fillMaxWidth().clickable { excludeDialog = true }.padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text("Nicht automatisch übersetzen aus", style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (excludedList.isEmpty()) "Keine Sprache ausgenommen"
                    else excludedList.map { langName(it) }.sorted().joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Manuelles Übersetzen über das Menü einer Nachricht bleibt immer möglich.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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

            SectionTitle("Signatur")
            val sigMode = p.signatureMode.flow.collectAsState().value
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = sigMode == "none", onClick = { p.signatureMode.set("none") }, label = { Text("Keine") })
                FilterChip(selected = sigMode == "master", onClick = { p.signatureMode.set("master") }, label = { Text("Eine für alle") })
                FilterChip(selected = sigMode == "account", onClick = { p.signatureMode.set("account") }, label = { Text("Je Konto") })
            }
            if (sigMode == "master") {
                SignatureField("Signatur für alle Konten", p.masterSignature)
            } else if (sigMode == "account") {
                for (a in accounts) SignatureField(a.email, p.accountSignature(a.id))
            }
            if (sigMode != "none") {
                Text(
                    "Wird beim Schreiben, Antworten und Weiterleiten automatisch eingefügt, über dem zitierten Text. " +
                        "Wechselst du den Absender, wechselt die Signatur mit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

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
                    IconButton(onClick = { renaming = a; nameDraft = a.displayName }) {
                        Icon(Icons.Filled.Edit, contentDescription = "Absendername ändern")
                    }
                    IconButton(onClick = { removing = a }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Konto entfernen")
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { renaming = a; nameDraft = a.displayName }
                        .padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
                ) {
                    Text("Absendername: ", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        a.displayName.ifBlank { "(keiner – nur Adresse)" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (a.displayName.isBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
                Row(
                    Modifier.fillMaxWidth().clickable { pushToggle(a.id, !a.push) }
                        .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Sofort benachrichtigen (Push)", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (a.push) "Neue Mails erscheinen sofort." else "Aus: Abruf im eingestellten Abstand.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = a.push, onCheckedChange = { pushToggle(a.id, it) })
                }
            }
            if (accounts.any { it.push }) {
                PushStatus(tick)
            }
            TextButton(onClick = { nav.navigate("add") }, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text("Konto hinzufügen")
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text(
                "PUREMAIL 0.12.1",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }
    }

    val rn = renaming
    if (rn != null) {
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Absendername") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(rn.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    androidx.compose.material3.OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        singleLine = true,
                        placeholder = { Text("Vor- und Nachname") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Empfänger sehen: " + (if (nameDraft.isBlank()) rn.email else nameDraft.trim() + " <" + rn.email + ">"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = rn.id
                    val n = nameDraft
                    renaming = null
                    scope.launch { repo.setDisplayName(id, n) }
                }) { Text("Speichern") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Abbrechen") } }
        )
    }

    if (autostartDialog) {
        AlertDialog(
            onDismissRequest = { autostartDialog = false },
            title = { Text("Autostart erlauben") },
            text = {
                Text(
                    "Xiaomi beendet Apps im Hintergrund, auch wenn die Akku-Optimierung aus ist. " +
                        "Damit Push zuverlässig läuft, schalte im nächsten Fenster „Autostart“ für PUREMAIL ein."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    autostartDialog = false
                    p.autostartHinted.set(true)
                    openAutostartSettings(ctx)
                }) { Text("Zu den Einstellungen") }
            },
            dismissButton = {
                TextButton(onClick = {
                    autostartDialog = false
                    p.autostartHinted.set(true)
                }) { Text("Später") }
            }
        )
    }

    if (excludeDialog) {
        ExcludeLanguagesDialog(
            selected = exclude.split(',').filter { it.isNotBlank() }.toSet(),
            onDone = {
                p.translateExclude.set(it.sorted().joinToString(","))
                excludeDialog = false
            },
            onCancel = { excludeDialog = false }
        )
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

@Composable
private fun ExcludeLanguagesDialog(selected: Set<String>, onDone: (Set<String>) -> Unit, onCancel: () -> Unit) {
    val langs = remember { TranslationService.supportedLanguages().sortedBy { langName(it) } }
    var chosen by remember { mutableStateOf(selected) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Nicht übersetzen aus") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(langs) { l ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            chosen = if (chosen.contains(l)) chosen - l else chosen + l
                        }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = chosen.contains(l), onCheckedChange = null)
                        Text(langName(l), Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(chosen) }) { Text("Übernehmen") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Abbrechen") } }
    )
}

fun isXiaomi(): Boolean {
    val m = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
    return m.contains("xiaomi") || m.contains("redmi") || m.contains("poco")
}

fun ignoresBatteryOptimizations(ctx: Context): Boolean =
    (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)

/** Öffnet die Autostart-Verwaltung von MIUI/HyperOS; sonst die App-Infos von PUREMAIL. */
fun openAutostartSettings(ctx: Context) {
    val candidates = listOf(
        Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        Intent().setClassName("com.miui.securitycenter", "com.miui.powercenter.PowerSettings"),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
    )
    for (i in candidates) {
        try {
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (e: Exception) {
            // nächste Möglichkeit
        }
    }
}

/** Zustand der Voraussetzungen für Push, mit Knöpfen zum Nachholen. */
@Composable
private fun PushStatus(tick: Int) {
    val ctx = LocalContext.current
    val notifOk = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    val batteryOk = remember(tick) { ignoresBatteryOptimizations(ctx) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("Voraussetzungen für Push", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
        StatusLine("Benachrichtigungen erlaubt", notifOk) {
            ctx.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        StatusLine("Akku-Optimierung aus", batteryOk) {
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) {
                ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        if (isXiaomi()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Autostart (Xiaomi): lässt sich nicht automatisch prüfen",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { openAutostartSettings(ctx) }) { Text("Öffnen") }
            }
        }
        Text(
            "Solange Push aktiv ist, zeigt Android eine stille Daueranzeige „PUREMAIL Push“. Sie lässt sich in den " +
                "Benachrichtigungseinstellungen unter „Push-Verbindung“ ausblenden.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer
        )
    }
}

@Composable
private fun StatusLine(label: String, ok: Boolean, fix: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
            contentDescription = if (ok) "erfüllt" else "fehlt",
            tint = if (ok) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(18.dp)
        )
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.weight(1f).padding(start = 8.dp)
        )
        if (!ok) TextButton(onClick = fix) { Text("Erlauben") }
    }
}

@Composable
private fun SignatureField(label: String, pref: app.puremail.data.StrPref) {
    val value = pref.flow.collectAsState().value
    androidx.compose.material3.OutlinedTextField(
        value = value,
        onValueChange = { pref.set(it) },
        label = { Text(label, maxLines = 1) },
        minLines = 3,
        placeholder = { Text("Name\nFirma\nTelefon") },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
    )
}
