# Guri — VPN Subscription Finder

Android 9+ application. Version 4 scans the public Telegram channel [@PROXY_ZAWR](https://t.me/PROXY_ZAWR/7099), including post 7099 and newer messages, and extracts public protocol/subscription links.

## Discovery

The app requests Telegram's public preview pages and follows older-page pagination until it reaches post 7099 (or the page limit). It extracts VLESS, VMess, Trojan, Shadowsocks and HAPP deep links, plus HTTPS links appearing in VPN/subscription-related messages. Results are deduplicated and stored locally.

This reads only what Telegram exposes through its public web preview. Private/deleted posts, inaccessible pages, rate limits and formats not represented as links may not be discoverable.

## Import

Guri detects installed Android apps that accept HAPP deep links or text shares and lets the user choose a destination. Android does not provide a universal bulk-import API; the target client may open a confirmation screen per link or reject unsupported formats.

## Updating the installed app

The Android application ID remains `com.guri.vpnmanager` and versionCode is incremented, so it is an in-place update when the APK is signed with the same signing certificate as the installed copy.

For repeatable signed updates, configure GitHub Actions repository secrets:
- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

The keystore must be the same one used for the APK already installed on the device. If no keystore secrets are configured, Actions creates a standard debug-signed APK; debug signing generated on a hosted runner is not stable across runs and may require uninstalling the previous build before installing this one.

## Build

Pushes to `main` run GitHub Actions and publish the `Guri-debug-apk` artifact.
