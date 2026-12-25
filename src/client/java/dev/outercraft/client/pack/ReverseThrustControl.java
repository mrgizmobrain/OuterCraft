package dev.outercraft.client.pack;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

import dev.outercraft.item.ReverseThrust;
import dev.outercraft.item.ReverseThrustPayload;
import dev.outercraft.item.ThrusterItem;
import dev.outercraft.pack.Engines;
import dev.outercraft.pack.FlightReadout;

/**
 * The client's side of firing a Thruster in reverse ({@link ReverseThrust}): while attack is held with one in hand, the
 * local player is pushed back from where they look, the server told when it starts and stops, and the fuel, speed and
 * how far it takes to stop shown above the hotbar, as firing it forward does.
 */
public final class ReverseThrustControl {
	/** For tests: whether a Thruster was fired in reverse this tick. */
	public static volatile boolean firing;
	private static boolean sent;
	private static int readoutIn;

	private ReverseThrustControl() {
	}

	/** Whether attack is being held to fire a Thruster in reverse (so it neither attacks nor breaks blocks). */
	public static boolean holding(Minecraft minecraft) {
		return minecraft.player != null && minecraft.gui.screen() == null && !minecraft.player.isSpectator() && ReverseThrust.hand(minecraft.player) != null;
	}

	/** Called at the end of every client tick. */
	public static void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		boolean on = player != null && holding(minecraft) && minecraft.options.keyAttack.isDown() && ReverseThrust.can(player);
		firing = on;

		if (on) {
			Engines.fired(player, Engines.REVERSE);
			player.setDeltaMovement(ReverseThrust.push(player, player.getDeltaMovement()));

			if (readoutIn-- <= 0) {
				readoutIn = 5;
				InteractionHand hand = ReverseThrust.hand(player);
				ItemStack stack = player.getItemInHand(hand);
				Component readout = FlightReadout.line(player, Component.translatable("outercraft.thruster.reverse", stack.getHoverName()),
						ThrusterItem.fuel(stack) / 20.0, ThrusterItem.thrust(ThrusterItem.tier(stack)));

				if (readout != null) {
					player.sendOverlayMessage(readout);
				}
			}
		} else {
			readoutIn = 0;
		}

		if (player != null && on != sent && ClientPlayNetworking.canSend(ReverseThrustPayload.TYPE)) {
			ClientPlayNetworking.send(new ReverseThrustPayload(on));
			sent = on;
		} else if (player == null) {
			sent = false;
		}
	}
}
