package com.example.photometadatacleaner

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale

data class MetadataBlock(
    val type: String,
    val offset: Long,
    val size: Long,
    val digest: String
)

data class ContainerAuditResult(
    val fileName: String,
    val fileSize: Long,
    val fileSha256: String,
    val blocks: List<MetadataBlock>,
    val summary: String
)

data class AuditComparison(
    val byteIdentical: Boolean,
    val summary: String
)

/** Inventarisasi blok metadata/kredensial pada level container, tanpa mengubah berkas. */
object ContainerAudit {

    fun audit(resolver: ContentResolver, uri: Uri, cacheDir: File): ContainerAuditResult {
        val tmp = File(cacheDir, "audit_${System.currentTimeMillis()}.bin")
        val name = queryName(resolver, uri) ?: "media"
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tmp).use { output -> input.copyTo(output) }
        }
        try {
            val sha = sha256File(tmp)
            val blocks = when {
                isJpeg(tmp) -> auditJpeg(tmp)
                isPng(tmp) -> auditPng(tmp)
                isBmff(tmp) -> auditBmff(tmp)
                else -> auditGeneric(tmp)
            }
            val sb = StringBuilder()
            sb.append("Berkas: $name\n")
            sb.append("Ukuran: ${tmp.length()} byte\n")
            sb.append("SHA-256: $sha\n")
            sb.append("Blok metadata/kredensial terdeteksi: ${blocks.size}\n")
            for (b in blocks.take(80)) {
                sb.append("  • ${b.type} @${b.offset} (${b.size} byte) sha256:${b.digest.take(16)}\n")
            }
            if (blocks.size > 80) sb.append("  … dan ${blocks.size - 80} blok lainnya\n")
            return ContainerAuditResult(name, tmp.length(), sha, blocks, sb.toString())
        } finally {
            tmp.delete()
        }
    }

    fun compare(original: ContainerAuditResult, copy: ContainerAuditResult): AuditComparison {
        val identical = original.fileSha256 == copy.fileSha256 && original.fileSize == copy.fileSize
        fun key(b: MetadataBlock) = "${b.type}|${b.size}|${b.digest}"
        val a = original.blocks.map(::key).toSet()
        val b = copy.blocks.map(::key).toSet()
        val removed = a - b
        val added = b - a
        val sb = StringBuilder()
        sb.append("AUDIT BYTE-LEVEL ORIGINAL vs SALINAN\n")
        sb.append("Byte-identical: ${if (identical) "YA" else "TIDAK"}\n")
        sb.append("SHA-256 asli : ${original.fileSha256}\n")
        sb.append("SHA-256 salin: ${copy.fileSha256}\n")
        sb.append("Blok metadata asli: ${original.blocks.size}, salinan: ${copy.blocks.size}\n")
        sb.append("Blok dihapus: ${removed.size}, ditambah: ${added.size}\n")
        if (removed.isNotEmpty()) sb.append("  Dihapus: ${removed.take(10).joinToString(", ")}\n")
        if (added.isNotEmpty()) sb.append("  Ditambah: ${added.take(10).joinToString(", ")}\n")
        sb.append(
            if (identical && removed.isEmpty() && added.isEmpty())
                "Kesimpulan: salinan utuh; EXIF / C2PA / blok kontainer asli tidak ada yang dihapus atau diubah."
            else
                "Kesimpulan: salinan berbeda dari asli; jangan dipakai sebagai bukti master kamera yang utuh."
        )
        return AuditComparison(identical && removed.isEmpty() && added.isEmpty(), sb.toString())
    }

    private fun isJpeg(f: File): Boolean = f.useBytes(0, 3) { b, n -> n >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() }

    private fun isPng(f: File): Boolean = f.useBytes(0, 8) { b, n ->
        n >= 8 && b[0] == 0x89.toByte() && String(b, 1, 3, Charsets.US_ASCII) == "PNG"
    }

    private fun isBmff(f: File): Boolean = f.useBytes(4, 4) { b, n ->
        n >= 4 && when (String(b, 0, 4, Charsets.US_ASCII)) {
            "ftyp", "moov", "mdat", "wide", "heic", "heix" -> true
            else -> false
        }
    }

    private fun auditJpeg(f: File): List<MetadataBlock> {
        val out = ArrayList<MetadataBlock>()
        RandomAccessFile(f, "r").use { raf ->
            if (raf.length() < 4) return emptyList()
            raf.seek(2)
            var guard = 0
            while (guard++ < 2000) {
                val pos = raf.filePointer
                if (pos + 2 > raf.length()) break
                if (raf.readByte() != 0xFF.toByte()) break
                var marker = raf.readByte().toInt() and 0xFF
                while (marker == 0xFF) marker = raf.readByte().toInt() and 0xFF
                if (marker == 0xD9 || marker == 0xDA) break // EOI / SOS
                if (marker == 0x01 || marker in 0xD0..0xD7) continue
                val lenBytes = raf.readBE16()
                if (lenBytes < 2) break
                val payloadLen = (lenBytes - 2).toLong()
                val payloadStart = raf.filePointer
                if (payloadStart + payloadLen > raf.length()) break
                val label = if (marker in 0xE0..0xEF) classifyApp(raf, payloadStart, payloadLen) else "marker_0x${"%02X".format(marker)}"
                if (marker in 0xE0..0xEF || marker == 0xFE || marker == 0xDB || marker == 0xC0 || marker == 0xC2) {
                    val digest = sha256Range(raf, payloadStart, minOf(payloadLen, 262144L))
                    out.add(MetadataBlock(label, pos, 2 + lenBytes.toLong(), digest))
                }
                val next = payloadStart + payloadLen
                if (next <= pos) break
                raf.seek(next)
            }
        }
        return out
    }

    private fun classifyApp(raf: RandomAccessFile, start: Long, len: Long): String {
        val head = ByteArray(minOf(len, 96).toInt())
        val saved = raf.filePointer
        raf.seek(start)
        raf.readFully(head)
        raf.seek(saved)
        val s = String(head, Charsets.ISO_8859_1)
        return when {
            s.startsWith("Exif\u0000\u0000") -> "APP1_EXIF"
            s.startsWith("http://ns.adobe.com/xap/1.0/") -> "APP1_XMP"
            s.startsWith("Photoshop 3.0\u0000") -> "APP13_IPTC"
            s.startsWith("ICC_PROFILE\u0000") -> "APP2_ICC"
            s.contains("c2pa") || s.contains("jumb") || s.startsWith("JP") -> "APP11_JUMBF_C2PA"
            s.contains("Content Credentials") -> "APP_C2PA"
            s.startsWith("http://ns.adobe.com/xmp/extension/") -> "APP1_XMP_EXT"
            else -> "APP_${s.take(16).replace(Regex("[^A-Za-z0-9_/-]"), "_")}"
        }
    }

    private fun auditPng(f: File): List<MetadataBlock> {
        val out = ArrayList<MetadataBlock>()
        RandomAccessFile(f, "r").use { raf ->
            raf.seek(8)
            var guard = 0
            while (guard++ < 2000) {
                val pos = raf.filePointer
                if (pos + 8 > raf.length()) break
                val len = raf.readBE32()
                if (len < 0 || pos + 12 + len > raf.length()) break
                val typeBytes = ByteArray(4)
                raf.readFully(typeBytes)
                val type = String(typeBytes, Charsets.US_ASCII)
                val dataStart = raf.filePointer
                val interesting = type in setOf(
                    "eXIf", "iTXt", "tEXt", "zTXt", "iCCP", "tIME", "caBX", "caNv", "cICP", "sRGB", "pHYs"
                ) || type[0].isLowerCase() && (type[0] == 'c' || type[0] == 'i' || type[0] == 't')
                if (interesting) {
                    out.add(MetadataBlock("PNG_$type", pos, 12 + len, sha256Range(raf, dataStart, minOf(len.toLong(), 262144L))))
                }
                if (type == "IEND") break
                val next = dataStart + len.toLong() + 4
                if (next <= pos) break
                raf.seek(next)
            }
        }
        return out
    }

    private fun auditBmff(f: File): List<MetadataBlock> {
        val out = ArrayList<MetadataBlock>()
        RandomAccessFile(f, "r").use { raf ->
            walkBmff(raf, 0, raf.length(), 0, out)
        }
        return out
    }

    private fun walkBmff(raf: RandomAccessFile, from: Long, end: Long, depth: Int, out: MutableList<MetadataBlock>) {
        if (depth > 3 || out.size > 400) return
        var pos = from
        var guard = 0
        while (pos + 8 <= end && guard++ < 400) {
            raf.seek(pos)
            val head = ByteArray(8)
            if (raf.read(head) < 8) break
            var size = be32(head, 0).toLong() and 0xFFFFFFFFL
            val type = String(head, 4, 4, Charsets.US_ASCII)
            var headerLen = 8L
            if (size == 1L) {
                val ext = ByteArray(8)
                if (raf.read(ext) < 8) break
                size = (be32(ext, 0).toLong() and 0xFFFFFFFFL).shl(32) or (be32(ext, 4).toLong() and 0xFFFFFFFFL)
                headerLen = 16L
            } else if (size == 0L) {
                size = end - pos
            }
            if (size < headerLen || pos + size > end) break
            val interesting = type in setOf(
                "ftyp", "uuid", "udta", "meta", "ilst", "mdta", "keys", "mvhd", "cmov", "c2pa", "free", "skip"
            )
            if (interesting) {
                val dataStart = pos + headerLen
                val digest = sha256Range(raf, dataStart, minOf(size - headerLen, 262144L))
                val label = if (type == "uuid") "BMFF_uuid (${uuidHint(raf, dataStart, size - headerLen)})" else "BMFF_$type"
                out.add(MetadataBlock(label, pos, size, digest))
            }
            if (type == "moov" || type == "udta" || type == "meta" || (type == "trak" && depth < 2)) {
                val innerStart = pos + headerLen + (if (type == "meta") 4L else 0L)
                if (innerStart + 8 <= pos + size) {
                    walkBmff(raf, innerStart, pos + size, depth + 1, out)
                }
            }
            pos += size
        }
    }

    private fun uuidHint(raf: RandomAccessFile, start: Long, len: Long): String {
        if (len < 16) return "pendek"
        val b = ByteArray(16)
        val saved = raf.filePointer
        raf.seek(start)
        raf.readFully(b)
        raf.seek(saved)
        val hex = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        return if (hex == "6332706100110010800000aa00389b71" || hex.contains("c2pa")) "C2PA" else hex.take(12)
    }

    private fun auditGeneric(f: File): List<MetadataBlock> {
        val out = ArrayList<MetadataBlock>()
        val max = minOf(f.length(), 2L * 1024 * 1024).toInt()
        val bytes = ByteArray(max)
        RandomAccessFile(f, "r").use { raf -> raf.readFully(bytes) }
        for (marker in listOf("c2pa", "jumb", "Exif", "xmp", "ICC_PROFILE", "Photoshop", "Content Credentials")) {
            val idx = indexOf(bytes, marker.toByteArray(Charsets.US_ASCII))
            if (idx >= 0) out.add(MetadataBlock("STR_$marker", idx.toLong(), marker.length.toLong(), sha256Bytes(marker.toByteArray())))
        }
        return out
    }

    private fun <T> File.useBytes(offset: Long, len: Int, block: (ByteArray, Int) -> T): T {
        val buf = ByteArray(len)
        val n = RandomAccessFile(this, "r").use { raf ->
            raf.seek(offset)
            raf.read(buf, 0, len)
        }
        return block(buf, if (n < 0) 0 else n)
    }

    private fun RandomAccessFile.readBE16(): Int {
        val b = ByteArray(2)
        if (read(b) < 2) return -1
        return (b[0].toInt() and 0xFF shl 8) or (b[1].toInt() and 0xFF)
    }

    private fun RandomAccessFile.readBE32(): Long {
        val b = ByteArray(4)
        if (read(b) < 4) return -1
        return be32(b, 0)
    }

    private fun be32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF shl 24) or (b[o + 1].toLong() and 0xFF shl 16) or
            (b[o + 2].toLong() and 0xFF shl 8) or (b[o + 3].toLong() and 0xFF)

    private fun sha256Range(raf: RandomAccessFile, start: Long, len: Long): String {
        val md = MessageDigest.getInstance("SHA-256")
        val saved = raf.filePointer
        raf.seek(start)
        val buf = ByteArray(64 * 1024)
        var remain = len
        while (remain > 0) {
            val n = raf.read(buf, 0, minOf(buf.size.toLong(), remain).toInt())
            if (n <= 0) break
            md.update(buf, 0, n)
            remain -= n
        }
        raf.seek(saved)
        return hex(md.digest())
    }

    private fun sha256File(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        RandomAccessFile(f, "r").use { raf ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = raf.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return hex(md.digest())
    }

    private fun sha256Bytes(b: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(b))

    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || needle.size > haystack.size) return -1
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun queryName(resolver: ContentResolver, uri: Uri): String? = try {
        resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) { null }
}
