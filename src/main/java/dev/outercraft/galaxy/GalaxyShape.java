package dev.outercraft.galaxy;

import java.util.Arrays;
import java.util.Objects;
import java.util.Random;

/**
 * What a galaxy is like (Phase 7f, asked for on 2026-12-16 with the other galaxies: "kinds and sizes"): its kind, how
 * big it is, how its disk, bulge, arms and dust lie and what its stars are. Home's is {@link #HOME}, a barred spiral
 * exactly as it was before there were others; every other galaxy's is drawn from the world and its number
 * ({@link #of}).
 *
 * <p>Lengths are in parsecs. Every galaxy fills its own world (since Phase 7c.4), so a smaller one has more blocks to
 * a parsec ({@link Galaxy#blocksPerParsec}), and its stars are packed as close in blocks as any.
 *
 * @param type its kind
 * @param radius how far its stars reach from its center
 * @param diskScale how quickly its disk thins out going out from the center (its scale length)
 * @param thickness how thick its disk of stars is (its scale height)
 * @param dustThickness how thick its layer of dust is
 * @param bar half the length of its central bar (a barred spiral's), or the size of its bulge (others'); arms leave from there
 * @param pitch how tightly its arms wind (the angle between an arm and a circle round the center), radians
 * @param armWidth how wide an arm is, across
 * @param arms its arms' strengths, evenly round it (none for an elliptical or an irregular)
 * @param flattening an elliptical's height against its width (its stars fill an ellipsoid so flattened)
 * @param dustiness how much dust it has, against home's
 * @param youngness how common its young stars are, against home's (none in an elliptical)
 * @param clumps an irregular's lumps of stars, each x, z, size and strength in turn (parsecs, and a weight)
 * @param target how many systems it has at most
 * @param arrival how far out its arrival system is, as a share of its radius
 */
