package com.vortex.erp.web

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.vortex.erp.BuildConfig
import com.vortex.erp.VortexApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Única Activity de la app: aloja la interfaz HTML5 (assets/www/index.html) en un WebView.
 * Toda la lógica de negocio sigue en Kotlin (Room, Firebase, IA) y se expone a JavaScript
 * mediante [BridgeRouter] a través del objeto `AndroidBridge`.
 */
class WebAppActivity : AppCompatActivity() {
    lateinit var webView: WebView
        private set
    private lateinit var router: BridgeRouter

    /** Solo la interfaz empaquetada en la APK puede usar el puente. */
    @Volatile private var trustedPage = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        router = BridgeRouter(application as VortexApp)

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#FFFFFF"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true            // localStorage / sessionStorage (HTML5)
            settings.allowFileAccess = false             // android_asset sigue accesible
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.setSupportZoom(false)
            settings.textZoom = 100
            addJavascriptInterface(JsBridge(), "AndroidBridge")
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    trustedPage = url.startsWith(START_URL_PREFIX)
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (url.startsWith(START_URL_PREFIX)) return false
                    // Cualquier enlace externo se abre fuera de la app, nunca dentro del WebView con el puente.
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    }
                    return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    if (BuildConfig.DEBUG) Log.d(TAG, "JS ${m.messageLevel()}: ${m.message()} (${m.sourceId()}:${m.lineNumber()})")
                    return true
                }
            }
        }
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        setContentView(webView)

        if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
            webView.loadUrl(START_URL)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // La interfaz HTML5 decide: cerrar diálogo, regresar de pantalla o salir.
                webView.evaluateJavascript("window.Vortex ? Vortex.handleBack() : false") { r ->
                    if (r != "true") { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
                }
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        webView.evaluateJavascript("window.Vortex && Vortex.onResume && Vortex.onResume()", null)
    }

    override fun onPause() { webView.onPause(); super.onPause() }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.removeJavascriptInterface("AndroidBridge")
            webView.destroy()
        }
        super.onDestroy()
    }

    /** Ejecuta un método del router y responde a la promesa de JavaScript. Visible para pruebas. */
    fun dispatch(callId: String, method: String, args: String?) {
        lifecycleScope.launch {
            val (ok, payload) = withContext(Dispatchers.IO) {
                try {
                    true to router.gson.toJson(router.handle(method, args))
                } catch (e: BridgeException) {
                    false to (e.message ?: "Error")
                } catch (e: Exception) {
                    Log.e(TAG, "Error en $method", e)
                    false to "Ocurrió un error inesperado: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            // Se envía como cadena JSON escapada: el contenido nunca se ejecuta como código.
            val js = "Vortex.__resolve(${JSONObject.quote(callId)}, $ok, ${JSONObject.quote(payload)})"
            if (!isDestroyed) webView.evaluateJavascript(js, null)
        }
    }

    private inner class JsBridge {
        @JavascriptInterface
        fun call(callId: String, method: String, args: String?) {
            if (!trustedPage) return
            runOnUiThread { dispatch(callId, method, args) }
        }

        @JavascriptInterface
        fun share(subject: String, text: String) {
            if (!trustedPage) return
            runOnUiThread {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_TEXT, text)
                }, "Compartir ticket"))
            }
        }
    }

    companion object {
        private const val TAG = "VortexWeb"
        const val START_URL_PREFIX = "file:///android_asset/www/"
        const val START_URL = START_URL_PREFIX + "index.html"
    }
}
