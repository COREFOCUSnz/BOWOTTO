package nz.corefocus.firewall.vault

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nz.corefocus.firewall.R
import nz.corefocus.firewall.ui.Accent
import nz.corefocus.firewall.ui.Chalk
import nz.corefocus.firewall.ui.Danger
import nz.corefocus.firewall.ui.Ink
import nz.corefocus.firewall.ui.Muted
import nz.corefocus.firewall.ui.Panel
import nz.corefocus.firewall.ui.PanelEdge

/** Which dialog is up, if any. One at a time, so they cannot stack. */
private sealed interface Prompt {
    data class ItemActions(val entry: VaultRepository.Entry) : Prompt
    data class RenameItem(val entry: VaultRepository.Entry) : Prompt
    data class MoveItem(val entry: VaultRepository.Entry) : Prompt
    data class DeleteItem(val entry: VaultRepository.Entry) : Prompt
    data object NewFolder : Prompt
    data class FolderActions(val folder: VaultIndex.Folder) : Prompt
    data class RenameFolder(val folder: VaultIndex.Folder) : Prompt
    data class DeleteFolder(val folder: VaultIndex.Folder) : Prompt
}

@Composable
fun VaultScreen(
    repository: VaultRepository,
    thumbnails: ThumbnailCache,
    allowScreenshots: Boolean,
    onAllowScreenshotsChange: (Boolean) -> Unit,
    onAddPhotos: (onFinished: () -> Unit) -> Unit,
    onExport: (VaultRepository.Entry) -> Unit,
    onLock: () -> Unit,
    videoEnabled: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<VaultRepository.Entry>>(emptyList()) }
    var folders by remember { mutableStateOf<List<VaultIndex.Folder>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var viewing by remember { mutableStateOf<VaultRepository.Entry?>(null) }
    var prompt by remember { mutableStateOf<Prompt?>(null) }
    // Null means "everything", which is also where unfiled items live.
    var openFolder by remember { mutableStateOf<String?>(null) }
    // Seeded from the stored setting; this screen is the only thing that changes it.
    var screenshotsOn by remember { mutableStateOf(allowScreenshots) }
    // Separate from `loading`, which is only the initial listing. Handing the
    // picker control used to flip `loading`, and a cancelled pick never
    // cleared it - the vault then sat on a spinner with no buttons, for good.
    var importing by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            // Listing decrypts one metadata section per file, so it is disk and
            // CPU work, not a directory scan. Never on the main thread.
            val (items, shelves) = withContext(Dispatchers.IO) { repository.list() to repository.folders() }
            entries = items
            folders = shelves
            // The folder being looked at may just have been deleted.
            if (openFolder != null && shelves.none { it.id == openFolder }) openFolder = null
            loading = false
        }
    }

    /** Runs an organising change off the main thread, then refreshes. */
    fun change(block: () -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) { block() }
            reload()
        }
    }

    LaunchedEffect(Unit) { reload() }

    viewing?.let { entry ->
        if (entry.isVideo) {
            VideoPlayerScreen(
                repository = repository,
                entry = entry,
                onClose = { viewing = null },
                onExport = { onExport(entry) },
                onDelete = { prompt = Prompt.DeleteItem(entry) },
            )
        } else {
            ViewerScreen(
                repository = repository,
                entry = entry,
                onClose = { viewing = null },
                onExport = { onExport(entry) },
                onDelete = { prompt = Prompt.DeleteItem(entry) },
            )
        }
    }

    if (viewing == null) {
        BackHandler { if (openFolder != null) openFolder = null else onLock() }

        val shown = if (openFolder == null) entries else entries.filter { it.folderId == openFolder }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Ink)
                .safeDrawingPadding(),
        ) {
            Header(count = shown.size, onLock = onLock)

            FolderBar(
                folders = folders,
                open = openFolder,
                onOpen = { openFolder = it },
                onNew = { prompt = Prompt.NewFolder },
                onHold = { prompt = Prompt.FolderActions(it) },
            )

            when {
                // weight(1f), not fillMaxSize(). In a Column, fillMaxSize() takes
                // the whole remaining height and leaves nothing for the siblings
                // after it - which put ADD PHOTOS off the bottom of the screen on
                // every empty vault, i.e. on every first run.
                loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Accent)
                }

                shown.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (openFolder == null) "Nothing in here yet" else "This folder is empty",
                            color = Chalk,
                            fontSize = 16.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (openFolder == null) {
                                "What you add is encrypted.\nNothing else on the phone can see it."
                            } else {
                                "Hold an item and choose Move to put it here."
                            },
                            color = Muted,
                            fontSize = 12.sp,
                        )
                    }
                }

                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 108.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(shown, key = { it.id }) { entry ->
                        Thumbnail(
                            entry = entry,
                            repository = repository,
                            cache = thumbnails,
                            onClick = { viewing = entry },
                            onLongClick = { prompt = Prompt.ItemActions(entry) },
                        )
                    }
                }
            }

            ScreenshotToggle(
                checked = screenshotsOn,
                onCheckedChange = {
                    screenshotsOn = it
                    onAllowScreenshotsChange(it)
                },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
            ) {
                Button(
                    onClick = {
                        importing = true
                        // Runs whether anything was picked or the picker was
                        // dismissed, so this can never strand the button.
                        onAddPhotos {
                            importing = false
                            reload()
                        }
                    },
                    enabled = !importing,
                    modifier = Modifier.weight(1f).height(50.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Accent,
                        contentColor = Ink,
                        disabledContainerColor = Panel,
                        disabledContentColor = Muted,
                    ),
                ) {
                    Text(
                        when {
                            importing -> "WORKING"
                            videoEnabled -> "ADD PHOTOS OR VIDEO"
                            else -> "ADD PHOTOS"
                        },
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    )
                }
            }
        }
    }

    when (val current = prompt) {
        null -> Unit

        is Prompt.ItemActions -> ChoiceDialog(
            title = current.entry.displayName,
            choices = listOf(
                "Rename" to { prompt = Prompt.RenameItem(current.entry) },
                "Move to folder" to { prompt = Prompt.MoveItem(current.entry) },
                "Delete" to { prompt = Prompt.DeleteItem(current.entry) },
            ),
            onDismiss = { prompt = null },
        )

        is Prompt.RenameItem -> NameDialog(
            title = "Rename",
            initial = current.entry.displayName,
            confirm = "Rename",
            onDismiss = { prompt = null },
            onSubmit = { name -> repository.renameItem(current.entry.id, name) },
            onDone = { prompt = null; reload() },
        )

        is Prompt.MoveItem -> ChoiceDialog(
            title = "Move to",
            choices = buildList {
                add("No folder" to { prompt = null; change { repository.moveItem(current.entry.id, null) } })
                folders.forEach { folder ->
                    add(folder.name to { prompt = null; change { repository.moveItem(current.entry.id, folder.id) } })
                }
            },
            footnote = if (folders.isEmpty()) "No folders yet. Tap + FOLDER to make one." else null,
            onDismiss = { prompt = null },
        )

        is Prompt.DeleteItem -> ConfirmDialog(
            title = "Delete from vault?",
            body = "This removes it from the vault permanently. If you already " +
                "deleted the original from Gallery, this is the only copy.",
            confirm = "Delete",
            onDismiss = { prompt = null },
            onConfirm = {
                val target = current.entry
                prompt = null
                viewing = null
                thumbnails.remove(target.id)
                change { repository.delete(target.id) }
            },
        )

        Prompt.NewFolder -> NameDialog(
            title = "New folder",
            initial = "",
            confirm = "Create",
            onDismiss = { prompt = null },
            onSubmit = { name -> repository.createFolder(name) },
            onDone = { prompt = null; reload() },
        )

        is Prompt.FolderActions -> ChoiceDialog(
            title = current.folder.name,
            choices = listOf(
                "Rename" to { prompt = Prompt.RenameFolder(current.folder) },
                "Delete folder" to { prompt = Prompt.DeleteFolder(current.folder) },
            ),
            onDismiss = { prompt = null },
        )

        is Prompt.RenameFolder -> NameDialog(
            title = "Rename folder",
            initial = current.folder.name,
            confirm = "Rename",
            onDismiss = { prompt = null },
            onSubmit = { name -> repository.renameFolder(current.folder.id, name) },
            onDone = { prompt = null; reload() },
        )

        is Prompt.DeleteFolder -> ConfirmDialog(
            title = "Delete this folder?",
            body = "Only the folder goes. Everything in it stays in the vault, unfiled.",
            confirm = "Delete folder",
            onDismiss = { prompt = null },
            onConfirm = {
                prompt = null
                change { repository.deleteFolder(current.folder.id) }
            },
        )
    }
}

