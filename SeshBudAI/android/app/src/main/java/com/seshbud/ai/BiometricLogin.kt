package com.seshbud.ai

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 2.0.1 biometric LOGIN (separate from the 2.0 app lock).
 *
 * After a password sign-in the user can opt in: the session token is
 * encrypted with an Android Keystore AES-256-GCM key that requires
 * biometric authentication for every use (BiometricPrompt CryptoObject,
 * BIOMETRIC_STRONG) and is invalidated when a new fingerprint/face is
 * enrolled. Only ciphertext + IV + email live in SharedPreferences; the
 * password is never stored. Password fallback always remains available.
 * Signing out, changing the password, or deleting the account wipes it.
 */
internal object BiometricLogin {
    private const val KEY_ALIAS = "seshbud_biometric_login_key"
    private const val PREFS = "seshbud_biometric_login"
    private const val ENTRY = "token"
    private const val EMAIL = "email"
    private const val DECLINED = "declined"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(ENTRY, null) != null

    fun savedEmail(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(EMAIL, "") ?: ""

    fun wasDeclined(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(DECLINED, false)

    fun markDeclined(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(DECLINED, true).apply()
    }

    /** Fingerprint/face strong enough to unlock a CryptoObject key. */
    fun canUse(context: Context): Boolean = try {
        BiometricManager.from(context).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG
        ) == BiometricManager.BIOMETRIC_SUCCESS
    } catch (_: Exception) { false }

    fun disable(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(ENTRY).remove(EMAIL).apply()
        try {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .deleteEntry(KEY_ALIAS)
        } catch (_: Exception) { }
    }

    /** Prompt, then encrypt [token] under the biometric-bound key. */
    fun enroll(context: Context, token: String, email: String,
               onDone: () -> Unit, onError: (String) -> Unit) {
        val activity = context as? FragmentActivity
        if (activity == null) { onError("Biometric login unavailable here."); return }
        try {
            disable(context) // fresh key every enrollment
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, createKey())
            prompt(activity, cipher, "Enable fingerprint login",
                "Confirm it's you to save your sign-in on this phone",
                onSuccess = { authed ->
                    try {
                        val iv = Base64.encodeToString(authed.iv, Base64.NO_WRAP)
                        val encrypted = Base64.encodeToString(
                            authed.doFinal(token.toByteArray(Charsets.UTF_8)),
                            Base64.NO_WRAP)
                        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            .edit().putString(ENTRY, "$iv:$encrypted")
                            .putString(EMAIL, email).remove(DECLINED).apply()
                        onDone()
                    } catch (e: Exception) {
                        onError(e.message ?: "Couldn't enable fingerprint login.")
                    }
                }, onError = onError)
        } catch (e: Exception) {
            onError(e.message ?: "Couldn't enable fingerprint login.")
        }
    }

    /** Prompt, then decrypt the saved token. Password stays as fallback. */
    fun login(context: Context, onToken: (String) -> Unit,
              onError: (String) -> Unit) {
        val activity = context as? FragmentActivity
        if (activity == null) { onError("Biometric login unavailable here."); return }
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(ENTRY, null)
        if (stored == null) { onError("Fingerprint login isn't set up yet."); return }
        try {
            val (ivB64, cipherB64) = stored.split(":", limit = 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, existingKey(),
                GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)))
            prompt(activity, cipher, "Sign in to SeshBud",
                "Use your fingerprint or face",
                onSuccess = { authed ->
                    try {
                        onToken(String(authed.doFinal(
                            Base64.decode(cipherB64, Base64.NO_WRAP)),
                            Charsets.UTF_8))
                    } catch (_: Exception) {
                        disable(context)
                        onError("Saved sign-in expired — use your password, " +
                            "then re-enable fingerprint login.")
                    }
                }, onError = onError)
        } catch (_: KeyPermanentlyInvalidatedException) {
            // New fingerprint/face enrolled since setup: key is dead.
            disable(context)
            onError("Biometrics changed on this phone — sign in with your " +
                "password, then re-enable fingerprint login.")
        } catch (e: Exception) {
            onError(e.message ?: "Fingerprint login failed — use your password.")
        }
    }

    private fun prompt(activity: FragmentActivity, cipher: Cipher,
                       title: String, subtitle: String,
                       onSuccess: (Cipher) -> Unit,
                       onError: (String) -> Unit) {
        val prompt = BiometricPrompt(activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult) {
                    val authed = result.cryptoObject?.cipher
                    if (authed != null) onSuccess(authed)
                    else onError("Fingerprint login failed — use your password.")
                }
                override fun onAuthenticationError(errorCode: Int,
                                                   errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                        onError(errString.toString())
                    }
                }
            })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title).setSubtitle(subtitle)
            .setNegativeButtonText("Use password")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    private fun existingKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)
            ?.secretKey ?: throw IllegalStateException("No biometric key")
    }

    private fun createKey(): SecretKey {
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val builder = KeyGenParameterSpec.Builder(KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Per-use auth (0s validity), strong biometrics only.
            builder.setUserAuthenticationParameters(
                0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        generator.init(builder.build())
        return generator.generateKey()
    }
}
