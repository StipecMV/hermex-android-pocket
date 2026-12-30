package com.uzairansar.hermex.ui.bots

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.uzairansar.hermex.ui.localization.localizedString
import com.uzairansar.hermex.ui.localization.localizedStringFormat

/**
 * The request blocking a bot, rendered in the transcript where its work stopped, so the
 * command sits under the tool row that asked for it (iOS `BotPendingRequestCard`, commit
 * `a3bfd683`).
 *
 * Only the Desktop-task body has no input, because its answer is data the Desktop
 * renderer holds. Everything else — approvals, questions, sudo, secret and vault prompts —
 * is answered from here. [isEnabled] false is a resolved, expired or in-flight request: the
 * card stays readable and stops acting.
 */
@Composable
fun BotPendingRequestCard(
    request: BotPendingRequest,
    /** Which bot on which connection is asking, so two hosts never share an anonymous card. */
    identity: String,
    isEnabled: Boolean,
    /** Stop is gated separately: a Desktop-only request is never answerable, but Stop is ours. */
    canStop: Boolean,
    isAnswering: Boolean,
    resolution: BotRequestResolution?,
    onApprove: (BotApprovalRequest.Choice) -> Unit,
    onAnswer: (List<BotQuestionAnswer>) -> Unit,
    onSkip: () -> Unit,
    /** Sends a typed sudo password or secret. Empty is the host's skip. */
    onCredential: (String) -> Unit,
    onStop: () -> Unit,
    /** The chat card asks before a sandbox target gets a permanent Allow; rooms don't. */
    confirmTargetAlways: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 560.dp)
            .testTag("bot_pending_request"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (request) {
                is BotPendingRequest.Approval -> BotApprovalBody(
                    approval = request.approval,
                    identity = identity,
                    isEnabled = isEnabled && !isAnswering,
                    onApprove = onApprove,
                    confirmTargetAlways = confirmTargetAlways,
                )

                is BotPendingRequest.Question -> BotQuestionBody(
                    question = request.question,
                    identity = identity,
                    isEnabled = isEnabled && !isAnswering,
                    isAnswering = isAnswering,
                    onAnswer = onAnswer,
                    onSkip = onSkip,
                )

                is BotPendingRequest.Credential -> BotCredentialBody(
                    credential = request.credential,
                    identity = identity,
                    isEnabled = isEnabled && !isAnswering,
                    isAnswering = isAnswering,
                    onCredential = onCredential,
                    onSkip = onSkip,
                )

                is BotPendingRequest.DesktopTask -> BotDesktopTaskBody(
                    task = request.task,
                    identity = identity,
                    canStop = canStop,
                    onStop = onStop,
                )

                // A connection operation is an event plus an RPC (`connection.respond`), not a
                // server request: nothing produces one for this card today, and its rows are
                // answered by the connection surface #225 owns (iOS
                // `HermesConnectionRequestBody`). The model is complete so that surface can
                // render it without reshaping the type.
                is BotPendingRequest.Connection -> Unit
            }
            resolution?.let { verdict ->
                Text(
                    localizedString(verdict.message),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (verdict.outcome == BotRequestResolution.Outcome.Answered) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
        }
    }
}

