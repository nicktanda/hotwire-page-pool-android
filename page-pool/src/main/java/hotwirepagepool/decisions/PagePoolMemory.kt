package hotwirepagepool.decisions

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context

/** How many pages the device can keep alive, and which to drop when memory runs low. */
internal class PagePoolMemory(private val context: Context) {
    companion object {
        private const val GIGABYTE = 1024L * 1024 * 1024
        private const val MEMORY_HEADROOM = 1.5

        /**
         * How many pages, including main, a device with [totalMemory] bytes of
         * RAM can keep alive. Every WebView shares one renderer process, so
         * this follows the device's memory rather than the app's heap. A page
         * out of sight is paused, so 2GB has room for main and the spare, 3GB
         * for two tabs as well, and more for every bottom bar tab.
         */
        fun capacityFor(totalMemory: Long, isLowRamDevice: Boolean): Int = when {
            isLowRamDevice || totalMemory <= 2 * GIGABYTE -> 2
            totalMemory <= 3 * GIGABYTE -> 4
            else -> 6
        }

        /** Whether memory is low, or within 1.5 times of where the system starts killing apps. */
        fun shortOfMemory(memory: ActivityManager.MemoryInfo): Boolean =
            memory.lowMemory || (memory.threshold > 0 && memory.availMem <= memory.threshold * MEMORY_HEADROOM)
    }

    private val manager get() = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

    /** Reads the device's current memory. Tests replace it. */
    var read: () -> ActivityManager.MemoryInfo = {
        ActivityManager.MemoryInfo().also { memory -> manager?.getMemoryInfo(memory) }
    }

    /**
     * Android 14 and later stopped telling an app in the foreground that
     * memory is low, so the pool checks this itself each time the user
     * navigates.
     */
    fun isShort(): Boolean = shortOfMemory(read())

    /** How many pages this device can keep alive, up to the number of [containers] the layout has. */
    fun capacity(containers: Int): Int {
        val manager = manager ?: return 2
        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        return capacityFor(memory.totalMem, manager.isLowRamDevice).coerceAtMost(containers)
    }

    /** Whether the system is about to kill the app at this trim [level], so every hidden page should go, typing or not. */
    @Suppress("DEPRECATION")
    fun freesEverything(level: Int): Boolean =
        level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL

    /** Which hidden pages to drop when the system asks for memory back, in the order [droppable] gives. */
    fun toFreeOnTrim(level: Int, droppable: List<Int>): List<Int> = when {
        freesEverything(level) -> droppable
        dropsHalf(level) -> droppable.take((droppable.size + 1) / 2)
        else -> emptyList()
    }

    /** Whether the system asking for memory back at [level] frees anything. The spare WebView always goes first. */
    fun freesAny(level: Int): Boolean = freesEverything(level) || dropsHalf(level)

    @Suppress("DEPRECATION")
    private fun dropsHalf(level: Int): Boolean =
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
}
