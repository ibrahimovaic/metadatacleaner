package com.example.photometadatacleaner

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MediaSignature(
    val name: String,
    val mediaType: String,
    val sha256: String,
    val pHash: String,
    val dHash: String,
    val histogram: List<Float>,
    val createdAt: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name)
        put("media_type", mediaType)
        put("sha256", sha256)
        put("p_hash", pHash)
        put("d_hash", dHash)
        put("histogram", JSONArray(histogram))
        put("created_at", createdAt)
    }

    companion object {
        fun fromJson(o: JSONObject): MediaSignature {
            val hist = o.optJSONArray("histogram")
            val list = ArrayList<Float>()
            if (hist != null) for (i in 0 until hist.length()) list.add(hist.optDouble(i, 0.0).toFloat())
            return MediaSignature(
                o.optString("name", "master"),
                o.optString("media_type", "image"),
                o.optString("sha256", ""),
                o.optString("p_hash", ""),
                o.optString("d_hash", ""),
                list,
                o.optString("created_at", "")
            )
        }
    }
}

data class MatchResult(
    val master: MediaSignature,
    val similarity: Double,
    val pHashSimilarity: Double,
    val dHashSimilarity: Double,
    val verdict: String
)

/**
 * Sidik jari visual (perceptual hash pHash + dHash + histogram warna) untuk
 * membandingkan berkas yang beredar dengan master kamera yang tersimpan.
 * Heuristik pendukung bukti, bukan pembuktian hukum mutlak.
 */
object MediaFingerprint {

    private const val REGISTRY = "master_registry.json"
    private const val N = 32

    fun signatureFromUri(resolver: ContentResolver, uri: Uri, cacheDir: File): MediaSignature {
        val mime = resolver.getType(uri) ?: ""
        val isVideo = mime.startsWith("video/")
        val name = queryName(resolver, uri) ?: "media"
        val sha = sha256Uri(resolver, uri)
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

        val bitmap = if (isVideo) {
            val retriever = MediaMetadataRetriever()
            val pfd = resolver.openFileDescriptor(uri, "r")
            try {
                if (pfd != null) retriever.setDataSource(pfd.fileDescriptor)
                retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime(0L)
                    ?: throw IllegalArgumentException("Tidak bisa mengambil frame video")
            } finally {
                retriever.release()
                pfd?.close()
            }
        } else {
            val source = ImageDecoder.createSource(resolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, _, _ -> decoder.isMutableRequired = false }
        }

        val small = Bitmap.createScaledBitmap(bitmap, N, N, true)
        val gray = DoubleArray(N * N)
        val hist = FloatArray(64)
        val pixels = IntArray(N * N)
        small.getPixels(pixels, 0, N, 0, 0, N, N)
        for (i in pixels.indices) {
            val r = (pixels[i] ushr 16) and 0xFF
            val g = (pixels[i] ushr 8) and 0xFF
            val b = pixels[i] and 0xFF
            gray[i] = 0.299 * r + 0.587 * g + 0.114 * b
            hist[(r / 64) * 16 + (g / 64) * 4 + (b / 64)] += 1f
        }
        val maxBin = hist.maxOrNull() ?: 1f
        val normHist = if (maxBin > 0f) hist.map { it / maxBin } else hist.toList()
        val p = pHash(gray)
        val d = dHash(gray)
        small.recycle()
        if (small != bitmap) bitmap.recycle()

        return MediaSignature(name, if (isVideo) "video" else "image", sha, p, d, normHist, stamp)
    }

