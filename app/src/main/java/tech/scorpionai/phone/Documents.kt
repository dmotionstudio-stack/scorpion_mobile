package tech.scorpionai.phone

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipFile

/** Reads the text out of a file, on the phone. */
object Documents {
    private const val LARGEST = 150_000_000L
    private const val LETTERS = 2_000_000 // about 700 pages

    class Read(val document: Document?, val problem: String?, /** True when only the beginning was read, because it is so long. */ val cut: Boolean = false)

    /** Slow (a large PDF takes a while): call it from a background thread. */
    fun read(context: Context, uri: Uri, onProgress: (Int, Int) -> Unit = { _, _ -> }): Read {
        val copy = File(context.cacheDir, "document")
        try {
            var name = uri.lastPathSegment?.substringAfterLast("/")?.takeIf { it.contains(".") } ?: "document"
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) ?: name }
            val input = context.contentResolver.openInputStream(uri) ?: return Read(null, "That file could not be opened.")
            input.use { src ->
                copy.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var n = 0L
                    while (true) {
                        val r = src.read(buf)
                        if (r < 0) break
                        n += r
                        if (n > LARGEST) return Read(null, "That file is too large (150 MB at most).")
                        out.write(buf, 0, r)
                    }
                }
            }
            return read(context, copy, name.replace(Regex("\\s+"), " ").take(80), onProgress)
        } catch (_: InvalidPasswordException) {
            return Read(null, "That PDF is locked with a password.")
        } catch (_: OutOfMemoryError) {
            return Read(null, "That file is too large for this phone's memory.")
        } catch (e: Throwable) { // (a damaged file can fail in many ways)
            return Read(null, "That file could not be read" + (e.message?.let { ": " + it.take(100) } ?: "."))
        } finally {
            copy.delete()
        }
    }

    private fun read(context: Context, f: File, name: String, onProgress: (Int, Int) -> Unit): Read {
        val head = f.inputStream().use { i -> ByteArray(1024).let { b -> b.copyOf(i.read(b).coerceAtLeast(0)) } }
        val start = String(head, Charsets.ISO_8859_1)
        var cut = false
        val pages: List<Pair<Int, String>> = when {
            start.contains("%PDF-") -> {
                PDFBoxResourceLoader.init(context)
                PDDocument.load(f, MemoryUsageSetting.setupTempFileOnly().setTempDir(context.cacheDir)).use { pdf ->
                    val all = pdf.numberOfPages
                    val strip = PDFTextStripper()
                    val out = ArrayList<Pair<Int, String>>()
                    var letters = 0
                    for (n in 1..all) {
                        if (letters > LETTERS) {
                            cut = true
                            break
                        }
                        strip.startPage = n
                        strip.endPage = n
                        // (One page that cannot be read does not lose the others.)
                        val t = try { tidy(strip.getText(pdf)) } catch (_: Exception) { "" }
                        letters += t.length
                        if (t.isNotEmpty()) out.add(Pair(n, t))
                        onProgress(n, all)
                    }
                    if (letters < 20) return Read(null, "There is no text in that PDF: its pages are pictures (a scan). You can take a photo of a page and ask about that.")
                    out
                }
            }
            start.startsWith("PK") -> {
                val xml = ZipFile(f).use { zip ->
                    val e = zip.getEntry("word/document.xml") ?: zip.getEntry("content.xml")?.takeIf { zip.getEntry("mimetype")?.let { m -> zip.getInputStream(m).reader().readText().contains("opendocument.text") } == true }
                        ?: return Read(null, "That kind of file cannot be read. PDF, Word (.docx) and text files can.")
                    zip.getInputStream(e).bufferedReader().use { r ->
                        val sb = StringBuilder()
                        val buf = CharArray(65536)
                        while (sb.length < LETTERS * 12) {
                            val n = r.read(buf)
                            if (n < 0) break
                            sb.append(buf, 0, n)
                        }
                        sb.toString()
                    }
                }
                listOf(Pair(0, tidy(fromXml(xml))))
            }
            start.startsWith("\u00d0\u00cf\u0011\u00e0") -> return Read(null, "That is an old Office file. Save it as .docx or PDF first.")
            else -> {
                val raw = f.inputStream().use { i -> i.readNBytesOf(LETTERS * 3) }
                var text = decode(raw) ?: return Read(null, "That kind of file cannot be read. PDF, Word (.docx) and text files can.")
                if (Regex("<(?:!doctype html|html)", RegexOption.IGNORE_CASE).containsMatchIn(text.take(1000))) text = fromHtml(text)
                listOf(Pair(0, tidy(text)))
            }
        }
        var left = LETTERS
        val kept = pages.mapNotNull { (n, t) ->
            if (t.length > left) cut = true
            val s = t.take(left)
            left -= s.length
            if (s.isEmpty()) null else Pair(n, s)
        }
        if (kept.isEmpty()) return Read(null, "There is no text in that file.")
        return Read(Document(name, kept), null, cut)
    }

    private fun java.io.InputStream.readNBytesOf(most: Int): ByteArray { // (Android has readNBytes only from version 13 on)
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(65536)
        while (out.size() < most) {
            val n = read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** The bytes as text; null when they are not text. */
    fun decode(b: ByteArray): String? {
        if (b.size > 1 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        if (b.size > 1 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        if (b.take(4000).any { it == 0.toByte() }) return null
        // (The end may be cut in the middle of a letter.)
        for (drop in 0..3) {
            if (drop > b.size) break
            try {
                return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b, 0, b.size - drop)).toString().removePrefix("\ufeff")
            } catch (_: java.nio.charset.CharacterCodingException) { /* not UTF-8, or cut */ }
        }
        return String(b, Charset.forName("windows-1252"))
    }

    private fun entities(s: String): String = Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);").replace(s) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toIntOrNull(16)?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: ""
            e.startsWith("#") -> e.drop(1).toIntOrNull()?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) } ?: ""
            else -> mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")[e] ?: m.value
        }
    }

    /** The text of a Word (.docx) or OpenDocument (.odt) file. */
    fun fromXml(xml: String): String {
        var s = Regex("<w:(?:instrText|delText)[ >].*?</w:(?:instrText|delText)>", RegexOption.DOT_MATCHES_ALL).replace(xml, "")
        s = s.replace(Regex("<(?:w:tab|text:tab|text:s)(?: [^>]*)?/>"), " ").replace(Regex("<(?:w:br|w:cr|text:line-break)(?: [^>]*)?/>"), "\n")
        s = s.replace(Regex("</w:p>\\s*</w:tc>"), " | ").replace(Regex("</(?:w:p|text:p|text:h)>"), "\n\n").replace("</w:tr>", "\n")
        return entities(s.replace(Regex("<[^>]*>"), ""))
    }

    fun fromHtml(html: String): String {
        val s = html.replace(Regex("(?is)<(script|style|head)\\b.*?</\\1>"), " ").replace(Regex("(?i)<br\\s*/?>|</(?:p|div|li|tr|h[1-6])>"), "\n")
        return entities(s.replace(Regex("<[^>]*>"), ""))
    }

    /** Without the needless space, and with the words that were broken at the end of a line put together again. */
    fun tidy(s: String): String = s.replace("\r\n", "\n").replace('\r', '\n').replace('\u00a0', ' ').replace("\u00ad", "").replace("\u0000", "")
        .replace(Regex("(?<=\\p{Ll})-\\n(?=\\p{Ll})"), "").replace(Regex("[ \\t]+"), " ").replace(Regex(" ?\\n ?"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()
}
