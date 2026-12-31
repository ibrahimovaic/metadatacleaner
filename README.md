# Photo Metadata Cleaner (Android)

Aplikasi Android untuk **pembuktian karya asli** (foto/video kamera) dan **privasi metadata**, dengan antarmuka Material 3 yang responsif (tata letak satu kolom di ponsel, dua kolom di tablet/landscape) dan ikon adaptif kamera + lencana terverifikasi.

## Antarmuka & alur kerja
- Pilih foto/video → **centang/centang mati** fitur yang ingin dijalankan (tersedia tombol *Pilih semua* / *Batalkan semua*).
- Saat **Jalankan Proses Terpilih** ditekan, aplikasi menampilkan **progress bar persentase + log langkah** yang berjalan di latar belakang.
- **Hasil TIDAK otomatis disimpan ke galeri.** Setelah selesai, muncul menu **Unduh Foto/Salinan** dan **Unduh Laporan (.json)**; lokasi penyimpanan ditentukan sendiri lewat dialog Save Document Android.

## Fitur yang bisa dipilih
1. **Paket Bukti Asli (salinan byte-identik)** — menyalin foto/video tanpa re-encode; EXIF, kontainer video, dan C2PA tetap utuh. Laporan berisi label *"Hasil kamera asli (bukan AI / bukan generate)"*, SHA-256 asli & salinan, dan perbandingan audit.
2. **Verifikasi C2PA Penuh (`c2pa-rs`)** — memakai library resmi CAI [`contentauth/c2pa-android`](https://github.com/contentauth/c2pa-android) v0.1.2: tanda tangan COSE, assertion, content binding, `Trusted`/`Valid`/`Invalid`, `claim_generator`, `c2pa.actions`, serta JSON validasi lengkap.
3. **Audit Byte-Level Kontainer** — inventarisasi JPEG `APP1 EXIF`/`APP1 XMP`/`APP11 JUMBF-C2PA`/`APP13 IPTC`/`APP2 ICC`, PNG `eXIf`/`iTXt`/`caBX`, MP4/MOV/HEIC `uuid`/`udta`/`meta`/`ftyp` + offset, ukuran, dan SHA-256 per blok; membandingkan original vs salinan pada paket bukti asli.
4. **Daftarkan Master Kamera** — menyimpan sidik jari visual (`pHash`, `dHash`, histogram warna) + SHA-256 ke `master_registry.json` di penyimpanan internal (maks. 100 master, mendukung frame video).
5. **Cocokkan vs Master Tersimpan** — membandingkan berkas yang beredar terhadap master, menghasilkan persentase kesamaan heuristik.
6. **Periksa Jejak Edit AI di Metadata** — memindai EXIF, XMP/string kontainer (awal & akhir berkas untuk MP4), dan aksi C2PA untuk kata kunci seperti *Generative Edit*, *Photo Assist*, *Galaxy AI*, *Object Eraser*, `trainedAlgorithmicMedia`, dll. **Bukan** deteksi piksel/watermark tak terlihat.
7. **Bersihkan Metadata (privasi)** — khusus foto: re-encode JPEG tanpa EXIF/GPS; tersedia pilihan label transparan (*Tanpa label*, *Foto asli*, *Diedit dengan AI*, *Dibuat dengan AI*).

## Menyiapkan library C2PA untuk build lokal

`app/build.gradle.kts` merujuk `app/libs/c2pa-release.aar` (diabaikan Git, 37 MB). GitHub Actions mengunduhnya otomatis dengan verifikasi SHA-256. Untuk build di Android Studio, jalankan sekali sebelum Gradle sync:

```powershell
New-Item -ItemType Directory -Force "app\libs" | Out-Null
Invoke-WebRequest "https://github.com/contentauth/c2pa-android/releases/download/0.1.2/c2pa-release.aar" -OutFile "app\libs\c2pa-release.aar"
```

Min SDK **28 (Android 9)**, compile SDK **36** sesuai persyaratan `c2pa-android`.

## Batasan penting
- Aplikasi ini **tidak** menghapus atau mem-bypass C2PA/SynthID/watermark tak terlihat, **tidak** mem-porting pipeline seperti `0xROOTPLS/DeSynth` atau `JayDev-27/Synthid-remover`, dan **tidak** menurunkan skor detektor AI. Tujuannya membantu pembuktian kepemilikan & banding label AI yang salah (*false positive*) dengan menjaga master kamera tetap utuh.
- Label dan laporan adalah dokumentasi klaim pemilik, **bukan jaminan** platform akan mencabut label AI.
- Deteksi C2PA penuh bergantung pada validasi `c2pa-rs`; status `Valid` berarti tanda tangan valid namun penerbit belum di trust list, `Trusted` berarti dipercaya.
- Fitur edit generatif (Samsung Photo Assist / Generative Edit / Object Eraser, AI upscale/denoise) dapat memicu label AI pada karya asli — hindari pada master konten monetisasi.

## Build APK
GitHub Actions otomatis membangun APK dan mempublikasikannya ke **Releases** pada setiap push ke `main`.
Manual: unduh AAR seperti di atas → buka proyek di Android Studio → Gradle sync → `Build > Build Bundle(s) / APK(s) > Build APK(s)`.
