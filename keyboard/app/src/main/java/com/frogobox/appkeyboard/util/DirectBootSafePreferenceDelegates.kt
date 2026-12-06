package com.frogobox.appkeyboard.util

import android.content.Context
import android.os.Build
import android.os.UserManager
import com.frogobox.sdk.delegate.preference.PreferenceDelegates
import com.frogobox.sdk.delegate.preference.PreferenceDelegatesImpl

/**
 * Direct-Boot safe [PreferenceDelegates] wrapper.
 * Uses Device-Encrypted (DE) storage while the device is locked before first unlock,
 * and standard Credential-Encrypted (CE) storage once unlocked while mirroring core IME settings to DE.
 */
class DirectBootSafePreferenceDelegates(
    context: Context,
    prefName: String
) : PreferenceDelegates {

    private val appContext = context.applicationContext
    private val deContext: Context = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        appContext.createDeviceProtectedStorageContext()
    } else {
        appContext
    }

    private val deDelegate: PreferenceDelegates by lazy {
        PreferenceDelegatesImpl(deContext, "${prefName}_de")
    }

    @Volatile
    private var ceDelegate: PreferenceDelegates? = null

    private fun activeDelegate(): PreferenceDelegates {
        if (!isUserUnlocked(appContext)) {
            return deDelegate
        }
        val existing = ceDelegate
        if (existing != null) return existing
        return synchronized(this) {
            ceDelegate ?: PreferenceDelegatesImpl(appContext, PREF_NAME).also { ceDelegate = it }
        }
    }

    private val PREF_NAME = prefName

    companion object {
        fun isUserUnlocked(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return true
            val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
            return userManager?.isUserUnlocked ?: true
        }
    }

    override fun savePrefString(key: String, value: String) {
        activeDelegate().savePrefString(key, value)
        if (isUserUnlocked(appContext)) {
            runCatching { deDelegate.savePrefString(key, value) }
        }
    }

    override fun getPrefString(key: String): String = activeDelegate().getPrefString(key)

    override fun getPrefString(key: String, defaultValue: String): String =
        activeDelegate().getPrefString(key, defaultValue)

    override fun savePrefInt(key: String, value: Int) {
        activeDelegate().savePrefInt(key, value)
        if (isUserUnlocked(appContext)) {
            runCatching { deDelegate.savePrefInt(key, value) }
        }
    }

    override fun getPrefInt(key: String): Int = activeDelegate().getPrefInt(key)

    override fun getPrefInt(key: String, defaultValue: Int): Int =
        activeDelegate().getPrefInt(key, defaultValue)

    override fun savePrefBoolean(key: String, value: Boolean) {
        activeDelegate().savePrefBoolean(key, value)
        if (isUserUnlocked(appContext)) {
            runCatching { deDelegate.savePrefBoolean(key, value) }
        }
    }

    override fun getPrefBoolean(key: String): Boolean = activeDelegate().getPrefBoolean(key)

    override fun getPrefBoolean(key: String, defaultValue: Boolean): Boolean =
        activeDelegate().getPrefBoolean(key, defaultValue)

    override fun savePrefFloat(key: String, value: Float) {
        activeDelegate().savePrefFloat(key, value)
        if (isUserUnlocked(appContext)) {
            runCatching { deDelegate.savePrefFloat(key, value) }
        }
    }

    override fun getPrefFloat(key: String): Float = activeDelegate().getPrefFloat(key)

    override fun getPrefFloat(key: String, defaultValue: Float): Float =
        activeDelegate().getPrefFloat(key, defaultValue)

    override fun savePrefLong(key: String, value: Long) {
        activeDelegate().savePrefLong(key, value)
        if (isUserUnlocked(appContext)) {
            runCatching { deDelegate.savePrefLong(key, value) }
        }
    }

    override fun getPrefLong(key: String): Long = activeDelegate().getPrefLong(key)

    override fun getPrefLong(key: String, defaultValue: Long): Long =
        activeDelegate().getPrefLong(key, defaultValue)

    override fun deletePref(key: String) {
        activeDelegate().deletePref(key)
        if (isUserUnlocked(appContext)) {
            runCatching { deDelegate.deletePref(key) }
        }
    }

    override fun nukePref() {
        activeDelegate().nukePref()
        if (isUserUnlocked(appContext)) {
            runCatching { deDelegate.nukePref() }
        }
    }

    override fun <T> save(key: String, value: T) {
        activeDelegate().save(key, value)
        if (isUserUnlocked(appContext)) {
            runCatching { deDelegate.save(key, value) }
        }
    }

    override fun <T> get(key: String, defaultValue: T): T = activeDelegate().get(key, defaultValue)
}
