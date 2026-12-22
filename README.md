# Incursion: phase 2

Two copies of your land become planets on a collision course. Break the other planet before impact,
or both are destroyed. Your original world is only read, never changed.

Minecraft 26.3, Fabric Loader, Fabric API, Java 25.

## Get the mod file

**On GitHub, with nothing to install:** make a new repository, upload everything in this folder
(including the hidden `.github` folder), open the **Actions** tab, wait for the build, and download
`incursion-mod`. Use the jar that does not end in `-sources`.

**On your PC:** install JDK 25, open a terminal in this folder and run `gradlew.bat build` on Windows,
or `sh gradlew build` on Mac and Linux. The jar appears in `build/libs`.
To launch a test game straight away, run `gradlew.bat runClient`.

Put the jar and Fabric API in your `mods` folder.

## Play

Use a **copy of a world** with commands on. Stand on the surface and wait for the land around you to load.

| Command | What it does |
|---|---|
| `/incursion start` | Starts a round. Add seconds for a short one: `/incursion start 120` |
| `/incursion team b` | Defend planet B instead of A. Pick before starting |
| `/incursion speed 10` | Runs the countdown 10 times as fast. Use 1 for normal |
| `/incursion visit b` | Go straight to planet A or B during a round |
| `/incursion strike b` | Test crater on a planet. Add a size from 2 to 16 |
| `/incursion status` | Time left and damage |
| `/incursion stop` | Ends the round and sends everyone home |

1. Land is copied for about 5 seconds or more. Stay where you are.
2. You start on your planet. The rifts open 30% of the way through.
   The other planet circles in your sky and closes in. Craters on it show up there too.
3. Step into the column of light to cross. Leave it and step in again to go back.
4. A planet breaks when 60% of its blocks are gone, or when its 27 core blocks are mined.
   The core is crying obsidian at `0 48 0` with the default settings, 16 blocks below the
   planet's middle. Bring a diamond pickaxe.

Settings are in `config/incursion.properties`, created by the first round.

## What to know

- Items, ender chests, XP and position are saved before the round and restored after. Anything
  picked up on a planet is lost, so nothing can be duplicated.
- If the game closes mid-round, you are restored when you rejoin. Backups are in `<world>/incursion`.
- Hunger, potion effects, statistics and advancements are not rolled back.
- Beds on a planet do not change your respawn point.
- The planet in the sky is a small model. If it looks faded, raise your render distance to 10 or more.
  If the game lags, lower `skyDetail` or set `skyPlanet=false`.
- Storage that other mods keep outside the normal inventory (backpacks, trinkets, ender networks)
  is not saved or restored yet.
- Planet B's chests are empty, because it is flipped block by block. Planet A keeps chest contents.
- Hardcore worlds are refused, because dying there is permanent.

## Code

- `core/`: rules, planet shape and damage counting. No Minecraft code, tested by `RuleTests`.
- `Round`: the stages of a round. `Planet`: one copied world. `PlayerVault`: backups.
  `SkyPlanet`: the model in the sky.
- `src/gametest`: plays whole rounds in the real game. Runs with every build.
