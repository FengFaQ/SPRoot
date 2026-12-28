package com.sproot.manager.core

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ElfCompressionTest {
    private lateinit var dir: File

    @Before fun setUp() {
        dir = Files.createTempDirectory("sproot-elf-test").toFile()
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    private fun u32le(value: Int) = byteArrayOf(
        (value and 0xff).toByte(),
        ((value ushr 8) and 0xff).toByte(),
        ((value ushr 16) and 0xff).toByte(),
        ((value ushr 24) and 0xff).toByte(),
    )

    private fun write(name: String, bytes: ByteArray) = File(dir, name).apply { writeBytes(bytes) }

    @Test fun distinguishesLz4LegacyAndLz4LgTrailer() {
        val block = u32le(16) + ByteArray(16) { (it + 1).toByte() }
        val legacy = byteArrayOf(0x02, 0x21, 0x4C, 0x18) + block
        assertEquals("lz4_legacy", Elf.compressionFormat(write("legacy.lz4", legacy)))
        val lg = legacy + u32le(4096)
        assertEquals("lz4_lg", Elf.compressionFormat(write("lg.lz4", lg)))
    }

    @Test fun recognizesLzmaAloneAndRejectsUnrecompressibleFormats() {
        val lzma = byteArrayOf(0x5D, 0x00, 0x80.toByte(), 0x00, 0x00) + ByteArray(8) { 0xFF.toByte() } + ByteArray(32) { 0x55 }
        val lzmaFile = write("kernel.lzma", lzma)
        assertEquals("lzma", Elf.compressionFormat(lzmaFile))
        assertTrue(Elf.canRecompress("lzma"))
        assertTrue(Elf.canRecompress("lz4_lg"))

        assertEquals("zstd", Elf.compressionFormat(write("zst", byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte(), 0, 0))))
        assertFalse(Elf.canRecompress("zstd"))
        assertEquals("lzop", Elf.compressionFormat(byteArrayOf(0x89.toByte(), 0x4C, 0x5A, 0x4F, 0, 0x0D, 0x0A, 0x1A, 0x0A).let { write("lzo", it) }))
        assertFalse(Elf.canRecompress("lzop"))
    }

    @Test fun validatesRawArm64MagicInsteadOfTreatingUnknownCompressionAsRaw() {
        val raw = ByteArray(128)
        "ARM".toByteArray().copyInto(raw, 0x38)
        raw[0x3B] = 0x64
        val rawFile = write("Image", raw)
        assertNull(Elf.compressionFormat(rawFile))
        assertTrue(Elf.isRawArm64Image(rawFile))

        val unknownCompressed = ByteArray(128) { 0x5A }
        assertFalse(Elf.isRawArm64Image(write("unknown.bin", unknownCompressed)))
    }
}
