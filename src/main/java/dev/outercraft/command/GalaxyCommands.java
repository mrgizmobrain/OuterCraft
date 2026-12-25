package dev.outercraft.command;

import java.util.Set;

import org.joml.Vector3d;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.feature.EndPlatformFeature;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.GalaxyArrival;
import dev.outercraft.galaxy.GalaxyGate;
import dev.outercraft.galaxy.GalaxyPlaces;
import dev.outercraft.galaxy.GalaxyShape;
import dev.outercraft.galaxy.GalaxyWorlds;
import dev.outercraft.text.Words;
import dev.outercraft.universe.Universe;

/**
 * {@code /oc galaxy}: which galaxy one is in; and, for testing as {@code /oc go} is for systems,
 * {@code /oc galaxy go <n> [universe|end|nether]}, which makes galaxy n if it is not yet and takes one there (Phase 7f).
 */
final class GalaxyCommands {
	private GalaxyCommands() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> tree() {
		return Commands.literal("galaxy")
				.executes(context -> where(context.getSource()))
				.then(Commands.literal("go")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.then(Commands.argument("number", IntegerArgumentType.integer(0, 100_000))
								.executes(context -> go(context.getSource(), IntegerArgumentType.getInteger(context, "number"), Galaxies.Part.UNIVERSE))
								.then(Commands.literal("universe").executes(context -> go(context.getSource(), IntegerArgumentType.getInteger(context, "number"), Galaxies.Part.UNIVERSE)))
								.then(Commands.literal("end").executes(context -> go(context.getSource(), IntegerArgumentType.getInteger(context, "number"), Galaxies.Part.END)))
								.then(Commands.literal("nether").executes(context -> go(context.getSource(), IntegerArgumentType.getInteger(context, "number"), Galaxies.Part.NETHER)))))
				.then(Commands.literal("open")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.executes(context -> open(context.getSource())));
	}

	private static int where(CommandSourceStack source) {
		if (Here.level(source) == null) {
			return 0;
		}

		int galaxy = Galaxies.number(source.getLevel());
		Universe universe = Here.home(source);
		GalaxyShape shape = universe.shape();
		int made = GalaxyWorlds.allMade(source.getServer()).size();
		source.sendSuccess(() -> Words.command("galaxy", Words.galaxy(galaxy), Words.galaxy(shape.type()), Words.blocks(shape.radius()),
				Words.number("%,d", Galaxy.of(universe).systems().size())), false);

		if (Galaxies.isEnd(source.getLevel()) && galaxy == 0) {
			Vec3 at = source.getPosition();
			int nearest = GalaxyPlaces.nearest(at.x, at.z);

			if (nearest > 0) {
				long seed = Galaxies.shapeSeed(source.getServer().overworld().getSeed());
				Vector3d place = GalaxyPlaces.place(seed, nearest, new Vector3d());
				source.sendSuccess(() -> Words.command("galaxy.nearest", nearest, Words.galaxy(GalaxyShape.of(seed, nearest).type()),
						Words.blocks(place.distance(at.x, at.y, at.z)), Math.round(place.x), Math.round(place.y), Math.round(place.z)), false);
			}

			source.sendSuccess(() -> Words.command(GalaxyGate.open(source.getServer()) ? "galaxy.open" : "galaxy.shut"), false);
		}

		source.sendSuccess(() -> made > 1 ? Words.command("galaxy.reached", made) : Words.command(made == 1 ? "galaxy.reached.one" : "galaxy.reached.none"), false);
		return 1;
	}

	private static int go(CommandSourceStack source, int galaxy, Galaxies.Part part) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();

		if (Here.level(source) == null) {
			return 0;
		}

		ServerLevel level = GalaxyWorlds.level(source.getServer(), galaxy, part);

		if (level == null) {
			// (Its universe is always there.)
			source.sendFailure(Words.command(part == Galaxies.Part.NETHER ? "no_nether" : "galaxy.no_end"));
			return 0;
		}

		return switch (part) {
			case UNIVERSE -> TravelCommands.go(source.withLevel(level), TravelCommands.HOME);
			case NETHER -> TravelCommands.blackHole(source.withLevel(level), 1500);
			case END -> {
				// Home's: its platform; another's: its island in home's End.
				if (galaxy == 0) {
					BlockPos spawn = ServerLevel.END_SPAWN_POINT;
					EndPlatformFeature.createEndPlatform(level, spawn.below(), true);
					player.teleportTo(level, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, Set.of(), Direction.WEST.toYRot(), 0, true);
				} else {
					TeleportTransition way = GalaxyArrival.intoEnd(level, galaxy);

					if (way == null) {
						source.sendFailure(Words.command("galaxy.no_island", galaxy));
						yield 0;
					}

					player.teleport(way);
				}

				source.sendSuccess(() -> galaxy == 0 ? Words.command("galaxy.to_end") : Words.command("galaxy.to_island", galaxy), true);
				yield 1;
			}
		};
	}

	/** Opens the ways into other galaxies, as killing home's End's dragon does (for testing). */
	private static int open(CommandSourceStack source) {
		GalaxyGate.forceOpen(source.getServer());
		source.sendSuccess(() -> Words.command("galaxy.open"), true);
		return 1;
	}
}
