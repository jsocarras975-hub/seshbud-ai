package com.seshbud.ai

/**
 * 2.7.0 Stage A passkeys + session manager (Android client).
 *
 * Endpoints (backend implementing the same shapes):
 *   POST   /v1/auth/passkey/register/options   (Bearer) -> WebAuthn
 *          creation options ({options:{...}} or top-level options)
 *   POST   /v1/auth/passkey/register/verify    (Bearer)
 *          {id, rawId, type:"public-key", response:{...}, name?}
 *          (contracts/passkey-options.json)
 *   POST   /v1/auth/passkey/auth/options       {email?} -> WebAuthn
 *          request options ({options:{...}} or top-level)
 *   POST   /v1/auth/passkey/auth/verify
 *          {id, rawId, type:"public-key", response:{...}}
 *          -> {token, user:{id,email}} (same as password login)
 *   GET    /v1/me/passkeys                     -> {passkeys:[...]}
 *   DELETE /v1/me/passkeys/{id}
 *   GET    /v1/me/sessions                     -> {sessions:[...]}
 *   DELETE /v1/me/sessions/{id}
 *   POST   /v1/me/sessions/revoke-others       -> {token?}
 *
 * Honest gating: against the live 2.1.0 backend these routes do not
 * exist yet, so every entry point degrades to the plain
 * "Passkeys activate after the server update and domain
 * verification" message. Password sign-in is never touched, and no
 * success is ever faked: a passkey counts as created only after
 * the server verifies it.
 */

