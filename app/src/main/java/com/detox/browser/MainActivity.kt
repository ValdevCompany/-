package com.detox.browser

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.HashMap
import java.util.Locale

class MainActivity : AppCompatActivity() {

    // Соцсети и отвлекающие сайты. Лишнее можно удалить, например youtube.com
    private val blockedDomains = listOf(
        "facebook.com", "fb.com", "fbcdn.net", "instagram.com", "cdninstagram.com", "threads.net",
        "tiktok.com", "twitter.com", "x.com", "vk.com", "vk.ru", "ok.ru", "snapchat.com",
        "reddit.com", "pinterest.com", "linkedin.com", "discord.com", "twitch.tv",
        "youtube.com", "youtu.be", "t.me", "telegram.org"
    )

    // Взрослый контент: ключевое слово в адресе хоста
    private val adultWords = listOf(
        "porn", "xxx", "xvideos", "xnxx", "xhamster", "redtube", "youporn", "spankbang",
        "onlyfans", "chaturbate", "brazzers", "hentai", "erome", "rule34"
    )

    // Цвета
    private val cBg = 0xFFF3F6F4.toInt()
    private val cSurface = 0xFFFFFFFF.toInt()
    private val cField = 0xFFE9EFEB.toInt()
    private val cText = 0xFF1B2420.toInt()
    private val cSub = 0xFF6B7A72.toInt()
    private val cAccent = 0xFF1F9D6B.toInt()

    private val prefs by lazy { getSharedPreferences("detox", MODE_PRIVATE) }
    private val ui = Handler(Looper.getMainLooper())
    private val stats = HashMap<String, Int>()
    private var tickCount = 0

    private lateinit var web: WebView
    private lateinit var urlBar: EditText
    private lateinit var chip: TextView
    private lateinit var loadBar: ProgressBar
    private lateinit var lockView: LinearLayout
    private lateinit var lockMsg: TextView

    private var limitMin: Int
        get() = prefs.getInt("limit", 60)
        set(v) = prefs.edit().putInt("limit", v).apply()
    private var pin: String
        get() = prefs.getString("pin", "1234")!!
        set(v) = prefs.edit().putString("pin", v).apply()

    // ---------- Данные ----------

    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    private fun usedSec() = prefs.getInt("used", 0)

    private fun rollDay() {
        if (prefs.getString("day", "") != today()) {
            prefs.edit().putString("day", today()).putInt("used", 0).putInt("blocked", 0)
                .putString("stats", "{}").apply()
            stats.clear()
        }
    }

    private fun loadStats() {
        try {
            val j = JSONObject(prefs.getString("stats", "{}") ?: "{}")
            j.keys().forEach { stats[it] = j.getInt(it) }
        } catch (e: Exception) {
        }
    }

    private fun saveStats() {
         prefs.edit().putString("stats", JSONObject(stats as Map<*, *>).toString()).apply()
    }

    private fun customDomains(): Set<String> = prefs.getStringSet("custom", emptySet())!!.toSet()

    private fun bookmarks(): List<Pair<String, String>> =
        prefs.getStringSet("bm", emptySet())!!.mapNotNull {
            val p = it.split("\u0001")
            if (p.size == 2) p[0] to p[1] else null
        }.sortedBy { it.first.lowercase() }

    private fun saveBookmarks(l: List<Pair<String, String>>) {
        prefs.edit().putStringSet("bm", l.map { it.first + "\u0001" + it.second }.toSet()).apply()
    }

    private fun focusLeftSec(): Int =
        maxOf(0, ((prefs.getLong("focus", 0L) - System.currentTimeMillis()) / 1000).toInt())

    private fun focusAllowed(h: String): Boolean = bookmarks().any {
        val bh = Uri.parse(it.second).host?.lowercase()?.removePrefix("www.") ?: return@any false
        h == bh || h.endsWith(".$bh")
    }

    // Возвращает причину блокировки или null, если сайт разрешён
    private fun blockReason(host: String, mainFrame: Boolean): String? {
        val h = host.lowercase().removePrefix("www.")
        if (h == "detox.local") return null
        if ((blockedDomains + customDomains()).any { h == it || h.endsWith(".$it") } ||
            adultWords.any { h.contains(it) }
        ) return "Сайт в списке блокировки"
        if (mainFrame && focusLeftSec() > 0 && !focusAllowed(h))
            return "Идёт режим фокуса: открываются только закладки"
        return null
    }

    private fun lockReason(): String? {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val s = prefs.getInt("ns", 23)
        val e = prefs.getInt("ne", 6)
        val night = if (s > e) (hour >= s || hour < e) else (hour in s until e)
        if (night) return "Ночной режим ($s:00–$e:00)\nПора отдыхать"
        if (usedSec() >= limitMin * 60) return "Дневной лимит ($limitMin мин) исчерпан\nУвидимся завтра"
        return null
    }

