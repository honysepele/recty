# Recty

**Recty** adalah aplikasi Android untuk merekam layar dan membantu menyiapkan konten video agar lebih mudah dibagikan. Project ini dikembangkan menggunakan Kotlin dan Jetpack Compose.

## Fitur

- **Screen recording** — merekam aktivitas layar Android.
- **Auto edit** — alur pengeditan otomatis untuk membantu menyiapkan hasil rekaman.
- **Voice** — dukungan suara bawaan dan opsi pemrosesan berbasis AI.
- **Android UI modern** — antarmuka dibangun dengan Jetpack Compose.
- **Build APK otomatis** — GitHub Actions menjalankan build debug dan menyimpan APK sebagai artifact.

## Teknologi

- Kotlin
- Android SDK
- Jetpack Compose
- Gradle
- GitHub Actions

## Build APK

Build otomatis berjalan ketika ada push atau pull request ke repository.

1. Buka tab **Actions**.
2. Pilih workflow **Build APK**.
3. Buka workflow run yang berhasil.
4. Unduh artifact **recrty-debug-apk**.
5. Ekstrak ZIP artifact untuk mendapatkan file APK.

Untuk build lokal, gunakan JDK 17 dan Android SDK yang sesuai dengan konfigurasi project:

```bash
gradle :app:assembleDebug
```

APK debug akan tersedia di:

```
app/build/outputs/apk/debug/
```

## Struktur Project

Source code aplikasi berada di direktori `app/`. Konfigurasi Gradle berada di root project dan workflow build berada di `.github/workflows/build.yml`.

## Status

Project masih dalam pengembangan. Fitur dan stabilitas dapat berubah seiring pembaruan.

---

Dikembangkan oleh [HONYSEPELE](https://github.com/honysepele).
