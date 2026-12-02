package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

import dev.outercraft.OuterCraft;

/**
 * Sent to each player as they join: the full description of every body, including the seed of its
 * terrain and its orbit, and of the asteroid belt and its clusters. With it the client can work out
 * what anything looks like and where it is at any moment without having its chunks, which is how
 * far-away things get drawn. (Only each one's own derived seed is sent, never the world seed.)
 */
public record UniversePayload(List<BodySpec> bodies, List<Belt> belts, List<OrbitingPlot> plots) implements CustomPacketPayload {
	public static final Type<UniversePayload> TYPE = new Type<>(OuterCraft.id("universe"));

	public static final StreamCodec<FriendlyByteBuf, UniversePayload> CODEC = StreamCodec.ofMember(UniversePayload::write, UniversePayload::read);

	/** Everything a universe holds. */
	public UniversePayload(Universe universe) {
		this(universe.bodies(), universe.belts(), universe.plots());
	}

	private static UniversePayload read(FriendlyByteBuf buf) {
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
			bodies.add(new BodySpec(index, name, halfWidth, seed, amplitude, kind, orbit, scale, influence, mu, spin, buf.readDouble()));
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
			plots.add(new OrbitingPlot(index, name, kind, orbit, buf.readVarInt(), buf.readLong(), buf.readDouble()));
		}

		return new UniversePayload(List.copyOf(bodies), List.copyOf(belts), List.copyOf(plots));
	}

	private void write(FriendlyByteBuf buf) {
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
