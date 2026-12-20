package dev.outercraft.debug;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;

/**
 * What OuterCraft's own work costs (the performance pass, asked for on 2026-12-19): the time spent in its hooks, by
 * name, each a running total of nanoseconds, calls and the slowest call since the last {@link #reset}; and the bytes
 * of each kind of packet sent and received, by the packet's name (for OuterCraft's own, its payload's). Kept apart
 * for the server and the client, which share it in a single-player game (where nothing is sent as bytes: only a real
 * connection, to a dedicated server, counts any). Two clock readings a call, a few additions a packet.
 */
public final class Costs {
	/** A hook's running totals. */
	public static final class Meter {
		private final LongAdder nanos = new LongAdder(), calls = new LongAdder();
		private final AtomicLong slowest = new AtomicLong();

		private Meter() {
		}

		public long start() {
			return System.nanoTime();
		}

		public void stop(long start) {
			long took = System.nanoTime() - start;
			nanos.add(took);
			calls.increment();
			slowest.accumulateAndGet(took, Math::max);
		}

		private void reset() {
			nanos.reset();
			calls.reset();
			slowest.set(0);
		}
	}

	/** A kind of packet's running totals, one way. */
	private static final class Traffic {
		final LongAdder bytes = new LongAdder(), packets = new LongAdder();
	}

	private static final Map<String, Meter> METERS = new ConcurrentSkipListMap<>();
	/**
	 * Traffic by packet name, each way: the server's sent and received, then the client's. Counted for every packet,
	 * so kept cheap: no name put together per packet, a payload's name worked out once.
	 */
	@SuppressWarnings("unchecked")
	private static final Map<String, Traffic>[] TRAFFIC = new Map[] {new ConcurrentHashMap<>(), new ConcurrentHashMap<>(), new ConcurrentHashMap<>(), new ConcurrentHashMap<>()};
	private static final Map<Object, String> PAYLOAD_NAMES = new ConcurrentHashMap<>();
	private static volatile long since = System.nanoTime();

	private Costs() {
	}

	/** The meter of a hook on one side ("server" or "client"), made the first time it is asked for. */
	public static Meter meter(String side, String name) {
		return METERS.computeIfAbsent(side + " " + name, key -> new Meter());
	}

	/** A level tick hook of the server's, timed. */
	public static ServerTickEvents.EndLevelTick level(String name, ServerTickEvents.EndLevelTick hook) {
		Meter meter = meter("server", name);
		return level -> {
			long start = meter.start();

			try {
				hook.onEndTick(level);
			} finally {
				meter.stop(start);
			}
		};
	}

	/** A server tick hook, timed. */
	public static ServerTickEvents.EndTick server(String name, ServerTickEvents.EndTick hook) {
		Meter meter = meter("server", name);
		return server -> {
			long start = meter.start();

			try {
				hook.onEndTick(server);
			} finally {
				meter.stop(start);
			}
		};
	}

	/** A server tick hook run at the tick's start, timed. */
	public static ServerTickEvents.StartTick serverStart(String name, ServerTickEvents.StartTick hook) {
		Meter meter = meter("server", name);
		return server -> {
			long start = meter.start();

			try {
				hook.onStartTick(server);
			} finally {
				meter.stop(start);
			}
		};
	}

	/** A packet gone out of or come into this side ({@code side} "server" or "client"), {@code bytes} long before compression. */
	public static void packet(String side, boolean sent, String name, int bytes) {
		Traffic traffic = TRAFFIC[way(side, sent)].computeIfAbsent(name, key -> new Traffic());
		traffic.bytes.add(bytes);
		traffic.packets.increment();
	}

	/** A packet's name: its own, or for a mod's payload, the payload's. */
	public static String nameOf(Packet<?> packet) {
		if (packet instanceof ClientboundCustomPayloadPacket custom) {
			return PAYLOAD_NAMES.computeIfAbsent(custom.payload().type(), type -> custom.payload().type().id().toString());
		}

		if (packet instanceof ServerboundCustomPayloadPacket custom) {
			return PAYLOAD_NAMES.computeIfAbsent(custom.payload().type(), type -> custom.payload().type().id().toString());
		}

		return packet.type().id().getPath();
	}

	/** Starts counting again from now. */
	public static void reset() {
		METERS.values().forEach(Meter::reset);

		for (Map<String, Traffic> way : TRAFFIC) {
			way.clear();
		}

		since = System.nanoTime();
	}

	/** Which of {@link #TRAFFIC} counts a side's packets one way. */
	private static int way(String side, boolean sent) {
		return ("server".equals(side) ? 0 : 2) + (sent ? 0 : 1);
	}

	/** Seconds since the last reset. */
	public static double seconds() {
		return Math.max(1e-9, (System.nanoTime() - since) / 1e9);
	}

	/**
	 * One side's hooks, costliest first: for each, milliseconds a second (of the time since the last reset), calls
	 * a second, milliseconds a call on average and at worst. Those never called are left out.
	 */
	public static String report(String side) {
		double seconds = seconds();
		StringBuilder out = new StringBuilder();
		METERS.entrySet().stream()
				.filter(e -> e.getKey().startsWith(side + " ") && e.getValue().calls.sum() > 0)
				.sorted((a, b) -> Long.compare(b.getValue().nanos.sum(), a.getValue().nanos.sum()))
				.forEach(e -> {
					Meter m = e.getValue();
					long calls = m.calls.sum();
					out.append(String.format(Locale.ROOT, "%n    %-28s %7.2f ms/s %7.1f calls/s %7.3f ms avg %7.2f ms worst",
							e.getKey().substring(side.length() + 1), m.nanos.sum() / 1e6 / seconds, calls / seconds, m.nanos.sum() / 1e6 / calls, m.slowest.get() / 1e6));
				});
		return out.length() == 0 ? " (nothing timed)" : out.toString();
	}

	/** One side's traffic, largest first: bytes a second and packets a second by kind, each way, and the totals. */
	public static String traffic(String side) {
		double seconds = seconds();
		StringBuilder out = new StringBuilder();
		long[] totals = new long[2];
		List<Map.Entry<String, Traffic>> both = new ArrayList<>();

		for (boolean sent : new boolean[] {true, false}) {
			for (Map.Entry<String, Traffic> e : TRAFFIC[way(side, sent)].entrySet()) {
				both.add(Map.entry((sent ? "sent " : "received ") + e.getKey(), e.getValue()));
				totals[sent ? 0 : 1] += e.getValue().bytes.sum();
			}
		}

		both.stream()
				.sorted((a, b) -> Long.compare(b.getValue().bytes.sum(), a.getValue().bytes.sum()))
				.forEach(e -> out.append(String.format(Locale.ROOT, "%n    %-60s %9.0f B/s %7.1f packets/s", e.getKey(), e.getValue().bytes.sum() / seconds, e.getValue().packets.sum() / seconds)));
		return String.format(Locale.ROOT, " %.0f B/s sent, %.0f B/s received (before compression)", totals[0] / seconds, totals[1] / seconds) + out;
	}
}
