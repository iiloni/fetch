# Passwords and passkeys in Fetch

Fetch keeps no passwords of its own ([spec](spec.md#engine-and-privacy)). Logins and
passkeys come from the password manager you already use, through two Android services:

- **Autofill** fills user names and passwords on login forms. GeckoView reports each form
  to Android with the site's domain, so the manager can suggest that site's logins. The
  HTTP sign-in dialog Fetch shows for sites that ask for one is fillable too.
- **Credential Manager** (Android 14 and later) answers passkey requests (WebAuthn). Fetch
  declares `CREDENTIAL_MANAGER_SET_ORIGIN`, which lets it pass the page's web origin, so the
  provider signs in to the site rather than to Fetch. Where Credential Manager does not
  answer (older Android, a security key), GeckoView falls back to Google Play services,
  whose sheet Fetch opens and returns the result from.

The steps below use Bitwarden. Other managers work the same way, with their own menus.

## 1. Choose the manager in Android

In Android's Settings, open **Passwords, passkeys & accounts** (on Samsung: **General
management → Passwords, passkeys and autofill**) and choose Bitwarden as the preferred
service, or turn it on as an additional provider. Menu names vary between Android versions
and device makers.

## 2. Let Bitwarden trust Fetch with passkeys (once per channel)

A passkey provider only accepts a web origin from apps it trusts as browsers. Bitwarden
trusts the browsers on Google's and its own community lists; Fetch is not on them, so add it
yourself under **Bitwarden → Settings → Autofill → Privileged apps**. Some Bitwarden versions
offer to trust an unknown browser the first time it asks for a passkey; accepting that does
the same.

Bitwarden asks for two values:

| Value | What to enter |
| --- | --- |
| Package name | `org.iloni.fetch` (Fetch), `org.iloni.fetch.preview` (Fetch Preview) or `org.iloni.fetch.dev` (Fetch Dev) |
| Signing certificate SHA-256 | The fingerprint of the key that signed the APK you installed (below) |

Each channel installs as its own app, so add every channel you use.

### Getting the SHA-256 fingerprint

From the APK you installed (a release download, or one pulled from the device):

```sh
# Pull the installed APK first if you do not have it (use the channel's package name).
adb shell pm path org.iloni.fetch.dev      # prints package:/data/app/.../base.apk
adb pull /data/app/.../base.apk fetch.apk

# apksigner ships in the Android SDK's build-tools.
"$ANDROID_HOME"/build-tools/<version>/apksigner verify --print-certs fetch.apk
```

Use the `Signer #1 certificate SHA-256 digest` line. Bitwarden accepts it with or without
colons between the byte pairs.

A Fetch Dev build you made yourself (`./scripts/dev.sh android`, with or without `--static`)
is signed with your local debug key:

```sh
keytool -list -v -keystore ~/.android/debug.keystore \
  -alias androiddebugkey -storepass android -keypass android | grep SHA256
```

The debug key differs per machine, so a Dev build from another machine needs its own entry.

## If something does not fill

- **No login suggestions**: check that Bitwarden is Android's autofill service (step 1),
  and that the login's URI in Bitwarden matches the site's domain.
- **"Passkey not available" or the page's passkey call fails at once**: Fetch is not yet a
  privileged app in Bitwarden (step 2), or the fingerprint is for another build.
- **Private tabs** fill and use passkeys like regular ones. Saving a new login from a private
  tab is your password manager's choice to offer; Fetch itself writes nothing to disk.
