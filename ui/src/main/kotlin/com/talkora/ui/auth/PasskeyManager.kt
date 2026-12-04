package com.talkora.ui.auth

import android.content.Context
import android.util.Log
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialNoCreateOptionException
import androidx.credentials.exceptions.CreateCredentialUnsupportedException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.exceptions.publickeycredential.GetPublicKeyCredentialDomException
import com.talkora.ui.components.findActivity
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

sealed interface PasskeyCeremonyResult {
    data class Success(val credentialJson: String) : PasskeyCeremonyResult
    data object Cancelled : PasskeyCeremonyResult
    data class Error(val message: String) : PasskeyCeremonyResult
}

/** Runs native Android Credential Manager passkey registration and sign-in ceremonies. */
object PasskeyManager {
    private const val TAG = "PasskeyManager"

    /**
     * Normalizes WebAuthn registration options from Supabase Auth so Android Credential Manager /
     * Google Play Services FIDO2 always accepts them (no null keys, non-empty rp.name & user.displayName,
     * discoverable/residentKey selection set).
     */
    internal fun normalizeRegistrationOptions(rawJson: String): String {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return rawJson
        val pk = root.optJSONObject("publicKey") ?: root
        val clean = stripNulls(pk)

        val rp = clean.optJSONObject("rp") ?: JSONObject().also { clean.put("rp", it) }
        if (rp.optString("name").isBlank()) rp.put("name", "Relay")

        val user = clean.optJSONObject("user") ?: JSONObject().also { clean.put("user", it) }
        val userName = user.optString("name").trim()
        val displayName = user.optString("displayName").trim()
        if (userName.isBlank()) user.put("name", displayName.ifBlank { "Relay user" })
        if (displayName.isBlank()) user.put("displayName", userName.ifBlank { "Relay user" })

        val credParams = clean.optJSONArray("pubKeyCredParams")
        if (credParams == null || credParams.length() == 0) {
            clean.put(
                "pubKeyCredParams",
                JSONArray().apply {
                    put(JSONObject().put("type", "public-key").put("alg", -7))
                    put(JSONObject().put("type", "public-key").put("alg", -257))
                },
            )
        }

        val selection = clean.optJSONObject("authenticatorSelection") ?: JSONObject().also {
            clean.put("authenticatorSelection", it)
        }
        if (selection.optString("residentKey").isBlank()) selection.put("residentKey", "required")
        if (!selection.has("requireResidentKey")) selection.put("requireResidentKey", true)
        if (selection.optString("userVerification").isBlank()) selection.put("userVerification", "preferred")

        if (clean.optString("attestation").isBlank()) clean.put("attestation", "none")

        val exclude = clean.optJSONArray("excludeCredentials")
        if (exclude == null || exclude.length() == 0) {
            clean.remove("excludeCredentials")
        }

        val hints = clean.optJSONArray("hints")
        if (hints == null || hints.length() == 0) clean.remove("hints")

        val ext = clean.optJSONObject("extensions")
        if (ext == null || ext.length() == 0) clean.remove("extensions")

        return clean.toString()
    }

    /** Normalizes WebAuthn authentication options for Android Credential Manager. */
    internal fun normalizeAuthenticationOptions(rawJson: String): String {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return rawJson
        val pk = root.optJSONObject("publicKey") ?: root
        val clean = stripNulls(pk)

        if (clean.optString("userVerification").isBlank()) clean.put("userVerification", "preferred")

        val allow = clean.optJSONArray("allowCredentials")
        if (allow == null || allow.length() == 0) clean.remove("allowCredentials")

        val hints = clean.optJSONArray("hints")
        if (hints == null || hints.length() == 0) clean.remove("hints")

        val ext = clean.optJSONObject("extensions")
        if (ext == null || ext.length() == 0) clean.remove("extensions")

        return clean.toString()
    }

