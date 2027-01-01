package com.zwrt.mobile.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import java.io.FileOutputStream

object QrCodeHelper {

    fun buildWifiPayload(ssid: String, pass: String): String {
        fun esc(s: String) = s
            .replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(",", "\\,")
            .replace(":", "\\:")
        return if (pass.isBlank()) {
            "WIFI:T:nopass;S:${esc(ssid)};;"
        } else {
            "WIFI:T:WPA;S:${esc(ssid)};P:${esc(pass)};H:false;;"
        }
    }

    fun generateQrBitmap(content: String, sizePx: Int = 640): Bitmap {
        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.MARGIN to 1
        )
        val matrix = QRCodeWriter().encode(content.ifBlank { "WIFI:T:nopass;S:ZWRT;;" }, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            for (x in 0 until sizePx) {
                pixels[y * sizePx + x] = if (matrix.get(x, y)) 0xFF0F172A.toInt() else Color.WHITE
            }
        }
        return Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        }
    }

    fun shareWifiQrCard(context: Context, title: String, ssid: String, pass: String) {
        val qrBmp = generateQrBitmap(buildWifiPayload(ssid, pass), 600)
        val cardW = 760
        val cardH = 920
        val card = Bitmap.createBitmap(cardW, cardH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(card)
        canvas.drawColor(Color.WHITE)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0xFF0072FF.toInt()
        paint.textSize = 36f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText(title, 80f, 82f, paint)

        canvas.drawBitmap(qrBmp, 80f, 120f, null)

        paint.color = 0xFF0F172A.toInt()
        paint.textSize = 30f
        canvas.drawText("名称 (SSID): $ssid", 80f, 780f, paint)

        paint.color = 0xFF475569.toInt()
        paint.textSize = 26f
        paint.typeface = Typeface.DEFAULT
        val pwdText = if (pass.isBlank()) "开放网络 (免密码)" else "连接密码: $pass  (手机相机扫码直连)"
        canvas.drawText(pwdText, 80f, 836f, paint)

        val dir = File(context.cacheDir, "qr").apply { mkdirs() }
        val outFile = File(dir, "zwrt_wifi_qr.png")
        FileOutputStream(outFile).use { card.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "扫码连接 Wi-Fi: $ssid")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "分享 Wi-Fi 二维码"))
    }
}
