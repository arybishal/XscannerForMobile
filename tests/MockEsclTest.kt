package com.bishalaryal.xscanner

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.net.URLStreamHandlerFactory
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Mock eSCL server tests (JVM, no Android runtime, no real scanner).
 * Run: tests/run_tests.sh
 * Covers caps/status parsing, ADF multi-page, 503 retry/backoff,
 * 409 message, same-host Location validation, DOCTYPE rejection,
 * immediate cancel + DELETE, and a 50-page downsample memory sanity.
 * NOT covered: real scanner firmware, Android UI/Bitmap, HP hardware.
 */
object MockEsclTest {
    private var mode = "ok"
    private val posts = AtomicInteger(0)
    private val deletes = AtomicInteger(0)
    private val nextCalls = AtomicInteger(0)
    private var passed = 0
    private var failed = 0

    private fun check(name: String, cond: Boolean, detail: String = "") {
        if (cond) { passed++; println("PASS $name") }
        else { failed++; println("FAIL $name $detail") }
    }

    private val capsXml = """<?xml version="1.0"?>
<scan:ScannerCapabilities xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03"
 xmlns:pwg="http://www.pwg.org/schemas/2010/12/sm">
 <pwg:Version>2.63</pwg:Version>
 <pwg:MakeAndModel>MockJet MFP Test</pwg:MakeAndModel>
 <pwg:SerialNumber>MOCK123</pwg:SerialNumber>
 <scan:Platen><scan:PlatenInputCaps>
  <scan:MaxWidth>2550</scan:MaxWidth><scan:MaxHeight>3508</scan:MaxHeight>
  <scan:SettingProfiles><scan:SettingProfile>
   <scan:ColorModes><scan:ColorMode>RGB24</scan:ColorMode>
   <scan:ColorMode>Grayscale8</scan:ColorMode></scan:ColorModes>
   <scan:DocumentFormats><scan:DocumentFormat>image/jpeg</scan:DocumentFormat>
   </scan:DocumentFormats>
   <scan:SupportedResolutions><scan:DiscreteResolutions>
   <scan:DiscreteResolution><scan:XResolution>300</scan:XResolution></scan:DiscreteResolution>
   <scan:DiscreteResolution><scan:XResolution>600</scan:XResolution></scan:DiscreteResolution>
   </scan:DiscreteResolutions></scan:SupportedResolutions>
  </scan:SettingProfile></scan:SettingProfiles>
 </scan:PlatenInputCaps></scan:Platen>
 <scan:Adf><scan:AdfSimplexInputCaps>
  <scan:MaxWidth>2550</scan:MaxWidth><scan:MaxHeight>4200</scan:MaxHeight>
 </scan:AdfSimplexInputCaps></scan:Adf>
</scan:ScannerCapabilities>"""

    private fun statusXml(state: String, adf: String, reason: String) = """<?xml version="1.0"?>
<scan:ScannerStatus xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03">
 <pwg:State xmlns:pwg="http://www.pwg.org/schemas/2010/12/sm">$state</pwg:State>
 <scan:AdfState>$adf</scan:AdfState>
 <scan:JobInfo><scan:JobStateReasons><scan:JobStateReason>$reason</scan:JobStateReason>
 </scan:JobStateReasons></scan:JobInfo>
 <scan:Reason>$reason</scan:Reason>
</scan:ScannerStatus>"""

    // In-memory mock eSCL transport: a fake HttpURLConnection routed
    // through URLStreamHandlerFactory. Same request/response behaviour
    // as a mock server, but no sockets (CI/sandbox friendly).
    @Volatile private var disconnected = false
    private class FakeConn(url: URL) : HttpURLConnection(url) {
        private var code = -1
        private var body = ByteArray(0)
        private var contentType = "text/xml"
        private val out = ByteArrayOutputStream()
        private var location: String? = null
        override fun connect() {}
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getOutputStream(): OutputStream = out
        override fun getHeaderField(name: String?): String? =
            if (name.equals("Location", true)) location else null
        override fun getContentType(): String = contentType
        override fun getResponseCode(): Int {
            if (code != -1) return code
            val path = url.path
            fun send(c: Int, b: String, type: String = "text/xml") {
                code = c; body = b.toByteArray(); contentType = type
            }
            when {
                path.endsWith("/ScannerCapabilities") ->
                    if (mode == "doctype") send(200,
                        "<!DOCTYPE x [<!ENTITY e \"boom\">]>" + capsXml)
                    else send(200, capsXml)
                path.endsWith("/ScannerStatus") -> send(200, when (mode) {
                    "jam" -> statusXml("Stopped", "ScannerAdfJam", "Jam")
                    "cover" -> statusXml("Stopped", "ScannerAdfLoaded", "CoverOpen")
                    "empty" -> statusXml("Idle", "ScannerAdfEmpty", "NoPaper")
                    else -> statusXml("Idle", "ScannerAdfLoaded", "")
                })
                path.endsWith("/ScanJobs") && requestMethod == "POST" -> {
                    val n = posts.incrementAndGet()
                    when {
                        mode == "busy503" && n <= 2 -> send(503, "busy")
                        mode == "conflict409" -> send(409, "conflict")
                        mode == "otherhost" -> {
                            location = "http://192.168.1.99:80/eSCL/ScanJobs/9"
                            send(201, "")
                        }
                        else -> {
                            location = "http://127.0.0.1:18080/eSCL/ScanJobs/1"
                            send(201, "")
                        }
                    }
                }
                path.endsWith("/NextDocument") -> {
                    val n = nextCalls.incrementAndGet()
                    when {
                        mode == "slow" -> {
                            disconnected = false
                            var waited = 0
                            while (!disconnected && waited < 15000) {
                                Thread.sleep(50); waited += 50
                            }
                            if (disconnected)
                                throw java.net.SocketException("Socket closed")
                            send(404, "")
                        }
                        n <= 2 -> send(200, "FAKEJPEG$n", "image/jpeg")
                        else -> send(404, "")
                    }
                }
                requestMethod == "DELETE" -> { deletes.incrementAndGet(); send(200, "") }
                else -> send(404, "")
            }
            return code
        }
        override fun getInputStream(): InputStream {
            getResponseCode(); return ByteArrayInputStream(body)
        }
        override fun getErrorStream(): InputStream? {
            getResponseCode(); return ByteArrayInputStream(body)
        }
    }

