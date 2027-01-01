package com.github.tvbox.osc.mobile.plugins.vpm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VpmPageStackTest {

    private fun stack() = VpmPageStack("home") { it }

    @Test fun drillPushesAndBackPopsStepwiseToRoot() {
        val stack = stack()
        assertTrue(stack.push("actresses"))
        assertTrue(stack.push("actress:甲"))
        assertTrue(stack.push("work:abc|"))
        assertEquals(4, stack.depth)
        assertEquals("work:abc|", stack.top())
        assertEquals("work:abc|", stack.pop())
        assertEquals("actress:甲", stack.top())
        assertEquals("actress:甲", stack.pop())
        assertEquals("actresses", stack.pop())
        assertEquals("home", stack.top())
        // 根页再返回不弹，调用方据此离开模块回首页 tab。
        assertNull(stack.pop())
        assertEquals(1, stack.depth)
    }

    @Test fun duplicateTopIsNotPushedTwice() {
        val stack = stack()
        assertTrue(stack.push("annual"))
        assertFalse(stack.push("annual"))
        assertEquals(2, stack.depth)
    }

    @Test fun sameRouteDeeperInStackIsAllowed() {
        val stack = stack()
        assertTrue(stack.push("work:abc|"))
        assertTrue(stack.push("actress:甲"))
        // 作品→女优→同一作品往返下钻合法，不因栈深处同名被拦。
        assertTrue(stack.push("work:abc|"))
        assertEquals(4, stack.depth)
    }

    @Test fun drainReturnsTopDownIncludingRoot() {
        val stack = stack()
        stack.push("manage")
        stack.push("favs")
        assertEquals(listOf("favs", "manage", "home"), stack.drainTopDown())
    }
}
