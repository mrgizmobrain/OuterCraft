# OuterCraft

> [!WARNING]
> **This mod was made largely with AI.** Most of its code, tests and documentation were written by an AI coding assistant (Claude), directed and play-tested by a person. Expect rough edges, and review the code before you rely on it.

A Fabric mod for Minecraft 26.3 that turns the world into a solar system of cube planets. Each planet is a cube of six faces you can walk all the way around, with its own gravity, day and night, climate and seas. Moons, asteroid clusters, space stations and satellites orbit them. You fly between them with thrusters or a thruster pack.

The mod was inspired by the game Outer Wilds, hence the name OuterCraft.

## Features

- **Cube planets.** Six faces per planet, with gravity turning over the edges. Caves, ores, biomes and villages, and far-off ground drawn in detail out to the horizon.
- **Round worlds, if you like.** Turn on [Round Worlds](#settings) and planets, moons and stars are balls, from space only or under your feet too, still made of the same blocks. Only the picture changes, so you can switch at any moment.
- **A whole system.** A star, several planets (temperate, ocean, desert, frozen, hot and gas giants), moons and asteroid clusters, all moving in their orbits with eclipses. In a new world, other stars' systems are laid out to suit their star: tight rows of small worlds, systems like home's, ones ruled by giants, near-empty ones, or ones that are mostly asteroid belts.
- **Twin planets.** In a new world the next planet out from Cradle is really two, circling each other with one side always turned to the other: a green world and a smaller one, often a desert. They are so near that from those sides the twin never sets and fills a good part of the sky, its pull makes you lighter under it (and heavier on the far side), and a day lasts only about 6 minutes. In two seasons of their year it hides the star at midday. About one other system in five has a pair too.
- **Every planet its own.** In a new world, every planet but Cradle is made from its star, how far it is from it and how big it is, so most fall between the familiar kinds: a half-frozen ocean world, a parched temperate one. Their land can be in 3D, with arches, floating rocks, overhanging cliffs and sinkholes, or have terraced mesas, canyons, spires of rock and salt plains. Many have a landform few others share: a rift a third of the way round the world, one mountain over all others, karst towers, atolls, a maze of valleys, basalt columns, or plains of ice broken into cells. Frozen worlds may be snow, glacier, dark tar or soot. Their plants, water and skies take the color of their star's light (dark round red dwarfs, blue-green round hot stars), and some have rock of other colors. Some are locked to their star, with endless day on one side and endless night on the other; some have fields of crystal, some are hollow, with lit green caverns under a thin crust, and some grow giant fungi in place of trees. Cradle itself keeps its size, orbit and day, and gets the game's own land (plains, hills, rivers, beaches and jagged peaks) wrapped round its cube.
- **Space.** No air, weightlessness where nothing pulls, re-entry fire, sealed rooms that hold air and rush it out through a breach.
- **The Nether, reached through the stars.** Three layers: the floor, a weightless band of floating islands, and the roof turned upside down, the floor and roof sliding slowly past the band. Nether portals no longer work.
- **Other galaxies, through the End.** Home's End is the space between galaxies: once its dragon is dead, each other galaxy's island and dragon wait among the outer islands under its glow, and its exit portal leads into the galaxy itself, endlessly many of them, spirals, ellipticals and irregulars, each made the first time anyone gets there.
- **Getting around.** Thrusters, and a Thruster Pack that leaves your hands free. In zero g, push off rock with jump and hold on to it with sneak.
- **Multiplayer**, and it works with Sodium, Iris shader packs, and biome mods such as Terralith and Biomes O' Plenty.

## Installing

1. Install [Fabric Loader](https://fabricmc.net/use/) 0.20.1 or newer for Minecraft 26.3.
2. Put [Fabric API](https://modrinth.com/mod/fabric-api) and `outercraft-<version>.jar` (from the releases) in your `mods` folder.
3. Optional: [Sodium](https://modrinth.com/mod/sodium) 0.9.3. Iris with shader packs, Distant Horizons, Voxy, minimaps, and biome and structure mods work too, some with limits: see [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md).
4. Create a new world and choose the **OuterCraft** world type. Its **Customize** screen sets the planets' size, how far apart their orbits are, and whether you start on Cradle or [on a harsh planet](#a-harsh-start).

Keep OuterCraft to OuterCraft worlds. With it installed, the game's other world types open and play as before, except that Nether portals don't light in them either, so there is no way to the Nether.

On a dedicated server, set `level-type=outercraft:universe` in `server.properties` (and optionally `outercraft-world-size`, `outercraft-orbit-size` and `outercraft-harsh-start=true`).

## Getting started

You begin on Cradle, a world much like the one you know. Two tabs of the Advancements screen (**L**) lead on from there; point at a step to read how it is done. **OuterCraft** is the way, from your first walk over the edge into space, down through a star and on to other galaxies. **Worlds Apart** is what there is to see and do out there. The recipe book shows each of the mod's recipes as soon as you have something it is made from.

To leave Cradle you need a Thruster: hold use to fire it the way you are looking, or attack to fire it in reverse and slow down.

| Thruster | Made from | Good for |
|---|---|---|
| I | 2 firework rockets with 3 gunpowder each, a stone button, 6 copper ingots | getting about where nothing pulls on you |
| II | a tier I, 2 more of those rockets, 6 iron ingots | leaving moons and small planets from the ground, and Cradle from high up |
| III | a tier II, 2 blaze rods, 6 blocks of iron | leaving Cradle from the ground, and any world not much heavier |
| IV | a tier III, 2 TNT, 6 netherite ingots | climbing fast off any world |

A full tank burns for a minute a tier. Craft a Thruster together with gunpowder to refill it, 5 seconds for each. A **Thruster Pack** (two tier III Thrusters, four of the rockets, two levers and a leather tunic) burns for 5 minutes and leaves your hands free. Hold jump in the air to climb as a tier III does.

Your first way up is a tier II and a tall tower. Cradle pulls least over the corners of its faces, so build there, to about 180 blocks above the ground, and fire straight up. Then:

- **Air.** There is none in space: you hold your breath as you do under water. Respiration makes it last longer, and Water Breathing or Conduit Power keep it from running out. A sealed room with plants in it has air to breathe.
- **The way home.** Bring gunpowder. Meeting the air at speed sets you on fire, so slow down first.
- **Blaze rods and netherite** are in the Nether, and [the way there](#the-nether) is through a star. With a tier III or a Thruster Pack you need no tower.

With cheats on, `/oc tp <place>` takes you anywhere in the system, for example `/oc tp cradle top` or `/oc tp Cradle-Station`. `/oc planet traits <planet>` tells what a planet is like, and arriving with `/oc go <star>` says it in a sentence.

### A harsh start

For more of a challenge, set **Start on** to **A harsh planet** on the Customize screen. You then begin on a random desert planet of another star, in the morning and with trees near by, but its air is so thin that it lasts you a minute or two. A small closed room with plants in it (one for every 20 blocks of space) is the first thing to build: you get your breath back there. Dying takes you back to that planet, not to Cradle.

Cradle's good air is a long way off. You are told how far and at which star as you begin, and `/oc stars` tells you again. Flying there takes hundreds of thousands of blocks between the stars; through your own star and [the Nether](#the-nether) it is a few hundred.

### Seeing far

Past your render distance you see simplified far ground out to the horizon, made from the real blocks of every chunk the server has generated (and a guess from the world's seed where none has been yet), with trees in their real shapes, grass and shrubs on what is near, and floating rocks really floating. Going up into space, the whole planet stays drawn that way, coarser the farther off it is, and the sky darkens gradually as the air thins, to space's black a little above the clouds. Seen from space a planet's air is a thin blue shell, lit on the side facing its star and dark over its night side, with sunset colors along the line between.

The night sky is the galaxy you live in: every star is a real star, worked out from your world (some 150,000 of them), colored by how hot it is and as bright as its light reaching you. Your nearest neighbors are scattered all over the sky; the far-off ones crowd along the band. The Milky Way runs across the sky as a band with dark lanes of dust, brightest toward the galaxy's core.

The whole galaxy is the whole world: its disk lies flat across it, with the black hole at its center in the world's middle, and every star in it has a system of its own in the same world, made the first time someone goes there. A system has planets and moons, a belt and stations, by the same rules as home's, but round a star of its kind. A red dwarf is small and dim, its light orange-red, with its planets huddled close; a blue giant is big and bright, and its close planets are scorched. `/oc stars` lists the stars nearest you, and `/oc go <star>` takes you to one (`/oc go home` brings you back). (Up to 3x a galaxy has some 150,000 stars, packed as close as their systems allow; bigger worlds' systems are bigger, so fewer fit: some 36,000 at 5x, and at 10x from about 1,500 to 31,000 depending on how wide the orbits are.)

You can also fly there. Keep going past the edge of a system, beyond its star's space, and you come out between the stars. Out there is full size, and nothing changes as you cross: you keep your place, your heading and your speed, and each system is still drawn as it looks from inside, only smaller the farther you go, until it is one more star in the sky. The stars glide past as you travel. Nothing pulls on you and nothing slows you down out there, and there is no air, so getting anywhere is up to your Thruster or thruster pack and the fuel you bring. Neighboring stars are some 300,000 blocks apart at the default size (more in bigger worlds), minutes of flight even at hundreds of blocks a tick; the black hole at the galaxy's center is some 15 million blocks from home. Hold attack with a Thruster in hand to fire it in reverse: it pushes you back the way you are looking, so you can watch where you are going and slow down at the same time. Come in too fast and you will fly straight through a system. A line at the top of the screen names the star in your sights, its kind, how far it is, and how long it takes to get there at your speed. `/oc go <star> outside` puts you just outside one, and `/oc where` tells you where you are. Only players travel between the stars: anything else, or anyone riding something, is held at a system's edge, and everyone is held at the galaxy's own edges, its rim and some 6 million blocks above and below its middle. Out there the whole height is space, the blocks' heights too, so you can fly through where the ground would be without falling out of the world. The planets' and moons' own blocks are in the corners of the world the round galaxy leaves (home's planet some 21 million blocks out along both x and z), and worlds made before this layout keep working but get it wrong: start a new one.

## Settings

**Options**, then **OuterCraft Settings...** at the bottom:

- **Round Worlds.** Planets, moons and stars are balls instead of cubes. You choose where:
  - **OFF:** nowhere. This is how it starts.
  - **In Space:** in the sky and from space. The planet you are on is a cube, with its edges, and turns round as you fly up to space.
  - **Space and Surface:** on the ground too. It curves away on all sides, and you walk around a planet without ever coming to an edge. Down in a cave or a tunnel everything is drawn as it is built.
  - **Always:** underground as well. Near a planet's edges, cave walls lean, and shift a little as you climb up and down.

  Only the picture changes, and only for you, so change it whenever you like. To do that with a key, set one for "Change Round Worlds" in Controls.
- **Clouds.** Planets' clouds follow Clouds in Video Settings, so with those off there are none. Here you can have them fancy, fast or off whatever is set there.
- **Far Ground.** How far off the ground past your render distance is still drawn block by block, with its grass and shrubs. High Detail takes more memory; Low Detail has no shrubs.
- **Star Glare.** How strongly a star's light washes over the view close to it.
- **Flight Readout.** The line above the hotbar while a Thruster or Thruster Pack fires.
- **Engines** and **Hum of Space.** How loud they are.

They are kept in `config/outercraft.json`, for all your worlds.

## The Nether

The Nether is reached only through the stars; Nether portals no longer light, and old ones go nowhere.

Every star's ground is a sea of lava with outcrops of netherrack, where magma cubes and striders live, running on round its edges as a planet's ground does; its glare washes out most of the view there, and from space you can see its lava and outcrops under its corona and flares. Swim or dig 8 blocks down into the lava and you come out of that star's gateway in the Nether.

**Dress for it: a star kills in a second or two.** Drink a potion of Fire Resistance: while it lasts, neither the heat nor the lava harms you. Or wear Fire Protection IV on all four pieces of armor, which bears the heat of the ground, but not a swim in the lava.

The Nether has three layers: its floor is the Nether as you know it, but with no ceiling; above it is a band 110 blocks thick with no gravity and no up or down, full of floating Nether islands; above that is the roof, another Nether floor turned upside down with its own gravity. The floor and the roof slide slowly in opposite directions, a block a second, with a deep rumble heard all through the Nether, and you can fly from one to the other through the band.

The band has no up of its own: you keep the up of the layer you left, floating the roof's way up after leaving it, with jump and sneak along your own up, and the layer you go into swings you upright as its gravity takes hold, the same whichever way you cross. The band holds the galaxy's map: each star you can visit has a gateway there, a sphere of the portal's swirl in a glow of its star's color, with flares rising off it, on a beam of that color, home's in the middle and its neighbors a few hundred blocks off. Touch one and you come out standing on its star. Blazes and nether wart are still found only in the Nether's fortresses, so the way to the End still goes through it.

## For mod authors

The whole system is one dimension, with each face of each planet laid out as a flat map of its own, so a place's coordinates don't say where it really is. `dev.outercraft.api.OuterCraftApi` does: which body and face a place is on (or whether it's in space), which way is really up there, where a place past a face's edge lands on the neighboring face and how directions turn on the way, where the star is, and the local time of day. It works on the client and the server. Only the `dev.outercraft.api` package is kept stable.

## Building

Requires JDK 25.

```
./gradlew build
```

The jar is written to `build/libs/`. In-game tests run with `./gradlew runClientGameTest` (add `-Psodium` to run them with Sodium, `-Ptests=edges,far` to run only some sections, or `-Pwith=iris -Ptests=mods` to check another mod; see [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md)). How the code is laid out and what else there is to check a change with is in [docs/PLAN.md](docs/PLAN.md).

## Status

Early and in active development: expect changes between versions, and back up your worlds. See [docs/PLAN.md](docs/PLAN.md) for what is done and what is open.

## License

MIT: see [LICENSE](LICENSE). The jar carries NucleoidMC's [Fantasy](https://github.com/NucleoidMC/fantasy) (LGPL-3.0), which makes other galaxies' dimensions while the game runs.
