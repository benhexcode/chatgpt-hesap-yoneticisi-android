// Hexcode 1982
package com.hesap.yonetici

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.window.OnBackInvokedDispatcher
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * Tek ekran: panel (assets/index.html) ve hesap başına ayrı oturumlu claude.ai WebView'ları.
 * Her hesap ayrı bir WebView "profili" kullanır (WebView 110+ gerekir).
 */
class MainActivity : Activity() {
    private val bg = 0xFF0F1620.toInt()
    private val barBg = 0xFF18212E.toInt()
    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    private val reqFile = 71

    private lateinit var ui: WebView
    private lateinit var accLayer: LinearLayout
    private lateinit var holder: FrameLayout
    private lateinit var title: TextView
    private val views = HashMap<String, WebView>()
    private var cur: String? = null
    private var curName = ""
    private var chooser: ValueCallback<Array<Uri>>? = null
    private var mpOk = false
    private val handler = Handler(Looper.getMainLooper())
    private val grabJs = """(function(){try{return document.body.innerText.split('\n').map(function(s){return s.trim()}).filter(function(s){return s&&s.length<220}).slice(-40)}catch(e){return[]}})()"""
    private val clkJs = """(function(){try{var ok=['devam et','devam','continue','resume'];var bs=document.querySelectorAll('button');for(var i=0;i<bs.length;i++){var b=bs[i];var t=(b.innerText||'').trim().toLocaleLowerCase('tr');if(ok.indexOf(t)<0||b.disabled||b.getAttribute('aria-disabled')=='true')continue;var p=b,hit=false;for(var k=0;k<4&&p&&!hit;k++){p=p.parentElement;hit=!!p&&!!p.innerText&&p.innerText.length<400&&/duraklat|paused|yeniden açıl|reopen/i.test(p.innerText)}if(hit){b.click();return 1}}}catch(e){}return 0})()"""
    private val scanner = object : Runnable {
        override fun run() {
            for ((id, w) in views) {
                w.evaluateJavascript(grabJs) { r ->
                    if (r != null && r != "null") ui.evaluateJavascript("window.onScan && onScan('$id', $r)", null)
                }
            }
            handler.postDelayed(this, 8000)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun js(code: String) = ui.evaluateJavascript(code, null)
    private fun curWeb(): WebView? = cur?.let { views[it] }

    private fun btn(t: String, f: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        textSize = 12f
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        setPadding(dp(8), 0, dp(8), 0)
        layoutParams = LinearLayout.LayoutParams(wrap, dp(40))
        setOnClickListener { f() }
    }

    inner class Bridge {
        @JavascriptInterface fun open(id: String, name: String, url: String) { runOnUiThread { openAcc(id, name, url) } }
        @JavascriptInterface fun ext(url: String) {
            runOnUiThread {
                if (url.startsWith("https://gemini.google.com/")) try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { }
            }
        }
        @JavascriptInterface fun clear(id: String) { runOnUiThread { dropAcc(id) } }
        @JavascriptInterface fun profiles(): Boolean = mpOk
        @JavascriptInterface fun preload(id: String, url: String) { runOnUiThread { val i = id.filter { it.isLetterOrDigit() }; if (i.isNotEmpty()) ensureWeb(i, url) } }
        @JavascriptInterface fun reload(id: String) { runOnUiThread { if (!(cur == id && accLayer.visibility == View.VISIBLE)) views[id]?.reload() } }
        @JavascriptInterface fun resume(id: String) {
            runOnUiThread {
                views[id]?.evaluateJavascript(clkJs) { r -> if (r == "1") ui.evaluateJavascript("window.onClicked && onClicked('$id')", null) }
            }
        }
        @JavascriptInterface fun alarm(id: String, name: String, ts: String) { runOnUiThread { setAlarm(id, name, ts.toLongOrNull() ?: 0L) } }
        @JavascriptInterface fun cancel(id: String) { runOnUiThread { setAlarm(id, "", 0L) } }
        @JavascriptInterface fun toast(t: String) { runOnUiThread { this@MainActivity.toast(t) } }
        @JavascriptInterface fun saveState(s: String) { getSharedPreferences("hesap", Context.MODE_PRIVATE).edit().putString("state", s).apply() }
        @JavascriptInterface fun loadState(): String = getSharedPreferences("hesap", Context.MODE_PRIVATE).getString("state", "") ?: ""
        @JavascriptInterface fun close(id: String) {
            runOnUiThread {
                if (cur == id && accLayer.visibility == View.VISIBLE) return@runOnUiThread
                views.remove(id)?.let { holder.removeView(it); it.destroy() }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mpOk = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

        ui = WebView(this).apply {
            setBackgroundColor(bg)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            webViewClient = WebViewClient()
            addJavascriptInterface(Bridge(), "Android")
            loadUrl("file:///android_asset/index.html")
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(barBg)
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        title = TextView(this).apply {
            setTextColor(0xFFE6ECF4.toInt())
            textSize = 15f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(6), 0, dp(6), 0)
        }
        bar.addView(btn("←") { showPanel() })
        bar.addView(title, LinearLayout.LayoutParams(0, wrap, 1f))
        bar.addView(btn("Limit") { limitDialog() })
        bar.addView(btn("Link") { pasteLink() })
        bar.addView(btn("⟳") { curWeb()?.reload() })
        bar.addView(btn("Çıkış") { signOut() })

        holder = FrameLayout(this)
        accLayer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(bg)
        }
        accLayer.addView(bar, LinearLayout.LayoutParams(match, wrap))
        accLayer.addView(holder, LinearLayout.LayoutParams(match, 0, 1f))

        val root = FrameLayout(this)
        root.setBackgroundColor(bg)
        root.addView(ui, FrameLayout.LayoutParams(match, match))
        root.addView(accLayer, FrameLayout.LayoutParams(match, match))
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        handler.postDelayed(scanner, 8000)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                if (!handleBack()) finish()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun makeWeb(id: String): WebView {
        val w = WebView(this)
        // Profil, WebView'a başka hiçbir şey yapılmadan önce atanmalı.
        if (mpOk) {
            val name = "acc_$id"
            ProfileStore.getInstance().getOrCreateProfile(name)
            WebViewCompat.setProfile(w, name)
        }
        w.setBackgroundColor(bg)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView?, r: WebResourceRequest?): Boolean {
                val u = r?.url ?: return false
                val s = u.scheme
                if (s == "https" || s == "http" || s == "about" || s == "blob" || s == "data") return false
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { }
                return true
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                chooser?.onReceiveValue(null)
                chooser = filePathCallback
                return try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(fileChooserParams?.createIntent(), reqFile)
                    true
                } catch (e: Exception) {
                    chooser = null
                    false
                }
            }
        }
        return w
    }

    private val startUrls = HashMap<String, String>()
    private fun safeUrl(u: String) =
        if (u.startsWith("https://chatgpt.com/")) u else "https://chatgpt.com/"

    private fun ensureWeb(id: String, url: String): WebView {
        views[id]?.let { return it }
        val w = makeWeb(id)
        views[id] = w
        w.visibility = View.GONE
        holder.addView(w, FrameLayout.LayoutParams(match, match))
        startUrls[id] = safeUrl(url)
        w.loadUrl(startUrls[id]!!)
        return w
    }

    // Limit sıfırlanınca (uygulama kapalıyken bile) bildirim göndermek için alarm kurar / iptal eder.
    private fun setAlarm(id0: String, name: String, ts: Long) {
        val id = id0.filter { it.isLetterOrDigit() }
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val i = Intent(this, AlarmReceiver::class.java).putExtra("n", name).putExtra("i", id)
        val pi = PendingIntent.getBroadcast(this, id.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (ts > System.currentTimeMillis()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ts, pi) else am.cancel(pi)
    }

    override fun onDestroy() {
        handler.removeCallbacks(scanner)
        super.onDestroy()
    }

    private fun openAcc(id0: String, name: String, url: String) {
        val id = id0.filter { it.isLetterOrDigit() }
        if (id.isEmpty()) return
        cur = id
        curName = name
        title.text = name
        val w = ensureWeb(id, url)
        for (v in views.values) v.visibility = if (v === w) View.VISIBLE else View.GONE
        ui.visibility = View.GONE
        accLayer.visibility = View.VISIBLE
        if (!mpOk) toast("Bu WebView ayrı oturum desteklemiyor: hesaplar oturumu paylaşabilir")
    }

    private fun showPanel() {
        accLayer.visibility = View.GONE
        ui.visibility = View.VISIBLE
        js("window.refresh && refresh()")
    }

    private fun limitDialog() {
        val id = cur ?: return
        ui.evaluateJavascript("window.defHrs ? defHrs() : 5") { r -> showLimit(id, r?.trim('"')?.toIntOrNull() ?: 5) }
    }

    private fun showLimit(id: String, hrs: Int) {
        val h = EditText(this).apply {
            setText("$hrs"); inputType = InputType.TYPE_CLASS_NUMBER; setEms(3)
        }
        val m = EditText(this).apply {
            setText("0"); inputType = InputType.TYPE_CLASS_NUMBER; setEms(3)
        }
        val lay = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(h)
            addView(TextView(this@MainActivity).apply { text = " sa   " })
            addView(m)
            addView(TextView(this@MainActivity).apply { text = " dk" })
        }
        AlertDialog.Builder(this)
            .setTitle("$curName: limit doldu")
            .setMessage("Claude’un yazdığı kalan süreyi gir.")
            .setView(lay)
            .setPositiveButton("Başlat") { _, _ ->
                val hh = h.text.toString().toLongOrNull() ?: 0L
                val mm = m.text.toString().toLongOrNull() ?: 0L
                val ms = (hh * 60 + mm) * 60000L
                js("setLimit('$id', $ms)")
                toast("Geri sayım başladı")
            }
            .setNeutralButton("Boşta say") { _, _ -> js("setFree('$id')") }
            .setNegativeButton("İptal", null)
            .show()
    }

    // E-posta ile giriş bağlantısını kopyalayıp burada açmak için.
    private fun pasteLink() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val t = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
        val h = t?.let { Uri.parse(it).host } ?: ""
        if (t != null && t.startsWith("https://") && (h == "chatgpt.com" || h.endsWith(".openai.com"))) curWeb()?.loadUrl(t)
        else toast("Panoda uygun bağlantı yok")
    }

