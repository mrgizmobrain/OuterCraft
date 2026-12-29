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
import dev.outercraft.client.settings.ClientSettings.RoundWorlds;
import dev.outercraft.players.RoundPayload;
import dev.outercraft.universe.UniverseDimension;

/**
 * Round Worlds, and where: in OuterCraft's settings, and by a key, which is none until the player sets one in Controls. Only the picture changes, so
 * it can be turned at any time, and each player has their own. The server is told of it, for what it does by how its player sees things.
 */
public final class RoundSwitch {
	public static final KeyMapping KEY = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.outercraft.round_worlds", InputConstants.UNKNOWN.getValue(), ThrusterPackControl.CATEGORY));

	/** What the server has last been told. */
	private static RoundPayload told = new RoundPayload(false, false);
	/** Whether the player has been told that their shader pack can't have it. */
	private static boolean saidWhy;

	static {
		WorldMemory.ofClient(() -> told = new RoundPayload(false, false));
	}

	private RoundSwitch() {
	}

	/** Makes sure the key is known before the game loads its options, which takes no new ones after. */
	public static void init() {
	}

	/** Where planets are to be drawn as balls: where the player wants them so, if their shader pack can. */
	static RoundWorlds where() {
		return PackTargets.drawsBalls.getAsBoolean() ? ClientSettings.ROUND_WORLDS.get() : RoundWorlds.OFF;
	}

	/** Called every tick. */
	public static void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;

		if (player == null) {
			return;
		}

		while (KEY.consumeClick()) {
			RoundWorlds next = ClientSettings.ROUND_WORLDS.get().next();
			ClientSettings.ROUND_WORLDS.set(next);
			ClientSettings.save();
			player.sendOverlayMessage(CommonComponents.optionNameValue(Component.translatable("outercraft.settings.round_worlds"),
					Component.translatable("outercraft.settings.round_worlds." + next.getSerializedName())));
		}

		RoundPayload is = new RoundPayload(RoundView.isUnderfoot(), RoundView.goesAbout());

		if (!told.equals(is) && ClientPlayNetworking.canSend(RoundPayload.TYPE)) {
			told = is;
			ClientPlayNetworking.send(told);
		}

		boolean can = PackTargets.drawsBalls.getAsBoolean(), wanted = ClientSettings.ROUND_WORLDS.get() != RoundWorlds.OFF, cannot = wanted && !can && UniverseDimension.is(player.level());

		if (cannot && !saidWhy) {
			player.sendSystemMessage(Component.translatable("outercraft.round_worlds.pack"));
		}

		// (Once for each pack that can't, and each time it is turned on with one.)
		saidWhy = cannot || saidWhy && wanted && !can;
	}
}
