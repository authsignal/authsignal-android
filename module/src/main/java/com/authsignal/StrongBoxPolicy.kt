package com.authsignal

/**
 * Controls whether a newly generated signing key should be backed by StrongBox
 * (a dedicated secure element, available on some devices running Android 9 / API 28+).
 *
 * The policy only affects the generation of a new key. An existing key is never replaced.
 *
 * Note that this is a client-side setting only. Authsignal does not verify, and the
 * server has no proof of, the hardware that backs a credential's key.
 */
enum class StrongBoxPolicy {
  /**
   * Do not request StrongBox. The key is generated exactly as in earlier SDK versions.
   */
  Default,

  /**
   * Request StrongBox when generating a new key. If StrongBox is unavailable
   * (API level below 28, or the device reports it has no StrongBox), the key is generated
   * with the ordinary Android Keystore instead. Any other key generation failure is returned
   * as an error and does not fall back.
   *
   * An existing key is reused as-is, whichever hardware backs it.
   */
  Preferred,

  /**
   * Require StrongBox. There is no downgrade: if StrongBox is unavailable an error with the
   * code [SdkErrorCodes.StrongBoxUnavailable] is returned and no key is created.
   *
   * An existing key is reused only if it can be confirmed to be StrongBox-backed, which is
   * possible on API level 31+. Otherwise an error with the code
   * [SdkErrorCodes.StrongBoxKeyNotConfirmed] is returned and the existing key is left untouched.
   */
  Required,
}

internal enum class KeySecurityLevel {
  Software,
  TrustedEnvironment,
  StrongBox,

  /** The level could not be determined (API level below 31, or the key could not be inspected). */
  Unknown,
}

internal data class StrongBoxPolicyError(val errorCode: String, val message: String)

/**
 * Pure decision rules for [StrongBoxPolicy]. Kept free of Android Keystore access so they can be unit tested on the JVM.
 */
internal object StrongBoxPolicyRules {
  const val MIN_SDK_FOR_STRONGBOX = 28 // Build.VERSION_CODES.P
  const val MIN_SDK_FOR_SECURITY_LEVEL = 31 // Build.VERSION_CODES.S

  /** Whether StrongBox should be requested when generating a new key. */
  fun shouldRequestStrongBox(policy: StrongBoxPolicy, sdkInt: Int): Boolean {
    return policy != StrongBoxPolicy.Default && sdkInt >= MIN_SDK_FOR_STRONGBOX
  }

  /** The error to return before generating a new key, or null if generation may proceed. */
  fun creationError(policy: StrongBoxPolicy, sdkInt: Int): StrongBoxPolicyError? {
    if (policy == StrongBoxPolicy.Required && sdkInt < MIN_SDK_FOR_STRONGBOX) {
      return StrongBoxPolicyError(
        errorCode = SdkErrorCodes.StrongBoxUnavailable,
        message = "StrongBox is required but is not supported below API level $MIN_SDK_FOR_STRONGBOX.",
      )
    }

    return null
  }

  /** Whether an unavailable StrongBox may be handled by generating an ordinary Keystore key. */
  fun fallbackAllowedWhenStrongBoxUnavailable(policy: StrongBoxPolicy): Boolean {
    return policy == StrongBoxPolicy.Preferred
  }

  /** The error to return when a key already exists, or null if it may be reused. A key is never replaced. */
  fun existingKeyError(policy: StrongBoxPolicy, securityLevel: KeySecurityLevel): StrongBoxPolicyError? {
    if (policy != StrongBoxPolicy.Required || securityLevel == KeySecurityLevel.StrongBox) {
      return null
    }

    return StrongBoxPolicyError(
      errorCode = SdkErrorCodes.StrongBoxKeyNotConfirmed,
      message = "StrongBox is required but the existing key could not be confirmed to be StrongBox-backed.",
    )
  }
}
