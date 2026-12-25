package com.hyper.fonts.scheme

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.security.MessageDigest
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

data class XmlRewriteResult(
    val xmlContent: String,
    val updatedFontNodes: Int,
    val familyCount: Int,
    val aliasCount: Int,
    val sha256: String,
)

/**
 * Surgically rewrites `wght` stylevalue attributes inside targeted `<font>` nodes of HyperOS 4
 * font configuration while preserving every other byte (comments, aliases, fallbacks, indentation).
 */
object HyperFontXmlGenerator {
    val DEFAULT_TARGET_FONT_FILES: Set<String> = setOf("MiSansVF_Overlay.ttf", "MiSansVF.ttf")

    private val FONT_OR_COMMENT = Regex("(?s)(<!--.*?-->)|(<font\\b[^>]*>.*?</font>)")
    private val WEIGHT_ATTR = Regex("(?<![\\w-])weight\\s*=\\s*([\"'])(\\d+)\\1")
    private val AXIS_ELEMENT = Regex("<axis\\b[^>]*?/>")
    private val WGHT_TAG_ATTR = Regex("(?<![\\w-])tag\\s*=\\s*([\"'])wght\\1")
    private val STYLEVALUE_ATTR = Regex("(?<![\\w-])stylevalue\\s*=\\s*([\"'])([^\"']*)\\1")
    private val CHILD_TAGS = Regex("<[^>]*>")
    private val XML_COMMENTS = Regex("(?s)<!--.*?-->")

