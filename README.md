# Guri — VPN Subscription Finder

Android 9+ app for automatically discovering publicly indexed VPN subscription links and handing found entries to an installed VPN client.

## Current implementation

- Automatically runs several public web-search queries for HAPP, VLESS, VMess, Trojan and Shadowsocks references.
- Opens publicly indexed Telegram channel previews discovered by those searches and scans their visible page content.
- Collects supported protocol links and subscription-like HTTPS links; deduplicates and stores results on-device.
- Detects installed Android apps that accept text shares or HAPP deep links.
- Lets the user choose a target VPN app and sends the collected entries to that app.

## Important limits

This is an initial automatic discovery implementation, not a complete Telegram crawler. It searches only public pages exposed by the search index and Telegram preview pages; private channels, unindexed posts, rate-limited pages and posts not visible in previews will not be found. Search providers can change markup or block automated requests, so discovery can return zero results even when subscriptions exist.

There is no universal Android API for importing subscriptions into every VPN client. Guri sends links using Android VIEW/SHARE intents. A target client may reject a format, require confirmation, or only import one entry at a time. Guri does not silently establish a VPN connection.

A full Telegram-native discovery service would require a separately hosted Telegram API/MTProto component, API credentials, authorization and rate-limit handling. This Android-only build does not claim that capability.

## Build

GitHub Actions builds a debug APK on pushes to `main` and manual workflow dispatch. Download the `Guri-debug-apk` artifact from the Actions run.
