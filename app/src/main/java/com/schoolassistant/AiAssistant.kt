package com.schoolassistant

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

private data class LocalAiMessage(val text: String, val fromUser: Boolean)

private class LocalAiController(context: Context) {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()
    private val modelFile = File(appContext.filesDir, "Qwen3-0.6B.litertlm")
    private var engine: Engine? = null
    private var conversation: Conversation? = null

    var status by mutableStateOf("ИИ работает на телефоне. Первый запуск потребует скачать модель.")
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    var downloading by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    val messages: SnapshotStateList<LocalAiMessage> = mutableStateListOf(
        LocalAiMessage("Привет! Я ИИ-оператор School Assistant. Помогаю подключать сервисы, настраивать автоматизацию и разбираться с функциями приложения.", false)
    )

    fun load() {
        if (ready || downloading || busy) return
        downloading = true
        status = if (modelFile.exists() && modelFile.length() == EXPECTED_MODEL_BYTES) {
            "Загружаю модель в память телефона…"
        } else {
            "Скачиваю модель Qwen3 (около 614 МБ)…"
        }
        executor.execute {
            try {
                if (!modelFile.exists() || modelFile.length() != EXPECTED_MODEL_BYTES) {
                    downloadModel()
                }
                status = "Подготавливаю ИИ на телефоне…"
                val candidate = Engine(
                    EngineConfig(
                        modelPath = modelFile.absolutePath,
                        backend = Backend.CPU(),
                        cacheDir = appContext.cacheDir.absolutePath
                    )
                )
                candidate.initialize()
                engine = candidate
                conversation = candidate.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(
                            "Ты — ИИ-оператор приложения School Assistant. Твоя главная задача — не домашние задания и не школьное обучение, " +
                                "а подключение сервисов, настройка функций приложения и автоматизация рутинных действий. " +
                                "Отвечай на русском языке, коротко и конкретно. Помогай пользователю понять, какие разрешения, " +
                                "официальные API, авторизация и настройки нужны для подключения функции; предлагай безопасный " +
                                "план автоматизации и проверку результата. Разделяй то, что приложение уже умеет, и то, что " +
                                "ещё не реализовано. Не утверждай, что подключил сервис или выполнил действие, если у тебя " +
                                "нет соответствующего инструмента. Не проси пароли, коды Госуслуг или токены. Если сервис " +
                                "не предоставляет доступный API, прямо объясни ограничение и предложи легальный обходной вариант. " +
                                "Не превращай ответы в помощь с домашними заданиями, если пользователь сам об этом не попросил."
                        )
                    )
                )
                ready = true
                status = "Готов. Работаю без интернета и API-ключей."
            } catch (error: Exception) {
                status = "Не удалось запустить локальный ИИ: ${error.message ?: "ошибка модели"}"
                runCatching { modelFile.delete() }
            } finally {
                downloading = false
            }
        }
    }

    private fun downloadModel() {
        val part = File(appContext.filesDir, "Qwen3-0.6B.litertlm.part")
        part.delete()
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20000
            readTimeout = 120000
            instanceFollowRedirects = true
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("Сервер модели ответил: HTTP $code")
            val reportedLength = connection.contentLengthLong
            if (reportedLength > 0 && reportedLength != EXPECTED_MODEL_BYTES) {
                error("Размер файла модели не совпадает с ожидаемым.")
            }
            var total = 0L
            connection.inputStream.use { input ->
                part.outputStream().buffered().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        total += count
                        if (reportedLength > 0) progress = (total.toFloat() / reportedLength).coerceIn(0f, 1f)
                    }
                }
            }
            if (total != EXPECTED_MODEL_BYTES) error("Модель скачалась не полностью. Получено ${total / (1024 * 1024)} МБ.")
            if (modelFile.exists()) modelFile.delete()
            if (!part.renameTo(modelFile)) error("Не удалось сохранить модель в памяти телефона.")
            progress = 1f
        } finally {
            connection.disconnect()
            if (part.exists()) part.delete()
        }
    }

    fun send(text: String) {
        val prompt = text.trim()
        if (prompt.isEmpty() || !ready || busy) return
        messages.add(LocalAiMessage(prompt, true))
        messages.add(LocalAiMessage("", false))
        val answerIndex = messages.lastIndex
        busy = true
        executor.execute {
            try {
                runBlocking {
                    checkNotNull(conversation).sendMessageAsync(prompt).collect { chunk ->
                        val previous = messages[answerIndex].text
                        messages[answerIndex] = messages[answerIndex].copy(text = previous + chunk.toString())
                    }
                }
                if (messages[answerIndex].text.isBlank()) {
                    messages[answerIndex] = LocalAiMessage("Модель не вернула ответ. Попробуй задать вопрос иначе.", false)
                }
            } catch (error: Exception) {
                messages[answerIndex] = LocalAiMessage(
                    "Ошибка ответа: ${error.message ?: "неизвестная ошибка"}",
                    false
                )
            } finally {
                busy = false
            }
        }
    }

    fun close() {
        executor.execute {
            runCatching { conversation?.close() }
            conversation = null
            runCatching { engine?.close() }
            engine = null
        }
        executor.shutdown()
    }

    companion object {
        private const val MODEL_URL =
            "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm"
        private const val EXPECTED_MODEL_BYTES = 613722264L
    }
}

