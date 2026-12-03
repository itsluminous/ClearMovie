package com.itsluminous.clearmovie.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Writes what a screenshot shows as text, beside it: the words, content description and
 * bounds of every node in every window on the screen (dialogs and sheets too).
 * scripts/help-annotate.py places the help pictures' marks from it by the app's own
 * strings, so one picture spec fits every language (help/STYLE.md).
 */
object ScreenNodes {
    /** [width] and [height] are the full screenshot's; [scale] is how much the saved picture was scaled. */
    fun write(
        automation: UiAutomation,
        file: File,
        width: Int,
        height: Int,
        scale: Float,
    ) {
        val info = automation.serviceInfo
        if (info != null && info.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS == 0) {
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            automation.serviceInfo = info
        }
        val nodes = JSONArray()
        val windows = automation.windows
        if (windows.isEmpty()) {
            automation.rootInActiveWindow?.let { walk(it, 0, nodes) }
        } else {
            windows.forEach { window -> window.root?.let { walk(it, window.layer, nodes) } }
        }
        val dump =
            JSONObject()
                .put("width", width)
                .put("height", height)
                .put("scale", scale.toDouble())
                .put("nodes", nodes)
        file.writeText(dump.toString())
    }

    private fun walk(
        node: AccessibilityNodeInfo,
        layer: Int,
        out: JSONArray,
    ) {
        val text = node.text?.toString().orEmpty()
        val desc = node.contentDescription?.toString().orEmpty()
        if (text.isNotBlank() || desc.isNotBlank() || node.isClickable) {
            val r = Rect().also(node::getBoundsInScreen)
            out.put(
                JSONObject()
                    .put("text", text)
                    .put("desc", desc)
                    .put("click", node.isClickable)
                    .put("layer", layer)
                    .put("bounds", JSONArray(listOf(r.left, r.top, r.right, r.bottom))),
            )
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, layer, out) }
    }
}
