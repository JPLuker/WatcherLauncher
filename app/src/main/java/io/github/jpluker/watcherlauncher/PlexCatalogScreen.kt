package io.github.jpluker.watcherlauncher

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

private val panelColor = Color(0xFF181D2B)
private val focusColor = Color(0xFFA6BAFF)
private val secondaryColor = Color(0xFFB5BED0)

private data class CatalogLevel(val title: String, val path: String)

/** TV-native Plex browsing without requiring the official Plex app. */
@Composable
internal fun PlexCatalogScreen(
    config: PlexConfig?,
    store: SecureConfigStore,
    category: String
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var locations by remember(config, category) { mutableStateOf(emptyList<CatalogLevel>()) }
    var selected by remember(config, category) { mutableStateOf<PlexMedia?>(null) }
    var libraries by remember(config, category) { mutableStateOf(emptyList<PlexSection>()) }
    var results by remember(config, category) { mutableStateOf(emptyList<PlexMedia>()) }
    var loading by remember(config, category) { mutableStateOf(false) }
    var error by remember(config, category) { mutableStateOf<String?>(null) }
    var refresh by remember(config, category) { mutableIntStateOf(0) }

    BackHandler(enabled = selected != null) { selected = null }
    BackHandler(enabled = selected == null && locations.isNotEmpty()) {
        locations = locations.dropLast(1)
    }

    LaunchedEffect(config, category, locations, refresh) {
        if (config == null) return@LaunchedEffect
        loading = true
        error = null
        try {
            val client = PlexClient(config, store.clientId())
            if (locations.isEmpty()) {
                libraries = client.sections().filter { it.type == category }
            } else {
                results = client.media(locations.last().path)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = when (failure) {
                is java.net.SocketTimeoutException -> "Plex timed out. Check the server or network."
                else -> "Couldn't browse Plex. Check the server or connection."
            }
        } finally {
            loading = false
        }
    }

    if (config == null) {
        Text("Connect a Plex server in Settings.", color = secondaryColor, fontSize = 19.sp)
        return
    }

    selected?.let { item ->
        PlexMediaDetails(
            config = config,
            clientId = store.clientId(),
            original = item,
            onBack = { selected = null },
            onChildren = { title, key ->
                locations = locations + CatalogLevel(title, "/library/metadata/" + key + "/children")
                selected = null
            },
            onPlay = { media, resumeMs ->
                val key = media.partKey
                if (key != null && PlexPaths.safePart(key)) {
                    context.startActivity(
                        Intent(context, PlayerActivity::class.java)
                            .putExtra(PlayerActivity.EXTRA_PART_KEY, key)
                            .putExtra(PlayerActivity.EXTRA_RATING_KEY, media.ratingKey)
                            .putExtra(PlayerActivity.EXTRA_DURATION_MS, media.durationMs)
                            .putExtra(PlayerActivity.EXTRA_RESUME_MS, resumeMs)
                    )
                }
            }
        )
        return
    }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                locations.lastOrNull()?.title ?: if (category == "movie") "Movies" else "Shows",
                fontSize = 34.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            if (locations.isNotEmpty()) {
                Spacer(Modifier.width(20.dp))
                Button(onClick = { locations = locations.dropLast(1) }) { Text("Back") }
            }
        }
        Spacer(Modifier.height(24.dp))

        if (loading) Text("Loading…", fontSize = 18.sp, color = secondaryColor)
        error?.let { message ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(message, color = Color(0xFFFF9999), fontSize = 17.sp)
                Spacer(Modifier.width(20.dp))
                Button(onClick = { refresh++ }) { Text("Retry") }
            }
        }

        if (!loading && error == null) {
            if (locations.isEmpty()) {
                if (libraries.isEmpty()) {
                    Text("No matching Plex libraries.", color = secondaryColor, fontSize = 18.sp)
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(230.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    items(libraries, key = { it.id }) { section ->
                        LibraryTile(section.title, onClick = {
                            locations = locations + CatalogLevel(
                                section.title,
                                "/library/sections/" + section.id + "/all"
                            )
                        })
                    }
                }
            } else {
                if (results.isEmpty()) {
                    Text("No items found.", color = secondaryColor, fontSize = 18.sp)
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(184.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    items(results, key = { it.ratingKey }) { item ->
                        PosterTile(
                            config = config,
                            clientId = store.clientId(),
                            item = item,
                            onClick = { selected = item }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryTile(title: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier.fillMaxWidth()
            .height(130.dp)
            .onFocusChanged { focused = it.isFocused }
            .background(if (focused) Color(0xFF27344B) else panelColor, shape)
            .then(if (focused) Modifier.border(BorderStroke(3.dp, focusColor), shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(20.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(title, fontSize = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
    }
}

@Composable
private fun PosterTile(
    config: PlexConfig,
    clientId: String,
    item: PlexMedia,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(15.dp)
    Column(
        modifier = Modifier.fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .background(if (focused) Color(0xFF29364B) else panelColor, shape)
            .then(if (focused) Modifier.border(BorderStroke(3.dp, focusColor), shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(6.dp)
    ) {
        PlexArtwork(
            config = config,
            clientId = clientId,
            path = item.thumb,
            modifier = Modifier.fillMaxWidth().height(245.dp)
        )
        Spacer(Modifier.height(10.dp))
        Text(
            item.title,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
        Spacer(Modifier.height(4.dp))
        val note = listOfNotNull(
            item.year.takeIf { it.isNotBlank() },
            "Watched".takeIf { item.watched }
        ).joinToString(" · ")
        if (note.isNotBlank()) {
            Text(
                note,
                fontSize = 14.sp,
                color = secondaryColor,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun PlexMediaDetails(
    config: PlexConfig,
    clientId: String,
    original: PlexMedia,
    onBack: () -> Unit,
    onChildren: (String, String) -> Unit,
    onPlay: (PlexMedia, Long) -> Unit
) {
    var item by remember(original.ratingKey) { mutableStateOf(original) }
    var loading by remember(original.ratingKey) { mutableStateOf(true) }
    var error by remember(original.ratingKey) { mutableStateOf(false) }

    LaunchedEffect(config, original.ratingKey) {
        loading = true
        error = false
        try {
            val details = PlexClient(config, clientId).detail(original.ratingKey)
            if (details != null) item = details
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = true
        } finally { loading = false }
    }

    Column(
        modifier = Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp)
    ) {
        Button(onClick = onBack) { Text("Back") }
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            PlexArtwork(
                config = config, clientId = clientId,
                path = item.thumb,
                modifier = Modifier.width(250.dp).height(372.dp),
                contentScale = ContentScale.Crop
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(item.title, fontSize = 37.sp, fontWeight = FontWeight.SemiBold, maxLines = 3)
                val facts = listOf(item.year, item.contentRating).filter { it.isNotBlank() }
                if (facts.isNotEmpty()) {
                    Text(facts.joinToString(" · "), fontSize = 17.sp, color = secondaryColor)
                }
                if (item.tagline.isNotBlank()) {
                    Text(item.tagline, fontSize = 19.sp, color = secondaryColor)
                }
                if (item.summary.isNotBlank()) {
                    Text(
                        item.summary,
                        fontSize = 18.sp,
                        lineHeight = 27.sp,
                        maxLines = 7,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (loading) Text("Loading details…", color = secondaryColor)
                if (error) Text("Details unavailable. Showing cached listing.", color = secondaryColor)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    when (item.type) {
                        "show" -> Button(onClick = {
                            onChildren(item.title, item.ratingKey)
                        }) { Text("Browse seasons") }
                        "season" -> Button(onClick = {
                            onChildren(item.title, item.ratingKey)
                        }) { Text("Browse episodes") }
                        else -> {
                            val part = item.partKey
                            if (part != null && PlexPaths.safePart(part)) {
                                val resumeMs = PlexPlayback.resumePosition(item.viewOffsetMs, item.durationMs)
                                if (resumeMs > 0L) {
                                    Button(onClick = { onPlay(item, resumeMs) }) {
                                        Text("Resume (Direct Play)")
                                    }
                                }
                                Button(onClick = { onPlay(item, 0L) }) {
                                    Text(if (resumeMs > 0L) "Start over" else "Play (Direct Play)")
                                }
                            } else if (!loading) {
                                Text("Direct Play unavailable for this item.", color = secondaryColor)
                            }
                        }
                    }
                }
                if (item.viewOffsetMs > 0 && item.durationMs > 0) {
                    val percent = ((item.viewOffsetMs.toFloat() / item.durationMs) * 100)
                        .toInt().coerceIn(0, 100)
                    Text("Previously stopped at " + percent + "%", fontSize = 15.sp, color = secondaryColor)
                }
            }
        }
    }
}
