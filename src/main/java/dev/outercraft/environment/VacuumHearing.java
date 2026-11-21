package dev.outercraft.environment;

/**
 * What can be heard where there is no air (space, weightless clusters, airless moons), as pure math.
 * Sound needs something to travel through, so only what shakes your own body reaches you: your own
 * doings and anything touching you, the block your tool is working on, and, while you stand on
 * ground, what shakes that ground nearby, big blasts from farther off. It comes to you through your
 * suit and bones, so it is lower and duller than in air (the client plays it lower, {@link #PITCH},
 * and cuts its high notes where the sound device can).
 */
public final class VacuumHearing {
	/** Sounds heard in a vacuum are played this much lower. */
	public static final float PITCH = 0.55f;

	/** Within this many blocks of your middle a sound counts as touching you. */
	static final double TOUCHING = 2.5;

	/** Standing on ground, sounds this near are felt through it, fainter the farther they are. */
	static final double THROUGH_GROUND = 12;

	/** Standing on ground, blasts (explosions, impacts) this near are felt as a rumble. */
	static final double RUMBLE = 48;

	private static final double CONTACT_LOUDNESS = 0.8, GROUND_LOUDNESS = 0.5, RUMBLE_LOUDNESS = 0.7;

	private VacuumHearing() {
	}

	/**
	 * How loud a sound is heard in a vacuum, as a share of how loud it would be in air: 0 for not at all.
	 *
	 * @param distance blocks from the listener's middle to the sound
	 * @param inHand whether it is the block the listener's tool is on (mining it, placing against it)
	 * @param onGround whether the listener stands on ground, which carries what shakes it
	 * @param blast whether it is an explosion or an impact, felt through the ground from farther off
	 */
	public static double loudness(double distance, boolean inHand, boolean onGround, boolean blast) {
		if (inHand || distance <= TOUCHING) {
			return CONTACT_LOUDNESS;
		}

		if (!onGround) {
			return 0;
		}

		double reach = blast ? RUMBLE : THROUGH_GROUND;
		return distance < reach ? (blast ? RUMBLE_LOUDNESS : GROUND_LOUDNESS) * (1 - distance / reach) : 0;
	}
}
