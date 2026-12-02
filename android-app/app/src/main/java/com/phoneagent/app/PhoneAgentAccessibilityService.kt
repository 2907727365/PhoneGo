package com.phoneagent.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.SparseArray
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger

/** Accessibility bridge for the phone's main screen and (API 30+) virtual displays. */
class PhoneAgentAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "accessibility service connected (API ${Build.VERSION.SDK_INT})")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** API 29 only exposes windows for the default display. */
    private fun windows(displayId: Int): List<AccessibilityWindowInfo> {
        if (displayId != 0 && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowsOnAllDisplays.get(displayId) ?: emptyList()
            } else {
                windows
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    companion object {
        private const val TAG = "Pairing"
        private const val MAX_NODES = 4000
        private val pool = Executors.newCachedThreadPool()
        private val seq = AtomicInteger()
        private val dumps = ConcurrentHashMap<Int, Future<String>>()
        private val actions = ConcurrentHashMap<Int, Future<Boolean>>()

        @Volatile var instance: PhoneAgentAccessibilityService? = null
            private set

        @JvmStatic fun beginDump(displayId: Int): Int {
            val id = seq.incrementAndGet()
            dumps[id] = pool.submit(Callable { dump(displayId) })
            return id
        }

        @JvmStatic fun pollDump(id: Int): String {
            val future = dumps[id] ?: return "<error>unknown dump</error>"
            if (!future.isDone) return ""
            dumps.remove(id)
            return runCatching { future.get() }.getOrElse { "<error>dump failed</error>" }
        }

        private fun action(block: () -> Boolean): Int {
            val id = seq.incrementAndGet()
            actions[id] = pool.submit(Callable(block))
            return id
        }

        @JvmStatic fun beginClick(displayId: Int, text: String) = action { clickText(displayId, text) }
        @JvmStatic fun beginScroll(displayId: Int, forward: Boolean) = action { scroll(displayId, forward) }
        @JvmStatic fun beginSetText(displayId: Int, value: String) = action { setText(displayId, value) }

        @JvmStatic fun pollAction(id: Int): Int {
            val future = actions[id] ?: return 0
            if (!future.isDone) return -1
            actions.remove(id)
            return runCatching { if (future.get()) 1 else 0 }.getOrDefault(0)
        }

        private fun displayWindows(displayId: Int): List<AccessibilityWindowInfo> =
            instance?.windows(displayId) ?: emptyList()

        @JvmStatic fun dump(displayId: Int): String {
            val windows = displayWindows(displayId)
            if (windows.isEmpty()) return "<error>no accessibility windows on display $displayId</error>"
            val out = StringBuilder("<hierarchy display=\"$displayId\">\n")
            var budget = MAX_NODES
            for (window in windows.sortedByDescending { if (it.isFocused) 2 else if (it.isActive) 1 else 0 }) {
                val root = window.root ?: continue
                try { budget = appendNode(out, root, 1, budget) } finally { root.recycle() }
                if (budget <= 0) break
            }
            return out.append("</hierarchy>").toString()
        }

        private fun appendNode(out: StringBuilder, node: AccessibilityNodeInfo, depth: Int, budget: Int): Int {
            if (budget <= 0) return 0
            val rect = Rect().also(node::getBoundsInScreen)
            fun esc(value: CharSequence?) = value?.toString()?.replace("&", "&amp;")
                ?.replace("\"", "&quot;")?.replace("<", "&lt;")?.replace(">", "&gt;")
            out.append("  ".repeat(depth)).append("<node class=\"")
                .append(esc(node.className)?.substringAfterLast('.') ?: "")
                .append("\" bounds=\"[").append(rect.left).append(',').append(rect.top)
                .append("][").append(rect.right).append(',').append(rect.bottom).append("]\"")
            esc(node.packageName)?.let { out.append(" package=\"").append(it).append('\"') }
            esc(node.text)?.takeIf { it.isNotBlank() }?.let { out.append(" text=\"").append(it).append('\"') }
            esc(node.contentDescription)?.takeIf { it.isNotBlank() }?.let { out.append(" content-desc=\"").append(it).append('\"') }
            if (node.isClickable) out.append(" clickable=\"true\"")
            if (node.isEditable) out.append(" editable=\"true\"")
            if (node.isScrollable) out.append(" scrollable=\"true\"")
            if (node.isChecked) out.append(" checked=\"true\"")
            if (node.isSelected) out.append(" selected=\"true\"")
            if (node.childCount == 0) return budget - 1.also { out.append("/>\n") }
            out.append(">\n")
            var left = budget - 1
            for (i in 0 until node.childCount) {
                if (left <= 0) break
                val child = node.getChild(i) ?: continue
                try { left = appendNode(out, child, depth + 1, left) } finally { child.recycle() }
            }
            out.append("  ".repeat(depth)).append("</node>\n")
            return left
        }

        private fun find(node: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean, depth: Int = 0): AccessibilityNodeInfo? {
            if (depth > 40) return null
            if (predicate(node)) return AccessibilityNodeInfo.obtain(node)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val found = try { find(child, predicate, depth + 1) } finally { child.recycle() }
                if (found != null) return found
            }
            return null
        }

        @JvmStatic fun clickText(displayId: Int, text: String): Boolean {
            for (window in displayWindows(displayId)) {
                val root = window.root ?: continue
                try {
                    val match = find(root) { (it.text?.toString() + " " + it.contentDescription).contains(text) } ?: continue
                    try {
                        var target = match
                        repeat(8) { if (!target.isClickable && target.parent != null) target = target.parent }
                        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    } finally { match.recycle() }
                } finally { root.recycle() }
            }
            return false
        }

        @JvmStatic fun scroll(displayId: Int, forward: Boolean): Boolean {
            for (window in displayWindows(displayId)) {
                val root = window.root ?: continue
                try {
                    val node = find(root) { it.isScrollable } ?: continue
                    try { return node.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) }
                    finally { node.recycle() }
                } finally { root.recycle() }
            }
            return false
        }

        @JvmStatic fun setText(displayId: Int, value: String): Boolean {
            for (window in displayWindows(displayId)) {
                val root = window.root ?: continue
                try {
                    val field = find(root) { it.isEditable } ?: continue
                    try {
                        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
                        return field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    } finally { field.recycle() }
                } finally { root.recycle() }
            }
            return false
        }

        @JvmStatic fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 300): Boolean {
            val service = instance ?: return false
            val path = Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }
            val gesture = android.accessibilityservice.GestureDescription.Builder()
                .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, durationMs)).build()
            return service.dispatchGesture(gesture, null, null)
        }

        @JvmStatic fun scanPairingDialog(): String {
            val service = instance ?: return ""
            val settings = runCatching {
                service.packageManager.resolveActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS), 0)?.activityInfo?.packageName
            }.getOrNull() ?: "com.android.settings"
            val lines = mutableListOf<String>()
            fun collect(node: AccessibilityNodeInfo, depth: Int) {
                if (depth > 40) return
                node.text?.toString()?.let(lines::add)
                node.contentDescription?.toString()?.let(lines::add)
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    try { collect(child, depth + 1) } finally { child.recycle() }
                }
            }
            for (window in service.windows(0)) {
                val root = window.root ?: continue
                try {
                    if (root.packageName?.toString() != settings) continue
                    collect(root, 0)
                } finally { root.recycle() }
            }
            val code = lines.map { it.filterNot(Char::isWhitespace) }.filter { it.matches(Regex("\\d{6}")) }.distinct().singleOrNull() ?: return ""
            val address = lines.flatMap { Regex("(?<![\\w.:])(\\d{1,3}(?:\\.\\d{1,3}){3}:\\d{1,5})(?![\\w.:])").findAll(it).map { m -> m.value }.toList() }.distinct().singleOrNull() ?: return ""
            return "$code@$address"
        }
    }
}
