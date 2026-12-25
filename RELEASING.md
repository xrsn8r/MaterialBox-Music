# Releasing

Change `version.txt` on `main`. GitHub Actions tests it, builds a signed APK and a Windows installer and publishes a release, which the app then offers as an update.

It needs four repository secrets (Settings → Secrets and variables → Actions):

| Secret | What it is |
| --- | --- |
| `MB_KEYSTORE_BASE64` | The keystore file, as base64 text |
| `MB_KEYSTORE_PASSWORD` | The keystore's password |
| `MB_KEY_ALIAS` | The key's name in the keystore |
| `MB_KEY_PASSWORD` | The key's password |

Every release has to be signed with the same key, or phones refuse the update. Keep a copy of the keystore somewhere safe.

The repository has to be public for in-app updates, because the app reads its releases without signing in.

The Windows installer isn't signed. Its `upgradeUuid` in `desktop/build.gradle.kts` must never change: it's how Windows knows that a new version replaces the old one. mpv is downloaded while building (`scripts/get-mpv.sh`) and ships inside the installer.
