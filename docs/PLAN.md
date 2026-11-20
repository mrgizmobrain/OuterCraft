# OuterCraft — feasibility verdict and build plan

## Progress

| Phase | Status |
|---|---|
| 0 — Bootstrap | Done (2026-11-13) |
| 1 — Universe dimension, one planet as six maps | Done (2026-11-13). A second body (the moon "Pebble") was added early to exercise multi-body plots. |
| 2 — Seams: see across, walk across | Done except block entities (2026-11-16). 2a: neighboring faces' chunks are sent, kept and updated; on small moons the whole body is kept, so a face change needs no new chunks. 2b (rebuilt for performance): neighboring faces' blocks are built into the game's own terrain, turned into place, so the game draws and culls them like any terrain; seam faces pressed against another face's ground underground are no longer drawn, and light near seams comes from the owning face. Blocks lying exactly on an edge show their top on both faces. 2c: collision with neighboring faces' blocks, client-predicted player handoff with camera roll, server check, server-side handoff of mobs and items. 2d: the sections around the player are built at once just after a crossing; entities on neighboring faces are sent and drawn. Measured at render distance 12: near an edge about 3000 frames a second (was 175); a face change on Pebble still costs about two frames of 50 to 120 ms, the game's own rebuild after the camera moves to the next face's map (was 13 such frames). Still open: block entities (chests, signs) on other faces are not drawn; Sodium (which replaces the game's terrain building, so this approach needs a Sodium-specific version) and multiplayer are untested. |
| 3 — Seam polish | Done for the basic cases (2026-11-15), tested on the top/east edge only. The crosshair lands on blocks of neighboring faces (outline drawn in place); breaking, using and placing work across an edge with proper reach checks; a block placed into a spot another face owns is redirected to that face's map, so a bridge can turn the corner; no block can be written to a cell its map does not own (also during world generation); water and lava stop at edges; sounds and particles from a neighboring face are sent to nearby players and played where they physically are. Chunks up to 32 blocks past a face's edge are now sent, for overhanging builds. Not done: the cracking overlay while mining a block on another face, hitting mobs across an edge, buckets across an edge, the placed-inside-yourself check across an edge, pistons or falling blocks pushed over an edge (the block is lost or dropped), particles keep the player's "down" after being moved. |
| 4 — Space, gravity, orbit | In progress (2026-11-16). **4a done:** every body has a block-free space frame above a spherical "ceiling" (a sphere, not the bigger cube first planned, so a circular orbit just above it clears the body all the way round); the player and other entities are handed between face maps and space both ways; gravity is the game's own near the ground, inverse-square toward the center in space, blended in between; attached firework rockets act as plain thrust in space; elytra do not wear out there; `/oc orbit <body>`, `/oc tp <body> space`. **4b done (first version):** each body is drawn as part of the sky from a simplified model built from its description (sent to clients on join), so the planet is visible from any distance; the sky and haze fade to black with stars on the way up; clouds and the fog wall at the edge of loaded chunks are off in the universe. **4c done (first person only, 2026-11-16):** the player has a tilt that keeps their "up" pointing away from the body in space and turns gradually back to the map up on the way down; the camera, the position of the eyes, the crosshair target and rocket thrust all use it, and it is carried across the ceiling so the view does not snap there. Crossing an edge near the ground still uses the short camera roll, and the eyes now ease across instead of jumping. **Not done:** the tilt exists only on the client, so the player model (third person, other players) is not turned and anything the server aims for you (arrows, thrown items) ignores it; walking forward off an edge still leaves you looking straight up; the simplified model ignores anything players build or dig, is unlit and unshaded, and only the body you are at is drawn (bodies have no positions relative to each other until Phase 5); items and arrows in space still feel air drag; riders and vehicles do not cross the ceiling; nothing here has been played by hand. |
| 5 — The solar system | Done except the hand-flown trip (2026-11-17). **5a done:** each world has a seeded system: the home planet Cradle (fixed), its moon Pebble (fixed, now actually orbiting Cradle, 1250 blocks out, a lap every 12 minutes), the star Lantern (fixed) and two to four generated planets, some with moons, with generated names, sizes and slightly tilted, slightly oval orbits. Bodies move on fixed Kepler paths worked out from game time, so nothing is simulated or sent per tick; clients are sent the system on joining (never the world seed). Bodies do not spin (a decision, see notes): every body's axes stay lined up, so passing from one body's region to another only adds a position and a velocity, and the home planet's 20-minute orbit is its day. Each body has a region of influence (six ceilings across for a planet, three for a moon); crossing its edge hands players and entities between the bodies' space frames, with client prediction and server checks as before. Every body is drawn in the sky where it really is, each face lit by how squarely it faces the star; the game's own sun and moon are hidden. The star burns things that come close. `/oc system`; `/oc tp`, `/oc orbit` work for every body. Worked out in unit tests: Pebble is reachable from low orbit with less than one rocket's push; another planet is reachable from the edge of Cradle's region. **5b done (2026-11-17):** each face has its own time of day, set by where the star really is. The whole system is tilted against the bodies' axes (see notes), so the star rises and sets over all six faces of every body alike, climbing to about 55 degrees at noon; each face's noon comes a sixth of a year after the last, and a body's day is its planet's year (20 minutes on Cradle and Pebble, roughly 6 to 100 minutes on the generated planets). The game's own day (sky color, sunrise and sunset colors, stars, light level, mob spawning in the dark, zombies burning, villagers' routine, bees, phantoms, daylight sensors) follows the local time; the sunrise glow sits under the real star and the stars stay put against the bodies' axes. Other bodies are seen through the daylight sky's haze: a moon's dark side fades into a blue sky and its lit side looks pale, as the real Moon does by day; at night and in space they show as they are. You can only sleep when it is night on your face, and sleeping fast-forwards the whole system until the star rises over every sleeper. Rain and snow fall only on planets, not on moons or in space. In space it is always day. `/oc time` tells the local time; `/oc time skip <ticks>` and `/oc time until <sunrise\|noon\|sunset\|midnight>` move the system forward. Checked in the in-game test: noon and midnight lighting on the top face while the bottom face has noon, no sleeping at noon, sleeping at midnight skips about 6000 ticks to sunrise, rain on Cradle and not on Pebble or in space. **Not done:** `/time` and the `advance_time` game rule no longer set the time of day in the universe (the system cannot be paused); all planets share one weather cycle; moon phases still follow the world clock rather than where Pebble really is; entities in another body's region are not sent to players; the trip between bodies has not been flown by hand, and a trip to another planet takes roughly 6 to 27 minutes of coasting (worked out for the most economical route), since rockets are the only engine. |
| 6 — Rich planets and survival | In progress (2026-11-18). Split into 6a living planets, 6a.1 quick fixes, 6b surviving space, 6c.1 size and motion, 6c.2 planet surfaces v2, 6d edges done properly, 6e structures and villages, 6f performance and multiplayer (revised 2026-11-18 after play-testing, and 2026-11-19; see the Phase 6 section below). **6a done:** planets have the game's own biomes (forests, taiga, plains, swamps, savanna, desert, badlands, jungle, snowy plains and taiga, ice spikes, meadows and snowy slopes on high ground, lakes as oceans, lush and dripstone caves underground), laid out over the whole body so they run on over cube edges; a planet's climate comes from its distance to the star (inner ones hot, outer ones frozen) and its seed; moons are bare rock and gravel with frozen lakes. Each biome brings its own surface, trees, plants, springs, animals, snow and weather. Caves (big caverns and winding tunnels, some opening at the surface, lava at the bottom) and ores (coal near the top down to diamonds near the core, laid out by depth as a share of the way to the core so every planet has them), deepslate in the lower half of big planets, and patches of granite, diorite, andesite, tuff, gravel and dirt; all worked out in the body's own space, so they also carry on over edges. Distant planets are colored by their biomes. Not using the game's own terrain generator as first planned (see notes). Checked in the in-game test: stored biomes match the planet math, caves, ores, deepslate, other stone, trees and plants are present, the moon is barren. **6a.1 done (2026-11-18):** the F3 screen says where you are (on a body: which body and face and your position on that face, 0, 0 being its middle; in space: your position with Lantern at 0, 0, 0; plus local time and moon phase), and `/oc tp <body> <face> <x> <z>` takes the same face coordinates (landing on top of any tree there); the sky seen from just underground (up a shaft or through a cave mouth) is the sky again, not the planet's own colors; gravity stays the game's own up to 48 blocks under the ceiling and then fades toward orbital; the build limit is 24 blocks under the ceiling, halfway through the fade (on Cradle up to y 293 over the middle of a face), where gravity is about half normal: lighter, but a jump off the top of a tower comes back down in about a second (changed twice on 2026-11-19 after play-testing: at first gravity was fully normal up to a build limit 48 blocks under the ceiling; then the fade was started lower; in the end the build limit was raised instead); the game's moon phase (slime spawning, moon-dependent spawns) follows where the moon really is. Creative flight still hovers in space, as flying does anywhere. **6b done (2026-11-19):** a **Thruster** item (one recipe per tier, shown in the recipe book: a firework rocket of that flight duration over a stone button in a casing of six copper ingots for I, six iron for II, six gold and a blaze rod for III; it fires the way you look for as long as use is held, with no cooldown and no slowing down, adding 0.01, 0.05 or 0.075 blocks a tick every tick by tier, never past rocket speed: tier I is for getting about where there is no weight, and tier III pushes just under the home planet's gravity of 0.08, so on planets Cradle's size or bigger it gives leaps and slow descents but only climbs into space from near the build limit, while moons and small planets can be left from the ground; 30 seconds of fuel, the same for every tier, shown as a bar; thrusting upward breaks a fall; refueled by crafting it with gunpowder, 3.75 seconds each; a paper-rocket texture); **air** runs out in space and on moons exactly as underwater (the vanilla bubbles; Respiration slows it, Water Breathing and Conduit Power stop it, a turtle shell gives only its usual few seconds; out of air, you take damage); **the star's heat** rises toward Lantern and is shown on screen against what you can bear (20% bare, +30% with Fire Resistance, +5% per level of Fire Protection on armor; full protection, 130%, gets you through the surface; past your limit its fire hurts, through armor); moons have **black skies** with stars even by day; each body has its **own gravity** by size (Cradle normal, Pebble about 0.4, the biggest planets 1.5), and falls hurt in proportion; the star has a warm **glow**, and moons and planets seen from the ground at night are brighter and faintly glow by how much of their lit side faces you. Underground, an edge is only crossed once there is room on the far side to stay there, crouching or crawling if standing does not fit: digging straight down past an edge, you keep standing on the first block of the neighboring face, and when that is dug out you cross and lie in the two-block tunnel the shaft has become, instead of being lifted into the rock or flipping back and forth; crawling back out, you stand up in the shaft and drop back into the tunnel. Falling into the star no longer flings you out at thousands of blocks a second: inside any body, gravity now tapers to nothing at its center (as inside a solid ball) instead of growing without limit. Lantern's pull is still strong (about 20 blocks a tick at its surface after a fall); the slower orbits of 6c weaken it a great deal. **6c.1 milestone 1 done (2026-11-19, world size):** a Customize button for the OuterCraft world type opens a world-size slider (0.25x to 10x, default 1.5x; Cradle 64 to 2560 blocks across, 384 by default). Everything size-related scales with it: bodies, the star, orbit distances, terrain height and the width of hills, skies and build height; biomes grow with √size so big planets get more of them; ore layers stop stretching at 160 blocks so diamonds stay findable. Surface gravity and thrusters stay the same; orbit speeds, the star's pull and rocket top speed go with √size, so orbits, trips and years take √size as long. The world's height follows its size (one dimension type per size band, up to Minecraft's 4064-block limit at 10x), plots and space grow to fit, and a world that is too short for its size refuses to load with a clear message. In small worlds Pebble sits relatively farther out and fewer planets fit. Below 200 blocks under the ground planets are plain rock (only big planets in big worlds go that deep), which the game can store cheaply; even so, worlds above 4x need about 6 GB of memory (the dev client now gets 6 GB), because the game keeps every 16-block slice of every loaded chunk as its own object. Worlds made before keep their exact layout as 1x. **6c.1 milestone 2 done (2026-11-19, spinning planets and slower orbits, play-tested):** every body turns about its cube's diagonal, so days come from turning: Cradle's lasts 20 minutes at every size, other planets' 10 to 40 minutes, and each face's noon comes a sixth of a day after the last. Moons keep one face toward their planet (Pebble its top face, with Cradle hanging about 55 degrees up in its sky), so a moon's day is its month: Pebble is about four times farther out, a month of about 6 Cradle days at 1x (8 at the default size), and seen from it the star swings about 15 degrees over the month, so its days run a little unevenly. Years last 10 hours at 1x and planets sit about twice as far out, so the star pulls about 110 times more gently, and flying to another planet at rocket speed is a nearly straight line of a few minutes to about 20. The stars stay fixed in space and wheel overhead; from orbit the planet turns beneath you; going up through the ceiling carries the ground's own speed into space and back, and just under the ceiling free flight drifts as it would over a turning planet. A general star-system generator places 2 to 5 more planets with 0 to 3 moons each wherever they fit, as groundwork for Phase 7's other systems, and each body keeps its own pull. Crossing into another body's region shows a notice above the hotbar ("Entering Pebble's gravity", "Leaving Pebble's gravity for Cradle's"), and creative and spectator flight in space now follows the view (the keys used to work in the map's axes, which felt reversed under a planet). Worlds made before get a different system round the same home planet and moon. **6c.1 milestone 3 done (2026-11-19, eclipses, not yet play-tested):** Pebble now looks a little bigger than Lantern from Cradle (Lantern shrunk from 256 to 192 at 1x and Pebble grown from 48 to 64, meeting in the middle; Pebble's gravity is now half of Cradle's), so it can hide the star completely. Where Pebble's shadow falls, the day dims as the star is covered, little at first and to full night at totality, when monsters come out and stop burning; Pebble is drawn black over the star, whose glare draws in to a pale ring round it. Pebble passing through Cradle's shadow goes dark copper-red, and every body is drawn lit only by the starlight that reaches it. Pebble's orbit is tilted a little, so eclipses come in seasons: lunar ones at most full moons, and a total solar one somewhere on Cradle in about two months of every four or five, along a track about a third of a face wide, lasting about two minutes at any one place, with about 16 seconds of totality. Checked in the in-game test: right under the middle of the shadow it is as dark as midnight, monsters stop burning and the client sees night; Pebble in Cradle's shadow looks dark red. `/oc eclipse` tells the next eclipse you can see from where you stand, and `/oc eclipse until start\|peak` skips to it. Systems now ask for 4 to 7 planets besides Cradle (about 5 on average at 1.5x; the orbits there hold about 6; at 0.25x and 0.5x sometimes only 3 fit). **Not done:** structures and villages; a dedicated server cannot choose a size and always makes 1.5x worlds (a `server.properties` setting is planned in 6f); the plain rock deep inside big planets is to be made worth exploring (planned in 6d); trees right at an edge can lose a few leaves; worlds made before Phase 6 keep their old ground where chunks were already generated, so a new world is best. |

Where the real 26.3 code differed from this plan, the corrections are in
[minecraft-26.3-notes.md](minecraft-26.3-notes.md). The rest of this document is the plan as approved.

## Context

OuterCraft is a new Minecraft mod (empty project folder, nothing built yet) aiming for "Outer Wilds in Minecraft": a procedurally generated solar system of **cube** planets, moons and a sun; you can walk on all six faces with gravity changing per face; bodies are visible from anywhere; gravity extends into space so you can orbit; the universe extends in every direction.

The first question was whether this is possible at all. **It is.** No existing mod does the whole thing, but each ingredient has been proven separately, and the design below needs only techniques that shipping mods already use (in harder forms).

Decisions made with the user:

| Decision | Choice |
|---|---|
| Platform | **Fabric, Minecraft 26.3** (Java 25, unobfuscated game code, new render API that works on OpenGL and Vulkan) |
| Planet faces | **All six faces are fully working Minecraft** (water, farms, redstone, mobs, villages) |
| "Infinite Y" | **Universe in every direction via reference frames** — no cubic-chunks engine |
| Space travel (for now) | **Vanilla elytra + firework rockets** — no new items needed |

## Feasibility verdict

| Wish | Verdict | How |
|---|---|---|
| Cube planets, walk on all six sides | Possible | Six normal "Y-up" maps per planet, stitched at the cube edges |
| Gravity changes per side | Possible | You are moved into the next face's map at the edge; the camera rolls 90° |
| Strict gravity on the ground, spherical gravity in space, orbits | Possible | One gravity field: face-aligned near ground, blending to radial inverse-square above; drag-free motion in space |
| See planets/moons/sun from anywhere | Possible | Custom LOD renderer: each face is a heightmap, so a whole planet is cheap to draw |
| Bodies orbiting each other | Possible | Blocks never move. Each body has its own coordinate frame; frames move on fixed (Kepler) orbits and everything else is drawn relative to the frame you are in — the same trick Outer Wilds uses |
| Procedural solar system, and beyond | Possible | Generated from the world seed; extra star systems allocated lazily |
| Infinite Y block grid | Not needed, deliberately skipped | A planet 128–512 blocks wide fits inside vanilla's height range; "infinite in all directions" comes from frames |

Honest limits of this design:
- At a cube edge near the ground, the view rolls 90° (animated) rather than curving smoothly — inherent to cube planets.
- Water, redstone and pistons will **not** cross a cube edge at first (stretch goal).
- No building in open space at first (space stations are a stretch goal).
- Distant Horizons and shader packs (Iris) will not work in the universe dimension at first; Sodium should, and is tested from Phase 2.
- It is a large project: roughly 3–5 months of steady work to reach a flyable solar system (end of Phase 5). Phase 2 is the high-risk part.

Prior art to study (not depend on): Sable / Create Aeronautics and Valkyrien Skies 2 (block regions stored far away and drawn with a transform; extra chunk tracking), Immersive Portals (archived April 2026; seamless teleport, cross-boundary collision), Gravity Changer forks (camera rotation), Star Miner Reborn, Robin's Outer Wilds (MIT prototype, 1.20.2), WarpDrive Celestials (cube planets in the sky).

## Core architecture

**One dimension, many plots.** A world preset replaces the overworld with the *universe* dimension (custom dimension type, roughly Y −448…384). Every coordinate frame gets its own far-apart **plot** in that dimension, like Sable's sub-level plots. One dimension means one client world: moving between frames is a same-dimension position change, never a loading screen.

**Frame tree.**
```
Star system (space frame, star-centered, no blocks)
 ├─ Sun (render-only + hazard)
 └─ Planet (space frame, planet-centered, non-rotating, no blocks, radius = sphere of influence)
     ├─ 6 face frames (block plots, Y-up, fixed to the spinning planet)
     └─ Moon → same structure
```
- `FramePose(t)` = rigid transform + velocity relative to the parent, a pure function of universe time (Kepler orbit + spin). Server and client compute identical poses; nothing is simulated or synced per tick.
- **Face frame**: a plot whose local Y is "up" for that face. Sea-level datum is Y 63 on every face of every body; planet center sits at Y = 64 − R (R = half-width). Vanilla logic runs unmodified inside it.
- **Ownership rule**: in planet coordinates, a block cell belongs to the face whose axis has the largest absolute coordinate (fixed tie-break). So each face owns a pyramid: narrowing to the core below ground, flaring above. Cells a face does not own are permanently air in its map. An indestructible core hides the pyramid tips (to become a hollow core with no gravity, dug through, in 6d).
- **Shell**: face frames cover a cube of half-size R + C (C ≈ 256, the "ceiling"). Outside it you are in the planet's space frame. Build limit sits below C, so space frames never need block collision.

**Handoff.** When an entity's position leaves its frame's region (crosses a 45° face boundary, the ceiling, or a sphere of influence), it is moved to the matching position in the new frame with position, velocity and facing transformed. For the local player this is client-predicted (client applies it instantly, tells the server, server validates) so there is no rubber-band. Hysteresis prevents flapping.

**Seeing other frames.** Server: each player's chunk tracking becomes vanilla view ∪ chunk sets of nearby foreign frames (adjacent faces near an edge; the face below when low in space). Client: map-backed chunk storage so those chunks are kept. A `FrameRenderer` meshes them with vanilla's own section compiler and draws them with the frame-to-frame transform; vanilla/Sodium keeps drawing the frame you are in. Farther away, LOD takes over.

**LOD.** Per face, a height + color atlas (2R × 2R texels) generated client-side from the synced system spec, later patched with server diffs for player edits. Drawn as heightfield meshes at distance-based resolution in the sky pass with its own far plane; a distant body collapses to a 6-quad textured cube.

**Gravity field** (one function of position in planet coordinates):
- altitude below A1: straight down the face, vanilla strength → pure vanilla physics, nothing patched;
- A1…C: direction blends from face-normal to radial, strength blends to the orbital value, air drag fades out, camera "up" blends the same way (so high-altitude face crossings have no visible roll);
- space frame: radial inverse-square, no drag. Strength is tuned so low-orbit speed is ~20 blocks/s — reachable with firework rockets (~34 blocks/s).

**Per-position environment.** Day/night comes from the real sun direction against each face's normal, so sky-darkness, time-of-day, weather and sleep checks get per-plot overrides (26.x environment attributes where positional, mixins otherwise).

## Project layout

```
build.gradle, gradle.properties, settings.gradle      Loom 1.17, MC 26.3, Fabric API, Java 25 toolchain
src/main/java/dev/outercraft/
  math/        CubeFace, FaceTransform, RigidTransform, Kepler            (pure, unit-tested)
  universe/    Frame, FrameId, FrameTree, FramePose, Ephemeris,
               PlotAllocator, PlotMap, SolarSystemSpec, SystemGenerator, UniverseState (SavedData)
  worldgen/    UniverseChunkGenerator, PlanetTerrain, RegionMask, UniverseBiomeSource
  handoff/     RegionRules, HandoffService, Depenetration
  tracking/    CompositeTrackingView, ForeignViewManager
  physics/     GravityField, SpaceMovement, CrossFrameCollision
  net/         payloads: system spec sync, handoff, LOD diffs
  command/     /oc tp | where | frames | orbit
  mixin/       thin hooks only; logic lives in the packages above
src/client/java/dev/outercraft/client/
  render/      FrameRenderer, ForeignSectionMesher, LodAtlas, LodRenderer, SkyRenderer, pipelines
  view/        PlayerOrientation (camera up, roll animation, input mapping)
  handoff/     ClientHandoff (prediction, render handover)
src/main/resources/data/outercraft/      dimension_type, world_preset, worldgen
src/client/resources/assets/outercraft/shaders/
src/test/, src/gametest/                 JUnit math tests; server + client (screenshot) GameTests
```

Expected mixin targets (Mojang names as of 1.21.x–26.2; **confirm each against 26.3 sources in Phase 0**): `ChunkMap` (tracking view, `isChunkTracked`, view distance), `ClientChunkCache` (storage), `ServerGamePacketListenerImpl` (move/reach checks), `Entity` / `LivingEntity` (`applyGravity`, `travel`, `checkBelowWorld`, `collide`), `Camera` / `GameRenderer` (orientation, pick), `LevelRenderer` (sky and terrain passes), `WorldGenRegion` / `Level.setBlock` (ownership guard), `FlowingFluid` (edge barrier), sky-darken / time lookups.

## Roadmap

Each phase ends in something playable. Minecraft stays pinned to 26.3 until Phase 5 is done.

### Phase 0 — Bootstrap (1–2 days)
- `git init`; Fabric skeleton with split client/main source sets; Gradle toolchain pointed at the JDK 25 already in `~/.jdks/ms-25.0.4.1` (PATH has Java 21, which is too old).
- JUnit, server GameTest, client GameTest that saves a screenshot.
- Generate game sources; write a short notes file confirming the classes named above and the 26.3 render hooks (frame-graph passes, `RenderPipeline`, section compiler output).
- **Done when:** `gradlew build` passes, `runClient` loads the mod, the client GameTest writes a screenshot.

### Phase 1 — Universe dimension and one planet as six maps (1–2 weeks)
- `math/` and `universe/` core with a hard-coded one-planet spec; plot allocation persisted in `UniverseState`.
- World preset, dimension type, `UniverseChunkGenerator` with simple heightmap terrain sampled in planet space (so faces agree at edges), terrain fading to flat at edges, region mask, core.
- `/oc tp <body> <face>`, `/oc where`, F3 lines showing body / face / local coordinates.
- **Done when:** you can teleport to all six faces; each is a square island with a pyramid underside; unit tests prove every cell near an edge is owned by exactly one face and edge heights match.

### Phase 2 — Seams: see across, walk across (3–5 weeks, highest risk)
- 2a. Server composite tracking + chunk tickets for foreign frames; client map-backed chunk storage.
- 2b. `FrameRenderer`: mesh foreign sections via vanilla's compiler, draw with transform, frustum cull. Spike this first; fallback is a simple own mesher.
- 2c. Handoff: client-predicted for the player with camera-roll animation and depenetration; server-side for mobs, items and other entities.
- 2d. Render handover (keep drawing the new frame until vanilla has built it), entities and block entities in foreign frames, entity tracking across frames. Test with Sodium installed.
- **Done when:** you can walk off an edge, the world rolls, and you can lap the whole cube; mobs and items cross edges; two players on different faces see each other.

### Phase 3 — Seam polish (2–3 weeks)
- Cross-frame collision (90° rotations keep boxes axis-aligned); raycast, break and place across a seam with reach checks; ownership guard on all block writes; fluid barrier at edges; sound and particle positions transformed.
- **Done when:** you can build a bridge around an edge, never get stuck in a block on handoff, and edit the adjacent face from across the seam.

### Phase 4 — Space, gravity, orbit (2–4 weeks)
- Planet space plots; ceiling handoff; void-damage and movement-speed guards; minimal view distance while in space.
- `GravityField`, drag fade, `PlayerOrientation` (blended camera up, input mapping, player model).
- Elytra in space: ballistic (no lift or drag), rockets thrust along look direction, tunable speed cap.
- LOD v1 (client-generated atlases, heightfield renderer), custom starfield sky, vanilla sky/fog/clouds off.
- **Done when:** you rocket off the surface, see the whole cube, hold a stable orbit, and land on another face. Automated test: a scripted orbit keeps its radius within tolerance for 20 laps.

### Phase 5 — The solar system (3–4 weeks)
- Seeded `SystemGenerator` (star, planets, moons, sizes, orbits, spin); `Ephemeris`; sphere-of-influence handoffs with velocity transforms.
- All bodies drawn at all ranges (textured cube → heightfield → real chunks); sun with glow; sunlight direction drives per-face day/night; per-plot time, weather and sleep.
- **Done when:** you fly from the home planet to its moon and to another planet using only elytra and rockets, bodies visibly move in the sky, and each face's day/night follows the actual sun.

### Phase 6 — Rich planets and survival (ongoing)
- Planet archetypes through vanilla's noise pipeline with planet-space density functions: real biomes, caves, ores, structures and villages on every face.
- Per-body gravity strength (vanilla gravity attribute), airless moons, LOD diffs for player-built terrain, disk caching, performance pass, multiplayer hardening.

**Revised split (2026-11-18, after play-testing 6a).** Decisions taken with the project owner: bodies about 1.5x bigger, replaced on 2026-11-19 by a world-size slider on the world-creation screen (0.25x to 10x of today's sizes, default 1.5x; it scales every size and distance, while day length and surface gravity stay the same, and orbits, trips and years take about √size as long, as real physics gives when surface gravity stays the same; 10x is close to the limit set by Minecraft's 4064-block world height); days from planets spinning (20-minute days, years of about 10 hours at 1x, moons tidally locked); space survival before the planet rework; the Nether inside Lantern is entered by flying in with enough fire protection.

| Sub-phase | Contents | World |
|---|---|---|
| 6a | Living planets: biomes, caves, ores, trees and plants, barren moons (done) | |
| 6a.1 | Quick fixes: coordinates that mean something (F3 shows body, face, face-local position and height; in space, position relative to Lantern); the sky no longer turns planet-colored from just underground; full gravity everywhere you can build (the build limit drops to 48 blocks under the ceiling, where the fade to orbital gravity now starts); the game's moon phase follows where the moon really is (done) | current |
| 6b | Surviving space: a Thruster item (a recipe per tier: rocket, stone button and a copper, iron or gold-and-blaze casing; fuel bar; fires along your look while use is held; tier I for weightless places, tier III just short of lifting you off a planet like Cradle); oxygen from the vanilla air bar in space and on airless moons (Respiration slows it, Water Breathing and Conduit Power stop it); star heat that rises toward Lantern (Fire Resistance and Fire Protection let you closer, full protection through the surface); airless moons with black skies; gravity strength per body (done) | current |
| 6c.1 | Size and motion: a world-size slider (a Customize button for the OuterCraft world type; 0.25x to 10x, default 1.5x, so Cradle 384 across by default; saved with the world) scaling bodies, the star, orbit distances, regions of influence, ceilings and biome patch size, with plot size and dimension height chosen to fit; surface gravity, day length and thrusters unchanged; orbits, trips and years about √size as long; planets spin about the cube diagonal for their days, orbits about 30 times slower, moons tidally locked; eclipses | new world |
| 6c.2 | Planet surfaces v2: ground height measured from the planet's center so mountains and valleys run over edges; ridged mountains, ocean basins, high-altitude biomes, craters on moons; clouds as a shell around each planet with air, the same shape as the planet, turning with it and bending over its edges instead of the game's endless flat layer, and seen as a see-through layer from space | new world |
| 6d | Edges done properly: cells exactly on a boundary kept in both faces' maps and kept in step (sneaking, snow, mob paths, placing against them); a hollow core with no gravity in place of the solid one, so a planet can be dug straight through: gravity fades to nothing toward the center, you float through the small chamber where all six faces meet and come out heading up the far side, with the far side's tunnel drawn as seen through it; an End portal frame (a few eyes already in, as in a stronghold) floating in Pebble's core, the way to the End since strongholds do not generate here, with Eyes of Ender flying toward it from anywhere in the system; the deep layers of big planets made worth exploring instead of solid rock (since 6c.1 they are plain rock below 200 blocks under the ground, which only big planets in big worlds reach; ideas: huge deep caverns, a layer with its own blocks and features, richer ore toward the core), kept cheap enough that big worlds still fit in memory, so it may land with the memory work of 6f (crouching or crawling when standing does not fit after a crossing was brought forward into 6b) | new world |
| 6e | Structures and villages fitted to a face | |
| 6f | Distant planets showing builds, caching, performance (including making the deep chunks of big worlds quickly, and big worlds' memory: not saving empty sky sub-chunks, fewer objects per sub-chunk, a smaller server view in very tall worlds), multiplayer (including a world-size setting for dedicated servers in `server.properties`, since the slider is only on the world-creation screen and a server always makes 1.5x worlds until then) | |

**Option noted for later (2026-11-19): tighter orbits.** Not planned for now: the current month, and the eclipses that come with it, were preferred. Things look bigger in the sky in proportion as they are closer. Bringing every distance in to 60% (Cradle's orbit, Pebble's, and the range other planets orbit in: `GravityField.HOME_ORBIT_RADIUS`, `SystemGenerator.PEBBLE_DISTANCE`, `INNERMOST`, `OUTERMOST`) while keeping the year (the star then pulls more gently, and every planet's year stays exactly the same) was measured at 1.5x over 300 worlds:

| | Now | 60% | 50% |
|---|---|---|---|
| Lantern / Pebble across, seen from Cradle | 1.5° / 2.0° | 2.5° / 3.4° | 3.0° / 4.1° |
| Pebble's month | 8 days (2.7 h) | 3.4 days (67 min) | 2.5 days (50 min) |
| Trip to Pebble at rocket speed | 1.7 min | 0.9 min | 0.8 min |
| Trips to other planets at their nearest | 2.7–14 min (7 on average) | 1.8–8.6 (4.5) | 1.7–7.1 (3.8) |
| Other planets per world | 3.4 | 3.2 | 3.0 |
| Months with a total solar eclipse somewhere on Cradle | 2 a year | every month | every month |
| Longest eclipse at one place / totality | 101 s / 12 s | 66 s / 9 s | 63 s / 7 s |

Pebble's tilt (0.05 radians) would then need doubling or so to keep eclipses to seasons. Surface gravity, days, sizes, rockets and thrusters would not change; a few unit tests have numbers tuned to the layout, and it needs a new world.

### Phase 7 — Stretch
More star systems and warp travel; space stations (block frames in orbit); a pilotable ship; block-built ships; Iris support; water/redstone across edges; Outer Wilds-style set pieces and hazards, among them: a hollow Lantern with a Nether floor and a Nether ceiling turning opposite ways inside, entered by diving through the surface with full fire protection; the End's outer islands orbiting the central island.

## Main risks

| Risk | Mitigation |
|---|---|
| 26.3 render API details differ from what I know (my knowledge predates 26.3; Vulkan transition ongoing) | Phase 0 notes + Phase 2b spike before committing; all drawing goes through the game's render abstraction, never raw OpenGL |
| Client-predicted handoff desyncs | Server validation with tolerance; fall back to a server-driven teleport (small hitch) |
| Quarterly Minecraft releases break mixins | Stay on 26.3 until Phase 5; keep mixins thin |
| Mesh cost near corners (three faces in view) | Cap the foreign real-chunk radius; LOD beyond |
| Per-position time/weather inside one dimension | Explicit, tested override list |
| Other mods assume one continuous world (minimaps, Distant Horizons) | Document as unsupported in the universe dimension |

## Verification

- **Unit tests (JUnit):** face transforms round-trip; ownership partitions space exactly; Kepler positions; frame-to-frame transforms compose to identity around a loop.
- **Server GameTests:** an entity pushed over an edge arrives in the right frame with rotated velocity; a scripted orbit stays stable; block writes outside a face's region are rejected.
- **Client GameTests:** scripted teleports and screenshots at an edge, in low orbit, and from deep space, reviewed after each phase.
- **Manual playtest per phase** against that phase's "Done when" line, once in vanilla Fabric and once with Sodium.
- `/oc frames` debug overlay (frame boundaries, current frame, gravity vector) for diagnosing anything that looks wrong.
