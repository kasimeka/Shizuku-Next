package moe.shizuku.manager.ui.screen

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.launch
import moe.shizuku.manager.R
import moe.shizuku.manager.files.PrivilegedFiles
import moe.shizuku.manager.install.AppInstall
import moe.shizuku.manager.module.ModuleCatalog
import moe.shizuku.manager.module.ModuleCatalogException
import moe.shizuku.manager.module.ModuleRepo
import moe.shizuku.manager.ui.component.AppAlertDialog
import moe.shizuku.manager.ui.component.PillButton
import moe.shizuku.manager.ui.component.PillButtonQuiet
import moe.shizuku.manager.ui.component.ScrollToTopButton
import moe.shizuku.manager.ui.component.cardOutlineBorder
import moe.shizuku.manager.ui.component.televisionTextInput
import moe.shizuku.manager.utils.CustomTabsHelper

/** Their order options, in their order, each with the comparison it means. */
private enum class CatalogSort(val label: Int, val order: Comparator<ModuleRepo>) {
    UPDATED(R.string.catalog_sort_updated, latestFirst { it.updatedAt }),
    STARS(R.string.catalog_sort_stars, compareByDescending { it.stars }),
    NAME(R.string.catalog_sort_name, compareBy { it.name.lowercase() }),
    RELEASED(R.string.catalog_sort_released, latestFirst { it.releasedAt }),
    ADDED(R.string.catalog_sort_added, latestFirst { it.addedAt }),
}

/**
 * How recently an app must have changed, which is their own "Updated" menu: three windows and any time at all, the last
 * spelled as a day count of none.
 */
private enum class UpdatedWithin(val label: Int, val days: Int) {
    ANY(R.string.catalog_updated_any, 0),
    LAST_7(R.string.catalog_updated_last_7, 7),
    LAST_30(R.string.catalog_updated_last_30, 30),
    LAST_90(R.string.catalog_updated_last_90, 90),
}

/** Newest first, with an app that has no such date at all last rather than first. */
internal fun latestFirst(date: (ModuleRepo) -> String): Comparator<ModuleRepo> =
    compareBy<ModuleRepo> { date(it).isEmpty() }.thenByDescending { date(it) }

/** Whether a stamp from the directory is within the last [days] days, where none means any time. */
private fun withinDays(timestamp: String, days: Int, now: Long): Boolean {
    if (days <= 0) return true

    val at = isoMillis(timestamp) ?: return false

    return now - at <= TimeUnit.DAYS.toMillis(days.toLong())
}

/** An ISO 8601 UTC stamp in milliseconds, or null when it is empty or not one. */
private fun isoMillis(timestamp: String): Long? {
    if (timestamp.isBlank()) return null

    // GitHub's stamps carry whole seconds and the directory's added_at carries milliseconds, so
    // the fraction is trimmed and the one pattern reads both.
    val whole = timestamp.substringBefore('.').substringBefore('Z') + "Z"

    return runCatching { Instant.parse(whole).toEpochMilli() }.getOrNull()
}

/** How long the date part of an ISO 8601 stamp is: `yyyy-MM-dd`. */
private const val ISO_DATE_LENGTH = 10

/** What the site's search box matches: the app's name, what it says about itself, its topics, language and author. */
private fun ModuleRepo.matches(query: String): Boolean =
    query.isBlank() ||
        fullName.contains(query, ignoreCase = true) ||
        description.contains(query, ignoreCase = true) ||
        language.orEmpty().contains(query, ignoreCase = true) ||
        owner?.login.orEmpty().contains(query, ignoreCase = true) ||
        topics.any { it.contains(query, ignoreCase = true) }

/** The site's three controls and the search, as they stand. */
private data class CatalogQuery(
    val text: String = "",
    // The directory site's own defaults: most recently updated, every category, any age.
    val sort: CatalogSort = CatalogSort.UPDATED,
    val category: String? = null,
    val updatedWithin: UpdatedWithin = UpdatedWithin.ANY,
)

private fun List<ModuleRepo>.shownFor(query: CatalogQuery, now: Long): List<ModuleRepo> =
    filter { repo ->
            repo.matches(query.text) &&
                (query.category == null || repo.category == query.category) &&
                withinDays(repo.updatedAt, query.updatedWithin.days, now)
        }
        .sortedWith(query.sort.order)

/**
 * One of the site's three controls: a button carrying the value in force, and its options behind it.
 *
 * A menu rather than a row of chips, because that is what the site has, and there are nine options between the three of
 * these.
 */
