# OuterCraft with other mods

OuterCraft lays the whole solar system out in one dimension: each face of each planet is a flat square plot of it, and space and orbiting places are plots of their own. Mods that draw or map the world by its coordinates see those plots, not the cubes. For the mods below, OuterCraft has an adapter (under `compat/<mod>`, loaded only when that mod is) or has been checked in the game.

Each was checked with the in-game tests (`./gradlew runClientGameTest -Pwith=<mod> -Ptests=mods`), on the versions listed. Other versions may work, but haven't been tried.

| Mod | Version checked | Status |
| --- | --- | --- |
| [Sodium](https://modrinth.com/mod/sodium) | 0.9.3 (and 0.9.2, with Voxy) | Works |
| [Iris](https://modrinth.com/mod/iris) with [Complementary Reimagined](https://modrinth.com/shader/complementary-reimagined) (and others: see below) | 1.12.3, r5.10.1 | Works, with limits |
| [Distant Horizons](https://modrinth.com/mod/distanthorizons) | 3.4.0 | Kept off in the universe |
| [Voxy](https://modrinth.com/mod/voxy) | 0.2.20-beta | Kept off in the universe; needs Sodium 0.9.2 |
| [Xaero's Minimap](https://modrinth.com/mod/xaeros-minimap) | 26.6.2 | Works, with limits |
| [JourneyMap](https://modrinth.com/mod/journeymap) | 6.0.11 | Works, with limits |
| [Terralith](https://modrinth.com/datapack/terralith) (with Lithostitched) | 2.6.5 (2.0.8) | Works, with limits |
| [Biomes O' Plenty](https://modrinth.com/mod/biomes-o-plenty) (with TerraBlender and GlitchCore) | 26.3.0.0.18 (26.3.0.0.9, 26.3.0.0.5) | Works, with limits |
| [Dungeons and Taverns](https://modrinth.com/datapack/dungeons-and-taverns) | 6.2.0 | Works |

## Sodium

The neighboring faces past each edge are drawn folded down with Sodium too, with their own daylight.

Sodium tells OuterCraft which parts of a chunk it has built, so the far ground is left out only where real ground is drawn. The game's own renderer doesn't tell, so without Sodium there can be holes for a moment where many chunks come at once, such as after joining.

## Iris and shader packs

OuterCraft changes a few lines of a pack's shaders as Iris loads it, never the pack's files, because packs take a flat world for granted: one sun path, one up, one time of day. The changes are written for the packs below. In another pack, whatever isn't recognized stays as the pack has it. If a pack doesn't load with the changes, it is loaded again without them, and the game's log says so.

Looked at on 2026-12-23 at noon, sunset and midnight, over a face's edge and from space:

| Pack | Versions |
| --- | --- |
| Complementary Reimagined | r5.10.1 |
| Complementary Unbound | r5.10.1, r5.4 |
| BSL | v10.1.8, v8.4.01.2 |
| Solas | V3.9, V2.6 |
| Photon | v1.4, v1.1 |
| Bliss | v2.1.2 |
| MakeUp Ultra Fast | 9.6b |
| Sildur's Vibrant | 2.03 Extreme VL |

With [Round Worlds](../README.md#settings) on, all of these were looked at again on 2026-12-26, along with BSL v10.1.10 and Solas V3.10.

What the changes do:

- **Sun and time.** The pack's sun, light and shadows follow OuterCraft's star as it really is from the face you're on: on a tilted path, low in the sky near the poles. The time of day the pack reads is the one where you are, and it goes over smoothly from one face to the next.
- **Up.** Packs color their sky and light by how high the sun stands against the world's up, which turns by a quarter at an edge. They are given OuterCraft's up instead, which turns as you cross, so the light doesn't jump. In a planet's space it points away from the planet.
- **Each face its own light.** The faces past an edge, and all of a planet seen from space, are lit by their own daylight, with light spilling over the edges as it does without a pack. A pack can't light a block more than full daylight does, so this only ever darkens. The neighboring faces are in the pack's shadow map too, so sunlight across an edge casts shadows onto the face beyond.
- **Clouds** are OuterCraft's, drawn by the pack's cloud program, lit by where the star stands over each, and over a gas giant in the giant's own color. They go by Clouds in Video Settings, or by OuterCraft's own setting, whatever the pack says of the game's. The pack's own clouds are switched off in the universe, and only there: other worlds keep them, and your settings for the pack stay as you made them. Packs with only clouds of their own (Solas, Photon, Bliss) get a cloud program made from their own lighting.
- **Air.** The pack's fog, haze and shafts of light thin with OuterCraft's air going up, and there are none in space or on a moon with no air. The pack's sky gives way to OuterCraft's the same way, with its sun and its lens flares, and past an edge it goes on below the horizon.
- **Haze.** A hothouse's thick haze, and the dark that the far ends of the deepest caverns fade into, are laid over the pack's picture once the pack is done. Without that, most packs showed a hothouse clear to the horizon under a blue sky.
- **Eclipses.** Packs know nothing of them, and most kept full daylight in the middle of a total one. Now their picture is dimmed as much as the game's own light would be, with OuterCraft's dark sky and stars behind it. What lamps light stays lit, and so do rooms and caves.
- **Moons.** OuterCraft's are where they really are. The moon a pack paints opposite the sun, over any planet, is left out, and so is the glow of its haze round it.
- **Colored light,** in packs that have it (Complementary, Photon, Solas), works on every face, on both sides of an edge and in bases in space.
- **Far ground** is drawn by the pack's terrain and water programs, with each block's own texture and number, so the pack lights, fogs and colors it as its own terrain, and has its grass and shrubs sway. It is in the pack's shadow map too, so far hills and trees cast shadows. The pack's fog at the edge of the world is pushed out to where the far ground ends.
- **Round Worlds**, when it is on, is put into the pack's own programs for ground, water, clouds and shadows, so that the pack draws the balls and lights them. A pack that can't be changed that way draws cubes, and you are told so.
- **What a pack keeps from the last frame** (motion blur, smoothed edges, light kept over time) is carried over an edge and into space, so nothing smears there.

To try a pack in the in-game tests: `./gradlew runClientGameTest -Pwith=iris -Ppack=bsl -Ptests=mods` (or `unbound`, `photon`, `bliss`, `solas`, or a path to a pack's zip). With several zips, separated by commas, `-Ptests=lookpacks` takes the same pictures with each in one start of the game. Complementary Reimagined is the one checked in every run.

Limits:

- Planets and moons seen from afar are drawn by OuterCraft's own shaders, not lit by the pack, and so is the air round them. One that stands in front of the planet whose space you're in (a moon, or a twin planet) covers that planet's ground as it should, but the air round it isn't drawn over that ground.
- On the ground at night the stars are the pack's own, not the galaxy's (the pack draws its whole night sky). High up and in space they are OuterCraft's.
- Going up over a face, the world's up turns bit by bit on the way into space. On that stretch a pack's colored block light, which is kept on a grid, can be off by a little.
- In a planet's shadow a pack still lights a station as by full sun.
- In an eclipse, lamps more than about 35 blocks away, or past an edge, go dim with the land round them.
- A blizzard's or a dust storm's haze isn't drawn with a pack, which has its own fog for rain.
- Lightning's own light, in packs that have one, comes from the wrong side near an edge.
- With Round Worlds on, colored block light and the patterns on water can be a little off far away from you.
- Some things that look odd are the pack's own look: Photon's and MakeUp's water is so clear that far seas show their floor, and Sildur's shafts of light tint dark woods red.

## Distant Horizons and Voxy

Both build far terrain from each block's coordinates, which in the universe would lay each face's far terrain flat past its edges instead of folding it round the planet, and put it in space where other plots are. So both are kept off in the universe, and OuterCraft draws the planets' far ground itself. In other dimensions (the Nether, the End) they work as usual.

- **Distant Horizons**: its drawing and its far world generation are switched off through its API while you're in the universe, and given back when you leave. Your own settings aren't changed. On a dedicated server running Distant Horizons, its server-side generation isn't switched off by OuterCraft; turn it off there for the universe.
- **Voxy**: it leaves the universe alone, as it does a world it doesn't know: it neither records its chunks nor draws there. Voxy 0.2.20 itself needs Sodium 0.9.2 (with 0.9.3 it crashes as a world loads); OuterCraft runs with either.

## Minimaps

Xaero's Minimap and JourneyMap map the plots as they are laid out. The face you're on is mapped as it is, flat, with its own up as the map's up, which matches what you see around you.

Limits:

- At a face's edge the map jumps to the neighboring face's plot, which lies elsewhere on the map. The cube isn't drawn unfolded.
- Waypoints are kept by the plot's coordinates, so a waypoint on another face doesn't point the way across the edge.
- In space the map shows nothing useful.

## Biome mods

On living worlds' land (the home planet, temperate and ocean worlds), biomes are looked up in the overworld's biome table by the planet's own climate: its temperature and humidity, and its ground's height for how far inland and how worn down a place is. Terralith gives the overworld a table of its own; Biomes O' Plenty (through TerraBlender) adds regions with tables of their own. So their biomes grow on the planets, with their plants, trees, rocks, colors and animals.

Limits:

- Seas, shores, caves and the ground's surface (sand, snow, grass) stay OuterCraft's, as do desert, frozen and lifeless worlds and moons.
- Terralith's own terrain shapes (its mountains, canyons and the like) don't apply: the planets' ground is OuterCraft's.
- In an existing world, only newly generated land gets the modded biomes.
- With only the game's own biomes in the table, OuterCraft keeps its own choice, as before.

## Structure mods

Mods' and data packs' structures (Dungeons and Taverns, for example) are placed like the game's own: spread over each face, spaced for the faces' small size. Each is built only where the whole of it fits on one face, as rooms cut off at an edge would break it.

## What other mods draw in the world

With Round Worlds on, the ground is drawn bent, but what another mod draws in the world by itself (beams, outlines, holograms) is not. Close to you that can't be seen; far off, such a thing stands a little beside its place.

## For mod authors

`dev.outercraft.api.OuterCraftApi` tells where a place really is: which body and face, which way is up, where a place past an edge lands and how directions turn, where the star is and the local time. See the README.
