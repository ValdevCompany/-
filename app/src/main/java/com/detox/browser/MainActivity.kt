package com.detox.browser

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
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
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.WindowCompat
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.HashMap
import java.util.Locale

/** Векторные иконки, нарисованные кодом (одинаковый стиль на любом телефоне). Сетка 24x24. */
private class Ico(ctx: Context, private val kind: Int, private var tint: Int) : View(ctx) {
    private var filled = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    fun update(color: Int, fill: Boolean = false) {
        tint = color
        filled = fill
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height) / 24f
        c.save()
        c.translate((width - 24f * s) / 2f, (height - 24f * s) / 2f)
        c.scale(s, s)
        p.color = tint
        p.strokeWidth = 2f
        p.style = Paint.Style.STROKE
        val path = Path()
        when (kind) {
            BACK -> {
                path.moveTo(15f, 5f); path.lineTo(8f, 12f); path.lineTo(15f, 19f)
                c.drawPath(path, p)
            }
            HOME -> {
                path.moveTo(3f, 11.5f); path.lineTo(12f, 3.5f); path.lineTo(21f, 11.5f)
                path.moveTo(5.5f, 10f); path.lineTo(5.5f, 20.5f); path.lineTo(18.5f, 20.5f); path.lineTo(18.5f, 10f)
                path.moveTo(10f, 20.5f); path.lineTo(10f, 15f); path.lineTo(14f, 15f); path.lineTo(14f, 20.5f)
                c.drawPath(path, p)
            }
            STAR -> {
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) 9.5f else 4.2f
                    val a = Math.toRadians((-90 + i * 36).toDouble())
                    val x = (12 + r * Math.cos(a)).toFloat()
                    val y = (12.8 + r * Math.sin(a)).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                if (filled) p.style = Paint.Style.FILL_AND_STROKE
                c.drawPath(path, p)
            }
            DOTS -> {
                p.style = Paint.Style.FILL
                c.drawCircle(12f, 5f, 1.9f, p)
                c.drawCircle(12f, 12f, 1.9f, p)
                c.drawCircle(12f, 19f, 1.9f, p)
            }
            PLUS -> {
                c.drawLine(12f, 5f, 12f, 19f, p)
                c.drawLine(5f, 12f, 19f, 12f, p)
            }
            CLOSE -> {
                c.drawLine(6f, 6f, 18f, 18f, p)
                c.drawLine(18f, 6f, 6f, 18f, p)
            }
            REFRESH -> {
                c.drawArc(RectF(5f, 5f, 19f, 19f), -50f, 270f, false, p)
                val a = Math.toRadians(220.0)
                val ex = (12 + 7 * Math.cos(a)).toFloat()
                val ey = (12 + 7 * Math.sin(a)).toFloat()
                val tx = (-Math.sin(a)).toFloat()
                val ty = Math.cos(a).toFloat()
                val nx = Math.cos(a).toFloat()
                val ny = Math.sin(a).toFloat()
                path.moveTo(ex + tx * 3.4f, ey + ty * 3.4f)
                path.lineTo(ex + nx * 3.2f, ey + ny * 3.2f)
                path.lineTo(ex - nx * 3.2f, ey - ny * 3.2f)
                path.close()
                p.style = Paint.Style.FILL_AND_STROKE
                c.drawPath(path, p)
            }
        }
        c.restore()
    }

    companion object {
        const val BACK = 0
        const val HOME = 1
        const val STAR = 2
        const val DOTS = 3
        const val PLUS = 4
        const val CLOSE = 5
        const val REFRESH = 6
    }
}

/** Обновление страницы жестом «потянуть вниз» (без внешних библиотек). */
private class PullLayout(ctx: Context) : FrameLayout(ctx) {
    var canPull: () -> Boolean = { false }
    var onRefresh: () -> Unit = {}
    var refreshing = false
        private set
    private var box: View? = null
    private var icon: View? = null
    private val d = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val threshold = 72 * d
    private val size = 44 * d
    private var startY = 0f
    private var startX = 0f
    private var pulling = false
    private var dist = 0f

