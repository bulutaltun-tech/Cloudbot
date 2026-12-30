package com.bulut.cloudbot.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Point
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.bulut.cloudbot.CloudBotApplication
import com.bulut.cloudbot.diagnostics.ErrorCode

/** Local gesture transport. Android alone binds this service after explicit user permission. */
class CloudAccessService : AccessibilityService() {
    companion object {
        private var service: CloudAccessService? = null
        private val listeners = mutableSetOf<() -> Unit>()
        val connected: Boolean get() = service != null
        val targetPackage: String? get() = service?.target
        fun addListener(listener: () -> Unit) { listeners.add(listener) }
        fun removeListener(listener: () -> Unit) { listeners.remove(listener) }
        private fun notifyListeners() { listeners.toList().forEach { it() } }
        fun activePackage(): String? = service?.foregroundPackage()
        fun startSession(): Boolean = service?.begin() == true
        fun resumeSession(): Boolean = service?.resume() == true
        fun pauseSession(): Boolean = service?.pause() == true
        fun stopSession(): Boolean { service?.end(); return true }
        /** Main-thread-only; returns accepted, not completed. No queue or retries. */
        fun dispatch(spec: GestureSpec, expectedPackage: String, result: (Boolean) -> Unit): Boolean =
            service?.send(spec,expectedPackage,result) == true
    }

    private val journal get() = (application as CloudBotApplication).errors
    private val main = Handler(Looper.getMainLooper())
    private var target: String? = null
    private var paused = false
    private var busy = false
    private var epoch = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        end()
        service = this
        notifyListeners()
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No event text, node content or package history is collected or stored.
        val currentTarget = target ?: return
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            val active = foregroundPackage()
            // The non-focusable CloudBot panel itself is not a new automation target.
            if (!allowed(currentTarget) || (active != null && active != packageName && active != currentTarget)) {
                end()
                notifyListeners()
            }
        }
    }
    override fun onInterrupt() {
        end()
        notifyListeners()
    }
    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }
    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }
    private fun disconnect() {
        end()
        if (service === this) {
            service = null
            notifyListeners()
        }
    }

    @Suppress("DEPRECATION")
    private fun foregroundPackage(): String? {
        if (Looper.myLooper() != Looper.getMainLooper()) return null
        return try {
            val root = rootInActiveWindow ?: return null
            try { root.packageName?.toString() } finally { root.recycle() }
        } catch (e: Exception) {
            journal.record(ErrorCode.GESTURE_FAILED,e)
            null
        }
    }

    private fun allowed(pkg: String): Boolean {
        if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui" ||
            pkg == "com.android.settings" || pkg.contains("permissioncontroller") ||
            pkg.contains("packageinstaller")) return false
        val keyguard = getSystemService(KeyguardManager::class.java) ?: return false
        return !keyguard.isKeyguardLocked
    }

    private fun begin(): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper() || busy || target != null) return false
        val pkg = foregroundPackage() ?: return false
        if (!allowed(pkg)) return false
        target = pkg
        paused = false
        epoch++
        return true
    }
    private fun resume(): Boolean {
        val pkg = target ?: return false
        if (!paused || busy || !allowed(pkg) || foregroundPackage() != pkg) return false
        paused = false
        epoch++
        return true
    }
    private fun pause(): Boolean {
        if (target == null || paused) return false
        paused = true
        epoch++
        return true
    }
    private fun end() {
        target = null
        paused = false
        epoch++
        // Android offers no direct cancellation of a dispatched gesture. Never inject a
        // second gesture to cancel it. Its callback clears busy; max duration is 750 ms.
    }

    @Suppress("DEPRECATION")
    private fun send(spec: GestureSpec, expectedPackage: String, result: (Boolean) -> Unit): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper() || service !== this ||
            paused || busy || target != expectedPackage || !allowed(expectedPackage) ||
            foregroundPackage() != expectedPackage) return false
        return try {
            val size = Point()
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealSize(size)
            if (!spec.valid(size.x,size.y)) return false
            val path = Path().apply { moveTo(spec.x,spec.y); lineTo(spec.endX,spec.endY) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path,0,spec.durationMs)).build()
            val token = epoch
            busy = true
            val accepted = dispatchGesture(gesture,object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) {
                    busy = false
                    deliver(result,token == epoch && service === this)
                }
                override fun onCancelled(gestureDescription: GestureDescription) {
                    busy = false
                    if (token == epoch && service === this)
                        journal.record(ErrorCode.GESTURE_FAILED,IllegalStateException("Gesture cancelled by Android"))
                    deliver(result,false)
                }
            },main)
            if (!accepted) {
                busy = false
                journal.record(ErrorCode.GESTURE_FAILED,IllegalStateException("Gesture rejected by Android"))
            }
            accepted
        } catch (e: Exception) {
            busy = false
            journal.record(ErrorCode.GESTURE_FAILED,e)
            false
        }
    }

    private fun deliver(callback: (Boolean) -> Unit, completed: Boolean) {
        try { callback(completed) } catch (e: Exception) { journal.record(ErrorCode.GESTURE_FAILED,e) }
    }
}
