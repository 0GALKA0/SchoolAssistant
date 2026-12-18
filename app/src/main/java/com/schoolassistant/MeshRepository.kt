package com.schoolassistant

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeFormatter

object MeshRepository {
    private const val API = "https://api.myschool.mosreg.ru/"

    suspend fun syncHomework(context: Context, date: LocalDate = LocalDate.now()): String =
        withContext(Dispatchers.IO) {
            val token = TokenVault.read(context)?.access ?: error("Сначала подключи МЭШ через Госуслуги")
            val profileResponse = request("family/mobile/v1/profile", token)
            check(profileResponse.first in 200..299) {
                if (profileResponse.first == 401) "Сессия Госуслуг истекла. Подключи МЭШ заново."
                else "Портал «Моя школа» не принял сессию (HTTP ${profileResponse.first})."
            }
            val profileJson = JSONObject(profileResponse.second)
            val profile = profileJson.optJSONObject("profile")
                ?: profileJson.optJSONObject("payload")?.optJSONObject("profile")
                ?: profileJson.optJSONObject("data")
                ?: profileJson
            val studentId = findStudentId(profileJson)
            check(studentId > 0L) { "В профиле не найден ID ученика. Проверь, что в Госуслугах привязан ученик и школа." }

            val path = "family/mobile/v1/homeworks?student_id=$studentId&from=$date&to=$date&sort_column=date&sort_direction=asc"
            val homeworkResponse = request(path, token)
            check(homeworkResponse.first in 200..299) {
                if (homeworkResponse.first == 401) "Сессия истекла. Переподключи Госуслуги."
                else "Не удалось получить домашние задания (HTTP ${homeworkResponse.first})."
            }

            val root = JSONObject(homeworkResponse.second)
            val payload = root.optJSONArray("payload")
                ?: root.optJSONObject("payload")?.optJSONArray("homeworks")
                ?: root.optJSONArray("homeworks")
                ?: root.optJSONArray("items")
                ?: error("Портал вернул неизвестный формат домашних заданий")
            val lines = buildList {
                for (i in 0 until payload.length()) {
                    val item = payload.optJSONObject(i) ?: continue
                    val subject = item.optString("subject_name")
                        .ifBlank { item.optJSONObject("subject")?.optString("name").orEmpty() }
                        .ifBlank { "Предмет" }
                    val task = item.optString("homework")
                        .ifBlank { item.optString("description") }
                        .ifBlank { item.optString("text") }
                    val taskDate = item.optString("date").take(10)
                    if (task.isNotBlank() && (taskDate.isBlank() || taskDate == date.toString())) {
                        add("$subject: $task")
                    }
                }
            }
            val displayDate = date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
            val result = if (lines.isEmpty()) "На $displayDate заданий нет"
                else lines.joinToString("\n") { "• $it" }
            ScheduleStore.setHomework(context, result, date)
            result
        }

    private fun findStudentId(json: JSONObject): Long {
        val keys = listOf("student_id", "studentId", "person_id", "personId", "id")
        fun scan(value: JSONObject, depth: Int): Long {
            if (depth > 4) return 0L
            for (key in keys) {
                val id = value.optLong(key, 0L)
                if (id > 0L) return id
            }
            val nestedKeys = listOf("profile", "payload", "data", "student", "person", "user")
            for (key in nestedKeys) {
                val nested = value.optJSONObject(key) ?: continue
                val found = scan(nested, depth + 1)
                if (found > 0L) return found
            }
            return 0L
        }
        return scan(json, 0)
    }

    private fun request(path: String, token: String): Pair<Int, String> {
        val connection = (URL(API + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("auth-token", token)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("X-Mes-Subsystem", "familymp")
            setRequestProperty("Client-Type", "diary-mobile")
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
}
