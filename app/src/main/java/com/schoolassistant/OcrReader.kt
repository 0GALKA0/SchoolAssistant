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
                // Do not discard text Tesseract already recognized. The table layout may
                // prevent hOCR from finding the exact "9Д" label; let the schedule parser
                // make a best-effort extraction and show the result for manual review.
                val plain = bestPlain.trim()
                if (plain.isNotBlank()) return@withContext "OCR_FULL_TABLE\\n" + plain
                error("Текст на фотографии не распознан. Сними расписание прямо сверху, без бликов, чтобы таблица целиком попадала в кадр.")
            }
            "OCR_9D_ROW\\n" + column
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

    /**
     * Расписание устроено как таблица: класс указан слева в строке,
     * номера уроков идут сверху по горизонтали. Поэтому выбираем всю
     * горизонтальную полосу строки 9Д, а не вертикальную колонку.
     */
    private fun extractClassColumn(hocr: String, target: String): String {
        if (hocr.isBlank()) return ""
        val document = Jsoup.parse(hocr)
        val words = document.select("span.ocrx_word").mapNotNull { element ->
            val match = Regex("""bbox\s+(\d+)\s+(\d+)\s+(\d+)\s+(\d+)""")
                .find(element.attr("title")) ?: return@mapNotNull null
            val nums = match.groupValues.drop(1).mapNotNull(String::toIntOrNull)
            if (nums.size != 4) return@mapNotNull null
            val value = element.text().trim()
            if (value.isBlank()) return@mapNotNull null
            Word(nums[0], nums[1], nums[2], nums[3], value)
        }
        if (words.isEmpty()) return ""

        val lines = mutableListOf<MutableList<Word>>()
        words.sortedBy { it.centerY }.forEach { word ->
            val matching = lines.minByOrNull { line ->
                kotlin.math.abs(line.map { it.centerY }.sorted()[line.size / 2] - word.centerY)
            }
            if (matching == null) {
                lines.add(mutableListOf(word))
            } else {
                val center = matching.map { it.centerY }.sorted()[matching.size / 2]
                val tolerance = max(10f, max(word.height, matching.maxOf { it.height }) * 0.65f).toInt()
                if (kotlin.math.abs(center - word.centerY) <= tolerance) matching.add(word)
                else lines.add(mutableListOf(word))
            }
        }
        val sortedLines = lines.map { it.sortedBy(Word::left) }.sortedBy { it.minOf(Word::top) }

        data class ClassMark(val y: Int, val x: Int, val lineIndex: Int)
        val marks = mutableListOf<ClassMark>()
        var targetMark: ClassMark? = null
        for ((lineIndex, line) in sortedLines.withIndex()) {
            for (i in line.indices) {
                val one = normalize(line[i].text)
                val pair = if (i < line.lastIndex) normalize(line[i].text + line[i + 1].text) else ""
                val match = one == target || pair == target
                if (match) {
                    val lastIndex = if (one == target) i else i + 1
                    val mark = ClassMark(
                        line.drop(i).take(lastIndex - i + 1).map { it.centerY }.average().toInt(),
                        line.drop(i).take(lastIndex - i + 1).map { it.centerX }.average().toInt(),
                        lineIndex
                    )
                    targetMark = mark
                }
                val token = one
                if (Regex("""\d{1,2}[а-я]""").matches(token)) {
                    marks.add(ClassMark(line[i].centerY, line[i].centerX, lineIndex))
                }
            }
        }
        val targetRow = targetMark ?: return ""
        val otherRows = marks.filter { it.lineIndex != targetRow.lineIndex }
            .map { it.y }.distinct().sorted()
        val previous = otherRows.filter { it < targetRow.y }.maxOrNull()
        val next = otherRows.filter { it > targetRow.y }.minOrNull()
        val lineHeight = sortedLines[targetRow.lineIndex].maxOfOrNull(Word::height) ?: 24
        val top = previous?.let { (it + targetRow.y) / 2 } ?: targetRow.y - lineHeight * 2
        val bottom = next?.let { (it + targetRow.y) / 2 } ?: targetRow.y + lineHeight * 2

        // Locate the numbered lesson header immediately above the class rows.
        // Each number defines a horizontal cell; return one lesson per line.
        val headerCandidates = sortedLines.withIndex()
            .filter { it.index < targetRow.lineIndex }
            .mapNotNull { (index, line) ->
                val numbers = line.mapNotNull { word ->
                    normalize(word.text).toIntOrNull()?.takeIf { it in 1..12 }
                        ?.let { it to word.centerX }
                }.distinctBy { it.first }.sortedBy { it.first }
                if (numbers.size >= 2) Triple(index, line, numbers) else null
            }
        val lessonHeader = headerCandidates.maxByOrNull { it.first }
        if (lessonHeader != null) {
            val centers = lessonHeader.third.sortedBy { it.second }
            val bounds = centers.mapIndexed { index, (_, x) ->
                val left = if (index == 0) Int.MIN_VALUE else (centers[index - 1].second + x) / 2
                val right = if (index == centers.lastIndex) Int.MAX_VALUE else (x + centers[index + 1].second) / 2
                Triple(centers[index].first, left, right)
            }
            val rowWords = words.filter {
                it.centerY in top..bottom && it.centerX > targetRow.x + lineHeight / 2
            }
            val lessons = bounds.mapNotNull { (number, left, right) ->
                val cell = rowWords.filter { it.centerX in left..right }
                    .sortedWith(compareBy<Word> { it.centerY }.thenBy { it.left })
                    .joinToString(" ") { it.text }
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                cell.takeIf { it.isNotBlank() }?.let { number to it }
            }.sortedBy { it.first }
            if (lessons.isNotEmpty()) return lessons.joinToString("\n") { it.second }
        }

        // Fallback for photos where the lesson-number header was not recognized.
        return words.asSequence()
            .filter { it.centerY in top..bottom && it.centerX > targetRow.x + lineHeight / 2 }
            .sortedWith(compareBy<Word> { it.centerY }.thenBy { it.left })
            .joinToString(" ") { it.text }
            .replace(Regex("""\s+"""), " ")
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
