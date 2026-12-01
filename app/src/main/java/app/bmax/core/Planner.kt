package app.bmax.core

/**
 * Turns a one-sentence goal into the steps a person would do, so Max carries on past
 * "open the app" until the job is done:
 *   "search battery in Settings"            -> open Settings · search battery
 *   "play Believer on Spotify"              -> open Spotify · search Believer · tap the first result
 *   "message Mom on WhatsApp saying hi"     -> open WhatsApp · search Mom · tap Mom · type hi
 *   "open Settings and go to Display"       -> open Settings · open Display   (split later)
 * Sending is left to you ("tap send"), so a misheard name never gets a message.
 */
object Planner {
    private fun re(p: String) = Regex("^(?:$p)$", RegexOption.IGNORE_CASE)

    private const val APP = """([\p{L}\p{N}][\p{L}\p{N} .'&+-]{0,24}?)"""
    private val web = Regex("^(?:the web|web|google|internet|online|youtube|you tube)$", RegexOption.IGNORE_CASE)

    private val message = listOf(
        // "message Mom on WhatsApp saying hi" / "text Mom on WhatsApp that I'm late"
        re("""(?:send (?:a )?message to|message|text|whatsapp|send (?:a )?text to) (.+?) (?:on|in|via|using) (whatsapp|telegram|signal|messages|instagram|messenger)(?: saying| that|:)? (.+)"""),
        // "send hi to Mom on WhatsApp"
        re("""send (.+?) to (.+?) (?:on|in|via|using) (whatsapp|telegram|signal|messages|instagram|messenger)"""),
    )
    private val playIn = re("""(?:play|listen to|put on) (.+?) (?:on|in|using) $APP""")
    private val searchIn = re("""(?:search|look up|find|look for)(?: for)? (.+?) (?:on|in|inside|using) (?:the )?$APP(?: app)?""")
    private val openChat = re("""(?:open|show)(?: my)? (?:chat|conversation|messages) with (.+?) (?:on|in) (whatsapp|telegram|signal|instagram|messenger)""")

    fun expand(text: String): List<String> {
        val t = text.trim().trimEnd('.', '!', '?')
        message[0].find(t)?.let { m ->
            val (who, app, msg) = m.destructured
            return listOf("open $app", "search $who", "tap $who", "type $msg")
        }
        message[1].find(t)?.let { m ->
            val (msg, who, app) = m.destructured
            return listOf("open $app", "search $who", "tap $who", "type $msg")
        }
        openChat.find(t)?.let { m -> val (who, app) = m.destructured; return listOf("open $app", "search $who", "tap $who") }
        playIn.find(t)?.let { m ->
            val (what, app) = m.destructured
            if (!web.matches(app.trim())) return listOf("open $app", "search $what", "tap the first result")
        }
        searchIn.find(t)?.let { m ->
            val (what, app) = m.destructured
            if (!web.matches(app.trim())) return listOf("open $app", "search $what")
        }
        return listOf(text)
    }

    /** Outcomes that mean "stop here": the next steps would act on the wrong screen. */
    fun failed(outcome: String): Boolean = listOf("Couldn't", "No app", "Turn on", "Android blocked", "This app has no", "No text box", "I don't").any { outcome.startsWith(it) }
}
