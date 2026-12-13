package hotwirepagepool.decisions

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PagePoolMemoryTest {
    private val gigabyte = 1024L * 1024 * 1024

    @Test
    fun `live pages follow the phone's whole memory, not the app's heap`() {
        assertEquals(2, PagePoolMemory.capacityFor(2 * gigabyte, isLowRamDevice = false))
        assertEquals(4, PagePoolMemory.capacityFor(3 * gigabyte, isLowRamDevice = false))
        assertEquals(6, PagePoolMemory.capacityFor(4 * gigabyte, isLowRamDevice = false))
        assertEquals(6, PagePoolMemory.capacityFor(12 * gigabyte, isLowRamDevice = false))
    }

    @Test
    fun `a low-RAM phone keeps two live pages whatever it reports`() {
        assertEquals(2, PagePoolMemory.capacityFor(8 * gigabyte, isLowRamDevice = true))
    }

    private fun memory(availMem: Long, threshold: Long = gigabyte / 4, lowMemory: Boolean = false): ActivityManager.MemoryInfo {
        val memory = ActivityManager.MemoryInfo()
        memory.availMem = availMem
        memory.threshold = threshold
        memory.lowMemory = lowMemory
        return memory
    }

    @Test
    fun `memory is short once the system says so, or once it is close to the point it starts killing apps`() {
        assertTrue(PagePoolMemory.shortOfMemory(memory(availMem = 2 * gigabyte, lowMemory = true)))
        assertTrue(PagePoolMemory.shortOfMemory(memory(availMem = gigabyte / 3)))
        assertFalse(PagePoolMemory.shortOfMemory(memory(availMem = 2 * gigabyte)))
    }

    private val droppable = listOf(1, 2, 3, 4, 5)

    private fun freedAt(level: Int) = PagePoolMemory(RuntimeEnvironment.getApplication()).toFreeOnTrim(level, droppable)

    @Suppress("DEPRECATION")
    @Test
    fun `the system running low on memory frees half the hidden pages, seen longest ago first`() {
        assertEquals(listOf(1, 2, 3), freedAt(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertEquals(listOf(1, 2, 3), freedAt(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
    }

    @Suppress("DEPRECATION")
    @Test
    fun `the system about to kill apps frees every hidden page`() {
        assertEquals(droppable, freedAt(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertEquals(droppable, freedAt(ComponentCallbacks2.TRIM_MEMORY_MODERATE))
        assertEquals(droppable, freedAt(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Suppress("DEPRECATION")
    @Test
    fun `the app going out of sight, or memory only starting to tighten, frees nothing`() {
        assertEquals(emptyList(), freedAt(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertEquals(emptyList(), freedAt(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
    }
}
