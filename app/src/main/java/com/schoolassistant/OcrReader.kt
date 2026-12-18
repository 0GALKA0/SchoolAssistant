package com.schoolassistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL

object OcrReader {
    private const val RUS_DATA_URL =
        "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/rus.traineddata"

    suspend fun recognize(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val root = File(context.filesDir, "tesseract")
        val data = File(root, "tessdata")
        val trainedData = File(data, "rus.traineddata")
        if (!trainedData.exists() || trainedData.length() < 1_000_000L) {
            data.mkdirs()
            val temp = File(data, "rus.traineddata.download")
            URL(RUS_DATA_URL).openConnection().apply {
                connectTimeout = 15000
                readTimeout = 30000
            }.getInputStream().use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            if (temp.length() < 1_000_000L) {
                temp.delete()
                error("Не удалось загрузить русский языковой модуль OCR")
            }
            if (!temp.renameTo(trainedData)) {
                temp.copyTo(trainedData, overwrite = true)
                temp.delete()
            }
        }

        val bitmap = decodeScaled(context, uri)
            ?: error("Не удалось прочитать фотографию")
        val api = TessBaseAPI()
        try {
            if (!api.init(root.absolutePath, "rus")) {
                error("Не удалось запустить распознавание русского текста")
            }
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            api.setImage(bitmap)
            val classColumn = extractClassColumn(api.getHOCRText(0).orEmpty(), "9д")
            if (classColumn.isBlank()) {
                error("Не удалось найти столбец 9Д. Проверь, чтобы заголовок класса был чётко виден на фото.")
            }
            classColumn
        } finally {
            api.recycle()
            bitmap.recycle()
        }
    }

    private data class OcrWord(
        val line: Int,
        val left: Int,
        val top: Int,
        val width: Int,
        val text: String
    ) {
        val centerX: Int get() = left + width / 2
    }

    private fun extractClassColumn(hocr: String, target: String): String {
        val wordRegex = Regex(
            """<span[^>]*class=['"][^'"]*ocrx_word[^'"]*['"][^>]*title=['"][^'"]*bbox\s+(\d+)\s+(\d+)\s+(\d+)\s+(\d+)[^'"]*['"][^>]*>(.*?)</span>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val words = wordRegex.findAll(hocr).mapNotNull { match ->
            val p = match.groupValues
            val rawText = p[5].replace(Regex("<[^>]+>"), "")
                .replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&nbsp;", " ").trim()
            if (rawText.isBlank()) return@mapNotNull null
            val top = p[2].toIntOrNull() ?: return@mapNotNull null
            OcrWord(
                line = 0,
                left = p[1].toIntOrNull() ?: return@mapNotNull null,
                top = top,
                width = (p[3].toIntOrNull() ?: return@mapNotNull null) - (p[1].toIntOrNull() ?: return@mapNotNull null),
                text = rawText
            )
        }.toList()
        if (words.isEmpty()) return ""
        var lineId = -1
        var lastTop = Int.MIN_VALUE
        val groupedWords = words.sortedBy { it.top }.map { word ->
            if (lastTop == Int.MIN_VALUE || word.top - lastTop > 18) lineId++
            lastTop = maxOf(lastTop, word.top)
            word.copy(line = lineId)
        }

        val byLine = groupedWords.groupBy { it.line }
        var targetLine = -1
        var targetX = -1
        var headerWords: List<OcrWord> = emptyList()

        for ((line, lineWords) in byLine) {
            val sorted = lineWords.sortedBy { it.left }
            for (i in sorted.indices) {
                val normalized = sorted[i].text.lowercase().replace(Regex("[^0-9\\p{L}]"), "")
                if (normalized == target) {
                    targetLine = line
                    targetX = sorted[i].centerX
                    headerWords = lineWords
                    break
                }
                if (i < sorted.lastIndex) {
                    val pair = (sorted[i].text + sorted[i + 1].text).lowercase()
                        .replace(Regex("[^0-9\\p{L}]"), "")
                    if (pair == target && sorted[i + 1].left - (sorted[i].left + sorted[i].width) < 80) {
                        targetLine = line
                        targetX = (sorted[i].centerX + sorted[i + 1].centerX) / 2
                        headerWords = lineWords
                        break
                    }
                }
            }
            if (targetLine >= 0) break
        }
        if (targetLine < 0) return ""

        val classCenters = headerWords.mapNotNull { word ->
            val token = word.text.lowercase().replace(Regex("[^0-9\\p{L}]"), "")
            if (token.matches(Regex("[0-9]{1,2}[а-я]"))) word.centerX else null
        }.distinct().sorted()
        val previous = classCenters.filter { it < targetX }.maxOrNull()
        val next = classCenters.filter { it > targetX }.minOrNull()
        val leftBound = previous?.let { (it + targetX) / 2 } ?: (targetX - 240)
        val rightBound = next?.let { (it + targetX) / 2 } ?: (targetX + 240)

        return byLine.entries
            .filter { it.key != targetLine }
            .sortedBy { entry -> entry.value.minOf { it.top } }
            .mapNotNull { (_, lineWords) ->
                val selected = lineWords.filter { it.centerX in leftBound..rightBound }
                    .sortedBy { it.left }
                if (selected.isEmpty()) null else selected.joinToString(" ") { it.text }
                    .takeIf { it.any(Char::isLetter) }
            }
            .joinToString("\n")
            .trim()
    }

    private fun decodeScaled(context: Context, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        var sample = 1
        while (bounds.outWidth / sample > 2600 || bounds.outHeight / sample > 2600) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }
}
