package dev.outercraft.client;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.round.RoundThings;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/** Client-side shortcut: how to bring something on another planet face into the player's own map. */
public final class ClientSeams {
	private ClientSeams() {
	}

	/** Null unless ({@code x}, {@code z}) is on a different face of the planet the player is on. */
	public static Seams.@Nullable Pair toPlayer(double x, double z) {
		LocalPlayer player = Minecraft.getInstance().player;

		if (player == null || !UniverseDimension.is(player.level())) {
			return null;
		}

		// Faces are found by column alone, so any height does.
		return Seams.between(x, player.getY(), z, player.getX(), player.getY(), player.getZ());
	}

	/** Where a sound made at a place is to be heard from, in the player's own map: one on another face of the planet from where that is seen. */
	public static Vec3 heardFrom(Vec3 at) {
		Seams.Pair pair = toPlayer(at.x, at.z);

		if (pair == null) {
			return at;
		}

		Vector3d drawn = RoundThings.drawn(at.x, at.y, at.z);
		return drawn == null ? pair.map(at) : Minecraft.getInstance().gameRenderer.mainCamera().position().add(drawn.x, drawn.y, drawn.z);
	}
}
