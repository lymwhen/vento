#!/bin/bash
# Build, install and open a session, since doing it by hand is four commands
# and forgetting the force-stop silently reuses the running connection.
#
#   scripts/session.sh                       # the local RDP test desktop (scripts/testrdp/)
#   scripts/session.sh 10.0.0.5:3389         # somewhere else
#   scripts/session.sh -n 10.0.0.5           # no rebuild
#   scripts/session.sh -d                    # with the debug HUD over the desktop
#   scripts/session.sh -t 256                # a mirror tile size other than the default
#   scripts/session.sh -l                    # follow the log of a running session
#   scripts/session.sh -o DesktopSize=1280x800  # backend options, Key=value,Key=value
#   scripts/session.sh -6                    # the same containers over IPv6
#
# The default address is the RDP test desktop's (3389).
#
# -6 takes this host's global v6 address instead of its v4 one and brackets it,
# which is the form the app requires of a literal. Docker publishes every
# container on [::] as well, so the far ends are the same ones.
#
# The app only connects to an address from adb with developer mode on (ten
# taps on Settings > Version) and Settings > General > "Allow external apps to
# launch connections" on. Otherwise it closes at once with a toast, so this
# checks both first, through run-as (the debug build is debuggable). The same
# run-as can edit shared_prefs/settings_app.xml while the app is stopped.
set -euo pipefail
cd "$(dirname "$0")/.."   # the build is at the repository root

PKG=com.haiyiya.tordp.debug
ACT="$PKG/net.pgaskin.remotedesktop.SessionActivity"
BUILD=1
HUD=false
BACKEND=
TILE=
OPTIONS=
FAMILY=-4

log() {
    # The core's own tags as well as ours: what it says about the connection is
    # usually more specific than what it tells the callbacks.
    exec adb logcat -v time \
        Rdp:V FreeRdp:V Backends:V SessionActivity:V \
        AndroidRuntime:E DEBUG:F "$PKG:V" '*:S'
}

while [ $# -gt 0 ]; do
    case "$1" in
        -n) BUILD=0; shift ;;
        -d) HUD=true; shift ;;
        -t) TILE="$2"; shift 2 ;;
        -o) OPTIONS="${OPTIONS:+$OPTIONS,}$2"; shift 2 ;;
        -b) BACKEND="$2"; shift 2 ;;
        -6) FAMILY=-6; shift ;;
        -l) log ;;
        -h) sed -n '2,/^set /p' "$0" | sed 's/^# \{0,1\}//;$d'; exit 2 ;;
        -*) echo "unknown option: $1 (-h for usage)" >&2; exit 2 ;;
        *)  break ;;
    esac
done

ADDRESS="${1:-}"
if [ -z "$ADDRESS" ]; then
    ip="$(ip "$FAMILY" -o addr show scope global | awk '{print $4}' | cut -d/ -f1 | head -1)"
    # A literal is bracketed, which is the app's rule and not this script's
    # preference: unbracketed there is no telling one from a host with a port.
    [ "$FAMILY" = -6 ] && ip="[$ip]"
    ADDRESS="$ip:${PORT:-3389}"
fi

INSTALL=(':app:installDebug')
[ "$BUILD" = 1 ] && ./gradlew --quiet "${INSTALL[@]}"

adb shell am force-stop "$PKG"

# A missing file is a fresh install, where both are off.
prefs="$(adb shell run-as "$PKG" cat shared_prefs/settings_app.xml 2>/dev/null || true)"
for key in developerMode externalLaunch; do
    if ! grep -q "name=\"$key\" value=\"true\"" <<<"$prefs"; then
        echo "$PKG does not allow sessions from adb: turn on developer mode (ten taps on" \
            "Settings > Version), then Settings > General > \"Allow external apps to" \
            "launch connections\"" >&2
        exit 1
    fi
done

adb logcat -c
adb shell am start -n "$ACT" \
    `# quoted for the shell on the phone, which globs [::1] against its own /` \
    --es address "'$ADDRESS'" \
    --ez hud "$HUD" \
    ${BACKEND:+--es backend "$BACKEND"} \
    ${TILE:+--ei tile "$TILE"} \
    ${OPTIONS:+--es options "$OPTIONS"} \
    ${USERNAME:+--es user "$USERNAME"} \
    ${PASSWORD:+--es password "$PASSWORD"} >/dev/null

echo "session on $ADDRESS (${BACKEND:-default}${OPTIONS:+, $OPTIONS}) — scripts/session.sh -l to follow the log"
