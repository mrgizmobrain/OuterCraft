package dev.outercraft.command;

import java.util.Locale;
import java.util.Set;

import org.joml.Vector3d;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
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
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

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
		ServerLevel overworld = source.getServer().overworld();

		if (!UniverseDimension.is(overworld)) {
			source.sendFailure(Component.literal("This world was not created with the OuterCraft Universe world type."));
			return 0;
		}

		int galaxy = Galaxies.number(source.getLevel());
		ServerLevel level = GalaxyWorlds.level(source.getServer(), galaxy, Galaxies.Part.UNIVERSE);
		Universe universe = UniverseDimension.universe(level != null ? level : overworld);
		GalaxyShape shape = universe.shape();
		int made = GalaxyWorlds.allMade(source.getServer()).size();
		String name = galaxy == 0 ? "home galaxy" : "galaxy " + galaxy;
		source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "You are in %s: %s, %,.0f parsecs from its middle to its edge, of %,d stars.", name,
				shape.type().withArticle(), shape.radius(), Galaxy.of(universe).systems().size())), false);

		if (Galaxies.isEnd(source.getLevel()) && galaxy == 0) {
			Vec3 at = source.getPosition();
			int nearest = GalaxyPlaces.nearest(at.x, at.z);

			if (nearest > 0) {
				var place = GalaxyPlaces.place(Galaxies.shapeSeed(overworld.getSeed()), nearest, new Vector3d());
				GalaxyShape theirs = GalaxyShape.of(Galaxies.shapeSeed(overworld.getSeed()), nearest);
				source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "The nearest glow is galaxy %d's, %s, %,.0f blocks away, at %.0f, %.0f, %.0f.", nearest,
						theirs.type().withArticle(), Math.sqrt(place.distanceSquared(at.x, at.y, at.z)), place.x, place.y, place.z)), false);
			}

			source.sendSuccess(() -> Component.literal(GalaxyGate.open(source.getServer()) ? "The ways into other galaxies are open."
					: "The ways into other galaxies stay shut while this End's dragon lives."), false);
		}

		source.sendSuccess(() -> Component.literal(made == 0 ? "No other galaxy has been reached yet." : made + " other " + (made == 1 ? "galaxy has" : "galaxies have") + " been reached."), false);
		return 1;
	}

	private static int go(CommandSourceStack source, int galaxy, Galaxies.Part part) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();

		if (!UniverseDimension.is(source.getServer().overworld())) {
			source.sendFailure(Component.literal("This world was not created with the OuterCraft Universe world type."));
			return 0;
		}

		ServerLevel level = GalaxyWorlds.level(source.getServer(), galaxy, part);

		if (level == null) {
			source.sendFailure(Component.literal("This world has no " + part.name().toLowerCase(Locale.ROOT) + "."));
			return 0;
		}

		return switch (part) {
			case UNIVERSE -> OuterCraftCommands.go(source.withLevel(level), "home");
			case NETHER -> OuterCraftCommands.blackHole(source.withLevel(level), 1500);
			case END -> {
				// Home's: its platform; another's: its island in home's End.
				if (galaxy == 0) {
					BlockPos spawn = ServerLevel.END_SPAWN_POINT;
					EndPlatformFeature.createEndPlatform(level, spawn.below(), true);
					player.teleportTo(level, spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, Set.of(), Direction.WEST.toYRot(), 0, true);
				} else {
					TeleportTransition way = GalaxyArrival.intoEnd(level, galaxy);

					if (way == null) {
						source.sendFailure(Component.literal("Galaxy " + galaxy + " has no island here."));
						yield 0;
					}

					player.teleport(way);
				}

				source.sendSuccess(() -> Component.literal("To " + (galaxy == 0 ? "home galaxy's End." : "galaxy " + galaxy + "'s island in the End.")), true);
				yield 1;
			}
		};
	}

	/** Opens the ways into other galaxies, as killing home's End's dragon does (for testing). */
	private static int open(CommandSourceStack source) {
		GalaxyGate.forceOpen(source.getServer());
		source.sendSuccess(() -> Component.literal("The ways into other galaxies are open."), true);
		return 1;
	}
}
