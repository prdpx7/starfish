<p align="center"><img src="docs/images/banner.svg" alt="Starfish" width="480"></p>

<p align="center"><b>An Android TV app for your Jellyfin library.</b><br>
Watch, find and request movies with the TV remote, all in one app.</p>

<p align="center"><img src="docs/images/home.jpg" alt="Starfish home screen" width="900"></p>

## Features

- **Watch.** Direct play from Jellyfin, including 4K, HDR10 and Dolby Vision when your TV supports them. Resume, chapters, and audio and subtitle tracks.
- **Browse.** Home opens on your newest title, then Continue watching, new additions, picks based on what you watched, and your largest genres. The artwork and details follow the title in focus.
- **Request.** Search the catalog through Seerr and request a movie. Starfish shows each step until it is ready to play: requested, sent to Radarr, downloading (with percent and time left), imported, available.
- **Choose a release** yourself when Radarr's pick is wrong or missing. Add Prowlarr and qBittorrent to search more widely.

Starfish connects straight to the servers you already run. It has no server, account or cloud of its own.

<p align="center"><img src="docs/images/browse.gif" alt="Browsing Home: the artwork and details follow the title in focus" width="800"></p>

| Title details | Player (menus stay clear of the picture) |
|---|---|
| <img src="docs/images/details.jpg" alt="Title details"> | <img src="docs/images/player.jpg" alt="Player with audio menu"> |

| Search and request | Request progress |
|---|---|
| <img src="docs/images/search.jpg" alt="Search and request"> | <img src="docs/images/requests.jpg" alt="Request progress with download percent"> |

## Requirements

| Service | Required | Used for |
|---|---|---|
| [Jellyfin](https://jellyfin.org) 10.9 or newer | Yes | Sign-in, library, playback, progress |
| [Seerr](https://github.com/seerr-team/seerr) or Jellyseerr | Optional | Search and requests. Signs in with your Jellyfin account. |
| [Radarr](https://radarr.video) | Optional | Download progress and choosing a release |
| [Prowlarr](https://prowlarr.com) + [qBittorrent](https://www.qbittorrent.org) | Optional | Wider release search when Radarr finds nothing suitable |

The TV or streaming box needs **Android TV or Google TV 8.0 or newer**.

### Set up the servers with one command

If you don't run these services yet, a script sets them up with Docker on a Linux machine, NAS or Raspberry Pi. It needs Docker with Compose v2, `git` and `python3`.

```sh
git clone https://github.com/prdpx7/starfish.git
starfish/deploy/bootstrap.sh
```

The script starts [`deploy/compose.yaml`](deploy/compose.yaml) and configures each app through its API:

- **Jellyfin** (`:8096`): an admin account and a Movies library at `/data/media/movies`.
- **Seerr** (`:5055`): signed in with Jellyfin, libraries enabled, Radarr connected.
- **Radarr** (`:7878`), **Prowlarr** (`:9696`) and **qBittorrent** (`:8080`): root folder, download client, `.srt` subtitle import, and the public [Internet Archive](https://archive.org) indexer. That indexer has free public domain and Creative Commons films, such as *Big Buck Bunny*, so requests work right away. You can add other indexers in Prowlarr.

At the end it prints the Jellyfin and Seerr addresses to enter in Starfish. The generated password and API keys go to `deploy/config/credentials.env`, readable only by you, and are never printed. You can run the script again at any time; it only adds what is missing.

| Option | Meaning |
| --- | --- |
| `--no-arr` | Set up only Jellyfin and Seerr |
| `--lan-ip IP` | The address your TV uses to reach this machine (detected by default). Seerr passes this Radarr address to Starfish, because a TV can't resolve Docker container names. |
| `--user NAME` | Admin username (default `admin`). Set `STARFISH_PASSWORD` to choose the password. |
| `--dir DIR` | Folder for `.env`, `config/` and `data/` (default `deploy/`) |

To have something to watch straight away, run `deploy/seed-demo.sh` (same `--dir`). It downloads three Blender open movies, about 1.7 GB in total, into the library: *Elephants Dream* (2006), *Sintel* (2010) and *Tears of Steel* (2012). Each is (CC) Blender Foundation, [CC BY](https://creativecommons.org/licenses/by/3.0/), from [download.blender.org](https://download.blender.org).

To set things up by hand: copy `deploy/.env.example` to `deploy/.env`, create the folders that `compose.yaml` mounts (if Docker creates them, root owns them and Jellyfin can't start), run `docker compose --profile arr up -d` in `deploy/`, then finish each app's web setup. When you add Radarr in Seerr, enter the server's LAN IP as the host; the name `radarr` only works inside Docker.

## Install on your TV

Starfish is not on the Play Store yet, so install the APK yourself.

### Option A: Downloader app, no computer needed

1. On the TV, install **Downloader** by AFTVnews from the Play Store.
2. Open **Settings → Device Preferences → Security & restrictions → Unknown sources** and allow **Downloader**.
   On Google TV: open **Settings → System → About** and click **Android TV OS build** 7 times to turn on developer mode, then go to **Settings → Apps → Security & restrictions → Unknown sources**.
3. In Downloader, enter this address and press **Go**:
   `https://github.com/prdpx7/starfish/releases/latest/download/starfish-tv.apk`
4. When the download finishes, choose **Install**, then **Open**.

### Option B: ADB from a computer

1. On the TV, turn on developer mode (click **Android TV OS build** 7 times under **Settings → System → About**), then turn on **Network debugging** or **USB debugging** in **Developer options**.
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
4. Extras are in **Settings → Owner tools**. If your Seerr account is an admin, **Use Radarr from Seerr** connects Radarr without typing a key.

Passwords and API keys are stored encrypted, on the TV only.

## Build from source

You need JDK 21 and the Android SDK (API 35).

```sh
git clone https://github.com/prdpx7/starfish.git && cd starfish
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew :apps:tv:assembleRelease
adb install -r apps/tv/build/outputs/apk/release/tv-release.apk
```

Without signing variables, the release APK is signed with your local debug key. That is fine for your own TV. [CONTRIBUTING.md](CONTRIBUTING.md) covers release signing, tests and the project layout.

## Project status

The **Android TV app** is the main client. It is tested on the Android TV emulator and on a Sony BRAVIA running Android TV 12. The **Android phone** and **iOS** apps share the same Kotlin core and are early alphas.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## License

Starfish is free software under the [GNU General Public License v3.0](LICENSE).

## Credits

Icons from [Material Icons](https://github.com/google/material-design-icons) (Apache 2.0). Wordmark set in [Ubuntu Sans](https://github.com/canonical/Ubuntu-Sans-fonts) (Ubuntu Font Licence). See [apps/tv/THIRD_PARTY_NOTICES.md](apps/tv/THIRD_PARTY_NOTICES.md).

Starfish is not affiliated with Jellyfin, Seerr, Radarr, Prowlarr or qBittorrent.
