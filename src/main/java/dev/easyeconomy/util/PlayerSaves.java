package dev.easyeconomy.util;

import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.selftest.SelfTest;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueOutput;

// Verifiable player-data saves. Vanilla's PlayerDataStorage.save catches
// every exception internally and returns normally, so calling saveAll()
// can never prove the data reached disk. This helper saves and then reads
// the .dat back, comparing the serialized inventory with the live one;
// it returns true only when the two match.
public final class PlayerSaves {
	// Selftest-only fault injection. WRITE_BUT_UNVERIFIED performs the real
	// save but reports the read-back as failed (the .dat reached disk while
	// the caller cannot prove it); SKIP_AND_UNVERIFIED performs no write and
	// reports failure (the silent-loss case). Both exist so the integration
	// suite can rehearse crash windows against the real services.
	public enum TestFault { WRITE_BUT_UNVERIFIED, SKIP_AND_UNVERIFIED }

	private static final Deque<TestFault> testScript = new ArrayDeque<>();

	private PlayerSaves() {
	}

	public static void scriptForTesting(TestFault... faults) {
		if (!SelfTest.enabled()) {
			throw new IllegalStateException("save fault injection is selftest-only");
		}
		testScript.clear();
		testScript.addAll(Arrays.asList(faults));
	}

	public static void clearTestScript() {
		testScript.clear();
	}

	public static boolean saveAllVerified(MinecraftServer server, ServerPlayer player) {
		return saveAndVerify(server, player, false);
	}

	/** After the world flush and the live removal, verify the current player files. */
	public static boolean saveSourceVerified(MinecraftServer server, ServerPlayer player) {
		if (!SourceCheckpoint.sourceHealthVerified()) return false;
		return saveAndVerify(server, player, true) && SourceCheckpoint.sourceHealthVerified();
	}

	private static boolean saveAndVerify(MinecraftServer server, ServerPlayer player, boolean source) {
		// the latch only fires while the selftest is enabled; a queued fault
		// must never leak into a normal server if the property went away
		TestFault fault = null;
		if (SelfTest.enabled()) {
			fault = testScript.poll();
		} else if (!testScript.isEmpty()) {
			testScript.clear();
		}
		if (fault == TestFault.SKIP_AND_UNVERIFIED) {
			EasyEconomyMod.LOGGER.error("player save skipped by selftest fault injection");
			return false;
		}
		try {
			server.getPlayerList().saveAll();
		} catch (Exception e) {
			EasyEconomyMod.LOGGER.error("forced player save threw", e);
			return false;
		}
		if (fault == TestFault.WRITE_BUT_UNVERIFIED) {
			EasyEconomyMod.LOGGER.error("player save read-back failed by selftest fault injection");
			return false;
		}
		if (!verifyOnDisk(server, player, source)) return false;
		if (source) {
			for (var other : server.getPlayerList().getPlayers()) {
				if (other != player && !verifyOnDisk(server, other, true)) return false;
			}
		}
		return true;
	}

	private static boolean verifyOnDisk(MinecraftServer server, ServerPlayer player, boolean force) {
		try {
			TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, player.registryAccess());
			player.getInventory().save(out.list("Inventory", net.minecraft.world.ItemStackWithSlot.CODEC));
			ListTag live = out.buildResult().getListOrEmpty("Inventory");
			// Only the primary file counts. Vanilla's load() can silently use the older backup.
			Path file = server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(player.getStringUUID() + ".dat");
			ListTag disk = NbtIo.readCompressed(file, NbtAccounter.create(32L * 1024 * 1024)).getListOrEmpty("Inventory");
			if (!live.equals(disk)) {
				EasyEconomyMod.LOGGER.error("player save verification failed: saved inventory does not match live for {}", player.getUUID());
				return false;
			}
			if (force) {
				try (var channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
					channel.force(true);
				}
			}
			return true;
		} catch (Exception e) {
			EasyEconomyMod.LOGGER.error("player save verification failed for {}", player.getUUID(), e);
			return false;
		}
	}
}
