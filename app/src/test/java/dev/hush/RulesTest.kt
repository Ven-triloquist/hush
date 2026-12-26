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

    @Test
    fun ruleTestSaysWhatStoppedIt() {
        val rule = Rule(
            apps = listOf("shop"),
            filter = Filter(words = listOf("sale")),
            conditions = listOf(Condition(type = CondType.SCREEN, on = true)),
        )
        fun parts(e: History.Entry, min: Int = 0) = Engine.misses(rule, e, min).map { it.part to it.known }
        val e = History.Entry(time = 0, pkg = "shop", app = "Shop", title = "Big SALE", body = "", rules = emptyList(), outcome = "", state = "1,0,0,2,3")
        assertTrue(parts(e).isEmpty())
        assertEquals(listOf(Engine.Part.APP to true), parts(e.copy(pkg = "chat")))
        // The line that matters may only be in raw, and raw wins over the title.
        assertEquals(listOf(Engine.Part.TEXT to true), parts(e.copy(raw = "Hello")))
        assertEquals(listOf(Engine.Part.CONDITION to true), parts(e.copy(state = "0,0,0,2,3")))
        assertEquals(listOf(Engine.Part.IMPORTANCE to true), parts(e, min = 4))
        // From before 0.7.0: the screen wasn't saved, so it can't be checked.
        assertEquals(listOf(Engine.Part.CONDITION to false), parts(e.copy(state = "")))
    }

    @Test
    fun afterRestartOnlyMissingOnesComeBack() {
        fun entry(id: Int, due: Long = 0) = Restore.Entry(id, "app", "t", "x", 0, due, false)
        val (back, later) = Restore.plan(listOf(entry(1), entry(2), entry(3, due = 50), entry(4, due = 200)), here = setOf(1), now = 100)
        assertEquals(listOf(2, 3), back.map { it.id })
        assertEquals(listOf(4), later.map { it.id })
    }
}
