package dev.outercraft.client.pack;

import java.util.Locale;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.view.PlayerOrientation;
import dev.outercraft.item.FuelTank;
import dev.outercraft.item.ThrusterPackItem;
import dev.outercraft.pack.FlightReadout;
import dev.outercraft.pack.ThrusterPack;
import dev.outercraft.pack.ThrusterPackPayload;

/**
 * The client's side of flying with a thruster pack and turning freely: the keys (roll left and right,
 * brake; under "OuterCraft" in Controls, where they can be changed), the local player's pack keys for
 * {@link ThrusterPack#fire}, telling the server about the brake, and the fuel and speed shown above the
 * hotbar while firing.
 *
 * <p>Z, R and B are free in the game's own controls (Q and E, the usual roll keys in other games, drop
 * an item and open the inventory).
 */
public final class ThrusterPackControl {
	/** Where all of OuterCraft's keys are in Controls. */
	public static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(OuterCraft.id("controls"));

	public static final KeyMapping ROLL_LEFT = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.outercraft.roll_left", InputConstants.KEY_Z, CATEGORY));
	public static final KeyMapping ROLL_RIGHT = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.outercraft.roll_right", InputConstants.KEY_R, CATEGORY));
	public static final KeyMapping BRAKE = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.outercraft.brake", InputConstants.KEY_B, CATEGORY));

	/** How fast the roll keys turn the view, degrees a tick. */
	public static final float ROLL_SPEED = 4;

	/** Show the fuel and speed above the hotbar every this many ticks while firing. */
	private static final int READOUT_EVERY = 5;

	private static boolean brakeSent;
	private static int readoutIn;

	private ThrusterPackControl() {
	}

	/** Called once when the client starts. */
	public static void init() {
		ThrusterPack.clientKeys = ThrusterPackControl::keys;
		ClientTickEvents.END_CLIENT_TICK.register(ThrusterPackControl::tick);
	}

	/** What the local player is asking of their pack, from the keys held down; null for anyone else. */
	private static ThrusterPack.@Nullable Keys keys(Player player) {
		if (player != Minecraft.getInstance().player || !(player instanceof LocalPlayer local)) {
			return null;
		}

		Input held = local.input.keyPresses;
		return new ThrusterPack.Keys(axis(held.forward(), held.backward()), axis(held.left(), held.right()), axis(held.jump(), held.shift()), held.sprint(), BRAKE.isDown());
	}

	private static double axis(boolean plus, boolean minus) {
		return (plus ? 1 : 0) - (minus ? 1 : 0);
	}

	private static void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;

		if (player == null) {
			brakeSent = false;
			return;
		}

		PlayerOrientation.roll(player, (ROLL_RIGHT.isDown() ? ROLL_SPEED : 0) - (ROLL_LEFT.isDown() ? ROLL_SPEED : 0));
		boolean braking = BRAKE.isDown();

		if (braking != brakeSent && ClientPlayNetworking.canSend(ThrusterPackPayload.TYPE)) {
			ClientPlayNetworking.send(new ThrusterPackPayload(braking));
			brakeSent = braking;
		}

		ThrusterPack.Keys keys = keys(player);
		ItemStack pack = ThrusterPackItem.worn(player);

		boolean lifting = keys != null && keys.pushing() && ThrusterPack.isHovering(player) && ThrusterPack.liftPlaceAllows(player);

		if (pack.isEmpty() || keys == null || !lifting && (!keys.firing() || !ThrusterPack.placeAllows(player))) {
			readoutIn = 0;
			return;
		}

		if (readoutIn-- > 0) {
			return;
		}

		readoutIn = READOUT_EVERY;
		int fuel = FuelTank.fuel(pack);
		// Out in space, with how far it takes to stop and what is ahead; under a ceiling, as it was.
		Component inSpace = fuel <= 0 ? null : FlightReadout.line(player, Component.translatable("item.outercraft.thruster_pack"), fuel / 20.0, ThrusterPack.BRAKE);

		if (fuel <= 0) {
			player.sendOverlayMessage(Component.translatable("outercraft.thruster_pack.empty").withStyle(ChatFormatting.RED));
		} else if (inSpace != null) {
			player.sendOverlayMessage(inSpace);
		} else if (FlightReadout.wanted.getAsBoolean()) {
			player.sendOverlayMessage(Component.translatable("outercraft.thruster_pack.firing", String.format(Locale.ROOT, "%.1f", fuel / 20.0),
					String.format(Locale.ROOT, "%.2f", player.getDeltaMovement().length())).withStyle(ChatFormatting.GOLD));
		}
	}
}
