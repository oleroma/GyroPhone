package com.oleroma.gyrophone.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas

/** A [com.oleroma.gyrophone.core.engine.WaveField]'s picture of [cols] × [rows] cells, drawn as lit water by the GPU ([WAVE_SOURCE]). */
internal class WavePicture(val cols: Int, val rows: Int) {
    private val map = Bitmap.createBitmap(cols, rows, Bitmap.Config.ARGB_8888)
    private val shader = RuntimeShader(WAVE_SOURCE)
    private val paint = Paint()
    private var filled = false

    fun set(pixels: IntArray) {
        map.setPixels(pixels, 0, cols, 0, 0, cols, rows)
        // Read raw, no colour conversion; made anew, as a shader keeps the pixels it was made with.
        shader.setInputBuffer("field", BitmapShader(map, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR })
        filled = true
    }

    /** Over all of [scope]; a cell is [cell] px. */
    fun draw(scope: DrawScope, cell: Float, color: Color, soft: Float) {
        if (!filled) return
        shader.setFloatUniform("cell", cell)
        shader.setFloatUniform("tone", color.red, color.green, color.blue)
        shader.setFloatUniform("soft", soft)
        paint.shader = shader
        scope.drawContext.canvas.nativeCanvas.drawRect(0f, 0f, scope.size.width, scope.size.height, paint)
    }
}
