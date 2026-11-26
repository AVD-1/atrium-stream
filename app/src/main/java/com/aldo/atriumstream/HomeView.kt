package com.aldo.atriumstream

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

/** One site card: gradient tile with the site's icon, name underneath. Lifts and glows on focus. */
@SuppressLint("ViewConstructor")
class TileView(ctx: Context, name: String, url: String?, subtitle: String? = null) : LinearLayout(ctx) {
    private val card = FrameLayout(ctx)
    private val label = TextView(ctx)
    private val sub = TextView(ctx)

    init {
        orientation = VERTICAL
        isFocusable = true
        isClickable = true
        clipChildren = false
        clipToPadding = false
        val w = Ui.dp(ctx, 232)
        val h = Ui.dp(ctx, 130)
        val r = Ui.dpf(ctx, 20f)
        val ring = Ui.rounded(Color.TRANSPARENT, r, Ui.dp(ctx, 3), Color.WHITE)

        if (url == null) {
            // "Add" tile
            card.background = GradientDrawable().apply {
                setColor(Color.parseColor("#12FFFFFF"))
                cornerRadius = r
                setStroke(Ui.dp(ctx, 2), Color.parseColor("#40FFFFFF"), Ui.dpf(ctx, 10f), Ui.dpf(ctx, 7f))
            }
            card.addView(ImageView(ctx).apply {
                setImageResource(R.drawable.ic_add)
                imageTintList = ColorStateList.valueOf(Color.WHITE)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, FrameLayout.LayoutParams(Ui.dp(ctx, 44), Ui.dp(ctx, 44), Gravity.CENTER))
        } else {
            card.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, Ui.gradientFor(Urls.key(url))).apply {
                cornerRadius = r
            }
            val initial = TextView(ctx).apply {
                text = name.trim().firstOrNull()?.uppercase() ?: "?"
                setTextColor(Color.WHITE)
                textSize = 54f
                typeface = Ui.semibold
                gravity = Gravity.CENTER
            }
            card.addView(initial, FrameLayout.LayoutParams(MATCH, MATCH))

            val badge = FrameLayout(ctx).apply {
                background = Ui.rounded(Color.WHITE, Ui.dpf(ctx, 20f))
                elevation = Ui.dpf(ctx, 6f)
                visibility = View.GONE
            }
            val icon = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            badge.addView(icon, FrameLayout.LayoutParams(Ui.dp(ctx, 50), Ui.dp(ctx, 50), Gravity.CENTER))
            card.addView(badge, FrameLayout.LayoutParams(Ui.dp(ctx, 78), Ui.dp(ctx, 78), Gravity.CENTER))

            Favicons.load(ctx, url) { bmp ->
                icon.setImageBitmap(bmp)
                badge.visibility = View.VISIBLE
                initial.visibility = View.GONE
            }
        }

        // Glass sheen across the top half
        card.addView(View(ctx).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#2EFFFFFF"), Color.parseColor("#00FFFFFF"))
            ).apply { cornerRadius = r }
        }, FrameLayout.LayoutParams(MATCH, h / 2, Gravity.TOP))
        card.clipToOutline = true
        addView(card, LayoutParams(w, h))

        label.apply {
            text = name
            setTextColor(Ui.TEXT_DIM)
            textSize = 16f
            typeface = Ui.medium
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(ctx, 14), 0, 0)
        }
        addView(label, LayoutParams(w, WRAP))
        if (subtitle != null) {
            sub.apply {
                text = subtitle
                setTextColor(Color.parseColor("#59FFFFFF"))
                textSize = 12f
                typeface = Ui.regular
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
            }
            addView(sub, LayoutParams(w, WRAP))
        }

        setOnFocusChangeListener { _, f ->
            val s = if (f) 1.1f else 1f
            card.animate().scaleX(s).scaleY(s)
                .translationZ(if (f) Ui.dpf(ctx, 24f) else 0f)
                .setDuration(220).setInterpolator(DecelerateInterpolator(2f)).start()
            label.animate().translationY(if (f) Ui.dpf(ctx, 8f) else 0f).setDuration(220).start()
            sub.animate().translationY(if (f) Ui.dpf(ctx, 8f) else 0f).setDuration(220).start()
            label.setTextColor(if (f) Color.WHITE else Ui.TEXT_DIM)
            card.foreground = if (f) ring else null
        }
    }
}