@Composable
private fun Header(count: Int, onLock: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                stringResource(R.string.vault_name).uppercase(),
                color = Chalk,
                fontSize = 18.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 4.sp,
            )
            Text(
                if (count == 1) "1 item" else "$count items",
                color = Muted,
                fontSize = 11.sp,
            )
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onLock) { Text("LOCK", color = Accent, fontSize = 12.sp) }
    }
}

/**
 * The folders, as a strip above the grid. Tap one to look inside; hold one to
 * rename or delete it. ALL is everything, filed or not.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderBar(
    folders: List<VaultIndex.Folder>,
    open: String?,
    onOpen: (String?) -> Unit,
    onNew: () -> Unit,
    onHold: (VaultIndex.Folder) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "all") {
            Chip("ALL", selected = open == null, onClick = { onOpen(null) })
        }
        items(folders, key = { it.id }) { folder ->
            Chip(
                label = folder.name,
                selected = open == folder.id,
                onClick = { onOpen(folder.id) },
                onLongClick = { onHold(folder) },
            )
        }
        item(key = "new") {
            Chip("+ FOLDER", selected = false, outlined = true, onClick = onNew)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Chip(
    label: String,
    selected: Boolean,
    outlined: Boolean = false,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) Accent else if (outlined) Color.Transparent else Panel)
            .then(if (outlined) Modifier.border(1.dp, PanelEdge, shape) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            label,
            color = if (selected) Ink else if (outlined) Muted else Chalk,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Lets the owner turn screenshots and screen recording back off.
 *
 * The caption is doing real work: it would be easy to read this switch as "hide
 * the vault from the phone", and it is narrower than that. The task-switcher
 * thumbnail is suppressed either way - see ScreenPrivacyPolicy - so the only
 * thing on this switch is whether the system can capture the screen.
 */
