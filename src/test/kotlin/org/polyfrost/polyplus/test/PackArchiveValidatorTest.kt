package org.polyfrost.polyplus.test

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.polyfrost.polyplus.client.party.PackArchiveValidator
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PackArchiveValidatorTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `accepts valid resource pack with matching sha256`() {
        val zip = tempDir.resolve("valid.zip")
        ZipOutputStream(Files.newOutputStream(zip)).use { out ->
            out.putNextEntry(ZipEntry("pack.mcmeta"))
            out.write("""{"pack":{"pack_format":48,"description":"test"}}""".toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("assets/minecraft/sounds/music/game/calm1.ogg"))
            out.write(ByteArray(256) { 7 })
            out.closeEntry()
        }
        val expectedHash = PackArchiveValidator.sha256Hex(zip)
        val result = PackArchiveValidator.validate(zip, expectedSha256Hex = expectedHash)
        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrThrow().entryCount)
        assertEquals(expectedHash, result.getOrThrow().sha256Hex)
    }

    @Test
    fun `rejects path traversal and absolute paths`() {
        assertFalse(PackArchiveValidator.isSafeEntryName("../evil.txt"))
        assertFalse(PackArchiveValidator.isSafeEntryName("assets/../../evil.txt"))
        assertFalse(PackArchiveValidator.isSafeEntryName("/etc/passwd"))
        assertFalse(PackArchiveValidator.isSafeEntryName("C:\\Windows\\win.ini"))

        val zip = tempDir.resolve("traversal.zip")
        ZipOutputStream(Files.newOutputStream(zip)).use { out ->
            out.putNextEntry(ZipEntry("pack.mcmeta"))
            out.write("{}".toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("assets/../../../escape.txt"))
            out.write("x".toByteArray())
            out.closeEntry()
        }
        val result = PackArchiveValidator.validate(zip)
        assertTrue(result.isFailure)
    }

    @Test
    fun `rejects sha256 mismatch and missing pack mcmeta`() {
        val noMeta = tempDir.resolve("nometa.zip")
        ZipOutputStream(Files.newOutputStream(noMeta)).use { out ->
            out.putNextEntry(ZipEntry("assets/test.ogg"))
            out.write(byteArrayOf(1, 2, 3))
            out.closeEntry()
        }
        assertTrue(PackArchiveValidator.validate(noMeta).isFailure)

        val valid = tempDir.resolve("hashcheck.zip")
        ZipOutputStream(Files.newOutputStream(valid)).use { out ->
            out.putNextEntry(ZipEntry("pack.mcmeta"))
            out.write("{}".toByteArray())
            out.closeEntry()
        }
        assertTrue(PackArchiveValidator.validate(valid, expectedSha256Hex = "0".repeat(64)).isFailure)
    }

    @Test
    fun `rejects entry count and expanded size limits`() {
        val zip = tempDir.resolve("many.zip")
        ZipOutputStream(Files.newOutputStream(zip)).use { out ->
            out.putNextEntry(ZipEntry("pack.mcmeta"))
            out.write("{}".toByteArray())
            out.closeEntry()
            for (i in 0..10) {
                out.putNextEntry(ZipEntry("assets/f$i.txt"))
                out.write("abc".toByteArray())
                out.closeEntry()
            }
        }
        assertTrue(PackArchiveValidator.validate(zip, maxEntryCount = 5).isFailure)
        assertTrue(PackArchiveValidator.validate(zip, maxExpandedBytes = 10).isFailure)
    }
}
