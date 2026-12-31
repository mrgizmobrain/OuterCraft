# OuterCraft: where it stands

What OuterCraft is, is in the [README](../README.md). This page is for working on it: what is built, how the code is laid out, what is open and what has been decided.

- [HISTORY.md](HISTORY.md): the plan as it was approved, and how each part came about, with the reasons and measurements at the time.
- [minecraft-26.3-notes.md](minecraft-26.3-notes.md): what was learned about the game's own code.
- [COMPATIBILITY.md](COMPATIBILITY.md): how it gets on with other mods and shader packs.

## Built so far

| Phase | What | Done |
|---|---|---|
| 0 to 3 | The universe dimension; a planet as six flat maps; seeing, walking and building over its edges | November 2026 |
| 4 and 5 | Space, gravity and orbits; a whole system that moves, with its own days | November 2026 |
| 6 | Climates, caves, structures and kinds of planet; thrusters, air, heat and cold; far ground; multiplayer; Sodium, shader packs and other mods | December 2026 |
| 7 | The galaxy: every star a system you can fly to, the Nether inside the stars, black holes, other galaxies through the End | 2026-12-17 |
| 8 | Planets made from their star, how far from it they are and their size, with ground in 3D | 2026-12-17 |
| 9 | Twin planets | 2026-12-23 |
| | Edges, shader packs, far ground and generators refined | 2026-12-24 |
| | Fixes, looks, sounds and settings; the big classes split up; this page | 2026-12-24 |
| | Shrubs on far ground, no more freezes in flight, stronger thrusters, a harsh start | 2026-12-25 |
| | Advancements that lead the way, every recipe in the recipe book | 2026-12-26 |
| 10 | Round Worlds, a setting: planets, moons and stars drawn as balls | 2026-12-26 |

## How it works, in short

