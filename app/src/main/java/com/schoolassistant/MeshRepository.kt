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
            val token = stored.access.removePrefix("Bearer ").trim()
            check(token.isNotBlank()) { "Сессия МЭШ пустая. Подключи Госуслуги заново." }

            val profileResponse = request("family/mobile/v1/profile", token)
            check(profileResponse.first in 200..299) {
                apiError("профиль", profileResponse.first, profileResponse.second)
            }
            val profileJson = JSONObject(profileResponse.second)
            val children = profileJson.optJSONArray("children") ?: JSONArray()
            check(children.length() > 0) {
                "МЭШ не вернула список учеников. Проверь, что в аккаунте Госуслуг есть доступ к школьному профилю."
            }

            // Never silently select a sibling or a parent profile: the requested
            // student is specifically class 9Д.
            val student = (0 until children.length())
                .mapNotNull { children.optJSONObject(it) }
                .firstOrNull { normalizeClass(it.optString("class_name")) == "9д" }
                ?: run {
                    val classes = (0 until children.length())
                        .mapNotNull { children.optJSONObject(it)?.optString("class_name") }
                        .filter { it.isNotBlank() }
                        .distinct()
                    error(
                        if (classes.isEmpty()) "В профиле МЭШ не найден класс ученика."
                        else "В аккаунте МЭШ не найден класс 9Д. Доступные классы: ${classes.joinToString()}."
                    )
                }
            val studentId = student.optLong("id", 0L)
            check(studentId > 0L) { "МЭШ не вернула ID ученика 9Д." }

            val query = "student_id=$studentId&from=$date&to=$date&sort_column=date&sort_direction=asc"
            val homeworkResponse = request("family/mobile/v1/homeworks/short?$query", token)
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
        value.lowercase().replace('ё', 'е').replace(Regex("[\\s\\"'«»]"), "")

    private fun request(path: String, token: String): Pair<Int, String> {
        val connection = (URL(API + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 25000
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("auth-token", token)
            setRequestProperty("X-Mes-Subsystem", SUBSYSTEM)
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

    private fun apiError(section: String, code: Int, body: String): String = when (code) {
        401 -> "Сессия МЭШ истекла или токен не принят. Нажми «Переподключить МЭШ» и войди через Госуслуги заново."
        403 -> "МЭШ отказала в доступе к разделу «$section» (403). Проверь права школьного профиля."
        else -> "Не удалось получить $section из МЭШ (HTTP $code). ${body.take(180)}"
    }
}
