package com.uzairansar.hermex.data.repository

import com.uzairansar.hermex.core.model.CronDeliveryOptionsResponse
import com.uzairansar.hermex.core.model.CronDeliveryPlatform
import com.uzairansar.hermex.core.model.CronHistoryResponse
import com.uzairansar.hermex.core.model.CronJob
import com.uzairansar.hermex.core.model.CronMutationResponse
import com.uzairansar.hermex.core.model.CronRunSummary
import com.uzairansar.hermex.core.model.CronRunUsage
import com.uzairansar.hermex.core.model.InsightsDailyToken
import com.uzairansar.hermex.core.model.InsightsModelBreakdown
import com.uzairansar.hermex.core.model.InsightsResponse
import com.uzairansar.hermex.core.model.SkillSummary
import com.uzairansar.hermex.core.network.ApiError
import com.uzairansar.hermex.core.network.HermesJson
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** A Hermes host's Profiles row that scopes the Panels endpoints. */
internal data class HermesProfileRef(
    val name: String,
    val path: String?,
)

/** `GET /api/profiles/active`: `current` is the Profile this dashboard process is scoped to. */
internal fun hermesActiveProfileNameFromJson(element: JsonElement): String? {
    val row = element as? JsonObject ?: return null
    return row["current"].jsonStringOrNull()
        ?: row["active"].jsonStringOrNull()
}

/**
 * `GET /api/cron/jobs` at Hermes 1.0.6 is a bare array (iOS `HermesCronClient.cronJobs`).
 * Decoding each row on its own keeps one unusual job from hiding the rest; an object wrapper
 * (`{jobs: [...]}` / `{crons: [...]}`) is accepted too for older or proxied answers.
 */
internal fun hermesCronJobsFromJson(
    element: JsonElement,
    json: Json = HermesJson,
): List<CronJob> {
    val rows = when (element) {
        is JsonArray -> element
        is JsonObject -> (element["jobs"] ?: element["crons"]) as? JsonArray
        else -> null
    } ?: throw ApiError.Decoding(IllegalArgumentException("Expected cron jobs array from /api/cron/jobs."))
    return rows.mapNotNull { row ->
        val obj = row as? JsonObject ?: return@mapNotNull null
        hermesCronJobFromJson(obj, json)
    }
}

private fun hermesCronJobFromJson(row: JsonObject, json: Json): CronJob? {
    // Hermes names a job `id`; Android's CronJob keeps iOS' `job_id` beside it.
    val normalized = if (!row.containsKey("job_id") && row["id"] != null) {
        JsonObject(row + ("job_id" to row["id"]!!))
    } else {
        row
    }
    return runCatching { json.decodeFromString(CronJob.serializer(), normalized.toString()) }.getOrNull()
}

/**
 * Hermes cron mutations answer with the job itself for create/update/pause/resume/trigger and
 * `{ok: true}` for delete (iOS `HermesCronClient.job` / `accepted`).
 */
internal fun hermesCronMutationResponse(
    element: JsonElement,
    json: Json = HermesJson,
): CronMutationResponse {
    val row = element as? JsonObject
    if (row != null && !row.containsKey("id") && !row.containsKey("job_id")) {
        val ok = row["ok"].jsonBooleanOrNull()
        if (ok != null || row.containsKey("error") || row.containsKey("detail") || row.containsKey("warning")) {
            return CronMutationResponse(
                ok = ok ?: true,
                error = row["error"].jsonStringOrNull() ?: row["detail"].jsonStringOrNull(),
            )
        }
    }
    val job = row?.let { hermesCronJobFromJson(it, json) }
    return when {
        job != null -> CronMutationResponse(ok = true, job = job)
        row != null && row["detail"].jsonStringOrNull() != null ->
            CronMutationResponse(ok = false, error = row["detail"].jsonStringOrNull())
        else -> CronMutationResponse(ok = false, error = "Unexpected cron response.")
    }
}

/** `GET /api/skills` is a bare array; `enabled` maps onto webui's `disabled` toggle field. */
internal fun hermesSkillsFromJson(element: JsonElement): List<SkillSummary> {
    val rows = when (element) {
        is JsonArray -> element
        is JsonObject -> element["skills"] as? JsonArray
        else -> null
    } ?: throw ApiError.Decoding(IllegalArgumentException("Expected skills array from /api/skills."))
    return rows.mapNotNull { rowElement ->
        val row = rowElement as? JsonObject ?: return@mapNotNull null
        val name = row["name"].jsonStringOrNull()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val enabled = row["enabled"].jsonBooleanOrNull()
        SkillSummary(
            name = name,
            description = row["description"].jsonStringOrNull(),
            category = row["category"].jsonStringOrNull(),
            path = row["path"].jsonStringOrNull(),
            enabled = enabled,
            disabled = enabled?.not(),
            tags = (row["tags"] as? JsonArray)?.mapNotNull { it.jsonStringOrNull() },
            relatedSkills = (row["related_skills"] as? JsonArray)?.mapNotNull { it.jsonStringOrNull() },
        )
    }
}

