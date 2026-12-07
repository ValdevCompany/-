package com.detox.browser

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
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
import android.widget.ScrollView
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

    private class Tab(val web: WebView, var title: String = "Новая вкладка")

    // Соцсети, отвлекающие сайты и рекламные трекеры (ускоряют загрузку страниц)
    private val blockedDomains = listOf(
        "facebook.com", "facebook.net", "fb.com", "fbcdn.net", "instagram.com", "cdninstagram.com",
        "threads.net", "tiktok.com", "twitter.com", "x.com", "vk.com", "vk.ru", "ok.ru",
        "snapchat.com", "reddit.com", "pinterest.com", "linkedin.com", "discord.com", "twitch.tv",
        "youtube.com", "youtu.be", "t.me", "telegram.org",
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adnxs.com",
        "taboola.com", "outbrain.com", "criteo.com", "scorecardresearch.com", "google-analytics.com"
    )

    // Взрослый контент: ключевое слово в адресе хоста
    private val adultWords = listOf(
        "porn", "xxx", "xvideos", "xnxx", "xhamster", "redtube", "youporn", "spankbang",
        "onlyfans", "chaturbate", "brazzers", "hentai", "erome", "rule34"
    )

    private val cBg = 0xFFF3F6F4.toInt()
    private val cSurface = 0xFFFFFFFF.toInt()
    private val cField = 0xFFE9EFEB.toInt()
    private val cText = 0xFF1B2420.toInt()
    private val cSub = 0xFF6B7A72.toInt()
    private val cAccent = 0xFF1F9D6B.toInt()

    private val prefs by lazy { getSharedPreferences("detox", MODE_PRIVATE) }
    private val ui = Handler(Looper.getMainLooper())
    private val stats = HashMap<String, Int>()
    private val tabs = ArrayList<Tab>()
    private var cur = 0
    private var tickCount = 0
    private var used = 0
    private var locked = false
    private var bm: List<Pair<String, String>> = emptyList()

    @Volatile private var blockSet: Set<String> = emptySet()
    @Volatile private var focusHosts: Set<String> = emptySet()
    @Volatile private var focusEnd = 0L
    @Volatile private var blockedCount = 0

    private lateinit var urlBar: EditText
    private lateinit var chip: TextView
    private lateinit var star: TextView
    private lateinit var tabBtn: TextView
    private lateinit var loadBar: ProgressBar
    private lateinit var frame: FrameLayout
    private lateinit var lockView: LinearLayout
    private lateinit var lockMsg: TextView
    private lateinit var tabsView: LinearLayout
    private lateinit var tabsList: LinearLayout
    private lateinit var tabsTitle: TextView

    private val web: WebView get() = tabs[cur].web

    private var limitMin: Int
        get() = prefs.getInt("limit", 60)
        set(v) = prefs.edit().putInt("limit", v).apply()
    private var nightOn: Boolean
        get() = prefs.getBoolean("nightOn", true)
        set(v) = prefs.edit().putBoolean("nightOn", v).apply()
    private var useGoogle: Boolean
        get() = prefs.getBoolean("google", true)
        set(v) = prefs.edit().putBoolean("google", v).apply()

    // ---------- Данные ----------

    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun rollDay() {
        if (prefs.getString("day", "") != today()) {
            prefs.edit().putString("day", today()).putInt("used", 0).putInt("blocked", 0)
                .putString("stats", "{}").apply()
            used = 0
            blockedCount = 0
            stats.clear()
        }
    }

    private fun loadState() {
        used = prefs.getInt("used", 0)
        blockedCount = prefs.getInt("blocked", 0)
        focusEnd = prefs.getLong("focus", 0L)
        try {
            val j = JSONObject(prefs.getString("stats", "{}") ?: "{}")
            j.keys().forEach { stats[it] = j.getInt(it) }
        } catch (e: Exception) {
        }
        bm = prefs.getStringSet("bm", emptySet())!!.mapNotNull {
            val p = it.split("\u0001")
            if (p.size == 2) p[0] to p[1] else null
        }.sortedBy { it.first.lowercase() }
        rebuildFocus()
        rebuildBlock()
    }

    private fun persist() {
        prefs.edit().putInt("used", used).putInt("blocked", blockedCount)
            .putString("stats", JSONObject(stats as Map<*, *>).toString()).apply()
    }

    private fun customDomains(): Set<String> = prefs.getStringSet("custom", emptySet())!!.toSet()

    private fun rebuildBlock() {
        blockSet = (blockedDomains + customDomains()).toHashSet()
    }

    private fun rebuildFocus() {
        focusHosts = bm.mapNotNull { Uri.parse(it.second).host?.lowercase()?.removePrefix("www.") }.toHashSet()
    }

    private fun saveBookmarks(l: List<Pair<String, String>>) {
        bm = l.sortedBy { it.first.lowercase() }
        prefs.edit().putStringSet("bm", bm.map { it.first + "\u0001" + it.second }.toSet()).apply()
        rebuildFocus()
    }

    private fun focusLeftSec(): Int =
        maxOf(0, ((focusEnd - System.currentTimeMillis()) / 1000).toInt())

    // Проверка домена и всех его родительских доменов по множеству (быстро)
    private fun inSet(set: Set<String>, host: String): Boolean {
        var h = host
        while (h.isNotEmpty()) {
            if (set.contains(h)) return true
            val i = h.indexOf('.')
            h = if (i < 0) "" else h.substring(i + 1)
        }
        return false
    }

    private fun blockReason(host: String, mainFrame: Boolean): String? {
        val h = host.lowercase().removePrefix("www.")
        if (h == "detox.local") return null
        if (inSet(blockSet, h) || adultWords.any { h.contains(it) }) return "Сайт в списке блокировки"
        if (mainFrame && focusLeftSec() > 0 && !inSet(focusHosts, h))
            return "Идёт режим фокуса: открываются только закладки"
        return null
    }

    private fun lockReason(): String? {
        if (nightOn) {
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val s = prefs.getInt("ns", 23)
            val e = prefs.getInt("ne", 6)
            val night = if (s > e) (hour >= s || hour < e) else (hour in s until e)
            if (night) return "Ночной режим ($s:00–$e:00)\nПора отдыхать"
        }
        if (used >= limitMin * 60) return "Дневной лимит ($limitMin мин) исчерпан\nУвидимся завтра"
        return null
    }

    // ---------- Страницы ----------

    private fun isHome(u: String) =
        u.isEmpty() || u.contains("detox.local") || u.startsWith("about:") || u.startsWith("data:")

    private fun esc(s: String) =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;")

    private fun searchUrl(q: String, ai: Boolean = false): String {
        val e = URLEncoder.encode(q, "UTF-8")
        return if (ai || useGoogle) "https://www.google.com/search?safe=active&q=$e" + (if (ai) "&udm=50" else "")
        else "https://duckduckgo.com/?kp=1&q=$e"
    }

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
        val left = maxOf(0, limitMin * 60 - used) / 60
        val tiles = bm.joinToString("") {
            "<a class=t href='${esc(it.second)}'><b>${esc(it.first.take(1).uppercase())}</b>" +
                "<span>${esc(it.first.take(14))}</span></a>"
        }
        val footer = if (tiles.isEmpty()) "Удерживай ☆ на сайте, чтобы добавить его сюда"
        else "Удерживай плитку, чтобы убрать её<br>Заблокировано попыток сегодня: $blockedCount"
        val form = if (useGoogle)
            "<form action='https://www.google.com/search' method='get'><input type=hidden name=safe value=active>" +
                "<input name=q placeholder='Поиск в Google' autocomplete=off>" +
                "<div class=bt><button type=submit>Найти</button>" +
                "<button type=submit name=udm value=50>✨ Спросить ИИ</button></div></form>"
        else
            "<form action='https://duckduckgo.com/' method='get'><input type=hidden name=kp value=1>" +
                "<input name=q placeholder='Поиск в DuckDuckGo' autocomplete=off></form>"
        return """<html><head><meta name='viewport' content='width=device-width,initial-scale=1'><style>
body{margin:0;padding:28px 20px;font-family:sans-serif;background:#F3F6F4;color:#1B2420;text-align:center}
h1{font-size:26px;margin:30px 0 4px}
.sub{color:#6B7A72;margin:0 0 8px;font-size:13px;line-height:1.5}
.big{font-size:44px;font-weight:700;color:#1F9D6B}
input{width:100%;box-sizing:border-box;padding:15px 20px;border-radius:28px;border:0;background:#fff;font-size:16px;box-shadow:0 2px 10px rgba(0,0,0,.08);outline:none;margin:22px 0 14px}
.bt{display:flex;gap:10px;justify-content:center;margin-bottom:18px}
button{border:0;border-radius:22px;padding:11px 20px;font-size:15px;background:#fff;color:#1B2420;box-shadow:0 2px 8px rgba(0,0,0,.08)}
button+button{background:#1F9D6B;color:#fff}
.g{display:flex;flex-wrap:wrap;gap:14px;justify-content:center;margin-top:10px}
.t{width:76px;text-decoration:none;color:#1B2420;font-size:12px}
.t b{display:flex;align-items:center;justify-content:center;width:56px;height:56px;margin:0 auto 6px;border-radius:18px;background:#fff;color:#1F9D6B;font-size:22px;box-shadow:0 2px 8px rgba(0,0,0,.08)}
.t span{display:block;overflow:hidden;white-space:nowrap;text-overflow:ellipsis}
</style></head><body>
<h1>$hello 👋</h1>
<p class=sub>Осталось сегодня</p>
<div class=big>$left мин</div>
$form
<div class=g>$tiles</div>
<p class=sub style='margin-top:30px'>$footer</p>
</body></html>"""
    }

    private fun loadHome(w: WebView = web) {
        w.loadDataWithBaseURL("https://detox.local/", homeHtml(), "text/html", "utf-8", null)
    }

    private fun go(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.contains(".") && !t.contains(" ") -> "https://$t"
            else -> searchUrl(t)
        }
        web.loadUrl(url)
    }

    // ---------- Таймер ----------

    private val tick = object : Runnable {
        override fun run() {
            rollDay()
            val reason = lockReason()
            if (reason == null) {
                used++
                val host = Uri.parse(web.url ?: "").host?.removePrefix("www.")
                if (host != null && host != "detox.local") stats[host] = (stats[host] ?: 0) + 1
                if (locked) {
                    locked = false
                    lockView.visibility = View.GONE
                    web.onResume()
                }
            } else {
                lockMsg.text = reason
                if (!locked) {
                    locked = true
                    lockView.visibility = View.VISIBLE
                    tabsView.visibility = View.GONE
                    tabs.forEach { it.web.onPause() }
                }
            }
            updateChip()
            tickCount++
            if (tickCount % 10 == 0) persist()
            ui.postDelayed(this, 1000)
        }
    }

    private fun updateChip() {
        val f = focusLeftSec()
        chip.text = if (f > 0) "🎯 %d:%02d".format(f / 60, f % 60)
        else "⏳ ${maxOf(0, limitMin * 60 - used) / 60} мин"
    }

    // ---------- Элементы интерфейса ----------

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

    private fun tv(label: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = label
        textSize = size
        setTextColor(color)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun btn(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        background = pill(cAccent, 20)
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(9), dp(16), dp(9))
        setOnClickListener { onClick() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun makeWeb(): WebView {
        val w = WebView(this)
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.mediaPlaybackRequiresUserGesture = true
        s.setSupportMultipleWindows(false)
        // Обычный мобильный Chrome вместо урезанного WebView: сайты и Google грузятся полноценно
        s.userAgentString = s.userAgentString.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+ "), "")
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (view === web) {
                    loadBar.progress = newProgress
                    loadBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.INVISIBLE
                }
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                val t = tabs.firstOrNull { it.web === view }
                if (t != null && title != null && !isHome(view.url ?: "")) t.title = title
                if (view === web) updateStar()
            }
        }
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val sc = r.url.scheme
                return sc != "http" && sc != "https"
            }

            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                val host = r.url.host ?: return null
                val why = blockReason(host, r.isForMainFrame) ?: return null
                if (!r.isForMainFrame)
                    return WebResourceResponse("text/plain", "utf-8", "".byteInputStream())
                blockedCount++
                return WebResourceResponse("text/html", "utf-8", blockPage(host, why).byteInputStream())
            }

            override fun onPageStarted(v: WebView, url: String, f: Bitmap?) {
                val t = tabs.firstOrNull { it.web === v }
                if (t != null) t.title = if (isHome(url)) "Новая вкладка" else (Uri.parse(url).host ?: url)
                if (v === web) refreshBar()
            }
        }
        // Долгое нажатие на плитку закладки на стартовой странице: убрать
        w.setOnLongClickListener {
            val r = w.hitTestResult
            if (r.type == WebView.HitTestResult.SRC_ANCHOR_TYPE && isHome(w.url ?: "")) {
                val b = bm.firstOrNull { it.second == (r.extra ?: "") }
                if (b != null) {
                    confirmRemove(b)
                    true
                } else false
            } else false
        }
        applyGray(w)
        return w
    }

    private fun applyGray(w: WebView) {
        if (prefs.getBoolean("gray", false)) {
            val p = Paint()
            val cm = ColorMatrix()
            cm.setSaturation(0f)
            p.colorFilter = ColorMatrixColorFilter(cm)
            w.setLayerType(View.LAYER_TYPE_HARDWARE, p)
        } else {
            w.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    // ---------- Вкладки ----------

    private fun refreshBar() {
        val u = web.url ?: ""
        urlBar.setText(if (isHome(u)) "" else u)
        tabBtn.text = tabs.size.toString()
        updateStar()
    }

    private fun updateStar() {
        val u = web.url ?: ""
        val on = bm.any { it.second == u }
        star.text = if (on) "★" else "☆"
        star.setTextColor(if (on) cAccent else cText)
    }

    private fun applyVisibility() {
        tabs.forEachIndexed { j, t ->
            t.web.visibility = if (j == cur) View.VISIBLE else View.GONE
            if (j == cur && !locked) t.web.onResume()
        }
        refreshBar()
    }

    private fun newTab(url: String? = null) {
        if (tabs.size >= 8) {
            toast("Максимум 8 вкладок")
            return
        }
        val w = makeWeb()
        tabs.add(Tab(w))
        frame.addView(w, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        cur = tabs.size - 1
        tabsView.visibility = View.GONE
        applyVisibility()
        if (url == null) loadHome(w) else w.loadUrl(url)
    }

    private fun switchTo(i: Int) {
        cur = i
        tabsView.visibility = View.GONE
        applyVisibility()
    }

    private fun closeTab(i: Int) {
        if (tabs.size == 1) {
            loadHome(tabs[0].web)
            tabs[0].web.clearHistory()
            tabsView.visibility = View.GONE
            return
        }
        val t = tabs.removeAt(i)
        frame.removeView(t.web)
        t.web.destroy()
        if (i < cur) cur-- else if (cur >= tabs.size) cur = tabs.size - 1
        applyVisibility()
    }

    private fun showTabs() {
        tabsTitle.text = "Вкладки: ${tabs.size}"
        tabsList.removeAllViews()
        tabs.forEachIndexed { i, t ->
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.addView(tv(t.title.ifBlank { "Новая вкладка" }, 15f, cText, true))
            col.addView(tv(Uri.parse(t.web.url ?: "").host ?: "Домашняя страница", 12f, cSub))
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = pill(if (i == cur) 0x331F9D6B else cSurface, 16)
            row.setPadding(dp(16), dp(12), dp(6), dp(12))
            row.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(icon("✕") {
                closeTab(i)
                if (tabsView.visibility == View.VISIBLE) showTabs()
            })
            row.setOnClickListener { switchTo(i) }
            val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            lp.setMargins(dp(12), dp(5), dp(12), dp(5))
            tabsList.addView(row, lp)
        }
        tabsView.visibility = View.VISIBLE
    }

    // ---------- Создание экрана ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        rollDay()
        loadState()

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
            setPadding(dp(9), dp(6), dp(9), dp(6))
            setOnClickListener { showStats() }
        }
        star = icon("☆") { showBookmarks() }
        star.setOnLongClickListener {
            toggleBookmark()
            true
        }
        tabBtn = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(cText)
            text = "1"
            background = GradientDrawable().apply {
                setStroke(dp(2), cText)
                cornerRadius = dp(7).toFloat()
            }
            setOnClickListener { showTabs() }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cSurface)
            setPadding(dp(8), dp(6), dp(4), dp(6))
            addView(urlBar, LinearLayout.LayoutParams(0, dp(42), 1f))
            addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
            addView(star)
            addView(tabBtn, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                marginStart = dp(4)
                marginEnd = dp(6)
            })
            addView(icon("⋮") { showMenu() })
        }
        loadBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(cAccent)
            visibility = View.INVISIBLE
        }

        lockMsg = tv("", 20f, cText)
        lockMsg.maxLines = 4
        lockMsg.gravity = Gravity.CENTER
        lockView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(cBg)
            visibility = View.GONE
            isClickable = true
            setPadding(dp(32), 0, dp(32), 0)
            addView(tv("🌿", 56f, cText).apply { gravity = Gravity.CENTER })
            addView(lockMsg, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = dp(12)
                bottomMargin = dp(24)
            })
            addView(btn("Настройки") { showSettings() })
        }

        tabsTitle = tv("", 18f, cText, true)
        tabsList = LinearLayout(this)
        tabsList.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(this)
        scroll.addView(tabsList)
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(16), dp(10), dp(8), dp(10))
        header.addView(tabsTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(btn("＋ Новая") { newTab() })
        header.addView(icon("✕") { tabsView.visibility = View.GONE })
        tabsView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
            visibility = View.GONE
            isClickable = true
            addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }

        frame = FrameLayout(this)
        frame.addView(lockView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        frame.addView(tabsView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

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
                when {
                    tabsView.visibility == View.VISIBLE -> tabsView.visibility = View.GONE
                    web.canGoBack() -> web.goBack()
                    tabs.size > 1 -> closeTab(cur)
                    else -> finish()
                }
            }
        })

        newTab()
    }

    override fun onResume() {
        super.onResume()
        ui.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(tick)
        persist()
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

    private fun showMenu() {
        val focusOn = focusLeftSec() > 0
        val items = arrayOf(
            "➕  Новая вкладка",
            "🏠  Домой",
            "✨  Спросить ИИ",
            "📚  Закладки",
            if (focusOn) "🎯  Выключить фокус" else "🎯  Режим фокуса",
            "📊  Статистика",
            "⚙️  Настройки"
        )
        AlertDialog.Builder(this).setItems(items) { _, i ->
            when (i) {
                0 -> newTab()
                1 -> loadHome()
                2 -> ask("Спросить ИИ (Google)", "Твой вопрос", InputType.TYPE_CLASS_TEXT) {
                    if (it.isNotEmpty()) web.loadUrl(searchUrl(it, true))
                }
                3 -> showBookmarks()
                4 -> showFocus()
                5 -> showStats()
                6 -> showSettings()
            }
        }.show()
    }

    private fun toggleBookmark() {
        val url = web.url ?: ""
        if (!url.startsWith("http") || isHome(url)) {
            toast("Открой сайт, чтобы добавить его")
            return
        }
        if (bm.any { it.second == url }) {
            saveBookmarks(bm.filter { it.second != url })
            toast("Убрано из закладок")
        } else {
            val t = tabs[cur].title
            val title = (if (t.isBlank() || t == "Новая вкладка") (Uri.parse(url).host ?: url) else t).take(30)
            saveBookmarks(bm + (title to url))
            toast("★ Добавлено в закладки")
        }
        updateStar()
    }

    private fun showBookmarks() {
        if (bm.isEmpty()) {
            toast("Закладок нет. Удерживай ☆ на сайте, чтобы добавить")
            return
        }
        val l = bm
        AlertDialog.Builder(this).setTitle("Закладки")
            .setItems(l.map { it.first }.toTypedArray()) { _, i -> web.loadUrl(l[i].second) }
            .setNeutralButton("Убрать…") { _, _ -> removeBookmark() }
            .setNegativeButton("Закрыть", null).show()
    }

    private fun removeBookmark() {
        val l = bm
        AlertDialog.Builder(this).setTitle("Нажми, чтобы убрать")
            .setItems(l.map { it.first }.toTypedArray()) { _, i ->
                saveBookmarks(l.filterIndexed { j, _ -> j != i })
                updateStar()
            }.show()
    }

    private fun confirmRemove(b: Pair<String, String>) {
        AlertDialog.Builder(this).setTitle("Убрать «${b.first}» из закладок?")
            .setPositiveButton("Убрать") { _, _ ->
                saveBookmarks(bm.filter { it.second != b.second })
                loadHome()
            }
            .setNegativeButton("Отмена", null).show()
    }

    private fun showFocus() {
        if (focusLeftSec() > 0) {
            AlertDialog.Builder(this).setTitle("Выключить режим фокуса?")
                .setPositiveButton("Выключить") { _, _ ->
                    focusEnd = 0L
                    prefs.edit().putLong("focus", 0L).apply()
                    updateChip()
                    toast("Фокус выключен")
                }
                .setNegativeButton("Продолжить фокус", null).show()
            return
        }
        if (bm.isEmpty()) {
            toast("Сначала добавь сайты в закладки: в фокусе открываются только они")
            return
        }
        val mins = intArrayOf(25, 45, 60)
        AlertDialog.Builder(this).setTitle("Фокус: открываются только закладки")
            .setItems(arrayOf("25 минут", "45 минут", "60 минут")) { _, i ->
                focusEnd = System.currentTimeMillis() + mins[i] * 60_000L
                prefs.edit().putLong("focus", focusEnd).apply()
                loadHome()
                updateChip()
                toast("Фокус начался")
            }.show()
    }

    private fun showStats() {
        val top = stats.entries.sortedByDescending { it.value }.take(6)
            .joinToString("\n") { it.key + " — " + (it.value / 60) + " мин" }
        val msg = "Сегодня: ${used / 60} из $limitMin мин\n" +
            "Заблокировано попыток: $blockedCount\n\n" +
            (if (top.isEmpty()) "Пока нет данных" else top)
        AlertDialog.Builder(this).setTitle("📊 Статистика").setMessage(msg)
            .setPositiveButton("OK", null).show()
    }

    private fun showSettings() {
        val onOff = { b: Boolean -> if (b) "вкл" else "выкл" }
        val items = arrayOf(
            "⏱  Дневной лимит: $limitMin мин",
            "➕  +15 минут на сегодня",
            "🌙  Ночной режим: ${onOff(nightOn)}",
            "🕙  Часы ночного режима: ${prefs.getInt("ns", 23)}–${prefs.getInt("ne", 6)}",
            "🎨  Чёрно-белый режим: ${onOff(prefs.getBoolean("gray", false))}",
            "🔎  Поиск: ${if (useGoogle) "Google (с ИИ)" else "DuckDuckGo"}",
            "🚫  Заблокировать сайт",
            "📋  Мои блокировки"
        )
        AlertDialog.Builder(this).setTitle("Настройки").setItems(items) { _, i ->
            when (i) {
                0 -> ask("Лимит в минутах", "например 60", InputType.TYPE_CLASS_NUMBER) {
                    val m = it.toIntOrNull()
                    if (m != null && m > 0) limitMin = m
                    updateChip()
                }
                1 -> {
                    used = maxOf(0, used - 900)
                    persist()
                    updateChip()
                    toast("Добавлено 15 минут")
                }
                2 -> {
                    nightOn = !nightOn
                    toast("Ночной режим: ${onOff(nightOn)}")
                }
                3 -> ask("Ночной режим: с какого часа до какого", "например 23-6", InputType.TYPE_CLASS_TEXT) {
                    val p = it.split("-")
                    val a = p.getOrNull(0)?.trim()?.toIntOrNull()
                    val b = p.getOrNull(1)?.trim()?.toIntOrNull()
                    if (a != null && b != null && a in 0..23 && b in 0..23)
                        prefs.edit().putInt("ns", a).putInt("ne", b).apply()
                }
                4 -> {
                    prefs.edit().putBoolean("gray", !prefs.getBoolean("gray", false)).apply()
                    tabs.forEach { applyGray(it.web) }
                }
                5 -> {
                    useGoogle = !useGoogle
                    toast(if (useGoogle) "Поиск: Google" else "Поиск: DuckDuckGo")
                }
                6 -> ask("Домен", "example.com", InputType.TYPE_CLASS_TEXT) {
                    val d = it.lowercase().removePrefix("https://").removePrefix("http://")
                        .removePrefix("www.").substringBefore("/")
                    if (d.isNotEmpty()) {
                        prefs.edit().putStringSet("custom", customDomains() + d).apply()
                        rebuildBlock()
                    }
                }
                7 -> showCustom()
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
                rebuildBlock()
            }.show()
    }
}
