package com.schoolassistant

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Offline OCR + local AI timetable interpretation. No school data leaves the phone. */
object ScheduleAiAnalyzer {
    private const val MODEL_URL = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm"
    private const val EXPECTED_MODEL_BYTES = 613722264L
    private const val MODEL_FILE = "Qwen3-0.6B.litertlm"

    suspend fun analyze(context: Context, ocrText: String): List<Lesson> = withContext(Dispatchers.IO) {
        check(ocrText.isNotBlank()) { "На фотографии не удалось распознать текст." }
        val model = File(context.filesDir, MODEL_FILE)
        if (!model.exists() || model.length() != EXPECTED_MODEL_BYTES) downloadModel(context, model)

        var engine: Engine? = null
        var conversation: Conversation? = null
        try {
            val activeEngine = Engine(EngineConfig(
                modelPath = model.absolutePath,
                backend = Backend.CPU(),
                cacheDir = context.cacheDir.absolutePath
            ))
            engine = activeEngine
            activeEngine.initialize()
            val activeConversation = activeEngine.createConversation(ConversationConfig(
                systemInstruction = Contents.of(
                    "Ты — модуль распознавания школьного расписания. Работай строго по OCR, ничего не выдумывай. " +
                    "Нужны только уроки класса 9Д. Если вход начинается с OCR_9D_ROW, строка 9Д уже выделена: " +
                    "разбери её ячейки слева направо. Если вход начинается с OCR_FULL_TABLE, найди точную строку 9Д " +
                    "или 9 Д и извлеки только её. Предмет и кабинет разделяй. Не угадывай нечитаемые данные. " +
                    "Ответ всегда только JSON-массив объектов с полями subject и room, например " +
                    "[{\"subject\":\"Алгебра\",\"room\":\"210\"}]. Если 9Д не найден, верни []. Без Markdown."
                )
            ))
            conversation = activeConversation
            val prompt = """
                Разбери школьное расписание с фотографии.
                1. Нужен только класс 9Д.
                2. Уроки перечисли по порядку номеров уроков слева направо.
                3. Сохрани точные названия предметов и кабинетов.
                4. Не включай заголовки, дни недели, номера классов и пустые ячейки.
                5. Если OCR не позволяет уверенно прочитать предмет, не додумывай его.
                6. Верни только JSON-массив [{"subject":"...","room":"..."}].
                
                Результат OCR:
                $ocrText
            """.trimIndent()
            val response = StringBuilder()
            activeConversation.sendMessageAsync(prompt).collect { chunk -> response.append(chunk.toString()) }
            parseLessons(response.toString())
        } finally {
            runCatching { conversation?.close() }
            runCatching { engine?.close() }
        }
    }

    private fun parseLessons(raw: String): List<Lesson> {
        val firstArray = raw.indexOf('[')
        val lastArray = raw.lastIndexOf(']')
        val array = if (firstArray >= 0 && lastArray > firstArray) {
            JSONArray(raw.substring(firstArray, lastArray + 1))
        } else {
            val firstObject = raw.indexOf('{')
            val lastObject = raw.lastIndexOf('}')
            if (firstObject < 0 || lastObject <= firstObject) error("ИИ не вернул список уроков.")
            JSONObject(raw.substring(firstObject, lastObject + 1)).optJSONArray("lessons") ?: JSONArray()
        }
        val lessons = buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                var subject = item.optString("subject").trim()
                var room = item.optString("room").trim()
                if (subject.isBlank() || subject.equals("null", true)) continue
                if (room.equals("null", true) || room == "—") room = ""
                if (room.isBlank()) {
                    val split = Regex("""^(.+?)\s*(?:/|каб(?:инет)?\.?\s*)\s*(\d{2,4})$""", RegexOption.IGNORE_CASE).matchEntire(subject)
                    if (split != null) {
                        subject = split.groupValues[1].trim()
                        room = split.groupValues[2]
                    }
                }
                add(Lesson(subject, room))
            }
        }.distinctBy { it.subject.lowercase() to it.room }.take(12)
        check(lessons.isNotEmpty()) {
            "ИИ не смог уверенно выделить уроки класса 9Д. Ничего не сохранено — попробуй фото целиком, прямо сверху и без бликов."
        }
        return lessons
    }

    private fun downloadModel(context: Context, destination: File) {
        val part = File(context.filesDir, "$MODEL_FILE.part")
        part.delete()
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20000
            readTimeout = 120000
            instanceFollowRedirects = true
        }
        try {
            val code = connection.responseCode
            check(code in 200..299) { "Не удалось загрузить локальную модель ИИ (HTTP $code)." }
            val reportedLength = connection.contentLengthLong
            check(reportedLength <= 0L || reportedLength == EXPECTED_MODEL_BYTES) { "Сервер модели вернул неожиданный размер файла." }
            var total = 0L
            connection.inputStream.use { input ->
                part.outputStream().buffered().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        total += count
                    }
                }
            }
            check(total == EXPECTED_MODEL_BYTES) {
                "Модель ИИ загрузилась не полностью (${total / (1024 * 1024)} МБ). Повтори попытку при стабильном интернете."
            }
            if (destination.exists()) destination.delete()
            check(part.renameTo(destination)) { "Не удалось сохранить модель ИИ на телефоне." }
        } finally {
            connection.disconnect()
            if (part.exists()) part.delete()
        }
    }
}