/** `GET /api/cron/delivery-targets`: `{targets: [{id, name, home_target_set, ...}]}`. */
internal fun hermesCronDeliveryOptionsFromJson(element: JsonElement): CronDeliveryOptionsResponse {
    val root = element as? JsonObject
        ?: throw ApiError.Decoding(IllegalArgumentException("Expected delivery-targets object."))
    val targets = root["targets"] as? JsonArray
        ?: throw ApiError.Decoding(IllegalArgumentException("Expected delivery targets array."))
    val platforms = targets.mapNotNull { targetElement ->
        val target = targetElement as? JsonObject ?: return@mapNotNull null
        val id = target["id"].jsonStringOrNull()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        CronDeliveryPlatform(
            value = id,
            label = target["name"].jsonStringOrNull()?.takeIf { it.isNotEmpty() } ?: id,
        )
    }
    return CronDeliveryOptionsResponse(platforms = platforms)
}

/**
 * Maps Hermes' `/api/analytics/usage`, `/api/analytics/models` and the gateway's `insights.get`
 * counts into webui's `InsightsResponse` (iOS `InsightsResponse(hermesUsage:models:counts:)`).
 * Cache reads stay out of `totalTokens`, as on webui; cost is the host's own estimate.
 */
internal fun hermesInsightsFromJson(
    usage: JsonObject,
    models: JsonObject,
    counts: JsonObject?,
    days: Int,
    today: LocalDate = LocalDate.now(ZoneOffset.UTC),
): InsightsResponse {
    val totals = usage["totals"] as? JsonObject
        ?: throw ApiError.Decoding(IllegalArgumentException("Expected analytics usage totals."))
    val dailyRows = usage["daily"] as? JsonArray
        ?: throw ApiError.Decoding(IllegalArgumentException("Expected analytics usage daily rows."))
    val modelRows = models["models"] as? JsonArray
        ?: throw ApiError.Decoding(IllegalArgumentException("Expected analytics models rows."))

    val input = totals["total_input"].jsonInt()
    val output = totals["total_output"].jsonInt()
    val cacheRead = totals["total_cache_read"].jsonInt()

    val daily = dailyRows.mapNotNull { rowElement ->
        val row = rowElement as? JsonObject ?: return@mapNotNull null
        InsightsDailyToken(
            date = row["day"].jsonStringOrNull(),
            inputTokens = row["input_tokens"].jsonInt(),
            outputTokens = row["output_tokens"].jsonInt(),
            cacheReadTokens = row["cache_read_tokens"].jsonInt(),
            sessions = row["sessions"].jsonInt(),
            cost = row["estimated_cost"].jsonDouble(),
        )
    }.toMutableList()
    val todayText = today.toString()
    if (daily.mapNotNull { it.date }.maxOrNull().let { it == null || it < todayText }) {
        daily += InsightsDailyToken(
            date = todayText,
            inputTokens = 0,
            outputTokens = 0,
            cacheReadTokens = 0,
            sessions = 0,
            cost = 0.0,
        )
    }

    val breakdownRows = modelRows.mapNotNull { rowElement ->
        val row = rowElement as? JsonObject ?: return@mapNotNull null
        HermesModelRow(
            model = row["model"].jsonStringOrNull()?.takeIf { it.isNotEmpty() },
            provider = row["provider"].jsonStringOrNull()?.takeIf { it.isNotEmpty() },
            input = row["input_tokens"].jsonInt(),
            output = row["output_tokens"].jsonInt(),
            cacheRead = row["cache_read_tokens"].jsonInt(),
            sessions = row["sessions"].jsonInt(),
            cost = row["estimated_cost"].jsonDouble(),
        )
    }
    val allSessions = breakdownRows.sumOf { it.sessions }.toDouble()
    val allTokens = breakdownRows.sumOf { it.input + it.output }.toDouble()
    val allCost = breakdownRows.sumOf { it.cost }

    return InsightsResponse(
        periodDays = usage["period_days"].jsonIntOrNull() ?: days,
        totalSessions = totals["total_sessions"].jsonInt(),
        totalMessages = counts?.get("messages").jsonIntOrNull(),
        totalInputTokens = input,
        totalOutputTokens = output,
        totalTokens = input + output,
        totalCost = totals["total_estimated_cost"].jsonDouble(),
        totalCacheReadTokens = cacheRead,
        totalCacheHitPercent = hermesCacheHitPercent(cacheRead, input),
        models = breakdownRows.map { row ->
            InsightsModelBreakdown(
                model = row.model,
                provider = row.provider,
                sessions = row.sessions,
                inputTokens = row.input,
                outputTokens = row.output,
                cacheReadTokens = row.cacheRead,
                totalTokens = row.input + row.output,
                cost = row.cost,
                cacheHitPercent = hermesCacheHitPercent(row.cacheRead, row.input),
                sessionShare = hermesShare(row.sessions.toDouble(), allSessions),
                tokenShare = hermesShare((row.input + row.output).toDouble(), allTokens),
                costShare = hermesShare(row.cost, allCost),
            )
        },
        dailyTokens = daily,
        activityByDay = null,
        activityByHour = null,
    )
}