- **One dimension.** Every face of every body is a flat plot of the same dimension, up being up, so the game's own blocks, mobs and farms work on it unchanged. Planets' spaces and orbiting places are plots too (`universe/PlotLayout`, `Frame`). A block's coordinates don't say where it really is: `api/OuterCraftApi` does.
- **Each cell is one face's.** Cut through a planet, each face has a pyramid of it. Cells right on a boundary are kept in both faces' maps and kept the same (`universe/Seams`, `SharedCells`).
- **Crossing an edge** moves you to the next face's plot. The client does it at once and the server checks it (`handoff/`, `client/handoff/`), while the view turns round the corner (`client/view/`).
- **Seeing over an edge.** The server sends what is in sight of the neighboring faces (`tracking/`), and the client draws their built terrain folded down past the edge (`client/render/seam/`, and with Sodium `client/compat/sodium/`).
- **Bodies move on fixed paths** worked out from the game's time (`universe/Orbit`, `Universe.stateOf`). Only the clock and a description of the system are sent.
- **Everything comes from the world's seed, by rules saved with the world** (`universe/SystemGenerator`, `RULES_...`). Whatever changes what a seed makes is a new set of rules, so that saved worlds keep their planets and ground.
- **Ground.** `worldgen/PlanetTerrain`, `PlanetClimate` and `PlanetUnderground` say what is where, as functions of the place. `GroundColumn` says what block a cell is of that, `TerrainBuilder` lays out a chunk, and `UniverseChunkGenerator` is what the game asks.
- **Far ground** is made from the seed, and from summaries of the server's real chunks where there are any (`lod/`, `client/render/GroundRings`, `FarGroundRenderer`). Planets farther off are simple models (`client/render/DistantBodies`).
- **Round Worlds** changes the picture only. `round/RoundShape` says where each place of a planet is drawn. The shaders bend what they draw by the same text (`shaders/include/round.glsl`, which `compat/shaderpacks/PackBend` puts into a shader pack's programs), and `client/round/` places everything else. Near an edge, who sees balls moves, aims and throws as if the faces lay flat beside each other (`round/FlatFaces`), as that is how they look. With "Space and Surface" the ground is a cube for who is under it (`client/round/RoundDeep`), while the sky, the clouds and the daylight stay the ball's (`RoundView.sky`). Underground, with "Always", the column of blocks someone is in is drawn upright (`round/Upright`), in the same place for shaders, crosshair and all.
- **What is kept of a world** in memory is registered with `WorldMemory`, which has it forgotten as the world closes. A test goes through the sources for anything that isn't.
- **What players read** is in the language file (`text/Words`), and what they can set in `client/settings/`.
- **What leads players on** are advancements (`data/outercraft/advancement/`). Whatever they ask for that the game has no trigger of its own for is a `Milestone` (`advancement/`).

## Checking a change

| What | How |
|---|---|
| Unit tests | `./gradlew test` |
| In the game, on a computer with a screen | `./gradlew runClientGameTest -Psodium`, or only some sections: `-Ptests=edges,far` |
| A dedicated server in a new world | `./gradlew runServerCheck` (`-Psize=4` for the world's size) |
| That the ground is still the same, block for block | `./gradlew runServerCheck -Psize=1.5 -Pprints` before and after: it prints fingerprints of chunks all over the home system and some others |

GitHub runs the unit tests and the dedicated server on every push (`.github/workflows/tests.yml`).

## Open

**Ideas, none begun:**
- **The way into space.** A first way off Cradle without the tall tower, such as a launch booster (a tier III and the Thruster Pack need no tower, but their blaze rods are in the Nether). An air tank, for trips longer than a breath.
- **Monsters that notice you over an edge.** They don't see past their own face.
- **Structures that tell something:** notes that point from one to the next.
- **Water and redstone over an edge.**
- **A ship** to fly, and docking at stations.
- **Weather of its own for each planet.**

**Known limits:**
- Water, lava and redstone stop at a planet's edges. A piston that would push a block over one stays put.
- Over an edge, buckets don't fill or empty (with Round Worlds on they do), and nothing keeps you from placing a block where you stand.
- Underground a player past the boundary to the next face switches to its gravity where there is room to stand or crawl. In a long tunnel straight out there is none, so they walk on as they were, until it opens into a room or comes out. Until then they see what lives and grows there lying on its side. And who digs straight down near an edge ends up crawling along under the next face's ground, not deeper.
- With Round Worlds on, what stands on either side of an edge is drawn in full, so two things right across from each other can stand in one another, and where the ground there is high, or was laid over a sea, two blocks can be in one place: who digs one away finds the other. What is over about 45 blocks tall there (33 on small moons, 55 on Cradle) gets thinner toward its top. Lower than the ground is along an edge, in ditches and seas beside it, blocks are drawn up to half as wide again and lean. With "Always" that goes for all that is deep in the ground by an edge, but for what is right round you; within about six blocks of where two faces meet in the rock columns lean even so, and right there a hole straight down has to be two blocks wide. Creatures, and boats with nobody at the oars, cross an edge where the ground of one side ends: by a sea they are seen to jump up to a dozen blocks aside as they do. Far shots with a bow need aiming a little higher. With a shader pack, colored light and water patterns are a little off far away. What other mods draw in the world isn't bent. Stations, asteroids, the Nether and the End look as they do without it.
- Only players travel between stars. Anything else, or anyone riding something, is held at the system's edge.
- All planets share one weather cycle (on desert worlds it brings dust storms).
- Nether portals don't light in any world while the mod is installed, the game's own world types included.
- Distant Horizons and Voxy stay off in the universe.

**Decided, not to be changed without asking the project's owner:**
- Over an edge, the view keeps its direction in space, and leans over within a block either side of the boundary. Where Round Worlds makes the ground a ball it stays level instead.
- Underground, past a boundary, a player switches sides wherever there is room to stand or crawl without falling back over it. Where there is none, the floor stays the floor.
- Round Worlds has four choices: off, in space, space and surface, always. In space only, the planet one is on is a cube. With space and surface, everything under the ground is drawn as it is built.
- With Round Worlds on, blocks at edges are drawn whole, even if they overlap.
- With Round Worlds on, day and night follow the ball, while the game's rules (monsters, sleeping, crops) go by cube side. It is off until a player turns it on, each for themselves.
- Far ground and real chunks are all there is, with nothing in between.
- Twin planets are as near each other as they can be, and nothing passes between them.
- Cradle's land is natural and like the game's own.
- Frozen worlds are warm deep down, with air to breathe.
- The Nether is reached through the stars only.
- Harder worlds give more: what is far off, airless, hot or cold repays the trip better than Cradle does.