@Composable
fun AiAssistantPanel(context: Context) {
    val orange = Color(0xFFFFA24A)
    val panel = Color(0xFF182A49)
    val controller = remember { LocalAiController(context) }
    var input by remember { mutableStateOf("") }

    DisposableEffect(controller) {
        onDispose { controller.close() }
    }

    Column(
        Modifier.fillMaxWidth().background(panel, RoundedCornerShape(24.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("ЛОКАЛЬНЫЙ ИИ", color = orange, fontSize = 12.sp)
                Text("Оператор автоматизации", color = Color.White, fontSize = 19.sp)
            }
            Text("✦", color = orange, fontSize = 28.sp)
        }
        Text(controller.status, color = Color(0xFFB7C7E0), fontSize = 12.sp)
        if (controller.downloading) {
            LinearProgressIndicator(
                progress = { controller.progress },
                modifier = Modifier.fillMaxWidth(),
                color = orange,
                trackColor = Color(0xFF40516D)
            )
            Text(
                if (controller.progress > 0f) "${(controller.progress * 100).toInt()}%" else "Подготовка…",
                color = Color(0xFFD8E1F0), fontSize = 11.sp
            )
        }
        if (!controller.ready) {
            Button(
                onClick = { controller.load() },
                enabled = !controller.downloading,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (controller.downloading) "Подожди…" else "Скачать и запустить ИИ")
            }
            Text(
                "Qwen3 занимает около 614 МБ. После загрузки работает локально. ИИ помогает планировать подключения и автоматизацию, но управляет только теми функциями, которые реально реализованы в приложении.",
                color = Color(0xFF91A4C2), fontSize = 11.sp
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 320.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(controller.messages) { message ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start
                ) {
                    Text(
                        message.text.ifBlank { if (controller.busy) "Думаю…" else "" },
                        color = Color.White,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .widthIn(max = 300.dp)
                            .background(
                                if (message.fromUser) Color(0xFF29466F) else Color(0xFF243653),
                                RoundedCornerShape(16.dp)
                            )
                            .padding(12.dp)
                    )
                }
            }
        }
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Что подключить или автоматизировать?") },
            minLines = 1,
            maxLines = 4,
            enabled = controller.ready && !controller.busy,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedBorderColor = orange,
                unfocusedBorderColor = Color(0xFF52627D),
                focusedLabelColor = orange,
                unfocusedLabelColor = Color(0xFFB7C7E0)
            )
        )
        Button(
            onClick = {
                val question = input
                input = ""
                controller.send(question)
            },
            enabled = controller.ready && !controller.busy && input.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (controller.busy) "Думаю…" else "Отправить")
        }
        Text(
            "Локальный ИИ. Внешние сервисы подключаются только через реальные API и разрешения.",
            color = Color(0xFF91A4C2), fontSize = 10.sp
        )
    }
}