private data class HermesModelRow(
    val model: String?,
    val provider: String?,
    val input: Int,
    val output: Int,
    val cacheRead: Int,
    val sessions: Int,
    val cost: Double,
)

private fun hermesCacheHitPercent(cacheRead: Int, input: Int): Double? {
    if (cacheRead <= 0) return null
    return minOf(100.0, (cacheRead.toDouble() / (input.toDouble() + cacheRead.toDouble()) * 100.0).roundToInt().toDouble())
}

private fun hermesShare(part: Double, whole: Double): Int =
    if (whole > 0.0) (part / whole * 100.0).roundToInt() else 0

/** `GET /api/cron/jobs/{id}/runs`: rows are the host's run sessions and script-only output docs. */
internal fun hermesCronHistoryFromJson(
    jobId: String,
    element: JsonElement,
    offset: Int?,
): CronHistoryResponse {
    val root = element as? JsonObject
        ?: throw ApiError.Decoding(IllegalArgumentException("Expected cron runs envelope."))
    val rows = root["runs"] as? JsonArray ?: JsonArray(emptyList())
    val runs = rows.mapNotNull { rowElement ->
        val row = rowElement as? JsonObject ?: return@mapNotNull null
        val filename = row["id"].jsonStringOrNull()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val startedAt = row["started_at"].jsonDoubleOrNull()
        val endedAt = row["ended_at"].jsonDoubleOrNull()
        val input = row["input_tokens"].jsonIntOrNull()
        val output = row["output_tokens"].jsonIntOrNull()
        val tokens = if (input == null && output == null) null else (input ?: 0) + (output ?: 0)
        val duration = if (startedAt != null && endedAt != null) (endedAt - startedAt).coerceAtLeast(0.0) else null
        CronRunSummary(
            filename = filename,
            title = row["title"].jsonStringOrNull(),
            modified = endedAt ?: startedAt,
            usage = CronRunUsage(
                model = row["model"].jsonStringOrNull(),
                estimatedCostUsd = row["actual_cost_usd"].jsonDoubleOrNull()
                    ?: row["estimated_cost_usd"].jsonDoubleOrNull(),
                durationSeconds = duration,
                inputTokens = input,
                outputTokens = output,
                totalTokens = tokens,
            ),
        )
    }
    return CronHistoryResponse(
        jobId = jobId,
        runs = runs,
        total = runs.size,
        offset = offset,
    )
}

private fun JsonElement?.jsonStringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}

private fun JsonElement?.jsonBooleanOrNull(): Boolean? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    primitive.booleanOrNull?.let { return it }
    return when (primitive.contentOrNull?.trim()?.lowercase()) {
        "true", "1", "yes", "on" -> true
        "false", "0", "no", "off" -> false
        else -> null
    }
}

private fun JsonElement?.jsonDoubleOrNull(): Double? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.doubleOrNull ?: primitive.contentOrNull?.trim()?.toDoubleOrNull()
}

private fun JsonElement?.jsonIntOrNull(): Int? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.intOrNull
        ?: primitive.doubleOrNull?.takeIf { it.isFinite() }?.roundToInt()
        ?: primitive.contentOrNull?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }?.roundToInt()
}

private fun JsonElement?.jsonInt(): Int = (jsonIntOrNull() ?: 0).coerceAtLeast(0)

private fun JsonElement?.jsonDouble(): Double =
    (jsonDoubleOrNull() ?: 0.0).takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0

