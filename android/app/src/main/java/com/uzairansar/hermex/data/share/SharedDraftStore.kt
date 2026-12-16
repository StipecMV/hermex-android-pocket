package com.uzairansar.hermex.data.share

import android.content.Context
import com.uzairansar.hermex.core.network.HermesJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.InputStream

@Serializable
data class SharedDraft(
    val text: String,
    val attachments: List<SharedAttachment> = emptyList(),
    val uris: List<String> = emptyList(),
    val createdAtEpochMillis: Long = System.currentTimeMillis(),
)

@Serializable
data class SharedAttachment(
    val uri: String,
    val displayName: String? = null,
    val mimeType: String? = null,
    val cachedPath: String? = null,
)

internal data class SharedAttachmentSelection(
    val accepted: List<SharedAttachment>,
    val rejected: List<SharedAttachment>,
)

internal object SharedDraftPolicy {
    const val MAXIMUM_SHARED_ATTACHMENT_BYTES = 20L * 1_024 * 1_024
    const val MAXIMUM_SHARED_ATTACHMENT_COUNT = 10

    fun draftText(subject: String?, text: String?): String =
        listOf(subject, text)
            .mapNotNull { value -> value?.trim()?.takeIf(String::isNotEmpty) }
            .distinct()
            .joinToString("\n\n")

    fun acceptsByteCount(byteCount: Long): Boolean =
        byteCount in 1..MAXIMUM_SHARED_ATTACHMENT_BYTES

    /**
     * Appends a review comment block to a draft as its own paragraph, ending in a newline
     * so the next comment or the user's typing starts on a fresh line. Port of iOS
     * `ReviewCommentComposer.appending(_:to:)`.
     */
    fun appendingDraftText(draft: String, markdown: String): String {
        val separator = if (draft.isEmpty()) "" else if (draft.endsWith("\n")) "\n" else "\n\n"
        return draft + separator + markdown + "\n"
    }
}

internal fun selectSharedAttachments(
    attachments: List<SharedAttachment>,
): SharedAttachmentSelection {
    val accepted = mutableListOf<SharedAttachment>()
    val rejected = mutableListOf<SharedAttachment>()

    attachments.forEach { attachment ->
        val cachedPath = attachment.cachedPath?.takeIf { it.isNotBlank() }
        val hasValidSource = if (cachedPath == null) {
            attachment.uri.isNotBlank()
        } else {
            val file = File(cachedPath)
            file.isFile && SharedDraftPolicy.acceptsByteCount(file.length())
        }

        if (hasValidSource && accepted.size < SharedDraftPolicy.MAXIMUM_SHARED_ATTACHMENT_COUNT) {
            accepted += attachment
        } else {
            rejected += attachment
        }
    }

    return SharedAttachmentSelection(accepted = accepted, rejected = rejected)
}

/**
 * A shared attachment's byte stream plus the length its provider already declared.
 *
 * [declaredByteCount] is what `OpenableColumns.SIZE` (or an asset file descriptor's
 * length) reports without opening the payload, so a source that is already known to
 * be empty or over the limit can be rejected before a single byte is read. It is
 * null when the provider cannot answer, and the copy then enforces the limit while
 * streaming. [openStream] is only called when the declared length is acceptable.
 */
internal class SharedAttachmentSource(
    val declaredByteCount: Long?,
    private val openStream: () -> InputStream?,
) {
    fun open(): InputStream? = openStream()
}

/** Copies shared attachment bytes in bounded chunks, never materialising the payload. */
internal const val SHARED_ATTACHMENT_COPY_BUFFER_BYTES = 64 * 1_024

