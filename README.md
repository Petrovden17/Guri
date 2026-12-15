# HAPP Finder

Android 9+ application for collecting VPN subscription links and handing them to an installed compatible VPN client.

## Current MVP

- Accepts subscription links shared from Telegram, browsers, and other apps.
- Accepts HAPP, VLESS, VMess, Trojan, Shadowsocks, SOCKS, HTTP and HTTPS links.
- Keeps an on-device list of saved links.
- Opens the Android app chooser so the user can select an installed VPN client that supports the link.
- Provides a public-web search shortcut for discovering Telegram posts that contain VPN subscription links.
- Downloads HTTP(S) subscription content for a basic reachability check before import.

## Important limitations

Telegram does not provide an unrestricted anonymous API for automatically searching every public channel. Full automated Telegram discovery requires a Telegram client/API integration, user authorization, rate-limit handling, and compliance with Telegram's terms. The current search shortcut uses public web search and is not a background crawler.

VPN clients do not share one universal import interface. The app uses Android share/open intents; successful import depends on the selected VPN client and supported link format. The app does not silently enable a VPN. The user confirms import and connection in the VPN client.

## Build

GitHub Actions builds a debug APK on every push to main and on manual workflow dispatch. Download the HAPP-Finder-debug-apk artifact from the workflow run.