    // ---------- Страницы ----------

    private fun esc(s: String) =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;")

    private fun blockPage(host: String, why: String) =
        "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>" +
        "<body style='font-family:sans-serif;text-align:center;background:#F3F6F4;color:#1B2420;padding:0 24px'>" +
        "<div style='margin-top:26vh;font-size:56px'>🛡️</div><h2>Остановись на секунду</h2>" +
        "<p style='color:#6B7A72'>${esc(host)}<br>$why</p>" +
        "<p style='color:#1F9D6B'>Лучше займись чем-то настоящим 🌿</p></body></html>"

    private fun homeHtml(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val hello = when {
            h < 6 -> "Доброй ночи"
            h < 12 -> "Доброе утро"
            h < 18 -> "Добрый день"
            else -> "Добрый вечер"
        }
        val left = maxOf(0, limitMin * 60 - usedSec()) / 60
        val tiles = bookmarks().joinToString("") {
            "<a class=t href='${esc(it.second)}'><b>${esc(it.first.take(1).uppercase())}</b>" +
                "<span>${esc(it.first.take(14))}</span></a>"
        }
        val footer = if (tiles.isEmpty()) "Добавляй любимые сайты: меню ⋮ → ⭐ В закладки"
        else "Сегодня заблокировано попыток: ${prefs.getInt("blocked", 0)}"
        return """<html><head><meta name='viewport' content='width=device-width,initial-scale=1'><style>
body{margin:0;padding:28px 20px;font-family:sans-serif;background:#F3F6F4;color:#1B2420;text-align:center}
h1{font-size:26px;margin:36px 0 4px}
.sub{color:#6B7A72;margin:0 0 8px;font-size:14px}
.big{font-size:44px;font-weight:700;color:#1F9D6B}
input{width:100%;box-sizing:border-box;padding:15px 20px;border-radius:28px;border:0;background:#fff;font-size:16px;box-shadow:0 2px 10px rgba(0,0,0,.08);outline:none;margin:22px 0}
.g{display:flex;flex-wrap:wrap;gap:14px;justify-content:center;margin-top:10px}
.t{width:76px;text-decoration:none;color:#1B2420;font-size:12px}
.t b{display:flex;align-items:center;justify-content:center;width:56px;height:56px;margin:0 auto 6px;border-radius:18px;background:#fff;color:#1F9D6B;font-size:22px;box-shadow:0 2px 8px rgba(0,0,0,.08)}
.t span{display:block;overflow:hidden;white-space:nowrap;text-overflow:ellipsis}
</style></head><body>
<h1>$hello 👋</h1>
<p class=sub>Осталось сегодня</p>
<div class=big>$left мин</div>
<form action='https://duckduckgo.com/' method='get'><input type=hidden name=kp value=1>
<input name=q placeholder='Поиск в DuckDuckGo' autocomplete=off></form>
<div class=g>$tiles</div>
<p class=sub style='margin-top:30px'>$footer</p>
</body></html>"""
    }

    private fun loadHome() {
        web.loadDataWithBaseURL("https://detox.local/", homeHtml(), "text/html", "utf-8", null)
    }

