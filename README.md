# OuterCraft

> [!WARNING]
> **This mod was made largely with AI.** Most of its code, tests and documentation were written by an AI coding assistant (Claude), directed and play-tested by a person. Expect rough edges, and review the code before you rely on it.

A Fabric mod for Minecraft 26.3 that turns the world into a solar system of cube planets. Each planet is a cube of six faces you can walk all the way around, with its own gravity, day and night, climate and seas. Moons, asteroid clusters, space stations and satellites orbit them. You fly between them with thrusters or a rocket pack.

The mod was inspired by the game Outer Wilds, hence the name OuterCraft.

## Features

- **Cube planets.** Six faces per planet, with gravity turning over the edges. Caves, ores, biomes and villages, and far-off ground drawn in detail out to the horizon.
- **A whole system.** A star, several planets (temperate, ocean, desert, frozen, hot and gas giants), moons and asteroid clusters, all moving in their orbits with eclipses.
- **Space.** No air, weightlessness where nothing pulls, re-entry fire, sealed rooms that hold air and rush it out through a breach.
- **Getting around.** Thrusters and a rocket pack. In zero g, push off rock with jump and hold on to it with sneak.
- **Multiplayer**, and it works with Sodium.

## Installing

1. Install [Fabric Loader](https://fabricmc.net/use/) 0.20.1 or newer for Minecraft 26.3.
2. Put [Fabric API](https://modrinth.com/mod/fabric-api) and `outercraft-<version>.jar` (from the releases) in your `mods` folder.
3. Optional: [Sodium](https://modrinth.com/mod/sodium) 0.9.3.
4. Create a new world and choose the **OuterCraft** world type. The world-size screen also sets the planets' size and how far apart their orbits are.

On a dedicated server, set `level-type=outercraft:universe` in `server.properties` (and optionally `outercraft-world-size` and `outercraft-orbit-size`).

## Getting started

`/oc tp <place>` takes you anywhere in the system, for example `/oc tp cradle top` or `/oc tp Cradle-Station`.

## Building

Requires JDK 25.

```
./gradlew build
```

The jar is written to `build/libs/`. In-game tests run with `./gradlew runClientGameTest` (add `-Psodium` to run them with Sodium, or `-Ptests=edges,far` to run only some sections).

## Status

Early and in active development: expect changes between versions, and back up your worlds. See `docs/PLAN.md` for what is done and what is planned.

## License

MIT: see [LICENSE](LICENSE).
