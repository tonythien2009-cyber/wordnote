package com.example.wordnote

import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

// ==================== Màn hình chính ====================

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestPermissions(
            arrayOf("android.permission.POST_NOTIFICATIONS", AnkiHelper.PERM), 1
        )

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }
        layout.addView(TextView(this).apply {
            text = "WordNote: bấm 'Hiện ô tra từ' để tra trên thanh thông báo."
            textSize = 18f
        })
        layout.addView(Button(this).apply {
            text = "Hiện ô tra từ"
            setOnClickListener { WordReceiver.showPrompt(this@MainActivity) }
        })
        layout.addView(Button(this).apply {
            text = "Kiểm tra AnkiDroid"
            setOnClickListener { checkAnki() }
        })
        setContentView(layout)
    }

    private fun checkAnki() {
        if (checkSelfPermission(AnkiHelper.PERM) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Chưa cấp quyền AnkiDroid. Hãy bấm Allow khi được hỏi.", Toast.LENGTH_LONG).show()
            requestPermissions(arrayOf(AnkiHelper.PERM), 2)
            return
        }
        Thread {
            val r = AnkiHelper.listDecks(this)
            runOnUiThread {
                val msg = if (r.error != null) {
                    "Lỗi: ${r.error}"
                } else {
                    val names = r.value.orEmpty().joinToString { it.name }
                    "Thấy ${r.value.orEmpty().size} bộ thẻ: $names"
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }.start()
    }
}

// ==================== Chọn bộ thẻ ====================

class DeckPickerActivity : Activity() {
    private var word = ""
    private var meaning = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        word = intent.getStringExtra("word").orEmpty()
        meaning = intent.getStringExtra("meaning").orEmpty()
        if (checkSelfPermission(AnkiHelper.PERM) == PackageManager.PERMISSION_GRANTED) {
            loadDecks()
        } else {
            requestPermissions(arrayOf(AnkiHelper.PERM), 2)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            loadDecks()
        } else {
            fail("Chưa cấp quyền AnkiDroid nên không thêm được thẻ.")
        }
    }

    private fun loadDecks() {
        Thread {
            val r = AnkiHelper.listDecks(this)
            runOnUiThread {
                val decks = r.value.orEmpty()
                when {
                    r.error != null -> fail("Không đọc được bộ thẻ: ${r.error}")
                    decks.isEmpty() -> fail("AnkiDroid chưa có bộ thẻ nào.")
                    else -> showPicker(decks)
                }
            }
        }.start()
    }

    private fun fail(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun showPicker(decks: List<AnkiHelper.Deck>) {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val lastId = prefs.getLong("last_deck", -1L)
        val sorted = decks.sortedByDescending { it.id == lastId }

        AlertDialog.Builder(this)
            .setTitle("Thêm \"$word\" vào bộ thẻ")
            .setItems(sorted.map { it.name }.toTypedArray()) { _, which ->
                val deck = sorted[which]
                prefs.edit().putLong("last_deck", deck.id).apply()
                Thread {
                    val r = AnkiHelper.addNote(this, deck.id, word, meaning)
                    runOnUiThread {
                        val msg = if (r.error == null) {
                            "Đã thêm \"$word\" vào ${deck.name}"
                        } else {
                            "Lỗi thêm thẻ: ${r.error}"
                        }
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                        finish()
                    }
                }.start()
            }
            .setOnCancelListener { finish() }
            .show()
    }
}

// ==================== Nhận từ từ thông báo ====================

class WordReceiver : BroadcastReceiver() {

    companion object {
        const val CHANNEL = "lookup"
        const val ACTION_LOOKUP = "com.example.wordnote.LOOKUP"
        const val ACTION_SPEAK = "com.example.wordnote.SPEAK"
        const val KEY_TEXT = "word"
        const val NOTIF_ID = 1
        private val mainHandler = Handler(Looper.getMainLooper())

        fun ensureChannel(ctx: Context): NotificationManager {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Tra từ", NotificationManager.IMPORTANCE_HIGH)
            )
            return nm
        }

        fun showPrompt(ctx: Context) {
            ensureChannel(ctx).notify(
                NOTIF_ID,
                buildNotification(ctx, "Tra từ tiếng Anh", "Nhập từ hoặc cụm từ bạn chưa biết", emptyList())
            )
        }

        private fun replyAction(ctx: Context): Notification.Action {
            val remote = RemoteInput.Builder(KEY_TEXT).setLabel("Nhập từ...").build()
            val intent = Intent(ctx, WordReceiver::class.java).setAction(ACTION_LOOKUP)
            val pi = PendingIntent.getBroadcast(
                ctx, 1, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            return Notification.Action.Builder(
                Icon.createWithResource(ctx, android.R.drawable.ic_menu_search), "Tra từ khác", pi
            ).addRemoteInput(remote).build()
        }

        fun buildNotification(
            ctx: Context, title: String, body: String, extra: List<Notification.Action>
        ): Notification {
            val b = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_search)
                .setContentTitle(title)
                .setContentText(body.lineSequence().first())
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(replyAction(ctx))
            extra.forEach { b.addAction(it) }
            return b.build()
        }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            ACTION_LOOKUP -> handleLookup(ctx, intent)
            ACTION_SPEAK -> Speaker.say(ctx, intent.getStringExtra("word").orEmpty())
        }
    }

    private fun handleLookup(ctx: Context, intent: Intent) {
        val word = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(KEY_TEXT)?.toString()?.trim().orEmpty()
        if (word.isEmpty()) {
            showPrompt(ctx)
            return
        }
        val pending = goAsync()
        Thread {
            try {
                val nm = ensureChannel(ctx)
                val result = Dictionary.lookup(word)
                val entry = result.entry
                if (entry == null) {
                    nm.notify(
                        NOTIF_ID,
                        buildNotification(ctx, word, "Không tra được \"$word\". ${result.error}", emptyList())
                    )
                } else {
                    val speakPi = PendingIntent.getBroadcast(
                        ctx, 2,
                        Intent(ctx, WordReceiver::class.java)
                            .setAction(ACTION_SPEAK)
                            .putExtra("word", entry.matched),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    val speakAction = Notification.Action.Builder(
                        Icon.createWithResource(ctx, android.R.drawable.ic_media_play),
                        "Nghe", speakPi
                    ).build()

                    val text = entry.toText()
                    val addPi = PendingIntent.getActivity(
                        ctx, 3,
                        Intent(ctx, DeckPickerActivity::class.java)
                            .putExtra("word", entry.matched)
                            .putExtra("meaning", text)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    val addAction = Notification.Action.Builder(
                        Icon.createWithResource(ctx, android.R.drawable.ic_input_add),
                        "Thêm vào Anki", addPi
                    ).build()

                    nm.notify(
                        NOTIF_ID,
                        buildNotification(ctx, entry.matched, text, listOf(speakAction, addAction))
                    )
                }
            } catch (e: Exception) {
                ensureChannel(ctx).notify(
                    NOTIF_ID,
                    buildNotification(ctx, word, "Lỗi: $e", emptyList())
                )
            } finally {
                pending.finish()
            }
        }.start()
    }
}

// ==================== Đọc to bằng giọng máy ====================

object Speaker {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null

    fun say(ctx: Context, text: String) {
        if (text.isEmpty()) return
        if (tts == null) {
            tts = TextToSpeech(ctx.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.setLanguage(Locale.US)
                    ready = true
                    val p = pending
                    pending = null
                    if (p != null) tts?.speak(p, TextToSpeech.QUEUE_FLUSH, null, "w")
                } else {
                    Toast.makeText(ctx, "Máy chưa có bộ đọc tiếng Anh", Toast.LENGTH_LONG).show()
                }
            }
        }
        if (ready) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "w")
        } else {
            pending = text
        }
    }
}

