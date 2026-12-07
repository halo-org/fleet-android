package org.halo.fleet.ui.skills

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.FileWrite
import org.halo.fleet.form.preview
import org.halo.fleet.skills.FileContent
import org.halo.fleet.skills.FileEdit
import org.halo.fleet.skills.FilesNotWritten
import org.halo.fleet.skills.PendingFile
import org.halo.fleet.skills.SKILL_FILE
import org.halo.fleet.skills.Skill
import org.halo.fleet.skills.SkillFile
import org.halo.fleet.skills.SkillStore
import org.halo.fleet.skills.SkillSummary
import org.halo.fleet.skills.archiveSkill
import org.halo.fleet.skills.fileContent
import org.halo.fleet.skills.instructions
import org.halo.fleet.skills.readZip
import org.halo.fleet.skills.skillFailure
import org.halo.fleet.skills.skillNamed
import org.halo.fleet.skills.skillTemplate
import org.halo.fleet.ui.conversation.MarkdownBlock
import org.halo.fleet.ui.conversation.parseMarkdown
import org.halo.fleet.ui.roles.PageLoad
import org.halo.fleet.ui.roles.PageCache
import org.halo.fleet.ui.roles.PageLoader
import java.text.Collator

/** Why a skill's page did not load: what it shows is missing, or it failed with Fleet's detail. */
private fun skillLoadError(e: Exception): PageLoad.Failed =
    if (e is ApiError && e.status == 404) PageLoad.Failed(missing = true, detail = null) else PageLoad.Failed(missing = false, skillFailure(e))

/** The skill list's key in a [PageCache]. */
const val SKILLS_PAGE = "skills"

/** Skill [name]'s key in a [PageCache]. */
fun skillPage(name: String) = "skill:$name"

/** The skills, by name, or null when this Fleet stores none. Archives are read on [work]. */
class SkillListModel(
    private val store: SkillStore,
    private val work: CoroutineDispatcher = Dispatchers.Default,
    pages: PageCache? = null,
) : ViewModel() {
    private val loader = PageLoader(viewModelScope, pages = pages, key = SKILLS_PAGE) {
        store.list()?.let { skills ->
            val collator = Collator.getInstance()
            skills.sortedWith { a, b -> collator.compare(a.name, b.name) }
        }
    }

    val state: PageLoad<List<SkillSummary>?> get() = loader.state

    /** What the last import came to, when there is something to say. */
    var alert: String? by mutableStateOf(null)
        private set

    /** How an import is going, while it runs. */
    var importing: String? by mutableStateOf(null)
        private set

    /** The skill an import created, for the screen to open. */
    var imported: String? by mutableStateOf(null)
        private set

    /** **New skill**'s name, while it is asked for. */
    var naming: SkillNaming? by mutableStateOf(null)
        private set

    fun load() = loader.load()

    fun startNaming() {
        naming = SkillNaming(store, viewModelScope)
    }

    fun stopNaming() {
        if (naming?.checking != true) naming = null
    }

    fun importShown() {
        imported = null
    }

    /**
     * Creates a skill from the zip archive [archive] gives, `SKILL.md` first,
     * then its other files in turn. Nothing is written unless the whole
     * archive can be read and Fleet's limits allow it.
     */
    fun import(archive: suspend () -> ByteArray) {
        if (importing != null) return
        alert = null
        importing = ""
        viewModelScope.launch {
            var skill: org.halo.fleet.skills.ArchiveSkill? = null
            try {
                val read = withContext(work) { archiveSkill(readZip(archive())) }
                skill = read
                store.writeFiles(read.name, read.files, create = true) { count ->
                    importing = "Importing ${read.name}: ${count + 1} of ${read.files.size} files…"
                }
                imported = read.name
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val written = (e as? FilesNotWritten)?.written.orEmpty()
                val cause = (e as? FilesNotWritten)?.cause ?: e
                val failed = skill?.files?.getOrNull(written.size)
                val reason = when {
                    failed?.operation != null -> "Could not confirm that ${failed.path} was imported."
                    written.isNotEmpty() -> "Could not import ${failed?.path}. ${skillFailure(cause)}"
                    cause is ApiError && cause.status == 412 && skill != null -> "A skill named ${skill.name} already exists."
                    else -> skillFailure(cause)
                }
                if (written.isNotEmpty()) {
                    alert = "Imported ${written.joinToString(", ")} to ${skill?.name}. $reason"
                    load()
                } else {
                    alert = reason
                }
            } finally {
                importing = null
            }
        }
    }
}

/**
 * Asking for a new skill's name, which must be free. A name that is free
 * goes to [chosen], for the screen to open its `SKILL.md`.
 */
