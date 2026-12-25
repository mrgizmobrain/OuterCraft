package dev.outercraft.test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;

/**
 * Tells what the server did in its slow ticks: looks at its thread's stack every millisecond or two, and keeps what it saw of each
 * stretch without a rest that took long. (A flight recording looks too seldom to say what one slow tick was about.)
 */
final class ServerWatch {
	/** One stretch of work: when it began (ms since the watch did), how long it took, and the stacks seen. */
	private record Stretch(double at, double took, List<StackTraceElement[]> stacks) {
	}

	private final Thread watched, watcher = new Thread(this::watch, "Server watch");
	private final double least;
	private final List<Stretch> slow = new ArrayList<>();
	private volatile boolean ended;

	/** @param least how long a stretch must be to be told of, in ms */
	ServerWatch(Thread watched, double least) {
		this.watched = watched;
		this.least = least;
		watcher.setDaemon(true);
		watcher.start();
	}

	private void watch() {
		long start = System.nanoTime(), began = start;
		List<StackTraceElement[]> stacks = new ArrayList<>();

		while (!ended) {
			StackTraceElement[] stack = watched.getStackTrace();
			long now = System.nanoTime();

			if (!rests(stack)) {
				stacks.add(stack);
			} else {
				if ((now - began) / 1e6 >= least && !stacks.isEmpty()) {
					slow.add(new Stretch((began - start) / 1e6, (now - began) / 1e6, stacks));
				}

				stacks = new ArrayList<>();
				began = now;
			}

			LockSupport.parkNanos(1_000_000);
		}
	}

	/** Whether the server waits for its next tick, or for the test's client; not for a chunk, which is the slowest work there is. */
	private static boolean rests(StackTraceElement[] stack) {
		for (int i = 0; i < Math.min(stack.length, 16); i++) {
			if (stack[i].getMethodName().equals("getChunk")) {
				return false;
			}
		}

		for (int i = 0; i < Math.min(stack.length, 16); i++) {
			String method = stack[i].getMethodName();

			if (method.equals("enterPhase") || method.equals("waitForTasks")) {
				return true;
			}
		}

		return stack.length == 0;
	}

	/** Ends the watch: the slowest stretches, and where in the code their time went. */
	String end() throws InterruptedException {
		ended = true;
		watcher.join();
		StringBuilder text = new StringBuilder(slow.size() + " stretches of " + least + " ms or more");
		slow.sort(Comparator.comparingDouble(Stretch::took).reversed());

		for (Stretch stretch : slow.subList(0, Math.min(6, slow.size()))) {
			text.append(String.format(Locale.ROOT, "%n%.0f ms, at %.0f ms, %d looks:", stretch.took, stretch.at, stretch.stacks.size()));
			Node root = new Node();

			for (StackTraceElement[] stack : stretch.stacks) {
				Node node = root;

				for (int i = stack.length - 1; i >= 0; i--) {
					String type = stack[i].getClassName();
					node = node.within.computeIfAbsent(type.substring(type.lastIndexOf('.') + 1) + "." + stack[i].getMethodName(), n -> new Node());
					node.looks++;
				}
			}

			root.looks = stretch.stacks.size();
			root.tell(text, 1, Math.max(2, stretch.stacks.size() / 12));
		}

		return text.toString();
	}

	private static final class Node {
		private final Map<String, Node> within = new LinkedHashMap<>();
		private int looks;

		/** What is within this one, down to a share of the looks; a call that has only one of note within it on the same line. */
		private void tell(StringBuilder text, int depth, int least) {
			for (Map.Entry<String, Node> entry : within.entrySet()) {
				Node node = entry.getValue();

				if (node.looks < least) {
					continue;
				}

				List<String> chain = new ArrayList<>(List.of(entry.getKey()));
				int looks = node.looks;

				for (Node next = only(node, least); next != null; next = only(node, least)) {
					Node inner = next;
					chain.add(node.within.entrySet().stream().filter(e -> e.getValue() == inner).findFirst().orElseThrow().getKey());
					node = inner;
				}

				text.append('\n').append("  ".repeat(depth)).append(looks).append(' ');

				// (The innermost dozen of them: the outermost are the same for all of a server's work.)
				text.append(String.join(" > ", chain.subList(Math.max(0, chain.size() - 12), chain.size()))).append(' ').append(node.looks);
				node.tell(text, depth + 1, least);
			}
		}

		/** The one call within that has nearly all the looks. */
		private static Node only(Node node, int least) {
			for (Node inner : node.within.values()) {
				if (inner.looks >= least && inner.looks * 10 >= node.looks * 9) {
					return inner;
				}
			}

			return null;
		}
	}
}
