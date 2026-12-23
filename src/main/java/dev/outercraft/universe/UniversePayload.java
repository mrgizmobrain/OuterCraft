package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * The full description of one star system: every body, including the seed of its terrain and its orbit, and the
 * asteroid belt and its clusters, with which system of the galaxy it is and the galaxy's seed. Sent to each player
 * as they join (the home system, and the one they are in if another), and before they arrive in another system.
 * With it the client can work out what anything there looks like and where it is at any moment without having its
 * chunks, which is how far-away things get drawn. (Only each one's own derived seed is sent, never the world seed.)
 *
 * @param system its number: 0 for home
 * @param galaxySeed the galaxy's (see {@link Universe#galaxySeed})
 * @param rules the generation rules its world was made by, which its worlds' traits follow (see {@link Universe#rules})
 */
public record UniversePayload(int system, long galaxySeed, List<BodySpec> bodies, List<Belt> belts, List<OrbitingPlot> plots, int galaxy, long shapeSeed, int rules)
		implements CustomPacketPayload {
	public static final Type<UniversePayload> TYPE = new Type<>(OuterCraft.id("universe"));

	public static final StreamCodec<FriendlyByteBuf, UniversePayload> CODEC = StreamCodec.ofMember(UniversePayload::write, UniversePayload::read);

	/** Everything a universe holds. */
	public UniversePayload(Universe universe) {
		this(universe.system(), universe.galaxySeed(), universe.bodies(), universe.belts(), universe.plots(), universe.galaxy(), universe.shapeSeed(), universe.rules());
	}

	/** The system it describes, as the client keeps it. */
	public Universe universe() {
		return Universe.of(system, galaxySeed, bodies, belts, plots, galaxy, shapeSeed, rules);
	}

	private static UniversePayload read(FriendlyByteBuf buf) {
		int system = buf.readVarInt();
		long galaxySeed = buf.readLong();
		int count = buf.readVarInt();
		List<BodySpec> bodies = new ArrayList<>(count);

		for (int i = 0; i < count; i++) {
			int index = buf.readVarInt();
			String name = buf.readUtf(64);
			int halfWidth = buf.readVarInt();
			long seed = buf.readLong();
			int amplitude = buf.readVarInt();
			BodySpec.Kind kind = BodySpec.Kind.values()[buf.readVarInt()];
			Orbit orbit = buf.readBoolean() ? readOrbit(buf) : null;
			double scale = buf.readDouble(), influence = buf.readDouble(), mu = buf.readDouble();
			Spin spin = new Spin(buf.readDouble(), buf.readDouble());
			double orbits = buf.readDouble();
			bodies.add(new BodySpec(index, name, halfWidth, seed, amplitude, kind, orbit, scale, influence, mu, spin, orbits, system, galaxySeed, buf.readVarInt() - 1));
		}

		count = buf.readVarInt();
		List<Belt> belts = new ArrayList<>(count);

		for (int i = 0; i < count; i++) {
			belts.add(new Belt(buf.readUtf(64), buf.readVarInt(), buf.readDouble(), buf.readDouble(), buf.readVarInt(), buf.readLong()));
		}

		count = buf.readVarInt();
		List<OrbitingPlot> plots = new ArrayList<>(count);

		for (int i = 0; i < count; i++) {
			int index = buf.readVarInt();
			String name = buf.readUtf(64);
			OrbitingPlot.Kind kind = OrbitingPlot.Kind.values()[buf.readVarInt()];
			Orbit orbit = readOrbit(buf);
			plots.add(new OrbitingPlot(index, name, kind, orbit, buf.readVarInt(), buf.readLong(), buf.readDouble(), system));
		}

		int galaxy = buf.readVarInt();
		long shapeSeed = buf.readLong();
		return new UniversePayload(system, galaxySeed, List.copyOf(bodies), List.copyOf(belts), List.copyOf(plots), galaxy, shapeSeed, buf.readVarInt());
	}

	private void write(FriendlyByteBuf buf) {
		buf.writeVarInt(system);
		buf.writeLong(galaxySeed);
		buf.writeVarInt(bodies.size());

		for (BodySpec body : bodies) {
			buf.writeVarInt(body.index());
			buf.writeUtf(body.name(), 64);
			buf.writeVarInt(body.halfWidth());
			buf.writeLong(body.seed());
			buf.writeVarInt(body.terrainAmplitude());
			buf.writeVarInt(body.kind().ordinal());
			Orbit orbit = body.orbit();
			buf.writeBoolean(orbit != null);

			if (orbit != null) {
				writeOrbit(buf, orbit);
			}

			buf.writeDouble(body.scale()).writeDouble(body.influence()).writeDouble(body.mu());
			buf.writeDouble(body.spin().rate()).writeDouble(body.spin().phase()).writeDouble(body.orbits());
			buf.writeVarInt(body.twin() + 1);
		}

		buf.writeVarInt(belts.size());

		for (Belt belt : belts) {
			buf.writeUtf(belt.name(), 64);
			buf.writeVarInt(belt.parent());
			buf.writeDouble(belt.radius()).writeDouble(belt.halfWidth());
			buf.writeVarInt(belt.lanes());
			buf.writeLong(belt.seed());
		}

		buf.writeVarInt(plots.size());

		for (OrbitingPlot plot : plots) {
			buf.writeVarInt(plot.index());
			buf.writeUtf(plot.name(), 64);
			buf.writeVarInt(plot.kind().ordinal());
			writeOrbit(buf, plot.orbit());
			buf.writeVarInt(plot.reach());
			buf.writeLong(plot.seed());
			buf.writeDouble(plot.scale());
		}

		buf.writeVarInt(galaxy);
		buf.writeLong(shapeSeed);
		buf.writeVarInt(rules);
	}

	private static Orbit readOrbit(FriendlyByteBuf buf) {
		return new Orbit(buf.readVarInt(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble());
	}

	private static void writeOrbit(FriendlyByteBuf buf, Orbit orbit) {
		buf.writeVarInt(orbit.parent());
		buf.writeDouble(orbit.semiMajorAxis()).writeDouble(orbit.eccentricity()).writeDouble(orbit.inclination());
		buf.writeDouble(orbit.ascendingNode()).writeDouble(orbit.periapsisArgument()).writeDouble(orbit.meanAnomalyAtEpoch());
	}

	@Override
	public Type<UniversePayload> type() {
		return TYPE;
	}
}
