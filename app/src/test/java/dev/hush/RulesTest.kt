package dev.hush

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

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
    fun promotionWordsCatchOffersNotDailyMessages() {
        val f = Filter(words = PROMO_WORDS)
        listOf("Laatste dag: 20% KORTING op alles", "Nieuwe aanbiedingen voor jou", "Up to 50% off shoes", "Black\u00a0Friday is here")
            .forEach { assertTrue(it, f.matches(norm(it))) }
        listOf("Betaling met iDEAL gelukt", "Je transactie van € 12,50", "Je transactiecode is 482913", "Workshop nummer 4", "Batterij 50%", "Flight to Jerusalem at 9:40", "Gefeliciteerd met je promotie!", "Your package arrives today")
            .forEach { assertFalse(it, f.matches(norm(it))) }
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
        // "Showing for" rules check their other conditions later, so arrival says nothing about them.
        val aged = rule.copy(conditions = rule.conditions + Condition(type = CondType.AGE))
        assertEquals(listOf(false), Engine.misses(aged, e.copy(state = "0,0,0,2,3"), 0).map { it.known })
    }

    @Test
    fun setTimeIsByTheClockWhenSummerTimeStarts() {
        val zone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Amsterdam"))
            fun at(hour: Int) = Calendar.getInstance().apply { clear(); set(2027, Calendar.MARCH, 28, hour, 0) }.timeInMillis
            assertEquals(at(18), Engine.nextBatch(at(9), listOf(18 * 60)))
        } finally {
            TimeZone.setDefault(zone)
        }
    }

    @Test
    fun everyNotificationCountsOnce() {
        fun e(id: Long, time: Long, title: String, outcome: String = "", vararg rules: String) =
            History.Entry(id = id, time = time, pkg = "app", app = "App", title = title, body = "", rules = rules.toList(), outcome = outcome)
        fun numbers(vararg l: History.Entry) = History.tally(l.toList()).let { it.counted.size to it.handled }
        // Muted on arrival, removed later by a "showing for" rule: one notification, handled once.
        assertEquals(1 to 1, numbers(e(2, 20, "a", "AGED:60,DISMISS", "r2"), e(1, 10, "a", "MUTE", "r1")))
        // Nothing on arrival, handled later.
        assertEquals(2 to 1, numbers(e(3, 30, "a", "NOW,DISMISS", "r"), e(2, 20, "b"), e(1, 10, "a")))
        // Its arrival isn't in the list (yesterday, or not saved): it stands for itself, once.
        assertEquals(1 to 1, numbers(e(3, 30, "a", "NOW,DISMISS", "r"), e(2, 20, "a", "DELIVERED")))
        // The same text twice: only the one from before the follow-up is handled.
        assertEquals(2 to 1, numbers(e(3, 30, "a"), e(2, 20, "a", "AGED:5,DISMISS", "r"), e(1, 10, "a")))
        assertEquals(0 to 0, numbers())
    }

    @Test
    fun chatCopyKeepsEarlierMessages() {
        assertEquals(listOf("a", "b", "c"), Engine.addLines(listOf("a", "b"), listOf("c")))
        assertEquals(listOf("a", "b", "c"), Engine.addLines(listOf("a", "b"), listOf("a", "b", "c")))
        assertEquals(listOf("a", "b", "c"), Engine.addLines(listOf("a", "b"), listOf("b", "c")))
        assertEquals(emptyList<String>(), Engine.addLines(listOf("a"), emptyList()))
        assertEquals((3..10).map { "$it" }, Engine.addLines((1..8).map { "$it" }, listOf("9", "10")))
    }

    @Test
    fun hiddenMessageStaysHiddenInAnotherRulesCopy() {
        fun rule(type: ActionType, word: String?, vararg c: Condition) =
            Rule(filter = word?.let { Filter(words = listOf(it)) }, conditions = c.toList(), action = Action(type))
        val secret = rule(ActionType.SECRET, "bank")
        val sticky = rule(ActionType.STICKY, null)
        fun hidden(vararg r: Rule) = Engine.hiddenBy(r.toList(), "app", "my bank says") != null
        assertTrue(hidden(secret, sticky))
        // Sticky on top takes every message, so nothing was hidden; with a condition that isn't certain.
        assertFalse(hidden(sticky, secret))
        assertTrue(hidden(rule(ActionType.STICKY, null, Condition(CondType.SCREEN)), secret))
        assertFalse(hidden(secret.copy(enabled = false), sticky))
        assertNull(Engine.hiddenBy(listOf(secret), "app", "hello"))

        val hide = { s: String -> if ("bank" in s) "*" else s }
        assertEquals(listOf("a", "*", "c"), Engine.addLines(emptyList(), listOf("a", "bank 1", "c"), hide))
        // The next message finds its place after the hidden one.
        assertEquals(listOf("a", "*", "c", "d"), Engine.addLines(listOf("a", "*", "c"), listOf("a", "bank 1", "c", "d"), hide))
        // Shown as the newest: it stays readable and isn't added again.
        assertEquals(listOf("bank 1", "d"), Engine.addLines(listOf("bank 1"), listOf("bank 1", "d"), hide))
    }

    @Test
    fun unknownRulesAreSkippedOnImport() {
        val good = Rule(filter = Filter(words = listOf("x")), conditions = listOf(Condition(CondType.CALL)), action = Action(ActionType.DISMISS))
        fun changed(from: String, to: String) = good.toJson().toString().replace("\"$from\"", "\"$to\"")
        val file = listOf(good.toJson().toString(), changed("DISMISS", "TELEPORT"), changed("DISMISS", "ALARM"), changed("CALL", "MOON"), changed("PHRASE", "REGEX"))
        val b = Store.readBackup("{\"rules\":[" + file.joinToString(",") + "]}")
        assertEquals(listOf(good), b.rules)
        assertEquals(4, b.skipped)
    }

    @Test
    fun messagesFromOneChatFold() {
        fun e(id: Long, title: String, chat: String = "", pkg: String = "app") =
            History.Entry(id = id, time = id, pkg = pkg, app = "", title = title, body = "", rules = emptyList(), outcome = "", chat = chat)
        fun ids(vararg l: History.Entry) = History.folds(l.toList()).map { f -> f.map { it.id } }
        // A group chat: another sender in the title, the same chat.
        assertEquals(listOf(listOf(3L, 2L), listOf(1L)), ids(e(3, "Group: An", "7"), e(2, "Group: Bo", "7"), e(1, "Cas", "8")))
        assertEquals(listOf(listOf(3L), listOf(2L), listOf(1L)), ids(e(3, "An"), e(2, "An", pkg = "other"), e(1, "An")))
        // No title and no chat: nothing says they belong together.
        assertEquals(2, ids(e(2, ""), e(1, "")).size)
        assertEquals(emptyList<List<Long>>(), ids())
    }

    @Test
    fun updateErrorsAreExplained() {
        assertEquals(R.string.err_connection, updateErrorText(java.net.UnknownHostException("api.github.com")))
        assertEquals(R.string.err_space, updateErrorText(java.io.IOException("write failed: ENOSPC (No space left on device)")))
        assertEquals(R.string.err_download, updateErrorText(UpdateError(R.string.err_download, "x")))
        assertEquals(R.string.err_other, updateErrorText(null))
    }

    @Test
    fun planWithoutTimeLimitTakesEverything() {
        val far = Restore.Entry(1, "app", "t", "x", 0, due = 9_999_999_999_999L, sticky = false)
        assertEquals(listOf(far) to emptyList<Restore.Entry>(), Restore.plan(listOf(far), emptySet(), Long.MAX_VALUE))
    }

    @Test
    fun afterRestartOnlyMissingOnesComeBack() {
        fun entry(id: Int, due: Long = 0) = Restore.Entry(id, "app", "t", "x", 0, due, false)
        val (back, later) = Restore.plan(listOf(entry(1), entry(2), entry(3, due = 50), entry(4, due = 200)), here = setOf(1), now = 100)
        assertEquals(listOf(2, 3), back.map { it.id })
        assertEquals(listOf(4), later.map { it.id })
    }
}
