package io.github.jpluker.watcherlauncher

import androidx.activity.ComponentActivity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.verticalScroll

/** The ordinary TV app and the optional system Home use exactly the same content. */
open class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { WatcherApp() }
    }
}

/** Opt-in Home candidate; Android TV firmware must allow selection of third-party Home apps. */
class HomeActivity : MainActivity()

private enum class Tab(val title: String) {
    Home("Home"), Movies("Movies"), Shows("Shows"), LiveTV("Live TV"),
    YouTube("YouTube"), Apps("Apps"), Settings("Settings")
}

private object WatcherColors {
    val canvas = Color(0xFF0B0D16)
    val surface = Color(0xFF181D2B)
    val selected = Color(0xFF252E43)
    val highlight = Color(0xFFA6BAFF)
    val text = Color(0xFFF1F3F8)
    val muted = Color(0xFFB5BED0)
}

@Composable
private fun WatcherApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember(context) { SecureConfigStore(context) }
    var config by remember { mutableStateOf(try { store.load() } catch (_: Exception) { null }) }
    var tab by remember { mutableStateOf(Tab.Home) }
    var availableUpdate by remember { mutableStateOf<UpdateRelease?>(null) }

    LaunchedEffect(Unit) {
        try {
            availableUpdate = checkUpdatesOnStartup(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Background checks never block startup. Manual checks show errors in Settings.
        }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = WatcherColors.canvas,
            surface = WatcherColors.surface,
            primary = WatcherColors.highlight,
            onBackground = WatcherColors.text,
            onSurface = WatcherColors.text
        )
    ) {
        BackHandler(enabled = tab != Tab.Home) { tab = Tab.Home }
        Column(
            modifier = Modifier.fillMaxSize()
                .background(WatcherColors.canvas)
                .padding(start = 46.dp, end = 46.dp, top = 30.dp, bottom = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "WatcherLauncher",
                    fontSize = 25.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WatcherColors.text
                )
                Spacer(Modifier.weight(1f))
                availableUpdate?.let { release ->
                    Text(
                        "Update ${release.version} available",
                        color = WatcherColors.highlight,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(end = 24.dp)
                    )
                }
                Text(
                    if (config != null) "Plex configured" else "Plex not connected",
                    fontSize = 15.sp,
                    color = WatcherColors.muted
                )
            }
            Spacer(Modifier.height(26.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Tab.entries.forEach { item ->
                    NavTab(item.title, tab == item) { tab = item }
                }
            }
            Spacer(Modifier.height(30.dp))
            when (tab) {
                Tab.Home -> HomeScreen(config != null, onPlex = { tab = Tab.Movies }, onApps = { tab = Tab.Apps }, onSettings = { tab = Tab.Settings })
                Tab.Movies, Tab.Shows -> PlexCatalogScreen(config, store, if (tab == Tab.Movies) "movie" else "show")
                Tab.LiveTV -> ComingSoon("Live TV", "M3U and XMLTV sources are planned.")
                Tab.YouTube -> ComingSoon("YouTube", "Native integration is under feasibility review.")
                Tab.Apps -> InstalledAppsScreen()
                Tab.Settings -> SettingsScreen(
                    store, config, availableUpdate,
                    onUpdateAvailable = { availableUpdate = it },
                    onConfigChanged = { updated -> config = updated }
                )
            }
        }
    }
}

