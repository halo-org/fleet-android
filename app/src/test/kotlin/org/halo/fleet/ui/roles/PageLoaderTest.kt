package org.halo.fleet.ui.roles

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.halo.fleet.api.ApiError
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

/** Pages say they are loading only once it takes a while, keep what they show through a reload, and say when a role is missing. */
@OptIn(ExperimentalCoroutinesApi::class)
class PageLoaderTest {

    @Test
    fun `loading is said after half a second`() = runTest {
        val loader = PageLoader(this) {
            delay(2_000)
            "role"
        }
        loader.load()
        runCurrent()
        assertEquals(PageLoad.Loading(slow = false), loader.state)
        advanceTimeBy(499)
        assertEquals(PageLoad.Loading(slow = false), loader.state)
        advanceTimeBy(2)
        assertEquals(PageLoad.Loading(slow = true), loader.state)
        advanceUntilIdle()
        assertEquals(PageLoad.Loaded("role"), loader.state)
    }

    @Test
    fun `a missing role needs no detail, other failures give one`() = runTest {
        var failure: Exception = ApiError(404, "role_not_found", "Role not found")
        val loader = PageLoader<String>(this, { roleLoadError("reviewer", it) }) { throw failure }
        loader.load()
        advanceUntilIdle()
        assertEquals(PageLoad.Failed(missing = true, detail = null), loader.state)

        failure = IOException("offline")
        loader.load()
        advanceUntilIdle()
        assertEquals(PageLoad.Failed(missing = false, detail = "Could not reach Fleet."), loader.state)
    }

    @Test
    fun `a missing role is not retried, while a failed load is`() {
        assertEquals(PageLoad.Failed(missing = true, detail = null), roleLoadError("reviewer", ApiError(404, null, "Not found")))
        assertEquals(PageLoad.Failed(missing = false, detail = "Bad gateway"), roleLoadError("reviewer", ApiError(502, null, "Bad gateway")))
        assertEquals(false, roleLoadError("reviewer", IOException("Failed to fetch")).missing)
        // Only a role by name can be missing. The list failing to load is always retried.
        assertEquals(false, roleLoadError(null, ApiError(404, null, "")).missing)
    }

    @Test
    fun `a reload keeps the page in view and keeps it when it fails`() = runTest {
        var next: () -> String = { "first" }
        val loader = PageLoader(this) { next() }
        loader.load()
        advanceUntilIdle()

        next = { throw IOException("offline") }
        loader.load()
        runCurrent()
        assertEquals(PageLoad.Loaded("first"), loader.state)
        advanceUntilIdle()
        assertEquals(PageLoad.Loaded("first"), loader.state)
    }

    @Test
    fun `a page loaded on an earlier visit shows at once and loads again behind`() = runTest {
        val pages = PageCache()
        val first = PageLoader(this, pages = pages, key = "role:reviewer") { "first" }
        first.load()
        advanceUntilIdle()

        var next: () -> String = { "second" }
        val visit = PageLoader(this, pages = pages, key = "role:reviewer") { delay(1_000); next() }
        assertEquals(PageLoad.Loaded("first"), visit.state)
        visit.load()
        advanceUntilIdle()
        assertEquals(PageLoad.Loaded("second"), visit.state)

        next = { throw IOException("offline") }
        val offline = PageLoader(this, pages = pages, key = "role:reviewer") { next() }
        offline.load()
        advanceUntilIdle()
        assertEquals(PageLoad.Loaded("second"), offline.state)
    }

    @Test
    fun `a page from an earlier visit gives way when it is missing now`() = runTest {
        val pages = PageCache()
        PageLoader(this, pages = pages, key = "role:reviewer") { "role" }.load()
        advanceUntilIdle()

        val visit = PageLoader<String>(this, { roleLoadError("reviewer", it) }, pages, "role:reviewer") {
            throw ApiError(404, "role_not_found", "Role not found")
        }
        visit.load()
        advanceUntilIdle()

        assertEquals(PageLoad.Failed(missing = true, detail = null), visit.state)
        assertEquals(PageLoad.Loading(), PageLoader(this, pages = pages, key = "role:reviewer") { "role" }.state)
    }
}
