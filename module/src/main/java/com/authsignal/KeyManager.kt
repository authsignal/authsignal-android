package com.authsignal

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Log
import com.authsignal.models.AuthsignalResponse
import java.security.InvalidAlgorithmParameterException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.X509EncodedKeySpec

private const val TAG = "com.authsignal"
private const val keyTagPrefix = "authsignal_signing_key"

class KeyManager(keySuffix: String) {
  private val keyTag = "${keyTagPrefix}_${keySuffix}"

  fun getOrCreatePublicKey(
    userAuthenticationRequired: Boolean,
    timeout: Int,
    authorizationType: Int,
    username: String? = null
  ): AuthsignalResponse<String> {
    return getOrCreatePublicKey(
      userAuthenticationRequired,
      timeout,
      authorizationType,
      username,
      StrongBoxPolicy.Default,
    )
  }

  fun getOrCreatePublicKey(
    userAuthenticationRequired: Boolean,
    timeout: Int,
    authorizationType: Int,
    username: String?,
    strongBoxPolicy: StrongBoxPolicy,
  ): AuthsignalResponse<String> {
    if (strongBoxPolicy == StrongBoxPolicy.Default) {
      val publicKeyResponse = getPublicKey(username = username, includeFallbacks = username == null)

      if (publicKeyResponse.data != null) {
        return AuthsignalResponse(data = publicKeyResponse.data)
      }

      return createKey(
        userAuthenticationRequired,
        timeout,
        authorizationType,
        username,
        strongBox = false,
      )
    }

    // With a StrongBox policy an existing key is never replaced, so a failed lookup is an error
    // rather than being treated as "no key" (which would generate a key over the existing alias).
    when (val lookup = lookupKey(username)) {
      is KeyLookup.Found -> {
        val securityLevel = getSecurityLevel(lookup.entry)

        val policyError = StrongBoxPolicyRules.existingKeyError(strongBoxPolicy, securityLevel)

        if (policyError != null) {
          return AuthsignalResponse(error = policyError.message, errorCode = policyError.errorCode)
        }

        return AuthsignalResponse(data = derivePublicKey(lookup.entry))
      }

      is KeyLookup.Failed -> {
        Log.e(TAG, "key lookup failed: ${lookup.cause.message}")

        return AuthsignalResponse(
          error = "Failed to look up the existing key: ${lookup.cause.message}",
          errorCode = SdkErrorCodes.KeyLookupError,
        )
      }

      KeyLookup.NotFound -> Unit
    }

    return createKeyWithPolicy(
      userAuthenticationRequired,
      timeout,
      authorizationType,
      username,
      strongBoxPolicy,
    )
  }

  fun getKey(
    username: String? = null,
    includeFallbacks: Boolean = true,
  ): AuthsignalResponse<KeyStore.PrivateKeyEntry> {
    return try {
      val keyStore = KeyStore.getInstance("AndroidKeyStore")

      keyStore.load(null)

      val keyTags = if (includeFallbacks) {
        listOf(getUserKeyTag(username = username), keyTag, getLegacyKeyTag()).distinct()
      } else {
        listOf(getUserKeyTag(username = username))
      }

      val entry = keyTags.firstNotNullOfOrNull { keyStore.getEntry(it, null) }

      AuthsignalResponse(data = entry as KeyStore.PrivateKeyEntry)
    } catch (e: Exception) {
      AuthsignalResponse(data = null)
    }
  }

  fun getPublicKey(
    username: String? = null,
    includeFallbacks: Boolean = true,
  ): AuthsignalResponse<String> {
    val keyResponse = getKey(username = username, includeFallbacks = includeFallbacks)

    val key = keyResponse.data ?: return AuthsignalResponse(data = null)

    val publicKey = derivePublicKey(key)

    return AuthsignalResponse(data = publicKey)
  }

  fun derivePublicKey(key: KeyStore.PrivateKeyEntry): String {
    val spec = X509EncodedKeySpec(key.certificate.publicKey.encoded)

    return Encoder.toBase64String(spec.encoded)
  }

  fun deleteKey(username: String? = null): Boolean {
    return try {
      val keyStore = KeyStore.getInstance("AndroidKeyStore")

      keyStore.load(null)

      val userKeyTag = getUserKeyTag(username = username)

      val keyEntry = keyStore.getEntry(userKeyTag, null)

      if (keyEntry != null) {
        keyStore.deleteEntry(userKeyTag)
      }

      if (username == null) {
        val legacyKeyTag = getLegacyKeyTag()

        val legacyKeyEntry = keyStore.getEntry(legacyKeyTag, null)

        if (legacyKeyEntry != null) {
          keyStore.deleteEntry(legacyKeyTag)
        }
      }

      true
    } catch (e: java.lang.Exception) {
      Log.e(TAG, "deleteKey failed: ${e.message}")

      return false
    }
  }

