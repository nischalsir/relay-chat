package com.talkora.ui.auth

import android.content.Context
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
import kotlinx.coroutines.CancellationException

sealed interface PasskeyCeremonyResult {
    data class Success(val credentialJson: String) : PasskeyCeremonyResult
    data object Cancelled : PasskeyCeremonyResult
    data class Error(val message: String) : PasskeyCeremonyResult
}

/** Runs native Android Credential Manager passkey registration and sign-in ceremonies. */
object PasskeyManager {
    suspend fun createPasskey(activityContext: Context, requestJson: String): PasskeyCeremonyResult {
        val manager = CredentialManager.create(activityContext)
        return try {
            val request = CreatePublicKeyCredentialRequest(requestJson = requestJson)
            val result = manager.createCredential(activityContext, request)
            val response = result as? CreatePublicKeyCredentialResponse
                ?: return PasskeyCeremonyResult.Error("Unexpected passkey response from device.")
            PasskeyCeremonyResult.Success(response.registrationResponseJson)
        } catch (_: CreateCredentialCancellationException) {
            PasskeyCeremonyResult.Cancelled
        } catch (_: CreateCredentialUnsupportedException) {
            PasskeyCeremonyResult.Error("Passkeys aren't supported on this device.")
        } catch (_: CreateCredentialNoCreateOptionException) {
            PasskeyCeremonyResult.Error("Set up a screen lock and Google Password Manager (or another passkey provider) to create a passkey.")
        } catch (e: CreateCredentialException) {
            PasskeyCeremonyResult.Error(e.errorMessage?.toString()?.takeIf { it.isNotBlank() } ?: "Couldn't create passkey on this device.")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            PasskeyCeremonyResult.Error("Couldn't create passkey on this device.")
        }
    }

    suspend fun getPasskey(activityContext: Context, requestJson: String): PasskeyCeremonyResult {
        val manager = CredentialManager.create(activityContext)
        return try {
            val option = GetPublicKeyCredentialOption(requestJson = requestJson)
            val request = GetCredentialRequest(listOf(option))
            val result = manager.getCredential(activityContext, request)
            val credential = result.credential as? PublicKeyCredential
                ?: return PasskeyCeremonyResult.Error("Unexpected passkey credential returned.")
            PasskeyCeremonyResult.Success(credential.authenticationResponseJson)
        } catch (_: GetCredentialCancellationException) {
            PasskeyCeremonyResult.Cancelled
        } catch (_: NoCredentialException) {
            PasskeyCeremonyResult.Error("No passkey saved on this device for Relay. Sign in with email and password first, then add a passkey in Settings.")
        } catch (_: GetCredentialUnsupportedException) {
            PasskeyCeremonyResult.Error("Passkeys aren't supported on this device.")
        } catch (e: GetCredentialException) {
            PasskeyCeremonyResult.Error(e.errorMessage?.toString()?.takeIf { it.isNotBlank() } ?: "Couldn't sign in with passkey.")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            PasskeyCeremonyResult.Error("Couldn't sign in with passkey.")
        }
    }
}
