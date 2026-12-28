package tech.scorpionai.phone

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** One conversation: [messages] are role ("user" or "assistant") to text, oldest first. */
class Chat(val id: Long, var changed: Long, val messages: MutableList<Pair<String, String>> = mutableListOf()) {
    /** What it is about: the start of the first thing that was asked. */
    val title: String
        get() {
            val s = messages.firstOrNull { it.first == "user" }?.second.orEmpty().replace(Regex("\\s+"), " ").trim()
            return if (s.isEmpty()) "New chat" else if (s.length <= 60) s else s.take(60).substringBeforeLast(' ') + " ..."
        }

    /** The whole conversation as text, to share or keep. */
    fun asText(): String = messages.joinToString("\n\n") { (r, t) -> (if (r == "user") "You: " else "Scorpion: ") + Markdown.parse(t).text }
}

/** The conversations, one small file each, kept only on this phone (in the app's own folder, which no other app can read). */
class ChatStore(private val dir: File) {
    init {
        dir.mkdirs()
    }

    private fun fileOf(id: Long) = File(dir, "$id.json")

    /** A new conversation; it gets a file only once something is said in it. */
    fun fresh(): Chat {
        val now = System.currentTimeMillis()
        var id = now
        while (fileOf(id).exists()) id++
        return Chat(id, now)
    }

    fun save(chat: Chat) {
        if (chat.messages.isEmpty()) {
            fileOf(chat.id).delete()
            return
        }
        try {
            val a = JSONArray()
            for ((r, t) in chat.messages) a.put(JSONObject().put("r", r).put("t", t))
            // Written next to the old one and then put in its place: when the phone stops halfway, the old one is still whole.
            val part = File(dir, "${chat.id}.part")
            part.writeText(JSONObject().put("changed", chat.changed).put("messages", a).toString())
            Files.move(part.toPath(), fileOf(chat.id).toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) { /* the conversation is just not kept */ }
    }

    fun load(id: Long): Chat? = try {
        val o = JSONObject(fileOf(id).readText())
        Chat(id, o.getLong("changed"), read(o.getJSONArray("messages")))
    } catch (_: Exception) {
        null
    }

    private fun read(a: JSONArray) = MutableList(a.length()) { i -> a.getJSONObject(i).let { Pair(it.getString("r"), it.getString("t")) } }

    /** Every conversation, the latest first. */
    fun all(): List<Chat> = dir.listFiles().orEmpty().mapNotNull { f -> if (f.extension == "json") f.nameWithoutExtension.toLongOrNull()?.let { load(it) } else null }
        .sortedByDescending { it.changed }

    fun delete(id: Long) {
        fileOf(id).delete()
        deleteDocument(id)
    }

    // The text of the document a conversation is about, next to it.
    private fun documentOf(id: Long) = File(dir, "$id.doc")

    fun saveDocument(id: Long, d: Document) {
        try {
            val a = JSONArray()
            for ((n, t) in d.pages) a.put(JSONArray().put(n).put(t))
            documentOf(id).writeText(JSONObject().put("name", d.name).put("pages", a).toString())
        } catch (_: Throwable) { // no room: it is there until the app is closed
            deleteDocument(id)
        }
    }

    fun loadDocument(id: Long): Document? = try {
        if (!documentOf(id).exists()) null else JSONObject(documentOf(id).readText()).let { o ->
            val a = o.getJSONArray("pages")
            Document(o.getString("name"), List(a.length()) { i -> a.getJSONArray(i).let { Pair(it.getInt(0), it.getString(1)) } })
        }
    } catch (_: Throwable) {
        null
    }

    fun deleteDocument(id: Long) {
        documentOf(id).delete()
    }

    /** Takes away the documents of conversations in which nothing was said. */
    fun tidy() {
        dir.listFiles().orEmpty().forEach { f -> if (f.extension == "doc" && !File(dir, f.nameWithoutExtension + ".json").exists()) f.delete() }
    }

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
    }

    /** Takes over the one conversation that versions up to 0.1.13 kept. Its old file goes only once the new one can be read back. */
    fun takeOver(old: File) {
        if (!old.exists()) return
        try {
            val messages = read(JSONArray(old.readText()))
            if (messages.isNotEmpty()) {
                val chat = fresh()
                chat.changed = old.lastModified()
                chat.messages.addAll(messages)
                save(chat)
                if (load(chat.id)?.messages != messages) return
            }
            old.delete()
        } catch (_: Exception) { /* it cannot be read: it is left where it is */ }
    }
}