@Composable
private fun NavTab(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .onFocusChanged { focused = it.isFocused }
            .background(
                if (focused || selected) WatcherColors.selected else WatcherColors.surface,
                RoundedCornerShape(50)
            )
            .then(if (focused) Modifier.border(BorderStroke(2.dp, WatcherColors.highlight), RoundedCornerShape(50)) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (selected || focused) WatcherColors.text else WatcherColors.muted,
            fontSize = 17.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
private fun HomeScreen(connected: Boolean, onPlex: () -> Unit, onApps: () -> Unit, onSettings: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text("Home", fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
        Text(
            if (connected) "Browse your Plex libraries" else "Connect Plex to begin browsing.",
            fontSize = 20.sp,
            color = WatcherColors.muted
        )
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            FocusTile(if (connected) "Movies" else "Connect Plex", "Plex", Modifier.width(280.dp)) {
                if (connected) onPlex() else onSettings()
            }
            FocusTile("Installed apps", "Android TV", Modifier.width(280.dp), onClick = onApps)
        }
    }
}

@Composable
private fun FocusTile(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .heightIn(min = 114.dp)
            .onFocusChanged { focused = it.isFocused }
            .background(if (focused) WatcherColors.selected else WatcherColors.surface, shape)
            .then(if (focused) Modifier.border(BorderStroke(3.dp, WatcherColors.highlight), shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            title,
            fontSize = 21.sp,
            fontWeight = FontWeight.SemiBold,
            color = WatcherColors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (subtitle.isNotBlank()) {
            Spacer(Modifier.height(7.dp))
            Text(
                subtitle,
                fontSize = 15.sp,
                color = WatcherColors.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ComingSoon(title: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
        Text(detail, fontSize = 19.sp, color = WatcherColors.muted)
    }
}

private data class TvInstalledApp(val title: String, val packageName: String, val activityName: String)

@Composable
private fun InstalledAppsScreen() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val apps = remember(context) {
        val manager = context.packageManager
        listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        ).flatMap { manager.queryIntentActivities(it, 0) }
            .filter { it.activityInfo.packageName != context.packageName }
            .map {
                TvInstalledApp(
                    it.loadLabel(manager).toString(),
                    it.activityInfo.packageName,
                    it.activityInfo.name
                )
            }
            .distinctBy { it.packageName }
            .sortedBy { it.title.lowercase() }
    }
    Column {
        Text("Apps", fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(20.dp))
        if (apps.isEmpty()) {
            Text("No launchable apps found.", color = WatcherColors.muted)
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(220.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            items(apps, key = { it.packageName }) { app ->
                FocusTile(app.title, "Open app", Modifier.fillMaxWidth()) {
                    try {
                        context.startActivity(
                            Intent(Intent.ACTION_MAIN)
                                .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                                .setClassName(app.packageName, app.activityName)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (_: Exception) {
                        try {
                            context.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
                                context.startActivity(it)
                            }
                        } catch (_: Exception) {
                            android.widget.Toast.makeText(context, "Unable to launch app.", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    store: SecureConfigStore,
    current: PlexConfig?,
    latestUpdate: UpdateRelease?,
    onUpdateAvailable: (UpdateRelease?) -> Unit,
    onConfigChanged: (PlexConfig?) -> Unit
) {
    var url by remember(current) { mutableStateOf(current?.serverUrl ?: "") }
    var token by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var connecting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current

    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Text("Settings", fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
        Text("Plex server", fontSize = 23.sp, fontWeight = FontWeight.Medium)
        Text(
            "Technical preview: enter a server URL and Plex authentication token. Device sign-in is planned.",
            fontSize = 16.sp,
            color = WatcherColors.muted
        )
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Server address") },
            placeholder = { Text("http://192.168.1.10:32400") },
            modifier = Modifier.widthIn(min = 440.dp, max = 700.dp),
            singleLine = true
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text("Plex token") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.widthIn(min = 440.dp, max = 700.dp),
            singleLine = true
        )
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Button(enabled = !connecting && token.isNotBlank() && url.isNotBlank(), onClick = {
                connecting = true
                status = "Checking connection…"
                scope.launch {
                    try {
                        val candidate = PlexConfig(PlexAddress.normalize(url), token.trim())
                        PlexClient(candidate, store.clientId()).sections()
                        store.save(candidate)
                        onConfigChanged(candidate)
                        token = ""
                        status = "Connected. Plex server saved."
                    } catch (failure: Exception) {
                        status = failure.message ?: "Connection failed."
                    } finally {
                        connecting = false
                    }
                }
            }) { Text("Test and save") }
            if (current != null) {
                Button(onClick = {
                    store.clear()
                    PlexArtworkCache.clear()
                    onConfigChanged(null)
                    token = ""
                    status = "Plex disconnected."
                }) { Text("Disconnect") }
            }
        }
        if (status.isNotBlank()) Text(status, fontSize = 16.sp, color = WatcherColors.muted)
        Text(
            "For local HTTP, use a private LAN IP. HTTPS is required for remote servers. Credentials are encrypted on this device.",
            fontSize = 15.sp, color = WatcherColors.muted
        )
        Spacer(Modifier.height(8.dp))
        Text("Android TV", fontSize = 23.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Button(onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS))
                } catch (_: Exception) {
                    android.widget.Toast.makeText(context, "System settings unavailable.", android.widget.Toast.LENGTH_SHORT).show()
                }
            }) { Text("System settings") }
            Button(onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
                } catch (_: Exception) {
                    android.widget.Toast.makeText(context, "Home app selection is unavailable on this TV.", android.widget.Toast.LENGTH_LONG).show()
                }
            }) { Text("Choose Home app") }
        }
        UpdateSettingsSection(latestUpdate, onUpdateAvailable)
        Text("Version ${BuildConfig.VERSION_NAME} · Technical preview", fontSize = 14.sp, color = WatcherColors.muted)
    }
}
