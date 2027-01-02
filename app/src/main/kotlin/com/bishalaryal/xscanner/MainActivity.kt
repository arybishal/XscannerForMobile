package com.bishalaryal.xscanner

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.content.res.ColorStateList
import android.graphics.RenderEffect
import android.graphics.Shader
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.*
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

class MainActivity : Activity() {
    companion object { const val REQ_IMPORT = 41
        const val REQ_SAF_PDF = 42; const val REQ_SAF_IMAGES = 43
        const val REQ_CAMERA = 44; const val REQ_GALLERY = 45
        const val REQ_FILES = 46; const val REQ_CAM_PERM = 47
        const val REQ_SAF_DOCX = 48; const val REQ_OCR_GALLERY = 49
        const val REQ_SAF_TXT = 50; const val REQ_SAF_SEARCHABLE = 51 }

    // Installed version, read at runtime from PackageManager — the
    // single source of truth is versionName/versionCode in
    // app/build.gradle.kts. NEVER hardcode a copy here: v0.7.1 shipped
    // with a stale hardcoded "0.7.0", so the updater compared the
    // latest release against 0.7.0 forever and looped. Fallback is
    // 0.0.0/0 only if PackageManager somehow cannot report our own
    // package (does not happen for an installed app).
    private val ownPackageInfo: android.content.pm.PackageInfo? by lazy {
        try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        } catch (_: Exception) { null }
    }
    private val currentVersionName: String
        get() = ownPackageInfo?.versionName?.takeIf { it.isNotBlank() } ?: "0.0.0"
    private val currentVersionCode: Long
        get() = ownPackageInfo?.longVersionCode ?: 0L

    // design tokens: solid flat, no gradients
    private var themeMode = "System" // System | Light | Dark, persisted
    // iPhone Liquid Glass System (Views expression, GlassStyle.kt):
    // one switch + intensity control every glass surface (kit rule).
    private var glassOn = true
    private var glassIntensity = 1f // 0.6 low | 1.0 normal | 1.4 high
    private val dark: Boolean get() = when (themeMode) {
        "Dark" -> true; "Light" -> false
        else -> (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    }
    // Redesign v0.2.5 design system: calm neutral ground, deep-teal
    // primary, Liquid Glass v3 surfaces (GlassStyle.kt) on top.
    // Approved clean mockup tokens (v0.2.6): white/charcoal, flat
    // soft cards, hairlines, black primary, blue links only.
    private val BG get() = Color.parseColor(if (dark) "#111113" else "#FFFFFF")
    private val CARD get() = Color.parseColor(if (dark) "#1C1C1F" else "#F7F7F8")
    private val BORDER get() = Color.parseColor(if (dark) "#2A2A2E" else "#E8E8EA")
    private val INK get() = Color.parseColor(if (dark) "#F5F5F7" else "#111113")
    private val MUTED get() = Color.parseColor(if (dark) "#98989F" else "#6E6E73")
    private val TEAL get() = Color.parseColor(if (dark) "#60A5FA" else "#2563EB") // accent, links only
    private val TEAL_SOFT get() = CARD
    private val AMBER get() = Color.parseColor("#F59E0B")
    private val RED get() = Color.parseColor(if (dark) "#F87171" else "#DC2626")
    private val GREEN get() = Color.parseColor("#22C55E")

    private enum class Screen { HOME, SCANNER, EDIT, HISTORY, SETTINGS }
    private var screen = Screen.HOME
    private val io = Executors.newFixedThreadPool(3)

    // A scanner/printer the user has successfully connected to before.
    // Persisted in Settings so it can be reconnected/removed, with an
    // auto online/offline check and last-seen time.
    private data class SavedScanner(
        var ep: ScannerEndpoint, var lastUsed: Long = 0L, var lastSeen: Long = 0L,
        var online: Boolean? = null, var statusText: String = "",
        var serial: String = "")
    private val savedScanners = mutableListOf<SavedScanner>()
    private val checkingSaved = mutableSetOf<String>()
    private var lastSavedCheckAt = 0L
    private val savedHandler = Handler(Looper.getMainLooper())
    private val savedCheckRunnable = object : Runnable {
        override fun run() {
            checkSavedScanners()
            savedHandler.postDelayed(this, 45_000L)  // periodic auto check
        }
    }
    private fun savedKey(ep: ScannerEndpoint) = ep.host.trim().lowercase()

    private var endpoint: ScannerEndpoint? = null
    private var caps: Caps? = null
    private var status: ScannerStatusInfo? = null
    private val choice = ScanChoice()
    // True once the user has a previous source/settings selection to reuse
    // exactly (Pages "+" must never make him reselect). Migrated from the
    // pre-v0.2.0 persisted "source" key so upgrading keeps his last choice.
    private var choiceSaved = false
    private var adfDialogShowing = false
    private var banner: String? = null
    private var bannerError = false
    private var busy = false
    private var busyText = ""
    private var scanning = false

    // manual form state
    private var mHost = ""; private var mPort = "443"; private var mScheme = "https"
    private var mPath = "/eSCL"; private var mSelfSigned = false
    private var manualOpen = false  // Manual connection starts collapsed
    private var manualAnimator: ValueAnimator? = null
    private var manualAnimGen = 0  // stale animator callbacks are ignored

    // discovery
    private val discovered = mutableListOf<ScannerEndpoint>()
    private var discovering = false
    private var discoveryRan = false  // a search finished at least once
    private var nsd: NsdManager? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val discoveryListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    private var pages = mutableListOf<PageItem>()
    private var exportName = ""        // editable, date default set on Pages
    private var exportQuality = "Balanced"  // Small | Balanced | High
    // Camera scan (v0.4.0): stage 0 none | 1 Add pages | 2 corners | 3 filter.
    // Overlay stages keep the 5-tab nav/swipe model untouched.
    private var camStage = 0
    private var camFilter = "Enhanced"
    private var camPageSize = "A4"          // A4 | Letter | ID card
    private var pendingFile: File? = null   // capture/import temp being reviewed
    private var pendingSource = "Camera"    // Camera | Gallery
    private var pendingPreview: Bitmap? = null
    private var pendingCorners: FloatArray = DocProcess.defaultCorners()
    private var pendingDetected = false
    private var galleryQueue = mutableListOf<Uri>()
    private var camBatchAdded = 0           // pages added in this camera run
    // v0.5.0 Home tools grid + in-app camera.
    private var homeQuery = ""
    private var toolScreen = ""   // "" | all | pdf | extract
    private var camMode = "Scan"  // Scan | ID Cards | Book | Sign | Smart Erase | Extract Text
    // OCR (v0.7.0): on-device ML Kit, Latin + Devanagari bundled models.
    private var ocrLang = "English"  // English | Nepali · Hindi | Both
    private var ocrText = ""         // editable result (page separators kept)
    private var ocrPagesData: List<OcrText.Page> = emptyList()
    private var ocrPageItems: List<PageItem> = emptyList()  // aligned pages
    private var ocrRunning = false
    private var ocrProgressText = ""
    @Volatile private var ocrCancel = false
    private var ocrIncludeImage = true  // Word export: picture after text
    private var ocrError = ""
    private var autoCapture = false
    private var histQuery = ""; private var histFolder = ""
    private var histTag = ""; private var histSort = "Newest"
    private var camTextureRef: TextureView? = null
    private var camGuideRef: View? = null
    private var autoHandler: Handler? = null
    private var lastQuad: FloatArray? = null
    private var stableFrames = 0
    private var countdown = 0
    private var autoCooldownUntil = 0L
    private var batchMode = false
    private var flashMode = "Off" // Off | Auto | On
    private var hdOn = true
    private var idFrontPage: PageItem? = null
    private var mergeImport = false
    private var camThread: HandlerThread? = null
    private var camHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSize: Size? = null
    private var sensorOrientation = 90
    private var capturing = false
    private var camBadgeRef: TextView? = null
    private var camPromptRef: TextView? = null
    private var camThumbRef: ImageView? = null
    private var camDoneRef: TextView? = null
    private val camModeRefs = mutableMapOf<String, TextView>()
    private var exportPageName = "A4"
    private var exportW300 = 2480; private var exportH300 = 3508
    private var presetName = "Custom"
    private var selected = 0
    // Page delete + Undo (v0.7.3): the last deleted page is kept (with
    // its file untouched) while the Undo bar shows; the file is only
    // removed when the bar expires or another page is deleted.
    private var pendingDeleted: PageDeleteLogic.Deleted<PageItem>? = null
    private val undoHandler = Handler(Looper.getMainLooper())
    private var undoExpire: Runnable? = null
    // Pages bitmap lifecycle: decode off the UI thread, recycle the previous
    // screen's bitmaps after the new tree is shown. Without this every
    // render leaked a preview+crop+thumbnails until OOM closed the app.
    private var editGen = 0
    private var shownBitmaps = mutableListOf<Bitmap>()
    private var updateChecked = false
    private var updateTag = ""; private var updateUrl = ""; private var updateNotes = ""
    private var updateDigest = ""  // sha256 from GitHub asset, verified before install
    private var prevNavIndex = 0  // for sliding nav indicator animation
    private var updateDismissed = false
    private var updatePopupShownFor = ""
    private var lastUpdateCheckAt = 0L
    private var busyProgress = -1  // -1 indeterminate, 0..100 determinate
    private var advancedOpen = false
    private var lastScanFailed = false
    private val scrollPositions = mutableMapOf<Screen, Int>()
    private var activeScroll: ScrollView? = null
    private var activeCol: LinearLayout? = null
    // Pager motion state: where the incoming page starts (px) when a swipe
    // hands over mid-drag, and where the nav indicator was under the finger.
    private var pendingEnterFromPx: Float? = null
    private var pendingIndicatorFromPx: Float? = null
    private var navIndicatorRef: View? = null
    private var navCellWidthPx = 0f
    private var navIndicatorX0 = 0f
    private var renderedScreen: Screen? = null
    private var statusInset = 0   // status-bar height px, from WindowInsets
    private var navInset = 0      // navigation-bar height px, from WindowInsets

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        // Launch audit: corrupt session/prefs must never stop the app
        // opening — fall back to empty/defaults and still render Home.
        pages = try { Store.loadSession(this) } catch (_: Throwable) { mutableListOf() }
        io.execute { Store.cleanupTemp(this); CameraScan.cleanupCaptures(this) }
        try { loadSaved() } catch (_: Throwable) { /* defaults stand */ }
        render()
        try { endpoint?.let { connect(it, silent = true) } } catch (_: Throwable) {}
        try { checkSavedScanners() } catch (_: Throwable) {}
        savedHandler.postDelayed(savedCheckRunnable, 45_000L)
        // Background update check: io-thread, all failures swallowed
        // unless manual — opening never errors or blocks on it.
        if (!updateChecked) { updateChecked = true; checkUpdate(manual = false) }
    }
    override fun onPause() { closeCamera2(); super.onPause() }
    override fun onResume() {
        super.onResume()
        if (camStage == 4) render()
        // Re-check in background if the app was away a while (not on every resume).
        if (updateChecked && System.currentTimeMillis() - lastUpdateCheckAt > 30 * 60 * 1000L)
            checkUpdate(manual = false)
        if (System.currentTimeMillis() - lastSavedCheckAt > 20_000L) checkSavedScanners()
    }
    override fun onDestroy() {
        // Undo is gone with the activity: settle a pending page delete
        // so its file is not orphaned in session storage.
        finalizePendingDelete()
        manualAnimGen++; manualAnimator?.cancel(); manualAnimator = null
        savedHandler.removeCallbacks(savedCheckRunnable); stopDiscovery()
        closeCamera2()
        editGen++; shownBitmaps.forEach { if (!it.isRecycled) it.recycle() }
        shownBitmaps.clear(); super.onDestroy()
    }
    private fun recycleLater(bitmaps: List<Bitmap>) {
        if (bitmaps.isEmpty()) return
        Handler(Looper.getMainLooper()).postDelayed({
            bitmaps.forEach { if (!it.isRecycled && it !in shownBitmaps) it.recycle() }
        }, 700L)
    }
    /** Async page bitmap into an ImageView; stale results are recycled. */
    private fun loadPageBitmap(iv: ImageView, page: PageItem, maxDim: Int,
                               gen: Int, collect: MutableList<Bitmap>) {
        io.execute {
            val bmp = try {
                Store.renderPage(page, maxDim, applyScale = false)
            } catch (_: Throwable) { null }
            runOnUiThread {
                if (bmp == null) return@runOnUiThread
                if (gen != editGen || isFinishing || isDestroyed) {
                    if (!bmp.isRecycled) bmp.recycle()
                } else { collect.add(bmp); iv.setImageBitmap(bmp) }
            }
        }
    }
    /** Async editor bitmap (crop ignored, handles show what will be cut). */
    private fun loadEditorBitmap(editor: EditorView, page: PageItem, maxDim: Int,
                                 gen: Int, collect: MutableList<Bitmap>) {
        io.execute {
            val bmp = try {
                Store.renderPage(page, maxDim, ignoreCrop = true, applyScale = false)
            } catch (_: Throwable) { null }
            runOnUiThread {
                if (bmp == null) return@runOnUiThread
                if (gen != editGen || isFinishing || isDestroyed) {
                    if (!bmp.isRecycled) bmp.recycle()
                } else { collect.add(bmp); editor.setBitmap(bmp) }
            }
        }
    }
    override fun onBackPressed() {
        // One Back press = exactly one step back (to Home); only the
        // Home/root screen exits. Dialogs and the full-screen editor
        // consume their own Back before this is reached.
        when {
            camStage == 4 -> { closeCamera2(); camStage = 0; render() }
            toolScreen.isNotEmpty() -> { toolScreen = ""; render() }
            camStage == 3 -> { camStage = 2; render() }
            camStage == 2 -> { discardPending(); camStage = 1; screen = Screen.EDIT; render() }
            camStage == 1 -> { camStage = 0; screen = Screen.EDIT; render() }
            screen != Screen.HOME -> { screen = Screen.HOME; render() }
            else -> super.onBackPressed()
        }
    }

    /** AlertDialog with a glass window (kit DialogAlpha, separate
     *  window = tint + lens rim, never backdrop blur) and theme-true
     *  text colors, so dialogs match light/dark glass everywhere. */
    private inner class GlassAlertBuilder : AlertDialog.Builder(this@MainActivity) {
        override fun setTitle(title: CharSequence?): AlertDialog.Builder {
            val t = title?.toString()?.lowercase() ?: ""
            setIcon(when {
                "sign" in t -> R.drawable.ic_badge
            "smart erase" in t || "erase" in t -> R.drawable.ic_delete_sweep
            "draw" in t -> R.drawable.ic_edit
            "watermark" in t -> R.drawable.ic_auto_fix_high
            "add text" in t -> R.drawable.ic_text_fields
            "book" in t -> R.drawable.ic_description
            "folder" in t -> R.drawable.ic_folder
            "tag" in t -> R.drawable.ic_badge
            "sort" in t -> R.drawable.ic_tune
            "word" in t || "docx" in t -> R.drawable.ic_description
            "long image" in t -> R.drawable.ic_image
            "gallery" in t && "save" in t -> R.drawable.ic_photo_library
            "filter" in t -> R.drawable.ic_auto_fix_high
            "undo" in t -> R.drawable.ic_restart_alt
            "apply" in t -> R.drawable.ic_check
            "clear history" in t || "clear scan history" in t -> R.drawable.ic_delete_sweep
            "delete" in t || "clear" in t -> R.drawable.ic_delete
                "rename" in t -> R.drawable.ic_edit
                "camera" in t -> R.drawable.ic_photo_camera
                "page size" in t -> R.drawable.ic_photo_size_select_large
                "filter" in t -> R.drawable.ic_auto_fix_high
                "dpi" in t || "very high" in t -> R.drawable.ic_warning
                "certificate" in t || "trust" in t -> R.drawable.ic_verified
                "adf" in t || "feeder" in t -> R.drawable.ic_print
                "rescan" in t -> R.drawable.ic_refresh
                else -> R.drawable.ic_info
            })
            return super.setTitle(title)
        }
        override fun show(): AlertDialog {
            // Tint the Material dialog icon to theme ink.
            try { val f = AlertDialog.Builder::class.java.getDeclaredField("mAlertParams")
                f.isAccessible = true; val params = f.get(this)
                val iconField = params.javaClass.getField("mIcon")
                (iconField.get(params) as? android.graphics.drawable.Drawable)
                    ?.mutate()?.setTint(INK)
            } catch (_: Throwable) { /* icon tint is cosmetic */ }
            val d = super.show()
            try {
                d.window?.setBackgroundDrawable(glassBg(BG, 1f, 20))
                fun tint(v: View) {
                    when (v) {
                        is Button -> v.setTextColor(TEAL)
                        is TextView -> v.setTextColor(INK)
                        is ViewGroup -> for (i in 0 until v.childCount) tint(v.getChildAt(i))
                    }
                }
                d.window?.decorView?.let { tint(it) }
            } catch (_: Throwable) { /* dialog still usable unstyled */ }
            return d
        }
    }

    // ---------- small UI helpers ----------
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    /**
     * Liquid Glass surface (kit tokens, GlassStyle.kt). Alpha is chosen
     * by element kind from the kit table; lens curve/highlight/rim are
     * drawn by GlassDrawable. Glass off = near-opaque plain surface,
     * no highlight (kit fallback / kill-switch).
     */
    private fun glassBg(color: Int, alpha: Float, radius: Int,
                        stroke: Int? = null, lens: Boolean = true) =
        GlassDrawable(color, if (glassOn) alpha else GlassTokens.GLASS_OFF_ALPHA,
            dp(radius).toFloat(), dark, resources.displayMetrics.density,
            stroke, lens && glassOn, GlassTokens.clampIntensity(glassIntensity))
    /** API 31+ blur for decorative glow layers only — never on content
     *  the user must read, never per-item in scrolling lists. Guarded
     *  with try/catch: any failure leaves the plain translucent glow. */
    private fun applyGlowBlur(v: View) {
        if (!glassOn || Build.VERSION.SDK_INT < GlassTokens.MIN_BLUR_API) return
        try {
            val r = GlassTokens.BLUR_RADIUS_DP * glassIntensity *
                resources.displayMetrics.density
            v.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
        } catch (_: Throwable) { /* fallback: unblurred translucent glow */ }
    }
    // Type scale (redesign): 11 label / 12.5 caption / 14 body /
    // 15.5 card title / 18 screen title / 22 hero. Medium weight for
    // emphasis only — never heavy bold.
    private fun tv(text: String, size: Float = 14f, color: Int = INK, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
            if (bold) paint.isFakeBoldText = false
            setLineSpacing(0f, 1.25f)
        }
    /** Small uppercase section eyebrow above a card/group. */
    private fun eyebrow(text: String): TextView = tv(text.uppercase(), 11f, MUTED, true).apply {
        letterSpacing = 0.09f
        setPadding(0, dp(26), 0, dp(10))
    }
    private fun screenTitle(text: String): TextView = tv(text, 28f, INK, true).apply {
        letterSpacing = -0.02f; setPadding(0, 0, 0, dp(6)) }
    private fun lede(text: String): TextView = tv(text, 14f, MUTED).apply {
        setPadding(0, 0, 0, dp(26)) }
    private fun cardTitle(text: String): TextView = tv(text, 15f, INK, true).apply {
        setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END }
    private fun bodyText(text: String): TextView = tv(text, 13f, MUTED)
    /** Rounded icon tile used by masthead, rows and empty states. */
    private fun iconTile(icon: Int, tint: Int, bg: Int, sizeDp: Int = 44): FrameLayout =
        FrameLayout(this).apply {
            background = glassBg(CARD, 1f, 12, BORDER)
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            addView(ImageView(this@MainActivity).apply {
                setImageResource(icon); setColorFilter(tint)
                layoutParams = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)
            })
        }
    /** Google Material icon (official vector path, Apache-2.0). */
    private fun matIcon(icon: Int, tint: Int, sizeDp: Int = 24,
                        desc: String? = null): ImageView =
        ImageView(this).apply {
            setImageResource(icon); setColorFilter(tint)
            contentDescription = desc
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }
    private fun chevronIcon(): ImageView = matIcon(R.drawable.ic_chevron_right, MUTED, 22)
    private fun iconDrawable(icon: Int, tint: Int, sizeDp: Int = 20) =
        (getDrawable(icon)?.mutate())?.apply {
            setTint(tint); setBounds(0, 0, dp(sizeDp), dp(sizeDp)) }
    /** Material icon for any labelled action button, by its words. */
    private fun actionIcon(label: String): Int {
        val t = label.lowercase()
        return when {
            "clear history" in t || "clear scan history" in t -> R.drawable.ic_delete_sweep
            "delete" in t || "clear" in t -> R.drawable.ic_delete
            "share" in t -> R.drawable.ic_share
            "print" in t -> R.drawable.ic_print
            "download" in t || "install update" in t -> R.drawable.ic_download
            "check for update" in t -> R.drawable.ic_system_update
            "copy" in t -> R.drawable.ic_content_copy
            "searchable" in t -> R.drawable.ic_picture_as_pdf
            "word" in t || "docx" in t -> R.drawable.ic_description
            "txt" in t || "text file" in t -> R.drawable.ic_text_snippet
            "run ocr" in t || "extract text" in t -> R.drawable.ic_text_fields
            "rename" in t -> R.drawable.ic_edit
            "rotate left" in t -> R.drawable.ic_rotate_left
            "rotate right" in t -> R.drawable.ic_rotate_right
            "duplicate" in t -> R.drawable.ic_content_copy
            "move left" in t -> R.drawable.ic_keyboard_arrow_left
            "move right" in t -> R.drawable.ic_keyboard_arrow_right
            "reset" in t -> R.drawable.ic_restart_alt
            "full screen" in t -> R.drawable.ic_fullscreen
            "rescan" in t || "retry" in t || "refresh" in t -> R.drawable.ic_refresh
            "camera" in t || "capture" in t || "retake" in t -> R.drawable.ic_photo_camera
            "gallery" in t || "import image" in t -> R.drawable.ic_photo_library
            "import" in t -> R.drawable.ic_upload_file
            "export pdf" in t || "save pdf" in t -> R.drawable.ic_picture_as_pdf
            "save jpeg" in t || "save png" in t -> R.drawable.ic_image
            "save" in t -> R.drawable.ic_save
            "open help" in t -> R.drawable.ic_help
            "open pdf" in t -> R.drawable.ic_open_in_new
            "open" in t -> R.drawable.ic_file_open
            "search wi-fi" in t || "retry search" in t -> R.drawable.ic_wifi_find
            "stop searching" in t -> R.drawable.ic_cancel
            "connect" in t -> R.drawable.ic_link
            "disconnect" in t -> R.drawable.ic_cancel
            "set up" in t -> R.drawable.ic_settings
            "add pages" in t || "add page" in t -> R.drawable.ic_add
            "scan" in t -> R.drawable.ic_document_scanner
            "use page" in t || "done" in t -> R.drawable.ic_check
            "back" in t -> R.drawable.ic_arrow_back
            "later" in t -> R.drawable.ic_history
            "cancel" in t -> R.drawable.ic_cancel
            "go home" in t -> R.drawable.ic_home
            "smart scan" in t -> R.drawable.ic_document_scanner
            "printer scan" in t -> R.drawable.ic_print
            "import images" in t -> R.drawable.ic_photo_library
            "import files" in t -> R.drawable.ic_insert_drive_file
            "id cards" in t -> R.drawable.ic_badge
            "extract text" in t -> R.drawable.ic_text_fields
            "pdf tools" in t || "export pdf" in t -> R.drawable.ic_picture_as_pdf
            "merge" in t -> R.drawable.ic_call_merge
            "split" in t -> R.drawable.ic_content_cut
            "extract selected" in t -> R.drawable.ic_description
            "pages" in t -> R.drawable.ic_description
            "history" in t -> R.drawable.ic_history
            "settings" in t -> R.drawable.ic_settings
            "help" in t -> R.drawable.ic_help
            "diagnostic" in t -> R.drawable.ic_bug_report
            else -> R.drawable.ic_arrow_forward
        }
    }
    private fun TextView.withActionIcon(label: String, tint: Int, sizeDp: Int = 19) {
        setCompoundDrawables(iconDrawable(actionIcon(label), tint, sizeDp), null, null, null)
        compoundDrawablePadding = dp(8)
    }
    /** Card/section title with a leading Material icon. */
    private fun titleRow(icon: Int, title: String): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(matIcon(icon, MUTED, 22))
            addView(cardTitle(title).apply { setPadding(dp(10), 0, 0, 0) })
        }
    private fun statusDot(color: Int): View = View(this).apply {
        background = glassBg(color, 1f, 999, lens = false)
        layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
            rightMargin = dp(7); gravity = Gravity.CENTER_VERTICAL }
    }
    private fun divider(): View = View(this).apply {
        setBackgroundColor(BORDER)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp(1) / 2))
    }
    /** Segmented pill control (theme / intensity): glass track,
     *  raised selected segment. */
    private fun segmented(options: List<String>, selected: String,
                          onPick: (String) -> Unit): View {
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = glassBg(CARD, 1f, 12, BORDER)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        options.forEach { opt ->
            val sel = opt == selected
            track.addView(TextView(this).apply {
                text = opt; textSize = 13.5f; gravity = Gravity.CENTER
                when (opt) {
                    "System" -> setCompoundDrawables(
                        iconDrawable(R.drawable.ic_brightness_6, if (sel) INK else MUTED, 18), null, null, null)
                    "Light" -> setCompoundDrawables(
                        iconDrawable(R.drawable.ic_light_mode, if (sel) INK else MUTED, 18), null, null, null)
                    "Dark" -> setCompoundDrawables(
                        iconDrawable(R.drawable.ic_dark_mode, if (sel) INK else MUTED, 18), null, null, null)
                }
                compoundDrawablePadding = dp(6)
                setTextColor(if (sel) INK else MUTED)
                if (sel) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = if (sel) glassBg(BG, 1f, 9, BORDER)
                    else glassBg(Color.TRANSPARENT, 0f, 9, lens = false)
                minHeight = dp(48); setPadding(dp(8), dp(10), dp(8), dp(10))
                isSelected = sel
                contentDescription = opt + if (sel) ", selected" else ""
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { pressAnim(this); onPick(opt) }
            })
        }
        return track
    }
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        // v3 GlassCard: 20dp radius, CardAlpha tint, v3 hairline border.
        background = glassBg(CARD, 1f, 18, BORDER)
        setPadding(dp(18), dp(18), dp(18), dp(18))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) }
    }
    private fun btn(text: String, primary: Boolean = true, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text; textSize = 15f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); isAllCaps = false
            setTextColor(if (primary) BG else INK)
            background = if (primary) glassBg(INK, 1f, 14)
                else glassBg(BG, 1f, 14, BORDER)
            minHeight = dp(54); stateListAnimator = null
            setPadding(dp(20), dp(14), dp(20), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            withActionIcon(text, if (primary) BG else INK)
            setOnClickListener { pressAnim(this); onClick() }
        }
    private fun bigBtn(text: String, onClick: () -> Unit): Button =
        btn(text, true, onClick).apply {
            textSize = 15f; minHeight = dp(56)
            setPadding(dp(20), dp(14), dp(20), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
    /** Compact equal-width action button for editor action rows. */
    private fun smallBtn(label: String, destructive: Boolean = false,
                         action: () -> Unit) = Button(this).apply {
        text = label; textSize = 13f; isAllCaps = false
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (destructive) RED else INK)
        background = glassBg(BG, 1f, 12, BORDER)
        minHeight = dp(48); stateListAnimator = null
        setPadding(dp(8), dp(10), dp(8), dp(10))
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            .apply { rightMargin = dp(8); topMargin = dp(10) }
        withActionIcon(label, if (destructive) RED else INK, 17)
        setOnClickListener { pressAnim(this); action() }
    }
    private fun actionRow(vararg buttons: Button): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            buttons.forEachIndexed { i, b ->
                if (i == buttons.lastIndex)
                    (b.layoutParams as LinearLayout.LayoutParams).rightMargin = 0
                addView(b)
            }
        }
    private fun pressAnim(v: View) {
        v.animate().scaleX(0.98f).scaleY(0.98f).setDuration(90).withEndAction {
            v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }.start()
    }
    /** True when the user turned animations off system-wide (reduced motion). */
    private fun reducedMotion(): Boolean {
        if (!ValueAnimator.areAnimatorsEnabled()) return true
        return try {
            Settings.Global.getFloat(contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f ||
            Settings.Global.getFloat(contentResolver,
                Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) == 0f
        } catch (_: Exception) { false }
    }
    /**
     * Smooth Manual connection expand/collapse, in place: height + alpha on
     * the body, chevron rotates 0<->180. No render(), so the ScrollView never
     * moves (no scroll jump) and typed values/cursor in the fields survive.
     * A mid-animation tap reverses from the current height/alpha/rotation.
     */
    private fun toggleManual(head: View, body: LinearLayout, chevron: View,
                             subtitle: TextView) {
        manualOpen = !manualOpen
        val open = manualOpen
        subtitle.text = if (open)
            "Use the printer IP from its panel or your router list."
            else "Connect by IP address \u00B7 tap to expand"
        head.contentDescription =
            "Manual connection, " + if (open) "expanded, tap to collapse"
            else "collapsed, tap to expand"
        // Capture where the previous animation had got to, then retire it:
        // bumping the generation makes its end callback a no-op.
        val startH = when {
            body.visibility != View.VISIBLE -> 0
            body.layoutParams.height > 0 -> body.layoutParams.height
            else -> body.height
        }
        val startAlpha = if (body.visibility == View.VISIBLE) body.alpha else 0f
        val startRot = chevron.rotation
        manualAnimGen++; manualAnimator?.cancel(); manualAnimator = null
        val targetRot = if (open) 180f else 0f
        if (reducedMotion()) {
            body.visibility = if (open) View.VISIBLE else View.GONE
            body.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
            body.alpha = 1f; chevron.rotation = targetRot
            body.requestLayout(); return
        }
        // Measure the body's natural height at the card's inner width.
        val cardW = (body.parent as? View)?.let { it.width - it.paddingLeft - it.paddingRight }
            ?.takeIf { it > 0 }
            ?: (resources.displayMetrics.widthPixels - dp(20 + 18) * 2)
        body.measure(View.MeasureSpec.makeMeasureSpec(cardW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val fullH = body.measuredHeight.coerceAtLeast(1)
        val endH = if (open) fullH else 0
        val endAlpha = if (open) 1f else 0f
        body.visibility = View.VISIBLE
        body.layoutParams.height = startH; body.alpha = startAlpha
        body.requestLayout()
        // Duration scales with the distance left to travel, so reversing
        // halfway is proportionally quicker instead of restarting the clock.
        val frac = (kotlin.math.abs(endH - startH).toFloat() / fullH).coerceIn(0.25f, 1f)
        val gen = manualAnimGen
        manualAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ((if (open) 280L else 240L) * frac).toLong().coerceAtLeast(60L)
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { a ->
                if (gen != manualAnimGen) return@addUpdateListener
                val t = a.animatedFraction
                body.layoutParams.height =
                    (startH + (endH - startH) * t).toInt().coerceAtLeast(0)
                body.alpha = startAlpha + (endAlpha - startAlpha) * t
                body.translationY = if (open) -dp(10) * (1f - t) else -dp(6) * t
                chevron.rotation = startRot + (targetRot - startRot) * t
                body.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (gen != manualAnimGen) return
                    manualAnimator = null
                    body.layoutParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    body.alpha = 1f; body.translationY = 0f
                    body.visibility = if (open) View.VISIBLE else View.GONE
                    chevron.rotation = targetRot
                    body.requestLayout()
                }
            })
            start()
        }
    }
    private fun chipRow(options: List<String>, selectedValue: String, onPick: (String) -> Unit): View {
        // Chips wrap onto the next line instead of scrolling sideways, so no
        // option (e.g. "Max area") is ever half-clipped at the card edge.
        val avail = resources.displayMetrics.widthPixels - dp(44)  // page + card padding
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
                text = opt; textSize = 13f; gravity = Gravity.CENTER
                setTextColor(if (sel) BG else MUTED)
                val chipIcon = when (opt) {
                    "Original" -> R.drawable.ic_image
                    "Enhanced" -> R.drawable.ic_auto_fix_high
                    "Grayscale" -> R.drawable.ic_contrast
                    "B&W", "Black & white", "B&W Pro" -> R.drawable.ic_brightness_6
                    "Magic", "Magic Pro", "No Shadow" -> R.drawable.ic_auto_fix_high
                    "Lighten" -> R.drawable.ic_light_mode
                    "Sepia" -> R.drawable.ic_photo
                    "Invert" -> R.drawable.ic_contrast
                    "Color" -> R.drawable.ic_photo
                    "Small", "Balanced", "High" -> R.drawable.ic_compress
                    "A4", "Letter", "Legal", "A5", "Max area" -> R.drawable.ic_description
                    "ID card" -> R.drawable.ic_badge
                    "Document" -> R.drawable.ic_description
                    "Photo" -> R.drawable.ic_photo
                    "Receipt" -> R.drawable.ic_text_snippet
                    "Custom" -> R.drawable.ic_tune
                    "JPEG", "PNG" -> R.drawable.ic_image
                    "PDF" -> R.drawable.ic_picture_as_pdf
                    "https" -> R.drawable.ic_verified
                    "http" -> R.drawable.ic_link
                    else -> 0 }
                if (chipIcon != 0) {
                    setCompoundDrawables(iconDrawable(chipIcon,
                        if (sel) BG else MUTED, 16), null, null, null)
                    compoundDrawablePadding = dp(6) }
                if (sel) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = if (sel) glassBg(INK, 1f, 999)
                    else glassBg(BG, 1f, 999, BORDER)
                setPadding(dp(14), dp(8), dp(14), dp(8)); minHeight = dp(48)
                isSelected = sel
                contentDescription = opt + if (sel) ", selected" else ""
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
        wrap.addView(tv(label, 12.5f, MUTED, true).apply {
            val icon = when {
                "IP" in label -> R.drawable.ic_router
                "Port" in label -> R.drawable.ic_link
                "path" in label.lowercase() -> R.drawable.ic_folder_open
                else -> R.drawable.ic_edit }
            setCompoundDrawables(iconDrawable(icon, MUTED, 16), null, null, null)
            compoundDrawablePadding = dp(6) })
        val et = EditText(this).apply {
            setText(value); this.hint = hint; textSize = 15f; setTextColor(INK)
            setHintTextColor(GlassTokens.withAlpha(MUTED, 0.7f))
            background = glassBg(BG, 1f, 12, BORDER)
            setPadding(dp(14), dp(12), dp(14), dp(12)); minHeight = dp(52)
            if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6); bottomMargin = dp(14) }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: "") }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        wrap.addView(et); return wrap
    }
    /** Liquid Glass v3 toggle (Views): track 51x31 pill, on
     *  #30C453@0.62, off neutral@0.34, thumb 27 white@0.94 with
     *  white 0.7 border, travel 0->20dp, tap + drag. No stock Switch. */
    private inner class GlassSwitchView(
        private var checked: Boolean,
        private val onChange: (Boolean) -> Unit) : View(this@MainActivity) {
        private var travel = if (checked) 1f else 0f
        private var animator: ValueAnimator? = null
        private var downX = 0f; private var dragging = false
        private val trackPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE; strokeWidth = dp(1).toFloat() }
        private val thumbPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = GlassTokens.withAlpha(Color.WHITE,
                if (glassOn) GlassTokens.TOGGLE_THUMB_ALPHA else 1f) }
        init {
            isClickable = true; isFocusable = true
            contentDescription = if (checked) "On" else "Off"
            layoutParams = LinearLayout.LayoutParams(dp(50), dp(48))
        }
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(50), dp(48))
        private fun animateTo(target: Float) {
            animator?.cancel()
            if (reducedMotion()) { travel = target; invalidate(); return }
            animator = ValueAnimator.ofFloat(travel, target).apply {
                duration = 260
                interpolator = android.view.animation.OvershootInterpolator(1.1f)
                addUpdateListener { travel = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        private fun setChecked(v: Boolean, notify: Boolean) {
            val changed = v != checked; checked = v
            contentDescription = if (checked) "On" else "Off"
            animateTo(if (checked) 1f else 0f)
            if (notify && changed) onChange(v)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; dragging = false; return true }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(e.x - downX) > dp(6)) dragging = true
                    if (dragging) {
                        travel = (e.x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) setChecked(e.x > width / 2f, true)
                    else setChecked(!checked, true)
                    dragging = false; performClick(); return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    animateTo(if (checked) 1f else 0f); dragging = false; return true }
            }
            return super.onTouchEvent(e)
        }
        override fun performClick(): Boolean { super.performClick(); return true }
        override fun onDraw(canvas: android.graphics.Canvas) {
            val trackH = dp(30).toFloat(); val top = (height - trackH) / 2f
            val rect = android.graphics.RectF(0f, top, width.toFloat(), top + trackH)
            val r = trackH / 2f
            trackPaint.color = if (checked) GlassTokens.TOGGLE_ON
                else GlassTokens.withAlpha(MUTED, 0.35f)
            canvas.drawRoundRect(rect, r, r, trackPaint)
            borderPaint.color = GlassTokens.withAlpha(Color.WHITE, 0.45f)
            canvas.drawRoundRect(rect, r, r, borderPaint)
            val thumbR = dp(26) / 2f
            val cx = dp(2) + thumbR + travel.coerceIn(0f, 1f) * dp(20)
            val cy = height / 2f
            thumbPaint.setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(),
                Color.argb(50, 0, 0, 0))
            canvas.drawCircle(cx, cy, thumbR, thumbPaint)
            borderPaint.color = GlassTokens.withAlpha(Color.WHITE, 0.7f)
            canvas.drawCircle(cx, cy, thumbR, borderPaint)
        }
    }
    private fun toggleRow(label: String, sub: String, value: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8)); minimumHeight = dp(56)
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(matIcon(when {
            "Glass" in label -> R.drawable.ic_auto_fix_high
            "Duplex" in label -> R.drawable.ic_swap_horiz
            "certificate" in label.lowercase() -> R.drawable.ic_verified
            else -> R.drawable.ic_settings }, MUTED, 22).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                rightMargin = dp(12); gravity = Gravity.CENTER_VERTICAL } })
        texts.addView(tv(label, 14.5f, INK))
        if (sub.isNotEmpty()) texts.addView(tv(sub, 12.5f, MUTED)
            .apply { setPadding(0, dp(2), 0, 0) })
        row.addView(texts)
        row.addView(GlassSwitchView(value, onChange).apply {
            contentDescription = label + if (value) ", on" else ", off" })
        return row
    }
    private fun header(): View {
        // Approved mockup brand row: small bold wordmark, muted suffix,
        // version right. No logo tile, no pill.
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(30) }
        }
        val brand = TextView(this).apply {
            text = android.text.SpannableString("Xscanner \u00B7 Network + Camera scanner").apply {
                setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, 8, 0)
                setSpan(android.text.style.ForegroundColorSpan(MUTED), 8, length, 0)
            }
            textSize = 15f; setTextColor(INK)
            layoutParams = LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(brand)
        row.addView(tv("v$currentVersionName", 11f, MUTED))
        return row
    }
    private fun bannerView(): View? {
        val b = banner ?: return null
        return TextView(this).apply {
            text = b; textSize = 13.5f
            setCompoundDrawables(iconDrawable(
                if (bannerError) R.drawable.ic_error else R.drawable.ic_info,
                if (bannerError) RED else MUTED, 20), null, null, null)
            compoundDrawablePadding = dp(10)
            setTextColor(if (bannerError) RED else INK)
            background = glassBg(CARD, 1f, 14, BORDER)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener { banner = null; render() }
        }
    }
    private fun showBanner(msg: String, error: Boolean = false) {
        banner = msg; bannerError = error; render()
    }
    /** Glass toast pill (kit: PanelAlpha overlay above the bottom bar,
     *  auto-dismiss ~2.6s) instead of the system Toast. */
    private fun toast(msg: String) {
        try {
            val decor = window.decorView as? ViewGroup
                ?: throw IllegalStateException("no decor")
            decor.findViewWithTag<View>("glassToast")?.let { decor.removeView(it) }
            val pill = TextView(this).apply {
                tag = "glassToast"; text = msg; textSize = 13f
                setCompoundDrawables(iconDrawable(
                    if ("denied" in msg || "failed" in msg || "No " in msg)
                        R.drawable.ic_info else R.drawable.ic_check, BG, 18), null, null, null)
                compoundDrawablePadding = dp(8)
                setTextColor(BG); gravity = Gravity.CENTER
                background = glassBg(INK, 1f, 999)
                setPadding(dp(18), dp(12), dp(18), dp(12))
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                    leftMargin = dp(24); rightMargin = dp(24)
                    bottomMargin = dp(84) + navInset
                }
                alpha = 0f
            }
            decor.addView(pill)
            pill.animate().alpha(1f).setDuration(180).start()
            pill.postDelayed({
                pill.animate().alpha(0f).setDuration(220)
                    .withEndAction { (pill.parent as? ViewGroup)?.removeView(pill) }
                    .start()
            }, 2600L)
        } catch (_: Throwable) {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
    }

    // ---------- page delete + Undo (v0.7.3) ----------
    /**
     * Delete the page at [index] immediately (thumbnail X badge and
     * the editor Delete button share this path) and offer Undo for a
     * few seconds. The page object and its file stay alive until the
     * Undo bar expires, so Undo restores the page at the same index
     * with its edits and source intact. Selection moves to the
     * neighbour page; deleting the last page shows the empty state.
     * Session autosave runs through saveRender() either way.
     */
    private fun deletePageAt(index: Int) {
        // Only one Undo slot: a new delete settles the previous one.
        finalizePendingDelete()
        val deleted = PageDeleteLogic.deleteAt(pages, index, selected) ?: return
        pendingDeleted = deleted
        selected = deleted.newSelected
        saveRender()
        showUndoBar(index + 1)
        val expire = Runnable { finalizePendingDelete() }
        undoExpire = expire
        undoHandler.postDelayed(expire, 6000L)
    }
    private fun undoDeletePage() {
        val deleted = pendingDeleted ?: return
        undoExpire?.let { undoHandler.removeCallbacks(it) }; undoExpire = null
        pendingDeleted = null
        dismissUndoBar()
        selected = PageDeleteLogic.undo(pages, deleted)
        saveRender()
        toast("Page ${deleted.index + 1} restored")
    }
    /** Undo window over: remove the bar and delete the page file,
     *  unless a remaining page (a duplicate) still uses that file. */
    private fun finalizePendingDelete() {
        undoExpire?.let { undoHandler.removeCallbacks(it) }; undoExpire = null
        dismissUndoBar()
        val deleted = pendingDeleted ?: return
        pendingDeleted = null
        val stillUsed = pages.map { it.file } + ocrPageItems.map { it.file }
        if (PageDeleteLogic.shouldDeleteFile(deleted.page.file, stillUsed)) {
            val file = File(deleted.page.file)
            io.execute { try { file.delete() } catch (_: Throwable) {} }
        }
    }
    private fun dismissUndoBar() {
        try {
            val decor = window.decorView as? ViewGroup ?: return
            decor.findViewWithTag<View>("undoBar")?.let { decor.removeView(it) }
        } catch (_: Throwable) { /* bar already gone */ }
    }
    /** Snackbar-like bar above the bottom nav: "Page N deleted" + Undo.
     *  Auto-dismisses when the delete is finalized (6s). */
    private fun showUndoBar(pageNumber: Int) {
        try {
            val decor = window.decorView as? ViewGroup
                ?: throw IllegalStateException("no decor")
            decor.findViewWithTag<View>("undoBar")?.let { decor.removeView(it) }
            decor.findViewWithTag<View>("glassToast")?.let { decor.removeView(it) }
            val bar = LinearLayout(this).apply {
                tag = "undoBar"
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = glassBg(INK, 1f, 16)
                elevation = dp(6).toFloat()
                setPadding(dp(16), dp(6), dp(6), dp(6))
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                    leftMargin = dp(16); rightMargin = dp(16)
                    bottomMargin = dp(84) + navInset
                }
                addView(tv("Page $pageNumber deleted", 14f, BG).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(Button(this@MainActivity).apply {
                    text = "Undo"; isAllCaps = false; textSize = 14f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(INK)
                    background = glassBg(BG, 1f, 12)
                    minHeight = dp(48); minWidth = dp(76)
                    stateListAnimator = null
                    contentDescription = "Undo delete page $pageNumber"
                    setOnClickListener { undoDeletePage() }
                })
                if (!reducedMotion()) alpha = 0f
            }
            decor.addView(bar)
            if (!reducedMotion())
                bar.animate().alpha(1f).setDuration(180).start()
            bar.announceForAccessibility(
                "Page $pageNumber deleted. Undo available.")
        } catch (_: Throwable) {
            // No overlay possible: the delete already happened and was
            // autosaved; say so plainly instead of failing silently.
            toast("Page $pageNumber deleted")
        }
    }
    /**
     * Small circular X badge for a page thumbnail's top-right corner:
     * a 24dp circle (INK fill, BG icon + hairline ring, so it reads
     * in light and dark theme over any page image) inside a 48dp
     * touch target. The target consumes its own taps and long-press,
     * so it never selects the page or starts drag-reorder.
     */
    private fun deletePageBadge(index: Int): View {
        val badge = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(INK)
                setStroke(dp(1), BG)
            }
            elevation = dp(3).toFloat()
            layoutParams = FrameLayout.LayoutParams(dp(24), dp(24),
                Gravity.TOP or Gravity.END)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_close); setColorFilter(BG)
                contentDescription = null
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                layoutParams = FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER)
            })
        }
        return FrameLayout(this).apply {
            contentDescription = "Delete page ${index + 1}"
            isClickable = true; isFocusable = true
            layoutParams = FrameLayout.LayoutParams(dp(48), dp(48),
                Gravity.TOP or Gravity.END)
            addView(badge)
            setOnClickListener { deletePageAt(index) }
            // Long-press on the X must not start thumbnail reorder.
            setOnLongClickListener { true }
        }
    }

    // ---------- shell ----------
    private fun render() {
        if (camStage == 4) { renderCameraScreen(); return }
        // A rebuild replaces the view tree; any in-flight Manual connection
        // animation belongs to the old tree and must not touch the new one.
        // manualOpen already holds the target state, so the new tree is right.
        manualAnimGen++; manualAnimator?.cancel(); manualAnimator = null
        // Preserve scroll: remember where the outgoing screen was scrolled to,
        // so chip/toggle/theme clicks (which re-render) never jump to top.
        val prevScreen = renderedScreen
        val oldScroll = activeScroll
        activeScroll?.let { sv -> prevScreen?.let { scrollPositions[it] = sv.scrollY } }
        val sameScreen = prevScreen == screen
        saveSaved()
        // Ambient backdrop: faint accent glows behind the translucent
        // glass so surfaces read as liquid glass, not flat cards.
        val root = FrameLayout(this).apply {
            setBackgroundColor(BG)
        }
        try {
            window.statusBarColor = BG
            window.navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 30) {
                val c = window.insetsController
                val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                c?.setSystemBarsAppearance(if (dark) 0 else mask, mask)
            }
        } catch (_: Throwable) { /* bar colors are cosmetic only */ }
        val scroll = PageScrollView().apply {
            isFillViewport = true
            setOnScrollChangeListener { _, _, y, _, _ -> scrollPositions[screen] = y }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // top clears the status bar, bottom (96dp + nav inset) clears the
            // floating bottom nav so the Scan button is never under it
            setPadding(dp(22), dp(18) + statusInset, dp(22), dp(92) + navInset)
        }
        col.addView(header())
        bannerView()?.let { col.addView(it) }
        if (updateTag.isNotEmpty() && !updateDismissed) col.addView(updateCard())
        if (busy) col.addView(card().apply {
            if (busyProgress >= 0) {
                addView(ProgressBar(this@MainActivity, null,
                    android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100; progress = busyProgress
                    progressTintList = ColorStateList.valueOf(INK)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(10))
                })
                addView(tv("$busyProgress%", 18f, INK, true).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) })
            } else addView(ProgressBar(this@MainActivity).apply {
                indeterminateTintList = ColorStateList.valueOf(INK)
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { gravity = Gravity.CENTER_HORIZONTAL }
            })
            addView(tv(busyText, 14f, MUTED).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) })
            if (scanning) addView(btn("Cancel scan", false) {
                Escl.cancel(); busyText = "Cancelling…"; render()
            })
        })
        if (screen != Screen.EDIT && camStage == 0 && shownBitmaps.isNotEmpty()) {
            editGen++; recycleLater(shownBitmaps.toList()); shownBitmaps.clear()
        }
        try {
            when {
                toolScreen == "all" -> allToolsScreen(col)
                toolScreen == "pdf" -> pdfToolsScreen(col)
                toolScreen == "extract" -> extractScreen(col)
                camStage == 1 -> addPagesScreen(col)
                camStage == 2 -> cornersScreen(col)
                camStage == 3 -> filterScreen(col)
                screen == Screen.HOME -> home(col)
                screen == Screen.SCANNER -> scannerScreen(col)
                screen == Screen.EDIT -> editScreen(col)
                screen == Screen.HISTORY -> historyScreen(col)
                screen == Screen.SETTINGS -> settingsScreen(col)
            }
        } catch (e: Throwable) {
            // Last line of defence: a bad page/screen must not close the app.
            if (e is OutOfMemoryError) System.gc()
            col.addView(card().apply {
                addView(tv("This screen could not be shown", 15f, INK, true))
                addView(tv("Your pages are saved. Go Home and try again; " +
                    "if it repeats, export or clear the document.", 12f, MUTED))
                addView(btn("Go Home") { screen = Screen.HOME; render() })
                if (pages.isNotEmpty()) addView(btn("Clear document", false) {
                    finalizePendingDelete()
                    pages.forEach { File(it.file).delete() }; pages.clear()
                    selected = 0; Store.saveSession(this@MainActivity, pages)
                    screen = Screen.HOME; render()
                })
            })
        }
        scroll.addView(col)
        root.addView(scroll)
        // Bottom nav is a SIBLING of the scrolling/sliding content, added
        // last so it stays on top: only col (and the outgoing oldCol)
        // ever get translationX, so the nav bar itself stays FIXED while
        // pages slide/swipe underneath it. Only its indicator pill moves.
        val nav = bottomNav()
        nav.translationX = 0f
        // Decorative frosted glow behind the floating nav (API 31+
        // RenderEffect blur on this glow layer only; the nav itself
        // and all readable content stay unblurred).
        val navGlow = View(this).apply {
            visibility = View.GONE
            background = glassBg(BG, 0f, 0, lens = false)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64), Gravity.BOTTOM
            ).apply { leftMargin = dp(24); rightMargin = dp(24)
                bottomMargin = dp(10) + navInset }
        }
        applyGlowBlur(navGlow)
        root.addView(navGlow)
        root.addView(nav)
        if (screen == Screen.HOME && camStage == 0 && toolScreen.isEmpty()) {
            root.addView(FrameLayout(this).apply {
                background = glassBg(INK, 1f, 999)
                contentDescription = "Scan with camera"
                layoutParams = FrameLayout.LayoutParams(dp(62), dp(62),
                    Gravity.BOTTOM or Gravity.END).apply {
                    rightMargin = dp(20); bottomMargin = dp(92) + navInset }
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_photo_camera); setColorFilter(BG)
                    layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER) })
                setOnClickListener { pressAnim(this); openCameraMode("Scan") }
            })
        }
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
                col.setPadding(dp(22), dp(18) + statusInset, dp(22), dp(92) + navInset)
                (nav.layoutParams as FrameLayout.LayoutParams).bottomMargin = 0
                (navGlow.layoutParams as FrameLayout.LayoutParams).bottomMargin = dp(10) + navInset
                nav.requestLayout(); navGlow.requestLayout()
            }
            insets
        }
        setContentView(root)
        root.requestApplyInsets()
        activeScroll = scroll; activeCol = col; renderedScreen = screen
        val restoreY = scrollPositions[screen] ?: 0
        if (restoreY > 0) {
            // Restore after layout so content height is known; double-post
            // covers banner/update-card height changes in the same frame.
            scroll.post { scroll.scrollTo(0, restoreY)
                scroll.post { if (scroll.scrollY != restoreY) scroll.scrollTo(0, restoreY) } }
        }
        if (!sameScreen && prevScreen != null && !reducedMotion()) {
            // True pager slide: the new page enters from a full screen width
            // on the side its tab sits, while the old page slides out the
            // opposite side in the same motion. A finger swipe hands over
            // mid-drag (pendingEnterFromPx) so the page keeps following the
            // finger with no jump. Same-screen re-renders never animate.
            val order = Screen.values().toList()
            val dir = if (order.indexOf(screen) >= order.indexOf(prevScreen)) 1 else -1
            val width = resources.displayMetrics.widthPixels.toFloat()
            val enterFrom = pendingEnterFromPx ?: (dir * width)
            pendingEnterFromPx = null
            val dur = (340f * kotlin.math.abs(enterFrom) / width)
                .toLong().coerceIn(180L, 340L)
            col.translationX = enterFrom
            col.animate().translationX(0f).setDuration(dur)
                .setInterpolator(DecelerateInterpolator(1.4f)).start()
            if (oldScroll != null && oldScroll !== scroll) {
                (oldScroll.parent as? ViewGroup)?.removeView(oldScroll)
                oldScroll.layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT)
                root.addView(oldScroll, 0)
                val oldCol = oldScroll.getChildAt(0)
                oldCol?.translationX = enterFrom - dir * width
                oldCol?.animate()?.translationX(-dir * width)?.setDuration(dur)
                    ?.setInterpolator(DecelerateInterpolator(1.4f))
                    ?.withEndAction { root.removeView(oldScroll) }?.start()
                    ?: root.removeView(oldScroll)
            }
        } else pendingEnterFromPx = null
    }
    private fun updateNotesText(): String = updateNotes.lineSequence()
        .map { it.trim().trimStart('#', '-', '*', ' ') }.filter { it.isNotEmpty() }
        .joinToString("\n") { "\u2022 $it" }.ifBlank { "\u2022 Bug fixes and improvements" }
    private fun updateCard(): View = card().apply {
        addView(titleRow(R.drawable.ic_system_update, "Update available: v$updateTag"))
        addView(bodyText("You have v$currentVersionName. What's new:")
            .apply { setPadding(0, dp(4), 0, dp(6)) })
        addView(ScrollView(this@MainActivity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(110))
            addView(tv(updateNotesText(), 13.5f, MUTED))
        })
        addView(btn("Download & install update") { downloadUpdate(updateUrl) })
        addView(btn("Later", false) { updateDismissed = true; render() })
    }
    /**
     * Update popup: fixed-size frosted glass card (kit UpdateCard
     * 340dp wide, UpdateCardAlpha) with a swipeable feature list —
     * release-note bullets paged 3 per page, swipe or tap the dots'
     * sides to slide between pages. Shown once per new version when
     * the background check finds it; the inline card stays as backup.
     */
    private fun showUpdatePopup() {
        if (isFinishing || updateTag.isEmpty()) return
        val bullets = updateNotes.lineSequence()
            .map { it.trim().trimStart('#', '-', '*', ' ') }
            .filter { it.isNotEmpty() }.toList()
            .ifEmpty { listOf("Bug fixes and improvements") }
        val pages = bullets.chunked(3)
        var page = 0
        val dialog = android.app.Dialog(this)
        val cardW = minOf(dp(GlassTokens.UPDATE_CARD_WIDTH_DP),
            resources.displayMetrics.widthPixels - dp(32))
        val cardH = minOf(dp(GlassTokens.UPDATE_CARD_HEIGHT_DP),
            (resources.displayMetrics.heightPixels * 0.82f).toInt())
        val featureTv = tv("", 13.5f, INK).apply {
            setLineSpacing(0f, 1.3f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val dotsTv = tv("", 13f, INK, true).apply { gravity = Gravity.CENTER }
        fun showPage() {
            featureTv.text = pages[page].joinToString("\n\n") { "\u2022 $it" }
            dotsTv.text = pages.indices.joinToString("  ") {
                if (it == page) "\u25CF" else "\u25CB" }
            dotsTv.contentDescription =
                "Feature page ${page + 1} of ${pages.size}. Swipe to see more."
        }
        fun slideTo(target: Int) {
            val t = target.coerceIn(0, pages.lastIndex)
            if (t == page) return
            val dir = if (t > page) 1 else -1
            page = t
            featureTv.animate().cancel()
            featureTv.alpha = 1f; featureTv.translationX = 0f
            if (reducedMotion()) { showPage(); return }
            featureTv.animate().translationX(-dir * dp(36).toFloat()).alpha(0f)
                .setDuration(140).withEndAction {
                    showPage()
                    featureTv.translationX = dir * dp(36).toFloat()
                    featureTv.animate().translationX(0f).alpha(1f)
                        .setDuration(200)
                        .setInterpolator(DecelerateInterpolator(1.6f)).start()
                }.start()
            showPageDotsOnly(dotsTv, pages.size, page)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassBg(BG, 1f, 20, BORDER)
            setPadding(dp(20), dp(18), dp(20), dp(16))
            layoutParams = FrameLayout.LayoutParams(cardW, cardH)
            addView(titleRow(R.drawable.ic_system_update, "Update available"))
            addView(tv("v$currentVersionName \u2192 v$updateTag", 13f, TEAL, true)
                .apply { setPadding(0, dp(4), 0, dp(10)) })
            addView(tv("What's new:", 12.5f, MUTED)
                .apply { setPadding(0, 0, 0, dp(8)) })
            // Feature area: scrollable so long notes are never cut,
            // swipe + Prev/Next + dots to page through (buttons below
            // always stay visible — fixed-size card).
            val swipeArea = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = glassBg(CARD, 1f, 14, BORDER)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                addView(ScrollView(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                    addView(featureTv)
                })
                val navRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(8), 0, 0)
                }
                fun pageBtn(label: String, delta: Int) = TextView(this@MainActivity).apply {
                    text = label; textSize = 13f; setTextColor(TEAL)
                    setCompoundDrawables(
                        if (delta < 0) iconDrawable(R.drawable.ic_keyboard_arrow_left, TEAL, 18) else null,
                        null,
                        if (delta > 0) iconDrawable(R.drawable.ic_keyboard_arrow_right, TEAL, 18) else null,
                        null)
                    compoundDrawablePadding = dp(4)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(64)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    setOnClickListener { slideTo(page + delta) }
                }
                navRow.addView(pageBtn("Prev", -1))
                dotsTv.layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                navRow.addView(dotsTv)
                navRow.addView(pageBtn("Next", 1))
                addView(navRow)
                var downX = 0f
                setOnTouchListener { _, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { downX = e.x; false }
                        MotionEvent.ACTION_UP -> {
                            val dx = e.x - downX
                            if (dx < -dp(48)) { slideTo(page + 1); true }
                            else if (dx > dp(48)) { slideTo(page - 1); true }
                            else false
                        }
                        else -> false
                    }
                }
            }
            addView(swipeArea)
            addView(btn("Download & install update") {
                dialog.dismiss(); downloadUpdate(updateUrl) })
            addView(btn("Later", false) { dialog.dismiss() })
        }
        showPage()
        dialog.setContentView(body)
        try {
            dialog.window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            dialog.window?.setLayout(cardW, cardH)
        } catch (_: Throwable) { /* fixed size is best-effort */ }
        dialog.show()
    }
    private fun showPageDotsOnly(dots: TextView, count: Int, page: Int) {
        dots.text = (0 until count).joinToString("  ") {
            if (it == page) "\u25CF" else "\u25CB" }
    }

    /**
     * Content swipe between tabs: horizontal drag anywhere on the page
     * (except Pages editor, sliders, switches, text fields) moves the page
     * with the finger and the nav indicator in proportion; release past
     * 22% of the width or a fast fling switches tab with the slide
     * continuing from the finger position, otherwise it snaps back.
     * Rubber-band resistance at the first/last tab.
     */
    private inner class PageScrollView : ScrollView(this@MainActivity) {
        private var downX = 0f; private var downY = 0f
        private var swiping = false; private var blocked = false
        private var tracker: VelocityTracker? = null
        private fun hitBlocked(v: View, x: Float, y: Float): Boolean {
            if (v.visibility != View.VISIBLE) return false
            if (x < v.left || x > v.right || y < v.top || y > v.bottom) return false
            if (v is SeekBar || v is GlassSwitchView || v is EditText || v is CornerView) return true
            if (v is ViewGroup) for (i in 0 until v.childCount) {
                val c = v.getChildAt(i)
                if (hitBlocked(c, x - v.left + v.scrollX, y - v.top + v.scrollY)) return true
            }
            return false
        }
        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; swiping = false
                    blocked = screen == Screen.EDIT || camStage != 0 || reducedMotion() ||
                        (getChildAt(0)?.let { hitBlocked(it, e.x, e.y + scrollY) } ?: false)
                    tracker?.recycle(); tracker = VelocityTracker.obtain()
                    tracker?.addMovement(e)
                }
                MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(e)
                    if (!blocked && !swiping) {
                        val dx = e.rawX - downX; val dy = e.rawY - downY
                        if (kotlin.math.abs(dx) > dp(12) &&
                            kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.6f) {
                            swiping = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracker?.recycle(); tracker = null
                }
            }
            return super.onInterceptTouchEvent(e)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!swiping) return super.onTouchEvent(e)
            tracker?.addMovement(e)
            val order = Screen.values().toList()
            val sel = order.indexOf(screen)
            val width = resources.displayMetrics.widthPixels.toFloat()
            fun effDx(): Float {
                var dx = e.rawX - downX
                if ((sel == 0 && dx > 0) || (sel == order.lastIndex && dx < 0))
                    dx *= 0.35f  // rubber band at the ends
                return dx
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val dx = effDx()
                    activeCol?.animate()?.cancel()
                    activeCol?.translationX = dx
                    val ind = navIndicatorRef
                    if (ind != null && navCellWidthPx > 0f) {
                        ind.animate().cancel()
                        ind.translationX = (navIndicatorX0 +
                            (sel - dx / width) * navCellWidthPx)
                            .coerceIn(navIndicatorX0,
                                navIndicatorX0 + order.lastIndex * navCellWidthPx)
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    swiping = false
                    val dx = effDx()
                    tracker?.computeCurrentVelocity(1000)
                    val vx = tracker?.xVelocity ?: 0f
                    tracker?.recycle(); tracker = null
                    val target = when {
                        e.actionMasked != MotionEvent.ACTION_UP -> sel
                        (dx < -width * 0.22f || vx < -900f) && sel < order.lastIndex -> sel + 1
                        (dx > width * 0.22f || vx > 900f) && sel > 0 -> sel - 1
                        else -> sel
                    }
                    if (target != sel) {
                        val dir = if (target > sel) 1 else -1
                        pendingEnterFromPx = dir * width + dx
                        pendingIndicatorFromPx = navIndicatorRef?.translationX
                        screen = order[target]; render()
                    } else {
                        activeCol?.animate()?.translationX(0f)?.setDuration(240)
                            ?.setInterpolator(DecelerateInterpolator(1.6f))?.start()
                        val ind = navIndicatorRef
                        if (ind != null && navCellWidthPx > 0f)
                            ind.animate()
                                .translationX(navIndicatorX0 + sel * navCellWidthPx)
                                .setDuration(240)
                                .setInterpolator(DecelerateInterpolator(1.6f)).start()
                    }
                    return true
                }
            }
            return true
        }
    }
    private fun bottomNav(): View {
        val items = listOf(
            Triple(Screen.HOME, R.drawable.ic_home, "Home"),
            Triple(Screen.SCANNER, R.drawable.ic_scanner, "Scanner"),
            Triple(Screen.EDIT, R.drawable.ic_pages, "Pages"),
            Triple(Screen.HISTORY, R.drawable.ic_history, "History"),
            Triple(Screen.SETTINGS, R.drawable.ic_settings, "Settings")
        )
        val selIndex = items.indexOfFirst { it.first == screen }.coerceAtLeast(0)
        // Outer frame holds a sliding indicator pill behind the cells. The
        // indicator glides from the previous tab to the new one, follows
        // the finger during a swipe across the nav, and snaps to the
        // nearest tab on release (switching screens if it changed).
        val nav = FrameLayout(this).apply {
            // Glass bottom bar. NO elevation: kit white-band rule —
            // shadow silhouettes show through translucent glass.
            // v3 tab pill: SurfaceAlpha glass over content, 999 shape.
            // Clean full-width bar (approved mockup): page bg, subtle
            // frosted alpha only when glass is on, top hairline below.
            background = glassBg(BG, if (glassOn) 0.94f else 1f, 0)
            elevation = 0f
            minimumHeight = dp(64) + navInset
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        }
        val indicator = View(this).apply {
            // No visible pill in the clean design; kept (invisible) so
            // swipe tracking math stays identical.
            alpha = 0f
            background = glassBg(BG, 0f, 0, lens = false)
            layoutParams = FrameLayout.LayoutParams(dp(48), dp(50), Gravity.CENTER_VERTICAL)
        }
        nav.addView(indicator)
        val cells = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(10) + navInset)
            minimumHeight = dp(64) + navInset
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        nav.addView(cells)
        fun cellWidth(): Float =
            if (nav.width > 0) (nav.width - dp(12)).toFloat() / items.size else 0f
        fun indicatorX(index: Int): Float =
            dp(6) + index * cellWidth() + dp(3)
        fun placeIndicator(index: Int, animate: Boolean) {
            nav.post {
                val cw = cellWidth(); if (cw <= 0f) return@post
                val lp = indicator.layoutParams as FrameLayout.LayoutParams
                lp.width = (cw - dp(6)).toInt().coerceAtLeast(dp(40))
                lp.height = dp(50)
                indicator.layoutParams = lp
                val target = indicatorX(index)
                navIndicatorRef = indicator; navCellWidthPx = cw
                navIndicatorX0 = indicatorX(0)
                val fromPx = pendingIndicatorFromPx; pendingIndicatorFromPx = null
                if (animate && !reducedMotion() &&
                    (prevNavIndex != index || fromPx != null)) {
                    indicator.translationX = fromPx ?: indicatorX(prevNavIndex)
                    indicator.animate().translationX(target).setDuration(320)
                        .setInterpolator(DecelerateInterpolator(1.8f)).start()
                } else {
                    indicator.animate().cancel()
                    indicator.translationX = target
                }
                prevNavIndex = index
            }
        }
        items.forEachIndexed { index, (scr, icon, label) ->
            val sel = screen == scr
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                contentDescription = label + if (sel) ", selected tab" else ", tab"
                isSelected = sel; minimumHeight = dp(56)
                setOnClickListener { pressAnim(this); screen = scr; render() }
            }
            // Swipe across the nav: indicator follows the finger, release
            // snaps to the nearest tab. A plain tap still clicks normally.
            var downX = 0f; var downY = 0f; var swiping = false
            cell.setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX; downY = e.rawY; swiping = false; false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - downX; val dy = e.rawY - downY
                        if (!swiping && kotlin.math.abs(dx) > dp(14) &&
                            kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.4f) {
                            swiping = true
                            indicator.animate().cancel()
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        if (swiping) {
                            val cw = cellWidth()
                            if (cw > 0f) {
                                val minX = indicatorX(0)
                                val maxX = indicatorX(items.lastIndex)
                                indicator.translationX =
                                    (indicatorX(selIndex) + dx).coerceIn(minX, maxX)
                            }
                            true
                        } else false
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (swiping) {
                            swiping = false
                            val cw = cellWidth()
                            val nearest = if (cw > 0f)
                                ((indicator.translationX - dp(6) - dp(3)) / cw)
                                    .let { kotlin.math.round(it).toInt() }
                                    .coerceIn(0, items.lastIndex) else selIndex
                            if (e.actionMasked == MotionEvent.ACTION_UP &&
                                nearest != selIndex) {
                                pendingIndicatorFromPx = indicator.translationX
                                screen = items[nearest].first; render()
                            } else {
                                // Snap back smoothly.
                                if (reducedMotion()) indicator.translationX = indicatorX(selIndex)
                                else indicator.animate()
                                    .translationX(indicatorX(selIndex))
                                    .setDuration(240)
                                    .setInterpolator(DecelerateInterpolator(1.8f)).start()
                            }
                            true
                        } else false
                    }
                    else -> false
                }
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                alpha = 1f
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                ).apply { leftMargin = dp(3); rightMargin = dp(3); topMargin = dp(2); bottomMargin = dp(2) }
            }
            inner.addView(ImageView(this).apply {
                setImageResource(icon)
                setColorFilter(if (sel) INK else MUTED)
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                if (sel && !reducedMotion()) {
                    scaleX = 0.82f; scaleY = 0.82f
                    animate().scaleX(1f).scaleY(1f).setDuration(300)
                        .setInterpolator(DecelerateInterpolator(1.8f)).start()
                }
            })
            inner.addView(tv(label, 11f, if (sel) INK else MUTED, sel).apply {
                gravity = Gravity.CENTER
                setSingleLine(true)
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { gravity = Gravity.CENTER_HORIZONTAL }
            })
            cell.addView(inner)
            cells.addView(cell)
        }
        nav.addView(View(this).apply {
            setBackgroundColor(BORDER)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp(1) / 2), Gravity.TOP)
        })
        placeIndicator(selIndex, animate = true)
        return nav
    }

    private fun saveSaved() {
        val e = getSharedPreferences("xscanner", MODE_PRIVATE).edit()
        val ep0 = endpoint
        if (ep0 != null) e.putString("host", ep0.host).putInt("port", ep0.port)
            .putString("scheme", ep0.scheme).putString("path", ep0.path)
            .putString("name", ep0.name).putBoolean("selfSigned", ep0.allowSelfSigned)
        else listOf("host", "port", "scheme", "path", "name", "selfSigned")
            .forEach { e.remove(it) }  // disconnect/remove must not resurrect on restart
        val arr = JSONArray()
        savedScanners.forEach { sv ->
            arr.put(JSONObject()
                .put("name", sv.ep.name).put("host", sv.ep.host).put("port", sv.ep.port)
                .put("scheme", sv.ep.scheme).put("path", sv.ep.path)
                .put("selfSigned", sv.ep.allowSelfSigned)
                .put("lastUsed", sv.lastUsed).put("lastSeen", sv.lastSeen)
                .put("online", sv.online ?: JSONObject.NULL)
                .put("statusText", sv.statusText).put("serial", sv.serial))
        }
        e.putString("savedScanners", arr.toString())
        e.putString("theme", themeMode)
        e.putBoolean("glassOn", glassOn)
        e.putFloat("glassIntensity", glassIntensity)
        e.putBoolean("hasChoice", choiceSaved)
        e.putString("source", choice.source).putInt("dpi", choice.dpi)
            .putString("color", choice.colorMode).putString("format", choice.format)
        e.putString("camFilter", camFilter).putString("camPageSize", camPageSize)
            .putBoolean("autoCapture", autoCapture)
            .putString("exportQuality", exportQuality)
        e.putString("preset", presetName)
            .putString("page", choice.pageName).putInt("w", choice.width300)
            .putInt("h", choice.height300).putBoolean("duplex", choice.duplex).apply()
    }
    private fun loadSaved() {
        val pr = getSharedPreferences("xscanner", MODE_PRIVATE)
        pr.getString("host", null)?.let { host ->
            endpoint = ScannerEndpoint(pr.getString("name", "Scanner") ?: "Scanner", host,
                pr.getInt("port", 443), pr.getString("scheme", "https") ?: "https",
                pr.getString("path", "/eSCL") ?: "/eSCL", pr.getBoolean("selfSigned", false))
        }
        savedScanners.clear()
        try {
            val arr = JSONArray(pr.getString("savedScanners", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val host = o.optString("host"); if (host.isBlank()) continue
                savedScanners.add(SavedScanner(
                    ScannerEndpoint(o.optString("name", "Scanner"), host,
                        o.optInt("port", 443), o.optString("scheme", "https"),
                        o.optString("path", "/eSCL"), o.optBoolean("selfSigned", false)),
                    o.optLong("lastUsed"), o.optLong("lastSeen"),
                    if (o.isNull("online")) null else o.optBoolean("online"),
                    o.optString("statusText"), o.optString("serial")))
            }
        } catch (_: Exception) { /* corrupt list: start fresh, legacy below still migrates */ }
        // Migrate the pre-v0.1.8 single remembered printer into the saved list.
        endpoint?.let { ep ->
            if (savedScanners.none { savedKey(it.ep) == savedKey(ep) })
                savedScanners.add(SavedScanner(ep.copy()))
        }
        savedScanners.sortByDescending { it.lastUsed }
        themeMode = pr.getString("theme", "System") ?: "System"
        glassOn = pr.getBoolean("glassOn", true)
        glassIntensity = GlassTokens.clampIntensity(pr.getFloat("glassIntensity", 1f))
        choiceSaved = pr.getBoolean("hasChoice", false) || pr.contains("source")
        choice.source = pr.getString("source", "Flatbed") ?: "Flatbed"
        choice.dpi = pr.getInt("dpi", 300); choice.colorMode = pr.getString("color", "RGB24") ?: "RGB24"
        choice.format = pr.getString("format", "image/jpeg") ?: "image/jpeg"
        presetName = pr.getString("preset", "Custom") ?: "Custom"
        choice.pageName = pr.getString("page", "A4") ?: "A4"
        choice.width300 = pr.getInt("w", 2480); choice.height300 = pr.getInt("h", 3508)
        choice.duplex = pr.getBoolean("duplex", false)
        camFilter = pr.getString("camFilter", "Enhanced") ?: "Enhanced"
        if (camFilter !in DocProcess.FILTERS) camFilter = "Enhanced"
        camPageSize = pr.getString("camPageSize", "A4") ?: "A4"
        autoCapture = pr.getBoolean("autoCapture", false)
        exportQuality = pr.getString("exportQuality", "Balanced") ?: "Balanced"
        exportPageName = choice.pageName
        exportW300 = choice.width300; exportH300 = choice.height300
    }

    // Remember the exact source/settings the moment they are chosen or used,
    // so Pages "+" (and an app restart) reuses them with no reselection.
    private fun persistChoice() { choiceSaved = true; saveSaved() }

    // ---------- Saved scanners ----------
    private fun normName(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")
    private fun rememberScanner(ep: ScannerEndpoint, statusText: String = "",
                                serial: String = "") {
        val now = System.currentTimeMillis()
        // Re-match by host, else serial, else model name: an IP change
        // after a router restart updates the saved entry, no duplicate.
        val existing = savedScanners.firstOrNull { savedKey(it.ep) == savedKey(ep) }
            ?: savedScanners.firstOrNull {
                serial.isNotEmpty() && it.serial.isNotEmpty() && it.serial == serial }
            ?: savedScanners.firstOrNull {
                normName(it.ep.name).isNotEmpty() &&
                    normName(it.ep.name) == normName(ep.name) }
        if (existing == null) {
            savedScanners.add(SavedScanner(ep.copy(), now, now, true, statusText, serial))
        } else {
            existing.ep = ep.copy(); existing.lastUsed = now; existing.lastSeen = now
            existing.online = true
            if (serial.isNotEmpty()) existing.serial = serial
            if (statusText.isNotEmpty()) existing.statusText = statusText
        }
        savedScanners.sortByDescending { it.lastUsed }
        saveSaved()
    }
    private fun markSeen(ep: ScannerEndpoint, statusText: String = "") {
        val sv = savedScanners.firstOrNull { savedKey(it.ep) == savedKey(ep) } ?: return
        sv.lastSeen = System.currentTimeMillis(); sv.online = true
        if (statusText.isNotEmpty()) sv.statusText = statusText
        saveSaved()
    }
    private fun removeSaved(sv: SavedScanner) {
        GlassAlertBuilder()
            .setTitle("Remove saved scanner?")
            .setMessage("${sv.ep.name}\n${sv.ep.scheme}://${sv.ep.host}:${sv.ep.port}${sv.ep.path}\n\n" +
                "It will be removed from this phone. You can add it again with Search Wi-Fi or Manual connection.")
            .setPositiveButton("Remove") { _, _ ->
                savedScanners.removeAll { savedKey(it.ep) == savedKey(sv.ep) }
                if (endpoint?.let { savedKey(it) } == savedKey(sv.ep)) {
                    endpoint = null; caps = null; status = null
                }
                saveSaved(); render(); toast("Saved scanner removed")
            }
            .setNegativeButton("Cancel", null).show()
    }
    // Auto online/offline check for every saved scanner (parallel, short
    // timeouts). Runs on open, on resume, every 45s, entering Settings, and
    // from the Refresh button. Silent: no banner, no scroll jump.
    private fun checkSavedScanners(force: Boolean = false) {
        if (savedScanners.isEmpty() || scanning) return
        val now = System.currentTimeMillis()
        if (!force && now - lastSavedCheckAt < 10_000L) return
        lastSavedCheckAt = now
        val targets = savedScanners.map { it.ep.copy() }
        targets.forEach { checkingSaved.add(savedKey(it)) }
        if (screen == Screen.SETTINGS) render()
        targets.forEach { ep ->
            io.execute {
                var online = false; var stText = ""
                try {
                    val st = Escl.status(ep, 2500, 3500)
                    online = true; stText = st.human()
                } catch (_: Exception) {
                    try { Escl.capabilities(ep, 2500, 3500); online = true }
                    catch (_: Exception) { online = false }
                }
                runOnUiThread {
                    checkingSaved.remove(savedKey(ep))
                    savedScanners.firstOrNull { savedKey(it.ep) == savedKey(ep) }?.let { sv ->
                        sv.online = online
                        if (online) {
                            sv.lastSeen = System.currentTimeMillis()
                            if (stText.isNotEmpty()) sv.statusText = stText
                        }
                    }
                    saveSaved()
                    // Re-render once when all checks finish (not per scanner),
                    // so typing in the manual form is not disturbed repeatedly.
                    if (checkingSaved.isEmpty() && screen == Screen.SETTINGS && !busy) render()
                }
            }
        }
    }
    private fun agoText(t: Long): String {
        if (t <= 0L) return "not checked yet"
        val mins = (System.currentTimeMillis() - t) / 60_000L
        return when {
            mins < 1 -> "just now"
            mins < 60 -> "$mins min ago"
            mins < 60 * 24 -> "${mins / 60} h ago"
            else -> Store.humanTime(t)
        }
    }

    // ---------- Home ----------
    /** Icon + title/sub + blue link row (approved camera mockup). */
    private fun sourceRow(icon: Int, title: String, sub: String,
                          link: String, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56); setPadding(0, dp(6), 0, dp(6))
            contentDescription = "$title. $sub"
            setOnClickListener { pressAnim(this); onClick() }
            addView(iconTile(icon, MUTED, CARD, 44))
            val texts = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
                layoutParams = LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            texts.addView(tv(title, 15f, INK, true))
            texts.addView(bodyText(sub).apply { setPadding(0, dp(2), 0, 0) })
            addView(texts)
            if (link.isEmpty()) addView(chevronIcon())
            else addView(tv(link, 14f, TEAL, true).apply {
                minHeight = dp(48); gravity = Gravity.CENTER
                setPadding(dp(8), dp(10), 0, dp(10)) })
        }

    private fun toolCell(icon: Int, label: String, darkCell: Boolean,
                         onClick: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(2), dp(8), dp(2), dp(8)); minimumHeight = dp(92)
            contentDescription = label
            layoutParams = LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { pressAnim(this); onClick() }
            addView(FrameLayout(this@MainActivity).apply {
                background = glassBg(if (darkCell) INK else CARD, 1f, 999,
                    if (darkCell) null else BORDER)
                layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(icon)
                    setColorFilter(if (darkCell) BG else INK)
                    layoutParams = FrameLayout.LayoutParams(dp(27), dp(27), Gravity.CENTER) })
            })
            addView(tv(label, 11.5f, INK).apply {
                gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) })
        }

    private fun recentRows(container: LinearLayout) {
        container.removeAllViews()
        val hist = Store.loadHistory(this).filter {
            DocProcess.matchesQuery(
                it.name.ifBlank { File(it.file).nameWithoutExtension } +
                    " " + it.scanner + " " + it.format + " " + it.folder +
                    " " + it.tags.joinToString(" "), homeQuery) }
        if (hist.isEmpty()) {
            container.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(28), 0, dp(8))
                addView(matIcon(R.drawable.ic_description, MUTED, 40))
                addView(tv(if (homeQuery.isBlank()) "No Recent File"
                    else "No documents match \"$homeQuery\"", 15f, MUTED))
                addView(btn("Scan new docs", false) { openCameraMode("Scan") }
                    .apply { layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) } })
            })
            return
        }
        hist.take(6).forEachIndexed { i, h ->
            if (i > 0) container.addView(divider())
            val f = File(h.file)
            val displayName = h.name.ifBlank { f.nameWithoutExtension }
            container.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(12)); minimumHeight = dp(60)
                contentDescription = "$displayName, ${h.pages} pages"
                setOnClickListener { screen = Screen.HISTORY; render() }
                addView(FrameLayout(this@MainActivity).apply {
                    background = glassBg(BG, 1f, 9, BORDER)
                    contentDescription = h.format
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                    addView(ImageView(this@MainActivity).apply {
                        setImageResource(if (h.format == "PDF")
                            R.drawable.ic_picture_as_pdf else R.drawable.ic_image)
                        setColorFilter(MUTED)
                        layoutParams = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER) })
                })
                val texts = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
                texts.addView(tv(displayName, 14.5f, INK, true).apply {
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END })
                texts.addView(tv("${h.pages} page${if (h.pages == 1) "" else "s"} · " +
                    "${h.scanner}" +
                    (if (f.exists()) " · ${Store.humanSize(f.length())}" else " · file missing") +
                    " · ${Store.humanTime(h.time)}", 12.5f, MUTED))
                addView(texts)
                addView(chevronIcon())
            })
        }
    }

    private fun home(col: LinearLayout) {
        // Search documents (filters Recents live, no full re-render).
        val recentsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(EditText(this).apply {
            hint = "Search documents"; setText(homeQuery)
            setCompoundDrawables(iconDrawable(R.drawable.ic_search, MUTED, 20), null, null, null)
            compoundDrawablePadding = dp(10)
            textSize = 14f; setTextColor(INK); setHintTextColor(MUTED)
            background = glassBg(CARD, 1f, 12, BORDER)
            setPadding(dp(14), dp(12), dp(14), dp(12)); minHeight = dp(52)
            inputType = InputType.TYPE_CLASS_TEXT
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    homeQuery = s?.toString() ?: ""; recentRows(recentsBox) }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        })
        // 8-tool grid (approved CamScanner-style Home).
        val tools = listOf(
            Triple(R.drawable.ic_document_scanner, "Smart Scan", true) to { openCameraMode("Scan") },
            Triple(R.drawable.ic_print, "Printer Scan", false) to {
                if (endpoint != null) { screen = Screen.SCANNER; render() }
                else { screen = Screen.SETTINGS; render()
                    toast("Set up your printer/scanner once") } },
            Triple(R.drawable.ic_photo_library, "Import Images", false) to { launchGallery() },
            Triple(R.drawable.ic_folder_open, "Import Files", false) to { launchImportFiles(false) },
            Triple(R.drawable.ic_badge, "ID Cards", false) to { openCameraMode("ID Cards") },
            Triple(R.drawable.ic_text_fields, "Extract Text", false) to { toolScreen = "extract"; render() },
            Triple(R.drawable.ic_picture_as_pdf, "PDF Tools", false) to { toolScreen = "pdf"; render() },
            Triple(R.drawable.ic_apps, "All", false) to { toolScreen = "all"; render() })
        tools.chunked(4).forEach { rowTools ->
            col.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
                rowTools.forEach { (t, action) ->
                    addView(toolCell(t.first, t.second, t.third, action)) }
            })
        }
        if (endpoint != null) {
            col.addView(card().apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) }
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL }
                val texts = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
                texts.addView(tv(caps?.makeModel?.ifEmpty { endpoint!!.name }
                    ?: endpoint!!.name, 15f, INK, true).apply {
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END })
                val statusRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, 0) }
                statusRow.addView(statusDot(
                    if (status?.problem() == null) GREEN else AMBER))
                statusRow.addView(tv(status?.human() ?: "Connected", 13f, MUTED))
                texts.addView(statusRow); row.addView(texts); addView(row)
                addView(bigBtn("Scan with printer") { startScan() })
            })
        }
        if (pages.isNotEmpty()) {
            col.addView(eyebrow("Current document"))
            col.addView(divider())
            col.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(16), 0, dp(16)); minimumHeight = dp(56)
                setOnClickListener { screen = Screen.EDIT; render() }
                val texts = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
                texts.addView(tv("${pages.size} page${if (pages.size == 1) "" else "s"} ready",
                    15f, INK, true))
                texts.addView(bodyText("Printer + camera pages can mix · " +
                    "edit, reorder, export as one PDF")
                    .apply { setPadding(0, dp(2), 0, 0) })
                addView(texts); addView(chevronIcon())
            })
            col.addView(divider())
        }
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(26) }
            addView(tv("Recents", 17f, INK, true).apply {
                layoutParams = LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            addView(tv("View All", 13f, TEAL, true).apply {
                setCompoundDrawables(null, null,
                    iconDrawable(R.drawable.ic_chevron_right, TEAL, 18), null)
                compoundDrawablePadding = dp(2)
                minHeight = dp(48); gravity = Gravity.CENTER
                setPadding(dp(12), dp(10), 0, dp(10))
                setOnClickListener { screen = Screen.HISTORY; render() } })
        })
        col.addView(divider())
        recentRows(recentsBox)
        col.addView(recentsBox)
    }

    private fun toolListRow(title: String, sub: String, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(14), 0, dp(14)); minimumHeight = dp(56)
            contentDescription = "$title. $sub"
            setOnClickListener { pressAnim(this); onClick() }
            val texts = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            addView(iconTile(actionIcon(title + " " + sub), MUTED, CARD, 44))
            texts.addView(tv(title, 15f, INK, true))
            texts.addView(bodyText(sub).apply { setPadding(0, dp(2), 0, 0) })
            texts.setPadding(dp(12), 0, dp(8), 0)
            addView(texts); addView(chevronIcon())
        }

    private fun allToolsScreen(col: LinearLayout) {
        col.addView(screenTitle("All tools"))
        col.addView(lede("Everything Xscanner can do, in one list."))
        col.addView(divider())
        val rows: List<Pair<Pair<String, String>, () -> Unit>> = listOf(
            Pair("Smart Scan", "Camera document scan, multi-page PDF") to
                { toolScreen = ""; openCameraMode("Scan") },
            Pair("Printer Scan", "Wi-Fi eSCL / AirScan scanner") to
                { toolScreen = ""; screen = Screen.SCANNER; render() },
            Pair("Import Images", "Photos from the gallery") to
                { toolScreen = ""; launchGallery() },
            Pair("Import Files", "PDF and image files") to
                { toolScreen = ""; launchImportFiles(false) },
            Pair("ID Cards", "Front and back on one A4 page") to
                { toolScreen = ""; openCameraMode("ID Cards") },
            Pair("Book Scan", "Capture an open book, split into two pages") to
                { toolScreen = ""; openCameraMode("Book") },
            Pair("Sign", "Capture or import, then place your signature") to
                { toolScreen = ""; openCameraMode("Sign") },
            Pair("Smart Erase", "Capture or import, then cover parts of the page") to
                { toolScreen = ""; openCameraMode("Smart Erase") },
            Pair("Extract Text", "OCR — English + Nepali/Hindi, on-device") to
                { toolScreen = "extract"; render() },
            Pair("PDF Tools", "Compress, split, extract, merge") to
                { toolScreen = "pdf"; render() },
            Pair("Pages", "Edit, reorder and export the document") to
                { toolScreen = ""; screen = Screen.EDIT; render() },
            Pair("History & folders", "Folders, tags, sort and search") to
                { toolScreen = ""; screen = Screen.HISTORY; render() },
            Pair("History", "Exports saved on this phone") to
                { toolScreen = ""; screen = Screen.HISTORY; render() },
            Pair("Settings", "Theme, scanners, updates") to
                { toolScreen = ""; screen = Screen.SETTINGS; render() },
            Pair("Help & troubleshooting", "Plain steps for common problems") to
                { showHelp() },
            Pair("Scanner diagnostic", "Log for scan failures (in Settings)") to
                { toolScreen = ""; screen = Screen.SETTINGS; render() })
        rows.forEachIndexed { i, (t, action) ->
            if (i > 0) col.addView(divider())
            col.addView(toolListRow(t.first, t.second, action))
        }
        col.addView(btn("Back", false) { toolScreen = ""; render() })
    }

    // ---------- Extract Text / OCR (v0.7.0) ----------
    private fun ocrLangEnum(): OcrEngine.Lang = when (ocrLang) {
        "Nepali · Hindi" -> OcrEngine.Lang.DEVANAGARI
        "Both" -> OcrEngine.Lang.BOTH
        else -> OcrEngine.Lang.LATIN
    }

    private fun extractScreen(col: LinearLayout) {
        col.addView(screenTitle("Extract Text"))
        col.addView(lede("Copy text from your pages — English and " +
            "Nepali · Hindi (Devanagari), recognised on this phone. " +
            "Works offline; nothing is uploaded."))
        col.addView(eyebrow("Language"))
        col.addView(chipRow(listOf("English", "Nepali · Hindi", "Both"),
            ocrLang) { ocrLang = it; render() })
        col.addView(bodyText(when (ocrLang) {
            "Nepali · Hindi" -> "Devanagari script — Nepali and Hindi pages."
            "Both" -> "Runs both recognisers and merges the result. " +
                "Best for mixed English + Nepali/Hindi pages; slower."
            else -> "Latin script — English and similar languages."
        }).apply { setPadding(dp(2), 0, dp(2), dp(4)) })

        if (ocrRunning) {
            col.addView(card().apply {
                addView(ProgressBar(this@MainActivity).apply {
                    indeterminateTintList = ColorStateList.valueOf(INK)
                    layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                        .apply { gravity = Gravity.CENTER_HORIZONTAL }
                })
                addView(tv(ocrProgressText.ifBlank { "Reading text…" },
                    14f, MUTED).apply {
                    gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0) })
                addView(btn("Cancel", false) {
                    ocrCancel = true
                    ocrProgressText = "Cancelling after this page…"
                    render()
                })
            })
        } else {
            col.addView(card().apply {
                addView(titleRow(R.drawable.ic_text_fields, "Read text from"))
                addView(toolListRow("Current document",
                    if (pages.isEmpty()) "No pages yet — scan or import first"
                    else "All ${pages.size} page(s) in this document") {
                    if (pages.isEmpty())
                        toast("No pages yet — scan or import first")
                    else runOcr(pages.toList())
                })
                addView(divider())
                addView(toolListRow("Current page only",
                    if (pages.isEmpty()) "No pages yet"
                    else "Page ${selected.coerceIn(0, pages.lastIndex) + 1} " +
                        "of ${pages.size}") {
                    if (pages.isEmpty()) toast("No pages yet")
                    else runOcr(listOf(
                        pages[selected.coerceIn(0, pages.lastIndex)]))
                })
                addView(divider())
                addView(toolListRow("Camera capture",
                    "Photograph a page, then read its text") {
                    openCameraMode("Extract Text")
                })
                addView(divider())
                addView(toolListRow("Gallery image",
                    "Pick a photo; it is added as a page, then read") {
                    launchOcrGallery()
                })
            })
        }

        if (ocrError.isNotEmpty()) {
            col.addView(card().apply {
                addView(titleRow(R.drawable.ic_error, "Could not read text"))
                addView(bodyText(ocrError).apply {
                    setPadding(0, dp(6), 0, 0) })
            })
        }

        if (ocrText.isNotEmpty() || ocrPagesData.isNotEmpty()) {
            col.addView(eyebrow("Result — tap to correct any word"))
            val countLabel = tv("", 12.5f, MUTED)
            fun refreshCount() {
                countLabel.text = "${OcrText.wordCount(ocrText)} words · " +
                    "${OcrText.charCount(ocrText)} characters" +
                    if (ocrPagesData.size > 1)
                        " · ${ocrPagesData.size} pages" else ""
            }
            refreshCount()
            col.addView(EditText(this).apply {
                setText(ocrText)
                hint = "Recognised text will appear here"
                textSize = 15f; setTextColor(INK); setHintTextColor(MUTED)
                gravity = Gravity.TOP or Gravity.START
                inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                background = glassBg(CARD, 1f, 14, BORDER)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                minHeight = dp(220)
                contentDescription = "Extracted text. Edit to correct it; " +
                    "corrections are used in the searchable PDF and Word file."
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)
                addTextChangedListener(object : TextWatcher {
                    override fun afterTextChanged(s: Editable?) {
                        ocrText = s?.toString() ?: ""; refreshCount() }
                    override fun beforeTextChanged(
                        s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(
                        s: CharSequence?, a: Int, b: Int, c: Int) {}
                })
            })
            col.addView(countLabel.apply {
                setPadding(dp(2), dp(6), dp(2), dp(2)) })
            col.addView(bodyText("Corrections you type here are what " +
                "Copy, Share, TXT, searchable PDF and Word use.")
                .apply { setPadding(dp(2), 0, dp(2), dp(4)) })
            col.addView(actionRow(
                smallBtn("Copy text") { copyOcrText() },
                smallBtn("Share text") { shareOcrText() }))
            col.addView(actionRow(
                smallBtn("Save TXT") { saveOcrTxt(false) },
                smallBtn("Save TXT to folder…") { safSaveTxt() }))
            col.addView(card().apply {
                addView(titleRow(R.drawable.ic_picture_as_pdf,
                    "Searchable PDF & Word"))
                addView(bodyText("Searchable PDF looks like your scan, " +
                    "but the words can be searched and copied. Word " +
                    "gives editable text paragraphs.")
                    .apply { setPadding(0, dp(6), 0, 0) })
                addView(toggleRow("Include page picture in Word",
                    "The scanned page after its text", ocrIncludeImage) {
                    ocrIncludeImage = it; render() })
                addView(btn("Save searchable PDF") {
                    exportSearchablePdf(share = false) })
                addView(btn("Share searchable PDF", false) {
                    exportSearchablePdf(share = true) })
                addView(btn("Save searchable PDF to folder…", false) {
                    safSaveSearchable() })
                addView(actionRow(
                    smallBtn("Save Word .docx") { exportOcrDocx(false) },
                    smallBtn("Share Word") { exportOcrDocx(true) }))
            })
        } else if (!ocrRunning && ocrError.isEmpty()) {
            col.addView(card().apply {
                addView(titleRow(R.drawable.ic_info, "How it works"))
                addView(bodyText("Pick a source above. The result appears " +
                    "here as editable text — fix any word, then copy it, " +
                    "save a TXT, a searchable PDF or a Word file. " +
                    "Clear, flat, well-lit pages read best; handwriting " +
                    "is not supported.")
                    .apply { setPadding(0, dp(6), 0, 0) })
            })
        }
        col.addView(btn("Back", false) { toolScreen = ""; render() })
    }

    /** Run OCR over [items] off the main thread, with progress + cancel. */
    private fun runOcr(items: List<PageItem>) {
        if (ocrRunning || items.isEmpty()) return
        ocrRunning = true; ocrCancel = false; ocrError = ""
        ocrProgressText = "Reading page 1 of ${items.size}…"
        toolScreen = "extract"; screen = Screen.HOME; camStage = 0
        render()
        val lang = ocrLangEnum()
        io.execute {
            val results = mutableListOf<OcrText.Page>()
            var failure: String? = null
            var cancelled = false
            for ((i, item) in items.withIndex()) {
                if (ocrCancel) { cancelled = true; break }
                runOnUiThread {
                    ocrProgressText =
                        "Reading page ${i + 1} of ${items.size}…"
                    if (toolScreen == "extract") render()
                }
                val bmp = Store.renderPage(item, 3000, applyScale = false)
                if (bmp == null) {
                    results.add(OcrText.Page(emptyList())); continue
                }
                try {
                    results.add(OcrEngine.recognize(bmp, lang))
                } catch (e: Throwable) {
                    failure = e.message ?: "Text recognition failed."
                    break
                } finally {
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }
            runOnUiThread {
                ocrRunning = false
                when {
                    cancelled -> {
                        ocrProgressText = ""
                        showBanner("Text reading cancelled. " +
                            "Your pages are unchanged.")
                    }
                    failure != null -> {
                        ocrError = failure!!
                        render()
                    }
                    results.all { it.isBlank } -> {
                        ocrPagesData = results
                        ocrPageItems = items
                        ocrText = ""
                        ocrError = "No text was found on " +
                            (if (items.size == 1) "this page" else "these pages") +
                            ". Try the other language, a flatter page, " +
                            "or better light — then run it again."
                        render()
                    }
                    else -> {
                        ocrPagesData = results
                        ocrPageItems = items
                        ocrText = OcrText.assemble(results)
                        ocrError = ""
                        val blank = results.count { it.isBlank }
                        render()
                        toast("Text ready — ${OcrText.wordCount(ocrText)} words" +
                            if (blank > 0) " ($blank page(s) had no text)"
                            else "")
                    }
                }
            }
        }
    }

    private fun launchOcrGallery() {
        if (busy || ocrRunning) return
        try {
            val intent = if (Build.VERSION.SDK_INT >= 30) {
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    type = "image/*"
                    putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 1)
                }
            } else Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE)
            }
            startActivityForResult(intent, REQ_OCR_GALLERY)
        } catch (e: Exception) {
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .apply {
                        type = "image/*"
                        addCategory(Intent.CATEGORY_OPENABLE)
                    }, REQ_OCR_GALLERY)
            } catch (e2: Exception) {
                showBanner("No photo picker available: ${e2.message}", true)
            }
        }
    }

    private fun copyOcrText() {
        if (ocrText.isBlank()) { toast("No text yet — run Extract Text first"); return }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE)
            as android.content.ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Xscanner text", ocrText))
        toast("Text copied")
    }

    private fun shareOcrText() {
        if (ocrText.isBlank()) { toast("No text yet — run Extract Text first"); return }
        try {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                .apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, exportBase())
                    putExtra(Intent.EXTRA_TEXT, ocrText)
                }, "Share extracted text"))
        } catch (e: Exception) { toast("Share failed: ${e.message}") }
    }

    private fun saveOcrTxt(share: Boolean) {
        if (ocrText.isBlank()) { toast("No text yet — run Extract Text first"); return }
        if (busy) return
        busy = true; busyText = "Saving text file…"; render()
        val text = ocrText
        io.execute {
            try {
                val file = Store.exportTxt(this, text, exportBase())
                Store.addHistory(this, Store.HistoryEntry(
                    System.currentTimeMillis(), "OCR text",
                    ocrPagesData.size.coerceAtLeast(1), "TXT",
                    file.absolutePath, exportBase()))
                if (share) runOnUiThread {
                    busy = false; render(); shareFile(file, "text/plain") }
                else {
                    val where = Store.saveToDownloads(this, file, "text/plain")
                    runOnUiThread { busy = false
                        showBanner("Text saved to $where " +
                            "(${Store.humanSize(file.length())})") }
                }
            } catch (e: Throwable) {
                runOnUiThread { busy = false
                    showBanner("Save failed: ${e.message}", true) }
            }
        }
    }

    private fun safSaveTxt() {
        if (ocrText.isBlank()) { toast("No text yet — run Extract Text first"); return }
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
                .apply {
                    type = "text/plain"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_TITLE, exportBase() + ".txt")
                }, REQ_SAF_TXT)
        } catch (e: Exception) {
            showBanner("No file picker available: ${e.message}", true) }
    }

    /** OCR pages with the user's corrections applied (change-text path). */
    private fun correctedOcrPages(): List<OcrText.Page> =
        OcrText.applyEditedText(ocrPagesData, ocrText)

    private fun exportSearchablePdf(share: Boolean) {
        if (ocrPageItems.isEmpty()) {
            toast("Run Extract Text first — the searchable PDF needs its text")
            return
        }
        if (busy) return
        busy = true; busyText = "Building searchable PDF…"; render()
        val items = ocrPageItems; val corrected = correctedOcrPages()
        io.execute {
            try {
                val file = Store.exportSearchablePdf(
                    this, items, corrected, exportBase(), exportQuality)
                Store.addHistory(this, Store.HistoryEntry(
                    System.currentTimeMillis(), "Searchable PDF",
                    items.size, "PDF", file.absolutePath,
                    exportBase() + "_searchable"))
                if (share) runOnUiThread {
                    busy = false; render()
                    shareFile(file, "application/pdf") }
                else {
                    val where = Store.saveToDownloads(
                        this, file, "application/pdf")
                    runOnUiThread { busy = false
                        showBanner("Searchable PDF saved to $where " +
                            "(${Store.humanSize(file.length())})") }
                }
            } catch (e: Throwable) {
                runOnUiThread { busy = false
                    showBanner("Searchable PDF failed: ${e.message}", true) }
            }
        }
    }

    private fun safSaveSearchable() {
        if (ocrPageItems.isEmpty()) {
            toast("Run Extract Text first — the searchable PDF needs its text")
            return
        }
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
                .apply {
                    type = "application/pdf"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_TITLE,
                        exportBase() + "_searchable.pdf")
                }, REQ_SAF_SEARCHABLE)
        } catch (e: Exception) {
            showBanner("No file picker available: ${e.message}", true) }
    }

    private fun exportOcrDocx(share: Boolean) {
        if (ocrText.isBlank()) {
            toast("Run Extract Text first — Word needs its text"); return }
        if (busy) return
        busy = true; busyText = "Building Word file…"; render()
        val items = ocrPageItems
        val texts = OcrText.splitEdited(ocrText,
            ocrPagesData.size.coerceAtLeast(1))
        val include = ocrIncludeImage
        io.execute {
            try {
                val file = Store.exportDocxText(this, items, texts,
                    exportBase(), exportQuality, include)
                Store.addHistory(this, Store.HistoryEntry(
                    System.currentTimeMillis(), "Word (OCR text)",
                    texts.size, "DOCX", file.absolutePath, exportBase()))
                if (share) runOnUiThread {
                    busy = false; render(); shareFile(file, docxMime) }
                else {
                    val where = Store.saveToDownloads(this, file, docxMime)
                    runOnUiThread { busy = false
                        showBanner("Word file with editable OCR text " +
                            "saved to $where (${Store.humanSize(file.length())})") }
                }
            } catch (e: Throwable) {
                runOnUiThread { busy = false
                    showBanner("Word export failed: ${e.message}", true) }
            }
        }
    }

    private fun pdfToolsScreen(col: LinearLayout) {
        col.addView(screenTitle("PDF Tools"))
        col.addView(lede("Work with the current document " +
            "(${pages.size} page${if (pages.size == 1) "" else "s"}), " +
            "or bring PDFs in from files."))
        col.addView(eyebrow("Compress / export quality"))
        col.addView(chipRow(listOf("Small", "Balanced", "High"), exportQuality) {
            exportQuality = it; saveSaved(); render() })
        if (pages.isNotEmpty())
            col.addView(bodyText("Estimated PDF size: " +
                Store.humanSize(Store.estimateBytes(pages, exportQuality)) +
                " at $exportQuality quality."))
        col.addView(card().apply {
            addView(toolListRow("Export PDF",
                "Save the document as one PDF") {
                if (pages.isEmpty()) toast("No pages yet — scan or import first")
                else { toolScreen = ""; exportPdf(share = false) } })
            addView(divider())
            addView(toolListRow("Share PDF", "Send the document PDF") {
                if (pages.isEmpty()) toast("No pages yet — scan or import first")
                else { toolScreen = ""; exportPdf(share = true) } })
            addView(divider())
            addView(toolListRow("Extract selected page",
                "Save page ${selected + 1} as its own PDF") {
                if (pages.isEmpty()) toast("No pages yet")
                else extractPagePdf() })
            addView(divider())
            addView(toolListRow("Split into single pages",
                "One PDF per page, saved to Downloads") {
                if (pages.isEmpty()) toast("No pages yet")
                else splitPdf() })
            addView(divider())
            addView(divider())
            addView(toolListRow("Long image",
                "All pages stitched into one tall image") {
                if (pages.isEmpty()) toast("No pages yet")
                else { toolScreen = ""; exportLongImage(false, false) } })
            addView(divider())
            addView(toolListRow("PDF to images",
                "Save pages as images to the gallery") {
                if (pages.isEmpty()) toast("No pages yet")
                else { toolScreen = ""; savePagesToGallery(false) } })
            addView(divider())
            addView(toolListRow("Searchable PDF",
                "Scan picture + invisible OCR text you can search/copy") {
                if (pages.isEmpty()) toast("No pages yet")
                else if (ocrPageItems.isEmpty()) {
                    toolScreen = "extract"
                    toast("Run Extract Text first, then save the searchable PDF")
                    render()
                } else exportSearchablePdf(share = false) })
            addView(divider())
            addView(toolListRow("Word .docx (OCR text)",
                "Editable text paragraphs from Extract Text") {
                if (pages.isEmpty()) toast("No pages yet")
                else if (ocrText.isBlank()) {
                    toolScreen = "extract"
                    toast("Run Extract Text first, then save Word")
                    render()
                } else exportOcrDocx(false) })
            addView(divider())
            addView(toolListRow("Word .docx (pictures only)",
                "Pages as pictures in a Word file, no text layer") {
                if (pages.isEmpty()) toast("No pages yet")
                else { toolScreen = ""; exportDocx(false) } })
            addView(divider())
            addView(toolListRow("Merge PDFs / files",
                "Import PDF pages into this document, then export as one") {
                toolScreen = ""; launchImportFiles(true) })
        })
        col.addView(btn("Back", false) { toolScreen = ""; render() })
    }

    private fun extractPagePdf() {
        if (busy || pages.isEmpty()) return
        busy = true; busyText = "Building PDF…"; render()
        val page = pages[selected.coerceIn(0, pages.lastIndex)]
        io.execute {
            try {
                val file = Store.exportPdf(this, listOf(page),
                    exportBase() + "_page${selected + 1}.pdf",
                    exportQuality, exportW300, exportH300)
                val where = Store.saveToDownloads(this, file, "application/pdf")
                runOnUiThread { busy = false
                    showBanner("Page saved to $where (${Store.humanSize(file.length())})") }
            } catch (e: Throwable) {
                runOnUiThread { busy = false
                    showBanner("Extract failed: ${e.message}", true) }
            }
        }
    }

    private fun splitPdf() {
        if (busy || pages.isEmpty()) return
        busy = true; busyText = "Splitting PDF…"; render()
        val snapshot = pages.toList()
        io.execute {
            try {
                var saved = 0
                snapshot.forEachIndexed { i, p ->
                    val file = Store.exportPdf(this, listOf(p),
                        exportBase() + "_page${i + 1}.pdf",
                        exportQuality, exportW300, exportH300)
                    Store.saveToDownloads(this, file, "application/pdf"); saved++
                }
                runOnUiThread { busy = false
                    showBanner("$saved single-page PDF(s) saved to Downloads/Xscanner") }
            } catch (e: Throwable) {
                runOnUiThread { busy = false
                    showBanner("Split failed: ${e.message}", true) }
            }
        }
    }

    // ---------- Scanner ----------
    private fun scannerScreen(col: LinearLayout) {
        val ep = endpoint; val cp = caps
        col.addView(screenTitle("Scanner"))
        col.addView(lede("Source and quality for the next scan."))
        col.addView(divider())
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (ep == null) {
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val texts = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
                texts.addView(cardTitle("No scanner connected"))
                texts.addView(bodyText("Connect once in Settings, then scan here.")
                    .apply { setPadding(0, dp(2), 0, 0) })
                row.addView(texts); addView(row)
                addView(btn("Set up in Settings") { screen = Screen.SETTINGS; render() })
            } else {
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.setPadding(0, dp(16), 0, dp(16)); row.minimumHeight = dp(56)
                val texts = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
                texts.addView(tv(cp?.makeModel?.ifEmpty { ep.name } ?: ep.name,
                    15f, INK, true).apply {
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END })
                val statusRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(3), 0, 0) }
                statusRow.addView(statusDot(
                    if (status?.problem() == null) GREEN else AMBER))
                statusRow.addView(tv("${ep.host} · ${status?.human() ?: "Connected"}",
                    12.5f, MUTED))
                texts.addView(statusRow)
                row.addView(texts)
                row.addView(TextView(this@MainActivity).apply {
                    text = "Change"; textSize = 13.5f; setTextColor(TEAL)
                    setCompoundDrawables(null, null,
                        iconDrawable(R.drawable.ic_chevron_right, TEAL, 18), null)
                    compoundDrawablePadding = dp(2)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    gravity = Gravity.CENTER; minHeight = dp(48)
                    setPadding(dp(12), dp(10), dp(4), dp(10))
                    setOnClickListener { screen = Screen.SETTINGS; render() }
                })
                addView(row)
            }
        })
        if (ep == null || cp == null) return
        if (cp.fallback) col.addView(tv(
            "This scanner did not report all its capabilities, so common " +
            "options are shown. An unsupported choice may be rejected by " +
            "the scanner — try A4, 300 DPI, Color if a scan fails.",
            13f, AMBER).apply { setPadding(0, dp(10), 0, 0) })
        status?.problem()?.let { col.addView(tv(it, 13.5f, AMBER)
            .apply { setPadding(0, dp(10), 0, 0) }) }
        col.addView(eyebrow("Preset"))
        col.addView(chipRow(listOf("Document", "Photo", "ID card", "Receipt", "Custom"),
            presetName) { picked -> applyPreset(picked, cp) })
        col.addView(eyebrow("Scan from"))
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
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
                    orientation = LinearLayout.VERTICAL
                    alpha = if (available) 1f else 0.45f
                    background = glassBg(BG, 1f, 16, if (sel) INK else BORDER)
                    setPadding(dp(16), dp(16), dp(16), dp(16)); minimumHeight = dp(76)
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (i == 0) rightMargin = dp(6) else leftMargin = dp(6)
                    }
                    if (available) setOnClickListener {
                        pressAnim(this); choice.source = src; presetName = "Custom"
                        persistChoice(); render()
                    }
                }
                opt.addView(matIcon(if (src == "ADF") R.drawable.ic_print
                    else R.drawable.ic_document_scanner, if (sel) INK else MUTED, 24))
                opt.addView(tv(title, 14.5f, INK, true).apply { setPadding(0, dp(8), 0, 0) })
                opt.addView(tv(if (available) sub else "Not available", 12.5f, MUTED)
                    .apply { setPadding(0, dp(4), 0, 0) })
                row.addView(opt)
            }
            addView(row)
            fun groupLabel(t: String) = tv(t.uppercase(), 11f, MUTED, true)
                .apply { letterSpacing = 0.09f; setPadding(0, dp(26), 0, dp(10)) }
            addView(groupLabel("Page size"))
            val sizes = pageSizes(cp)
            addView(chipRow(sizes.map { it.first }, choice.pageName) { picked ->
                val z = sizes.first { it.first == picked }
                choice.pageName = z.first; choice.width300 = z.second; choice.height300 = z.third
                presetName = "Custom"; persistChoice(); render()
            })
            addView(groupLabel("Colour"))
            addView(chipRow(cp.colorModes.map { colorLabel(it) }, colorLabel(choice.colorMode)) { picked ->
                choice.colorMode = cp.colorModes.first { colorLabel(it) == picked }
                presetName = "Custom"; persistChoice(); render()
            })
            addView(groupLabel("Resolution"))
            addView(chipRow(cp.resolutionsFor(choice.source).map { it.toString() },
                cp.clampDpi(choice.source, choice.dpi).toString()) {
                choice.dpi = it.toInt(); presetName = "Custom"; persistChoice(); render()
            })
            addView(groupLabel("Format"))
            addView(chipRow(cp.imageFormats().map { formatLabel(it) }, formatLabel(choice.format)) { picked ->
                choice.format = cp.imageFormats().first { formatLabel(it) == picked }
                presetName = "Custom"; persistChoice(); render()
            })
            addView(divider())
            // Advanced stays hidden behind one quiet row.
            val advRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                setOnClickListener { advancedOpen = !advancedOpen; render() }
            }
            advRow.addView(tv("Advanced", 14.5f, INK).apply {
                layoutParams = LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
            advRow.addView(matIcon(R.drawable.ic_expand_more, MUTED, 22).apply {
                rotation = if (advancedOpen) 180f else 0f })
            addView(advRow)
            if (advancedOpen) {
                if (cp.duplex && choice.source == "ADF")
                    addView(toggleRow("Duplex (both sides)", "Scanner advertises duplex ADF.",
                        choice.duplex) { choice.duplex = it; persistChoice() })
                addView(btn("Refresh status", false) { refreshStatus() })
                status?.problem()?.let { addView(tv(it, 13.5f, AMBER)
                    .apply { setPadding(0, dp(10), 0, 0) }) }
            }
            addView(bigBtn("Scan") { startScan() })
            if (lastScanFailed) addView(btn("Retry scan", false) { startScan() })
        })
    }

    // Printer/scanner setup lives in Settings only.
    private fun setupCards(col: LinearLayout) {
        col.addView(eyebrow("Saved scanners"))
        col.addView(divider())
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (savedScanners.isEmpty())
                addView(bodyText("No saved scanners yet. Connect once below and it will be saved here.")
                    .apply { setPadding(0, dp(8), 0, 0) })
            savedScanners.forEach { sv ->
                val ep = sv.ep
                val isCurrent = endpoint?.let { savedKey(it) } == savedKey(ep) && caps != null
                val checking = checkingSaved.contains(savedKey(ep))
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(16), 0, dp(16)); minimumHeight = dp(56)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    setOnClickListener { pressAnim(this); if (!isCurrent) connect(ep.copy()) }
                }
                val titleRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                }
                val dotColor = when {
                    checking -> AMBER
                    sv.online == true -> GREEN
                    sv.online == false -> RED
                    else -> MUTED
                }
                titleRow.addView(statusDot(dotColor))
                titleRow.addView(tv(ep.name, 14.5f, INK, true).apply {
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                titleRow.addView(tv(when {
                    isCurrent -> "Connected"
                    checking -> "Checking\u2026"
                    sv.online == true -> "Online"
                    sv.online == false -> "Offline"
                    else -> "Unknown"
                }, 12f, dotColor, true))
                row.addView(titleRow)
                row.addView(tv("${ep.scheme}://${ep.host}:${ep.port}${ep.path}", 12f, MUTED)
                    .apply { setPadding(dp(20), dp(2), 0, 0) })
                val meta = mutableListOf<String>()
                if (sv.statusText.isNotEmpty() && sv.online == true) meta.add(sv.statusText)
                meta.add("Last seen: " + agoText(sv.lastSeen))
                if (sv.lastUsed > 0) meta.add("Last used: " + agoText(sv.lastUsed))
                row.addView(tv(meta.joinToString(" \u00B7 "), 12f, MUTED)
                    .apply { setPadding(dp(20), dp(2), 0, 0) })
                val btnRow = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                if (!isCurrent) btnRow.addView(tv("Connect", 13.5f, TEAL, true).apply {
                    minHeight = dp(48); gravity = Gravity.CENTER
                    setPadding(0, dp(10), dp(20), dp(10))
                    setOnClickListener { connect(ep.copy()) } })
                btnRow.addView(tv("Remove", 13.5f, RED).apply {
                    minHeight = dp(48); gravity = Gravity.CENTER
                    setPadding(0, dp(10), dp(4), dp(10))
                    setOnClickListener { removeSaved(sv) } })
                row.addView(btnRow)
                addView(row)
                addView(divider())
            }
            if (savedScanners.isNotEmpty())
                addView(btn("Refresh online status", false) { checkSavedScanners(force = true) })
        })
        endpoint?.let { ep ->
            col.addView(card().apply {
                addView(titleRow(R.drawable.ic_print, "Connected printer / scanner"))
                addView(tv(caps?.makeModel?.ifEmpty { ep.name } ?: ep.name, 14.5f, INK)
                    .apply { setPadding(0, dp(4), 0, 0) })
                addView(tv("${ep.scheme}://${ep.host}:${ep.port}${ep.path}", 12f, MUTED))
                status?.let { addView(tv("Status: ${it.human()}", 13f, MUTED)) }
                addView(btn("Refresh status", false) { refreshStatus() })
                addView(btn("Disconnect", false) {
                    endpoint = null; caps = null; status = null; render()
                })
            })
        }
        col.addView(eyebrow("Add a scanner"))
        col.addView(card().apply {
            addView(titleRow(R.drawable.ic_wifi_find, "Find printers / scanners"))
            addView(bodyText("Searching this Wi-Fi for eSCL scanners. One entry per device " +
                "(best connection kept).").apply { setPadding(0, dp(4), 0, 0) })
            if (discovering) addView(btn("Stop searching", false) { stopDiscovery(); render() })
            else addView(btn(if (discoveryRan && discovered.isEmpty())
                "Retry search" else "Search Wi-Fi") { startDiscovery() })
            if (discovered.isEmpty() && !discovering && discoveryRan) {
                addView(tv("No scanners found.", 14f, INK, true)
                    .apply { setPadding(0, dp(12), 0, 0) })
                addView(bodyText(
                    "• Phone and scanner must be on the same Wi-Fi network.\n" +
                    "• Guest Wi-Fi and AP/client isolation block discovery — " +
                    "use your main network.\n" +
                    "• Turn off any VPN on the phone while scanning.\n" +
                    "• Wake the scanner from sleep and check scanning " +
                    "(eSCL/AirScan) is enabled.\n" +
                    "• Still nothing? Use Manual connection with the " +
                    "printer IP from its panel or your router list.")
                    .apply { setPadding(0, dp(6), 0, 0) })
            } else if (discovered.isEmpty() && !discovering)
                addView(tv("No scanners found yet.", 13f, MUTED).apply { setPadding(0, dp(8), 0, 0) })
            discovered.forEach { ep ->
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(14), 0, dp(14)); minimumHeight = dp(56)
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
            // Collapsed by default: one compact tappable row. The body is
            // always built (GONE when collapsed) so expand/collapse animates
            // in place — height + alpha + chevron rotation, no render(), so
            // scroll never jumps and typed values are retained.
            val subtitle = tv(if (manualOpen)
                "Use the printer IP from its panel or your router list."
                else "Connect by IP address \u00B7 tap to expand", 12f, MUTED)
            val chevron = matIcon(R.drawable.ic_expand_more, MUTED, 24).apply {
                rotation = if (manualOpen) 180f else 0f
            }
            val body = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = true; clipToPadding = true
                visibility = if (manualOpen) View.VISIBLE else View.GONE
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val head = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(44)
                contentDescription = "Manual connection, " +
                    if (manualOpen) "expanded, tap to collapse"
                    else "collapsed, tap to expand"
                setOnClickListener {
                    pressAnim(this); toggleManual(this, body, chevron, subtitle)
                }
            }
            val headTexts = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            headTexts.addView(titleRow(R.drawable.ic_router, "Manual connection"))
            headTexts.addView(subtitle)
            head.addView(headTexts)
            head.addView(chevron)
            addView(head)
            body.addView(field("IP address or hostname", mHost, "192.168.1.50") { mHost = it })
            body.addView(field("Port", mPort, "443", numeric = true) { mPort = it })
            body.addView(tv("Connection", 12.5f, MUTED, true))
            body.addView(chipRow(listOf("https", "http"), mScheme) { mScheme = it; render() })
            body.addView(field("eSCL path", mPath, "/eSCL") { mPath = it })
            body.addView(toggleRow("Allow self-signed certificate",
                "Only for your own scanner on your LAN, if https fails.", mSelfSigned) { mSelfSigned = it })
            body.addView(btn("Connect") {
                val host = mHost.trim().trim('[', ']')
                val port = mPort.toIntOrNull()
                val path = mPath.ifBlank { "/eSCL" }.trim()
                when {
                    host.isBlank() ->
                        showBanner("Enter the scanner IP address first.", true)
                    host.any { it.isWhitespace() || it in "/@?#\\" } ->
                        showBanner("That IP/hostname looks invalid. Enter only the address, e.g. 192.168.1.50.", true)
                    port == null || port !in 1..65535 ->
                        showBanner("Port must be a number from 1 to 65535.", true)
                    !path.startsWith("/") || path.any { it.isWhitespace() } || ".." in path ->
                        showBanner("eSCL path must start with / and contain no spaces, e.g. /eSCL.", true)
                    mScheme == "http" && !Escl.isLocalHost(host) ->
                        showBanner("For safety, plain http is only allowed to a scanner on your own Wi-Fi/LAN. Use https.", true)
                    mSelfSigned && !Escl.isLocalHost(host) ->
                        showBanner("For safety, self-signed certificates are only allowed for a scanner on your own Wi-Fi/LAN.", true)
                    else -> connect(ScannerEndpoint("Scanner", host, port,
                        mScheme, path, mSelfSigned))
                }
            })
            addView(body)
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
            Triple("Legal", 2550, 4200), Triple("A5", 1748, 2480),
            Triple("ID card", 1011, 638))  // 85.6 x 54 mm
        val fits = if (cp.maxWidth300 > 0 && cp.maxHeight300 > 0)
            all.filter { it.second <= cp.maxWidth300 + 60 && it.third <= cp.maxHeight300 + 60 } else all
        val out = (if (fits.isEmpty()) all.take(1) else fits).toMutableList()
        if (cp.maxWidth300 > 0 && cp.maxHeight300 > 0)
            out.add(Triple("Max area", cp.maxWidth300, cp.maxHeight300))
        return out
    }

    private fun applyPreset(name: String, cp: Caps) {
        presetName = name
        fun size(n: String) = pageSizes(cp).firstOrNull { it.first == n }
        fun setSize(n: String) { size(n)?.let {
            choice.pageName = it.first; choice.width300 = it.second
            choice.height300 = it.third } }
        fun color(m: String) { if (m in cp.colorModes) choice.colorMode = m }
        when (name) {
            "Document" -> { setSize("A4"); choice.dpi = cp.clampDpi(choice.source, 300)
                color("RGB24"); choice.format = "image/jpeg" }
            "Photo" -> { if (cp.hasPlaten) choice.source = "Flatbed"
                setSize("Max area"); if (choice.pageName != "Max area") setSize("A4")
                choice.dpi = cp.clampDpi(choice.source, 600)
                color("RGB24"); choice.format = "image/jpeg" }
            "ID card" -> { if (cp.hasPlaten) choice.source = "Flatbed"
                setSize("ID card"); choice.dpi = cp.clampDpi(choice.source, 300)
                color("RGB24"); choice.format = "image/jpeg" }
            "Receipt" -> { if (cp.hasAdf) choice.source = "ADF"
                setSize("A5"); choice.dpi = cp.clampDpi(choice.source, 200)
                color("Grayscale8"); choice.format = "image/jpeg" }
            else -> { /* Custom: keep current settings exactly */ }
        }
        if (choice.format !in cp.imageFormats())
            choice.format = cp.imageFormats().first()
        persistChoice(); render()
    }
    private fun connect(ep: ScannerEndpoint, silent: Boolean = false) {
        if (!silent) { busy = true; busyText = "Connecting to ${ep.host}…"; banner = null; render() }
        io.execute {
            try {
                val c = Escl.capabilities(ep)
                val s = try { Escl.status(ep) } catch (_: Exception) { null }
                runOnUiThread {
                    endpoint = ep; caps = c; status = s; busy = false
                    // Previous source/settings stand EXACTLY (Pages "+" reuses
                    // them, reconnecting must not reset them). Capability
                    // defaults apply only when nothing was ever chosen;
                    // after that only a value this scanner cannot do at all
                    // is corrected, everything else is left untouched.
                    if (!choiceSaved) {
                        val adfLoaded = s?.adfState?.contains("Loaded", true) == true
                        choice.source = when {
                            c.hasAdf && adfLoaded -> "ADF"
                            c.hasPlaten -> "Flatbed"
                            else -> c.sources().first()
                        }
                        choice.dpi = c.clampDpi(choice.source, 300)
                        choice.duplex = false
                        choice.colorMode = if (c.colorModes.contains("RGB24")) "RGB24"
                            else c.colorModes.first()
                        choice.format = if (c.formats.contains("image/jpeg")) "image/jpeg"
                            else c.imageFormats().first()
                        val sizes = pageSizes(c)
                        val a4 = sizes.firstOrNull { it.first == "A4" } ?: sizes.first()
                        choice.pageName = a4.first; choice.width300 = a4.second
                        choice.height300 = a4.third
                        choiceSaved = true
                    } else {
                        if (choice.source !in c.sources())
                            choice.source = if (c.hasPlaten) "Flatbed" else c.sources().first()
                        if (choice.colorMode !in c.colorModes)
                            choice.colorMode = if (c.colorModes.contains("RGB24")) "RGB24"
                                else c.colorModes.first()
                        if (choice.format !in c.imageFormats())
                            choice.format = if (c.formats.contains("image/jpeg")) "image/jpeg"
                                else c.imageFormats().first()
                        if ((c.maxWidth300 > 0 && choice.width300 > c.maxWidth300 + 60) ||
                            (c.maxHeight300 > 0 && choice.height300 > c.maxHeight300 + 60)) {
                            val sizes = pageSizes(c)
                            val a4 = sizes.firstOrNull { it.first == "A4" } ?: sizes.first()
                            choice.pageName = a4.first; choice.width300 = a4.second
                            choice.height300 = a4.third
                        }
                        // dpi/duplex kept exact; clamped only in the scan
                        // snapshot if this source cannot reach them.
                    }
                    if (ep.name == "Scanner" && c.makeModel.isNotEmpty()) ep.name = c.makeModel
                    rememberScanner(ep, s?.human() ?: "", c.serial)
                    if (silent) { render(); return@runOnUiThread }
                    screen = Screen.SCANNER
                    showBanner("Connected. ${c.sources().joinToString(" + ")}" +
                        (if (c.duplex) ", duplex" else "") +
                        ", up to ${c.resolutions.maxOrNull() ?: "?"} DPI.")
                }
            } catch (e: Exception) {
                runOnUiThread { busy = false
                    savedScanners.firstOrNull { savedKey(it.ep) == savedKey(ep) }
                        ?.let { it.online = false; saveSaved() }
                    val tls = (e.message ?: "").contains("TLS", true) ||
                        (e.message ?: "").contains("certificate", true)
                    if (!silent && tls && ep.scheme == "https" && !ep.allowSelfSigned &&
                        Escl.isLocalHost(ep.host) && !isFinishing) {
                        // Many LAN scanners use a self-signed certificate.
                        // Trusting it is the user's explicit choice, never
                        // automatic: ask once, remember only if he accepts.
                        render()
                        GlassAlertBuilder()
                            .setTitle("Trust this scanner's certificate?")
                            .setMessage("${ep.name} at ${ep.host}:${ep.port} uses a " +
                                "self-signed certificate, common for home/office " +
                                "scanners. Only accept if this is your own scanner " +
                                "on your Wi-Fi. The choice is remembered for this " +
                                "scanner; remove it in Settings to forget it.")
                            .setPositiveButton("Trust & connect") { _, _ ->
                                connect(ep.copy(allowSelfSigned = true))
                            }
                            .setNegativeButton("Cancel") { _, _ ->
                                showBanner("Not connected. Certificate was not trusted.", true)
                            }
                            .show()
                    } else if (silent) showBanner("Last printer ${ep.host} is offline or asleep. " +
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
                runOnUiThread { status = s; markSeen(ep, s.human()); render() }
            } catch (e: Exception) {
                runOnUiThread {
                    savedScanners.firstOrNull { savedKey(it.ep) == savedKey(ep) }
                        ?.let { it.online = false; saveSaved() }
                    showBanner(e.message ?: "Status failed.", true) }
            }
        }
    }
    // Pages "+" tile: ONE tap scans a new page directly into the SAME document
    // reusing the EXACT previous source and settings — no chooser, no
    // reselection, no navigation, no high-DPI confirm. To change anything,
    // the user picks it on the Scan page before tapping +.
    // Only exception: previous source is ADF and the feeder is empty. Then
    // never silently scan the flatbed instead — ask: load paper in the ADF,
    // use flatbed (his explicit choice, becomes the new previous source),
    // or cancel. If the scanner does not report ADF state, the ADF scan is
    // attempted and this same dialog appears if it fails for empty feeder.
    private fun rescanPage() {
        if (busy || scanning || pages.isEmpty()) return
        val ep = endpoint ?: run {
            showBanner("No scanner connected. Set up your printer in Settings first.", true)
            screen = Screen.SETTINGS; render(); return
        }
        val idx = selected.coerceIn(0, pages.lastIndex)
        GlassAlertBuilder()
            .setTitle("Rescan page ${idx + 1}?")
            .setMessage("Scan again with ${choiceSummary()}. The new scan " +
                "replaces this page in the same position; its edits are reset.")
            .setPositiveButton("Rescan") { _, _ -> doScan(ep, idx) }
            .setNegativeButton("Cancel", null).show()
    }
    private fun scanAnotherPage() {
        if (busy || scanning || adfDialogShowing) return  // ignore double-taps
        val ep = endpoint ?: run {
            showBanner("No scanner connected. Set up your printer in Settings first.", true)
            screen = Screen.SETTINGS; render(); return
        }
        val sources = caps?.sources()?.ifEmpty { listOf(choice.source) } ?: listOf(choice.source)
        if (choice.source !in sources)
            choice.source = if ("Flatbed" in sources) "Flatbed" else sources.first()
        persistChoice()
        doScan(ep)
    }
    private fun startScan() {
        val ep = endpoint ?: run {
            showBanner("No scanner connected. Set up your printer in Settings first.", true)
            screen = Screen.SETTINGS; render(); return
        }
        if (choice.dpi >= 600) {
            GlassAlertBuilder().setTitle("Very high DPI (${choice.dpi})")
                .setMessage("Files will be huge and scanning slow. 300 DPI is enough for documents and PDF.")
                .setPositiveButton("Scan anyway") { _, _ -> doScan(ep) }
                .setNegativeButton("Use 300 DPI") { _, _ ->
                    choice.dpi = caps?.clampDpi(choice.source, 300) ?: 300
                    persistChoice(); render()
                }.show()
            return
        }
        doScan(ep)
    }
    private fun adfEmpty(st: ScannerStatusInfo?): Boolean {
        if (st == null) return false
        val all = (st.adfState + " " + st.reasons.joinToString(" ")).lowercase()
        return "empty" in all || "nopaper" in all || "paperempty" in all ||
            "no paper" in all || "paper out" in all
    }
    private fun isAdfEmptyError(msg: String): Boolean {
        val m = msg.lowercase()
        return "empty" in m || "nopaper" in m || "paperempty" in m ||
            "no paper" in m || "no pages were received" in m ||
            "http 409" in m || ("adf" in m && "paper" in m) ||
            ("feeder" in m && "paper" in m)
    }
    private fun choiceSummary(): String =
        "${choice.source} \u00b7 ${choice.dpi} DPI \u00b7 ${colorLabel(choice.colorMode)} \u00b7 " +
            "${choice.pageName} \u00b7 ${formatLabel(choice.format)}" +
            if (choice.duplex && choice.source == "ADF") " \u00b7 duplex" else ""
    // ADF was the previous source but the feeder has no paper. Ask, never
    // silently switch source. All other settings stay exactly as before.
    private fun showAdfEmptyDialog(ep: ScannerEndpoint, replaceIndex: Int = -1) {
        if (isFinishing || adfDialogShowing) return
        busy = false; scanning = false; lastScanFailed = true
        val flatbedAvailable = caps == null || caps!!.sources().contains("Flatbed")
        adfDialogShowing = true
        val b = GlassAlertBuilder()
            .setTitle("ADF feeder is empty")
            .setMessage("Your last scan used the ADF feeder (${choiceSummary()}). " +
                "There is no paper in the feeder now.\n\n" +
                "Load paper on top, then tap \u201cLoad paper in ADF\u201d to scan from the " +
                "feeder with the same settings" +
                (if (flatbedAvailable) ", or put the page on the glass and use flatbed instead."
                 else ".") +
                " Nothing has been scanned yet.")
            .setPositiveButton("Load paper in ADF") { _, _ ->
                adfDialogShowing = false; doScan(ep, replaceIndex)
            }
            .setNeutralButton("Cancel") { _, _ ->
                adfDialogShowing = false
                showBanner("Scan cancelled. ADF feeder is empty \u2014 load paper, " +
                    "or choose Flatbed glass, then scan again.", true)
            }
            .setOnCancelListener {
                adfDialogShowing = false
                showBanner("Scan cancelled. ADF feeder is empty \u2014 load paper, " +
                    "or choose Flatbed glass, then scan again.", true)
            }
        if (flatbedAvailable) b.setNegativeButton("Use flatbed") { _, _ ->
            adfDialogShowing = false
            // His explicit choice: flatbed becomes the previous source for
            // the next +, every other setting stays exactly the same.
            choice.source = "Flatbed"; persistChoice(); doScan(ep, replaceIndex)
        }
        render()
        b.show()
    }
    private fun doScan(ep: ScannerEndpoint, replaceIndex: Int = -1) {
        if (busy || scanning || adfDialogShowing) return
        persistChoice()  // this source/settings are now the previous ones
        // Refresh status first: catches ADF empty / busy / jam before job.
        busy = true; busyText = "Checking scanner\u2026"; banner = null; render()
        io.execute {
            val fresh = try { Escl.status(ep) } catch (e: Exception) { null }
            runOnUiThread {
                if (fresh != null) status = fresh
                val prob = fresh?.problem()
                when {
                    // Jam first: its message also mentions paper.
                    prob != null && "jam" in prob.lowercase() -> {
                        busy = false; lastScanFailed = true
                        showBanner("Paper jam. Clear it on the printer, then Retry.", true) }
                    prob != null && "busy" in prob.lowercase() -> {
                        busy = false; lastScanFailed = true
                        showBanner("Scanner is busy with another job. Wait a moment, then Retry.", true) }
                    choice.source == "ADF" && adfEmpty(fresh) -> {
                        busy = false; showAdfEmptyDialog(ep, replaceIndex) }
                    // Status unknown/unreachable or ADF state not reported:
                    // attempt the exact previous scan anyway. If the feeder
                    // turns out empty, beginScan shows the fallback dialog;
                    // if truly offline, its error banner explains.
                    else -> beginScan(ep, replaceIndex)
                }
            }
        }
    }
    private fun beginScan(ep: ScannerEndpoint, replaceIndex: Int = -1) {
        // Snapshot the exact previous choice for this job. Only capability
        // clamps apply to the snapshot (DPI this source cannot reach,
        // duplex only on a duplex ADF) — the saved choice is never mutated,
        // so the next + reuses the same source/settings again.
        val used = choice.copy(
            dpi = caps?.clampDpi(choice.source, choice.dpi) ?: choice.dpi,
            duplex = choice.duplex && choice.source == "ADF" && caps?.duplex != false)
        busy = true; scanning = true
        exportPageName = used.pageName
        exportW300 = used.width300; exportH300 = used.height300
        busyText = "Starting scan (${used.source})\u2026"; banner = null; render()
        val before = pages.size
        var replacedOnce = false
        io.execute {
            try {
                val n = Escl.scan(ep, used, caps,
                    onProgress = { msg -> runOnUiThread { busyText = msg; render() } },
                    onPage = { bytes, ct ->
                        val page = Store.addPageBytes(this, bytes, ct)
                        runOnUiThread {
                            if (replaceIndex in pages.indices &&
                                pages[replaceIndex].id != page.id &&
                                pages.none { it.id == page.id } &&
                                !replacedOnce) {
                                // Rescan: replace in place, keep position.
                                replacedOnce = true
                                val old = pages[replaceIndex]
                                pages[replaceIndex] = page
                                if (old.file != page.file) File(old.file).delete()
                                selected = replaceIndex
                            } else {
                                pages.add(page); selected = pages.lastIndex
                            }
                            Store.saveSession(this, pages)
                        }
                    })
                runOnUiThread {
                    busy = false; scanning = false; lastScanFailed = false; screen = Screen.EDIT
                    showBanner(if (replacedOnce)
                        "Page ${replaceIndex + 1} rescanned from ${used.source} " +
                        "(${pages.size} total). Tap + to scan another page, or Export PDF."
                        else "Scan complete: $n page(s) added from ${used.source} " +
                        "(${pages.size} total). Tap + to scan another page with the " +
                        "same settings, or Export PDF.")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    busy = false; scanning = false; lastScanFailed = true
                    if (pages.size > before) screen = Screen.EDIT
                    val msg = e.message ?: "Scan failed."
                    if (used.source == "ADF" && pages.size == before &&
                        !replacedOnce && isAdfEmptyError(msg)) {
                        showAdfEmptyDialog(ep, replaceIndex)
                    } else {
                        val kept = if (pages.size > before)
                            " ${pages.size - before} page(s) already received were kept." else ""
                        showBanner(msg + kept + " Fix the cause, then tap Retry scan.", true)
                    }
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
        Thread { Thread.sleep(30000); runOnUiThread {
            if (discovering) { stopDiscovery(); discoveryRan = true; render() } } }.start()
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
                        allowSelfSigned = false)  // explicit user consent only, see connect()
                    val idx = discovered.indexOfFirst { it.host == host }
                    if (idx < 0) discovered.add(cand)
                    else if (rank(scheme, i.port) <
                             rank(discovered[idx].scheme, discovered[idx].port))
                        discovered[idx] = cand   // keep best endpoint, hide duplicates
                    // IP-change re-match: same model name at a new address
                    // updates the saved entry (and current endpoint).
                    savedScanners.firstOrNull {
                        normName(it.ep.name).isNotEmpty() &&
                            normName(it.ep.name) == normName(model) &&
                            savedKey(it.ep) != host.lowercase()
                    }?.let { sv ->
                        val wasCurrent = endpoint?.let { e ->
                            savedKey(e) == savedKey(sv.ep) } == true
                        sv.ep = cand.copy(allowSelfSigned = sv.ep.allowSelfSigned)
                        sv.online = true; sv.lastSeen = System.currentTimeMillis()
                        if (wasCurrent) endpoint = sv.ep.copy()
                        saveSaved()
                        showBanner("${sv.ep.name} found at new address $host — " +
                            "saved scanner updated.")
                    }
                    render()
                }
                resolveNext(schemeHint)
            }
        })
    }
    private fun stopDiscovery() {
        if (discovering) discoveryRan = true
        discovering = false
        discoveryListeners.forEach { try { nsd?.stopServiceDiscovery(it) } catch (_: Exception) {} }
        discoveryListeners.clear()
        try { multicastLock?.release() } catch (_: Exception) {}
        multicastLock = null
    }

    // ---------- Edit / export ----------
    private fun importImage() = launchGallery()
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SAF_PDF && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            busy = true; busyText = "Building PDF…"; render()
            val snapshot = pages.toList()
            io.execute {
                try {
                    val file = buildPdf(snapshot)
                    contentResolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { it.copyTo(out) } }
                        ?: throw Exception("Could not write to the chosen file")
                    runOnUiThread { busy = false
                        showBanner("PDF saved to your chosen folder (${Store.humanSize(file.length())})") }
                } catch (e: Throwable) {
                    runOnUiThread { busy = false; showBanner("Save failed: ${e.message}", true) }
                }
            }
            return
        }
        if (requestCode == REQ_SAF_DOCX && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            busy = true; busyText = "Building Word file…"; render()
            val snapshot = pages.toList()
            io.execute {
                try {
                    val file = Store.exportDocx(
                        this, snapshot, exportBase(), exportQuality)
                    Store.addHistory(this, Store.HistoryEntry(
                        System.currentTimeMillis(), docSourceLabel(snapshot),
                        snapshot.size, "DOCX", file.absolutePath, exportBase()))
                    contentResolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { it.copyTo(out) } }
                        ?: throw Exception("Could not write to the chosen file")
                    runOnUiThread { busy = false
                        showBanner("Word file (pictures only, no text layer) " +
                            "saved to your chosen folder") }
                } catch (e: Throwable) {
                    runOnUiThread { busy = false
                        showBanner("Save failed: ${e.message}", true) }
                }
            }
            return
        }
        if (requestCode == REQ_SAF_IMAGES && resultCode == RESULT_OK) {
            val tree = data?.data ?: return
            busy = true; busyText = "Exporting images…"; render()
            val snapshot = pages.toList()
            io.execute {
                try {
                    val files = Store.exportImages(this, snapshot, exportBase(),
                        false, exportQuality)
                    val docId = android.provider.DocumentsContract
                        .getTreeDocumentId(tree)
                    val dirUri = android.provider.DocumentsContract
                        .buildDocumentUriUsingTree(tree, docId)
                    var saved = 0
                    files.forEach { f ->
                        val child = android.provider.DocumentsContract.createDocument(
                            contentResolver, dirUri, "image/jpeg", f.name)
                        if (child != null) {
                            contentResolver.openOutputStream(child)?.use { out ->
                                f.inputStream().use { it.copyTo(out) } }
                            saved++
                        }
                    }
                    Store.addHistory(this, Store.HistoryEntry(System.currentTimeMillis(),
                        docSourceLabel(snapshot), snapshot.size, "JPEG",
                        files.firstOrNull()?.absolutePath ?: "", exportBase()))
                    runOnUiThread { busy = false
                        showBanner("$saved image(s) saved to your chosen folder") }
                } catch (e: Throwable) {
                    runOnUiThread { busy = false; showBanner("Save failed: ${e.message}", true) }
                }
            }
            return
        }
        if (requestCode == REQ_SAF_TXT && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            busy = true; busyText = "Saving text file…"; render()
            val text = ocrText
            io.execute {
                try {
                    val file = Store.exportTxt(this, text, exportBase())
                    contentResolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { it.copyTo(out) } }
                        ?: throw Exception("Could not write to the chosen file")
                    runOnUiThread { busy = false
                        showBanner("Text saved to your chosen folder " +
                            "(${Store.humanSize(file.length())})") }
                } catch (e: Throwable) {
                    runOnUiThread { busy = false
                        showBanner("Save failed: ${e.message}", true) }
                }
            }
            return
        }
        if (requestCode == REQ_SAF_SEARCHABLE && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            busy = true; busyText = "Building searchable PDF…"; render()
            val items = ocrPageItems; val corrected = correctedOcrPages()
            io.execute {
                try {
                    val file = Store.exportSearchablePdf(
                        this, items, corrected, exportBase(), exportQuality)
                    Store.addHistory(this, Store.HistoryEntry(
                        System.currentTimeMillis(), "Searchable PDF",
                        items.size, "PDF", file.absolutePath,
                        exportBase() + "_searchable"))
                    contentResolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { it.copyTo(out) } }
                        ?: throw Exception("Could not write to the chosen file")
                    runOnUiThread { busy = false
                        showBanner("Searchable PDF saved to your chosen " +
                            "folder (${Store.humanSize(file.length())})") }
                } catch (e: Throwable) {
                    runOnUiThread { busy = false
                        showBanner("Save failed: ${e.message}", true) }
                }
            }
            return
        }
        if (requestCode == REQ_OCR_GALLERY) {
            if (resultCode == RESULT_OK) {
                val uri = data?.data
                    ?: data?.clipData?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)?.uri
                if (uri == null) {
                    showBanner("No photo was picked.", true); return
                }
                busy = true; busyText = "Importing photo…"; render()
                io.execute {
                    val page = Store.addImported(this, uri)
                    runOnUiThread {
                        busy = false
                        if (page == null) {
                            toolScreen = "extract"
                            showBanner("That image could not be imported. " +
                                "Try another photo.", true)
                        } else {
                            pages.add(page); selected = pages.lastIndex
                            Store.saveSession(this, pages)
                            runOcr(listOf(page))
                        }
                    }
                }
            } else {
                toolScreen = "extract"; render()
            }
            return
        }
        if (requestCode == REQ_CAMERA) {
            val file = pendingFile
            if (resultCode == RESULT_OK && file != null && file.length() > 0) {
                // Book/Sign/Smart Erase/ID go straight to processing;
                // plain Scan keeps the corners + filter review.
                if (camMode == "Scan") beginPending(file, "Camera")
                else handleCaptured(file)
            } else if (resultCode == RESULT_OK) {
                discardPending()
                showBanner("The camera did not save a photo. Try again, " +
                    "or import from the gallery instead.", true)
            } else {
                discardPending()
                camStage = 0; screen = Screen.EDIT
                showBanner(if (camBatchAdded > 0)
                    "Capture cancelled — your ${pages.size} page(s) are saved."
                    else "Capture cancelled.")
            }
            return
        }
        if (requestCode == REQ_GALLERY) {
            if (resultCode == RESULT_OK) {
                val uris = mutableListOf<Uri>()
                data?.clipData?.let { cd ->
                    for (i in 0 until cd.itemCount) cd.getItemAt(i).uri?.let { uris.add(it) }
                }
                if (uris.isEmpty()) data?.data?.let { uris.add(it) }
                if (uris.isEmpty()) {
                    showBanner("No photo was picked.", true); return
                }
                galleryQueue = uris.take(20).toMutableList()
                beginNextGallery()
            }
            return
        }
        if (requestCode == REQ_FILES) {
            if (resultCode == RESULT_OK) {
                val uris = mutableListOf<Uri>()
                data?.clipData?.let { cd ->
                    for (i in 0 until cd.itemCount) cd.getItemAt(i).uri?.let { uris.add(it) } }
                if (uris.isEmpty()) data?.data?.let { uris.add(it) }
                if (uris.isEmpty()) showBanner("No file was picked.", true)
                else handleImportedFiles(uris)
            }
            return
        }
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
    // ---------- Camera scan (v0.4.0, built-in only) ----------
    // Capture delegates to the phone camera app (no CAMERA permission);
    // edge detection, corners, perspective and filters are our own
    // pure-Kotlin processing (DocProcess). Pages land in the same
    // session as printer scans, so editor/export/history are shared.
    // ---------- In-app camera (v0.5.0, Camera2) ----------
    private fun openCameraMode(mode: String) {
        if (busy) return
        camMode = mode; camBatchAdded = 0
        lastQuad = null; stableFrames = 0; countdown = 0
        if (mode == "ID Cards" || mode == "Sign" || mode == "Smart Erase" ||
            mode == "Extract Text") {
            idFrontPage = null; batchMode = false }
        hdOn = exportQuality == "High"
        if (checkSelfPermission(Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED) {
            camStage = 4; render()
        } else {
            GlassAlertBuilder()
                .setTitle("Camera permission")
                .setMessage("Xscanner uses the camera only to scan documents " +
                    "inside the app. Photos stay on this phone unless you " +
                    "share them. You can also keep using your phone's " +
                    "camera app instead — no permission needed for that.")
                .setPositiveButton("Use in-app camera") { _, _ ->
                    requestPermissions(arrayOf(Manifest.permission.CAMERA),
                        REQ_CAM_PERM) }
                .setNegativeButton("Use camera app") { _, _ -> launchCameraIntent() }
                .setNeutralButton("Cancel") { _, _ -> render() }.show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int,
            permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CAM_PERM) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            camStage = 4; render()
        } else {
            toast("Camera permission denied — using your camera app instead")
            launchCameraIntent()
        }
    }

    private fun camText(text: String, size: Float = 14f,
                        color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text; textSize = size; setTextColor(color)
            gravity = Gravity.CENTER
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    private fun renderCameraScreen() {
        saveSaved()
        try { window.statusBarColor = Color.BLACK
            window.navigationBarColor = Color.BLACK } catch (_: Throwable) {}
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK)
            setPadding(0, statusInset, 0, navInset)
        }
        // Top bar: close | flash | HD | menu
        val flashTv = camText(when (flashMode) {
            "On" -> "On"; "Auto" -> "Auto"; else -> "Off" }, 14f).apply {
            fun flashIcon() = iconDrawable(when (flashMode) {
                "On" -> R.drawable.ic_flash_on
                "Auto" -> R.drawable.ic_flash_auto
                else -> R.drawable.ic_flash_off }, Color.WHITE, 20)
            setCompoundDrawables(flashIcon(), null, null, null)
            compoundDrawablePadding = dp(5)
            minWidth = dp(72); minHeight = dp(52)
            contentDescription = "Flash $flashMode, tap to change"
            setOnClickListener {
                flashMode = when (flashMode) {
                    "Off" -> "Auto"; "Auto" -> "On"; else -> "Off" }
                text = when (flashMode) {
                    "On" -> "On"; "Auto" -> "Auto"; else -> "Off" }
                setCompoundDrawables(iconDrawable(when (flashMode) {
                    "On" -> R.drawable.ic_flash_on
                    "Auto" -> R.drawable.ic_flash_auto
                    else -> R.drawable.ic_flash_off }, Color.WHITE, 20), null, null, null)
                contentDescription = "Flash $flashMode, tap to change"
                updatePreviewRequest()
            } }
        val hdTv = camText("HD", 12f, if (hdOn) Color.BLACK else Color.WHITE, true).apply {
            setCompoundDrawables(iconDrawable(R.drawable.ic_hd,
                if (hdOn) Color.BLACK else Color.WHITE, 18), null, null, null)
            compoundDrawablePadding = dp(3)
            minWidth = dp(44); minHeight = dp(36)
            background = glassBg(if (hdOn) Color.WHITE else Color.TRANSPARENT,
                1f, 6, Color.WHITE, lens = false)
            contentDescription = if (hdOn) "HD quality on" else "HD quality off"
            setOnClickListener {
                hdOn = !hdOn
                exportQuality = if (hdOn) "High" else "Balanced"; saveSaved()
                setTextColor(if (hdOn) Color.BLACK else Color.WHITE)
                setCompoundDrawables(iconDrawable(R.drawable.ic_hd,
                    if (hdOn) Color.BLACK else Color.WHITE, 18), null, null, null)
                background = glassBg(if (hdOn) Color.WHITE else Color.TRANSPARENT,
                    1f, 6, Color.WHITE, lens = false)
                toast(if (hdOn) "HD quality (High)" else "Balanced quality")
            } }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            addView(FrameLayout(this@MainActivity).apply {
                minimumWidth = dp(52); minimumHeight = dp(52)
                contentDescription = "Close camera"
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_close); setColorFilter(Color.WHITE)
                    layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER) })
                setOnClickListener { closeCamera2(); camStage = 0; render() } })
            addView(View(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
            addView(flashTv); addView(hdTv)
            addView(FrameLayout(this@MainActivity).apply {
                minimumWidth = dp(52); minimumHeight = dp(52)
                contentDescription = "Camera settings"
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_more_vert); setColorFilter(Color.WHITE)
                    layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER) })
                setOnClickListener { cameraSettingsMenu() } })
        })
        // Live preview + prompt + batch badge
        val previewBox = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.parseColor("#1A1A1C"))
        }
        val texture = TextureView(this).apply {
            camTextureRef = this
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT)
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    openCamera2(this@apply, w, h) }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                    configureTransform(this@apply, w, h) }
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    closeCamera2(); return true }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
            setOnTouchListener { v, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    tapFocus(v.width, v.height, e.x, e.y); v.performClick() }
                true }
        }
        previewBox.addView(texture)
        camPromptRef = camText(camPromptText(), 13f).apply {
            setOnClickListener {
                if (countdown > 0) { cancelCountdown()
                    toast("Auto-capture cancelled") } }
            background = glassBg(Color.argb(150, 0, 0, 0), 1f, 999, lens = false)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(14) }
        }
        previewBox.addView(camPromptRef)
        // Book mode centre guide: align the book spine with this line.
        camGuideRef = FrameLayout(this).apply {
            visibility = if (camMode == "Book") View.VISIBLE else View.GONE
            contentDescription = "Book centre guide"
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT)
            addView(View(this@MainActivity).apply {
                setBackgroundColor(Color.argb(200, 255, 255, 255))
                layoutParams = FrameLayout.LayoutParams(dp(2),
                    ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER) })
            addView(camText("Book spine here", 12f).apply {
                background = glassBg(Color.argb(150, 0, 0, 0), 1f, 999, lens = false)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                    .apply { bottomMargin = dp(70) } })
        }
        previewBox.addView(camGuideRef)
        camBadgeRef = camText("${pages.size} page${if (pages.size == 1) "" else "s"}",
            12f, Color.BLACK, true).apply {
            background = glassBg(Color.WHITE, 1f, 999, lens = false)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            visibility = if (batchMode || camBatchAdded > 0) View.VISIBLE else View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END).apply {
                topMargin = dp(14); rightMargin = dp(14) }
        }
        previewBox.addView(camBadgeRef)
        camThumbRef = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = glassBg(Color.WHITE, 1f, 8, Color.WHITE, lens = false)
            contentDescription = "Last captured page, tap for Pages"
            visibility = if (pages.isNotEmpty()) View.VISIBLE else View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(46), dp(60),
                Gravity.BOTTOM or Gravity.START).apply {
                leftMargin = dp(14); bottomMargin = dp(14) }
            setOnClickListener {
                closeCamera2(); camStage = 0; screen = Screen.EDIT; render() }
            if (pages.isNotEmpty()) {
                val last = pages.last()
                io.execute {
                    val bmp = Store.renderPage(last, 200, applyScale = false)
                    if (bmp != null) runOnUiThread {
                        if (camStage == 4) setImageBitmap(bmp)
                        else if (!bmp.isRecycled) bmp.recycle() }
                }
            }
        }
        previewBox.addView(camThumbRef)
        camDoneRef = camText("Done", 14f, Color.BLACK, true).apply {
                background = glassBg(Color.WHITE, 1f, 999, lens = false)
                setPadding(dp(18), dp(11), dp(18), dp(11)); minHeight = dp(48)
                contentDescription = "Done capturing, go to Pages"
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.END).apply {
                    rightMargin = dp(14); bottomMargin = dp(14) }
                setOnClickListener {
                    closeCamera2(); camStage = 0; screen = Screen.EDIT
                    showBanner("${pages.size} page(s) ready. Export PDF when done.") }
                visibility = if (batchMode || camBatchAdded > 0)
                    View.VISIBLE else View.GONE
            }
        previewBox.addView(camDoneRef)
        root.addView(previewBox)
        // Single / Batch toggle
        val singleTv = camText("Single", 13.5f,
            if (!batchMode) Color.BLACK else Color.WHITE, !batchMode)
        val batchTv = camText("Batch", 13.5f,
            if (batchMode) Color.BLACK else Color.WHITE, batchMode)
        val autoTv = camText("Auto", 13.5f,
            if (autoCapture) Color.BLACK else Color.WHITE, autoCapture)
        fun styleToggle() {
            singleTv.setTextColor(if (!batchMode) Color.BLACK else Color.WHITE)
            batchTv.setTextColor(if (batchMode) Color.BLACK else Color.WHITE)
            singleTv.background = glassBg(
                if (!batchMode) Color.WHITE else Color.TRANSPARENT, 1f, 999, lens = false)
            batchTv.background = glassBg(
                if (batchMode) Color.WHITE else Color.TRANSPARENT, 1f, 999, lens = false)
            autoTv.setTextColor(if (autoCapture) Color.BLACK else Color.WHITE)
            autoTv.background = glassBg(
                if (autoCapture) Color.WHITE else Color.TRANSPARENT, 1f, 999, lens = false)
            autoTv.contentDescription = if (autoCapture)
                "Auto-capture on, tap to turn off" else "Auto-capture off, tap to turn on"
        }
        listOf(singleTv, batchTv, autoTv).forEach {
            it.minWidth = dp(84); it.minimumHeight = dp(44)
            it.setPadding(dp(18), dp(10), dp(18), dp(10)) }
        styleToggle()
        singleTv.setOnClickListener {
            if (batchMode) { batchMode = false; styleToggle(); refreshCameraChrome() } }
        batchTv.setOnClickListener {
            if (!batchMode) { batchMode = true; styleToggle(); refreshCameraChrome() } }
        autoTv.setOnClickListener {
            autoCapture = !autoCapture; saveSaved()
            if (!autoCapture) cancelCountdown()
            lastQuad = null; stableFrames = 0
            styleToggle(); refreshCameraChrome()
            toast(if (autoCapture)
                "Auto-capture on — hold steady over a page"
                else "Auto-capture off")
            if (autoCapture) startAutoCaptureLoop() }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(12); bottomMargin = dp(4) }
            background = glassBg(Color.parseColor("#2C2C2E"), 1f, 999, lens = false)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            addView(singleTv); addView(batchTv); addView(autoTv)
        })
        // Mode strip
        val modes = listOf("Extract Text", "Sign", "Scan", "Book", "ID Cards", "Smart Erase")
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                setPadding(dp(30), dp(8), dp(30), dp(2))
                camModeRefs.clear()
                modes.forEach { mode ->
                    val sel = mode == camMode
                    val modeTv = camText(mode, 13f,
                        if (sel) Color.WHITE else Color.parseColor("#9A9AA0"), sel)
                        .apply {
                            minHeight = dp(48)
                            setPadding(dp(14), dp(12), dp(14), dp(12))
                            contentDescription = mode +
                                if (sel) ", selected" else ""
                            setOnClickListener {
                                if (camMode != mode) {
                                    camMode = mode
                                    lastQuad = null; stableFrames = 0
                                    cancelCountdown()
                                    if (mode == "ID Cards" || mode == "Sign" ||
                                        mode == "Smart Erase" ||
                                        mode == "Extract Text") {
                                        idFrontPage = null; batchMode = false }
                                    refreshCameraChrome() } }
                        }
                    camModeRefs[mode] = modeTv; addView(modeTv)
                }
            })
        })
        // Bottom controls: All Features | shutter | Import Images | Import Files
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(18))
            fun ctrl(icon: Int, label: String, action: () -> Unit) =
                LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    contentDescription = label
                    setOnClickListener { action() }
                    addView(ImageView(this@MainActivity).apply {
                        setImageResource(icon); setColorFilter(Color.WHITE)
                        layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)) })
                    addView(camText(label, 10.5f, Color.parseColor("#C9C9CE")))
                }
            addView(ctrl(R.drawable.ic_apps, "All Features") {
                closeCamera2(); camStage = 0; toolScreen = "all"; render() })
            addView(View(this@MainActivity).apply {
                background = glassBg(Color.WHITE, 1f, 999,
                    Color.parseColor("#55555A"), lens = false)
                contentDescription = "Capture page"
                layoutParams = LinearLayout.LayoutParams(dp(74), dp(74))
                setOnClickListener { pressAnim(this); capturePhoto() }
            })
            addView(ctrl(R.drawable.ic_photo_library, "Import Images") {
                closeCamera2(); camStage = 0; launchGallery() })
            addView(ctrl(R.drawable.ic_folder_open, "Import Files") {
                closeCamera2(); camStage = 0; launchImportFiles(false) })
        })
        setContentView(root)
        activeScroll = null; renderedScreen = screen
        if (autoCapture) startAutoCaptureLoop()
    }

    private fun camPromptText(): String = when {
        countdown > 0 -> "Auto-capture in $countdown — tap here to cancel"
        camMode == "ID Cards" && idFrontPage == null ->
            "ID Cards — capture the FRONT"
        camMode == "ID Cards" -> "Flip the card — capture the BACK"
        camMode == "Book" -> "Book — line the spine up with the centre guide"
        camMode == "Sign" -> "Sign — capture the page, then place your signature"
        camMode == "Smart Erase" -> "Smart Erase — capture, then cover what you remove"
        camMode == "Extract Text" -> "Extract Text — capture a page to read its text"
        autoCapture -> "Auto-capture on — hold steady over the page"
        batchMode -> "Batch — keep capturing, then Done"
        else -> "Fit the page in frame, then tap the shutter" }

    private fun cancelCountdown() {
        countdown = 0; stableFrames = 0; lastQuad = null
        if (camStage == 4) camPromptRef?.text = camPromptText()
    }

    /**
     * Auto-capture: sample the preview, detect the document quad, and
     * require it to stay put across frames before a cancellable
     * countdown fires the shutter once. Cooldown after each capture
     * prevents duplicates; manual shutter always works.
     */
    private fun startAutoCaptureLoop() {
        val handler = autoHandler ?: Handler(Looper.getMainLooper())
            .also { autoHandler = it }
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed(object : Runnable {
            override fun run() {
                if (camStage != 4 || !autoCapture) return
                if (!capturing && countdown == 0 &&
                    System.currentTimeMillis() > autoCooldownUntil) {
                    val bmp = try { camTextureRef?.getBitmap(240, 320) }
                        catch (_: Throwable) { null }
                    if (bmp != null) {
                        val quad = CameraScan.detectCorners(bmp)
                        bmp.recycle()
                        if (quad != null &&
                            DocProcess.quadMovement(lastQuad, quad) < 0.02f) {
                            stableFrames++
                        } else stableFrames = if (quad != null) 1 else 0
                        lastQuad = quad
                        if (stableFrames >= 3) {
                            stableFrames = 0; countdown = 3
                            camPromptRef?.text = camPromptText()
                            handler.postDelayed({ countdownStep() }, 700L)
                        }
                    }
                }
                handler.postDelayed(this, 650L)
            }
        }, 650L)
    }
    private fun countdownStep() {
        if (camStage != 4 || !autoCapture || countdown == 0) {
            countdown = 0; return
        }
        countdown--
        if (countdown > 0) {
            camPromptRef?.text = camPromptText()
            autoHandler?.postDelayed({ countdownStep() }, 700L)
        } else {
            camPromptRef?.text = camPromptText()
            autoCooldownUntil = System.currentTimeMillis() + 3000L
            lastQuad = null; stableFrames = 0
            capturePhoto()
        }
    }

    /** Update camera chrome in place — never re-render (that would
     *  tear down the live preview surface). */
    private fun refreshCameraChrome() {
        camPromptRef?.text = camPromptText()
        camGuideRef?.visibility =
            if (camMode == "Book") View.VISIBLE else View.GONE
        camBadgeRef?.apply {
            text = "${pages.size} page${if (pages.size == 1) "" else "s"}"
            visibility = if (batchMode || camBatchAdded > 0)
                View.VISIBLE else View.GONE }
        camDoneRef?.visibility = if (batchMode || camBatchAdded > 0)
            View.VISIBLE else View.GONE
        camModeRefs.forEach { (mode, tv) ->
            val sel = mode == camMode
            tv.setTextColor(if (sel) Color.WHITE else Color.parseColor("#9A9AA0"))
            tv.typeface = if (sel) Typeface.create("sans-serif-medium",
                Typeface.NORMAL) else Typeface.create("sans-serif", Typeface.NORMAL)
            tv.contentDescription = mode + if (sel) ", selected" else "" }
        if (pages.isNotEmpty()) {
            camThumbRef?.visibility = View.VISIBLE
            val last = pages.last()
            io.execute {
                val bmp = Store.renderPage(last, 200, applyScale = false)
                if (bmp != null) runOnUiThread {
                    if (camStage == 4) camThumbRef?.setImageBitmap(bmp)
                    else if (!bmp.isRecycled) bmp.recycle() }
            }
        }
    }

    private fun cameraSettingsMenu() {
        val items = arrayOf(
            "Quality: $exportQuality (tap HD to switch)",
            "Page size: $camPageSize",
            "Filter: $camFilter",
            "Auto-capture: ${if (autoCapture) "On" else "Off"}",
            "Use camera app instead")
        GlassAlertBuilder().setTitle("Camera settings")
            .setItems(items) { _, which ->
                when (which) {
                    1 -> {
                        val sizes = arrayOf("A4", "Letter", "ID card")
                        GlassAlertBuilder().setTitle("Page size")
                            .setItems(sizes) { _, i ->
                                camPageSize = sizes[i]; saveSaved()
                                toast("Page size $camPageSize") }.show() }
                    2 -> {
                        val filters = DocProcess.FILTERS.toTypedArray()
                        GlassAlertBuilder().setTitle("Filter")
                            .setItems(filters) { _, i ->
                                camFilter = filters[i]; saveSaved()
                                toast("Filter $camFilter") }.show() }
                    3 -> { autoCapture = !autoCapture; saveSaved()
                        if (!autoCapture) cancelCountdown()
                        refreshCameraChrome()
                        if (autoCapture) startAutoCaptureLoop()
                        toast(if (autoCapture) "Auto-capture on"
                            else "Auto-capture off") }
                    4 -> { closeCamera2(); camStage = 0; launchCameraIntent() }
                }
            }.show()
    }

    private fun startCamThread() {
        if (camThread != null) return
        camThread = HandlerThread("xscanner-camera").apply { start() }
        camHandler = Handler(camThread!!.looper)
    }

    private fun closeCamera2() {
        autoHandler?.removeCallbacksAndMessages(null)
        countdown = 0; stableFrames = 0; lastQuad = null
        camTextureRef = null; camGuideRef = null
        try { captureSession?.close() } catch (_: Throwable) {}
        try { cameraDevice?.close() } catch (_: Throwable) {}
        try { imageReader?.close() } catch (_: Throwable) {}
        captureSession = null; cameraDevice = null; imageReader = null
        try { previewSurfaceRef?.release() } catch (_: Throwable) {}
        previewSurfaceRef = null
        capturing = false
        camThread?.quitSafely(); camThread = null; camHandler = null
    }

    private fun chooseSize(sizes: Array<Size>, maxW: Int, maxArea: Long): Size =
        sizes.filter { it.width <= maxW && it.width.toLong() * it.height <= maxArea }
            .maxByOrNull { it.width.toLong() * it.height }
            ?: sizes.minByOrNull { it.width.toLong() * it.height } ?: Size(1920, 1080)

    private fun openCamera2(texture: TextureView, viewW: Int, viewH: Int) {
        if (cameraDevice != null) { configureTransform(texture, viewW, viewH); return }
        startCamThread()
        try {
            val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK
            } ?: manager.cameraIdList.firstOrNull() ?: run {
                toast("No camera found — using your camera app instead")
                camStage = 0; launchCameraIntent(); return }
            val chars = manager.getCameraCharacteristics(cameraId)
            sensorOrientation = chars.get(
                CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: run { toast("Camera unavailable"); camStage = 0; render(); return }
            previewSize = chooseSize(
                map.getOutputSizes(SurfaceTexture::class.java), 1920, 2_100_000L)
            val jpegSize = chooseSize(
                map.getOutputSizes(ImageFormat.JPEG), 4032, 12_500_000L)
            imageReader = ImageReader.newInstance(
                jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)
            imageReader!!.setOnImageAvailableListener({ reader ->
                val image = try { reader.acquireLatestImage() } catch (_: Throwable) { null }
                if (image != null) {
                    try {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining()); buffer.get(bytes)
                        val file = File(CameraScan.captureDir(this),
                            "capture_${System.currentTimeMillis()}.jpg")
                        file.writeBytes(bytes)
                        runOnUiThread { handleCaptured(file) }
                    } catch (e: Throwable) {
                        runOnUiThread { capturing = false
                            toast("Capture failed: ${e.message}") }
                    } finally { image.close() }
                }
            }, camHandler)
            if (checkSelfPermission(Manifest.permission.CAMERA) !=
                PackageManager.PERMISSION_GRANTED) return
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    cameraDevice = device
                    createPreviewSession(texture, viewW, viewH)
                }
                override fun onDisconnected(device: CameraDevice) {
                    device.close(); if (cameraDevice == device) cameraDevice = null }
                override fun onError(device: CameraDevice, error: Int) {
                    device.close(); if (cameraDevice == device) cameraDevice = null
                    runOnUiThread {
                        if (camStage == 4) {
                            toast("Camera error — using your camera app instead")
                            closeCamera2(); camStage = 0; launchCameraIntent() } }
                }
            }, camHandler)
        } catch (e: Throwable) {
            toast("Camera unavailable: ${e.message}")
            camStage = 0; render()
        }
    }

    private fun createPreviewSession(texture: TextureView, viewW: Int, viewH: Int) {
        val device = cameraDevice ?: return
        val st = texture.surfaceTexture ?: return
        val size = previewSize ?: Size(1920, 1080)
        st.setDefaultBufferSize(size.width, size.height)
        val previewSurface = Surface(st); previewSurfaceRef = previewSurface
        configureTransform(texture, viewW, viewH)
        try {
            device.createCaptureSession(
                listOf(previewSurface, imageReader!!.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        captureSession = session; updatePreviewRequest() }
                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        runOnUiThread { toast("Camera preview failed") } }
                }, camHandler)
        } catch (e: Throwable) {
            runOnUiThread { toast("Camera preview failed: ${e.message}") }
        }
    }

    private fun applyFlash(builder: CaptureRequest.Builder) {
        builder.set(CaptureRequest.CONTROL_AE_MODE, when (flashMode) {
            "On" -> CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
            "Auto" -> CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
            else -> CaptureRequest.CONTROL_AE_MODE_ON })
        builder.set(CaptureRequest.FLASH_MODE,
            if (flashMode == "Off") CaptureRequest.FLASH_MODE_OFF
            else CaptureRequest.FLASH_MODE_SINGLE)
    }

    private fun updatePreviewRequest() {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        try {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            // Preview surface is the session's first output via a dummy
            // target add: rebuild from imageReader-independent surface.
            previewSurfaceRef?.let { builder.addTarget(it) }
            builder.set(CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            applyFlash(builder)
            session.setRepeatingRequest(builder.build(), null, camHandler)
        } catch (_: Throwable) { /* preview keeps last request */ }
    }
    private var previewSurfaceRef: Surface? = null

    private fun configureTransform(texture: TextureView, viewW: Int, viewH: Int) {
        val size = previewSize ?: return
        if (viewW == 0 || viewH == 0) return
        val rotation = windowManager.defaultDisplay.rotation
        val matrix = Matrix()
        val viewRect = android.graphics.RectF(0f, 0f, viewW.toFloat(), viewH.toFloat())
        val centerX = viewRect.centerX(); val centerY = viewRect.centerY()
        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
            val bufferRect = android.graphics.RectF(0f, 0f,
                size.height.toFloat(), size.width.toFloat())
            bufferRect.offset(centerX - bufferRect.centerX(),
                centerY - bufferRect.centerY())
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL)
            val scale = maxOf(viewH.toFloat() / size.height,
                viewW.toFloat() / size.width)
            matrix.postScale(scale, scale, centerX, centerY)
            matrix.postRotate((90 * (rotation - 2)).toFloat(), centerX, centerY)
        } else {
            // Center-crop portrait preview to fill the box.
            val scale = maxOf(viewW.toFloat() / size.height,
                viewH.toFloat() / size.width)
            matrix.postScale(scale * size.height / viewW,
                scale * size.width / viewH, centerX, centerY)
        }
        texture.setTransform(matrix)
    }

    private fun tapFocus(viewW: Int, viewH: Int, x: Float, y: Float) {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        try {
            val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) ==
                    CameraCharacteristics.LENS_FACING_BACK } ?: return
            val active = manager.getCameraCharacteristics(cameraId)
                .get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
            val cx = (x / viewW.coerceAtLeast(1) * active.width()).toInt()
            val cy = (y / viewH.coerceAtLeast(1) * active.height()).toInt()
            val half = active.width() / 20
            val rect = Rect((cx - half).coerceAtLeast(0),
                (cy - half).coerceAtLeast(0),
                (cx + half).coerceAtMost(active.width()),
                (cy + half).coerceAtMost(active.height()))
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            previewSurfaceRef?.let { builder.addTarget(it) }
            builder.set(CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AF_REGIONS,
                arrayOf(android.hardware.camera2.params.MeteringRectangle(rect, android.hardware.camera2.params.MeteringRectangle.METERING_WEIGHT_MAX)))
            builder.set(CaptureRequest.CONTROL_AE_REGIONS,
                arrayOf(android.hardware.camera2.params.MeteringRectangle(rect, android.hardware.camera2.params.MeteringRectangle.METERING_WEIGHT_MAX)))
            builder.set(CaptureRequest.CONTROL_AF_TRIGGER,
                CaptureRequest.CONTROL_AF_TRIGGER_START)
            applyFlash(builder)
            session.capture(builder.build(), null, camHandler)
            updatePreviewRequest()
        } catch (_: Throwable) { /* focus is best-effort */ }
    }

    private fun capturePhoto() {
        if (capturing) return
        val device = cameraDevice; val session = captureSession
        val reader = imageReader
        if (device == null || session == null || reader == null) {
            toast("Camera is starting…"); return }
        capturing = true
        try {
            val builder = device.createCaptureRequest(
                CameraDevice.TEMPLATE_STILL_CAPTURE)
            builder.addTarget(reader.surface)
            builder.set(CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            applyFlash(builder)
            val rotation = windowManager.defaultDisplay.rotation
            val degrees = when (rotation) {
                Surface.ROTATION_0 -> 0; Surface.ROTATION_90 -> 90
                Surface.ROTATION_180 -> 180; else -> 270 }
            builder.set(CaptureRequest.JPEG_ORIENTATION,
                (sensorOrientation - degrees + 360) % 360)
            builder.set(CaptureRequest.JPEG_QUALITY, 95.toByte())
            session.capture(builder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureFailed(s: CameraCaptureSession,
                            r: CaptureRequest, f: CaptureFailure) {
                        runOnUiThread { capturing = false
                            toast("Capture failed — try again") } }
                }, camHandler)
        } catch (e: Throwable) {
            capturing = false; toast("Capture failed: ${e.message}")
        }
    }

    /** One captured file from Camera2 or the camera-app intent. */
    private fun handleCaptured(file: File) {
        capturing = false
        autoCooldownUntil = System.currentTimeMillis() + 3000L
        if (camMode == "ID Cards") { handleIdCapture(file); return }
        if (camMode == "Book") { handleBookCapture(file); return }
        if (camMode == "Extract Text") {
            toast("Processing page…")
            io.execute {
                val page = CameraScan.processAutoToPage(this, file,
                    camFilter, exportQuality, camPageSize, "Camera")
                runOnUiThread {
                    file.delete()
                    if (page == null) {
                        toast("Page could not be processed")
                        if (camStage == 4) refreshCameraChrome()
                        return@runOnUiThread }
                    pages.add(page); selected = pages.lastIndex
                    camBatchAdded++
                    Store.saveSession(this, pages)
                    closeCamera2(); camStage = 0
                    runOcr(listOf(page))
                }
            }
            return
        }
        if (camMode == "Sign" || camMode == "Smart Erase") {
            val tool = if (camMode == "Sign") "Sign" else "Erase"
            toast("Processing page…")
            io.execute {
                val page = CameraScan.processAutoToPage(this, file,
                    camFilter, exportQuality, camPageSize, "Camera")
                runOnUiThread {
                    file.delete()
                    if (page == null) {
                        toast("Page could not be processed"); return@runOnUiThread }
                    pages.add(page); selected = pages.lastIndex; camBatchAdded++
                    Store.saveSession(this, pages)
                    closeCamera2(); camStage = 0; screen = Screen.EDIT
                    render()
                    openAnnotate(selected, tool)
                }
            }
            return
        }
        if (batchMode) {
            toast("Processing page…")
            io.execute {
                val page = CameraScan.processAutoToPage(this, file,
                    camFilter, exportQuality, camPageSize, "Camera")
                runOnUiThread {
                    file.delete()
                    if (page == null) { toast("Page could not be processed"); return@runOnUiThread }
                    pages.add(page); selected = pages.lastIndex; camBatchAdded++
                    Store.saveSession(this, pages)
                    if (camStage == 4) refreshCameraChrome()
                    toast("Page ${pages.size} added — keep capturing or Done")
                }
            }
            return
        }
        closeCamera2(); camStage = 0
        beginPending(file, "Camera")
    }

    private fun handleBookCapture(file: File) {
        toast("Splitting book spread into two pages…")
        io.execute {
            val added = CameraScan.processBookToPages(this, file,
                camFilter, exportQuality, camPageSize)
            runOnUiThread {
                file.delete()
                if (added.isEmpty()) {
                    toast("Book spread could not be processed")
                    if (camStage == 4) refreshCameraChrome()
                    return@runOnUiThread }
                pages.addAll(added); selected = pages.lastIndex
                camBatchAdded += added.size
                Store.saveSession(this, pages)
                if (batchMode && camStage == 4) {
                    refreshCameraChrome()
                    toast("Two pages added — capture the next spread or Done")
                } else {
                    closeCamera2(); camStage = 0; screen = Screen.EDIT
                    showBanner("Book spread split into left and right pages " +
                        "(${pages.size} total).")
                }
            }
        }
    }

    private fun handleIdCapture(file: File) {
        toast(if (idFrontPage == null) "Processing front…" else "Processing back…")
        io.execute {
            val side = CameraScan.processAutoToPage(this, file,
                camFilter, exportQuality, "ID card", "Camera")
            runOnUiThread {
                file.delete()
                if (side == null) { toast("ID side could not be processed"); return@runOnUiThread }
                val front = idFrontPage
                if (front == null) {
                    idFrontPage = side
                    if (camStage == 4) refreshCameraChrome()
                    else launchCameraIntent()  // intent fallback: back side
                    toast("Front saved — flip the card and capture the BACK")
                } else {
                    io.execute {
                        val composed = CameraScan.composeIdCard(
                            this, front, side, exportQuality)
                        runOnUiThread {
                            File(front.file).delete(); File(side.file).delete()
                            idFrontPage = null
                            if (composed == null) {
                                toast("ID card could not be composed")
                                if (camStage == 4) refreshCameraChrome()
                                return@runOnUiThread }
                            pages.add(composed); selected = pages.lastIndex
                            camBatchAdded++
                            val (w300, h300) = DocProcess.pageSize300("A4")
                            exportPageName = "A4"; exportW300 = w300; exportH300 = h300
                            Store.saveSession(this, pages)
                            closeCamera2(); camStage = 0; screen = Screen.EDIT
                            showBanner("ID card added — front and back on one A4 page.")
                        }
                    }
                }
            }
        }
    }

    private fun launchImportFiles(merge: Boolean) {
        if (busy) return
        mergeImport = merge
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES,
                    arrayOf("application/pdf", "image/*"))
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }, REQ_FILES)
        } catch (e: Exception) {
            showBanner("No file picker available: ${e.message}", true)
        }
    }

    private fun handleImportedFiles(uris: List<Uri>) {
        busy = true; busyText = "Importing files…"; render()
        io.execute {
            var added = 0; val imageUris = mutableListOf<Uri>()
            uris.take(20).forEach { uri ->
                val type = try { contentResolver.getType(uri) ?: "" }
                    catch (_: Throwable) { "" }
                if (type == "application/pdf" ||
                    uri.toString().lowercase().endsWith(".pdf")) {
                    val imported = Store.importPdfPages(this, uri)
                    runOnUiThread {
                        pages.addAll(imported); added += imported.size }
                } else imageUris.add(uri)
            }
            runOnUiThread {
                busy = false
                if (pages.isNotEmpty()) {
                    selected = pages.lastIndex; Store.saveSession(this, pages) }
                when {
                    imageUris.isNotEmpty() -> {
                        galleryQueue = imageUris.toMutableList()
                        if (added > 0) toast("$added PDF page(s) added")
                        beginNextGallery() }
                    added > 0 -> {
                        screen = Screen.EDIT
                        showBanner("$added PDF page(s) imported" +
                            if (mergeImport) " — Export PDF to save as one merged PDF."
                            else ".") }
                    else -> showBanner(
                        "Nothing could be imported from those files.", true)
                }
                mergeImport = false
            }
        }
    }

    private fun launchCameraIntent() {
        if (busy) return
        try {
            CameraScan.cleanupCaptures(this, pendingFile)
            val file = File(CameraScan.captureDir(this),
                "capture_${System.currentTimeMillis()}.jpg")
            file.createNewFile()  // provider query() must find it
            pendingFile = file; pendingSource = "Camera"
            val uri = Uri.parse(
                "content://com.bishalaryal.xscanner.share/${file.name}")
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                clipData = ClipData.newRawUri("capture", uri)
            }
            startActivityForResult(intent, REQ_CAMERA)
        } catch (e: Exception) {
            pendingFile = null
            showBanner("No camera app found on this phone. " +
                "You can still import photos from the gallery.", true)
        }
    }
    private fun launchGallery() {
        if (busy) return
        try {
            val intent = if (Build.VERSION.SDK_INT >= 30) {
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    type = "image/*"
                    putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 20)
                }
            } else Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            startActivityForResult(intent, REQ_GALLERY)
        } catch (e: Exception) {
            // Older phones without the system Photo Picker: document picker.
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "image/*"; addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }, REQ_GALLERY)
            } catch (e2: Exception) {
                showBanner("No photo picker available: ${e2.message}", true)
            }
        }
    }
    private fun discardPending() {
        pendingFile?.delete(); pendingFile = null
        pendingPreview?.let { if (!it.isRecycled) it.recycle() }
        pendingPreview = null
    }
    /** Decode preview + detect corners off-thread, then show corners. */
    private fun beginPending(file: File, source: String) {
        pendingFile = file; pendingSource = source
        busy = true; busyText = "Finding page edges…"; render()
        io.execute {
            val preview = CameraScan.decodeOriented(this, file, null, 1400)
            val detected = preview?.let { CameraScan.detectCorners(it) }
            runOnUiThread {
                busy = false
                if (preview == null) {
                    discardPending()
                    showBanner("That image could not be read. It may be " +
                        "corrupt or too large — try another photo.", true)
                    return@runOnUiThread
                }
                pendingPreview?.let { if (!it.isRecycled) it.recycle() }
                pendingPreview = preview
                pendingDetected = detected != null
                pendingCorners = detected ?: DocProcess.defaultCorners()
                camStage = 2; screen = Screen.EDIT; render()
            }
        }
    }
    private fun beginNextGallery() {
        val uri = galleryQueue.firstOrNull() ?: run {
            camStage = 0; screen = Screen.EDIT; render(); return }
        galleryQueue.removeAt(0)
        busy = true; busyText = "Importing photo…"; render()
        io.execute {
            val file = CameraScan.copyToCapture(this, uri)
            runOnUiThread {
                busy = false
                if (file == null) {
                    if (galleryQueue.isNotEmpty()) beginNextGallery()
                    else showBanner("That image could not be imported.", true)
                } else beginPending(file, "Gallery")
            }
        }
    }
    /** Apply corners/filter/quality and append to the document. */
    private fun finishPending(captureMore: Boolean) {
        val file = pendingFile ?: run { camStage = 0; render(); return }
        val corners = pendingCorners.copyOf()
        val filter = camFilter; val quality = exportQuality
        val size = camPageSize; val source = pendingSource
        busy = true; busyText = "Processing page…"; render()
        io.execute {
            val page = CameraScan.processToPage(
                this, file, corners, filter, quality, size, source)
            runOnUiThread {
                busy = false
                if (page == null) {
                    showBanner("This page could not be processed. " +
                        "Try Retake, or a smaller quality setting.", true)
                    camStage = 2; render(); return@runOnUiThread
                }
                pages.add(page); selected = pages.lastIndex
                if (source == "Camera") camBatchAdded++
                val (w300, h300) = DocProcess.pageSize300(size)
                exportPageName = size; exportW300 = w300; exportH300 = h300
                Store.saveSession(this, pages); saveSaved()
                discardPending()
                when {
                    captureMore && source == "Camera" -> openCameraMode(camMode)
                    galleryQueue.isNotEmpty() -> beginNextGallery()
                    camMode == "Sign" || camMode == "Smart Erase" -> {
                        camStage = 0; screen = Screen.EDIT; render()
                        openAnnotate(selected,
                            if (camMode == "Sign") "Sign" else "Erase")
                    }
                    else -> {
                        camStage = 0; screen = Screen.EDIT
                        showBanner("Page added (${pages.size} total). " +
                            "Tap + to add more, or Export PDF.")
                    }
                }
            }
        }
    }
    private fun addPagesScreen(col: LinearLayout) {
        col.addView(screenTitle("Add pages"))
        col.addView(lede("Choose where the next pages come from. " +
            "Everything goes into the same document."))
        if (pages.isNotEmpty()) {
            editGen++; val gen = editGen
            val newBitmaps = mutableListOf<Bitmap>()
            recycleLater(shownBitmaps.toList()); shownBitmaps = newBitmaps
            val thumbs = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL }
            pages.takeLast(4).forEachIndexed { i, p ->
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    background = glassBg(CARD, 1f, 14, BORDER)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        dp(76), ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { rightMargin = dp(8) } }
                cell.addView(ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = glassBg(Color.WHITE, 1f, 8, BORDER)
                    layoutParams = LinearLayout.LayoutParams(dp(60), dp(80))
                    loadPageBitmap(this, p, 160, gen, newBitmaps)
                })
                cell.addView(tv("Page ${pages.size - minOf(4, pages.size) + i + 1}",
                    11.5f, MUTED))
                thumbs.addView(cell)
            }
            thumbs.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = glassBg(BG, 1f, 14, BORDER)
                layoutParams = LinearLayout.LayoutParams(
                    dp(76), ViewGroup.LayoutParams.MATCH_PARENT)
                minimumHeight = dp(104)
                addView(matIcon(R.drawable.ic_add, TEAL, 28).apply { layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { gravity = Gravity.CENTER_HORIZONTAL } })
            })
            col.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, 0, dp(16), dp(4)); addView(thumbs) })
        }
        col.addView(eyebrow("Add from"))
        col.addView(card().apply {
            addView(sourceRow(R.drawable.ic_photo_camera, "Camera",
                "Capture one or many pages", "") {
                camStage = 0; openCameraMode("Scan") })
            addView(divider())
            addView(sourceRow(R.drawable.ic_print, "Printer scanner",
                if (endpoint != null) "${choice.source} · ${choice.dpi} DPI · " +
                    choice.pageName else "Set up a printer first", "") {
                camStage = 0; scanAnotherPage() })
            addView(divider())
            addView(sourceRow(R.drawable.ic_photo_library, "Gallery",
                "Import existing photos", "") { launchGallery() })
            addView(divider())
            addView(sourceRow(R.drawable.ic_description, "Book scan",
                "Open book spread, split into two pages", "") {
                camStage = 0; openCameraMode("Book") })
            addView(divider())
            addView(sourceRow(R.drawable.ic_badge, "Sign a page",
                "Capture or import, then place your signature", "") {
                camStage = 0; openCameraMode("Sign") })
            addView(divider())
            addView(sourceRow(R.drawable.ic_delete_sweep, "Smart Erase",
                "Capture or import, then cover parts of the page", "") {
                camStage = 0; openCameraMode("Smart Erase") })
        })
        if (pages.isNotEmpty())
            col.addView(bigBtn("Export PDF · ${pages.size} " +
                "page${if (pages.size == 1) "" else "s"}") {
                camStage = 0; screen = Screen.EDIT; exportPdf(share = false) })
        col.addView(btn("Back to pages", false) {
            camStage = 0; screen = Screen.EDIT; render() })
    }
    private fun cornersScreen(col: LinearLayout) {
        col.addView(screenTitle("Adjust corners"))
        col.addView(lede(if (pendingDetected)
            "Edges found automatically. Drag any corner if it missed."
            else "Edges not found clearly — drag the corners onto the page."))
        val preview = pendingPreview
        if (preview == null) {
            col.addView(card().apply {
                addView(tv("No photo to adjust", 15f, INK, true))
                addView(btn("Back", false) { camStage = 1; render() })
            }); return
        }
        val cornerView = CornerView(this, TEAL, pendingCorners) {
            pendingCorners = it.copyOf() }.apply {
            bitmap = preview
            background = glassBg(Color.parseColor("#3A3A3C"), 1f, 14, BORDER)
            contentDescription = "Photo with document corners. " +
                "Drag the four corner dots onto the page corners."
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(460))
        }
        col.addView(cornerView)
        col.addView(actionRow(
            smallBtn(if (pendingSource == "Camera") "Retake" else "Skip image") {
                val src = pendingSource; discardPending()
                when {
                    src == "Camera" -> openCameraMode(camMode)
                    galleryQueue.isNotEmpty() -> beginNextGallery()
                    else -> { camStage = 1; render() }
                }
            },
            btn("Use page") { camStage = 3; render() }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { topMargin = dp(10) } }
        ))
        col.addView(tv("Perspective is straightened automatically, so " +
            "tilted paper becomes a flat page.", 12f, MUTED)
            .apply { setPadding(dp(2), dp(10), dp(2), 0) })
    }
    private fun filterScreen(col: LinearLayout) {
        recycleLater(shownBitmaps.toList()); shownBitmaps = mutableListOf()
        col.addView(screenTitle("Filter & quality"))
        col.addView(lede("Page ${pages.size + 1} captured. Clean it up, " +
            "then keep going or finish."))
        val preview = pendingPreview
        val iv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = glassBg(CARD, 1f, 14, BORDER)
            contentDescription = "Processed page preview with $camFilter filter"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(340))
        }
        col.addView(iv)
        if (preview != null) {
            val gen = ++editGen
            val corners = pendingCorners.copyOf()
            val filter = camFilter; val size = camPageSize
            io.execute {
                val bmp = CameraScan.previewProcessed(
                    preview, corners, filter, size)
                runOnUiThread {
                    if (bmp == null) return@runOnUiThread
                    if (gen != editGen || camStage != 3 || isFinishing) {
                        if (!bmp.isRecycled) bmp.recycle()
                    } else { shownBitmaps.add(bmp); iv.setImageBitmap(bmp) }
                }
            }
        }
        col.addView(eyebrow("Filter"))
        col.addView(chipRow(DocProcess.FILTERS, camFilter) {
            camFilter = it; saveSaved(); render() })
        col.addView(eyebrow("Quality"))
        col.addView(chipRow(listOf("Small", "Balanced", "High"), exportQuality) {
            exportQuality = it; saveSaved(); render() })
        col.addView(bodyText("Quality sets the saved page resolution " +
            "and PDF size. Balanced is right for most documents."))
        col.addView(eyebrow("Page size"))
        col.addView(chipRow(listOf("A4", "Letter", "ID card"), camPageSize) {
            camPageSize = it; saveSaved(); render() })
        val moreLabel = when {
            pendingSource == "Camera" -> "Capture more"
            galleryQueue.isNotEmpty() -> "Next image"
            else -> "Capture more"
        }
        col.addView(actionRow(
            smallBtn(moreLabel) {
                if (pendingSource == "Camera" || galleryQueue.isNotEmpty())
                    finishPending(captureMore = true)
                else finishPending(captureMore = false)
            },
            btn("Done · ${pages.size + 1} " +
                "page${if (pages.size + 1 == 1) "" else "s"}") {
                finishPending(captureMore = false)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { topMargin = dp(10) } }
        ))
        col.addView(tv("Done goes to Pages — reorder, edit, then " +
            "Export PDF with size estimate.", 12f, MUTED)
            .apply { setPadding(dp(2), dp(10), dp(2), 0) })
    }

    private fun editScreen(col: LinearLayout) {
        editGen++; val gen = editGen
        val newBitmaps = mutableListOf<Bitmap>()
        recycleLater(shownBitmaps.toList()); shownBitmaps = newBitmaps
        col.addView(screenTitle("Pages"))
        col.addView(lede("Tap a page to edit. Tap the X on a page to delete it. Long-press to reorder."))
        if (pages.isEmpty()) {
            col.addView(card().apply {
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                
                val texts = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
                row.addView(iconTile(R.drawable.ic_description, MUTED, CARD, 48))
                texts.setPadding(dp(14), 0, 0, 0)
                texts.addView(tv("No pages yet", 15f, INK, true))
                texts.addView(bodyText("Scan from a printer, your phone camera, " +
                    "or import photos from the gallery.")
                    .apply { setPadding(0, dp(2), 0, 0) })
                row.addView(texts); addView(row)
                addView(bigBtn("Add pages") { camStage = 1; render() })
                addView(btn("Scan with camera", false) {
                    openCameraMode("Scan") })
                addView(btn("Import from gallery", false) { launchGallery() })
            }); return
        }
        selected = selected.coerceIn(0, pages.lastIndex)
        val page = pages[selected]
        // thumbnails
        val thumbs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pages.forEachIndexed { i, p ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = glassBg(CARD, 1f, 14, if (i == selected) INK else BORDER)
                setPadding(dp(6), dp(6), dp(6), dp(6))
                layoutParams = LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { rightMargin = dp(8) }
                setOnClickListener { selected = i; render() }
                // Long-press drag to reorder: drop on another page to move there.
                setOnLongClickListener {
                    val shadow = View.DragShadowBuilder(this)
                    startDragAndDrop(ClipData.newPlainText("page", p.id), shadow, p.id, 0)
                    true
                }
                setOnDragListener { v, ev ->
                    when (ev.action) {
                        DragEvent.ACTION_DRAG_ENTERED -> {
                            v.background = glassBg(CARD, 1f, 14, INK); true }
                        DragEvent.ACTION_DRAG_EXITED -> {
                            v.background = glassBg(CARD, 1f, 14,
                                if (i == selected) INK else BORDER); true }
                        DragEvent.ACTION_DROP -> {
                            val dragId = ev.localState as? String
                            val from = pages.indexOfFirst { it.id == dragId }
                            if (from >= 0 && from != i) {
                                val moved = pages.removeAt(from)
                                pages.add(i.coerceIn(0, pages.size), moved)
                                selected = pages.indexOf(moved)
                            }
                            saveRender(); true }
                        DragEvent.ACTION_DRAG_ENDED -> true
                        else -> true
                    }
                }
            }
            // Thumbnail with the X delete badge over its top-right
            // corner (v0.7.3). The wrapper leaves room above/right of
            // the image so the 24dp badge straddles the corner; its
            // 48dp touch target sits on top and consumes its touches,
            // so tapping/long-pressing the X never selects the page
            // or starts drag-reorder.
            cell.addView(FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(86))
                addView(ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = glassBg(Color.WHITE, 1f, 8, BORDER)
                    contentDescription = "Page ${i + 1}" +
                        if (i == selected) ", selected" else ""
                    layoutParams = FrameLayout.LayoutParams(dp(60), dp(80),
                        Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                        .apply { topMargin = dp(6) }
                    loadPageBitmap(this, p, 160, gen, newBitmaps)
                })
                addView(deletePageBadge(i))
            })
            cell.addView(tv("Page ${i + 1}", 11.5f, if (i == selected) INK else MUTED, i == selected))
            thumbs.addView(cell)
        }
        // "+" tile at the end of the page strip: scan + append to this document.
        thumbs.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = glassBg(BG, 1f, 14, BORDER)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.MATCH_PARENT)
                .apply { rightMargin = dp(8) }
            minimumHeight = dp(104)
            contentDescription = "Add pages from camera, printer or gallery"
            setOnClickListener { pressAnim(this); camStage = 1; render() }
            addView(matIcon(R.drawable.ic_add, TEAL, 28).apply { layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { gravity = Gravity.CENTER_HORIZONTAL } })
            addView(tv("Add page", 12.5f, TEAL, true).apply { gravity = Gravity.CENTER })
            addView(tv("Camera \u00b7 Printer", 10f, MUTED)
                .apply { gravity = Gravity.CENTER })
        })
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; setPadding(0, 0, dp(16), dp(4)); addView(thumbs)
        })
        col.addView(tv("Tap a page to open it in the editor \u00b7 X deletes a page (Undo appears) \u00b7 long-press and drag to reorder",
            11f, MUTED).apply { setPadding(dp(2), 0, dp(2), dp(10)) })
        // ONE editor: a single preview with the crop handles visible on it.
        // No separate preview / crop / edit areas. Pinch zooms this same
        // preview; full-screen is this same editor, bigger.
        col.addView(card().apply {
            val head = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            head.addView(titleRow(R.drawable.ic_crop, "Page ${selected + 1} of ${pages.size}").apply {
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
            head.addView(smallBtn("Full screen") { fullScreenEditor() }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            addView(head)
            val d = displayedCrop(page)
            val editor = EditorView(this@MainActivity, TEAL, MUTED,
                d[0], d[1], d[2], d[3],
                visualScale = page.scale,
                onDone = { saveSessionAsync() })
            { dl, dt, dr, db -> applyDisplayedCrop(page, dl, dt, dr, db) }.apply {
                // Frame/panel glass only — page image never tinted.
                background = glassBg(Color.WHITE, 1f, 14, BORDER)
                contentDescription = "Page ${selected + 1} editor. Drag the crop " +
                    "handles to crop, pinch to zoom, double-tap to toggle zoom."
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(420)).apply {
                    topMargin = dp(8) }
            }
            loadEditorBitmap(editor, page, 1000, gen, newBitmaps)
            addView(editor)
            addView(tv("Drag handles or edges to crop \u00b7 drag inside the box to move it \u00b7 " +
                "pinch to zoom, double-tap to reset zoom \u00b7 size ${(page.scale * 100).toInt()}%" +
                (if (page.deskew != 0f) " \u00b7 straightened ${page.deskew}\u00b0" else "") +
                " \u00b7 edits save automatically",
                11f, MUTED).apply { setPadding(dp(2), dp(6), dp(2), 0) })
            // Page actions, right under the one preview.
            addView(actionRow(
                smallBtn("Rotate left") { page.rotation = (page.rotation + 270) % 360; saveRender() },
                smallBtn("Rotate right") { page.rotation = (page.rotation + 90) % 360; saveRender() },
                smallBtn("Duplicate") {
                    val copy = page.copy(id = System.currentTimeMillis().toString())
                    pages.add(selected + 1, copy); selected++; saveRender()
                }))
            addView(actionRow(
                smallBtn("Move left") {
                    if (selected > 0) { pages.removeAt(selected); pages.add(selected - 1, page); selected--; saveRender() }
                },
                smallBtn("Move right") {
                    if (selected < pages.lastIndex) { pages.removeAt(selected); pages.add(selected + 1, page); selected++; saveRender() }
                },
                // Same delete + Undo path as the thumbnail X badge.
                smallBtn("Delete", destructive = true) {
                    deletePageAt(selected)
                }))
            addView(actionRow(
                smallBtn("Rescan this page") { rescanPage() },
                smallBtn("Import image") { launchGallery() }))
            addView(actionRow(
                smallBtn("Reset crop") {
                    page.cropL = 0f; page.cropT = 0f; page.cropR = 0f; page.cropB = 0f; saveRender()
                },
                smallBtn("Reset zoom") { editor.resetZoom() },
                smallBtn("Reset all edits") {
                    page.rotation = 0; page.cropL = 0f; page.cropR = 0f; page.cropT = 0f; page.cropB = 0f
                    page.brightness = 0; page.contrast = 0; page.grayscale = false
                    page.deskew = 0f; page.scale = 1f; saveRender()
                }))
        })
        // Adjust: only brightness, contrast, straighten, resize, grayscale.
        // (Crop is the handles on the preview above — no duplicate sliders.)
        col.addView(card().apply {
            addView(titleRow(R.drawable.ic_tune, "Adjust page ${selected + 1}"))
            addView(slider("Brightness", page.brightness + 100, 200,
                { "${it - 100}" }) { page.brightness = it - 100 })
            addView(slider("Contrast", page.contrast + 100, 200,
                { "${it - 100}" }) { page.contrast = it - 100 })
            addView(slider("Straighten strength", (page.deskew * 2).toInt() + 20, 40,
                { "${(it - 20) / 2f}\u00b0" }) { page.deskew = (it - 20) / 2f })
            addView(slider("Resize page", (page.scale * 100).toInt(), 150,
                { "${it.coerceIn(50, 150)}%" }) { page.scale = (it.coerceIn(50, 150)) / 100f })
            addView(toggleRow("Grayscale", "", page.grayscale) { page.grayscale = it; saveRender() })
            addView(btn("Reset adjustments", false) {
                page.brightness = 0; page.contrast = 0; page.grayscale = false
                page.deskew = 0f; page.scale = 1f; saveRender()
            })
        })
        // Annotate + filter (v0.6.0): marks flatten into the page on Apply.
        col.addView(card().apply {
            addView(titleRow(R.drawable.ic_edit, "Annotate page ${selected + 1}"))
            addView(bodyText("Sign, draw, erase, add text or a watermark. " +
                "Preview first — Apply flattens it into the page.")
                .apply { setPadding(0, dp(4), 0, 0) })
            addView(actionRow(
                smallBtn("Sign") { openAnnotate(selected, "Sign") },
                smallBtn("Draw") { openAnnotate(selected, "Draw") },
                smallBtn("Smart Erase") { openAnnotate(selected, "Erase") }))
            addView(actionRow(
                smallBtn("Add text") { openAnnotate(selected, "Text") },
                smallBtn("Watermark") { openWatermark() },
                smallBtn("Filter") { openPageFilter() }))
        })
        // Extract text (OCR) entry points for this page / document.
        col.addView(card().apply {
            addView(titleRow(R.drawable.ic_text_fields, "Extract text (OCR)"))
            addView(bodyText("Read English or Nepali/Hindi text on " +
                "this phone, correct it, then copy, save TXT, searchable " +
                "PDF or Word.").apply { setPadding(0, dp(4), 0, 0) })
            addView(actionRow(
                smallBtn("Extract this page") {
                    runOcr(listOf(pages[selected.coerceIn(0, pages.lastIndex)])) },
                smallBtn("Extract whole document") { runOcr(pages.toList()) }))
            if (ocrText.isNotBlank())
                addView(btn("Open last result", false) {
                    toolScreen = "extract"; screen = Screen.HOME; render() })
        })
        // Save / export: one place, PDF first.
        col.addView(card().apply {
            addView(titleRow(R.drawable.ic_save, "Save / export ${pages.size} page(s)"))
            addView(bodyText("Tap + above to add camera, printer or gallery pages " +
                "into this same document, " +
                "then export one PDF with all pages.")
                .apply { setPadding(0, dp(4), 0, 0) })
            if (exportName.isBlank()) exportName = "Xscanner_${Store.stamp()}"
            addView(field("File name", exportName, "Xscanner_20270101_120000") {
                exportName = it })
            addView(tv("Compression", 12.5f, MUTED, true))
            addView(chipRow(listOf("Small", "Balanced", "High"), exportQuality) {
                exportQuality = it; render() })
            addView(bodyText("Estimated PDF size: about " +
                Store.humanSize(Store.estimateBytes(pages, exportQuality)) +
                " \u00B7 page size $exportPageName"))
            addView(bigBtn("Export PDF \u00B7 ${pages.size} page${if (pages.size == 1) "" else "s"}") { exportPdf(share = false) })
            addView(btn("Share PDF", false) { exportPdf(share = true) })
            addView(btn("Save PDF to a folder\u2026", false) { safSavePdf() })
            addView(actionRow(
                smallBtn("Print PDF") { printPdf() },
                smallBtn("Open PDF") { openPdf() }))
            addView(btn("Save JPEG pages to Downloads", false) { exportImages(png = false) })
            addView(btn("Save PNG pages to Downloads", false) { exportImages(png = true) })
            addView(btn("Save JPEG pages to a folder\u2026", false) { safSaveImages() })
            addView(eyebrow("More exports"))
            addView(actionRow(
                smallBtn("Long image") { exportLongImage(png = false, share = false) },
                smallBtn("Share long image") { exportLongImage(png = false, share = true) }))
            addView(actionRow(
                smallBtn("Save pages to gallery") { savePagesToGallery(png = false) },
                smallBtn("Share pages as images") { sharePagesAsImages(png = false) }))
            addView(bodyText("Pages as images is the PDF-to-images export " +
                "for this document (gallery: Pictures/Xscanner, no " +
                "storage permission needed).")
                .apply { setPadding(0, dp(8), 0, 0) })
            addView(actionRow(
                smallBtn("Word .docx (OCR text)") {
                    if (ocrText.isBlank()) {
                        toolScreen = "extract"; screen = Screen.HOME
                        toast("Run Extract Text first, then save Word")
                        render()
                    } else exportOcrDocx(false) },
                smallBtn("Share Word (OCR text)") {
                    if (ocrText.isBlank()) {
                        toolScreen = "extract"; screen = Screen.HOME
                        toast("Run Extract Text first, then share Word")
                        render()
                    } else exportOcrDocx(true) }))
            addView(actionRow(
                smallBtn("Word (pictures only)") { exportDocx(share = false) },
                smallBtn("Save Word to folder…") { safSaveDocx() }))
            addView(bodyText("Word (OCR text) contains editable paragraphs " +
                "from Extract Text, corrections included. Word (pictures " +
                "only) puts each page as a picture, with no text layer.")
                .apply { setPadding(0, dp(8), 0, 0) })
            addView(actionRow(
                smallBtn("Searchable PDF") {
                    if (ocrPageItems.isEmpty()) {
                        toolScreen = "extract"; screen = Screen.HOME
                        toast("Run Extract Text first, then save the searchable PDF")
                        render()
                    } else exportSearchablePdf(share = false) },
                smallBtn("Share searchable PDF") {
                    if (ocrPageItems.isEmpty()) {
                        toolScreen = "extract"; screen = Screen.HOME
                        toast("Run Extract Text first, then share the searchable PDF")
                        render()
                    } else exportSearchablePdf(share = true) }))
            addView(btn("Clear document", false) {
                GlassAlertBuilder()
                    .setTitle("Clear all pages?")
                    .setMessage("Exported files and history stay. Scanned pages in this document are removed.")
                    .setPositiveButton("Clear") { _, _ ->
                        finalizePendingDelete()
                        pages.forEach { File(it.file).delete() }; pages.clear(); selected = 0; saveRender()
                    }.setNegativeButton("Cancel", null).show()
            })
        })
    }
    // Crop fractions are stored in original-image space; the crop editor works
    // in displayed (rotated) space. Convert both ways for 0/90/180/270.
    private fun displayedCrop(p: PageItem): FloatArray = when (((p.rotation % 360) + 360) % 360) {
        90 -> floatArrayOf(p.cropB, p.cropL, p.cropT, p.cropR)
        180 -> floatArrayOf(p.cropR, p.cropB, p.cropL, p.cropT)
        270 -> floatArrayOf(p.cropT, p.cropR, p.cropB, p.cropL)
        else -> floatArrayOf(p.cropL, p.cropT, p.cropR, p.cropB)
    }
    private fun applyDisplayedCrop(p: PageItem, dl: Float, dt: Float, dr: Float, db: Float) {
        when (((p.rotation % 360) + 360) % 360) {
            90 -> { p.cropL = dt; p.cropT = dr; p.cropR = db; p.cropB = dl }
            180 -> { p.cropL = dr; p.cropT = db; p.cropR = dl; p.cropB = dt }
            270 -> { p.cropL = db; p.cropT = dl; p.cropR = dt; p.cropB = dr }
            else -> { p.cropL = dl; p.cropT = dt; p.cropR = dr; p.cropB = db }
        }
        // In-memory only during drag; saved once on finger-up.
    }
    /**
     * Full-screen is the SAME editor in zoom mode — same EditorView, same
     * crop handles, same pinch/pan — just bigger. Not a separate preview.
     * Crop changes here live-save; closing refreshes the inline editor.
     */
    private fun fullScreenEditor() {
        if (pages.isEmpty()) return
        val page = pages[selected.coerceIn(0, pages.lastIndex)]
        val bmp = try {
            Store.renderPage(page, 1600, ignoreCrop = true, applyScale = false)
        } catch (_: Throwable) { null } ?: run {
            showBanner("Editor could not be loaded for this page.", true); return
        }
        val dialog = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val d = displayedCrop(page)
        val editor = EditorView(this, TEAL, Color.WHITE,
            d[0], d[1], d[2], d[3],
            visualScale = page.scale,
            onDone = { saveSessionAsync() })
        { dl, dt, dr, db -> applyDisplayedCrop(page, dl, dt, dr, db) }.apply {
            contentDescription = "Page ${selected + 1} editor, full screen. " +
                "Drag the crop handles to crop, pinch to zoom."
            setBitmap(bmp)
        }
        root.addView(editor, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            // Glass panel over the preview chrome only; the page
            // image itself is never tinted or blurred.
            background = GlassDrawable(Color.parseColor("#111113"),
                0.94f, dp(16).toFloat(),
                true, resources.displayMetrics.density,
                null, false, glassIntensity)
        }
        bar.addView(TextView(this).apply {
            text = "Page ${selected + 1} of ${pages.size} \u00b7 pinch to zoom \u00b7 drag handles to crop"
            textSize = 13f; setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(Button(this).apply {
            text = "Reset zoom"; isAllCaps = false; setTextColor(Color.WHITE)
            background = glassBg(Color.WHITE, 1f, 12); setTextColor(Color.BLACK); minHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) }
            setOnClickListener { editor.resetZoom() }
        })
        bar.addView(Button(this).apply {
            text = "Close"; isAllCaps = false; setTextColor(Color.WHITE)
            background = glassBg(Color.WHITE, 1f, 12); setTextColor(Color.BLACK); minHeight = dp(48)
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(bar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM))
        dialog.setContentView(root)
        dialog.setOnDismissListener {
            if (!bmp.isRecycled) bmp.recycle()
            render()  // inline editor shows any crop changed full-screen
        }
        dialog.show()
    }
    private fun saveRender() { Store.saveSession(this, pages); render() }
    /** Crop edits save off the UI thread from a snapshot. Per-move fsync
     *  on the UI thread caused handle jitter/ANR; a full render() on
     *  finger-up rebuilt the whole Pages tree + re-decoded every bitmap
     *  and could close the app under memory pressure. Neither happens
     *  now: values update in memory during drag, one async save on up. */
    private fun saveSessionAsync() {
        val snapshot = pages.map { it.copy() }
        io.execute { try { Store.saveSession(this, snapshot) } catch (_: Throwable) {} }
    }
    private fun slider(label: String, value: Int, max: Int,
                       format: (Int) -> String = { it.toString() },
                       onSet: (Int) -> Unit): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, 0) }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(tv(label, 13.5f, INK).apply {
            val icon = when {
                "Brightness" in label -> R.drawable.ic_brightness_6
                "Contrast" in label -> R.drawable.ic_contrast
                "Straighten" in label -> R.drawable.ic_straighten
                "Resize" in label || "Size" in label -> R.drawable.ic_photo_size_select_large
                else -> R.drawable.ic_tune }
            setCompoundDrawables(iconDrawable(icon, MUTED, 17), null, null, null)
            compoundDrawablePadding = dp(7)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        val valTv = tv(format(value.coerceIn(0, max)), 13.5f, MUTED)
        head.addView(valTv); wrap.addView(head)
        wrap.addView(SeekBar(this).apply {
            this.max = max; progress = value.coerceIn(0, max)
            // v3 GlassSlider values: fill #0A84FF, track neutral@0.35,
            // 26dp white thumb, 48dp target.
            progressTintList = ColorStateList.valueOf(INK)
            progressBackgroundTintList = ColorStateList.valueOf(
                GlassTokens.withAlpha(MUTED, 0.35f))
            thumb = GlassDrawable(Color.WHITE, GlassTokens.TOGGLE_THUMB_ALPHA,
                dp(13).toFloat(), dark, resources.displayMetrics.density,
                GlassTokens.withAlpha(Color.WHITE, 0.7f), glassOn, glassIntensity)
                .apply { setBounds(0, 0, dp(26), dp(26)) }
            splitTrack = false
            minimumHeight = dp(48)
            setPadding(dp(13), 0, dp(13), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) { onSet(p); valTv.text = format(p) }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { saveRender() }
            })
        })
        return wrap
    }
    private fun exportBase(): String =
        Store.safeFileName(exportName, "Xscanner_${Store.stamp()}")
            .removeSuffix(".pdf").removeSuffix(".PDF")
    /** History source: printer name, Camera, Gallery, or mixed. */
    private fun docSourceLabel(snapshot: List<PageItem>): String {
        val kinds = snapshot.map {
            when (it.source) { "Camera" -> "Camera"; "Gallery" -> "Gallery"
                else -> endpoint?.name ?: "Printer" } }.distinct()
        return if (kinds.size == 1) kinds[0] else kinds.joinToString(" + ")
    }
    private fun buildPdf(snapshot: List<PageItem>): File {
        val name = exportBase() + ".pdf"
        val file = Store.exportPdf(this, snapshot, name, exportQuality,
            exportW300, exportH300)
        Store.addHistory(this, Store.HistoryEntry(System.currentTimeMillis(),
            docSourceLabel(snapshot), snapshot.size, "PDF", file.absolutePath,
            exportBase()))
        return file
    }
    private fun exportPdf(share: Boolean) {
        if (busy) return
        busy = true; busyText = "Building PDF…"; render()
        val snapshot = pages.toList()
        io.execute {
            try {
                val file = buildPdf(snapshot)
                if (share) runOnUiThread { busy = false; render(); shareFile(file, "application/pdf") }
                else {
                    val where = Store.saveToDownloads(this, file, "application/pdf")
                    runOnUiThread { busy = false; showBanner("PDF saved to $where (${Store.humanSize(file.length())})") }
                }
            } catch (e: Throwable) {
                runOnUiThread { busy = false; showBanner("PDF export failed: ${e.message}", true) }
            }
        }
    }
    private fun safSavePdf() {
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type = "application/pdf"; addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_TITLE, exportBase() + ".pdf")
            }, REQ_SAF_PDF)
        } catch (e: Exception) { showBanner("No file picker available: ${e.message}", true) }
    }
    private fun safSaveImages() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_SAF_IMAGES)
        } catch (e: Exception) { showBanner("No folder picker available: ${e.message}", true) }
    }
    private fun printPdf() {
        if (busy) return
        busy = true; busyText = "Building PDF…"; render()
        val snapshot = pages.toList()
        io.execute {
            try {
                val file = buildPdf(snapshot)
                runOnUiThread {
                    busy = false; render()
                    try {
                        val pm = getSystemService(Context.PRINT_SERVICE)
                            as android.print.PrintManager
                        pm.print(exportBase(), PdfPrintAdapter(file), null)
                    } catch (e: Exception) {
                        showBanner("Printing unavailable: ${e.message}", true) }
                }
            } catch (e: Throwable) {
                runOnUiThread { busy = false; showBanner("PDF export failed: ${e.message}", true) }
            }
        }
    }
    private inner class PdfPrintAdapter(private val file: File) :
        android.print.PrintDocumentAdapter() {
        override fun onLayout(old: android.print.PrintAttributes?,
            new: android.print.PrintAttributes,
            cancel: android.os.CancellationSignal?,
            cb: LayoutResultCallback, extras: Bundle?) {
            cb.onLayoutFinished(android.print.PrintDocumentInfo.Builder(file.name)
                .setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .build(), true)
        }
        override fun onWrite(pagesOut: Array<out android.print.PageRange>,
            dest: android.os.ParcelFileDescriptor,
            cancel: android.os.CancellationSignal, cb: WriteResultCallback) {
            try {
                java.io.FileOutputStream(dest.fileDescriptor).use { out ->
                    file.inputStream().use { it.copyTo(out) } }
                cb.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES))
            } catch (e: Exception) { cb.onWriteFailed(e.message) }
        }
    }
    private fun openPdf() {
        if (busy) return
        busy = true; busyText = "Building PDF…"; render()
        val snapshot = pages.toList()
        io.execute {
            try {
                val file = buildPdf(snapshot)
                runOnUiThread { busy = false; render(); openFile(file, "application/pdf") }
            } catch (e: Throwable) {
                runOnUiThread { busy = false; showBanner("PDF export failed: ${e.message}", true) }
            }
        }
    }
    private fun openFile(file: File, mime: String) {
        try {
            val dir = File(cacheDir, "shared").apply { mkdirs() }
            val copy = File(dir, file.name); file.copyTo(copy, overwrite = true)
            val uri = Uri.parse("content://com.bishalaryal.xscanner.share/${copy.name}")
            startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Open scan"))
        } catch (e: Exception) { toast("No app can open this file: ${e.message}") }
    }
    private fun exportImages(png: Boolean) {
        if (busy) return
        busy = true; busyText = "Exporting images…"; render()
        val snapshot = pages.toList()
        io.execute {
            try {
                val files = Store.exportImages(this, snapshot, exportBase(), png, exportQuality)
                files.forEach { Store.saveToDownloads(this, it, if (png) "image/png" else "image/jpeg") }
                Store.addHistory(this, Store.HistoryEntry(System.currentTimeMillis(),
                    docSourceLabel(snapshot), snapshot.size,
                    if (png) "PNG" else "JPEG", files.firstOrNull()?.absolutePath ?: "",
                    exportBase()))
                runOnUiThread { busy = false; showBanner("${files.size} image(s) saved to Downloads/Xscanner") }
            } catch (e: Throwable) {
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

    // ---------- Annotate / watermark / filter (v0.6.0) ----------
    private fun dialogShell(title: String): Pair<android.app.Dialog, LinearLayout> {
        val dialog = android.app.Dialog(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
            setPadding(dp(20), dp(18), dp(20), dp(18))
        }
        col.addView(tv(title, 19f, INK, true))
        val scroll = ScrollView(this).apply { addView(col) }
        dialog.setContentView(scroll)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT)
        return dialog to col
    }
    private val inkColors = listOf(
        "Black" to "#111113", "Blue" to "#1D4ED8",
        "Red" to "#DC2626", "Green" to "#15803D")

    /** Sign / Draw / Erase / Add text on one page; flatten on Apply. */
    private fun openAnnotate(index: Int, initialTool: String) {
        if (pages.isEmpty()) { toast("No pages yet — scan or import first"); return }
        val idx = index.coerceIn(0, pages.lastIndex)
        val page = pages[idx]
        busy = true; busyText = "Opening page…"; render()
        io.execute {
            val base = Store.renderPage(page, 2500, applyScale = false)
            runOnUiThread {
                busy = false; render()
                if (base == null) {
                    showBanner("This page could not be opened.", true)
                    return@runOnUiThread }
                showAnnotateDialog(idx, base, initialTool)
            }
        }
    }

    private fun showAnnotateDialog(idx: Int, base: Bitmap, initialTool: String) {
        val (dialog, col) = dialogShell("Annotate page ${idx + 1}")
        val view = AnnotateView(this, base, TEAL).apply {
            tool = initialTool
            background = glassBg(Color.WHITE, 1f, 14, BORDER)
            contentDescription = "Page annotation canvas. Draw, erase, " +
                "or drag the signature or text into place."
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(460))
                .apply { topMargin = dp(12) }
        }
        col.addView(view)
        col.addView(tv("Marks preview on the page. Nothing changes " +
            "until you tap Apply; Undo and Cancel are safe.",
            12f, MUTED).apply { setPadding(0, dp(8), 0, 0) })
        var colorName = "Black"
        var widthName = "Medium"
        var textValue = ""
        var textSizeName = "Medium"
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL }
        fun applyPen() {
            view.penColor = Color.parseColor(
                inkColors.first { it.first == colorName }.second)
            view.penWidthFrac = when (widthName) {
                "Thin" -> 0.003f; "Thick" -> 0.012f; else -> 0.006f }
        }
        fun rebuildControls() {
            controls.removeAllViews()
            when (view.tool) {
                "Draw", "Erase" -> {
                    if (view.tool == "Draw") {
                        controls.addView(eyebrow("Pen colour"))
                        controls.addView(chipRow(inkColors.map { it.first },
                            colorName) { colorName = it; applyPen(); rebuildControls() })
                    } else controls.addView(bodyText(
                        "Smart Erase covers with a white brush — paint over " +
                        "the part to remove.").apply { setPadding(0, dp(10), 0, 0) })
                    controls.addView(eyebrow("Brush width"))
                    controls.addView(chipRow(listOf("Thin", "Medium", "Thick"),
                        widthName) { widthName = it; applyPen(); rebuildControls() })
                }
                "Sign" -> {
                    controls.addView(bodyText(
                        "Place your signature, drag it into position, and " +
                        "drag the corner dot to resize.")
                        .apply { setPadding(0, dp(10), 0, 0) })
                    if (Store.loadSignature(this) != null)
                        controls.addView(btn("Use saved signature") {
                            Store.loadSignature(this)?.let { sig ->
                                view.addItem(AnnotateView.Placed("sign",
                                    0.5f, 0.82f, 0.42f, bitmap = sig)) }
                        })
                    controls.addView(btn("Draw new signature", false) {
                        showSignaturePad { sig ->
                            view.addItem(AnnotateView.Placed("sign",
                                0.5f, 0.82f, 0.42f, bitmap = sig)) }
                    })
                    if (Store.loadSignature(this) != null)
                        controls.addView(btn("Delete saved signature", false) {
                            Store.clearSignature(this); rebuildControls()
                            toast("Saved signature deleted") })
                }
                "Text" -> {
                    controls.addView(field("Text to add", textValue,
                        "e.g. Approved") { textValue = it })
                    controls.addView(eyebrow("Text colour"))
                    controls.addView(chipRow(inkColors.map { it.first },
                        colorName) { colorName = it; applyPen(); rebuildControls() })
                    controls.addView(eyebrow("Text size"))
                    controls.addView(chipRow(listOf("Small", "Medium", "Large"),
                        textSizeName) { textSizeName = it; rebuildControls() })
                    controls.addView(btn("Add text to page") {
                        if (textValue.isBlank()) toast("Type the text first")
                        else view.addItem(AnnotateView.Placed("text",
                            0.5f, 0.5f, 0.7f, text = textValue.trim(),
                            color = view.penColor,
                            textFrac = when (textSizeName) {
                                "Small" -> 0.03f; "Large" -> 0.07f; else -> 0.045f }))
                    })
                    controls.addView(bodyText(
                        "Drag the text into place; corner dot resizes its box.")
                        .apply { setPadding(0, dp(8), 0, 0) })
                }
            }
        }
        val toolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL }
        fun rebuildTools() {
            toolRow.removeAllViews()
            listOf("Sign", "Draw", "Erase", "Text").forEach { t ->
                val sel = view.tool == t
                toolRow.addView(TextView(this).apply {
                    text = if (t == "Text") "Add text" else t
                    textSize = 13f; gravity = Gravity.CENTER
                    setTextColor(if (sel) BG else MUTED)
                    if (sel) typeface = Typeface.create(
                        "sans-serif-medium", Typeface.NORMAL)
                    background = if (sel) glassBg(INK, 1f, 999)
                        else glassBg(BG, 1f, 999, BORDER)
                    setCompoundDrawables(iconDrawable(actionIcon(
                        if (t == "Text") "add text" else t),
                        if (sel) BG else MUTED, 16), null, null, null)
                    compoundDrawablePadding = dp(5)
                    minHeight = dp(48)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    contentDescription = text.toString() +
                        if (sel) ", selected" else ""
                    layoutParams = LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { rightMargin = dp(6) }
                    setOnClickListener {
                        view.tool = t; rebuildTools(); rebuildControls() }
                })
            }
        }
        applyPen(); rebuildTools(); rebuildControls()
        col.addView(toolRow.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) } })
        col.addView(controls)
        col.addView(actionRow(
            smallBtn("Undo") { view.undo() },
            smallBtn("Cancel") { dialog.dismiss() }))
        col.addView(bigBtn("Apply to page") {
            if (!view.hasMarks()) { toast("Add a mark first, or Cancel"); return@bigBtn }
            val flat = try { view.flatten() } catch (e: Throwable) {
                toast("Could not apply: ${e.message}"); return@bigBtn }
            dialog.dismiss()
            busy = true; busyText = "Saving page…"; render()
            io.execute {
                try {
                    val fresh = Store.replacePageBitmap(
                        this, pages, idx, flat, exportQuality)
                    runOnUiThread {
                        pages[idx] = fresh; selected = idx
                        Store.saveSession(this, pages)
                        busy = false; screen = Screen.EDIT
                        showBanner("Annotation saved on page ${idx + 1}.")
                    }
                } catch (e: Throwable) {
                    runOnUiThread { busy = false
                        showBanner("Save failed: ${e.message}", true) }
                } finally { if (!flat.isRecycled) flat.recycle() }
            }
        })
        dialog.setOnDismissListener {
            Handler(Looper.getMainLooper()).postDelayed({
                if (!base.isRecycled) base.recycle() }, 400L) }
        dialog.show()
    }

    private fun showSignaturePad(onDone: (Bitmap) -> Unit) {
        val (dialog, col) = dialogShell("Draw your signature")
        val pad = SignaturePadView(this, Color.parseColor("#111113")).apply {
            background = glassBg(Color.WHITE, 1f, 14, BORDER)
            contentDescription = "Signature pad. Draw with your finger."
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(220))
                .apply { topMargin = dp(12) }
        }
        col.addView(pad)
        col.addView(actionRow(
            smallBtn("Clear") { pad.clearPad() },
            smallBtn("Cancel") { dialog.dismiss() }))
        col.addView(bigBtn("Save & place signature") {
            if (pad.isEmpty) { toast("Draw your signature first"); return@bigBtn }
            val sig = pad.toBitmap()
            io.execute { try { Store.saveSignature(this, sig) }
                catch (_: Throwable) {} }
            dialog.dismiss()
            onDone(sig)
            toast("Signature saved for reuse on this phone")
        })
        dialog.show()
    }

    /** Diagonal watermark: text, opacity, this page or all pages. */
    private fun openWatermark() {
        if (pages.isEmpty()) { toast("No pages yet"); return }
        val idx = selected.coerceIn(0, pages.lastIndex)
        var wmText = "CONFIDENTIAL"
        var opacity = 22
        var scope = "This page"
        val (dialog, col) = dialogShell("Watermark")
        val preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = glassBg(CARD, 1f, 14, BORDER)
            contentDescription = "Watermark preview"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(300))
                .apply { topMargin = dp(12) }
        }
        col.addView(preview)
        var previewBase: Bitmap? = null
        var previewShown: Bitmap? = null
        fun refreshPreview() {
            val baseBmp = previewBase ?: return
            val shown = Annotate.watermark(baseBmp, wmText, opacity / 100f)
            previewShown?.let { if (!it.isRecycled) it.recycle() }
            previewShown = shown; preview.setImageBitmap(shown)
        }
        io.execute {
            val bmp = Store.renderPage(pages[idx], 700, applyScale = false)
            runOnUiThread {
                previewBase = bmp; refreshPreview() }
        }
        col.addView(field("Watermark text", wmText, "CONFIDENTIAL") {
            wmText = it })
        col.addView(eyebrow("Opacity"))
        val opacityLabel = tv("$opacity%", 13.5f, MUTED)
        col.addView(opacityLabel)
        col.addView(SeekBar(this).apply {
            max = 85; progress = opacity - 5; minimumHeight = dp(48)
            progressTintList = ColorStateList.valueOf(INK)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) {
                    opacity = p + 5; opacityLabel.text = "$opacity%"
                    if (u) refreshPreview() }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { refreshPreview() }
            })
        })
        col.addView(btn("Refresh preview", false) { refreshPreview() })
        col.addView(eyebrow("Apply to"))
        val scopeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL }
        fun rebuildScope() {
            scopeBox.removeAllViews()
            scopeBox.addView(chipRow(listOf("This page", "All pages"), scope) {
                scope = it; rebuildScope() })
        }
        rebuildScope(); col.addView(scopeBox)
        col.addView(actionRow(smallBtn("Cancel") { dialog.dismiss() }))
        col.addView(bigBtn("Apply watermark") {
            if (wmText.isBlank()) { toast("Type the watermark text"); return@bigBtn }
            val text = wmText.trim(); val op = opacity / 100f
            val targets = if (scope == "All pages") pages.indices.toList()
                else listOf(idx)
            dialog.dismiss()
            busy = true; busyText = "Applying watermark…"; render()
            io.execute {
                try {
                    targets.forEach { i ->
                        val bmp = Store.renderPage(pages[i], 2500,
                            applyScale = false) ?: return@forEach
                        try {
                            val marked = Annotate.watermark(bmp, text, op)
                            try {
                                val fresh = Store.replacePageBitmap(
                                    this, pages, i, marked, exportQuality)
                                runOnUiThread { pages[i] = fresh }
                            } finally { marked.recycle() }
                        } finally { bmp.recycle() }
                    }
                    runOnUiThread {
                        Store.saveSession(this, pages); busy = false
                        screen = Screen.EDIT
                        showBanner("Watermark applied to " +
                            "${targets.size} page(s).") }
                } catch (e: Throwable) {
                    runOnUiThread { busy = false
                        showBanner("Watermark failed: ${e.message}", true) }
                }
            }
        })
        dialog.setOnDismissListener {
            previewBase?.let { if (!it.isRecycled) it.recycle() }
            previewShown?.let { if (!it.isRecycled) it.recycle() } }
        dialog.show()
    }

    private fun bitmapPixels(bmp: Bitmap): IntArray {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return px
    }

    /** Apply one of the 11 filters to the selected page, live preview. */
    private fun openPageFilter() {
        if (pages.isEmpty()) { toast("No pages yet"); return }
        val idx = selected.coerceIn(0, pages.lastIndex)
        busy = true; busyText = "Opening page…"; render()
        io.execute {
            val base = Store.renderPage(pages[idx], 2500, applyScale = false)
            runOnUiThread {
                busy = false; render()
                if (base == null) {
                    showBanner("This page could not be opened.", true)
                    return@runOnUiThread }
                val (dialog, col) = dialogShell("Filter page ${idx + 1}")
                val (sw, sh) = DocProcess.scaledDims(base.width, base.height, 800)
                val small = Bitmap.createScaledBitmap(base, sw, sh, true)
                val preview = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    background = glassBg(CARD, 1f, 14, BORDER)
                    contentDescription = "Filter preview"
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(340))
                        .apply { topMargin = dp(12) }
                }
                col.addView(preview)
                var shown: Bitmap? = null
                fun refresh() {
                    io.execute {
                        val px = DocProcess.applyFilter(
                            bitmapPixels(small), sw, sh, camFilter)
                        val bmp = Bitmap.createBitmap(px, sw, sh,
                            Bitmap.Config.ARGB_8888)
                        runOnUiThread {
                            shown?.let { if (!it.isRecycled) it.recycle() }
                            shown = bmp; preview.setImageBitmap(bmp)
                            preview.contentDescription =
                                "Page preview with $camFilter filter" }
                    }
                }
                val chipsBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL }
                fun rebuildChips() {
                    chipsBox.removeAllViews()
                    chipsBox.addView(eyebrow("Filter"))
                    chipsBox.addView(chipRow(DocProcess.FILTERS, camFilter) {
                        camFilter = it; saveSaved(); rebuildChips(); refresh() })
                }
                rebuildChips(); col.addView(chipsBox); refresh()
                col.addView(actionRow(smallBtn("Cancel") { dialog.dismiss() }))
                col.addView(bigBtn("Apply $camFilter filter") {
                    val filter = camFilter
                    dialog.dismiss()
                    busy = true; busyText = "Applying filter…"; render()
                    io.execute {
                        try {
                            val px = DocProcess.applyFilter(
                                bitmapPixels(base), base.width, base.height, filter)
                            val out = Bitmap.createBitmap(px, base.width,
                                base.height, Bitmap.Config.ARGB_8888)
                            try {
                                val fresh = Store.replacePageBitmap(
                                    this, pages, idx, out, exportQuality)
                                runOnUiThread {
                                    pages[idx] = fresh; selected = idx
                                    Store.saveSession(this, pages); busy = false
                                    screen = Screen.EDIT
                                    showBanner("$filter filter applied to " +
                                        "page ${idx + 1}.") }
                            } finally { out.recycle() }
                        } catch (e: Throwable) {
                            runOnUiThread { busy = false
                                showBanner("Filter failed: ${e.message}", true) }
                        } finally { if (!base.isRecycled) base.recycle() }
                    }
                })
                dialog.setOnDismissListener {
                    if (!small.isRecycled && small !== base) small.recycle()
                    shown?.let { if (!it.isRecycled) it.recycle() }
                    Handler(Looper.getMainLooper()).postDelayed({
                        if (!base.isRecycled) base.recycle() }, 600L) }
                dialog.show()
            }
        }
    }

    // ---------- v0.6.0 exports ----------
    private fun shareMultiple(files: List<File>, mime: String) {
        try {
            val dir = File(cacheDir, "shared").apply { mkdirs() }
            val uris = ArrayList<Uri>()
            files.forEach { f ->
                val copy = File(dir, f.name); f.copyTo(copy, overwrite = true)
                uris.add(Uri.parse(
                    "content://com.bishalaryal.xscanner.share/${copy.name}")) }
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = mime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Share pages"))
        } catch (e: Exception) { toast("Share failed: ${e.message}") }
    }

    private fun exportLongImage(png: Boolean, share: Boolean) {
        if (busy || pages.isEmpty()) return
        busy = true; busyText = "Stitching long image…"; render()
        val snapshot = pages.toList()
        io.execute {
            try {
                val file = Store.exportLongImage(
                    this, snapshot, exportBase(), png, exportQuality)
                Store.addHistory(this, Store.HistoryEntry(
                    System.currentTimeMillis(), docSourceLabel(snapshot),
                    snapshot.size, if (png) "PNG" else "JPEG",
                    file.absolutePath, exportBase() + "_long"))
                val mime = if (png) "image/png" else "image/jpeg"
                if (share) runOnUiThread {
                    busy = false; render(); shareFile(file, mime) }
                else {
                    val where = Store.saveToDownloads(this, file, mime)
                    runOnUiThread { busy = false
                        showBanner("Long image saved to $where " +
                            "(${Store.humanSize(file.length())})") }
                }
            } catch (e: Throwable) {
                runOnUiThread { busy = false
                    showBanner("Long image failed: ${e.message}", true) }
            }
        }
    }

    /** PDF-to-images for the current document: pages as gallery images. */
    private fun savePagesToGallery(png: Boolean) {
        if (busy || pages.isEmpty()) return
        busy = true; busyText = "Saving pages to gallery…"; render()
        val snapshot = pages.toList()
        io.execute {
            try {
                val files = Store.exportImages(
                    this, snapshot, exportBase(), png, exportQuality)
                val saved = Store.saveImagesToGallery(this, files, png)
                Store.addHistory(this, Store.HistoryEntry(
                    System.currentTimeMillis(), docSourceLabel(snapshot),
                    snapshot.size, if (png) "PNG" else "JPEG",
                    files.firstOrNull()?.absolutePath ?: "", exportBase()))
                runOnUiThread { busy = false
                    showBanner("$saved page image(s) saved to gallery " +
                        "(Pictures/Xscanner)") }
            } catch (e: Throwable) {
                runOnUiThread { busy = false
                    showBanner("Gallery save failed: ${e.message}", true) }
            }
        }
    }

    private fun sharePagesAsImages(png: Boolean) {
        if (busy || pages.isEmpty()) return
        busy = true; busyText = "Preparing page images…"; render()
        val snapshot = pages.toList()
        io.execute {
            try {
                val files = Store.exportImages(
                    this, snapshot, exportBase(), png, exportQuality)
                Store.addHistory(this, Store.HistoryEntry(
                    System.currentTimeMillis(), docSourceLabel(snapshot),
                    snapshot.size, if (png) "PNG" else "JPEG",
                    files.firstOrNull()?.absolutePath ?: "", exportBase()))
                runOnUiThread { busy = false; render()
                    shareMultiple(files, if (png) "image/png" else "image/jpeg") }
            } catch (e: Throwable) {
                runOnUiThread { busy = false
                    showBanner("Share failed: ${e.message}", true) }
            }
        }
    }

    private val docxMime =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    private fun exportDocx(share: Boolean) {
        if (busy || pages.isEmpty()) return
        busy = true; busyText = "Building Word file…"; render()
        val snapshot = pages.toList()
        io.execute {
            try {
                val file = Store.exportDocx(
                    this, snapshot, exportBase(), exportQuality)
                Store.addHistory(this, Store.HistoryEntry(
                    System.currentTimeMillis(), docSourceLabel(snapshot),
                    snapshot.size, "DOCX", file.absolutePath, exportBase()))
                if (share) runOnUiThread {
                    busy = false; render(); shareFile(file, docxMime) }
                else {
                    val where = Store.saveToDownloads(this, file, docxMime)
                    runOnUiThread { busy = false
                        showBanner("Word file (pictures only, no text layer) " +
                            "saved to $where (${Store.humanSize(file.length())})") }
                }
            } catch (e: Throwable) {
                runOnUiThread { busy = false
                    showBanner("Word export failed: ${e.message}", true) }
            }
        }
    }
    private fun safSaveDocx() {
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type = docxMime; addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_TITLE, exportBase() + ".docx")
            }, REQ_SAF_DOCX)
        } catch (e: Exception) {
            showBanner("No file picker available: ${e.message}", true) }
    }

    // ---------- History ----------
    private fun historyScreen(col: LinearLayout) {
        col.addView(screenTitle("History"))
        col.addView(lede("Exports saved on this phone — organise with " +
            "folders and tags."))
        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL }
        // Search name / tags / folder, live.
        col.addView(EditText(this).apply {
            hint = "Search name, tag or folder"; setText(histQuery)
            setCompoundDrawables(iconDrawable(R.drawable.ic_search, MUTED, 20),
                null, null, null)
            compoundDrawablePadding = dp(10)
            textSize = 14f; setTextColor(INK); setHintTextColor(MUTED)
            background = glassBg(CARD, 1f, 12, BORDER)
            setPadding(dp(14), dp(12), dp(14), dp(12)); minHeight = dp(52)
            inputType = InputType.TYPE_CLASS_TEXT
            contentDescription = "Search history by name, tag or folder"
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    histQuery = s?.toString() ?: ""; historyRows(listBox) }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        })
        val folders = Store.loadFolders(this)
        col.addView(eyebrow("Folder"))
        col.addView(chipRow(listOf("All", "Unfiled") + folders,
            if (histFolder.isEmpty()) "All" else histFolder) {
            histFolder = if (it == "All") "" else it; render() })
        val tags = Store.allTags(this)
        if (tags.isNotEmpty()) {
            col.addView(eyebrow("Tag"))
            col.addView(chipRow(listOf("All tags") + tags,
                if (histTag.isEmpty()) "All tags" else histTag) {
                histTag = if (it == "All tags") "" else it; render() })
        }
        col.addView(eyebrow("Sort"))
        col.addView(chipRow(DocProcess.SORTS, histSort) {
            histSort = it; render() })
        col.addView(actionRow(
            smallBtn("New folder") { newFolderDialog() },
            smallBtn("Manage folders") { manageFoldersDialog() }))
        col.addView(divider())
        historyRows(listBox)
        col.addView(listBox)
        if (Store.loadHistory(this).isNotEmpty())
            col.addView(btn("Clear history", false) {
                GlassAlertBuilder()
                    .setTitle("Clear all history?")
                    .setMessage("All exports in history and app storage will be " +
                        "deleted. Copies saved elsewhere stay.")
                    .setPositiveButton("Clear") { _, _ ->
                        Store.clearHistory(this@MainActivity); render() }
                    .setNegativeButton("Cancel", null).show()
            }.apply { setTextColor(RED) })
    }

    private fun historyRows(container: LinearLayout) {
        container.removeAllViews()
        val all = Store.loadHistory(this)
        if (all.isEmpty()) {
            container.addView(card().apply {
                addView(iconTile(R.drawable.ic_history, MUTED, CARD, 48))
                addView(tv("No exports yet", 16f, INK, true)
                    .apply { setPadding(0, dp(10), 0, 0) })
                addView(bodyText("PDF and image exports will appear here. " +
                    "Then file them into folders and add tags.")
                    .apply { setPadding(0, dp(2), 0, 0) })
            }); return
        }
        val metas = all.map { h ->
            DocProcess.LibraryDoc(
                h.name.ifBlank { File(h.file).nameWithoutExtension },
                h.folder, h.tags, h.time,
                if (File(h.file).exists()) File(h.file).length() else 0L,
                h.pages, h.time.toString() + "|" + h.file) }
        val kept = DocProcess.filterLibrary(metas, histQuery, histFolder,
            histTag, histSort)
        val hist = kept.map { meta ->
            all.first { it.time.toString() + "|" + it.file == meta.id } }
        if (hist.isEmpty()) {
            container.addView(tv("No documents match this search / filter.",
                14f, MUTED).apply { setPadding(0, dp(20), 0, dp(20)) })
            return
        }
        val gen = ++editGen
        val newBitmaps = mutableListOf<Bitmap>()
        recycleLater(shownBitmaps.toList()); shownBitmaps = newBitmaps
        hist.forEachIndexed { i, h ->
            if (i > 0) container.addView(divider())
            val f = File(h.file)
            val displayName = h.name.ifBlank { f.nameWithoutExtension }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(12)); minimumHeight = dp(64) }
            val thumb = ImageView(this).apply {
                setImageResource(when (h.format) {
                    "PDF" -> R.drawable.ic_picture_as_pdf
                    "DOCX" -> R.drawable.ic_description
                    else -> R.drawable.ic_image })
                setColorFilter(MUTED); setPadding(dp(10), dp(14), dp(10), dp(14))
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = glassBg(CARD, 1f, 8, BORDER)
                contentDescription = "$displayName thumbnail"
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(60))
            }
            row.addView(thumb)
            if (f.exists() && h.format != "DOCX") io.execute {
                val bmp = Store.historyThumb(h)
                if (bmp != null) runOnUiThread {
                    if (gen == editGen && !isFinishing && !isDestroyed) {
                        newBitmaps.add(bmp); thumb.setPadding(0, 0, 0, 0)
                        thumb.clearColorFilter(); thumb.setImageBitmap(bmp)
                    } else if (!bmp.isRecycled) bmp.recycle()
                }
            }
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            texts.addView(tv(displayName, 14.5f, INK, true).apply {
                setSingleLine(true)
                ellipsize = android.text.TextUtils.TruncateAt.END })
            texts.addView(tv("${h.format} \u00B7 ${h.pages} page${if (h.pages == 1) "" else "s"}" +
                (if (f.exists()) " \u00B7 ${Store.humanSize(f.length())}" else " \u00B7 file missing") +
                " \u00B7 ${h.scanner}", 12.5f, MUTED))
            texts.addView(tv(Store.humanTime(h.time) +
                " \u00B7 " + h.folder.ifBlank { "Unfiled" } +
                if (h.tags.isNotEmpty())
                    " \u00B7 " + h.tags.joinToString(", ") { "#$it" } else "",
                12.5f, MUTED))
            row.addView(texts)
            container.addView(row)
            val mime = when (h.format) { "PDF" -> "application/pdf"
                "PNG" -> "image/png"; "DOCX" -> docxMime; else -> "image/jpeg" }
            container.addView(actionRow(
                smallBtn("Share") { if (f.exists()) shareFile(f, mime)
                    else showBanner("File no longer in app storage.", true) },
                smallBtn("Open") { if (f.exists()) openFile(f, mime)
                    else showBanner("File no longer in app storage.", true) },
                smallBtn("Rename") { renameHistoryDialog(h, displayName) },
                smallBtn("Delete", destructive = true) {
                    GlassAlertBuilder()
                        .setTitle("Delete this export?")
                        .setMessage("$displayName (${h.format}) will be removed " +
                            "from history and app storage. Copies you saved " +
                            "elsewhere stay.")
                        .setPositiveButton("Delete") { _, _ ->
                            Store.deleteHistory(this@MainActivity, h); render()
                            toast("Export deleted") }
                        .setNegativeButton("Cancel", null).show()
                }))
            container.addView(actionRow(
                smallBtn("Folder") { assignFolderDialog(h, displayName) },
                smallBtn("Tags") { editTagsDialog(h, displayName) }))
        }
    }

    private fun textInputDialog(title: String, initial: String, hint: String,
                                positive: String, onOk: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial); setSelection(text.length); textSize = 15f
            setTextColor(INK); this.hint = hint
            background = glassBg(BG, 1f, 12, BORDER)
            setPadding(dp(14), dp(12), dp(14), dp(12)); minHeight = dp(52)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        GlassAlertBuilder().setTitle(title).setView(wrap)
            .setPositiveButton(positive) { _, _ -> onOk(input.text.toString()) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun newFolderDialog() {
        textInputDialog("New folder", "", "Folder name", "Create") { raw ->
            if (Store.createFolder(this, raw)) {
                histFolder = raw.trim(); render(); toast("Folder created")
            } else toast("Folder name is blank, reserved, or already exists")
        }
    }

    private fun manageFoldersDialog() {
        val folders = Store.loadFolders(this)
        if (folders.isEmpty()) {
            toast("No folders yet — create one first"); return }
        GlassAlertBuilder().setTitle("Manage folders")
            .setItems(folders.toTypedArray()) { _, i ->
                val folder = folders[i]
                GlassAlertBuilder().setTitle(folder)
                    .setItems(arrayOf("Rename folder", "Delete folder")) { _, which ->
                        if (which == 0) {
                            textInputDialog("Rename folder", folder,
                                "Folder name", "Rename") { raw ->
                                if (Store.renameFolder(this, folder, raw)) {
                                    if (histFolder == folder)
                                        histFolder = raw.trim()
                                    render(); toast("Folder renamed")
                                } else toast("That name cannot be used")
                            }
                        } else {
                            GlassAlertBuilder()
                                .setTitle("Delete folder \"$folder\"?")
                                .setMessage("Documents in it become Unfiled. " +
                                    "No document is deleted.")
                                .setPositiveButton("Delete") { _, _ ->
                                    Store.deleteFolder(this, folder)
                                    if (histFolder == folder) histFolder = ""
                                    render(); toast("Folder deleted")
                                }
                                .setNegativeButton("Cancel", null).show()
                        }
                    }.show()
            }.show()
    }

    private fun assignFolderDialog(h: Store.HistoryEntry, displayName: String) {
        val folders = Store.loadFolders(this)
        val options = (listOf("Unfiled") + folders + "New folder…").toTypedArray()
        GlassAlertBuilder().setTitle("Folder for $displayName")
            .setItems(options) { _, i ->
                when {
                    options[i] == "New folder…" ->
                        textInputDialog("New folder", "", "Folder name",
                            "Create & file") { raw ->
                            if (Store.createFolder(this, raw)) {
                                Store.updateHistory(this, h) {
                                    it.copy(folder = raw.trim()) }
                                render(); toast("Filed in ${raw.trim()}")
                            } else toast("Folder name cannot be used")
                        }
                    options[i] == "Unfiled" -> {
                        Store.updateHistory(this, h) { it.copy(folder = "") }
                        render(); toast("Moved to Unfiled") }
                    else -> {
                        Store.updateHistory(this, h) {
                            it.copy(folder = options[i]) }
                        render(); toast("Filed in ${options[i]}") }
                }
            }.show()
    }

    private fun editTagsDialog(h: Store.HistoryEntry, displayName: String) {
        textInputDialog("Tags for $displayName", h.tags.joinToString(", "),
            "e.g. tax, receipt, work", "Save tags") { raw ->
            val tags = DocProcess.parseTags(raw)
            Store.updateHistory(this, h) { it.copy(tags = tags) }
            render()
            toast(if (tags.isEmpty()) "Tags cleared"
                else "Tags: ${tags.joinToString(", ")}")
        }
    }

    private fun renameHistoryDialog(h: Store.HistoryEntry, current: String) {
        val input = EditText(this).apply {
            setText(current); setSelection(text.length); textSize = 15f
            setTextColor(INK); hint = "Document name"
            background = glassBg(BG, 1f, 12, BORDER)
            setPadding(dp(14), dp(12), dp(14), dp(12)); minHeight = dp(52)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0); addView(input) }
        GlassAlertBuilder().setTitle("Rename export").setView(wrap)
            .setPositiveButton("Rename") { _, _ ->
                val name = Store.safeFileName(input.text.toString(), current)
                Store.renameHistory(this, h, name); render(); toast("Renamed")
            }
            .setNegativeButton("Cancel", null).show()
    }

    // ---------- Settings + updater ----------
    private fun settingsScreen(col: LinearLayout) {
        // Auto-check saved scanners when Settings is opened (throttled inside;
        // posted so it never re-renders mid-render).
        if (System.currentTimeMillis() - lastSavedCheckAt > 20_000L)
            savedHandler.post { checkSavedScanners() }
        col.addView(screenTitle("Settings"))
        col.addView(lede("Appearance, scanners and updates."))
        col.addView(eyebrow("Appearance"))
        col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(segmented(listOf("System", "Light", "Dark"), themeMode) { mode ->
                themeMode = mode; render() })
            addView(divider())
            addView(toggleRow("Liquid Glass",
                "Subtle frosted nav and dialogs. Off = plain surfaces.",
                glassOn) { glassOn = it; saveSaved(); render() })
            if (glassOn) {
                addView(tv("Glass intensity", 12.5f, MUTED, true)
                    .apply { setPadding(0, dp(8), 0, 0) })
                val labels = listOf("Low" to 0.6f, "Normal" to 1f, "High" to 1.4f)
                addView(segmented(labels.map { it.first },
                    labels.minByOrNull { kotlin.math.abs(it.second - glassIntensity) }!!.first
                ) { picked ->
                    glassIntensity = labels.first { it.first == picked }.second
                    saveSaved(); render()
                })
            }
        })
        setupCards(col)
        col.addView(eyebrow("About"))
        col.addView(card().apply {
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            
            val texts = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
            row.addView(iconTile(R.drawable.ic_document_scanner, MUTED, CARD, 48))
            texts.setPadding(dp(14), 0, 0, 0)
            texts.addView(cardTitle("Xscanner For Mobile"))
            texts.addView(bodyText("Version $currentVersionName"))
            row.addView(texts); addView(row)
            addView(bodyText("Updates are checked on open from GitHub Releases and verified " +
                "(checksum, app and version) before installing. No account, no server, " +
                "documents stay on this phone unless you share them and are excluded " +
                "from Android backup. Plain http and self-signed certificates are " +
                "only allowed for a scanner on your own Wi-Fi/LAN, and self-signed " +
                "trust always asks you first.").apply { setPadding(0, dp(12), 0, 0) })
            addView(btn("Check for update") { checkUpdate(manual = true) })
        })
        col.addView(card().apply {
            addView(titleRow(R.drawable.ic_help, "Help & troubleshooting"))
            addView(bodyText("Scanner not found, ADF empty, jam, busy, or " +
                "connection errors — plain steps for each.")
                .apply { setPadding(0, dp(4), 0, 0) })
            addView(btn("Open help", false) { showHelp() })
        })
        col.addView(card().apply {
            addView(titleRow(R.drawable.ic_info, "Scanner support — honest limits"))
            addView(bodyText("• Works with network scanners that expose eSCL / AirScan / Mopria Scan.\n" +
                "• Support depends on model and firmware; no brand is universally guaranteed.\n" +
                "• USB-only scanners and Windows WIA/TWAIN drivers do not work directly on Android.\n" +
                "• OCR reads English and Nepali/Hindi (Devanagari) on-device; " +
                "other scripts and handwriting are not supported yet.")
                .apply { setPadding(0, dp(6), 0, 0) })
        })
        col.addView(card().apply {
            addView(titleRow(R.drawable.ic_verified, "Open-source licences"))
            addView(bodyText("Kotlin standard library — Apache License 2.0.\n" +
                "Android platform APIs — Apache License 2.0.\n" +
                "Google Material Icons — Apache License 2.0.\n" +
                "Google ML Kit Text Recognition (bundled Latin + Devanagari " +
                "models) — Google ML Kit Terms of Service; runs on-device, " +
                "no cloud OCR, no account.\n" +
                "No paid SDKs and no vendor scanner SDKs.\n" +
                "eSCL is implemented from the public protocol behavior of user-owned devices.")
                .apply { setPadding(0, dp(6), 0, 0) })
        })
        col.addView(eyebrow("Data"))
        col.addView(card().apply {
            addView(btn("Clear scan history", false) {
                GlassAlertBuilder().setTitle("Clear all history?")
                    .setMessage("Exports in history and app storage will be deleted.")
                    .setPositiveButton("Clear") { _, _ ->
                        Store.clearHistory(this@MainActivity); toast("History cleared") }
                    .setNegativeButton("Cancel", null).show()
            })
            addView(btn("Clear current document", false) {
                finalizePendingDelete()
                pages.forEach { File(it.file).delete() }; pages.clear(); saveRender(); toast("Document cleared")
            })
        })
        col.addView(eyebrow("Diagnostics"))
        col.addView(card().apply {
            addView(titleRow(R.drawable.ic_bug_report, "Scanner diagnostic"))
            addView(bodyText("If scanning fails, copy or share this log. It contains the scanner " +
                "capabilities, exact scan request XML and scanner reply. It may contain your " +
                "scanner IP and serial number — share only with someone you trust.")
                .apply { setPadding(0, dp(6), 0, 0) })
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
    }
    private fun showHelp() {
        val text = "SCANNER NOT FOUND\n" +
            "• Same Wi-Fi for phone and scanner (not guest Wi-Fi).\n" +
            "• AP/client isolation on the router blocks discovery.\n" +
            "• Turn off VPN on the phone.\n" +
            "• Wake the scanner; enable eSCL/AirScan in its settings.\n" +
            "• Or use Manual connection with the printer IP.\n\n" +
            "ADF EMPTY / PAPER JAM / COVER OPEN\n" +
            "Load paper in the feeder, clear any jam, close the cover, " +
            "then tap Retry. Flatbed glass scans one page at a time.\n\n" +
            "SCANNER BUSY\n" +
            "Another job is running. Xscanner retries automatically a " +
            "few times; if it stays busy, wait and tap Retry scan.\n\n" +
            "SETTINGS REFUSED (HTTP 409)\n" +
            "The scanner does not accept that combination. Try A4, " +
            "300 DPI, Color, JPEG.\n\n" +
            "CONNECTION LOST / TIMEOUT\n" +
            "The IP may have changed after a router restart. Search " +
            "Wi-Fi again — saved scanners are re-matched by name.\n\n" +
            "CAMERA SCAN\n" +
            "Home > Smart Scan, or Pages > + > Camera. Hold the " +
            "phone flat over the page in good light, fill the frame, " +
            "then drag the corners if the edges were missed. " +
            "11 filters clean pages (Magic/No Shadow for shadows, " +
            "B&W smallest for text). Auto-capture fires when the " +
            "page is steady; Book mode splits an open book into two " +
            "pages; Sign and Smart Erase annotate after capture.\n\n" +
            "EXTRACT TEXT (OCR)\n" +
            "Home > Extract Text, or Pages > Extract text. Pick English, " +
            "Nepali/Hindi, or Both for mixed pages. Correct any word in " +
            "the result box — Copy, TXT, searchable PDF and Word all use " +
            "your corrected text. Flat, well-lit pages read best; " +
            "handwriting is not supported.\n\n" +
            "STILL STUCK?\n" +
            "Settings > Scanner diagnostic: copy or share the log. " +
            "It may contain your scanner IP and serial number."
        val scroll = ScrollView(this).apply {
            addView(tv(text, 14f, INK).apply {
                setPadding(dp(20), dp(8), dp(20), dp(8)) })
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(420))
        }
        GlassAlertBuilder().setTitle("Help & troubleshooting").setView(scroll)
            .setPositiveButton("Done", null).show()
    }
    private fun checkUpdate(manual: Boolean) {
        lastUpdateCheckAt = System.currentTimeMillis()
        io.execute {
            try {
                val conn = URL("https://api.github.com/repos/arybishal/XscannerForMobile/releases/latest")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                conn.useCaches = false
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.setRequestProperty("Cache-Control", "no-cache")
                conn.setRequestProperty("Pragma", "no-cache")
                if (conn.responseCode != 200) {
                    if (manual) runOnUiThread { toast("No published release found yet.") }
                    return@execute
                }
                val json = JSONObject(conn.inputStream.readBytes().toString(Charsets.UTF_8))
                val tag = json.optString("tag_name").removePrefix("v")
                val notes = json.optString("body")
                var apkUrl = ""; var apkDigest = ""
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    val byName = mutableMapOf<String, JSONObject>()
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        byName[a.optString("name")] = a
                    }
                    // Exact asset name for this tag only — never a
                    // near-match, other version, or .aab.
                    val picked = UpdaterLogic.pickAsset(tag, byName.keys.toList())
                    if (picked != null) {
                        val a = byName.getValue(picked)
                        apkUrl = a.optString("browser_download_url")
                        apkDigest = a.optString("digest").removePrefix("sha256:")
                    }
                }
                // Only ever download from this project's GitHub releases.
                val urlOk = try {
                    val u = URL(apkUrl)
                    u.protocol == "https" && u.host == "github.com" &&
                        u.path.startsWith("/arybishal/XscannerForMobile/releases/download/")
                } catch (_: Exception) { false }
                if (!urlOk) apkUrl = ""
                runOnUiThread {
                    if (tag.isNotEmpty() && UpdaterLogic.isNewer(tag, currentVersionName) && apkUrl.isNotEmpty()) {
                        updateTag = tag; updateUrl = apkUrl; updateNotes = notes; updateDigest = apkDigest
                        updateDismissed = false; render()
                        if (updatePopupShownFor != tag) {
                            updatePopupShownFor = tag; showUpdatePopup()
                        }
                    } else if (manual) toast("You are on the latest version (v$currentVersionName).")
                }
            } catch (_: Exception) {
                if (manual) runOnUiThread { toast("Update check failed. Check internet.") }
            }
        }
    }
    private fun downloadUpdate(url: String) {
        if (url.isEmpty()) { toast("No update download link yet."); return }
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            toast("Allow installs from Xscanner, then tap Download & install again.")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")))
            return
        }
        busy = true; busyProgress = 0; busyText = "Downloading update\u2026 0%"; render()
        io.execute {
            try {
                val start = URL(url)
                if (start.protocol != "https" || start.host != "github.com")
                    throw Exception("Update link was not from GitHub; stopped for safety.")
                // Never reuse a stale cached APK from an earlier
                // attempt/version: delete before downloading.
                val out = File(cacheDir, "XscannerForMobile-update.apk")
                if (out.exists()) out.delete()
                val conn = start.openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true  // github.com -> signed CDN URL, https only
                conn.connectTimeout = 15000; conn.readTimeout = 30000
                conn.useCaches = false
                conn.setRequestProperty("Cache-Control", "no-cache")
                conn.setRequestProperty("Pragma", "no-cache")
                val total = conn.contentLengthLong
                var done = 0L; var lastPct = -1
                conn.inputStream.use { input ->
                    out.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            output.write(buf, 0, n); done += n
                            if (done > 60L * 1024 * 1024)
                                throw Exception("Update file was unexpectedly large; stopped for safety.")
                            val pct = if (total > 0) ((done * 100) / total).toInt() else -1
                            if (pct != lastPct) {
                                lastPct = pct
                                val mb = String.format(java.util.Locale.US, "%.1f", done / 1048576.0)
                                val totMb = if (total > 0)
                                    " / " + String.format(java.util.Locale.US, "%.1f MB", total / 1048576.0)
                                    else " MB"
                                runOnUiThread {
                                    busyProgress = if (pct >= 0) pct else -1
                                    busyText = if (pct >= 0)
                                        "Downloading update\u2026 $pct% ($mb$totMb)"
                                        else "Downloading update\u2026 $mb$totMb"
                                    render()
                                }
                            }
                        }
                    }
                }
                // Verify before the installer ever sees it: SHA-256 must
                // match the GitHub release digest (when published), the
                // package must be this app, and the version must be newer.
                // Android also enforces the same signing key on update.
                if (updateDigest.isNotEmpty()) {
                    val md = MessageDigest.getInstance("SHA-256")
                    out.inputStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) { val n = input.read(buf); if (n < 0) break
                            md.update(buf, 0, n) }
                    }
                    val got = md.digest().joinToString("") { "%02x".format(it) }
                    if (!got.equals(updateDigest, true)) {
                        out.delete()
                        throw Exception("Update checksum did not match GitHub; file deleted for safety.")
                    }
                }
                @Suppress("DEPRECATION")
                val info = packageManager.getPackageArchiveInfo(out.absolutePath, 0)
                if (!UpdaterLogic.isAcceptableArchive(
                        packageName, currentVersionName, currentVersionCode,
                        info?.packageName, info?.versionName,
                        info?.longVersionCode ?: 0L)) {
                    out.delete()
                    throw Exception("Downloaded file was not a newer Xscanner update; file deleted for safety.")
                }
                runOnUiThread {
                    busy = false; busyProgress = -1; render()
                    val uri = Uri.parse("content://com.bishalaryal.xscanner.share/${out.name}")
                    startActivity(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                }
            } catch (e: Exception) {
                runOnUiThread {
                    busy = false; busyProgress = -1
                    showBanner("Update download failed: ${e.message}. Tap Download & install to retry.", true)
                }
            }
        }
    }
}
