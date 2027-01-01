package com.cl0de.app.data

import com.cl0de.app.Graph
import com.cl0de.app.runtime.DeepState

/**
 * Running out of a limit, said plainly: an error that is really "the free allowance is used up"
 * becomes a card with a way out (another free model, and the last message sent again), and when the
 * counted spending nears a limit the app says so once per window. The computer has the same.
 */
object Limits {
    private val re = Regex(
        "rate.?limit|quota|too many requests|\\b429\\b|insufficient|credit|free (tier|usage|plan)|usage limit|limit (reached|exceeded)|exceeded.*limit|daily limit|payload.too.large|prompt too long",
        RegexOption.IGNORE_CASE,
    )

    /** Whether an error is about a used-up allowance rather than something broken. */
    fun isLimit(name: String?, message: String): Boolean = re.containsMatchIn(message) || name?.contains("RateLimit", true) == true

    /**
     * Whether a free model that is being retried should be left for another: at once when its allowance is used up,
     * after the third try when it just doesn't answer. OpenCode itself keeps trying the same one for hours.
     */
    fun leave(message: String, attempt: Int): Boolean = attempt >= 3 || isLimit(null, message) || final(message)

    /** The same model will answer the same next time: switched off, or closed for this country. */
    fun final(message: String): Boolean = Refusal.of(message, true).let { it == Refusal.Kind.Gone || it == Refusal.Kind.Region }

    /** Models ("provider/model") that refused for good since the app started: never offered as the way out. A VPN or a trip changes the country, so it isn't kept longer. */
    val refused: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Another free agent model to go on with: (provider, model, its name), never the current one;
     * [avoid] skips a provider whose allowance is gone, [tried] single models ("provider/model"),
     * [needImage] when the last message carries a picture. Deep is never picked here (its class is
     * chat without tools and it spends DeepChat credit; see [nextDeep] for the deliberate crossing),
     * offline and Pollinations neither. Deep must be classified by provider, never by cost: it has
     * no cost in the config, so Team.cost calls it "free".
     */
    fun nextFree(avoid: String? = null, tried: Set<String> = emptySet(), needImage: Boolean = false): Triple<String, String, String>? {
        val p = Graph.prefs
        val all = Graph.catalog.providers.value.filter { it.id != avoid && it.id != FreeModels.POLLINATIONS_ID && it.id != DeepModels.ID && it.id != OfflineModels.ID }.flatMap { pr -> pr.models.values.map { pr.id to it } }
            .filter { (pid, m) -> "$pid/${m.id}" !in tried && "$pid/${m.id}" !in refused && !(pid == p.providerId && m.id == p.modelId) && Team.cost("$pid/${m.id}") == "free" }
        // a picture in the message needs a model that can see it, when any candidate declares that;
        // capabilities are not always sent, so an undeclared field must not empty the whole list
        val seeing = if (needImage) all.filter { it.second.supportsImages }.ifEmpty { all } else all
        return seeing
            // the same provider first: its other free models often have their own allowance; then models
            // that declare tool calling, then the widest context (a long chat must not die of its size)
            .sortedWith(compareByDescending<Pair<String, com.cl0de.app.api.ModelInfo>> { it.first == p.providerId }
                .thenByDescending { it.second.capabilities?.toolcall == true }
                .thenByDescending { it.second.limit?.context ?: 0L })
            .firstOrNull()?.let { (pid, m) -> Triple(pid, m.id, m.name.ifBlank { m.id }) }
    }

    /**
     * The deliberate crossing to Deep when every free agent model is used up: (provider, model, name).
     * Chat models only, never the image one; never on a remote device (the bridge is local), never
     * when the user disconnected Deep, and for the automatic crossing ([requireRunning]) only while
     * the bridge already runs healthy: starting it can mean a Node install and minutes of waiting,
     * which is the user's call from the limit card, not a surprise mid-fallback.
     */
    fun nextDeep(tried: Set<String> = emptySet(), needImage: Boolean = false, requireRunning: Boolean = true): Triple<String, String, String>? {
        val p = Graph.prefs
        if (Graph.devices.isRemote || p.deepDisabled) return null
        if (requireRunning && Graph.runtime.deepState.value !is DeepState.Running) return null
        val provider = Graph.catalog.provider(DeepModels.ID) ?: return null
        fun ok(id: String) = id != DeepModels.IMAGE_MODEL && "${DeepModels.ID}/$id" !in tried &&
            "${DeepModels.ID}/$id" !in refused && !(p.providerId == DeepModels.ID && p.modelId == id) &&
            provider.models.containsKey(id) && DeepModels.byId(id) != null
        val recent = p.recentModels.split(',').map { it.trim() }
            .firstOrNull { it.startsWith(DeepModels.ID + "/") }?.substringAfter('/')
        val ids = listOfNotNull(recent, DeepModels.DEFAULT_MODEL) + DeepModels.catalog.map { it.id }
        val seeing = ids.filter(::ok).distinct()
        val pick = (if (needImage) seeing.filter { DeepModels.byId(it)?.image == true }.ifEmpty { seeing } else seeing).firstOrNull() ?: return null
        val name = provider.models[pick]?.name?.ifBlank { null } ?: DeepModels.byId(pick)?.displayName ?: pick
        return Triple(DeepModels.ID, pick, name)
    }

    /** After a reply: if a counted window is 85% spent, say it once for that window. */
    fun checkSpending() {
        val s = Graph.usage.snapshot.value
        val w = listOf(s.fiveHour to "5-hour", s.week to "weekly", s.month to "monthly").firstOrNull { it.first.limit > 0 && it.first.percent >= 85 } ?: return
        val key = w.second + "@" + (w.first.resetAt ?: 0)
        if (Graph.prefs.limitWarned == key) return
        Graph.prefs.limitWarned = key
        Graph.chats.toasts.tryEmit("${w.first.percent.toInt()}% of the ${w.second} limit is used. Free models keep working when it runs out.") // i18n-ignore
    }
}
