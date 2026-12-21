<img width="1070" alt="Authsignal" src="https://raw.githubusercontent.com/authsignal/authsignal-android/main/.github/images/authsignal.png">

# Authsignal Android

Check out our [official Android documentation](https://docs.authsignal.com/sdks/client/android).

## Installation

Ensure that you have `mavenCentral` listed in your project's buildscript repositories section:

```
buildscript {
  repositories {
    mavenCentral()
    ...
  }
}
```

Add the following to your app's build.gradle file:

```
implementation 'com.authsignal:authsignal-android:4.4.1'
```

## Initialization

```kotlin
import com.authsignal.Authsignal
...

val authsignal = Authsignal("YOUR_TENANT_ID", "YOUR_REGION_BASE_URL")
```

You can find your tenant ID in the [Authsignal Portal](https://portal.authsignal.com/organisations/tenants/api).

You must specify the correct base URL for your tenant's region.

| Region      | Base URL                         |
| ----------- | -------------------------------- |
| US (Oregon) | https://api.authsignal.com/v1    |
| AU (Sydney) | https://au.api.authsignal.com/v1 |
| EU (Dublin) | https://eu.api.authsignal.com/v1 |

## Usage

For more detailed information on how to add passkeys and other MFA and passwordless authentication methods to your app using Authsignal, refer to our [Mobile SDK documentation](https://docs.authsignal.com/sdks/client/mobile).

### In-app credentials: StrongBox

By default an in-app credential's signing key is generated in the Android Keystore, as in earlier versions. You can opt in to a StrongBox-backed key (a dedicated secure element, API level 28+ on devices that have one) by passing a `StrongBoxPolicy` to `addCredential`:

```kotlin
val response = authsignal.inapp.addCredential(
  token = token,
  strongBoxPolicy = StrongBoxPolicy.Preferred, // or StrongBoxPolicy.Required
)
```

| Policy      | New key                                                                                                                                           | Existing key                                                                                                                                                         |
| ----------- | ------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `Default`   | Ordinary Keystore key (unchanged behaviour). This is used when `strongBoxPolicy` is omitted.                                                      | Reused.                                                                                                                                                              |
| `Preferred` | StrongBox if available. Falls back to the ordinary Keystore only when StrongBox is unavailable. Other key generation errors are returned.        | Reused, whichever hardware backs it.                                                                                                                                 |
| `Required`  | StrongBox only. Returns `strongbox_unavailable` if StrongBox is unavailable (never downgrades).                                                   | Reused only if confirmed to be StrongBox-backed (API level 31+). Otherwise returns `strongbox_key_not_confirmed`. On API level 28-30 an existing key cannot be confirmed. |

Notes:

- With `Preferred` and `Required`, an existing key is never replaced, including keys under legacy aliases. (`Default` is unchanged from earlier versions.) To switch an existing credential to a StrongBox key, remove the credential with `removeCredential` and then add it again.
- The policy keeps the existing `userAuthenticationRequired`, `timeout` and `authorizationType` settings.
- If the existing key cannot be looked up, `Preferred` and `Required` return `key_lookup_error` rather than generating a new key.
- StrongBox is a client-side property only. Authsignal does not verify, and has no proof of, the hardware that backs a credential's key.
- Push and QR code credentials are not affected.
