package com.aldo.atriumstream

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Shared look: colors, type, shapes. */
object Ui {
    val ACCENT: Int = Color.parseColor("#8C9EFF")
    val TEXT_DIM: Int = Color.parseColor("#99FFFFFF")
    const val DIALOG = android.R.style.Theme_DeviceDefault_Dialog_Alert

    lateinit var light: Typeface
    lateinit var thin: Typeface
    lateinit var regular: Typeface
    lateinit var medium: Typeface
    lateinit var semibold: Typeface

    fun loadFonts(ctx: Context) {
        if (::regular.isInitialized) return
        fun f(name: String): Typeface = try {
            Typeface.createFromAsset(ctx.assets, "fonts/$name")
        } catch (e: Exception) {
            Typeface.DEFAULT
        }
        thin = f("InterDisplay-ExtraLight.otf")
        light = f("InterDisplay-Light.otf")
        regular = f("Inter-Regular.otf")
        medium = f("Inter-Medium.otf")
        semibold = f("InterDisplay-SemiBold.otf")
    }

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()
    fun dpf(ctx: Context, v: Float): Float = v * ctx.resources.displayMetrics.density

    fun rounded(color: Int, radius: Float, strokeW: Int = 0, strokeColor: Int = 0) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
            if (strokeW > 0) setStroke(strokeW, strokeColor)
        }

    /** Text field background: soft glass, bright outline when focused. */
    fun pill(ctx: Context): StateListDrawable {
        val r = dpf(ctx, 30f)
        return StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                rounded(Color.parseColor("#2EFFFFFF"), r, dp(ctx, 2), Color.WHITE)
            )
            addState(IntArray(0), rounded(Color.parseColor("#17FFFFFF"), r, dp(ctx, 1), Color.parseColor("#14FFFFFF")))
        }
    }

    private val palette = listOf(
        "#5B5FEF" to "#9B5DE5",
        "#FF5F6D" to "#FFC371",
        "#11998E" to "#38EF7D",
        "#2193B0" to "#6DD5ED",
        "#EE0979" to "#FF6A00",
        "#8E2DE2" to "#4A00E0",
        "#F7971E" to "#FFD200",
        "#1D2B64" to "#5C7BD9",
        "#C33764" to "#1D2671",
        "#00B09B" to "#96C93D",
        "#3A3D4D" to "#16171D",
    )

    fun gradientFor(key: String?): IntArray {
        val p = palette[Math.floorMod((key ?: "").hashCode(), palette.size)]
        return intArrayOf(Color.parseColor(p.first), Color.parseColor(p.second))
    }
}

data class Site(val name: String, val url: String)

/** Pinned sites, recent sites and settings, kept on the TV. */
class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("atrium_stream", Context.MODE_PRIVATE)

    fun pinned(): MutableList<Site> = read("pinned")
    fun savePinned(list: List<Site>) = write("pinned", list)
    fun recent(): MutableList<Site> = read("recent")
    fun saveRecent(list: List<Site>) = write("recent", list)

    fun pushRecent(site: Site) {
        val key = Urls.key(site.url)
        val list = recent().filterNot { Urls.key(it.url) == key }.toMutableList()
        list.add(0, site)
        saveRecent(list.take(14))
    }

    fun isPinned(url: String): Boolean = pinned().any { Urls.key(it.url) == Urls.key(url) }

    var desktopSite: Boolean
        get() = p.getBoolean("desktop", true)
        set(v) = p.edit().putBoolean("desktop", v).apply()

    var cursorOn: Boolean
        get() = p.getBoolean("cursor", true)
        set(v) = p.edit().putBoolean("cursor", v).apply()

    private fun read(k: String): MutableList<Site> {
        val out = mutableListOf<Site>()
        try {
            val a = JSONArray(p.getString(k, "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Site(o.getString("n"), o.getString("u")))
            }
        } catch (e: Exception) {
            // Corrupt data: start fresh.
        }
        return out
    }

    private fun write(k: String, list: List<Site>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("n", it.name).put("u", it.url)) }
        p.edit().putString(k, a.toString()).apply()
    }
}

object Urls {
    private val ip = Regex("^(\\d{1,3}\\.){3}\\d{1,3}(:\\d+)?(/.*)?$")

