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
- **Round Worlds** changes the picture only. `round/RoundShape` says where each place of a planet is drawn. The shaders bend what they draw by the same text (`shaders/include/round.glsl`, which `compat/shaderpacks/PackBend` puts into a shader pack's programs), and `client/round/` places everything else. Near an edge, who sees balls moves, aims and throws as if the faces lay flat beside each other (`round/FlatFaces`), as that is how they look.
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
- Underground a player keeps the gravity they came with past the boundary to the next face, until they are out in the open. What lives and grows there stands by that face's gravity, so they see it lying on its side. And who digs straight down near an edge ends up going along under the next face's ground, not deeper.
- With Round Worlds on, a few blocks on steep hills or tall buildings right on an edge look squeezed, and far shots with a bow need aiming a little higher. With a shader pack, colored light and water patterns are a little off far away. What other mods draw in the world isn't bent. Stations, asteroids, the Nether and the End look as they do without it.
- Only players travel between stars. Anything else, or anyone riding something, is held at the system's edge.
- All planets share one weather cycle (on desert worlds it brings dust storms).
- Nether portals don't light in any world while the mod is installed, the game's own world types included.
- Distant Horizons and Voxy stay off in the universe.

**Decided, not to be changed without asking the project's owner:**
- Over an edge, the view keeps its direction in space, and leans over within a block either side of the boundary. With Round Worlds on it stays level instead.
- Underground the floor one stands on stays the floor, on whichever side of a boundary. The next face's gravity only catches who falls far.
- With Round Worlds on, day and night follow the ball, while the game's rules (monsters, sleeping, crops) go by cube side. It is off until a player turns it on, each for themselves.
- Far ground and real chunks are all there is, with nothing in between.
- Twin planets are as near each other as they can be, and nothing passes between them.
- Cradle's land is natural and like the game's own.
- Frozen worlds are warm deep down, with air to breathe.
- The Nether is reached through the stars only.
- Harder worlds give more: what is far off, airless, hot or cold repays the trip better than Cradle does.
