package com.orbit.productivity.data.repository

import androidx.room.withTransaction
import com.orbit.productivity.data.database.OrbitDatabase
import com.orbit.productivity.data.entity.NoteEntity
import com.orbit.productivity.data.entity.NoteImageEntity
import com.orbit.productivity.domain.model.*
import com.orbit.productivity.domain.usecase.NoteDocumentEditor
import com.orbit.productivity.utils.NoteImageStore
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.time.Clock
import java.util.Locale

/** One application-owned writer; debounce never cancels an in-flight transaction. */
class NoteRepository(
    private val db: OrbitDatabase,
    private val store: NoteImageStore,
    private val clock: Clock,
    private val scope: CoroutineScope
) {
    sealed interface SaveState {
        data object Saved : SaveState
        data object Saving : SaveState
        data class Error(val message: String) : SaveState
    }
    private class Slot {
        var draft: NoteDraft? = null
        var revision = 0L
        var committed = 0L
        var deleted = false
        var debounce: Job? = null
        val images = linkedMapOf<String, NoteImageEntity>()
        val waiters = mutableListOf<Pair<Long, CompletableDeferred<Result<Unit>>>>()
        val status = MutableStateFlow<SaveState>(SaveState.Saved)
    }
    private val lock = Any()
    private val slots = mutableMapOf<Long, Slot>()
    private val writes = Channel<Long>(Channel.UNLIMITED)
    private val databaseWrites = Mutex()
    init { scope.launch(Dispatchers.IO) { for (id in writes) writeLatest(id) } }
    private fun slot(id: Long) = slots.getOrPut(id) { Slot() }
    fun saveState(id: Long): StateFlow<SaveState> = synchronized(lock) { slot(id).status.asStateFlow() }
    fun pendingDraft(id: Long): NoteDraft? = synchronized(lock) { slot(id).draft }
    fun pendingImages(id: Long): List<NoteImageEntity> = synchronized(lock) { slot(id).images.values.toList() }

    suspend fun create(): Long = withContext(Dispatchers.IO) {
        val now = clock.millis()
        db.notes().insert(NoteEntity(documentJson = OrbitJson.encodeToString(NoteDocument()), createdAt = now, updatedAt = now))
    }
    fun observeList(archived: Boolean, query: String, sort: NotesSort): Flow<List<NoteEntity>> {
        val escaped = query.lowercase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return db.notes().observeList(archived, "%$escaped%", sort.name).flowOn(Dispatchers.IO)
    }
    fun observeNote(id: Long): Flow<Note?> = combine(db.notes().observe(id), db.notes().observeImages(id)) { entity, images ->
        entity?.let {
            try {
                val root = OrbitJson.parseToJsonElement(it.documentJson).jsonObject
                require("schemaVersion" in root && "blocks" in root) { "Missing document schema or blocks." }
                require(root.getValue("blocks").jsonArray.all { block ->
                    val fields = block.jsonObject
                    "id" in fields && "kind" in fields
                }) { "Missing block ID or kind." }
                val document = OrbitJson.decodeFromJsonElement<NoteDocument>(root)
                require(document.schemaVersion == 1) { "Unsupported document version ${document.schemaVersion}." }
                require(document.blocks.isNotEmpty() && document.blocks.any { block -> block.kind != BlockKind.IMAGE }) { "Document has no editable text." }
                require(document.blocks.map { block -> block.id }.distinct().size == document.blocks.size) { "Document contains duplicate block IDs." }
                require(document.blocks.all { block ->
                    block.id.isNotBlank() && (block.kind != BlockKind.IMAGE || !block.imageId.isNullOrBlank()) &&
                        (block.baseSizeSp == null || block.baseSizeSp in 10..40) &&
                        block.formats.all { format -> format.sizeSp == null || format.sizeSp in 10..40 }
                }) { "Document contains invalid block or text-size data." }
                Note(it, document.copy(blocks = document.blocks.map(NoteDocumentEditor::normalize)), images)
            } catch (failure: Exception) {
                Note(it, null, images, "Unable to open this document: ${failure.message ?: "invalid saved data"}. Saved content has not been changed.")
            }
        }
    }.flowOn(Dispatchers.IO)

    /** Publishes copied image rows with content in the writer's next atomic transaction. */
    fun enqueue(id: Long, draft: NoteDraft, importedImages: List<NoteImageEntity> = emptyList()): Long = synchronized(lock) {
        val slot = slot(id)
        check(!slot.deleted) { "This note was deleted." }
        require(importedImages.all { it.noteId == id })
        slot.images.putAll(importedImages.associateBy { it.id })
        slot.draft = draft
        slot.revision++
        slot.status.value = SaveState.Saving
        slot.debounce?.cancel()
        slot.debounce = scope.launch { delay(500); writes.send(id) }
        slot.revision
    }
    suspend fun saveContent(id: Long, draft: NoteDraft) { enqueue(id, draft); flush(id).getOrThrow() }
    suspend fun flush(id: Long): Result<Unit> {
        val waiter = synchronized(lock) {
            val slot = slot(id)
            if (slot.deleted) return Result.failure(IOException("This note was deleted."))
            if (slot.draft == null || slot.committed >= slot.revision) return Result.success(Unit)
            slot.debounce?.cancel()
            slot.status.value = SaveState.Saving
            CompletableDeferred<Result<Unit>>().also { slot.waiters += slot.revision to it; writes.trySend(id) }
        }
        return waiter.await()
    }
    fun flushInBackground(id: Long) { scope.launch { flush(id) } }

    private suspend fun writeLatest(id: Long) {
        data class Snapshot(val revision: Long, val draft: NoteDraft, val images: List<NoteImageEntity>)
        val snapshot = synchronized(lock) {
            val slot = slot(id)
            if (slot.deleted || slot.draft == null || slot.committed >= slot.revision) return
            Snapshot(slot.revision, slot.draft!!, slot.images.values.toList())
        }
        val result = runCatching {
            databaseWrites.withLock {
                val obsolete = db.withTransaction {
                    if (synchronized(lock) { slot(id).deleted } || db.notes().get(id) == null) throw IOException("This note was deleted.")
                    val document = snapshot.draft.document
                    require(document.schemaVersion == 1 && document.blocks.any { it.kind != BlockKind.IMAGE })
                    val referenced = document.blocks.filter { it.kind == BlockKind.IMAGE }.map { requireNotNull(it.imageId) }.toSet()
                    val existing = db.notes().images(id)
                    val additions = snapshot.images.filter { it.id in referenced && existing.none { old -> old.id == it.id } }
                    if (!referenced.all { key -> existing.any { it.id == key } || additions.any { it.id == key } }) {
                        throw IOException("An image reference is unavailable. Your draft is retained; retry saving.")
                    }
                    if (additions.isNotEmpty()) db.notes().insertImages(additions)
                    val plain = document.plainText()
                    db.notes().saveContent(id, snapshot.draft.title, OrbitJson.encodeToString(document), plain,
                        (snapshot.draft.title + "\n" + plain).lowercase(Locale.ROOT), snapshot.draft.title.lowercase(Locale.ROOT), snapshot.draft.changedAt)
                    existing.filter { it.id !in referenced }.also { removed ->
                        if (removed.isNotEmpty()) db.notes().deleteImages(removed.map { it.id })
                    }
                }
                val unreferencedStaging = synchronized(lock) {
                    val slot = slot(id)
                    val referenced = slot.draft?.document?.blocks?.mapNotNull { it.imageId }?.toSet().orEmpty()
                    val unused = if (slot.revision == snapshot.revision) slot.images.values.filter { it.id !in referenced } else emptyList()
                    unused.forEach { slot.images.remove(it.id) }
                    unused
                }
                (obsolete + unreferencedStaging).distinctBy { it.id }.forEach { store.delete(it.relativePath) }
            }
        }
        synchronized(lock) {
            val slot = slot(id)
            if (result.isSuccess) {
                slot.committed = maxOf(slot.committed, snapshot.revision)
                if (slot.revision == snapshot.revision) slot.status.value = SaveState.Saved
            } else {
                slot.status.value = SaveState.Error(result.exceptionOrNull()?.message ?: "Unable to save note.")
            }
            val completed = slot.waiters.filter { result.isFailure || it.first <= slot.committed }
            slot.waiters.removeAll(completed.toSet())
            completed.forEach { it.second.complete(result) }
            if (result.isSuccess && slot.waiters.isNotEmpty()) writes.trySend(id)
        }
    }

    suspend fun pin(id: Long, pinned: Boolean) = withContext(Dispatchers.IO) { db.notes().pin(id, pinned) }
    suspend fun archive(id: Long, archived: Boolean) = withContext(Dispatchers.IO) { db.notes().archive(id, archived) }
    suspend fun delete(id: Long) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val slot = slot(id)
            slot.deleted = true
            slot.debounce?.cancel()
            slot.waiters.forEach { it.second.complete(Result.failure(IOException("This note was deleted."))) }
            slot.waiters.clear()
        }
        databaseWrites.withLock {
            val savedImages = try {
                db.withTransaction { db.notes().images(id).also { db.notes().delete(id) } }
            } catch (failure: Exception) {
                synchronized(lock) {
                    slot(id).deleted = false
                    slot(id).status.value = SaveState.Error(failure.message ?: "Unable to delete note.")
                }
                throw failure
            }
            val staged = synchronized(lock) { slot(id).images.values.toList().also { slot(id).images.clear() } }
            (savedImages + staged).distinctBy { it.id }.forEach { store.delete(it.relativePath) }
        }
    }
}
