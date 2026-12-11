package com.offiziellned.ourvid

import android.app.Application

class OurVidApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Menyiapkan python + yt-dlp + ffmpeg di latar belakang sejak aplikasi dibuka
        Engine.init(this)
        // Cek kode aktivasi yang tersimpan, lalu verifikasi ulang ke server
        License.init(this)
    }
}
