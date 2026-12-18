package com.chou.multicheckin

import android.app.*
import android.content.*
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.*
import android.view.*
import android.webkit.*
import android.widget.*
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.*

data class Account(val id: String, var name: String, var scriptId: String, var status: String = "尚未簽到")
data class SiteScript(val id: String, val name: String, val startUrl: String,
    val loginDropped: List<String>, val already: List<String>, val success: List<String>, val steps: JSONArray)

object Store {
    fun prefs(c: Context) = c.getSharedPreferences("mc", Context.MODE_PRIVATE)
    fun accounts(c: Context): MutableList<Account> {
        val arr = JSONArray(prefs(c).getString("accounts", "[]"))
        return MutableList(arr.length()) { val o = arr.getJSONObject(it)
            Account(o.getString("id"), o.getString("name"), o.getString("scriptId"), o.optString("status", "尚未簽到")) }
    }
    fun save(c: Context, list: List<Account>) {
        val arr = JSONArray(); list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name)
            .put("scriptId", it.scriptId).put("status", it.status)) }
        prefs(c).edit().putString("accounts", arr.toString()).apply()
    }
    fun scripts(c: Context): List<SiteScript> = c.assets.list("scripts")!!.filter { it.endsWith(".json") }.map { f ->
        val o = JSONObject(c.assets.open("scripts/$f").bufferedReader().readText())
        fun strs(k: String) = o.optJSONArray(k)?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()
        SiteScript(o.getString("id"), o.getString("name"), o.getString("startUrl"),
            strs("loginDroppedTexts"), strs("alreadyTexts"), strs("successTexts"), o.getJSONArray("steps"))
    }
}

object Reminder {
    fun schedule(c: Context) {
        val p = Store.prefs(c); val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(c, 1, Intent(c, ReminderReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (!p.getBoolean("notifyOn", true)) { am.cancel(pi); return }
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, p.getInt("hour", 16)); set(Calendar.MINUTE, p.getInt("minute", 10))
            set(Calendar.SECOND, 0); if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1) }
        try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi) }
        catch (e: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi) }
    }
}
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("checkin", "每日簽到", NotificationManager.IMPORTANCE_HIGH))
        val pi = PendingIntent.getActivity(c, 2, Intent(c, MainActivity::class.java)
            .putExtra("autorun", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(1, Notification.Builder(c, "checkin").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("每日簽到時間到了").setContentText("點一下開啟，一鍵簽到全部帳號")
            .setContentIntent(pi).setAutoCancel(true).build())
        Reminder.schedule(c)
    }
}
class BootReceiver : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = Reminder.schedule(c) }

