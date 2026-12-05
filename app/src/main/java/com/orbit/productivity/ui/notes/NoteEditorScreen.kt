package com.orbit.productivity.ui.notes

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil3.compose.AsyncImage
import com.orbit.productivity.AppContainer
import com.orbit.productivity.data.repository.NoteRepository
import com.orbit.productivity.domain.model.*
import com.orbit.productivity.domain.usecase.NoteDocumentEditor.FormatAction
import com.orbit.productivity.ui.components.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun NoteEditorScreen(container: AppContainer, noteId: Long, onBack: () -> Unit) {
    val vm: NoteEditorViewModel = viewModel(key = "note-$noteId", factory = viewModelFactory {
        initializer { NoteEditorViewModel(container.notes, container.images, container.clock, createSavedStateHandle(), noteId, container.scope) }
    })
    val state by vm.state.collectAsStateWithLifecycle()
    val saving by vm.saveState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val keyboard = LocalSoftwareKeyboardController.current
    val windowView = LocalView.current
    val dismissIme: () -> Unit = {
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(windowView.windowToken, 0)
        windowView.findFocus()?.clearFocus()
        keyboard?.hide()
    }
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var leaving by remember { mutableStateOf(false) }
    var info by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var media by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState(vm.scrollIndex, vm.scrollOffset)
    val leave: () -> Unit = {
        if (!leaving) {
            leaving = true
            scope.launch {
                if (state.missing || state.document == null || vm.flush()) { dismissIme(); onBack() }
                leaving = false
            }
        }
    }
    BackHandler {
        when { info -> info = false; media -> media = false; menu -> menu = false; imeVisible -> dismissIme(); else -> leave() }
    }
    DisposableEffect(lifecycle, vm) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) vm.background()
            if (event == Lifecycle.Event.ON_START) vm.foreground()
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(list, vm) {
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.distinctUntilChanged()
            .collect { (index, offset) -> vm.saveScroll(index, offset) }
    }
    LaunchedEffect(state.selection?.blockId) {
        val blocks = state.document?.blocks ?: return@LaunchedEffect
        val index = blocks.indexOfFirst { it.id == state.selection?.blockId } + 1
        if (index > 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
    }
    LaunchedEffect(state.selectedImageId) {
        val imageId = state.selectedImageId ?: return@LaunchedEffect
        val index = state.document?.blocks?.indexOfFirst { it.imageId == imageId } ?: -1
        if (index >= 0) list.scrollToItem(index + 1)
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) vm.importImages(uris) else vm.showError("No images selected. Your note was not changed.")
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success -> vm.cameraResult(success) }

    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), modifier = Modifier.imePadding(), topBar = {
        ScreenHeader("Note", onBack = leave, actions = {
            IconButton(onClick = { info = true }) { Icon(Icons.Default.Info, "Note information") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Editor menu") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Copy note text") }, onClick = {
                        menu = false
                        val text = state.document?.plainText().orEmpty()
                        val full = if (state.title.isBlank()) text else state.title + "\n" + text
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Note text", full))
                    }, enabled = state.document != null)
                }
            }
        })
    }, bottomBar = {
        if (state.document != null && !state.missing) EditorToolbar(vm, state, onImage = { media = true }, enabled = !leaving && !state.importing)
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val saveLabel = when (saving) { NoteRepository.SaveState.Saving -> "Saving…"; NoteRepository.SaveState.Saved -> "Saved"; is NoteRepository.SaveState.Error -> "Unable to save" }
                Text(saveLabel, style = MaterialTheme.typography.labelMedium, color = if (saving is NoteRepository.SaveState.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.importing) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Text("Importing images…", style = MaterialTheme.typography.labelMedium) }
                if (saving is NoteRepository.SaveState.Error) TextButton(onClick = vm::retry) { Text("Retry") }
            }
            val error = state.error ?: (saving as? NoteRepository.SaveState.Error)?.message
            if (error != null) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(error, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
                if (saving !is NoteRepository.SaveState.Error) IconButton(onClick = vm::clearError) { Icon(Icons.Default.Close, "Dismiss error") }
            }
            when {
                !state.loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state.missing -> EmptyState("Note no longer exists", "It may have been deleted.", "Back", leave)
                state.document == null -> EmptyState("Unable to open note", "The saved document is preserved. ${state.error.orEmpty()}", "Retry", vm::retry)
                else -> {
                    val document = state.document!!
                    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item(key = "note-title") {
                            OutlinedTextField(value = state.title, onValueChange = vm::title, modifier = Modifier.fillMaxWidth(),
                                placeholder = { Text("Untitled") }, textStyle = MaterialTheme.typography.headlineLarge, label = { Text("Title") })
                        }
                        itemsIndexed(document.blocks, key = { _, block -> block.id }) { index, block ->
                            if (block.kind == BlockKind.IMAGE) {
                                val image = state.images.firstOrNull { it.id == block.imageId }
                                var unavailable by remember(block.imageId, image?.relativePath) { mutableStateOf(image == null) }
                                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                                    border = BorderStroke(1.dp, if (state.selectedImageId == block.imageId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)) {
                                    Column(Modifier.padding(8.dp)) {
                                        if (image != null) AsyncImage(model = container.images.file(image.relativePath),
                                            contentDescription = "Note image ${document.blocks.take(index + 1).count { it.kind == BlockKind.IMAGE }}",
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 420.dp),
                                            onError = { unavailable = true }, onSuccess = { unavailable = false })
                                        if (unavailable) Text("Image unavailable", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                                        TextButton(onClick = { block.imageId?.let(vm::removeImage) }, modifier = Modifier.align(Alignment.End)) {
                                            Icon(Icons.Default.DeleteOutline, null); Spacer(Modifier.width(8.dp)); Text("Remove image")
                                        }
                                    }
                                }
                            } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                when (block.kind) {
                                    BlockKind.CHECKLIST -> Checkbox(checked = block.checked, onCheckedChange = { vm.checked(block.id, it) }, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp))
                                    BlockKind.BULLET -> Text("•", modifier = Modifier.width(32.dp).padding(top = 12.dp), style = MaterialTheme.typography.bodyLarge)
                                    BlockKind.NUMBERED -> {
                                        var number = 1; var previous = index - 1
                                        while (previous >= 0 && document.blocks[previous].kind == BlockKind.NUMBERED) { number++; previous-- }
                                        Text("$number.", modifier = Modifier.widthIn(min = 32.dp).padding(top = 12.dp), style = MaterialTheme.typography.bodyLarge)
                                    }
                                    else -> Unit
                                }
                                AndroidView(factory = { RichBlockEditText(it) }, modifier = Modifier.weight(1f), onRelease = { it.release() }, update = { field ->
                                    field.replace = vm::replace; field.selectionChanged = vm::select
                                    field.richPaste = vm::paste
                                    field.enter = { vm.select(TextSelection(block.id, field.selectionStart.coerceAtLeast(0), field.selectionEnd.coerceAtLeast(0))); vm.enter() }
                                    field.backspaceAtStart = { vm.select(TextSelection(block.id, 0)); vm.backspace() }
                                    field.render(block, state.selection, state.focusToken)
                                })
                            }
                        }
                    }
                }
            }
        }
    }
    if (info) AlertDialog(onDismissRequest = { info = false }, title = { Text("Note information") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            state.note?.entity?.let { note ->
                Text("Created\n${timestampLabel(note.createdAt)}")
                Text("Last edited\n${timestampLabel(container.notes.pendingDraft(noteId)?.changedAt ?: note.updatedAt)}")
            }
        }
    }, confirmButton = { TextButton(onClick = { info = false }) { Text("Close") } })
    if (media) AlertDialog(onDismissRequest = { media = false }, title = { Text("Insert image") }, text = { Text("Images are copied into Orbit's private storage and stay available offline.") },
        confirmButton = {
            TextButton(onClick = {
                media = false; vm.rememberInsertion()
                try { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                catch (failure: ActivityNotFoundException) { vm.showError("No gallery or document picker is available.") }
                catch (failure: Exception) { vm.showError(failure.message ?: "Unable to open gallery.") }
            }) { Text("Gallery") }
        }, dismissButton = {
            Row {
                TextButton(onClick = { media = false }) { Text("Cancel") }
                TextButton(onClick = {
                    media = false
                    scope.launch {
                        try { camera.launch(vm.prepareCamera().uri) }
                        catch (failure: ActivityNotFoundException) { vm.cancelCamera("No camera app available") }
                        catch (failure: Exception) { vm.cancelCamera(failure.message ?: "Unable to open camera.") }
                    }
                }) { Text("Camera") }
            }
        })
}

