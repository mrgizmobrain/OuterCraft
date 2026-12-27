package dev.outercraft.client.round;

import net.minecraft.client.renderer.culling.Frustum;

import org.jspecify.annotations.Nullable;

/** The game's view test ({@link Frustum}, by a mixin), which goes by where things are drawn while a planet is drawn as a ball. */
public interface SeesRound {
	/** From here on, what is on the ball is asked for by where it is drawn there, in this one's view; null for where it is. */
	void outercraft$drawnBy(@Nullable RoundView view);

	/** What is seen of the ball in this one's view; null if there is none. */
	@Nullable RoundSight outercraft$sight();
}
