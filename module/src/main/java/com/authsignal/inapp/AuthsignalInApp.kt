package com.authsignal.inapp

import android.content.Context
import com.authsignal.DeviceUtils
import com.authsignal.KeyManager
import com.authsignal.PinManager
import com.authsignal.RetryPolicy
import com.authsignal.SdkErrorCodes
import com.authsignal.Signer
import com.authsignal.StrongBoxPolicy
import com.authsignal.TokenCache
import com.authsignal.inapp.api.InAppAPI
import com.authsignal.inapp.api.models.*
import com.authsignal.models.*
import java.security.Signature

class AuthsignalInApp(
  tenantID: String,
  baseURL: String,
  context: Context? = null,
  retries: Int = RetryPolicy.DEFAULT_RETRIES) {
  private val api = InAppAPI(tenantID, baseURL, retries)
  private val keyManager = KeyManager("in_app")
  private val pinManager = PinManager(context = context)
  private val playIntegrityManager = PlayIntegrityManager(context)

  suspend fun getCredential(username: String? = null): AuthsignalResponse<AppCredential> {
    val publicKeyResponse = keyManager.getPublicKey(username)

    val publicKey = publicKeyResponse.data
      ?: return AuthsignalResponse(
        error = publicKeyResponse.error,
        errorCode = publicKeyResponse.errorCode
      )

    return api.getCredential(publicKey)
  }

  suspend fun addCredential(
    token: String? = null,
    deviceName: String? = null,
    userAuthenticationRequired: Boolean = false,
    timeout: Int = 0,
    authorizationType: Int = 0,
    username: String? = null,
    performAttestation: Boolean = false,
  ): AuthsignalResponse<AppCredential> {
    return addCredential(
      token = token,
      deviceName = deviceName,
      userAuthenticationRequired = userAuthenticationRequired,
      timeout = timeout,
      authorizationType = authorizationType,
      username = username,
      performAttestation = performAttestation,
      strongBoxPolicy = StrongBoxPolicy.Default,
    )
  }

  /**
   * Adds an in-app credential, optionally requesting that its signing key is StrongBox-backed.
   *
   * This is a separate overload (with a required [strongBoxPolicy]) so the signature of
   * the existing [addCredential] is unchanged. See [StrongBoxPolicy] for the behaviour of each policy.
   * StrongBox is a client-side property only: it is not verified by, or reported to, Authsignal.
   */
  suspend fun addCredential(
    token: String? = null,
    deviceName: String? = null,
    userAuthenticationRequired: Boolean = false,
    timeout: Int = 0,
    authorizationType: Int = 0,
    username: String? = null,
    performAttestation: Boolean = false,
    strongBoxPolicy: StrongBoxPolicy,
  ): AuthsignalResponse<AppCredential> {
    val userToken = token ?: TokenCache.shared.token ?: return TokenCache.shared.handleTokenNotSetError()

    val publicKeyResponse = keyManager.getOrCreatePublicKey(
      userAuthenticationRequired,
      timeout,
      authorizationType,
      username,
      strongBoxPolicy,
    )

    val publicKey = publicKeyResponse.data ?: return AuthsignalResponse(
      error = publicKeyResponse.error,
      errorCode = publicKeyResponse.errorCode,
    )

    val device = deviceName ?: DeviceUtils.getDeviceName()

    var deviceIntegrityToken: String? = null

    if (performAttestation) {
      val challengeResponse = api.challenge(token = userToken)

      val nonce = challengeResponse.data?.nonce
        ?: return AuthsignalResponse(
          error = challengeResponse.error ?: "Failed to get nonce from challenge.",
          errorCode = challengeResponse.errorCode ?: SdkErrorCodes.SdkError,
        )

      val integrityResponse = playIntegrityManager.requestToken(nonce)

      deviceIntegrityToken = integrityResponse.data ?: return AuthsignalResponse(
        error = integrityResponse.error,
        errorCode = integrityResponse.errorCode,
      )
    }

    return api.addCredential(userToken, publicKey, device, deviceIntegrityToken)
  }

  suspend fun removeCredential(
    signer: Signature? = null,
    username: String? = null,
  ): AuthsignalResponse<Boolean> {
    val keyResponse = keyManager.getKey(username)

    val key = keyResponse.data ?: return AuthsignalResponse(
      error = keyResponse.error ?: "No credential found on this device.",
      errorCode = keyResponse.errorCode ?: SdkErrorCodes.NoCredential,
    )

    val publicKey = keyManager.derivePublicKey(key)

    val signatureResponse = if (signer != null) {
      Signer.finishSigningWithTimeBasedMessage(signer)
    } else {
      Signer.signWithTimeBasedMessage(key)
    }

    val signature = signatureResponse.data ?: return AuthsignalResponse(
      error = signatureResponse.error,
      errorCode = signatureResponse.errorCode
    )

    val removeCredentialResponse = api.removeCredential(publicKey, signature)

    if (removeCredentialResponse.data != true) {
      return AuthsignalResponse(
        error = removeCredentialResponse.error,
        errorCode = removeCredentialResponse.errorCode,
      )
    }

    return AuthsignalResponse(data = keyManager.deleteKey(username))
  }

  suspend fun verify(
    action: String? = null,
    username: String? = null,
  ): AuthsignalResponse<InAppVerifyResponse> {
    val challengeResponse = api.challenge(action = action)

    val challengeId = challengeResponse.data?.challengeId
      ?: return AuthsignalResponse(error = challengeResponse.error)

    val keyResponse = keyManager.getKey(username)

    val key = keyResponse.data ?: return AuthsignalResponse(
      error = keyResponse.error ?: "No credential found on this device.",
      errorCode = keyResponse.errorCode ?: SdkErrorCodes.NoCredential,
    )

    val signatureResponse = Signer.sign(challengeId, key)

    val signature = signatureResponse.data ?: return AuthsignalResponse(error = signatureResponse.error)

    val publicKey = keyManager.derivePublicKey(key)

    val userToken = if (action == null) TokenCache.shared.token else null

    return api.verify(challengeId, publicKey, signature, userToken)
  }

  suspend fun createPin(
    pin: String,
    username: String,
    token: String? = null
  ): AuthsignalResponse<AppCredential> {
    if (!pinManager.validateFormat(pin)) {
      return AuthsignalResponse(
        error = "Invalid PIN format.",
        errorCode = SdkErrorCodes.InvalidPinFormat
      )
    }

    pinManager.createPin(pin, username)

    return addCredential(token = token, username = username)
  }

  suspend fun verifyPin(
    pin: String,
    username: String,
    action: String? = null
  ): AuthsignalResponse<VerifyPinResponse> {
    val pinResponse = pinManager.validatePin(pin, username)

    val isPinValid = pinResponse.data ?: return AuthsignalResponse(
      error = pinResponse.error,
      errorCode = pinResponse.errorCode,
    )

    if (isPinValid) {
      val verifyResponse = verify(action, username)

      verifyResponse.error?.let { error ->
        return AuthsignalResponse(
          error = error,
          errorCode = verifyResponse.errorCode
        )
      }

      verifyResponse.data?.let { verifyResponseData ->
        val data = VerifyPinResponse(
          isVerified = true,
          token = verifyResponseData.token,
          userId = verifyResponseData.userId
        )

        return AuthsignalResponse(data = data)
      }
    }

    val data = VerifyPinResponse(
      isVerified = false,
      token = null,
      userId = null
    )

    return AuthsignalResponse(data = data)
  }

  suspend fun deletePin(username: String): AuthsignalResponse<Boolean> {
    val removeCredentialResponse = removeCredential(username = username)

    val credentialAlreadyRemoved = removeCredentialResponse.errorCode == SdkErrorCodes.InvalidCredential ||
      removeCredentialResponse.errorCode == SdkErrorCodes.NoCredential

    if (removeCredentialResponse.data != true && !credentialAlreadyRemoved) {
      return AuthsignalResponse(
        error = removeCredentialResponse.error,
        errorCode = removeCredentialResponse.errorCode,
      )
    }

    if (credentialAlreadyRemoved) {
      keyManager.deleteKey(username)
    }

    pinManager.deletePin(username)

    return AuthsignalResponse(data = true)
  }

  fun getAllPinUsernames(): AuthsignalResponse<List<String>> {
    return pinManager.getAllUsernames()
  }
}