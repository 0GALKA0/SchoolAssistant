package com.schoolassistant

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.net.Uri

/**
 * Login stays inside the app. The official MySchool portal performs the ESIA
 * flow; the app only captures its own API bearer header after the portal has
 * completed login. Passwords and one-time codes are never read by this app.
 */
class MeshLoginActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var webView: WebView
    private var connected = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Подключение МЭШ"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(12, 25, 47))
            setPadding(12, 12, 12, 12)
        }
        status = TextView(this).apply {
            text = "Войди на официальном портале «Моя школа» через Госуслуги. Пароль и коды вводи только на странице Госуслуг."
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(8, 8, 8, 12)
        }
        val progress = ProgressBar(this).apply { isIndeterminate = true }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))
        root.addView(progress, LinearLayout.LayoutParams(-1, 5))
        webView = WebView(this)
        root.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(Button(this).apply {
            text = "Закрыть"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.javaScriptCanOpenWindowsAutomatically = true
        webView.settings.setSupportMultipleWindows(true)
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val uri = request?.url ?: return null
                if (uri.host.equals("authedu.mosreg.ru", true) && uri.path.orEmpty().startsWith("/api/")) {
                    val headers = request.requestHeaders
                    val token = headers.entries.firstOrNull {
                        it.key.equals("auth-token", true) || it.key.equals("authorization", true)
                    }?.value.orEmpty().removePrefix("Bearer ").trim()
                    val profileId = headers.entries.firstOrNull { it.key.equals("profile-id", true) }?.value.orEmpty()
                    if (token.isNotBlank() && !connected) {
                        connected = true
                        TokenVault.save(this@MeshLoginActivity, token, profileId = profileId)
                        runOnUiThread {
                            status.text = "Сессия МЭШ получена. Подключение завершено."
                            setResult(RESULT_OK)
                            finish()
                        }
                    }
                }
                return null
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (!connected) status.text =
                    "Открылся портал «Моя школа». Заверши вход через Госуслуги и дождись возврата в дневник."
            }
        }
        webView.loadUrl("https://authedu.mosreg.ru/50/")
    }

    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.destroy()
        }
        super.onDestroy()
    }
}