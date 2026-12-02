# Private proxy deployment — historical

**Superseded direction, 2026-11-10:** direct existing servers and planned phone-assisted TV setup replace the proxy architecture. This document records the earlier deployment, not the current new-setup UI or an instruction to redeploy it. No container/state was stopped or removed in the TV-player slice; legacy saved sessions remain compatible. See [current architecture](CLIENT_ARCHITECTURE.md).

Deployed on 2026-11-06 after the user requested completion of the backend deployment and native one-URL integration.

## Service

- Host: existing Raspberry Pi, `user@192.168.1.20`, ARM64.
- Public service origin on the trusted LAN: `http://192.168.1.20:4180`.
- The **connection URL includes a private secret** and is stored only in `~/.local/share/starfish-proxy-pi/connection-url` on this PC (mode 0600). The bare origin is not an enrollment URL.
- Docker container: `starfish-proxy`, restart policy `unless-stopped`, user `1000:1000`, read-only filesystem, all Linux capabilities dropped, no-new-privileges. Binary and encrypted state are mounted read-only. It uses an existing pinned-by-image-ID Alpine image, with the static Go binary cross-compiled on this PC.
- Encrypted server state/key: `~/.local/share/starfish-proxy/` on the Pi, directory 0700/files 0600. A private copy resides in `~/.local/share/starfish-proxy-pi/` on this PC. Back up key and encrypted state together. No sign-in password is persisted.
- Versioned binary: `~/.local/lib/starfish-proxy/starfish-proxy-80869ca80ab26ef0` on the Pi. SHA-256: `80869ca80ab26ef0e41179a417b2adf24721fcbc6a86c24e87da085cc54f5e0d`.
- Docker health checks call public `/health` every 30 seconds. Log rotation is two files of 2 MiB. The Pi kernel reported that Docker memory limits are unsupported, so the requested 256 MiB memory limit is not an enforced memory guarantee. PID limit: 128.
- Existing Jellyfin/Seerr and media service configuration was preserved. The proxy links the existing account used for setup; its existing permissions remain authoritative. One linked viewer per instance currently.

## Native connection

The setup screen defaults to **One URL**, with a private URL field and Connect. **Configure services** retains individual Jellyfin/Seerr login and downstream owner connections. In proxy mode Settings shows that Jellyfin/Seerr are managed by Starfish and omits direct downstream configuration forms. Proxy adapters beyond these two services remain unimplemented.

The Kotlin bootstrap checks fixed same-origin service paths and protocol, then verifies that Jellyfin and Seerr return the same viewer before saving the session. It consumes the enrollment secret once, keeps it out of saved instance state/metadata, and saves opaque proxy tokens with platform secure storage. Failure copy excludes the private URL. Local logout does not revoke the backend's shared service sessions.

The setup form scrolls in both modes, with its action before errors, so a long error cannot permanently hide Connect. Remote activation and long-error reachability are covered by native tests and fixture renders.

## Validation and delivery

- 50 shared and 68 native JVM/Robolectric tests pass, including private-URL origin/identity checks, error redaction, model persistence/logout isolation and both setup modes. Nine Go tests, race detector and vet pass.
- Debug/benchmark APK assembly and lint pass. Current debug APK SHA-256: `d4ff9d6100bb818a40fad7c8843702fa7dd9fa104d2bebabd28f77bd4de59041`. Build and downloadable APK bytes match; APK signature verified.
- Deployed proxy `/health`, Jellyfin viewer/library and matching Seerr identity reads pass over the LAN.
- `scripts/check-proxy-avd.py` installed the isolated benchmark package on the existing `finesse-tv` AVD, entered **only the private URL**, loaded actual library artwork and verified encrypted session storage. Its temporary session was cleared afterward; normal AVD app data was preserved. Evidence: `artifacts/proxy-avd/` and `artifacts/proxy-avd-check.log`.
- Proxy video range check returned HTTP 206 with 1,024 bytes and Content-Range. An authenticated Jellyfin SRT endpoint read returned HTTP 200 using verified item/source/stream IDs. No playback Start/Progress/Stop reports were submitted for these checks. GET PlaybackInfo did not expose negotiated subtitle delivery metadata; this was an endpoint transport check, not a claim of negotiated Media3 subtitle playback through the proxy.
- Browser feedback passed; new native setup renders were opened and inspected. Native report/download refreshed.
- The updated normal APK was installed on the verified Sony BRAVIA through **direct PC ADB**, and installed bytes were checked against the current build. Wholphin playback was active. Rather than opening Starfish, a temporary instrumentation APK invoked the same verified enrollment function and saved its encrypted session in the background. This path was first verified on the isolated AVD package, then on the Sony. The installer was removed afterward; no enrollment receiver/backdoor ships in the product APK. Foreground package remained Wholphin and its playback state stayed Playing with an advancing position. No Sony navigation or touch inputs were injected.
- **Sony enrollment is complete.** Starfish will load the proxy session on its next normal launch. The earlier question about interrupting playback became unnecessary after this background path succeeded. This proves native identity verification and encrypted persistence on the Sony; no new physical video/decoder/HDR/audio claim is made. Evidence: `artifacts/proxy-native-provision/`, `artifacts/proxy-background-avd-check.log`, `artifacts/proxy-background-sony-check.log`.
- The setup was also rendered/reviewed at the 720p logical layout, with visible initial focus and a reachable action. Browser feedback and three HTTP source/APK/private-path parity tests passed after starting the local preview server. Private proxy/provisioning evidence remains unserved.

## Operations

The first-deployment helper is saved and reviewable. It refuses an existing proxy/container, an occupied port or different host/architecture rather than replacing live state. Builds/tests occur on this PC; only the built binary and encrypted state/key are transferred. Credential input is interactive with a hidden password, or JSON on standard input. SSH/read-only subprocesses do not consume that credential stream.

```sh
python3 scripts/deploy-proxy.py
```

Repeat only for a new, reviewed first deployment. Existing-deployment updates and linked-credential rotation need a separate reviewed update path; the script intentionally refuses automatic replacement.

The installed container can be inspected without printing private URLs or upstream tokens:

```sh
ssh -F /dev/null user@192.168.1.20 docker ps --filter name=starfish-proxy
```

Per-device revocation, multiple linked viewers, owner management UI, credential rotation, production signing and complete hardware playback/codec/HDR/audio/performance validation remain future work.
