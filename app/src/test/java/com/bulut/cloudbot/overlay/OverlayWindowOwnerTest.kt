package com.bulut.cloudbot.overlay

import org.junit.Assert.*
import org.junit.Test

class OverlayWindowOwnerTest {
    private class Window(var attached:Boolean=false)

    @Test fun rapidStartStopReplacesPendingWindowsWithoutDuplicates() {
        val owner=OverlayWindowOwner<Window>()
        val registered=mutableSetOf<Window>()
        val add:(Window)->Unit = { view ->
            assertTrue(registered.isEmpty())
            assertSame(view,owner.current)
            assertTrue(owner.transitioning)
            registered.add(view)
        }
        val remove:(Window)->Unit = { view ->
            // Never check isAttachedToWindow: registration already exists.
            assertTrue(owner.transitioning)
            assertTrue(registered.remove(view))
        }
        repeat(50) {
            val expanded=Window()
            owner.add(expanded,add,remove)
            owner.remove(remove)
            val bubble=Window()
            owner.add(bubble,add,remove)
            assertEquals(setOf(bubble),registered)
            owner.remove(remove)
        }
        assertNull(owner.current)
        assertTrue(registered.isEmpty())
    }

    @Test fun callbacksFromPreviousPanelCannotActOnReplacement() {
        val owner=OverlayWindowOwner<Window>()
        val previousToken=owner.generation
        owner.add(Window(),{}, {})
        assertTrue(owner.accepts(previousToken))
        owner.remove {}
        assertFalse(owner.accepts(previousToken))
        val newToken=owner.generation
        owner.add(Window(),{}, {})
        assertFalse(owner.accepts(previousToken))
        assertTrue(owner.accepts(newToken))
    }

    @Test fun failedRemovalRetainsOwnershipAndBlocksAnotherWindow() {
        val owner=OverlayWindowOwner<Window>()
        val old=Window()
        owner.add(old,{}, {})
        try { owner.remove { error("WindowManager removal failed") };fail() }
        catch(_:IllegalStateException) { }
        assertSame(old,owner.current)
        assertFalse(owner.transitioning)
        try { owner.add(Window(),{ fail("must not register a second view") },{});fail() }
        catch(_:IllegalStateException) { }
        owner.remove { assertSame(old,it) }
        assertNull(owner.current)
    }

    @Test fun partialAddFailureIsCleanedUpAndClosingIsIdempotent() {
        val owner=OverlayWindowOwner<Window>()
        val registered=mutableSetOf<Window>()
        try {
            owner.add(Window(),{ registered.add(it);error("partial add") },{ registered.remove(it) })
            fail()
        } catch(_:IllegalStateException) { }
        assertTrue(registered.isEmpty())
        assertNull(owner.current)
        owner.remove { fail("nothing registered") }
        val next=Window(true)
        owner.add(next,{ registered.add(it) },{ registered.remove(it) })
        owner.remove { registered.remove(it) }
        owner.remove { fail("already closed") }
        assertTrue(registered.isEmpty())
    }

    @Test fun partialAddAndCleanupFailureKeepsViewForTeardownRetry() {
        val owner=OverlayWindowOwner<Window>()
        val view=Window()
        try {
            owner.add(view,{ error("partial add") },{ error("cleanup") })
            fail()
        } catch(_:IllegalStateException) { }
        assertSame(view,owner.current)
        owner.remove { assertSame(view,it) }
        assertNull(owner.current)
    }
}
