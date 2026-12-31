# Photo Metadata Cleaner (Android)

Aplikasi Android untuk **pembuktian karya asli** dan **privasi metadata**, mendukung **foto maupun video**.

## Dua mode

### 1. Paket Bukti Asli (default) — untuk foto/video yang akan dimonetisasi
- Menerima **foto atau video** dari galeri/kamera (termasuk Samsung).
- Membuat **salinan byte-for-byte** tanpa re-encode: EXIF, kontainer video, dan manifest **C2PA / Content Credentials** tetap utuh sehingga tanda tangan asli tidak rusak.
- Membuat laporan `.origin.json` berisi:
  - `label`: **"Hasil kamera asli (bukan AI / bukan generate)"**
  - jenis media, nama & ukuran berkas asli
  - SHA-256 berkas asli + SHA-256 salinan + `byte_identical`
  - waktu, hasil penanda C2PA (deteksi dasar), ringkasan EXIF
- Salinan disimpan di `Pictures/PhotoMetadataCleaner` (foto) atau `Movies/PhotoMetadataCleaner` (video); laporan di `Documents/PhotoMetadataCleaner`.
- Gunakan paket ini untuk **banding label AI / Account Status** di platform: master kamera yang utuh + hash + timestamp + C2PA adalah bukti keaslian.

### 2. Bersihkan Metadata (privasi) — untuk berbagi tanpa jejak perangkat
- Khusus foto: membaca piksel lalu menyimpan ulang JPEG baru tanpa EXIF/GPS/merk perangkat/waktu/software.
- Menulis **hanya label transparan** yang dipilih pengguna (`Foto asli kamera`, `Diedit dengan AI (bukan dibuat AI)`, atau `Dibuat dengan AI`) ke `ImageDescription`/`UserComment` + sidecar JSON berisi SHA-256 asli.
- Foto asli tidak diubah.

## Batasan penting
- Deteksi C2PA di aplikasi ini adalah **pemeriksaan penanda dasar** (8 MB awal), **bukan verifikasi kriptografis penuh**. Untuk validasi resmi gunakan alat Content Credentials / `c2pa-rs`.
- Aplikasi ini **tidak** dirancang untuk mengelabui atau menurunkan skor detektor AI. Tujuannya membuktikan keaslian kamera dan pelabelan yang jujur.
- Detektor modern dapat memakai C2PA, watermark tak terlihat, dan analisis piksel. Fitur edit generatif (mis. Samsung Photo Assist / Generative Edit / Object Eraser, AI upscale/denoise/background removal) dapat memicu label AI pada karya yang sebenarnya asli — hindari fitur tersebut pada master konten monetisasi.

## Build APK
GitHub Actions otomatis membangun APK dan mempublikasikannya ke **Releases** pada setiap push ke `main`.

Manual: buka proyek di Android Studio → Gradle sync → `Build > Build Bundle(s) / APK(s) > Build APK(s)`.