internal fun copyAcceptedSharedAttachment(
    source: SharedAttachmentSource,
    destination: File,
    maximumBytes: Long = SharedDraftPolicy.MAXIMUM_SHARED_ATTACHMENT_BYTES,
): Long? {
    // Matches iOS 112ca1c6: a size the provider reports before the payload is readable
    // rejects the item without reading it, so an oversized share never touches the disk
    // cache and never sits in memory on the way to rejection.
    source.declaredByteCount?.let { declared ->
        if (!SharedDraftPolicy.acceptsByteCount(declared)) return null
    }
    val input = runCatching { source.open() }.getOrNull() ?: return null
    return input.use { copyAcceptedSharedAttachment(it, destination, maximumBytes) }
}

internal fun copyAcceptedSharedAttachment(
    input: InputStream,
    destination: File,
    maximumBytes: Long = SharedDraftPolicy.MAXIMUM_SHARED_ATTACHMENT_BYTES,
): Long? {
    var accepted = false
    return try {
        var totalBytes = 0L
        destination.parentFile?.mkdirs()
        // Fixed-size buffer: memory stays at one chunk regardless of how large the share is,
        // and content:// streams (SAF, Photos) can pause between reads.
        val buffer = ByteArray(SHARED_ATTACHMENT_COPY_BUFFER_BYTES)
        destination.outputStream().buffered(SHARED_ATTACHMENT_COPY_BUFFER_BYTES).use { output ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) continue

                totalBytes += count
                if (totalBytes > maximumBytes) return null
                output.write(buffer, 0, count)
            }
        }

        if (totalBytes <= 0L) return null
        accepted = true
        totalBytes
    } catch (_: Exception) {
        null
    } finally {
        if (!accepted) runCatching { destination.delete() }
    }
}

internal fun deleteSharedAttachmentCaches(
    attachments: Iterable<SharedAttachment>,
    cacheDirectory: File,
) {
    val canonicalCacheDirectory = runCatching { cacheDirectory.canonicalFile }.getOrNull() ?: return
    val cachePathPrefix = canonicalCacheDirectory.path + File.separator

    attachments.forEach { attachment ->
        val file = attachment.cachedPath
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?: return@forEach
        val canonicalFile = runCatching { file.canonicalFile }.getOrNull() ?: return@forEach
        if (canonicalFile.isFile && canonicalFile.path.startsWith(cachePathPrefix)) {
            runCatching { canonicalFile.delete() }
        }
    }
}

