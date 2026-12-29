package com.uzairansar.hermex.ui.chat

import com.uzairansar.hermex.core.model.ModelSummary
import java.util.Locale

internal fun List<ModelSummary>.firstMatchingCatalogModel(
    model: String?,
    provider: String?,
): ModelSummary? {
    val targetModel = model.normalizedCatalogValue() ?: return null
    val candidates = filter { option ->
        listOfNotNull(option.id, option.name)
            .any { value -> value.equals(targetModel, ignoreCase = true) }
    }
    if (candidates.isEmpty()) return null

    val targetProvider = provider.normalizedCatalogValue() ?: return candidates.first()
    val providers = matchingCatalogProviders(targetProvider, candidates.mapNotNull { option -> option.provider })
    return candidates.firstOrNull { option ->
        option.provider.normalizedCatalogValue()?.lowercase(Locale.US) in providers
    } ?: candidates.singleOrNull()
}

/**
 * The catalog provider slugs a host-reported provider can mean (#690): the host reports its own
 * provider aliases (`opencode` for the `opencode-zen` route; `hermes_cli/auth.py`'s alias table),
 * while `model.options` names catalog slugs. The reported value comes first, then the host's own
 * alias, then the `$provider-*` family (opencode -> opencode-zen / opencode-go).
 */
internal fun matchingCatalogProviders(reported: String, candidateProviders: Collection<String>): Set<String> {
    val raw = reported.trim().lowercase(Locale.US)
    if (raw.isEmpty()) return emptySet()
    return buildSet {
        add(raw)
        HOST_PROVIDER_ALIASES[raw]?.let { add(it) }
        candidateProviders.forEach { candidate ->
            val slug = candidate.trim().lowercase(Locale.US)
            if (slug.startsWith("$raw-")) add(slug)
        }
    }
}

/** `hermes_cli/auth.py`'s provider aliases (the subset that reaches a `model.options` slug). */
private val HOST_PROVIDER_ALIASES: Map<String, String> = mapOf(
    "opencode" to "opencode-zen",
    "zen" to "opencode-zen",
    "go" to "opencode-go",
    "opencode-go-sub" to "opencode-go",
    "claude" to "anthropic",
    "claude-code" to "anthropic",
    "aigateway" to "ai-gateway",
    "vercel" to "ai-gateway",
    "vercel-ai-gateway" to "ai-gateway",
    "hf" to "huggingface",
    "hugging-face" to "huggingface",
    "huggingface-hub" to "huggingface",
    "tencent" to "tencent-tokenhub",
    "tokenhub" to "tencent-tokenhub",
    "tencent-cloud" to "tencent-tokenhub",
    "tokenplan" to "tencent-tokenplan",
    "tencent-lkeap" to "tencent-tokenplan",
    "kilo" to "kilocode",
    "kilo-code" to "kilocode",
    "kilo-gateway" to "kilocode",
    "aws" to "bedrock",
    "amazon" to "bedrock",
    "aws-bedrock" to "bedrock",
    "amazon-bedrock" to "bedrock",
    "chatgpt" to "openai-codex",
    "chatgpt-codex" to "openai-codex",
    "lmstudio" to "lmstudio",
    "lm-studio" to "lmstudio",
    "lm_studio" to "lmstudio",
    "ollama_cloud" to "ollama-cloud",
    "minimax-china" to "minimax-cn",
    "minimax_cn" to "minimax-cn",
    "minimax-portal" to "minimax-oauth",
    "minimax-global" to "minimax-oauth",
    "mimo" to "xiaomi",
    "xiaomi-mimo" to "xiaomi",
    "qwen-portal" to "qwen-oauth",
    "qwen-cli" to "qwen-oauth",
    "alibaba_coding" to "alibaba-coding-plan",
    "alibaba-coding" to "alibaba-coding-plan",
    "alibaba_coding_plan" to "alibaba-coding-plan",
)

private fun String?.normalizedCatalogValue(): String? =
    this?.trim()?.takeIf { it.isNotEmpty() }