    fun attach(b: View, i: View) {
        box = b
        icon = i
        b.visibility = View.GONE
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (refreshing) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startY = e.y
                startX = e.x
                pulling = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!canPull()) {
                    startY = e.y
                    startX = e.x
                } else {
                    val dy = e.y - startY
                    if (dy > slop && dy > Math.abs(e.x - startX) * 1.5f) {
                        pulling = true
                        return true
                    }
                }
            }
        }
        return false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!pulling) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                dist = ((e.y - startY) * 0.5f).coerceIn(0f, threshold * 1.5f)
                box?.apply {
                    animate().cancel()
                    visibility = View.VISIBLE
                    alpha = 1f
                    translationY = dist - size
                }
                icon?.rotation = dist * 3f
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pulling = false
                if (e.actionMasked == MotionEvent.ACTION_UP && dist >= threshold) {
                    startSpin()
                    onRefresh()
                } else hide()
                dist = 0f
            }
        }
        return true
    }

    private fun startSpin() {
        refreshing = true
        box?.animate()?.translationY(threshold - size)?.setDuration(120)?.start()
        spinStep()
    }

    private fun spinStep() {
        if (!refreshing) return
        icon?.animate()?.rotationBy(360f)?.setDuration(700)?.setInterpolator(LinearInterpolator())
            ?.withEndAction { spinStep() }?.start()
    }

    fun stopSpin() {
        if (!refreshing) return
        refreshing = false
        icon?.animate()?.cancel()
        hide()
    }

    private fun hide() {
        box?.animate()?.translationY(-size)?.alpha(0f)?.setDuration(160)?.withEndAction {
            box?.visibility = View.GONE
            box?.alpha = 1f
        }?.start()
    }
}

class MainActivity : AppCompatActivity() {

    private class Tab(val web: WebView, var title: String = "Новая вкладка")

    // Соцсети, отвлекающие сайты и рекламные трекеры (ускоряют загрузку страниц)
    private val blockedDomains = listOf(
        "facebook.com", "facebook.net", "fb.com", "fbcdn.net", "instagram.com", "cdninstagram.com",
        "threads.net", "tiktok.com", "twitter.com", "x.com", "vk.com", "vk.ru", "ok.ru",
        "snapchat.com", "reddit.com", "pinterest.com", "linkedin.com", "discord.com", "twitch.tv",
        "youtube.com", "youtu.be", "t.me", "telegram.org",
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adnxs.com",
        "taboola.com", "outbrain.com", "criteo.com", "scorecardresearch.com", "google-analytics.com",
        "googletagmanager.com", "googletagservices.com", "adservice.google.com", "hotjar.com", "mc.yandex.ru",
        "an.yandex.ru", "amplitude.com", "mixpanel.com", "adsrvr.org", "quantserve.com", "moatads.com"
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
    private val cAccentSoft = 0x1F1F9D6B

    private val prefs by lazy { getSharedPreferences("detox", MODE_PRIVATE) }
    private val ui = Handler(Looper.getMainLooper())
    private val stats = HashMap<String, Int>()
    private val tabs = ArrayList<Tab>()
    private var cur = 0
    private var tickCount = 0
    private var used = 0
    private var locked = false
    private var fullUrl = ""
    private var bm: List<Pair<String, String>> = emptyList()

    @Volatile private var blockSet: Set<String> = emptySet()
    @Volatile private var focusHosts: Set<String> = emptySet()
    @Volatile private var focusEnd = 0L
    @Volatile private var blockedCount = 0

    private lateinit var rootView: LinearLayout
    private lateinit var urlBar: EditText
    private lateinit var chip: TextView
    private lateinit var backIco: Ico
    private lateinit var starIco: Ico
    private lateinit var tabBtn: TextView
    private lateinit var loadBar: ProgressBar
    private lateinit var frame: PullLayout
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
        return if (ai || useGoogle) "https://www.google.com/search?safe=active&pws=0&q=$e" + (if (ai) "&udm=50" else "")
        else "https://duckduckgo.com/?kp=1&q=$e"
    }

