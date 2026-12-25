package com.hyper.fonts.sfnt

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Raised when a font binary is truncated, malformed, or exceeds safety limits. */
class SfntParseException(message: String) : IOException(message)

/** Random-access byte source; implementations must never load an entire CJK font into heap. */
interface FontBinarySource {
    val size: Long
    fun readBytes(offset: Long, length: Int): ByteArray
}

class ByteArraySource(private val data: ByteArray) : FontBinarySource {
    override val size: Long = data.size.toLong()

    override fun readBytes(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length < 0 || offset > size || length.toLong() > size - offset) {
            throw SfntParseException("out of bounds: offset=$offset, length=$length, size=$size")
        }
        return data.copyOfRange(offset.toInt(), (offset + length).toInt())
    }
}

/** Reads only the requested table ranges from disk via [RandomAccessFile]. */
class RandomAccessFileSource(file: File) : FontBinarySource, Closeable {
    private val raf = RandomAccessFile(file, "r")
    override val size: Long = raf.length()

    @Synchronized
    override fun readBytes(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length < 0 || offset > size || length.toLong() > size - offset) {
            throw SfntParseException("out of bounds: offset=$offset, length=$length, size=$size")
        }
        val buffer = ByteArray(length)
        raf.seek(offset)
        raf.readFully(buffer)
        return buffer
    }

    @Synchronized
    override fun close() {
        raf.close()
    }
}