  private fun createKeyWithPolicy(
    userAuthenticationRequired: Boolean,
    timeout: Int,
    authorizationType: Int,
    username: String?,
    strongBoxPolicy: StrongBoxPolicy,
  ): AuthsignalResponse<String> {
    val sdkInt = Build.VERSION.SDK_INT

    StrongBoxPolicyRules.creationError(strongBoxPolicy, sdkInt)?.let { policyError ->
      return AuthsignalResponse(error = policyError.message, errorCode = policyError.errorCode)
    }

    if (!StrongBoxPolicyRules.shouldRequestStrongBox(strongBoxPolicy, sdkInt)) {
      // Preferred below the minimum API level: StrongBox cannot be requested, so use the ordinary Keystore.
      return createKey(userAuthenticationRequired, timeout, authorizationType, username, strongBox = false)
    }

    val response = createKey(userAuthenticationRequired, timeout, authorizationType, username, strongBox = true)

    if (
      response.errorCode == SdkErrorCodes.StrongBoxUnavailable &&
      StrongBoxPolicyRules.fallbackAllowedWhenStrongBoxUnavailable(strongBoxPolicy)
    ) {
      Log.w(TAG, "StrongBox unavailable, falling back to the ordinary Keystore")

      return createKey(userAuthenticationRequired, timeout, authorizationType, username, strongBox = false)
    }

    return response
  }

  private fun createKey(
    userAuthenticationRequired: Boolean,
    timeout: Int,
    authorizationType: Int,
    username: String?,
    strongBox: Boolean,
  ): AuthsignalResponse<String> {
    val provider = "AndroidKeyStore"
    val algorithm = KeyProperties.KEY_ALGORITHM_EC
    val digests = KeyProperties.DIGEST_SHA256
    val purposes = KeyProperties.PURPOSE_SIGN

    val keyTag = getUserKeyTag(username = username)

    val paramsBuilder = KeyGenParameterSpec.Builder(keyTag, purposes)
      .setDigests(digests)
      .setUserAuthenticationRequired(userAuthenticationRequired)

    if (userAuthenticationRequired && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      paramsBuilder.setUserAuthenticationParameters(timeout, authorizationType)
    }

    if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      paramsBuilder.setIsStrongBoxBacked(true)
    }

    val params = paramsBuilder.build()

    return try {
      val generator = KeyPairGenerator.getInstance(algorithm, provider)

      generator.initialize(params)

      val keyPair = generator.generateKeyPair()

      val data = Encoder.toBase64String(keyPair.public.encoded)

      AuthsignalResponse(data = data)
    } catch (e : InvalidAlgorithmParameterException){
      Log.e(TAG, "createKeyPair failed: ${e.message}")

      AuthsignalResponse(error = e.message, errorCode = "invalid_algorithm_parameter")
    } catch (e : Exception){
      Log.e(TAG, "createKeyPair failed: ${e.message}")

      if (strongBox && isStrongBoxUnavailable(e)) {
        AuthsignalResponse(error = e.message, errorCode = SdkErrorCodes.StrongBoxUnavailable)
      } else {
        AuthsignalResponse(error = e.message, errorCode = "unknown_key_generation_error")
      }
    }
  }

  private fun isStrongBoxUnavailable(e: Throwable): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
      return false
    }

    var current: Throwable? = e
    var depth = 0

    while (current != null && depth < 4) {
      if (current is StrongBoxUnavailableException) {
        return true
      }

      current = current.cause
      depth++
    }

    return false
  }

  private sealed class KeyLookup {
    class Found(val entry: KeyStore.PrivateKeyEntry) : KeyLookup()

    object NotFound : KeyLookup()

    class Failed(val cause: Exception) : KeyLookup()
  }

  // Looks in the same aliases, in the same order, as getKey, but distinguishes "no key" from a lookup failure.
  private fun lookupKey(username: String?): KeyLookup {
    return try {
      val keyStore = KeyStore.getInstance("AndroidKeyStore")

      keyStore.load(null)

      val keyTags = if (username == null) {
        listOf(getUserKeyTag(username = null), keyTag, getLegacyKeyTag()).distinct()
      } else {
        listOf(getUserKeyTag(username = username))
      }

      val entry = keyTags.firstNotNullOfOrNull { keyStore.getEntry(it, null) }
        ?: return KeyLookup.NotFound

      if (entry is KeyStore.PrivateKeyEntry) {
        KeyLookup.Found(entry)
      } else {
        KeyLookup.Failed(IllegalStateException("Unexpected key store entry type."))
      }
    } catch (e: Exception) {
      KeyLookup.Failed(e)
    }
  }

  // Only API level 31+ reports whether a key is StrongBox-backed. KeyInfo.isInsideSecureHardware is
  // true for both the TEE and StrongBox, so it is not used as proof of StrongBox.
  private fun getSecurityLevel(entry: KeyStore.PrivateKeyEntry): KeySecurityLevel {
    if (Build.VERSION.SDK_INT < StrongBoxPolicyRules.MIN_SDK_FOR_SECURITY_LEVEL) {
      return KeySecurityLevel.Unknown
    }

    return try {
      val privateKey = entry.privateKey

      val keyInfo = KeyFactory.getInstance(privateKey.algorithm, "AndroidKeyStore")
        .getKeySpec(privateKey, KeyInfo::class.java)

      when (keyInfo.securityLevel) {
        KeyProperties.SECURITY_LEVEL_STRONGBOX -> KeySecurityLevel.StrongBox
        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> KeySecurityLevel.TrustedEnvironment
        KeyProperties.SECURITY_LEVEL_SOFTWARE -> KeySecurityLevel.Software
        else -> KeySecurityLevel.Unknown
      }
    } catch (e: Exception) {
      KeySecurityLevel.Unknown
    }
  }

  private fun getUserKeyTag(username: String?): String {
    val cleanUsername = username?.trim()

    return cleanUsername?.let { "${keyTag}_$it" } ?: keyTag
  }

  private fun getLegacyKeyTag(): String {
    return keyTagPrefix
  }
}