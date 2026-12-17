package uz.kai.app

sealed class Command {
    data class Call(val name: String) : Command()
    data class Open(val app: String) : Command()
    object Yes : Command()
    object No : Command()
    object Unknown : Command()
}

object Commands {
    private val wakeWords = setOf("kai", "kay", "kei", "qay", "кай")

    fun normalize(text: String) =
        text.lowercase().replace(Regex("['`ʻʼ‘’]"), "").replace(Regex("[.,!?]"), " ").trim()

    /** Returns the words after "Kai", or null if Kai was not called. */
    fun afterWake(text: String): String? {
        val words = normalize(text).split(Regex("\\s+"))
        val i = words.indexOfFirst { it in wakeWords }
        return if (i < 0) null else words.drop(i + 1).joinToString(" ")
    }

    fun parse(text: String): Command {
        val t = normalize(text)
        if (t == "ha" || t == "xa") return Command.Yes
        if (t == "yoq" || t == "bekor qil") return Command.No
        Regex("(.+?)(ga|ka|qa) (qongiroq|telefon) qil.*").matchEntire(t)
            ?.let { return Command.Call(it.groupValues[1]) }
        Regex("(.+?)(ni)? och(ing)?").matchEntire(t)
            ?.let { return Command.Open(it.groupValues[1]) }
        return Command.Unknown
    }
}
