# OuterCraft

> [!WARNING]
> **This mod was made largely with AI.** Most of its code, tests and documentation were written by an AI coding assistant (Claude), directed and play-tested by a person. Expect rough edges, and review the code before you rely on it.

A Fabric mod for Minecraft 26.3 that turns the world into a solar system of cube planets. Each planet is a cube of six faces you can walk all the way around, with its own gravity, day and night, climate and seas. Moons, asteroid clusters, space stations and satellites orbit them. You fly between them with thrusters or a rocket pack.

The mod was inspired by the game Outer Wilds, hence the name OuterCraft.

## Features

- **Cube planets.** Six faces per planet, with gravity turning over the edges. Caves, ores, biomes and villages, and far-off ground drawn in detail out to the horizon.
- **A whole system.** A star, several planets (temperate, ocean, desert, frozen, hot and gas giants), moons and asteroid clusters, all moving in their orbits with eclipses.
- **Space.** No air, weightlessness where nothing pulls, re-entry fire, sealed rooms that hold air and rush it out through a breach.
- **The Nether, reached through the stars.** Three layers: the floor, a weightless band of floating islands, and the roof turned upside down, the floor and roof sliding slowly past the band. Nether portals no longer work.
- **Getting around.** Thrusters and a rocket pack. In zero g, push off rock with jump and hold on to it with sneak.
- **Multiplayer**, and it works with Sodium, Iris shader packs, and biome mods such as Terralith and Biomes O' Plenty.

## Installing

1. Install [Fabric Loader](https://fabricmc.net/use/) 0.20.1 or newer for Minecraft 26.3.
2. Put [Fabric API](https://modrinth.com/mod/fabric-api) and `outercraft-<version>.jar` (from the releases) in your `mods` folder.
3. Optional: [Sodium](https://modrinth.com/mod/sodium) 0.9.3. Iris with shader packs, Distant Horizons, Voxy, minimaps, and biome and structure mods work too, some with limits: see [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md).
4. Create a new world and choose the **OuterCraft** world type. The world-size screen also sets the planets' size and how far apart their orbits are.

On a dedicated server, set `level-type=outercraft:universe` in `server.properties` (and optionally `outercraft-world-size` and `outercraft-orbit-size`).

## Getting started

`/oc tp <place>` takes you anywhere in the system, for example `/oc tp cradle top` or `/oc tp Cradle-Station`.

Past your render distance you see simplified far ground out to the horizon, made from the real blocks of every chunk the server has generated (and a guess from the world's seed where none has been yet). Going up into space, the whole planet stays drawn that way, coarser the farther off it is, and the sky darkens gradually as the air thins, to space's black a little above the clouds. Seen from space a planet's air is a thin blue shell, lit on the side facing its star and dark over its night side, with sunset colors along the line between.

The night sky is the galaxy you live in: every star is a real star, worked out from your world (48,000 of them), colored by how hot it is and as bright as its light reaching you. Most are your neighbors, scattered all over the sky; the far-off ones crowd along the band. The Milky Way runs across the sky as a band with dark lanes of dust, brightest toward the galaxy's core.

The stars round home (about 25,000 at the default size, fewer in the biggest worlds) each have a system of its own in the same world, made the first time someone goes there; the farther ones are only in the sky. A system has planets and moons, a belt and stations, by the same rules as home's, but round a star of its kind. A red dwarf is small and dim, its light orange-red, with its planets huddled close; a blue giant is big and bright, and its close planets are scorched. `/oc stars` lists the stars nearest you, and `/oc go <star>` takes you to one (`/oc go home` brings you back). (Worlds of 5x and up have fewer of them, farther apart: some 12,000 at 5x, and at 10x from about 900 to 11,000 depending on how wide the orbits are.)

You can also fly there. Keep going past the edge of a system, beyond its star's space, and you come out between the stars. Out there is full size, and nothing changes as you cross: you keep your place, your heading and your speed, and each system is still drawn as it looks from inside, only smaller the farther you go, until it is one more star in the sky. The stars glide past as you travel. Nothing pulls on you and nothing slows you down out there, and there is no air, so getting anywhere is up to your Thruster or rocket pack and the fuel you bring. Neighboring stars are some 300,000 to a million blocks apart, minutes of flight even at hundreds of blocks a tick. Hold attack with a Thruster in hand to fire it in reverse: it pushes you back the way you are looking, so you can watch where you are going and slow down at the same time. Come in too fast and you will fly straight through a system. A line at the top of the screen names the star in your sights, its kind, how far it is, and how long it takes to get there at your speed. Only the stars round home, about half of the 48,000, are real systems you can fly to and visit; the rest are only drawn in the sky. `/oc stars` says which. `/oc go <star> outside` puts you just outside one, and `/oc where` tells you where you are. Only players travel between the stars: anything else, or anyone riding something, is held at a system's edge. Out there the whole height of the world is space, far above and far below where the blocks are, so you can fly under the world without falling out of it.

## For mod authors

The whole system is one dimension, with each face of each planet laid out as a flat map of its own, so a place's coordinates don't say where it really is. `dev.outercraft.api.OuterCraftApi` does: which body and face a place is on (or whether it's in space), which way is really up there, where a place past a face's edge lands on the neighboring face and how directions turn on the way, where the star is, and the local time of day. It works on the client and the server. Only the `dev.outercraft.api` package is kept stable.

## Building

Requires JDK 25.

```
./gradlew build
```

The jar is written to `build/libs/`. In-game tests run with `./gradlew runClientGameTest` (add `-Psodium` to run them with Sodium, `-Ptests=edges,far` to run only some sections, or `-Pwith=iris -Ptests=mods` to check another mod; see [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md)).

The Nether is reached only through the stars; Nether portals no longer light, and old ones go nowhere. Every star's ground is a sea of lava with outcrops of netherrack, where magma cubes and striders live, running on round its edges as a planet's ground does; its glare washes out most of the view there, and from space you can see its lava and outcrops under its corona and flares. Swim or dig 8 blocks down into the lava and you come out of that star's gateway in the Nether; it takes full Fire Protection IV armor (or Fire Resistance) to survive a star at all. The Nether has three layers: its floor is the Nether as you know it, but with no ceiling; above it is a band 110 blocks thick with no gravity and no up or down, full of floating Nether islands; above that is the roof, another Nether floor turned upside down with its own gravity. The floor and the roof slide slowly in opposite directions, a block a second, with a deep rumble heard all through the Nether, and you can fly from one to the other through the band. The band holds the galaxy's map: each star you can visit has a gateway there, a sphere of the portal's swirl in a glow of its star's color, with flares rising off it, on a beam of that color, home's in the middle and its neighbors a few hundred blocks off. Touch one and you come out standing on its star. Blazes and nether wart are still found only in the Nether's fortresses, so the way to the End still goes through it.

## Status

Early and in active development: expect changes between versions, and back up your worlds. See `docs/PLAN.md` for what is done and what is planned.

## License

MIT: see [LICENSE](LICENSE).
