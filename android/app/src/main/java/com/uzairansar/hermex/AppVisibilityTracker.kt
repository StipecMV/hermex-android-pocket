package com.uzairansar.hermex

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.util.concurrent.atomic.AtomicInteger

object AppVisibilityTracker : Application.ActivityLifecycleCallbacks {
    private val resumedActivities = AtomicInteger(0)
    private var onForeground: (() -> Unit)? = null

    fun register(application: Application, onForeground: () -> Unit = {}) {
        this.onForeground = onForeground
        application.registerActivityLifecycleCallbacks(this)
    }

    fun isActive(): Boolean = resumedActivities.get() > 0

    override fun onActivityResumed(activity: Activity) {
        if (resumedActivities.incrementAndGet() == 1) onForeground?.invoke()
    }

    override fun onActivityPaused(activity: Activity) {
        resumedActivities.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