@Composable
private fun ScreenshotToggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 12.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Allow screenshots", color = Chalk, fontSize = 13.sp)
            Text(
                if (checked) {
                    "On. The task switcher still shows nothing."
                } else {
                    "Off. The system cannot capture these screens."
                },
                color = Muted,
                fontSize = 10.5.sp,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Ink,
                checkedTrackColor = Accent,
                uncheckedThumbColor = Muted,
                uncheckedTrackColor = Panel,
            ),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumbnail(
    entry: VaultRepository.Entry,
    repository: VaultRepository,
    cache: ThumbnailCache,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    var bitmap by remember(entry.id) { mutableStateOf(cache[entry.id]) }

    LaunchedEffect(entry.id) {
        if (bitmap != null) return@LaunchedEffect
        val decoded = withContext(Dispatchers.IO) { repository.thumbnail(entry.id) }
        if (decoded != null) {
            cache[entry.id] = decoded
            bitmap = decoded
        }
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(6.dp))
            .background(Panel)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        bitmap?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        if (entry.isVideo) {
            // How long it runs, in the corner, is what tells a clip from a still.
            Text(
                text = formatDuration(entry.durationMillis),
                color = Chalk,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xB307090D))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
    }
}

/** Minutes and seconds, or hours too once a clip is that long. */
internal fun formatDuration(millis: Long): String {
    val total = (millis + 500) / 1000
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}

@Composable
private fun ChoiceDialog(
    title: String,
    choices: List<Pair<String, () -> Unit>>,
    footnote: String? = null,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        title = { Text(title, color = Chalk, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                choices.forEach { (label, action) ->
                    TextButton(onClick = action, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            label,
                            color = if (label.startsWith("Delete")) Danger else Chalk,
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                footnote?.let { Text(it, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } },
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    body: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        title = { Text(title, color = Chalk) },
        text = { Text(body, color = Muted, fontSize = 13.sp) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm, color = Danger) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Keep", color = Muted) } },
    )
}

/**
 * Asks for a name. [onSubmit] does the work off the main thread and says
 * whether the name was acceptable; a refusal is shown here, under the field,
 * and the dialog stays open so nothing typed is lost.
 */
@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> VaultIndex.NameResult,
    onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(initial) }
    var problem by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        title = { Text(title, color = Chalk) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it.take(VaultIndex.MAX_NAME_LENGTH)
                        problem = null
                    },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Chalk,
                        unfocusedTextColor = Chalk,
                        focusedBorderColor = Accent,
                        unfocusedBorderColor = PanelEdge,
                        cursorColor = Accent,
                    ),
                )
                problem?.let { Text(it, color = Danger, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    when (withContext(Dispatchers.IO) { onSubmit(text) }) {
                        is VaultIndex.NameResult.Ok -> onDone()
                        VaultIndex.NameResult.Empty -> problem = "Give it a name."
                        VaultIndex.NameResult.TooLong -> problem = "That name is too long."
                        VaultIndex.NameResult.Taken -> problem = "There is already a folder called that."
                        VaultIndex.NameResult.NoSuchFolder -> problem = "That folder is gone."
                    }
                }
            }) { Text(confirm, color = Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } },
    )
}
