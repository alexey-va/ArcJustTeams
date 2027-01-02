package ru.ruscrafting.justteams

import ru.arc.core.BoundedAsyncExecutor
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Logger

/** Paper owns the index and admission. Only a detached sample is published from the SQL worker. */
internal class TeamTabBackgrounds(
    private val worker: BoundedAsyncExecutor,
    private val logger: Logger,
    private val now: () -> Long = System::nanoTime,
) {
    private class Sample(val value: TabBackground, val loadedAt: Long)
    private class Entry(var accessedAt: Long, @Volatile var sample: Sample? = null) {
        var saving = false
        var request: CompletableFuture<TabBackground?>? = null
        val pending get() = request?.takeUnless { it.isDone }
        val value get() = sample?.value ?: TabBackground.GRAPHITE
    }

    private val entries = LinkedHashMap<Int, Entry>(16, 0.75f, true)
    private val reported = AtomicBoolean()

    fun cached(id: Int): TabBackground = entries[id]?.value ?: TabBackground.GRAPHITE

    /** A visible clan shares one read across all players, including when there is no saved key. */
    fun capture(id: Int, load: () -> TabBackground): TabBackground {
        val entry = entry(id)
        val sample = entry.sample
        if (entry.pending == null && (sample == null || now() - sample.loadedAt >= REFRESH_NANOS)) {
            request(entry, load)
        }
        return entry.value
    }

    fun reload(id: Int, load: () -> TabBackground): CompletableFuture<TabBackground?> {
        val entry = entry(id)
        return (entry.pending ?: request(entry, load)).copy()
    }

    fun save(id: Int, persist: () -> TabBackground?): CompletableFuture<Boolean> {
        val old = entry(id)
        if (old.saving && old.pending != null) return CompletableFuture.completedFuture(false)
        // A late read can only publish to the old entry, never over a confirmed edit.
        val replacement = Entry(now(), old.sample).also { entries[id] = it }
        return request(replacement, persist, saving = true).thenApply { it != null }
    }

    private fun request(entry: Entry, operation: () -> TabBackground?, saving: Boolean = false): CompletableFuture<TabBackground?> {
        entry.saving = saving
        return worker.submit(operation).whenComplete { result, failure ->
            entry.sample = Sample(result ?: entry.value, now())
            if (failure == null && result != null) reported.set(false)
            else if (reported.compareAndSet(false, true)) logger.warning("Could not confirm clan TAB background. Keeping previous color.")
        }.also { entry.request = it }
    }

    private fun entry(id: Int): Entry {
        val time = now()
        // Discard one idle clan per lookup, with no full scan or periodic task.
        val oldest = entries.firstEntry()
        if (oldest != null && oldest.key != id && time - oldest.value.accessedAt >= 2 * REFRESH_NANOS &&
            oldest.value.pending == null) entries.remove(oldest.key)
        return entries.getOrPut(id) { Entry(time) }.also { it.accessedAt = time }
    }

    private companion object {
        const val REFRESH_NANOS = 10_000_000_000L
    }
}