    /** Turns whatever was typed into a URL. Local IPs get http, words become a search. */
    fun normalize(input: String?): String? {
        val t = input?.trim().orEmpty()
        if (t.isEmpty()) return null
        return when {
            t.startsWith("http://", true) || t.startsWith("https://", true) -> t
            ip.matches(t) || t.startsWith("localhost") -> "http://$t"
            t.contains('.') && !t.contains(' ') -> "https://$t"
            else -> "https://duckduckgo.com/?q=" + Uri.encode(t)
        }
    }

    /** Host plus port, used to match a site across pages. */
    fun key(url: String?): String? {
        val u = url?.let { Uri.parse(it) } ?: return null
        val h = u.host ?: return null
        return if (u.port > 0) "$h:${u.port}" else h
    }

    fun prettyName(url: String): String {
        val u = Uri.parse(url)
        val h = u.host ?: return url
        if (ip.matches(h) || h == "localhost") return if (u.port > 0) "$h:${u.port}" else h
        val parts = h.removePrefix("www.").split('.')
        val core = if (parts.size >= 2) parts[parts.size - 2] else parts[0]
        return core.replaceFirstChar { it.uppercase() }
    }

    fun display(url: String?): String =
        url?.removePrefix("https://")?.removePrefix("http://")?.removePrefix("www.")?.trimEnd('/') ?: ""
}

/** Site icons: from pages you visit, apple-touch-icon, or Google's favicon service. Cached on disk. */
object Favicons {
    private const val MIN_ICON = 96
    private val mem = HashMap<String, Bitmap>()
    private val missing = HashSet<String>()
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    private fun file(ctx: Context, key: String) =
        File(ctx.cacheDir, "icon_" + key.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".png")

    fun save(ctx: Context, url: String, bmp: Bitmap) {
        val k = Urls.key(url) ?: return
        val existing = mem[k]
        if (bmp.width < MIN_ICON || (existing != null && existing.width >= bmp.width)) return
        mem[k] = bmp
        missing.remove(k)
        val f = file(ctx.applicationContext, k)
        pool.execute {
            try {
                FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } catch (e: Exception) {
            }
        }
    }

    fun load(ctx: Context, url: String, cb: (Bitmap) -> Unit) {
        val k = Urls.key(url) ?: return
        mem[k]?.let { cb(it); return }
        if (k in missing) return
        val app = ctx.applicationContext
        val u = Uri.parse(url)
        pool.execute {
            val f = file(app, k)
            var bmp: Bitmap? = if (f.exists()) BitmapFactory.decodeFile(f.path) else null
            if (bmp == null) {
                // Largest sources first. Anything under MIN_ICON px would look soft on a big screen,
                // so the tile shows a crisp letter instead.
                val candidates = listOf(
                    "${u.scheme}://$k/apple-touch-icon.png",
                    "${u.scheme}://$k/apple-touch-icon-precomposed.png",
                    "https://www.google.com/s2/favicons?sz=256&domain=${u.host}",
                )
                for (c in candidates) {
                    bmp = fetch(c)?.takeIf { it.width >= MIN_ICON }
                    if (bmp != null) break
                }
                bmp?.let { b ->
                    try {
                        FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    } catch (e: Exception) {
                    }
                }
            }
            val result = bmp
            main.post {
                if (result != null) {
                    mem[k] = result
                    cb(result)
                } else {
                    missing.add(k)
                }
            }
        }
    }

    private fun fetch(s: String): Bitmap? = try {
        val c = URL(s).openConnection() as HttpURLConnection
        c.connectTimeout = 4000
        c.readTimeout = 4000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Mozilla/5.0")
        val b = if (c.responseCode == 200) c.inputStream.use { BitmapFactory.decodeStream(it) } else null
        c.disconnect()
        b
    } catch (e: Exception) {
        null
    }
}

/** Soft glass ring pointer, like iPadOS. The click point is the center. */
class CursorView(ctx: Context) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#59FFFFFF") }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * d
        color = Color.WHITE
        setShadowLayer(6f * d, 0f, 1f * d, Color.parseColor("#99000000"))
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onDraw(c: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val r = 12f * d
        c.drawCircle(x, y, r, fill)
        c.drawCircle(x, y, r, ring)
        c.drawCircle(x, y, 2.5f * d, dot)
    }

    fun pulse() {
        animate().scaleX(0.7f).scaleY(0.7f).setDuration(80).withEndAction {
            animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }.start()
    }
}