// ==================== Dữ liệu tra từ ====================

class Sense(val pos: String, val en: String) {
    var vi: String = ""
}

class Entry(
    val query: String,
    val matched: String,
    val phonetic: String,
    val senses: List<Sense>,
    val synonyms: List<String>
) {
    fun toText(): String {
        val sb = StringBuilder()
        if (matched != query) sb.append("Kết quả cho \"$matched\" (bạn nhập \"$query\")\n")
        if (phonetic.isNotEmpty()) sb.append("/$phonetic/\n")
        senses.forEachIndexed { i, s ->
            val head = if (s.pos.isNotEmpty()) "${i + 1}. (${s.pos}) ${s.en}" else "${i + 1}. ${s.en}"
            sb.append(head).append("\n")
            if (s.vi.isNotEmpty()) sb.append("   VI: ").append(s.vi).append("\n")
        }
        if (synonyms.isNotEmpty()) sb.append("Đồng nghĩa: ").append(synonyms.joinToString(", ")).append("\n")
        return sb.toString().trim()
    }
}

class LookupResult(val entry: Entry?, val error: String)

object Dictionary {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/124.0.0.0 Mobile Safari/537.36"
    private const val MAX_SENSES = 8

    fun lookup(input: String): LookupResult {
        val clean = input.trim().lowercase().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return LookupResult(null, "Từ trống.")

        var lastError = ""
        for (cand in candidates(clean)) {
            try {
                val raw = get("https://api.dictionaryapi.dev/api/v2/entries/en/" + enc(cand)) ?: continue
                val entry = parse(clean, cand, raw)
                if (entry != null) return LookupResult(entry, "")
            } catch (e: Exception) {
                lastError = e.toString()
            }
        }
        return LookupResult(
            null,
            if (lastError.isEmpty()) "Không có mục này trong từ điển." else "Lỗi mạng: $lastError"
        )
    }

