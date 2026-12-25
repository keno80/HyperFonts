package com.hyper.fonts.ui

import android.graphics.Typeface
import android.graphics.fonts.FontVariationAxis
import androidx.compose.ui.text.font.FontFamily
import com.hyper.fonts.sfnt.FontContainerType
import com.hyper.fonts.sfnt.FontFaceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class PreviewTypefaceResult(
    val fontFamily: FontFamily? = null,
    val errorMessage: String? = null,
)

/** Builds a real Android [Typeface] for a single face of an imported font file. */
object PreviewTypefaceLoader {
    suspend fun load(
        file: File,
        containerType: FontContainerType,
        face: FontFaceInfo,
        axisValues: Map<String, Float>,
    ): PreviewTypefaceResult = withContext(Dispatchers.Default) {
        runCatching {
            val builder = Typeface.Builder(file)
            if (containerType == FontContainerType.TTC) {
                builder.setTtcIndex(face.index)
            }
            if (face.isVariable) {
                val clamped = PreviewMath.clampAxisValues(face.axes, axisValues)
                val axes = face.axes.map { axis ->
                    FontVariationAxis(axis.tag, clamped[axis.tag] ?: axis.defaultValue)
                }.toTypedArray()
                builder.setFontVariationSettings(axes)
            }
            val typeface = builder.build()
            PreviewTypefaceResult(fontFamily = FontFamily(typeface))
        }.getOrElse { e ->
            PreviewTypefaceResult(errorMessage = e.message ?: "无法构建 Typeface")
        }
    }
}
