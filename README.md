<p align="center"><img src="docs/images/banner.svg" alt="Starfish" width="480"></p>

<p align="center"><b>A fast Android TV player for your Jellyfin library.</b><br>
Watch your own films and shows with the TV remote.</p>

<p align="center"><img src="docs/images/home.jpg" alt="Starfish home screen" width="900"></p>

## Features

- **Watch.** Starfish plays files directly from Jellyfin, including 4K, HDR10 and Dolby Vision when your TV supports them. DTS and TrueHD sound plays even on TVs that can't decode it, so your server doesn't have to convert it. You get resume, chapters, audio and subtitle tracks, and a subtitle size setting.
- **Browse.** Home opens on your newest title. Below it are Continue watching, new additions, picks based on what you watched, and your largest genres. The artwork and details change to the title in focus.
- **Request.** If you run Seerr, search its catalog and request a title. Starfish shows each step until the title is ready to play.
- **Owner tools.** If you run Radarr, see a download's progress and why it is stuck, and choose a different release when Radarr's choice is wrong.

Starfish connects straight to the servers you already run. It has no server, account or cloud of its own.

**Use it with media you have the right to watch.** Starfish includes no films and points to no source of them. The server setup below adds one source only, the Internet Archive's public domain and Creative Commons films.

<p align="center"><img src="docs/images/browse.webp" alt="Browsing Home: the artwork and details follow the title in focus" width="900"></p>

| Title details | Player menus stay clear of the picture |
|---|---|
| <img src="docs/images/details.jpg" alt="Title details"> | <img src="docs/images/player.jpg" alt="Player with the subtitles menu and its text size option"> |

| Search and request | Request progress |
|---|---|
| <img src="docs/images/search.jpg" alt="Search and request"> | <img src="docs/images/requests.jpg" alt="Request progress with download percent"> |

## Requirements

