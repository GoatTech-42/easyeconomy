package dev.easyeconomy.util;

import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.selftest.SelfTest;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.SharedConstants;
import net.minecraft.server.MinecraftServer;

/** Best-effort world flush before an item can move from vanilla storage into the economy.
 * Vanilla does not expose a verifiable cross-file snapshot. */
public final class SourceCheckpoint {
	public static final String UNAVAILABLE = "The world could not be safely saved. No items were taken. Ask an admin if this persists.";
	public static final String BUSY = "The server is saving item trades. Try again in a moment.";
	private static final long MIN_INTERVAL_NANOS = 1_000_000_000L;
	private static final AtomicBoolean sourceWriteFailed = new AtomicBoolean();
	private static boolean saving;
	private static long lastCompleted = Long.MIN_VALUE;
	private static boolean refuseNextForTest;

	private SourceCheckpoint() {}

	public static void reset() {
		lastCompleted = Long.MIN_VALUE;
		saving = false;
		refuseNextForTest = false;
		sourceWriteFailed.set(false);
	}

	/** Called on save-worker threads as well as the server thread. */
	public static void sourceWriteFailed() {
		if (sourceWriteFailed.compareAndSet(false, true)) {
			EasyEconomyMod.LOGGER.error("Item intake disabled after a source storage write failed. Fix storage and restart before accepting trades.");
		}
	}

	public static void refuseNextForTesting() {
		if (!SelfTest.enabled()) throw new IllegalStateException("selftest only");
		refuseNextForTest = true;
	}

	/** Null means the flush returned without an observed write failure, not proof of a joint save. */
	public static String beforeIntake(MinecraftServer server) {
		if (server == null || !server.isSameThread() || sourceWriteFailed.get() || SharedConstants.DEBUG_DONT_SAVE_WORLD) return UNAVAILABLE;
		if (SelfTest.enabled() && refuseNextForTest) {
			refuseNextForTest = false;
			return UNAVAILABLE;
		}
		if (saving || (!SelfTest.enabled() && lastCompleted != Long.MIN_VALUE
				&& System.nanoTime() - lastCompleted < MIN_INTERVAL_NANOS)) return BUSY;
		for (var level : server.getAllLevels()) {
			if (level.noSave()) return UNAVAILABLE;
		}
		saving = true;
		try {
			// Do not save the acting inventory first. Vanilla's flush mode
			// waits on the chunk and entity storage queues; the return flag
			// alone is not a check for write failures (see the I/O hooks).
			if (!server.saveAllChunks(true, true, false) || sourceWriteFailed.get()) return UNAVAILABLE;
			for (var level : server.getAllLevels()) if (level.noSave()) return UNAVAILABLE;
			return null;
		} catch (RuntimeException ex) {
			sourceWriteFailed();
			EasyEconomyMod.LOGGER.error("World save barrier failed before accepting a trade", ex);
			return UNAVAILABLE;
		} finally {
			saving = false;
			lastCompleted = System.nanoTime();
		}
	}

	public static boolean sourceHealthVerified() { return !sourceWriteFailed.get(); }
}
