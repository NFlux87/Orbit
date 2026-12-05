package com.orbit.productivity.notes

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.orbit.productivity.data.database.OrbitDatabase
import com.orbit.productivity.data.entity.NoteEntity
import com.orbit.productivity.data.repository.NoteRepository
import com.orbit.productivity.domain.model.*
import com.orbit.productivity.domain.usecase.NoteDocumentEditor
import com.orbit.productivity.utils.NoteImageStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class NoteRepositoryTest {
    private lateinit var context: Context
    private lateinit var database: OrbitDatabase
    private lateinit var directory: File
    private lateinit var store: NoteImageStore
    private lateinit var repository: NoteRepository
    private lateinit var scope: CoroutineScope
    private val clock = Clock.fixed(Instant.parse("2026-10-05T12:00:00Z"), ZoneOffset.UTC)

    @Before fun setup() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        directory = File(context.cacheDir, "notes-test-${UUID.randomUUID()}").apply { mkdirs() }
        database = Room.inMemoryDatabaseBuilder(context, OrbitDatabase::class.java).build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        store = NoteImageStore(context, clock, directory)
        repository = NoteRepository(database, store, clock, scope)
    }
    @After fun teardown() { scope.cancel(); database.close(); directory.deleteRecursively() }

    @Test fun coalescedContentPersistsWithoutOverwritingPinArchiveOrCreatedTime() = runBlocking {
        val id = repository.create()
        val original = database.notes().get(id)!!
        val block = NoteBlock(text = "first")
        repository.enqueue(id, NoteDraft("First", NoteDocument(blocks = listOf(block)), clock.millis() + 100))
        repository.pin(id, true)
        repository.archive(id, true)
        val finalBlock = block.copy(text = "latest paragraph", formats = listOf(InlineFormat(0, 6, bold = true, underline = true, sizeSp = 24)))
        repository.enqueue(id, NoteDraft("Latest", NoteDocument(blocks = listOf(finalBlock)), clock.millis() + 900))
        assertTrue(repository.flush(id).isSuccess)
        val loaded = repository.observeNote(id).first()!!
        assertEquals("Latest", loaded.entity.title)
        assertEquals(finalBlock, loaded.document!!.blocks.single())
        assertTrue(loaded.entity.pinned)
        assertTrue(loaded.entity.archived)
        assertEquals(original.createdAt, loaded.entity.createdAt)
        assertEquals(clock.millis() + 900, loaded.entity.updatedAt)
        assertEquals(NoteRepository.SaveState.Saved, repository.saveState(id).value)
    }

    @Test fun originalImageCopiesAndReferencesReloadThenRemovedFilesAreDeletedAfterSave() = runBlocking {
        val id = repository.create()
        val sourceOne = fixture("one.png", 0xff8b5cf6.toInt())
        val sourceTwo = fixture("two.png", 0xff22c55e.toInt())
        val rows = store.import(id, listOf(Uri.fromFile(sourceOne), Uri.fromFile(sourceTwo)))
        val block = NoteBlock(text = "beforeafter", formats = listOf(InlineFormat(0, 11, italic = true)))
        val document = NoteDocumentEditor.insertImages(NoteDocument(blocks = listOf(block)), TextSelection(block.id, 6), rows.map { it.id }).document
        repository.enqueue(id, NoteDraft("Images", document, clock.millis()), rows)
        assertTrue(repository.flush(id).isSuccess)
        sourceOne.delete(); sourceTwo.delete()
        val reloaded = repository.observeNote(id).first()!!
        assertEquals(document, reloaded.document)
        assertEquals(rows.map { it.id }.toSet(), reloaded.images.map { it.id }.toSet())
        assertTrue(rows.all { store.file(it.relativePath).isFile })
        val removed = NoteDocumentEditor.removeImage(document, rows.first().id)
        repository.enqueue(id, NoteDraft("Images", removed, clock.millis() + 1))
        assertTrue(repository.flush(id).isSuccess)
        assertFalse(store.file(rows.first().relativePath).exists())
        assertTrue(store.file(rows.last().relativePath).exists())
        assertEquals(rows.last().id, database.notes().images(id).single().id)
        repository.delete(id)
        assertNull(database.notes().get(id))
        assertFalse(store.file(rows.last().relativePath).exists())
    }

    @Test fun deletingPendingContentCannotResurrectTheNote() = runBlocking {
        val id = repository.create()
        val row = store.import(id, listOf(Uri.fromFile(fixture("pending.png", 0xff8b5cf6.toInt())))).single()
        val doc = NoteDocument(blocks = listOf(NoteBlock(kind = BlockKind.IMAGE, imageId = row.id), NoteBlock(text = "pending")))
        repository.enqueue(id, NoteDraft("Pending", doc, clock.millis()), listOf(row))
        repository.delete(id)
        assertTrue(repository.flush(id).isFailure)
        assertNull(database.notes().get(id))
        assertTrue(database.notes().images(id).isEmpty())
        assertFalse(store.file(row.relativePath).exists())
        assertTrue(runCatching { repository.enqueue(id, NoteDraft("Resurrect", NoteDocument(), clock.millis())) }.isFailure)
    }

    @Test fun searchUsesLiteralWildcardsAndArchiveBoundary() = runBlocking {
        val literal = repository.create()
        repository.saveContent(literal, NoteDraft("100%_\\ exact", NoteDocument(blocks = listOf(NoteBlock(text = "Mixed CASE content"))), clock.millis()))
        val other = repository.create()
        repository.saveContent(other, NoteDraft("100XX exact", NoteDocument(), clock.millis()))
        assertEquals(listOf(literal), repository.observeList(false, "%_\\", NotesSort.MODIFIED).first().map { it.id })
        assertEquals(listOf(literal), repository.observeList(false, "mixed case", NotesSort.MODIFIED).first().map { it.id })
        repository.archive(literal, true)
        assertTrue(repository.observeList(false, "%_\\", NotesSort.MODIFIED).first().isEmpty())
        assertEquals(literal, repository.observeList(true, "%_\\", NotesSort.MODIFIED).first().single().id)
    }

    @Test fun invalidJsonIsReportedWithoutReplacingSavedBytes() = runBlocking {
        val json = "{\"schemaVersion\":99,\"blocks\":[]}"
        val id = database.notes().insert(NoteEntity(documentJson = json, createdAt = clock.millis(), updatedAt = clock.millis()))
        val loaded = repository.observeNote(id).first()!!
        assertNull(loaded.document)
        assertNotNull(loaded.error)
        assertEquals(json, database.notes().get(id)!!.documentJson)
    }

    @Test fun failedMultiImageImportPublishesNoPartialOwnedFiles() = runBlocking {
        val source = fixture("valid.png", 0xff22c55e.toInt())
        val invalid = File(directory, "invalid.txt").apply { writeText("not an image") }
        assertTrue(runCatching { store.import(1, listOf(Uri.fromFile(source), Uri.fromFile(invalid))) }.isFailure)
        assertEquals(0, File(directory, "note_images").listFiles()?.size ?: 0)
    }

    @Test fun failedTransactionRetainsDraftAndCorrectedContentCanBeRetried() = runBlocking {
        val id = repository.create()
        val text = NoteBlock(text = "Keep this unsaved text")
        val draft = NoteDraft("Retained", NoteDocument(blocks = listOf(text,
            NoteBlock(kind = BlockKind.IMAGE, imageId = "missing-row"), NoteBlock())), clock.millis())
        repository.enqueue(id, draft)
        assertTrue(repository.flush(id).isFailure)
        assertEquals(draft, repository.pendingDraft(id))
        assertTrue(repository.saveState(id).value is NoteRepository.SaveState.Error)
        assertEquals("", database.notes().get(id)!!.title)
        val corrected = draft.copy(document = NoteDocumentEditor.removeImage(draft.document, "missing-row"))
        repository.enqueue(id, corrected)
        assertTrue(repository.flush(id).isSuccess)
        assertEquals("Keep this unsaved text\n", repository.observeNote(id).first()!!.document!!.plainText())
        assertEquals(NoteRepository.SaveState.Saved, repository.saveState(id).value)
    }

    private fun fixture(name: String, color: Int): File {
        val target = File(directory, name)
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        target.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        return target
    }
}
