package com.uzairansar.hermex

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.util.concurrent.atomic.AtomicInteger

object AppVisibilityTracker : Application.ActivityLifecycleCallbacks {
    private val resumedActivities = AtomicInteger(0)
    private val backgrounded = java.util.concurrent.atomic.AtomicBoolean(false)
    private var onForeground: (() -> Unit)? = null
    private var onInactive: (() -> Unit)? = null
    private var onBackground: (() -> Unit)? = null

    fun register(
        application: Application,
        onForeground: () -> Unit = {},
        onInactive: () -> Unit = {},
        onBackground: () -> Unit = {},
    ) {
        this.onForeground = onForeground
        this.onInactive = onInactive
        this.onBackground = onBackground
        application.registerActivityLifecycleCallbacks(this)
    }

    fun isActive(): Boolean = resumedActivities.get() > 0

    override fun onActivityResumed(activity: Activity) {
        if (resumedActivities.incrementAndGet() == 1) {
            backgrounded.set(false)
            onForeground?.invoke()
        }
    }

    override fun onActivityPaused(activity: Activity) {
        val remaining = resumedActivities.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        if (remaining == 0) onInactive?.invoke()
    }

    override fun onActivityStopped(activity: Activity) {
        if (resumedActivities.get() == 0 && backgrounded.compareAndSet(false, true)) {
            onBackground?.invoke()
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
