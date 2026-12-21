package com.authsignal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrongBoxPolicyRulesTest {
  private val belowStrongBox = 27
  private val atStrongBox = 28
  private val belowSecurityLevel = 30
  private val atSecurityLevel = 31

  // shouldRequestStrongBox

  @Test
  fun defaultPolicyNeverRequestsStrongBox() {
    assertFalse(StrongBoxPolicyRules.shouldRequestStrongBox(StrongBoxPolicy.Default, belowStrongBox))
    assertFalse(StrongBoxPolicyRules.shouldRequestStrongBox(StrongBoxPolicy.Default, atStrongBox))
    assertFalse(StrongBoxPolicyRules.shouldRequestStrongBox(StrongBoxPolicy.Default, atSecurityLevel))
  }

  @Test
  fun preferredAndRequiredRequestStrongBoxFromApi28() {
    for (policy in listOf(StrongBoxPolicy.Preferred, StrongBoxPolicy.Required)) {
      assertFalse(StrongBoxPolicyRules.shouldRequestStrongBox(policy, belowStrongBox))
      assertTrue(StrongBoxPolicyRules.shouldRequestStrongBox(policy, atStrongBox))
      assertTrue(StrongBoxPolicyRules.shouldRequestStrongBox(policy, atSecurityLevel))
    }
  }

  // creationError

  @Test
  fun requiredBelowApi28FailsClosedWithUnavailableError() {
    val error = StrongBoxPolicyRules.creationError(StrongBoxPolicy.Required, belowStrongBox)

    assertNotNull(error)
    assertEquals(SdkErrorCodes.StrongBoxUnavailable, error!!.errorCode)
  }

  @Test
  fun creationIsNotBlockedOtherwise() {
    assertNull(StrongBoxPolicyRules.creationError(StrongBoxPolicy.Required, atStrongBox))
    assertNull(StrongBoxPolicyRules.creationError(StrongBoxPolicy.Preferred, belowStrongBox))
    assertNull(StrongBoxPolicyRules.creationError(StrongBoxPolicy.Preferred, atStrongBox))
    assertNull(StrongBoxPolicyRules.creationError(StrongBoxPolicy.Default, belowStrongBox))
    assertNull(StrongBoxPolicyRules.creationError(StrongBoxPolicy.Default, atStrongBox))
  }

  // fallbackAllowedWhenStrongBoxUnavailable

  @Test
  fun onlyPreferredFallsBackWhenStrongBoxIsUnavailable() {
    assertTrue(StrongBoxPolicyRules.fallbackAllowedWhenStrongBoxUnavailable(StrongBoxPolicy.Preferred))
    assertFalse(StrongBoxPolicyRules.fallbackAllowedWhenStrongBoxUnavailable(StrongBoxPolicy.Required))
    assertFalse(StrongBoxPolicyRules.fallbackAllowedWhenStrongBoxUnavailable(StrongBoxPolicy.Default))
  }

  // existingKeyError

  @Test
  fun defaultAndPreferredReuseAnyExistingKey() {
    for (policy in listOf(StrongBoxPolicy.Default, StrongBoxPolicy.Preferred)) {
      for (level in KeySecurityLevel.values()) {
        assertNull(StrongBoxPolicyRules.existingKeyError(policy, level))
      }
    }
  }

  @Test
  fun requiredReusesOnlyAConfirmedStrongBoxKey() {
    assertNull(StrongBoxPolicyRules.existingKeyError(StrongBoxPolicy.Required, KeySecurityLevel.StrongBox))
  }

  @Test
  fun requiredRejectsEveryOtherSecurityLevelIncludingUnknown() {
    for (level in listOf(KeySecurityLevel.Software, KeySecurityLevel.TrustedEnvironment, KeySecurityLevel.Unknown)) {
      val error = StrongBoxPolicyRules.existingKeyError(StrongBoxPolicy.Required, level)

      assertNotNull(error)
      assertEquals(SdkErrorCodes.StrongBoxKeyNotConfirmed, error!!.errorCode)
    }
  }

  @Test
  fun apiLevelThresholds() {
    assertTrue(StrongBoxPolicyRules.MIN_SDK_FOR_SECURITY_LEVEL > belowSecurityLevel)
    assertEquals(atSecurityLevel, StrongBoxPolicyRules.MIN_SDK_FOR_SECURITY_LEVEL)
    assertEquals(atStrongBox, StrongBoxPolicyRules.MIN_SDK_FOR_STRONGBOX)
  }

  // Public contract

  @Test
  fun errorCodesAreStable() {
    assertEquals("strongbox_unavailable", SdkErrorCodes.StrongBoxUnavailable)
    assertEquals("strongbox_key_not_confirmed", SdkErrorCodes.StrongBoxKeyNotConfirmed)
    assertEquals("key_lookup_error", SdkErrorCodes.KeyLookupError)
  }

  @Test
  fun policiesAreDeclaredInStableOrder() {
    assertEquals(
      listOf(StrongBoxPolicy.Default, StrongBoxPolicy.Preferred, StrongBoxPolicy.Required),
      StrongBoxPolicy.values().toList(),
    )
  }
}
