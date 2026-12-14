#!/usr/bin/env bash
# Arrival and re-routing on a REAL Google Maps route, with made-up GPS.
#
#   START=<lat>,<lng> DEST=<lat>,<lng> bash dashsim/navtest.sh
#
# START is where the bike is "parked" (pick a spot on a road), DEST a place
# 1 to 3 km away by road. Plan: Mayuresh Sim connects to Mayuresh Dash Sim, Maps is
# told to navigate to DEST, the sim bike rides the road Maps should be using
# (fetched from the free OSRM router), then turns off it so Maps has to
# reroute, then rides the new road to DEST and stops there.
#
# Checks, in the Dash Sim's log: the nav frame says status 2 (rerouting) and,
# at the end, status 5 (arrived); in Mayuresh Sim's log: "Arrived: holding the
# destination screen". Needs the laptop online (OSRM), both phones on adb,
# Google Maps signed in on the POCO with its location set to High Accuracy.
# Result goes to navtest/<date-time>/. Send that folder's contents.
#
# Honest limit: Maps may take longer to notice the off-route position, and it
# may choose a different road from OSRM. Then the dash sees what Maps does
# anyway: the log shows what happened and the CHECK lines say what was missing.

POCO=${POCO:-559HI7JVXOFEWGJR}
REALME=${REALME:-e362d4f9}
SPEED=${SPEED:-40}
SIM=com.mayureshraval.accessnav.sim
DASH=com.mayureshraval.accessdashsim
[ -n "$START" ] && [ -n "$DEST" ] || { echo "Set START=lat,lng and DEST=lat,lng"; exit 1; }

RUN=$(date +%Y%m%d-%H%M%S)
OUT=navtest/$RUN
mkdir -p "$OUT"
say() { echo "$(date +%H:%M:%S) $*" | tee -a "$OUT/steps.txt"; }
die() { say "STOPPED: $*"; collect; exit 1; }

dash() {
    local r
    r=$(adb -s "$REALME" shell am broadcast -n $DASH/.DashControl --es cmd "$1" ${2:+--es value "$2"} 2>&1 | tr -d '\r' | sed -n 's/.*data="\([^"]*\)".*/\1/p')
    [ "$r" = "ok" ] || say "  dash $*: ${r:-no answer}"
}
sim() {
    local cmd=$1; shift
    adb -s "$POCO" shell am broadcast -n $SIM/com.mayureshraval.accessnav.sim.SimControl --es cmd "$cmd" "$@" > /dev/null 2>&1
}
state() { adb -s "$REALME" shell run-as $DASH cat files/state.txt 2>/dev/null | tr -d '\r'; }
get() { state | sed -n "s/^$1=//p"; }
dashlog() { adb -s "$REALME" shell run-as $DASH cat files/dash-log.txt 2>/dev/null | tr -d '\r'; }
simlog() { adb -s "$POCO" shell run-as $SIM sh -c "'cat files/logs/log-*.txt'" 2>/dev/null | tr -d '\r'; }

wait_until() { # wait_until <seconds> <what> <test...>
    local limit=$1 what=$2 t=0; shift 2
    while ! "$@"; do
        sleep 2; t=$((t + 2))
        [ $t -ge "$limit" ] && { say "  gave up waiting ($limit s): $what"; return 1; }
    done
    say "  $what (${t} s)"
}
connected() { [ "$(get connected)" = "true" ]; }
done_road() { [ "$(get road)" = "done" ]; }
dash_says() { dashlog | awk -v m="$RUN" 'index($0, m) {f=1} f' | grep -q "$1"; }

# road <from lat,lng> <to lat,lng>: points for the dash sim, "lat,lng/lat,lng/...", at most ~60.
road() {
    curl -s --max-time 20 "https://router.project-osrm.org/route/v1/driving/${1#*,},${1%,*};${2#*,},${2%,*}?overview=full&geometries=geojson" \
        | grep -o '"coordinates":\[\[[^"]*\]\]' | grep -o '\[[0-9.]*,[0-9.]*\]' | tr -d '[]' \
        | awk -F, '{a[NR]=$2","$1} END {n=NR; step=(n>60)?int(n/60)+1:1; out=a[1]; for(i=1+step;i<n;i+=step) out=out"/"a[i]; if(n>1) out=out"/"a[n]; print out}'
}
here() { echo "$(get lat),$(get lng)"; }

