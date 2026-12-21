package io.github.saladin.golfphone

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable

/** The golf web app in a WebView, plus a bridge that hands the pin and green to the watch. */
class PhoneActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var geoOrigin: String? = null
    private var geoCallback: GeolocationPermissions.Callback? = null
    private var lastBack = 0L

    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        geoCallback?.invoke(geoOrigin, res.values.any { it }, false)
        geoCallback = null
    }

    private fun hasLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.parseColor("#0B2A20")
        web = WebView(this)
        setContentView(web)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            setGeolocationEnabled(true)
        }
        web.addJavascriptInterface(Bridge(), "GolfBridge")
        web.webChromeClient = object : WebChromeClient() {
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                if (hasLocation()) callback.invoke(origin, true, false)
                else {
                    geoOrigin = origin; geoCallback = callback
                    askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == "saladin6200-create.github.io") return false
                startActivity(Intent(Intent.ACTION_VIEW, url))
                return true
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // first let the page close a panel, leave hole setup, drop the pin...
                web.evaluateJavascript("(window.golfBack && window.golfBack()) ? '1' : '0'") { r ->
                    if (r != null && r.contains("1")) return@evaluateJavascript
                    if (web.canGoBack()) { web.goBack(); return@evaluateJavascript }
                    val now = System.currentTimeMillis()
                    if (now - lastBack < 2000) finish()
                    else {
                        lastBack = now
                        Toast.makeText(this@PhoneActivity, "뒤로 버튼을 한 번 더 누르면 종료돼요", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })
        if (savedInstanceState != null) web.restoreState(savedInstanceState)
        else web.loadUrl(START_URL)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    inner class Bridge {
        /** called by the web page whenever the pin, green or hole changes */
        @JavascriptInterface
        fun send(json: String) {
            val req = PutDataMapRequest.create("/golf/state").apply {
                dataMap.putString("s", json)
                dataMap.putLong("ts", System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(this@PhoneActivity).putDataItem(req)
        }
    }

    companion object {
        const val START_URL = "https://saladin6200-create.github.io/golf/"
    }
}
