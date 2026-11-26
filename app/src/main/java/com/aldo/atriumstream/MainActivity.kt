package com.aldo.atriumstream

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Atrium Stream: a TV-first web browser for Google TV.
 *
 * Home: D-pad between tiles, OK opens, long-press OK for tile options.
 * On a page:
 *   D-pad            move the cursor (pushing against an edge scrolls)
 *   OK               click
 *   Back             previous page; at the first page, back to Home
 *   Hold Back / Menu control bar (Home, back, forward, reload, address, pin, cursor, desktop/mobile)
 *   CH+ / CH-        scroll a page at a time
 *   Play/Pause, FF, Rewind   control the page's video
 * In fullscreen video: OK play/pause, left/right seek 10 s, Back exits fullscreen.
 */
class MainActivity : Activity() {

    lateinit var store: Store
    private lateinit var root: FrameLayout
    private lateinit var web: WebView
    private lateinit var scrim: View
    private lateinit var cursor: CursorView
    private lateinit var progress: View
    private lateinit var bar: LinearLayout
    private lateinit var barUrl: EditText
    private lateinit var barHint: TextView
    private lateinit var home: HomeView
    private lateinit var hudView: TextView
    private lateinit var chrome: WebChromeClient

    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var onHome = false
    private var barOpen = false
    private var homeResumable = false
    private var clearHistoryNext = false
    private var backLong = false
    private var cx = 0f
    private var cy = 0f
    private var lastMove = 0L
    private var speed = BASE_SPEED

    private val handler = Handler(Looper.getMainLooper())
    private val fadeCursor = Runnable { cursor.animate().alpha(0.35f).setDuration(500).start() }
    private val hideHud = Runnable { hudView.animate().alpha(0f).translationY(dpf(12f)).setDuration(250).start() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Ui.loadFonts(this)
        store = Store(this)

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        web = buildWebView()
        root.addView(web, match())

        scrim = View(this).apply {
            setBackgroundColor(Color.parseColor("#80000000"))
            alpha = 0f
            visibility = View.GONE
        }
        root.addView(scrim, match())

        cursor = CursorView(this).apply { visibility = View.GONE }
        root.addView(cursor, FrameLayout.LayoutParams(dp(44), dp(44)))

        progress = View(this).apply {
            setBackgroundColor(Ui.ACCENT)
            pivotX = 0f
            scaleX = 0f
            alpha = 0f
        }
        root.addView(progress, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.TOP))

        buildBar()

        home = HomeView(this)
        root.addView(home, match())

