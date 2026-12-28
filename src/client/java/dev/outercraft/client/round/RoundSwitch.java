package dev.outercraft.client.round;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import dev.outercraft.WorldMemory;
import dev.outercraft.client.pack.ThrusterPackControl;
import dev.outercraft.client.render.PackTargets;
import dev.outercraft.client.settings.ClientSettings;
import dev.outercraft.players.RoundPayload;
import dev.outercraft.universe.UniverseDimension;

/**
 * Round Worlds, on and off: in OuterCraft's settings, and by a key, which is none until the player sets one in Controls. Only the picture changes, so
 * it can be turned at any time, and each player has their own. The server is told of it, for what it does by how its player sees things.
 */
public final class RoundSwitch {
	public static final KeyMapping KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.outercraft.round_worlds", InputConstants.UNKNOWN.getValue(), ThrusterPackControl.CATEGORY));

	/** What the server has last been told; and whether the player has been told that their shader pack can't have it. */
	private static boolean told, saidWhy;

	static {
		WorldMemory.ofClient(() -> told = false);
	}

	private RoundSwitch() {
	}

	/** Makes sure the key is known before the game loads its options, which takes no new ones after. */
	public static void init() {
	}

	/** Whether planets are to be drawn as balls: if the player wants them so, and their shader pack can. */
	static boolean isOn() {
		return ClientSettings.ROUND_WORLDS.get() && PackTargets.drawsBalls.getAsBoolean();
	}

	/** Called every tick. */
	public static void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;

		if (player == null) {
			return;
		}

		while (KEY.consumeClick()) {
			boolean wanted = !ClientSettings.ROUND_WORLDS.get();
			ClientSettings.ROUND_WORLDS.set(wanted);
			ClientSettings.save();
			player.sendOverlayMessage(CommonComponents.optionStatus(Component.translatable("outercraft.settings.round_worlds"), wanted));
		}

		boolean ball = isOn() && !RoundDeep.is();

		if (told != ball && ClientPlayNetworking.canSend(RoundPayload.TYPE)) {
			told = ball;
			ClientPlayNetworking.send(new RoundPayload(told));
		}

		boolean can = PackTargets.drawsBalls.getAsBoolean(), wanted = ClientSettings.ROUND_WORLDS.get(), cannot = wanted && !can && UniverseDimension.is(player.level());

		if (cannot && !saidWhy) {
			player.sendSystemMessage(Component.translatable("outercraft.round_worlds.pack"));
		}

		// (Once for each pack that can't, and each time it is turned on with one.)
		saidWhy = cannot || saidWhy && wanted && !can;
	}
}
