package org.espcode.ide.work

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/**
 * Keeps the process alive while long jobs (toolchain download, GCC compile) run, so Android does not
 * kill them the moment the user switches apps. Calls are reference counted: the foreground service
 * runs while at least one job is active.
 */
interface WorkGuard {
    fun begin(label: String)
    fun end()
}

object NoOpWorkGuard : WorkGuard {
    override fun begin(label: String) = Unit
    override fun end() = Unit
}

class AndroidWorkGuard(context: Context) : WorkGuard {
    private val appContext = context.applicationContext
    private val lock = Any()
    private var active = 0

    override fun begin(label: String) {
        synchronized(lock) {
            active++
            runCatching {
                ContextCompat.startForegroundService(
                    appContext,
                    Intent(appContext, WorkForegroundService::class.java)
                        .putExtra(WorkForegroundService.EXTRA_LABEL, label)
                )
            }
        }
    }

    override fun end() {
        synchronized(lock) {
            if (active > 0) active--
            if (active == 0) {
                runCatching {
                    appContext.stopService(Intent(appContext, WorkForegroundService::class.java))
                }
            }
        }
    }
}
