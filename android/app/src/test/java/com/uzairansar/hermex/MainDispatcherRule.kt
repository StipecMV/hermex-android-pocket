package com.uzairansar.hermex

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        // Run whatever the test left queued while `Main` is still the test dispatcher: a job that
        // resumes after `resetMain()` would dispatch on the real Android main looper, which unit
        // tests do not have, and `kotlinx.coroutines.test` reports it as an uncaught exception
        // before the next test (the `UncaughtExceptionsBeforeTest` flake).
        runCatching { dispatcher.scheduler.advanceUntilIdle() }
        Dispatchers.resetMain()
    }
}