    private fun isGoogleSearch(u: Uri): Boolean {
        val h = (u.host ?: "").lowercase()
        return (h == "google.com" || h.endsWith(".google.com")) && (u.path ?: "").startsWith("/search")
    }

    // Приватный поиск: перед поиском убираем cookie входа в аккаунт Google,
    // чтобы Google не записывал запрос в историю аккаунта. Согласие на cookie сохраняем.
    private fun scrubGoogle() {
        if (!prefs.getBoolean("gpriv", true)) return
        val cm = CookieManager.getInstance()
        val keep = setOf("SOCS", "CONSENT")
        for (u in listOf("https://www.google.com", "https://google.com", "https://accounts.google.com")) {
            val all = cm.getCookie(u) ?: continue
            all.split(";").forEach { kv ->
                val n = kv.substringBefore("=").trim()
                if (n.isNotEmpty() && n !in keep) {
                    cm.setCookie(u, "$n=; Max-Age=0; Path=/; Secure")
                    cm.setCookie(u, "$n=; Max-Age=0; Path=/; Domain=.google.com; Secure")
                }
            }
        }
        cm.flush()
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
        val total = maxOf(1, limitMin * 60)
        val left = maxOf(0, total - used) / 60
        val pct = minOf(100, used * 100 / total)
        val tiles = bm.joinToString("") {
            "<a class=t href='${esc(it.second)}'><b>${esc(it.first.take(1).uppercase())}</b>" +
                "<span>${esc(it.first.take(12))}</span></a>"
        }
        val footer = if (tiles.isEmpty()) "Удерживай ★ внизу на сайте, чтобы добавить его сюда"
        else "Удерживай плитку, чтобы убрать её"
        val form = if (useGoogle)
            "<form action='https://www.google.com/search' method='get'><input type=hidden name=safe value=active>" +
                "<input name=q placeholder='Поиск в Google' autocomplete=off>" +
                "<div class=bt><button type=submit>Найти</button>" +
                "<button type=submit name=udm value=50>✨ Спросить ИИ</button></div></form>"
        else
            "<form action='https://duckduckgo.com/' method='get'><input type=hidden name=kp value=1>" +
                "<input name=q placeholder='Поиск в DuckDuckGo' autocomplete=off></form>"
        return """<html><head><meta name='viewport' content='width=device-width,initial-scale=1'><style>
*{-webkit-tap-highlight-color:transparent}
body{margin:0;padding:22px 18px 28px;font-family:sans-serif;background:#F3F6F4;color:#1B2420}
h1{font-size:24px;margin:8px 0 16px;text-align:center}
.card{background:#fff;border-radius:24px;padding:18px 20px;box-shadow:0 2px 12px rgba(0,0,0,.06);text-align:center}
.lbl{color:#6B7A72;font-size:13px}
.big{font-size:40px;font-weight:700;color:#1F9D6B;line-height:1.15;margin-top:2px}
.pb{height:8px;border-radius:4px;background:#E9EFEB;overflow:hidden;margin-top:12px}
.pb i{display:block;height:100%;background:#1F9D6B;border-radius:4px;width:$pct%}
input{width:100%;box-sizing:border-box;padding:15px 20px;border-radius:28px;border:0;background:#fff;font-size:16px;box-shadow:0 2px 10px rgba(0,0,0,.07);outline:none;margin:18px 0 12px}
.bt{display:flex;gap:10px}
button{flex:1;border:0;border-radius:22px;padding:13px 10px;font-size:15px;background:#fff;color:#1B2420;box-shadow:0 2px 8px rgba(0,0,0,.07)}
button+button{background:#1F9D6B;color:#fff}
.g{display:grid;grid-template-columns:repeat(4,1fr);gap:16px 6px;margin-top:22px}
.t{text-decoration:none;color:#1B2420;font-size:12px;text-align:center;min-width:0}
.t b{display:flex;align-items:center;justify-content:center;width:56px;height:56px;margin:0 auto 6px;border-radius:19px;background:#fff;color:#1F9D6B;font-size:22px;box-shadow:0 2px 8px rgba(0,0,0,.07)}
.t span{display:block;overflow:hidden;white-space:nowrap;text-overflow:ellipsis}
.f{color:#6B7A72;font-size:12px;text-align:center;margin-top:26px;line-height:1.5}
</style></head><body>
<h1>$hello 👋</h1>
<div class=card><div class=lbl>Осталось сегодня</div><div class=big>$left мин</div><div class=pb><i></i></div></div>
$form
<div class=g>$tiles</div>
<p class=f>$footer</p>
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
        if (isGoogleSearch(Uri.parse(url))) scrubGoogle()
        web.loadUrl(url)
        urlBar.clearFocus()
        rootView.requestFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(urlBar.windowToken, 0)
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

    private fun ripple(r: Int) =
        RippleDrawable(ColorStateList.valueOf(0x331F9D6B), null, pill(Color.WHITE, r))

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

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
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        background = pill(cAccent, 20)
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(9), dp(16), dp(9))
        setOnClickListener { onClick() }
    }

    /** Область нажатия 48dp с иконкой внутри. */
    private fun iconBtn(kind: Int, color: Int, size: Int, onClick: () -> Unit) = FrameLayout(this).apply {
        background = ripple(24)
        isClickable = true
        addView(Ico(context, kind, color), FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER))
        setOnClickListener { onClick() }
        minimumWidth = dp(44)
        minimumHeight = dp(44)
    }

    /** Ячейка нижней панели: ровно 1/5 ширины, высота 56dp. */
    private fun navCell(content: View, w: Int, h: Int, onClick: () -> Unit, onLong: (() -> Unit)? = null) =
        FrameLayout(this).apply {
            background = ripple(28)
            isClickable = true
            addView(content, FrameLayout.LayoutParams(dp(w), dp(h), Gravity.CENTER))
            setOnClickListener { onClick() }
            if (onLong != null) setOnLongClickListener { onLong(); true }
        }

    private fun bar(f: Float, color: Int) = LinearLayout(this).apply {
        background = pill(cField, 4)
        weightSum = 1f
        addView(View(context).apply { background = pill(color, 4) },
            LinearLayout.LayoutParams(0, MATCH_PARENT, f.coerceIn(0.02f, 1f)))
    }

    // ----- нижние шторки -----

    private fun sheet(title: String, build: (LinearLayout, Dialog) -> Unit): Dialog {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val r = dp(26).toFloat()
            background = GradientDrawable().apply {
                setColor(cSurface)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(dp(8), 0, dp(8), dp(16))
        }
        root.addView(View(this).apply { background = pill(cField, 3) },
            LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(10)
                bottomMargin = dp(4)
            })
        root.addView(tv(title, 18f, cText, true).apply { setPadding(dp(16), dp(10), dp(16), dp(8)) })
        val sc = ScrollView(this)
        sc.addView(content)
        root.addView(sc, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        build(content, d)
        d.setContentView(root)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(MATCH_PARENT, WRAP_CONTENT)
            setDimAmount(0.4f)
        }
        d.show()
        return d
    }

    private fun section(label: String) =
        tv(label.uppercase(), 11f, cSub, true).apply { setPadding(dp(16), dp(14), dp(16), dp(2)) }

    private fun row(
        label: String, sub: String? = null, value: String? = null, lead: String? = null,
        color: Int = cText, onClick: () -> Unit
    ): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(label, 16f, color))
            if (sub != null) addView(tv(sub, 12f, cSub))
        }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = ripple(16)
            if (lead != null) addView(tv(lead, 20f, cText).apply {
                gravity = Gravity.CENTER
                setPadding(0, 0, dp(14), 0)
            })
            addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (value != null) addView(tv(value, 14f, cAccent, true).apply { setPadding(dp(12), 0, 0, 0) })
            setOnClickListener { onClick() }
        }
    }

    private fun toggleRow(label: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val sw = SwitchCompat(this).apply {
            isChecked = checked
            isClickable = false
            val st = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(st, intArrayOf(cAccent, 0xFFB8C4BD.toInt()))
            trackTintList = ColorStateList(st, intArrayOf(0x661F9D6B, 0xFFE3E9E5.toInt()))
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tv(label, 16f, cText))
            if (sub != null) addView(tv(sub, 12f, cSub))
        }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = ripple(16)
            addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(sw)
            setOnClickListener { sw.toggle() }
        }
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
        s.saveFormData = false
        s.setGeolocationEnabled(false)
        s.setNeedInitialFocus(false)
        s.loadsImagesAutomatically = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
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
                if (sc != "http" && sc != "https") return true
                if (isGoogleSearch(r.url)) scrubGoogle()
                return false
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

            override fun onPageFinished(v: WebView, url: String?) {
                if (v === web) {
                    refreshBar()
                    frame.stopSpin()
                }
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

    private fun shortUrl(u: String) =
        if (u.isEmpty()) "" else (Uri.parse(u).host?.removePrefix("www.") ?: u)

    private fun refreshBar() {
        val u = web.url ?: ""
        fullUrl = if (isHome(u)) "" else u
        if (!urlBar.hasFocus()) urlBar.setText(shortUrl(fullUrl))
        tabBtn.text = tabs.size.toString()
        updateStar()
        backIco.alpha = if (web.canGoBack()) 1f else 0.3f
    }

    private fun updateStar() {
        val u = web.url ?: ""
        val on = bm.any { it.second == u }
        starIco.update(if (on) cAccent else cText, on)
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
        tabsTitle.text = "Вкладки · ${tabs.size}"
        tabsList.removeAllViews()
        tabs.forEachIndexed { i, t ->
            val title = t.title.ifBlank { "Новая вкладка" }
            val letter = TextView(this).apply {
                text = if (isHome(t.web.url ?: "")) "⌂" else title.take(1).uppercase()
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cAccent)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (i == cur) cSurface else cField)
                }
            }
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.addView(tv(title, 15f, cText, true))
            col.addView(tv(Uri.parse(t.web.url ?: "").host ?: "Домашняя страница", 12f, cSub))
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(if (i == cur) 0x261F9D6B else cSurface)
                if (i == cur) setStroke(dp(2), cAccent)
            }
            row.setPadding(dp(12), dp(10), dp(4), dp(10))
            row.addView(letter, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) })
            row.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(iconBtn(Ico.CLOSE, cSub, 18) {
                closeTab(i)
                if (tabsView.visibility == View.VISIBLE) showTabs()
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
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
        window.navigationBarColor = cSurface
        val wic = WindowCompat.getInsetsController(window, window.decorView)
        wic.isAppearanceLightStatusBars = true
        wic.isAppearanceLightNavigationBars = true

        // --- верхняя панель: адрес + таймер ---
        urlBar = EditText(this).apply {
            hint = "Поиск или адрес"
            isSingleLine = true
            textSize = 15f
            setTextColor(cText)
            setHintTextColor(cSub)
            background = pill(cField, 22)
            setPadding(dp(18), 0, dp(18), 0)
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelectAllOnFocus(true)
            setOnEditorActionListener { v, _, _ -> go(v.text.toString()); true }
            setOnFocusChangeListener { _, has ->
                if (has) {
                    setText(fullUrl)
                    post { selectAll() }
                } else setText(shortUrl(fullUrl))
            }
        }
        chip = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(cAccent)
            background = pill(0x261F9D6B, 17)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { showStats() }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cSurface)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addView(urlBar, LinearLayout.LayoutParams(0, dp(44), 1f))
            addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, dp(34)).apply { marginStart = dp(8) })
        }
        loadBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(cAccent)
            visibility = View.INVISIBLE
        }

        // --- экран блокировки ---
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

        // --- экран вкладок ---
        tabsTitle = tv("", 20f, cText, true)
        tabsList = LinearLayout(this)
        tabsList.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(this)
        scroll.addView(tabsList)
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(16), dp(8), dp(8), dp(8))
        header.addView(tabsTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(btn("＋ Новая") { newTab() })
        header.addView(iconBtn(Ico.CLOSE, cText, 20) { tabsView.visibility = View.GONE },
            LinearLayout.LayoutParams(dp(48), dp(48)))
        tabsView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
            visibility = View.GONE
            isClickable = true
            addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }

        frame = PullLayout(this)
        frame.addView(lockView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        frame.addView(tabsView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val pullIcon = Ico(this, Ico.REFRESH, cAccent)
        val pullBox = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(cSurface)
            }
            elevation = dp(6).toFloat()
            addView(pullIcon, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        }
        frame.addView(pullBox, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        frame.attach(pullBox, pullIcon)
        frame.canPull = { tabsView.visibility != View.VISIBLE && !locked && !web.canScrollVertically(-1) }
        frame.onRefresh = {
            if (isHome(web.url ?: "")) loadHome() else web.reload()
            ui.postDelayed({ frame.stopSpin() }, 8000)
        }

        // --- нижняя панель: назад · домой · закладки · вкладки · меню ---
        backIco = Ico(this, Ico.BACK, cText)
        starIco = Ico(this, Ico.STAR, cText)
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
        }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cSurface)
            val lp = { LinearLayout.LayoutParams(0, dp(56), 1f) }
            addView(navCell(backIco, 24, 24, { if (web.canGoBack()) web.goBack() }), lp())
            addView(navCell(Ico(context, Ico.HOME, cText), 24, 24, { loadHome() }), lp())
            addView(navCell(starIco, 24, 24, { showBookmarks() }, { toggleBookmark() }), lp())
            addView(navCell(tabBtn, 24, 24, { showTabs() }), lp())
            addView(navCell(Ico(context, Ico.DOTS, cText), 24, 24, { showMenu() }), lp())
        }
        val divider = View(this).apply { setBackgroundColor(cField) }

        rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            isFocusableInTouchMode = true
            setBackgroundColor(cSurface)
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(loadBar, LinearLayout.LayoutParams(MATCH_PARENT, dp(3)))
            addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(divider, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)))
            addView(nav, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        setContentView(rootView)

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
        rootView.requestFocus()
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

    // ---------- Диалоги и шторки ----------

    private fun ask(title: String, hint: String, mode: Int, onOk: (String) -> Unit) {
        val et = EditText(this)
        et.hint = hint
        et.inputType = mode
        AlertDialog.Builder(this).setTitle(title).setView(et)
            .setPositiveButton("OK") { _, _ -> onOk(et.text.toString().trim()) }
            .setNegativeButton("Отмена", null).show()
    }

    // Меню ⋮: только то, чего нет на нижней панели
    private fun showMenu() {
        sheet("Меню") { c, d ->
            val f = focusLeftSec()
            c.addView(row(
                if (f > 0) "Выключить фокус" else "Режим фокуса",
                if (f > 0) "Осталось %d:%02d".format(f / 60, f % 60) else "Открываются только закладки",
                lead = "🎯"
            ) { d.dismiss(); showFocus() })
            c.addView(row("Статистика", "Сегодня: ${used / 60} из $limitMin мин", lead = "📊") {
                d.dismiss(); showStats()
            })
            c.addView(row("Настройки", lead = "⚙️") { d.dismiss(); showSettings() })
        }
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
        sheet("Закладки") { c, d ->
            val url = web.url ?: ""
            if (url.startsWith("http") && !isHome(url)) {
                val on = bm.any { it.second == url }
                c.addView(row(
                    if (on) "Убрать эту страницу" else "Добавить эту страницу",
                    shortUrl(url), lead = if (on) "★" else "☆", color = cAccent
                ) { d.dismiss(); toggleBookmark() })
            }
            if (bm.isEmpty()) {
                c.addView(tv("Закладок пока нет", 14f, cSub).apply { setPadding(dp(16), dp(12), dp(16), dp(12)) })
            } else {
                c.addView(section("Мои сайты"))
                bm.forEach { b ->
                    val col = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(tv(b.first, 16f, cText))
                        addView(tv(shortUrl(b.second), 12f, cSub))
                    }
                    val r = LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(56)
                        setPadding(dp(16), dp(4), dp(4), dp(4))
                        background = ripple(16)
                        addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                        addView(iconBtn(Ico.CLOSE, cSub, 18) {
                            saveBookmarks(bm.filter { it.second != b.second })
                            updateStar()
                            d.dismiss()
                            showBookmarks()
                        }, LinearLayout.LayoutParams(dp(48), dp(48)))
                        setOnClickListener { d.dismiss(); web.loadUrl(b.second) }
                    }
                    c.addView(r)
                }
            }
        }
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
            sheet("Режим фокуса") { c, d ->
                c.addView(row("Выключить фокус", "Снова открыть все сайты", lead = "⏹") {
                    d.dismiss()
                    focusEnd = 0L
                    prefs.edit().putLong("focus", 0L).apply()
                    updateChip()
                    toast("Фокус выключен")
                })
                c.addView(row("Продолжить фокус", lead = "▶") { d.dismiss() })
            }
            return
        }
        if (bm.isEmpty()) {
            toast("Сначала добавь сайты в закладки: в фокусе открываются только они")
            return
        }
        val mins = intArrayOf(25, 45, 60)
        sheet("Фокус: только закладки") { c, d ->
            mins.forEach { m ->
                c.addView(row("$m минут", lead = "🎯") {
                    d.dismiss()
                    focusEnd = System.currentTimeMillis() + m * 60_000L
                    prefs.edit().putLong("focus", focusEnd).apply()
                    loadHome()
                    updateChip()
                    toast("Фокус начался")
                })
            }
        }
    }

    private fun fmtMin(sec: Int) = if (sec < 60) "<1 мин" else "${sec / 60} мин"

    private fun showStats() {
        sheet("Статистика") { c, _ ->
            val total = maxOf(1, limitMin * 60)
            c.addView(tv("${used / 60} из $limitMin мин", 28f, cAccent, true)
                .apply { setPadding(dp(16), dp(4), dp(16), dp(8)) })
            c.addView(bar(used.toFloat() / total, cAccent),
                LinearLayout.LayoutParams(MATCH_PARENT, dp(8)).apply { setMargins(dp(16), 0, dp(16), dp(8)) })
            c.addView(tv("Заблокировано попыток: $blockedCount", 13f, cSub)
                .apply { setPadding(dp(16), dp(4), dp(16), dp(4)) })
            val top = stats.entries.sortedByDescending { it.value }.take(6)
            c.addView(section("Сайты сегодня"))
            if (top.isEmpty()) {
                c.addView(tv("Пока нет данных", 14f, cSub).apply { setPadding(dp(16), dp(8), dp(16), dp(8)) })
            } else {
                val mx = top.first().value.toFloat()
                top.forEach { e ->
                    val line = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        addView(tv(e.key, 15f, cText), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                        addView(tv(fmtMin(e.value), 14f, cSub))
                    }
                    val item = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(16), dp(8), dp(16), dp(8))
                        addView(line)
                        addView(bar(e.value / mx, cAccent),
                            LinearLayout.LayoutParams(MATCH_PARENT, dp(6)).apply { topMargin = dp(6) })
                    }
                    c.addView(item)
                }
            }
        }
    }

    private fun showSettings() {
        val onOff = { b: Boolean -> if (b) "вкл" else "выкл" }
        sheet("Настройки") { c, d ->
            c.addView(section("Время"))
            c.addView(row("Дневной лимит", value = "$limitMin мин", lead = "⏱") {
                d.dismiss()
                ask("Лимит в минутах", "например 60", InputType.TYPE_CLASS_NUMBER) {
                    val m = it.toIntOrNull()
                    if (m != null && m > 0) limitMin = m
                    updateChip()
                    showSettings()
                }
            })
            c.addView(row("+15 минут на сегодня", lead = "➕") {
                used = maxOf(0, used - 900)
                persist()
                updateChip()
                toast("Добавлено 15 минут")
                d.dismiss()
            })

            c.addView(section("Ночной режим"))
            c.addView(toggleRow("Ночной режим", "Браузер закрыт ночью", nightOn) { nightOn = it })
            c.addView(row("Часы", value = "${prefs.getInt("ns", 23)}–${prefs.getInt("ne", 6)}", lead = "🕙") {
                d.dismiss()
                ask("С какого часа до какого", "например 23-6", InputType.TYPE_CLASS_TEXT) {
                    val p = it.split("-")
                    val a = p.getOrNull(0)?.trim()?.toIntOrNull()
                    val b = p.getOrNull(1)?.trim()?.toIntOrNull()
                    if (a != null && b != null && a in 0..23 && b in 0..23)
                        prefs.edit().putInt("ns", a).putInt("ne", b).apply()
                    showSettings()
                }
            })

            c.addView(section("Вид и поиск"))
            c.addView(toggleRow("Чёрно-белый режим", "Меньше соблазнов", prefs.getBoolean("gray", false)) {
                prefs.edit().putBoolean("gray", it).apply()
                tabs.forEach { t -> applyGray(t.web) }
            })
            c.addView(toggleRow("Поиск Google с ИИ", "Выкл — DuckDuckGo", useGoogle) {
                useGoogle = it
                toast(if (it) "Поиск: Google" else "Поиск: DuckDuckGo")
            })
            c.addView(toggleRow("Приватный поиск Google", "История поиска в аккаунте не пишется",
                prefs.getBoolean("gpriv", true)) {
                prefs.edit().putBoolean("gpriv", it).apply()
            })

            c.addView(section("Блокировки"))
            c.addView(row("Заблокировать сайт", lead = "🚫") {
                d.dismiss()
                ask("Домен", "example.com", InputType.TYPE_CLASS_TEXT) {
                    val dom = it.lowercase().removePrefix("https://").removePrefix("http://")
                        .removePrefix("www.").substringBefore("/")
                    if (dom.isNotEmpty()) {
                        prefs.edit().putStringSet("custom", customDomains() + dom).apply()
                        rebuildBlock()
                    }
                    showSettings()
                }
            })
            c.addView(row("Мои блокировки", value = customDomains().size.toString(), lead = "📋") {
                d.dismiss()
                showCustom()
            })
        }
    }

    private fun showCustom() {
        val l = customDomains().sorted()
        if (l.isEmpty()) {
            toast("Своих блокировок нет")
            return
        }
        sheet("Мои блокировки") { c, d ->
            c.addView(tv("Нажми на сайт, чтобы разблокировать", 12f, cSub)
                .apply { setPadding(dp(16), 0, dp(16), dp(6)) })
            l.forEach { dom ->
                c.addView(row(dom, lead = "🚫") {
                    prefs.edit().putStringSet("custom", (l - dom).toSet()).apply()
                    rebuildBlock()
                    d.dismiss()
                    if (l.size > 1) showCustom()
                })
            }
        }
    }
}