public record GalaxyShape(Type type, double radius, double diskScale, double thickness, double dustThickness, double bar, double pitch, double armWidth,
		double[] arms, double flattening, double dustiness, double youngness, double[] clumps, int target, double arrival) {

	/** The kinds of galaxy. */
	public enum Type {
		BARRED_SPIRAL("a barred spiral galaxy"),
		SPIRAL("a spiral galaxy"),
		ELLIPTICAL("an elliptical galaxy"),
		IRREGULAR("an irregular galaxy");

		private final String withArticle;

		Type(String withArticle) {
			this.withArticle = withArticle;
		}

		/** What a galaxy of this kind is called, as in "a spiral galaxy". */
		public String withArticle() {
			return withArticle;
		}

		/** Whether it has a disk with arms. */
		public boolean spiral() {
			return this == BARRED_SPIRAL || this == SPIRAL;
		}
	}

	/** Home's galaxy: as it was laid out before there were others (Phases 7a to 7c.4). */
	public static final GalaxyShape HOME = spiral(Type.BARRED_SPIRAL, 15_000, Math.toRadians(13), new double[] {1, 0.55, 1, 0.55}, 1, 1, Galaxy.TARGET, 0.53);

	/** How many systems an irregular galaxy has at most, the smallest and the biggest. */
	static final int IRREGULAR_FEWEST = 20_000, IRREGULAR_MOST = 45_000;

	private static GalaxyShape spiral(Type type, double radius, double pitch, double[] arms, double dustiness, double youngness, int target, double arrival) {
		return new GalaxyShape(type, radius, 0.3 * radius, 0.012 * radius, 0.35 * 0.012 * radius, 0.2 * radius, pitch, 0.045 * radius, arms, 0, dustiness, youngness,
				new double[0], target, arrival);
	}

	/**
	 * The shape of galaxy number {@code number} (0 is home's) in a world whose galaxies come from {@code seed}: a barred
	 * spiral or a plain one three times in ten each, an elliptical or an irregular twice; spirals 8,000 to 25,000 parsecs
	 * across their radius, ellipticals 5,000 to 30,000, irregulars 2,000 to 6,000.
	 */
	public static GalaxyShape of(long seed, int number) {
		if (number == 0) {
			return HOME;
		}

		Random random = new Random(seed ^ 0x67616C6178696573L * (number + 1));
		double pick = random.nextDouble();

		if (pick < 0.6) {
			Type type = pick < 0.3 ? Type.BARRED_SPIRAL : Type.SPIRAL;
			double radius = 8_000 + 17_000 * random.nextDouble();
			int count = type == Type.BARRED_SPIRAL || random.nextDouble() < 0.5 ? 2 : random.nextDouble() < 0.6 ? 4 : 3;
			double[] arms = new double[count == 2 ? 4 : count];

			for (int k = 0; k < arms.length; k++) {
				arms[k] = count == 2 ? (k % 2 == 0 ? 1 : 0.35 + 0.3 * random.nextDouble()) : 0.7 + 0.3 * random.nextDouble();
			}

			double pitch = Math.toRadians(9 + 16 * random.nextDouble());
			return spiral(type, radius, pitch, arms, 0.7 + 0.6 * random.nextDouble(), 0.8 + 0.6 * random.nextDouble(), Galaxy.TARGET, 0.45 + 0.15 * random.nextDouble());
		}

		if (pick < 0.8) {
			double radius = 5_000 + 25_000 * random.nextDouble();
			return new GalaxyShape(Type.ELLIPTICAL, radius, 0.25 * radius, 0.25 * radius, 0.01 * radius, 0.12 * radius, 0, 0, new double[0],
					0.3 + 0.6 * random.nextDouble(), 0.03, 0, new double[0], Galaxy.TARGET, 0.4);
		}

		double radius = 2_000 + 4_000 * random.nextDouble();
		int lumps = 5 + random.nextInt(5);
		double[] clumps = new double[4 * lumps];

		for (int i = 0; i < lumps; i++) {
			double r = 0.75 * radius * Math.sqrt(random.nextDouble()), theta = 2 * Math.PI * random.nextDouble();
			clumps[4 * i] = r * Math.cos(theta);
			clumps[4 * i + 1] = r * Math.sin(theta);
			clumps[4 * i + 2] = (0.12 + 0.2 * random.nextDouble()) * radius;
			clumps[4 * i + 3] = 0.4 + 0.6 * random.nextDouble();
		}

		int target = IRREGULAR_FEWEST + random.nextInt(IRREGULAR_MOST - IRREGULAR_FEWEST + 1);
		return new GalaxyShape(Type.IRREGULAR, radius, 0.5 * radius, 0.08 * radius, 0.05 * radius, 0.1 * radius, 0, 0, new double[0], 0, 1.4, 3, clumps, target, 0.3);
	}

	/** How strongly a place in an irregular galaxy is in one of its lumps: 1 or more in the middle of a strong one. */
	double clumping(double x, double z) {
		double f = 0;

		for (int i = 0; i < clumps.length; i += 4) {
			double dx = x - clumps[i], dz = z - clumps[i + 1], s = clumps[i + 2];
			f += clumps[i + 3] * Math.exp(-0.5 * (dx * dx + dz * dz) / (s * s));
		}

		return f;
	}

	/** Its biggest lump's middle (an irregular's arrival is there), x and z. */
	double[] biggestClump() {
		int best = 0;

		for (int i = 4; i < clumps.length; i += 4) {
			if (clumps[i + 3] * clumps[i + 2] > clumps[best + 3] * clumps[best + 2]) {
				best = i;
			}
		}

		return clumps.length == 0 ? new double[] {0, 0} : new double[] {clumps[best], clumps[best + 1]};
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof GalaxyShape o && type == o.type && radius == o.radius && pitch == o.pitch && flattening == o.flattening && dustiness == o.dustiness
				&& youngness == o.youngness && target == o.target && arrival == o.arrival && Arrays.equals(arms, o.arms) && Arrays.equals(clumps, o.clumps);
	}

	@Override
	public int hashCode() {
		return Objects.hash(type, radius, pitch, flattening, target, Arrays.hashCode(arms), Arrays.hashCode(clumps));
	}
}
