package com.example.photometadatacleaner

import android.content.ContentResolver
import android.net.Uri
import org.contentauth.c2pa.FileStream
import org.contentauth.c2pa.Reader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class C2paResult(
    val state: String,
    val summary: String,
    val rawJson: String,
    val actions: List<String>,
    val claimGenerator: String,
    val validationCodes: List<String>
)

/**
 * Verifikasi C2PA / Content Credentials penuh memakai binding resmi CAI
 * (contentauth/c2pa-android → c2pa-rs): tanda tangan COSE, hash assertion,
 * content binding, serta status kepercayaan rantai sertifikat.
 */
object C2paVerifier {

    fun verify(resolver: ContentResolver, uri: Uri, cacheDir: File): C2paResult {
        val temp = copyToCache(resolver, uri, cacheDir)
            ?: return C2paResult("Error", "C2PA: gagal menyalin berkas untuk verifikasi.", "", emptyList(), "", emptyList())
        return try {
            val format = temp.extension.lowercase().ifBlank { "jpg" }
            FileStream(temp, FileStream.Mode.READ, false).use { stream ->
                Reader.fromStream(format, stream).use { reader ->
                    val json = reader.json()
                    parse(json)
                }
            }
        } catch (e: Throwable) {
            val msg = e.message ?: e.javaClass.simpleName
            if (msg.contains("No C2PA", true) ||
                msg.contains("not contain", true) ||
                (msg.contains("manifest", true) && (msg.contains("not found", true) || msg.contains("missing", true))) ||
                (msg.contains("jumb", true) && msg.contains("not found", true))
            ) {
                C2paResult(
                    "No Manifest",
                    "C2PA (c2pa-rs): tidak ada Content Credentials yang tertanam pada berkas ini.",
                    "", emptyList(), "", emptyList()
                )
            } else {
                C2paResult(
                    "Error",
                    "C2PA (c2pa-rs): verifikasi gagal — $msg",
                    "", emptyList(), "", emptyList()
                )
            }
        } finally {
            temp.delete()
        }
    }

    private fun parse(json: String): C2paResult {
        val root = JSONObject(json)
        val state = root.optString("validation_state", "Tidak dilaporkan")
        val codes = ArrayList<String>()
        val statusArr = root.optJSONArray("validation_status")
        if (statusArr != null) {
            for (i in 0 until statusArr.length()) {
                val item = statusArr.optJSONObject(i) ?: continue
                val code = item.optString("code", "")
                if (code.isNotBlank()) codes.add(code)
            }
        }
        val results = root.optJSONObject("validation_results")
        if (results != null) {
            for (key in listOf("success", "informational", "failure")) {
                val arr = results.optJSONArray(key) ?: continue
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val code = item.optString("code", "")
                    if (code.isNotBlank() && !codes.contains(code)) codes.add("$key:$code")
                }
            }
        }

        val activeLabel = root.optString("active_manifest", "")
        val manifests = root.optJSONObject("manifests")
        val active = if (activeLabel.isNotBlank() && manifests != null)
            manifests.optJSONObject(activeLabel) ?: JSONObject()
        else JSONObject()

        var generator = active.optString("claim_generator", "")
        if (generator.isBlank() && manifests != null) {
            val keys = manifests.keys()
            while (keys.hasNext()) {
                val m = manifests.optJSONObject(keys.next()) ?: continue
                val g = m.optString("claim_generator", "")
                if (g.isNotBlank()) { generator = g; break }
            }
        }

        val actions = ArrayList<String>()
        val sb = StringBuilder()
        sb.append("Verifikasi C2PA penuh (c2pa-rs)\n")
        sb.append("State: $state\n")
        if (activeLabel.isNotBlank()) sb.append("Active manifest: $activeLabel\n")
        if (generator.isNotBlank()) sb.append("Claim generator: $generator\n")
        val sig = active.optJSONObject("signature_info")
        if (sig != null) {
            val signer = sig.optString("issuer", "").ifBlank { sig.optString("common_name", "") }
            if (signer.isNotBlank()) sb.append("Signer: $signer\n")
        }
        if (codes.isNotEmpty()) {
            sb.append("Validation codes: ").append(codes.joinToString(", ")).append("\n")
        }
        val assertionArr = active.optJSONArray("assertions")
        if (assertionArr != null) {
            for (i in 0 until assertionArr.length()) {
                val a = assertionArr.optJSONObject(i) ?: continue
                val label = a.optString("label", "")
                val data = a.optJSONObject("data") ?: continue
                if (label.startsWith("c2pa.actions")) {
                    val acts = data.optJSONArray("actions")
                    if (acts != null) {
                        for (j in 0 until acts.length()) {
                            val act = acts.optJSONObject(j) ?: continue
                            val name = act.optString("action", "")
                            val dst = act.optString("digitalSourceType", "")
                            if (name.isNotBlank()) {
                                actions.add(if (dst.isNotBlank()) "$name [$dst]" else name)
                            }
                        }
                    }
                }
            }
        }
        if (actions.isNotEmpty()) {
            sb.append("Actions: ").append(actions.joinToString(", ")).append("\n")
        }
        sb.append(
            when (state.lowercase()) {
                "trusted" -> "Kesimpulan: manifest valid DAN ditandatangani oleh penerbit yang dipercaya (trust list)."
                "valid" -> "Kesimpulan: tanda tangan & integritas valid, tetapi penerbit belum ada di trust list resmi."
                "invalid" -> "Kesimpulan: manifest tidak valid / ada ketidaksesuaian tanda tangan atau content binding."
                else -> "Kesimpulan: lihat validation codes di atas."
            }
        )
        return C2paResult(state, sb.toString(), json, actions, generator, codes)
    }

    private fun copyToCache(resolver: ContentResolver, uri: Uri, cacheDir: File): File? {
        val mime = resolver.getType(uri) ?: ""
        val ext = when {
            mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
            mime.contains("png") -> "png"
            mime.contains("webp") -> "webp"
            mime.contains("heic") || mime.contains("heif") -> "heic"
            mime.contains("mp4") -> "mp4"
            mime.contains("quicktime") -> "mov"
            mime.contains("gif") -> "gif"
            mime.contains("avif") -> "avif"
            else -> "jpg"
        }
        val out = File(cacheDir, "c2pa_check_${System.currentTimeMillis()}.$ext")
        resolver.openInputStream(uri)?.use { input ->
            FileOutputStream(out).use { output -> input.copyTo(output) }
        } ?: return null
        return out
    }
}
