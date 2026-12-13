package com.music.bitchord.data.backup

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.music.bitchord.BuildConfig
import com.music.bitchord.R
import java.io.IOException
import java.security.MessageDigest

/**
 * Turns a failed Google Drive connection into something a listener can act on.
 *
 * `UNREGISTERED_ON_API_CONSOLE` (and `DEVELOPER_ERROR`) mean Google has no
 * Android OAuth client for this exact package and signing certificate. No
 * code change on the phone can fix that, so the message says the integration
 * is not enabled for this build; DEV builds add the package and SHA-1 that
 * have to be registered in Google Cloud Console.
 */
object DriveErrors {

    fun isUnregistered(error: Throwable): Boolean {
        val api = error as? ApiException
        val text = error.message.orEmpty()
        return text.contains("UNREGISTERED_ON_API_CONSOLE") ||
            api?.statusCode == CommonStatusCodes.DEVELOPER_ERROR
    }

    fun describe(context: Context, error: Throwable): String = when {
        isUnregistered(error) -> buildString {
            append(context.getString(R.string.drive_not_registered))
            if (BuildConfig.FLAVOR == "dev") {
                append("\n\n")
                append(context.getString(R.string.drive_not_registered_dev, context.packageName, signingSha1(context) ?: "?"))
            }
        }
        (error as? ApiException)?.statusCode == CommonStatusCodes.NETWORK_ERROR || error is IOException ->
            context.getString(R.string.drive_network_error)
        else -> error.message ?: context.getString(R.string.unknown_error)
    }

    /** The SHA-1 of the certificate this install is signed with, as Google Cloud Console shows it. */
    @Suppress("DEPRECATION")
    fun signingSha1(context: Context): String? = runCatching {
        val pm = context.packageManager
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners
        } else {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
        }
        val cert = signatures?.firstOrNull()?.toByteArray() ?: return null
        MessageDigest.getInstance("SHA-1").digest(cert).joinToString(":") { "%02X".format(it) }
    }.getOrNull()
}
