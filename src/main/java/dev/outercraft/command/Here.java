package dev.outercraft.command;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.GalaxyWorlds;
import dev.outercraft.text.Words;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/** Where a command's source is: its galaxy, its star system, and the bodies it can name there. */
final class Here {
	private Here() {
	}

	/** The star system the source is in (home's if it is in none). */
	static Universe system(CommandSourceStack source) {
		Universe home = home(source);
		Frame frame = home.frameAt(source.getPosition().x, source.getPosition().y, source.getPosition().z);
		return frame == null ? home : home.own(frame.body());
	}

	/** The home system of the galaxy the source is in (Phase 7f). */
	static Universe home(CommandSourceStack source) {
		ServerLevel level = galaxyLevel(source);
		return UniverseDimension.universe(level != null ? level : source.getServer().overworld());
	}

	/** The universe level of the galaxy the source is in, or null in a world not OuterCraft's. */
	static @Nullable ServerLevel galaxyLevel(CommandSourceStack source) {
		return GalaxyWorlds.level(source.getServer(), Galaxies.number(source.getLevel()), Galaxies.Part.UNIVERSE);
	}

	/** The universe level of the galaxy the source is in, or null, after telling it so, if this world is not an OuterCraft one. */
	static @Nullable ServerLevel level(CommandSourceStack source) {
		ServerLevel overworld = source.getServer().overworld();

		if (!(overworld.getChunkSource().getGenerator() instanceof UniverseChunkGenerator)) {
			source.sendFailure(Words.command("not_universe"));
			return null;
		}

		ServerLevel own = galaxyLevel(source);
		return own != null ? own : overworld;
	}

	/** The body named by the command's "body" argument, or null, after telling the source, if there is none. */
	static @Nullable BodySpec body(CommandContext<CommandSourceStack> context) {
		String name = StringArgumentType.getString(context, "body");
		BodySpec body = system(context.getSource()).byName(name).orElse(null);

		if (body == null) {
			context.getSource().sendFailure(Words.command("no_body", name));
		}

		return body;
	}

	/** Where the source is in the galaxy (parsecs, its axes): out between the stars, its place; in a system, its star's. */
	static Vector3d inGalaxy(CommandSourceStack source) {
		Vec3 at = source.getPosition();

		if (Interstellar.isIn(at.x, at.y, at.z)) {
			return Interstellar.of(home(source)).galaxyAt(at.x, at.y, at.z, new Vector3d());
		}

		return system(source).starSystem().position(new Vector3d());
	}
}
