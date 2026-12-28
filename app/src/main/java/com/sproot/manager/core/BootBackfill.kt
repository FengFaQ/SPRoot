package com.sproot.manager.core

import java.io.File
import java.io.RandomAccessFile

/** In-place v3/v4 kernel replacement: every byte outside the kernel segment is immutable. */
internal object BootBackfill {
    internal data class BootLayout(
        val version: Int,
        val pageSize: Long,
        val headerSize: Long,
        val kernelOffset: Long,
        val kernelSize: Long,
        val ramdiskOffset: Long,
        val ramdiskSize: Long,
    )

    internal data class BootLayoutResult(val layout: BootLayout?, val error: String?)

    private fun alignUp(value: Long, alignment: Long): Long =
        ((value + alignment - 1L) / alignment) * alignment

    fun parseLayout(file: File): BootLayoutResult = runCatching {
        val fileLen = file.length()
        if (fileLen < 64L) return BootLayoutResult(null, "boot.img 过小（${fileLen} B < 64 B）")
        val head = ByteArray(64)
        val read = runCatching {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(0)
                raf.readFully(head)
                true
            }
        }.getOrElse { false }
        if (!read) return BootLayoutResult(null, "读取 boot header 失败：${file.canonicalPath}")
        if (String(head, 0, 8, Charsets.US_ASCII) != "ANDROID!") {
            return BootLayoutResult(null, "不是 Android boot image（缺少 ANDROID! 魔数）")
        }
        fun u32le(off: Int): Long = (head[off].toLong() and 0xFF) or
            ((head[off + 1].toLong() and 0xFF) shl 8) or
            ((head[off + 2].toLong() and 0xFF) shl 16) or
            ((head[off + 3].toLong() and 0xFF) shl 24)
        val version = u32le(40).toInt()
        if (version !in 3..4) {
            return BootLayoutResult(null, "原地回填只支持 boot header v3/v4（当前 v$version）；旧版 boot header 请保留原镜像并反馈")
        }
        val pageSize = 4096L
        val headerSize = u32le(20)
        val expectedHeaderSize = if (version == 4) 1584L else 1580L
        if (headerSize != expectedHeaderSize) {
            return BootLayoutResult(null, "boot header header_size=$headerSize 与 v$version 期望值 $expectedHeaderSize 不一致（非法）")
        }
        if (fileLen < expectedHeaderSize) {
            return BootLayoutResult(null, "boot header v$version 被截断（文件 ${fileLen} B < 头长度 $expectedHeaderSize B）")
        }
        val kernelSize = u32le(8)
        val ramdiskSize = u32le(12)
        if (kernelSize <= 0L) return BootLayoutResult(null, "boot header kernel_size=0")
        val kernelOffset = pageSize
        if (kernelSize > fileLen - kernelOffset) {
            return BootLayoutResult(null, "kernel 段越界：offset=$kernelOffset size=$kernelSize file=$fileLen")
        }
        val ramdiskOffset = kernelOffset + alignUp(kernelSize, pageSize)
        if (ramdiskSize > 0L) {
            if (ramdiskOffset > fileLen || ramdiskSize > fileLen - ramdiskOffset) {
                return BootLayoutResult(null, "ramdisk 段越界：offset=$ramdiskOffset size=$ramdiskSize file=$fileLen")
            }
        }
        if (version == 4) {
            val signatureSize = RandomAccessFile(file, "r").use { raf ->
                raf.seek(1580)
                byteArrayOf(raf.readByte(), raf.readByte(), raf.readByte(), raf.readByte())
            }
            val sigSize = signatureSize.foldIndexed(0L) { index, acc, byte ->
                acc or ((byte.toLong() and 0xFF) shl (index * 8))
            }
            if (sigSize > 0L) {
                val sigOffset = alignUp(ramdiskOffset + ramdiskSize, pageSize)
                if (sigOffset > fileLen || sigSize > fileLen - sigOffset) {
                    return BootLayoutResult(null, "boot signature 越界：offset=$sigOffset size=$sigSize file=$fileLen")
                }
            }
        }
        return BootLayoutResult(
            BootLayout(
                version = version,
                pageSize = pageSize,
                headerSize = headerSize,
                kernelOffset = kernelOffset,
                kernelSize = kernelSize,
                ramdiskOffset = ramdiskOffset,
                ramdiskSize = ramdiskSize,
            ),
            null,
        )
    }.getOrElse { t ->
        BootLayoutResult(null, "读取 boot header 失败：${t.javaClass.simpleName}: ${t.message}")
    }

    fun write(input: File, kernelFile: File, kernelDtb: File?, layout: BootLayout, output: File): String? {
        val dtbBytes = kernelDtb?.length() ?: 0L
        if (kernelFile.length() + dtbBytes != layout.kernelSize) {
            return "原地回填 kernel 长度不符：boot header kernel_size=${layout.kernelSize} B，" +
                "待写入 kernel=${kernelFile.length()} B" +
                (if (dtbBytes > 0L) " + kernel_dtb=$dtbBytes B" else "") + "。"
        }
        if (output.exists() && !output.delete()) return "无法清理已有产物：${output.absolutePath}"
        return runCatching {
            input.inputStream().use { ins ->
                output.outputStream().use { outs -> ins.copyTo(outs) }
            }
            RandomAccessFile(output, "rw").use { raf ->
                if (raf.length() != input.length()) {
                    return@runCatching "复制后长度不符：输入 ${input.length()} B，产物 ${raf.length()} B"
                }
                raf.seek(layout.kernelOffset)
                val buf = ByteArray(1 shl 16)
                fun copyIn(file: File) {
                    file.inputStream().use { ins ->
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            raf.write(buf, 0, n)
                        }
                    }
                }
                copyIn(kernelFile)
                if (kernelDtb != null && dtbBytes > 0L) copyIn(kernelDtb)
                val end = layout.kernelOffset + layout.kernelSize
                if (raf.length() != input.length() || end > raf.length()) {
                    return@runCatching "写入后产物长度异常：${raf.length()} B（期望 ${input.length()} B）"
                }
                raf.fd.sync()
            }
            null
        }.getOrElse { t ->
            runCatching { if (output.exists()) output.delete() }
            "原地回填异常：${t.javaClass.simpleName}: ${t.message}"
        }
    }

    fun verifyKernelSegment(
        image: File,
        kernelFile: File,
        kernelDtb: File?,
        layout: BootLayout,
    ): String? {
        val expectedBytes = kernelFile.length() + (kernelDtb?.length() ?: 0L)
        if (expectedBytes != layout.kernelSize) {
            return "期望 kernel 段长度=$expectedBytes 与 boot header kernel_size=${layout.kernelSize} 不符"
        }
        return runCatching {
            RandomAccessFile(image, "r").use { img ->
                if (layout.kernelOffset + layout.kernelSize > img.length()) {
                    return@runCatching "产物 kernel 段越界"
                }
                val buf = ByteArray(64 * 1024)
                var position = layout.kernelOffset
                fun compareFile(file: File): String? {
                    file.inputStream().use { ins ->
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            val disk = ByteArray(n)
                            img.seek(position)
                            img.readFully(disk)
                            for (i in 0 until n) {
                                if (disk[i] != buf[i]) {
                                    return "kernel 段在文件偏移 $position 不一致（相对段起点 +${position - layout.kernelOffset}）"
                                }
                            }
                            position += n
                        }
                    }
                    return null
                }
                compareFile(kernelFile)?.let { return@runCatching it }
                if (kernelDtb != null && kernelDtb.length() > 0L) {
                    compareFile(kernelDtb)?.let { return@runCatching "kernel_dtb 不匹配：$it" }
                }
                if (position != layout.kernelOffset + layout.kernelSize) {
                    return@runCatching "kernel 段只写入到 $position，未到段尾 ${layout.kernelOffset + layout.kernelSize}"
                }
                null
            }
        }.getOrElse { "kernel 段逐字节比对失败：${it.javaClass.simpleName}: ${it.message}" }
    }

    fun verifyOnlyKernelChanged(input: File, output: File, kernelStart: Long, kernelBytes: Long): String? {
        if (kernelBytes <= 0L) return "kernel 长度非法：$kernelBytes"
        if (kernelStart < 0L || kernelStart >= input.length()) return "kernel 段起点非法：$kernelStart"
        if (input.length() != output.length()) {
            return "输入 ${input.length()} B，产物 ${output.length()} B，必须严格等长"
        }
        val kernelEnd = kernelStart + kernelBytes
        if (kernelEnd > input.length()) return "kernel 段越界：[$kernelStart, $kernelEnd)"
        return runCatching {
            RandomAccessFile(input, "r").use { a ->
                RandomAccessFile(output, "r").use { b ->
                    val left = ByteArray(64 * 1024)
                    val right = ByteArray(left.size)
                    var offset = 0L
                    while (offset < input.length()) {
                        val count = minOf(left.size.toLong(), input.length() - offset).toInt()
                        a.seek(offset)
                        b.seek(offset)
                        a.readFully(left, 0, count)
                        b.readFully(right, 0, count)
                        for (i in 0 until count) {
                            val absolute = offset + i
                            if (absolute in kernelStart until kernelEnd) continue
                            if (left[i] != right[i]) {
                                return@runCatching "首个非 kernel 差异：文件绝对偏移 $absolute（0x${absolute.toString(16)}）"
                            }
                        }
                        offset += count
                    }
                    null
                }
            }
        }.getOrElse { "字节比对失败：${it.javaClass.simpleName}: ${it.message}" }
    }
}