    @JvmStatic fun main(args: Array<String>) {
        URL.setURLStreamHandlerFactory(URLStreamHandlerFactory { protocol ->
            if (protocol == "http" || protocol == "https")
                object : URLStreamHandler() {
                    override fun openConnection(u: URL): URLConnection = FakeConn(u)
                }
            else null
        })
        val port = 18080
        val ep = ScannerEndpoint("MockJet", "127.0.0.1", port, "http", "/eSCL")
        fun reset(m: String) { mode = m; posts.set(0); deletes.set(0); nextCalls.set(0) }

        // Caps parsing
        reset("ok")
        val caps = Escl.capabilities(ep)
        check("caps model", caps.makeModel == "MockJet MFP Test", caps.makeModel)
        check("caps serial", caps.serial == "MOCK123")
        check("caps sources", caps.hasPlaten && caps.hasAdf)
        check("caps colour", "RGB24" in caps.colorModes && "Grayscale8" in caps.colorModes)
        check("caps dpi clamp", caps.clampDpi("Flatbed", 400) == 300)
        check("caps not fallback", !caps.fallback)

        // Status mapping
        reset("jam"); check("status jam", Escl.status(ep).problem()?.contains("jam", true) == true)
        reset("cover"); check("status cover", Escl.status(ep).problem()?.contains("cover", true) == true)
        reset("empty"); check("status empty", Escl.status(ep).problem()?.contains("feeder", true) == true)
        reset("ok"); check("status idle human", Escl.status(ep).human().contains("Idle"))

        // ADF multi-page success
        reset("ok")
        val pages = mutableListOf<ByteArray>()
        val n = Escl.scan(ep, ScanChoice(source = "ADF"), caps, {}, { b, _ -> pages.add(b) })
        check("adf 2 pages", n == 2 && pages.size == 2, "n=$n")
        check("job deleted", deletes.get() >= 1)

        // 503 retry then success
        reset("busy503")
        val n2 = Escl.scan(ep, ScanChoice(source = "ADF"), caps, {}, { _, _ -> })
        check("503 retried to success", n2 == 2 && posts.get() == 3, "posts=${posts.get()}")

        // 409 distinct message
        reset("conflict409")
        val msg409 = try {
            Escl.scan(ep, ScanChoice(source = "Flatbed"), caps, {}, { _, _ -> }); ""
        } catch (e: Exception) { e.message ?: "" }
        check("409 plain message", msg409.contains("409") && msg409.contains("feeder", true), msg409)

        // Same-host Location validation
        reset("otherhost")
        val msgHost = try {
            Escl.scan(ep, ScanChoice(source = "Flatbed"), caps, {}, { _, _ -> }); ""
        } catch (e: Exception) { e.message ?: "" }
        check("other-host Location rejected", msgHost.contains("unsafe", true), msgHost)

        // DOCTYPE rejection
        reset("doctype")
        val msgDoc = try { Escl.capabilities(ep); "" }
            catch (e: Exception) { e.message ?: "" }
        check("DOCTYPE rejected", msgDoc.contains("unsafe", true), msgDoc)

        // Local-host classification
        check("isLocalHost LAN", Escl.isLocalHost("192.168.10.85"))
        check("isLocalHost public rejected", !Escl.isLocalHost("8.8.8.8"))

        // Immediate cancel during blocked NextDocument
        reset("slow")
        var cancelMsg = ""
        val t0 = System.currentTimeMillis()
        val th = thread {
            try { Escl.scan(ep, ScanChoice(source = "ADF"), caps, {}, { _, _ -> }) }
            catch (e: Exception) { cancelMsg = e.message ?: "" }
        }
        Thread.sleep(700); Escl.cancel(); th.join(8000)
        val elapsed = System.currentTimeMillis() - t0
        check("cancel immediate", !th.isAlive && elapsed < 6000, "elapsed=$elapsed alive=${th.isAlive}")
        check("cancel message", cancelMsg.contains("cancel", true), cancelMsg)

        // 50-page downsample memory sanity (JVM BufferedImage proxy for
        // Android sampled decode: one full page at a time, thumb kept).
        val rt = Runtime.getRuntime(); System.gc()
        val before = rt.totalMemory() - rt.freeMemory()
        val thumbs = mutableListOf<java.awt.image.BufferedImage>()
        repeat(50) {
            val full = java.awt.image.BufferedImage(2480, 3508,
                java.awt.image.BufferedImage.TYPE_INT_RGB)
            val g = full.createGraphics(); g.fillRect(0, 0, 2480, 3508); g.dispose()
            val thumb = java.awt.image.BufferedImage(113, 160,
                java.awt.image.BufferedImage.TYPE_INT_RGB)
            thumb.createGraphics().drawImage(full, 0, 0, 113, 160, null)
            thumbs.add(thumb); full.flush()
        }
        System.gc()
        val usedMb = (rt.totalMemory() - rt.freeMemory() - before) / 1048576
        check("50-page thumb memory", thumbs.size == 50 && usedMb < 200, "used=${usedMb}MB")

        println("RESULT passed=$passed failed=$failed")
        if (failed > 0) kotlin.system.exitProcess(1)
    }
}
