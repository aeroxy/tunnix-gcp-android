# Runs in Google Cloud Shell (bash -s over ssh) each time the Tunnix app connects. It keeps
# ~/tunnix, the layout tunnix-up uses too, serving tunnix on port @PORT@:
#   - ./tunnix at least at the app's version (installed from the GitHub release, never downgraded),
#   - config.toml with the server password in its [server] table,
#   - run.sh, which starts the server in the background.
# Each step does nothing when it is already satisfied. The app fills in the @...@ placeholders.
set -euo pipefail

want='@TUNNIX_VERSION@'
want_sha256='@TUNNIX_LINUX_SHA256@' # of the release's tunnix_linux_x86_64.zip
port='@PORT@'
custom_line_b64='@CUSTOM_LINE_B64@'   # empty: keep the password the server already has
default_line_b64='@DEFAULT_LINE_B64@' # for a server that has none yet

mkdir -p "$HOME/tunnix"
cd "$HOME/tunnix"

version_of() { "$1" --version 2> /dev/null | awk '{ print $2 }'; }
# True when version $1 sorts before version $2.
older() { [ "$1" != "$2" ] && [ "$(printf '%s\n%s\n' "$1" "$2" | sort -V | head -n 1)" = "$1" ]; }
healthy() { [ "$(curl -s -m 3 "http://127.0.0.1:$port/health")" = ok ]; }

# The password line of config.toml's [server] table, if it has one.
server_password_line() {
  awk '/^[[:space:]]*\[/ { in_server = ($0 ~ /^[[:space:]]*\[server\][[:space:]]*(#.*)?$/) }
       in_server && /^[[:space:]]*password[[:space:]]*=/ { print; exit }' config.toml
}

# Makes $1 the password line of [server], adding the table when the file has none.
set_server_password() {
  PASSWORD_LINE="$1" awk '
    BEGIN { line = ENVIRON["PASSWORD_LINE"] }
    /^[[:space:]]*\[/ {
      if (in_server && !done) { print line; done = 1 }
      in_server = ($0 ~ /^[[:space:]]*\[server\][[:space:]]*(#.*)?$/)
      print
      next
    }
    in_server && !done && /^[[:space:]]*password[[:space:]]*=/ { print line; done = 1; next }
    { print }
    END {
      if (!done) {
        if (!in_server) { print ""; print "[server]" }
        print line
      }
    }' config.toml > config.toml.new
  chmod 600 config.toml.new
  mv config.toml.new config.toml
}

# A config change that didn't reach a healthy restart yet (the run was cut off) still needs one.
restart=0
if [ -e .restart-pending ]; then restart=1; fi

# 1. The binary.
have=''
if [ -x ./tunnix ]; then have=$(version_of ./tunnix || true); fi
if [ -z "$have" ] || older "$have" "$want"; then
  tmp=$(mktemp -d)
  trap 'rm -rf "$tmp"' EXIT
  curl -fsSL -o "$tmp/tunnix.zip" "https://github.com/aeroxy/tunnix/releases/download/$want/tunnix_linux_x86_64.zip"
  got_sha256=$(sha256sum "$tmp/tunnix.zip" | awk '{ print $1 }')
  if [ "$got_sha256" != "$want_sha256" ]; then
    echo "error: the downloaded tunnix $want does not match the checksum the app expects"
    exit 1
  fi
  unzip -q -o "$tmp/tunnix.zip" -d "$tmp/out"
  got=$(version_of "$tmp/out/tunnix" || true)
  if [ "$got" != "$want" ]; then
    echo "error: the downloaded tunnix says it is version '$got', not $want"
    exit 1
  fi
  if [ -x ./tunnix ]; then cp -p ./tunnix "./tunnix.bak-${have:-unknown}"; fi
  touch .restart-pending
  install -m 755 "$tmp/out/tunnix" ./tunnix
  echo "server binary: ${have:-none} -> $want"
  restart=1
fi

# 2. The password.
if [ -n "$custom_line_b64" ]; then
  line=$(printf '%s' "$custom_line_b64" | base64 -d)
else
  line=''
  if [ -f config.toml ]; then line=$(server_password_line || true); fi
  if [ -z "$line" ]; then line=$(printf '%s' "$default_line_b64" | base64 -d); fi
fi
if [ ! -f config.toml ]; then
  (umask 077 && printf '[server]\nlisten = "0.0.0.0:%s"\n%s\n' "$port" "$line" > config.toml)
  echo "created config.toml"
  restart=1
elif [ "$(server_password_line || true)" != "$line" ]; then
  touch .restart-pending
  set_server_password "$line"
  echo "set the server password"
  restart=1
fi
# The app reads the password from this line and keeps it out of its log.
printf '@REPORT@%s\n' "$(printf '%s' "$line" | base64 -w 0)"

# 3. The start script.
if [ ! -x run.sh ]; then
  cat > run.sh << 'EOF'
#!/bin/bash
# Starts the tunnix server in the background with the config.toml next to this script.
cd "$(dirname "$0")"
nohup ./tunnix server -f config.toml >> tunnix.log 2>&1 < /dev/null &
EOF
  chmod 755 run.sh
  echo "created run.sh"
fi

# 4. A healthy server running the current binary and config.
if [ "$restart" = 1 ] || ! pgrep -x tunnix > /dev/null || ! healthy; then
  pkill -x tunnix 2> /dev/null || true
  for _ in 1 2 3 4 5; do
    pgrep -x tunnix > /dev/null || break
    sleep 1
  done
  ./run.sh < /dev/null > /dev/null 2>&1
  for _ in $(seq 1 15); do
    healthy && break
    sleep 1
  done
  if ! healthy; then
    echo "error: the server did not become healthy. The end of ~/tunnix/tunnix.log:"
    tail -n 20 tunnix.log 2> /dev/null || true
    exit 1
  fi
  rm -f .restart-pending
  echo "server $(version_of ./tunnix) started"
else
  echo "server $(version_of ./tunnix) already running"
fi