@Composable
private fun <T> CatalogFilter(
    label: String,
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    text: @Composable (T) -> String,
) {
    var open by remember { mutableStateOf(false) }

    Box {
        FilledTonalButton(onClick = { open = true }) {
            // The name of the control rather than the value in force: three of these sit in a row,
            // and three answers spelled out do not fit. What each is set to is in its menu.
            Text(
                text = label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(text(option)) },
                    trailingIcon = { Checkbox(checked = option == selected, onCheckedChange = null) },
                    onClick = {
                        onSelect(option)
                        open = false
                    },
                )
            }
        }
    }
}

/**
 * Installs the newest apk of [repo], from the release the index carries, and says how that went.
 *
 * The download is streamed straight into the shell's own directory, the same staging the Installer screen uses for a
 * file somebody picked. That is not a detail: `pm` is run by the shell, so a package sitting in this app's own storage
 * is one the shell cannot open - and the installer checks a package by walking its archive before installing it, so the
 * app's own cache comes back as "an archive that could not be read" rather than as an install. The copy is removed once
 * the install is over, whoever it ends.
 */
private suspend fun installApk(context: Context, repo: ModuleRepo, url: String): String {
    val name = url.substringAfterLast('/').ifBlank { "${repo.name}.apk" }
    var staged: String? = null

    val outcome =
        runCatching {
                val path =
                    ModuleCatalog.stream(url) { body -> AppInstall.stage(body, name) }
                        ?: throw ModuleCatalogException(context.getString(R.string.catalog_install_failed))

                staged = path
                AppInstall.install(path, AppInstall.Options())
            }
            .getOrElse { AppInstall.Outcome.Failed(it.message ?: context.getString(R.string.catalog_install_failed)) }

    staged?.let { path -> runCatching { PrivilegedFiles.delete(path) } }

    // What the install said, in its own words: a package the platform refused says why,
    // and that is the whole of what the person needs to know.
    return when (outcome) {
        is AppInstall.Outcome.Done -> context.getString(R.string.catalog_apk_installed, repo.name)
        is AppInstall.Outcome.Failed -> outcome.message
    }
}

/**
 * The community's index of app repositories, as a list of cards: each one a repository with an avatar, a paragraph and
 * a release, which installs its newest apk or opens on GitHub. The search, the sort and the filters are the app's own,
 * since a list of over a thousand repositories is not something to read in order.
 */
@Composable
fun CatalogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var repos by remember { mutableStateOf<List<ModuleRepo>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf(CatalogQuery()) }
    var openRepo by remember { mutableStateOf<String?>(null) }
    var installing by remember { mutableStateOf<String?>(null) }
    var installOutcome by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { ModuleCatalog.index() }.onSuccess { repos = it }.onFailure { error = it.message }
    }

    val all = repos ?: emptyList()

    // Every category the list carries, which is what the site's own category menu offers.
    val categories = remember(all) { all.map { it.category }.filter { it.isNotBlank() }.distinct().sorted() }
    val shown = remember(all, query) { all.shownFor(query, System.currentTimeMillis()) }

    Column(modifier = Modifier.fillMaxSize()) {
        CatalogTopBar(query = query.text, onQueryChange = { query = query.copy(text = it) }, onBack = onBack)

        if (repos == null && error == null) {
            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { CatalogFilters(query, categories, onChange = { query = it }) }

                error?.let { message ->
                    item {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                items(shown.size) { index ->
                    val repo = shown[index]
                    RepoCard(
                        repo = repo,
                        open = openRepo == repo.fullName,
                        installing = installing == repo.fullName,
                        onToggle = { openRepo = if (openRepo == repo.fullName) null else repo.fullName },
                        onInstall = { url ->
                            installing = repo.fullName
                            scope.launch {
                                installOutcome = installApk(context, repo, url)
                                installing = null
                            }
                        },
                    )
                }
            }

            ScrollToTopButton(
                listState = listState,
                bottomPadding = 16.dp,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }

    installOutcome?.let { message ->
        AppAlertDialog(
            onDismissRequest = { installOutcome = null },
            title = { Text(stringResource(R.string.more_apps)) },
            text = { Text(message) },
            confirmButton = {
                PillButton(onClick = { installOutcome = null }) { Text(stringResource(android.R.string.ok)) }
            },
        )
    }
}

/**
 * The bar with the search the module screens have: the title itself becomes the field when the magnifier is pressed,
 * rather than a field sitting in the list under it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CatalogTopBar(query: String, onQueryChange: (String) -> Unit, onBack: () -> Unit) {
    var searching by remember { mutableStateOf(false) }
    TopAppBar(
        title = {
            if (searching) {
                TextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.fillMaxWidth().televisionTextInput(TextFieldDefaults.shape),
                    placeholder = { Text(stringResource(R.string.catalog_search)) },
                    singleLine = true,
                    colors =
                        TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                )
            } else {
                Text(stringResource(R.string.more_apps))
            }
        },
        windowInsets = watchTopAppBarInsets(),
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) }
        },
        actions = {
            if (searching) {
                IconButton(
                    onClick = {
                        searching = false
                        onQueryChange("")
                    }
                ) {
                    Icon(Icons.Filled.Close, contentDescription = null)
                }
            } else {
                IconButton(onClick = { searching = true }) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = stringResource(R.string.catalog_search),
                    )
                }
            }
        },
    )
}

/**
 * The site's three controls, one row: what each is set to is inside its menu, so the buttons carry the name of the
 * control and nothing else.
 */
@Composable
private fun CatalogFilters(query: CatalogQuery, categories: List<String>, onChange: (CatalogQuery) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            CatalogFilter(
                label = stringResource(R.string.sort),
                options = CatalogSort.entries,
                selected = query.sort,
                onSelect = { onChange(query.copy(sort = it)) },
            ) {
                stringResource(it.label)
            }
        }

        item {
            CatalogFilter(
                label = stringResource(R.string.catalog_filter_category),
                options = listOf(null) + categories,
                selected = query.category,
                onSelect = { onChange(query.copy(category = it)) },
            ) {
                it ?: stringResource(R.string.catalog_filter_all_categories)
            }
        }

        item {
            CatalogFilter(
                label = stringResource(R.string.updated),
                options = UpdatedWithin.entries,
                selected = query.updatedWithin,
                onSelect = { onChange(query.copy(updatedWithin = it)) },
            ) {
                stringResource(it.label)
            }
        }
    }
}