| Service | Required | Used for |
|---|---|---|
| [Jellyfin](https://jellyfin.org) 10.9 or newer | Yes | Sign-in, library, playback, progress |
| [Seerr](https://github.com/seerr-team/seerr) or Jellyseerr | Optional | Search and requests. It signs in with your Jellyfin account. |
| [Radarr](https://radarr.video) | Optional | Owner tools: download progress and choosing a release |
| [Prowlarr](https://prowlarr.com) and [qBittorrent](https://www.qbittorrent.org) | Optional | Owner tools: more releases to choose from |

The TV or streaming box needs Android TV or Google TV 8.0 or newer.

### Set up the servers with one command

If you don't run these services yet, Docker sets them all up on one always-on machine at home: a Linux PC, a NAS, or a Raspberry Pi 4 or 5 with the 64-bit Raspberry Pi OS. Setup is tested on Linux PCs. Docker Desktop on macOS and Windows may work, but it isn't tested.

1. Install Docker and git. On a Raspberry Pi or a Debian or Ubuntu PC, run these two commands, then log out and back in:

   ```sh
   curl -fsSL https://get.docker.com | sh && sudo usermod -aG docker $USER
   sudo apt install -y git
   ```

   On other systems, follow [Docker's install guide](https://docs.docker.com/engine/install/).

2. Download Starfish and start everything:

   ```sh
   git clone https://github.com/prdpx7/starfish.git && cd starfish/deploy && docker compose up -d
   ```

   The first start downloads the apps, which takes a few minutes. Setup then configures them in about a minute. To follow it, run `docker compose logs -f setup` and wait for `Done`.

3. Find the machine's address on your home network. It is the first address that `hostname -I` prints, for example `192.168.1.20`.

4. Get the password that setup made for you. The username is `admin`. In the same `deploy` folder, run:

   ```sh
   cat config/credentials.env
   ```

   If it says "Permission denied", run `sudo cat config/credentials.env`.

5. Install Starfish on your TV as described under Install on your TV, then sign in with `http://<address>:8096` for Jellyfin and `http://<address>:5055` for Seerr. If the machine runs Avahi or Bonjour, its `.local` name works too, for example `http://raspberrypi.local:8096`.

What setup makes, all connected to each other:

- Jellyfin on port 8096, with an admin account and Movies and Shows libraries.
- Seerr on port 5055, signed in with Jellyfin and connected to Radarr for movies and Sonarr for shows.
- Radarr on 7878, Sonarr on 8989, Prowlarr on 9696 and qBittorrent on 8080 with its web UI. They import `.srt` subtitles, ask Jellyfin to rescan after every download, and search the public [Internet Archive](https://archive.org) indexer. That indexer has only free public domain and Creative Commons films, such as *Big Buck Bunny*, so requests work right away.
- Three Blender open movies as demo films, about 430 MB in all: *Elephants Dream* (2006), *Sintel* (2010) and *Tears of Steel* (2012). Each is (CC) Blender Foundation, [CC BY](https://creativecommons.org/licenses/by/3.0/), downloaded from the [Internet Archive](https://archive.org).

To add films you already have, copy them into `starfish/deploy/data/media/movies`, one folder per film, such as `Heat (1995)/Heat (1995).mkv`. Shows go in `starfish/deploy/data/media/shows`, one folder per show with `Season 01` and so on inside it. Jellyfin watches these folders and adds new files by itself within a minute or so. To see them on the TV straight away, choose **Settings → Refresh library** in Starfish.

To change the defaults, copy `deploy/.env.example` to `deploy/.env` before the first start. You can set the folders, user IDs, time zone, your own password, or `SEED_MOVIES=false` to skip the demo films. You can run `docker compose up -d` again safely. Setup only adds what is missing, and it retries a step that hits a network error.

If catalog search in Starfish comes back empty, Seerr's connection to TMDB, the movie database, dropped the request. Some home networks reset these connections now and then. Press **Check catalog again**.

## Install on your TV

Starfish is not on the Play Store yet, so install the APK yourself.

### Option A: Downloader app, no computer needed

1. On the TV, install **Downloader** by AFTVnews from the Play Store.
2. Open **Settings → Device Preferences → Security & restrictions → Unknown sources** and allow **Downloader**.
   On Google TV, open **Settings → System → About** and click **Android TV OS build** 7 times to turn on developer mode. Then go to **Settings → Apps → Security & restrictions → Unknown sources**.
3. In Downloader, enter this address and press **Go**:
   `https://github.com/prdpx7/starfish/releases/latest/download/starfish-tv.apk`
4. When the download finishes, choose **Install**, then **Open**.

### Option B: ADB from a computer

1. On the TV, open **Settings → System → About** and click **Android TV OS build** 7 times to turn on developer mode. Then turn on **Network debugging** or **USB debugging** in **Developer options**.
2. Find the TV's IP address under **Settings → Network & Internet**.
3. Download `starfish-tv.apk` from the [latest release](https://github.com/prdpx7/starfish/releases/latest). With [platform-tools](https://developer.android.com/tools/releases/platform-tools) installed on your computer, run:

   ```sh
   adb connect <tv-ip>:5555        # accept the prompt on the TV
   adb install -r starfish-tv.apk   # from the latest release
   ```

4. Starfish appears in the TV's app row.

### First sign-in

<img src="docs/images/sign-in.jpg" alt="Sign-in screen" width="640">

1. Enter your Jellyfin address with the port, for example `http://192.168.1.20:8096`. A `.local` name like `http://jellyfin.local:8096` also works if your server announces one with Avahi or Bonjour. Starfish looks these names up on your home network itself, since many TVs can't.
2. Enter your Jellyfin username and password, then choose **Connect library**.
3. To search and request, also enter your Seerr address, for example `http://192.168.1.20:5055`. Starfish signs in to Seerr with the same Jellyfin account.
4. To connect Radarr, Prowlarr and qBittorrent, open **Settings → Owner tools**. If your Seerr account is an admin, **Use Radarr from Seerr** connects Radarr without typing a key.

Starfish stores passwords and API keys encrypted, on the TV only.

## Build from source

You need JDK 21 and the Android SDK with API level 36.

```sh
git clone https://github.com/prdpx7/starfish.git && cd starfish
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew :apps:tv:assembleRelease
adb install -r apps/tv/build/outputs/apk/release/tv-universal-release.apk
```

The universal APK runs on any TV. The build also makes a smaller APK for each CPU type, and most TVs use `tv-armeabi-v7a-release.apk`. To check yours, run `adb shell getprop ro.product.cpu.abi`.

Without signing variables, Gradle signs the release APK with your local debug key. That is fine for your own TV. [CONTRIBUTING.md](CONTRIBUTING.md) covers release signing, tests and the project layout.

## Project status

The Android TV app is the main client. It is tested on the Android TV emulator and on a Sony BRAVIA running Android TV 12. The Android phone and iOS apps share the same Kotlin core and are early alphas.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

Starfish is free software under the [GNU General Public License v3.0](LICENSE).

## Credits

Jellyfin's [FFmpeg decoder for Media3](https://github.com/jellyfin/jellyfin-androidx-media) (GPL-3.0) decodes audio that the TV can't, such as DTS and TrueHD. The official Jellyfin app uses the same decoder. Icons from [Material Icons](https://github.com/google/material-design-icons) (Apache 2.0). Wordmark set in [Ubuntu Sans](https://github.com/canonical/Ubuntu-Sans-fonts) (Ubuntu Font Licence). See [apps/tv/THIRD_PARTY_NOTICES.md](apps/tv/THIRD_PARTY_NOTICES.md).

Starfish is not affiliated with Jellyfin, Seerr, Radarr, Prowlarr or qBittorrent.
