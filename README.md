# AMM Maps v3.0.0 — Android & Wear OS

Aplikasi peta lapangan **AMM Maps** versi **Android Smartphone (`:app`)** dan **Wear OS Smartwatch (`:wear`)** buatan **PT Antareja Mahada Makmur (AMM)** — Developer: **Fitra Berlian** (`fitraberlian2@gmail.com`).

## Unduh APK Siap Pasang (v3.0.0)
- **Android Smartphone (20 MB):** [`releases/AMM-Maps-Phone-v3.0.0.apk`](releases/AMM-Maps-Phone-v3.0.0.apk)
- **Wear OS Smartwatch (7.1 MB):** [`releases/AMM-Maps-WearOS-v3.0.0.apk`](releases/AMM-Maps-WearOS-v3.0.0.apk)

> **Catatan Wear OS:** Kedua APK ditandatangani dengan keystore yang sama (`applicationId = com.geofield.maps`) agar sinkronisasi **Wearable Data Layer** antara HP dan Jam Wear OS berjalan otomatis.

## Fitur Utama (v3.0.0)
- **GeoPDF Resolusi Tajam (Anti-Pecah saat Zoom)** + parser ISO 32000 & TerraGo GeoPDF + **Kalibrasi Manual 2-Titik** + **Bagikan Peta PDF**.
- **Peta Dasar OpenStreetMap (OSM Standar, OpenTopoMap, Satelit Esri)** dengan cache offline.
- **Sumber Lokasi Fleksibel:** pilih **GPS HP (Internal + Barometer)** atau **Alat Eksternal (RTK GNSS via Mock Location)** — langsung mengarahkan ke Pengaturan Mode Pengembang / Mock Location Android, dan menggunakan posisi & elevasi langsung dari RTK GNSS (tanpa barometer HP).
- **Impor & Ekspor KMZ/KML (Kompatibel Penuh Avenza Maps iOS)** lengkap dengan **42 simbol Avenza**, foto kamera langsung, serta **Impor AutoCAD DXF** dengan **Zona WGS 1984 UTM Indonesia (46N–54S)**.
- **Form Lapangan Tambang:** Grade (`SAP 1`, `SAP 2`, `SAP 3`, `Low grade`), Selektivitas (`Selective`, `Non Selective`), Nilai Assay, dan Kamera langsung.
- **Stakeout Koordinat XY (UTM / DD / DMS)**, **Elevasi GPS + Barometer**, **Kompas Live & Animasi Kalibrasi Putar Angka 8 (∞)**, dan **Tema Otomatis / Terang / Gelap**.
- **Integrasi Wear OS:** buka peta di layar bulat jam, zoom via tombol **Crown**, mode **Penghemat Baterai**, dan **In-App Always-On Display (AOD)** saat layar jam ditutup telapak tangan.

## Build Lokal
```bash
gradle :app:assembleRelease :wear:assembleRelease --no-daemon
```

## Versi iOS (iPhone)
Kode sumber & workflow `.ipa` untuk iPhone tersedia di repositori: [amm-maps-ios](https://github.com/fitrahberlian-prog/amm-maps-ios).
