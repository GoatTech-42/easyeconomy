package dev.easyeconomy.util;

import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.selftest.SelfTest;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.SharedConstants;
import net.minecraft.server.MinecraftServer;

/** Best-effort vanilla world flush before saving inventories in an item trade.
 * Vanilla does not expose a verifiable cross-file snapshot. */
public final class SourceCheckpoint {
	public static final String UNAVAILABLE = "The world could not be safely saved. No trade was made. Ask an admin if this persists.";
	public static final String BUSY = "The server is saving item trades. Try again in a moment.";
	private static final long MIN_INTERVAL_NANOS = 1_000_000_000L;
	private static final AtomicBoolean sourceWriteFailed = new AtomicBoolean();
	private static boolean saving;
	private static Trade active;
	private static long lastCompleted = Long.MIN_VALUE;
	private static boolean refuseNextForTest;
	private static Long rateClockForTest;

	private SourceCheckpoint() {}

	public static void reset() {
		lastCompleted = Long.MIN_VALUE;
		saving = false;
		active = null;
		refuseNextForTest = false;
		rateClockForTest = null;
		sourceWriteFailed.set(false);
	}

	/** Called on save-worker threads as well as the server thread. */
	public static void sourceWriteFailed() {
		if (sourceWriteFailed.compareAndSet(false, true)) {
			EasyEconomyMod.LOGGER.error("Item trades disabled after a source storage write failed. Fix storage and restart before accepting trades.");
		}
	}

	public static void refuseNextForTesting() {
		if (!SelfTest.enabled()) throw new IllegalStateException("selftest only");
		refuseNextForTest = true;
	}

	/** Run the real cooldown rule without depending on test wall-clock timing. */
	public static void rateClockForTesting(long nanos) {
		if (!SelfTest.enabled()) throw new IllegalStateException("selftest only");
		if (rateClockForTest == null) lastCompleted = Long.MIN_VALUE;
		rateClockForTest = nanos;
	}

	private static long rateNow() {
		return SelfTest.enabled() && rateClockForTest != null ? rateClockForTest : System.nanoTime();
	}

	/** One synchronous trade can reuse its own world flush, never another trade's. */
	public static final class Trade implements AutoCloseable {
		private final MinecraftServer server;
		private final String error;

		private Trade(MinecraftServer server, String error) {
			this.server = server;
			this.error = error;
		}

		public String error() { return error; }

		@Override
		public void close() {
			if (active == this) active = null;
		}
	}

	public static Trade begin(MinecraftServer server) {
		if (!writesAllowed(server)) return new Trade(server, UNAVAILABLE);
		if (saving || active != null) return new Trade(server, BUSY);
		if (SelfTest.enabled() && refuseNextForTest) {
			refuseNextForTest = false;
			return new Trade(server, UNAVAILABLE);
		}
		if ((!SelfTest.enabled() || rateClockForTest != null) && lastCompleted != Long.MIN_VALUE
				&& rateNow() - lastCompleted < MIN_INTERVAL_NANOS) return new Trade(server, BUSY);
		saving = true;
		try {
			// Match vanilla save-all order before trade effects: checkpoint
			// all online inventories, then flush dirty chunks and entities.
			// This is not atomic if interrupted between independent stores.
			if (!PlayerSaves.saveForWorldCheckpoint(server)) return new Trade(server, UNAVAILABLE);
			if (!server.saveAllChunks(true, true, false) || !writesAllowed(server)) return new Trade(server, UNAVAILABLE);
			return active = new Trade(server, null);
		} catch (RuntimeException ex) {
			sourceWriteFailed();
			EasyEconomyMod.LOGGER.error("World save barrier failed before accepting a trade", ex);
			return new Trade(server, UNAVAILABLE);
		} finally {
			saving = false;
			lastCompleted = rateNow();
		}
	}

	static boolean isBuildingWorldFlush(MinecraftServer server) {
		return server != null && server.isSameThread() && saving && active == null;
	}

	static boolean hasCurrentWorldFlush(MinecraftServer server) {
		return server != null && server.isSameThread() && active != null && active.server == server;
	}

	static boolean writesAllowed(MinecraftServer server) {
		if (server == null || !server.isSameThread() || sourceWriteFailed.get() || SharedConstants.DEBUG_DONT_SAVE_WORLD) return false;
		for (var level : server.getAllLevels()) if (level.noSave()) return false;
		return true;
	}
}