    private fun parse(query: String, matched: String, raw: String): Entry? {
        val arr = JSONArray(raw)
        if (arr.length() == 0) return null
        val first = arr.getJSONObject(0)

        var phonetic = first.optString("phonetic", "").replace("/", "").trim()
        val phs = first.optJSONArray("phonetics")
        if (phonetic.isEmpty() && phs != null) {
            for (i in 0 until phs.length()) {
                val t = phs.getJSONObject(i).optString("text", "").replace("/", "").trim()
                if (t.isNotEmpty()) {
                    phonetic = t
                    break
                }
            }
        }

        val senses = mutableListOf<Sense>()
        val syn = LinkedHashSet<String>()
        val meanings = first.optJSONArray("meanings") ?: JSONArray()
        for (i in 0 until meanings.length()) {
            val m = meanings.getJSONObject(i)
            val pos = m.optString("partOfSpeech", "")
            val defs = m.optJSONArray("definitions") ?: JSONArray()
            var taken = 0
            for (j in 0 until defs.length()) {
                if (taken >= 2 || senses.size >= MAX_SENSES) break
                val d = defs.getJSONObject(j).optString("definition", "").trim()
                if (d.isNotEmpty()) {
                    senses.add(Sense(pos, d))
                    taken++
                }
            }
            val s = m.optJSONArray("synonyms") ?: JSONArray()
            for (j in 0 until minOf(4, s.length())) syn.add(s.getString(j))
        }
        if (senses.isEmpty()) return null

        // Dịch song song các nghĩa
        val threads = senses.map { s -> Thread { s.vi = translate(s.en) }.also { it.start() } }
        threads.forEach { it.join(12_000) }

        return Entry(query, matched, phonetic, senses, syn.take(6))
    }

    private fun translate(text: String): String = try {
        val raw = get(
            "https://api.mymemory.translated.net/get?q=" +
                enc(text.take(450)) + "&langpair=en%7Cvi"
        ) ?: ""
        val out = JSONObject(raw).optJSONObject("responseData")
            ?.optString("translatedText", "")?.trim().orEmpty()
        if (out.contains("MYMEMORY WARNING", ignoreCase = true)) "" else out
    } catch (e: Exception) {
        ""
    }

