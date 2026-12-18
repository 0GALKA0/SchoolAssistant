package com.schoolassistant

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SchoolAssistantScreen(this) }
    }
}

@Composable
private fun SchoolAssistantScreen(activity: MainActivity) {
    val navy = Color(0xFF101B35)
    val panel = Color(0xFF1C2B49)
    val orange = Color(0xFFFFA044)
    var schedule by remember { mutableStateOf(ScheduleStore.lessons(activity).joinToString("\n") { it.subject + if (it.room.isBlank()) "" else " / " + it.room }) }
    var bus by remember { mutableStateOf(ScheduleStore.busTime(activity)) }
    var breakfast by remember { mutableStateOf(ScheduleStore.breakfastMinutes(activity).toString()) }
    var homework by remember { mutableStateOf(ScheduleStore.homework(activity)) }
    var notice by remember { mutableStateOf("Расписание ещё не сохранено") }
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        photoUri = uri
        if (uri != null) notice = "Фото выбрано. Проверь и введи уроки ниже вручную: распознавание русского текста пока не подключено."
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = orange, background = navy, surface = panel,
        onPrimary = navy, onBackground = Color.White, onSurface = Color.White
    )) {
        Column(
            Modifier.fillMaxSize().background(navy).verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("SCHOOL ASSISTANT", color = Color.White, fontSize = 23.sp)
            Text("Школьный помощник", color = Color(0xFFB9C7DF))
            InfoCard("СЕГОДНЯ", ScheduleStore.status(activity))
            InfoCard("ФОТО РАСПИСАНИЯ", "Выбери фотографию, затем внеси распознанные с неё предметы в список.")
            Button(onClick = { photoPicker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) { Text("Выбрать фото расписания") }
            photoUri?.let { Text("Фото выбрано: ${it.lastPathSegment ?: "изображение"}", color = Color(0xFFB9C7DF)) }

            SectionTitle("УРОКИ ПО ПОРЯДКУ")
            OutlinedTextField(
                value = schedule, onValueChange = { schedule = it },
                modifier = Modifier.fillMaxWidth(), minLines = 4,
                label = { Text("Один урок на строку") },
                supportingText = { Text("Можно указать кабинет через /, например: Математика / 205") }
            )
            SectionTitle("АВТОБУС")
            OutlinedTextField(value = bus, onValueChange = { bus = it }, label = { Text("Время автобуса, ЧЧ:ММ") }, modifier = Modifier.fillMaxWidth())
            SectionTitle("ЗАВТРАК ПОСЛЕ 2-ГО УРОКА")
            OutlinedTextField(value = breakfast, onValueChange = { breakfast = it.filter(Char::isDigit).take(2) }, label = { Text("Длительность в минутах (по умолчанию 10)") }, modifier = Modifier.fillMaxWidth())
            SectionTitle("ДОМАШНИЕ ЗАДАНИЯ")
            OutlinedTextField(value = homework, onValueChange = { homework = it }, modifier = Modifier.fillMaxWidth(), minLines = 3, label = { Text("Временно можно записывать вручную") })
            Text("МЭШ пока не подключена. Пароль от МЭШ здесь не вводи.", color = Color(0xFFFFC58A), fontSize = 12.sp)
            Button(
                onClick = {
                    val lessons = schedule.lines().mapNotNull { line ->
                        val clean = line.trim()
                        if (clean.isBlank()) null else {
                            val parts = clean.split("/", limit = 2)
                            Lesson(parts[0].trim(), parts.getOrElse(1) { "" }.trim())
                        }
                    }
                    ScheduleStore.saveLessons(activity, lessons)
                    if (bus.matches(Regex("\\d{2}:\\d{2}"))) ScheduleStore.setBusTime(activity, bus)
                    breakfast.toIntOrNull()?.let { ScheduleStore.setBreakfastMinutes(activity, it) }
                    ScheduleStore.setHomework(activity, homework)
                    notice = "Сохранено! Добавь виджет на главный экран телефона."
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Сохранить настройки") }
            Text(notice, color = orange, fontSize = 13.sp)
            Text("Расписание: урок 45 минут; перемены 10 минут; после 4-го урока 15 минут. Первый урок — 08:30.", color = Color(0xFFB9C7DF), fontSize = 12.sp)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = Color(0xFFFFA044), fontSize = 12.sp)
}

@Composable
private fun InfoCard(title: String, body: String) {
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF1C2B49), RoundedCornerShape(22.dp)).padding(18.dp)
    ) {
        SectionTitle(title)
        Spacer(Modifier.height(8.dp))
        Text(body, color = Color.White, fontSize = 16.sp)
    }
}
