package com.example.photometadatacleaner

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private enum class LabelKind(val text: String) {
        NONE("Tidak dipilih"),
        ORIGINAL("Foto asli (kamera / bukan AI)"),
        EDITED_WITH_AI("Diedit dengan AI (bukan dibuat AI)"),
        GENERATED_WITH_AI("Dibuat dengan AI (generated)")
    }

    private lateinit var imagePreview: ImageView
    private lateinit var btnPick: Button
    private lateinit var btnLabelOriginal: Button
    private lateinit var btnLabelEditedAi: Button
    private lateinit var btnLabelGeneratedAi: Button
    private lateinit var btnClean: Button
    private lateinit var statusText: TextView
    private lateinit var c2paText: TextView
    private lateinit var metadataText: TextView

    private var selectedUri: Uri? = null
    private var label = LabelKind.NONE

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedUri = uri
            imagePreview.setImageURI(uri)
            btnClean.isEnabled = true
            statusText.text = "Foto dipilih. Pilih label transparan lalu simpan salinan bersih."
            c2paText.text = C2paReader.inspect(contentResolver, uri)
            metadataText.text = readMetadata(uri) + "\n\nSHA-256 asli: " + sha256Of(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        imagePreview = findViewById(R.id.imagePreview)
        btnPick = findViewById(R.id.btnPick)
        btnLabelOriginal = findViewById(R.id.btnLabelOriginal)
        btnLabelEditedAi = findViewById(R.id.btnLabelEditedAi)
        btnLabelGeneratedAi = findViewById(R.id.btnLabelGeneratedAi)
        btnClean = findViewById(R.id.btnClean)
        statusText = findViewById(R.id.statusText)
        c2paText = findViewById(R.id.c2paText)
        metadataText = findViewById(R.id.metadataText)

        btnPick.setOnClickListener { pickImage.launch("image/*") }

        btnLabelOriginal.setOnClickListener { setLabel(LabelKind.ORIGINAL) }
        btnLabelEditedAi.setOnClickListener { setLabel(LabelKind.EDITED_WITH_AI) }
        btnLabelGeneratedAi.setOnClickListener { setLabel(LabelKind.GENERATED_WITH_AI) }

        btnClean.setOnClickListener {
            val uri = selectedUri
            if (uri == null) {
                statusText.text = "Pilih foto dulu."
                return@setOnClickListener
            }
            cleanAndSave(uri)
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
                if (found.isEmpty()) {
                    "Tidak ada metadata EXIF yang terbaca (atau sudah bersih)."
                } else {
                    "Metadata EXIF terdeteksi:\n" + found.joinToString("\n")
                }
            } ?: "Gagal membaca metadata."
        } catch (e: Exception) {
            "Gagal membaca metadata: ${e.message}"
        }
    }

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

            // Tambahkan hanya label transparan yang dipilih pengguna (tanpa EXIF/GPS/perangkat).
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
                val sidecar = File(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) getExternalFilesDir(null) ?: cacheDir
                    else File(getExternalFilesDir(null), "cleaned"),
                    "clean_$stamp.$labelSlug.json"
                )
                sidecar.writeText(
                    "{\n" +
                        "  \"label\": \"${label.text}\",\n" +
                        "  \"original_sha256\": \"$originalHash\",\n" +
                        "  \"output_sha256\": \"${sha256Of(savedUri)}\",\n" +
                        "  \"saved_at\": \"$stamp\"\n" +
                        "}\n"
                )
                statusText.text = "Berhasil. Salinan bersih disimpan:\n$savedUri\n\nCatatan asli SHA-256: $originalHash"
                c2paText.text = C2paReader.inspect(contentResolver, savedUri)
                metadataText.text = "Metadata hasil (hanya label yang Anda pilih):\n" + readMetadata(savedUri) +
                    "\n\nFoto asli tidak diubah."
            } else {
                statusText.text = "Gagal menyimpan file."
            }
        } catch (e: Exception) {
            statusText.text = "Error: ${e.message}"
        }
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
        return ByteArrayOutputStream().apply { write(md.digest()) }
            .toByteArray().joinToString("") { "%02x".format(it) }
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
