package com.uzairansar.hermex.data.transport

import com.uzairansar.hermex.transport.HermesMethod
import com.uzairansar.hermex.transport.HermesServerFrame
import com.uzairansar.hermex.ui.chat.AttachmentAttachPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The transport seam of issue #5: `file.attach` puts exactly the chat's `path` + `mime` map on
 * the socket, and the host's 4001 refusal comes back as [FileAttachReply.Refused].
 */
class HostChatSessionFileAttachTest {

    private fun harness(
        answer: (String, Long) -> HermesServerFrame? = { method, id ->
            if (method == HermesMethod.FileAttach) HermesServerFrame.Response(id, buildJsonObject { put("ok", true) })
            else null
        },
    ): Triple<FakeChatHostTransport, HostChatSession, CoroutineScope> {
        val transport = FakeChatHostTransport().apply { this.answer = answer }
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        val session = HostChatSession(transport, scope, retryDelay = {})
        return Triple(transport, session, scope)
    }

    @Test
    fun attachSendsExactlyPathAndMimeAndReportsAcceptance() = runTest {
        val (transport, session, scope) = harness()
        try {
            scope.launch { session.open("session-1", "personal") }
            transport.ready()
            val params: JsonObject = AttachmentAttachPolicy.params("/tmp/report.pdf", "application/pdf")!!

            val reply = session.fileAttach(params)

            assertEquals(FileAttachReply.Accepted(), reply)
            val sent = transport.sentOf(HermesMethod.FileAttach) ?: error("file.attach was not written")
            assertEquals(setOf("path", "mime"), sent.params.keys)
            assertEquals("/tmp/report.pdf", sent.params.getValue("path").jsonPrimitive.content)
            assertEquals("application/pdf", sent.params.getValue("mime").jsonPrimitive.content)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aRefusedAttachSurfacesTheHostsCode() = runTest {
        val (transport, session, scope) = harness { method, id ->
            if (method == HermesMethod.FileAttach) {
                HermesServerFrame.Failure(
                    id = id,
                    error = buildJsonObject {
                        put("code", AttachmentAttachPolicy.REFUSED_CODE)
                        put("message", "file.attach takes path and mime only")
                    },
                )
            } else {
                null
            }
        }
        try {
            scope.launch { session.open("session-1", "personal") }
            transport.ready()

            val reply = session.fileAttach(AttachmentAttachPolicy.params("/tmp/report.pdf", "application/pdf")!!)

            assertEquals(FileAttachReply.Refused(4001, "file.attach takes path and mime only"), reply)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun withoutAnAttachedSessionNothingIsWritten() = runTest {
        val (transport, session, scope) = harness()
        try {
            val reply = session.fileAttach(AttachmentAttachPolicy.params("/tmp/report.pdf", "application/pdf")!!)

            assertEquals(FileAttachReply.Unavailable, reply)
            assertEquals(emptyList<String>(), transport.methods())
        } finally {
            scope.cancel()
        }
    }
}