        hudView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Ui.medium
            background = Ui.rounded(Color.parseColor("#E61C1E26"), dpf(24f), dp(1), Color.parseColor("#1FFFFFFF"))
            setPadding(dp(24), dp(12), dp(24), dp(12))
            elevation = dpf(12f)
            alpha = 0f
        }
        root.addView(hudView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = dp(48) })

        setContentView(root)
        root.post {
            cx = root.width / 2f
            cy = root.height / 2f
            placeCursor()
        }
        showHome(resumable = false)
    }

    // ---------- WebView ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(): WebView = WebView(this).apply {
        setBackgroundColor(Color.BLACK)
        isFocusable = true
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = false
            javaScriptCanOpenWindowsAutomatically = false   // no pop-ups
            setSupportMultipleWindows(false)                 // no new tabs
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = if (store.desktopSite) DESKTOP_UA else MOBILE_UA
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                val s = req.url.scheme?.lowercase()
                // Normal web links only. Blocks intent://, market:// and other app-launch redirects.
                return s != "http" && s != "https"
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (clearHistoryNext) {
                    view.clearHistory()
                    clearHistoryNext = false
                }
                if (url.startsWith("http")) store.pushRecent(Site(Urls.prettyName(url), url))
            }

            override fun onReceivedSslError(view: WebView, h: SslErrorHandler, error: SslError) {
                // Home servers often use self-signed certificates. Ask instead of failing silently.
                AlertDialog.Builder(this@MainActivity, Ui.DIALOG)
                    .setTitle("Certificate not trusted")
                    .setMessage("${Uri.parse(error.url).host} has a certificate this TV doesn't trust. " +
                        "That's normal for a home server with a self-signed certificate. Continue?")
                    .setPositiveButton("Continue") { _, _ -> h.proceed() }
                    .setNegativeButton("Cancel") { _, _ -> h.cancel() }
                    .setOnCancelListener { h.cancel() }
                    .show()
            }
        }

        chrome = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, p: Int) = showProgress(p)

            override fun onReceivedIcon(view: WebView, icon: Bitmap) {
                view.url?.let { Favicons.save(this@MainActivity, it, icon) }
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (fullscreenView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                fullscreenView = view
                fullscreenCallback = callback
                view.setBackgroundColor(Color.BLACK)
                root.addView(view, root.indexOfChild(hudView), match())
                cursor.visibility = View.GONE
                hideBar(immediate = true)
            }

            override fun onHideCustomView() {
                val v = fullscreenView ?: return
                root.removeView(v)
                fullscreenView = null
                fullscreenCallback?.onCustomViewHidden()
                fullscreenCallback = null
                if (!onHome) showCursorIfEnabled()
            }
        }
        webChromeClient = chrome
    }

    private fun showProgress(p: Int) {
        if (p < 100) {
            progress.alpha = 1f
            progress.animate().scaleX(p / 100f).setDuration(150).start()
        } else {
            progress.animate().scaleX(1f).alpha(0f).setDuration(300).withEndAction { progress.scaleX = 0f }.start()
        }
    }

    // ---------- Navigation ----------

    /** Opens a site from a tile. If that site is already open behind Home, just returns to it. */
    fun openSite(url: String) {
        if (web.url != null && Urls.key(web.url) == Urls.key(url)) {
            hideHome()
            return
        }
        load(url)
    }

    /** Opens whatever was typed: address, local IP or search words. */
    fun openInput(text: String) {
        Urls.normalize(text)?.let { load(it) }
    }

    private fun load(url: String) {
        clearHistoryNext = onHome
        web.loadUrl(url)
        hideBar()
        if (onHome) hideHome()
    }

    private fun showHome(resumable: Boolean) {
        homeResumable = resumable && web.url != null
        js("document.querySelectorAll('video').forEach(function(v){v.pause()})")
        hideBar(immediate = true)
        cursor.visibility = View.GONE
        onHome = true
        home.animate().cancel()
        home.refresh()
        home.visibility = View.VISIBLE
        home.alpha = 0f
        home.scaleX = 1.04f
        home.scaleY = 1.04f
        home.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(380)
            .setInterpolator(DecelerateInterpolator(1.6f)).start()
        home.focusDefault()
    }

    private fun hideHome() {
        onHome = false
        home.animate().cancel()
        home.animate().alpha(0f).scaleX(1.04f).scaleY(1.04f).setDuration(260)
            .withEndAction { home.visibility = View.GONE }.start()
        showCursorIfEnabled()
        web.requestFocus()
    }

    // ---------- Control bar ----------

    private fun buildBar() {
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rounded(Color.parseColor("#E616181F"), dpf(38f), dp(1), Color.parseColor("#1FFFFFFF"))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            elevation = dpf(16f)
            visibility = View.GONE
            clipChildren = false
            clipToPadding = false
        }
        chip(R.drawable.ic_home, "Home") { showHome(resumable = true) }
        chip(R.drawable.ic_back, "Back") { if (web.canGoBack()) web.goBack(); hideBar() }
        chip(R.drawable.ic_forward, "Forward") { if (web.canGoForward()) web.goForward(); hideBar() }
        chip(R.drawable.ic_reload, "Reload") { web.reload(); hideBar() }

        barUrl = EditText(this).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#80FFFFFF"))
            hint = "Search or enter an address"
            textSize = 17f
            typeface = Ui.regular
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = Ui.pill(context)
            setPadding(dp(22), 0, dp(22), 0)
            setOnEditorActionListener { _, _, _ -> openInput(text.toString()); true }
            setOnFocusChangeListener { _, f -> if (f) barHint.text = "Address" }
        }
        bar.addView(barUrl, LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(12), 0, dp(12), 0) })

        chip(R.drawable.ic_star, "Pin to Home") { pinCurrent() }
        chip(R.drawable.ic_cursor, "Cursor on / off") { toggleCursor() }
        chip(R.drawable.ic_desktop, "Desktop / mobile site") { toggleDesktop() }

        barHint = TextView(this).apply {
            setTextColor(Ui.TEXT_DIM)
            textSize = 13f
            typeface = Ui.medium
            minWidth = dp(150)
            setPadding(dp(14), 0, dp(6), 0)
        }
        bar.addView(barHint)

        root.addView(bar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP
        ).apply { setMargins(dp(40), dp(28), dp(40), 0) })
    }

    private fun chip(icon: Int, label: String, action: () -> Unit) {
        val size = dp(52)
        val normal = Ui.rounded(Color.parseColor("#17FFFFFF"), size / 2f)
        val focused = Ui.rounded(Color.WHITE, size / 2f)
        val v = ImageView(this).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            background = normal
            scaleType = ImageView.ScaleType.CENTER
            isFocusable = true
            contentDescription = label
            setOnClickListener { action() }
            setOnFocusChangeListener { _, f ->
                background = if (f) focused else normal
                imageTintList = ColorStateList.valueOf(if (f) Color.BLACK else Color.WHITE)
                val s = if (f) 1.14f else 1f
                animate().scaleX(s).scaleY(s).setDuration(160).start()
                if (f) barHint.text = label
            }
        }
        bar.addView(v, LinearLayout.LayoutParams(size, size).apply { setMargins(dp(5), 0, dp(5), 0) })
    }

    private fun showBar() {
        if (onHome || fullscreenView != null || barOpen) return
        barOpen = true
        barUrl.setText(Urls.display(web.url))
        bar.animate().cancel()
        scrim.animate().cancel()
        bar.visibility = View.VISIBLE
        bar.alpha = 0f
        bar.translationY = -dpf(40f)
        bar.animate().alpha(1f).translationY(0f).setDuration(280).setInterpolator(DecelerateInterpolator(1.6f)).start()
        scrim.visibility = View.VISIBLE
        scrim.animate().alpha(1f).setDuration(280).start()
        if (Build.VERSION.SDK_INT >= 31) {
            web.setRenderEffect(RenderEffect.createBlurEffect(dpf(10f), dpf(10f), Shader.TileMode.CLAMP))
        }
        cursor.visibility = View.GONE
        bar.getChildAt(0).requestFocus()
    }

    private fun hideBar(immediate: Boolean = false) {
        if (!barOpen) return
        barOpen = false
        if (Build.VERSION.SDK_INT >= 31) web.setRenderEffect(null)
        if (immediate) {
            bar.animate().cancel()
            scrim.animate().cancel()
            bar.visibility = View.GONE
            scrim.visibility = View.GONE
            scrim.alpha = 0f
        } else {
            bar.animate().alpha(0f).translationY(-dpf(40f)).setDuration(200)
                .withEndAction { bar.visibility = View.GONE }.start()
            scrim.animate().alpha(0f).setDuration(200).withEndAction { scrim.visibility = View.GONE }.start()
        }
        if (!onHome) {
            showCursorIfEnabled()
            web.requestFocus()
        }
    }

    private fun pinCurrent() {
        val url = web.url ?: return
        if (store.isPinned(url)) {
            hud("Already on Home")
        } else {
            store.savePinned(store.pinned().apply { add(Site(Urls.prettyName(url), url)) })
            hud("Pinned to Home")
        }
        hideBar()
    }

    private fun toggleCursor() {
        store.cursorOn = !store.cursorOn
        hud(if (store.cursorOn) "Cursor on" else "Cursor off: D-pad scrolls the page")
        hideBar()
    }

    private fun toggleDesktop() {
        store.desktopSite = !store.desktopSite
        web.settings.userAgentString = if (store.desktopSite) DESKTOP_UA else MOBILE_UA
        web.reload()
        hud(if (store.desktopSite) "Desktop site" else "Mobile site")
        hideBar()
    }

    // ---------- Remote ----------

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val code = e.keyCode
        val down = e.action == KeyEvent.ACTION_DOWN
        val up = e.action == KeyEvent.ACTION_UP

        when (code) {
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                if (down) {
                    if (e.repeatCount == 0) {
                        backLong = false
                    } else if (!backLong) {
                        backLong = true
                        if (!onHome && fullscreenView == null) { if (barOpen) hideBar() else showBar() }
                    }
                } else if (up && !backLong) {
                    onBack()
                }
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                if (up && !onHome) { if (barOpen) hideBar() else showBar() }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (up) togglePlay()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) seek(10); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) seek(-10); return true }
        }

        // Fullscreen video: simple player controls
        if (fullscreenView != null) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { if (up) togglePlay(); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) seek(-10); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) seek(10); return true }
            }
            return super.dispatchKeyEvent(e)
        }

        if (onHome || barOpen) return super.dispatchKeyEvent(e)

        // On a page
        when (code) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { if (down) wheel(6f, 0f); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { if (down) wheel(-6f, 0f); return true }
        }
        if (!store.cursorOn) return super.dispatchKeyEvent(e)

        when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (down) moveCursor(code, e.repeatCount)
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (up) click()
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    private fun onBack() {
        when {
            fullscreenView != null -> chrome.onHideCustomView()
            barOpen -> hideBar()
            onHome -> if (homeResumable) hideHome() else finish()
            web.canGoBack() -> web.goBack()
            else -> showHome(resumable = false)
        }
    }

    // ---------- Cursor ----------

    private fun showCursorIfEnabled() {
        cursor.visibility = if (store.cursorOn) View.VISIBLE else View.GONE
        wakeCursor()
    }

    private fun wakeCursor() {
        handler.removeCallbacks(fadeCursor)
        cursor.animate().alpha(1f).setDuration(80).start()
        handler.postDelayed(fadeCursor, 2500)
    }

    private fun placeCursor() {
        cursor.translationX = cx - dp(22)
        cursor.translationY = cy - dp(22)
    }

    private fun moveCursor(code: Int, repeat: Int) {
        val now = SystemClock.uptimeMillis()
        speed = if (repeat > 0 && now - lastMove < 250) (speed * 1.18f).coerceAtMost(MAX_SPEED) else BASE_SPEED
        lastMove = now
        val step = dpf(speed)
        val w = root.width.toFloat()
        val h = root.height.toFloat()
        val edge = 2f
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (cy <= edge) wheel(3f, 0f) else cy -= step
            KeyEvent.KEYCODE_DPAD_DOWN -> if (cy >= h - edge) wheel(-3f, 0f) else cy += step
            KeyEvent.KEYCODE_DPAD_LEFT -> if (cx <= edge) wheel(0f, -3f) else cx -= step
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (cx >= w - edge) wheel(0f, 3f) else cx += step
        }
        cx = cx.coerceIn(0f, w)
        cy = cy.coerceIn(0f, h)
        placeCursor()
        wakeCursor()
        mouse(MotionEvent.ACTION_HOVER_MOVE)
    }

    /** Sends a mouse event at the cursor. Hover shows video controls and menus; scroll works inside any panel. */
    private fun mouse(action: Int, vScroll: Float = 0f, hScroll: Float = 0f) {
        val props = arrayOf(MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        })
        val coords = arrayOf(MotionEvent.PointerCoords().apply {
            x = cx
            y = cy
            if (vScroll != 0f) setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll)
            if (hScroll != 0f) setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll)
        })
        val t = SystemClock.uptimeMillis()
        val ev = MotionEvent.obtain(t, t, action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        web.dispatchGenericMotionEvent(ev)
        ev.recycle()
    }

    private fun wheel(v: Float, h: Float) {
        wakeCursor()
        mouse(MotionEvent.ACTION_SCROLL, v, h)
    }

    private fun click() {
        cursor.pulse()
        wakeCursor()
        val t = SystemClock.uptimeMillis()
        val downEv = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, cx, cy, 0)
        val upEv = MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, cx, cy, 0)
        downEv.source = InputDevice.SOURCE_TOUCHSCREEN
        upEv.source = InputDevice.SOURCE_TOUCHSCREEN
        web.dispatchTouchEvent(downEv)
        web.dispatchTouchEvent(upEv)
        downEv.recycle()
        upEv.recycle()
        // If a text box got focus, bring up the keyboard.
        handler.postDelayed({
            web.evaluateJavascript(
                "(function(){var a=document.activeElement;return !!a&&(a.tagName=='INPUT'||a.tagName=='TEXTAREA'||a.isContentEditable)})()"
            ) { r ->
                if (r == "true") {
                    web.requestFocus()
                    (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(web, 0)
                }
            }
        }, 180)
    }

    // ---------- Video ----------

    private fun togglePlay() {
        js("(function(){var v=document.querySelector('video');if(!v)return '';if(v.paused){v.play();return 'Playing'}v.pause();return 'Paused'})()") { r ->
            r.trim('"').takeIf { it.isNotEmpty() && it != "null" }?.let { hud(it) }
        }
    }

    private fun seek(seconds: Int) {
        js("(function(){var v=document.querySelector('video');if(!v)return '';v.currentTime=Math.max(0,v.currentTime+($seconds));return 'ok'})()") { r ->
            if (r.contains("ok")) hud(if (seconds > 0) "+$seconds s" else "$seconds s")
        }
    }

    private fun js(script: String, cb: ((String) -> Unit)? = null) {
        web.evaluateJavascript(script) { r -> cb?.invoke(r ?: "") }
    }

    // ---------- HUD ----------

    fun hud(msg: String) {
        hudView.text = msg
        handler.removeCallbacks(hideHud)
        hudView.animate().cancel()
        hudView.translationY = if (hudView.alpha == 0f) dpf(12f) else hudView.translationY
        hudView.animate().alpha(1f).translationY(0f).setDuration(200).start()
        handler.postDelayed(hideHud, 1800)
    }

    // ---------- Lifecycle ----------

    override fun onPause() {
        super.onPause()
        web.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        web.destroy()
        super.onDestroy()
    }

    private fun dp(v: Int) = Ui.dp(this, v)
    private fun dpf(v: Float) = Ui.dpf(this, v)
    private fun match() = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

    companion object {
        private const val BASE_SPEED = 7f
        private const val MAX_SPEED = 38f
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 12; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
