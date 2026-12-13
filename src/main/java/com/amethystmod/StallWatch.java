package com.amethystmod;

import com.sun.management.GarbageCollectionNotificationInfo;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerChunkManager;
import net.minecraft.util.Identifier;

import javax.management.NotificationEmitter;
import javax.management.openmbean.CompositeData;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Map;

/**
 * Finds out what holds the server up. Minecraft only says "Can't keep up" afterwards; this writes, while it
 * happens, where the server thread is stuck: a stack at 0.5 s and another at 2 s (the mod's own frames marked
 * {@code >>}), for a long tick and for a long gap between two ticks, when the server runs other work (packets
 * from players, other mods' tasks), plus any other thread waiting for the server to load it a chunk. Each stall ends with its length and how much of it the JVM spent in
 * garbage collection pauses, which stop the whole game; such pauses over 200 ms are logged with their cause.
 *
 * <p>Costs nothing while the server keeps up: a daemon thread wakes ten times a second and compares a few
 * numbers. Stacks are only taken during a stall; time spent paused in the menu is not counted.
 */
public final class StallWatch {
	private static final long FIRST_MS = 500;
	private static final long SECOND_MS = 2000;
	private static final long GC_LOG_MS = 200;
	private static final int FRAMES = 45;

	private static volatile MinecraftServer server;
	private static volatile Thread serverThread;
	/** When the running tick began (System.nanoTime), or 0 between ticks. */
	private static volatile long tickStart;
	/** When the last tick ended, or 0 before the first one. */
	private static volatile long lastEnd;
	/** How many stacks the running tick or gap has had: 0, 1 or 2. */
	private static volatile int reported;
	/** The game was paused at some point of the current gap: it is not a stall. */
	private static volatile boolean gapPaused;
	/** GC pause time (ms, all collectors) when the running tick or gap began. */
	private static volatile long gcAtStart;

	private StallWatch() {
	}

	public static void register() {
		// the first thing at the start of a tick and the last at its end, so every mod's tick work is inside
		Identifier first = Identifier.of(AmethystMod.MOD_ID, "stall_watch_first");
		Identifier last = Identifier.of(AmethystMod.MOD_ID, "stall_watch_last");
		ServerTickEvents.START_SERVER_TICK.addPhaseOrdering(first, Event.DEFAULT_PHASE);
		ServerTickEvents.END_SERVER_TICK.addPhaseOrdering(Event.DEFAULT_PHASE, last);
		ServerTickEvents.START_SERVER_TICK.register(first, s -> {
			long now = System.nanoTime();
			long end = lastEnd;
			if (end != 0 && !gapPaused && !s.isPaused()) {
				report("gap between two server ticks", (now - end) / 1_000_000);
			}
			server = s;
			serverThread = Thread.currentThread();
			reported = 0;
			gcAtStart = gcMillis();
			tickStart = now;
		});
		ServerTickEvents.END_SERVER_TICK.register(last, s -> {
			long start = tickStart;
			tickStart = 0;
			if (start != 0) {
				report("server tick", (System.nanoTime() - start) / 1_000_000);
			}
			reported = 0;
			gapPaused = false;
			gcAtStart = gcMillis();
			lastEnd = System.nanoTime();
		});
		ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
			tickStart = 0;
			lastEnd = 0;
			server = null;
		});
		listenToGc();
		Thread watcher = new Thread(StallWatch::watch, "amethystmod stall watch");
		watcher.setDaemon(true);
		watcher.start();
	}

	private static void report(String what, long ms) {
		if (ms >= FIRST_MS) {
			AmethystMod.LOGGER.warn("[stall] {}: {} ms, of which garbage collection pauses {} ms", what, ms, Math.max(0, gcMillis() - gcAtStart));
		}
	}

	private static void watch() {
		while (true) {
			try {
				Thread.sleep(100);
			} catch (InterruptedException e) {
				return;
			}
			MinecraftServer s = server;
			Thread thread = serverThread;
			if (s == null || thread == null) {
				continue;
			}
			long start = tickStart;
			boolean inTick = start != 0;
			if (!inTick) {
				start = lastEnd;
				if (start == 0) {
					continue;
				}
				if (s.isPaused()) {
					gapPaused = true;
				}
				if (gapPaused) {
					continue;
				}
			}
			long ms = (System.nanoTime() - start) / 1_000_000;
			int stage = ms >= SECOND_MS ? 2 : ms >= FIRST_MS ? 1 : 0;
			if (stage > reported) {
				reported = stage;
				dump(thread, ms, inTick ? "the server tick has been running for" : "no server tick has started for");
			}
		}
	}

	private static void dump(Thread thread, long ms, String what) {
		StackTraceElement[] stack = thread.getStackTrace();
		StringBuilder out = new StringBuilder();
		out.append("[stall] ").append(what).append(' ').append(ms).append(" ms; the server thread is at:");
		for (int i = 0; i < Math.min(FRAMES, stack.length); i++) {
			StackTraceElement frame = stack[i];
			out.append('\n').append(frame.getClassName().startsWith("com.amethystmod") ? "  >> " : "     ").append(frame);
		}
		if (stack.length > FRAMES) {
			out.append("\n     ... ").append(stack.length - FRAMES).append(" more");
		}
		// a chunk asked for from another thread is loaded by the server thread while that thread waits: name it
		String chunks = ServerChunkManager.class.getName();
		for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
			StackTraceElement[] other = entry.getValue();
			if (entry.getKey() == thread || Arrays.stream(other).noneMatch(f -> f.getClassName().equals(chunks))) {
				continue;
			}
			out.append("\n[stall] thread \"").append(entry.getKey().getName()).append("\" is waiting for a chunk from the server thread:");
			for (int i = 0; i < Math.min(FRAMES, other.length); i++) {
				out.append('\n').append(other[i].getClassName().startsWith("com.amethystmod") ? "  >> " : "     ").append(other[i]);
			}
		}
		AmethystMod.LOGGER.warn(out.toString());
	}

	/** Total time the collectors that stop the program have spent so far (concurrent cycles left out). */
	private static long gcMillis() {
		long total = 0;
		for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
			if (!gc.getName().contains("Concurrent")) {
				total += Math.max(0, gc.getCollectionTime());
			}
		}
		return total;
	}

	private static void listenToGc() {
		try {
			for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
				if (!(gc instanceof NotificationEmitter emitter) || gc.getName().contains("Concurrent")) {
					continue;
				}
				emitter.addNotificationListener((notification, handback) -> {
					if (!GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION.equals(notification.getType())) {
						return;
					}
					GarbageCollectionNotificationInfo info = GarbageCollectionNotificationInfo.from((CompositeData) notification.getUserData());
					long ms = info.getGcInfo().getDuration();
					if (ms >= GC_LOG_MS) {
						AmethystMod.LOGGER.warn("[stall] garbage collection stopped the game for {} ms: {}, {}, cause: {}", ms,
								info.getGcName(), info.getGcAction(), info.getGcCause());
					}
				}, null, null);
			}
		} catch (Throwable e) {
			// not a HotSpot JVM: the stall reports still say how much of a stall was GC
			AmethystMod.LOGGER.info("[stall] garbage collection notifications unavailable: {}", e.toString());
		}
	}
}
