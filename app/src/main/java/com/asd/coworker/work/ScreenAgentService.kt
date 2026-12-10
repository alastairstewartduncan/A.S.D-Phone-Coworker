package com.asd.coworker.work

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.asd.coworker.CoworkerApp
import com.asd.coworker.agent.AgentTool
import com.asd.coworker.agent.arg
import com.asd.coworker.agent.optArg
import com.asd.coworker.agent.schema
import com.asd.coworker.agent.tool
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Lets the agent see and operate other apps: read what's on screen, tap, type, scroll, go back/home.
 * The user switches it on in Android's Accessibility settings; tap/type/scroll ask for approval by default.
 */
class ScreenAgentService : AccessibilityService() {
    private var nodes: List<AccessibilityNodeInfo> = emptyList()

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** Numbered list of what's visible: text, buttons and input fields. */
    fun readScreen(): String {
        val root = rootInActiveWindow ?: return "Couldn't read the screen (no active window)."
        val found = mutableListOf<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40) return
            val text = n.text?.toString()?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            if (n.isVisibleToUser && (text.isNotEmpty() || desc.isNotEmpty() || n.isEditable || (n.isClickable && n.childCount == 0))) found += n
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        nodes = found
        val app = root.packageName?.toString().orEmpty()
        return buildString {
            appendLine("App: $app")
            found.take(150).forEachIndexed { i, n ->
                val kind = when {
                    n.isEditable -> "input"
                    n.isClickable || n.parentClickable() -> "button"
                    n.isScrollable -> "list"
                    else -> "text"
                }
                val label = listOf(n.text?.toString(), n.contentDescription?.toString()).filterNot { it.isNullOrBlank() }.joinToString(" / ")
                appendLine("[$i] $kind: ${label.take(120).replace('\n', ' ')}")
            }
            if (found.size > 150) appendLine("…(${found.size - 150} more; scroll to see)")
        }
    }

    private fun AccessibilityNodeInfo.parentClickable(): Boolean {
        var p = parent; var d = 0
        while (p != null && d < 4) { if (p.isClickable) return true; p = p.parent; d++ }
        return false
    }

    private fun find(target: String): AccessibilityNodeInfo? {
        target.trim().trimStart('[').trimEnd(']').toIntOrNull()?.let { return nodes.getOrNull(it) }
        if (nodes.isEmpty()) readScreen()
        return nodes.firstOrNull { it.text?.toString().equals(target, true) || it.contentDescription?.toString().equals(target, true) }
            ?: nodes.firstOrNull { (it.text?.toString() ?: "").contains(target, true) || (it.contentDescription?.toString() ?: "").contains(target, true) }
    }

    suspend fun tap(target: String): String {
        val node = find(target) ?: return "Nothing on screen matches \"$target\". Read the screen first."
        var n: AccessibilityNodeInfo? = node
        while (n != null && !n.isClickable) n = n.parent
        if (n != null && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return "Tapped \"${label(node)}\"."
        val r = Rect().also { node.getBoundsInScreen(it) }
        return if (gesture(r.exactCenterX(), r.exactCenterY(), r.exactCenterX(), r.exactCenterY(), 60)) "Tapped \"${label(node)}\"." else "Couldn't tap it."
    }

    fun type(target: String?, text: String): String {
        val node = target?.let { find(it) }?.takeIf { it.isEditable }
            ?: nodes.firstOrNull { it.isEditable && it.isFocused }
            ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: nodes.firstOrNull { it.isEditable }
            ?: return "No text field found. Tap the field first."
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) "Typed into the field." else "Couldn't type there."
    }

    suspend fun scroll(direction: String): String {
        val down = direction.lowercase() !in setOf("up", "back", "backward")
        val scrollable = nodes.firstOrNull { it.isScrollable } ?: run { readScreen(); nodes.firstOrNull { it.isScrollable } }
        if (scrollable != null && scrollable.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
            return "Scrolled ${if (down) "down" else "up"}."
        }
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val (from, to) = if (down) dm.heightPixels * 0.75f to dm.heightPixels * 0.3f else dm.heightPixels * 0.3f to dm.heightPixels * 0.75f
        return if (gesture(x, from, x, to, 350)) "Scrolled ${if (down) "down" else "up"}." else "Couldn't scroll."
    }

    private suspend fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean = suspendCancellableCoroutine { cont ->
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val ok = dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { if (cont.isActive) cont.resume(true) }
                override fun onCancelled(g: GestureDescription?) { if (cont.isActive) cont.resume(false) }
            },
            null,
        )
        if (!ok && cont.isActive) cont.resume(false)
    }

    private fun label(n: AccessibilityNodeInfo) = (n.text ?: n.contentDescription ?: "item").toString().take(60)

    companion object {
        @Volatile var instance: ScreenAgentService? = null

        fun isEnabled(context: Context): Boolean =
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?.contains("${context.packageName}/") == true
    }
}

private const val NOT_ON = "Screen control is off. Ask the user to turn on A.S.D Coworker in Android Settings → Accessibility " +
    "(Settings → Phone access → Screen control has a shortcut)."

/** Tools for operating other apps through the accessibility service. */
fun screenTools(app: CoworkerApp): List<AgentTool> = listOf(
    tool(
        "screen_read",
        "Read what's on the phone screen now (any app): numbered text, buttons and input fields. Use before tapping or typing.",
        schema(),
    ) {
        ScreenAgentService.instance?.readScreen() ?: NOT_ON
    },
    tool(
        "screen_tap",
        "Tap something on screen, by its [number] from screen_read or by its visible text.",
        schema("target" to "Number from screen_read (e.g. 12) or the button's text", required = listOf("target")),
    ) { args ->
        val s = ScreenAgentService.instance ?: return@tool NOT_ON
        val r = s.tap(args.arg("target"))
        delay(700)
        r
    },
    tool(
        "screen_type",
        "Type text into an input field on screen (the focused one, or a [number]/label from screen_read).",
        schema("text" to "Text to enter", "target" to "Optional field number or label", required = listOf("text")),
    ) { args ->
        ScreenAgentService.instance?.type(args.optArg("target"), args.arg("text")) ?: NOT_ON
    },
    tool(
        "screen_scroll",
        "Scroll the current screen.",
        schema("direction" to "down (default) or up"),
    ) { args ->
        val s = ScreenAgentService.instance ?: return@tool NOT_ON
        s.scroll(args.optArg("direction") ?: "down").also { delay(500) }
    },
    tool(
        "screen_action",
        "Press a system button.",
        schema("action" to "back, home, recents or notifications", required = listOf("action")),
    ) { args ->
        val s = ScreenAgentService.instance ?: return@tool NOT_ON
        val action = when (args.arg("action").lowercase()) {
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            else -> AccessibilityService.GLOBAL_ACTION_BACK
        }
        val ok = s.performGlobalAction(action)
        delay(600)
        if (ok) "Pressed ${args.arg("action")}." else "Couldn't do that."
    },
)
