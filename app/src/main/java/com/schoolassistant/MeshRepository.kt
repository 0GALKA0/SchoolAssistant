package com.schoolassistant

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

object MeshRepository {
    suspend fun syncHomework(context: Context, date: LocalDate = LocalDate.now()): String = withContext(Dispatchers.IO) {
        var tokens = TokenVault.read(context) ?: error("Сначала подключи МЭШ")
        var profileResponse = request(
            "GET",
            "https://school.mos.ru/api/family/web/v1/profile",
            tokens.access
        )
        if (profileResponse.first == 401) {
            tokens = refresh(tokens.refresh, context)
            profileResponse = request(
                "GET",
                "https://school.mos.ru/api/family/web/v1/profile",
                tokens.access
            )
        }
        check(profileResponse.first in 200..299) {
            "МЭШ не приняла авторизацию (HTTP ${profileResponse.first}). Подключи аккаунт заново."
        }
        val profileJson = JSONObject(profileResponse.second)
        val profile = profileJson.optJSONObject("profile")
            ?: profileJson.optJSONObject("payload")?.optJSONObject("profile")
            ?: error("МЭШ вернула неизвестный формат профиля")
        val studentId = profile.optLong("id", 0L)
        check(studentId > 0L) { "Не удалось определить профиль ученика в МЭШ" }

        val url = "https://school.mos.ru/api/family/web/v1/homeworks?from=$date&to=$date&student_id=$studentId"
        var homeworkResponse = request("GET", url, tokens.access)
        if (homeworkResponse.first == 401) {
            tokens = refresh(tokens.refresh, context)
            homeworkResponse = request("GET", url, tokens.access)
        }
        check(homeworkResponse.first in 200..299) {
            "Не удалось загрузить домашние задания (HTTP ${homeworkResponse.first})"
        }

        val payload = JSONObject(homeworkResponse.second).optJSONArray("payload")
            ?: error("МЭШ вернула список заданий в неизвестном формате")
        val lines = buildList {
            for (i in 0 until payload.length()) {
                val item = payload.optJSONObject(i) ?: continue
                val subject = item.optString("subject_name", "Предмет")
                val task = item.optString("homework").ifBlank {
                    item.optString("description")
                }
                val taskDate = item.optString("date").take(10)
                if (task.isNotBlank() && (taskDate.isBlank() || taskDate == date.toString())) {
                    add("$subject: $task")
                }
            }
        }
        val displayDate = date.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"))
        val result = if (lines.isEmpty()) {
            "На $displayDate заданий нет"
        } else {
            lines.joinToString("\n") { "• $it" }
        }
        ScheduleStore.setHomework(context, result, date)
        result
    }

    private fun request(method: String, address: String, access: String): Pair<Int, String> {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("Authorization", "Bearer $access")
            setRequestProperty("Cookie", "aupd_token=$access")
            setRequestProperty("X-mes-subsystem", "familyweb")
        }
        return try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to body
        } finally {
            connection.disconnect()
        }
    }

    private fun refresh(refreshToken: String, context: Context): TokenVault.Tokens {
        val connection = (URL("https://school.mos.ru/v3/token/refresh").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Origin", "https://school.mos.ru")
            setRequestProperty("Referer", "https://school.mos.ru/diary/schedules/day")
            setRequestProperty("Cookie", "aupd_refresh_token=$refreshToken")
        }
        val body = try {
            connection.outputStream.use { it.write(ByteArray(0)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            check(code in 200..299) { "Не удалось обновить сессию МЭШ (HTTP $code)" }
            text
        } finally {
            connection.disconnect()
        }
        val json = JSONObject(body)
        val access = json.optString("access_token")
        val refresh = json.optString("refresh_token")
        check(access.isNotBlank() && refresh.isNotBlank()) { "МЭШ не вернула новую пару токенов" }
        TokenVault.save(context, access, refresh)
        return TokenVault.Tokens(access, refresh)
    }
}
