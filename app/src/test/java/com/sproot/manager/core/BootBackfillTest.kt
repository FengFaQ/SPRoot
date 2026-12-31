package com.sproot.manager.core

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BootBackfillTest {
    private lateinit var dir: File

    @Before fun setUp() {
        dir = Files.createTempDirectory("sproot-boot-test").toFile()
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    private fun u32(target: ByteArray, offset: Int, value: Int) {
        for (i in 0 until 4) target[offset + i] = ((value ushr (8 * i)) and 0xff).toByte()
    }

    private fun image(version: Int, kernel: ByteArray, ramdisk: ByteArray = byteArrayOf(), signature: ByteArray = byteArrayOf()): File {
        val headerSize = if (version == 4) 1584 else 1580
        val data = ByteArray(4096 + kernel.size + 4096 + ramdisk.size + 4096 + signature.size + 256 + 64) { (it % 251).toByte() }
        "ANDROID!".toByteArray().copyInto(data)
        u32(data, 8, kernel.size)
        u32(data, 12, ramdisk.size)
        u32(data, 20, headerSize)
        u32(data, 40, version)
        if (version == 4) u32(data, 1580, signature.size)
        kernel.copyInto(data, 4096)
        ramdisk.copyInto(data, 4096 + ((kernel.size + 4095) / 4096) * 4096)
        signature.copyInto(data, 4096 + ((kernel.size + 4095) / 4096) * 4096 + ((ramdisk.size + 4095) / 4096) * 4096)
        return File(dir, "boot-v$version.img").apply { writeBytes(data) }
    }

    @Test fun acceptsV3AndV4AndBackfillsWithinKernelSlot() {
        for (version in 3..4) {
            val kernel = ByteArray(8192) { (it * 17).toByte() }
            val input = image(version, kernel, ByteArray(97) { 1 }, if (version == 4) ByteArray(11) { 2 } else byteArrayOf())
            val layout = BootBackfill.parseLayout(input)
            assertNull("v$version", layout.error)
            val bootLayout = layout.layout ?: error("v$version layout missing: ${layout.error}")
            assertEquals(version, bootLayout.version)
            val patched = ByteArray(kernel.size) { (it * 17 + 1).toByte() }
            val kernelFile = File(dir, "kernel-v$version").apply { writeBytes(patched) }
            val output = File(dir, "new-v$version.img")
            assertNull(BootBackfill.write(input, kernelFile, null, bootLayout, output))
            val expected = input.readBytes()
            patched.copyInto(expected, 4096)
            assertArrayEquals(expected, output.readBytes())
            assertNull(BootBackfill.verifyOnlyKernelChanged(input, output, 4096, kernel.size.toLong()))
        }
    }

    @Test fun compressedKernelResizeKeepsRamdiskVbmetaAndFooterBytes() {
        val kernel = ByteArray(6000) { 7 }
        val ramdisk = ByteArray(1000) { 9 }
        val input = image(4, kernel, ramdisk, ByteArray(64) { 3 })
        val before = input.readBytes()
        val layout = BootBackfill.parseLayout(input).layout!!
        // Shrink and also grow the compressed payload (both smaller than the 8192-byte slot).
        for (newSize in intArrayOf(5200, 7900)) {
            val payload = ByteArray(newSize) { 21 }
            val kernelFile = File(dir, "compressed-$newSize").apply { writeBytes(payload) }
            val output = File(dir, "out-$newSize.img")
            assertNull(BootBackfill.write(input, kernelFile, null, layout, output))
            assertEquals(newSize.toLong(), BootBackfill.readHeaderKernelSize(output))
            assertNull(BootBackfill.verifyKernelSegment(output, kernelFile, null, layout))
            assertNull(
                BootBackfill.verifyAllowedDiff(
                    input, output, layout.kernelOffset, layout.kernelSlotBytes, headerKernelSizeChangedAllowed = true,
                )
            )
            // Everything from ramdisk_offset to EOF (ramdisk, signature, vbmeta, AVB footer) must be byte-identical.
            assertArrayEquals(
                before.copyOfRange(layout.ramdiskOffset.toInt(), before.size),
                output.readBytes().copyOfRange(layout.ramdiskOffset.toInt(), before.size),
            )
        }
    }

    @Test fun rejectsKernelOverflowBeyondOriginalSlotWithoutOutput() {
        val input = image(4, ByteArray(5000) { 1 }, ByteArray(300) { 2 })
        val layout = BootBackfill.parseLayout(input).layout!!
        val kernel = File(dir, "huge-kernel").apply { writeBytes(ByteArray(9000)) }
        val output = File(dir, "should-not-exist.img")
        assertNotNull(BootBackfill.write(input, kernel, null, layout, output))
        assertTrue(!output.exists())
    }

    @Test fun backfillsKernelAndAttachedDtbContiguously() {
        val originalKernel = ByteArray(4096) { 3 }
        val originalDtb = ByteArray(512) { 4 }
        val input = image(4, originalKernel + originalDtb)
        val layout = BootBackfill.parseLayout(input).layout!!
        assertEquals(4608L, layout.kernelSize)
        val kernel = File(dir, "kernel").apply { writeBytes(ByteArray(4100) { 5 }) }
        val dtb = File(dir, "kernel_dtb").apply { writeBytes(originalDtb) }
        val output = File(dir, "new.img")
        assertNull(BootBackfill.write(input, kernel, dtb, layout, output))
        assertEquals(4100L + 512L, BootBackfill.readHeaderKernelSize(output))
        assertNull(BootBackfill.verifyKernelSegment(output, kernel, dtb, layout))
        val outBytes = output.readBytes()
        assertArrayEquals(originalDtb, outBytes.copyOfRange(4096 + 4100, 4096 + 4100 + 512))
    }

    @Test fun rejectsBadMagicVersionHeaderAndTruncation() {
        val valid = image(4, ByteArray(64) { 1 })
        assertNotNull(BootBackfill.parseLayout(File(dir, "missing")).error)
        val badMagic = valid.readBytes().also { it[0] = 0 }
        val file = File(dir, "bad.img").apply { writeBytes(badMagic) }
        assertTrue(BootBackfill.parseLayout(file).error!!.contains("ANDROID!"))
        for ((offset, value) in listOf(40 to 2, 40 to 5, 20 to 1580, 8 to 0, 8 to Int.MAX_VALUE, 12 to Int.MAX_VALUE, 1580 to Int.MAX_VALUE)) {
            val invalid = valid.readBytes().also { u32(it, offset, value) }
            file.writeBytes(invalid)
            assertNotNull("offset=$offset value=$value", BootBackfill.parseLayout(file).error)
        }
        file.writeBytes(valid.readBytes().copyOf(63))
        assertNotNull(BootBackfill.parseLayout(file).error)
    }

    @Test fun detectsEveryImmutableImageRegion() {
        val input = image(4, ByteArray(65536) { 7 }, ByteArray(100) { 8 }, ByteArray(32) { 9 })
        val original = input.readBytes()
        val output = File(dir, "tampered.img")
        for (offset in listOf(0, 8, 12, 4095, 4096 + 65536, original.size - 100, original.size - 64, original.size - 1)) {
            val changed = original.copyOf().also { it[offset] = (it[offset].toInt() xor 1).toByte() }
            output.writeBytes(changed)
            val error = BootBackfill.verifyOnlyKernelChanged(input, output, 4096, 65536)
            assertNotNull("strict offset=$offset", error)
            val allowed = BootBackfill.verifyAllowedDiff(input, output, 4096, 65536, headerKernelSizeChangedAllowed = offset in 8..11)
            if (offset in 8..11) assertNull(allowed) else assertNotNull(allowed)
        }
        output.writeBytes(original)
        assertNull(BootBackfill.verifyOnlyKernelChanged(input, output, 4096, 65536))
        output.appendBytes(byteArrayOf(0))
        assertNotNull(BootBackfill.verifyOnlyKernelChanged(input, output, 4096, 65536))
        assertNotNull(BootBackfill.verifyOnlyKernelChanged(input, output, 4096, original.size.toLong()))
    }

    @Test fun rejectsEmptyKernelWithoutProducingOutput() {
        val input = image(4, ByteArray(4096) { 1 })
        val layout = BootBackfill.parseLayout(input).layout!!
        val kernel = File(dir, "empty-kernel").apply { writeBytes(ByteArray(0)) }
        val output = File(dir, "new.img")
        assertNotNull(BootBackfill.write(input, kernel, null, layout, output))
        assertTrue(!output.exists())
    }

    @Test fun verifyKernelSegmentCatchesAttachedDtbCorruption() {
        val kernelBytes = ByteArray(4096) { 11 }
        val dtbBytes = ByteArray(512) { 12 }
        val input = image(4, kernelBytes + dtbBytes)
        val layout = BootBackfill.parseLayout(input).layout!!
        val kernel = File(dir, "kernel").apply { writeBytes(ByteArray(4096) { 13 }) }
        val dtb = File(dir, "kernel_dtb").apply { writeBytes(dtbBytes) }
        val output = File(dir, "new.img")
        assertNull(BootBackfill.write(input, kernel, dtb, layout, output))
        assertNull(BootBackfill.verifyKernelSegment(output, kernel, dtb, layout))

        val corrupted = output.readBytes()
        corrupted[4096 + 4096 + 100] = 0x7F
        output.writeBytes(corrupted)
        assertNull(BootBackfill.verifyOnlyKernelChanged(input, output, 4096, layout.kernelSlotBytes))
        assertNotNull(BootBackfill.verifyKernelSegment(output, kernel, dtb, layout))
    }
}
