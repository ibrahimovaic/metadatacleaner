# Photo Metadata Cleaner (Android)

Aplikasi Android sederhana untuk **privasi**: memilih foto (termasuk foto kamera Samsung), menampilkan metadata EXIF, lalu menyimpan **salinan baru** yang sudah dibersihkan metadatanya.

## Cara kerja
- Foto asli **tidak diubah**.
- Aplikasi membaca piksel foto lalu menyimpan ulang sebagai JPEG baru (re-encode), sehingga metadata EXIF bawaan tidak ikut tersalin.
- Orientasi foto diperbaiki sebelum disimpan agar tidak miring.

## Batasan penting
- Ini untuk pembersihan metadata/privasi.
- Ini **tidak** menjamin menghilangkan deteksi gambar AI berbasis analisis piksel/watermark.

## Build APK
1. Buka folder proyek ini di **Android Studio**.
2. Tunggu Gradle sync selesai (butuh Android SDK).
3. Build APK: `Build > Build Bundle(s) / APK(s) > Build APK(s)`.
4. APK debug akan ada di `app/build/outputs/apk/debug/`.

## Catatan
- Output disimpan ke `Pictures/PhotoMetadataCleaner` (Android 10+).
- Izin yang diminta: akses gambar/media untuk memilih foto.
