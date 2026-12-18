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
import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import org.json.JSONObject

class MeshLoginActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var browser: WebView
    private val expectedState = UUID.randomUUID().toString()
    private var exchanging = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Подключение МЭШ"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 27, 53))
            setPadding(12, 12, 12, 12)
        }
        status = TextView(this).apply {
            text = "Войди через Госуслуги на официальной странице «Моя школа». Не вводи пароль в само приложение."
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
                    status.text = "Открыта авторизация Московской области…"
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url?.startsWith("https://myschool.mosreg.ru") == true ||
                        url?.startsWith("https://authedu.mosreg.ru") == true) {
                        status.text = "Если портал просит войти, выбери «Госуслуги» и заверши авторизацию."
                    }
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return true
                    if (uri.scheme == "dnevnik-mes" && uri.host == "authRegionRedirect") {
                        handleCallback(uri)
                        return true
                    }
                    return uri.scheme != "https" && uri.scheme != "http"
                }

                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return true
                    if (uri.scheme == "dnevnik-mes" && uri.host == "authRegionRedirect") {
                        handleCallback(uri)
                        return true
                    }
                    return uri.scheme != "https" && uri.scheme != "http"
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

        val redirect = URLEncoder.encode("dnevnik-mes://authRegionRedirect", "UTF-8")
        val state = URLEncoder.encode(expectedState, "UTF-8")
        browser.loadUrl("https://authedu.mosreg.ru/v3/auth/esia/login?redirect_url=$redirect&state=$state")
    }

    private fun handleCallback(uri: Uri) {
        if (exchanging) return
        exchanging = true
        val code = uri.getQueryParameter("code").orEmpty()
        val state = uri.getQueryParameter("state").orEmpty()
        if (code.isBlank() || state != expectedState) {
            exchanging = false
            status.text = "Не удалось подтвердить возврат после Госуслуг. Закрой окно и попробуй ещё раз."
            return
        }
        status.text = "Госуслуги подтвердили вход. Получаю сессию «Моей школы»…"
        Thread {
            try {
                val address = "https://authedu.mosreg.ru/v3/auth/token?code=" +
                    URLEncoder.encode(code, "UTF-8") + "&state=" + URLEncoder.encode(state, "UTF-8")
                val connection = (URL(address).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15000
                    readTimeout = 20000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Referer", "https://myschool.mosreg.ru/")
                }
                val response = try {
                    val statusCode = connection.responseCode
                    val stream = if (statusCode in 200..299) connection.inputStream else connection.errorStream
                    val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    check(statusCode in 200..299) { "Портал не выдал токен (HTTP $statusCode)" }
                    body
                } finally {
                    connection.disconnect()
                }
                val json = JSONObject(response)
                val token = json.optString("token").ifBlank { json.optString("access_token") }
                check(token.isNotBlank()) { "В ответе портала нет токена доступа" }
                TokenVault.save(this, token, "")
                runOnUiThread {
                    status.text = "Вход подтверждён. Проверяю профиль ученика…"
                    setResult(RESULT_OK)
                    finish()
                }
            } catch (error: Exception) {
                runOnUiThread {
                    exchanging = false
                    status.text = "Не удалось завершить подключение: ${error.message ?: "ошибка обмена токена"}. Попробуй войти ещё раз."
                }
            }
        }.start()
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
