package com.schoolassistant

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.exifinterface.media.ExifInterface
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.net.Uri
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.io.File
import java.net.URL
import kotlin.math.max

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
            }.getInputStream().use { input -> temp.outputStream().use { output -> input.copyTo(output) } }
            if (temp.length() < 1_000_000L) {
                temp.delete()
                error("Не удалось загрузить русский языковой модуль OCR")
            }
            if (!temp.renameTo(trainedData)) {
                temp.copyTo(trainedData, overwrite = true)
                temp.delete()
            }
        }

        val source = decodeScaled(context, uri) ?: error("Не удалось прочитать фотографию")
        val bitmap = prepareForOcr(source)
        if (bitmap !== source) source.recycle()
        val api = TessBaseAPI()
        try {
            if (!api.init(root.absolutePath, "rus")) error("Не удалось запустить распознавание русского текста")
            api.setImage(bitmap)
            // Try multiple page layouts: timetable grids are often mis-segmented by AUTO.
            var column = ""
            var bestPlain = ""
            val modes = listOf(
                TessBaseAPI.PageSegMode.PSM_AUTO,
                TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT,
                TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
            )
            for (mode in modes) {
                api.setPageSegMode(mode)
                val plainAttempt = api.getUTF8Text().orEmpty()
                if (plainAttempt.length > bestPlain.length) bestPlain = plainAttempt
                column = extractClassColumn(api.getHOCRText(0).orEmpty(), "9д")
                if (column.isNotBlank()) break
            }
            if (column.isBlank()) {
                val plain = bestPlain
                error(if (plain.isBlank()) "Текст на фотографии не распознан. Сними расписание прямо сверху, без бликов." else
                    "Не найден заголовок 9Д. Убедись, что на фото видна верхняя строка с названиями всех классов.")
            }
            column
        } finally {
            api.recycle()
            bitmap.recycle()
        }
    }

    private data class Word(val left: Int, val top: Int, val right: Int, val bottom: Int, val text: String) {
        val centerX get() = (left + right) / 2
        val centerY get() = (top + bottom) / 2
        val height get() = bottom - top
    }

    private fun normalize(value: String) =
        value.lowercase().replace('ё', 'е').replace(Regex("[^0-9а-я]"), "")

    private fun extractClassColumn(hocr: String, target: String): String {
        if (hocr.isBlank()) return ""
        val document = Jsoup.parse(hocr)
        val words = document.select("span.ocrx_word").mapNotNull { element ->
            val title = element.attr("title")
            val match = Regex("""bbox\s+(\d+)\s+(\d+)\s+(\d+)\s+(\d+)""").find(title)
                ?: return@mapNotNull null
            val nums = match.groupValues.drop(1).mapNotNull(String::toIntOrNull)
            if (nums.size != 4) return@mapNotNull null
            val text = element.text().trim()
            if (text.isBlank()) return@mapNotNull null
            Word(nums[0], nums[1], nums[2], nums[3], text)
        }
        if (words.isEmpty()) return ""

        // hOCR coordinates are in image pixels. Group by actual vertical overlap,
        // not by a fixed 18px threshold (which breaks on high-resolution photos).
        val lines = mutableListOf<MutableList<Word>>()
        words.sortedBy { it.centerY }.forEach { word ->
            val line = lines.minByOrNull { group ->
                val medianY = group.map { it.centerY }.sorted()[group.size / 2]
                kotlin.math.abs(medianY - word.centerY)
            }
            if (line != null) {
                val medianY = line.map { it.centerY }.sorted()[line.size / 2]
                val tolerance = max(12f, max(word.height, line.maxOf { it.height }) * 0.7f).toInt()
                if (kotlin.math.abs(medianY - word.centerY) <= tolerance) {
                    line.add(word)
                } else {
                    lines.add(mutableListOf(word))
                }
            } else lines.add(mutableListOf(word))
        }
        val sortedLines = lines.map { it.sortedBy(Word::left) }.sortedBy { it.minOf(Word::top) }

        var headerIndex = -1
        var targetX = -1
        var header: List<Word> = emptyList()
        for ((lineIndex, line) in sortedLines.withIndex()) {
            for (i in line.indices) {
                val single = normalize(line[i].text)
                if (single == target) {
                    headerIndex = lineIndex
                    targetX = line[i].centerX
                    header = line
                    break
                }
                if (i < line.lastIndex) {
                    val gap = line[i + 1].left - line[i].right
                    val combined = normalize(line[i].text + line[i + 1].text)
                    if (combined == target && gap < max(100, line[i].height * 5)) {
                        headerIndex = lineIndex
                        targetX = (line[i].centerX + line[i + 1].centerX) / 2
                        header = line
                        break
                    }
                }
            }
            if (headerIndex >= 0) break
        }
        if (headerIndex < 0) return ""

        // Find adjacent class headers on the same header row. The midpoints
        // between class labels form robust column boundaries.
        val classCenters = header.mapNotNull { word ->
            val token = normalize(word.text)
            if (Regex("""\d{1,2}[а-я]""").matches(token)) word.centerX else null
        }.distinct().sorted()
        val previous = classCenters.filter { it < targetX }.maxOrNull()
        val next = classCenters.filter { it > targetX }.minOrNull()
        val headerHeight = header.maxOfOrNull(Word::height) ?: 24
        val leftBound = previous?.let { (it + targetX) / 2 } ?: (targetX - headerHeight * 9)
        val rightBound = next?.let { (it + targetX) / 2 } ?: (targetX + headerHeight * 9)

        return sortedLines.withIndex()
            .filter { it.index != headerIndex }
            .mapNotNull { (_, line) ->
                val selected = line.filter { it.centerX >= leftBound && it.centerX <= rightBound }
                    .sortedBy(Word::left)
                selected.takeIf { it.isNotEmpty() }?.joinToString(" ") { it.text }
                    ?.takeIf { value -> value.any(Char::isLetterOrDigit) }
            }
            .joinToString("\n")
            .trim()
    }

    private fun prepareForOcr(source: Bitmap): Bitmap {
        val scale = (3000f / max(source.width, source.height)).coerceAtMost(2.0f).coerceAtLeast(1f)
        val width = (source.width * scale).toInt().coerceAtLeast(1)
        val height = (source.height * scale).toInt().coerceAtLeast(1)
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val matrix = ColorMatrix().apply {
            setSaturation(0f)
            val contrast = 1.35f
            val offset = 128f * (1f - contrast)
            set(floatArrayOf(
                contrast,0f,0f,0f,offset,
                0f,contrast,0f,0f,offset,
                0f,0f,contrast,0f,offset,
                0f,0f,0f,1f,0f
            ))
        }
        paint.colorFilter = ColorMatrixColorFilter(matrix)
        canvas.drawBitmap(source, null, Rect(0, 0, width, height), paint)
        return output
    }

    private fun decodeScaled(context: Context, uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > 3600 || bounds.outHeight / sample > 3600) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: return null
        // Some phones store photo rotation in EXIF instead of rotating pixels.
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return decoded
        val matrix = android.graphics.Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) decoded.recycle()
        return rotated
    }
}
