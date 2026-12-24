package com.uzairansar.hermex.ui.screen

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.uzairansar.hermex.data.screen.ScreenEnvironment
import com.uzairansar.hermex.data.screen.ScreenSession
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicReference

/**
 * One Screen: the session that attaches, streams and hands back, kept for as long as the route is
 * on the back stack. Port of iOS `ScreenView`'s `@State private var session: ScreenSession`
 * (`ScreenView.swift:12`): the view stays dumb and every decision is the session's.
 *
 * The session's scope is [viewModelScope], so a leaving screen cancels its backoff waits and the
 * idle timer with it; `leave()` is the route's own call, made before the ViewModel can be cleared.
 */
internal class ScreenViewModel(environment: ScreenEnvironment) : ViewModel() {

    /**
     * Holds the session for the lease-event relay: `ScreenHostCalls` is built before the session
     * exists, and the first `display.lease` event can arrive only after a socket is open, which is
     * after this assignment.
     */
    private val attached = AtomicReference<ScreenSession?>(null)

    private val calls = environment.calls { event -> attached.get()?.handleEvent(event) }

    /** This screen's session; [ScreenFrames] is read by the canvas, not collected. */
    val session: ScreenSession = ScreenSession(
        profile = environment.profile,
        title = environment.title,
        calls = calls,
        scope = viewModelScope,
        options = ScreenSession.Options(
            holds = environment.holds,
            serverKey = environment.serverKey,
            socketFactory = environment.socketFactory,
        ),
    ).also(attached::set)

    val phase: StateFlow<ScreenSession.Phase> get() = session.phase
    val control: StateFlow<ScreenSession.Control> get() = session.control
    val source: StateFlow<com.uzairansar.hermex.data.screen.ScreenSource> get() = session.source
    val notice: StateFlow<ScreenSession.Notice?> get() = session.notice
    val isHostLocked: StateFlow<Boolean> get() = session.isHostLocked
    val canUnlockHost: StateFlow<Boolean> get() = session.canUnlockHost

    /** The picture the canvas draws, kept out of the flows so a frame never invalidates Compose. */
    val frames: ScreenSession.ScreenFrames get() = session.frames

    /** Opens or re-opens the screen: iOS's `.onAppear { session.open() }` and "Check Again". */
    fun open() = session.open()

    /** iOS's "Start Screen" (`ScreenSession.start`): asks the host to start the Bot Desktop. */
    fun start() = session.start()

    /** The app went to the background: the stream stops and the control stays (iOS `scenePhase`). */
    fun suspend() = session.suspend()

    fun returnToForeground() = session.returnToForeground()

    /** The screen closed: any saved hold hands back, then the session's socket ends. */
    fun leave() = session.leave()

    /** Take Over: the hold is saved before the acquire, so a suspending phone can still find it. */
    fun takeOver() = session.takeOver()

    /** Hand Back: done only when the host's lease says this phone no longer holds. */
    fun handBack() = session.handBack()

    /** Clears whoever holds it, for a takeover nobody will end. */
    fun forceHandBack() = session.forceHandBack()

    /** Stops the screen; `force` overrides another person's takeover, after the view confirms. */
    fun stopScreen(force: Boolean) = session.stopScreen(force)

    /** Removes hermex-screen from this Profile, after its hold ends and nobody holds it. */
    fun removePlugin() = session.removePlugin()

    /** Updates hermex-screen to the offered release (#1853). */
    fun updatePlugin() = session.updatePlugin()

    /** The newer hermex-screen release offered on the screen, or null. */
    val pluginUpdate: StateFlow<com.uzairansar.hermex.data.screen.HermexScreenRelease?> get() = session.pluginUpdate

    val isAskingStillThere: StateFlow<Boolean> get() = session.isAskingStillThere
    val latchedModifiers: StateFlow<Set<com.uzairansar.hermex.data.screen.ScreenKey>> get() = session.latchedModifiers

    /** "Keep Control": notes activity, and a host's also hears a pointer move. */
    fun keepControl() = session.keepControl()

    /** Moves the trackpad pointer, kept on the picture. */
    fun movePointer(byX: Int, byY: Int, buttons: Int = 0) = session.movePointer(byX, byY, buttons)

    /** Puts the pointer where a finger touched the picture (#613). */
    fun movePointerTo(x: Int, y: Int, buttons: Int = 0) = session.movePointerTo(x, y, buttons)

    /** A press and release where the trackpad's pointer is. */
    fun clickAtPointer(button: Int) = session.clickAtPointer(button)

    /** A press and release at framebuffer pixels, with latched modifiers held around it. */
    fun click(x: Int, y: Int, button: Int) = session.click(x, y, button)

    /** One tap of a key, with latched modifiers held around it. */
    fun press(key: com.uzairansar.hermex.data.screen.ScreenKey) = session.press(key)

    /** Text from the on-screen keyboard, a key at a time. */
    fun type(text: String) = session.type(text)

    /** A hardware key going down or up, passed through as it happens. */
    fun hardwareKey(key: com.uzairansar.hermex.data.screen.ScreenKey, down: Boolean) = session.hardwareKey(key, down)

    /** Latches or unlatches a modifier for the next key or click. */
    fun toggleModifier(key: com.uzairansar.hermex.data.screen.ScreenKey) = session.toggleModifier(key)

    /**
     * Whether the removal can be offered. Read in composition, which recomposes on each phase or
     * control change, so the menu tracks the state the host reported.
     */
    val canRemovePlugin: Boolean get() = session.canRemovePlugin

    val canManagePlugin: Boolean get() = session.canManagePlugin

    override fun onCleared() {
        // A screen torn down without the route's leave (a process-level navigation) still hands
        // its hold back. The release rides the scope that is ending, so it is best-effort here;
        // the route's leave is the one that completes.
        session.leave()
    }
}