    private fun stripNulls(obj: JSONObject): JSONObject {
        val out = JSONObject()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (obj.isNull(k)) continue
            when (val v = obj.get(k)) {
                is JSONObject -> out.put(k, stripNulls(v))
                is JSONArray -> out.put(k, stripNullsArray(v))
                else -> out.put(k, v)
            }
        }
        return out
    }

    private fun stripNullsArray(arr: JSONArray): JSONArray {
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            if (arr.isNull(i)) continue
            when (val v = arr.get(i)) {
                is JSONObject -> out.put(stripNulls(v))
                is JSONArray -> out.put(stripNullsArray(v))
                else -> out.put(v)
            }
        }
        return out
    }

    suspend fun createPasskey(activityContext: Context, requestJson: String): PasskeyCeremonyResult {
        val activity = activityContext.findActivity() ?: activityContext
        val manager = CredentialManager.create(activity)
        val normalized = normalizeRegistrationOptions(requestJson)
        return try {
            val request = CreatePublicKeyCredentialRequest(requestJson = normalized)
            val result = manager.createCredential(activity, request)
            val response = result as? CreatePublicKeyCredentialResponse
                ?: return PasskeyCeremonyResult.Error("Unexpected passkey response from device.")
            PasskeyCeremonyResult.Success(response.registrationResponseJson)
        } catch (_: CreateCredentialCancellationException) {
            PasskeyCeremonyResult.Cancelled
        } catch (_: CreateCredentialUnsupportedException) {
            PasskeyCeremonyResult.Error("Passkeys aren't supported on this device.")
        } catch (_: CreateCredentialNoCreateOptionException) {
            PasskeyCeremonyResult.Error("Set up a screen lock and Google Password Manager (or another passkey provider) to create a passkey.")
        } catch (e: CreatePublicKeyCredentialDomException) {
            Log.w(TAG, "createPasskey DOM error: ${e.domError.type} / ${e.errorMessage}", e)
            val domType = e.domError.type
            val msg = when {
                domType.contains("SecurityError", ignoreCase = true) ->
                    "App signature or domain verification failed with Google Play Services. Make sure you're signed into Google and running the official Relay app."
                domType.contains("InvalidStateError", ignoreCase = true) ->
                    "A passkey for this account already exists on this device."
                domType.contains("NotAllowedError", ignoreCase = true) ->
                    e.errorMessage?.toString()?.takeIf { it.isNotBlank() }
                        ?: "Passkey creation was blocked or cancelled by your passkey provider."
                else -> e.errorMessage?.toString()?.takeIf { it.isNotBlank() }
                    ?: "Couldn't create passkey ($domType)."
            }
            PasskeyCeremonyResult.Error(msg)
        } catch (e: CreateCredentialException) {
            Log.w(TAG, "createPasskey error: ${e.type} / ${e.errorMessage}", e)
            PasskeyCeremonyResult.Error(
                e.errorMessage?.toString()?.takeIf { it.isNotBlank() }
                    ?: "Couldn't create passkey (${e.type.substringAfterLast('.')}).",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "createPasskey unexpected error", e)
            PasskeyCeremonyResult.Error(e.message?.takeIf { it.isNotBlank() } ?: "Couldn't create passkey on this device.")
        }
    }

    suspend fun getPasskey(activityContext: Context, requestJson: String): PasskeyCeremonyResult {
        val activity = activityContext.findActivity() ?: activityContext
        val manager = CredentialManager.create(activity)
        val normalized = normalizeAuthenticationOptions(requestJson)
        return try {
            val option = GetPublicKeyCredentialOption(requestJson = normalized)
            val request = GetCredentialRequest(listOf(option))
            val result = manager.getCredential(activity, request)
            val credential = result.credential as? PublicKeyCredential
                ?: return PasskeyCeremonyResult.Error("Unexpected passkey credential returned.")
            PasskeyCeremonyResult.Success(credential.authenticationResponseJson)
        } catch (_: GetCredentialCancellationException) {
            PasskeyCeremonyResult.Cancelled
        } catch (_: NoCredentialException) {
            PasskeyCeremonyResult.Error("No passkey saved on this device for Relay. Sign in with email and password first, then add a passkey in Settings.")
        } catch (_: GetCredentialUnsupportedException) {
            PasskeyCeremonyResult.Error("Passkeys aren't supported on this device.")
        } catch (e: GetPublicKeyCredentialDomException) {
            Log.w(TAG, "getPasskey DOM error: ${e.domError.type} / ${e.errorMessage}", e)
            PasskeyCeremonyResult.Error(
                e.errorMessage?.toString()?.takeIf { it.isNotBlank() }
                    ?: "Couldn't sign in with passkey (${e.domError.type}).",
            )
        } catch (e: GetCredentialException) {
            Log.w(TAG, "getPasskey error: ${e.type} / ${e.errorMessage}", e)
            PasskeyCeremonyResult.Error(
                e.errorMessage?.toString()?.takeIf { it.isNotBlank() }
                    ?: "Couldn't sign in with passkey (${e.type.substringAfterLast('.')}).",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "getPasskey unexpected error", e)
            PasskeyCeremonyResult.Error(e.message?.takeIf { it.isNotBlank() } ?: "Couldn't sign in with passkey.")
        }
    }
}
