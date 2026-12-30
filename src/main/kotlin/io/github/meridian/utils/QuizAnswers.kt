package io.github.meridian.utils

import com.google.gson.JsonParser
import io.github.meridian.Meridian
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// Quiz question -> accepted answers, pulled from GitHub so answers can change
// without a mod update. Same idea as NameGradients.
object QuizAnswers {
    private const val REMOTE_URL =
        "https://raw.githubusercontent.com/ChillyPine/Meridian/main/data/quiz_answers.json"
    private const val REFRESH_MINUTES = 10L

    private const val YEAR_QUESTION = "What SkyBlock year is it?"

    // Read on the client thread, replaced wholesale from the network thread.
    @Volatile private var answers: Map<String, List<String>> = emptyMap()
    @Volatile var count = 0
        private set

    private val pendingErrors = ConcurrentLinkedQueue<String>()
    @Volatile private var lastErrors: List<String> = emptyList()

    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    private val executor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "Meridian-QuizAnswers").apply { isDaemon = true }
    }

    fun init() {
        ClientPlayConnectionEvents.JOIN.register { _, _, _ ->
            while (true) modMessage(pendingErrors.poll() ?: break)
        }
        executor.scheduleWithFixedDelay(::refresh, 0, REFRESH_MINUTES, TimeUnit.MINUTES)
    }

    // Re-download now (used by /md quiz reload).
    fun reload(onDone: (Int) -> Unit = {}) {
        executor.execute {
            lastErrors = emptyList()
            refresh()
            onDone(count)
        }
    }

    /**
     * Accepted answers for a chat line, or null if it isn't a known question.
     * Matches by prefix so questions Hypixel wraps onto two lines still hit.
     */
    fun answersFor(line: String): List<String>? {
        if (line.startsWith(YEAR_QUESTION)) return listOf("Year ${skyblockYear()}")
        return answers.entries
            .filter { line.startsWith(it.key) }
            .maxByOrNull { it.key.length }
            ?.value
    }

    // SkyBlock year 1 began at 1560276000 (unix s); a year lasts 446400 s.
    private fun skyblockYear(): Long = (System.currentTimeMillis() / 1000 - 1560276000L) / 446400L + 1

    private fun refresh() {
        val errors = ArrayList<String>()
        try {
            val body = get(REMOTE_URL)
            if (body == null) {
                errors += "§cERROR: Couldn't fetch quiz answers.\n§7Try running§a /md quiz reload.\n§7Submit a bug report at our discord if the issue remains."
                return
            }
            val root = JsonParser.parseString(body).asJsonObject
            val loaded = HashMap<String, List<String>>()
            for ((question, value) in root.entrySet()) {
                val list = when {
                    value.isJsonArray -> value.asJsonArray.mapNotNull { el ->
                        el.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }
                    }
                    value.isJsonPrimitive -> listOf(value.asString.trim())
                    else -> emptyList()
                }
                if (list.isEmpty()) {
                    errors += "§cERROR: Quiz answers: skipped '$question', no answers."
                    continue
                }
                loaded[question.trim()] = list
            }
            answers = loaded
            count = loaded.size
        } catch (e: Exception) {
            // Keep the last good list; a bad edit or outage shouldn't wipe answers.
            errors += "§cERROR: Couldn't load quiz answers: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            report(errors)
        }
    }

    private fun report(errors: List<String>) {
        if (errors == lastErrors) return
        lastErrors = errors
        for (error in errors) {
            if (Meridian.mc.player == null) pendingErrors.add(error) else modMessage(error)
        }
    }

    private fun get(url: String): String? {
        val request = HttpRequest.newBuilder(URI.create(url))
            .header("User-Agent", "Meridian")
            .timeout(Duration.ofSeconds(10))
            .GET()
            .build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        return if (response.statusCode() == 200) response.body() else null
    }
}