    private fun signOut() {
        val id = cur ?: return
        if (!mpOk) { toast("Bu WebView ayrı oturum desteklemiyor, çıkış yapılmadı"); return }
        val p = ProfileStore.getInstance().getProfile("acc_$id")
        p?.cookieManager?.removeAllCookies(null)
        p?.webStorage?.deleteAllData()
        curWeb()?.loadUrl(startUrls[id] ?: "https://chatgpt.com/")
    }

    private fun dropAcc(id0: String) {
        val id = id0.filter { it.isLetterOrDigit() }
        views.remove(id)?.let { holder.removeView(it); it.destroy() }
        if (cur == id) { cur = null; showPanel() }
        if (mpOk) try { ProfileStore.getInstance().deleteProfile("acc_$id") } catch (e: Exception) { }
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == reqFile) {
            chooser?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            chooser = null
        } else super.onActivityResult(requestCode, resultCode, data)
    }

    // Geri tuşu: hesap açıksa sayfada geri, değilse panele dön. (Android 13+ yeni geri sistemi, eskilerde onKeyDown)
    private fun handleBack(): Boolean {
        if (accLayer.visibility != View.VISIBLE) return false
        val w = curWeb()
        if (w != null && w.canGoBack()) w.goBack() else showPanel()
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && Build.VERSION.SDK_INT < 33 && handleBack()) return true
        return super.onKeyDown(keyCode, event)
    }
}
