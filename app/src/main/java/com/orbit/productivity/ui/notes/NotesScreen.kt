package com.orbit.productivity.ui.notes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.orbit.productivity.AppContainer
import com.orbit.productivity.data.entity.NoteEntity
import com.orbit.productivity.domain.model.NotesSort
import com.orbit.productivity.ui.components.*

@Composable
fun NotesScreen(container: AppContainer, onOpenNote: (Long) -> Unit) {
    val vm: NotesViewModel = viewModel(factory = viewModelFactory { initializer { NotesViewModel(container.notes, container.preferences, createSavedStateHandle()) } })
    val notes by vm.notes.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val archived by vm.archived.collectAsStateWithLifecycle()
    val sort by vm.sort.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var sortMenu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<NoteEntity?>(null) }
    val create = { vm.create(onOpenNote) }
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), floatingActionButton = {
        FloatingActionButton(onClick = create, shape = RoundedCornerShape(16.dp)) { Icon(Icons.Default.Add, "New Note") }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(value = query, onValueChange = vm::search, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                placeholder = { Text("Search notes") }, singleLine = true, leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { vm.search("") }) { Icon(Icons.Default.Close, "Clear search") } })
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !archived, onClick = { vm.viewArchive(false) }, label = { Text("Active") })
                FilterChip(selected = archived, onClick = { vm.viewArchive(true) }, label = { Text("Archived") })
                Spacer(Modifier.weight(1f))
                Box {
                    IconButton(onClick = { sortMenu = true }) { Icon(Icons.Default.Sort, "Sort notes") }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        for ((value, label) in listOf(NotesSort.MODIFIED to "Last modified", NotesSort.CREATED to "Creation date", NotesSort.ALPHABETICAL to "Alphabetical")) {
                            DropdownMenuItem(text = { Text(label) }, onClick = { vm.sort(value); sortMenu = false },
                                trailingIcon = { if (sort == value) Icon(Icons.Default.Check, "Selected") })
                        }
                    }
                }
            }
            ErrorMessage(error)
            val rows = notes
            if (rows == null) Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else if (rows.isEmpty()) {
                when {
                    error != null -> EmptyState("Notes unavailable", "Your saved notes have not been changed.", "Retry", vm::retry)
                    query.isNotEmpty() -> EmptyState("No matching notes", "Try a different search${if (archived) " in Archived" else ""}.")
                    archived -> EmptyState("No archived notes", "Archived notes remain here until you restore or delete them.")
                    else -> EmptyState("No notes yet", "Keep your ideas and information in one place.", "New Note", create)
                }
            } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(rows, key = { it.id }) { note ->
                    NoteCard(note, onOpen = { onOpenNote(note.id) }, onPin = { vm.pin(note) }, onArchive = { vm.archive(note) }, onDelete = { deleting = note })
                }
            }
        }
    }
    deleting?.let { note -> ConfirmDelete("Delete note?", "This permanently deletes ${note.title.ifBlank { "Untitled" }} and its images.",
        onDismiss = { deleting = null }, onConfirm = { vm.delete(note); deleting = null }) }
}

@Composable
private fun NoteCard(note: NoteEntity, onOpen: () -> Unit, onPin: () -> Unit, onArchive: () -> Unit, onDelete: () -> Unit) {
    var menu by rememberSaveable(note.id) { mutableStateOf(false) }
    ProductivityCard(Modifier.clickable(onClickLabel = "Open note", onClick = onOpen)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (note.pinned) { Icon(Icons.Default.PushPin, "Pinned", modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
            Text(note.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.titleLarge, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Note actions") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(if (note.pinned) "Unpin" else "Pin") }, onClick = { menu = false; onPin() })
                    DropdownMenuItem(text = { Text(if (note.archived) "Restore" else "Archive") }, onClick = { menu = false; onArchive() })
                    DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; onDelete() })
                }
            }
        }
        if (note.plainText.isNotBlank()) Text(note.plainText, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Edited ${timestampLabel(note.updatedAt)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
