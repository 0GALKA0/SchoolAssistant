package com.schoolassistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                SchoolAssistantScreen()
            }
        }
    }
}

@Composable
private fun SchoolAssistantScreen() {
    val navy = Color(0xFF101B35)
    val panel = Color(0xFF1C2B49)
    val orange = Color(0xFFFFA044)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = navy
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "SCHOOL ASSISTANT",
                color = Color.White,
                fontSize = 23.sp
            )
            Text(
                text = "Твой школьный помощник",
                color = Color(0xFFB9C7DF),
                fontSize = 14.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(panel, RoundedCornerShape(24.dp))
                    .padding(20.dp)
            ) {
                Text("РАСПИСАНИЕ", color = orange, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(10.dp))
                Text("Расписание пока не добавлено", color = Color.White, fontSize = 19.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Добавь фотографию расписания — приложение распознает уроки.",
                    color = Color(0xFFB9C7DF),
                    fontSize = 14.sp
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(panel, RoundedCornerShape(24.dp))
                    .padding(20.dp)
            ) {
                Text("ДОМАШНИЕ ЗАДАНИЯ", color = orange, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(10.dp))
                Text("Пока нет подключённых заданий", color = Color.White, fontSize = 17.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Подключение МЭШ добавим отдельно и безопасно.",
                    color = Color(0xFFB9C7DF),
                    fontSize = 14.sp
                )
            }
        }
    }
}