    fun loadMasters(context: Context): List<MediaSignature> {
        val f = File(context.filesDir, REGISTRY)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(MediaSignature::fromJson) }
        } catch (_: Exception) { emptyList() }
    }

    fun addMaster(context: Context, sig: MediaSignature): List<MediaSignature> {
        val list = loadMasters(context).filterNot { it.sha256 == sig.sha256 }.toMutableList()
        list.add(0, sig)
        val capped = list.take(100)
        val arr = JSONArray()
        capped.forEach { arr.put(it.toJson()) }
        File(context.filesDir, REGISTRY).writeText(arr.toString())
        return capped
    }

    fun match(target: MediaSignature, masters: List<MediaSignature>): List<MatchResult> {
        return masters.map { m ->
            val p = 1.0 - hammingDistance(target.pHash, m.pHash) / 63.0
            val d = 1.0 - hammingDistance(target.dHash, m.dHash) / 992.0
            val h = cosine(target.histogram, m.histogram)
            val score = (0.50 * p + 0.30 * d + 0.20 * h).coerceIn(0.0, 1.0)
            val verdict = when {
                score >= 0.90 -> "Sangat kemungkinan besar turunan/versi edit dari master ini"
                score >= 0.75 -> "Kemungkinan besar berasal dari master ini"
                score >= 0.60 -> "Kemiripan menengah — perlu pemeriksaan manual"
                else -> "Tidak ditemukan kecocokan yang kuat"
            }
            MatchResult(m, score, p, d, verdict)
        }.sortedByDescending { it.similarity }
    }

    private fun pHash(gray: DoubleArray): String {
        val basis = Array(N) { u ->
            DoubleArray(N) { x ->
                val scale = if (u == 0) 1.0 / kotlin.math.sqrt(N.toDouble())
                else kotlin.math.sqrt(2.0 / N)
                scale * kotlin.math.cos((2 * x + 1) * u * kotlin.math.PI / (2 * N))
            }
        }
        val temp = DoubleArray(N * N)
        for (y in 0 until N) {
            for (u in 0 until N) {
                var s = 0.0
                for (x in 0 until N) s += basis[u][x] * gray[y * N + x]
                temp[y * N + u] = s
            }
        }
        val dct = DoubleArray(64)
        for (u in 0 until 8) {
            for (v in 0 until 8) {
                var s = 0.0
                for (y in 0 until N) s += basis[v][y] * temp[y * N + u]
                dct[u * 8 + v] = s
            }
        }
        val values = dct.copyOfRange(1, 64).sorted()
        val median = values[values.size / 2]
        var bits = 0L
        var bitIndex = 0
        for (u in 0 until 8) {
            for (v in 0 until 8) {
                if (u == 0 && v == 0) continue
                if (dct[u * 8 + v] > median) bits = bits or (1L shl bitIndex)
                bitIndex++
            }
        }
        return "%016x".format(bits)
    }

    private fun dHash(gray: DoubleArray): String {
        val words = LongArray(16) // 32 baris x 31 bit = 992 bit
        for (y in 0 until N) {
            for (x in 0 until N - 1) {
                if (gray[y * N + x + 1] > gray[y * N + x]) {
                    val bit = y * (N - 1) + x
                    words[bit / 64] = words[bit / 64] or (1L shl (bit % 64))
                }
            }
        }
        return words.joinToString("") { "%016x".format(it) }
    }

    private fun hammingDistance(a: String, b: String): Int {
        if (a.length != b.length) return a.length * 4
        var dist = 0
        for (i in a.indices step 16) {
            val len = minOf(16, a.length - i)
            val va = a.substring(i, i + len).toLongOrNull(16) ?: continue
            val vb = b.substring(i, i + len).toLongOrNull(16) ?: continue
            dist += java.lang.Long.bitCount(va xor vb)
        }
        return dist
    }

    private fun cosine(a: List<Float>, b: List<Float>): Double {
        if (a.size != b.size || a.isEmpty()) return 0.0
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        return if (na > 0 && nb > 0) (dot / (kotlin.math.sqrt(na) * kotlin.math.sqrt(nb))).coerceIn(0.0, 1.0) else 0.0
    }

    private fun sha256Uri(resolver: ContentResolver, uri: Uri): String {
        val md = MessageDigest.getInstance("SHA-256")
        resolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun queryName(resolver: ContentResolver, uri: Uri): String? = try {
        resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) { null }
}
