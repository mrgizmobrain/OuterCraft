package dev.outercraft.client;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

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
}
