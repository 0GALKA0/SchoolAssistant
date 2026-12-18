package com.schoolassistant

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.graphics.Color
import android.view.Gravity
import android.view.View

class MeshLoginActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var browser: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Подключение МЭШ"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 27, 53))
            setPadding(12, 12, 12, 12)
        }
        status = TextView(this).apply {
            text = "Войди через официальный портал school.mos.ru. Приложение не просит сообщать пароль в чате."
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(8, 8, 8, 12)
        }
        browser = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.safeBrowsingEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    status.text = "Ожидаю завершения входа через Mos ID…"
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url?.startsWith("https://school.mos.ru") == true) {
                        captureSession(url)
                    }
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val scheme = request?.url?.scheme ?: return true
                    return scheme != "https" && scheme != "http"
                }
            }
            webChromeClient = WebChromeClient()
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(browser, true)

        root.addView(status, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        root.addView(browser, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        root.addView(Button(this).apply {
            text = "Закрыть"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        setContentView(root)
        browser.loadUrl("https://school.mos.ru/v3/auth/sudir/login")
    }

    private fun captureSession(url: String) {
        CookieManager.getInstance().flush()
        val cookieText = CookieManager.getInstance().getCookie("https://school.mos.ru") ?: ""
        val cookies = cookieText.split(";").mapNotNull { part ->
            val index = part.indexOf('=')
            if (index <= 0) null else part.substring(0, index).trim() to part.substring(index + 1).trim()
        }.toMap()
        val access = cookies["aupd_token"]
        val refresh = cookies["aupd_refresh_token"]
        if (!access.isNullOrBlank() && !refresh.isNullOrBlank()) {
            TokenVault.save(this, access, refresh)
            setResult(RESULT_OK)
            status.text = "МЭШ подключена. Токены сохранены в защищённом хранилище телефона."
            finish()
        } else if (url.contains("/diary") || url.contains("/callback")) {
            status.text = "Портал открылся, но сессия ещё не получена. Если вход завершён, попробуй обновить страницу."
        }
    }

    override fun onDestroy() {
        if (::browser.isInitialized) {
            browser.stopLoading()
            browser.loadUrl("about:blank")
            browser.removeAllViews()
            browser.destroy()
        }
        super.onDestroy()
    }
}