@Composable
private fun BotApprovalBody(
    approval: BotApprovalRequest,
    identity: String,
    isEnabled: Boolean,
    onApprove: (BotApprovalRequest.Choice) -> Unit,
    confirmTargetAlways: Boolean,
) {
    var confirmingAlways by remember(approval.requestId) { mutableStateOf(false) }
    val approvalTitle = approval.target?.let { target -> localizedString(target.title) }
        ?: localizedString("Approval required")
    BotRequestHeader(approvalTitle, identity)
    if (approval.target != null) {
        ApprovalTargetDetails(
            target = approval.target,
            risk = approval.risk,
            offersOnce = approval.choices.contains(BotApprovalRequest.Choice.Once),
        )
    } else {
        approval.consequence?.let { consequence ->
            Text(localizedString(consequence), style = MaterialTheme.typography.bodyMedium)
        }
        approval.command?.let { command ->
            // Horizontally scrollable, so a long command is readable in full before approval.
            Text(
                command,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("bot_request_command"),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
    }
    // What Allow session and Always allow cover, absent when neither is offered (iOS
    // `BotPendingRequestCard.swift:145-150`) and never for a sandbox target.
    approval.scopeLine?.let { scope ->
        Text(
            localizedStringFormat(scope.template, *scope.arguments.toTypedArray()),
            modifier = Modifier.testTag("bot_approval_scope"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (confirmingAlways) {
        val target = approval.target
        if (target != null) {
            AlertDialog(
                onDismissRequest = { confirmingAlways = false },
                title = { Text(localizedString(target.alwaysTitle)) },
                text = { Text(localizedString(BotApprovalRequest.Target.ALWAYS_CONSEQUENCE)) },
                confirmButton = {
                    TextButton(onClick = {
                        confirmingAlways = false
                        onApprove(BotApprovalRequest.Choice.Always)
                    }) { Text(localizedString("Always allow")) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmingAlways = false }) { Text(localizedString("Cancel")) }
                },
            )
        }
    }
    // Two per row, in the host's order, so Allow once and Deny stay reachable without the
    // layout changing when a choice is withheld.
    approval.choices.chunked(2).forEach { rowChoices ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            rowChoices.forEach { choice ->
                val label = localizedString(choiceLabel(choice, approval.target))
                val onClick = {
                    if (confirmTargetAlways && approval.target != null && choice == BotApprovalRequest.Choice.Always) {
                        confirmingAlways = true
                    } else {
                        onApprove(choice)
                    }
                }
                when (choice) {
                    BotApprovalRequest.Choice.Once -> Button(
                        onClick = onClick,
                        enabled = isEnabled,
                        modifier = Modifier.weight(1f).testTag("bot_approval_once"),
                    ) { Text(label) }

                    BotApprovalRequest.Choice.Deny -> OutlinedButton(
                        onClick = onClick,
                        enabled = isEnabled,
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        modifier = Modifier.weight(1f).testTag("bot_approval_deny"),
                    ) { Text(label) }

                    else -> FilledTonalButton(
                        onClick = onClick,
                        enabled = isEnabled,
                        modifier = Modifier.weight(1f).testTag("bot_approval_${choice.wire}"),
                    ) { Text(label) }
                }
            }
            if (rowChoices.size == 1) {
                // Keep a lone button at half width instead of stretching it.
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun BotQuestionBody(
    question: BotQuestionRequest,
    identity: String,
    isEnabled: Boolean,
    isAnswering: Boolean,
    onAnswer: (List<BotQuestionAnswer>) -> Unit,
    onSkip: () -> Unit,
) {
    val count = question.questions.size
    BotRequestHeader(
        title = if (count > 1) {
            localizedStringFormat("%lld questions", count)
        } else {
            localizedString("Clarification Required")
        },
        identity = if (count > 1) {
            localizedStringFormat("%lld still to answer · %@", question.unansweredCount, identity)
        } else {
            identity
        },
    )
    // Choice ids picked per question, and the free text typed for it, keyed by the host's
    // qid (the single-question shape has none and shares one key).
    val picked = remember(question.requestId) { mutableStateMapOf<String, Set<Int>>() }
    val typed = remember(question.requestId) { mutableStateMapOf<String, String>() }
    val single = question.questions.firstOrNull()
    // One tap is the whole answer only for a single single-select question.
    val submitsOnTap = !question.isBatch && single?.allowsMultipleChoices == false
    val unanswered = question.questions.filter { !it.isAnswered }
    val hasAnswer = unanswered.isNotEmpty() && unanswered.all { item ->
        picked[item.key()].orEmpty().isNotEmpty() || typed[item.key()].orEmpty().isNotBlank()
    }
    val canSubmit = isEnabled && !isAnswering && hasAnswer

    question.questions.forEach { item ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(localizedString(item.prompt), style = MaterialTheme.typography.bodyMedium)
            val locked = item.lockedAnswer
            if (locked != null) {
                Text(
                    localizedStringFormat("Already answered: %@", locked),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                item.choices.forEach { choice ->
                    val isPicked = picked[item.key()].orEmpty().contains(choice.id)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = isEnabled) {
                                if (submitsOnTap) {
                                    onAnswer(listOf(BotQuestionAnswer(item.wireId, choice.wireLabel)))
                                } else {
                                    toggle(picked, item, choice)
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!submitsOnTap) {
                            if (item.allowsMultipleChoices) {
                                Checkbox(checked = isPicked, onCheckedChange = null, enabled = isEnabled)
                            } else {
                                RadioButton(selected = isPicked, onClick = null, enabled = isEnabled)
                            }
                        }
                        // #678: the label gives way to the "Recommended" tag — unweighted it took
                        // the whole width and squeezed the tag into a one-letter column.
                        Text(
                            localizedString(choice.label),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (choice.isRecommended) {
                            Text(
                                localizedString("Recommended"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = typed[item.key()].orEmpty(),
                    onValueChange = { typed[item.key()] = it },
                    modifier = Modifier.fillMaxWidth().testTag("bot_question_response"),
                    enabled = isEnabled,
                    placeholder = { Text(localizedString("Type a response")) },
                    singleLine = false,
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    // #678: the keyboard's Send answers a typed response when tapping a choice
                    // is not the only path (it never was for the field).
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (submitsOnTap && isEnabled && !isAnswering) {
                                val typedAnswer = typed[item.key()].orEmpty()
                                if (typedAnswer.isNotBlank()) onAnswer(answers(question, picked, typed))
                            }
                        },
                    ),
                )
            }
        }
    }
    // #678: a lone single-select question answers on a tap of a choice, so the old card showed
    // no Send at all — yet it still offered the free-text field, and a typed answer (an "Other"
    // reply, or a steer when the choices do not fit) could not be sent from anywhere. The field
    // gets a Send of its own whenever something is typed.
    val typedAnswerReady = question.questions.any { item ->
        !item.isAnswered && typed[item.key()].orEmpty().isNotBlank()
    }
    // #696: iOS keeps Skip on the question card always (BotPendingRequestCard.swift:243-251);
    // Android hid it together with the Send row, so a tap-to-answer question had no way out
    // without answering. Send keeps the #678 policy, Skip is unconditional.
    val buttons = questionCardButtons(submitsOnTap, typedAnswerReady)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (buttons.showSend) {
            Button(
                onClick = { onAnswer(answers(question, picked, typed)) },
                enabled = canSubmit,
                modifier = Modifier.weight(1f).testTag("bot_question_send"),
            ) {
                // Catalog keys picked by name, never an inline expression (#678).
                val sendLabel = if (submitsOnTap) "Send answer" else "Send answers"
                Text(localizedString(sendLabel))
            }
        }
        if (buttons.showSkip) {
            OutlinedButton(
                onClick = onSkip,
                enabled = isEnabled && !isAnswering,
                modifier = Modifier.weight(1f).testTag("bot_question_skip"),
            ) { Text(localizedString("Skip")) }
        }
    }
}

/** Which action buttons a question card shows (#696): Send per #678, Skip always (iOS). */
internal data class QuestionCardButtons(val showSend: Boolean, val showSkip: Boolean)

internal fun questionCardButtons(submitsOnTap: Boolean, typedAnswerReady: Boolean): QuestionCardButtons =
    QuestionCardButtons(
        showSend = questionCardShowsSendRow(submitsOnTap, typedAnswerReady),
        showSkip = true,
    )

@Composable
private fun BotCredentialBody(
    credential: BotCredentialRequest,
    identity: String,
    isEnabled: Boolean,
    isAnswering: Boolean,
    onCredential: (String) -> Unit,
    onSkip: () -> Unit,
) {
    var value by remember(credential.requestId) { mutableStateOf("") }
    var identifier by remember(credential.requestId) { mutableStateOf("") }
    val isSaveLogin = credential.kind == BotCredentialRequest.Kind.VaultSaveLogin
    val outgoing = when {
        value.isEmpty() -> null
        isSaveLogin -> BotCredentialRequest.saveLoginValue(identifier, value)
        else -> value
    }
    val canSubmit = isEnabled && !isAnswering && outgoing != null
    BotRequestHeader(credentialTitle(credential), identity)
    credential.detail?.let { detail ->
        Text(localizedString(detail), style = MaterialTheme.typography.bodyMedium)
    }
    (if (isSaveLogin) credential.origin else credential.envVar)?.let { block ->
        // The origin or the name the host will store it under, so the user knows what it is for.
        SelectionContainer {
            Text(
                block,
                modifier = Modifier.testTag("bot_credential_block"),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
    }
    if (isSaveLogin) {
        OutlinedTextField(
            value = identifier,
            onValueChange = { identifier = it },
            modifier = Modifier.fillMaxWidth().testTag("bot_credential_identifier"),
            enabled = isEnabled && !isAnswering,
            singleLine = true,
            placeholder = { Text(localizedString("Email or username")) },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next,
            ),
        )
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val isOneTimeCode = credential.kind == BotCredentialRequest.Kind.VaultCode
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            modifier = Modifier.weight(1f).testTag("bot_credential_value"),
            enabled = isEnabled && !isAnswering,
            singleLine = true,
            placeholder = { Text(localizedString(credential.kind.fieldPrompt)) },
            visualTransformation = if (isOneTimeCode) {
                androidx.compose.ui.text.input.VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            textStyle = if (isOneTimeCode) {
                MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace)
            } else {
                MaterialTheme.typography.bodyLarge
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = if (isOneTimeCode) KeyboardType.Number else KeyboardType.Password,
                imeAction = ImeAction.Send,
            ),
        )
        Button(
            onClick = {
                if (!canSubmit) return@Button
                val sending = outgoing ?: return@Button
                // Dropped from the fields the moment they are handed over; nothing on the
                // phone keeps the value after the write.
                value = ""
                identifier = ""
                onCredential(sending)
            },
            enabled = canSubmit,
            modifier = Modifier.testTag("bot_credential_send"),
        ) { Text(localizedString(credential.kind.sendLabel)) }
    }
    credential.handling?.let { handling ->
        Text(
            localizedString(handling),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    OutlinedButton(
        onClick = onSkip,
        enabled = isEnabled && !isAnswering,
        modifier = Modifier.fillMaxWidth().testTag("bot_credential_skip"),
    ) { Text(localizedString("Skip")) }
    Text(
        localizedString(credential.kind.skipConsequence),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The card heading, naming the vault/site without losing the catalog's placeholder keys. */
@Composable
private fun credentialTitle(credential: BotCredentialRequest): String = when (credential.kind) {
    BotCredentialRequest.Kind.VaultUnlock -> credential.displayName?.let {
        localizedStringFormat("Unlock %@", it)
    } ?: localizedString("Unlock password manager")

    BotCredentialRequest.Kind.VaultSaveLogin -> credential.site?.let {
        localizedStringFormat("Save a login for %@?", it)
    } ?: localizedString("Save a login?")

    BotCredentialRequest.Kind.VaultCode -> credential.site?.let {
        localizedStringFormat("Verification code for %@", it)
    } ?: localizedString("Verification code")

    else -> localizedString(credential.kind.title)
}

@Composable
private fun BotDesktopTaskBody(
    task: BotDesktopTaskRequest,
    identity: String,
    canStop: Boolean,
    onStop: () -> Unit,
) {
    BotRequestHeader(
        title = localizedString("Hermes Desktop is handling this"),
        identity = identity,
    )
    Text(localizedString(task.kind.title(task.subject)), style = MaterialTheme.typography.bodyMedium)
    // Nobody types an answer to these: Desktop's own renderer holds it, or the deadline
    // passes and the bot carries on. Stopping the work is the one thing the phone owns.
    OutlinedButton(
        onClick = onStop,
        enabled = canStop,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.fillMaxWidth().testTag("bot_request_stop"),
    ) { Text(localizedString("Stop current work")) }
}

@Composable
private fun BotRequestHeader(title: String, identity: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            identity,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A question's state key: the host's qid, or one shared key for the unkeyed shape. */
private fun BotQuestionRequest.Question.key(): String = wireId ?: ""

private fun choiceLabel(choice: BotApprovalRequest.Choice, target: BotApprovalRequest.Target?): String =
    target?.let { BotApprovalRequest.Target.choiceTitle(choice) } ?: when (choice) {
        BotApprovalRequest.Choice.Once -> "Allow once"
        BotApprovalRequest.Choice.Session -> "Allow session"
        BotApprovalRequest.Choice.Always -> "Always allow"
        BotApprovalRequest.Choice.Deny -> "Deny"
    }

/**
 * The sandbox target block of an approval card (iOS `ApprovalTargetDetails`,
 * `ApprovalRequestInset.swift:62-105`, #1911): the folder or site as sent in monospace, the
 * folder's access level, the server's risk sentence, and how long Allow lasts.
 */
@Composable
internal fun ApprovalTargetDetails(
    target: BotApprovalRequest.Target,
    risk: String?,
    offersOnce: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp)
                .testTag("approval_target"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SelectionContainer {
                Text(
                    target.name,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
            val access = (target as? BotApprovalRequest.Target.Folder)?.access
            if (access != null) {
                val accessLabel = if (access == BotApprovalRequest.Target.FolderAccess.ReadWrite) {
                    localizedString("Read and write")
                } else {
                    localizedString("Read only")
                }
                Text(
                    accessLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        risk?.let { text ->
            Text(
                text,
                modifier = Modifier.testTag("approval_risk"),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (offersOnce) {
            Text(
                localizedString("Allow lasts until the sandbox is switched off."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun toggle(
    picked: MutableMap<String, Set<Int>>,
    item: BotQuestionRequest.Question,
    choice: BotQuestionRequest.Choice,
) {
    val selection = picked[item.key()].orEmpty()
    picked[item.key()] = if (item.allowsMultipleChoices) {
        if (selection.contains(choice.id)) selection - choice.id else selection + choice.id
    } else {
        if (selection.contains(choice.id)) emptySet() else setOf(choice.id)
    }
}

/**
 * One answer per question the host has not already locked. A blank one is a deliberate skip
 * for that question, which is what the host's tool reads it as.
 */
/**
 * Whether the question card offers its own Send row (#678): a batch or multi-select card
 * always does; a lone single-select question answers on a tap of a choice, so it only shows
 * the row once a free-text answer is typed — the field is the only place an "Other" reply
 * goes, and without the row (or a tap) it could not be sent at all.
 */
internal fun questionCardShowsSendRow(submitsOnTap: Boolean, typedAnswerReady: Boolean): Boolean =
    !submitsOnTap || typedAnswerReady

private fun answers(
    question: BotQuestionRequest,
    picked: Map<String, Set<Int>>,
    typed: Map<String, String>,
): List<BotQuestionAnswer> = question.questions.filter { !it.isAnswered }.map { item ->
    val labels = item.choices.filter { picked[item.key()].orEmpty().contains(it.id) }.map { it.wireLabel }
    val free = typed[item.key()].orEmpty().trim()
    if (item.allowsMultipleChoices) {
        BotQuestionAnswer(
            questionId = item.wireId,
            selections = labels + if (free.isEmpty()) emptyList() else listOf(free),
        )
    } else {
        BotQuestionAnswer(
            questionId = item.wireId,
            text = if (free.isEmpty()) labels.firstOrNull().orEmpty() else free,
        )
    }
}
