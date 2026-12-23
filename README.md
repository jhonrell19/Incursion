# Incursion

Another Earth breaks through into your sky and sinks toward your world. Destroy it before impact.

Minecraft 26.3, Fabric Loader, Fabric API, Java 25.

## Get the mod file

Open the **Actions** tab, click the newest green build on `main`, and download `incursion-mod`.
To build it yourself, install JDK 25 and run `gradlew.bat build` on Windows or `sh gradlew build`
on Mac and Linux. The jar appears in `build/libs`.

## Play in your own world (single player)

Stand somewhere open in the Overworld, with commands on, and run `/incursion start`.

1. The land around you is saved first. Then a planet about 180 blocks wide is built in the sky.
2. It sinks in steps until it hits. It is made of real blocks: fly up, land on it, mine it, build on
   it or blow it up. Anything built on it moves with it.
3. After 30% of the round a beam appears 24 blocks east of the start. Step in to rise through the
   planet and out at the top. Sneak to come down slowly.
4. You win when 40% of it is gone, or when the 27 crying obsidian blocks in its core are mined.

**If you win,** the planet falls apart, and your land and everything you took from it stay as they are.
**If you lose,** the impact wrecks the land. Then the land, chests, items, XP and position go back to
how they were when the round began.

| Command | What it does |
|---|---|
| `/incursion start 300` | Starts a round of 300 seconds. Without a number it lasts 10 minutes |
| `/incursion speed 10` | Runs the countdown 10 times as fast. Use 1 for normal |
| `/incursion visit b` | Go to the top of the planet. `visit a` takes you back down |
| `/incursion strike b 26` | Test crater on the planet, size 2 to 32 |
| `/incursion status` | Time left and damage |
| `/incursion stop` | Ends the round and puts everything back |

## What to know

- Leaving the world during a round counts as `/incursion stop`. After a crash, the land is put back
  when the world opens again. The backup note is `<world>/incursion/unfinished.properties`.
- Only the land within about 128 blocks is saved and restored. Animals, items lying on the ground, and
  storage that other mods keep outside the normal inventory are not.
- Keep your own backup of a world you care about. This is still an early version.
- The round sets the time to sunset, stops monsters from spawning and clears the rain. Time and
  monsters go back afterwards.
- Settings are in `config/incursion.properties`. If the game lags, lower `planetRadius`, for example to 60.

## On a server

Dedicated servers use `mode=dimensions`: two copies of the land in separate dimensions, with teams,
rifts and a world hanging upside down. Use `/incursion team a` or `b` before starting.

## Code

- `core/`: rules, settings and shapes, with no Minecraft code. `Globe` makes the other Earth.
- `WorldRound`, `Earth`, `WorldBackup`: the single-player mode. `Round`, `Planet`, `Ceiling`: the server mode.
- `src/gametest`: plays whole rounds in the real game and takes pictures. Runs with every build.
