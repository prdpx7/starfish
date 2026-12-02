<p align="center"><img src="docs/images/banner.svg" alt="Starfish" width="480"></p>

<p align="center"><b>A calm, remote-first Android TV app for your own Jellyfin library.</b><br>
Browse, play, and request movies from one place. Your media stays on your server.</p>

<p align="center"><img src="docs/images/home.jpg" alt="Starfish home screen" width="900"></p>

## What it does

- **Watch** your Jellyfin library with direct play (4K, HDR10 and Dolby Vision where your TV supports it), resume, chapters, and audio and subtitle switching.
- **Request** new titles through Seerr (or Jellyseerr). Requests show plain status: requested, downloading, ready to watch.
- **Follow downloads** if you add Radarr. Starfish can read the Radarr connection from Seerr with one button.
- **Pick a release yourself** when Radarr can't find a good one (optional Prowlarr + qBittorrent).

Starfish is only a client. It talks directly to the servers you already run. There is no Starfish server, account or cloud.

| Title details | Player (menus never cover the movie) |
|---|---|
| <img src="docs/images/details.jpg" alt="Title details"> | <img src="docs/images/player.jpg" alt="Player with audio menu"> |

| Search and request | Requests |
|---|---|
| <img src="docs/images/search.jpg" alt="Search and request"> | <img src="docs/images/requests.jpg" alt="Requests"> |

## What you need

| Service | Required | Used for |
|---|---|---|
| [Jellyfin](https://jellyfin.org) 10.9 or newer | Yes | Sign-in, library, playback, progress |
| [Seerr](https://github.com/seerr-team/seerr) or Jellyseerr | Optional | Search and requests (sign in with the same Jellyfin account) |
| [Radarr](https://radarr.video) | Optional | Download progress and choosing a release |
| [Prowlarr](https://prowlarr.com) + [qBittorrent](https://www.qbittorrent.org) | Optional | Wider release search when Radarr finds nothing suitable |

Your TV or streaming box must run **Android TV or Google TV 8.0 or newer**.

## Install on your TV

Starfish is not on the Play Store yet. Install the APK yourself using one of the methods below.

### Option A: with the Downloader app (no computer needed)

1. On the TV, install **Downloader** by AFTVnews from the Play Store.
2. Open **Settings → Device Preferences → Security & restrictions → Unknown sources** and allow **Downloader**.
   (On Google TV: **Settings → System → About**, click **Android TV OS build** 7 times to enable developer mode, then **Settings → Apps → Security & restrictions → Unknown sources**.)
3. In Downloader, enter this address and press **Go**:
   `https://github.com/prdpx7/starfish/releases/latest/download/starfish-tv.apk`
4. When the download finishes, choose **Install**, then **Open**.

### Option B: with ADB from a computer

1. On the TV, enable developer mode (click **Android TV OS build** 7 times under **Settings → System → About**), then turn on **Network debugging** (or **USB debugging**) in **Developer options**.
2. Find the TV's IP address under **Settings → Network & Internet**.
3. Download `starfish-tv.apk` from the [latest release](https://github.com/prdpx7/starfish/releases/latest). On your computer, with [platform-tools](https://developer.android.com/tools/releases/platform-tools) installed:

   ```sh
   adb connect <tv-ip>:5555        # accept the prompt on the TV
   adb install -r starfish-tv.apk   # from the latest release
   ```

4. Starfish appears in the TV's app row.

### First sign-in

<img src="docs/images/sign-in.jpg" alt="Sign-in screen" width="640">

1. Enter your Jellyfin address with the port, for example `http://192.168.1.20:8096`. Use the IP address rather than a `.local` name; many TVs can't resolve `.local` names.
2. Enter your Jellyfin username and password, then choose **Connect library**.
3. Optionally enter your Seerr address, for example `http://192.168.1.20:5055`. Starfish signs in to Seerr with the same Jellyfin account.
4. Optional extras live in **Settings → Owner tools**. If your Seerr account is an admin, **Use Radarr from Seerr** connects Radarr with no typing.

Passwords and API keys are stored encrypted on the TV only.

## Build from source

You need JDK 21 and the Android SDK (API 35).

```sh
git clone https://github.com/prdpx7/starfish.git && cd starfish
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew :apps:tv:assembleRelease
adb install -r apps/tv/build/outputs/apk/release/tv-release.apk
```

Without signing variables the release APK is signed with your local debug key, which is fine for your own TV. See [CONTRIBUTING.md](CONTRIBUTING.md) for release signing, tests and project layout.

## Project status

The **Android TV app** is the main client. It is tested on the Android TV emulator and a Sony BRAVIA (Android TV 12). The **Android phone** and **iOS** apps share the same Kotlin core and are early alphas.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

Starfish is free software under the [GNU General Public License v3.0](LICENSE).

## Credits

Icons from [Material Icons](https://github.com/google/material-design-icons) (Apache 2.0). Wordmark set in [Ubuntu Sans](https://github.com/canonical/Ubuntu-Sans-fonts) (Ubuntu Font Licence). See [apps/tv/THIRD_PARTY_NOTICES.md](apps/tv/THIRD_PARTY_NOTICES.md).

Starfish is not affiliated with Jellyfin, Seerr, Radarr, Prowlarr or qBittorrent.