@Composable
private fun EditorToolbar(vm: NoteEditorViewModel, state: NoteEditorState, onImage: () -> Unit, enabled: Boolean) {
    val format = vm.activeFormat()
    val block = state.document?.blocks?.firstOrNull { it.id == state.selection?.blockId }
    var sizes by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToolbarAction("Normal", block?.kind == BlockKind.PARAGRAPH, enabled) { vm.transform(BlockKind.PARAGRAPH) }
            ToolbarAction("B", format.bold, enabled, "Bold") { vm.format(FormatAction.BOLD) }
            ToolbarAction("I", format.italic, enabled, "Italic") { vm.format(FormatAction.ITALIC) }
            ToolbarAction("U", format.underline, enabled, "Underline") { vm.format(FormatAction.UNDERLINE) }
            ToolbarAction("H1", block?.kind == BlockKind.HEADING1, enabled, "Heading 1") { vm.transform(BlockKind.HEADING1) }
            ToolbarAction("H2", block?.kind == BlockKind.HEADING2, enabled, "Heading 2") { vm.transform(BlockKind.HEADING2) }
            Box {
                OutlinedButton(onClick = { sizes = true }, enabled = enabled) { Text("${vm.activeSize()} sp") }
                DropdownMenu(expanded = sizes, onDismissRequest = { sizes = false }) {
                    for (size in listOf(12, 14, 16, 18, 20, 24, 28, 32)) DropdownMenuItem(text = { Text("$size sp") }, onClick = { sizes = false; vm.size(size) })
                }
            }
            ToolbarAction("A−", false, enabled, "Decrease text size") { vm.size(vm.activeSize() - 2) }
            ToolbarAction("A+", false, enabled, "Increase text size") { vm.size(vm.activeSize() + 2) }
            ToolbarAction("Bullets", block?.kind == BlockKind.BULLET, enabled, "Bullet list") { vm.transform(BlockKind.BULLET) }
            ToolbarAction("1. List", block?.kind == BlockKind.NUMBERED, enabled, "Numbered list") { vm.transform(BlockKind.NUMBERED) }
            ToolbarAction("Checklist", block?.kind == BlockKind.CHECKLIST, enabled) { vm.transform(BlockKind.CHECKLIST) }
            ToolbarAction("Image", false, enabled) { onImage() }
        }
    }
}

@Composable
private fun ToolbarAction(label: String, active: Boolean, enabled: Boolean, description: String = label, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).semantics {
        selected = active
        this.contentDescription = description
    }, colors = ButtonDefaults.outlinedButtonColors(contentColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)) { Text(label) }
}
