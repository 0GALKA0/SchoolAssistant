package com.schoolassistant

import android.app.Activity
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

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
    val scope = rememberCoroutineScope()

    var schedule by remember {
        mutableStateOf(ScheduleStore.lessons(activity).joinToString("\n") {
            it.subject + if (it.room.isBlank()) "" else " / " + it.room
        })
    }
    var breakfast by remember { mutableStateOf(ScheduleStore.breakfastMinutes(activity).toString()) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var homework by remember { mutableStateOf(ScheduleStore.homework(activity, selectedDate)) }
    var notice by remember { mutableStateOf("Готов к работе") }
    var busStatus by remember { mutableStateOf(ScheduleStore.busScheduleUpdated(activity)) }
    var meshStatus by remember {
        mutableStateOf(if (TokenVault.hasTokens(activity)) "МЭШ подключена" else "МЭШ не подключена")
    }
    var meshConnected by remember { mutableStateOf(TokenVault.hasTokens(activity)) }
    var busy by remember { mutableStateOf(false) }
    var photoUri by remember { mutableStateOf<Uri?>(null) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        photoUri = uri
        if (uri != null) {
            scope.launch {
                busy = true
                notice = "Сначала распознаю фото, затем локальный ИИ Qwen разберёт строку 9Д. При первом запуске модели ИИ может понадобиться загрузка около 614 МБ…"
                try {
                    val raw = OcrReader.recognize(activity, uri)
                    notice = "Фото распознано. Локальный ИИ анализирует таблицу и ищет класс 9Д…"
                    val parsed = ScheduleAiAnalyzer.analyze(activity, raw)
                    schedule = parsed.joinToString("\n") {
                        it.subject + if (it.room.isBlank()) "" else " / " + it.room
                    }
                    notice = "Локальный ИИ разобрал расписание 9Д. Проверь предметы и кабинеты, затем нажми «Сохранить»."
                } catch (error: Exception) {
                    notice = "Ошибка распознавания: ${error.message ?: "попробуй другое фото"}"
                } finally {
                    busy = false
                }
            }
        }
    }

    val meshLogin = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        meshConnected = result.resultCode == Activity.RESULT_OK || TokenVault.hasTokens(activity)
        meshStatus = if (meshConnected) "МЭШ подключена" else "Вход не завершён"
        if (meshConnected) {
            meshStatus = "Вход завершён. Загружаю домашние задания…"
            notice = "Госуслуги подключены. Проверяю доступ к профилю 9Д."
        }
    }

    LaunchedEffect(Unit) {
        SchoolDataWorker.schedule(activity)
        try {
            val count = BusScheduleRepository.refresh(activity)
            busStatus = "${ScheduleStore.busScheduleUpdated(activity)} · рейсов: $count"
            WidgetUpdater.update(activity)
        } catch (error: Exception) {
            busStatus = "Не удалось обновить расписание. ${ScheduleStore.busScheduleUpdated(activity)}"
        }
    }

    LaunchedEffect(meshConnected, selectedDate) {
        if (meshConnected) {
            busy = true
            try {
                homework = MeshRepository.syncHomework(activity, selectedDate)
                meshStatus = "Домашние задания загружены из МЭШ"
            } catch (error: Exception) {
                meshStatus = error.message ?: "Не удалось загрузить домашние задания"
            } finally {
                busy = false
            }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = orange, background = navy, surface = panel,
        onPrimary = navy, onBackground = Color.White, onSurface = Color.White
    )) {
        Column(
            Modifier.fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF081326), navy, Color(0xFF142747))))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .background(
                        Brush.linearGradient(listOf(Color(0xFF24446D), Color(0xFF172943))),
                        RoundedCornerShape(28.dp)
                    )
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text("SCHOOL ASSISTANT  ·  9Д", color = Color(0xFFFFB36B), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text("Твой школьный\nпомощник", color = Color.White, fontSize = 29.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
                Text("Расписание, МЭШ, автобус и ИИ — в одном месте", color = Color(0xFFD0DCEC), fontSize = 12.sp)
            }
            InfoCard("СЕГОДНЯ", ScheduleStore.status(activity))
            DashboardOverview(activity, meshStatus, busStatus)

            SectionTitle("РАСПИСАНИЕ ПО ФОТО")
            Text(
                "Класс: 9 «Д». Выбери фотографию общего расписания школы. OCR прочитает таблицу, а локальный ИИ Qwen найдёт именно строку 9Д, разберёт предметы и кабинеты. Фото не отправляется в интернет.",
                color = Color(0xFFB9C7DF), fontSize = 12.sp
            )
            Button(
                onClick = { photoPicker.launch("image/*") },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Выбрать фото и распознать") }
            photoUri?.let { Text("Фотография выбрана", color = Color(0xFFB9C7DF)) }

            SectionTitle("УРОКИ ПО ПОРЯДКУ")
            OutlinedTextField(
                value = schedule, onValueChange = { schedule = it },
                modifier = Modifier.fillMaxWidth(), minLines = 5,
                label = { Text("Один урок на строку") },
                supportingText = { Text("Кабинет через /, например: Математика / 205. Проверь распознанный список.") }
            )

            SectionTitle("АВТОБУС · ИСТРА")
            InfoCard(
                "АВТОБУСЫ ДО АВТОСТАНЦИИ",
                "Почта, Истра → Автостанция Истра\nБлижайший рейс до 08:30: ${ScheduleStore.nextBus(activity)?.departure ?: "нет данных / рейсов до начала уроков"}"
            )
            Text("Отправления: ${ScheduleStore.busTimetableText(activity).ifBlank { "ещё не загружены" }}", color = Color(0xFFB9C7DF), fontSize = 12.sp)
            Text(busStatus, color = Color(0xFFB9C7DF), fontSize = 11.sp)
            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val count = BusScheduleRepository.refresh(activity)
                            busStatus = "${ScheduleStore.busScheduleUpdated(activity)} · рейсов: $count"
                            WidgetUpdater.update(activity)
                            notice = "Расписание автобуса обновлено."
                        } catch (error: Exception) {
                            busStatus = "Ошибка обновления: ${error.message ?: "нет соединения"}"
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Обновить расписание автобуса") }
            Button(
                onClick = {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BusScheduleRepository.URL)))
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = panel)
            ) { Text("Открыть Яндекс Расписания") }

            SectionTitle("ДОМАШНИЕ ЗАДАНИЯ · МЭШ")
            InfoCard("СТАТУС", meshStatus)
            Text("ЗАДАНИЯ НА ${selectedDate.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}", color = Color.White, fontSize = 16.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { selectedDate = selectedDate.minusDays(1); homework = ScheduleStore.homework(activity, selectedDate) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = panel)) { Text("← День") }
                Button(onClick = { selectedDate = LocalDate.now(); homework = ScheduleStore.homework(activity, selectedDate) }, modifier = Modifier.weight(1f)) { Text("Сегодня") }
                Button(onClick = { selectedDate = selectedDate.plusDays(1); homework = ScheduleStore.homework(activity, selectedDate) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = panel)) { Text("День →") }
            }
            Button(
                onClick = { meshLogin.launch(Intent(activity, MeshLoginActivity::class.java)) },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (meshConnected) "Переподключить МЭШ" else "Войти через Госуслуги") }
            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        try {
                            homework = MeshRepository.syncHomework(activity, selectedDate)
                            meshStatus = "Задания обновлены из МЭШ"
                            notice = "Домашние задания синхронизированы."
                        } catch (error: Exception) {
                            meshStatus = error.message ?: "Ошибка синхронизации"
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = meshConnected && !busy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = panel)
            ) { Text("Обновить домашние задания") }
            OutlinedTextField(
                value = homework, onValueChange = { homework = it },
                modifier = Modifier.fillMaxWidth(), minLines = 3,
                label = { Text("Задания из МЭШ (можно дополнить вручную)") }
            )

            SectionTitle("РАСПИСАНИЕ ЗВОНКОВ")
            OutlinedTextField(
                value = breakfast,
                onValueChange = { breakfast = it.filter(Char::isDigit).take(2) },
                label = { Text("Завтрак после 2-го урока, минут") },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "Первый урок — 08:30. Уроки по 45 минут; обычные перемены — 10 минут; после 2-го урока — завтрак; после 4-го — обед и 15 минут.",
                color = Color(0xFFB9C7DF), fontSize = 12.sp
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
                    breakfast.toIntOrNull()?.let { ScheduleStore.setBreakfastMinutes(activity, it) }
                    ScheduleStore.setHomework(activity, homework, selectedDate)
                    notice = "Настройки сохранены, виджет обновлён."
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Сохранить настройки") }
            Text(notice, color = orange, fontSize = 13.sp)
        }
    }
}


