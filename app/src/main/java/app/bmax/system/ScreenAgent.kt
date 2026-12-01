package app.bmax.system

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.bmax.core.ToolCall
import kotlinx.coroutines.delay

/**
 * Optional "Screen actions": lets Max work *inside* other apps, like a person would:
 * tap a button by its name, type into a field, search in the current app, scroll, and read
 * what's on screen (so Title / Redact / Tongue can work on it). Everything is processed on the
 * phone and nothing is stored or sent anywhere. It never types into password fields.
 */
class ScreenService : AccessibilityService() {
    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    companion object {
        @Volatile internal var instance: ScreenService? = null
        val on: Boolean get() = instance != null

        fun enabled(ctx: Context): Boolean {
            if (on) return true
            val list = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return list.split(':').any { it.equals("${ctx.packageName}/${ScreenService::class.java.name}", true) || it.equals("${ctx.packageName}/.system.ScreenService", true) }
        }
    }
}

object ScreenAgent {
    private val svc get() = ScreenService.instance

    /** The app currently on screen (not Bmax's own overlay). */
    fun currentPackage(): String? = root()?.packageName?.toString()

    /** The app window the user is looking at: an application window (not the status bar), not Max's overlay. */
    private fun root(): AccessibilityNodeInfo? {
        val s = svc ?: return null
        val apps = runCatching { s.windows }.getOrNull().orEmpty()
            .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { w -> w.root?.let { w to it } }
            .filter { (_, r) -> r.packageName?.toString() != s.packageName }
        return (apps.firstOrNull { it.first.isFocused } ?: apps.firstOrNull { it.first.isActive } ?: apps.firstOrNull())?.second
            ?: s.rootInActiveWindow?.takeIf { it.packageName?.toString() != s.packageName }
    }

