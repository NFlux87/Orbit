package com.orbit.productivity.ui.notes

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.orbit.productivity.data.entity.NoteEntity
import com.orbit.productivity.data.entity.NoteImageEntity
import com.orbit.productivity.data.repository.NoteRepository
import com.orbit.productivity.data.repository.PreferencesRepository
import com.orbit.productivity.domain.model.*
import com.orbit.productivity.domain.usecase.NoteDocumentEditor
import com.orbit.productivity.domain.usecase.NoteDocumentEditor.FormatAction
import com.orbit.productivity.utils.NoteImageStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.time.Clock

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class NotesViewModel(
    private val repository: NoteRepository,
    private val preferences: PreferencesRepository,
    private val saved: SavedStateHandle
) : ViewModel() {
    val query = saved.getStateFlow("notes_query", "")
    val archived = saved.getStateFlow("notes_archived", false)
    val sort = preferences.preferences.map { runCatching { NotesSort.valueOf(it.notesSort) }.getOrDefault(NotesSort.MODIFIED) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NotesSort.MODIFIED)
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val refresh = MutableStateFlow(0)
    val notes: StateFlow<List<NoteEntity>?> = combine(query.debounce(150), archived, sort, refresh) { query, archived, sort, _ -> Triple(query, archived, sort) }
        .flatMapLatest { (query, archived, sort) ->
            _error.value = null
            repository.observeList(archived, query, sort).catch {
                _error.value = it.message ?: "Unable to load notes."
                emit(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    fun search(text: String) { saved["notes_query"] = text }
    fun viewArchive(value: Boolean) { saved["notes_archived"] = value }
    fun retry() { refresh.value++ }
    fun sort(value: NotesSort) = action { preferences.notesSort(value.name) }
    fun create(onCreated: (Long) -> Unit) = action { onCreated(repository.create()) }
    fun pin(note: NoteEntity) = action { repository.pin(note.id, !note.pinned) }
    fun archive(note: NoteEntity) = action { repository.archive(note.id, !note.archived) }
    fun delete(note: NoteEntity) = action { repository.delete(note.id) }
    private fun action(block: suspend () -> Unit) {
        viewModelScope.launch {
            _error.value = null
            runCatching { block() }.onFailure { _error.value = it.message ?: "Unable to update notes." }
        }
    }
}

data class NoteEditorState(
    val loaded: Boolean = false,
    val missing: Boolean = false,
    val note: Note? = null,
    val title: String = "",
    val document: NoteDocument? = null,
    val images: List<NoteImageEntity> = emptyList(),
    val selection: TextSelection? = null,
    val focusToken: Long = 0,
    val selectedImageId: String? = null,
    val importing: Boolean = false,
    val error: String? = null,
    val typing: InlineFormat? = null
)

class NoteEditorViewModel(
    private val repository: NoteRepository,
    private val store: NoteImageStore,
    private val clock: Clock,
    private val saved: SavedStateHandle,
    val noteId: Long,
    private val applicationScope: CoroutineScope
) : ViewModel() {
    private val _state = MutableStateFlow(NoteEditorState())
    val state = _state.asStateFlow()
    val saveState = repository.saveState(noteId)
    private var importJob: Job? = null
    private var backgrounded = false
    private var loadJob: Job? = null
    init { load() }
    private fun load() {
        loadJob?.cancel()
        _state.value = _state.value.copy(loaded = false, error = null)
        loadJob = viewModelScope.launch {
            repository.observeNote(noteId).catch {
                _state.value = _state.value.copy(loaded = true, error = it.message ?: "Unable to load note.")
            }.collect { note ->
                val current = _state.value
                if (note == null) {
                    _state.value = current.copy(loaded = true, missing = true)
                } else if (!current.loaded) {
                    val pending = repository.pendingDraft(noteId)
                    val document = pending?.document ?: note.document
                    val restoredBlock = saved.get<String>("selection_block")
                    val block = document?.blocks?.firstOrNull { it.id == restoredBlock && it.kind != BlockKind.IMAGE }
                        ?: document?.blocks?.firstOrNull { it.kind != BlockKind.IMAGE }
                    val selection = block?.let { TextSelection(it.id, (saved.get<Int>("selection_start") ?: 0).coerceIn(0, it.text.length), (saved.get<Int>("selection_end") ?: 0).coerceIn(0, it.text.length)) }
                    _state.value = current.copy(loaded = true, note = note, title = pending?.title ?: note.entity.title,
                        document = document, images = (note.images + repository.pendingImages(noteId)).distinctBy { it.id },
                        selection = selection, error = note.error, focusToken = 1)
                } else {
                    _state.value = current.copy(note = note, images = (current.images + note.images).distinctBy { it.id })
                }
            }
        }
    }
    fun title(value: String) { if (_state.value.title != value) change(_state.value.copy(title = value)) }
    fun select(selection: TextSelection) {
        val old = _state.value
        val block = old.document?.blocks?.firstOrNull { it.id == selection.blockId } ?: return
        val valid = selection.copy(start = selection.start.coerceIn(0, block.text.length), end = selection.end.coerceIn(0, block.text.length))
        _state.value = old.copy(selection = valid, selectedImageId = null, typing = if (old.selection == valid) old.typing else null)
        rememberSelection(valid)
    }
    private fun rememberSelection(selection: TextSelection) {
        saved["selection_block"] = selection.blockId; saved["selection_start"] = selection.start; saved["selection_end"] = selection.end
    }
    private fun change(next: NoteEditorState, images: List<NoteImageEntity> = emptyList()) {
        val document = next.document ?: return
        val previous = _state.value
        _state.value = next
        next.selection?.let(::rememberSelection)
        if (previous.title == next.title && previous.document == document && images.isEmpty()) return
        runCatching { repository.enqueue(noteId, NoteDraft(next.title, document, clock.millis()), images) }
            .onFailure { showError(it.message ?: "Unable to save note.") }
    }
    private fun apply(result: NoteDocumentEditor.EditResult, requestFocus: Boolean = true) {
        val old = _state.value
        change(old.copy(document = result.document, selection = result.selection, selectedImageId = result.selectedImageId,
            focusToken = if (requestFocus) old.focusToken + 1 else old.focusToken))
    }
    fun replace(selection: TextSelection, replacement: String) {
        val old = _state.value
        val document = old.document ?: return
        apply(NoteDocumentEditor.replace(document, selection, replacement, old.typing), requestFocus = replacement.contains('\n'))
    }
    fun paste(selection: TextSelection, text: String, nativeFormats: List<InlineFormat>) {
        val original = _state.value.document ?: return
        val normalizedText = text.replace("\r\n", "\n").replace('\r', '\n')
        val formats = if ('\r' !in text) nativeFormats else {
            val offsets = IntArray(text.length + 1)
            var source = 0
            var destination = 0
            while (source < text.length) {
                offsets[source] = destination
                if (text[source] == '\r' && source + 1 < text.length && text[source + 1] == '\n') {
                    offsets[source + 1] = destination
                    source++
                }
                source++
                destination++
            }
            offsets[text.length] = destination
            nativeFormats.map { it.copy(start = offsets[it.start.coerceIn(0, text.length)], endExclusive = offsets[it.endExclusive.coerceIn(0, text.length)]) }
        }
        val typing = if (formats.isEmpty()) _state.value.typing else InlineFormat(0, 0)
        val replaced = NoteDocumentEditor.replace(original, selection, normalizedText, typing)
        var document = replaced.document
        val first = document.blocks.indexOfFirst { it.id == selection.blockId }
        if (first < 0) { apply(replaced); return }
        var sourceOffset = 0
        val lines = normalizedText.split('\n')
        for ((lineIndex, line) in lines.withIndex()) {
            val blockId = document.blocks[first + lineIndex].id
            val destinationOffset = if (lineIndex == 0) minOf(selection.start, selection.end) else 0
            for (format in formats) {
                val start = maxOf(format.start, sourceOffset)
                val end = minOf(format.endExclusive, sourceOffset + line.length)
                if (start >= end) continue
                val range = TextSelection(blockId, destinationOffset + start - sourceOffset, destinationOffset + end - sourceOffset)
                if (format.bold) document = NoteDocumentEditor.format(document, range, FormatAction.BOLD).document
                if (format.italic) document = NoteDocumentEditor.format(document, range, FormatAction.ITALIC).document
                if (format.underline) document = NoteDocumentEditor.format(document, range, FormatAction.UNDERLINE).document
                format.sizeSp?.let { document = NoteDocumentEditor.size(document, range, it).document }
            }
            sourceOffset += line.length + 1
        }
        apply(replaced.copy(document = document))
    }
    fun enter() { val old = _state.value; val doc = old.document ?: return; val selection = old.selection ?: return; apply(NoteDocumentEditor.split(doc, selection)) }
    fun backspace() { val old = _state.value; val doc = old.document ?: return; val selection = old.selection ?: return; apply(NoteDocumentEditor.backspace(doc, selection)) }
    fun transform(kind: BlockKind) {
        val old = _state.value; val doc = old.document ?: return; val selection = old.selection ?: return
        change(old.copy(document = NoteDocumentEditor.transform(doc, selection.blockId, kind), focusToken = old.focusToken + 1))
    }
    fun format(action: FormatAction) {
        val old = _state.value; val doc = old.document ?: return; val selection = old.selection ?: return
        if (selection.start == selection.end) {
            val current = old.typing ?: activeFormat()
            val typing = when (action) { FormatAction.BOLD -> current.copy(bold = !current.bold); FormatAction.ITALIC -> current.copy(italic = !current.italic); FormatAction.UNDERLINE -> current.copy(underline = !current.underline) }
            _state.value = old.copy(typing = typing, focusToken = old.focusToken + 1)
        } else apply(NoteDocumentEditor.format(doc, selection, action))
    }
    fun activeFormat(): InlineFormat {
        val old = _state.value
        old.typing?.let { return it }
        val selection = old.selection ?: return InlineFormat(0, 0)
        val block = old.document?.blocks?.firstOrNull { it.id == selection.blockId } ?: return InlineFormat(0, 0)
        if (selection.start == selection.end) {
            val index = if (selection.start > 0) selection.start - 1 else 0
            return block.formats.firstOrNull { index >= it.start && index < it.endExclusive } ?: InlineFormat(0, 0)
        }
        val start = minOf(selection.start, selection.end); val end = maxOf(selection.start, selection.end)
        fun all(predicate: (InlineFormat) -> Boolean): Boolean {
            var covered = start
            for (format in block.formats) {
                if (format.endExclusive <= covered) continue
                if (format.start > covered || !predicate(format)) return false
                covered = maxOf(covered, format.endExclusive)
                if (covered >= end) return true
            }
            return false
        }
        return InlineFormat(start, end, all { it.bold }, all { it.italic }, all { it.underline }, block.formats.firstOrNull { start in it.start until it.endExclusive }?.sizeSp)
    }
    fun activeSize(): Int {
        val old = _state.value; val block = old.document?.blocks?.firstOrNull { it.id == old.selection?.blockId }
        return activeFormat().sizeSp ?: block?.baseSizeSp ?: when (block?.kind) { BlockKind.HEADING1 -> 28; BlockKind.HEADING2 -> 22; else -> 16 }
    }
    fun size(value: Int) {
        val old = _state.value; val doc = old.document ?: return; val selection = old.selection ?: return
        apply(NoteDocumentEditor.size(doc, selection, value.coerceIn(10, 40)))
    }
    fun checked(blockId: String, checked: Boolean) { val old = _state.value; val doc = old.document ?: return; change(old.copy(document = NoteDocumentEditor.setChecked(doc, blockId, checked))) }
    fun removeImage(imageId: String) { val old = _state.value; val doc = old.document ?: return; change(old.copy(document = NoteDocumentEditor.removeImage(doc, imageId), selectedImageId = null)) }
    fun selectImage(imageId: String) { _state.value = _state.value.copy(selectedImageId = imageId) }
    fun showError(message: String) { _state.value = _state.value.copy(error = message) }
    fun clearError() { _state.value = _state.value.copy(error = null) }
    fun rememberInsertion() {
        _state.value.selection?.let { saved["insert_block"] = it.blockId; saved["insert_start"] = it.start; saved["insert_end"] = it.end }
    }
    private fun insertion(): TextSelection? {
        val old = _state.value
        return saved.get<String>("insert_block")?.let { TextSelection(it, saved.get<Int>("insert_start") ?: 0, saved.get<Int>("insert_end") ?: 0) } ?: old.selection
    }
    fun importImages(uris: List<Uri>, cameraName: String? = null) {
        if (uris.isEmpty() || _state.value.importing) return
        _state.value = _state.value.copy(importing = true, error = null)
        importJob = applicationScope.launch(Dispatchers.Main.immediate) {
            var imported: List<NoteImageEntity> = emptyList()
            try {
                imported = store.import(noteId, uris)
                val old = _state.value
                val doc = old.document ?: error("Note is not available.")
                check(!old.missing) { "This note was deleted." }
                val selection = insertion() ?: TextSelection(doc.blocks.last().id)
                val result = NoteDocumentEditor.insertImages(doc, selection, imported.map { it.id })
                val next = old.copy(document = result.document, selection = result.selection, images = old.images + imported,
                    focusToken = old.focusToken + 1, importing = false)
                repository.enqueue(noteId, NoteDraft(next.title, result.document, clock.millis()), imported)
                _state.value = next
                rememberSelection(result.selection)
                if (backgrounded) repository.flushInBackground(noteId)
            } catch (failure: Exception) {
                if (imported.isNotEmpty()) store.discard(imported)
                showError(failure.message ?: "Unable to import image. Your note was not changed.")
            } finally {
                _state.value = _state.value.copy(importing = false)
                cameraName?.let { store.cancelCamera(it) }
            }
        }
    }
    val pendingCamera: String? get() = saved["camera_name"]
    suspend fun prepareCamera(): NoteImageStore.CameraCapture {
        rememberInsertion()
        return store.createCameraCapture().also { saved["camera_name"] = it.name; saved["camera_note"] = noteId }
    }
    fun cameraResult(success: Boolean) {
        val name = pendingCamera ?: return
        saved["camera_name"] = null
        if (success) importImages(listOf(store.cameraUri(name)), name)
        else {
            applicationScope.launch { store.cancelCamera(name) }
            showError("Camera capture cancelled. Your note was not changed.")
        }
    }
    fun cancelCamera(message: String) { cameraResult(false); showError(message) }
    fun foreground() { backgrounded = false }
    fun background() { backgrounded = true; repository.flushInBackground(noteId) }
    suspend fun flush(): Boolean {
        importJob?.join()
        val result = repository.flush(noteId)
        result.exceptionOrNull()?.let { showError(it.message ?: "Unable to save note.") }
        return result.isSuccess
    }
    fun retry() {
        if (_state.value.document == null && !_state.value.missing) load()
        else viewModelScope.launch { clearError(); flush() }
    }
    fun saveScroll(index: Int, offset: Int) { saved["scroll_index"] = index; saved["scroll_offset"] = offset }
    val scrollIndex: Int get() = saved["scroll_index"] ?: 0
    val scrollOffset: Int get() = saved["scroll_offset"] ?: 0
}
