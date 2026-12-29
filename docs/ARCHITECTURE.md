# Architecture

AdSilence is Kotlin with platform views and no runtime libraries. All code is in
`app/src/main/java/com/adsilence`.

## Path of a lookup

1. `AdVpnService` opens a VPN that routes one made-up address: its own DNS server. All other traffic keeps its
   normal path. AdSilence itself and the excluded apps stay outside the VPN.
2. `DnsTunnel` reads packets from the VPN. `IpPacket` and `Dns` take them apart and build replies.
3. `Filter` decides. Blocked names get `0.0.0.0` or `::`, valid for 15 minutes.
4. Other names go to `Resolver`, which asks the encrypted provider (`Doh`) or the network's own server
   (`PlainDns`). If the answer is an alias (CNAME) for a blocked name, it is blocked after all.
5. `Stats` counts the lookup for the app that made it.

## Files

| Area | Files |
|---|---|
| State | `Protection` (whether ads are really blocked, and why not), `Pause` |
| VPN | `AdVpnService`, `DnsTunnel`, `NetworkWatcher` (DNS servers of the real network), `StatusNotification` |
| DNS | `Dns`, `IpPacket`, `Bytes`, `Resolver`, `Doh` |
| Filtering | `Filter`, `Blocklist` (sorted hashes), `FilterParser` |
| Lists | `Sources` (which lists, at which strength), `ListDownloader`, `ListUpdater` (download, compile, install) |
| Data | `Prefs`, `Stats`, `Usage` (per app and day), `RequestLog` (memory only), `BankApps` |
| Background | `Background`: `App`, `BootReceiver`, `UpdateJob` |
| Main screen | `MainActivity`, `PowerView`, `StrengthControl`, `Counter` |
| Other screens | `SettingsActivity`, `PauseActivity`, `FixScreens` (something not working), `ListScreen` (shared base), `Screens` (helpers), `Analytics`, `AppsActivity`, `DomainScreens`, `SourcesActivity` |
| Outside the app | `QuickControls` (keeps them in step), `ShieldTile`, `ShieldWidget`, `TurnOnActivity` |

## Things that are easy to break

- **Class names of components.** Android remembers the tile, widget and always-on VPN by class name. Renaming
  or moving `ShieldTile`, `ShieldWidget` or `AdVpnService` to another package removes them from people's phones.
- **Restarting the VPN.** Replacing a VPN directly lets Android keep its cached answers. `restart()` closes it
  and waits half a second first.
- **Showing the state.** Take it from `Protection.now()`, not from `AdVpnService.running`: the VPN can run
  without blocking anything.
- **`VpnService.prepare()`** disconnects any other VPN. Call it only when the user turns AdSilence on, or when
  no other VPN is active.
- **The default network** is AdSilence's own VPN once it runs. `NetworkWatcher` therefore asks for the network
  underneath.
- **A Private DNS server set by the user** cannot be reached through this VPN, and nothing would load. The VPN
  then offers no DNS server, so Android uses the real network's.
- **Blocklist format.** Raise the last digit of `MAGIC` when changing it. The app rebuilds from its saved lists.

## Which rules apply

DNS sees host names, not pages or URLs. Rules for paths, page elements and scripts are skipped. So are
`third-party` and `popup` rules, which at this level would block visiting those sites directly.

Lists refresh daily on Wi-Fi, or on mobile data once they are four days old, and not while the battery is low.
Unchanged lists are neither downloaded nor compiled again. If the list for a newly chosen strength cannot be
downloaded, the previous one stays in use and a job tries again.

## Battery

- The tunnel thread sleeps until a lookup arrives. There are no periodic timers. A pause sets one alarm.
- Counters are saved some time after activity: 30 seconds with the screen on, two minutes with it off.
- The widget is not updated by lookups while the screen is off.
- The main screen animates at 30 frames a second, and not at all when animations are turned off.

## Tests

`gradlew :app:testDebugUnitTest` runs the unit tests. Two of them need more and are skipped otherwise:

- `ADSILENCE_LISTS`: a folder of downloaded lists. Checks that every strength blocks known ad servers and none of
  about 40 everyday sites. Name each file after its id in `Sources` (`hagezi-pro.txt`, and `hagezi-doh.txt` for the
  encrypted DNS servers). Other names count as part of every strength.
- `ADSILENCE_LIVE=1`: asks the real encrypted DNS providers. Needs internet.

## Signing

Without a release key, builds are signed with your local debug key. To use your own, create
`~/.adsilence/signing.properties` with `storeFile`, `keyAlias` and `password`. Keep it out of the project and
back it up. Android will not install a build over one signed with a different key.
