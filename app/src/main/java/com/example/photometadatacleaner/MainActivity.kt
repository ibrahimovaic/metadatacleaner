package com.example.photometadatacleaner

import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import android.widget.ImageView
import android.widget.RadioGroup
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private enum class LabelKind(val text: String, val slug: String) {
        NONE("Tidak dipilih", "unlabeled"),
        ORIGINAL("Foto asli (kamera / bukan AI)", "original_camera"),
        EDITED_WITH_AI("Diedit dengan AI (bukan dibuat AI)", "edited_with_ai"),
        GENERATED_WITH_AI("Dibuat dengan AI (generated)", "generated_with_ai")
    }

    private lateinit var imagePreview: ImageView
    private lateinit var videoInfo: TextView
    private lateinit var fileInfo: TextView
    private lateinit var btnPick: MaterialButton
    private lateinit var btnSelectAll: MaterialButton
    private lateinit var btnClearAll: MaterialButton
    private lateinit var chkEvidence: MaterialCheckBox
    private lateinit var chkC2pa: MaterialCheckBox
    private lateinit var chkAudit: MaterialCheckBox
    private lateinit var chkMaster: MaterialCheckBox
    private lateinit var chkMatch: MaterialCheckBox
    private lateinit var chkTrace: MaterialCheckBox
    private lateinit var chkClean: MaterialCheckBox
    private lateinit var labelSection: TextView
    private lateinit var labelGroup: RadioGroup
    private lateinit var btnRun: MaterialButton
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var progressPercent: TextView
    private lateinit var statusText: TextView
    private lateinit var stepLog: TextView
    private lateinit var btnDownloadPhoto: MaterialButton
    private lateinit var btnDownloadReport: MaterialButton
    private lateinit var c2paText: TextView
    private lateinit var analysisText: TextView
    private lateinit var metadataText: TextView

    private val ui = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var running = false

    private var selectedUri: Uri? = null
    private var lastOutputFile: File? = null
    private var lastOutputName = "photo.jpg"
    private var lastReportFile: File? = null

    private val pickMedia = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            selectedUri = uri
            resetResults()
            val isVideo = (contentResolver.getType(uri) ?: "").startsWith("video/")
            if (isVideo) {
                imagePreview.setImageDrawable(null)
                videoInfo.visibility = View.VISIBLE
            } else {
                videoInfo.visibility = View.GONE
                imagePreview.setImageURI(uri)
            }
            btnRun.isEnabled = true
            statusText.text = if (isVideo) "Video dipilih. Centang fitur lalu jalankan proses."
            else "Foto dipilih. Centang fitur lalu jalankan proses."
            val info = StringBuilder()
            val display = queryDisplayName(uri)
            val size = querySize(uri)
            if (display != null) info.append("Nama asli: $display\n")
            if (size != null) info.append("Ukuran: $size byte\n")
            info.append("SHA-256 asli: ").append(sha256Of(uri))
            info.append("\n\n").append(readMetadata(uri))
            fileInfo.text = info.toString()
        }
    }

    private val savePhoto = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            val src = lastOutputFile
            if (src != null && copyFileToUri(src, uri)) {
                statusText.text = "Foto/salinan berhasil diunduh ke lokasi pilihan Anda."
            } else {
                statusText.text = "Gagal mengunduh foto/salinan."
            }
        }
    }

    private val saveReport = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val src = lastReportFile
            if (src != null && copyFileToUri(src, uri)) {
                statusText.text = "Laporan JSON berhasil diunduh."
            } else {
                statusText.text = "Gagal mengunduh laporan."
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        imagePreview = findViewById(R.id.imagePreview)
        videoInfo = findViewById(R.id.videoInfo)
        fileInfo = findViewById(R.id.fileInfo)
        btnPick = findViewById(R.id.btnPick)
        btnSelectAll = findViewById(R.id.btnSelectAll)
        btnClearAll = findViewById(R.id.btnClearAll)
        chkEvidence = findViewById(R.id.chkEvidence)
        chkC2pa = findViewById(R.id.chkC2pa)
        chkAudit = findViewById(R.id.chkAudit)
        chkMaster = findViewById(R.id.chkMaster)
        chkMatch = findViewById(R.id.chkMatch)
        chkTrace = findViewById(R.id.chkTrace)
        chkClean = findViewById(R.id.chkClean)
        labelSection = findViewById(R.id.labelSection)
        labelGroup = findViewById(R.id.labelGroup)
        btnRun = findViewById(R.id.btnRun)
        progressBar = findViewById(R.id.progressBar)
        progressPercent = findViewById(R.id.progressPercent)
        statusText = findViewById(R.id.statusText)
        stepLog = findViewById(R.id.stepLog)
        btnDownloadPhoto = findViewById(R.id.btnDownloadPhoto)
        btnDownloadReport = findViewById(R.id.btnDownloadReport)
        c2paText = findViewById(R.id.c2paText)
        analysisText = findViewById(R.id.analysisText)
        metadataText = findViewById(R.id.metadataText)

        val checkboxes = listOf(chkEvidence, chkC2pa, chkAudit, chkMaster, chkMatch, chkTrace, chkClean)
        btnPick.setOnClickListener { pickMedia.launch(arrayOf("image/*", "video/*")) }
        btnSelectAll.setOnClickListener { checkboxes.forEach { it.isChecked = true } }
        btnClearAll.setOnClickListener { checkboxes.forEach { it.isChecked = false } }
        chkClean.setOnCheckedChangeListener { _, checked ->
            labelSection.visibility = if (checked) View.VISIBLE else View.GONE
            labelGroup.visibility = if (checked) View.VISIBLE else View.GONE
        }
        btnRun.setOnClickListener { startPipeline() }
        btnDownloadPhoto.setOnClickListener {
            lastOutputFile?.let { savePhoto.launch(lastOutputName) }
        }
        btnDownloadReport.setOnClickListener {
            lastReportFile?.let { saveReport.launch(it.name) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        worker.shutdownNow()
    }

    private fun featureChecks(): List<MaterialCheckBox> =
        listOf(chkEvidence, chkC2pa, chkAudit, chkMaster, chkMatch, chkTrace, chkClean)

    private fun selectedLabel(): LabelKind = when (labelGroup.checkedRadioButtonId) {
        R.id.rbLabelOriginal -> LabelKind.ORIGINAL
        R.id.rbLabelEditedAi -> LabelKind.EDITED_WITH_AI
        R.id.rbLabelGeneratedAi -> LabelKind.GENERATED_WITH_AI
        else -> LabelKind.NONE
    }

    private fun resetResults() {
        lastOutputFile = null
        lastReportFile = null
        btnDownloadPhoto.visibility = View.GONE
        btnDownloadReport.visibility = View.GONE
        progressBar.visibility = View.GONE
        progressPercent.visibility = View.GONE
        stepLog.visibility = View.GONE
        c2paText.text = "—"
        analysisText.text = "—"
        metadataText.text = "—"
    }

    private fun startPipeline() {
        val uri = selectedUri
        if (uri == null) {
            statusText.text = "Pilih foto atau video dulu."
            return
        }
        val checks = featureChecks()
        if (checks.none { it.isChecked }) {
            statusText.text = "Centang minimal satu fitur untuk dijalankan."
            return
        }
        if (running) return
        running = true

        val selected = checks.filter { it.isChecked }.map { it.text.toString() }
        val isVideo = (contentResolver.getType(uri) ?: "").startsWith("video/")
        val label = selectedLabel()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val originalName = queryDisplayName(uri) ?: "media"
        val ext = File(originalName).extension.ifBlank { if (isVideo) "mp4" else "jpg" }

        btnRun.isEnabled = false
        btnPick.isEnabled = false
        btnDownloadPhoto.visibility = View.GONE
        btnDownloadReport.visibility = View.GONE
        progressBar.visibility = View.VISIBLE
        progressBar.isIndeterminate = false
        progressBar.progress = 0
        progressPercent.visibility = View.VISIBLE
        progressPercent.text = "0%"
        stepLog.visibility = View.VISIBLE
        stepLog.text = ""
        statusText.text = "Menyiapkan ${selected.size} fitur terpilih..."

        worker.execute {
            try {
                executePipeline(uri, selected, chkEvidence.isChecked, chkC2pa.isChecked,
                    chkAudit.isChecked, chkMaster.isChecked, chkMatch.isChecked,
                    chkTrace.isChecked, chkClean.isChecked, label, stamp, originalName, ext, isVideo)
            } catch (e: Exception) {
                ui.post {
                    running = false
                    progressBar.visibility = View.GONE
                    progressPercent.visibility = View.GONE
                    btnRun.isEnabled = true
                    btnPick.isEnabled = true
                    statusText.text = "Proses gagal: ${e.message ?: e.javaClass.simpleName}"
                }
            }
        }
    }

    private fun executePipeline(
        uri: Uri,
        selected: List<String>,
        doEvidence: Boolean,
        doC2pa: Boolean,
        doAudit: Boolean,
        doMaster: Boolean,
        doMatch: Boolean,
        doTrace: Boolean,
        doClean: Boolean,
        label: LabelKind,
        stamp: String,
        originalName: String,
        ext: String,
        isVideo: Boolean
    ) {
        val report = JSONObject()
        val analysis = StringBuilder()
        val exportDir = File(filesDir, "exports").apply { if (!exists()) mkdirs() }

        fun publish(percent: Int, message: String) {
            ui.post {
                progressBar.progress = percent
                progressPercent.text = "$percent%"
                statusText.text = message
                stepLog.append("• $message\n")
            }
        }

        publish(5, "Membaca berkas & menghitung SHA-256 asli...")
        val originalSha = sha256Of(uri)
        val originalSize = querySize(uri)
        report.put("original_file_name", originalName)
        report.put("original_size_bytes", originalSize ?: -1)
        report.put("original_sha256", originalSha)
        report.put("created_at", stamp)
        report.put("selected_features", JSONArray(selected))
        report.put("media_type", if (isVideo) "video" else "image")

        var c2pa: C2paResult? = null
        if (doC2pa || doEvidence || doTrace) {
            publish(20, "Memverifikasi C2PA penuh (c2pa-rs)...")
            c2pa = C2paVerifier.verify(contentResolver, uri, cacheDir)
            report.put("c2pa_full_verification", JSONObject().apply {
                put("state", c2pa.state)
                put("validation_codes", JSONArray(c2pa.validationCodes))
                put("claim_generator", c2pa.claimGenerator)
                put("actions", JSONArray(c2pa.actions))
                put("summary", c2pa.summary)
                if (c2pa.rawJson.isNotBlank()) put("validation_json", c2pa.rawJson)
            })
        }

        var auditOriginal: ContainerAuditResult? = null
        if (doAudit || doEvidence) {
            publish(35, "Menginventarisasi blok metadata/kredensial...")
            auditOriginal = ContainerAudit.audit(contentResolver, uri, cacheDir)
            report.put("container_audit_original", JSONObject().apply {
                put("file_sha256", auditOriginal.fileSha256)
                put("blocks", auditOriginal.blocks.size)
                put("summary", auditOriginal.summary)
            })
            if (!doEvidence) analysis.append(auditOriginal.summary).append("\n\n")
        }

        var signature: MediaSignature? = null
        if (doMaster || doMatch) {
            publish(48, "Menghitung sidik jari visual (pHash/dHash/histogram)...")
            signature = MediaFingerprint.signatureFromUri(contentResolver, uri, cacheDir)
            if (doMaster) {
                val masters = MediaFingerprint.addMaster(this, signature)
                report.put("master_registered", JSONObject().apply {
                    put("name", signature.name)
                    put("sha256", signature.sha256)
                    put("p_hash", signature.pHash)
                    put("total_masters", masters.size)
                })
                analysis.append("Master terdaftar: ${signature.name} (total ${masters.size})\n\n")
            }
            if (doMatch) {
                val masters = MediaFingerprint.loadMasters(this)
                if (masters.isEmpty()) {
                    analysis.append("Belum ada master tersimpan untuk dibandingkan.\n\n")
                } else {
                    val results = MediaFingerprint.match(signature, masters)
                    val arr = JSONArray()
                    val sb = StringBuilder("Perbandingan terhadap ${masters.size} master:\n")
                    for (r in results.take(5)) {
                        val pct = "%.1f".format(r.similarity * 100)
                        sb.append("${r.master.name}: $pct% — ${r.verdict}\n")
                        arr.put(JSONObject().apply {
                            put("master", r.master.name)
                            put("similarity", r.similarity)
                            put("p_hash_similarity", r.pHashSimilarity)
                            put("d_hash_similarity", r.dHashSimilarity)
                            put("verdict", r.verdict)
                        })
                    }
                    report.put("master_matches", arr)
                    analysis.append(sb).append('\n')
                }
            }
        }

        var trace: AiTraceResult? = null
        if (doTrace || doEvidence) {
            publish(62, "Memindai jejak teks edit AI di metadata & kontainer...")
            trace = AiEditTraceScanner.scan(contentResolver, uri, cacheDir, c2pa)
            report.put("ai_edit_trace_check", JSONObject().apply {
                put("strong_hits", JSONArray(trace.strongHits))
                put("info_hits", JSONArray(trace.infoHits))
                put("camera_hits", JSONArray(trace.cameraHits))
                put("summary", trace.summary)
            })
            if (!doEvidence) analysis.append(trace.summary).append("\n\n")
        }

        var cleanFile: File? = null
        if (doClean) {
            if (isVideo) {
                analysis.append("Bersihkan Metadata hanya mendukung foto; video dilewati.\n\n")
            } else {
                publish(76, "Menghapus EXIF/GPS & menulis label transparan (belum disimpan ke galeri)...")
                val clean = File(exportDir, "clean_$stamp.jpg")
                val bitmap = loadBitmapWithCorrectOrientation(uri)
                FileOutputStream(clean).use { os -> bitmap.compress(Bitmap.CompressFormat.JPEG, 95, os) }
                bitmap.recycle()
                if (label != LabelKind.NONE) {
                    val exif = ExifInterface(clean.path)
                    exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, label.text)
                    exif.setAttribute(ExifInterface.TAG_USER_COMMENT, label.text)
                    exif.saveAttributes()
                }
                cleanFile = clean
                report.put("clean_output", JSONObject().apply {
                    put("file_name", clean.name)
                    put("label", label.text)
                    put("label_slug", label.slug)
                    put("output_sha256", sha256Of(Uri.fromFile(clean)))
                    put("metadata_summary", readMetadata(Uri.fromFile(clean)))
                })
                analysis.append("Foto bersih siap diunduh (${clean.name}).\n")
                analysis.append("Metadata hasil: ").append(readMetadata(Uri.fromFile(clean))).append("\n\n")
            }
        }

        var evidenceFile: File? = null
        if (doEvidence) {
            publish(88, "Menyalin berkas byte-for-byte & membandingkan audit...")
            val copy = File(exportDir, "origin_$stamp.$ext")
            contentResolver.openInputStream(uri)?.use { src ->
                FileOutputStream(copy).use { dst -> src.copyTo(dst) }
            } ?: throw IllegalStateException("Gagal membaca berkas asli")
            val copySha = sha256Of(Uri.fromFile(copy))
            val auditCopy = ContainerAudit.audit(contentResolver, Uri.fromFile(copy), cacheDir)
            val comparison = ContainerAudit.compare(auditOriginal!!, auditCopy)
            evidenceFile = copy

            report.put("label", "Hasil kamera asli (bukan AI / bukan generate)")
            report.put("copy_file_name", copy.name)
            report.put("copy_sha256", copySha)
            report.put("byte_identical", originalSha == copySha)
            report.put("container_audit", JSONObject().apply {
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
            report.put("metadata_summary", if (isVideo) "Video: metadata kontainer utuh" else readMetadata(uri))
            report.put("note", "Salinan dibuat byte-for-byte tanpa re-encode; EXIF/C2PA asli dipertahankan. Label adalah dokumen klaim pemilik, bukan jaminan pencabutan label AI oleh platform.")
            analysis.append(comparison.summary).append("\n\n")
            c2pa?.let { analysis.append(it.summary).append("\n\n") }
            trace?.let { analysis.append(it.summary).append("\n\n") }
        }

        val json = report.toString(2)
        val reportFile = File(exportDir, "laporan_$stamp.json")
        reportFile.writeText(json)
        val outputFile = cleanFile ?: evidenceFile
        val outputName = cleanFile?.name ?: evidenceFile?.name ?: ""
        val isCleanOutput = cleanFile != null

        publish(100, "Selesai. Hasil BELUM masuk galeri — tekan tombol unduh untuk menyimpan.")
        ui.post {
            running = false
            btnRun.isEnabled = true
            btnPick.isEnabled = true
            lastOutputFile = outputFile
            lastOutputName = outputName
            lastReportFile = reportFile
            if (outputFile != null) {
                btnDownloadPhoto.setText(
                    if (isCleanOutput) R.string.download_clean_photo else R.string.download_evidence_copy
                )
                btnDownloadPhoto.isEnabled = true
                btnDownloadPhoto.visibility = View.VISIBLE
            }
            btnDownloadReport.visibility = View.VISIBLE
            c2paText.text = c2pa?.summary ?: "Tidak dijalankan / tidak ditemukan"
            analysisText.text = if (analysis.isBlank()) "Tidak ada ringkasan analisis." else analysis.toString()
            metadataText.text = json
        }
    }

    private fun copyFileToUri(src: File, destUri: Uri): Boolean = try {
        val out = contentResolver.openOutputStream(destUri) ?: return false
        out.use { os -> src.inputStream().use { it.copyTo(os) } }
        true
    } catch (_: Exception) {
        false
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
            ImageDecoder.decodeBitmap(source) { decoder, _, _ -> decoder.isMutableRequired = true }
        } else {
            contentResolver.openInputStream(uri)?.use { input -> BitmapFactory.decodeStream(input) }
                ?: throw IllegalArgumentException("Tidak bisa membaca gambar")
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
