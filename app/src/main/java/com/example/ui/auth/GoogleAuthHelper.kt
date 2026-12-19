package com.example.ui.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest

tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun resolveDefaultWebClientId(context: Context): String? {
    val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
    if (resId == 0) return null
    return try {
        context.getString(resId).takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }
}

fun getAppSigningSha1(context: Context): String? {
    return try {
        val pm = context.packageManager
        val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signingInfo = info.signingInfo
            val sig = if (signingInfo?.hasMultipleSigners() == true) {
                signingInfo.apkContentsSigners?.firstOrNull()
            } else {
                signingInfo?.signingCertificateHistory?.firstOrNull()
            }
            sig?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            @Suppress("DEPRECATION")
            info.signatures?.firstOrNull()?.toByteArray()
        }
        val bytes = certBytes ?: return null
        val digest = MessageDigest.getInstance("SHA-1").digest(bytes)
        digest.joinToString(":") { "%02X".format(it) }
    } catch (_: Exception) {
        null
    }
}

private fun isLikelyConfigOrSha1Error(rawMessage: String?): Boolean {
    if (rawMessage.isNullOrBlank()) return false
    val m = rawMessage.lowercase()
    return m.contains("reauth") ||
        m.contains("[16]") ||
        m.contains("[10]") ||
        m.contains("28444") ||
        m.contains("developer") ||
        m.contains("sha") ||
        m.contains("signature") ||
        m.contains("not authorized") ||
        m.contains("caller is not authorized") ||
        m.contains("misconfig") ||
        m.contains("api exception: 10")
}

private fun isUserDismissal(rawMessage: String?): Boolean {
    if (rawMessage.isNullOrBlank()) return true
    val m = rawMessage.lowercase()
    if (isLikelyConfigOrSha1Error(m)) return false
    return m.contains("cancel") ||
        m.contains("dismiss") ||
        m.contains("closed") ||
        m.contains("user")
}

private fun formatAuthError(context: Context, error: Throwable): String {
    val detail = error.localizedMessage ?: error.javaClass.simpleName
    if (isLikelyConfigOrSha1Error(detail)) {
        val sha1 = getAppSigningSha1(context)
        val shaNote = if (!sha1.isNullOrBlank()) "\n\nAdd this APK SHA-1 in Firebase Console:\n$sha1" else ""
        return "Google rejected this app's signing certificate ($detail).$shaNote"
    }
    return "Google Sign-In failed: $detail"
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
) {
    if (Firebase.auth.currentUser != null) {
        onAuthSuccess()
        return
    }
    val activity = context.findActivity() ?: run {
        onUnauthenticated()
        return
    }
    val clientId = resolveDefaultWebClientId(context) ?: run {
        onUnauthenticated()
        return
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()

    scope.launch {
        try {
            val result = withTimeoutOrNull(4_500L) {
                credentialManager.getCredential(activity, request)
            }
            val cred = result?.credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {}
) {
    val activity = context.findActivity() ?: run {
        onAuthError("Unable to launch Google Sign-In without an Activity context.")
        return
    }
    val clientId = resolveDefaultWebClientId(context) ?: run {
        onAuthError("Google Sign-In configuration missing: google-services.json was not included in this build.")
        return
    }

    scope.launch {
        try {
            val primaryRequest = GetCredentialRequest.Builder()
                .addCredentialOption(
                    GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
                )
                .build()

            val credential = try {
                credentialManager.getCredential(activity, primaryRequest).credential
            } catch (e: GetCredentialCancellationException) {
                val msg = e.message.orEmpty()
                if (!isUserDismissal(msg)) {
                    Log.e("Auth", "Sign-in rejected inside CredentialManager: $msg", e)
                    onAuthError(formatAuthError(context, e))
                } else {
                    Log.w("Auth", "Google Sign-In cancelled by user: $msg")
                    onAuthCancelled()
                }
                return@launch
            } catch (primaryErr: GetCredentialException) {
                Log.w("Auth", "Primary SignInWithGoogle option failed (${primaryErr.javaClass.simpleName}: ${primaryErr.message}); retrying with GoogleIdOption")
                val fallbackRequest = GetCredentialRequest.Builder()
                    .addCredentialOption(
                        GetGoogleIdOption.Builder()
                            .setFilterByAuthorizedAccounts(false)
                            .setServerClientId(clientId)
                            .setAutoSelectEnabled(false)
                            .build()
                    )
                    .build()
                credentialManager.getCredential(activity, fallbackRequest).credential
            }

            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                if (idToken.isBlank()) {
                    onAuthError("Google returned an empty sign-in token. Please try again.")
                    return@launch
                }
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
                if (Firebase.auth.currentUser != null) {
                    onAuthSuccess()
                } else {
                    onAuthError("Account selected, but Firebase session did not start. Please try again.")
                }
            } else {
                onAuthError("Unexpected credential type returned (${credential.type}). Please update Google Play Services.")
            }
        } catch (e: GetCredentialCancellationException) {
            val msg = e.message.orEmpty()
            if (!isUserDismissal(msg)) {
                Log.e("Auth", "Fallback sign-in rejected: $msg", e)
                onAuthError(formatAuthError(context, e))
            } else {
                Log.w("Auth", "Google Sign-In cancelled: $msg")
                onAuthCancelled()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("Auth", "Google Sign-In failed", e)
            onAuthError(formatAuthError(context, e))
        }
    }
}

fun signOut(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    beforeSignOut: suspend () -> Unit = {},
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                beforeSignOut()
            } catch (e: Exception) {
                Log.w("Auth", "Pre-sign-out cleanup warning: ${e.message}")
            }
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("Auth", "Failed to clear credential state: ${e.message}")
            } finally {
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}

