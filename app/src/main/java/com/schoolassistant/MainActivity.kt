package com.schoolassistant

import android.content.Intent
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
import java.time.LocalTime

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
    var schedule by remember {
        mutableStateOf(ScheduleStore.lessons(activity).joinToString("\n") {
            it.subject + if (it.room.isBlank()) "" else " / " + it.room
        })
    }
    var bus by remember { mutableStateOf(ScheduleStore.busTime(activity)) }
    var breakfast by remember { mutableStateOf(ScheduleStore.breakfastMinutes(activity).toString()) }
    var homework by remember { mutableStateOf(ScheduleStore.homework(activity)) }
    var notice by remember { mutableStateOf("Расписание ещё не сохранено") }
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        photoUri = uri
        if (uri != null) notice =
            "Фото выбрано. Распознавание текста на русском пока не подключено — проверь и внеси уроки ниже."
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
            InfoCard("ФОТО РАСПИСАНИЯ", "Выбери фотографию, затем внеси предметы и кабинеты в список ниже.")
            Button(onClick = { photoPicker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
                Text("Выбрать фото расписания")
            }
            photoUri?.let { Text("Фото выбрано", color = Color(0xFFB9C7DF)) }

            SectionTitle("УРОКИ ПО ПОРЯДКУ")
            OutlinedTextField(
                value = schedule, onValueChange = { schedule = it },
                modifier = Modifier.fillMaxWidth(), minLines = 4,
                label = { Text("Один урок на строку") },
                supportingText = { Text("Кабинет указывай через /, например: Математика / 205") }
            )

            SectionTitle("АВТОБУС · ИСТРА")
            InfoCard(
                "МАРШРУТ ${ScheduleStore.BUS_ROUTE}",
                "${ScheduleStore.BUS_FROM} → ${ScheduleStore.BUS_TO}\nБлижайший автобус: ${ScheduleStore.nextBus(activity)?.departure ?: "после 08:30 рейсы здесь скрыты"}"
            )
            Text(
                "Время из опубликованного расписания: ${ScheduleStore.busTimetableText()}",
                color = Color(0xFFB9C7DF), fontSize = 12.sp
            )
            Button(
                onClick = {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ScheduleStore.BUS_URL)))
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Открыть актуальное расписание") }
            OutlinedTextField(
                value = bus, onValueChange = { bus = it },
                label = { Text("Своё время вместо расписания (необязательно, ЧЧ:ММ)") },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "Автоматического доступа к данным перевозчика у приложения пока нет. Кнопка открывает актуальную страницу остановки «Почта».",
                color = Color(0xFFFFC58A), fontSize = 12.sp
            )

            SectionTitle("ЗАВТРАК ПОСЛЕ 2-ГО УРОКА")
            OutlinedTextField(
                value = breakfast,
                onValueChange = { breakfast = it.filter(Char::isDigit).take(2) },
                label = { Text("Длительность в минутах (можно изменить)") },
                modifier = Modifier.fillMaxWidth()
            )
            SectionTitle("ДОМАШНИЕ ЗАДАНИЯ")
            OutlinedTextField(
                value = homework, onValueChange = { homework = it },
                modifier = Modifier.fillMaxWidth(), minLines = 3,
                label = { Text("Домашние задания") }
            )
            Text(
                "МЭШ пока не подключена. Не вводи здесь пароль от МЭШ — подключение нужно сделать отдельно и безопасно.",
                color = Color(0xFFFFC58A), fontSize = 12.sp
            )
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
                    else if (bus.isBlank()) ScheduleStore.setBusTime(activity, "")
                    breakfast.toIntOrNull()?.let { ScheduleStore.setBreakfastMinutes(activity, it) }
                    ScheduleStore.setHomework(activity, homework)
                    notice = "Сохранено! Виджет обновлён."
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Сохранить настройки") }
            Text(notice, color = orange, fontSize = 13.sp)
            Text(
                "Первый урок — 08:30. Уроки по 45 минут; обычные перемены — 10 минут; после 2-го урока — завтрак; после 4-го — обед и 15 минут.",
                color = Color(0xFFB9C7DF), fontSize = 12.sp
            )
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
