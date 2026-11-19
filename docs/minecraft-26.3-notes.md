# Minecraft 26.3 notes for OuterCraft

What was checked against the real 26.3 code (decompiled with `gradlew genSources`) before building on
it. The build plan was written from knowledge that predates 26.3, so anything it names is listed here
as confirmed or corrected.

## Toolchain (from the official Fabric example mod, 26.3 branch)

| Thing | Version |
|---|---|
| Minecraft | 26.3 (unobfuscated: code uses Mojang's own names, no mappings step) |
| Fabric Loader | 0.20.1 |
| Fabric API | 0.165.2+26.3 |
| Fabric Loom | 1.19-SNAPSHOT (resolved 1.19.4) — plugin id is now `net.fabricmc.fabric-loom` |
| Gradle | 9.8.2 (wrapper) |
| Java | 25. Gradle finds a JDK 25 by itself via `gradle/gradle-daemon-jvm.properties` |

Dependencies use plain `implementation` (not `modImplementation`), because nothing is remapped any more.

## Commands

| Command | What it does |
|---|---|
| `gradlew build` | Compiles and runs the unit tests (`src/test`) |
| `gradlew runClient` | Starts the game with the mod |
| `gradlew runClientGameTest` | Starts a real client, runs `src/gametest`, saves screenshots to `build/run/clientGameTest/screenshots` |
| `gradlew genSources` | Decompiles the game so the IDE can show its source |

Headless server GameTests (`gradlew runGameTest`) are switched off in `build.gradle`: they need the
Minecraft server EULA accepted with `eula = true`, which is the project owner's decision.

The test client used the **OpenGL** backend by default. Vulkan is selectable in 26.3 but not the default.

## Corrections to the plan

- **Chunk generator API changed.** `ChunkGenerator` no longer has `fillFromNoise` / `buildSurface` /
  `applyCarvers`. There is one terrain step, `buildTerrain(...)`, returning a `CompletableFuture`.
  Heightmaps are primed by the game afterwards. `applyBiomeDecoration`, `createStructures` and
  `createState` are ordinary overridable methods.
- **World spawn needs no mixin.** The game asks the generator: `getOrigin(RandomState)` gives the chunk
  to search around and `getSpawnHeight(...)` a fallback height. `UniverseChunkGenerator` overrides both.
- **`ResourceLocation` is now `Identifier`**; `ChunkPos` is a record (`x()`, `z()`).
- **Loom is 1.19**, not 1.17 as the plan guessed.

## Hooks the plan relies on — all confirmed present

Server / common (`net.minecraft...`):

| Plan item | 26.3 location |
|---|---|
| Per-player chunk tracking | `server.level.ChunkMap`: `isChunkTracked`, `updateChunkTracking`, `markChunkPendingToSend`, `dropChunk`, `getPlayerViewDistance`; `ChunkTrackingView` (interface + `Positioned` record, `difference(...)`) |
| Movement speed check | `server.network.ServerGamePacketListenerImpl.handleMovePlayer`, `shouldCheckPlayerMovement` ("moved too quickly") |
| Gravity | `world.entity.Entity.getGravity` / `applyGravity`; `LivingEntity.getEffectiveGravity` |
| Movement | `LivingEntity.travel` → `travelInAir` / `travelFallFlying` → `updateFallFlyingMovement` |
| Void damage | `Entity.checkBelowWorld` / `onBelowWorld` |
| Collision | `Entity.collide(Vec3)` (private) |
| Rocket boost | `world.entity.projectile.FireworkRocketEntity` (adds velocity along `getLookAngle()` while `isFallFlying()`) |
| Block writes | `world.level.chunk.ChunkAccess.setBlockState(pos, state, flags)`, implemented by `ProtoChunk` (world generation) and `LevelChunk` (gameplay) |
| Dimension settings | `world.level.dimension.DimensionType` now carries environment attributes, timelines and a default world clock |

Client:

| Plan item | 26.3 location |
|---|---|
| Client chunk storage | `client.multiplayer.ClientChunkCache` (+ inner `Storage`, `inRange`, `replaceWithPacketData`, `drop`, `updateViewCenter`) |
| Frame structure | `client.renderer.LevelRenderer` builds a `com.mojang.blaze3d.framegraph.FrameGraphBuilder` with passes named `clear`, `sky`, `main`, ... |
| Terrain draw | `LevelRenderer.prepareChunkRenders(Matrix4fc modelView, ...)` → `chunk.ChunkSectionsToRender` |
| Meshing | `client.renderer.chunk.SectionCompiler.compile(...)` → `Results.renderedLayers` (`Map<ChunkSectionLayer, MeshData>`), plus `RenderSectionRegion`, `SectionRenderDispatcher` |
| Camera | `client.Camera` (`update`, `extractRenderState`, `rotation()`) |
| Fabric render events | `net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents`, `LevelExtractionEvents`, `LevelTerrainRenderContext`; `FabricRenderPipeline` |

Not yet read in detail (do this at the start of the phase that needs it): how the `sky` and `main`
passes can be extended, how `MeshData` is uploaded and drawn with a custom transform, and whether
environment attributes can be overridden per position.

## Phase 3 hooks (seam polish) — confirmed in 26.3

- Crosshair target: `Minecraft.pick` → `LocalPlayer.raycastHitResult(float, Entity)`; one return-value hook covers it.
- Reach: every server-side block reach check (break, use, pick-block, containers staying open) goes through `Player.isWithinBlockInteractionRange(BlockPos, double)`.
- Use/place: server `ServerPlayerGameMode.useItemOn`, client `MultiPlayerGameMode.performUseItemOn` (private). `InteractionResult.consumesAction()` is true only for `Success`.
- Block writes: `Level.setBlock(BlockPos, BlockState, int, int)` and `WorldGenRegion.setBlock(...)` (same signature).
- Fluids: `FlowingFluid.canMaybePassThrough(...)` (private) gates both spreading sideways and flowing down.
- Selection outline: `LevelRenderer.submitBlockOutline(PoseStack, SubmitNodeCollector, LevelRenderState)`, positioned by one `PoseStack.translate(DDD)`.
- Sounds/effects to nearby players: `PlayerList.broadcast(Player, x, y, z, range, dimension, packet)`; particles: `ServerLevel.sendParticles(ServerPlayer, boolean, x, y, z, Packet)`.
- Client: every particle passes `ParticleEngine.add(Particle)`; every sound's position is built by the single `new Vec3` in `SoundEngine.play(SoundInstance)`.
- A face's territory leans out past its square above ground, so blocks built near an edge can sit in chunks outside the square (`ForeignViews.OVERHANG`).

## Phase 4 hooks (space, gravity, drawing bodies) — confirmed in 26.3

- Movement of mobs and the local player: `LivingEntity.travel(Vec3)` (players reach it through `Player.travel`'s `super` call). The server does not run it for players; the client does.
- Gravity of non-living entities: `Entity.applyGravity()` (`AbstractMinecart` overrides it).
- Rocket boost: the one `LivingEntity.setDeltaMovement(Vec3)` call in `FireworkRocketEntity.tick`. A rocket's life is `10 * (1 + flight_duration) + 0..11` ticks, so a basic one burns 20 to 31 ticks.
- Elytra wear: the `ItemStack.hurtAndBreak` call in `LivingEntity.updateFallFlying`.
- "Kicked for floating": `clientIsFloating` in `ServerGamePacketListenerImpl`, checked in `tickPlayer`.
- Entities may be at any height: the space plots sit around y = 196608, far above the build limit, which avoids the void and gives full sky light. Players always tick, loaded chunk or not.
- Sky: the frame graph runs clear, then sky, then main. `SkyRenderer.render(GpuBufferSlice, SkyRenderState)` opens its own `RenderPass` on the main target; a second pass can be opened after it. The model-view matrix there is the camera's rotation only.
- Depth runs backwards (0 is far, compare `GREATER_THAN_OR_EQUAL`); `CommandEncoder.clearDepthTexture(texture, 0.0)` wipes it.
- Custom pipelines: `RenderPipeline.builder(...)...build()` then `RenderPipelines.register` (public through Fabric's access wideners); must happen before the first shader load, so from the client initialiser. `core/position_color` needs only the PROJECTION and DYNAMIC_TRANSFORMS bind groups and applies no fog.
- Fog: `FogRenderer.setupFog` returns a `FogData`; `renderDistanceStart/End` are the wall at the edge of loaded chunks (`Float.MAX_VALUE` disables it). Atmospheric haze comes from the `visual/fog_start_distance` / `fog_end_distance` attributes (defaults 0 and 1024). `computeFogColor` also sets the colour the frame is cleared with. No `visual/cloud_height` attribute means no clouds.
- Fabric networking: `PayloadTypeRegistry.clientboundPlay()`, `ServerPlayConnectionEvents.JOIN`.
- The client game test appears to run with a small effective render distance (roughly 5 to 6 chunks, judged from screenshots, not measured), whatever `options.txt` says.

## Phase 4c hooks (camera "up") — confirmed in 26.3

- Camera orientation: `Camera.setRotation(float, float)` builds `rotation` with `rotationYXZ(pi - yaw, -pitch, 0)` and derives `forwards`, `up`, `left` from it; pre-multiplying `rotation` at its tail and re-deriving the three vectors tilts everything drawn.
- Camera position: `Camera.alignWithEntity(float)` calls `setPosition(DDD)` with the eye height already added to y (`Mth.lerp(partialTicks, eyeHeightOld, eyeHeight)`).
- View direction: `Entity.getViewVector(float)` (final; used by the crosshair pick) and `Entity.getLookAngle()` (used by the rocket boost). The server works some directions out from yaw and pitch directly (`Projectile.shootFromRotation`), which these do not reach.
- A quaternion and its negative are the same rotation: a tilt carried all the way round an orbit can come back as "minus identity", so angles read out of it must be wrapped.

## Phase 5 decisions and hooks

- **No spin.** The plan had bodies spinning. They do not: a spinning body would make its face maps a rotating frame, which needs extra forces in the blend zone and turns every handoff into a time-dependent rotation. Without spin, all frames share axes and a non-spinning planet still has day and night, from its orbit (one day per year). Spin can be added later on top of this.
- **Regions of influence** are set from each body's size (six ceilings for a planet, three for a moon), not from the usual sphere-of-influence formula. With a 20-minute year that formula gives the home planet barely 1200 blocks, too little to fit a moon; ignoring the star a little further out is invisible in play.
- Universe time is `Level.getGameTime()` (on the client, `ClientLevel` keeps its own copy, synced by the server). `/time set` does not change it. (Since Phase 5b: plus a saved offset that sleeping adds to; see `UniverseClock` below.)
- Universe on the client: `Universe.layout()` returns whatever was last set by `Universe.setCurrent`: the server sets it when the world loads (`UniverseChunkGenerator.createState`), a client when the `outercraft:universe` payload arrives.
- Hiding the game's sun and moon: `SkyRenderState.rainBrightness` is their opacity; 0 hides both and leaves the stars.
- `core/position_color` multiplies by `ColorModulator`, so one mesh can be drawn in parts with different brightness by writing a new `DynamicTransforms` slice per part and passing a vertex offset to `drawIndexed`.
- Setting fire and damage: `Entity.igniteForTicks(int)`, `hurtServer(ServerLevel, DamageSource, float)`, `level.damageSources().lava()`.
- In a space plot only chunks near a player are simulated, so something moving fast away from every player (like a burning pig falling into the star) stops being updated part-way.

## Building neighbouring faces into the game's own terrain (performance work, 2026-11-16)

The first seam renderer replayed every vertex of every neighbouring-face section from the CPU each frame, with no culling. It cost about 5 ms a frame near an edge and was always active on a small moon. It was replaced by building those blocks into the game's own section meshes:

- `RenderRegionCache.createRegion(ClientLevel, long)` (render thread) makes the per-section block snapshot (`RenderSectionRegion`, the section plus one section all round, as `SectionCopy`s). A mixin attaches extra copies of the neighbouring faces' sections that map onto it. Sections map onto whole sections because every plot origin is a multiple of 16.
- `RenderSectionRegion.getBlockState` / `getFluidState` / `getBlockEntity`, and an added override of `BlockAndLightGetter.getBrightness(LightLayer, BlockPos)`, answer for any cell from the face that owns it. All light goes through `getBrightness` (`LightCoordsUtil.BrightnessGetter.DEFAULT`).
- `SectionCompiler.compile` calls `region.getBlockState(pos)` once per cell; wrapping that call lets other faces' cells be built by the mod, turned into place, and reported as air to the game. `BlockQuadOutput.put(x, y, z, quad, instance)` receives section-relative offsets, so turned quads can be placed freely; `QuadInstance` (per-vertex light and colour) is computed before the quad is output, so turning the quad afterwards keeps the lighting of the face's own frame.
- `BakedQuad` is a record of four `Vector3fc` corners, packed UVs, a direction and `MaterialInfo`; `MaterialInfo.shadeDirectionOverride` sets which way a quad is shaded.
- **Fabric API's Indigo renderer replaces `ModelBlockRenderer.tesselateBlock` for normal terrain**, so hooks inside `ModelBlockRenderer` only see blocks the mod tesselates itself. Blocks that need such a hook (blocks on an edge) are built by the mod through the game's own `ModelBlockRenderer`.
- The client notes all-air sections (`ClientChunkCache.Storage.markSectionEmpty`), and `SectionOcclusionGraph` then never builds or draws them. Sections that are empty in their own map but hold another face's blocks have to be reported as not empty, both when their chunk arrives and when the neighbouring face's chunk arrives later.
- Chunk arrival and light arrival mark sections dirty through `LevelExtractor.setSectionDirty(IIIZ)`; passing each mark on to the sections that show the same cells in other faces' maps keeps everything up to date.
- After a crossing the camera has moved thousands of blocks, and the game rebuilds and uploads the whole view at once. At render distance 12 that costs two frames of 50 to 120 ms on the test machine, almost all of it spent waiting on the graphics card (`glClientWaitSync`, staging-buffer uploads). It is the same work as a vanilla teleport, made bigger by this dimension being 52 sections tall.
- Game tests: the game drops to 30 frames a second when nobody has touched the keyboard (`options.inactivityFpsLimit`, AFK), so frame-time measurements must set it to `MINIMIZED`. `waitForChunksRender()` can take minutes at render distance 12.
- Java Flight Recorder works on the test client (`-XX:StartFlightRecording=filename=...`, the path relative to `build/run/clientGameTest`). The render thread shows up as "main" in it.

## Phase 5b: a time of day for each face (2026-11-17)

- **Decision: the system is tilted.** With every orbit level (in the x-z plane) and bodies not spinning, the star would circle the horizon of every top and bottom face for ever. The whole system's plane is instead tilted so that its "up" is the cube diagonal (1, 1, 1) (`universe/Ecliptic`): on every face of every body the star rises, climbs to about 55 degrees and sets, with day and night each half of the body's year. Each face's noon comes a sixth of a year after the previous face's. Orbits are still worked out level and then turned, so the orbital elements keep their usual meaning.
- **Universe time** is now `UniverseClock.time(level)`: the game's tick counter plus however far the system has been fast-forwarded (by sleeping, or `/oc time skip|until`). Saved as `data/outercraft/universe_clock.dat`, sent to clients on joining and on every change (`outercraft:universe_clock`). The world clock (`/time`) no longer sets the time of day in the universe.
- Everything the game ties to the time of day is an **environment attribute**, built per level in `EnvironmentAttributeSystem`: constant layers (dimension), positional layers (biomes), then the private static `addDynamicLayers(Builder, Level)`, which adds one time-based layer per timeline track (sampled at the world clock) and the weather layers. In the universe that method is replaced: daily timelines (`#minecraft:in_overworld`: `day`, `villager_schedule`) become **positional** layers that sample the same keyframe tracks (`Timeline.tracks`, private, opened in the class tweaker; `KeyframeTrack.bakeSampler(...).sample(long)`) at the local time of day of the position asked about; the moon-phase and early-game timelines still follow the world clock. Weather layers are applied only where there is weather.
- Positional layers are skipped by `getDimensionValue`. Only two attributes are read that way: `FAST_LAVA` and `SKY_LIGHT_LEVEL`, the latter in `Level.updateSkyBrightness()`, which sets the one level-wide `skyDarken`. That number is behind `isBrightOutside()` / `isDarkOutside()` (many AI goals, `BedRule.WHEN_DARK`), `getSkyDarken()` (phantoms, daylight sensors) and `LevelReader.getMaxLocalRawBrightness(pos)` (monster spawning). In the universe it is measured at a place: the position passed in where there is one (`getMaxLocalRawBrightness` gets an override in `Level`), otherwise a context set while the server ticks an entity (`ServerLevel.tickNonPassenger`), puts a player to bed (`ServerPlayer.startSleepInBed`) or updates a daylight sensor; the level-wide fallback is measured at the camera on a client and the middle of the home planet's top face on a server. Phantoms are checked per player.
- **Sleeping:** `ServerLevel.tick` calls `ServerClockManager.moveToTimeMarker(defaultClock, WAKE_UP_FROM_SLEEP)` when enough players sleep, only with the `advance_time` game rule on. In the universe it also fast-forwards the system until the star has risen over every sleeper's face. Players are woken during their own tick if `BedRule.canSleep` fails, which now reads their own face's sky.
- **Weather:** `Level.precipitationAt(pos)` (and so `isRainingAt`: lightning, wet mobs, cauldrons) answers "none" off planets; `ServerLevel.tickPrecipitation` checks `isRaining()` directly before settling snow, so that is wrapped too. Clients see no rain while the camera is on a moon or in space (`Level.getRainLevel` on the client). All planets share the world's one weather cycle.
- **Sky:** `SkyRenderer.renderSunMoonAndStars` turns the star field by `STAR_ANGLE` about x; in the universe it is turned by the face's own rotation instead, so the stars stay put against the bodies' axes. `renderSunriseAndSunset` draws the glow towards -x when `sin(sunAngle) >= 0` (+x otherwise); it is turned to sit under the real star. `AtmosphericFogEnvironment.getBaseColor` tints the haze at sunrise and sunset when looking along +-x; it now uses the star's direction.
- `SavedDataType(id, constructor, codec, DataFixTypes)`: the data-fix type must not be null (`SavedDataStorage.readTagFromDisk` calls `type.update`). Mods have none of their own; `SAVED_DATA_COMMAND_STORAGE` has no fixes that touch other data.
- **Bodies seen through the air.** Distant bodies are drawn with the mod's own shader (`assets/outercraft/shaders/core/distant_body`), a copy of `core/position_color` that adds the daylight haze: colour = body + haze x (1 - body). The haze colour is passed per draw in `DynamicTransforms.ModelOffset` (`DynamicGpuData.writeTransform(modelView, colorModulator, modelOffset, textureMatrix)`), which nothing else in this pipeline uses. It is the sky colour overhead (`SkyRenderState.skyColor`, after the fade towards space) blended towards the fog colour (`FogRenderer.computeFogColor`) near the horizon; black at night and in space. The body the camera is at gets none, since its loaded terrain is not hazed either. Mod shaders load from any namespace; `#include <minecraft:...>` works from them.

## Phase 6a: living planets (2026-11-18)

- **Correction to the plan.** The plan said to build planets "through vanilla's noise pipeline with planet-space density functions". Not done: the game's terrain shapes are made for one endless world (mountains taller than a whole planet face is wide), and its noises are seeded from the world seed, which clients never get, so a client could not draw a far-away planet the same as its real ground. Instead the ground keeps OuterCraft's own heightfield, and biomes, caves and ores are worked out by OuterCraft's own maths in each body's 3D space (`worldgen/PlanetClimate`, `PlanetUnderground`), so they continue over cube edges and clients can colour distant planets by biome. Everything that lives in a biome (trees, plants, springs, animals, weather, grass and water colours, snow on cold ground) is the game's own.
- **Biome source:** `BiomeSource` needs `codec()`, `collectPossibleBiomes()` and `createResolver(Climate.Sampler)` returning a `BiomeResolver` (quart coordinates). `RegistryOps.retrieveGetter(Registries.BIOME)` gives a codec field that fetches the biome registry when the world loads and writes nothing, so neither the generator nor the biome source stores any biome in the save. Worlds made before Phase 6 still load (their old `"biome"` field is ignored), but chunks already generated keep their old ground.
- **Decoration:** `ChunkGenerator.applyBiomeDecoration` (now used, no longer switched off) runs each biome's placed features step by step through `FeaturePlacer.placeWithBiomeCheck`. The `UNDERGROUND_ORES` step is skipped for the universe (its ores sit at fixed world heights: with the dimension's bottom at y -448, "above bottom" diamonds would never reach a normal planet); planets get their own ores instead, laid out by depth as a share of the way to the core. Features that reach into cells a face does not own are cut off by the ownership guard, so trees right at an edge can lose a few leaves.
- **Deepslate** follows the game's rule (below y 0, blended over y 0 to 8). Every face's ground is at y 64, so the home planet (half-width 128, centre at y -64) has deepslate in its lower half and the small moon (centre at y 16) none.
- `ChunkGenerator.spawnOriginalMobs` is abstract; the universe now spawns each biome's animals with new land, as `NoiseBasedChunkGenerator` does.
- Coloured terracotta is `Blocks.DYED_TERRACOTTA.pick(DyeColor)` in 26.3 (no `ORANGE_TERRACOTTA` fields).
- A new chunk is all plain air; caves must be written as `CAVE_AIR` explicitly (`state.isAir()` is true for both).
- Moons use OuterCraft's own `outercraft:barren` biome (no features, no mobs, no rain); their lakes are ice for now.

## Phase 6a.1: quick fixes (2026-11-18)

- **F3 lines** come from a registry, `DebugScreenEntries` (`register(Identifier, DebugScreenEntry)` is public), and the player picks which entries show. Rather than add an entry the player would have to switch on, the mod appends its own group of lines inside the game's position entry (`DebugEntryPosition.display` → `DebugScreenDisplayer.addToGroup`), so they show whenever the XYZ lines do. In tests, F3 is toggled with `Minecraft.debugEntries.toggleDebugOverlay()` (a simulated F3 key press does not do it).
- **Distant bodies are back-face culled.** Their tiles are wound counter-clockwise seen from outside. Without culling, the body you stand on, drawn in the sky pass, was seen from inside through any gap when the camera was a little underground, painting the sky in the planet's colours.
- **Build limit and gravity fade.** Orbital gravity is far weaker than the game's (about 1/30 at Cradle's old build limit), so the fade from one to the other used to run from just clear of the cube's corners up to the ceiling, which left the top of the build height in near-orbital gravity. The fade now runs only over the last 48 blocks below the ceiling, and that is where building stops: wherever a block can be, gravity is the game's own. The ceiling itself has not moved.
- **Moon phases.** The game's moon timeline (`#minecraft:in_overworld`, eight days long) holds one phase per day (`MoonPhase.startTick() = index * 24000`); it is now read at the phase the companion really shows (the angle from the star to the moon round the system's axis; see `MoonPhases`). That sets `MOON_PHASE` and `SURFACE_SLIME_SPAWN_CHANCE` per place. Bodies without a moon keep the world clock.
