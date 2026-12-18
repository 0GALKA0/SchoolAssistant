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
            api.getUTF8Text()?.trim().orEmpty().also {
                if (it.isBlank()) error("На фотографии не удалось распознать текст")
            }
        } finally {
            api.recycle()
            bitmap.recycle()
        }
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
