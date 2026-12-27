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
    val loginDropped: List<String>, val already: List<String>, val success: List<String>, val steps: JSONArray,
    val claimPattern: String? = null)
data class RunOutcome(val result: String, val log: List<String>)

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
            strs("loginDroppedTexts"), strs("alreadyTexts"), strs("successTexts"), o.getJSONArray("steps"),
            o.optString("claimPattern").ifBlank { null })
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
        status.contains("未確認") || status.contains("未驗證") -> Color.rgb(240, 178, 84)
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
            scope.launch { val o = runScript(wv, script, acc.name) { toast(it) }
                showResults(listOf(Triple(acc.name, o.result, o.log))) {} } } })
        layout.addView(bar)
        layout.addView(wv, LinearLayout.LayoutParams(-1, 0, 1f))
        setRoot(layout); wv.requestFocus(); wv.loadUrl(script.startUrl)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    // JS helpers. Visibility must NOT use offsetParent: elements inside a position:fixed
    // dialog (like Creen's 每日簽到 popup) report offsetParent=null in Chrome/WebView,
    // which filtered out the 領取 button entirely — the build-4 all-unconfirmed bug.
    private val jsPrelude = """
        window.__mcVis=function(e){if(!e)return false;var r=e.getBoundingClientRect();
          if(r.width<2||r.height<2)return false;var s=getComputedStyle(e);
          return s.display!=='none'&&s.visibility!=='hidden'&&parseFloat(s.opacity)>0;};
        window.__mcText=function(e){return ((e.innerText||e.textContent||'')+'').replace(/\s+/g,' ').trim();};
        // Disabled may be only visual (greyed/opacity) or on an ancestor button
        // while the matched element is an inner span — check up the tree.
        window.__mcDisabled=function(e){var n=e;
          for(var i=0;i<5&&n;i++){var s=getComputedStyle(n);
            if(n.disabled||n.getAttribute('aria-disabled')==='true'||
               /disabled|cursor-not-allowed|opacity-[0-6]0/.test(
                 n.className&&n.className.toString?n.className.toString():'')||
               s.cursor==='not-allowed'||s.pointerEvents==='none'||
               parseFloat(s.opacity)<=0.6)return true;
            if(/^(BUTTON|A)$/.test(n.tagName)||n.getAttribute('role')==='button')break;
            n=n.parentElement;}
          return false;};
        window.__mcClick=function(e){try{e.scrollIntoView({block:'center'});}catch(_){}
          ['pointerdown','mousedown','pointerup','mouseup'].forEach(function(t){
            try{e.dispatchEvent(new PointerEvent(t,{bubbles:true,cancelable:true,view:window,pointerId:1}));}
            catch(_){e.dispatchEvent(new MouseEvent(t,{bubbles:true,cancelable:true,view:window}));}});
          e.click();};
        // True if e sits inside the 每日簽到 dialog (ancestor narrower than the viewport
        // whose text has the dialog heading + footer). Used to prefer the dialog's claim
        // button over any other 領取 button elsewhere on the page.
        window.__mcInDlg=function(e){var n=e;
          for(var i=0;i<8&&n;i++){var t=__mcText(n);
            if(t.indexOf('每日簽到')>=0&&t.indexOf('漏簽')>=0&&
               n.getBoundingClientRect().width<window.innerWidth*0.99)return true;
            n=n.parentElement;}
          return false;};
    """.trimIndent()

    private suspend fun eval(wv: WebView, js: String): String {
        val raw = withTimeoutOrNull(6000) {
            suspendCancellableCoroutine<String> { cont ->
                wv.evaluateJavascript(js) { v -> if (cont.isActive) cont.resume(v ?: "null") {} } }
        } ?: return ""
        return try {
            val v = org.json.JSONTokener(raw).nextValue()
            if (v == JSONObject.NULL) "" else v.toString()
        } catch (e: Exception) { raw.trim('"') }
    }
    private suspend fun pageText(wv: WebView): String =
        eval(wv, "(document.body?document.body.innerText:'')")

    private suspend fun loadAndWait(wv: WebView, url: String) {
        suspendCancellableCoroutine<Unit> { cont ->
            wv.webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView, u: String) { if (cont.isActive) cont.resume(Unit) {} }
                override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) {
                    if (r.isForMainFrame && cont.isActive) cont.resume(Unit) {} } }
            wv.loadUrl(url)
            Handler(Looper.getMainLooper()).postDelayed({ if (cont.isActive) cont.resume(Unit) {} }, 20000)
        }
        delay(150)
    }

    // Find a visible clickable whose text matches (regex or contains) and click the real
    // button-like element with the shortest text. Returns matched text, or "" if none.
    private fun clickJs(texts: List<String>, regex: Boolean) = """(function(){$jsPrelude
        var pats=${JSONArray(texts)};var useRe=$regex;
        var els=[...document.querySelectorAll('button,a,[role=button],input[type=button],input[type=submit],div,span')];
        var cands=[];
        els.forEach(function(e){if(__mcDisabled(e)||!__mcVis(e))return;var t=__mcText(e);
          if(!t||t.length>60)return;
          var ok=useRe?pats.some(function(p){return new RegExp(p).test(t);})
                      :pats.some(function(p){return t===p||t.indexOf(p)>=0;});
          if(ok){var pri=/^(BUTTON|A|INPUT)$/.test(e.tagName)||e.getAttribute('role')==='button'?0:1;
            cands.push({e:e,t:t,pri:pri,dlg:__mcInDlg(e)?0:1});}});
        cands.sort(function(a,b){return a.dlg-b.dlg||a.pri-b.pri||a.t.length-b.t.length;});
        if(!cands.length)return '';
        __mcClick(cands[0].e);return cands[0].t;})()"""

    private suspend fun pollClick(wv: WebView, texts: List<String>, regex: Boolean, timeoutMs: Long): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val r = eval(wv, clickJs(texts, regex))
            if (r.isNotEmpty()) return r
            if (System.currentTimeMillis() >= deadline) return null
            delay(250)
        }
    }
    private suspend fun pollText(wv: WebView, texts: List<String>, regex: Boolean, timeoutMs: Long): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val text = pageText(wv)
            val hit = texts.firstOrNull { if (regex) Regex(it).containsMatchIn(text) else text.contains(it) }
            if (hit != null) return hit
            if (System.currentTimeMillis() >= deadline) return null
            delay(250)
        }
    }

    // One poll that decides claim-vs-already: click the claim button the moment it
    // renders, or report already-claimed the moment the dialog shows claimed state.
    // Returns "claimed:<text>", "already", "verify:<disabled claim text>" (manual
    // verification pending), or "" (keep polling).
    private fun claimOrAlreadyJs(claimPattern: String, already: List<String>) = """(function(){$jsPrelude
        var re=new RegExp(${JSONObject.quote(claimPattern)});
        var els=[...document.querySelectorAll('button,a,[role=button],input[type=button],input[type=submit],div,span')];
        var cands=[];var disabledClaim='';
        els.forEach(function(e){if(!__mcVis(e))return;var t=__mcText(e);
          if(!t||t.length>60||!re.test(t))return;
          if(__mcDisabled(e)){if(__mcInDlg(e)||!disabledClaim)disabledClaim=t;return;}
          var pri=/^(BUTTON|A|INPUT)$/.test(e.tagName)||e.getAttribute('role')==='button'?0:1;
          cands.push({e:e,t:t,pri:pri,dlg:__mcInDlg(e)?0:1});});
        if(cands.length){cands.sort(function(a,b){return a.dlg-b.dlg||a.pri-b.pri||a.t.length-b.t.length;});
          __mcClick(cands[0].e);return 'claimed:'+cands[0].t;}
        var body=document.body?document.body.innerText:'';
        var already=${JSONArray(already)};
        var alreadyHit=body.indexOf('每日簽到')>=0 &&
           (already.some(function(t){return body.indexOf(t)>=0;}) ||
            /\d{1,2}:\d{2}:\d{2}/.test(body));
        // Manual-assist verification (e.g. Cloudflare Turnstile): the claim button
        // stays disabled until the USER taps the checkbox. We only detect and wait;
        // never click/solve the verification ourselves.
        var verifyPresent=!!document.querySelector(
            'iframe[src*="challenges.cloudflare.com"],.cf-turnstile,[data-sitekey]') ||
          body.indexOf('驗證您是人類')>=0||body.indexOf('Verify you are human')>=0;
        if(verifyPresent&&disabledClaim)return 'verify:'+disabledClaim;
        if(alreadyHit)return 'already';
        if(verifyPresent&&body.indexOf('每日簽到')>=0)return 'verify:';
        return '';})()"""

    private fun alertNeedsVerification() {
        try {
            val vib = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= 26)
                vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 250, 120, 250), -1))
            else @Suppress("DEPRECATION") vib.vibrate(longArrayOf(0, 250, 120, 250), -1)
        } catch (e: Exception) { }
        try {
            android.media.RingtoneManager.getRingtone(this,
                android.media.RingtoneManager.getDefaultUri(
                    android.media.RingtoneManager.TYPE_NOTIFICATION))?.play()
        } catch (e: Exception) { }
    }

    private suspend fun runScript(wv: WebView, script: SiteScript,
                                  accountName: String = "",
                                  onStatus: (String) -> Unit = {}): RunOutcome {
        val log = mutableListOf<String>()
        val t0 = System.currentTimeMillis()
        loadAndWait(wv, script.startUrl)
        log.add("已開啟 ${script.startUrl}")
        val claimRe = script.claimPattern?.let { Regex(it) }
        // SPA: poll fast and move on as soon as anything recognizable renders, or the
        // page body is clearly rendered (entry steps poll/retry on their own). The 6s
        // cap is only a fallback for a truly stuck page, not the normal path.
        var text = ""
        var claimPresent = false
        val settleStart = System.currentTimeMillis()
        val settleDeadline = settleStart + 6000
        while (true) {
            text = pageText(wv)
            claimPresent = claimRe?.containsMatchIn(text) == true
            if (claimPresent || script.already.any { text.contains(it) } ||
                script.loginDropped.any { text.contains(it) } || text.contains("每日簽到") ||
                text.length >= 200) break
            if (System.currentTimeMillis() >= settleDeadline) break
            delay(250)
        }
        val settleMs = System.currentTimeMillis() - settleStart
        log.add("頁面狀態：" + when {
            claimPresent -> "看到領取按鈕"
            script.already.any { text.contains(it) } -> "顯示已簽到文字"
            script.loginDropped.any { text.contains(it) } -> "顯示未登入文字"
            text.contains("每日簽到") -> "簽到彈窗已開、尚無領取按鈕"
            text.length >= 200 -> "頁面已渲染"
            else -> "未辨識（等了 ${settleMs / 1000} 秒）" })
        if (!claimPresent && script.already.any { text.contains(it) })
            return RunOutcome("今日已簽到", log)
        if (!claimPresent && script.loginDropped.any { text.contains(it) })
            return RunOutcome("登入掉了，請開啟分頁重新登入", log)

        var clickedClaim: String? = null
        var alreadyDetected = false
        var verificationWaited = false
        var verificationTimeout = false
        for (i in 0 until script.steps.length()) {
            val st = script.steps.getJSONObject(i)
            val type = st.getString("type")
            if (st.optBoolean("skipIfClicked") && clickedClaim != null) {
                log.add("步驟${i + 1} $type：已點到領取，略過"); continue
            }
            when (type) {
                "wait" -> delay(st.optLong("ms", 1000))
                "clickText" -> {
                    val a = st.getJSONArray("texts")
                    val texts = List(a.length()) { a.getString(it) }
                    val timeout = st.optLong("timeoutMs", 8000)
                    val matched = pollClick(wv, texts, st.optBoolean("regex"), timeout)
                    if (matched != null) {
                        log.add("步驟${i + 1} clickText：點到「$matched」")
                        if (claimRe?.containsMatchIn(matched) == true) clickedClaim = matched
                    } else log.add("步驟${i + 1} clickText：${timeout / 1000} 秒內找不到 ${texts.joinToString("/")}")
                }
                "waitForText" -> {
                    val a = st.getJSONArray("texts")
                    val texts = List(a.length()) { a.getString(it) }
                    val timeout = st.optLong("timeoutMs", 8000)
                    val hit = pollText(wv, texts, st.optBoolean("regex"), timeout)
                    log.add("步驟${i + 1} waitForText：" + (hit?.let { "看到「$it」" } ?: "${timeout / 1000} 秒內沒看到"))
                }
                "clickSelector" -> {
                    val sel = st.getString("selector")
                    val timeout = st.optLong("timeoutMs", 8000)
                    val deadline = System.currentTimeMillis() + timeout
                    var ok = false
                    while (!ok && System.currentTimeMillis() < deadline) {
                        ok = eval(wv, """(function(){$jsPrelude
                            var e=document.querySelector(${JSONObject.quote(sel)});
                            if(e&&__mcVis(e)){__mcClick(e);return 'ok';}return '';})()""") == "ok"
                        if (!ok) delay(250)
                    }
                    log.add("步驟${i + 1} clickSelector $sel：" + if (ok) "已點" else "找不到")
                }
                "claimOrAlready" -> {
                    // Poll claim-button vs already-claimed in one loop; whichever
                    // appears first decides immediately (no separate long waits).
                    val timeout = st.optLong("timeoutMs", 6000)
                    var deadline = System.currentTimeMillis() + timeout
                    var decided = ""
                    while (true) {
                        decided = eval(wv, claimOrAlreadyJs(
                            script.claimPattern ?: "領取", script.already))
                        if (decided.startsWith("verify:")) {
                            // Pause for the user to tap the verification checkbox
                            // himself; poll until the claim button enables (then the
                            // next poll clicks it) or 120s pass. Dialog stays front.
                            if (!verificationWaited) {
                                verificationWaited = true
                                deadline = System.currentTimeMillis() + 120_000
                                log.add("步驟${i + 1} claimOrAlready：偵測到人機驗證，領取按鈕未啟用，停下等你點驗證（最多 120 秒）")
                                onStatus("需要你點驗證：$accountName")
                                wv.requestFocus()
                                alertNeedsVerification()
                            }
                            if (System.currentTimeMillis() >= deadline) {
                                verificationTimeout = true
                                decided = "verify-timeout"; break
                            }
                            delay(500); continue
                        }
                        if (decided.isNotEmpty()) break
                        if (System.currentTimeMillis() >= deadline) break
                        delay(250)
                    }
                    when {
                        decided.startsWith("claimed:") -> {
                            clickedClaim = decided.removePrefix("claimed:")
                            log.add("步驟${i + 1} claimOrAlready：點到「$clickedClaim」" +
                                if (verificationWaited) "（手動驗證通過）" else "")
                        }
                        decided == "already" -> {
                            alreadyDetected = true
                            log.add("步驟${i + 1} claimOrAlready：彈窗顯示今日已簽到")
                        }
                        decided == "verify-timeout" ->
                            log.add("步驟${i + 1} claimOrAlready：等了 120 秒未完成驗證，跳過此帳號")
                        else -> log.add("步驟${i + 1} claimOrAlready：${timeout / 1000} 秒內無領取按鈕也無已簽到跡象")
                    }
                }
                "js" -> {
                    // Retry while the script reports not-found (entry icon may render late).
                    val timeout = st.optLong("timeoutMs", 0)
                    val deadline = System.currentTimeMillis() + timeout
                    var r = eval(wv, "(function(){$jsPrelude\n${st.getString("code")}\n})()")
                    while (r.contains("not-found") && System.currentTimeMillis() < deadline) {
                        delay(300)
                        r = eval(wv, "(function(){$jsPrelude\n${st.getString("code")}\n})()")
                    }
                    log.add("步驟${i + 1} js：" + r.ifBlank { "（無回傳）" })
                }
            }
        }

        if (verificationTimeout && clickedClaim == null)
            return RunOutcome("未驗證，跳過",
                log + "確認：人機驗證逾時未完成（共 ${(System.currentTimeMillis() - t0) / 1000} 秒）")
        if (alreadyDetected && clickedClaim == null)
            return RunOutcome("今日已簽到",
                log + "確認：已簽到（共 ${(System.currentTimeMillis() - t0) / 1000} 秒）")
        // Confirm: success/already text, or the exact claim button we clicked is gone,
        // or dialog showing countdown with no claim button (= already claimed today).
        // Day-7 claim resets the cycle, so a NEW claim button （第1天） may appear right
        // after; keying on the clicked button's own text handles that. Require it gone
        // on 2 consecutive polls so a transient re-render isn't read as success.
        val confirmDeadline = System.currentTimeMillis() + 6000
        var clickedGonePolls = 0
        while (true) {
            text = pageText(wv)
            val claimGone = claimRe == null || !claimRe.containsMatchIn(text)
            clickedGonePolls = if (clickedClaim != null && !text.contains(clickedClaim))
                clickedGonePolls + 1 else 0
            when {
                script.success.any { text.contains(it) } ->
                    return RunOutcome(if (clickedClaim != null) "簽到成功" else "今日已簽到",
                        log + "確認：看到成功文字（共 ${(System.currentTimeMillis() - t0) / 1000} 秒）")
                clickedClaim != null && clickedGonePolls >= 2 ->
                    return RunOutcome("簽到成功", log + "確認：領取按鈕「$clickedClaim」已消失（共 ${(System.currentTimeMillis() - t0) / 1000} 秒）")
                clickedClaim == null && claimGone && text.contains("每日簽到") &&
                    (script.already.any { text.contains(it) } ||
                     Regex("""\d{1,2}:\d{2}:\d{2}""").containsMatchIn(text)) ->
                    return RunOutcome("今日已簽到", log + "確認：彈窗無領取按鈕（已領/倒數中，共 ${(System.currentTimeMillis() - t0) / 1000} 秒）")
                clickedClaim == null && script.loginDropped.any { text.contains(it) } ->
                    return RunOutcome("登入掉了，請開啟分頁重新登入", log + "確認：顯示未登入文字")
            }
            if (System.currentTimeMillis() >= confirmDeadline) break
            delay(300)
        }
        log.add("確認：6 秒內無成功跡象" +
            if (clickedClaim != null) "（有點到領取但按鈕還在）" else "（沒點到領取）")
        return RunOutcome("未確認結果，請開啟分頁看一下", log)
    }

    private fun showResults(items: List<Triple<String, String, List<String>>>, onClose: () -> Unit) {
        val dlg = Dialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = rounded(cardBg, 14, line)
            setPadding(dp(18), dp(16), dp(18), dp(14)) }
        box.addView(label("簽到結果", 18f, true))
        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        items.forEach { (name, result, log) ->
            list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, 0)
                addView(LinearLayout(this@MainActivity).apply { gravity = Gravity.CENTER_VERTICAL
                    addView(View(this@MainActivity).apply {
                        background = rounded(statusColor(result), 4)
                        layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { setMargins(0, 0, dp(8), 0) } })
                    addView(label(name, 15f, true).apply {
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
                    addView(label(result, 13f, true, statusColor(result))) })
                log.forEach { addView(label(it, 11f, color = muted).apply {
                    setPadding(dp(16), dp(1), 0, 0) }) }
            })
        }
        scroll.addView(list)
        box.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        box.addView(btn("好", true).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { setMargins(0, dp(12), 0, 0) }
            setOnClickListener { dlg.dismiss(); onClose() } })
        dlg.setContentView(box)
        dlg.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        dlg.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(),
            (resources.displayMetrics.heightPixels * 0.82).toInt())
        dlg.setCancelable(false)
        dlg.show()
    }

    private fun runAll() {
        val accounts = Store.accounts(this); if (accounts.isEmpty()) { toast("先新增帳號"); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg); setPadding(dp(14), dp(14), dp(14), dp(14)) }
        val status = label("準備中…", 15f, true); layout.addView(status)
        val holder = FrameLayout(this); layout.addView(holder, LinearLayout.LayoutParams(-1, 0, 1f))
        setRoot(layout)
        scope.launch {
            val scripts = Store.scripts(this@MainActivity)
            val results = mutableListOf<Triple<String, String, List<String>>>()
            for (acc in accounts) {  // sequential on purpose: parallel Google prompts invalidate each other
                status.text = "簽到中：${acc.name}（${results.size + 1}/${accounts.size}）"
                val wv = makeWebView(acc); holder.removeAllViews(); holder.addView(wv)
                val script = scripts.first { it.id == acc.scriptId }
                val o = try { runScript(wv, script, acc.name) { status.text = it } }
                        catch (e: Exception) { RunOutcome("失敗：${e.message}", emptyList()) }
                acc.status = o.result; results.add(Triple(acc.name, o.result, o.log)); wv.destroy()
            }
            Store.save(this@MainActivity, accounts)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            showResults(results) { showHome() }
        }
    }
    override fun onBackPressed() {
        if (popupOverlay != null) closePopup(webView)
        else if (webView != null) showHome() else super.onBackPressed() }
}
