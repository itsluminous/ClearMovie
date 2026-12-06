package com.itsluminous.clearmovie

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry

/**
 * Whom Android keeps the screen on for (cm-screen-always-on), as the system itself reports it, so a test
 * proves the screen is held and not only that a window asks for it. Neither dump is Android's API, so it
 * reads both: `dumpsys window`'s hold line names the window, and when a version prints no such line, the
 * window manager's screen wake lock in `dumpsys power` names the app it is held for (its work source uid).
 * With neither one, nothing is held, so a test that expects a hold fails rather than passing unchecked.
 */
object ScreenHold {
    private const val HOLD_LINE = "mHoldScreenWindow="

    private fun shell(command: String): String {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        return ParcelFileDescriptor
            .AutoCloseInputStream(automation.executeShellCommand(command))
            .use { it.readBytes().decodeToString() }
    }

    /** What the system says now: the hold line, or else the window manager's wake lock line (null when none). */
    fun describe(): String {
        val line =
            shell("dumpsys window")
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith(HOLD_LINE) }
        return line ?: "no hold line; wake lock: ${windowManagerLock() ?: "none"}"
    }

    /**
     * Whether the screen is held for a window whose name contains [window] (from the hold line), or,
     * where the dump has no hold line, for the app with [uid] (from the window manager's wake lock).
     */
    fun heldFor(
        window: String,
        uid: Int,
    ): Boolean {
        val line =
            shell("dumpsys window")
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith(HOLD_LINE) }
        if (line != null) return line.contains(window)
        val lock = windowManagerLock() ?: return false
        // The uid whole, wherever it stands in the work source (`ws=WorkSource{10157 com.example}`, or with others).
        return Regex("WorkSource\\{([^}]*[ ,])?$uid[ ,}]").containsMatchIn(lock)
    }

    /**
     * The window manager's screen wake lock in the list of locks held now (not the log of past ones): the
     * phone's own display's (`WindowManager/displayId:0` since Android 14), else the only one there is.
     */
    private fun windowManagerLock(): String? {
        val locks =
            shell("dumpsys power")
                .lineSequence()
                .dropWhile { !it.startsWith("Wake Locks:") }
                .drop(1)
                .takeWhile { it.isNotBlank() }
                .map { it.trim() }
                .filter { it.contains("'WindowManager") }
                .toList()
        return locks.firstOrNull { it.contains("displayId:0'") } ?: locks.firstOrNull()
    }
}
