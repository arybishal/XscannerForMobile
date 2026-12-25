package com.bishalaryal.xscanner

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.ConnectException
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
    var maxWidth300: Int = 0,   // 1/300 inch units, as eSCL reports
    var maxHeight300: Int = 0
) {
    fun sources(): List<String> {
        val s = mutableListOf<String>()
        if (hasAdf) s.add("ADF")
        if (hasPlaten) s.add("Flatbed")
        if (s.isEmpty()) s.add("Flatbed")
        return s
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
        val parts = mutableListOf<String>()
        if (state.isNotEmpty()) parts.add(state)
        if (adfState.isNotEmpty()) parts.add(adfState.replace("ScannerAdf", "ADF "))
        if (reasons.isNotEmpty()) parts.add(reasons.joinToString(", "))
        return if (parts.isEmpty()) "Status unknown" else parts.joinToString(" · ")
    }
    fun problem(): String? {
        val all = (state + " " + adfState + " " + reasons.joinToString(" ")).lowercase()
        return when {
            "jam" in all -> "Paper jam on the scanner. Clear the jam, then try again."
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

object Escl {
    @Volatile var cancelRequested = false

    private fun open(ep: ScannerEndpoint, urlStr: String, method: String): HttpURLConnection {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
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
            conn.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        }
        conn.requestMethod = method
        conn.connectTimeout = 8000
        conn.readTimeout = 30000
        conn.setRequestProperty("Accept", "text/xml, application/xml, image/jpeg, image/png, application/pdf")
        conn.instanceFollowRedirects = true
        return conn
    }

    private fun friendly(e: Exception, ep: ScannerEndpoint): EsclException = when (e) {
        is UnknownHostException -> EsclException(
            "Scanner not found at ${ep.host}. Check the IP/hostname, and that phone and scanner are on the same Wi-Fi.")
        is SocketTimeoutException -> EsclException(
            "Scanner at ${ep.host}:${ep.port} did not answer (timeout). It may be offline, asleep, on another network, or the IP/port is wrong.")
        is ConnectException -> EsclException(
            "Connection refused by ${ep.host}:${ep.port}. Check the port and that scanning (eSCL/AirScan) is enabled on the device.")
        is EsclException -> e
        else -> EsclException("Network error: ${e.message ?: e.javaClass.simpleName}")
    }

    private fun httpError(code: Int, what: String): EsclException = when (code) {
        401, 403 -> EsclException("$what: scanner asks for authentication (HTTP $code). This version cannot sign in to the scanner; check device security settings.")
        404 -> EsclException("$what: not found (HTTP 404). The eSCL path may be different on this model — try the custom path field.")
        409, 503 -> EsclException("$what: scanner is busy (HTTP $code). Wait and try again.")
        else -> EsclException("$what failed (HTTP $code).")
    }

    fun getXml(ep: ScannerEndpoint, suffix: String): String {
        try {
            val conn = open(ep, ep.base() + suffix, "GET")
            val code = conn.responseCode
            if (code !in 200..299) throw httpError(code, "GET $suffix")
            return conn.inputStream.readBytes().toString(Charsets.UTF_8)
        } catch (e: Exception) { throw friendly(e, ep) }
    }

    fun capabilities(ep: ScannerEndpoint): Caps {
        val xml = getXml(ep, "/ScannerCapabilities")
        val caps = Caps()
        parse(xml) { tag, text ->
            when (tag) {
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
                "XResolution" -> text.toIntOrNull()?.let {
                    if (it in 50..2400 && !caps.resolutions.contains(it)) caps.resolutions.add(it)
                }
                "MaxWidth" -> text.toIntOrNull()?.let { if (it > caps.maxWidth300) caps.maxWidth300 = it }
                "MaxHeight" -> text.toIntOrNull()?.let { if (it > caps.maxHeight300) caps.maxHeight300 = it }
            }
        }
        if (caps.colorModes.isEmpty()) caps.colorModes.add("RGB24")
        if (caps.resolutions.isEmpty()) caps.resolutions.addAll(listOf(150, 200, 300, 600))
        caps.resolutions.sort()
        return caps
    }

    fun status(ep: ScannerEndpoint): ScannerStatusInfo {
        val xml = getXml(ep, "/ScannerStatus")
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
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        parser.setInput(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), "UTF-8")
        var event = parser.eventType
        var current = ""
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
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

    fun scanSettingsXml(c: ScanChoice): String {
        val input = if (c.source == "ADF") "Adf" else "Platen"
        return """<?xml version="1.0" encoding="UTF-8"?>
<scan:ScanSettings xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03" xmlns:pwg="http://www.pwg.org/schemas/2010/12/sm">
  <pwg:Version>2.0</pwg:Version>
  <scan:Intent>Document</scan:Intent>
  <pwg:ScanRegions>
    <pwg:ScanRegion>
      <pwg:Height>${c.height300}</pwg:Height>
      <pwg:Width>${c.width300}</pwg:Width>
      <pwg:XOffset>0</pwg:XOffset>
      <pwg:YOffset>0</pwg:YOffset>
    </pwg:ScanRegion>
  </pwg:ScanRegions>
  <pwg:DocumentFormat>${c.format}</pwg:DocumentFormat>
  <scan:DocumentFormatExt>${c.format}</scan:DocumentFormatExt>
  <scan:InputSource>$input</scan:InputSource>
  <scan:ColorMode>${c.colorMode}</scan:ColorMode>
  <scan:XResolution>${c.dpi}</scan:XResolution>
  <scan:YResolution>${c.dpi}</scan:YResolution>
  <scan:Duplex>${c.duplex && c.source == "ADF"}</scan:Duplex>
</scan:ScanSettings>"""
    }

    /**
     * POST ScanJobs, then download pages via NextDocument until 404 (done).
     * onPage receives raw page bytes + content type. Runs on caller thread.
     */
    fun scan(ep: ScannerEndpoint, choice: ScanChoice,
             onProgress: (String) -> Unit,
             onPage: (ByteArray, String) -> Unit): Int {
        cancelRequested = false
        val jobUrl: String
        try {
            val conn = open(ep, ep.base() + "/ScanJobs", "POST")
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "text/xml")
            conn.outputStream.use { it.write(scanSettingsXml(choice).toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) throw httpError(code, "Start scan")
            val loc = conn.getHeaderField("Location")
                ?: throw EsclException("Scanner accepted the job but gave no job address. This model may use a different eSCL variant.")
            jobUrl = if (loc.startsWith("http")) loc
                     else "${ep.scheme}://${ep.host}:${ep.port}" + if (loc.startsWith("/")) loc else "/$loc"
        } catch (e: Exception) { throw friendly(e, ep) }

        var pages = 0
        val deadline = System.currentTimeMillis() + 10 * 60 * 1000
        try {
            while (!cancelRequested && System.currentTimeMillis() < deadline) {
                onProgress(if (pages == 0) "Scanning… waiting for first page" else "Scanning… $pages page(s) received")
                val conn = open(ep, jobUrl.trimEnd('/') + "/NextDocument", "GET")
                conn.readTimeout = 120000
                val code = conn.responseCode
                when {
                    code in 200..299 -> {
                        val bytes = conn.inputStream.readBytes()
                        if (bytes.isNotEmpty()) {
                            pages++
                            onPage(bytes, conn.contentType ?: choice.format)
                        }
                        if (choice.source == "Flatbed") break
                    }
                    code == 404 -> break               // no more pages: job complete
                    code == 503 || code == 409 -> Thread.sleep(1500)  // busy, retry
                    else -> throw httpError(code, "Download page")
                }
            }
        } catch (e: Exception) {
            if (pages == 0) throw friendly(e, ep)
        } finally {
            try { open(ep, jobUrl, "DELETE").responseCode } catch (_: Exception) {}
        }
        if (cancelRequested) throw EsclException("Scan cancelled.")
        if (pages == 0) throw EsclException(
            "Scan finished but no pages were received. If using ADF, check paper is loaded; if flatbed, place a page and retry.")
        return pages
    }
}