    // Thử lần lượt: nguyên bản, bỏ từng từ, bỏ đuôi -s/-es/-ed/-ing
    private fun candidates(s: String): List<String> {
        val out = LinkedHashSet<String>()
        out.add(s)
        val words = s.split(" ")
        if (words.size > 1) {
            for (i in words.indices) {
                out.add(words.filterIndexed { j, _ -> j != i }.joinToString(" "))
            }
        }
        for (stem in stems(words.last())) {
            out.add((words.dropLast(1) + stem).joinToString(" "))
        }
        out.remove("")
        return out.toList()
    }

    private fun stems(w: String): List<String> {
        val r = mutableListOf<String>()
        if (w.endsWith("ies") && w.length > 4) r.add(w.dropLast(3) + "y")
        if (w.endsWith("es") && w.length > 3) r.add(w.dropLast(2))
        if (w.endsWith("s") && w.length > 3) r.add(w.dropLast(1))
        if (w.endsWith("ed") && w.length > 4) {
            r.add(w.dropLast(2))
            r.add(w.dropLast(1))
        }
        if (w.endsWith("ing") && w.length > 5) {
            r.add(w.dropLast(3))
            r.add(w.dropLast(3) + "e")
        }
        return r
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    // Trả về null nếu 404. Ném lỗi với mã khác.
    private fun get(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 8_000
            conn.readTimeout = 8_000
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code == 404) return null
            if (code != 200) throw IllegalStateException("HTTP $code")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}

// ==================== AnkiDroid ====================

object AnkiHelper {
    const val PERM = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
    private const val AUTH = "com.ichi2.anki.flashcards"

    class Deck(val id: Long, val name: String)
    class Res<T>(val value: T?, val error: String?)

    fun listDecks(ctx: Context): Res<List<Deck>> = try {
        val list = readMap(ctx, "content://$AUTH/decks/all")
            .map { Deck(it.first, it.second) }
            .sortedBy { it.name }
        Res(list, null)
    } catch (e: Exception) {
        Res(null, "${e.javaClass.simpleName}: ${e.message}")
    }

    fun addNote(ctx: Context, deckId: Long, front: String, back: String): Res<Unit> = try {
        val modelId = readMap(ctx, "content://$AUTH/models/all")
            .firstOrNull { it.second == "Basic" }?.first
            ?: throw IllegalStateException("Không tìm thấy loại thẻ Basic trong AnkiDroid")

        val values = ContentValues().apply {
            put("mid", modelId)
            put("flds", listOf(front, back.replace("\n", "<br>")).joinToString("\u001f"))
            put("tags", "wordnote")
        }
        val noteUri = ctx.contentResolver.insert(Uri.parse("content://$AUTH/notes"), values)
                        ?: throw IllegalStateException("AnkiDroid không tạo được thẻ")

        val cardValues = ContentValues().apply { put("deck_id", deckId) }
        ctx.contentResolver.update(Uri.withAppendedPath(noteUri, "cards"), cardValues, null, null)
        Res(Unit, null)
    } catch (e: Exception) {
        Res(null, "${e.javaClass.simpleName}: ${e.message}")
    }

    // AnkiDroid trả về một dòng, cột đầu là JSON dạng {"id": {"name": "..."}}
    private fun readMap(ctx: Context, url: String): List<Pair<Long, String>> {
        val raw = ctx.contentResolver.query(Uri.parse(url), null, null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: throw IllegalStateException("AnkiDroid không trả dữ liệu cho $url")

        val obj = JSONObject(raw)
        return obj.keys().asSequence().map { k ->
            val v = obj.get(k)
            val name = if (v is JSONObject) v.getString("name") else v.toString()
            k.toLong() to name
        }.toList()
    }
}
