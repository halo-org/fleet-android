package org.halo.fleet.ui.usage

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.TestScope
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.usage.Dimension
import org.halo.fleet.usage.OTHER_SLOT
import org.halo.fleet.usage.Period
import org.halo.fleet.usage.UsageReader
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class UsageScreenModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val zone = ZoneId.of("America/New_York")
    private val now = Instant.parse("2026-12-08T14:25:00Z").toEpochMilli()

    /** Requests the model made, each answered when its deferred completes. */
    private val requests = ArrayList<Pair<String, CompletableDeferred<ApiResponse>>>()
    private val reader = UsageReader(
        read = { path -> CompletableDeferred<ApiResponse>().also { requests += path to it }.await() },
        work = dispatcher,
    )

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun model(choices: UsageChoices = UsageChoices()) = UsageScreenModel(reader, choices, now = { now }, zone = { zone }, work = dispatcher)

    private fun answer(index: Int, json: String) = requests[index].second.complete(ApiResponse(Json.parseToJsonElement(json), "1"))

    private fun total(start: Long, model: String, role: String, tokens: Long, kind: String = "model_response") =
        """{"start":$start,"model":{"provider_id":"openai","model_id":"$model"},"role":"$role","kind":"$kind","input":$tokens,"output":0,"cache_read":0,"cache_write":0,"requests":1}"""

    private val today = Instant.parse("2026-12-08T05:00:00Z").toEpochMilli()

    @Test
    fun `a read in progress keeps what was shown, dims once slow, and only the latest read shows`() = runTest(dispatcher) {
        val model = model()
        model.load()
        runCurrent()
        answer(0, "[${total(today, "gpt-5", "coder", 100)}]")
        runCurrent()
        assertEquals(100L, model.view!!.sum!!.tokens)

        model.choosePeriod(Period.Day)
        runCurrent()
        assertFalse(model.slow)
        advanceTimeBy(UsageScreenModel.SLOW_MILLIS + 1)
        assertTrue(model.slow)
        assertEquals(Period.Week, model.view!!.period)

        // A newer read replaces the slow one, whose answer is then ignored.
        model.choosePeriod(Period.Month)
        runCurrent()
        answer(1, "[${total(now - 3_600_000, "o3", "coder", 7)}]")
        answer(2, "[${total(today, "gpt-5", "coder", 300)}]")
        runCurrent()
        assertEquals(Period.Month, model.view!!.period)
        assertEquals(300L, model.view!!.sum!!.tokens)
        assertFalse(model.slow)
    }

    @Test
    fun `a failed read says why and a 404 means Fleet does not record usage`() = runTest(dispatcher) {
        val model = model()
        model.load()
        runCurrent()
        requests[0].second.completeExceptionally(ApiError(500, "internal_error", "Fleet could not read usage."))
        runCurrent()
        assertEquals("Fleet could not read usage.", model.failure)
        assertNull(model.view)

        model.load()
        runCurrent()
        requests[1].second.completeExceptionally(ApiError(404, "not_found", "Not found"))
        runCurrent()
        assertNull(model.failure)
        assertFalse(model.view!!.recorded)
        assertFalse(reader.available.value)
    }

    @Test
    fun `choosing a model shows its roles, keeps through a period change, and clearing returns to models`() = runTest(dispatcher) {
        val choices = UsageChoices()
        val model = model(choices)
        model.load()
        runCurrent()
        answer(0, "[${total(today, "gpt-5", "coder", 100)},${total(today, "gpt-5", "reviewer", 50)},${total(today, "o3", "coder", 10)}]")
        runCurrent()
        assertEquals(listOf("""["openai","gpt-5"]""", """["openai","o3"]"""), model.view!!.series.map { it.key })

        model.choose("""["openai","gpt-5"]""")
        runCurrent()
        val filtered = model.view!!
        assertEquals(Dimension.Role, filtered.by)
        assertEquals(listOf("coder", "reviewer"), filtered.series.map { it.key })
        assertEquals(150L, filtered.sum!!.tokens)
        assertEquals("gpt-5", filtered.chosen!!.name.name)
        assertEquals(0, filtered.chosen?.slot)

        model.choosePeriod(Period.Day)
        runCurrent()
        answer(1, "[${total(now - 3_600_000, "o3", "coder", 7)}]")
        runCurrent()
        // Nothing for gpt-5 in the last day, still narrowed to it.
        assertNull(model.view!!.sum)
        assertNotNull(model.view!!.chosen)

        model.chooseDimension(Dimension.Role)
        model.clearFilter()
        runCurrent()
        assertNull(choices.filter)
        assertEquals(Dimension.Model, model.view!!.by)
    }

    @Test
    fun `colors stay with their model while the app is open`() = runTest(dispatcher) {
        val choices = UsageChoices()
        val first = model(choices)
        first.load()
        runCurrent()
        answer(0, "[${total(today, "a", "coder", 100)},${total(today, "b", "coder", 50)}]")
        runCurrent()
        assertEquals(listOf(0, 1), first.view!!.series.map { it.slot })

        // Later b is largest, and keeps its color.
        val second = model(choices)
        assertEquals(Period.Week, second.view!!.period)
        second.load()
        runCurrent()
        answer(1, "[${total(today, "b", "coder", 500)},${total(today, "c", "coder", 50)}]")
        runCurrent()
        assertEquals(listOf(1, 2), second.view!!.series.map { it.slot })
    }

    @Test
    fun `series beyond the chart's own are gray, and Other holds them`() = runTest(dispatcher) {
        val model = model()
        model.load()
        runCurrent()
        answer(0, "[" + (1..8).joinToString(",") { total(today, "m$it", "coder", it * 10L) } + "]")
        runCurrent()
        val view = model.view!!
        assertEquals(8, view.series.size)
        assertEquals(listOf(OTHER_SLOT, OTHER_SLOT, OTHER_SLOT), view.series.drop(5).map { it.slot })
        assertTrue(view.stacked.last().other)
        assertEquals(60L, view.stacked.last().tokens)
    }

    @Test
    fun `retrying shows loading rather than the failure, and a failure keeps the usage read before for next time`() = runTest(dispatcher) {
        val choices = UsageChoices()
        val model = model(choices)
        model.load()
        runCurrent()
        answer(0, "[${total(today, "gpt-5", "coder", 100)}]")
        runCurrent()

        model.load()
        runCurrent()
        requests[1].second.completeExceptionally(ApiError(500, "internal_error", "Broken"))
        runCurrent()
        assertEquals("Broken", model.failure)

        model.load()
        assertNull(model.failure)
        assertNull(model.view)
        advanceTimeBy(UsageScreenModel.SLOW_MILLIS + 1)
        assertTrue(model.slow)

        // Opened again, Usage shows what it read last at once.
        assertEquals(100L, model(choices).view!!.sum!!.tokens)
    }

    @Test
    fun `opened again, Usage shows what it read last and reads anew behind it, keeping it if that fails`() = runTest(dispatcher) {
        val choices = UsageChoices()
        model(choices).apply { open() }
        runCurrent()
        answer(0, "[${total(today, "gpt-5", "coder", 100)}]")
        runCurrent()

        val again = model(choices)
        again.open()
        advanceTimeBy(UsageScreenModel.SLOW_MILLIS + 1)
        assertFalse(again.slow)
        assertEquals(100L, again.view!!.sum!!.tokens)
        requests[1].second.completeExceptionally(ApiError(500, "internal_error", "Broken"))
        runCurrent()
        assertNull(again.failure)
        assertEquals(100L, again.view!!.sum!!.tokens)

        val third = model(choices)
        third.open()
        runCurrent()
        answer(2, "[${total(today, "gpt-5", "coder", 400)}]")
        runCurrent()
        assertEquals(400L, third.view!!.sum!!.tokens)
    }

    @Test
    fun `a pull shows its indicator until the read ends, without dimming the page`() = runTest(dispatcher) {
        val model = model()
        model.open()
        runCurrent()
        answer(0, "[${total(today, "gpt-5", "coder", 100)}]")
        runCurrent()
        assertFalse(model.refreshing)

        model.pull()
        assertTrue(model.refreshing)
        advanceTimeBy(UsageScreenModel.SLOW_MILLIS + 1)
        assertFalse(model.slow)
        answer(1, "[${total(today, "gpt-5", "coder", 200)}]")
        runCurrent()
        assertFalse(model.refreshing)
        assertEquals(200L, model.view!!.sum!!.tokens)

        // A pull that fails says why, as Refresh does.
        model.pull()
        runCurrent()
        requests[2].second.completeExceptionally(ApiError(500, "internal_error", "Broken"))
        runCurrent()
        assertFalse(model.refreshing)
        assertEquals("Broken", model.failure)
    }

    /** Totals the page only when released, to change the choices while it does. */
    private class HeldWork : CoroutineDispatcher() {
        val held = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            held += block
        }
    }

    private fun TestScope.settle(work: HeldWork) {
        runCurrent()
        while (work.held.isNotEmpty()) {
            work.held.removeFirst().run()
            runCurrent()
        }
    }

    @Test
    fun `a read that ends while the choices change shows them, and a failed one leaves nothing to come back`() = runTest(dispatcher) {
        val work = HeldWork()
        val choices = UsageChoices()
        val model = UsageScreenModel(reader, choices, now = { now }, zone = { zone }, work = work)
        model.open()
        runCurrent()
        answer(0, "[${total(today, "gpt-5", "coder", 100)},${total(today, "o3", "reviewer", 10)}]")
        settle(work)
        assertEquals(Dimension.Model, model.view!!.by)

        // The read is totalled by model while Role is chosen.
        model.pull()
        runCurrent()
        answer(1, "[${total(today, "gpt-5", "coder", 200)},${total(today, "o3", "reviewer", 10)}]")
        runCurrent()
        model.chooseDimension(Dimension.Role)
        settle(work)
        assertEquals(Dimension.Role, model.view!!.by)
        assertEquals(210L, model.view!!.sum!!.tokens)
        assertEquals(Dimension.Role, choices.last!!.by)

        // Model is chosen while a pull fails: nothing shows the old usage again.
        model.pull()
        runCurrent()
        model.chooseDimension(Dimension.Model)
        runCurrent()
        requests[2].second.completeExceptionally(ApiError(500, "internal_error", "Broken"))
        settle(work)
        assertEquals("Broken", model.failure)
        assertNull(model.view)
    }

    @Test
    fun `opened again after a period failed, Usage reads that period rather than show another`() = runTest(dispatcher) {
        val choices = UsageChoices()
        val first = model(choices)
        first.open()
        runCurrent()
        answer(0, "[${total(today, "gpt-5", "coder", 100)}]")
        runCurrent()
        first.choosePeriod(Period.Day)
        runCurrent()
        requests[1].second.completeExceptionally(ApiError(500, "internal_error", "Broken"))
        runCurrent()

        val again = model(choices)
        again.open()
        assertNull(again.view)
        runCurrent()
        assertTrue(requests[2].first.contains("interval=hour"))
        requests[2].second.completeExceptionally(ApiError(500, "internal_error", "Broken"))
        runCurrent()
        assertEquals("Broken", again.failure)
    }

    @Test
    fun `opened again after the choices changed without usage to show, the usage read last shows them`() = runTest(dispatcher) {
        val choices = UsageChoices()
        val first = model(choices)
        first.open()
        runCurrent()
        answer(0, "[${total(today, "gpt-5", "coder", 100)}]")
        runCurrent()
        first.load()
        runCurrent()
        requests[1].second.completeExceptionally(ApiError(500, "internal_error", "Broken"))
        runCurrent()
        first.chooseDimension(Dimension.Role)

        val again = model(choices)
        again.open()
        runCurrent()
        assertEquals(Dimension.Role, again.view!!.by)
    }

    @Test
    fun `an old read that finds no usage does not hide Usage after a newer one found it`() = runTest(dispatcher) {
        val model = model()
        model.load()
        runCurrent()
        model.choosePeriod(Period.Day)
        runCurrent()
        answer(1, "[]")
        runCurrent()
        assertTrue(reader.available.value)
        requests[0].second.completeExceptionally(ApiError(404, "not_found", "Not found"))
        runCurrent()
        assertTrue(reader.available.value)
        assertEquals(Period.Day, model.view!!.period)
    }
}
