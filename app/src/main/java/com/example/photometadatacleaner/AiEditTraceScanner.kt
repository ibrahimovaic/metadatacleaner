package com.example.photometadatacleaner

import android.content.ContentResolver
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Locale

data class AiTraceResult(
    val summary: String,
    val strongHits: List<String>,
    val infoHits: List<String>,
    val cameraHits: List<String>
)

/**
 * Pemeriksaan jejak edit generatif berdasarkan teks metadata (EXIF, XMP, string
 * kontainer, dan aksi C2PA). BUKAN deteksi piksel / classifier AI, dan tidak
 * dapat membuktikan secara mutlak ada atau tidaknya edit AI.
 */
object AiEditTraceScanner {

    private val GENERATIVE_PATTERNS = listOf(
        "generative edit", "generative fill", "generate", "generated", "generative",
        "synthid", "trainedalgorithmicmedia", "compositewithtrainedalgorithmicmedia",
        "algorithmicmedia", "photo assist", "galaxy ai", "object eraser",
        "ai upscale", "super resolution", "ai denoise", "background removal",
        "inpaint", "outpaint", "firefly", "midjourney", "stable diffusion",
        "dall-e", "chatgpt", "gemini", "sora", "runway", "ai erase",
        "com.adobe.generative", "com.samsung.ai", "synthetic"
    )

    private val EDIT_INFO_PATTERNS = listOf(
        "c2pa.edited", "c2pa.converted", "c2pa.resized", "c2pa.cropped",
        "c2pa.color_adjustments", "snapseed", "lightroom", "photoshop",
        "canva", "photoshop express", "samsung gallery", "gallery",
        "adobe", "pixelup", "remini", "topaz", "retouch"
    )

    private val CAMERA_PATTERNS = listOf(
        "photographiccamera", "c2pa.created", "samsung", "sm-", "galaxy",
        "camera", "raw", "exif", "sony", "apple", "huawei", "xiaomi", "google pixel"
    )

    private val EXIF_TAGS = listOf(
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE,
        ExifInterface.TAG_IMAGE_DESCRIPTION, ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT,
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_LENS_MODEL,
        ExifInterface.TAG_CAMERA_OWNER_NAME, ExifInterface.TAG_BODY_SERIAL_NUMBER
    )

    fun scan(
        resolver: ContentResolver,
        uri: Uri,
        cacheDir: File,
        c2pa: C2paResult? = null
    ): AiTraceResult {
        val text = StringBuilder()
        val tmp = File(cacheDir, "aitrace_${System.currentTimeMillis()}.bin")
        try {
            resolver.openInputStream(uri)?.use { input ->
                val out = FileOutputStream(tmp)
                val buf = ByteArray(64 * 1024)
                var total = 0
                val cap = 512 * 1024
                while (total < cap) {
                    val n = input.read(buf, 0, minOf(buf.size, cap - total))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    text.append(String(buf, 0, n, Charsets.ISO_8859_1))
                    total += n
                }
                out.close()
            }
            // MP4/MOV sering menaruh 'moov' (metadata) di akhir berkas.
            if (tmp.length() > 512 * 1024) {
                RandomAccessFile(tmp, "r").use { raf ->
                    val len = minOf(512 * 1024L, raf.length()).toInt()
                    val buf = ByteArray(len)
                    raf.seek(raf.length() - len)
                    raf.readFully(buf)
                    text.append(String(buf, Charsets.ISO_8859_1))
                }
            }
        } finally {
            tmp.delete()
        }

        try {
            resolver.openInputStream(uri)?.use { input ->
                val exif = ExifInterface(input)
                for (tag in EXIF_TAGS) {
                    val value = exif.getAttribute(tag)
                    if (!value.isNullOrBlank()) text.append("\n$tag=$value")
                }
            }
        } catch (_: Exception) { }

        if (c2pa != null) {
            text.append("\n").append(c2pa.claimGenerator).append("\n")
            text.append(c2pa.actions.joinToString(" ")).append("\n")
            text.append(c2pa.validationCodes.joinToString(" "))
        }

        val haystack = text.toString().lowercase(Locale.ROOT)
        val strong = match(haystack, GENERATIVE_PATTERNS)
        val info = match(haystack, EDIT_INFO_PATTERNS)
        val camera = match(haystack, CAMERA_PATTERNS)

        val sb = StringBuilder()
        sb.append("Pemeriksaan jejak edit AI (metadata/teks)\n")
        sb.append("Indikator kuat edit/generatif AI: ${if (strong.isEmpty()) "tidak ditemukan" else strong.joinToString(", ")}\n")
        sb.append("Indikator editor non-generatif: ${if (info.isEmpty()) "tidak ditemukan" else info.joinToString(", ")}\n")
        sb.append("Indikator perangkat/kamera: ${if (camera.isEmpty()) "tidak ditemukan" else camera.joinToString(", ")}\n")
        if (strong.isNotEmpty()) {
            sb.append("Catatan: ada jejak teks generatif/AI pada berkas ini.\n")
        } else {
            sb.append("Catatan: tidak ada penanda teks generatif yang ditemukan pada bagian berkas yang diperiksa.\n")
        }
        sb.append("Batasan: ini bukan deteksi piksel/watermark tak terlihat; hasilnya tidak membuktikan secara mutlak ada/tidaknya edit AI.")

        return AiTraceResult(sb.toString(), strong, info, camera)
    }

    private fun match(haystack: String, patterns: List<String>): List<String> =
        patterns.filter { haystack.contains(it, ignoreCase = true) }.distinct()
}
