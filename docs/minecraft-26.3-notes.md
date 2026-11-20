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
- Fog: `FogRenderer.setupFog` returns a `FogData`; `renderDistanceStart/End` are the wall at the edge of loaded chunks (`Float.MAX_VALUE` disables it). Atmospheric haze comes from the `visual/fog_start_distance` / `fog_end_distance` attributes (defaults 0 and 1024). `computeFogColor` also sets the color the frame is cleared with. No `visual/cloud_height` attribute means no clouds.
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

## Building neighboring faces into the game's own terrain (performance work, 2026-11-16)

The first seam renderer replayed every vertex of every neighboring-face section from the CPU each frame, with no culling. It cost about 5 ms a frame near an edge and was always active on a small moon. It was replaced by building those blocks into the game's own section meshes:

- `RenderRegionCache.createRegion(ClientLevel, long)` (render thread) makes the per-section block snapshot (`RenderSectionRegion`, the section plus one section all round, as `SectionCopy`s). A mixin attaches extra copies of the neighboring faces' sections that map onto it. Sections map onto whole sections because every plot origin is a multiple of 16.
- `RenderSectionRegion.getBlockState` / `getFluidState` / `getBlockEntity`, and an added override of `BlockAndLightGetter.getBrightness(LightLayer, BlockPos)`, answer for any cell from the face that owns it. All light goes through `getBrightness` (`LightCoordsUtil.BrightnessGetter.DEFAULT`).
- `SectionCompiler.compile` calls `region.getBlockState(pos)` once per cell; wrapping that call lets other faces' cells be built by the mod, turned into place, and reported as air to the game. `BlockQuadOutput.put(x, y, z, quad, instance)` receives section-relative offsets, so turned quads can be placed freely; `QuadInstance` (per-vertex light and color) is computed before the quad is output, so turning the quad afterwards keeps the lighting of the face's own frame.
- `BakedQuad` is a record of four `Vector3fc` corners, packed UVs, a direction and `MaterialInfo`; `MaterialInfo.shadeDirectionOverride` sets which way a quad is shaded.
- **Fabric API's Indigo renderer replaces `ModelBlockRenderer.tesselateBlock` for normal terrain**, so hooks inside `ModelBlockRenderer` only see blocks the mod tesselates itself. Blocks that need such a hook (blocks on an edge) are built by the mod through the game's own `ModelBlockRenderer`.
- The client notes all-air sections (`ClientChunkCache.Storage.markSectionEmpty`), and `SectionOcclusionGraph` then never builds or draws them. Sections that are empty in their own map but hold another face's blocks have to be reported as not empty, both when their chunk arrives and when the neighboring face's chunk arrives later.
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
- **Sky:** `SkyRenderer.renderSunMoonAndStars` turns the star field by `STAR_ANGLE` about x; in the universe it is turned by the face's own rotation instead, so the stars stay put against the bodies' axes. `renderSunriseAndSunset` draws the glow toward -x when `sin(sunAngle) >= 0` (+x otherwise); it is turned to sit under the real star. `AtmosphericFogEnvironment.getBaseColor` tints the haze at sunrise and sunset when looking along +-x; it now uses the star's direction.
- `SavedDataType(id, constructor, codec, DataFixTypes)`: the data-fix type must not be null (`SavedDataStorage.readTagFromDisk` calls `type.update`). Mods have none of their own; `SAVED_DATA_COMMAND_STORAGE` has no fixes that touch other data.
- **Bodies seen through the air.** Distant bodies are drawn with the mod's own shader (`assets/outercraft/shaders/core/distant_body`), a copy of `core/position_color` that adds the daylight haze: color = body + haze x (1 - body). The haze color is passed per draw in `DynamicTransforms.ModelOffset` (`DynamicGpuData.writeTransform(modelView, colorModulator, modelOffset, textureMatrix)`), which nothing else in this pipeline uses. It is the sky color overhead (`SkyRenderState.skyColor`, after the fade toward space) blended toward the fog color (`FogRenderer.computeFogColor`) near the horizon; black at night and in space. The body the camera is at gets none, since its loaded terrain is not hazed either. Mod shaders load from any namespace; `#include <minecraft:...>` works from them.