    fun rewriteXml(
        sourceXml: String,
        weightMap: Map<Int, Float>,
        wghtRange: ClosedFloatingPointRange<Float>,
        targetFontFiles: Set<String> = DEFAULT_TARGET_FONT_FILES,
    ): Result<XmlRewriteResult> = runCatching {
        val inputDoc = parseDocument(sourceXml)
        require(inputDoc.documentElement.tagName == "familyset") {
            "XML 根节点必须为 familyset，实际为 ${inputDoc.documentElement.tagName}"
        }
        val inputFonts = fontSignatures(inputDoc)
        val inputFontCount = inputFonts.size
        require(inputFontCount > 0) { "XML 中未找到 <font> 节点" }

        val expectedValues = mutableMapOf<Int, Float>()
        var seenFontBlocks = 0
        var updatedFontNodes = 0

        val rewritten = FONT_OR_COMMENT.replace(sourceXml) { match ->
            val fontBlock = match.groupValues[2]
            if (fontBlock.isEmpty()) {
                match.value // comment preserved verbatim
            } else {
                val fontIndex = seenFontBlocks++
                val gtIndex = fontBlock.indexOf('>')
                val openingTag = fontBlock.substring(0, gtIndex)
                val weight = WEIGHT_ATTR.find(openingTag)?.groupValues?.get(2)?.toIntOrNull()
                val closeIndex = fontBlock.lastIndexOf("</font>")
                val inner = fontBlock.substring(gtIndex + 1, closeIndex)
                val fileName = inner.replace(XML_COMMENTS, "").replace(CHILD_TAGS, "").trim()

                if (weight != null && fileName in targetFontFiles && weight in weightMap) {
                    val expected = weightMap.getValue(weight)
                    val styleValue = WeightMappingEngine.formatStyleValue(expected)
                    expectedValues[fontIndex] = expected
                    updatedFontNodes++
                    rewriteFontBlock(fontBlock, closeIndex, gtIndex, styleValue)
                } else {
                    fontBlock
                }
            }
        }

        require(seenFontBlocks == inputFontCount) {
            "XML 中存在无法安全定位的 <font> 节点（正则匹配 $seenFontBlocks，DOM 解析 $inputFontCount）"
        }
        require(updatedFontNodes > 0) {
            "未命中任何目标 <font> 节点，拒绝生成与当前系统不兼容的 XML 配置副本"
        }

        val outputDoc = parseDocument(rewritten)
        verifyDocument(inputDoc, outputDoc, inputFonts, expectedValues, wghtRange)

        val familyCount = outputDoc.getElementsByTagName("family").length
        val aliasCount = outputDoc.getElementsByTagName("alias").length
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(rewritten.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        XmlRewriteResult(
            xmlContent = rewritten,
            updatedFontNodes = updatedFontNodes,
            familyCount = familyCount,
            aliasCount = aliasCount,
            sha256 = sha256,
        )
    }

    private fun rewriteFontBlock(
        fontBlock: String,
        closeIndex: Int,
        gtIndex: Int,
        styleValue: String,
    ): String {
        val wghtAxis = AXIS_ELEMENT.findAll(fontBlock)
            .map { it.value }
            .firstOrNull { WGHT_TAG_ATTR.containsMatchIn(it) }

        val rewrittenInner = if (wghtAxis != null) {
            val newAxis = if (STYLEVALUE_ATTR.containsMatchIn(wghtAxis)) {
                val attr = STYLEVALUE_ATTR.find(wghtAxis)!!
                val quote = attr.groupValues[1]
                wghtAxis.substring(0, attr.range.first) +
                    "stylevalue=$quote$styleValue$quote" +
                    wghtAxis.substring(attr.range.last + 1)
            } else {
                wghtAxis.replaceFirst(Regex("(?=\\s*/>$)"), " stylevalue=\"$styleValue\"")
            }
            fontBlock.replaceRange(
                fontBlock.indexOf(wghtAxis, gtIndex + 1),
                fontBlock.indexOf(wghtAxis, gtIndex + 1) + wghtAxis.length,
                newAxis,
            )
        } else {
            fontBlock.substring(0, closeIndex) +
                "<axis tag=\"wght\" stylevalue=\"$styleValue\"/>" +
                fontBlock.substring(closeIndex)
        }
        return rewrittenInner
    }

    private data class FontSignature(
        val fileName: String,
        val weight: String?,
        val axes: List<Map<String, String>>,
    )

    private fun parseDocument(xml: String): Document {
        require(!xml.contains("<!DOCTYPE", ignoreCase = true)) {
            "XML 不允许包含 DOCTYPE 或外部实体声明"
        }
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = false
        factory.isXIncludeAware = false
        factory.isExpandEntityReferences = false
        val features = listOf(
            "http://apache.org/xml/features/disallow-doctype-decl" to true,
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false,
            "http://apache.org/xml/features/nonvalidating/load-external-dtd" to false,
            XMLConstants.FEATURE_SECURE_PROCESSING to true,
        )
        for ((feature, enabled) in features) {
            runCatching { factory.setFeature(feature, enabled) }
        }
        for (attribute in listOf(
            "http://javax.xml.XMLConstants/property/accessExternalDTD",
            "http://javax.xml.XMLConstants/property/accessExternalSchema",
        )) {
            runCatching { factory.setAttribute(attribute, "") }
        }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> throw SAXException("禁止解析外部实体") }
        builder.setErrorHandler(object : DefaultHandler() {
            override fun error(exception: SAXParseException) { throw exception }
            override fun fatalError(exception: SAXParseException) { throw exception }
        })
        return builder.parse(InputSource(StringReader(xml)))
    }