@Stable
class SkillNaming(private val store: SkillStore, private val scope: CoroutineScope) {
    val name = TextFieldState()

    var error: String? by mutableStateOf(null)
        private set

    var checking: Boolean by mutableStateOf(false)
        private set

    var chosen: String? by mutableStateOf(null)
        private set

    fun submit() {
        if (checking) return
        val name = name.text.toString().trim()
        if (!skillNamed(name)) {
            error = "Skill names have up to 64 ASCII letters, digits, - and _."
            return
        }
        checking = true
        error = null
        scope.launch {
            val message = try {
                store.skill(name)
                "A skill named $name already exists."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                when {
                    e is ApiError && e.code == "skill_not_found" -> null
                    e is ApiError && e.status == 404 -> "This Fleet doesn’t store skills."
                    else -> skillFailure(e)
                }
            } finally {
                checking = false
            }
            // A name changed while it was checked is checked again when sent.
            if (this@SkillNaming.name.text.toString().trim() != name) return@launch
            if (message != null) error = message else chosen = name
        }
    }
}

/** A skill as its page shows it. Making one parses its instructions, so do it off the main thread. */
@Immutable
class SkillPage(val skill: Skill, text: String) {
    val instructions: String = instructions(text)
    val blocks: List<MarkdownBlock> = parseMarkdown(instructions, literal = true)
    val preview: String = preview(instructions)

    /** Its files other than `SKILL.md`. */
    val files: List<SkillFile> = skill.files.filter { it.path != SKILL_FILE }
}

/**
 * A skill's page, with its forms: uploading files, adding one, and deleting
 * the skill. Writes outlive the page, but what they come to is said only
 * while it is open.
 */
class SkillPageModel(
    val name: String,
    private val store: SkillStore,
    private val work: CoroutineDispatcher = Dispatchers.Default,
    pages: PageCache? = null,
) : ViewModel() {
    private val loader = PageLoader(viewModelScope, ::skillLoadError, pages, skillPage(name)) {
        coroutineScope {
            val skill = async { store.skill(name) }
            val file = async { store.file(name, SKILL_FILE) }
            val text = (fileContent(file.await().bytes) as? FileContent.Text)?.text.orEmpty()
            val loaded = skill.await()
            withContext(work) { SkillPage(loaded, text) }
        }
    }

    val state: PageLoad<SkillPage> get() = loader.state

    /** What the last write came to, when there is something to say. */
    var alert: String? by mutableStateOf(null)
        private set

    var upload: UploadForm? by mutableStateOf(null)
        private set

    var newFile: NewFileForm? by mutableStateOf(null)
        private set

    val deletion = Deletion(store, viewModelScope)

    /** A file just added, for the screen to open in its editor. */
    var created: String? by mutableStateOf(null)
        private set

    fun load() = loader.load()

    /** Shows the page again with [message] in its alert, after a write changed the skill. */
    fun reload(message: String? = null) {
        alert = message
        loader.load()
    }

    fun startUpload(files: List<PickedFile>) {
        if (files.isNotEmpty()) upload = UploadForm(files)
    }

    /** Closes the upload form, unless it is uploading. Files it uploaded show once it closes. */
    fun stopUpload() {
        val form = upload ?: return
        if (form.busy) return
        upload = null
        if (form.changed) reload()
    }

    fun upload() {
        val form = upload ?: return
        if (form.busy) return
        val rows = form.rows
        if (rows.any { it.path.isBlank() }) {
            form.error = "Enter a path for each file."
            return
        }
        for (row in rows) {
            val path = row.path.trim()
            if (row.file.path != path) {
                row.file.path = path
                row.file.operation = null
            }
        }
        form.busy = true
        form.error = null
        viewModelScope.launch {
            try {
                store.writeFiles(name, rows.map { it.file }) { count -> form.status = "Uploading ${count + 1} of ${rows.size}…" }
                upload = null
                reload()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val written = (e as? FilesNotWritten)?.written.orEmpty()
                form.rows = rows.drop(written.size)
                if (written.isNotEmpty()) form.changed = true
                val failed = rows.getOrNull(written.size)?.file
                val reason = when {
                    failed?.operation != null -> "Could not confirm that ${failed.path} was uploaded. Upload again to retry it."
                    written.isNotEmpty() -> "Could not upload ${failed?.path}. ${skillFailure(e)}"
                    else -> skillFailure(e)
                }
                form.error = if (written.isNotEmpty()) "Uploaded ${written.joinToString(", ")}. $reason" else reason
            } finally {
                form.busy = false
                form.status = null
            }
        }
    }

    fun startNewFile() {
        newFile = NewFileForm()
    }

    fun stopNewFile() {
        if (newFile?.busy != true) newFile = null
    }

    /** Adds an empty file at the form's path, unless the skill has one there, and opens it. */
    fun createFile() {
        val form = newFile ?: return
        if (form.busy) return
        val path = form.path.text.toString().trim()
        if (path.isEmpty()) {
            form.error = "Enter a path."
            return
        }
        if (form.file.path != path) form.file = PendingFile(path) { ByteArray(0) }
        val file = form.file
        form.busy = true
        form.error = null
        viewModelScope.launch {
            try {
                store.createFile(name, file)
                newFile = null
                created = path
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                form.error = if (file.operation == null) {
                    skillFailure(e)
                } else {
                    "Could not confirm that $path was created. Create it again to retry."
                }
            } finally {
                form.busy = false
            }
        }
    }

    fun createdShown() {
        created = null
    }

    /** Deletes the skill at the version its page shows. */
    fun delete() {
        val version = (state as? PageLoad.Loaded)?.value?.skill?.version
        deletion.delete(name, path = null, version, onChanged = ::reload)
    }
}

