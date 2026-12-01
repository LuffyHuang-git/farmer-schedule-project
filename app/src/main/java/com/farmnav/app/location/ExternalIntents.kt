package com.farmnav.app.location

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

object ExternalIntents {

    /**
     * 一鍵呼叫手機內建 Google Maps 導航至農地出入口座標。
     * 若未安裝 Google Maps App，自動退回標準 geo URI 或瀏覽器 Google Maps 連結。
     */
    fun openGoogleMapsNavigation(
        context: Context,
        lat: Double,
        lng: Double,
        label: String = ""
    ) {
        val navUri = Uri.parse("google.navigation:q=$lat,$lng&mode=d")
        val mapIntent = Intent(Intent.ACTION_VIEW, navUri).apply {
            setPackage("com.google.android.apps.maps")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (mapIntent.resolveActivity(context.packageManager) != null) {
            context.startActivity(mapIntent)
            return
        }

        val encodedLabel = Uri.encode(label.ifBlank { "農地出入口" })
        val fallbackUri = Uri.parse("geo:$lat,$lng?q=$lat,$lng($encodedLabel)")
        val fallbackIntent = Intent(Intent.ACTION_VIEW, fallbackUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (fallbackIntent.resolveActivity(context.packageManager) != null) {
            context.startActivity(fallbackIntent)
        } else {
            val webUri = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$lat,$lng")
            context.startActivity(Intent(Intent.ACTION_VIEW, webUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }

    /**
     * 一鍵開啟撥號畫面聯繫農友／地主。
     */
    fun dialPhone(context: Context, phone: String) {
        val cleaned = phone.trim()
        if (cleaned.isBlank()) {
            Toast.makeText(context, "尚未填寫農友電話", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$cleaned")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /**
     * 將相簿選取的圖片複製到 App 專屬資料夾，避免權限過期造成照片失效。
     */
    fun copyUriToAppStorage(context: Context, sourceUri: Uri): String? {
        return try {
            val dir = File(context.filesDir, "field_photos").apply { mkdirs() }
            val dest = File(dir, "field_${UUID.randomUUID()}.jpg")
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output)
                }
            }
            dest.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 建立拍照用的輸出檔案。
     */
    fun createCameraPhotoFile(context: Context): File {
        val dir = File(context.filesDir, "field_photos").apply { mkdirs() }
        return File(dir, "camera_${UUID.randomUUID()}.jpg")
    }

    /**
     * 將現場照片安全縮圖並壓縮為 JPEG 位元組陣列（長邊上限 1600px），加速行動網路同步上傳並節省電腦空間。
     */
    fun compressImageToJpegBytes(
        file: File,
        maxDimension: Int = 1600,
        quality: Int = 82
    ): ByteArray? {
        if (!file.exists() || file.length() <= 0L) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) {
                return if (file.length() <= 14 * 1024 * 1024) file.readBytes() else null
            }

            var sampleSize = 1
            while ((srcW / sampleSize) > maxDimension * 2 || (srcH / sampleSize) > maxDimension * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
            val longest = maxOf(decoded.width, decoded.height)
            val finalBitmap = if (longest > maxDimension) {
                val scale = maxDimension.toFloat() / longest.toFloat()
                val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
                val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val out = ByteArrayOutputStream()
            finalBitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            finalBitmap.recycle()
            out.toByteArray()
        } catch (_: Exception) {
            if (file.length() <= 14 * 1024 * 1024) runCatching { file.readBytes() }.getOrNull() else null
        }
    }
}