## Phase 6a: living planets (2026-11-18)

- **Correction to the plan.** The plan said to build planets "through vanilla's noise pipeline with planet-space density functions". Not done: the game's terrain shapes are made for one endless world (mountains taller than a whole planet face is wide), and its noises are seeded from the world seed, which clients never get, so a client could not draw a far-away planet the same as its real ground. Instead the ground keeps OuterCraft's own heightfield, and biomes, caves and ores are worked out by OuterCraft's own math in each body's 3D space (`worldgen/PlanetClimate`, `PlanetUnderground`), so they continue over cube edges and clients can color distant planets by biome. Everything that lives in a biome (trees, plants, springs, animals, weather, grass and water colors, snow on cold ground) is the game's own.
- **Biome source:** `BiomeSource` needs `codec()`, `collectPossibleBiomes()` and `createResolver(Climate.Sampler)` returning a `BiomeResolver` (quart coordinates). `RegistryOps.retrieveGetter(Registries.BIOME)` gives a codec field that fetches the biome registry when the world loads and writes nothing, so neither the generator nor the biome source stores any biome in the save. Worlds made before Phase 6 still load (their old `"biome"` field is ignored), but chunks already generated keep their old ground.
- **Decoration:** `ChunkGenerator.applyBiomeDecoration` (now used, no longer switched off) runs each biome's placed features step by step through `FeaturePlacer.placeWithBiomeCheck`. The `UNDERGROUND_ORES` step is skipped for the universe (its ores sit at fixed world heights: with the dimension's bottom at y -448, "above bottom" diamonds would never reach a normal planet); planets get their own ores instead, laid out by depth as a share of the way to the core. Features that reach into cells a face does not own are cut off by the ownership guard, so trees right at an edge can lose a few leaves.
- **Deepslate** follows the game's rule (below y 0, blended over y 0 to 8). Every face's ground is at y 64, so the home planet (half-width 128, center at y -64) has deepslate in its lower half and the small moon (center at y 16) none.
- `ChunkGenerator.spawnOriginalMobs` is abstract; the universe now spawns each biome's animals with new land, as `NoiseBasedChunkGenerator` does.
- Colored terracotta is `Blocks.DYED_TERRACOTTA.pick(DyeColor)` in 26.3 (no `ORANGE_TERRACOTTA` fields).
- A new chunk is all plain air; caves must be written as `CAVE_AIR` explicitly (`state.isAir()` is true for both).
- Moons use OuterCraft's own `outercraft:barren` biome (no features, no mobs, no rain); their lakes are ice for now.

## Phase 6a.1: quick fixes (2026-11-18)

- **F3 lines** come from a registry, `DebugScreenEntries` (`register(Identifier, DebugScreenEntry)` is public), and the player picks which entries show. Rather than add an entry the player would have to switch on, the mod appends its own group of lines inside the game's position entry (`DebugEntryPosition.display` → `DebugScreenDisplayer.addToGroup`), so they show whenever the XYZ lines do. In tests, F3 is toggled with `Minecraft.debugEntries.toggleDebugOverlay()` (a simulated F3 key press does not do it).
- **Distant bodies are back-face culled.** Their tiles are wound counter-clockwise seen from outside. Without culling, the body you stand on, drawn in the sky pass, was seen from inside through any gap when the camera was a little underground, painting the sky in the planet's colors.
- **Build limit and gravity fade.** Orbital gravity is far weaker than the game's (about 1/30 at Cradle's old build limit), so the fade from one to the other used to run from just clear of the cube's corners up to the ceiling, which left the top of the build height in near-orbital gravity. The fade now runs only over the last 48 blocks below the ceiling, and that is where building stops: wherever a block can be, gravity is the game's own. The ceiling itself has not moved.
- **Moon phases.** The game's moon timeline (`#minecraft:in_overworld`, eight days long) holds one phase per day (`MoonPhase.startTick() = index * 24000`); it is now read at the phase the companion really shows (the angle from the star to the moon round the system's axis; see `MoonPhases`). That sets `MOON_PHASE` and `SURFACE_SLIME_SPAWN_CHANCE` per place. Bodies without a moon keep the world clock.