/** A file picked to upload: its [name], its [size] in bytes, or -1 when unknown, and [content] for its bytes. */
@Immutable
class PickedFile(val name: String, val size: Long, val content: suspend () -> ByteArray)

/** A picked file in the upload form, with the [path] it is uploaded to, its name unless changed. */
@Stable
class UploadRow(val id: Int, val picked: PickedFile) {
    var path: String by mutableStateOf(picked.name)
    val file = PendingFile(picked.name, picked.content)
}

/** Files to upload, each at a path. Files leave the form as they are uploaded. */
@Stable
class UploadForm(files: List<PickedFile>) {
    var rows: List<UploadRow> by mutableStateOf(files.mapIndexed(::UploadRow))
        internal set
    var busy: Boolean by mutableStateOf(false)
        internal set
    var error: String? by mutableStateOf(null)
        internal set
    var status: String? by mutableStateOf(null)
        internal set

    /** Some files were uploaded, so the skill's page shows them once the form closes. */
    var changed: Boolean = false
        internal set
}

/** A path for an empty file. An add whose outcome is unknown is repeated as it was, unless the path changes. */
@Stable
class NewFileForm {
    val path = TextFieldState()
    var busy: Boolean by mutableStateOf(false)
        internal set
    var error: String? by mutableStateOf(null)
        internal set
    internal var file = PendingFile("") { ByteArray(0) }
}

/**
 * Deleting a file or a skill after confirmation. A deletion whose outcome
 * is unknown keeps its key and precondition, to retry it exactly.
 */
@Stable
class Deletion(private val store: SkillStore, private val scope: CoroutineScope) {
    var confirming: Boolean by mutableStateOf(false)
        private set
    var deleting: Boolean by mutableStateOf(false)
        private set
    var message: String? by mutableStateOf(null)
        private set

    /** The deletion sent without a known outcome, kept to be repeated exactly. */
    var operation: FileWrite? by mutableStateOf(null)
        private set

    /** Set once it is deleted, for the screen to leave. */
    var done: Boolean by mutableStateOf(false)
        private set

    fun ask() {
        message = null
        confirming = true
    }

    fun dismiss() {
        if (!deleting) confirming = false
    }

    /**
     * Deletes the file at [path] in skill [name], or the skill when [path]
     * is null, at [version]. A skill that changed since it was loaded is
     * shown again through [onChanged], with a message to check it first.
     */
    fun delete(name: String, path: String?, version: String?, onChanged: (String) -> Unit) {
        if (deleting) return
        deleting = true
        message = null
        scope.launch {
            try {
                val deletion = operation ?: store.deletion(name, path, version)
                operation = deletion
                store.send(deletion)
                operation = null
                confirming = false
                done = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ApiError && e.status < 500) operation = null
                if (e is ApiError && e.status == 412) {
                    confirming = false
                    onChanged("This skill changed since it was loaded. Check ${if (path != null) "the file" else "it"} before deleting it.")
                } else {
                    message = if (operation != null) "Could not confirm the deletion. Retry to confirm it." else skillFailure(e)
                }
            } finally {
                deleting = false
            }
        }
    }
}

/** A file as its page shows it. */
@Immutable
sealed interface FileView {
    val size: Int
    val version: String?

    /** Text in chunks of lines, so that a long file is laid out as it scrolls. */
    data class Text(val chunks: List<String>, override val size: Int, override val version: String?) : FileView

    data class Image(val bitmap: ImageBitmap?, override val size: Int, override val version: String?) : FileView

    /** Neither text nor an image, or [empty]. */
    data class Other(val empty: Boolean, override val size: Int, override val version: String?) : FileView
}

