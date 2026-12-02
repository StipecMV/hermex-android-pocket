package com.uzairansar.hermex

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext

/**
 * Swaps `Dispatchers.Main` for a test dispatcher around each test, and takes the work back out.
 *
 * A unit test never clears a ViewModel, so its `viewModelScope` is still alive when the test body
 * returns — the coroutines it launched in `init` are parked on this rule's scheduler and its
 * in-flight HTTP callbacks still arrive from OkHttp threads. Every one of those continuations is
 * dispatched through `Dispatchers.Main`, so after [resetMain] it lands on the Android main
 * dispatcher this JVM cannot build (`Method getMainLooper in android.os.Looper not mocked`) and
 * kotlinx-coroutines-test records the crash against the *next* `runTest`
 * (`UncaughtExceptionsBeforeTest`, issue #87).
 *
 * Two steps make that impossible instead of unlikely:
 *  - [trackViewModel] hands the rule the scope a test created; [finished] cancels it and lets the
 *    cancellation settle on this thread while `Dispatchers.Main` is still the test dispatcher.
 *  - the reset leaves `Dispatchers.Main` on [AbandonedWorkDispatcher] rather than the unbuildable
 *    Android main dispatcher, so a continuation that still arrives from a real thread afterwards
 *    is dropped instead of throwing into whatever test class runs next.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    private val trackedScopes = CopyOnWriteArrayList<CoroutineScope>()

    /** Registers a long-lived scope (a ViewModel's) so it is cancelled when the test finishes. */
    fun trackScope(scope: CoroutineScope) {
        trackedScopes += scope
    }

    /** Registers [viewModel]'s scope; returns it so construction stays an expression. */
    fun <T : ViewModel> trackViewModel(viewModel: T): T {
        trackScope(viewModel.viewModelScope)
        return viewModel
    }

    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        val jobs = trackedScopes.mapNotNull { it.coroutineContext[Job] }.filterNot { it.isCompleted }
        trackedScopes.clear()
        jobs.forEach { it.cancel() }
        settle(jobs)
        Dispatchers.resetMain()
        Dispatchers.setMain(AbandonedWorkDispatcher)
    }

    /**
     * Runs the cancellation to completion: cancellation continuations that were queued on this
     * rule's scheduler are pumped here, and the short real-time wait lets OkHttp threads deliver
     * theirs. Bounded, because a coroutine blocked in a socket read cannot be waited for.
     */
    private fun settle(jobs: List<Job>) {
        val deadline = System.nanoTime() + SETTLE_TIMEOUT_MS * NANOS_PER_MILLI
        while (jobs.any { !it.isCompleted } && System.nanoTime() < deadline) {
            runCatching { dispatcher.scheduler.runCurrent() }
            if (jobs.all { it.isCompleted }) return
            Thread.sleep(SETTLE_POLL_MS)
        }
    }

    private companion object {
        const val SETTLE_TIMEOUT_MS = 2_000L
        const val SETTLE_POLL_MS = 10L
        const val NANOS_PER_MILLI = 1_000_000L
    }
}

/**
 * The fate of work that outlives its test: dropped. `Dispatchers.Main` cannot point at the real
 * Android main dispatcher in a JVM unit test, and `resetMain()` would leave it there, so the rule
 * keeps this no-op in place between classes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
private object AbandonedWorkDispatcher : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
}
