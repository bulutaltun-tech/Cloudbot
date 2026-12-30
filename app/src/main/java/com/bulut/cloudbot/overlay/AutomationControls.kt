package com.bulut.cloudbot.overlay

/** Engine contract. Until a real engine is attached all execution controls remain unavailable. */
interface AutomationBackend {
    fun start(): Boolean
    fun resume(): Boolean
    fun pause(): Boolean
    fun stop(): Boolean
}

class AutomationControls(private val backend: AutomationBackend? = null) {
    enum class State { IDLE, RUNNING, PAUSED }
    var state = State.IDLE
        private set
    val available get() = backend != null
    val canStart get() = available && state != State.RUNNING
    val canPause get() = available && state == State.RUNNING
    val canStop get() = available && state != State.IDLE

    /** Used after an OS interruption or permission revocation. */
    fun reset() { state = State.IDLE }

    fun startOrResume(): Boolean {
        if (!canStart) return false
        val engine = backend ?: return false
        val ok = if (state == State.PAUSED) engine.resume() else engine.start()
        if (ok) state = State.RUNNING
        return ok
    }
    fun pause(): Boolean {
        if (!canPause || backend?.pause() != true) return false
        state = State.PAUSED
        return true
    }
    fun stop(): Boolean {
        if (!canStop || backend?.stop() != true) return false
        state = State.IDLE
        return true
    }
}