    private fun go(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.contains(".") && !t.contains(" ") -> "https://$t"
            else -> "https://duckduckgo.com/?kp=1&q=" + URLEncoder.encode(t, "UTF-8")
        }
        web.loadUrl(url)
    }

    // ---------- Таймер ----------

    private val tick = object : Runnable {
        override fun run() {
            rollDay()
            val reason = lockReason()
            if (reason == null) {
                prefs.edit().putInt("used", usedSec() + 1).apply()
                val host = Uri.parse(web.url ?: "").host?.removePrefix("www.")
                if (host != null && host != "detox.local") stats[host] = (stats[host] ?: 0) + 1
                lockView.visibility = View.GONE
                web.onResume()
            } else {
                lockMsg.text = reason
                lockView.visibility = View.VISIBLE
                web.onPause()
            }
            updateChip()
            tickCount++
            if (tickCount % 10 == 0) saveStats()
            ui.postDelayed(this, 1000)
        }
    }

    private fun updateChip() {
        val f = focusLeftSec()
        chip.text = if (f > 0) "🎯 %d:%02d".format(f / 60, f % 60)
        else "⏳ ${maxOf(0, limitMin * 60 - usedSec()) / 60} мин"
    }

    // ---------- Интерфейс ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun pill(color: Int, r: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun icon(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 20f
        gravity = Gravity.CENTER
        setTextColor(cText)
        minWidth = dp(40)
        minHeight = dp(42)
        setOnClickListener { onClick() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        rollDay()
        loadStats()

        window.statusBarColor = cSurface
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true

        urlBar = EditText(this).apply {
            hint = "Поиск или адрес"
            isSingleLine = true
            textSize = 15f
            setTextColor(cText)
            setHintTextColor(cSub)
            background = pill(cField, 22)
            setPadding(dp(16), 0, dp(16), 0)
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelectAllOnFocus(true)
            setOnEditorActionListener { v, _, _ -> go(v.text.toString()); true }
        }
        chip = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(cAccent)
            background = pill(0x221F9D6B, 16)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { showStats() }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cSurface)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            addView(icon("‹") { if (web.canGoBack()) web.goBack() })
            addView(icon("⌂") { loadHome() })
            addView(urlBar, LinearLayout.LayoutParams(0, dp(42), 1f))
            addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = dp(6)
                marginEnd = dp(2)
            })
            addView(icon("⋮") { showMenu() })
        }
        loadBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(cAccent)
            visibility = View.INVISIBLE
        }

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    loadBar.progress = newProgress
                    loadBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.INVISIBLE
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    val s = r.url.scheme
                    return s != "http" && s != "https"
                }

                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                    val host = r.url.host ?: return null
                    val why = blockReason(host, r.isForMainFrame) ?: return null
                    if (!r.isForMainFrame)
                        return WebResourceResponse("text/plain", "utf-8", "".byteInputStream())
                    prefs.edit().putInt("blocked", prefs.getInt("blocked", 0) + 1).apply()
                    return WebResourceResponse("text/html", "utf-8", blockPage(host, why).byteInputStream())
                }

                override fun onPageStarted(v: WebView, url: String, f: Bitmap?) {
                    urlBar.setText(if (url.contains("detox.local")) "" else url)
                }
            }
        }
        applyGray()

        lockMsg = TextView(this).apply {
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(cText)
        }
        val lockBtn = TextView(this).apply {
            text = "Продлить (PIN)"
            setTextColor(Color.WHITE)
            background = pill(cAccent, 24)
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setOnClickListener { openSettings() }
        }
        lockView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(cBg)
            visibility = View.GONE
            setPadding(dp(32), 0, dp(32), 0)
            addView(TextView(this@MainActivity).apply {
                text = "🌿"
                textSize = 56f
                gravity = Gravity.CENTER
            })
            addView(lockMsg, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = dp(12)
                bottomMargin = dp(24)
            })
            addView(lockBtn)
        }

        val frame = FrameLayout(this).apply {
            addView(web, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(lockView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setBackgroundColor(cBg)
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(loadBar, LinearLayout.LayoutParams(MATCH_PARENT, dp(3)))
            addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })

        loadHome()
    }

    override fun onResume() {
        super.onResume()
        ui.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(tick)
        saveStats()
    }

    private fun applyGray() {
        if (prefs.getBoolean("gray", false)) {
            val p = Paint()
            val cm = ColorMatrix()
            cm.setSaturation(0f)
            p.colorFilter = ColorMatrixColorFilter(cm)
            web.setLayerType(View.LAYER_TYPE_HARDWARE, p)
        } else {
            web.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    // ---------- Диалоги ----------

    private fun ask(title: String, hint: String, mode: Int, onOk: (String) -> Unit) {
        val et = EditText(this)
        et.hint = hint
        et.inputType = mode
        AlertDialog.Builder(this).setTitle(title).setView(et)
            .setPositiveButton("OK") { _, _ -> onOk(et.text.toString().trim()) }
            .setNegativeButton("Отмена", null).show()
    }

    private fun askPin(onOk: () -> Unit) {
        ask("PIN-код", "PIN", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD) {
            if (it == pin) onOk() else toast("Неверный PIN")
        }
    }

    private fun showMenu() {
        val items = arrayOf(
            "🏠  Домой", "⭐  В закладки", "📚  Закладки",
            "🎯  Режим фокуса", "📊  Статистика", "⚙️  Настройки"
        )
        AlertDialog.Builder(this).setItems(items) { _, i ->
            when (i) {
                0 -> loadHome()
                1 -> addBookmark()
                2 -> showBookmarks()
                3 -> showFocus()
                4 -> showStats()
                5 -> openSettings()
            }
        }.show()
    }

    private fun addBookmark() {
        val url = web.url ?: return
        if (!url.startsWith("http") || url.contains("detox.local")) {
            toast("Сначала открой сайт")
            return
        }
        val title = (web.title ?: Uri.parse(url).host ?: url).take(30)
        saveBookmarks(bookmarks().filter { it.second != url } + (title to url))
        toast("Добавлено в закладки")
    }

    private fun showBookmarks() {
        val l = bookmarks()
        if (l.isEmpty()) {
            toast("Закладок пока нет")
            return
        }
        AlertDialog.Builder(this).setTitle("Закладки")
            .setItems(l.map { it.first }.toTypedArray()) { _, i -> web.loadUrl(l[i].second) }
            .setNeutralButton("Удалить…") { _, _ -> removeBookmark() }
            .setNegativeButton("Закрыть", null).show()
    }

    private fun removeBookmark() {
        val l = bookmarks()
        AlertDialog.Builder(this).setTitle("Нажми, чтобы удалить")
            .setItems(l.map { it.first }.toTypedArray()) { _, i ->
                saveBookmarks(l.filterIndexed { j, _ -> j != i })
            }.show()
    }

    private fun showFocus() {
        if (focusLeftSec() > 0) {
            toast("Фокус уже идёт")
            return
        }
        if (bookmarks().isEmpty()) {
            toast("Сначала добавь сайты в закладки: в фокусе открываются только они")
            return
        }
        val mins = intArrayOf(25, 45, 60)
        AlertDialog.Builder(this).setTitle("Фокус: только закладки, выйти нельзя")
            .setItems(arrayOf("25 минут", "45 минут", "60 минут")) { _, i ->
                prefs.edit().putLong("focus", System.currentTimeMillis() + mins[i] * 60_000L).apply()
                loadHome()
                toast("Фокус начался")
            }.show()
    }

    private fun showStats() {
        val top = stats.entries.sortedByDescending { it.value }.take(6)
            .joinToString("\n") { it.key + " — " + (it.value / 60) + " мин" }
        val msg = "Сегодня: ${usedSec() / 60} из $limitMin мин\n" +
            "Заблокировано попыток: ${prefs.getInt("blocked", 0)}\n\n" +
            (if (top.isEmpty()) "Пока нет данных" else top)
        AlertDialog.Builder(this).setTitle("📊 Статистика").setMessage(msg)
            .setPositiveButton("OK", null).show()
    }

    private fun openSettings() {
        if (focusLeftSec() > 0) {
            toast("Настройки закрыты на время фокуса")
            return
        }
        askPin { showSettings() }
    }

    private fun showSettings() {
        val gray = prefs.getBoolean("gray", false)
        val grayText = if (gray) "вкл" else "выкл"
        val items = arrayOf(
            "⏱  Дневной лимит: $limitMin мин",
            "➕  +15 минут на сегодня",
            "🌙  Ночной режим: ${prefs.getInt("ns", 23)}–${prefs.getInt("ne", 6)} ч",
            "🎨  Чёрно-белый режим: $grayText",
            "🚫  Заблокировать сайт",
            "📋  Мои блокировки",
            "🔑  Сменить PIN"
        )
        AlertDialog.Builder(this).setTitle("Настройки").setItems(items) { _, i ->
            when (i) {
                0 -> ask("Лимит в минутах", "например 60", InputType.TYPE_CLASS_NUMBER) {
                    val m = it.toIntOrNull()
                    if (m != null && m > 0) limitMin = m
                }
                1 -> {
                    prefs.edit().putInt("used", maxOf(0, usedSec() - 900)).apply()
                    toast("Добавлено 15 минут")
                }
                2 -> ask("Ночной режим: с какого часа до какого", "например 23-6", InputType.TYPE_CLASS_TEXT) {
                    val p = it.split("-")
                    val a = p.getOrNull(0)?.trim()?.toIntOrNull()
                    val b = p.getOrNull(1)?.trim()?.toIntOrNull()
                    if (a != null && b != null && a in 0..23 && b in 0..23)
                        prefs.edit().putInt("ns", a).putInt("ne", b).apply()
                }
                3 -> {
                    prefs.edit().putBoolean("gray", !gray).apply()
                    applyGray()
                }
                4 -> ask("Домен", "example.com", InputType.TYPE_CLASS_TEXT) {
                    val d = it.lowercase().removePrefix("https://").removePrefix("http://")
                        .removePrefix("www.").substringBefore("/")
                    if (d.isNotEmpty())
                        prefs.edit().putStringSet("custom", customDomains() + d).apply()
                }
                5 -> showCustom()
                6 -> ask("Новый PIN", "минимум 4 цифры", InputType.TYPE_CLASS_NUMBER) {
                    if (it.length >= 4) pin = it
                }
            }
        }.show()
    }

    private fun showCustom() {
        val l = customDomains().sorted()
        if (l.isEmpty()) {
            toast("Своих блокировок нет")
            return
        }
        AlertDialog.Builder(this).setTitle("Нажми, чтобы разблокировать")
            .setItems(l.toTypedArray()) { _, i ->
                prefs.edit().putStringSet("custom", (l - l[i]).toSet()).apply()
            }.show()
    }
}
