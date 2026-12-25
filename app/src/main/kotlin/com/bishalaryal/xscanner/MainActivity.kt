package com.bishalaryal.xscanner

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.*
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : Activity() {
    companion object { const val VERSION = "0.1.6"; const val REQ_IMPORT = 41 }

    // design tokens: solid flat, no gradients
    private var themeMode = "System" // System | Light | Dark, persisted
    private val dark: Boolean get() = when (themeMode) {
        "Dark" -> true; "Light" -> false
        else -> (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    }
    private val BG get() = Color.parseColor(if (dark) "#101418" else "#F6F7FB")
    private val CARD get() = Color.parseColor(if (dark) "#1B2129" else "#FFFFFF")
    private val BORDER get() = Color.parseColor(if (dark) "#2E3742" else "#E6E9F2")
    private val INK get() = Color.parseColor(if (dark) "#EEF2F6" else "#1C2430")
    private val MUTED get() = Color.parseColor(if (dark) "#A7B3C0" else "#667085")
    private val TEAL get() = Color.parseColor(if (dark) "#2AA7B4" else "#0E7C86")
    private val TEAL_SOFT get() = Color.parseColor(if (dark) "#173A3F" else "#E0F2F3")
    private val AMBER get() = Color.parseColor(if (dark) "#E3B341" else "#B7791F")
    private val RED get() = Color.parseColor(if (dark) "#FF8A80" else "#B42318")

    private enum class Screen { HOME, SCANNER, EDIT, HISTORY, SETTINGS }
    private var screen = Screen.HOME
    private val io = Executors.newFixedThreadPool(3)

    private var endpoint: ScannerEndpoint? = null
    private var caps: Caps? = null
    private var status: ScannerStatusInfo? = null
    private val choice = ScanChoice()
    private var banner: String? = null
    private var bannerError = false
    private var busy = false
    private var busyText = ""
    private var scanning = false

    // manual form state
    private var mHost = ""; private var mPort = "443"; private var mScheme = "https"
    private var mPath = "/eSCL"; private var mSelfSigned = false

    // discovery
    private val discovered = mutableListOf<ScannerEndpoint>()
    private var discovering = false
    private var nsd: NsdManager? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val discoveryListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    private var pages = mutableListOf<PageItem>()
    private var selected = 0
    private var updateChecked = false
    private var updateTag = ""; private var updateUrl = ""; private var updateNotes = ""
    private var updateDismissed = false
    private var advancedOpen = false
    private var lastScanFailed = false
    private val scrollPositions = mutableMapOf<Screen, Int>()
    private var activeScroll: ScrollView? = null
    private var renderedScreen: Screen? = null
    private var statusInset = 0   // status-bar height px, from WindowInsets
    private var navInset = 0      // navigation-bar height px, from WindowInsets

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        pages = Store.loadSession(this)
        loadSaved()
        render()
        endpoint?.let { connect(it, silent = true) }  // remember last printer
        if (!updateChecked) { updateChecked = true; checkUpdate(manual = false) }
    }
    override fun onDestroy() { stopDiscovery(); super.onDestroy() }
    override fun onBackPressed() {
        if (screen != Screen.HOME) { screen = Screen.HOME; render() } else super.onBackPressed()
    }

    // ---------- small UI helpers ----------
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun roundBg(color: Int, radius: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color); cornerRadius = dp(radius).toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }
    private fun tv(text: String, size: Float = 14f, color: Int = INK, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text; textSize = (size - 1.5f).coerceAtLeast(10.5f); setTextColor(color)
            typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
            if (bold) paint.isFakeBoldText = false
            setLineSpacing(0f, 1.15f)
        }
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundBg(CARD, 16, BORDER)
        setPadding(dp(13), dp(12), dp(13), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }
    private fun btn(text: String, primary: Boolean = true, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text; textSize = 13.5f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); isAllCaps = false
            setTextColor(if (primary) Color.WHITE else TEAL)
            background = roundBg(if (primary) TEAL else TEAL_SOFT, 22)
            minHeight = dp(44); stateListAnimator = null
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener { pressAnim(this); onClick() }
        }
    private fun bigBtn(text: String, onClick: () -> Unit): Button =
        btn(text, true, onClick).apply {
            textSize = 17f; minHeight = dp(58)
            setPadding(dp(10), dp(12), dp(10), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
    private fun pressAnim(v: View) {
        v.animate().scaleX(0.98f).scaleY(0.98f).setDuration(90).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }.start()
    }
    private fun chipRow(options: List<String>, selectedValue: String, onPick: (String) -> Unit): View {
        // Chips wrap onto the next line instead of scrolling sideways, so no
        // option (e.g. "Max area") is ever half-clipped at the card edge.
        val avail = resources.displayMetrics.widthPixels - dp(64)  // page + card padding
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        var row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        wrap.addView(row)
        var rowWidth = 0
        options.forEach { opt ->
            val sel = opt == selectedValue
            val chip = TextView(this).apply {
                text = opt; textSize = 12f; gravity = Gravity.CENTER
                setTextColor(if (sel) Color.WHITE else INK)
                if (sel) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = roundBg(if (sel) TEAL else CARD, 18, if (sel) null else BORDER)
                setPadding(dp(11), dp(6), dp(11), dp(6)); minHeight = dp(34)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8); bottomMargin = dp(8) }
                setOnClickListener { pressAnim(this); onPick(opt) }
            }
            chip.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val w = chip.measuredWidth + dp(8)
            if (rowWidth > 0 && rowWidth + w > avail) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                wrap.addView(row); rowWidth = 0
            }
            row.addView(chip); rowWidth += w
        }
        return wrap
    }
    private fun field(label: String, value: String, hint: String, numeric: Boolean = false,
                      onChange: (String) -> Unit): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(tv(label, 12f, MUTED, true))
        val et = EditText(this).apply {
            setText(value); this.hint = hint; textSize = 13.5f; setTextColor(INK)
            background = roundBg(CARD, 12, BORDER)
            setPadding(dp(10), dp(8), dp(10), dp(8)); minHeight = dp(44)
            if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(10) }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: "") }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        wrap.addView(et); return wrap
    }
    private fun toggleRow(label: String, sub: String, value: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(tv(label, 14f, INK, true))
        if (sub.isNotEmpty()) texts.addView(tv(sub, 12f, MUTED))
        val sw = Switch(this).apply {
            isChecked = value
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
        row.addView(texts); row.addView(sw); return row
    }
    private fun header(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(14))
        }
        val tile = TextView(this).apply {
            text = "X"; textSize = 16f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = roundBg(TEAL, 12)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(tv("Xscanner", 18f, INK, true))
        texts.addView(tv("Network scanner for mobile", 12f, MUTED))
        val pill = TextView(this).apply {
            text = "v$VERSION"; textSize = 11f; setTextColor(TEAL); gravity = Gravity.CENTER
            background = roundBg(TEAL_SOFT, 12); setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        row.addView(tile); row.addView(texts); row.addView(pill); return row
    }
    private fun bannerView(): View? {
        val b = banner ?: return null
        return TextView(this).apply {
            text = b; textSize = 12f
            setTextColor(if (bannerError) RED else TEAL)
            background = roundBg(if (bannerError) Color.parseColor(if (dark) "#3A1D1A" else "#FEF3F2") else TEAL_SOFT, 14)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener { banner = null; render() }
        }
    }
    private fun showBanner(msg: String, error: Boolean = false) {
        banner = msg; bannerError = error; render()
    }
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    // ---------- shell ----------
    private fun render() {
        // Preserve scroll: remember where the outgoing screen was scrolled to,
        // so chip/toggle/theme clicks (which re-render) never jump to top.
        val prevScreen = renderedScreen
        activeScroll?.let { sv -> prevScreen?.let { scrollPositions[it] = sv.scrollY } }
        val sameScreen = prevScreen == screen
        saveSaved()
        val root = FrameLayout(this).apply { setBackgroundColor(BG) }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setOnScrollChangeListener { _, _, y, _, _ -> scrollPositions[screen] = y }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // top clears the status bar, bottom (96dp + nav inset) clears the
            // floating bottom nav so the Scan button is never under it
            setPadding(dp(14), dp(12) + statusInset, dp(14), dp(88) + navInset)
        }
        col.addView(header())
        bannerView()?.let { col.addView(it) }
        if (updateTag.isNotEmpty() && !updateDismissed) col.addView(updateCard())
        if (busy) col.addView(card().apply {
            addView(ProgressBar(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { gravity = Gravity.CENTER_HORIZONTAL }
            })
            addView(tv(busyText, 14f, MUTED).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) })
            if (scanning) addView(btn("Cancel scan", false) {
                Escl.cancelRequested = true; busyText = "Cancelling…"; render()
            })
        })
        when (screen) {
            Screen.HOME -> home(col)
            Screen.SCANNER -> scannerScreen(col)
            Screen.EDIT -> editScreen(col)
            Screen.HISTORY -> historyScreen(col)
            Screen.SETTINGS -> settingsScreen(col)
        }
        scroll.addView(col)
        root.addView(scroll)
        val nav = bottomNav()
        root.addView(nav)
        root.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int; val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(
                    WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                top = bars.top; bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            if (top != statusInset || bottom != navInset) {
                statusInset = top; navInset = bottom
                col.setPadding(dp(14), dp(12) + statusInset, dp(14), dp(88) + navInset)
                (nav.layoutParams as FrameLayout.LayoutParams).bottomMargin = dp(12) + navInset
                nav.requestLayout()
            }
            insets
        }
        setContentView(root)
        root.requestApplyInsets()
        activeScroll = scroll; renderedScreen = screen
        val restoreY = scrollPositions[screen] ?: 0
        if (restoreY > 0) {
            // Restore after layout so content height is known; double-post
            // covers banner/update-card height changes in the same frame.
            scroll.post { scroll.scrollTo(0, restoreY)
                scroll.post { if (scroll.scrollY != restoreY) scroll.scrollTo(0, restoreY) } }
        }
        if (!sameScreen) {
            col.alpha = 0f; col.translationY = dp(8).toFloat()
            col.animate().alpha(1f).translationY(0f).setDuration(220).start()
        }
    }
    private fun updateCard(): View = card().apply {
        addView(tv("Update available: v$updateTag", 15f, INK, true))
        addView(tv("You have v$VERSION. What's new:", 12f, MUTED))
        val notes = updateNotes.lineSequence()
            .map { it.trim().trimStart('#', '-', '*', ' ') }.filter { it.isNotEmpty() }
            .joinToString("\n") { "• $it" }.ifBlank { "• Bug fixes and improvements" }
        addView(ScrollView(this@MainActivity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(110))
            addView(tv(notes, 13f, MUTED))
        })
        addView(btn("Download & install update") { downloadUpdate(updateUrl) })
        addView(btn("Later", false) { updateDismissed = true; render() })
    }
    private fun bottomNav(): View {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundBg(CARD, 32, BORDER)
            elevation = dp(8).toFloat()
            setPadding(dp(8), dp(6), dp(8), dp(6))
            minimumHeight = dp(56)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM
            ).apply { leftMargin = dp(12); rightMargin = dp(12); bottomMargin = dp(12) + navInset }
        }
        val items = listOf(
            Triple(Screen.HOME, R.drawable.ic_home, "Home"),
            Triple(Screen.SCANNER, R.drawable.ic_scanner, "Scanner"),
            Triple(Screen.EDIT, R.drawable.ic_pages, "Pages"),
            Triple(Screen.HISTORY, R.drawable.ic_history, "History"),
            Triple(Screen.SETTINGS, R.drawable.ic_settings, "Settings")
        )
        items.forEach { (scr, icon, label) ->
            val sel = screen == scr
            // Equal-weight outer cell; the selected pill is an inner container
            // inset by 4dp so it can never overflow the nav or clip the label.
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener { pressAnim(this); screen = scr; render() }
            }
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = if (sel) roundBg(TEAL_SOFT, 24) else null
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                ).apply { leftMargin = dp(4); rightMargin = dp(4); topMargin = dp(2); bottomMargin = dp(2) }
            }
            pill.addView(ImageView(this).apply {
                setImageResource(icon)
                setColorFilter(if (sel) TEAL else MUTED)
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
            })
            pill.addView(tv(label, 11f, if (sel) TEAL else MUTED, sel).apply {
                gravity = Gravity.CENTER
                setSingleLine(true)
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { gravity = Gravity.CENTER_HORIZONTAL }
            })
            cell.addView(pill)
            nav.addView(cell)
        }
        return nav
    }

    private fun saveSaved() {
        val e = getSharedPreferences("xscanner", MODE_PRIVATE).edit()
        endpoint?.let { e.putString("host", it.host).putInt("port", it.port)
            .putString("scheme", it.scheme).putString("path", it.path)
            .putString("name", it.name).putBoolean("selfSigned", it.allowSelfSigned) }
        e.putString("theme", themeMode)
        e.putString("source", choice.source).putInt("dpi", choice.dpi)
            .putString("color", choice.colorMode).putString("format", choice.format)
            .putString("page", choice.pageName).putInt("w", choice.width300)
            .putInt("h", choice.height300).putBoolean("duplex", choice.duplex).apply()
    }
    private fun loadSaved() {
        val pr = getSharedPreferences("xscanner", MODE_PRIVATE)
        pr.getString("host", null)?.let { host ->
            endpoint = ScannerEndpoint(pr.getString("name", "Scanner") ?: "Scanner", host,
                pr.getInt("port", 443), pr.getString("scheme", "https") ?: "https",
                pr.getString("path", "/eSCL") ?: "/eSCL", pr.getBoolean("selfSigned", true))
        }
        themeMode = pr.getString("theme", "System") ?: "System"
        choice.source = pr.getString("source", "Flatbed") ?: "Flatbed"
        choice.dpi = pr.getInt("dpi", 300); choice.colorMode = pr.getString("color", "RGB24") ?: "RGB24"
        choice.format = pr.getString("format", "image/jpeg") ?: "image/jpeg"
        choice.pageName = pr.getString("page", "A4") ?: "A4"
        choice.width300 = pr.getInt("w", 2480); choice.height300 = pr.getInt("h", 3508)
        choice.duplex = pr.getBoolean("duplex", false)
    }

    // ---------- Home ----------
    private fun home(col: LinearLayout) {
        col.addView(card().apply {
            val ep = endpoint
            if (ep == null) {
                addView(tv("No scanner connected", 18f, INK, true))
                addView(tv("Set up your printer/scanner once in Settings, then scan here with one tap.",
                    13f, MUTED).apply { setPadding(0, dp(6), 0, 0) })
                addView(bigBtn("Set up scanner") { screen = Screen.SETTINGS; render() })
            } else {
                addView(tv(caps?.makeModel?.ifEmpty { ep.name } ?: ep.name, 18f, INK, true))
                addView(tv(status?.human() ?: "Connected", 13f, MUTED)
                    .apply { setPadding(0, dp(4), 0, 0) })
                addView(tv("${choice.source} · ${choice.dpi} DPI · ${colorLabel(choice.colorMode)} · " +
                    "${choice.pageName} · PDF", 13f, MUTED))
                addView(bigBtn("Scan") { startScan() })
                if (lastScanFailed) addView(btn("Retry scan", false) { startScan() })
                addView(btn("Change source / settings", false) { screen = Screen.SCANNER; render() })
            }
        })
        if (pages.isNotEmpty()) col.addView(card().apply {
            addView(tv("Current document", 15f, INK, true))
            addView(tv("${pages.size} page(s) ready to edit and export.", 13f, MUTED))
            addView(btn("Edit & export pages") { screen = Screen.EDIT; render() })
        })
        val hist = Store.loadHistory(this).take(3)
        col.addView(card().apply {
            addView(tv("Recent documents", 15f, INK, true))
            if (hist.isEmpty()) addView(tv("No documents yet. Your scans will appear here.",
                13f, MUTED).apply { setPadding(0, dp(4), 0, 0) })
            else hist.forEach { h ->
                addView(tv("${h.format} · ${h.pages} page(s) · ${Store.humanTime(h.time)}", 13f, MUTED)
                    .apply { setPadding(0, dp(4), 0, 0) })
            }
            if (hist.isNotEmpty()) addView(btn("View history", false) { screen = Screen.HISTORY; render() })
        })
    }

    // ---------- Scanner ----------
    private fun scannerScreen(col: LinearLayout) {
        val ep = endpoint; val cp = caps
        col.addView(card().apply {
            addView(tv("Printer / scanner", 15f, INK, true))
            if (ep == null) {
                addView(tv("No scanner connected yet.", 13f, MUTED).apply { setPadding(0, dp(4), 0, 0) })
                addView(btn("Set up in Settings") { screen = Screen.SETTINGS; render() })
            } else {
                addView(tv(cp?.makeModel?.ifEmpty { ep.name } ?: ep.name, 16f, INK, true)
                    .apply { setPadding(0, dp(4), 0, 0) })
                addView(tv("${ep.host}:${ep.port} · ${status?.human() ?: "Connected"}", 12f, MUTED))
                addView(btn("Change printer", false) { screen = Screen.SETTINGS; render() })
            }
        })
        if (ep == null || cp == null) return
        col.addView(card().apply {
            addView(tv("Scan from", 15f, INK, true))
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            listOf(Triple("Flatbed", "Flatbed glass", "One page on the glass"),
                   Triple("ADF", "ADF feeder", "Many pages on top")).forEachIndexed { i, (src, title, sub) ->
                val available = cp.sources().contains(src)
                val sel = choice.source == src
                val opt = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    background = roundBg(if (sel) TEAL else CARD, 18, if (sel) null else BORDER)
                    setPadding(dp(8), dp(10), dp(8), dp(10)); minimumHeight = dp(76)
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (i == 0) rightMargin = dp(6) else leftMargin = dp(6)
                    }
                    if (available) setOnClickListener {
                        pressAnim(this); choice.source = src
                        choice.dpi = cp.clampDpi(src, choice.dpi); render()
                    }
                }
                val fg = if (sel) Color.WHITE else if (available) INK else MUTED
                opt.addView(tv(title, 15f, fg, true).apply { gravity = Gravity.CENTER })
                opt.addView(tv(sub, 12f, if (sel) Color.WHITE else MUTED).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(3), 0, 0) })
                if (!available) opt.addView(tv("(not available)", 11f, MUTED).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(3), 0, 0) })
                row.addView(opt)
            }
            addView(row)
            addView(tv("Page size", 12f, MUTED, true).apply { setPadding(0, dp(14), 0, 0) })
            val sizes = pageSizes(cp)
            addView(chipRow(sizes.map { it.first }, choice.pageName) { picked ->
                val z = sizes.first { it.first == picked }
                choice.pageName = z.first; choice.width300 = z.second; choice.height300 = z.third
                render()
            })
            addView(tv("Color mode", 12f, MUTED, true))
            addView(chipRow(cp.colorModes.map { colorLabel(it) }, colorLabel(choice.colorMode)) { picked ->
                choice.colorMode = cp.colorModes.first { colorLabel(it) == picked }; render()
            })
            addView(tv("DPI", 12f, MUTED, true))
            addView(chipRow(cp.resolutionsFor(choice.source).map { it.toString() },
                cp.clampDpi(choice.source, choice.dpi).toString()) {
                choice.dpi = it.toInt(); render()
            })
            addView(tv("Format", 12f, MUTED, true))
            addView(chipRow(cp.imageFormats().map { formatLabel(it) }, formatLabel(choice.format)) { picked ->
                choice.format = cp.imageFormats().first { formatLabel(it) == picked }; render()
            })
            addView(btn(if (advancedOpen) "Hide advanced" else "Advanced", false) {
                advancedOpen = !advancedOpen; render()
            })
            if (advancedOpen) {
                if (cp.duplex && choice.source == "ADF")
                    addView(toggleRow("Duplex (both sides)", "Scanner advertises duplex ADF.",
                        choice.duplex) { choice.duplex = it })
                addView(btn("Refresh status", false) { refreshStatus() })
                status?.problem()?.let { addView(tv(it, 13f, AMBER)) }
            }
            addView(bigBtn("Scan") { startScan() })
            if (lastScanFailed) addView(btn("Retry scan", false) { startScan() })
        })
    }

    // Printer/scanner setup lives in Settings only.
    private fun setupCards(col: LinearLayout) {
        endpoint?.let { ep ->
            col.addView(card().apply {
                addView(tv("Connected printer / scanner", 15f, INK, true))
                addView(tv(caps?.makeModel?.ifEmpty { ep.name } ?: ep.name, 14f, INK)
                    .apply { setPadding(0, dp(4), 0, 0) })
                addView(tv("${ep.scheme}://${ep.host}:${ep.port}${ep.path}", 12f, MUTED))
                status?.let { addView(tv("Status: ${it.human()}", 13f, MUTED)) }
                addView(btn("Refresh status", false) { refreshStatus() })
                addView(btn("Disconnect", false) {
                    endpoint = null; caps = null; status = null; render()
                })
            })
        }
        col.addView(card().apply {
            addView(tv("Find printers / scanners", 16f, INK, true))
            addView(tv("Searching this Wi-Fi for eSCL scanners. One entry per device " +
                "(best connection kept).", 13f, MUTED))
            if (discovering) addView(btn("Stop searching", false) { stopDiscovery(); render() })
            else addView(btn("Search Wi-Fi") { startDiscovery() })
            if (discovered.isEmpty() && !discovering)
                addView(tv("No scanners found yet.", 13f, MUTED).apply { setPadding(0, dp(8), 0, 0) })
            discovered.forEach { ep ->
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundBg(CARD, 14, BORDER)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                    setOnClickListener { pressAnim(this); connect(ep) }
                }
                row.addView(tv(ep.name, 15f, INK, true))
                row.addView(tv("${ep.scheme}://${ep.host}:${ep.port}${ep.path}", 12f, MUTED))
                addView(row)
            }
        })
        col.addView(card().apply {
            addView(tv("Manual connection", 16f, INK, true))
            addView(tv("Use the printer IP from its panel or your router list.", 13f, MUTED)
                .apply { setPadding(0, 0, 0, dp(10)) })
            addView(field("IP address or hostname", mHost, "192.168.1.50") { mHost = it })
            addView(field("Port", mPort, "443", numeric = true) { mPort = it })
            addView(tv("Connection", 12f, MUTED, true))
            addView(chipRow(listOf("https", "http"), mScheme) { mScheme = it; render() })
            addView(field("eSCL path", mPath, "/eSCL") { mPath = it })
            addView(toggleRow("Allow self-signed certificate",
                "Only for your own scanner on your LAN, if https fails.", mSelfSigned) { mSelfSigned = it })
            addView(btn("Connect") {
                if (mHost.isBlank()) { showBanner("Enter the scanner IP address first.", true); return@btn }
                connect(ScannerEndpoint("Scanner", mHost.trim(), mPort.toIntOrNull() ?: 443,
                    mScheme, mPath.ifBlank { "/eSCL" }, mSelfSigned))
            })
        })
    }
    private fun colorLabel(m: String): String = when (m) {
        "RGB24" -> "Color"; "Grayscale8" -> "Grayscale"; "BlackAndWhite1" -> "Black & white"; else -> m
    }
    private fun formatLabel(f: String): String = when (f) {
        "image/jpeg" -> "JPEG"; "image/png" -> "PNG"; "application/pdf" -> "PDF"; else -> f
    }
    private fun pageSizes(cp: Caps): List<Triple<String, Int, Int>> {
        val all = listOf(
            Triple("A4", 2480, 3508), Triple("Letter", 2550, 3300),
            Triple("Legal", 2550, 4200), Triple("A5", 1748, 2480))
        val fits = if (cp.maxWidth300 > 0 && cp.maxHeight300 > 0)
            all.filter { it.second <= cp.maxWidth300 + 60 && it.third <= cp.maxHeight300 + 60 } else all
        val out = (if (fits.isEmpty()) all.take(1) else fits).toMutableList()
        if (cp.maxWidth300 > 0 && cp.maxHeight300 > 0)
            out.add(Triple("Max area", cp.maxWidth300, cp.maxHeight300))
        return out
    }

    private fun connect(ep: ScannerEndpoint, silent: Boolean = false) {
        if (!silent) { busy = true; busyText = "Connecting to ${ep.host}…"; banner = null; render() }
        io.execute {
            try {
                val c = Escl.capabilities(ep)
                val s = try { Escl.status(ep) } catch (_: Exception) { null }
                runOnUiThread {
                    endpoint = ep; caps = c; status = s; busy = false
                    // capability-driven defaults
                    if (!silent) {
                        val adfLoaded = s?.adfState?.contains("Loaded", true) == true
                        choice.source = when {
                            c.hasAdf && adfLoaded -> "ADF"
                            c.hasPlaten -> "Flatbed"
                            else -> c.sources().first()
                        }
                        choice.dpi = c.clampDpi(choice.source, 300)
                        choice.duplex = false
                    } else {
                        if (!c.sources().contains(choice.source)) choice.source = c.sources().first()
                        choice.dpi = c.clampDpi(choice.source, choice.dpi)
                        if (!c.duplex) choice.duplex = false
                    }
                    choice.colorMode = if (c.colorModes.contains("RGB24")) "RGB24" else c.colorModes.first()
                    choice.format = if (c.formats.contains("image/jpeg")) "image/jpeg" else c.imageFormats().first()
                    val sizes = pageSizes(c)
                    val a4 = sizes.firstOrNull { it.first == "A4" } ?: sizes.first()
                    choice.pageName = a4.first; choice.width300 = a4.second; choice.height300 = a4.third
                    if (ep.name == "Scanner" && c.makeModel.isNotEmpty()) ep.name = c.makeModel
                    if (silent) { render(); return@runOnUiThread }
                    screen = Screen.SCANNER
                    showBanner("Connected. ${c.sources().joinToString(" + ")}" +
                        (if (c.duplex) ", duplex" else "") +
                        ", up to ${c.resolutions.maxOrNull() ?: "?"} DPI.")
                }
            } catch (e: Exception) {
                runOnUiThread { busy = false
                    if (silent) showBanner("Last printer ${ep.host} is offline or asleep. " +
                        "Wake it, check Wi-Fi, or set up again in Settings.", true)
                    else showBanner(e.message ?: "Connection failed.", true) }
            }
        }
    }
    private fun refreshStatus() {
        val ep = endpoint ?: return
        io.execute {
            try {
                val s = Escl.status(ep)
                runOnUiThread { status = s; render() }
            } catch (e: Exception) {
                runOnUiThread { showBanner(e.message ?: "Status failed.", true) }
            }
        }
    }
    // Pages "+" tile: scan another page into the SAME document, same printer/settings.
    private fun scanAnotherPage() {
        if (endpoint == null) {
            showBanner("No scanner connected. Set up your printer in Settings first.", true)
            screen = Screen.SETTINGS; render(); return
        }
        val sources = caps?.sources()?.ifEmpty { listOf(choice.source) } ?: listOf(choice.source)
        if (sources.size <= 1) { startScan(); return }
        val labels = sources.map { src ->
            val name = if (src == "ADF") "ADF feeder (pages on top)" else "Flatbed glass (one page)"
            if (src == choice.source) "$name  \u2022  current" else name
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Scan new page from")
            .setMessage("Same printer and settings (${choice.dpi} DPI \u00b7 ${colorLabel(choice.colorMode)} \u00b7 ${choice.pageName}). " +
                "New page(s) are added to this document (${pages.size} page(s) now).")
            .setItems(labels) { _, which ->
                choice.source = sources[which]
                choice.dpi = caps?.clampDpi(choice.source, choice.dpi) ?: choice.dpi
                saveSaved(); startScan()
            }
            .setNegativeButton("Cancel", null).show()
    }
    private fun startScan() {
        val ep = endpoint ?: run {
            showBanner("No scanner connected. Set up your printer in Settings first.", true)
            screen = Screen.SETTINGS; render(); return
        }
        if (choice.dpi >= 600) {
            AlertDialog.Builder(this).setTitle("Very high DPI (${choice.dpi})")
                .setMessage("Files will be huge and scanning slow. 300 DPI is enough for documents and PDF.")
                .setPositiveButton("Scan anyway") { _, _ -> doScan(ep) }
                .setNegativeButton("Use 300 DPI") { _, _ ->
                    choice.dpi = caps?.clampDpi(choice.source, 300) ?: 300; render()
                }.show()
            return
        }
        doScan(ep)
    }
    private fun doScan(ep: ScannerEndpoint) {
        // Refresh status first: catches ADF empty / busy / offline before job.
        busy = true; busyText = "Checking scanner…"; banner = null; render()
        io.execute {
            val fresh = try { Escl.status(ep) } catch (e: Exception) { null }
            runOnUiThread {
                if (fresh != null) status = fresh
                val prob = status?.problem()
                when {
                    fresh == null -> { busy = false; lastScanFailed = true
                        showBanner("Scanner did not answer — it may be offline or asleep. " +
                            "Wake it, check same Wi-Fi, then tap Retry scan.", true) }
                    prob != null && choice.source == "ADF" && "paper" in prob.lowercase() -> {
                        busy = false; lastScanFailed = true
                        showBanner("ADF feeder is empty. Load paper on top, or choose " +
                            "Flatbed glass on the Scan page.", true) }
                    prob != null && "busy" in prob.lowercase() -> { busy = false; lastScanFailed = true
                        showBanner("Scanner is busy with another job. Wait a moment, then Retry.", true) }
                    prob != null && "jam" in prob.lowercase() -> { busy = false; lastScanFailed = true
                        showBanner("Paper jam. Clear it on the printer, then Retry.", true) }
                    else -> beginScan(ep)
                }
            }
        }
    }
    private fun beginScan(ep: ScannerEndpoint) {
        busy = true; scanning = true; busyText = "Starting scan…"; banner = null; render()
        val before = pages.size
        io.execute {
            try {
                choice.dpi = caps?.clampDpi(choice.source, choice.dpi) ?: choice.dpi
                val n = Escl.scan(ep, choice, caps,
                    onProgress = { msg -> runOnUiThread { busyText = msg; render() } },
                    onPage = { bytes, ct ->
                        val page = Store.addPageBytes(this, bytes, ct)
                        runOnUiThread {
                            pages.add(page); selected = pages.lastIndex
                            Store.saveSession(this, pages)
                        }
                    })
                runOnUiThread {
                    busy = false; scanning = false; lastScanFailed = false; screen = Screen.EDIT
                    showBanner("Scan complete: $n page(s) added (${pages.size} total). Tap + to scan another page, or Export PDF.")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    busy = false; scanning = false; lastScanFailed = true
                    if (pages.size > before) screen = Screen.EDIT
                    val kept = if (pages.size > before)
                        " ${pages.size - before} page(s) already received were kept." else ""
                    showBanner((e.message ?: "Scan failed.") + kept +
                        " Fix the cause, then tap Retry scan.", true)
                }
            }
        }
    }

    // ---------- discovery (NSD mDNS) ----------
    private fun startDiscovery() {
        if (discovering) return
        discovered.clear(); discovering = true; banner = null; render()
        try {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            multicastLock = wifi.createMulticastLock("xscanner-nsd").apply {
                setReferenceCounted(false); acquire()
            }
        } catch (_: Exception) {}
        nsd = getSystemService(Context.NSD_SERVICE) as NsdManager
        listOf("_uscan._tcp" to "http", "_uscans._tcp" to "https").forEach { (type, scheme) ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(t: String) {}
                override fun onDiscoveryStopped(t: String) {}
                override fun onStartDiscoveryFailed(t: String, e: Int) {
                    runOnUiThread { showBanner("Discovery could not start. Try manual IP.", true) }
                }
                override fun onStopDiscoveryFailed(t: String, e: Int) {}
                override fun onServiceFound(info: NsdServiceInfo) {
                    info.serviceType = type  // remember scheme via type
                    synchronized(resolveQueue) { resolveQueue.addLast(info) }
                    resolveNext(scheme)
                }
                override fun onServiceLost(info: NsdServiceInfo) {}
            }
            discoveryListeners.add(listener)
            try { nsd?.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
            catch (_: Exception) {}
        }
        // auto-stop after 30s
        Thread { Thread.sleep(30000); runOnUiThread { if (discovering) { stopDiscovery(); render() } } }.start()
    }
    private fun resolveNext(schemeHint: String) {
        synchronized(resolveQueue) { if (resolving || resolveQueue.isEmpty()) return; resolving = true }
        val info = synchronized(resolveQueue) { resolveQueue.removeFirst() }
        val scheme = if (info.serviceType?.contains("uscans") == true) "https" else schemeHint
        nsd?.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(i: NsdServiceInfo, e: Int) {
                synchronized(resolveQueue) { resolving = false }; resolveNext(schemeHint)
            }
            override fun onServiceResolved(i: NsdServiceInfo) {
                synchronized(resolveQueue) { resolving = false }
                val host = i.host?.hostAddress ?: ""
                val attrs = i.attributes
                val model = attrs["ty"]?.toString(Charsets.UTF_8) ?: i.serviceName ?: "Scanner"
                val rs = attrs["rs"]?.toString(Charsets.UTF_8)
                val path = if (!rs.isNullOrBlank()) "/" + rs.trim('/') else "/eSCL"
                if (host.isNotEmpty()) runOnUiThread {
                    fun rank(sch: String, port: Int) = when {
                        sch == "https" && port == 443 -> 0
                        sch == "http" && port == 80 -> 1
                        port == 8080 -> 3
                        sch == "https" -> 2
                        else -> 4
                    }
                    val cand = ScannerEndpoint(model, host, i.port, scheme, path,
                        allowSelfSigned = scheme == "https")
                    val idx = discovered.indexOfFirst { it.host == host }
                    if (idx < 0) discovered.add(cand)
                    else if (rank(scheme, i.port) <
                             rank(discovered[idx].scheme, discovered[idx].port))
                        discovered[idx] = cand   // keep best endpoint, hide duplicates
                    render()
                }
                resolveNext(schemeHint)
            }
        })
    }
    private fun stopDiscovery() {
        discovering = false
        discoveryListeners.forEach { try { nsd?.stopServiceDiscovery(it) } catch (_: Exception) {} }
        discoveryListeners.clear()
        try { multicastLock?.release() } catch (_: Exception) {}
        multicastLock = null
    }

    // ---------- Edit / export ----------
    private fun importImage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE)
        }
        startActivityForResult(intent, REQ_IMPORT)
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_IMPORT && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            io.execute {
                val page = Store.addImported(this, uri)
                runOnUiThread {
                    if (page != null) {
                        pages.add(page); selected = pages.lastIndex
                        Store.saveSession(this, pages); screen = Screen.EDIT
                        showBanner("Image imported as a page.")
                    } else showBanner("Could not import that image.", true)
                }
            }
        }
    }
    private fun editScreen(col: LinearLayout) {
        if (pages.isEmpty()) {
            col.addView(card().apply {
                addView(tv("No pages yet", 16f, INK, true))
                addView(tv("Scan from a network scanner, or import an image to test editing and export.", 13f, MUTED))
                addView(bigBtn("+  Scan a page") { scanAnotherPage() })
                addView(btn("Go to scanner", false) { screen = Screen.SCANNER; render() })
                addView(btn("Import an image", false) { importImage() })
            }); return
        }
        selected = selected.coerceIn(0, pages.lastIndex)
        val page = pages[selected]
        // thumbnails
        val thumbs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pages.forEachIndexed { i, p ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = roundBg(CARD, 14, if (i == selected) TEAL else BORDER)
                setPadding(dp(6), dp(6), dp(6), dp(6))
                layoutParams = LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { rightMargin = dp(8) }
                setOnClickListener { selected = i; render() }
            }
            val bmp = Store.renderPage(p, 220)
            cell.addView(ImageView(this).apply {
                if (bmp != null) setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(60), dp(80))
            })
            cell.addView(tv("Page ${i + 1}", 11f, if (i == selected) TEAL else MUTED, i == selected))
            thumbs.addView(cell)
        }
        // "+" tile at the end of the page strip: scan + append to this document.
        thumbs.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = roundBg(TEAL_SOFT, 14, TEAL)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.MATCH_PARENT)
                .apply { rightMargin = dp(8) }
            minimumHeight = dp(104)
            contentDescription = "Scan new page and add to this document"
            setOnClickListener { pressAnim(this); scanAnotherPage() }
            addView(tv("+", 34f, TEAL, true).apply { gravity = Gravity.CENTER })
            addView(tv("Scan page", 11f, TEAL, true).apply { gravity = Gravity.CENTER })
            addView(tv("add to doc", 10f, MUTED).apply { gravity = Gravity.CENTER })
        })
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; setPadding(0, 0, dp(16), dp(12)); addView(thumbs)
        })
        // Prominent multi-page PDF export, right under the pages.
        col.addView(card().apply {
            addView(tv("Document \u00b7 ${pages.size} page(s)", 15f, INK, true))
            addView(tv("Tap + above to scan more pages into this same document, then export one PDF with all pages.", 12f, MUTED)
                .apply { setPadding(0, dp(4), 0, 0) })
            addView(bigBtn("Export PDF (${pages.size} page${if (pages.size == 1) "" else "s"})") { exportPdf(share = false) })
            addView(btn("Share PDF", false) { exportPdf(share = true) })
        })
        col.addView(card().apply {
            val bmp = Store.renderPage(page, 1100)
            addView(ImageView(this@MainActivity).apply {
                if (bmp != null) setImageBitmap(bmp)
                adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER
                background = roundBg(TEAL_SOFT, 14)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(380))
            })
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            fun smallBtn(label: String, action: () -> Unit) = Button(this@MainActivity).apply {
                text = label; textSize = 12f; isAllCaps = false; setTextColor(TEAL)
                background = roundBg(TEAL_SOFT, 18); minHeight = dp(44); stateListAnimator = null
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { rightMargin = dp(6); topMargin = dp(10) }
                setOnClickListener { pressAnim(this); action() }
            }
            row.addView(smallBtn("Rotate left") { page.rotation = (page.rotation + 270) % 360; saveRender() })
            row.addView(smallBtn("Rotate right") { page.rotation = (page.rotation + 90) % 360; saveRender() })
            row.addView(smallBtn("Duplicate") {
                val copy = page.copy(id = System.currentTimeMillis().toString())
                pages.add(selected + 1, copy); selected++; saveRender()
            })
            addView(row)
            val row2 = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            row2.addView(smallBtn("Move left") {
                if (selected > 0) { pages.removeAt(selected); pages.add(selected - 1, page); selected--; saveRender() }
            })
            row2.addView(smallBtn("Move right") {
                if (selected < pages.lastIndex) { pages.removeAt(selected); pages.add(selected + 1, page); selected++; saveRender() }
            })
            row2.addView(smallBtn("Delete") {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Delete page ${selected + 1}?")
                    .setMessage("The scanned page file will be removed.")
                    .setPositiveButton("Delete") { _, _ ->
                        File(page.file).delete(); pages.removeAt(selected)
                        selected = selected.coerceAtMost(maxOf(0, pages.lastIndex)); saveRender()
                    }
                    .setNegativeButton("Cancel", null).show()
            })
            addView(row2)
        })
        col.addView(card().apply {
            addView(tv("Adjust page ${selected + 1}", 15f, INK, true))
            addView(slider("Crop left", (page.cropL * 100).toInt(), 45) { page.cropL = it / 100f })
            addView(slider("Crop right", (page.cropR * 100).toInt(), 45) { page.cropR = it / 100f })
            addView(slider("Crop top", (page.cropT * 100).toInt(), 45) { page.cropT = it / 100f })
            addView(slider("Crop bottom", (page.cropB * 100).toInt(), 45) { page.cropB = it / 100f })
            addView(slider("Brightness", page.brightness + 100, 200) { page.brightness = it - 100 })
            addView(slider("Contrast", page.contrast + 100, 200) { page.contrast = it - 100 })
            addView(toggleRow("Grayscale", "", page.grayscale) { page.grayscale = it; saveRender() })
            addView(btn("Reset adjustments", false) {
                page.rotation = 0; page.cropL = 0f; page.cropR = 0f; page.cropT = 0f; page.cropB = 0f
                page.brightness = 0; page.contrast = 0; page.grayscale = false; saveRender()
            })
        })
        col.addView(card().apply {
            addView(tv("Export ${pages.size} page(s)", 15f, INK, true))
            addView(bigBtn("Export PDF (${pages.size} page${if (pages.size == 1) "" else "s"}) to Downloads") { exportPdf(share = false) })
            addView(btn("Share PDF", false) { exportPdf(share = true) })
            addView(btn("Save JPEG pages to Downloads", false) { exportImages(png = false) })
            addView(btn("Save PNG pages to Downloads", false) { exportImages(png = true) })
            addView(btn("Clear document", false) {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Clear all pages?")
                    .setMessage("Exported files and history stay. Scanned pages in this document are removed.")
                    .setPositiveButton("Clear") { _, _ ->
                        pages.forEach { File(it.file).delete() }; pages.clear(); selected = 0; saveRender()
                    }.setNegativeButton("Cancel", null).show()
            })
        })
    }
    private fun saveRender() { Store.saveSession(this, pages); render() }
    private fun slider(label: String, value: Int, max: Int, onSet: (Int) -> Unit): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, 0) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(tv(label, 13f, INK).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        val valTv = tv(value.toString(), 13f, MUTED)
        head.addView(valTv); wrap.addView(head)
        wrap.addView(SeekBar(this).apply {
            this.max = max; progress = value.coerceIn(0, max)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) { onSet(p); valTv.text = p.toString() }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { saveRender() }
            })
        })
        return wrap
    }
    private fun exportPdf(share: Boolean) {
        busy = true; busyText = "Building PDF…"; render()
        val snapshot = pages.toList()
        io.execute {
            try {
                val name = "Xscanner_${Store.stamp()}.pdf"
                val file = Store.exportPdf(this, snapshot, name)
                Store.addHistory(this, Store.HistoryEntry(System.currentTimeMillis(),
                    endpoint?.name ?: "Imported", snapshot.size, "PDF", file.absolutePath))
                if (share) runOnUiThread { busy = false; render(); shareFile(file, "application/pdf") }
                else {
                    val where = Store.saveToDownloads(this, file, "application/pdf")
                    runOnUiThread { busy = false; showBanner("PDF saved to $where") }
                }
            } catch (e: Exception) {
                runOnUiThread { busy = false; showBanner("PDF export failed: ${e.message}", true) }
            }
        }
    }
    private fun exportImages(png: Boolean) {
        busy = true; busyText = "Exporting images…"; render()
        val snapshot = pages.toList()
        io.execute {
            try {
                val files = Store.exportImages(this, snapshot, "Xscanner_${Store.stamp()}", png)
                files.forEach { Store.saveToDownloads(this, it, if (png) "image/png" else "image/jpeg") }
                Store.addHistory(this, Store.HistoryEntry(System.currentTimeMillis(),
                    endpoint?.name ?: "Imported", snapshot.size,
                    if (png) "PNG" else "JPEG", files.firstOrNull()?.absolutePath ?: ""))
                runOnUiThread { busy = false; showBanner("${files.size} image(s) saved to Downloads/Xscanner") }
            } catch (e: Exception) {
                runOnUiThread { busy = false; showBanner("Export failed: ${e.message}", true) }
            }
        }
    }
    private fun shareFile(file: File, mime: String) {
        try {
            val dir = File(cacheDir, "shared").apply { mkdirs() }
            val copy = File(dir, file.name); file.copyTo(copy, overwrite = true)
            val uri = Uri.parse("content://com.bishalaryal.xscanner.share/${copy.name}")
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = mime; putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Share scan"))
        } catch (e: Exception) { toast("Share failed: ${e.message}") }
    }

    // ---------- History ----------
    private fun historyScreen(col: LinearLayout) {
        val hist = Store.loadHistory(this)
        if (hist.isEmpty()) {
            col.addView(card().apply {
                addView(tv("No exports yet", 16f, INK, true))
                addView(tv("PDF and image exports will appear here.", 13f, MUTED))
            }); return
        }
        hist.forEach { h ->
            col.addView(card().apply {
                addView(tv("${h.format} · ${h.pages} page(s)", 15f, INK, true))
                addView(tv("${h.scanner} · ${Store.humanTime(h.time)}", 12f, MUTED))
                val f = File(h.file)
                addView(tv(if (f.exists()) f.name else "File no longer in app storage (Downloads copy may remain)",
                    12f, MUTED))
                if (f.exists()) addView(btn("Share", false) {
                    shareFile(f, when (h.format) { "PDF" -> "application/pdf"; "PNG" -> "image/png"; else -> "image/jpeg" })
                })
            })
        }
        col.addView(btn("Clear history", false) { Store.clearHistory(this); render() })
    }

    // ---------- Settings + updater ----------
    private fun settingsScreen(col: LinearLayout) {
        setupCards(col)
        col.addView(card().apply {
            addView(tv("Theme", 15f, INK, true))
            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("System", "Light", "Dark").forEach { mode ->
                row.addView(Button(this@MainActivity).apply {
                    text = mode; textSize = 13f; isAllCaps = false; stateListAnimator = null
                    setTextColor(if (themeMode == mode) Color.WHITE else INK)
                    background = roundBg(if (themeMode == mode) TEAL else CARD, 18,
                        if (themeMode == mode) null else BORDER)
                    minHeight = dp(44)
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) }
                    setOnClickListener { themeMode = mode; render() }
                })
            }
            addView(row)
        })
        col.addView(card().apply {
            addView(tv("Scanner diagnostic", 15f, INK, true))
            addView(tv("If scanning fails, copy or share this log. It contains the scanner " +
                "capabilities, exact scan request XML and scanner reply. It may contain your " +
                "scanner IP and serial number — share only with someone you trust.", 13f, MUTED))
            addView(btn("Copy diagnostic log", false) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Xscanner diagnostic", Diag.text()))
                toast("Diagnostic log copied")
            })
            addView(btn("Share diagnostic log", false) {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Xscanner diagnostic log")
                    putExtra(Intent.EXTRA_TEXT, Diag.text())
                }, "Share diagnostic log"))
            })
            addView(btn("Clear diagnostic log", false) { Diag.clear(); toast("Diagnostic log cleared") })
        })
        col.addView(card().apply {
            addView(tv("App", 15f, INK, true))
            addView(tv("Xscanner For Mobile v$VERSION", 13f, MUTED))
            addView(tv("Updates are checked on open from GitHub Releases. No account, no server, " +
                "documents stay on this phone unless you share them.", 13f, MUTED))
            addView(btn("Check for update") { checkUpdate(manual = true) })
        })
        col.addView(card().apply {
            addView(tv("Scanner support — honest limits", 15f, INK, true))
            addView(tv("• Works with network scanners that expose eSCL / AirScan / Mopria Scan.\n" +
                "• Support depends on model and firmware; no brand is universally guaranteed.\n" +
                "• USB-only scanners and Windows WIA/TWAIN drivers do not work directly on Android.\n" +
                "• OCR and searchable PDF are planned for a later phase, not in this version.",
                13f, MUTED))
        })
        col.addView(card().apply {
            addView(tv("Open-source licences", 15f, INK, true))
            addView(tv("Kotlin standard library — Apache License 2.0.\n" +
                "Android platform APIs — Apache License 2.0.\n" +
                "No paid SDKs, no vendor scanner SDKs, no cloud OCR.\n" +
                "eSCL is implemented from the public protocol behavior of user-owned devices.",
                13f, MUTED))
        })
        col.addView(card().apply {
            addView(tv("Data", 15f, INK, true))
            addView(btn("Clear scan history", false) { Store.clearHistory(this@MainActivity); toast("History cleared") })
            addView(btn("Clear current document", false) {
                pages.forEach { File(it.file).delete() }; pages.clear(); saveRender(); toast("Document cleared")
            })
        })
    }
    private fun checkUpdate(manual: Boolean) {
        io.execute {
            try {
                val conn = URL("https://api.github.com/repos/arybishal/XscannerForMobile/releases/latest")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                if (conn.responseCode != 200) {
                    if (manual) runOnUiThread { toast("No published release found yet.") }
                    return@execute
                }
                val json = JSONObject(conn.inputStream.readBytes().toString(Charsets.UTF_8))
                val tag = json.optString("tag_name").removePrefix("v")
                val notes = json.optString("body")
                var apkUrl = ""
                val assets = json.optJSONArray("assets")
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) apkUrl = a.optString("browser_download_url")
                }
                runOnUiThread {
                    if (tag.isNotEmpty() && isNewer(tag, VERSION) && apkUrl.isNotEmpty()) {
                        updateTag = tag; updateUrl = apkUrl; updateNotes = notes
                        updateDismissed = false; render()
                    } else if (manual) toast("You are on the latest version (v$VERSION).")
                }
            } catch (_: Exception) {
                if (manual) runOnUiThread { toast("Update check failed. Check internet.") }
            }
        }
    }
    private fun isNewer(a: String, b: String): Boolean {
        val pa = a.split(".").map { it.toIntOrNull() ?: 0 }
        val pb = b.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }; val y = pb.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
    private fun downloadUpdate(url: String) {
        busy = true; busyText = "Downloading update…"; render()
        io.execute {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                val out = File(cacheDir, "XscannerForMobile-update.apk")
                conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
                runOnUiThread {
                    busy = false; render()
                    if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
                        toast("Allow installs from Xscanner, then tap Check for update again.")
                        startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")))
                        return@runOnUiThread
                    }
                    val uri = Uri.parse("content://com.bishalaryal.xscanner.share/${out.name}")
                    startActivity(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                }
            } catch (e: Exception) {
                runOnUiThread { busy = false; showBanner("Update download failed: ${e.message}", true) }
            }
        }
    }
}