collect() {
    say "Collecting logs into $OUT"
    sleep 6
    # The logs keep earlier runs too: save the whole thing, but check only this run.
    simlog > "$OUT/mayuresh-sim-log-full.txt"
    dashlog > "$OUT/dash-sim-log-full.txt"
    awk -v m="$RUN" 'index($0, m) {f=1} f' "$OUT/mayuresh-sim-log-full.txt" > "$OUT/mayuresh-sim-log.txt"
    awk -v m="$RUN" 'index($0, m) {f=1} f' "$OUT/dash-sim-log-full.txt" > "$OUT/dash-sim-log.txt"
    state > "$OUT/dash-sim-state.txt"
    adb -s "$POCO" shell dumpsys notification --noredact 2>/dev/null | grep -i -A8 "com.google.android.apps.maps" | head -60 > "$OUT/maps-notification.txt"
    local ok=0 bad=0
    chk() { # chk <1|0> <what>
        if [ "$1" = 1 ]; then ok=$((ok + 1)); say "  OK: $2"; else bad=$((bad + 1)); say "  CHECK: $2"; fi
    }
    grep -q "<- Nav: .*status 1" "$OUT/dash-sim-log.txt"; chk $((! $?)) "the dash got a normal nav frame (status 1) from Maps"
    grep -q "<- Nav: .*status 2" "$OUT/dash-sim-log.txt"; chk $((! $?)) "re-routing reached the dash (status 2)"
    grep -q "<- Nav: .*status 5" "$OUT/dash-sim-log.txt"; chk $((! $?)) "arrival reached the dash (status 5)"
    grep -q "Arrived: holding the destination screen" "$OUT/mayuresh-sim-log.txt"; chk $((! $?)) "Mayuresh Sim held the destination screen"
    grep -q "navigation ended" "$OUT/dash-sim-log.txt"; chk $((! $?)) "the dash was told navigation ended afterwards"
    say "Checks: $ok OK, $bad to look at"
    dash routeoff   # back on the loop, so the next test can ride
    say "Done. Tell Claude the folder: $OUT"
}

# ---- Start -----------------------------------------------------------------
adb devices | grep -q "^$POCO[[:space:]]*device" || die "POCO ($POCO) not on adb"
adb devices | grep -q "^$REALME[[:space:]]*device" || die "Realme ($REALME) not on adb"
adb -s "$POCO" shell appops set $SIM android:mock_location allow
adb -s "$REALME" shell am start -n $DASH/.MainActivity > /dev/null
adb -s "$POCO" shell am start -n $SIM/com.mayureshraval.accessnav.ui.MainActivity > /dev/null
sleep 3
dash routeoff
say "Run $RUN: from $START to $DEST at $SPEED km/h"
dash mark "$RUN"; sim mark --es text "$RUN"

say "1. Road from Maps' side (OSRM)"
ROAD1=$(road "$START" "$DEST")
[ "$(echo "$ROAD1" | tr '/' '\n' | wc -l)" -ge 3 ] || die "OSRM gave no road (offline, or START/DEST not near a road)"
say "  $(echo "$ROAD1" | tr '/' '\n' | wc -l) points"

say "2. Connect, park the bike at START"
dash timex 1; dash fuel 12; dash speed 0
dash ignition off; sleep 3; dash ignition on; dash engine on
wait_until 90 "connected" connected || die "Mayuresh Sim didn't connect"
STUB=$(awk -v a="${START%,*}" 'BEGIN{printf "%.5f", a+0.0001}'),${START#*,}
dash route "${START}/${STUB}"   # a 10 m stub: just sets where the bike is
sleep 8   # let Mayuresh Sim's mock GPS settle on START

say "3. Tell Maps to navigate to DEST"
adb -s "$POCO" shell am start -a android.intent.action.VIEW -d "google.navigation:q=${DEST}&mode=d" com.google.android.apps.maps > /dev/null 2>&1
sleep 15
dash_says "<- Nav: " || say "  no nav frame yet: is Maps navigating? (look at the phone, tap Start if it waits)"

say "4. Ride the road for a while"
dash route "$ROAD1"
dash speed "$SPEED"
sleep 60

say "5. Turn off the road: Maps must reroute"
CUR=$(here)
SIDE=$(awk -v a="${CUR%,*}" 'BEGIN{printf "%.5f", a+0.004}'),$(awk -v a="${CUR#*,}" 'BEGIN{printf "%.5f", a+0.004}')
say "  from $CUR away to $SIDE"
dash route "${CUR}/${SIDE}"
wait_until 150 "dash shows rerouting" dash_says "status 2" || say "  Maps didn't say Rerouting: it may have found the new spot on a road (check the log)"
dash speed 0; sleep 3

say "6. Ride the new road to DEST"
ROAD2=$(road "$(here)" "$DEST")
[ "$(echo "$ROAD2" | tr '/' '\n' | wc -l)" -ge 3 ] || die "OSRM gave no road for the second part"
# End exactly on DEST (the pin), not on the nearest point of the road.
ROAD2=$ROAD2/$DEST
dash route "$ROAD2"
dash speed "$SPEED"
wait_until 600 "bike reached DEST" done_road || say "  didn't get to the end of the road"

say "7. Stopped at DEST: waiting for Maps to finish the trip (60 s)"
gone_maps() { simlog | awk -v m="$RUN" 'index($0, m) {f=1} f' | grep -q "Guidance notification removed"; }
if ! wait_until 60 "Maps took its notification down" gone_maps; then
    # Maps can sit on "Arriving" for minutes while the bike stands still. Closing
    # Maps takes the notification down the way it goes on arrival.
    say "  Maps still says Arriving: closing Maps to end the trip"
    adb -s "$POCO" shell am force-stop com.google.android.apps.maps
    wait_until 20 "Mayuresh Sim saw the notification go" gone_maps || say "  no removal seen"
fi
sleep 10   # the dash holds the arrival screen for 7 s, then clears
collect