    /** Waits (up to [ms]) until [pkg] is the app on screen and has drawn its content. */
    suspend fun waitForApp(pkg: String, ms: Long = 3_500): Boolean {
        if (svc == null) { delay(900); return false }
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            val r = root()
            if (r?.packageName?.toString() == pkg && r.childCount > 0) { delay(350); return true }
            delay(150)
        }
        return false
    }

    /** Retries [find] for up to [ms] while the screen loads. */
    private suspend fun <T> retry(ms: Long = 3_000, find: () -> T?): T? {
        val end = System.currentTimeMillis() + ms
        while (true) {
            find()?.let { return it }
            if (System.currentTimeMillis() > end) return null
            delay(200)
        }
    }

    private fun walk(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int = 0) {
        if (n == null || depth > 40 || out.size > 1500) return
        out += n
        for (i in 0 until n.childCount) walk(n.getChild(i), out, depth + 1)
    }

    private fun nodes(): List<AccessibilityNodeInfo> = ArrayList<AccessibilityNodeInfo>().also { walk(root(), it) }

    private fun AccessibilityNodeInfo.label(): String = listOfNotNull(
        text?.toString(), contentDescription?.toString(), if (Build.VERSION.SDK_INT >= 26) hintText?.toString() else null,
        viewIdResourceName?.substringAfterLast('/')?.replace('_', ' '),
    ).joinToString(" ").trim()

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

    private fun score(label: String, q: String): Double {
        val l = norm(label); val n = norm(q)
        if (l.isEmpty() || n.isEmpty()) return 0.0
        return when {
            l == n -> 1.0
            l.startsWith(n) -> 0.92
            Regex("\\b${Regex.escape(n)}\\b").containsMatchIn(l) -> 0.86
            l.contains(n) -> 0.75
            n.split(' ').all { w -> l.contains(w) } -> 0.7
            else -> 0.0
        }
    }

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        var hops = 0
        while (c != null && hops < 6) { if (c.isClickable && c.isEnabled) return c; c = c.parent; hops++ }
        return null
    }

    private fun visible(n: AccessibilityNodeInfo) = n.isVisibleToUser

    private fun findTarget(target: String): AccessibilityNodeInfo? =
        nodes().filter { visible(it) && !it.isEditable }.map { it to score(it.label(), target) }.filter { it.second >= 0.7 }
            .sortedWith(compareByDescending<Pair<AccessibilityNodeInfo, Double>> { it.second }.thenByDescending { clickable(it.first) != null })
            .firstOrNull()?.first

    /** First item of the main list/results (for "tap the first result"). */
    private fun firstItem(): AccessibilityNodeInfo? {
        val list = nodes().filter { it.isScrollable && visible(it) && it.childCount > 0 }
            .maxByOrNull { Rect().also { r -> it.getBoundsInScreen(r) }.let { r -> r.width() * r.height() } } ?: return null
        // A result is a full-width row with words in it; small buttons ("More options") are not.
        val lb = Rect().also { list.getBoundsInScreen(it) }
        val minH = (48 * (svc?.resources?.displayMetrics?.density ?: 2.6f)).toInt()
        val rows = ArrayList<AccessibilityNodeInfo>().also { walk(list, it) }.filter { n ->
            val r = Rect().also { n.getBoundsInScreen(it) }
            n.isClickable && n.isVisibleToUser && r.width() >= lb.width() * 0.7 && r.height() >= minH && r.bottom <= lb.bottom + 2 &&
                ArrayList<AccessibilityNodeInfo>().also { walk(n, it) }.any { !(it.text ?: it.contentDescription).isNullOrBlank() }
        }.sortedBy { Rect().also { r -> it.getBoundsInScreen(r) }.top }
        rows.firstOrNull()?.let { return it }
        for (i in 0 until list.childCount) {
            val ch = list.getChild(i) ?: continue
            if (!ch.isVisibleToUser) continue
            val sub = ArrayList<AccessibilityNodeInfo>().also { walk(ch, it) }
            val texts = sub.mapNotNull { (it.text ?: it.contentDescription)?.toString()?.trim() }
            if (texts.any { Regex("\\b(?:sponsored|promoted)\\b|^ads?$|^ad\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) }) continue // skip ads
            // The row itself (largest clickable), not a small button inside it.
            val c = sub.filter { it.isClickable && it.isVisibleToUser }
                .maxByOrNull { Rect().also { r -> it.getBoundsInScreen(r) }.let { r -> r.width() * r.height() } } ?: continue
            val hasText = c.label().isNotBlank() || texts.any { it.isNotBlank() }
            if (hasText) return c
        }
        return null
    }

    suspend fun tapFirst(): String {
        if (svc == null) throw IllegalStateException(NEED)
        val n = retry { firstItem() } ?: return "Couldn't find a result to tap"
        val name = ArrayList<AccessibilityNodeInfo>().also { walk(n, it) }
            .firstNotNullOfOrNull { (it.text ?: it.contentDescription)?.toString()?.lineSequence()?.firstOrNull()?.takeIf { s -> s.isNotBlank() } }
        return if (n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) "Opened ${name?.let { "“${it.take(40)}”" } ?: "the first result"}" else "Couldn't tap the first result"
    }

    suspend fun tap(target: String): String {
        if (svc == null) throw IllegalStateException(NEED)
        // Wait for the screen, then scroll down through the page (up to 6 times) looking for it.
        var best = retry(2_000) { findTarget(target) }
        var scrolls = 0
        while (best == null && scrolls < 8) {
            val moved = scroll(true); scrolls++
            best = findTarget(target)
            if (best == null && !moved.startsWith("Scrolled")) break // reached the end
        }
        best ?: return "Couldn't find “$target” on screen"
        val c = clickable(best)
        if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return "Tapped “${target}”"
        val r = Rect().also { best.getBoundsInScreen(it) }
        return if (gesture(r.exactCenterX(), r.exactCenterY())) "Tapped “${target}”" else "Couldn't tap “$target”"
    }

    private fun editable(): AccessibilityNodeInfo? {
        val all = nodes().filter { it.isEditable && visible(it) && !it.isPassword }
        return all.firstOrNull { it.isFocused } ?: all.firstOrNull()
    }

    suspend fun type(text: String, submit: Boolean = false, pick: (() -> AccessibilityNodeInfo?)? = null): String {
        if (svc == null) throw IllegalStateException(NEED)
        if (nodes().any { it.isPassword && it.isFocused }) return "I don't type into password fields"
        val find = pick ?: ::editable
        var f = retry(2_000) { find() } ?: return "No text box on screen"
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        var ok = false
        repeat(4) { attempt ->
            if (ok) return@repeat
            f.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            if (attempt > 0) f.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            ok = f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (!ok) { delay(250); f = find() ?: f } // the box may have been replaced while opening
        }
        if (!ok) ok = paste(f, text)
        if (!ok) return "Couldn't type there"
        if (submit) {
            delay(200)
            val before = screenText(1500)
            if (Build.VERSION.SDK_INT >= 30) f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            // Wait for results; if enter did nothing, tap the suggestion that matches the query.
            if (retry(2_500) { screenText(1500).takeIf { it != before && !it.isNullOrBlank() } } == null) {
                nodes().firstOrNull { visible(it) && !it.isEditable && norm(it.label()) == norm(text) }?.let { clickable(it)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
            }
            delay(900) // let the results finish loading
        }
        return if (submit) "Searched “$text”" else "Typed “$text”"
    }

    /** Fallback for boxes that refuse direct text: paste it, then put your clipboard back. */
    private suspend fun paste(f: AccessibilityNodeInfo, text: String): Boolean {
        val s = svc ?: return false
        val cm = s.getSystemService(android.content.ClipboardManager::class.java) ?: return false
        val old = runCatching { cm.primaryClip }.getOrNull()
        return try {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Max", text))
            delay(80)
            f.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            f.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } finally {
            delay(150)
            runCatching { if (old != null) cm.setPrimaryClip(old) else if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip() }
        }
    }

    /** Search inside the app on screen: open its search box, type, press enter. */
    suspend fun search(query: String): String {
        if (svc == null) throw IllegalStateException(NEED)
        fun top(n: AccessibilityNodeInfo) = Rect().also { n.getBoundsInScreen(it) }.top
        // The app's main search lives at the top; "Ask…" boxes lower down are not it.
        fun searchField() = nodes().filter { it.isEditable && visible(it) && !it.isPassword && norm(it.label()).contains("search") }.minByOrNull(::top)
        fun searchButton() = nodes().filter { visible(it) && !it.isEditable && norm(it.label()).contains("search") && clickable(it) != null }.minByOrNull(::top)
        // Wait for either a search box or a search button to appear.
        val found = retry { searchField() ?: searchButton() } ?: return "This app has no search on screen"
        // The box that search opened: focused, or the top-most box (never a hidden "Ask…" box further down).
        fun opened(): AccessibilityNodeInfo? {
            val boxes = nodes().filter { it.isEditable && visible(it) && !it.isPassword }
            return boxes.firstOrNull { it.isFocused } ?: boxes.filter { top(it) < (svc?.resources?.displayMetrics?.heightPixels ?: 2400) / 3 }.minByOrNull(::top)
        }
        if (!found.isEditable) {
            val ok = clickable(found)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            if (retry(if (ok) 1_800 else 300) { opened() } == null) {
                // Some apps ignore the accessibility click: tap it like a finger.
                val r = Rect().also { found.getBoundsInScreen(it) }
                gesture(r.exactCenterX(), r.exactCenterY())
                retry(2_500) { opened() } ?: return "Couldn't open search"
            }
            return type(query, submit = true, pick = ::opened)
        }
        return type(query, submit = true, pick = { searchField() })
    }

    /** Scrolls the page and checks that it really moved (nested scroll views often accept and do nothing). */
    suspend fun scroll(forward: Boolean): String {
        if (svc == null) throw IllegalStateException(NEED)
        val done = if (forward) "Scrolled down" else "Scrolled up"
        val before = screenText(1500)
        // Innermost lists first: they hold the content; outer ones often only move a toolbar.
        val lists = nodes().filter { it.isScrollable && visible(it) }
            .sortedBy { Rect().also { r -> it.getBoundsInScreen(r) }.let { r -> r.width() * r.height() } }
            .sortedByDescending { n -> n.className?.contains("Recycler") == true || n.className?.contains("ListView") == true }
        for (s in lists) {
            if (s.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
                delay(350)
                if (screenText(1500) != before) return done
            }
        }
        val dm = svc!!.resources.displayMetrics
        val x = dm.widthPixels / 2f; val a = dm.heightPixels * 0.72f; val b = dm.heightPixels * 0.3f
        swipe(x, if (forward) a else b, x, if (forward) b else a)
        delay(500)
        return if (screenText(1500) != before) done else if (forward) "Couldn't scroll further" else "Already at the top"
    }

    /** Visible text on screen, for the text models. Skips password fields. */
    fun screenText(max: Int = 6000): String? {
        if (svc == null) return null
        val seen = LinkedHashSet<String>()
        nodes().filter { visible(it) && !it.isPassword }.forEach { n ->
            (n.text ?: n.contentDescription)?.toString()?.trim()?.takeIf { it.length > 1 }?.let { seen += it }
        }
        return seen.joinToString("\n").take(max).ifBlank { null }
    }

    private fun gesture(x: Float, y: Float): Boolean = svc?.dispatchGesture(
        GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 0, 60)).build(), null, null) == true

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean = svc?.dispatchGesture(
        GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, 0, 280)).build(), null, null) == true

    const val NEED = "Turn on Screen actions in Bmax → Flows → Max so I can work inside apps"

    private val launchers = setOf("com.android.launcher", "com.nothing.launcher", "com.google.android.apps.nexuslauncher", "com.minimaa.minimal.detox.launcher")

    /**
     * Commands that act inside the app on screen. [justOpened] is set when an earlier step of the same
     * command opened an app (so "open WhatsApp then search Mom" searches inside WhatsApp).
     */
    suspend fun handle(step: String, justOpened: String?): ToolCall? {
        val p = step.trim().trimEnd('.', '!', '?').trim().replace(Regex("^(?:please |can you |could you )", RegexOption.IGNORE_CASE), "")
        fun m(re: String) = Regex("^(?:$re)$", RegexOption.IGNORE_CASE).find(p)
        suspend fun call(name: String, args: Map<String, String>, block: suspend () -> String): ToolCall {
            val t0 = System.currentTimeMillis()
            val out = try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { e.message ?: "Couldn't do that" }
            android.util.Log.d("Max", "screen $name$args -> $out (${System.currentTimeMillis() - t0} ms)")
            return ToolCall(name, args, out)
        }

        m("""(?:tap|click|press|select|open|play)(?: on)? (?:the )?(?:first|top) (?:result|item|one|video|song|chat|option|link)""")?.let {
            if (svc == null) return ToolCall("tap", mapOf("target" to "first result"), NEED)
            return call("tap", mapOf("target" to "first result")) { tapFirst() }
        }
        m("""(?:tap|click|press|select|hit|open|go to)(?: on)? (?:the )?(.+?)(?: button| tab| icon| option)?""")?.let { r ->
            val t = r.groupValues[1]
            // "open X" is an app launch unless that app isn't installed and X is on screen.
            if (p.startsWith("open", true) && justOpened == null) return null
            if (svc == null) return ToolCall("tap", mapOf("target" to t), NEED)
            return call("tap", mapOf("target" to t)) { tap(t) }
        }
        m("""(?:type|write|enter)(?: in)? ["“]?(.+?)["”]?""")?.let { r -> val t = r.groupValues[1]; return call("type", mapOf("text" to t)) { type(t) } }
        m("""scroll(?: the page)?(?: down| up)?|swipe (?:up|down)|next page|go down|go up""")?.let {
            val l = p.lowercase()
            // "swipe up" moves content like scrolling down; "scroll up" / "go up" goes back up.
            val fwd = when { l.startsWith("swipe up") -> true; l.startsWith("swipe down") -> false; l.endsWith(" up") -> false; else -> true }
            return call("scroll", mapOf("direction" to if (fwd) "down" else "up")) { scroll(fwd) }
        }
        m("""(?:search|look)(?: up| for)? (.+?)(?: (?:in|on) (?:this|the) app| here)?""")?.let { r ->
            val q = r.groupValues[1]
            if (Regex("\\b(?:the web|google|internet|online)\\b", RegexOption.IGNORE_CASE).containsMatchIn(p)) return null
            val here = p.contains(Regex("\\b(?:this app|the app|here)\\b", RegexOption.IGNORE_CASE))
            if (svc == null && (justOpened != null || here)) return ToolCall("search_in_app", mapOf("query" to q), NEED)
            val pkg = currentPackage()
            val inApp = svc != null && (justOpened != null || here || (pkg != null && pkg !in launchers && pkg != "app.bmax"))
            if (!inApp) return null
            return call("search_in_app", mapOf("query" to q)) { search(q) }
        }
        return null
    }

    fun openSettings(ctx: Context) = ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
