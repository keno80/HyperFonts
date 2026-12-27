package com.hyper.fonts.instancer

import java.io.File

data class NativeInstantiateOutcome(
    val success: Boolean,
    val errorMessage: String? = null,
)

interface FontInstancerBackend {
    fun instantiate(
        inputFile: File,
        outputFile: File,
        faceIndex: Int,
        axisCoordinates: Map<String, Float>,
    ): NativeInstantiateOutcome

    fun engineInfo(): String
}

object NativeFontInstancer : FontInstancerBackend {
    @Volatile
    private var loadError: String? = null

    private val libraryLoaded: Boolean by lazy {
        try {
            System.loadLibrary("hyperfonts_instancer")
            true
        } catch (e: UnsatisfiedLinkError) {
            loadError = e.message ?: "UnsatisfiedLinkError"
            false
        }
    }

    @JvmStatic
    external fun nativeInstantiate(
        inputPath: String,
        outputPath: String,
        faceIndex: Int,
        axisTags: Array<String>,
        axisValues: FloatArray,
    ): String?

    @JvmStatic
    external fun nativeHarfBuzzVersion(): String

    @Synchronized
    override fun instantiate(
        inputFile: File,
        outputFile: File,
        faceIndex: Int,
        axisCoordinates: Map<String, Float>,
    ): NativeInstantiateOutcome {
        if (!libraryLoaded) {
            return NativeInstantiateOutcome(false, "Native 静态化引擎未加载：${loadError ?: "未知原因"}")
        }
        if (!inputFile.isFile) {
            return NativeInstantiateOutcome(false, "输入字体文件不存在：${inputFile.absolutePath}")
        }
        if (faceIndex < 0) {
            return NativeInstantiateOutcome(false, "字体索引不能为负数：$faceIndex")
        }
        if (axisCoordinates.keys.any { it.length != 4 }) {
            return NativeInstantiateOutcome(false, "可变轴标签必须为 4 个字符")
        }
        if (axisCoordinates.values.any { !it.isFinite() }) {
            return NativeInstantiateOutcome(false, "可变轴坐标必须是有限数值")
        }
        return try {
            val canonicalInput = inputFile.canonicalPath
            val canonicalOutput = outputFile.canonicalPath
            if (canonicalInput == canonicalOutput) {
                return NativeInstantiateOutcome(false, "输出路径不能与输入字体相同")
            }
            outputFile.parentFile?.let { parent ->
                if (!parent.isDirectory && !parent.mkdirs()) {
                    return NativeInstantiateOutcome(false, "无法创建输出目录：${parent.absolutePath}")
                }
            }
            val axisTags = axisCoordinates.keys.toTypedArray()
            val axisValues = FloatArray(axisCoordinates.size) { index -> axisCoordinates[axisTags[index]]!! }
            val error = nativeInstantiate(
                canonicalInput,
                canonicalOutput,
                faceIndex,
                axisTags,
                axisValues,
            )
            if (error == null) {
                NativeInstantiateOutcome(true)
            } else {
                NativeInstantiateOutcome(false, error)
            }
        } catch (e: LinkageError) {
            NativeInstantiateOutcome(false, "Native 库链接失败：${e.message ?: e.javaClass.simpleName}")
        } catch (e: Exception) {
            NativeInstantiateOutcome(false, "调用 Native 静态化引擎失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    @Synchronized
    override fun engineInfo(): String {
        if (!libraryLoaded) {
            return "HarfBuzz Native 未加载：${loadError ?: "未知原因"}"
        }
        return runCatching { "HarfBuzz ${nativeHarfBuzzVersion()}" }
            .getOrElse { "HarfBuzz 版本查询失败：${it.message ?: it.javaClass.simpleName}" }
    }
}
