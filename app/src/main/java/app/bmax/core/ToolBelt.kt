package app.bmax.core

import android.accessibilityservice.AccessibilityService
import android.content.ActivityNotFoundException
import android.media.AudioManager
import android.util.Log
import android.view.KeyEvent
import app.bmax.BmaxApp
import app.bmax.system.ControlService
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The phone actions Needle 3 can pick from. Each tool is a JSON schema the model sees and an
 * executor that maps the chosen arguments onto a standard Android intent. Anything that reaches
 * other people (calls, messages) opens the system app for the user to confirm; nothing sends silently.
 */
class ToolBelt(private val context: Context) {

    private class Tool(val name: String, val description: String, val params: List<Param>, val run: (Map<String, String>) -> String)
    private class Param(val name: String, val type: String, val description: String, val required: Boolean = true)

    private val tools = listOf(
        Tool("set_alarm", "Set an alarm clock for a time of day", listOf(
            Param("hour", "integer", "Hour, 0-23"),
            Param("minute", "integer", "Minute, 0-59"),
            Param("label", "string", "What the alarm is for", required = false),
        )) { a ->
            start(Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, a.int("hour").coerceIn(0, 23))
                .putExtra(AlarmClock.EXTRA_MINUTES, a.int("minute").coerceIn(0, 59))
                .putExtra(AlarmClock.EXTRA_MESSAGE, a["label"] ?: "Bmax"))
            "Alarm set for %02d:%02d".format(a.int("hour"), a.int("minute"))
        },
        Tool("set_timer", "Start a countdown timer", listOf(
            Param("seconds", "integer", "Length of the timer in seconds"),
            Param("label", "string", "What the timer is for", required = false),
        )) { a ->
            val s = a.int("seconds").coerceIn(1, 86_400)
            start(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s)
                .putExtra(AlarmClock.EXTRA_MESSAGE, a["label"] ?: "Bmax").putExtra(AlarmClock.EXTRA_SKIP_UI, false))
            "Timer started for ${formatDuration(s)}"
        },
        Tool("web_search", "Search the web", listOf(Param("query", "string", "What to search for"))) { a ->
            // Opens results in the default browser directly (ACTION_WEB_SEARCH pops an app chooser on many phones).
            start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(a.req("query")))))
            "Searching for \"${a.req("query")}\""
        },
        Tool("open_url", "Open a website", listOf(Param("url", "string", "Web address"))) { a ->
            val raw = a.req("url")
            start(Intent(Intent.ACTION_VIEW, Uri.parse(if (raw.startsWith("http")) raw else "https://$raw")))
            "Opened $raw"
        },
        Tool("open_app", "Open an installed app by name", listOf(Param("name", "string", "App name, e.g. Camera or Spotify"))) { a ->
            openApp(a.req("name"))
        },
        Tool("call", "Phone someone. Opens the dialer to confirm", listOf(Param("number", "string", "Phone number or contact name"))) { a ->
            val who = a.req("number")
            val digits = who.filter { it.isDigit() || it == '+' }
            if (digits.length >= 3) {
                start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$digits")))
                "Dialer opened for $digits"
            } else {
                start(Intent(Intent.ACTION_VIEW, Uri.parse("content://contacts/people")))
                "Contacts opened to find $who"
            }
        },
        Tool("send_message", "Write a text message. Opens messaging to confirm", listOf(
            Param("recipient", "string", "Phone number or name"),
            Param("body", "string", "Message text"),
        )) { a ->
            val to = a.req("recipient").filter { it.isDigit() || it == '+' }
            start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$to")).putExtra("sms_body", a["body"] ?: ""))
            "Message drafted"
        },
        Tool("navigate", "Get directions or show a place on the map", listOf(Param("destination", "string", "Place or address"))) { a ->
            val geo = Uri.parse("geo:0,0?q=" + Uri.encode(a.req("destination")))
            // Prefer Google Maps so there's no "open with" chooser; any maps app otherwise.
            try { start(Intent(Intent.ACTION_VIEW, geo).setPackage("com.google.android.apps.maps")) }
            catch (e: ActivityNotFoundException) { start(Intent(Intent.ACTION_VIEW, geo)) }
            "Map opened for ${a.req("destination")}"
        },
        Tool("create_event", "Add an event to the calendar", listOf(
            Param("title", "string", "Event name"),
            Param("minutes_from_now", "integer", "When it starts, in minutes from now", required = false),
            Param("duration_minutes", "integer", "How long it lasts", required = false),
        )) { a ->
            val begin = System.currentTimeMillis() + (a["minutes_from_now"]?.toIntOrNull() ?: 60) * 60_000L
            val end = begin + (a["duration_minutes"]?.toIntOrNull() ?: 30) * 60_000L
            start(Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, a.req("title"))
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end))
            "Event drafted: ${a.req("title")}"
        },
        Tool("flashlight", "Turn the flashlight on or off", listOf(Param("on", "boolean", "true to turn on"))) { a ->
            torch(a["on"]?.toBooleanStrictOrNull() ?: true)
        },
        Tool("play_music", "Play a song, artist or playlist", listOf(Param("query", "string", "What to play"))) { a ->
            start(Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).putExtra(android.app.SearchManager.QUERY, a.req("query")))
            "Playing ${a.req("query")}"
        },
        Tool("open_settings", "Open a phone settings page", listOf(
            Param("page", "string", "One of: wifi, bluetooth, display, sound, battery, location, apps, general"),
        )) { a ->
            val action = when (a.req("page").lowercase()) {
                "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
                "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
                "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
                "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
                "location", "gps" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                else -> Settings.ACTION_SETTINGS
            }
            start(Intent(action))
            "Opened ${a.req("page")} settings"
        },
        Tool("take_photo", "Open the camera", emptyList()) {
            // Bmax Lens is itself a camera app; skip it so there's no chooser.
            val cam = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            val other = context.packageManager.queryIntentActivities(cam, 0).firstOrNull { it.activityInfo.packageName != context.packageName }
            start(if (other != null) cam.setClassName(other.activityInfo.packageName, other.activityInfo.name) else cam)
            "Camera opened"
        },
        Tool("share_text", "Share or save a note with another app", listOf(Param("text", "string", "The text to share"))) { a ->
            start(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.req("text")), null))
            "Share sheet opened"
        },
        Tool("youtube", "Search for or play a video on YouTube", listOf(Param("query", "string", "What to look for"))) { a ->
            youtube(a.req("query"))
        },
        Tool("phone_control", "Control the phone itself: go home, go back, close the current app, show recent apps, open notifications or quick settings, lock the screen, take a screenshot", listOf(
            Param("action", "string", "One of: home, back, close_app, recents, notifications, quick_settings, lock, screenshot"),
        )) { a -> control(a.req("action")) },
        Tool("volume", "Change the media volume", listOf(
            Param("change", "string", "One of: up, down, mute, unmute, max"),
        )) { a -> volume(a.req("change")) },
        Tool("media", "Control music or video that is playing", listOf(
            Param("action", "string", "One of: play, pause, next, previous"),
        )) { a -> media(a.req("action")) },
    )

    /** Schema list handed to cactus_init. */
    val schemaJson: String = buildJsonArray {
        tools.forEach { t ->
            add(buildJsonObject {
                put("name", t.name)
                put("description", t.description)
                putJsonObject("parameters") {
                    put("type", "object")
                    putJsonObject("properties") {
                        t.params.forEach { p -> putJsonObject(p.name) { put("type", p.type); put("description", p.description) } }
                    }
                    put("required", JsonArray(t.params.filter { it.required }.map { JsonPrimitive(it.name) }))
                }
            })
        }
    }.toString()

    val names: List<String> get() = tools.map { it.name }

    /** Parses Needle's JSON reply and runs each call. */
    fun execute(raw: String): Pair<List<ToolCall>, String?> {
        val root = runCatching { Json.parseToJsonElement(raw.trim()) }.getOrNull()
            ?: return emptyList<ToolCall>() to raw.trim().ifBlank { null }
        val obj = root as? JsonObject
        val list = (obj?.get("function_calls") ?: obj?.get("tool_calls") ?: obj?.get("calls") ?: root as? JsonArray)
            ?.let { runCatching { it.jsonArray }.getOrNull() } ?: JsonArray(emptyList())
        val reply = (obj?.get("response") ?: obj?.get("text") ?: obj?.get("reasoning"))?.str()
        // Needle sometimes returns play_music and youtube for the same request; YouTube is the specific one.
        val names = list.mapNotNull { ((it as? JsonObject)?.let { o -> (o["function"] as? JsonObject ?: o)["name"] })?.str() }
        val skip = if ("youtube" in names) setOf("play_music") else emptySet()
        val calls = list.filter { el -> ((el as? JsonObject)?.let { o -> (o["function"] as? JsonObject ?: o)["name"] })?.str() !in skip }.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val fn = o["function"] as? JsonObject ?: o
            val name = fn["name"]?.str() ?: return@mapNotNull null
            val argsEl = fn["arguments"] ?: fn["args"] ?: fn["parameters"]
            val argsObj = when (argsEl) {
                is JsonObject -> argsEl
                is JsonPrimitive -> runCatching { Json.parseToJsonElement(argsEl.content).jsonObject }.getOrNull()
                else -> null
            }
            val args = argsObj?.mapValues { it.value.str() ?: it.value.toString() }.orEmpty()
            val tool = tools.firstOrNull { it.name == name }
            val outcome = if (tool == null) "Unknown action" else try {
                tool.run(args)
            } catch (e: ActivityNotFoundException) {
                "No app on this phone can do that"
            } catch (e: SecurityException) {
                Log.w("ToolBelt", "$name blocked", e)
                "Android blocked that action"
            } catch (e: Exception) {
                e.message ?: "Could not run"
            }
            ToolCall(name, args, outcome)
        }
        return calls to reply
    }

    private fun start(intent: Intent) {
        // Android lets an app open other apps only while it is on screen, or while an accessibility
        // service of its own is running. Say so plainly instead of failing silently.
        if (!BmaxApp.Foreground.recentlyVisible && !ControlService.on && !app.bmax.system.MaxAssistService.bound) {
            throw IllegalStateException("Turn on Phone control in Flows so Bmax can open apps while you're elsewhere")
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun control(action: String): String {
        val a = action.lowercase().replace(' ', '_')
        if (!ControlService.on) {
            if (a == "home" || a == "close_app") {
                start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
                return "Went home"
            }
            return "Turn on Phone control in Flows to let Bmax do that"
        }
        val (g, done) = when (a) {
            "home", "go_home" -> AccessibilityService.GLOBAL_ACTION_HOME to "Went home"
            "close_app", "close", "exit" -> AccessibilityService.GLOBAL_ACTION_HOME to "Closed the app"
            "back", "go_back" -> AccessibilityService.GLOBAL_ACTION_BACK to "Went back"
            "recents", "recent_apps", "switch_apps" -> AccessibilityService.GLOBAL_ACTION_RECENTS to "Recent apps"
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS to "Notifications opened"
            "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS to "Quick Settings opened"
            "lock", "lock_screen" -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN to "Screen locked"
            "screenshot", "take_screenshot" -> AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT to "Screenshot taken"
            else -> return "Bmax can't do \"$action\" yet"
        }
        return if (ControlService.press(g)) done else "Android refused \"$action\""
    }

    private fun volume(change: String): String {
        val am = context.getSystemService(AudioManager::class.java)
        val s = AudioManager.STREAM_MUSIC
        val ui = AudioManager.FLAG_SHOW_UI
        when (change.lowercase()) {
            "up", "louder", "raise" -> am.adjustStreamVolume(s, AudioManager.ADJUST_RAISE, ui)
            "down", "quieter", "lower" -> am.adjustStreamVolume(s, AudioManager.ADJUST_LOWER, ui)
            "mute", "off" -> am.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, ui)
            "unmute", "on" -> am.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, ui)
            "max", "full" -> am.setStreamVolume(s, am.getStreamMaxVolume(s), ui)
            else -> return "Say up, down, mute or unmute"
        }
        val pct = am.getStreamVolume(s) * 100 / am.getStreamMaxVolume(s).coerceAtLeast(1)
        return if (am.isStreamMute(s)) "Volume muted" else "Volume $pct%"
    }

    private fun media(action: String): String {
        val am = context.getSystemService(AudioManager::class.java)
        val (code, done) = when (action.lowercase()) {
            "play", "resume" -> KeyEvent.KEYCODE_MEDIA_PLAY to "Playing"
            "pause", "stop" -> KeyEvent.KEYCODE_MEDIA_PAUSE to "Paused"
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT to "Next track"
            "previous", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS to "Previous track"
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to "Play / pause"
        }
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return done
    }

    private fun openApp(name: String): String {
        val (info, label) = findApp(name) ?: return "No app called $name"
        start(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(info.activityInfo.packageName, info.activityInfo.name))
        lastApp = info.activityInfo.packageName
        return "Opened $label"
    }

    /**
     * Matches a spoken app name to an installed app. Tolerates speech-to-text slips
     * ("you to" -> YouTube, "what's up" -> WhatsApp) by comparing letters only, then by edit distance.
     */
    private fun findApp(name: String): Pair<android.content.pm.ResolveInfo, String>? {
        val pm = context.packageManager
        val q = squash(name).removeSuffix("app")
        if (q.isEmpty()) return null
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it to it.loadLabel(pm).toString() }
        fun score(label: String): Double {
            val l = squash(label)
            return when {
                l == q -> 1.0
                l.length < 3 -> 0.0 // tiny labels ("X") would match everything
                l.startsWith(q) || q.startsWith(l) -> 0.9
                l.contains(q) || q.contains(l) -> 0.8
                else -> maxOf(
                    1.0 - editDistance(l, q).toDouble() / maxOf(l.length, q.length),
                    // "you to" vs "YouTube": compare against the start of the name too
                    if (q.length >= 4) 0.9 * (1.0 - editDistance(l.take(q.length), q).toDouble() / q.length) else 0.0,
                )
            }
        }
        return apps.maxByOrNull { score(it.second) }?.takeIf { score(it.second) >= 0.6 }
    }

    private fun squash(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun editDistance(a: String, b: String): Int {
        val d = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = d[0]; d[0] = i
            for (j in 1..b.length) {
                val tmp = d[j]
                d[j] = minOf(d[j] + 1, d[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return d[b.length]
    }

    private fun youtube(query: String): String {
        val q = query.trim().trimEnd('.', '!', '?')
        // YouTube's own results link opens straight to the results page (ACTION_SEARCH just lands on Home).
        val url = Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))
        try {
            start(Intent(Intent.ACTION_VIEW, url).setPackage(YOUTUBE))
        } catch (e: ActivityNotFoundException) {
            start(Intent(Intent.ACTION_VIEW, url)) // no YouTube app: the browser shows the same results
        }
        lastApp = YOUTUBE
        return "Searching YouTube for “$q”"
    }

    /** Package of the last app a command opened, so a follow-up like "play …" can act inside it. */
    @Volatile var lastApp: String? = null

    /**
     * Fast paths that don't need Needle 3: "open <app>" (with fuzzy names) and YouTube searches.
     * Returns null when Needle should decide.
     */
    fun quick(part: String): ToolCall? {
        val p = part.trim().trimEnd('.', '!', '?').trim().removePrefix("please ").removeSuffix(" please").trim()
        fun r(pattern: String) = Regex("^(?:can you |could you |hey )?(?:$pattern)$", RegexOption.IGNORE_CASE).matches(p)

        // Phone controls: fixed phrases are faster and more reliable than asking the model.
        val control = when {
            r("(?:open |show |pull down )?(?:the )?quick settings") -> "quick_settings"
            r("(?:open |show |check )?(?:the |my )?notifications?") -> "notifications"
            r("(?:go |take me )?(?:to the )?home(?: screen)?|go home") -> "home"
            r("go back|back") -> "back"
            r("(?:show |open )?(?:the )?recent(?:s| apps)|switch apps") -> "recents"
            r("lock(?: the| my)? (?:screen|phone)|lock it") -> "lock"
            r("(?:take |grab |capture )?(?:a )?screen ?shot") -> "screenshot"
            r("close(?: this| the)?(?: app)?|exit(?: this| the)?(?: app)?") -> "close_app"
            else -> null
        }
        if (control != null) return exec("phone_control", mapOf("action" to control)) { control(control) }

        val media = when {
            r("(?:pause|stop)(?: the)?(?: music| song| video| playback| it)?") -> "pause"
            r("(?:resume|continue|unpause)(?: the)?(?: music| song| video| playback)?|play(?: the)? (?:music|song|video)|play") -> "play"
            r("(?:next|skip)(?: the| this)?(?: song| track| video)?|(?:play )?(?:the )?next (?:song|track|video)") -> "next"
            r("(?:previous|last|go back a)(?: song| track| video)?|(?:play )?(?:the )?previous (?:song|track|video)") -> "previous"
            else -> null
        }
        if (media != null) return exec("media", mapOf("action" to media)) { media(media) }

        val vol = when {
            r("(?:turn |make )?(?:the )?(?:volume|sound|it) (?:up|louder)|louder|volume up|increase(?: the)? volume|raise(?: the)? volume") -> "up"
            r("(?:turn |make )?(?:the )?(?:volume|sound|it) (?:down|quieter|lower)|quieter|volume down|decrease(?: the)? volume|lower(?: the)? volume") -> "down"
            r("mute(?: the)?(?: volume| sound| phone)?|(?:turn )?(?:the )?(?:volume|sound) off") -> "mute"
            r("unmute(?: the)?(?: volume| sound| phone)?|(?:turn )?(?:the )?(?:volume|sound) (?:back )?on") -> "unmute"
            r("(?:max|full)(?: the)? volume|(?:turn |set )?(?:the )?volume (?:to )?(?:max|maximum|full)") -> "max"
            else -> null
        }
        if (vol != null) return exec("volume", mapOf("change" to vol)) { volume(vol) }

        val torch = when {
            r("(?:turn |switch )?(?:on )?(?:the )?(?:flash ?light|torch)(?: on)?|(?:turn |switch )on(?: the)? (?:flash ?light|torch)|light on|lights on") -> true
            r("(?:turn |switch )?(?:off )?(?:the )?(?:flash ?light|torch) off|(?:turn |switch )off(?: the)? (?:flash ?light|torch)|light off|lights off") -> false
            else -> null
        }
        if (torch != null) return exec("flashlight", mapOf("on" to torch.toString())) { torch(torch) }

        // Clock: timers and alarms that are running or ringing.
        val clock = when {
            r("(?:stop|cancel|delete|remove|dismiss|end|clear|turn off)(?: the| my| both(?: the)?| all(?: the| my)?)? timers?") -> "dismiss_timer"
            r("(?:open|show|check)(?: the| my)? timers?|how much time is left|(?:open )?(?:the )?timer app") -> "show_timers"
            r("(?:stop|dismiss|turn off|cancel)(?: the| my)? alarms?") -> "dismiss_alarm"
            r("snooze(?: the| my)?(?: alarm)?") -> "snooze"
            r("(?:open|show|check)(?: the| my)? alarms?") -> "show_alarms"
            else -> null
        }
        if (clock != null) return exec("clock", mapOf("action" to clock)) {
            when (clock) {
                "dismiss_timer" -> { start(Intent(AlarmClock.ACTION_DISMISS_TIMER)); "Timer stopped" }
                "show_timers" -> { start(Intent(AlarmClock.ACTION_SHOW_TIMERS)); "Timers opened" }
                "dismiss_alarm" -> { start(Intent(AlarmClock.ACTION_DISMISS_ALARM)); "Alarm dismissed" }
                "snooze" -> { start(Intent(AlarmClock.ACTION_SNOOZE_ALARM)); "Alarm snoozed" }
                else -> { start(Intent(AlarmClock.ACTION_SHOW_ALARMS)); "Alarms opened" }
            }
        }

        Regex("""^(?:please\s+)?(?:play|watch|search(?:\s+for)?|find|show(?:\s+me)?)\s+(.+?)\s+on\s+(?:youtube|you\s*tube|you\s*to)$""", RegexOption.IGNORE_CASE)
            .find(p)?.let { return exec("youtube", mapOf("query" to it.groupValues[1])) { youtube(it.groupValues[1]) } }
        if (lastApp == YOUTUBE) Regex("""^(?:and\s+)?(?:please\s+)?(?:play|watch|search(?:\s+for)?|find|show(?:\s+me)?|look\s+up)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(p)?.let { return exec("youtube", mapOf("query" to it.groupValues[1])) { youtube(it.groupValues[1]) } }
        Regex("""^(?:please\s+)?(?:open|launch|start|go\s+to|switch\s+to)\s+(?:the\s+)?(.+?)(?:\s+app)?$""", RegexOption.IGNORE_CASE)
            .find(p)?.let { m ->
                val name = m.groupValues[1]
                if (findApp(name) != null) return exec("open_app", mapOf("name" to name)) { openApp(name) }
            }
        return null
    }

    private fun exec(name: String, args: Map<String, String>, block: () -> String): ToolCall {
        val outcome = try { block() } catch (e: ActivityNotFoundException) { "No app on this phone can do that" } catch (e: Exception) { e.message ?: "Could not run" }
        return ToolCall(name, args, outcome)
    }

    private fun torch(on: Boolean): String {
        val cm = context.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: return "This phone has no flashlight"
        cm.setTorchMode(id, on)
        return if (on) "Flashlight on" else "Flashlight off"
    }

    private fun Map<String, String>.req(k: String) = this[k]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("Missing $k")
    private fun Map<String, String>.int(k: String) = this[k]?.toDoubleOrNull()?.toInt() ?: throw IllegalArgumentException("Missing $k")
    private fun JsonElement.str(): String? = (this as? JsonPrimitive)?.contentOrNull

    private fun formatDuration(s: Int) = when {
        s >= 3600 -> "${s / 3600} h ${(s % 3600) / 60} min"
        s >= 60 -> "${s / 60} min" + if (s % 60 != 0) " ${s % 60} s" else ""
        else -> "$s s"
    }

    companion object {
        private const val YOUTUBE = "com.google.android.youtube"

        /** "open YouTube then play X", "turn on the flashlight and set a timer for 5 minutes" -> separate steps. */
        fun splitSteps(text: String): List<String> =
            text.split(Regex("""\s*(?:,\s*)?(?:\band\s+then\b|\bthen\b|\bafter\s+that\b|;)\s*|\s+and\s+(?=(?:open|launch|start|play|set|turn|call|text|send|search|navigate|take|lock|go|pause|mute|unmute|stop|cancel|delete|remove|dismiss|snooze|close|show|tap|click|press|type|write|scroll|swipe|summari[sz]e|read|check)\b)""", RegexOption.IGNORE_CASE))
                .map { it.trim().trim(',', '.').trim() }.filter { it.length > 1 }.ifEmpty { listOf(text) }

        const val SYSTEM_PROMPT = "You control an Android phone. Pick the single best action for the user's request and fill its arguments. If no action fits, call none."
    }
}
