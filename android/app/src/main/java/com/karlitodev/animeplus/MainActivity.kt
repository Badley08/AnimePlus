package com.karlitodev.animeplus

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import com.karlitodev.animeplus.bridge.*
import com.karlitodev.animeplus.server.LocalProxyServer
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.util.TreeMap
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private companion object {
        const val TAG = "AnimePlus"
        const val SERVER_PORT = 8888

        // Origine virtuelle HTTPS servie depuis les assets (remplace file:///android_asset)
        const val APP_HOST = "appassets.androidplatform.net"
        const val START_URL = "https://$APP_HOST/assets/www/index.html"

        const val ANIME_SAMA = "anime-sama.tv"
        const val VOIRANIME = "voiranime.be"

        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36"

        val ERROR_HTML = """
            <html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
            <body style="margin:0;height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;background:#070B16;color:#EAF0FF;font-family:sans-serif">
            <p>Erreur de chargement. Vérifie ta connexion.</p>
            <button onclick="location.href='$START_URL'" style="padding:10px 24px;border:0;border-radius:8px;background:#3B82F6;color:#fff;font-size:16px">Réessayer</button>
            </body></html>
        """.trimIndent()
    }

    private lateinit var root: FrameLayout
    private lateinit var webView: WebView
    private var localServer: LocalProxyServer? = null

    // Plein écran vidéo (bouton "plein écran" des lecteurs HTML5)
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val assetLoader by lazy {
        WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
    }

    // Client OkHttp dédié à l'interception transparente dans la WebView
    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Serveur local embarqué (127.0.0.1:8888) ; un port déjà pris ne doit pas faire crasher l'appli
        localServer = try {
            LocalProxyServer(this, SERVER_PORT).apply { start() }
        } catch (e: Exception) {
            Log.e(TAG, "Serveur local indisponible: ${e.message}")
            null
        }

        setupWindow()

        webView = WebView(this).apply { setBackgroundColor(Color.parseColor("#070B16")) }
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#070B16"))
            addView(
                webView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }
        setContentView(root)

        // Le clavier redimensionne la vue (ne fonctionne pas tout seul en plein écran)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(0, 0, 0, ime.bottom)
            insets
        }

        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        WebView.setWebContentsDebuggingEnabled(debuggable)

        setupWebView()
        setupBackNavigation()

        webView.loadUrl(START_URL)
    }

    private fun setupWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Les barres reviennent après une boîte de dialogue ou un retour d'appli
        if (hasFocus) hideSystemBars()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // Plus besoin d'accès fichier : les assets passent par WebViewAssetLoader
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            // Même User-Agent que OkHttp : le cookie cf_clearance de Cloudflare y est lié
            userAgentString = USER_AGENT
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        // Bridges JavaScript -> Kotlin
        webView.addJavascriptInterface(WebAppInterface(this, webView), "Android")
        webView.addJavascriptInterface(CompressionBridge(this, webView), "AndroidCompression")
        webView.addJavascriptInterface(DownloadBridge(this, webView), "AndroidDownload")
        webView.addJavascriptInterface(StorageBridge(this), "AndroidStorage")

        webView.webViewClient = object : WebViewClient() {

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                // 1. Fichiers de l'appli (assets)
                assetLoader.shouldInterceptRequest(request.url)?.let { return it }

                // 2. Sites protégés : seules les requêtes GET sont interceptées (un POST ou un
                //    preflight OPTIONS serait sinon transformé en GET et perdrait son corps)
                if (request.method == "GET") {
                    interceptWithOkHttp(request)?.let { return it }
                }
                return super.shouldInterceptRequest(view, request)
            }

            // Les bridges sont exposés à la page : toute navigation externe part dans le navigateur
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean {
                if (!request.isForMainFrame || request.url.host == APP_HOST) return false
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, request.url))
                } catch (_: ActivityNotFoundException) {
                }
                return true
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (request.isForMainFrame) {
                    // loadData casse sur les caractères comme '#' ; loadDataWithBaseURL non
                    view.loadDataWithBaseURL(null, ERROR_HTML, "text/html", "UTF-8", null)
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                Log.d(
                    "AnimePlus_WebView",
                    "[${msg.messageLevel()}] ${msg.message()} @ ${msg.sourceId()}:${msg.lineNumber()}"
                )
                return true
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                webView.visibility = View.GONE
                root.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }

            override fun onHideCustomView() = hideCustomView()
        }
    }

    private fun hideCustomView() {
        val view = customView ?: return
        root.removeView(view)
        customView = null
        webView.visibility = View.VISIBLE
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
    }

    private fun setupBackNavigation() {
        // Retour : ferme le plein écran vidéo, puis laisse le routeur Web décider, sinon quitte
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (customView != null) {
                    hideCustomView()
                    return
                }
                webView.evaluateJavascript(
                    "(function(){return window.onBackPressed ? window.onBackPressed() : false;})()"
                ) { handled ->
                    if (handled != "true") {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    private fun hostMatches(host: String?, domain: String) =
        host != null && (host == domain || host.endsWith(".$domain"))

    private fun headerOf(request: WebResourceRequest, name: String): String? =
        request.requestHeaders.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    /** Interception native via OkHttp (même principe qu'Aniyomi / Mihon). */
    private fun interceptWithOkHttp(request: WebResourceRequest): WebResourceResponse? {
        val uri = request.url
        val url = uri.toString()
        val isAnimeSama = hostMatches(uri.host, ANIME_SAMA)
        val isVoirAnime = hostMatches(uri.host, VOIRANIME)
        if (!isAnimeSama && !isVoirAnime) return null

        var response: Response? = null
        try {
            val cookieManager = CookieManager.getInstance()
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", headerOf(request, "Accept") ?: "*/*")

            headerOf(request, "Accept-Language")?.let { builder.header("Accept-Language", it) }
            // Indispensable pour la lecture vidéo et le seek
            headerOf(request, "Range")?.let { builder.header("Range", it) }
            // Cookies de la WebView (cf_clearance, session)
            cookieManager.getCookie(url)?.takeIf { it.isNotEmpty() }
                ?.let { builder.header("Cookie", it) }

            // Referer exact pour contourner la protection Cloudflare
            val referer = when {
                isVoirAnime -> "https://$VOIRANIME/"
                url.contains("episodes.js") -> url.substringBefore("episodes.js")
                else -> "https://$ANIME_SAMA/"
            }
            builder.header("Referer", referer)
            if (isAnimeSama && url.contains("/api/lien.php")) {
                builder.header("X-Requested-With", "XMLHttpRequest")
            }

            response = okHttpClient.newCall(builder.build()).execute()

            // Renvoie les cookies reçus à la WebView
            response.headers("Set-Cookie").forEach { cookieManager.setCookie(url, it) }

            // WebResourceResponse refuse les 3xx et les codes hors 100..599 : la WebView gère alors seule
            val code = response.code
            val body = response.body
            if (code in 300..399 || code !in 100..599 || body == null) {
                response.close()
                return null
            }

            val mimeType = (response.header("Content-Type") ?: "text/plain")
                .substringBefore(";").trim().ifEmpty { "text/plain" }
            val charset = body.contentType()?.charset()?.name() ?: "UTF-8"

            // Insensible à la casse pour ne pas dupliquer les en-têtes CORS ; Set-Cookie est déjà traité
            val headers = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
            response.headers.names()
                .filterNot { it.equals("Set-Cookie", ignoreCase = true) }
                .forEach { name -> headers[name] = response.headers.values(name).joinToString(", ") }
            headers["Access-Control-Allow-Origin"] = "*"
            headers["Access-Control-Allow-Headers"] = "*"

            // La WebView ferme elle-même le flux une fois la lecture terminée
            return WebResourceResponse(
                mimeType,
                charset,
                code,
                response.message.ifEmpty { "OK" },
                headers,
                body.byteStream()
            )
        } catch (e: Exception) {
            try { response?.close() } catch (_: Exception) {}
            Log.e("AnimePlus_Interceptor", "Erreur interception OkHttp: ${e.message}")
            return null
        }
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        localServer?.stop()
        localServer = null
        // Annule les requêtes en cours pour ne pas écrire dans une WebView détruite
        okHttpClient.dispatcher.cancelAll()
        webView.stopLoading()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.removeAllViews()
        webView.destroy()
        super.onDestroy()
    }
}