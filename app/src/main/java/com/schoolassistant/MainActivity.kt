package com.schoolassistant

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
    val navy = Color(0xFF081426)
    val panel = Color(0xCC1B2C46)
    val orange = Color(0xFFFFA044)
    val muted = Color(0xFFB7C6DA)
    val scope = rememberCoroutineScope()

    var scheduleDate by remember { mutableStateOf(LocalDate.now()) }
    var schedule by remember {
        mutableStateOf(ScheduleStore.lessons(activity, scheduleDate).joinToString("\n") {
            it.subject + if (it.room.isBlank()) "" else " / " + it.room
        })
    }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var homework by remember { mutableStateOf(ScheduleStore.homework(activity, selectedDate)) }
    var notice by remember { mutableStateOf("") }
    var busStatus by remember { mutableStateOf(ScheduleStore.busScheduleUpdated(activity)) }
    var meshStatus by remember {
        mutableStateOf(if (TokenVault.hasTokens(activity)) "Подключена" else "Не подключена")
    }
    var meshConnected by remember { mutableStateOf(TokenVault.hasTokens(activity)) }
    var busy by remember { mutableStateOf(false) }
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    var selectedTab by remember { mutableStateOf(0) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        photoUri = uri
        if (uri != null) scope.launch {
            busy = true
            notice = "Распознаю фотографию…"
            try {
                val raw = OcrReader.recognize(activity, uri)
                notice = "Обрабатываю строку 9Д…"
                val parsed = ScheduleAiAnalyzer.analyze(activity, raw)
                schedule = parsed.joinToString("\n") {
                    it.subject + if (it.room.isBlank()) "" else " / " + it.room
                }
                notice = "Готово. Проверь расписание и сохрани."
            } catch (error: Exception) {
                notice = "Не удалось распознать: ${error.message ?: "попробуй другое фото"}"
            } finally {
                busy = false
            }
        }
    }

    val meshLogin = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        meshConnected = result.resultCode == Activity.RESULT_OK || TokenVault.hasTokens(activity)
        meshStatus = if (meshConnected) "Подключена" else "Вход не завершён"
        if (meshConnected) notice = "МЭШ подключена."
    }

    LaunchedEffect(Unit) {
        SchoolDataWorker.schedule(activity)
        try {
            val count = BusScheduleRepository.refresh(activity)
            busStatus = "${ScheduleStore.busScheduleUpdated(activity)} · рейсов: $count"
            WidgetUpdater.update(activity)
        } catch (_: Exception) {
            busStatus = ScheduleStore.busScheduleUpdated(activity)
        }
    }

    LaunchedEffect(meshConnected, selectedDate) {
        if (meshConnected) {
            busy = true
            try {
                homework = MeshRepository.syncHomework(activity, selectedDate)
                meshStatus = "Подключена · задания обновлены"
            } catch (error: Exception) {
                meshStatus = error.message ?: "Ошибка загрузки"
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
                .background(Brush.verticalGradient(listOf(Color(0xFF07111F), Color(0xFF10213A), Color(0xFF0A1729))))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("SCHOOL ASSISTANT", color = muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                    Text("9Д · ${LocalDate.now().format(DateTimeFormatter.ofPattern("d MMMM"))}", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = orange, strokeWidth = 2.dp)
                else Text("●", color = Color(0xFF63D6A2), fontSize = 13.sp)
            }

            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = Color(0xFF14253D),
                contentColor = orange
            ) {
                listOf("Расписание", "МЭШ", "Автобус").forEachIndexed { index, label ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(label, maxLines = 1, fontSize = 12.sp) }
                    )
                }
            }

            if (selectedTab == 0) FoldSection("РАСПИСАНИЕ", if (schedule.isBlank()) "Не загружено" else "${schedule.lines().count { it.isNotBlank() }} уроков", true, {}, panel, orange) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = {
                        scheduleDate = scheduleDate.minusDays(1)
                        schedule = ScheduleStore.lessons(activity, scheduleDate).joinToString("\n") {
                            it.subject + if (it.room.isBlank()) "" else " / " + it.room
                        }
                        notice = ""
                    }, modifier = Modifier.weight(1f)) { Text("←") }
                    Column(Modifier.weight(3f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(scheduleDate.format(DateTimeFormatter.ofPattern("EEEE", java.util.Locale("ru"))).replaceFirstChar { it.uppercase(java.util.Locale("ru")) }, color = Color.White, fontWeight = FontWeight.Bold)
                        Text(scheduleDate.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")), color = muted, fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = {
                        scheduleDate = scheduleDate.plusDays(1)
                        schedule = ScheduleStore.lessons(activity, scheduleDate).joinToString("\n") {
                            it.subject + if (it.room.isBlank()) "" else " / " + it.room
                        }
                        notice = ""
                    }, modifier = Modifier.weight(1f)) { Text("→") }
                }
                OutlinedButton(onClick = {
                    scheduleDate = LocalDate.now()
                    schedule = ScheduleStore.lessons(activity, scheduleDate).joinToString("\n") {
                        it.subject + if (it.room.isBlank()) "" else " / " + it.room
                    }
                    notice = ""
                }, modifier = Modifier.fillMaxWidth()) { Text("Сегодня") }
                Button(onClick = { photoPicker.launch("image/*") }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (busy) "Обработка…" else "Загрузить фото расписания")
                }
                OutlinedTextField(
                    value = schedule, onValueChange = { schedule = it },
                    modifier = Modifier.fillMaxWidth(), minLines = 4,
                    label = { Text("Уроки · один на строку") },
                    placeholder = { Text("Обществознание / 203, 204") },
                    supportingText = { Text("Пиши название предмета полностью. Несколько кабинетов указывай через запятую. Если урока нет — напиши «Нет урока», не оставляй строку пустой.") }
                )
                Button(
                    onClick = {
                        val lessons = schedule.lines().mapNotNull { line ->
                            val clean = line.trim()
                            if (clean.isBlank()) null else {
                                // Accept numbered manual entries:
                                // "1. Геометрия | 36" and the older "Геометрия / 36".
                                val withoutNumber = clean.replace(Regex("""^\\s*\\d+\\s*[.)]\\s*"""), "")
                                val parts = when {
                                    withoutNumber.contains("|") -> withoutNumber.split("|", limit = 2)
                                    withoutNumber.contains("/") -> withoutNumber.split("/", limit = 2)
                                    else -> listOf(withoutNumber)
                                }
                                val subject = parts[0].trim()
                                val room = parts.getOrElse(1) { "" }.trim()
                                if (subject.equals("нет урока", ignoreCase = true) ||
                                    subject == "—" || subject.equals("пропуск", ignoreCase = true)
                                ) Lesson("Нет урока", "")
                                else Lesson(subject, room)
                            }
                        }
                        ScheduleStore.saveLessons(activity, lessons, scheduleDate)
                        WidgetUpdater.update(activity)
                        notice = "Расписание на ${scheduleDate.format(DateTimeFormatter.ofPattern("dd.MM"))} сохранено."
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Сохранить расписание") }
            }

            if (selectedTab == 1) FoldSection("МЭШ", meshStatus, true, {}, panel, orange) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { selectedDate = selectedDate.minusDays(1); homework = ScheduleStore.homework(activity, selectedDate) }, modifier = Modifier.weight(1f)) { Text("←") }
                    Button(onClick = { selectedDate = LocalDate.now(); homework = ScheduleStore.homework(activity, selectedDate) }, modifier = Modifier.weight(1f)) { Text("Сегодня") }
                    OutlinedButton(onClick = { selectedDate = selectedDate.plusDays(1); homework = ScheduleStore.homework(activity, selectedDate) }, modifier = Modifier.weight(1f)) { Text("→") }
                }
                Text("Задания · ${selectedDate.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))}", color = muted, fontSize = 12.sp)
                OutlinedTextField(value = homework, onValueChange = { homework = it }, modifier = Modifier.fillMaxWidth(), minLines = 2, label = { Text("Домашнее задание") })
                Button(onClick = { meshLogin.launch(Intent(activity, MeshLoginActivity::class.java)) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (meshConnected) "Переподключить" else "Войти через Госуслуги")
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                homework = MeshRepository.syncHomework(activity, selectedDate)
                                meshStatus = "Подключена · задания обновлены"
                                notice = "Задания обновлены."
                            } catch (error: Exception) {
                                meshStatus = error.message ?: "Ошибка загрузки"
                            } finally { busy = false }
                        }
                    },
                    enabled = meshConnected && !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Обновить задания") }
            }

            if (selectedTab == 2) FoldSection("АВТОБУС", "Почта → Автостанция Истра", true, {}, panel, orange) {
                Text("Ближайший рейс: ${ScheduleStore.nextBus(activity)?.departure ?: "нет данных"}", color = Color.White, fontSize = 15.sp)
                Text(ScheduleStore.busTimetableText(activity).ifBlank { "Расписание ещё не загружено" }, color = muted, fontSize = 12.sp)
                Text(busStatus, color = muted, fontSize = 11.sp)
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                val count = BusScheduleRepository.refresh(activity)
                                busStatus = "${ScheduleStore.busScheduleUpdated(activity)} · рейсов: $count"
                                WidgetUpdater.update(activity)
                                notice = "Автобусы обновлены."
                            } catch (error: Exception) {
                                busStatus = error.message ?: "Ошибка обновления"
                            } finally { busy = false }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Обновить") }
                TextButton(onClick = { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BusScheduleRepository.URL))) }) {
                    Text("Открыть Яндекс Расписания")
                }
            }

            if (notice.isNotBlank()) {
                Text(notice, color = orange, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun DashboardTile(
    title: String,
    subject: String,
    detail: String,
    time: String,
    modifier: Modifier,
    accent: Color
) {
    Column(
        modifier
            .background(
                Brush.linearGradient(listOf(Color(0xFF29486B), Color(0xCC172943))),
                RoundedCornerShape(22.dp)
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Text(subject.ifBlank { "—" }, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 3)
        Text(detail.ifBlank { " " }, color = Color(0xFFCAD7E8), fontSize = 11.sp, maxLines = 1)
        Text(time.ifBlank { " " }, color = accent, fontSize = 19.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun CompactCard(title: String, body: String, panel: Color, accent: Color) {
    Column(
        Modifier.fillMaxWidth()
            .background(Brush.linearGradient(listOf(Color(0xCC243D5B), panel)), RoundedCornerShape(20.dp))
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(title, color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Text(body, color = Color.White, fontSize = 14.sp)
    }
}

@Composable
private fun FoldSection(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    panel: Color,
    accent: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().animateContentSize(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = panel)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(summary, color = Color(0xFFB7C6DA), fontSize = 11.sp, maxLines = 1)
                }
                Text(if (expanded) "−" else "+", color = accent, fontSize = 24.sp, fontWeight = FontWeight.Light)
            }
            if (expanded) {
                Spacer(Modifier.height(12.dp))
                content()
            }
        }
    }
}
