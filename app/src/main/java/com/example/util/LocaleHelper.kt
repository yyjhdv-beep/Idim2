package com.example.util

import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.ui.unit.LayoutDirection
import com.example.data.AppLanguage
import java.util.Locale

object LocaleHelper {

    fun resolveLocale(language: AppLanguage, systemConfiguration: Configuration): Locale {
        return when (language) {
            AppLanguage.ENGLISH -> Locale.ENGLISH
            AppLanguage.PERSIAN -> Locale.forLanguageTag("fa")
            AppLanguage.SYSTEM -> systemConfiguration.locales[0] ?: Locale.getDefault()
        }
    }

    fun isRtl(language: AppLanguage, systemConfiguration: Configuration): Boolean {
        return when (language) {
            AppLanguage.PERSIAN -> true
            AppLanguage.ENGLISH -> false
            AppLanguage.SYSTEM -> {
                val sysLocale = systemConfiguration.locales[0] ?: Locale.getDefault()
                sysLocale.language.equals("fa", ignoreCase = true) ||
                    sysLocale.language.equals("ar", ignoreCase = true)
            }
        }
    }

    fun layoutDirection(language: AppLanguage, systemConfiguration: Configuration): LayoutDirection {
        return if (isRtl(language, systemConfiguration)) LayoutDirection.Rtl else LayoutDirection.Ltr
    }

    fun createLocalizedContext(baseContext: Context, language: AppLanguage): Context {
        if (language == AppLanguage.SYSTEM) return baseContext
        val locale = resolveLocale(language, baseContext.resources.configuration)
        val config = Configuration(baseContext.resources.configuration).apply {
            setLocale(locale)
            setLayoutDirection(locale)
        }
        val configContext = baseContext.createConfigurationContext(config)
        return object : ContextWrapper(baseContext) {
            override fun getResources(): Resources = configContext.resources
            override fun getAssets(): AssetManager = configContext.assets
        }
    }
}
