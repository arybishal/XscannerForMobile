package com.bishalaryal.xscanner

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.ConnectException
import java.net.SocketException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import javax.net.ssl.SSLException

/** eSCL / AirScan / Mopria Scan client. Real HTTP+XML protocol, no vendor SDK. */

data class ScannerEndpoint(
    var name: String = "Scanner",
    var host: String = "",
    var port: Int = 80,
    var scheme: String = "http",
    var path: String = "/eSCL",
    var allowSelfSigned: Boolean = false
) {
    fun base(): String {
        val p = if (path.startsWith("/")) path.trimEnd('/') else "/" + path.trimEnd('/')
        return "$scheme://$host:$port$p"
    }
    fun label(): String = "$name  ·  $host:$port"
}

data class Caps(
    var makeModel: String = "",
    var serial: String = "",
    var hasPlaten: Boolean = false,
    var hasAdf: Boolean = false,
    var duplex: Boolean = false,
    val colorModes: MutableList<String> = mutableListOf(),
    val formats: MutableList<String> = mutableListOf(),
    val resolutions: MutableList<Int> = mutableListOf(),
    val platenResolutions: MutableList<Int> = mutableListOf(),
    val adfResolutions: MutableList<Int> = mutableListOf(),
    var maxWidth300: Int = 0,   // 1/300 inch units, as eSCL reports
    var maxHeight300: Int = 0,
    var version: String = "2.0",
    var rawXml: String = "",
    var fallback: Boolean = false  // true if options were assumed, not reported
) {
    fun sources(): List<String> {
        val s = mutableListOf<String>()
        if (hasAdf) s.add("ADF")
        if (hasPlaten) s.add("Flatbed")
        if (s.isEmpty()) s.add("Flatbed")
        return s
    }
    fun resolutionsFor(source: String): List<Int> {
        val specific = if (source == "ADF") adfResolutions else platenResolutions
        return (if (specific.isNotEmpty()) specific else resolutions).sorted()
    }
    fun clampDpi(source: String, wanted: Int): Int {
        val opts = resolutionsFor(source); if (opts.isEmpty()) return wanted
        return opts.filter { it <= wanted }.maxOrNull() ?: opts.min()
    }
    fun imageFormats(): List<String> {
        val pref = listOf("image/jpeg", "image/png", "application/pdf")
        val f = pref.filter { formats.contains(it) }
        return if (f.isEmpty()) listOf("image/jpeg") else f
    }
}

data class ScannerStatusInfo(
    var state: String = "",
    var adfState: String = "",
    val reasons: MutableList<String> = mutableListOf()
) {
    fun human(): String {
        fun pretty(s: String): String {
            val low = s.lowercase()
            return when {
                "coveropen" in low || "dooropen" in low -> "Cover open"
                "jam" in low -> "Paper jam"
                "empty" in low || "nopaper" in low -> "ADF empty"
                "loaded" in low -> "ADF loaded"
                "processing" in low || "busy" in low || "inuse" in low -> "Busy"
                "idle" in low -> "Idle"
                "sleep" in low || "standby" in low -> "Asleep"
                "warm" in low -> "Warming up"
                "stopped" in low -> "Stopped"
                "error" in low -> "Error"
                else -> s.replace("ScannerAdf", "ADF ")
                    .replace(Regex("(?<=[a-z])(?=[A-Z])"), " ")
            }
        }
        val parts = mutableListOf<String>()
        if (state.isNotEmpty()) parts.add(pretty(state))
        if (adfState.isNotEmpty()) parts.add(pretty(adfState))
        reasons.forEach { val r = pretty(it); if (r !in parts) parts.add(r) }
        return if (parts.isEmpty()) "Status unknown" else parts.joinToString(" · ")
    }
    fun problem(): String? {
        val all = (state + " " + adfState + " " + reasons.joinToString(" ")).lowercase()
        return when {
            "jam" in all -> "Paper jam on the scanner. Clear the jam, then try again."
            "coveropen" in all || "cover open" in all || "dooropen" in all || "lidopen" in all ->
                "Scanner cover/door is open. Close it, then try again."
            "warm" in all -> "Scanner is warming up. Wait a moment, then try again."
            "sleep" in all || "powersave" in all || "standby" in all ->
                "Scanner is asleep. Wake it from its panel, then try again."
            "mismatch" in all || "papersize" in all ->
                "Paper size mismatch on the scanner. Check the loaded paper, then try again."
            "empty" in all || "nopaper" in all || "paperempty" in all ->
                "No paper in the feeder. Load paper in the ADF, or choose Flatbed."
            "processing" in all || "busy" in all || "inuse" in all ->
                "Scanner is busy. Wait for the current job to finish, then try again."
            "stopped" in all || "error" in all ->
                "Scanner reports an error state. Check the device panel, then refresh status."
            else -> null
        }
    }
}

