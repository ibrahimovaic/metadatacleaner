package com.example.photometadatacleaner

import android.content.ContentResolver
import android.net.Uri
import java.io.ByteArrayOutputStream

/**
 * Deteksi dasar keberadaan penanda C2PA / Content Credentials pada berkas gambar.
 *
 * Catatan: ini hanya pemeriksaan penanda (marker) tingkat dasar, BUKAN verifikasi
 * kriptografis tanda tangan manifest C2PA penuh. Untuk verifikasi resmi,
 * gunakan alat Content Credentials / c2pa-rs.
 */
object C2paReader {

    private val MARKERS = listOf(
        "c2pa".toByteArray(Charsets.US_ASCII),
        "jumb".toByteArray(Charsets.US_ASCII),
        "claim_generator".toByteArray(Charsets.US_ASCII),
        "c2pa.actions".toByteArray(Charsets.US_ASCII),
        "Content Credentials".toByteArray(Charsets.US_ASCII)
    )

    fun inspect(resolver: ContentResolver, uri: Uri): String {
        return try {
            val bytes = resolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var total = 0
                val limit = 8 * 1024 * 1024
                while (total < limit) {
                    val n = input.read(buf, 0, minOf(buf.size, limit - total))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toByteArray()
            } ?: return "C2PA: gagal membaca berkas."

            val found = MARKERS.filter { marker -> contains(bytes, marker) }
                .map { String(it, Charsets.US_ASCII) }
                .distinct()

            if (found.isEmpty()) {
                "C2PA / Content Credentials: tidak ada penanda dasar yang ditemukan."
            } else {
                "C2PA / Content Credentials: penanda terdeteksi (${found.joinToString(", ")}).\n" +
                    "Ini deteksi dasar, bukan verifikasi tanda tangan kriptografis."
            }
        } catch (e: Exception) {
            "C2PA: gagal memeriksa (${e.message})"
        }
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || needle.size > haystack.size) return false
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }
}
