package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.UploadResponse
import kotlinx.serialization.Serializable
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID

/**
 * A staged composer attachment kept with its draft (iOS 2.2.0 `1a9f409b`, #31 / #298).
 *
 * The durable, app-owned copy named by [fileName] is the only sound restore source: host
 * uploads live in a per-session inbox the server deletes with the session, so the persisted
 * [UploadResponse.path] is a reference that can die while the draft outlives it. [fileName]
 * is null when no copy could be written (a pre-`1a9f409b` record, or an adoption that failed),
 * which degrades the record to what the composer can still show.
 */
@Serializable
internal data class PersistedDraftAttachment(
    val upload: UploadResponse,
    val fileName: String? = null,
    /** Set when the last restore pass could not re-upload it; a later open retries. */
    val awaitingRestore: Boolean = false,
)

/** Why a draft attachment's durable copy could not be read — and so whether it is worth keeping. */
internal enum class DraftAttachmentCopyState {
    /** The copy is there and readable; its record can be re-uploaded. */
    Readable,

    /** The copy is gone, or its recorded name can never resolve. The record is unrecoverable. */
    Missing,

    /**
     * The copy may still be there; this read just did not succeed (transient I/O, a locked
     * volume). The record is kept and retried on a later open.
     */
    Unreadable,
}

/**
 * Durable copies of staged composer attachments, one plain file per record.
 *
 * Every read and delete rejects a name that is not a plain file name, so a corrupted draft
 * document cannot point outside the directory. The same generated-name format is what the
 * store writes, so a name that came from anywhere else is treated as unrecoverable.
 */
internal class ComposerDraftAttachmentStore(private val directory: File) {

    /** Classifies the copy recorded as [named]; never touches the network. */
    fun read(named: String?): DraftAttachmentCopyState {
        val file = file(named) ?: return DraftAttachmentCopyState.Missing
        if (!file.exists() || !file.isFile) return DraftAttachmentCopyState.Missing
        return try {
            FileInputStream(file).use { stream -> stream.read() }
            DraftAttachmentCopyState.Readable
        } catch (error: FileNotFoundException) {
            DraftAttachmentCopyState.Missing
        } catch (error: IOException) {
            DraftAttachmentCopyState.Unreadable
        } catch (error: SecurityException) {
            DraftAttachmentCopyState.Unreadable
        }
    }

    /** The copy's file, or null when [named] is not a plain file name. */
    fun file(named: String?): File? {
        val name = named?.trim().orEmpty()
        if (!isPlainFileName(name)) return null
        return File(directory, name)
    }

    /**
     * Moves [source] into the store, returning the generated file name the record keeps.
     * Null when the copy could not be written — the caller keeps the record metadata-only.
     */
    fun adopt(source: File, suggestedName: String?): String? = try {
        if (!source.isFile) {
            null
        } else {
            directory.mkdirs()
            val name = generatedFileName(suggestedName ?: source.name)
            val target = File(directory, name)
            if (source.renameTo(target)) {
                name
            } else {
                source.copyTo(target, overwrite = true)
                source.delete()
                name
            }
        }
    } catch (error: IOException) {
        null
    } catch (error: SecurityException) {
        null
    }

    /** Deletes one copy. Idempotent, and silent for a name that can never resolve. */
    fun delete(named: String?) {
        val file = file(named) ?: return
        runCatching { file.delete() }
    }

    /**
     * Deletes copies no record references and that are older than [ORPHAN_MAX_AGE_MILLIS].
     * The age grace keeps a copy whose owning record write is still in flight from being
     * collected, exactly like the iOS sweep.
     */
    fun sweep(keeping: Set<String>, nowMillis: Long = System.currentTimeMillis()) {
        val files = directory.listFiles() ?: return
        files.forEach { file ->
            if (!file.isFile) return@forEach
            if (!isOrphanCandidate(file.name, keeping, file.lastModified(), nowMillis)) return@forEach
            runCatching { file.delete() }
        }
    }

    companion object {
        /** Application-private directory name under `filesDir`. */
        const val DIRECTORY_NAME: String = "composer-drafts"

        const val ORPHAN_MAX_AGE_MILLIS: Long = 7L * 24 * 60 * 60 * 1000

        /** Whether [name] is a plain file name: no separators, no traversal, no NUL. */
        fun isPlainFileName(name: String?): Boolean =
            !name.isNullOrBlank() &&
                name == name.trim() &&
                name != "." &&
                name != ".." &&
                name.none { it == '/' || it == '\\' || it == '\u0000' }

        /** A generated, sanitized name: one UUID prefix plus the last path component. */
        fun generatedFileName(suggested: String?): String {
            val lastComponent = suggested
                ?.substringAfterLast('/')
                ?.substringAfterLast('\\')
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it != "." && it != ".." && !it.contains('\u0000') }
                ?: "attachment"
            return "${UUID.randomUUID()}-$lastComponent"
        }

        fun isOrphanCandidate(
            name: String,
            referenced: Set<String>,
            lastModifiedMillis: Long,
            nowMillis: Long,
        ): Boolean = name !in referenced && nowMillis - lastModifiedMillis >= ORPHAN_MAX_AGE_MILLIS
    }
}

/**
 * A staged local text file previewed from its draft copy (iOS `StagedPasteText`,
 * `ChatAttachmentPreviewView.swift`, #1889): at most [EDITABLE_BYTES] bytes, backed off to a
 * UTF-8 character boundary, with [isWhole] false when the file is longer. Bytes that are not
 * UTF-8 prefix text yield null.
 */
internal data class StagedPasteText(
    val text: String,
    val totalBytes: Int,
    val isWhole: Boolean,
) {
    companion object {
        const val EDITABLE_BYTES: Int = 256_000

        fun from(data: ByteArray): StagedPasteText? {
            var end = minOf(data.size, EDITABLE_BYTES)
            while (end > 0 && end < data.size && (data[end].toInt() and 0xC0) == 0x80) end -= 1
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val text = runCatching { decoder.decode(ByteBuffer.wrap(data, 0, end)).toString() }
                .getOrNull() ?: return null
            return StagedPasteText(text = text, totalBytes = data.size, isWhole = end == data.size)
        }
    }
}

/**
 * The draft-attachment rules that do not need a file system: the record key that keeps a
 * composer attachment and its draft record reconcilable, and the single banner copy.
 */
internal object DraftAttachmentRestorePolicy {

    /** Identity of a staged attachment across a re-upload that changes its server path. */
    fun attachmentKey(upload: UploadResponse): String = listOf(
        upload.path.orEmpty(),
        upload.filename.orEmpty(),
        upload.mime.orEmpty(),
        upload.size?.toString().orEmpty(),
    ).joinToString("\u0000")

    /**
     * The restore banner, or null when everything came back. One number per sentence, so the
     * copy reads correctly without hand-rolled plural branching (iOS uses catalog variations).
     */
    fun notice(retriedCount: Int, droppedCount: Int): String? = when {
        retriedCount > 0 && droppedCount == 0 ->
            "Couldn't restore $retriedCount saved attachment(s) yet. They're still saved in this draft."
        retriedCount == 0 && droppedCount > 0 ->
            "$droppedCount saved attachment(s) are no longer available and were removed from this draft."
        retriedCount > 0 ->
            "Some saved attachments couldn't be restored. Check this draft's attachments before sending."
        else -> null
    }
}