/** The Atrium Stream home screen. */
@SuppressLint("ViewConstructor")
class HomeView(private val act: MainActivity) : FrameLayout(act) {
    private val store get() = act.store
    private val greeting = TextView(act)
    private val clock = TextView(act)
    private val date = TextView(act)
    val search = EditText(act)
    private val pinnedRow = row()
    private val recentRow = row()
    private val recentTitle = sectionTitle("Recent")
    private val recentScroller = scroller(recentRow)
    private val tick = object : Runnable {
        override fun run() {
            updateClock()
            postDelayed(this, 20_000)
        }
    }

    init {
        // 1920x1080 grain-dithered image: maps 1:1 to the TV's UI pixels, no gradient banding
        setBackgroundResource(R.drawable.backdrop)
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(72), dp(44), dp(72), dp(40))
            clipChildren = false
            clipToPadding = false
        }

        // Header: wordmark + greeting on the left, clock on the right
        val header = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        val left = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        left.addView(TextView(act).apply {
            text = "ATRIUM  STREAM"
            setTextColor(Ui.ACCENT)
            textSize = 13f
            typeface = Ui.medium
            letterSpacing = 0.32f
        })
        greeting.apply { setTextColor(Color.WHITE); textSize = 42f; typeface = Ui.light; setPadding(0, dp(6), 0, 0) }
        left.addView(greeting)
        header.addView(left, LinearLayout.LayoutParams(0, WRAP, 1f))
        val right = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        clock.apply { setTextColor(Color.WHITE); textSize = 42f; typeface = Ui.thin }
        date.apply { setTextColor(Ui.TEXT_DIM); textSize = 15f; typeface = Ui.regular }
        right.addView(clock)
        right.addView(date)
        header.addView(right)
        col.addView(header)

        // Search / address pill
        search.apply {
            hint = "Search or enter an address"
            setHintTextColor(Color.parseColor("#80FFFFFF"))
            setTextColor(Color.WHITE)
            textSize = 19f
            typeface = Ui.regular
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = Ui.pill(act)
            setPadding(dp(24), 0, dp(24), 0)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawablePadding = dp(14)
            compoundDrawableTintList = ColorStateList.valueOf(Color.parseColor("#B3FFFFFF"))
            setOnEditorActionListener { _, _, _ ->
                val t = text.toString()
                setText("")
                act.openInput(t)
                true
            }
        }
        col.addView(search, LinearLayout.LayoutParams(MATCH, dp(60)).apply { topMargin = dp(30) })

        col.addView(sectionTitle("Pinned"))
        col.addView(scroller(pinnedRow))
        col.addView(recentTitle)
        col.addView(recentScroller)

        col.addView(TextView(act).apply {
            text = "On a page:  OK clicks  •  edges scroll  •  hold Back for controls  •  long-press a tile for options"
            setTextColor(Color.parseColor("#4DFFFFFF"))
            textSize = 13f
            typeface = Ui.regular
            setPadding(0, dp(18), 0, 0)
        })

        addView(ScrollView(act).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            clipChildren = false
            addView(col)
        }, LayoutParams(MATCH, MATCH))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(tick)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    fun refresh() {
        pinnedRow.removeAllViews()
        val pinned = store.pinned()
        pinned.forEachIndexed { i, s -> pinnedRow.addView(TileView(act, s.name, s.url).also { wire(it, s, i) }, tileLp()) }
        pinnedRow.addView(TileView(act, "Add site", null).apply {
            setOnClickListener { addDialog() }
        }, tileLp())

        recentRow.removeAllViews()
        val recent = store.recent()
        val vis = if (recent.isEmpty()) View.GONE else View.VISIBLE
        recentTitle.visibility = vis
        recentScroller.visibility = vis
        recent.forEachIndexed { i, s ->
            val subtitle = if (i == 0) "Continue" else Urls.display(s.url).substringBefore('/')
            recentRow.addView(TileView(act, s.name, s.url, subtitle).also { wire(it, s, -1) }, tileLp())
        }
        updateClock()
    }

    fun focusDefault() {
        val target: View = when {
            store.pinned().isNotEmpty() -> pinnedRow.getChildAt(0)
            store.recent().isNotEmpty() -> recentRow.getChildAt(0)
            else -> search
        }
        target.requestFocus()
    }

    private fun wire(tile: TileView, s: Site, pinIndex: Int) {
        tile.setOnClickListener { act.openSite(s.url) }
        tile.setOnLongClickListener {
            if (pinIndex >= 0) pinnedOptions(s, pinIndex) else recentOptions(s)
            true
        }
    }

    // ---------- Tile menus ----------

    private fun pinnedOptions(s: Site, i: Int) {
        val items = arrayOf("Open", "Rename", "Move left", "Move right", "Remove from Home")
        AlertDialog.Builder(act, Ui.DIALOG).setTitle(s.name).setItems(items) { _, which ->
            val list = store.pinned()
            when (which) {
                0 -> act.openSite(s.url)
                1 -> ask("Rename", s.name, null) { name, _ ->
                    if (name.isNotEmpty() && i < list.size) {
                        list[i] = Site(name, s.url); store.savePinned(list); refreshKeepFocus(pinnedRow, i)
                    }
                }
                2 -> if (i > 0) { list.add(i - 1, list.removeAt(i)); store.savePinned(list); refreshKeepFocus(pinnedRow, i - 1) }
                3 -> if (i < list.size - 1) { list.add(i + 1, list.removeAt(i)); store.savePinned(list); refreshKeepFocus(pinnedRow, i + 1) }
                4 -> { if (i < list.size) list.removeAt(i); store.savePinned(list); refreshKeepFocus(pinnedRow, maxOf(0, i - 1)) }
            }
        }.show()
    }

    private fun recentOptions(s: Site) {
        val items = arrayOf("Open", "Pin to Home", "Remove from Recent", "Clear all recent")
        AlertDialog.Builder(act, Ui.DIALOG).setTitle(s.name).setItems(items) { _, which ->
            when (which) {
                0 -> act.openSite(s.url)
                1 -> {
                    if (!store.isPinned(s.url)) store.savePinned(store.pinned().apply { add(Site(s.name, s.url)) })
                    act.hud("Pinned to Home")
                    refreshKeepFocus(pinnedRow, store.pinned().size - 1)
                }
                2 -> { store.saveRecent(store.recent().filterNot { it.url == s.url }); refreshKeepFocus(recentRow, 0) }
                3 -> { store.saveRecent(emptyList()); refresh(); focusDefault() }
            }
        }.show()
    }

    private fun addDialog() {
        ask("Add to Home", "", "") { name, address ->
            val url = Urls.normalize(address)
            if (url != null) {
                val list = store.pinned()
                list.add(Site(name.ifEmpty { Urls.prettyName(url) }, url))
                store.savePinned(list)
                refreshKeepFocus(pinnedRow, list.size - 1)
            }
        }
    }

    private fun refreshKeepFocus(row: LinearLayout, index: Int) {
        refresh()
        (row.getChildAt(index) ?: row.getChildAt(0))?.requestFocus()
    }

    private fun ask(title: String, nameInit: String, urlInit: String?, onOk: (String, String?) -> Unit) {
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        val n = field("Name", nameInit)
        box.addView(n)
        val u = urlInit?.let { field("Address, e.g. 192.168.1.20:8096 or youtube.com", it).also { f -> box.addView(f) } }
        AlertDialog.Builder(act, Ui.DIALOG).setTitle(title).setView(box)
            .setPositiveButton("Save") { _, _ -> onOk(n.text.toString().trim(), u?.text?.toString()?.trim()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun field(hintText: String, value: String) = EditText(act).apply {
        hint = hintText
        setText(value)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
    }

    // ---------- Pieces ----------

    private fun updateClock() {
        val now = Date()
        clock.text = DateFormat.getTimeFormat(act).format(now)
        date.text = SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(now)
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        greeting.text = when (h) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            else -> "Good evening"
        }
    }

    private fun sectionTitle(t: String) = TextView(act).apply {
        text = t
        setTextColor(Color.parseColor("#E6FFFFFF"))
        textSize = 21f
        typeface = Ui.semibold
        setPadding(dp(4), dp(30), 0, 0)
    }

    private fun row() = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL
        clipChildren = false
        clipToPadding = false
    }

    private fun scroller(r: LinearLayout) = HorizontalScrollView(act).apply {
        isHorizontalScrollBarEnabled = false
        clipChildren = false
        clipToPadding = false
        setPadding(dp(14), dp(22), dp(14), dp(12))
        addView(r)
    }

    private fun tileLp() = LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(30) }

    private fun dp(v: Int) = Ui.dp(act, v)
}