class SharedDraftStore(
    context: Context,
    preferencesName: String = "hermex_share",
) {
    private val preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    private val cacheDirectory = context.cacheDir

    fun savePendingDraft(text: String, attachments: List<SharedAttachment>): Boolean = synchronized(STORE_LOCK) {
        val attachmentSelection = selectSharedAttachments(attachments)
        deleteSharedAttachmentCaches(attachmentSelection.rejected, cacheDirectory)

        val trimmedText = text.trim()
        val previousDraft = loadPendingDraft(removeAfterLoad = false)
        val createdAtEpochMillis = maxOf(
            System.currentTimeMillis(),
            (previousDraft?.createdAtEpochMillis ?: Long.MIN_VALUE).let { previous ->
                if (previous == Long.MAX_VALUE) Long.MAX_VALUE else previous + 1
            },
        )
        if (trimmedText.isBlank() && attachmentSelection.accepted.isEmpty()) {
            if (preferences.edit().remove(KEY).commit()) {
                deleteSharedAttachmentCaches(previousDraft?.attachments.orEmpty(), cacheDirectory)
            }
            return@synchronized false
        }

        val encodedDraft = HermesJson.encodeToString(
            SharedDraft(
                text = trimmedText,
                attachments = attachmentSelection.accepted,
                uris = attachmentSelection.accepted.map { it.uri },
                createdAtEpochMillis = createdAtEpochMillis,
            ),
        )
        val saved = preferences.edit()
            .putString(KEY, encodedDraft)
            .commit()
        if (!saved) {
            deleteSharedAttachmentCaches(attachmentSelection.accepted, cacheDirectory)
            return@synchronized false
        }

        val retainedPaths = attachmentSelection.accepted.mapNotNull { it.cachedPath }.toSet()
        deleteSharedAttachmentCaches(
            previousDraft?.attachments.orEmpty().filterNot { it.cachedPath in retainedPaths },
            cacheDirectory,
        )
        true
    }

    fun loadPendingDraft(removeAfterLoad: Boolean = true): SharedDraft? = synchronized(STORE_LOCK) {
        val value = preferences.getString(KEY, null) ?: return@synchronized null
        val draft = runCatching { HermesJson.decodeFromString<SharedDraft>(value) }.getOrNull()
        if (draft == null) {
            preferences.edit().remove(KEY).apply()
            return@synchronized null
        }
        if (removeAfterLoad && !preferences.edit().remove(KEY).commit()) return@synchronized null
        draft
    }

    fun commitImportedDraft(
        expectedCreatedAtEpochMillis: Long,
        remainingAttachments: List<SharedAttachment>,
    ): Boolean = synchronized(STORE_LOCK) {
        val current = loadPendingDraft(removeAfterLoad = false) ?: return@synchronized true
        if (current.createdAtEpochMillis != expectedCreatedAtEpochMillis) return@synchronized false

        val selection = selectSharedAttachments(remainingAttachments)
        val replacement = selection.accepted.takeIf { it.isNotEmpty() }?.let { attachments ->
            HermesJson.encodeToString(
                SharedDraft(
                    text = "",
                    attachments = attachments,
                    uris = attachments.map { it.uri },
                    createdAtEpochMillis = maxOf(
                        System.currentTimeMillis(),
                        if (current.createdAtEpochMillis == Long.MAX_VALUE) Long.MAX_VALUE else current.createdAtEpochMillis + 1,
                    ),
                ),
            )
        }
        val editor = preferences.edit()
        if (replacement == null) editor.remove(KEY) else editor.putString(KEY, replacement)
        if (!editor.commit()) return@synchronized false

        val retainedPaths = selection.accepted.mapNotNull { it.cachedPath }.toSet()
        deleteSharedAttachmentCaches(
            current.attachments.filterNot { it.cachedPath in retainedPaths } + selection.rejected,
            cacheDirectory,
        )
        true
    }

    fun hasPendingDraft(): Boolean = loadPendingDraft(removeAfterLoad = false) != null

    /**
     * Appends a review comment's Markdown to the pending chat-draft handoff. Git and
     * workspace source surfaces live on their own routes, apart from the chat's live
     * composer, so they leave the comment here for [ChatRoute] to fold into the draft
     * when the chat resumes; iOS's in-memory reviewCommentHook updates draftMessage directly.
     */
    fun appendReviewCommentDraft(markdown: String): Boolean = synchronized(STORE_LOCK) {
        if (markdown.isBlank()) return@synchronized false
        val existing = preferences.getString(KEY_REVIEW_COMMENT, null).orEmpty()
        val combined = SharedDraftPolicy.appendingDraftText(existing, markdown)
        preferences.edit().putString(KEY_REVIEW_COMMENT, combined).commit()
    }

    fun loadPendingReviewCommentDraft(removeAfterLoad: Boolean = true): String? = synchronized(STORE_LOCK) {
        val value = preferences.getString(KEY_REVIEW_COMMENT, null) ?: return@synchronized null
        if (value.isBlank()) {
            preferences.edit().remove(KEY_REVIEW_COMMENT).apply()
            return@synchronized null
        }
        if (removeAfterLoad && !preferences.edit().remove(KEY_REVIEW_COMMENT).commit()) {
            return@synchronized null
        }
        value
    }

    fun hasPendingReviewCommentDraft(): Boolean =
        loadPendingReviewCommentDraft(removeAfterLoad = false) != null

    companion object {
        private const val KEY = "pending_share_draft"
        private const val KEY_REVIEW_COMMENT = "pending_review_comment_draft"
        private val STORE_LOCK = Any()
    }
}
