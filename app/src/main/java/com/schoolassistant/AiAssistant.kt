package com.schoolassistant

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private object AiKeyVault {
    private const val ALIAS = "school_assistant_ai_key_v1"
    private const val PREFS = "school_ai_secure"
    private const val VALUE = "gemini_key"

    fun save(context: Context, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(VALUE, Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
    }

    fun read(context: Context): String = runCatching {
        val packed = Base64.decode(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(VALUE, null)
                ?: return "",
            Base64.NO_WRAP
        )
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, packed.copyOfRange(0, 12)))
        String(cipher.doFinal(packed.copyOfRange(12, packed.size)), Charsets.UTF_8)
    }.getOrDefault("")

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build()
        )
        return generator.generateKey()
    }
}

private data class AiMessage(val text: String, val fromUser: Boolean)

private object GeminiClient {
    suspend fun ask(apiKey: String, history: List<AiMessage>, prompt: String): String =
        withContext(Dispatchers.IO) {
            val contents = JSONArray()
            (history + AiMessage(prompt, true)).takeLast(12).forEach { message ->
                contents.put(JSONObject()
                    .put("role", if (message.fromUser) "user" else "model")
                    .put("parts", JSONArray().put(JSONObject().put("text", message.text))))
            }
            val body = JSONObject()
                .put("system_instruction", JSONObject().put("parts", JSONArray().put(
                    JSONObject().put(
                        "text",
                        "Ты — School Assistant, дружелюбный школьный помощник для ученика 9 класса. " +
                            "Отвечай по-русски, понятно и по делу. Помогай разбираться с уроками, " +
                            "домашними заданиями, планированием и объяснением школьных тем. " +
                            "Не выдумывай данные из электронного дневника и расписания."
                    )
                )))
                .put("contents", contents)
                .put("generationConfig", JSONObject().put("temperature", 0.7).put("maxOutputTokens", 1200))

            val connection = (URL(
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent"
            ).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20000
                readTimeout = 45000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("x-goog-api-key", apiKey)
            }
            try {
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val response = stream.bufferedReader().use { it.readText() }
                if (code !in 200..299) {
                    val detail = runCatching {
                        JSONObject(response).optJSONObject("error")?.optString("message")
                    }.getOrNull().orEmpty()
                    throw IllegalStateException(
                        when (code) {
                            400, 401, 403 -> "Проверь API-ключ или доступ к Gemini. $detail"
                            429 -> "Превышен бесплатный лимит запросов. Попробуй позже."
                            else -> "Ошибка ИИ ($code). $detail"
                        }
                    )
                }
                val parts = JSONObject(response).optJSONArray("candidates")
                    ?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                val answer = buildString {
                    if (parts != null) for (i in 0 until parts.length()) {
                        append(parts.optJSONObject(i)?.optString("text").orEmpty())
                    }
                }.trim()
                answer.ifBlank { "ИИ не вернул текстовый ответ. Попробуй переформулировать вопрос." }
            } finally {
                connection.disconnect()
            }
        }
}

@Composable
fun AiAssistantPanel(context: Context) {
    val orange = Color(0xFFFFA24A)
    val panel = Color(0xFF182A49)
    val scope = rememberCoroutineScope()
    var apiKey by remember { mutableStateOf(AiKeyVault.read(context)) }
    var keyDraft by remember { mutableStateOf(apiKey) }
    var showKeySetup by remember { mutableStateOf(apiKey.isBlank()) }
    var input by remember { mutableStateOf("") }
    var messages by remember { mutableStateOf(listOf(AiMessage("Привет! Я твой ИИ-помощник. Могу объяснить тему, помочь с домашним заданием или составить план подготовки.", false))) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(if (apiKey.isBlank()) "Нужно один раз добавить бесплатный API-ключ" else "Gemini подключён") }

    Column(
        Modifier.fillMaxWidth().background(panel, RoundedCornerShape(24.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text("ИИ-ПОМОЩНИК", color = orange, fontSize = 12.sp)
                Text("Спроси что угодно", color = Color.White, fontSize = 21.sp)
            }
            Text("✦", color = orange, fontSize = 28.sp)
        }
        Text(status, color = Color(0xFFB7C7E0), fontSize = 12.sp)

        if (showKeySetup) {
            Text(
                "Для работы нужен личный ключ Gemini. Создай его в Google AI Studio. Ключ будет храниться на телефоне в зашифрованном виде.",
                color = Color(0xFFD8E1F0), fontSize = 12.sp
            )
            OutlinedTextField(
                value = keyDraft,
                onValueChange = { keyDraft = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("API-ключ Gemini") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                    focusedBorderColor = orange, unfocusedBorderColor = Color(0xFF52627D),
                    focusedLabelColor = orange, unfocusedLabelColor = Color(0xFFB7C7E0)
                )
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    if (keyDraft.trim().isNotEmpty()) {
                        apiKey = keyDraft.trim()
                        AiKeyVault.save(context, apiKey)
                        status = "Ключ сохранён на устройстве"
                        showKeySetup = false
                    }
                }, modifier = Modifier.weight(1f)) { Text("Сохранить ключ") }
                TextButton(onClick = {
                    val intent = android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://aistudio.google.com/apikey")
                    )
                    context.startActivity(intent)
                }) { Text("Получить ключ", color = orange) }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 330.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages) { message ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start
                ) {
                    Text(
                        message.text,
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
            placeholder = { Text("Напиши вопрос…") },
            minLines = 1,
            maxLines = 4,
            enabled = !busy,
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                focusedBorderColor = orange, unfocusedBorderColor = Color(0xFF52627D),
                focusedLabelColor = orange, unfocusedLabelColor = Color(0xFFB7C7E0)
            )
        )
        Button(
            onClick = {
                val question = input.trim()
                if (question.isNotEmpty() && apiKey.isNotBlank()) {
                    input = ""
                    val old = messages
                    messages = old + AiMessage(question, true)
                    busy = true
                    status = "ИИ думает…"
                    scope.launch {
                        try {
                            val answer = GeminiClient.ask(apiKey, old, question)
                            messages = messages + AiMessage(answer, false)
                            status = "Ответ готов"
                        } catch (error: Exception) {
                            messages = messages + AiMessage(error.message ?: "Не удалось связаться с ИИ.", false)
                            status = "Не удалось получить ответ"
                        } finally {
                            busy = false
                        }
                    }
                } else if (apiKey.isBlank()) {
                    showKeySetup = true
                }
            },
            enabled = !busy && input.isNotBlank() && apiKey.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (busy) "Думаю…" else "Отправить вопрос") }

        if (apiKey.isNotBlank()) {
            TextButton(onClick = {
                keyDraft = ""
                apiKey = ""
                AiKeyVault.save(context, "")
                showKeySetup = true
                status = "Добавь новый API-ключ"
            }) { Text("Изменить API-ключ", color = Color(0xFFB7C7E0)) }
        }
        Text(
            "Gemini API: бесплатный лимит ограничен. Не отправляй пароли, личные данные или секретную информацию.",
            color = Color(0xFF91A4C2), fontSize = 10.sp
        )
    }
}
