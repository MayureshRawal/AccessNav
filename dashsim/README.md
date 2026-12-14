# Mayuresh Dash Sim

A spare phone pretending to be the Gixxer SF 250's dash, so Mayuresh Nav can be
tested at home. It talks to **Mayuresh Sim**, a test build of Mayuresh Nav that
installs next to the real app and keeps its own settings, rides and log.

## Build

    ./gradlew assembleSim              # Mayuresh Sim, for the main phone
    ./gradlew :dashsim:assembleDebug   # Mayuresh Dash Sim, for the spare phone

## Set up

1. Install Mayuresh Dash Sim on the spare phone and open it. It renames that
   phone's Bluetooth to `SBM21SIMDASH`.
2. Install Mayuresh Sim on the main phone.
3. Developer options > Select mock location app > Mayuresh Sim, so the made-up
   ride's position is used as GPS.
4. In Mayuresh Dash Sim press Ignition, then in Mayuresh Sim scan and pick
   `SBM21SIMDASH`.

## Controls

- **Ignition / Engine**: the key and the starter. Ignition off drops the link
  the way a bike switching off does.
- **Speed**: where the throttle is held; the bike speeds up and slows down
  smoothly.
- **Time 1× / 10× / 60×**: the ride clock on both phones runs that much
  faster. **Skip 2 h** jumps ahead, for a lunch break (engine off).
- **Drop Link**: the link drops but the dash stays on (its Bluetooth goes off and on, as when the signal is lost).
- **Go Silent**: still connected, but nothing is sent.
- **Fuel**, **Reset Trip A / B**: set the tank and trip meters.

The made-up GPS goes on when the dash goes quiet: still where the bike stopped
after Ignition off, still moving at the last speed after Drop Link.

## Test script

With both phones on adb and everything set up (paired, Mayuresh Dash Sim chosen
in Mayuresh Sim):

    bash dashsim/simtest.sh        # the whole ride, about 6 minutes
    bash dashsim/simtest.sh 7      # from step 7 on

It drives both apps over adb: warm-up, a long ride at 60×, traffic stops,
Drop Link, fake calls and messages, a tea stop and a lunch break with
alerts while parked, running out of fuel, and switching off and on. Logs,
saved trips and any crashes from both phones go into `simtest/<date-time>/`.
At the end it checks each step against both logs and the saved ride, and
prints OK or CHECK for each, then a count.

The adb controls can also be used by hand:

    adb shell am broadcast -n com.mayureshraval.accessdashsim/.DashControl --es cmd speed --es value 60
    adb shell am broadcast -n com.mayureshraval.accessnav.sim/com.mayureshraval.accessnav.sim.SimControl \
        --es cmd call --es caller saved --es end missed --ei secs 15

Mayuresh Dash Sim: `ignition on|off`, `engine on|off`, `speed <km/h>`,
`timex 1|10|60`, `skip`, `drop`, `silent on|off`, `fuel <litres>`,
`route <lat,lng/lat,lng/...>` (ride that road instead of the loop, and stop at its
end) and `routeoff`.
Mayuresh Sim: `call` (caller saved|unknown|cnap|whatsapp, end
missed|answered|rejected, secs), `hangup`, `message` (from
saved|unknown|group|own, app whatsapp|sms), `clear`, `parked` (value
never|30|60|always, for calls|messages), `status`, and
`stopsearch` (as tapping Stop Searching For Bike), `connect` (as tapping Connect).

`navtest.sh` (`START=lat,lng DEST=lat,lng bash dashsim/navtest.sh`) rides a real
Google Maps route with made-up GPS, turns off it to force a re-route, then
arrives, and checks the dash got Rerouting and Arrived.

Mayuresh Sim also has the same calls and messages under Settings › Fake Alerts.
