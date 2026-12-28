package com.sproot.manager.core

import java.io.File
import java.io.RandomAccessFile

object Elf {

    const val AVB_FOOTER_SIZE = 64

    const val EM_AARCH64 = 183
    const val EM_ARM = 40
    const val EM_X86_64 = 62

    data class Header(
        val isElf: Boolean,
        val is64Bit: Boolean,
        val machine: Int,
        val machineName: String,
    )

    fun readHeader(path: String): Header? = runCatching {
        RandomAccessFile(path, "r").use { raf ->
            val buf = ByteArray(20)
            val read = raf.read(buf)
            if (read < 20) return null
            val isElf = buf[0] == 0x7F.toByte() &&
                buf[1] == 'E'.code.toByte() &&
                buf[2] == 'L'.code.toByte() &&
                buf[3] == 'F'.code.toByte()
            val is64 = buf[4].toInt() == 2
            val machine = (buf[18].toInt() and 0xFF) or ((buf[19].toInt() and 0xFF) shl 8)
            Header(isElf, is64, machine, machineName(machine))
        }
    }.getOrNull()

    fun isAarch64(path: String): Boolean {
        val h = readHeader(path) ?: return false
        return h.isElf && h.is64Bit && h.machine == EM_AARCH64
    }

    fun machineName(machine: Int): String = when (machine) {
        EM_AARCH64 -> "AArch64(arm64)"
        EM_ARM -> "ARM(32)"
        EM_X86_64 -> "x86-64"
        3 -> "x86"
        else -> "e_machine=$machine"
    }

    private val RECOMPRESS_FORMATS = setOf(
        "gzip", "lz4", "lz4_legacy", "lz4_lg", "lzma", "xz", "bzip2",
    )

    fun compressionFormat(file: File): String? = runCatching {
        val len = file.length()
        if (len < 4L) return null
        val headLen = minOf(len, 64L).toInt()
        val buf = ByteArray(headLen)
        RandomAccessFile(file, "r").use { raf ->
            raf.readFully(buf)
            fun u32le(off: Int): Long = (buf[off].toLong() and 0xFF) or
                ((buf[off + 1].toLong() and 0xFF) shl 8) or
                ((buf[off + 2].toLong() and 0xFF) shl 16) or
                ((buf[off + 3].toLong() and 0xFF) shl 24)
            val magic = u32le(0)
            when {
                (buf[0].toInt() and 0xFF) == 0x1F && (buf[1].toInt() and 0xFF) == 0x8B -> return "gzip"
                magic == 0x184D2204L -> return "lz4"
                magic == 0x184C2102L -> return if (isLz4Lg(file)) "lz4_lg" else "lz4_legacy"
                (buf[0].toInt() and 0xFF) == 0x28 && (buf[1].toInt() and 0xFF) == 0xB5 &&
                    (buf[2].toInt() and 0xFF) == 0x2F && (buf[3].toInt() and 0xFF) == 0xFD -> return "zstd"
                (buf[0].toInt() and 0xFF) == 0xFD && (buf[1].toInt() and 0xFF) == 0x37 &&
                    (buf[2].toInt() and 0xFF) == 0x7A && (buf[3].toInt() and 0xFF) == 0x58 -> return "xz"
                (buf[0].toInt() and 0xFF) == 0x42 && (buf[1].toInt() and 0xFF) == 0x5A &&
                    (buf[2].toInt() and 0xFF) == 0x68 -> return "bzip2"
                (buf[0].toInt() and 0xFF) == 0x89 && (buf[1].toInt() and 0xFF) == 0x4C &&
                    (buf[2].toInt() and 0xFF) == 0x5A && (buf[3].toInt() and 0xFF) == 0x4F -> return "lzop"
            }
            if (len >= 13L && isLzmaAloneHeader(buf)) "lzma" else null
        }
    }.getOrNull()

    fun canRecompress(format: String?): Boolean = format == null || format in RECOMPRESS_FORMATS

