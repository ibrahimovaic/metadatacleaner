# Photo Metadata Cleaner (Android)

Aplikasi Android untuk **pembuktian karya asli** (foto/video kamera) dan **privasi metadata**.

## Empat fitur pembuktian & pemeriksaan

1. **Verifikasi C2PA penuh (`c2pa-rs`)**
   - Memakai library resmi CAI [`contentauth/c2pa-android`](https://github.com/contentauth/c2pa-android) v0.1.2 (pembungkus Rust `c2pa-rs`).
   - Memvalidasi tanda tangan COSE, hash assertion, content binding, serta status kepercayaan (`Trusted` / `Valid` / `Invalid`) dan kode `validation_status`.
   - Menampilkan `claim_generator`, signer, dan daftar `c2pa.actions`.
   - Sakelar **"Verifikasi C2PA Penuh"** pada berkas yang dipilih; hasilnya juga otomatis masuk ke laporan paket bukti asli.

2. **Audit byte-level container**
   - Menginventarisasi blok metadata/kredensial: JPEG `APP1 EXIF`, `APP1 XMP`, `APP11 JUMBF/C2PA`, `APP13 IPTC`, `APP2 ICC`; PNG `eXIf`, `iTXt`, `caBX`, dll.; MP4/MOV/HEIC `uuid`, `udta`, `meta`, `mvhd`, `ftyp` — lengkap dengan offset, ukuran, dan SHA-256 tiap blok.
   - Saat **Paket Bukti Asli** dibuat, audit membandingkan original vs salinan: `byte_identical`, blok dihapus/ditambah = 0, dan kesimpulan bahwa EXIF/C2PA asli tidak dirusak.

3. **Pencocokan master kamera (perceptual hash)**
   - **"Daftarkan sebagai Master Kamera"** menyimpan sidik jari visual (`pHash` 63-bit DCT, `dHash` 992-bit, histogram warna 64-bin) + SHA-256 ke `master_registry.json` di penyimpanan internal aplikasi (maks. 100 master). Mendukung frame video.
   - **"Cocokkan Berkas vs Master Tersimpan"** membandingkan berkas yang beredar terhadap master, menghasilkan persentase kesamaan dan kesimpulan heuristik. Tahan terhadap resize, kompresi ulang, dan edit warna ringan; bukan bukti hukum mutlak.

4. **Pemeriksaan jejak edit AI (metadata/teks)**
   - Memindai EXIF, XMP/string kontainer, dan aksi C2PA untuk kata kunci edit/generatif (`Generative Edit`, `Photo Assist`, `Galaxy AI`, `Object Eraser`, `trainedAlgorithmicMedia`, `SynthID`, `Firefly`, dll.), indikator editor non-generatif, serta indikator perangkat kamera.
   - **Batasan:** pemeriksaan teks metadata, **bukan** deteksi piksel/watermark tak terlihat, dan tidak membuktikan secara mutlak ada/tidaknya edit AI.

## Mode utama

### Paket Bukti Asli (default) — untuk konten monetisasi
- Menerima **foto atau video** dari galeri/kamera (termasuk Samsung).
- Membuat **salinan byte-for-byte** tanpa re-encode: EXIF, kontainer video, dan C2PA tetap utuh.
- Menghasilkan `.origin.json` di `Documents/PhotoMetadataCleaner` berisi label *"Hasil kamera asli (bukan AI / bukan generate)"*, SHA-256 asli & salinan, hasil verifikasi C2PA penuh, audit byte-level, dan hasil pemeriksaan jejak edit AI.
- Salinan disimpan di `Pictures/PhotoMetadataCleaner` (foto) atau `Movies/PhotoMetadataCleaner` (video).

### Bersihkan Metadata (privasi)
- Khusus foto: re-encode JPEG baru tanpa EXIF/GPS/merk perangkat/waktu/software; label transparan pilihan pengguna ditulis ke `ImageDescription`/`UserComment` + sidecar JSON.

## Menyiapkan library C2PA untuk build lokal

`app/build.gradle.kts` merujuk `app/libs/c2pa-release.aar` (diabaikan Git, 37 MB). GitHub Actions mengunduhnya otomatis dengan verifikasi SHA-256. Untuk build di Android Studio, jalankan sekali sebelum Gradle sync:

```powershell
New-Item -ItemType Directory -Force "app\libs" | Out-Null
Invoke-WebRequest "https://github.com/contentauth/c2pa-android/releases/download/0.1.2/c2pa-release.aar" -OutFile "app\libs\c2pa-release.aar"
```

Min SDK **28 (Android 9)** sesuai persyaratan `c2pa-android`.

## Batasan penting
- Aplikasi ini **tidak** mengelabui atau menurunkan skor detektor AI, dan tidak menghapus C2PA/SynthID pada mode bukti asli. Tujuannya membantu pembuktian kepemilikan & banding label AI yang salah (*false positive*) dengan menyimpan master yangutuh.
- Deteksi C2PA penuh bergantung pada validasi `c2pa-rs`; status `Valid` berarti tanda tangan valid namun penerbit belum di trust list, `Trusted` berarti dipercaya.
- Fitur edit generatif (mis. Samsung Photo Assist / Generative Edit / Object Eraser, AI upscale/denoise) dapat memicu label AI pada karya asli — hindari pada master konten monetisasi.

## Build APK
GitHub Actions otomatis membangun APK dan mempublikasikannya ke **Releases** pada setiap push ke `main`.
Manual: unduh AAR seperti di atas → buka proyek di Android Studio → Gradle sync → `Build > Build Bundle(s) / APK(s) > Build APK(s)`.
