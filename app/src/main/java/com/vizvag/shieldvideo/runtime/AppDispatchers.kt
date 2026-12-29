package com.vizvag.shieldvideo.runtime

import android.os.Process
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ThreadContextElement
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Dispatchers for work which must never compete equally with input and rendering.
 *
 * The limited pools prevent a library/index refresh from occupying every worker and the
 * thread-context element applies Android's background scheduling priority while each
 * coroutine is running. The old priority is restored because Dispatchers.IO/Default share
 * their workers with the rest of the process.
 */
object AppDispatchers {
    @OptIn(ExperimentalCoroutinesApi::class)
    val BackgroundIo: CoroutineContext =
        Dispatchers.IO.limitedParallelism(2) + BackgroundThreadPriority

    @OptIn(ExperimentalCoroutinesApi::class)
    val BackgroundCpu: CoroutineContext =
        Dispatchers.Default.limitedParallelism(1) + BackgroundThreadPriority

    /** Raise the Android main thread above ordinary app work. Call only from the main thread. */
    fun prioritizeUiThread() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY) }
    }
}

private object BackgroundThreadPriority :
    ThreadContextElement<Int>,
    AbstractCoroutineContextElement(Key) {

    private object Key : CoroutineContext.Key<BackgroundThreadPriority>

    override fun updateThreadContext(context: CoroutineContext): Int {
        val previous = runCatching { Process.getThreadPriority(Process.myTid()) }
            .getOrDefault(Process.THREAD_PRIORITY_DEFAULT)
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
        return previous
    }

    override fun restoreThreadContext(context: CoroutineContext, oldState: Int) {
        runCatching { Process.setThreadPriority(oldState) }
    }
}
