# AdSilence

An Android ad blocker that works across browsers and apps, without root. It sets up a VPN that
stays on the phone, looks at which servers apps ask for, and refuses the ones that serve ads,
trackers and scams.

<p>
  <img src="docs/images/warning.png" width="220" alt="Main screen: the button is amber because the filter lists could not be downloaded, with a button to try again">
  <img src="docs/images/pause.png" width="220" alt="Pause blocking for 5 minutes, 30 minutes or 1 hour">
  <img src="docs/images/fix.png" width="220" alt="Fix an app: the servers blocked for it, with a button to allow one and open the app">
</p>

## Install

1. On your phone, download the APK from the [latest release](https://github.com/Mysterious-Owl/AdSilence/releases/latest).
2. Open it, and allow installs from your browser if Android asks.
3. Open AdSilence, tap **Turn on** and accept the VPN request.
4. Under **Finish setup**, tap **Keep it running in the background**, or some phones will put it to sleep and ads come back.
5. If you use banking or payment apps, tap **Skip bank apps** there, then **Skip bank and payment apps**.
   Later you find it under **Skipped apps, sites**.

Needs Android 8.0 or newer. **App update** in Settings says when a newer version is out and installs it
after Android has asked you. Your settings are kept. The [changelog](CHANGELOG.md) lists what is new.

## What it can and cannot block

| | Blocked? |
|---|---|
| Ads in free games and apps (AdMob, Unity Ads and others) | Mostly |
| Banners and pop-ups on websites | Mostly |
| Trackers and analytics | Mostly |
| Known scam and malware sites | Some; it is not an antivirus |
| Ads that a website serves from its own address | No |
| Ads in YouTube, Facebook, Instagram and Spotify | No |

The last two come from the same servers as the content, so blocking them would break the app or site.
In a browser, Firefox with uBlock Origin can remove many of them.

## Features

**Blocking strength.** Four steps. Higher steps block more, and break more.

| Strength | Domains | Adds |
|---|---|---|
| Relaxed | about 132,000 | The most common ads |
| Balanced (default) | about 263,000 | More trackers, and ads inside apps |
| Strong | about 369,000 | Many more trackers, crash reports and some marketing links |
| Maximum | about 381,000 | The largest list |

**Widget and Quick Settings button.** The widget turns blocking on or off, pauses it and
sets the strength. Make it two rows tall to see the strengths.

<img src="docs/images/widget.png" width="360" alt="Widget with on/off, today's blocked count, pause and the four strengths">

**Pause** for 5 minutes, 30 minutes or 1 hour. Blocking turns itself back on.

**App activity.** How many servers each app asked for, and how many were blocked, over 1, 7 or 30 days.

**Skipped apps and allowed sites.** Leave an app out completely, or allow one site everywhere.

**Encrypted DNS** (off by default). Hides your lookups from your internet provider by sending them to
Cloudflare, Quad9 (Android 14 and newer) or Google. **Only use encrypted DNS** never falls back to ordinary DNS.

**Stop apps going around AdSilence** (off by default). Blocks about 3,500 DNS servers that apps use to avoid
filtering.

**No notification** on Android 13 and newer. Older versions show a minimised one, which Android requires. The
VPN key icon in the status bar also comes from Android.

## If something stops working

1. Tap **Something not working?**, choose the app and allow the server that was blocked last.
2. Or choose a lower **Blocking strength**.
3. Or tap **Skip AdSilence for this app** on the same screen.

Some bank apps refuse to run while any VPN is on, even when skipped. Pause AdSilence or turn it off for those.

If nothing is blocked, check that Android's **Private DNS** is set to Off or Automatic. A Private DNS server
of your own bypasses AdSilence, and the main button turns amber and says so.

## Privacy

- No account, no analytics and no ads.
- Your traffic does not go through a remote server. Only name lookups are inspected, on the phone.
- Counts per app are saved for 30 days. The names of sites are kept in memory only and never saved.
- AdSilence connects to GitHub for the filter lists and, at most once a day, to look for a newer version. It also connects to the DNS server of your network or the
  encrypted DNS provider you choose. If a network names no DNS server, it uses Quad9 and Cloudflare.

## Limits

- Android allows one VPN at a time.
- Apps that bring their own DNS server can go around the filter. The switch above covers known servers only,
  and addresses built into apps only over IPv4.
- The name of the encrypted DNS provider itself is looked up unencrypted.
- Per-app counts need Android 10 or newer. They count lookups, not every connection, and leave out skipped apps.
- Separate profiles, such as Samsung's Secure Folder, are probably not covered.

## Build and test

Requires the Android SDK and JDK 17 or newer (Android Studio's bundled one works).

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew :app:testDebugUnitTest
.\gradlew :app:assembleRelease   # app\build\outputs\apk\release\app-release.apk
```

[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) explains how the code fits together, the optional tests and
how to sign with your own key.

## Verify a download

Releases are signed with a certificate that has this SHA-256 fingerprint
(`apksigner verify --print-certs` shows it):

```
7461ef60e316470f5803e7d4e7dc12d02edb62856ad220cd943963e05b311a67
```

## Filter lists

Downloaded by the app and not bundled: [uBlock Origin uAssets](https://github.com/uBlockOrigin/uAssets),
[EasyList and EasyPrivacy](https://easylist.to), [HaGeZi](https://github.com/hagezi/dns-blocklists)
and [StevenBlack/hosts](https://github.com/StevenBlack/hosts). Thank you to their authors. Check their
licences before redistributing them.

## License

[GPL-3.0](LICENSE). The filter lists keep their own licences.

AdSilence is an independent project. It is not affiliated with uBlock Origin or the list authors.