import android.app.Activity
import android.os.Build
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object PasskeyManager {

    data class Outcome(
        val ok: Boolean,
        val message: String,
        /** Fresh session token when the server returned one. */
        val token: String? = null
    )

    fun deviceSupported(): Boolean =
        StageALogic.passkeyDeviceSupported(Build.VERSION.SDK_INT)

    private fun gateMessage(e: Exception): String {
        val http = e as? ApiHttpException
        val gate = StageALogic.passkeyGate(
            http?.httpCode, http?.errorCode, deviceSupported())
        return StageALogic.passkeyGateMessage(
            gate, if (gate == StageALogic.PasskeyGate.FAILED) {
                e.message
            } else null)
    }

    private fun tokenFrom(result: JSONObject): String? {
        listOf("token", "sessionToken", "accessToken").forEach { key ->
            result.optString(key).takeIf { it.isNotBlank() }
                ?.let { return it }
        }
        val session = result.optJSONObject("session")
        if (session != null) {
            listOf("token", "sessionToken").forEach { key ->
                session.optString(key).takeIf { it.isNotBlank() }
                    ?.let { return it }
            }
        }
        return null
    }

    /**
     * Verify body per contracts/passkey-options.json: the
     * Credential Manager JSON verbatim ({id, rawId, type,
     * response}); register verify also accepts an optional name.
     */
    private fun verifyBody(
        credentialJson: String, name: String? = null
    ): JSONObject {
        val body = JSONObject(credentialJson)
        if (!name.isNullOrBlank()) body.put("name", name)
        return body
    }

    /** Create a passkey for the signed-in account. */
    suspend fun createPasskey(activity: Activity, token: String): Outcome {
        if (!deviceSupported()) {
            return Outcome(
                false,
                StageALogic.passkeyGateMessage(
                    StageALogic.PasskeyGate.UNSUPPORTED_DEVICE))
        }
        val optionsJson = try {
            val result = api(
                "/v1/auth/passkey/register/options",
                JSONObject(), token)
            StageALogic.extractWebAuthnOptionsJson(
                result.toPlainMap()) { it.toJsonObject().toString() }
                ?: return Outcome(
                    false, StageALogic.PASSKEY_NOT_LIVE_MESSAGE)
        } catch (e: Exception) {
            DiagnosticsLog.record(
                activity, "", "passkey",
                "register/options failed: ${e.message}")
            return Outcome(false, gateMessage(e))
        }
        val credentialJson = try {
            val manager = CredentialManager.create(activity)
            val response = withContext(Dispatchers.Main) {
                manager.createCredential(
                    activity,
                    CreatePublicKeyCredentialRequest(optionsJson))
            }
            (response as? CreatePublicKeyCredentialResponse)
                ?.registrationResponseJson
                ?: return Outcome(
                    false,
                    "This phone didn't return a passkey. " +
                        "Your password sign-in is unchanged.")
        } catch (_: CreateCredentialCancellationException) {
            return Outcome(
                false,
                "Passkey creation cancelled. " +
                    "Your password sign-in is unchanged.")
        } catch (e: Exception) {
            DiagnosticsLog.record(
                activity, "", "passkey",
                "Credential Manager create failed: ${e.message}")
            return Outcome(
                false,
                "Couldn't create a passkey on this phone" +
                    (e.message?.let { ": $it" } ?: ".") +
                    " It may need the server update and domain " +
                    "verification first. Your password is unchanged.")
        }
        return try {
            api(
                "/v1/auth/passkey/register/verify",
                verifyBody(
                    credentialJson,
                    listOf(Build.MANUFACTURER, Build.MODEL)
                        .filter { it.isNotBlank() }
                        .joinToString(" ")),
                token)
            Outcome(true, "Passkey created ✓ You can sign in with it next time.")
        } catch (e: Exception) {
            DiagnosticsLog.record(
                activity, "", "passkey",
                "register/verify failed: ${e.message}")
            Outcome(false, gateMessage(e))
        }
    }

    /** Sign in with a passkey; Outcome.token carries the session. */
    suspend fun signInWithPasskey(
        activity: Activity, email: String
    ): Outcome {
        if (!deviceSupported()) {
            return Outcome(
                false,
                StageALogic.passkeyGateMessage(
                    StageALogic.PasskeyGate.UNSUPPORTED_DEVICE))
        }
        val optionsJson = try {
            val body = JSONObject()
            if (email.isNotBlank()) body.put("email", email.trim())
            val result = api("/v1/auth/passkey/auth/options", body)
            StageALogic.extractWebAuthnOptionsJson(
                result.toPlainMap()) { it.toJsonObject().toString() }
                ?: return Outcome(
                    false, StageALogic.PASSKEY_NOT_LIVE_MESSAGE)
        } catch (e: Exception) {
            DiagnosticsLog.record(
                activity, "", "passkey",
                "auth/options failed: ${e.message}")
            return Outcome(false, gateMessage(e))
        }
        val credentialJson = try {
            val manager = CredentialManager.create(activity)
            val request = GetCredentialRequest(
                listOf(GetPublicKeyCredentialOption(optionsJson)))
            val response = withContext(Dispatchers.Main) {
                manager.getCredential(activity, request)
            }
            (response.credential as? PublicKeyCredential)
                ?.authenticationResponseJson
                ?: return Outcome(
                    false,
                    "This phone didn't return a passkey. " +
                        "Sign in with your password instead.")
        } catch (_: GetCredentialCancellationException) {
            return Outcome(
                false,
                "Passkey sign-in cancelled. " +
                    "Your password sign-in is unchanged.")
        } catch (_: NoCredentialException) {
            return Outcome(
                false,
                "No passkey for SeshBud on this phone yet. " +
                    "Sign in with your password, then create one " +
                    "in Settings.")
        } catch (e: Exception) {
            DiagnosticsLog.record(
                activity, "", "passkey",
                "Credential Manager get failed: ${e.message}")
            return Outcome(
                false,
                "Passkey sign-in didn't work on this phone" +
                    (e.message?.let { ": $it" } ?: ".") +
                    " Sign in with your password instead.")
        }
        return try {
            val result = api(
                "/v1/auth/passkey/auth/verify",
                verifyBody(credentialJson))
            val fresh = tokenFrom(result)
            if (fresh.isNullOrBlank()) {
                Outcome(
                    false,
                    "The server accepted the passkey but didn't " +
                        "return a session — sign in with your " +
                        "password instead.")
            } else {
                Outcome(true, "Signed in with passkey ✓", fresh)
            }
        } catch (e: Exception) {
            DiagnosticsLog.record(
                activity, "", "passkey",
                "auth/verify failed: ${e.message}")
            Outcome(false, gateMessage(e))
        }
    }

    /** List passkeys; second value is the plain gate message if any. */
    suspend fun listPasskeys(
        token: String
    ): Pair<List<StageALogic.PasskeyInfo>, String?> = try {
        val result = api("/v1/me/passkeys", null, token, "GET")
        StageALogic.parsePasskeys(result.toPlainMap()) to null
    } catch (e: Exception) {
        emptyList<StageALogic.PasskeyInfo>() to gateMessage(e)
    }

    suspend fun revokePasskey(token: String, id: String): Outcome = try {
        api("/v1/me/passkeys/$id", null, token, "DELETE")
        Outcome(true, "Passkey removed.")
    } catch (e: Exception) {
        // Caller surfaces + logs the plain message in Settings.
        Outcome(false, gateMessage(e))
    }

    /** List sessions; second value is the plain gate message if any. */
    suspend fun listSessions(
        token: String
    ): Pair<List<StageALogic.SessionInfo>, String?> = try {
        val result = api("/v1/me/sessions", null, token, "GET")
        StageALogic.parseSessions(result.toPlainMap()) to null
    } catch (e: Exception) {
        val http = e as? ApiHttpException
        val gate = StageALogic.passkeyGate(
            http?.httpCode, http?.errorCode, deviceSupported = true)
        val message = when (gate) {
            StageALogic.PasskeyGate.NOT_LIVE,
            StageALogic.PasskeyGate.NOT_CONFIGURED ->
                StageALogic.SESSIONS_NOT_LIVE_MESSAGE
            else -> "Couldn't load sessions" +
                (e.message?.let { ": $it" } ?: ".")
        }
        emptyList<StageALogic.SessionInfo>() to message
    }

    suspend fun revokeSession(token: String, id: String): Outcome = try {
        api("/v1/me/sessions/$id", null, token, "DELETE")
        Outcome(true, "That session is signed out.")
    } catch (e: Exception) {
        Outcome(false, gateMessage(e))
    }

    /** Revoke every session except this phone's. */
    suspend fun revokeOtherSessions(token: String): Outcome = try {
        val result = api(
            "/v1/me/sessions/revoke-others", JSONObject(), token)
        Outcome(
            true,
            result.optString("message").takeIf { it.isNotBlank() }
                ?: "Signed out all other devices. " +
                "This phone stays signed in.",
            tokenFrom(result))
    } catch (e: Exception) {
        val http = e as? ApiHttpException
        val gate = StageALogic.passkeyGate(
            http?.httpCode, http?.errorCode, deviceSupported = true)
        Outcome(
            false,
            when (gate) {
                StageALogic.PasskeyGate.NOT_LIVE,
                StageALogic.PasskeyGate.NOT_CONFIGURED ->
                    StageALogic.SESSIONS_NOT_LIVE_MESSAGE
                else -> gateMessage(e)
            })
    }
}
