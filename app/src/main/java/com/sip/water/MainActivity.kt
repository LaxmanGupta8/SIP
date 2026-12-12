package com.sip.water

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.Ndef
import android.nfc.tech.NdefFormatable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.webkit.WebViewAssetLoader
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private var ready = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.overScrollMode = View.OVER_SCROLL_NEVER
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest) =
                loader.shouldInterceptRequest(r.url)
            override fun onPageFinished(v: WebView, u: String) { ready = true; flush() }
        }
        web.addJavascriptInterface(Bridge(), "Android")
        setContentView(web)
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onResume() { super.onResume(); flush() }
    override fun onPause() { super.onPause(); disarm() }

    // Water logged by silent tag taps is handed to the page here
    private fun flush() {
        if (!ready) return
        val p = getSharedPreferences("sip", MODE_PRIVATE)
        val s = p.getString("pending", "") ?: ""
        if (s.isEmpty()) return
        p.edit().remove("pending").apply()
        web.evaluateJavascript("window.addPending&&window.addPending('$s')", null)
    }

    private fun js(code: String) = runOnUiThread { web.evaluateJavascript(code, null) }
    private fun disarm() { NfcAdapter.getDefaultAdapter(this)?.disableReaderMode(this) }

    private fun arm(write: Boolean, ml: Int) {
        val nfc = NfcAdapter.getDefaultAdapter(this)
        if (nfc == null) { js("window.nfcMsg('This phone has no NFC.')"); return }
        if (!nfc.isEnabled) {
            js("window.nfcMsg('NFC is off. Turn it on, come back, and try again.')")
            startActivity(Intent(Settings.ACTION_NFC_SETTINGS)); return
        }
        nfc.enableReaderMode(this, NfcAdapter.ReaderCallback { tag ->
            if (write) {
                val err = writeTag(tag, ml)
                js(if (err == null) "window.nfcMsg('Done! This tag now adds $ml ml per tap.')"
                   else "window.nfcMsg('Write failed: ${err.replace("'", "")}')")
            } else js("window.nfcRead('${readMl(tag)}')")
            runOnUiThread { disarm() }
        }, NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V, null)
    }

    private fun writeTag(tag: Tag, ml: Int): String? {
        val msg = NdefMessage(arrayOf(NdefRecord.createUri("sip://log/$ml")))
        return try {
            val ndef = Ndef.get(tag)
            if (ndef != null) {
                ndef.connect()
                val err = when {
                    !ndef.isWritable -> "tag is read-only"
                    ndef.maxSize < msg.byteArrayLength -> "tag is too small"
                    else -> { ndef.writeNdefMessage(msg); null }
                }
                ndef.close(); err
            } else {
                val f = NdefFormatable.get(tag) ?: return "tag not supported"
                f.connect(); f.format(msg); f.close(); null
            }
        } catch (e: Exception) { e.message ?: "unknown error" }
    }

    private fun readMl(tag: Tag): String {
        val msg = try { Ndef.get(tag)?.let { it.connect(); val m = it.ndefMessage; it.close(); m } } catch (e: Exception) { null }
            ?: return ""
        for (r in msg.records) {
            val u = r.toUri() ?: continue
            val n = u.lastPathSegment?.toIntOrNull() ?: u.fragment?.removePrefix("log-")?.toIntOrNull()
            if (n != null) return n.toString()
        }
        return ""
    }

    inner class Bridge {
        @JavascriptInterface fun writeTag(ml: Int) { runOnUiThread { arm(true, ml) } }
        @JavascriptInterface fun readTag() { runOnUiThread { arm(false, 0) } }
        @JavascriptInterface fun cancel() { runOnUiThread { disarm() } }
        @JavascriptInterface fun setToday(day: String, total: Int, goal: Int) {
            getSharedPreferences("sip", MODE_PRIVATE).edit().putString("day", day).putInt("tot", total).putInt("goal", goal).apply()
        }
        @JavascriptInterface fun setReminder(on: Boolean, from: Int, to: Int) {
            getSharedPreferences("sip", MODE_PRIVATE).edit().putBoolean("rem_on", on).putInt("rem_from", from).putInt("rem_to", to).apply()
            val wm = WorkManager.getInstance(applicationContext)
            if (on) {
                wm.enqueueUniquePeriodicWork("sip_rem", ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<ReminderWorker>(15, TimeUnit.MINUTES).build())
                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    runOnUiThread { ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }
            } else wm.cancelUniqueWork("sip_rem")
        }
        @JavascriptInterface fun setBars(c: String) {
            runOnUiThread {
                try {
                    val col = Color.parseColor(c)
                    window.statusBarColor = col; window.navigationBarColor = col
                    val light = Color.luminance(col) > 0.5f
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = light; isAppearanceLightNavigationBars = light
                    }
                } catch (e: Exception) { }
            }
        }
    }
}
