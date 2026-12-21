package io.github.saladin.golfwatch

import android.app.Application
import java.io.PrintWriter
import java.io.StringWriter

/** Keeps the last crash so the next launch can show it on screen. */
class GolfApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                getSharedPreferences("crash", 0).edit().putString("last", sw.toString().take(3000)).commit()
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(t, e)
        }
    }
}
