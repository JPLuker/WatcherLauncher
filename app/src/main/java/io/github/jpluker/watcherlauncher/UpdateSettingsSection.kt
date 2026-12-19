package io.github.jpluker.watcherlauncher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

/**
 * Updates are a Settings feature: checking/downloading never installs without an explicit
 * click and Android's native package installer confirmation.
 */
@Composable
internal fun UpdateSettingsSection(
    latestFromBackground: UpdateRelease?,
    onUpdateAvailable: (UpdateRelease?) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val preferences = remember(context) { UpdatePreferences(context) }
    val client = remember(context) { GitHubUpdateClient(context) }
    val scope = rememberCoroutineScope()

    var autoCheck by remember { mutableStateOf(preferences.automatic) }
    var beta by remember { mutableStateOf(preferences.beta) }
    var tokenDraft by remember { mutableStateOf("") }
    var tokenSaved by remember { mutableStateOf(preferences.hasToken()) }
    var currentRelease by remember { mutableStateOf(latestFromBackground) }
    var readyFile by remember { mutableStateOf<File?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(-1) }

    LaunchedEffect(latestFromBackground) {
        if (latestFromBackground != null) currentRelease = latestFromBackground
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Updates", fontSize = 24.sp, fontWeight = FontWeight.Medium)
        Text(
            "Installed version ${BuildConfig.VERSION_NAME}. Updates are distributed through signed GitHub Releases.",
            fontSize = 16.sp
        )
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(
                checked = autoCheck,
                onCheckedChange = {
                    autoCheck = it
                    preferences.automatic = it
                }
            )
            Text("Check automatically (at most once per day)", fontSize = 17.sp)
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(
                checked = beta,
                onCheckedChange = {
                    beta = it
                    preferences.beta = it
                    currentRelease = null
                    readyFile = null
                    onUpdateAvailable(null)
                }
            )
            Text("Include beta and release candidates", fontSize = 17.sp)
        }

        Text("Private repository access", fontSize = 19.sp, fontWeight = FontWeight.Medium)
        Text(
            "If this repository is private, save a fine-grained GitHub token limited to WatcherLauncher with Contents: Read-only. Public releases work without a token.",
            fontSize = 15.sp
        )
        OutlinedTextField(
            value = tokenDraft,
            onValueChange = { tokenDraft = it },
            label = { Text(if (tokenSaved) "Replace saved access token" else "GitHub read-only token") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            singleLine = true,
            modifier = Modifier.widthIn(min = 380.dp, max = 640.dp)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                enabled = tokenDraft.isNotBlank() && !busy,
                onClick = {
                    try {
                        preferences.saveToken(tokenDraft)
                        tokenDraft = ""
                        tokenSaved = true
                        currentRelease = null
                        message = "GitHub token saved on this device."
                    } catch (_: Exception) {
                        message = "Unable to save GitHub access token."
                    }
                }
            ) { Text("Save token") }
            if (tokenSaved) Button(onClick = {
                preferences.clearToken()
                tokenSaved = false
                tokenDraft = ""
                currentRelease = null
                onUpdateAvailable(null)
                message = "GitHub access token removed."
            }) { Text("Remove token") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(enabled = !busy, onClick = {
                busy = true
                message = "Checking GitHub Releases…"
                scope.launch {
                    try {
                        val release = client.checkLatest(preferences.token(), preferences.beta)
                        preferences.markCheck()
                        currentRelease = release
                        readyFile = null
                        onUpdateAvailable(release)
                        message = if (release == null) "No newer eligible release found." else "Update available: ${release.version}"
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        message = error.message ?: "Could not check for updates."
                    } finally { busy = false }
                }
            }) { Text("Check now") }
            currentRelease?.let { release ->
                Button(enabled = !busy, onClick = {
                    val cached = readyFile
                    if (cached != null && cached.exists()) {
                        try {
                            if (Build.VERSION.SDK_INT >= 26 &&
                                !context.packageManager.canRequestPackageInstalls()
                            ) {
                                ApkUpdateInstaller.requestInstallPermission(context)
                                message = "Allow installations from WatcherLauncher, return here, then select Install again."
                            } else {
                                ApkUpdateInstaller.install(context, cached)
                                message = "Confirm the update in Android's installer."
                            }
                        } catch (error: Exception) {
                            message = error.message ?: "Unable to open Android installer."
                        }
                    } else {
                        busy = true
                        progress = 0
                        message = "Downloading and verifying ${release.version}…"
                        scope.launch {
                            try {
                                val downloaded = client.downloadVerified(
                                    release, preferences.token()
                                ) { percent -> progress = percent }
                                readyFile = downloaded
                                message = "Verified ${release.version}. Select Install to continue."
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                message = error.message ?: "Update download failed."
                                readyFile = null
                            } finally {
                                busy = false
                                progress = -1
                            }
                        }
                    }
                }) { Text(if (readyFile != null) "Install" else "Download update") }
            }
        }

        currentRelease?.let { release ->
            Text("Available: ${release.version}", fontWeight = FontWeight.Medium, fontSize = 18.sp)
            Button(onClick = {
                val url = "https://github.com/JPLuker/WatcherLauncher-Alpha/releases/tag/${release.tag}"
                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                catch (_: Exception) { message = "Unable to open release notes." }
            }) { Text("Release notes") }
        }

        if (progress >= 0) {
            Text("Downloading: $progress%", fontSize = 16.sp)
        }
        if (message.isNotBlank()) {
            Text(message, fontSize = 16.sp, color = Color(0xFFC7D3E9))
        }

        Text(
            "Android TV normally asks you to confirm each install. APK updates must be signed with the original signing key.",
            fontSize = 15.sp,
            color = Color(0xFFB5BED0)
        )
    }
}

/** Called by the app shell only if the user opted into automatic update checks. */
internal suspend fun checkUpdatesOnStartup(
    context: Context
): UpdateRelease? {
    val preferences = UpdatePreferences(context)
    if (!preferences.shouldCheck()) return null
    preferences.markCheck() // Throttle failures as well; no repeated network requests on restart.
    return GitHubUpdateClient(context).checkLatest(preferences.token(), preferences.beta)
}