@Composable
private fun DashboardOverview(activity: MainActivity, meshStatus: String, busStatus: String) {
    val state = ScheduleStore.widgetSchedule(activity)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DashboardTile(
                title = "СЕЙЧАС",
                subject = state.subject,
                detail = state.room.ifBlank { state.heading },
                time = state.timer,
                modifier = Modifier.weight(1f)
            )
            DashboardTile(
                title = "ПОТОМ",
                subject = state.nextSubject,
                detail = state.nextRoom.ifBlank { state.footer },
                time = state.nextTime,
                modifier = Modifier.weight(1f)
            )
        }
        InfoCard(
            "ДОМАШНИЕ ЗАДАНИЯ · СЕГОДНЯ",
            ScheduleStore.homework(activity).ifBlank { "На сегодня заданий пока нет" }
        )
        InfoCard("МЭШ", meshStatus)
        Text(
            "Автобус: $busStatus",
            color = Color(0xFFB9C7DF),
            fontSize = 11.sp
        )
    }
}

@Composable
private fun DashboardTile(
    title: String,
    subject: String,
    detail: String,
    time: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier
            .background(
                Brush.linearGradient(listOf(Color(0xFF24446D), Color(0xFF172943))),
                RoundedCornerShape(22.dp)
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Text(title, color = Color(0xFFFFB36B), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Text(subject, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(detail, color = Color(0xFFD0DCEC), fontSize = 11.sp)
        Text(time, color = Color(0xFFFFB36B), fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = Color(0xFFFFB36B), fontSize = 12.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun InfoCard(title: String, body: String) {
    Column(
        Modifier.fillMaxWidth()
            .background(
                Brush.linearGradient(listOf(Color(0xFF213653), Color(0xFF172943))),
                RoundedCornerShape(22.dp)
            )
            .padding(18.dp)
    ) {
        SectionTitle(title)
        Spacer(Modifier.height(8.dp))
        Text(body, color = Color.White, fontSize = 16.sp)
    }
}