class MainActivity : Activity() {
    private lateinit var root: LinearLayout
    private var webView: WebView? = null
    private var contentRoot: FrameLayout? = null
    private var popupOverlay: View? = null
    private fun setRoot(view: View) {
        val fr = FrameLayout(this); fr.addView(view, FrameLayout.LayoutParams(-1, -1))
        contentRoot = fr; popupOverlay = null; setContentView(fr)
    }
    private fun closePopup(reloadParent: WebView? = null) {
        popupOverlay?.let { contentRoot?.removeView(it) }; popupOverlay = null
        reloadParent?.reload(); webView?.requestFocus()
    }
    private val scope = CoroutineScope(Dispatchers.Main)
    // Design: 石墨底 + 金色主色（沿用使用者 WMP 的石墨柔和/影院黑金口味），高對比、密集排版、圓角矩形
    private val bg = Color.rgb(23, 25, 29); private val cardBg = Color.rgb(34, 37, 43)
    private val ink = Color.rgb(242, 243, 245); private val muted = Color.rgb(167, 173, 184)
    private val accent = Color.rgb(217, 164, 65); private val onAccent = Color.rgb(24, 20, 8)
    private val line = Color.rgb(52, 56, 64)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun rounded(fill: Int, radius: Int = 12, stroke: Int? = null) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat(); setColor(fill); stroke?.let { setStroke(dp(1), it) } }
    private fun ripple(fill: Int, radius: Int = 10) = RippleDrawable(
        ColorStateList.valueOf(Color.argb(70, 255, 255, 255)), rounded(fill, radius), rounded(Color.WHITE, radius))
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(11), dp(14), dp(11))
        background = rounded(cardBg, 12, line)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), dp(5), dp(14), dp(5)) } }
    private fun btn(text: String, primary: Boolean = false) = Button(this).apply {
        this.text = text; textSize = 13.5f; isAllCaps = false; stateListAnimator = null
        setTextColor(if (primary) onAccent else ink); if (primary) setTypeface(typeface, android.graphics.Typeface.BOLD)
        background = ripple(if (primary) accent else Color.rgb(44, 48, 56))
        layoutParams = LinearLayout.LayoutParams(-2, dp(40)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) } }
    private fun iconBtn(icon: Int, desc: String, onClick: () -> Unit) = ImageButton(this).apply {
        setImageResource(icon); contentDescription = desc; setColorFilter(muted)
        background = ripple(Color.TRANSPARENT); scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(9), dp(9), dp(9), dp(9))
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
        setOnClickListener { onClick() } }
    private fun label(text: String, size: Float = 14f, bold: Boolean = false, color: Int = ink) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private fun statusColor(status: String) = when {
        status.contains("成功") || status.contains("已簽到") -> Color.rgb(74, 199, 120)
        status.contains("登入掉了") || status.contains("失敗") -> Color.rgb(240, 96, 84)
        else -> muted }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        Reminder.schedule(this); showHome()
        if (intent.getBooleanExtra("autorun", false)) window.decorView.postDelayed({ runAll() }, 600)
    }

    private fun showHome() {
        webView?.destroy(); webView = null
        val scroll = ScrollView(this); root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(0, dp(10), 0, dp(20)) }
        scroll.addView(root); setRoot(scroll)
        root.addView(label("多帳號簽到", 21f, true).apply { setPadding(dp(16), dp(10), dp(16), 0) })
        root.addView(label("每個帳號獨立分頁，登入不串號", 12.5f, color = muted).apply { setPadding(dp(16), dp(2), dp(16), dp(4)) })
        val accounts = Store.accounts(this); val scripts = Store.scripts(this)
        val runBtn = btn("一鍵簽到全部帳號（${accounts.size}）", true).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { setMargins(dp(14), dp(8), dp(14), dp(8)) }
            setOnClickListener { runAll() } }
        root.addView(runBtn)
        if (accounts.isEmpty()) root.addView(card().apply {
            addView(label("還沒有帳號。點下面新增帳號，選網站，再開啟分頁登入。")) })
        accounts.forEach { acc ->
            val script = scripts.firstOrNull { it.id == acc.scriptId }
            root.addView(card().apply {
                val top = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
                top.addView(View(this@MainActivity).apply {
                    background = rounded(statusColor(acc.status), 4)
                    layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { setMargins(0, 0, dp(9), 0) } })
                top.addView(LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    addView(label(acc.name, 15.5f, true))
                    addView(label("${script?.name ?: acc.scriptId} · ${acc.status}", 12f, color = muted)) })
                top.addView(iconBtn(android.R.drawable.ic_menu_edit, "改名") { rename(acc) })
                top.addView(iconBtn(android.R.drawable.ic_menu_delete, "刪除") { confirmDelete(acc) })
                addView(top)
                addView(btn("開啟分頁登入", true).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(40)).apply { setMargins(0, dp(8), 0, 0) }
                    setOnClickListener { openTab(acc) } })
            })
        }
        root.addView(btn("＋ 新增帳號").apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { setMargins(dp(14), dp(8), dp(14), dp(8)) }
            setOnClickListener { addAccount() } })
        // settings
        val p = Store.prefs(this)
        root.addView(card().apply {
            addView(label("每日通知", 16f, true))
            val row = LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL }
            val sw = Switch(this@MainActivity).apply { isChecked = p.getBoolean("notifyOn", true)
                setOnCheckedChangeListener { _, v -> p.edit().putBoolean("notifyOn", v).apply(); Reminder.schedule(this@MainActivity) } }
            row.addView(label("啟用　")); row.addView(sw)
            row.addView(btn(String.format("%02d:%02d", p.getInt("hour", 16), p.getInt("minute", 10))).apply {
                setOnClickListener {
                    TimePickerDialog(this@MainActivity, { _, h, m ->
                        p.edit().putInt("hour", h).putInt("minute", m).apply(); Reminder.schedule(this@MainActivity); showHome()
                    }, p.getInt("hour", 16), p.getInt("minute", 10), true).show() } })
            addView(row)
            addView(label("通知時間到點開 App，即可一鍵簽到全部。", 12f, color = muted))
        })
    }

    private fun addAccount() {
        val scripts = Store.scripts(this); val input = EditText(this).apply { hint = "帳號名稱（例如 Creen 帳號 2）" }
        var chosen = 0
        AlertDialog.Builder(this).setTitle("新增帳號").setView(input)
            .setSingleChoiceItems(scripts.map { it.name }.toTypedArray(), 0) { _, w -> chosen = w }
            .setPositiveButton("新增") { _, _ ->
                val list = Store.accounts(this)
                list.add(Account(UUID.randomUUID().toString().take(8),
                    input.text.toString().ifBlank { "帳號 ${list.size + 1}" }, scripts[chosen].id))
                Store.save(this, list); showHome() }
            .setNegativeButton("取消", null).show()
    }
    private fun rename(acc: Account) {
        val input = EditText(this).apply { setText(acc.name) }
        AlertDialog.Builder(this).setTitle("改名").setView(input).setPositiveButton("儲存") { _, _ ->
            val list = Store.accounts(this); list.first { it.id == acc.id }.name = input.text.toString()
            Store.save(this, list); showHome() }.setNegativeButton("取消", null).show()
    }
    private fun confirmDelete(acc: Account) {
        AlertDialog.Builder(this).setTitle("刪除「${acc.name}」？")
            .setMessage("這個帳號分頁的登入狀態會一起清除。")
            .setPositiveButton("刪除") { _, _ ->
                if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
                    ProfileStore.getInstance().deleteProfile("acc_${acc.id}")
                Store.save(this, Store.accounts(this).filter { it.id != acc.id }); showHome() }
            .setNegativeButton("取消", null).show()
    }

    private fun makeWebView(acc: Account): WebView {
        val wv = WebView(this).apply { isFocusable = true; isFocusableInTouchMode = true }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().getOrCreateProfile("acc_${acc.id}")
            WebViewCompat.setProfile(wv, "acc_${acc.id}")
        }
        wv.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
            userAgentString = "Mozilla/5.0 (Linux; Android 14; SM-S9280) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            setSupportMultipleWindows(true); javaScriptCanOpenWindowsAutomatically = true }
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                // Popup (e.g. Google sign-in) hosted full-screen in the activity, NOT in a Dialog:
                // a WebView inside AlertDialog gets input focus but the soft keyboard never shows.
                val popup = WebView(this@MainActivity).apply { isFocusable = true; isFocusableInTouchMode = true }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
                    WebViewCompat.setProfile(popup, "acc_${acc.id}")
                popup.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
                    userAgentString = view.settings.userAgentString
                    setSupportMultipleWindows(true); javaScriptCanOpenWindowsAutomatically = true }
                CookieManager.getInstance().setAcceptThirdPartyCookies(popup, true)
                popup.webViewClient = WebViewClient()
                popup.webChromeClient = object : WebChromeClient() {
                    override fun onCloseWindow(window: WebView) { closePopup(view) } }
                val overlay = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
                val bar = LinearLayout(this@MainActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(6), dp(8), dp(6)) }
                bar.addView(label("登入視窗", 15f, true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f); setPadding(dp(8), 0, 0, 0) })
                bar.addView(btn("關閉").apply { setOnClickListener { closePopup(view) } })
                overlay.addView(bar)
                overlay.addView(popup, LinearLayout.LayoutParams(-1, 0, 1f))
                closePopup()
                contentRoot?.addView(overlay, FrameLayout.LayoutParams(-1, -1))
                popupOverlay = overlay
                popup.requestFocus()
                (resultMsg.obj as WebView.WebViewTransport).webView = popup; resultMsg.sendToTarget(); return true
            }
        }
        wv.webViewClient = WebViewClient()
        return wv
    }

    private fun openTab(acc: Account) {
        val script = Store.scripts(this).first { it.id == acc.scriptId }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(6), dp(8), dp(6)) }
        val wv = makeWebView(acc); webView = wv
        bar.addView(btn("← 返回").apply { setOnClickListener { showHome() } })
        bar.addView(label(acc.name, 15f, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f); setPadding(dp(8), 0, 0, 0) })
        bar.addView(btn("重新整理").apply { setOnClickListener { wv.reload() } })
        bar.addView(btn("執行簽到", true).apply { setOnClickListener {
            scope.launch { toast(runScript(wv, script)); } } })
        layout.addView(bar)
        layout.addView(wv, LinearLayout.LayoutParams(-1, 0, 1f))
        setRoot(layout); wv.requestFocus(); wv.loadUrl(script.startUrl)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private suspend fun eval(wv: WebView, js: String): String = suspendCancellableCoroutine { cont ->
        wv.evaluateJavascript(js) { v -> cont.resume(v ?: "null") {} } }
    private suspend fun pageText(wv: WebView): String =
        eval(wv, "(document.body?document.body.innerText:'')").trim('"')
            .replace("\\n", "\n").replace("\\u003C", "<")
    private suspend fun loadAndWait(wv: WebView, url: String) {
        suspendCancellableCoroutine<Unit> { cont ->
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView, u: String) { if (cont.isActive) cont.resume(Unit) {} }
                override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                    if (r.isForMainFrame && cont.isActive) cont.resume(Unit) {} } }
            wv.loadUrl(url)
            Handler(Looper.getMainLooper()).postDelayed({ if (cont.isActive) cont.resume(Unit) {} }, 20000)
        }
        delay(2000)
    }
    private suspend fun clickText(wv: WebView, texts: List<String>): Boolean {
        val arr = JSONArray(texts).toString()
        val r = eval(wv, """(function(){var ts=$arr;var els=[...document.querySelectorAll('button,a,[role=button],div,span')];
            for(var t of ts){var e=els.filter(x=>x.offsetParent!==null&&(x.innerText||'').trim()===t)
            .sort((a,b)=>a.innerText.length-b.innerText.length)[0];
            if(e){e.click();return 'ok:'+t;}}
            for(var t of ts){var e2=els.filter(x=>x.offsetParent!==null&&(x.innerText||'').includes(t))
            .sort((a,b)=>a.innerText.length-b.innerText.length)[0];
            if(e2){e2.click();return 'ok:'+t;}}return 'none';})()""")
        return r.contains("ok:")
    }

    private suspend fun runScript(wv: WebView, script: SiteScript): String {
        loadAndWait(wv, script.startUrl)
        var text = pageText(wv)
        if (script.already.any { text.contains(it) }) return "今日已簽到"
        if (script.loginDropped.any { text.contains(it) } && !script.success.any { text.contains(it) })
            return "登入掉了，請開啟分頁重新登入"
        for (i in 0 until script.steps.length()) {
            val s = script.steps.getJSONObject(i)
            when (s.getString("type")) {
                "wait" -> delay(s.optLong("ms", 1000))
                "clickText" -> { val a = s.getJSONArray("texts")
                    clickText(wv, List(a.length()) { a.getString(it) }) }
                "clickSelector" -> eval(wv, "document.querySelector(${JSONObject.quote(s.getString("selector"))})?.click()")
                "js" -> eval(wv, s.getString("code"))
            }
        }
        text = pageText(wv)
        return when {
            script.success.any { text.contains(it) } || script.already.any { text.contains(it) } -> "簽到成功"
            script.loginDropped.any { text.contains(it) } -> "登入掉了，請開啟分頁重新登入"
            else -> "未確認結果，請開啟分頁看一下"
        }
    }

    private fun runAll() {
        val accounts = Store.accounts(this); if (accounts.isEmpty()) { toast("先新增帳號"); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(dp(14), dp(14), dp(14), dp(14)) }
        val status = label("準備中…", 15f, true); layout.addView(status)
        val holder = FrameLayout(this); layout.addView(holder, LinearLayout.LayoutParams(-1, 0, 1f))
        setRoot(layout)
        scope.launch {
            val scripts = Store.scripts(this@MainActivity); val results = mutableListOf<String>()
            for (acc in accounts) {  // sequential on purpose: parallel Google prompts invalidate each other
                status.text = "簽到中：${acc.name}（${results.size + 1}/${accounts.size}）"
                val wv = makeWebView(acc); holder.removeAllViews(); holder.addView(wv)
                val script = scripts.first { it.id == acc.scriptId }
                val r = try { runScript(wv, script) } catch (e: Exception) { "失敗：${e.message}" }
                acc.status = r; results.add("${acc.name}：$r"); wv.destroy()
            }
            Store.save(this@MainActivity, accounts)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            AlertDialog.Builder(this@MainActivity).setTitle("簽到結果")
                .setMessage(results.joinToString("\n"))
                .setPositiveButton("好") { _, _ -> showHome() }.setCancelable(false).show()
        }
    }
    override fun onBackPressed() {
        if (popupOverlay != null) closePopup(webView)
        else if (webView != null) showHome() else super.onBackPressed() }
}
