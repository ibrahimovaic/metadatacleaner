package com.example.photometadatacleaner

import android.content.ContentValues
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private enum class Mode { EVIDENCE, CLEAN }
    private enum class LabelKind(val text: String) {
        NONE("Tidak dipilih"),
        ORIGINAL("Foto asli (kamera / bukan AI)"),
        EDITED_WITH_AI("Diedit dengan AI (bukan dibuat AI)"),
        GENERATED_WITH_AI("Dibuat dengan AI (generated)")
    }

    private lateinit var imagePreview: ImageView
    private lateinit var videoInfo: TextView
    private lateinit var btnPick: Button
    private lateinit var btnModeEvidence: Button
    private lateinit var btnModeClean: Button
    private lateinit var btnLabelOriginal: Button
    private lateinit var btnLabelEditedAi: Button
    private lateinit var btnLabelGeneratedAi: Button
    private lateinit var btnClean: Button
    private lateinit var btnVerifyC2pa: Button
    private lateinit var btnAudit: Button
    private lateinit var btnRegisterMaster: Button
    private lateinit var btnMatch: Button
    private lateinit var btnScanAi: Button
    private lateinit var statusText: TextView
    private lateinit var c2paText: TextView
    private lateinit var metadataText: TextView
    private lateinit var analysisText: TextView

    private var selectedUri: Uri? = null
    private var mode = Mode.EVIDENCE
    private var label = LabelKind.NONE
    private var lastC2pa: C2paResult? = null

    private val pickMedia = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedUri = uri
            lastC2pa = null
            val isVideo = (contentResolver.getType(uri) ?: "").startsWith("video/")
            if (isVideo) {
                imagePreview.setImageDrawable(null)
                videoInfo.visibility = TextView.VISIBLE
            } else {
                videoInfo.visibility = TextView.GONE
                imagePreview.setImageURI(uri)
            }
            btnClean.isEnabled = true
            statusText.text = if (isVideo) "Video dipilih. Siap diverifikasi atau dibuatkan paket bukti asli."
            else "Foto dipilih. Siap diverifikasi atau dibuatkan paket bukti asli."
            c2paText.text = C2paReader.inspect(contentResolver, uri)
            val info = StringBuilder()
            val display = queryDisplayName(uri)
            val size = querySize(uri)
            if (display != null) info.append("Nama asli: $display\n")
            if (size != null) info.append("Ukuran: $size byte\n")
            info.append("SHA-256 asli: ").append(sha256Of(uri))
            info.append(if (isVideo) "\n\nVideo: kontainer & metadata asli dipertahankan utuh (tidak di-re-encode)."
                        else "\n\n").append(readMetadata(uri))
            metadataText.text = info.toString()
            analysisText.text = "Gunakan tombol di bawah untuk verifikasi C2PA penuh, audit byte-level, sidik jari master, atau pemeriksaan jejak edit AI."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        imagePreview = findViewById(R.id.imagePreview)
        videoInfo = findViewById(R.id.videoInfo)
        btnPick = findViewById(R.id.btnPick)
        btnModeEvidence = findViewById(R.id.btnModeEvidence)
        btnModeClean = findViewById(R.id.btnModeClean)
        btnLabelOriginal = findViewById(R.id.btnLabelOriginal)
        btnLabelEditedAi = findViewById(R.id.btnLabelEditedAi)
        btnLabelGeneratedAi = findViewById(R.id.btnLabelGeneratedAi)
        btnClean = findViewById(R.id.btnClean)
        btnVerifyC2pa = findViewById(R.id.btnVerifyC2pa)
        btnAudit = findViewById(R.id.btnAudit)
        btnRegisterMaster = findViewById(R.id.btnRegisterMaster)
        btnMatch = findViewById(R.id.btnMatch)
        btnScanAi = findViewById(R.id.btnScanAi)
        statusText = findViewById(R.id.statusText)
        c2paText = findViewById(R.id.c2paText)
        metadataText = findViewById(R.id.metadataText)
        analysisText = findViewById(R.id.analysisText)

        updateModeUi()
        btnPick.setOnClickListener { pickMedia.launch(arrayOf("image/*", "video/*")) }
        btnModeEvidence.setOnClickListener { mode = Mode.EVIDENCE; updateModeUi() }
        btnModeClean.setOnClickListener { mode = Mode.CLEAN; updateModeUi() }

        btnLabelOriginal.setOnClickListener { setLabel(LabelKind.ORIGINAL) }
        btnLabelEditedAi.setOnClickListener { setLabel(LabelKind.EDITED_WITH_AI) }
        btnLabelGeneratedAi.setOnClickListener { setLabel(LabelKind.GENERATED_WITH_AI) }

        btnClean.setOnClickListener {
            val uri = selectedUri ?: return@setOnClickListener showPickHint()
            when (mode) {
                Mode.EVIDENCE -> buildEvidencePack(uri)
                Mode.CLEAN -> cleanAndSave(uri)
            }
        }

        btnVerifyC2pa.setOnClickListener {
            val uri = selectedUri ?: return@setOnClickListener showPickHint()
            runC2paVerification(uri)
        }
        btnAudit.setOnClickListener {
            val uri = selectedUri ?: return@setOnClickListener showPickHint()
            runAudit(uri)
        }
        btnRegisterMaster.setOnClickListener {
            val uri = selectedUri ?: return@setOnClickListener showPickHint()
            registerMaster(uri)
        }
        btnMatch.setOnClickListener {
            val uri = selectedUri ?: return@setOnClickListener showPickHint()
            matchMasters(uri)
        }
        btnScanAi.setOnClickListener {
            val uri = selectedUri ?: return@setOnClickListener showPickHint()
            scanAiTraces(uri)
        }
    }

    private fun showPickHint() {
        statusText.text = "Pilih foto atau video dulu."
    }

    private fun updateModeUi() {
        btnModeEvidence.alpha = if (mode == Mode.EVIDENCE) 1.0f else 0.6f
        btnModeClean.alpha = if (mode == Mode.CLEAN) 1.0f else 0.6f
        btnClean.setText(if (mode == Mode.EVIDENCE) R.string.action_evidence else R.string.action_clean)
        val labelEnabled = mode == Mode.CLEAN
        listOf(btnLabelOriginal, btnLabelEditedAi, btnLabelGeneratedAi).forEach {
            it.isEnabled = labelEnabled
            it.alpha = if (labelEnabled) 1.0f else 0.4f
        }
    }

    private fun setLabel(kind: LabelKind) {
        label = if (label == kind) LabelKind.NONE else kind
        btnLabelOriginal.alpha = if (label == LabelKind.ORIGINAL) 1.0f else 0.6f
        btnLabelEditedAi.alpha = if (label == LabelKind.EDITED_WITH_AI) 1.0f else 0.6f
        btnLabelGeneratedAi.alpha = if (label == LabelKind.GENERATED_WITH_AI) 1.0f else 0.6f
        statusText.text = when (label) {
            LabelKind.NONE -> "Label dibatalkan."
            else -> "Label dipilih: ${label.text}"
        }
    }

    // ---- Fitur 1: Verifikasi C2PA penuh (c2pa-rs) ----
    private fun runC2paVerification(uri: Uri) {
        try {
            statusText.text = "Memverifikasi C2PA dengan c2pa-rs..."
            val result = C2paVerifier.verify(contentResolver, uri, cacheDir)
            lastC2pa = result
            c2paText.text = result.summary
            statusText.text = "Verifikasi C2PA selesai: ${result.state}"
        } catch (e: Exception) {
            statusText.text = "Error C2PA: ${e.message}"
        }
    }

    // ---- Fitur 2: Audit byte-level container ----
    private fun runAudit(uri: Uri) {
        try {
            statusText.text = "Menginventarisasi blok metadata/kredensial..."
            val result = ContainerAudit.audit(contentResolver, uri, cacheDir)
            analysisText.text = result.summary
            statusText.text = "Audit selesai: ${result.blocks.size} blok terdeteksi."
        } catch (e: Exception) {
            statusText.text = "Error audit: ${e.message}"
        }
    }

    // ---- Fitur 3: Registrasi & pencocokan master ----
    private fun registerMaster(uri: Uri) {
        try {
            statusText.text = "Menghitung sidik jari visual master..."
            val sig = MediaFingerprint.signatureFromUri(contentResolver, uri, cacheDir)
            val masters = MediaFingerprint.addMaster(this, sig)
            analysisText.text = "Master terdaftar:\n${sig.name}\nSHA-256: ${sig.sha256}\npHash: ${sig.pHash}\n" +
                "Total master tersimpan: ${masters.size}"
            statusText.text = "Master berhasil disimpan (${masters.size} total)."
        } catch (e: Exception) {
            statusText.text = "Error master: ${e.message}"
        }
    }

    private fun matchMasters(uri: Uri) {
        try {
            val masters = MediaFingerprint.loadMasters(this)
            if (masters.isEmpty()) {
                statusText.text = "Belum ada master. Tekan 'Daftarkan Master' pada file asli kamera dulu."
                return
            }
            statusText.text = "Membandingkan sidik jari visual..."
            val sig = MediaFingerprint.signatureFromUri(contentResolver, uri, cacheDir)
            val results = MediaFingerprint.match(sig, masters)
            val sb = StringBuilder("Perbandingan berkas ini terhadap ${masters.size} master kamera:\n\n")
            for (r in results.take(5)) {
                sb.append("Master: ${r.master.name}\n")
                sb.append("  Kesamaan total : ${"%.1f".format(r.similarity * 100)}%\n")
                sb.append("  pHash / dHash  : ${"%.1f".format(r.pHashSimilarity * 100)}% / ${"%.1f".format(r.dHashSimilarity * 100)}%\n")
                sb.append("  Kesimpulan     : ${r.verdict}\n\n")
            }
            sb.append("Catatan: heuristik visual (tahan resize/kompresi/edit warna ringan), bukan bukti hukum mutlak.")
            analysisText.text = sb.toString()
            statusText.text = "Pencocokan selesai."
        } catch (e: Exception) {
            statusText.text = "Error pencocokan: ${e.message}"
        }
    }

    // ---- Fitur 4: Pemeriksaan jejak edit AI ----
    private fun scanAiTraces(uri: Uri) {
        try {
            statusText.text = "Memeriksa jejak teks edit AI..."
            val result = AiEditTraceScanner.scan(contentResolver, uri, cacheDir, lastC2pa)
            analysisText.text = result.summary
            statusText.text = "Pemeriksaan jejak edit AI selesai."
        } catch (e: Exception) {
            statusText.text = "Error pemindaian: ${e.message}"
        }
    }

    /** Salinan byte-identik + laporan bukti asli lengkap. TIDAK mengubah EXIF/C2PA sama sekali. */
    private fun buildEvidencePack(uri: Uri) {
        try {
            statusText.text = "Menyusun paket bukti asli + verifikasi C2PA + audit..."
            val isVideo = (contentResolver.getType(uri) ?: "").startsWith("video/")
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val originalName = queryDisplayName(uri) ?: "media"
            val ext = File(originalName).extension.ifBlank { if (isVideo) "mp4" else "jpg" }
            val baseName = "origin_$stamp"
            val copyName = "$baseName.$ext"
            val originalSha = sha256Of(uri)
            val originalSize = querySize(uri)

            val copyUri = saveExactCopy(uri, copyName, isVideo)
            if (copyUri == null) {
                statusText.text = "Gagal menyimpan salinan utuh."
                return
            }
            val copySha = sha256Of(copyUri)
            val identical = originalSha == copySha

            val auditOriginal = ContainerAudit.audit(contentResolver, uri, cacheDir)
            val auditCopy = ContainerAudit.audit(contentResolver, copyUri, cacheDir)
            val comparison = ContainerAudit.compare(auditOriginal, auditCopy)
            val c2pa = C2paVerifier.verify(contentResolver, copyUri, cacheDir)
            lastC2pa = c2pa
            val trace = AiEditTraceScanner.scan(contentResolver, copyUri, cacheDir, c2pa)
            val exifSummary = if (isVideo) "Video: metadata kontainer utuh" else readMetadata(uri)

            val c2paObj = JSONObject().apply {
                put("state", c2pa.state)
                put("validation_codes", JSONArray(c2pa.validationCodes))
                put("claim_generator", c2pa.claimGenerator)
                put("actions", JSONArray(c2pa.actions))
                put("summary", c2pa.summary)
                if (c2pa.rawJson.isNotBlank()) put("validation_json", c2pa.rawJson)
            }
            val report = JSONObject().apply {
                put("label", "Hasil kamera asli (bukan AI / bukan generate)")
                put("media_type", if (isVideo) "video" else "image")
                put("original_file_name", originalName)
                put("original_size_bytes", originalSize ?: -1)
                put("original_sha256", originalSha)
                put("copy_sha256", copySha)
                put("byte_identical", identical)
                put("created_at", stamp)
                put("c2pa_full_verification", c2paObj)
                put("container_audit", JSONObject().apply {
                    put("byte_identical", comparison.byteIdentical)
                    put("original_blocks", auditOriginal.blocks.size)
                    put("copy_blocks", auditCopy.blocks.size)
                    put("summary", comparison.summary)
                    put("original_blocks_detail", JSONArray(auditOriginal.blocks.map { b ->
                        JSONObject().apply {
                            put("type", b.type); put("offset", b.offset)
                            put("size", b.size); put("sha256", b.digest)
                        }
                    }))
                })
                put("ai_edit_trace_check", JSONObject().apply {
                    put("strong_hits", JSONArray(trace.strongHits))
                    put("info_hits", JSONArray(trace.infoHits))
                    put("camera_hits", JSONArray(trace.cameraHits))
                    put("summary", trace.summary)
                })
                put("metadata_summary", exifSummary)
                put("note", "Salinan dibuat byte-for-byte tanpa re-encode; EXIF/C2PA asli dipertahankan agar platform dapat memverifikasi keaslian kamera. Label adalah dokumen klaim pemilik, bukan jaminan pencabutan label AI oleh platform.")
            }
            val json = report.toString(2)

            val reportUri = saveTextReport("$baseName.origin.json", json)
            statusText.text = "Paket bukti asli selesai.\n" +
                "Salinan utuh: $copyUri\n" +
                "Laporan: ${reportUri ?: "tersimpan di folder aplikasi"}\n" +
                "C2PA: ${c2pa.state} | Audit: ${if (comparison.byteIdentical) "utuh" else "berbeda"}\n" +
                "SHA-256: $originalSha"
            c2paText.text = c2pa.summary
            analysisText.text = comparison.summary + "\n\n" + trace.summary
            metadataText.text = json
        } catch (e: Exception) {
            statusText.text = "Error: ${e.message}"
        }
    }

    private fun saveExactCopy(uri: Uri, name: String, isVideo: Boolean): Uri? {
        val mime = contentResolver.getType(uri) ?: if (isVideo) "video/mp4" else "image/jpeg"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rel = if (isVideo) "Movies/PhotoMetadataCleaner" else "Pictures/PhotoMetadataCleaner"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, rel)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val outUri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (outUri != null) {
                contentResolver.openOutputStream(outUri)?.use { os ->
                    contentResolver.openInputStream(uri)?.use { it.copyTo(os) }
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                contentResolver.update(outUri, values, null, null)
            }
            outUri
        } else {
            val dir = File(getExternalFilesDir(null), "evidence")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, name)
            contentResolver.openInputStream(uri)?.use { src ->
                FileOutputStream(file).use { dst -> src.copyTo(dst) }
            }
            Uri.fromFile(file)
        }
    }

    private fun saveTextReport(name: String, text: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Files.FileColumns.DISPLAY_NAME, name)
                put(MediaStore.Files.FileColumns.MIME_TYPE, "application/json")
                put(MediaStore.Files.FileColumns.RELATIVE_PATH, "Documents/PhotoMetadataCleaner")
                put(MediaStore.Files.FileColumns.IS_PENDING, 1)
            }
            val outUri = contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
            if (outUri != null) {
                contentResolver.openOutputStream(outUri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                values.clear()
                values.put(MediaStore.Files.FileColumns.IS_PENDING, 0)
                contentResolver.update(outUri, values, null, null)
            }
            outUri
        } else {
            val dir = File(getExternalFilesDir(null), "evidence")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, name)
            file.writeText(text)
            Uri.fromFile(file)
        }
    }

    /** Mode privasi: re-encode, buang EXIF/GPS, tulis hanya label transparan pilihan pengguna. */
    private fun cleanAndSave(uri: Uri) {
        try {
            statusText.text = "Memproses..."
            val originalHash = sha256Of(uri)
            val bitmap = loadBitmapWithCorrectOrientation(uri)
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val name = "clean_$stamp.jpg"

            val tempFile = File(cacheDir, "clean_tmp_$stamp.jpg")
            FileOutputStream(tempFile).use { os ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, os)
            }
            bitmap.recycle()

            if (label != LabelKind.NONE) {
                val exif = ExifInterface(tempFile.path)
                exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, label.text)
                exif.setAttribute(ExifInterface.TAG_USER_COMMENT, label.text)
                exif.saveAttributes()
            }

            val labelSlug = when (label) {
                LabelKind.ORIGINAL -> "original_camera"
                LabelKind.EDITED_WITH_AI -> "edited_with_ai"
                LabelKind.GENERATED_WITH_AI -> "generated_with_ai"
                LabelKind.NONE -> "unlabeled"
            }

            val savedUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PhotoMetadataCleaner")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val outUri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (outUri != null) {
                    contentResolver.openOutputStream(outUri)?.use { os ->
                        tempFile.inputStream().use { it.copyTo(os) }
                    }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    contentResolver.update(outUri, values, null, null)
                }
                outUri
            } else {
                val dir = File(getExternalFilesDir(null), "cleaned")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, name)
                tempFile.inputStream().use { src -> FileOutputStream(file).use { dst -> src.copyTo(dst) } }
                Uri.fromFile(file)
            }
            tempFile.delete()

            if (savedUri != null) {
                val json = JSONObject().apply {
                    put("label", label.text)
                    put("original_sha256", originalHash)
                    put("output_sha256", sha256Of(savedUri))
                    put("saved_at", stamp)
                }.toString(2)
                saveTextReport("clean_$stamp.$labelSlug.json", json)
                statusText.text = "Berhasil. Salinan bersih disimpan:\n$savedUri\n\nSHA-256 asli: $originalHash"
                c2paText.text = C2paReader.inspect(contentResolver, savedUri)
                val cleanAudit = ContainerAudit.audit(contentResolver, savedUri, cacheDir)
                analysisText.text = cleanAudit.summary
                metadataText.text = "Metadata hasil (hanya label yang Anda pilih):\n" + readMetadata(savedUri) +
                    "\n\nFoto asli tidak diubah."
            } else {
                statusText.text = "Gagal menyimpan file."
            }
        } catch (e: Exception) {
            statusText.text = "Error: ${e.message}"
        }
    }

    private fun readMetadata(uri: Uri): String {
        return try {
            contentResolver.openInputStream(uri)?.use { input ->
                val exif = ExifInterface(input)
                val tags = listOf(
                    ExifInterface.TAG_MAKE,
                    ExifInterface.TAG_MODEL,
                    ExifInterface.TAG_DATETIME,
                    ExifInterface.TAG_DATETIME_ORIGINAL,
                    ExifInterface.TAG_SOFTWARE,
                    ExifInterface.TAG_ARTIST,
                    ExifInterface.TAG_IMAGE_DESCRIPTION,
                    ExifInterface.TAG_USER_COMMENT,
                    ExifInterface.TAG_GPS_LATITUDE,
                    ExifInterface.TAG_GPS_LONGITUDE,
                    ExifInterface.TAG_GPS_LATITUDE_REF,
                    ExifInterface.TAG_GPS_LONGITUDE_REF,
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.TAG_IMAGE_UNIQUE_ID,
                    ExifInterface.TAG_LENS_MAKE,
                    ExifInterface.TAG_LENS_MODEL
                )
                val found = tags.mapNotNull { tag ->
                    val value = exif.getAttribute(tag)
                    if (value.isNullOrBlank()) null else "$tag = $value"
                }
                if (found.isEmpty()) "Tidak ada metadata EXIF yang terbaca (atau sudah bersih)."
                else "Metadata EXIF terdeteksi:\n" + found.joinToString("\n")
            } ?: "Gagal membaca metadata."
        } catch (e: Exception) {
            "Gagal membaca metadata: ${e.message}"
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c: Cursor ->
                if (c.moveToFirst()) c.getString(c.getColumnIndex(OpenableColumns.DISPLAY_NAME)) else null
            }
        } catch (_: Exception) { null }
    }

    private fun querySize(uri: Uri): Long? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c: Cursor ->
                if (c.moveToFirst() && !c.isNull(c.getColumnIndex(OpenableColumns.SIZE)))
                    c.getLong(c.getColumnIndex(OpenableColumns.SIZE)) else null
            }
        } catch (_: Exception) { null }
    }

    private fun sha256Of(uri: Uri): String {
        val md = MessageDigest.getInstance("SHA-256")
        contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun loadBitmapWithCorrectOrientation(uri: Uri): Bitmap {
        val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.isMutableRequired = true
            }
        } else {
            contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input)
            } ?: throw IllegalArgumentException("Tidak bisa membaca gambar")
        }

        val orientation = contentResolver.openInputStream(uri)?.use { input ->
            ExifInterface(input).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } ?: ExifInterface.ORIENTATION_NORMAL

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.preScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.preScale(1f, -1f) }
            else -> return bitmap
        }

        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated != bitmap) bitmap.recycle()
        return rotated
    }
}
