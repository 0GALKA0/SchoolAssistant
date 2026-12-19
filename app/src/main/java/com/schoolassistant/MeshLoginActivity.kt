package com.schoolassistant

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import org.json.JSONObject

class MeshLoginActivity : Activity() {
    private lateinit var status: TextView
    private var expectedState: String = ""
    private var exchanging = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Вход в Мою школу"
        expectedState = getSharedPreferences("mesh_auth", MODE_PRIVATE)
            .getString("oauth_state", null) ?: UUID.randomUUID().toString()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(16, 27, 53))
            setPadding(24, 24, 24, 24)
        }
        status = TextView(this).apply {
            text = "Сейчас откроется Яндекс Браузер. На официальной странице выбери вход через Госуслуги. Пароль вводи только на сайте Госуслуг."
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(8, 8, 8, 24)
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))
        root.addView(Button(this).apply {
            text = "Открыть авторизацию в Яндекс Браузере"
            setOnClickListener { openYandexAuth() }
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(Button(this).apply {
            text = "Закрыть"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        val callback = intent?.data
        if (callback != null && callback.scheme == "dnevnik-mes") handleCallback(callback)
        else openYandexAuth()
    }

    private fun openYandexAuth() {
        expectedState = UUID.randomUUID().toString()
        getSharedPreferences("mesh_auth", MODE_PRIVATE).edit().putString("oauth_state", expectedState).apply()
        val redirect = URLEncoder.encode("dnevnik-mes://authRegionRedirect", "UTF-8")
        val state = URLEncoder.encode(expectedState, "UTF-8")
        val authUrl = "https://authedu.mosreg.ru/v3/auth/esia/login?redirect_url=$redirect&state=$state"
        val yandexIntent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply { setPackage("com.yandex.browser") }
        try {
            startActivity(yandexIntent)
            status.text = "Авторизация открыта в Яндекс Браузере. Заверши вход через Госуслуги — после возврата сюда приложение подключится автоматически."
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)), "Открой через Яндекс Браузер"))
                status.text = "Яндекс Браузер не найден. Выбери его в списке браузеров."
            } catch (error: Exception) {
                status.text = "Не удалось открыть браузер: ${error.message ?: "проверь, установлен ли Яндекс Браузер"}"
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.let { handleCallback(it) }
    }

    private fun handleCallback(uri: Uri) {
        if (exchanging) return
        exchanging = true
        val code = uri.getQueryParameter("code").orEmpty()
        val state = uri.getQueryParameter("state").orEmpty()
        if (code.isBlank() || state != expectedState) {
            exchanging = false
            status.text = "Возврат после Госуслуг не подтверждён. Нажми кнопку и повтори вход."
            return
        }
        status.text = "Госуслуги подтвердили вход. Получаю сессию «Моей школы»…"
        Thread {
            try {
                val address = "https://authedu.mosreg.ru/v3/auth/token?code=" + URLEncoder.encode(code, "UTF-8") + "&state=" + URLEncoder.encode(state, "UTF-8")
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
                } finally { connection.disconnect() }
                val json = JSONObject(response)
                val token = json.optString("token").ifBlank { json.optString("access_token") }
                val refresh = json.optString("refresh_token")
                check(token.isNotBlank()) { "В ответе портала нет токена доступа" }
                TokenVault.save(this, token, refresh)
                getSharedPreferences("mesh_auth", MODE_PRIVATE).edit().remove("oauth_state").apply()
                runOnUiThread { setResult(RESULT_OK); finish() }
            } catch (error: Exception) {
                runOnUiThread {
                    exchanging = false
                    status.text = "Не удалось завершить подключение: ${error.message ?: "ошибка обмена токена"}. Попробуй войти ещё раз."
                }
            }
        }.start()
    }
}