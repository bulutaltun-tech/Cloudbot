package com.bulut.cloudbot.overlay

/** WindowManager registration outlives View.isAttachedToWindow while a window is pending.
 * Main-thread owner: never discard a registration until removal succeeds. */
internal class OverlayWindowOwner<T:Any> {
    var current:T?=null
        private set
    var transitioning=false
        private set
    var generation=0L
        private set

    fun accepts(token:Long)=current!=null && !transitioning && token==generation

    fun add(view:T, register:(T)->Unit, unregister:(T)->Unit) {
        check(current==null && !transitioning) { "Overlay window already registered" }
        // Track before add: an attach callback may be synchronous, and add may partially succeed.
        current=view
        transitioning=true
        try {
            register(view)
        } catch (failure:Exception) {
            generation++
            try {
                unregister(view)
                current=null
            } catch (cleanup:Exception) {
                failure.addSuppressed(cleanup)
                // Keep ownership for teardown to retry. Never add a replacement.
            }
            throw failure
        } finally {
            transitioning=false
        }
    }

    fun remove(unregister:(T)->Unit) {
        generation++
        val view=current ?: return
        check(!transitioning) { "Overlay window transition already active" }
        transitioning=true
        try {
            unregister(view)
            current=null
        } finally {
            transitioning=false
        }
    }
}
