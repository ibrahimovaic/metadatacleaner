# Photo Metadata Cleaner (Android)

Aplikasi Android sederhana untuk **privasi** dan **kejujuran asal-usul gambar**: memilih foto (termasuk foto kamera Samsung), menampilkan metadata EXIF + penanda C2PA, lalu menyimpan **salinan baru** yang dibersihkan metadata sensitif dengan **label transparan** pilihan pengguna.

## Fitur
- Baca metadata EXIF: merk/model perangkat, tanggal, software, GPS, lensa, ID unik.
- Deteksi dasar penanda **C2PA / Content Credentials** (marker check, bukan verifikasi kriptografis penuh).
- Pilih label transparan untuk salinan hasil:
  - `Foto asli (kamera / bukan AI)`
  - `Diedit dengan AI (bukan dibuat AI)`
  - `Dibuat dengan AI (generated)`
- Simpan salinan JPEG baru tanpa EXIF/GPS/perangkat; label yang dipilih ditulis sebagai `ImageDescription`/`UserComment` + file sidecar JSON berisi SHA-256 berkas asli dan hasil.
- Foto asli **tidak diubah**.

## Cara kerja
- Piksel gambar dibaca lalu disimpan ulang (re-encode) agar metadata bawaan tidak ikut tersalin.
- Orientasi diperbaiki sebelum disimpan agar tidak miring.

## Batasan penting
- Deteksi C2PA di aplikasi ini adalah **pemeriksaan penanda dasar**. Untuk validasi tanda tangan kriptografis, gunakan alat resmi Content Credentials / `c2pa-rs`.
- Aplikasi ini **tidak** dirancang untuk mengelabui atau menurunkan skor detektor gambar AI. Tujuannya adalah privasi metadata dan pelabelan yang akurat.
- Detektor modern dapat memakai C2PA, watermark tak terlihat, dan analisis piksel; menghapus EXIF saja tidak mengubah sinyal tersebut.

## Build APK
GitHub Actions pada repo ini otomatis membangun APK dan mempublikasikannya ke **Releases** setiap ada push ke `main`.

Manual:
1. Buka folder proyek di **Android Studio**.
2. Tunggu Gradle sync (butuh Android SDK).
3. `Build > Build Bundle(s) / APK(s) > Build APK(s)`.
4. APK debug di `app/build/outputs/apk/debug/`.
