@file:OptIn(ExperimentalMaterial3Api::class)

package app.puremail.ui

import app.puremail.R
import app.puremail.T
import app.puremail.folderLabel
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
import androidx.compose.material.icons.filled.Language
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
    var langDialog by remember { mutableStateOf(false) }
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
                title = { Text(T.s(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = { nav.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = T.s(R.string.back))
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionTitle(T.s(R.string.appearance))
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = themeMode == "system", onClick = { p.themeMode.set("system") }, label = { Text(T.s(R.string.theme_system)) })
                FilterChip(selected = themeMode == "light", onClick = { p.themeMode.set("light") }, label = { Text(T.s(R.string.theme_light)) })
                FilterChip(selected = themeMode == "dark", onClick = { p.themeMode.set("dark") }, label = { Text(T.s(R.string.theme_dark)) })
            }
            Column(
                Modifier.fillMaxWidth().clickable {
                    if (Build.VERSION.SDK_INT >= 33) {
                        langDialog = true
                    } else {
                        try { ctx.startActivity(Intent(Settings.ACTION_LOCALE_SETTINGS)) } catch (e: Exception) { }
                    }
                }.padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.Language,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        T.s(R.string.app_language),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(start = 10.dp)
                    )
                }
                Text(
                    currentAppLanguageLabel() + " · " + T.s(R.string.app_language_sub),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SwitchRow(
                T.s(R.string.dark_mail),
                T.s(R.string.dark_mail_sub),
                darkMail
            ) { p.darkMail.set(it) }

            Text(
                T.s(R.string.side_menu),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)
            )
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = drawerLayout == "accounts", onClick = { p.drawerLayout.set("accounts") }, label = { Text(T.s(R.string.by_account)) })
                FilterChip(selected = drawerLayout == "grouped", onClick = { p.drawerLayout.set("grouped") }, label = { Text(T.s(R.string.by_folder_type)) })
            }
            Text(
                if (drawerLayout == "accounts") T.s(R.string.by_account_sub)
                else T.s(R.string.by_folder_type_sub),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )

            SectionTitle(T.s(R.string.folder_inbox))
            SwitchRow(
                T.s(R.string.unified),
                T.s(R.string.unified_sub),
                unified
            ) { p.unifiedInbox.set(it) }
            SwitchRow(
                T.s(R.string.threads),
                T.s(R.string.threads_sub),
                threads
            ) { p.threads.set(it) }
            SwitchRow(
                T.s(R.string.vip_first),
                T.s(R.string.vip_first_sub),
                vipFirst
            ) { p.vipFirst.set(it) }
            if (vips.isNotEmpty()) {
                for (v in vips) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(v.address, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { scope.launch { repo.toggleVip(v.address) } }) { Text(T.s(R.string.remove)) }
                    }
                }
            }

            SectionTitle(T.s(R.string.content))
            SwitchRow(
                T.s(R.string.load_remote),
                T.s(R.string.load_remote_sub),
                images
            ) { p.loadImages.set(it) }

            SectionTitle(T.s(R.string.translation))
            SwitchRow(
                T.s(R.string.auto_translate),
                T.s(R.string.auto_translate_sub),
                autoTr
            ) { p.autoTranslate.set(it) }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                LanguageDropdown(T.s(R.string.translate_into), target) { p.translateTarget.set(it) }
            }
            val excludedList = exclude.split(',').filter { it.isNotBlank() }
            Column(
                Modifier.fillMaxWidth().clickable { excludeDialog = true }.padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text(T.s(R.string.no_auto_translate_from), style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (excludedList.isEmpty()) T.s(R.string.no_lang_excluded)
                    else excludedList.map { langName(it) }.sorted().joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    T.s(R.string.manual_translate_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            SectionTitle(T.s(R.string.fetch))
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    OutlinedButton(onClick = { syncMenu = true }) {
                        Text(if (minutes <= 0) T.s(R.string.bg_fetch_off) else T.s(R.string.bg_fetch_every, minutes))
                    }
                    DropdownMenu(expanded = syncMenu, onDismissRequest = { syncMenu = false }) {
                        for (opt in listOf(0, 15, 30, 60, 120)) {
                            DropdownMenuItem(
                                text = { Text(if (opt == 0) T.s(R.string.off) else T.s(R.string.every_n_minutes, opt)) },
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
            SwitchRow(T.s(R.string.notify_new), null, notif) { p.notifications.set(it) }

            SectionTitle(T.s(R.string.signature))
            val sigMode = p.signatureMode.flow.collectAsState().value
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = sigMode == "none", onClick = { p.signatureMode.set("none") }, label = { Text(T.s(R.string.sig_none)) })
                FilterChip(selected = sigMode == "master", onClick = { p.signatureMode.set("master") }, label = { Text(T.s(R.string.sig_one)) })
                FilterChip(selected = sigMode == "account", onClick = { p.signatureMode.set("account") }, label = { Text(T.s(R.string.sig_each)) })
            }
            if (sigMode == "master") {
                SignatureField(T.s(R.string.sig_all_accounts), p.masterSignature)
            } else if (sigMode == "account") {
                for (a in accounts) SignatureField(a.email, p.accountSignature(a.id))
            }
            if (sigMode != "none") {
                Text(
                    T.s(R.string.sig_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            SectionTitle(T.s(R.string.accounts))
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
                        Icon(Icons.Filled.Edit, contentDescription = T.s(R.string.edit_sender_name))
                    }
                    IconButton(onClick = { removing = a }) {
                        Icon(Icons.Filled.Delete, contentDescription = T.s(R.string.remove_account))
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { renaming = a; nameDraft = a.displayName }
                        .padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
                ) {
                    Text(T.s(R.string.sender_name_label), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        a.displayName.ifBlank { T.s(R.string.no_sender_name) },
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
                        Text(T.s(R.string.push_switch), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            if (a.push) T.s(R.string.push_on_sub) else T.s(R.string.push_off_sub),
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
                Text(T.s(R.string.add_account))
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            // Absturzbericht (nur sichtbar, wenn einer vorliegt)
            val crashCtx = LocalContext.current
            var crashText by remember { mutableStateOf(app.puremail.CrashLog.report(crashCtx)) }
            val report = crashText
            if (report != null) {
                Text(
                    T.s(R.string.crash_report_found),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
                Row(Modifier.padding(horizontal = 8.dp)) {
                    TextButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "PUREMAIL crash report")
                            putExtra(Intent.EXTRA_TEXT, report)
                        }
                        crashCtx.startActivity(Intent.createChooser(send, T.s(R.string.crash_report_share)))
                    }) { Text(T.s(R.string.crash_report_share)) }
                    TextButton(onClick = {
                        app.puremail.CrashLog.clear(crashCtx)
                        crashText = null
                    }) { Text(T.s(R.string.crash_report_delete)) }
                }
            }
            Text(
                "PUREMAIL 0.16.0",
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
            title = { Text(T.s(R.string.sender_name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(rn.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    androidx.compose.material3.OutlinedTextField(
                        value = nameDraft,
                        onValueChange = { nameDraft = it },
                        singleLine = true,
                        placeholder = { Text(T.s(R.string.first_last_name)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        T.s(R.string.recipients_see, if (nameDraft.isBlank()) rn.email else nameDraft.trim() + " <" + rn.email + ">"),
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
                }) { Text(T.s(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(T.s(R.string.cancel)) } }
        )
    }

    if (autostartDialog) {
        AlertDialog(
            onDismissRequest = { autostartDialog = false },
            title = { Text(T.s(R.string.autostart_title)) },
            text = {
                Text(
                    T.s(R.string.autostart_text)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    autostartDialog = false
                    p.autostartHinted.set(true)
                    openAutostartSettings(ctx)
                }) { Text(T.s(R.string.to_settings)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    autostartDialog = false
                    p.autostartHinted.set(true)
                }) { Text(T.s(R.string.later)) }
            }
        )
    }

    if (langDialog && Build.VERSION.SDK_INT >= 33) {
        AppLanguageDialog(onDismiss = { langDialog = false })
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
            title = { Text(T.s(R.string.remove_account_title)) },
            text = { Text(T.s(R.string.remove_account_text, rm.email)) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.launch { repo.removeAccount(rm.id) }
                }) { Text(T.s(R.string.remove)) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(T.s(R.string.cancel)) } }
        )
    }
}

@Composable
private fun ExcludeLanguagesDialog(selected: Set<String>, onDone: (Set<String>) -> Unit, onCancel: () -> Unit) {
    val langs = remember { TranslationService.supportedLanguages().sortedBy { langName(it) } }
    var chosen by remember { mutableStateOf(selected) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(T.s(R.string.exclude_dialog_title)) },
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
        confirmButton = { TextButton(onClick = { onDone(chosen) }) { Text(T.s(R.string.apply)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(T.s(R.string.cancel)) } }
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
        Text(T.s(R.string.push_requirements), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
        StatusLine(T.s(R.string.notifications_allowed), notifOk) {
            ctx.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        StatusLine(T.s(R.string.battery_opt_off), batteryOk) {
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
                    T.s(R.string.autostart_unknown),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { openAutostartSettings(ctx) }) { Text(T.s(R.string.open)) }
            }
        }
        Text(
            T.s(R.string.push_persistent_hint),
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
            contentDescription = if (ok) T.s(R.string.fulfilled) else T.s(R.string.missing),
            tint = if (ok) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(18.dp)
        )
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.weight(1f).padding(start = 8.dp)
        )
        if (!ok) TextButton(onClick = fix) { Text(T.s(R.string.allow)) }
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
        placeholder = { Text(T.s(R.string.sig_placeholder)) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
    )
}

/** Die sechs Sprachen der App, jeweils in ihrer eigenen Schreibweise; "" = wie System. */
private val APP_LANGUAGES = listOf(
    "en" to "English",
    "de" to "Deutsch",
    "tr" to "Türkçe",
    "es" to "Español",
    "fr" to "Français",
    "ru" to "Русский"
)

private fun selectedAppLanguage(): String {
    if (Build.VERSION.SDK_INT < 33) return ""
    val lm = T.app.getSystemService(android.app.LocaleManager::class.java)
    return lm.applicationLocales.get(0)?.language ?: ""
}

private fun currentAppLanguageLabel(): String {
    val sel = selectedAppLanguage()
    return APP_LANGUAGES.firstOrNull { it.first == sel }?.second ?: T.s(R.string.theme_system)
}

/** Eigene Sprachauswahl (Android 13+): nur die sechs Sprachen, ohne Ländervarianten. */
@Composable
private fun AppLanguageDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val current = remember { selectedAppLanguage() }
    fun choose(tag: String) {
        onDismiss()
        if (Build.VERSION.SDK_INT >= 33) {
            val lm = ctx.getSystemService(android.app.LocaleManager::class.java)
            lm.applicationLocales = if (tag.isEmpty()) android.os.LocaleList.getEmptyLocaleList() else android.os.LocaleList.forLanguageTags(tag)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Language, contentDescription = null) },
        title = { Text(T.s(R.string.app_language)) },
        text = {
            Column {
                val options = listOf("" to T.s(R.string.theme_system)) + APP_LANGUAGES
                for ((tag, label) in options) {
                    Row(
                        Modifier.fillMaxWidth().clickable { choose(tag) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.RadioButton(selected = current == tag, onClick = { choose(tag) })
                        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(T.s(R.string.cancel)) } }
    )
}
