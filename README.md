# Tunnix for Android

A VPN for Android (built for Xiaomi phones on HyperOS) that sends your traffic out through **your own
Google Cloud Shell**, using [tunnix](https://github.com/aeroxy/tunnix). You choose which apps use it
and which sites or addresses go through it.

All it needs is a Google sign-in file (`application_default_credentials.json`): no server, no
account with a VPN provider. Cloud Shell is free with a Google account (Google limits it to about
50 hours a week).

## How it works

```
apps ──► Android VPN ──► hev-socks5-tunnel ──► router ──┬──► tunnix client ══ HTTPS ══► Cloud Shell ──► internet
         (only the apps    (packets to           (in the  │     (the real tunnix     (8080-<host>,     (tunnix server)
          you picked)       connections)          app)    │      binary)             cookie auth)
                                                          └──► direct, for sites that don't use the tunnel
```

Connecting does what [`tunnix-up`](https://github.com/aeroxy/tunnix) does on a computer, without
gcloud or OpenSSH:

1. Signs in to Google with the ADC file's refresh token.
2. Starts Cloud Shell through the Cloud Shell API if it is suspended (about half a minute).
3. Opens SSH into Cloud Shell over its WebSocket tunnel, the same way
   [gcs](https://github.com/aeroxy/google-cloud-shell-cli) does, and runs
   [a setup script](app/src/main/assets/cloudshell-setup.sh). That script keeps `~/tunnix` (the same
   layout `tunnix-up` uses) serving tunnix on port 8080: it installs or upgrades the server binary
   (never downgrading it, and only a release matching the pinned SHA-256), sets the password, and
   starts the server.
4. Gets a fresh `CloudShellAuthorization` cookie for the web host, and checks the server answers through it.
5. Runs the tunnix client, then proves traffic flows by fetching the exit address through it.
6. Turns on the VPN.

While connected, it renews the cookie before it expires and rebuilds the tunnel when Cloud Shell goes
away. The VPN stays up meanwhile, so nothing meant for the tunnel leaks around it.

### Choosing what goes through

- **Apps**: all apps, only the ones you tick, or all except the ones you tick.
- **Sites**: everything, only the sites and address ranges you list, or everything except those.
  Sites match by name (`youtube.com` covers `www.youtube.com` too): the app answers DNS itself and
  gives names bound for the tunnel stand-in addresses, so it knows which site each connection is for.
  The real name is resolved in Cloud Shell. Quick-add presets cover the usual services, and the
  address range editor explains what a subnet like `/24` means before you add it.

### The password

By default the app uses the password the Cloud Shell server already has. On a new server, that's
tunnix's default (`change-this-to-a-strong-password`), the same as a `tunnix-up` setup. So the phone
and a computer can share one Cloud Shell server. Setting your own password in the app makes it set
that password on the server too, so other devices then need it as well.

## Limits

- **TCP only.** tunnix carries TCP connections. UDP bound for the tunnel is dropped: browsers fall back
  from QUIC to TCP, but voice and video calls and many games won't work through the tunnel. Leave
  those apps out.
- **Private DNS set to a provider** (Settings › Network › Private DNS) sends lookups past the VPN, so
  site rules can't work; address ranges still do. The app warns about this. The same goes for apps
  that do their own DNS over HTTPS: with "Only these" sites, such an app reaches a chosen site
  directly. Matching sites by the name in each TLS connection would close that gap; it's not done yet.
- **If the tunnel breaks after connecting**, the VPN stays on and the chosen apps and sites are cut
  off rather than going out around it, until it reconnects or you disconnect.
- **tunnix's local proxy has no password.** The app's own router only serves hev (it logs in with a
  per-session password), but tunnix's port on the phone takes any local app that finds it. tunnix
  has no option for local proxy credentials yet.
- **arm64 phones only** (every HyperOS phone is).
- Cloud Shell sessions end after a while without use and are capped weekly. The app restarts Cloud
  Shell when it has to, but not past Google's limits.

## Getting a sign-in file

On a computer, sign in with one of these, then copy
`~/.config/gcloud/application_default_credentials.json` to the phone, or paste its contents into the
app:

```sh
gcs auth login                  # github.com/aeroxy/google-cloud-shell-cli
gcloud auth login --update-adc
```

A file from `gcloud auth application-default login` also works, but needs a quota project with the
Cloud Shell API enabled (Settings › Quota project). The refresh token in the file reaches your whole
Google Cloud account, so the app keeps it encrypted with a key that never leaves the phone, and it is
excluded from backups.

## On HyperOS

HyperOS stops background apps aggressively. The app shows a card until these are set:

- **Autostart** on (Security › App management › Autostart).
- **Battery saver** set to *No restrictions* for Tunnix.
- Lock Tunnix in the recent apps (pull its card down).

## Building

The APK is built by GitHub Actions, never on push: comment **`/build`** on a pull request. The reply
links the signed APK (artifact downloads need a GitHub login). Builds are signed with the key in the
`SIGNING_KEYSTORE_BASE64` / `SIGNING_KEYSTORE_PASSWORD` repository secrets, so each new APK installs
over the last one and keeps its sign-in and settings.

To build locally you need JDK 21, the Android SDK, an Android NDK and Rust:

```sh
scripts/build-tunnix.sh   # cross-compiles the tunnix version in gradle.properties to libtunnix.so
scripts/fetch-hev.sh      # downloads hev-socks5-tunnel's Android library, checking its SHA-256
./gradlew assembleRelease testDebugUnitTest
```

Versions of the native parts live in `gradle.properties`. Bumping `tunnix.version` also upgrades
servers the app sets up; update `tunnix.linuxSha256` with it (the SHA-256 of that release's
`tunnix_linux_x86_64.zip`), or Cloud Shell refuses the download.
