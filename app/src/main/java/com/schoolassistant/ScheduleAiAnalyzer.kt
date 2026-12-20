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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.system.measureTimeMillis

/** Offline OCR + local AI timetable interpretation. Reuses one on-device engine. */
object ScheduleAiAnalyzer {
    private const val MODEL_URL = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm"
    private const val EXPECTED_MODEL_BYTES = 613722264L
    private const val MODEL_FILE = "Qwen3-0.6B.litertlm"
    private const val MAX_PROMPT_CHARS = 2500

    private val analysisMutex = Mutex()
    @Volatile private var engine: Engine? = null

    /** Last diagnostic timings, useful for troubleshooting slow devices. */
    @Volatile var lastReport: String = "Распознавание ещё не запускалось"
        private set

    suspend fun analyze(context: Context, ocrText: String): List<Lesson> = withContext(Dispatchers.IO) {
        check(ocrText.isNotBlank()) { "На фотографии не удалось распознать текст." }
        analysisMutex.withLock {
            val appContext = context.applicationContext
            var downloadMs = 0L
            var engineInitMs = 0L
            var generationMs = 0L
            var parseMs = 0L

            // OCR has already isolated the 9Д row. Parse it locally before touching
            // the 614 MB model file: normal timetable photos should not need Qwen at all.
            if (ocrText.startsWith("OCR_9D_ROW:")) {
                val direct = parseOcrRow(ocrText.substringAfter("OCR_9D_ROW:").trim())
                check(direct.isNotEmpty()) {
                    "Не удалось разобрать отдельные ячейки строки 9Д. Ничего не сохранено — проверь фото или исправь ячейки вручную."
                }
                lastReport = "Обработка по отдельным ячейкам; ИИ не запускался; модель 614 МБ не загружалась"
                return@withLock direct
            }
            error("Строка 9Д не выделена. Автоматическое угадывание отключено: выбери фото, где видна вся таблица, или введи уроки вручную.")

            val model = File(appContext.filesDir, MODEL_FILE)
            if (!model.exists() || model.length() != EXPECTED_MODEL_BYTES) {
                downloadMs = measureTimeMillis { downloadModel(appContext, model) }
            }

            val activeEngine = engine ?: run {
                lateinit var created: Engine
                engineInitMs = measureTimeMillis {
                    created = Engine(EngineConfig(
                        modelPath = model.absolutePath,
                        backend = Backend.CPU(),
                        cacheDir = appContext.cacheDir.absolutePath
                    ))
                    created.initialize()
                }
                engine = created
                created
            }

            var conversation: Conversation? = null
            try {
                val activeConversation = activeEngine.createConversation(ConversationConfig(
                    systemInstruction = Contents.of(
                        "Ты — модуль распознавания школьного расписания. Работай строго по OCR, ничего не выдумывай. " +
                        "Нужны только уроки класса 9Д. Если вход начинается с OCR_FULL_TABLE, найди точную строку 9Д " +
                        "или 9 Д и извлеки только её. Переписывай названия предметов полностью и дословно, " +
                        "не сокращай и не заменяй их похожими названиями. Сохраняй все кабинеты в одной строке room, " +
                        "разделяя номера запятой. Не угадывай нечитаемые данные. " +
                        "Ответ всегда только JSON-массив объектов с полями subject и room, например " +
                        """[{"subject":"Обществознание","room":"203, 204"}]. Если 9Д не найден, верни []. Без Markdown."""
                    )
                ))
                conversation = activeConversation

                val compactOcr = ocrText.take(MAX_PROMPT_CHARS)
                val prompt = """
                    Найди только строку класса 9Д. Перечисли уроки по порядку слева направо.
                    Названия предметов перепиши полностью и дословно, ничего не сокращай и не переименовывай.
                    Сохрани все кабинеты ячейки; если их несколько, запиши номера через запятую.
                    Не угадывай нечитаемое и не удаляй явно обозначенные пустые/отсутствующие уроки.
                    Верни только JSON-массив [{"subject":"Полное название предмета","room":"203, 204"}].
                    OCR:
                    $compactOcr
                """.trimIndent()
                val response = StringBuilder()
                generationMs = measureTimeMillis {
                    activeConversation.sendMessageAsync(prompt).collect { chunk -> response.append(chunk.toString()) }
                }
                lateinit var parsed: List<Lesson>
                parseMs = measureTimeMillis { parsed = parseLessons(response.toString()) }
                lastReport = "Загрузка модели: ${downloadMs} мс; инициализация: ${engineInitMs} мс; ответ ИИ: ${generationMs} мс; разбор: ${parseMs} мс"
                parsed
            } finally {
                runCatching { conversation?.close() }
                // Keep the initialized Engine alive for the next photo.
            }
        }
    }

    private fun parseOcrRow(raw: String): List<Lesson> {
        val lines = ScheduleTextParser.toLessonLines(raw)
        return lines.mapNotNull { line ->
            val parts = line.split("/", limit = 2)
            val subject = parts.firstOrNull()?.trim().orEmpty()
            if (subject.length < 2) null else Lesson(subject, parts.getOrElse(1) { "" }.trim())
        }.take(12)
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
                    val split = Regex("""^(.+?)\s*(?:/|каб(?:инет)?\.?\s*)(\d{2,4})$""", RegexOption.IGNORE_CASE).matchEntire(subject)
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