## Phase 6b: surviving space (2026-11-18)

- **Items** are registered with `Registry.register(BuiltInRegistries.ITEM, id, item)`, and `Item.Properties` must be given the item's key first (`setId(ResourceKey<Item>)`) or construction fails. Item data is a `DataComponentType` (`DataComponentType.builder().persistent(codec).networkSynchronized(streamCodec)`), usable in commands as `outercraft:thruster[outercraft:thrust=3,outercraft:fuel=64]`. Item model definitions live in `assets/<ns>/items/<name>.json` (`{"model": {"type": "minecraft:model", "model": ...}}`). `Item.appendHoverText` still works but is deprecated in favor of tooltip components. Creative tabs: Fabric's `CreativeModeTabEvents.modifyOutputEvent(tab)` (module `fabric-creative-tab-api-v1`).
- **Crafting whose result depends on the inputs** (the thruster takes its tier from the rocket's flight duration; refueling adds to the fuel left) is a `CustomRecipe` with `matches(CraftingInput, Level)` and `assemble(CraftingInput)`, a `RecipeSerializer(mapCodec, streamCodec)` (both `unit(INSTANCE)` for a recipe with no settings) registered in `BuiltInRegistries.RECIPE_SERIALIZER`, and a recipe file containing only its type. Such recipes do not appear in the recipe book.
- **Using an item** on a player: `Item.use` runs on both sides. Players move themselves, so a push is applied on the client (where the view's tilt is known); the server spends fuel and plays the sound.
- **Air:** the whole air bar hangs off one check in `LivingEntity.baseTick`, `isEyeInFluid(FluidTags.WATER)` (first call). Answering "yes" where there is no air reuses everything: the bar drains, Respiration slows it (`decreaseAirSupply`), Water Breathing and Conduit Power stop and refill it, creative players are spared, and at zero the game hurts with `drown()`, swapped here for `outercraft:no_air`. `Player.tick` tops up a turtle shell's Water Breathing whenever the head is out of water (`isEyeInFluid` again), which would have meant endless air in space.
- **Damage types** are data (`data/<ns>/damage_type/*.json`); tags such as `#minecraft:bypasses_armor` and `#minecraft:is_fire` decide what armor, Fire Resistance and Fire Protection do. The star's own fire (`outercraft:starfire`) bypasses armor and is deliberately not tagged as fire, so Fire Resistance does not cancel it; protection works through how much heat can be borne instead. The old star burn used `damageSources().lava()`, which Fire Resistance cancels entirely.
- **Gravity:** `Entity.getGravity()` (final: `isNoGravity() ? 0 : getDefaultGravity()`; a living entity's default is its `minecraft:gravity` attribute) is read by both client and server physics, so scaling its result per body needs no syncing. Fall damage scales through the `fallDistance` passed to `LivingEntity.causeFallDamage`.
- **Glows** are drawn with the game's `BlendFunction.ADDITIVE` and no depth test, as camera-facing squares: the sky pass's model-view matrix is the camera's rotation, so a center moved into view space with it and a translation-only matrix give a quad facing the camera. Static vertex data for one quad is uploaded once (`DefaultVertexFormat.POSITION_TEX`).
- Unit tests run without the game's registries bootstrapped: anything they load must not touch the mod's entry class (`OuterCraft.id(...)` starts it, and with it a `TicketType` registration); `OuterCraft.MOD_ID` is a compile-time constant and safe.

## Changes after play-testing 6b (2026-11-19)

- **Holding an item down** (a bow, a spyglass, the thruster): `Item.use` calls `player.startUsingItem(hand)` and returns `InteractionResult.CONSUME`; `Item.onUseTick` then runs every tick on both sides until the use button is let go (`getUseDuration` caps it; 72000 is the game's "as long as you like"). The item can change (its fuel going down) without interrupting the use, since only the item type is compared. Using an item normally slows you to a fifth and stops sprinting; the `minecraft:use_effects` component (`UseEffects(canSprint, interactVibrations, speedMultiplier)`) turns that off.
- **Gravity inside a body** used to keep growing as 1/r²; anything that fell into the star (the only body you can get inside) reached thousands of blocks a second near its center. It now falls off in proportion to the distance from the center inside the body's half-width.
- **Gravity fade:** first moved to start 96 blocks under the ceiling with building stopping 48 under it; replaced the same day by the second round below.
- **Test sections:** `gradlew runClientGameTest -Ptests=survival,fixes` runs only those parts of the in-game test (`OuterCraftClientGameTest.SECTIONS`); the property reaches the game as `-Doutercraft.tests` through the run configuration (`loom.runs`, named `clientGameTest`). Starting the game and making the world take about a minute whatever is chosen.
- Spelling across the project is American English.

## Second round of 6b play-testing (2026-11-19)

- **Thrust by tier** (`physics/ThrusterPush`, speed added per tick of burn): I 0.01, II 0.05, III 0.075. Tier I is for moving about where there is next to no weight (space now, space stations later): a second of burn is about walking speed. Tier III is just under the home planet's gravity (0.08), so on Cradle and every planet at least its size it leaps about a dozen blocks and comes slowly back down but can never climb away; once the gravity fade has started it can, so it reaches space from the top 30 or so blocks of the build height. Smaller planets (Tamta-sized and down) and moons pull less and can be left from the ground. Elytra with firework rockets remain the way to leave a big planet from its surface. `ThrusterPushTest` simulates the climb with the same per-tick rule as `SpacePhysics.travel` and checks all of this.
- **Recipes:** three shaped recipes, one per tier, shown in the recipe book (unlocked by holding a firework rocket, `advancement/recipes/tools/thruster`), grouped as one entry. The rocket must have that tier's flight duration; this uses Fabric's `fabric:components` ingredient (`{"fabric:type": "fabric:components", "base": ..., "components": {"minecraft:fireworks": {"flight_duration": n}}}`), which compares the whole component, so a rocket with firework stars in it does not count. A plain rocket's `minecraft:fireworks` is `{flight_duration: 1, explosions: []}` by default. A result can carry components (`"result": {"id": ..., "components": {...}}`), which gives the full tank. In 26.3 the `minecraft:recipe_unlocked` condition key is `recipes`.
- **Build height raised instead of gravity lowered:** gravity is normal up to 48 blocks under the ceiling again, and the build limit rose from 48 to 24 blocks under the ceiling, halfway through the fade (`BodySpec.FADE_DEPTH`, `BUILD_DEPTH`). On Cradle blocks now go up to about y 293 over the middle of a face (was 269). Raising the ceiling itself would need a taller dimension (`PlotLayout.MAX_Y`, 384): the largest planets' ceilings already reach y 365.
- **Crawling after a crossing, and crossing only where you can stay** (`handoff/CrossingFit`, `Handoff.turnsBackTo`, `ClientHandoff.faceCrossing`): crossing an edge turns the player's box about their feet. At first, if that left it inside blocks, the player was lifted up to three blocks along the new "up", which in a shaft dug down past an edge pushed their head into the rock; the game then never switched them to crawling, because `Player.updatePlayerPose` only changes pose when at least the crawling box fits. A first fix (crouch or crawl, nudging only up or down) still looped when play-tested: at the bottom of a shaft dug just past the boundary, the block you stand on belongs to the neighboring face, and lying down there needs a sideways nudge out of it that leaves your feet back over the boundary, so you flipped back and forth. Now, before a face-to-face crossing, the client works out where the player would fit on the far side (their own pose, then standing, crouching, crawling as `Pose.SWIMMING`; nudged up to three blocks up, one down or half a block sideways, nearest first) and how far that face's gravity would then drop them (up to 16 blocks; not when flying, gliding, swimming or climbing). If that resting spot is on the far side (not within `SETTLE_MARGIN`, 0.2, of switching back; `HYSTERESIS` is 0.3), they cross. If it would switch them back, it looks one step further, at where they would come to rest after that: if that is back on the far side again, crossing would only start a loop, so the crossing waits; otherwise it goes ahead. It also waits if nothing fits at all. At the bottom of a shaft dug just past the boundary that is a loop (lying down needs a nudge back over the boundary, standing up there drops you back past it), so the player stays standing on the far face's block (collision and digging across faces already work) and crosses one block deeper, once there are two blocks to lie in. Crawling back out of that tunnel is not a loop: you stand up in the shaft, drop back down and lie in the tunnel again, and stay. (A first version blocked every crossing whose resting spot was back over the boundary, which also blocked standing up again, so you could crawl well into the shaft's side still lying down.) Walking over an edge on the surface is unchanged (you land on the far face's ground at once, so nothing is dropped). The server sets the same pose when it accepts the crossing. The fit test counts neighboring faces' blocks by going through `Entity.collectAllColliders`, where `CrossFrameCollision` hooks in; `level.noCollision` does not see them.

## Phase 6c.1, milestone 1: world size (2026-11-19)

- **The size** (`universe/WorldScale`, 0.25x to 10x, default 1.5x) is saved as an optional `scale` field of the `outercraft:universe` chunk generator in level.dat; worlds without it read as 1x and keep exactly their old layout (`PlotLayoutTest` checks the 1x geometry against the old constants). Every `BodySpec` carries the scale and its own region of influence (`influence`), and both go to clients in `UniversePayload`. `Universe.forSeed(seed, scale)` is cached on both. Server code gets the world's universe from its generator (`UniverseDimension.universe(level)`), not from the seed alone.
- **What scales:** half-widths (rounded to multiples of 16, at least 16), terrain height and the width of hills (`PlanetTerrain` frequency ÷ size), the star, orbit distances, planet slots, clearances, skies. Biome patches grow only with √size, so big planets get more biomes. Ore layers stretch down to at most 160 blocks (`PlanetUnderground.DEEPEST_LAYERS`); below that the bottom layer carries on to the core. Caves, ores and trees stay vanilla-sized. Surface gravity is measured against Cradle's size at that scale (`BodyGravity`), so it does not change; low-orbit speeds, the star's pull (`GravityField.starMu`) and rocket top speed (`SpacePhysics.maxRocketSpeed`) go with √size, so orbits, trips and years take √size as long.
- **Small worlds:** skies keep their height whatever the size (build room, the gravity fade), so regions of influence shrink less than distances. Pebble moves out until its region clears Cradle's sky, and Cradle's region grows to hold it (`SystemGenerator`). Fewer extra planets fit: 2 or 3 at 0.25x against 2 to 5 at 1x.
- **World height:** each face map runs from the body's center (y = 64 - half-width) to its ceiling, and a dimension can be at most 4064 blocks tall (`DimensionType.Y_SIZE`, -2032 to 2031), which the biggest planets just reach at 10x (half-width 1920). There is one dimension type per height band (`data/outercraft/dimension_type/universe_<size>.json`: 1x keeps the original `universe`, then 1.5, 2, 3, 4, 6, 8 and 10x); `UniverseDimension.is` accepts any of them. The generator's `getMinY`/`getGenDepth` follow its band. On `ServerLevelEvents.LOAD` (Fabric's name in 26.3; there is no `ServerWorldEvents`) the world is checked to be tall enough for every body, and refuses to load with a clear message if not.
- **Plots:** `PlotLayout`'s constants became a `Geometry` worked out from the size: face plots double to 8192 above 4x; the star's space plot grows to hold the whole system, with fewer columns so everything stays inside ±29.9M; the space origin rises above it. The geometry of the universe being played is set with `Universe.setCurrent`.
- **The slider:** the world-creation screen keeps its "Customize" screens in a fixed map (`PresetEditor.EDITORS`, a `Map.of`), read in `WorldCreationUiState.getPresetEditor` and `updatePresetLists`; a `@WrapOperation` on those two `Map.get` calls answers for `outercraft:universe` with `client/gui/WorldSizeScreen`. Done replaces the overworld with `WorldDimensions.withOverworld(dimensions, <band's type>, new UniverseChunkGenerator(biomes, scale))`. The world preset's own default is 1.5x in `universe_150`. Dedicated servers get the default.
- **Looking at far blocks is expensive:** `level.getBlockState` on an unloaded chunk generates it and a wide ring of neighbors (the status pyramid), and with our generator every one of them builds its whole planet column. The in-game test's check of every face of every body once loaded about 54,000 chunks in one server task and ran out of memory saving them; it now checks one body per task and waits 40 ticks between, which lets the server unload them (steady at about 1,400 chunks).
- **Switching worlds of different sizes:** the integrated server and the client share the current universe and plot geometry. Between joining a world and hearing its universe, the client could work out a crossing with the last world's size (the server rejected it). The client now makes no crossings until this connection's universe has arrived (`DistantBodies.knowsUniverse`).
- **Memory in big worlds** (a 10x world crashed with an out-of-memory error while saving on exit, after a tour of the system by teleport, with the default heap of 4 GB, a quarter of the machine's memory, and render distance 16). Heap histograms showed:
  - The game keeps every 16-block sub-chunk of every loaded chunk as its own `LevelChunkSection`, on the server and on the client, each with two `PalettedContainer`s that carry their own `ThreadingDetector` (a `Semaphore` and a `ReentrantLock`): about 450 bytes even when the sub-chunk is one block type. A 10x world is 218 sub-chunks tall, so a render distance of 16 means about 1.3 million of them (about 600 MB) before any terrain.
  - Teleporting unloads about 2,400 such chunks at once, and saving them goes through one IO thread, which falls behind: the chunks and their saved form (about 1.6 million `CompoundTag`s at a time) pile up, about 100 MB per teleport, until it catches up. Leaving the world then saves everything at once.
  - What was done: below 200 blocks under the ground (`PlanetUnderground.PLAIN_BELOW`; deeper than any planet at 1x, or Cradle at the default 1.5x) planets are plain deepslate or stone with no caves, ores or patches, and the generator stores whole plain sub-chunks as a single value (`UniverseChunkGenerator.fillPlainSections`, replacing the entry in `ChunkAccess.getSections()` with a `LevelChunkSection` built on `new PalettedContainer<>(state, Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY))`). That made 10x terrain generate about twice as fast and saved about 20%. The dev client and the in-game tests run with `-Xmx6G` (build.gradle); the size screen warns that worlds above 4x need about 6 GB. A tour of all ten bodies of a 10x world at render distance 16 then peaked at about 2.6 GB.
  - Left for 6f: not saving empty sky sub-chunks, fewer objects per sub-chunk, a smaller server view in very tall worlds.
- **In-game test sections that only run when named:** `bigworld` (a 10x world at render distance 16, toured by teleport, with memory logged) is too slow for every run, so `OuterCraftClientGameTest.ONLY_WHEN_ASKED` keeps it out unless `-Ptests=bigworld` is given. `memory` (a tour at the default size: the server must be back to the same number of loaded chunks afterward) runs every time.
