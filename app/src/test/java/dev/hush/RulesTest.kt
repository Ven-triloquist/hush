package dev.hush

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    @Test
    fun typedWordIsKeptWithoutAdd() {
        assertEquals(listOf("sale", "korting"), Filter(words = listOf("sale"), typing = " korting ").cleaned()?.words)
        assertEquals("", Filter(typing = "sale").cleaned()?.typing)
        assertNull(Filter(typing = "  ").cleaned())
        val group = Filter(kind = FilterKind.GROUP, items = listOf(Filter(typing = "sale")))
        assertTrue(group.cleaned()!!.matches(norm("Big SALE today")))
    }

    @Test
    fun onlyTheReturningNotificationCountsAsComeback() {
        val due = 1_800_000_000_000L
        assertTrue(Engine.isComeback(due, due))
        assertTrue(Engine.isComeback(due + 60_000, due))
        assertFalse(Engine.isComeback(due - 3_600_000, due))
        assertFalse(Engine.isComeback(due + 3_600_000, due))
    }

    @Test
    fun codeOnlyWhenThereIsOne() {
        assertEquals("482913", Engine.findCode("Your code is 482 913"))
        assertNull(Engine.findCode("Hoi, hoe laat eten we? 1830"))
    }
}
