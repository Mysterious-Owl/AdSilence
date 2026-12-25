# AdSilence

An Android ad blocker that works across browsers and apps, without root. It sets up a VPN that
stays on the phone and filters DNS lookups against uBlock Origin's lists.

## Features

- Blocks ads and trackers in browsers and apps
- Four blocking strengths, from about 139,000 to 385,000 domains (267,000 by default)
- Quick Settings tile, and a home screen widget with on/off, pause and blocking strength
- No notification on Android 13 and newer; older versions show a minimised one, which Android requires
- Per-app counts of requests and blocked requests
- One-tap exclusion for banking apps, and for any other app
- Allow list for individual sites, and a five-minute pause
- Optional encrypted DNS through Cloudflare, Quad9 (Android 14+) or Google, with a strict mode that never
  falls back to ordinary DNS
- Optional blocking of the DNS servers that apps use to get around the filter
- No account, no analytics and no runtime libraries

It cannot remove ads from YouTube, Facebook, Instagram or Spotify. See [Limits](#limits).

## Install

1. On your phone, download the APK from the [latest release](https://github.com/Mysterious-Owl/AdSilence/releases/latest).
2. Open it, and allow installs from your browser if Android asks.
3. Open AdSilence, tap **Turn on** and accept the VPN request.

Needs Android 8.0 or newer. There are no automatic updates: install newer releases over the old one.

Releases are signed with a certificate that has this SHA-256 fingerprint
(`apksigner verify --print-certs` shows it):

```
7461ef60e316470f5803e7d4e7dc12d02edb62856ad220cd943963e05b311a67
```

## How it works

1. `AdVpnService` creates a VPN that routes only one made-up address: its own DNS server.
   All other traffic takes its normal path.
2. `DnsTunnel` reads each lookup. Blocked names get the answer `0.0.0.0`; the rest are forwarded
   to the DNS server of the current network. If the reply shows that the name is an alias (CNAME)
   for a blocked one, it is blocked too.
3. `ListUpdater` downloads the lists, `FilterParser` extracts the rules DNS can enforce, and
   `Blocklist` stores them as sorted hashes.

The lists refresh daily on Wi-Fi, or on mobile data once they are four days old. The log of
blocked domains is kept in memory only.

`Filter` decides what is blocked, and `Stats` keeps the counters. `Usage` counts requests per app per day and keeps 30 days. Only counts are saved, never the
domains. `QuickControls` holds the Quick Settings tile and the home screen widget. `BankApps`
recognises banking and payment apps so they can be excluded from the VPN in one tap.

## Battery

- The tunnel thread sleeps until a lookup arrives; there are no periodic timers.
- Counters are saved after activity only, and the widget is not updated while the screen is off.
- Android caches blocked answers for 15 minutes. Changing the allowed sites reopens the VPN,
  which clears that cache. It is closed first, because replacing it directly can keep the cache.
- Unchanged lists are neither downloaded nor compiled again, and updates wait if the battery is low.
- The main screen animates at 30 frames a second, and not at all when animations are turned off.

## Limits

DNS filtering sees host names, not pages or URLs.

- Ads served from the same domain as the content (YouTube, Instagram, Facebook, Spotify) are not blocked.
- uBlock's cosmetic, script and URL-path rules are skipped. `third-party` and `popup` rules are
  skipped too, because at DNS level they would block visiting those sites directly.
- A manually set Private DNS server bypasses the app. The main screen warns about this.
- Apps that use their own DNS server bypass the app, unless "Stop apps going around AdSilence" is on. That
  covers known servers only, and built-in addresses only over IPv4.
- Encrypted DNS (DNS over HTTPS) is off until a provider is chosen. If a network blocks it, `Resolver`
  uses ordinary DNS for a minute before trying again, and the main screen says so. In strict mode
  lookups fail instead. The provider's own name is always looked up unencrypted.
- Android allows one VPN at a time.
- Per-app counts need Android 10 or newer. They count DNS lookups, not every connection, and
  excluded apps are not counted.
- Some bank apps check for any VPN on the phone, even when excluded. Turn AdSilence off for those.

## Build and test

Requires the Android SDK and JDK 17 or newer (Android Studio's bundled one works).

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew :app:testDebugUnitTest
.\gradlew :app:assembleRelease   # app\build\outputs\apk\release\app-release.apk
```

Set `ADSILENCE_LISTS` to a folder of downloaded lists to also check them against everyday sites.

Without a release key, builds are signed with your local debug key. To use your own, create
`~/.adsilence/signing.properties` with `storeFile`, `keyAlias` and `password`. Android will not install
a build over one signed with a different key.

## Filter lists

Lists are downloaded by the app and not bundled: uBlock Origin uAssets (GPL-3.0), EasyList and
EasyPrivacy, HaGeZi (Light, Pro, Pro++ and Encrypted DNS), and StevenBlack/hosts. Check their licences before redistributing them.

## License

[GPL-3.0](LICENSE). The filter lists keep their own licences.

AdSilence is an independent project. It is not affiliated with uBlock Origin or the list authors.