    private fun fontSignatures(doc: Document): List<FontSignature> {
        val nodes = doc.getElementsByTagName("font")
        val result = ArrayList<FontSignature>(nodes.length)
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as Element
            val text = StringBuilder()
            val axes = mutableListOf<Map<String, String>>()
            for (j in 0 until element.childNodes.length) {
                val child = element.childNodes.item(j)
                when (child.nodeType) {
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> text.append(child.nodeValue)
                    Node.ELEMENT_NODE -> {
                        val childElement = child as Element
                        if (childElement.tagName == "axis") {
                            val attrs = linkedMapOf<String, String>()
                            for (k in 0 until childElement.attributes.length) {
                                val attr = childElement.attributes.item(k) as org.w3c.dom.Attr
                                attrs[attr.name] = attr.value
                            }
                            axes.add(attrs)
                        }
                    }
                }
            }
            result.add(
                FontSignature(
                    fileName = text.toString().trim(),
                    weight = if (element.hasAttribute("weight")) element.getAttribute("weight") else null,
                    axes = axes,
                ),
            )
        }
        return result
    }

    private fun verifyDocument(
        inputDoc: Document,
        outputDoc: Document,
        inputFonts: List<FontSignature>,
        expectedValues: Map<Int, Float>,
        wghtRange: ClosedFloatingPointRange<Float>,
    ) {
        require(outputDoc.documentElement.tagName == "familyset") {
            "输出 XML 根节点必须为 familyset"
        }
        for (tag in listOf("family", "alias", "font")) {
            require(outputDoc.getElementsByTagName(tag).length == inputDoc.getElementsByTagName(tag).length) {
                "输出 XML 的 <$tag> 节点数量与输入不一致"
            }
        }
        val outputFonts = fontSignatures(outputDoc)
        require(outputFonts.size == inputFonts.size) { "输出 XML 的 <font> 节点数量与输入不一致" }

        for (i in inputFonts.indices) {
            val before = inputFonts[i]
            val after = outputFonts[i]
            require(before.fileName == after.fileName && before.weight == after.weight) {
                "第 $i 个 <font> 节点的文件名或 weight 属性发生变化"
            }
            val expected = expectedValues[i]
            if (expected == null) {
                require(before.axes == after.axes) {
                    "第 $i 个未命中 <font> 节点（${before.fileName}）的 <axis> 列表发生变化"
                }
                continue
            }
            val beforeWghtAxis = before.axes.indexOfFirst { isWghtAxis(it) }
            val afterWghtAxis = after.axes.indexOfFirst { isWghtAxis(it) }
            require(afterWghtAxis >= 0) { "第 $i 个命中 <font> 节点缺少 wght <axis>" }
            if (beforeWghtAxis < 0) {
                require(afterWghtAxis == before.axes.size && after.axes.size == before.axes.size + 1) {
                    "第 $i 个命中 <font> 节点新增 wght <axis> 的位置或数量异常"
                }
                for (axisIndex in before.axes.indices) {
                    require(before.axes[axisIndex] == after.axes[axisIndex]) {
                        "第 $i 个命中 <font> 节点的非 wght <axis> 发生变化"
                    }
                }
            } else {
                require(beforeWghtAxis == afterWghtAxis && before.axes.size == after.axes.size) {
                    "第 $i 个命中 <font> 节点的 wght <axis> 位置或 <axis> 数量异常"
                }
                for (axisIndex in before.axes.indices) {
                    if (axisIndex != afterWghtAxis) {
                        require(before.axes[axisIndex] == after.axes[axisIndex]) {
                            "第 $i 个命中 <font> 节点的非 wght <axis> 发生变化"
                        }
                    }
                }
                val otherAttrsBefore = before.axes[afterWghtAxis].filterKeys { it != "stylevalue" }
                val otherAttrsAfter = after.axes[afterWghtAxis].filterKeys { it != "stylevalue" }
                require(otherAttrsBefore == otherAttrsAfter) {
                    "第 $i 个命中 <font> 节点的 wght <axis> 其他属性发生变化"
                }
            }
            val expectedStyleValue = WeightMappingEngine.formatStyleValue(expected).toFloat()
            val styleValue = after.axes[afterWghtAxis]["stylevalue"]?.toFloatOrNull()
            require(styleValue != null && styleValue in wghtRange &&
                kotlin.math.abs(styleValue - expectedStyleValue) <= 1e-4f) {
                "第 $i 个命中 <font> 节点的 wght stylevalue 不符合预期：" +
                    "${after.axes[afterWghtAxis]["stylevalue"]}，期望 $expectedStyleValue，范围 $wghtRange"
            }
        }
    }

    private fun isWghtAxis(attrs: Map<String, String>): Boolean =
        attrs["tag"]?.equals("wght", ignoreCase = true) == true
}