    fun isRawArm64Image(file: File): Boolean = runCatching {
        if (file.length() < 64L) return false
        val magic = ByteArray(4)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(0x38)
            raf.readFully(magic)
        }
        magic[0] == 'A'.code.toByte() && magic[1] == 'R'.code.toByte() &&
            magic[2] == 'M'.code.toByte() && magic[3] == 0x64.toByte()
    }.getOrDefault(false)

    private fun isLzmaAloneHeader(buf: ByteArray): Boolean {
        if (buf.size <= 13 || buf[0] != 0x5D.toByte()) return false
        val dict = (buf[1].toLong() and 0xFF) or
            ((buf[2].toLong() and 0xFF) shl 8) or
            ((buf[3].toLong() and 0xFF) shl 16) or
            ((buf[4].toLong() and 0xFF) shl 24)
        if (dict == 0L || (dict and (dict - 1L)) != 0L) return false
        for (i in 5 until 13) if (buf[i] != 0xFF.toByte()) return false
        return true
    }

    private fun isLz4Lg(file: File): Boolean = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val limit = file.length()
            var pos = 4L
            val word = ByteArray(4)
            while (pos + 4L <= limit) {
                raf.seek(pos)
                raf.readFully(word)
                pos += 4L
                val blockSize = (word[0].toLong() and 0xFF) or
                    ((word[1].toLong() and 0xFF) shl 8) or
                    ((word[2].toLong() and 0xFF) shl 16) or
                    ((word[3].toLong() and 0xFF) shl 24)
                if (pos + blockSize > limit) return true
                pos += blockSize
            }
            false
        }
    }.getOrDefault(false)

    fun isAndroidBootImage(file: File): Boolean = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val buf = ByteArray(8)
            if (raf.read(buf) < 8) return false
            String(buf, Charsets.US_ASCII) == "ANDROID!"
        }
    }.getOrDefault(false)

    fun hasAvbFooter(file: File): Boolean = runCatching {
        if (file.length() < 64) return false
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(file.length() - 64)
            val buf = ByteArray(64)
            if (raf.read(buf) < 64) return false
            String(buf, 0, 4, Charsets.US_ASCII) == "AVBf"
        }
    }.getOrDefault(false)

    data class AvbFooter(
        val magic: String,
        val versionMajor: Long,
        val versionMinor: Long,
        val originalImageSize: Long,
        val vbmetaOffset: Long,
        val vbmetaSize: Long,
        val fileLength: Long,
        val raw: ByteArray = ByteArray(0),
    ) {
        fun vbmetaProblem(): String? {
            if (vbmetaOffset <= 0L) return "vbmeta_offset=$vbmetaOffset（非法：为 0 或负数）"
            if (vbmetaSize <= 0L) return "vbmeta_size=$vbmetaSize（非法：为 0）"
            val end = vbmetaOffset + vbmetaSize
            if (vbmetaOffset < 0L || end > fileLength) {
                return "vbmeta 区段越界（offset=$vbmetaOffset, size=$vbmetaSize, len=$fileLength）"
            }
            if (end > fileLength - Elf.AVB_FOOTER_SIZE) {
                return "vbmeta 区段与 AVB footer 重叠（end=$end, footerStart=${fileLength - Elf.AVB_FOOTER_SIZE}）"
            }
            return null
        }

        fun vbmetaStart(): Long? {
            if (vbmetaProblem() != null) return null
            return vbmetaOffset
        }
    }

    fun readAvbFooter(file: File): AvbFooter? {
        val len = file.length()
        if (len < 64L) return null
        val buf = ByteArray(64)
        val ok = runCatching {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(len - 64L)
                raf.read(buf) == 64
            }
        }.getOrDefault(false)
        if (!ok) return null
        val magic = String(buf, 0, 4, Charsets.US_ASCII)
        if (magic != "AVBf") return null

        fun u32be(off: Int): Long =
            ((buf[off].toLong() and 0xFF) shl 24) or
                ((buf[off + 1].toLong() and 0xFF) shl 16) or
                ((buf[off + 2].toLong() and 0xFF) shl 8) or
                (buf[off + 3].toLong() and 0xFF)

        fun u64be(off: Int): Long = (u32be(off) shl 32) or u32be(off + 4)

        return AvbFooter(
            magic = magic,
            versionMajor = u32be(4),
            versionMinor = u32be(8),
            originalImageSize = u64be(12),
            vbmetaOffset = u64be(20),
            vbmetaSize = u64be(28),
            fileLength = len,
            raw = buf.copyOf(),
        )
    }

    fun firstDiffOffset(a: File, b: File, offset: Long, size: Long): Long? {
        if (offset < 0L || size <= 0L) return offset
        return RandomAccessFile(a, "r").use { ra ->
            RandomAccessFile(b, "r").use { rb ->
                if (ra.length() < offset + size || rb.length() < offset + size) {
                    offset
                } else {
                    ra.seek(offset)
                    rb.seek(offset)
                    val bufA = ByteArray(64 * 1024)
                    val bufB = ByteArray(64 * 1024)
                    var consumed = 0L
                    var diff: Long? = null
                    while (consumed < size && diff == null) {
                        val want = minOf(size - consumed, bufA.size.toLong()).toInt()
                        val readA = ra.read(bufA, 0, want)
                        val readB = rb.read(bufB, 0, want)
                        if (readA <= 0 || readA != readB) {
                            diff = offset + consumed
                        } else {
                            var i = 0
                            while (i < readA) {
                                if (bufA[i] != bufB[i]) {
                                    diff = offset + consumed + i
                                    break
                                }
                                i++
                            }
                            consumed += readA
                        }
                    }
                    diff
                }
            }
        }
    }
}
