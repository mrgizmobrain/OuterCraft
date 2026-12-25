package dev.outercraft.pack;

import java.util.Locale;
import java.util.function.BooleanSupplier;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.handoff.Handoff;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * What a pilot is shown above the hotbar while firing a thruster pack or thruster out in space, where
 * nothing limits speed and slowing down in time is up to them: fuel, speed, how far it would take to
 * stop at full braking, and what lies ahead on their course and how far, in red when they could not
 * stop before reaching it.
 */
public final class FlightReadout {
	/** Whether the player here wants to be shown it, as they set it (the client says). */
	public static volatile BooleanSupplier wanted = () -> true;

	private FlightReadout() {
	}

	/** How far it takes to stop from {@code speed} blocks a tick, slowing by {@code braking} blocks a tick every tick. */
	public static double stoppingDistance(double speed, double braking) {
		return braking <= 0 ? Double.POSITIVE_INFINITY : speed * speed / (2 * braking);
	}

	/**
	 * The readout for a player, or null under a body's ceiling (where speed is limited, as before), or if they don't want it.
	 *
	 * @param what what is firing, for the start of the line ("Thruster pack")
	 * @param fuelSeconds fuel left
	 * @param braking how fast it can slow them, blocks a tick every tick
	 */
	public static @Nullable Component line(Player player, Component what, double fuelSeconds, double braking) {
		if (!wanted.getAsBoolean() || !UniverseDimension.is(player.level())) {
			return null;
		}

		Frame frame = Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());
		// Between the stars, as in space, with nothing ahead to hit.
		boolean between = frame == null && Interstellar.isIn(player.getX(), player.getY(), player.getZ());

		if (!between && (frame == null || frame.isFace())) {
			return null;
		}

		Vec3 v = player.getDeltaMovement();
		double speed = v.length(), stop = stoppingDistance(speed, braking);
		Handoff.Ahead ahead = between ? null : Handoff.ahead(Universe.layout(), frame, player.getX(), player.getY(), player.getZ(), v.x, v.y, v.z, UniverseClock.time(player.level()));
		boolean tooFast = ahead != null && stop > ahead.distance();
		MutableComponent line = Component.translatable("outercraft.flight", what, String.format(Locale.ROOT, "%.1f", fuelSeconds), String.format(Locale.ROOT, "%.2f", speed),
				String.format(Locale.ROOT, "%,.0f", stop));

		if (ahead != null) {
			line.append(Component.translatable("outercraft.flight.ahead", ahead.name(), String.format(Locale.ROOT, "%,.0f", ahead.distance())));
		}

		return line.withStyle(tooFast ? ChatFormatting.RED : ChatFormatting.GOLD);
	}
}