data class ScanChoice(
    var source: String = "Flatbed",       // Flatbed | ADF
    var duplex: Boolean = false,
    var dpi: Int = 300,
    var colorMode: String = "RGB24",
    var format: String = "image/jpeg",
    var pageName: String = "A4",
    var width300: Int = 2480,
    var height300: Int = 3508
)

class EsclException(message: String) : Exception(message)

object Diag {
    private val sb = StringBuilder()
    @Synchronized fun clear() { sb.setLength(0) }
    @Synchronized fun add(t: String) { sb.append(t).append("\n"); if (sb.length > 60000) sb.delete(0, sb.length - 60000) }
    @Synchronized fun text(): String = if (sb.isEmpty()) "No diagnostic yet. Connect a scanner and try a scan, then return here." else sb.toString()
}

object Escl {
    @Volatile var cancelRequested = false
    @Volatile private var activeConn: HttpURLConnection? = null
    /** Immediate cancel: flag + disconnect the blocked socket read. */
    fun cancel() {
        cancelRequested = true
        try { activeConn?.disconnect() } catch (_: Exception) {}
    }

    /** True for loopback / private / link-local / mDNS-style LAN hosts. */
    fun isLocalHost(host: String): Boolean {
        val h = host.trim().lowercase().trim('[', ']')
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") ||
            h.endsWith(".home") || h.endsWith(".internal") || !h.contains('.'))
            return true
        if (h.contains(':'))  // IPv6 literal: loopback / link-local / ULA only
            return h == "::1" || h.startsWith("fe80:") ||
                h.startsWith("fc") || h.startsWith("fd")
        val parts = h.split('.').map { it.toIntOrNull() }
        if (parts.size == 4 && parts.all { it != null && it in 0..255 }) {
            val a = parts[0]!!; val b = parts[1]!!
            return a == 10 || a == 127 || (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) || (a == 169 && b == 254) ||
                (a == 100 && b in 64..127)
        }
        return false
    }

    /** Read at most [max] bytes; a hostile/broken scanner cannot OOM us. */
    private fun readLimited(input: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf); if (n < 0) break
            if (out.size() + n > max)
                throw EsclException("Scanner reply was unexpectedly large and was stopped for safety.")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** A redirect/job address is only followed on the LAN, never downgraded. */
    private fun safeTarget(ep: ScannerEndpoint, location: String?): String? {
        if (location.isNullOrBlank()) return null
        val u = try { URL(URL(ep.base() + "/"), location) } catch (_: Exception) { return null }
        if (u.protocol != "http" && u.protocol != "https") return null
        if (ep.scheme == "https" && u.protocol == "http") return null
        // Strictly same host: a job/redirect must never move scan data
        // to a different device, even another LAN address.
        if (!u.host.equals(ep.host, true)) return null
        if (u.userInfo != null) return null
        return u.toString()
    }

    private fun open(ep: ScannerEndpoint, urlStr: String, method: String,
                     connectTimeoutMs: Int = 8000, readTimeoutMs: Int = 30000): HttpURLConnection {
        // Cleartext is only for the user's own LAN scanner (many eSCL
        // devices speak plain http). Never send scan data to a public
        // http host, and never trust a self-signed cert off-LAN.
        val u = URL(urlStr)
        if (!u.host.equals(ep.host, true))
            throw EsclException("For safety, Xscanner only talks to the scanner you selected (${ep.host}).")
        if (u.protocol == "http" && !isLocalHost(u.host))
            throw EsclException("For safety, plain http is only allowed to a scanner on your own Wi-Fi/LAN. Use https for ${u.host}.")
        if (ep.allowSelfSigned && !isLocalHost(u.host))
            throw EsclException("For safety, self-signed certificates are only allowed for a scanner on your own Wi-Fi/LAN.")
        val conn = u.openConnection() as HttpURLConnection
        if (conn is HttpsURLConnection && ep.allowSelfSigned) {
            // Only when the user explicitly enabled it for their own LAN scanner,
            // whose certificate is commonly self-signed. Off by default.
            val tm = arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
                override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            })
            val ctx = SSLContext.getInstance("TLS"); ctx.init(null, tm, SecureRandom())
            conn.sslSocketFactory = ctx.socketFactory
            // Scoped to the selected scanner host only, never global.
            conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { host, _ ->
                host.equals(ep.host, true) && isLocalHost(host) }
        }
        conn.requestMethod = method
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.setRequestProperty("Accept", "text/xml, application/xml, image/jpeg, image/png, application/pdf")
        conn.instanceFollowRedirects = false  // redirects validated manually (same host, no downgrade)
        activeConn = conn
        return conn
    }

    private fun friendly(e: Exception, ep: ScannerEndpoint): EsclException = when (e) {
        is UnknownHostException -> EsclException(
            "Scanner not found at ${ep.host}. Check the IP/hostname, and that phone and scanner are on the same Wi-Fi.")
        is SocketTimeoutException -> EsclException(
            "Scanner at ${ep.host}:${ep.port} did not answer (timeout). It may be offline, asleep, on another network, or the IP/port is wrong.")
        is SSLException -> EsclException(
            "TLS error talking to ${ep.host}:${ep.port}. This endpoint's certificate is not accepted; use the https 443 endpoint or enable self-signed in Settings setup.")
        is SocketException -> EsclException(
            "Connection to ${ep.host} was lost. Check Wi-Fi is on, phone and scanner are on the same network (not guest Wi-Fi), and any VPN is off, then retry.")
        is ConnectException -> EsclException(
            "Connection refused by ${ep.host}:${ep.port}. Check the port and that scanning (eSCL/AirScan) is enabled on the device.")
        is EsclException -> e
        else -> EsclException("Network error: ${e.message ?: e.javaClass.simpleName}")
    }

    private fun httpError(code: Int, what: String): EsclException = when (code) {
        401, 403 -> EsclException("$what: scanner asks for authentication (HTTP $code). This version cannot sign in to the scanner; check device security settings.")
        404 -> EsclException("$what: not found (HTTP 404). The eSCL path may be different on this model — try the custom path field.")
        409 -> EsclException("$what: scanner refused the request (HTTP 409) — the settings were not accepted, or the feeder/cover is not ready. Check paper in the feeder, close the cover, and try simpler settings (A4, 300 DPI, Color).")
        503 -> EsclException("$what: scanner is busy (HTTP 503). Wait a moment and try again.")
        423 -> EsclException("$what: scanner is locked by another job (HTTP 423). Wait and try again.")
        else -> EsclException("$what failed (HTTP $code).")
    }

    fun getXml(ep: ScannerEndpoint, suffix: String,
               connectTimeoutMs: Int = 8000, readTimeoutMs: Int = 30000): String {
        try {
            var url = ep.base() + suffix
            var conn = open(ep, url, "GET", connectTimeoutMs, readTimeoutMs)
            var code = conn.responseCode
            var hops = 0
            while (code in listOf(301, 302, 303, 307, 308) && hops < 3) {
                val target = safeTarget(ep, conn.getHeaderField("Location"))
                    ?: throw EsclException("Scanner tried to redirect to an unsafe address; stopped for safety.")
                url = target; hops++
                conn = open(ep, url, "GET", connectTimeoutMs, readTimeoutMs)
                code = conn.responseCode
            }
            Diag.add("GET ${ep.base()}$suffix -> HTTP $code")
            if (code !in 200..299) throw httpError(code, "GET $suffix")
            val body = readLimited(conn.inputStream, 2 * 1024 * 1024).toString(Charsets.UTF_8)
            if (suffix.contains("Capabilities")) Diag.add("--- ScannerCapabilities XML ---\n$body\n--- end capabilities ---")
            return body
        } catch (e: Exception) { throw friendly(e, ep) }
    }

    fun capabilities(ep: ScannerEndpoint, connectTimeoutMs: Int = 8000,
                     readTimeoutMs: Int = 30000): Caps {
        val xml = getXml(ep, "/ScannerCapabilities", connectTimeoutMs, readTimeoutMs)
        val caps = Caps(); caps.rawXml = xml
        var section = ""
        parse(xml) { tag, text ->
            when (tag) {
                "PlatenInputCaps" -> section = "Platen"
                "AdfSimplexInputCaps", "AdfDuplexInputCaps" -> section = "Adf"
                "Version" -> if (text.isNotEmpty() && caps.version == "2.0") caps.version = text
                "MakeAndModel" -> caps.makeModel = text
                "SerialNumber" -> caps.serial = text
                "Platen" -> caps.hasPlaten = true
                "Adf" -> caps.hasAdf = true
                "AdfDuplexInputCaps", "DuplexAdf" -> { caps.hasAdf = true; caps.duplex = true }
                "ColorMode" -> if (text.isNotEmpty() && !caps.colorModes.contains(text)) caps.colorModes.add(text)
                "DocumentFormat", "DocumentFormatExt" -> {
                    val f = text.lowercase()
                    if (f.isNotEmpty() && !caps.formats.contains(f)) caps.formats.add(f)
                }
                "XResolution" -> text.toIntOrNull()?.let { v ->
                    if (v in 50..2400) {
                        if (!caps.resolutions.contains(v)) caps.resolutions.add(v)
                        val target = if (section == "Adf") caps.adfResolutions else caps.platenResolutions
                        if (!target.contains(v)) target.add(v)
                    }
                }
                "MaxWidth" -> text.toIntOrNull()?.let { if (it > caps.maxWidth300) caps.maxWidth300 = it }
                "MaxHeight" -> text.toIntOrNull()?.let { if (it > caps.maxHeight300) caps.maxHeight300 = it }
            }
        }
        if (caps.colorModes.isEmpty()) { caps.colorModes.add("RGB24"); caps.fallback = true }
        if (caps.resolutions.isEmpty()) {
            caps.resolutions.addAll(listOf(150, 200, 300, 600)); caps.fallback = true }
        if (!caps.hasPlaten && !caps.hasAdf) caps.fallback = true
        if (caps.formats.isEmpty()) caps.fallback = true
        caps.resolutions.sort(); caps.platenResolutions.sort(); caps.adfResolutions.sort()
        return caps
    }

    fun status(ep: ScannerEndpoint, connectTimeoutMs: Int = 8000,
               readTimeoutMs: Int = 30000): ScannerStatusInfo {
        val xml = getXml(ep, "/ScannerStatus", connectTimeoutMs, readTimeoutMs)
        val st = ScannerStatusInfo()
        parse(xml) { tag, text ->
            when (tag) {
                "State" -> if (st.state.isEmpty()) st.state = text
                "AdfState" -> st.adfState = text
                "Reason" -> if (text.isNotEmpty()) st.reasons.add(text)
            }
        }
        return st
    }

    private fun parse(xml: String, onTag: (String, String) -> Unit) {
        // Scanner XML is untrusted: no DOCTYPE/entities, bounded size/tags.
        if (xml.length > 2 * 1024 * 1024)
            throw EsclException("Scanner reply was unexpectedly large and was stopped for safety.")
        if (xml.contains("<!DOCTYPE", true) || xml.contains("<!ENTITY", true))
            throw EsclException("Scanner sent unsafe XML and was stopped for safety.")
        var tagCount = 0
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        try { parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
        catch (_: Exception) {}  // no DOCTYPE / external entities from scanner XML
        parser.setInput(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), "UTF-8")
        var event = parser.eventType
        var current = ""
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    if (++tagCount > 20000)
                        throw EsclException("Scanner reply was unexpectedly complex and was stopped for safety.")
                    current = parser.name ?: ""
                    onTag(current, "")   // presence tags (Platen/Adf/…)
                }
                XmlPullParser.TEXT -> {
                    val t = parser.text?.trim() ?: ""
                    if (t.isNotEmpty() && current.isNotEmpty()) onTag(current, t)
                }
                XmlPullParser.END_TAG -> current = ""
            }
            event = parser.next()
        }
    }

    // Primary XML follows HP M277DW working example + Chromium eSCL test:
    // pwg:InputSource Platen/Feeder (NOT scan:InputSource Adf), region MUST
    // carry pwg:ContentRegionUnits escl:ThreeHundredthsOfInches (was missing
    // -> likely HP HTTP 400), region order Height/Units/Width/X/Y.
    fun scanSettingsXml(c: ScanChoice, caps: Caps? = null, variant: Int = 0): String {
        val pwgInput = if (c.source == "ADF") "Feeder" else "Platen"
        val scanInput = if (c.source == "ADF") "Adf" else "Platen"
        val dpi = caps?.clampDpi(c.source, if (variant == 0) c.dpi else 300) ?: if (variant == 0) c.dpi else 300
        val safeColor = if (c.colorMode in listOf("RGB24", "Grayscale8", "BlackAndWhite1"))
            c.colorMode else "RGB24"
        val safeFormat = if (c.format in listOf("image/jpeg", "image/png", "application/pdf"))
            c.format else "image/jpeg"
        val color = if (variant == 0) safeColor else
            if (caps == null || caps.colorModes.contains("RGB24")) "RGB24" else caps.colorModes.first()
        var w = if (variant == 0) c.width300 else 2480
        var h = if (variant == 0) c.height300 else 3508
        if (caps != null) {
            if (caps.maxWidth300 > 0) w = minOf(w, caps.maxWidth300)
            if (caps.maxHeight300 > 0) h = minOf(h, caps.maxHeight300)
        }
        val rawVer = if (variant == 3) "2.0" else (caps?.version?.ifBlank { "2.0" } ?: "2.0")
        val ver = if (rawVer.matches(Regex("[0-9]+(\\.[0-9]+)*"))) rawVer else "2.0"
        val head = """<?xml version="1.0" encoding="UTF-8"?>
<scan:ScanSettings xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03" xmlns:pwg="http://www.pwg.org/schemas/2010/12/sm">
  <pwg:Version>$ver</pwg:Version>"""
        val regionHp = """
  <pwg:ScanRegions><pwg:ScanRegion>
      <pwg:Height>$h</pwg:Height>
      <pwg:ContentRegionUnits>escl:ThreeHundredthsOfInches</pwg:ContentRegionUnits>
      <pwg:Width>$w</pwg:Width>
      <pwg:XOffset>0</pwg:XOffset><pwg:YOffset>0</pwg:YOffset>
  </pwg:ScanRegion></pwg:ScanRegions>"""
        val regionUnitsFirst = """
  <pwg:ScanRegions><pwg:ScanRegion>
      <pwg:ContentRegionUnits>escl:ThreeHundredthsOfInches</pwg:ContentRegionUnits>
      <pwg:XOffset>0</pwg:XOffset><pwg:YOffset>0</pwg:YOffset>
      <pwg:Width>$w</pwg:Width><pwg:Height>$h</pwg:Height>
  </pwg:ScanRegion></pwg:ScanRegions>"""
        val duplex = if (variant == 0 && c.duplex && c.source == "ADF")
            "\n  <scan:Duplex>true</scan:Duplex>" else ""
        return when (variant) {
            1 -> head + """
  <scan:Intent>Document</scan:Intent>
  <pwg:DocumentFormat>image/jpeg</pwg:DocumentFormat>
  <pwg:InputSource>$pwgInput</pwg:InputSource>
  <scan:ColorMode>$color</scan:ColorMode>
  <scan:XResolution>$dpi</scan:XResolution><scan:YResolution>$dpi</scan:YResolution>
</scan:ScanSettings>""" // minimal, no region
            2 -> head + """
  <scan:Intent>TextAndGraphic</scan:Intent>""" + regionUnitsFirst + """
  <scan:DocumentFormatExt>image/jpeg</scan:DocumentFormatExt>
  <scan:InputSource>$scanInput</scan:InputSource>
  <scan:XResolution>$dpi</scan:XResolution><scan:YResolution>$dpi</scan:YResolution>
  <scan:ColorMode>$color</scan:ColorMode>
</scan:ScanSettings>"""
            3 -> head + regionHp + """
  <pwg:InputSource>$pwgInput</pwg:InputSource>
  <pwg:DocumentFormat>image/jpeg</pwg:DocumentFormat>
  <scan:ColorMode>$color</scan:ColorMode>
  <scan:XResolution>$dpi</scan:XResolution><scan:YResolution>$dpi</scan:YResolution>
</scan:ScanSettings>"""
            4 -> head + """
  <scan:DocumentFormatExt>application/pdf</scan:DocumentFormatExt>
  <pwg:InputSource>$pwgInput</pwg:InputSource>
  <scan:ColorMode>$color</scan:ColorMode>
  <scan:XResolution>$dpi</scan:XResolution><scan:YResolution>$dpi</scan:YResolution>
</scan:ScanSettings>""" // PDF minimal
            5 -> head + regionHp + """
  <pwg:InputSource>$pwgInput</pwg:InputSource>
  <scan:ColorMode>$color</scan:ColorMode>
</scan:ScanSettings>""" // HP M277 minimal
            else -> head + regionHp + """
  <scan:DocumentFormatExt>$safeFormat</scan:DocumentFormatExt>
  <pwg:InputSource>$pwgInput</pwg:InputSource>
  <scan:XResolution>$dpi</scan:XResolution><scan:YResolution>$dpi</scan:YResolution>
  <scan:ColorMode>$color</scan:ColorMode>$duplex
</scan:ScanSettings>"""
        }
    }

    private data class JobResult(val code: Int, val loc: String?, val body: String)
    private fun postJob(ep: ScannerEndpoint, xml: String, variant: Int,
                        url: String = ep.base() + "/ScanJobs", hops: Int = 0): JobResult {
        val conn = open(ep, url, "POST")
        conn.doOutput = true
        conn.setRequestProperty("Content-Type",
            if (variant == 1) "application/xml; charset=utf-8" else "text/xml; charset=utf-8")
        Diag.add("=== POST $url variant $variant ===")
        Diag.add(xml)
        conn.outputStream.use { it.write(xml.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val loc = conn.getHeaderField("Location")
        val headers = conn.headerFields.entries.joinToString("\n") { (k, v) ->
            if (k != null && (k.equals("Set-Cookie", true) ||
                    k.equals("Authorization", true))) "$k: (redacted)"
            else "$k: ${v.joinToString(",")}"
        }
        val body = try {
            (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.let { readLimited(it, 64 * 1024).toString(Charsets.UTF_8).take(2000) } ?: ""
        } catch (_: Exception) { "" }
        Diag.add("-> HTTP $code Location=$loc\n$headers\nBody: ${body.ifBlank { "(empty)" }}")
        if ((code == 307 || code == 308) && hops < 3) {
            val target = safeTarget(ep, loc)
                ?: throw EsclException("Scanner tried to redirect the scan job to an unsafe address; stopped for safety.")
            return postJob(ep, xml, variant, target, hops + 1)
        }
        return JobResult(code, loc, body)
    }

    fun scan(ep: ScannerEndpoint, choice: ScanChoice, caps: Caps? = null,
             onProgress: (String) -> Unit,
             onPage: (ByteArray, String) -> Unit): Int {
        cancelRequested = false
        Diag.add("Scan start source=${choice.source} dpi=${choice.dpi} color=${choice.colorMode} format=${choice.format} page=${choice.pageName} capsVersion=${caps?.version} model=${caps?.makeModel}")
        val jobUrl: String
        try {
            var result: JobResult? = null
            var busyRetries = 0
            outer@ for (variant in 0..5) {
                if (variant > 0) onProgress("Scanner rejected settings, trying variant $variant…")
                while (true) {
                    if (cancelRequested) throw EsclException("Scan cancelled.")
                    result = postJob(ep, scanSettingsXml(choice, caps, variant), variant)
                    // 503 = busy: bounded retry with backoff, same settings.
                    if (result.code == 503 && busyRetries < 3) {
                        busyRetries++
                        onProgress("Scanner is busy, retrying ($busyRetries/3)…")
                        Thread.sleep(1000L * (1 shl (busyRetries - 1)) * 2)
                        continue
                    }
                    break
                }
                if (result!!.code in 200..299) break@outer
                if (result.code != 400) break@outer // busy/409/auth: variants won't help
            }
            val r = result!!
            if (r.code !in 200..299) throw when (r.code) {
                409 -> EsclException("Scanner refused the scan (HTTP 409): settings not accepted, " +
                    "or feeder/cover not ready. Check paper in the feeder, close the cover, " +
                    "or try A4 · 300 DPI · Color. Scanner said: ${r.body.ifBlank { "(no detail)" }}")
                503 -> EsclException("Scanner is busy (HTTP 503) even after retries. " +
                    "Wait for the other job to finish, then tap Retry scan.")
                else -> EsclException(
                    "Start scan failed (HTTP ${r.code}). " +
                    "Scanner said: ${r.body.ifBlank { "(no detail)" }} " +
                    "Open Settings > Scanner diagnostic and share the log.")
            }
            val location = r.loc ?: throw EsclException(
                "Scanner accepted the job but gave no job address. Share Settings > Scanner diagnostic log.")
            jobUrl = safeTarget(ep, location)
                ?: throw EsclException("Scanner gave an unsafe job address; stopped for safety. Share Settings > Scanner diagnostic log.")
            Diag.add("Job URL: $jobUrl")
        } catch (e: Exception) { Diag.add("Scan error: ${e.message}"); throw friendly(e, ep) }

        var pages = 0
        var busyWaits = 0
        val deadline = System.currentTimeMillis() + 10 * 60 * 1000
        try {
            while (!cancelRequested && System.currentTimeMillis() < deadline) {
                onProgress(if (pages == 0) "Scanning… waiting for first page" else "Scanning… $pages page(s) received")
                var conn = open(ep, jobUrl.trimEnd('/') + "/NextDocument", "GET")
                conn.readTimeout = 120000
                var code = conn.responseCode
                var hops = 0
                while (code in listOf(301, 302, 303, 307, 308) && hops < 3) {
                    val target = safeTarget(ep, conn.getHeaderField("Location"))
                        ?: throw EsclException("Scanner tried to redirect the page download to an unsafe address; stopped for safety.")
                    conn = open(ep, target, "GET"); conn.readTimeout = 120000
                    code = conn.responseCode; hops++
                }
                when {
                    code in 200..299 -> {
                        val bytes = readLimited(conn.inputStream, 80 * 1024 * 1024)
                        if (bytes.isNotEmpty()) {
                            pages++
                            onPage(bytes, conn.contentType ?: choice.format)
                        }
                        if (choice.source == "Flatbed") break
                    }
                    code == 404 -> break               // no more pages: job complete
                    code == 503 || code == 409 -> {
                        // Busy/preparing: bounded backoff, then plain error.
                        if (++busyWaits > 40) throw httpError(code, "Download page")
                        onProgress("Scanner is preparing the page…")
                        Thread.sleep(minOf(1500L * busyWaits, 5000L))
                    }
                    else -> throw httpError(code, "Download page")
                }
            }
        } catch (e: Exception) {
            if (cancelRequested) { /* fall through to cancelled below */ }
            else if (pages == 0) throw friendly(e, ep)
            else Diag.add("Scan ended after $pages page(s): ${e.message}")
        } finally {
            activeConn = null
            try { open(ep, jobUrl, "DELETE").responseCode } catch (_: Exception) {}
        }
        if (cancelRequested) throw EsclException("Scan cancelled.")
        if (pages == 0) throw EsclException(
            "Scan finished but no pages were received. If using ADF, check paper is loaded; if flatbed, place a page and retry.")
        return pages
    }
}
