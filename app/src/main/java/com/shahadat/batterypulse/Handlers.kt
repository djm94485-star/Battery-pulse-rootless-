package com.shahadat.batterypulse

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** Serves /icon/<package> as a PNG, the replacement for ksu://icon/<package>. */
class IconHandler(private val context: Context) : WebViewAssetLoader.PathHandler {
    private val valid = Regex("[A-Za-z0-9_.]+")

    override fun handle(path: String): WebResourceResponse? {
        if (!valid.matches(path)) return null
        return try {
            val drawable = context.packageManager.getApplicationIcon(path)
            val size = 96
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(Canvas(bmp))
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
            WebResourceResponse(
                "image/png", null, 200, "OK",
                mapOf("Cache-Control" to "max-age=3600"),
                ByteArrayInputStream(bos.toByteArray())
            )
        } catch (ignored: Exception) {
            null
        }
    }
}

/** Serves /internal/colors.css: the phone's Monet palette as the CSS variables the page expects. */
class CssHandler(private val context: Context) : WebViewAssetLoader.PathHandler {
    override fun handle(path: String): WebResourceResponse? {
        if (path != "colors.css") return null
        return WebResourceResponse(
            "text/css", "utf-8", 200, "OK",
            mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(MonetCss.build(context).toByteArray())
        )
    }
}

object MonetCss {
    fun build(ctx: Context): String {
        // Dynamic colour only exists on Android 12+. Below that the page keeps its green fallback.
        if (Build.VERSION.SDK_INT < 31) return ""
        fun c(id: Int): String = String.format("#%06X", 0xFFFFFF and ctx.getColor(id))
        val light = "--background:${c(android.R.color.system_neutral1_10)};" +
            "--onSurface:${c(android.R.color.system_neutral1_900)};" +
            "--onSurfaceVariant:${c(android.R.color.system_neutral2_700)};" +
            "--primary:${c(android.R.color.system_accent1_600)};" +
            "--onPrimary:${c(android.R.color.system_accent1_0)};" +
            "--primaryContainer:${c(android.R.color.system_accent1_100)};" +
            "--tertiary:${c(android.R.color.system_accent3_600)};" +
            "--surfaceContainer:${c(android.R.color.system_neutral1_50)}"
        val dark = "--background:${c(android.R.color.system_neutral1_900)};" +
            "--onSurface:${c(android.R.color.system_neutral1_100)};" +
            "--onSurfaceVariant:${c(android.R.color.system_neutral2_200)};" +
            "--primary:${c(android.R.color.system_accent1_200)};" +
            "--onPrimary:${c(android.R.color.system_accent1_800)};" +
            "--primaryContainer:${c(android.R.color.system_accent1_700)};" +
            "--tertiary:${c(android.R.color.system_accent3_200)};" +
            "--surfaceContainer:${c(android.R.color.system_neutral1_800)}"
        return ":root{$light}\n@media (prefers-color-scheme:dark){:root{$dark}}\n"
    }
}
