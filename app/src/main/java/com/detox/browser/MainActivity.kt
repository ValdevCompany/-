package com.detox.browser

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : AppCompatActivity() {

    // Соцсети и отвлекающие сайты (суффикс домена). Лишнее можно удалить, например youtube.com
    private val blockedDomains = listOf(
        "facebook.com", "fb.com", "fbcdn.net", "instagram.com", "cdninstagram.com", "threads.net",
        "tiktok.com", "twitter.com", "x.com", "vk.com", "vk.ru", "ok.ru", "snapchat.com",
        "reddit.com", "pinterest.com", "linkedin.com", "discord.com", "twitch.tv",
        "youtube.com", "youtu.be", "t.me", "telegram.org"
    )

    // Взрослый контент: если ключевое слово есть в адресе хоста, он блокируется
    private val adultWords = listOf(
        "porn", "xxx", "xvideos", "xnxx", "xhamster", "redtube", "youporn", "spankbang",
        "onlyfans", "chaturbate", "brazzers", "hentai", "erome", "rule34"
    )

    private val prefs by lazy { getSharedPreferences("detox", MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var web: WebView
    private lateinit var urlBar: EditText
    private lateinit var timeLabel: TextView
    private lateinit var overlay: TextView

    private var limitMin: Int
        get() = prefs.getInt("limit", 60)
        set(v) = prefs.edit().putInt("limit", v).apply()
    private var pin: String
        get() = prefs.getString("pin", "1234")!!
        set(v) = prefs.edit().putString("pin", v).apply()

    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    private fun usedSec() = if (prefs.getString("day", "") == today()) prefs.getInt("used", 0) else 0
    private fun customDomains(): Set<String> = prefs.getStringSet("custom", emptySet())!!.toSet()

    private fun isBlocked(host: String): Boolean {
        val h = host.lowercase().removePrefix("www.")
        if ((blockedDomains + customDomains()).any { h == it || h.endsWith(".$it") }) return true
        return adultWords.any { h.contains(it) }
    }

    private fun lockReason(): String? {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour >= 23 || hour < 6) return "Ночь (23:00–06:00).\nПора спать."
        if (usedSec() >= limitMin * 60) return "Дневной лимит ($limitMin мин) исчерпан.\nДо завтра."
        return null
    }

    private fun blockPage(host: String) =
        "<html><meta name='viewport' content='width=device-width'><body style='font-family:sans-serif;" +
        "text-align:center;margin-top:30vh;color:#444'><h2>Сайт заблокирован</h2><p>$host</p></body></html>"

    private val tick = object : Runnable {
        override fun run() {
            val reason = lockReason()
            if (reason == null) {
                prefs.edit().putString("day", today()).putInt("used", usedSec() + 1).apply()
                overlay.visibility = View.GONE
                web.onResume()
            } else {
                overlay.text = reason
                overlay.visibility = View.VISIBLE
                web.onPause()
            }
            val left = maxOf(0, limitMin * 60 - usedSec())
            timeLabel.text = "Осталось сегодня: ${left / 60} мин ${left % 60} с"
            handler.postDelayed(this, 1000)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val back = Button(this).apply { text = "←"; setOnClickListener { if (web.canGoBack()) web.goBack() } }
        val gear = Button(this).apply { text = "⚙"; setOnClickListener { askPin { showSettings() } } }
        urlBar = EditText(this).apply {
            hint = "Поиск или адрес"
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { v, _, _ -> go(v.text.toString()); true }
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(back, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            addView(urlBar, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(gear, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        timeLabel = TextView(this).apply { gravity = Gravity.CENTER; textSize = 12f }

        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                    val s = r.url.scheme
                    return s != "http" && s != "https" // не даём открывать другие приложения
                }
                override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                    val host = r.url.host ?: return null
                    if (!isBlocked(host)) return null
                    return if (r.isForMainFrame)
                        WebResourceResponse("text/html", "utf-8", blockPage(host).byteInputStream())
                    else WebResourceResponse("text/plain", "utf-8", "".byteInputStream())
                }
                override fun onPageStarted(v: WebView, url: String, f: android.graphics.Bitmap?) {
                    urlBar.setText(url)
                }
            }
        }
        overlay = TextView(this).apply {
            gravity = Gravity.CENTER; textSize = 22f
            setBackgroundColor(0xFFFFFFFF.toInt()); setTextColor(0xFF222222.toInt())
            visibility = View.GONE
        }
        val frame = FrameLayout(this).apply {
            addView(web, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(this@MainActivity.overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(timeLabel, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (web.canGoBack()) web.goBack() else finish() }
        })

        go("https://duckduckgo.com/?kp=1")
    }

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(tick) }

    private fun go(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.contains(".") && !t.contains(" ") -> "https://$t"
            // kp=1 включает строгий безопасный поиск DuckDuckGo
            else -> "https://duckduckgo.com/?kp=1&q=" + URLEncoder.encode(t, "UTF-8")
        }
        web.loadUrl(url)
    }

    private fun ask(title: String, hint: String, mode: Int, onOk: (String) -> Unit) {
        val et = EditText(this).apply { this.hint = hint; inputType = mode }
        AlertDialog.Builder(this).setTitle(title).setView(et)
            .setPositiveButton("OK") { _, _ -> onOk(et.text.toString().trim()) }
            .setNegativeButton("Отмена", null).show()
    }

    private fun askPin(onOk: () -> Unit) {
        ask("PIN-код", "PIN", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD) {
            if (it == pin) onOk() else Toast.makeText(this, "Неверный PIN", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showSettings() {
        val items = arrayOf("Дневной лимит (мин)", "Заблокировать сайт", "Сбросить свои блокировки", "Сменить PIN")
        AlertDialog.Builder(this).setTitle("Настройки").setItems(items) { _, i ->
            when (i) {
                0 -> ask("Лимит в минутах", "например 60", InputType.TYPE_CLASS_NUMBER) {
                    it.toIntOrNull()?.let { m -> limitMin = m }
                }
                1 -> ask("Домен", "example.com", InputType.TYPE_CLASS_TEXT) {
                    val d = it.lowercase().removePrefix("https://").removePrefix("http://")
                        .removePrefix("www.").substringBefore("/")
                    if (d.isNotEmpty())
                        prefs.edit().putStringSet("custom", customDomains() + d).apply()
                }
                2 -> prefs.edit().remove("custom").apply()
                3 -> ask("Новый PIN", "4 цифры", InputType.TYPE_CLASS_NUMBER) {
                    if (it.length >= 4) pin = it
                }
            }
        }.show()
    }
}
