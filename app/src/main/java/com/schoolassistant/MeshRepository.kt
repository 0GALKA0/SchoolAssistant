package com.schoolassistant

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Read-only client for the MySchool (Moscow Region) family mobile API.
 * The user authenticates in the official ESIA flow; this app never asks for
 * a Gosuslugi password or stores it.
 */
object MeshRepository {
    private const val API = "https://authedu.mosreg.ru/api/"
    private const val SUBSYSTEM = "familymp"
    private val displayDate = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    suspend fun syncHomework(context: Context, date: LocalDate = LocalDate.now()): String =
        withContext(Dispatchers.IO) {
            val stored = TokenVault.read(context)
                ?: error("Сначала подключи МЭШ через Госуслуги.")
            var token = stored.access.removePrefix("Bearer ").trim()
            check(token.isNotBlank()) { "Сессия МЭШ пустая. Подключи Госуслуги заново." }

            fun authenticatedRequest(path: String): Pair<Int, String> {
                val first = request(path, token, stored.profileId)
                if (first.first != 401) return first
                val renewed = refreshToken(token) ?: return first
                token = renewed.removePrefix("Bearer ").trim()
                TokenVault.save(context, token, stored.refresh, stored.profileId)
                return request(path, token, stored.profileId)
            }

            val profileResponse = authenticatedRequest("family/mobile/v1/profile")
            check(profileResponse.first in 200..299) {
                apiError("профиль", profileResponse.first, profileResponse.second)
            }
            val profileJson = JSONObject(profileResponse.second)
            val children = profileJson.optJSONArray("children") ?: JSONArray()
            val childProfiles = (0 until children.length()).mapNotNull { children.optJSONObject(it) }
            // Parent account: select the child whose class is exactly 9Д.
            val student = childProfiles.firstOrNull {
                normalizeClass(it.optString("class_name")) == "9д"
            }
            // Student account: some portal profiles expose the student as "profile"
            // rather than in "children". Use it only when the role explicitly says student.
            val ownProfile = profileJson.optJSONObject("profile")
            val selectedStudent = student ?: ownProfile?.takeIf {
                it.optString("type").equals("student", ignoreCase = true)
            }
            if (selectedStudent == null) {
                val classes = childProfiles.map { it.optString("class_name") }
                    .filter { it.isNotBlank() }.distinct()
                error(
                    if (classes.isEmpty()) "В профиле МЭШ не найден ученик класса 9Д."
                    else "В аккаунте МЭШ не найден класс 9Д. Доступные классы: ${classes.joinToString()}."
                )
            }
            val studentId = selectedStudent.optLong("id", 0L)
            check(studentId > 0L) { "МЭШ не вернула ID ученика 9Д." }

            val query = "student_id=$studentId&from=$date&to=$date&sort_column=date&sort_direction=asc"
            val homeworkResponse = authenticatedRequest("family/mobile/v1/homeworks/short?$query")
            check(homeworkResponse.first in 200..299) {
                apiError("домашние задания", homeworkResponse.first, homeworkResponse.second)
            }

            val root = JSONObject(homeworkResponse.second)
            val payload = root.optJSONArray("payload")
                ?: root.optJSONObject("payload")?.optJSONArray("homeworks")
                ?: error("МЭШ вернула неизвестный формат домашних заданий.")
            val lines = buildList {
                for (i in 0 until payload.length()) {
                    val item = payload.optJSONObject(i) ?: continue
                    val taskDate = item.optString("date").take(10)
                    if (taskDate.isNotBlank() && taskDate != date.toString()) continue

                    val subject = item.optString("subject_name")
                        .ifBlank { item.optJSONObject("subject")?.optString("name").orEmpty() }
                        .ifBlank { "Предмет" }
                    val task = item.optString("description")
                        .ifBlank { item.optString("homework") }
                        .ifBlank { item.optString("text") }
                        .trim()
                    if (task.isNotBlank()) add("$subject: $task")
                }
            }.distinct()

            val shownDate = date.format(displayDate)
            val result = if (lines.isEmpty()) "На $shownDate заданий нет"
            else lines.joinToString("\n") { "• $it" }
            ScheduleStore.setHomework(context, result, date)
            result
        }

    private fun normalizeClass(value: String): String =
        value.lowercase().replace('ё', 'е').filter { it.isLetterOrDigit() }

    private fun refreshToken(currentToken: String): String? {
        val connection = (URL("https://authedu.mosreg.ru/v2/token/refresh").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 18000
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("Authorization", "Bearer ${currentToken.removePrefix("Bearer ").trim()}")
        }
        return try {
            val code = connection.responseCode
            if (code !in 200..299) return null
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
            if (body.isBlank()) return null
            val parsed = runCatching {
                val json = JSONObject(body)
                json.optString("token").ifBlank { json.optString("access_token") }
            }.getOrNull().orEmpty()
            (parsed.ifBlank { body.trim('"') }).takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun request(path: String, token: String, profileId: String = ""): Pair<Int, String> {
        val connection = (URL(API + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("auth-token", token)
            setRequestProperty("X-Mes-Subsystem", SUBSYSTEM)
            setRequestProperty("Client-Type", "diary-mobile")
            if (profileId.isNotBlank()) setRequestProperty("profile-id", profileId)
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

    private fun apiError(section: String, code: Int, body: String): String = when (code) {
        401 -> "Сессия МЭШ истекла или токен не принят. Нажми «Переподключить МЭШ» и войди через Госуслуги заново."
        403 -> "МЭШ отказала в доступе к разделу «$section» (403). Проверь права школьного профиля."
        else -> "Не удалось получить $section из МЭШ (HTTP $code). ${body.take(180)}"
    }
}
