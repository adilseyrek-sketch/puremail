package app.puremail

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.net.MailTo
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.puremail.data.MailRepository
import kotlinx.coroutines.launch
import app.puremail.mail.MicrosoftOAuth
import app.puremail.ui.AddAccountScreen
import app.puremail.ui.ComposeScreen
import app.puremail.ui.ListScreen
import app.puremail.ui.MessageScreen
import app.puremail.ui.PureMailTheme
import app.puremail.ui.isAppDark
import app.puremail.ui.SettingsScreen

class MainActivity : ComponentActivity() {

    private var mailto by mutableStateOf<String?>(null)
    private var openRequest by mutableStateOf<OpenRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        val repo = (application as PureMailApp).repo
        // Push-Verbindungen (falls eingeschaltet) sicherstellen; der Dienst beendet sich ohne Push-Konten selbst
        repo.scope.launch {
            if (repo.db.accounts().allNow().any { it.push }) PushService.update(this@MainActivity)
        }
        setContent {
            val dark = isAppDark(repo)
            // Statusleisten-Symbole passend zum gewählten Design (nicht nur zur Systemvorgabe)
            DisposableEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            PureMailTheme(dark) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    AppRoot(repo, mailto, { mailto = null }, openRequest, { openRequest = null })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Notifier.ACTION_OPEN) {
            openRequest = OpenRequest(
                intent.getLongExtra(Notifier.EXTRA_MSG, -1L),
                intent.getLongExtra(Notifier.EXTRA_ACCOUNT, -1L),
                System.nanoTime()
            )
            return
        }
        val data: Uri? = intent?.data
        if (data != null && data.scheme == "puremail" && data.host == "auth") {
            MicrosoftOAuth.result.value = data
            return
        }
        if (data != null && data.scheme == "mailto") {
            mailto = try {
                MailTo.parse(data).to ?: ""
            } catch (e: Exception) {
                data.schemeSpecificPart.substringBefore('?')
            }
        }
    }
}

/** Aus einer Benachrichtigung: bestimmte Mail (msgId > 0) oder Posteingang (accountId, -1 = gemeinsam) öffnen. */
data class OpenRequest(val msgId: Long, val accountId: Long, val stamp: Long)

/** Vom Hauptfenster an die Liste: diesen Posteingang anzeigen (null = gemeinsamer Posteingang). */
object OpenInbox {
    val request = kotlinx.coroutines.flow.MutableStateFlow<Pair<Long?, Long>?>(null)
}

@Composable
private fun AppRoot(
    repo: MailRepository,
    mailto: String?,
    onMailtoHandled: () -> Unit,
    openRequest: OpenRequest?,
    onOpenHandled: () -> Unit
) {
    val accounts = repo.accountsState.collectAsState().value
    if (accounts == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    val ctx = LocalContext.current
    val nav = rememberNavController()
    val start = if (accounts.isEmpty()) "add" else "list"

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(accounts.isEmpty()) {
        if (accounts.isNotEmpty() && Build.VERSION.SDK_INT >= 33 && !repo.prefs.notifAsked.flow.value) {
            repo.prefs.notifAsked.set(true)
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Ansichten wechseln sofort, ohne Überblendung
    NavHost(
        navController = nav,
        startDestination = start,
        enterTransition = { androidx.compose.animation.EnterTransition.None },
        exitTransition = { androidx.compose.animation.ExitTransition.None },
        popEnterTransition = { androidx.compose.animation.EnterTransition.None },
        popExitTransition = { androidx.compose.animation.ExitTransition.None }
    ) {
        composable("list") { ListScreen(repo, nav) }
        composable(
            "message/{id}",
            arguments = listOf(navArgument("id") { type = NavType.LongType })
        ) { e ->
            MessageScreen(repo, nav, e.arguments?.getLong("id") ?: -1L)
        }
        composable(
            "compose?mode={mode}&msgId={msgId}&to={to}&acc={acc}",
            arguments = listOf(
                navArgument("mode") { type = NavType.StringType; defaultValue = "new" },
                navArgument("msgId") { type = NavType.LongType; defaultValue = -1L },
                navArgument("to") { type = NavType.StringType; defaultValue = "" },
                navArgument("acc") { type = NavType.LongType; defaultValue = -1L }
            )
        ) { e ->
            ComposeScreen(
                repo,
                nav,
                e.arguments?.getString("mode") ?: "new",
                e.arguments?.getLong("msgId") ?: -1L,
                e.arguments?.getString("to") ?: "",
                e.arguments?.getLong("acc") ?: -1L
            )
        }
        composable("add") {
            AddAccountScreen(
                repo = repo,
                canGoBack = nav.previousBackStackEntry != null,
                onBack = { nav.popBackStack() },
                onDone = {
                    if (!nav.popBackStack("list", false)) {
                        nav.navigate("list") { popUpTo("add") { inclusive = true } }
                    }
                }
            )
        }
        composable("settings") { SettingsScreen(repo, nav) }
    }

    // Alle Konten entfernt: zurück zur Einrichtung
    LaunchedEffect(accounts.isEmpty()) {
        if (accounts.isEmpty() && nav.currentDestination?.route != "add") {
            nav.navigate("add") {
                popUpTo(0)
                launchSingleTop = true
            }
        }
    }

    // Tipp auf eine Benachrichtigung: zur gemeldeten Mail bzw. in den Posteingang
    LaunchedEffect(openRequest, accounts.isEmpty()) {
        val r = openRequest ?: return@LaunchedEffect
        if (accounts.isEmpty()) return@LaunchedEffect
        onOpenHandled()
        if (!nav.popBackStack("list", false)) {
            nav.navigate("list") { popUpTo(0); launchSingleTop = true }
        }
        val unified = repo.prefs.unifiedInbox.flow.value
        when {
            unified -> OpenInbox.request.value = Pair(null, r.stamp)
            r.accountId > 0 -> OpenInbox.request.value = Pair(r.accountId, r.stamp)
            // mehrere Konten bei getrennten Posteingängen: aktuelle Ansicht behalten
        }
        if (r.msgId > 0) nav.navigate("message/${r.msgId}")
    }

    // mailto:-Links öffnen das Verfassen-Fenster
    LaunchedEffect(mailto, accounts.isEmpty()) {
        if (mailto != null && accounts.isNotEmpty()) {
            nav.navigate("compose?mode=new&to=" + Uri.encode(mailto))
            onMailtoHandled()
        }
    }
}
