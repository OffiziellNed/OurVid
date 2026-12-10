# OurVid

Aplikasi Android untuk download video dan musik (MP3) dari YouTube, Instagram, TikTok, X, Facebook, dan ribuan situs lain. Dibuat di atas [yt-dlp](https://github.com/yt-dlp/yt-dlp) lewat [youtubedl-android](https://github.com/JunkFood02/youtubedl-android).

© Offiziell Ned

## Download APK

Buka tab **Releases** di repo ini, lalu ambil APK di rilis paling atas:

- `arm64-v8a`: untuk hampir semua HP Android sekarang.
- `armeabi-v7a`: untuk HP lama 32-bit.
- `universal`: jalan di semua HP, ukurannya paling besar.

Setiap ada perubahan di branch `main`, GitHub Actions otomatis membuat APK baru.

## Fitur

- Splash logo, lalu satu halaman dashboard tanpa scroll.
- Video (MP4) dengan pilihan Terbaik / 1080p / 720p / 480p. Kualitas yang tidak ada di video tersebut otomatis nonaktif.
- Musik MP3 320 / 256 / 192 / 128 kbps, lengkap dengan cover dan info lagu.
- Download satu playlist / profil penuh.
- Login lewat file `cookies.txt` untuk konten yang butuh login.
- Share link langsung dari YouTube / Instagram / TikTok ke OurVid.
- Download tetap jalan di latar belakang (ada notifikasi progress dan tombol Batal).
- Hasil tersimpan di `Download/OurVid`.
- yt-dlp diperbarui otomatis saat aplikasi dibuka (maksimal sekali sehari).

## Kunci tanda tangan (opsional, disarankan)

Tanpa pengaturan ini, setiap build ditandatangani dengan kunci debug acak dari GitHub. Akibatnya, memasang versi baru di atas versi lama bisa ditolak, sehingga versi lama harus di-uninstall dulu.

Supaya update bisa langsung dipasang di atas versi lama, isi dua secret di **Settings → Secrets and variables → Actions**:

- `OURVID_KEYSTORE_BASE64`: isi file keystore (`.jks`) dalam bentuk base64.
- `OURVID_KEYSTORE_PASSWORD`: password keystore tersebut (alias kunci: `ourvid`).

Jangan pernah commit file keystore atau password-nya ke repo ini.
