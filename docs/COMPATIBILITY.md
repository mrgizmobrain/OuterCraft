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

Only with Sodium: not far above a planet, in its space, the real ground below (what's built on it, and its lights) is drawn from orbit, turned as the planet has turned. Without Sodium, the planet's far model is drawn there instead.

## Iris and shader packs

The pack's sun, its light and its shadows follow OuterCraft's star as it really is from the face you're on: on a tilted path, low in the sky near the poles, and along each face's own axes. Packs that work the sun out from the time of day (BSL, Complementary, Solas) have those few lines rewritten as Iris loads them, so their sun is the real star too; Bliss and Photon already read it.

What OuterCraft draws goes through the pack:

- The far ground is drawn by the pack's terrain and water programs, textured from the block atlas (so resource packs show in it) and marked with each block's ID as the pack's own terrain is, so the pack lights, fogs and colors it as its own terrain (its water as its water, its leaves as leaves). It goes into the pack's shadow map too, so far hills and trees cast shadows. The pack's fog at the edge of the world is pushed out to where the far ground ends.
- OuterCraft's clouds are drawn by the pack's cloud program; the pack's own flat cloud layer is switched off in the universe. So clouds wrap round edges, grow with the air, and there are none on airless moons, in space or on asteroids.
- The neighboring faces past an edge go into the pack's shadow map too, so sunlight across an edge casts shadows onto the face beyond.
- Going up, the pack's sky gives way to OuterCraft's as the air thins (it works out how much air each line of sight passes through, up to a little above the clouds), so space's black and the stars come in gradually, and above the air, in space and on asteroids only OuterCraft's is left: black space, the galaxy's stars and the Milky Way, and the planets, laid over whatever the pack left as sky. Below the horizon (past an edge, or from high up) the sky is OuterCraft's too, so there's no band where the pack's sky ends. What the pack draws of the world (a station, an asteroid, the ground from orbit) stays as it drew it. A moon with no air has space's sky, black with stars by day.
- In a planet's space, packs of BSL's family (Complementary, BSL, Solas) are told which way is up there (away from the planet; on a face, the world's up as always), so they light the planet's day side by day and its night side by night. Complementary's own fog over the land thins with the air too, so there is none over a planet seen from space, or on a moon with no air.

To try another pack in the in-game tests: `./gradlew runClientGameTest -Pwith=iris -Ppack=bsl -Ptests=mods` (or `unbound`, `photon`, `bliss`, `solas`; or a path to a pack's zip). Complementary Reimagined is the one checked in every run.

Limits:

- The planets and moons seen from afar are drawn by OuterCraft's own shaders, not lit by the pack, and so is the air round them. One that stands in front of the planet whose space you're in (a moon, or a twin planet) covers that planet's ground as it should, but the air round it isn't drawn over that ground.
- From over a planet's night side, in its space, packs of BSL's family (Complementary, BSL, Solas) light all of the planet as by night, so its sunlit faces, seen at a slant from there, look dull, and the night side itself is a flat dark gray (seen with Complementary). Over its day side, or from farther off, they are bright.
- High up and in space, the pack's own stars, glow and lens effects over the sky are replaced by OuterCraft's as the air thins. On the ground at night with a pack, the stars are the pack's own, not the galaxy's (the pack draws its whole night sky).
- Per-face daylight with a pack hasn't been checked in play.
- On a moon with no air, packs other than Complementary still lay their own haze over the ground (their fog and air glow); only the sky is replaced.
- Photon tells day from night by how high the star is against the world's up, worked out in its own settings: in a planet's space, where the world's up is no one's, it can light the planet's day side as night (black). On a face it is right.
- Seen from above, Complementary colors OuterCraft's clouds a warm khaki rather than white (its light on clouds).
- Photon's own air haze reaches as far as the far ground does, so from high up at noon it hides most of it in haze (it shows at sunset and at night); lowering its fog in Photon's options brings it back.
- Each test run checks Complementary Reimagined; BSL and Photon were run through the same checks on 2026-12-07 (sun on the star, far ground, folded faces and their shadows, space, the ground from orbit), and through the sky checks on 2026-12-08 (the galaxy, a planet's air from space, the ground from orbit). Bliss, Solas and Complementary Unbound were looked at for their sun and clouds but not run.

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

## For mod authors

`dev.outercraft.api.OuterCraftApi` tells where a place really is: which body and face, which way is up, where a place past an edge lands and how directions turn, where the star is and the local time. See the README.