/** Splits [text] into chunks of whole lines. A final line break ends the last line rather than starting another. */
internal fun textChunks(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    val lines = text.removeSuffix("\n").split('\n')
    return lines.chunked(CHUNK_LINES).map { it.joinToString("\n") }
}

private const val CHUNK_LINES = 40

/** A file's page, with **Delete file** for any file but `SKILL.md`. */
class SkillFileModel(
    val name: String,
    val path: String,
    private val store: SkillStore,
    private val decodeImage: (ByteArray) -> ImageBitmap?,
    private val work: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val loader = PageLoader(viewModelScope, ::skillLoadError) {
        val file = store.file(name, path)
        withContext(work) { fileView(file.bytes, file.version, decodeImage) }
    }

    val state: PageLoad<FileView> get() = loader.state

    var alert: String? by mutableStateOf(null)
        private set

    val deletion = Deletion(store, viewModelScope)

    fun load() = loader.load()

    fun delete() {
        val version = (state as? PageLoad.Loaded)?.value?.version
        deletion.delete(name, path, version) { message ->
            alert = message
            loader.load()
        }
    }
}

/** How a file's [bytes] are shown: text, an image, or neither. */
fun fileView(bytes: ByteArray, version: String?, decodeImage: (ByteArray) -> ImageBitmap?): FileView = when (val content = fileContent(bytes)) {
    is FileContent.Text ->
        if (content.text.isEmpty()) FileView.Other(empty = true, 0, version) else FileView.Text(textChunks(content.text), bytes.size, version)
    is FileContent.Image -> FileView.Image(decodeImage(bytes), bytes.size, version)
    FileContent.Other -> FileView.Other(empty = false, bytes.size, version)
}

/** A file open in the editor, with its text as typed. */
@Stable
class SkillEditing(val edit: FileEdit) {
    val initial: String = edit.text
    val text = TextFieldState(initial)

    /** What the last save or reload came to, when there is something to say. */
    var message: String? by mutableStateOf(null)
        internal set

    val changed: Boolean get() = !text.text.contentEquals(initial)
}

/**
 * The editor of the file at [path] in skill [name], or of a new skill's
 * `SKILL.md` when [create].
 */
class SkillEditorModel(
    private val name: String,
    private val path: String,
    private val create: Boolean,
    private val store: SkillStore,
) : ViewModel() {
    private val loader = PageLoader(viewModelScope, ::skillLoadError) {
        if (create) {
            SkillEditing(FileEdit(name, path, skillTemplate(name), version = null, create = true, store))
        } else {
            val file = store.file(name, path)
            (fileContent(file.bytes) as? FileContent.Text)?.let { SkillEditing(FileEdit(name, path, it.text, file.version, create = false, store)) }
        }
    }

    /** The file as it is edited, or null when it is not text and cannot be. */
    val state: PageLoad<SkillEditing?> get() = loader.state

    /** Set once the editor is done, for the screen to leave it. */
    var exit: EditorExit? by mutableStateOf(null)
        private set

    private val editing: SkillEditing? get() = (state as? PageLoad.Loaded)?.value

    init {
        loader.load()
    }

    fun retry() = loader.load()

    fun save() {
        val editing = editing ?: return
        val edit = editing.edit
        if (edit.saving || edit.conflict) return
        edit.text = editing.text.text.toString()
        edit.saving = true
        editing.message = null
        viewModelScope.launch {
            val message = try {
                edit.save()
                exit = EditorExit.Saved
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                when {
                    e is ApiError && e.status == 412 && edit.conflict -> {
                        edit.saving = false
                        loadCurrent()
                        return@launch
                    }
                    e is ApiError && e.status == 412 -> "A skill named $name already exists."
                    edit.operation != null -> "Could not confirm the save. Your changes are kept. Retry to confirm it."
                    else -> skillFailure(e)
                }
            } finally {
                edit.saving = false
            }
            editing.message = message
        }
    }

    /** **Load current version**, after the skill changed elsewhere. */
    fun reload() {
        viewModelScope.launch { loadCurrent() }
    }

    private suspend fun loadCurrent() {
        val editing = editing ?: return
        val edit = editing.edit
        edit.saving = true
        val message = try {
            edit.refresh()
            "This skill changed while you were editing. Your changes are kept. Save again to replace the file, or cancel to keep the current version."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is ApiError && e.status == 404) {
                "This skill was deleted while you were editing."
            } else {
                "Could not load the current skill. Your changes are kept. Load it before saving again."
            }
        } finally {
            edit.saving = false
        }
        editing.message = message
    }

    fun discard() {
        exit = EditorExit.Discarded
    }
}

/** How the editor closed. */
enum class EditorExit { Saved, Discarded }
