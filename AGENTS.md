# Tunnix for Android: agent guide

## Layout

```text
app/src/main/java/wtf/oops/aero/tunnix/
├── core/      pure Kotlin, JVM unit-tested: CIDR maths, site rules, route policy, fake-IP pool,
│              DNS and SOCKS5 wire formats, TOML, the setup-script renderer, ADC parsing, redaction
├── cloud/     Google sign-in, Cloud Shell API, SSH over Cloud Shell's WebSocket tunnel (JSch)
├── tunnel/    TunnelService (the VpnService), Router (SOCKS5 server for hev), DnsHandler,
│              TunnixClient (the tunnix process), Hev (hev-socks5-tunnel JNI), status
├── data/      settings (SharedPreferences), encrypted credential store, credential import
├── device/    HyperOS/MIUI switches, installed apps
└── ui/        Jetpack Compose + Material 3 screens
app/src/main/assets/cloudshell-setup.sh   runs in Cloud Shell on every connect
scripts/       build-tunnix.sh (Rust cross-compile), fetch-hev.sh (pinned AAR download)
```

## How a connection is built

`TunnelService.connect` mirrors tunnix-up: refresh token → Cloud Shell API (start if needed) →
SSH via `wss://<webHost>/_cloudshell/tcp/2222` ("none" auth, like gcs) running the setup script →
cookie from `:generateAccessToken` → tunnix client → probe → VPN. Keep it in step with tunnix-up's
behaviour where one exists; note where it differs.

## Invariants

- The app is always outside its own VPN (`addDisallowedApplication(self)`, or simply not allowed):
  the tunnix child process and the router's direct sockets rely on it to not loop.
- Once the VPN is up it stays up until the user disconnects: while the tunnel is rebuilt, and when it
  can't be ("tunnel down", waiting for a retry), traffic meant for the tunnel fails rather than
  leaking around it. Everything that changes the VPN after connecting runs in the session coroutine,
  one step at a time.
- Loopback means `Networks.LOOPBACK` (127.0.0.1), never `InetAddress.getLoopbackAddress()`, which is
  `::1` on Android while tunnix, hev and the router use IPv4.
- The router only serves hev, which logs in with a per-session SOCKS5 username/password.
- tunnix carries TCP only. UDP to tunnel-bound destinations is dropped, never sent direct.
- DNS for tunnel-bound names gets fake addresses from `198.18.0.0/15` (A only; AAAA, HTTPS and SVCB
  get empty answers so apps use the fake A). The real name reaches tunnix's server in the SOCKS5
  request.
- Secrets (refresh token, cookie, password) never reach the log: everything logged passes through
  `Redact`, and the setup script reports the server password on a marked line the app filters out.
- The server password defaults to the server's own (tunnix's example default on a new server), so the
  app coexists with tunnix-up. Only a custom password is pushed to the server.

## Build and test

- No local Android build is assumed. CI builds on a `/build` pull-request comment
  (`.github/workflows/build.yml`, which GitHub reads from the default branch).
- `core/` tests run on the JVM: `./gradlew testDebugUnitTest`. Pure logic goes in `core/` so it can be
  tested; Android glue stays thin.
- Native versions are pinned in `gradle.properties` (`tunnix.version` with `tunnix.linuxSha256`, the
  server zip's hash Cloud Shell checks; `hev.version` with `hev.sha256`).

## Conventions

- Comments explain why, not what. User-facing text lives in `res/values/strings.xml`.
- Delete dead code; no speculative abstractions.
- Never reference gitignored paths in committed files.