@Composable
private fun RepoCard(
    repo: ModuleRepo,
    open: Boolean,
    installing: Boolean,
    onToggle: () -> Unit,
    onInstall: (url: String) -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        border = cardOutlineBorder(),
        onClick = onToggle,
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Avatar(url = repo.avatarUrl)

                Column(modifier = Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(
                        text = repo.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = repo.owner?.login.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                Icon(
                    imageVector = if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                )
            }

            if (repo.description.isNotEmpty()) {
                Text(
                    text = repo.description,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 10.dp),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            RepoFacts(repo)

            if (open) {
                ReleaseSection(repo, installing, onInstall)
            }
        }
    }
}

@Composable
private fun RepoFacts(repo: ModuleRepo) {
    Row(
        modifier = Modifier.padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Star,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
        Text(text = " ${repo.stars}", style = MaterialTheme.typography.labelMedium)
        repo.language?.let { language ->
            Text(text = "  -  $language", style = MaterialTheme.typography.labelMedium)
        }
        repo.updatedAt
            .take(ISO_DATE_LENGTH)
            .takeIf { it.isNotEmpty() }
            ?.let { updated -> Text(text = "  -  $updated", style = MaterialTheme.typography.labelMedium) }
    }
}

/**
 * The newest release, from the index this list is, which is where the site reads it too: no second request per card is
 * needed to learn what a repository's latest build is, and what it is installed from is the apk of that release rather
 * than a module's zip.
 */
@Composable
private fun ReleaseSection(repo: ModuleRepo, installing: Boolean, onInstall: (url: String) -> Unit) {
    val context = LocalContext.current
    val release = repo.release
    val apkUrl = release?.apkUrl?.takeIf { it.isNotBlank() }

    Text(
        text =
            stringResource(
                R.string.catalog_latest_release,
                release?.let { it.tag.ifEmpty { it.name } }?.ifEmpty { stringResource(R.string.catalog_no_release) }
                    ?: stringResource(R.string.catalog_no_release),
            ),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 12.dp),
    )

    Text(
        text = apkUrl?.substringAfterLast('/') ?: stringResource(R.string.catalog_no_apk),
        style = MaterialTheme.typography.bodySmall,
    )

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (apkUrl != null) {
            PillButton(enabled = !installing, onClick = { onInstall(apkUrl) }) {
                Icon(
                    imageVector = Icons.Filled.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(if (installing) R.string.modules_catalog_installing else R.string.install),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }

        PillButtonQuiet(onClick = { CustomTabsHelper.launchUrlOrCopy(context, repo.htmlUrl) }) {
            Icon(
                imageVector = Icons.Outlined.OpenInNew,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.catalog_view_github),
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/** A repository's avatar, fetched once and kept for as long as the row is. */
@Composable
private fun Avatar(url: String?) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(url) {
        if (url == null) return@LaunchedEffect

        bitmap =
            runCatching {
                    val bytes = ModuleCatalog.download(url)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }
                .getOrNull()
    }

    val image = bitmap

    if (image != null) {
        Image(
            bitmap = image,
            contentDescription = null,
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)),
            contentScale = ContentScale.Crop,
        )
    } else {
        // A placeholder of the same size, so the row does not move when the image lands.
        Box(
            modifier =
                Modifier.size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
        )
    }
}
