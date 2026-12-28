package dev.easyeconomy.gui.world;

import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.util.Bedrock;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/** Remembers the verified EasyEconomy pack across the configuration/play boundary. */
public final class WorldPack {
	public interface ConnectionView { Connection easyeconomy$connection(); }

	private static final Map<Connection, String> LOADED = Collections.synchronizedMap(new WeakHashMap<>());

	public static void response(MinecraftServer server, Connection connection, ServerboundResourcePackPacket packet) {
		var pack = server.getServerResourcePack().orElse(null);
		if (pack == null || !pack.id().equals(packet.id())) return;
		switch (packet.action()) {
			case SUCCESSFULLY_LOADED -> LOADED.put(connection, pack.hash());
			case ACCEPTED, DOWNLOADED -> { }
			default -> LOADED.remove(connection);
		}
	}

	/** True when the client reports the server's resource pack as loaded, whichever file it is. */
	public static boolean serverPackLoaded(ServerPlayer player) {
		return player.connection != null
				&& LOADED.containsKey(((ConnectionView) player.connection).easyeconomy$connection());
	}

	public static boolean loaded(ServerPlayer player) {
		var pack = EasyEconomyMod.pack();
		if (pack == null || player.connection == null || Bedrock.isBedrock(player.getUUID())
				|| !dev.easyeconomy.util.ClientSupport.nativeVersion(player.getUUID())) return false;
		return pack.sha1().equalsIgnoreCase(LOADED.get(((ConnectionView) player.connection).easyeconomy$connection()));
	}
}
