package com.example

import android.app.Application
import com.example.data.DownloadRepository
import com.example.data.PrismDatabase
import com.example.data.SettingsRepository

class PrismApplication : Application() {

    val database: PrismDatabase by lazy { PrismDatabase.getInstance(this) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(this) }
    val downloadRepository: DownloadRepository by lazy {
        DownloadRepository(
            context = this,
            dao = database.downloadDao(),
            settingsRepository = settingsRepository
        )
    }
}
