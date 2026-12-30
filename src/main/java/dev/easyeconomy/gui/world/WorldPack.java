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

	public static void response(MinecraftServer server, Object listener, Connection connection, ServerboundResourcePackPacket packet) {
		var built = dev.easyeconomy.pack.AutoPack.current();
		if (built == null) return;
		var manual = server.getServerResourcePack().orElse(null);
		boolean ours = built.id().equals(packet.id())
				|| manual != null && manual.id().equals(packet.id()) && manual.hash().equalsIgnoreCase(built.sha1());
		if (!ours) return;
		notice(server, listener, connection, packet);
		switch (packet.action()) {
			case SUCCESSFULLY_LOADED -> LOADED.put(connection, built.sha1());
			case ACCEPTED, DOWNLOADED -> { }
			default -> LOADED.remove(connection);
		}
	}

	/** Why a player is on chest menus, waiting for them to be in the world. */
	private static final Map<Connection, String> UNTOLD = Collections.synchronizedMap(new WeakHashMap<>());
	private static final Map<Connection, Boolean> TOLD = Collections.synchronizedMap(new WeakHashMap<>());

	/** The pack each connection was offered and has not finished answering for. */
	private static final Map<Connection, java.util.UUID> OFFERED = Collections.synchronizedMap(new WeakHashMap<>());

	public static void offered(Connection connection, java.util.UUID id) {
		OFFERED.put(connection, id);
	}

	/** Acts once per offer, on its first final answer, and only for the player who answered. */
	private static void notice(MinecraftServer server, Object listener, Connection connection, ServerboundResourcePackPacket packet) {
		var action = packet.action();
		if (action == ServerboundResourcePackPacket.Action.ACCEPTED || action == ServerboundResourcePackPacket.Action.DOWNLOADED) return;
		var built = dev.easyeconomy.pack.AutoPack.current();
		// our own offer is answered once; a pack set up in server.properties is deduped by TOLD
		if (built != null && built.id().equals(packet.id()) && !OFFERED.remove(connection, packet.id())) return;
		String reason = switch (action) {
			case DECLINED -> "You declined the EasyEconomy resource pack, so the shop opens as a chest menu. "
					+ "To get the floating shop, set Server Resource Packs to Enabled for this server and rejoin.";
			case FAILED_DOWNLOAD, FAILED_RELOAD, INVALID_URL -> "The EasyEconomy resource pack didn't load, "
					+ "so the shop opens as a chest menu. Rejoin to try again.";
			default -> null;
		};
		if (reason == null || !dev.easyeconomy.config.ConfigManager.get().worldMenus || TOLD.containsKey(connection)
				|| UNTOLD.putIfAbsent(connection, reason) != null) return;
		// this can arrive on the network thread; before joining there is no player yet and JOIN tells them
		if (listener instanceof net.minecraft.server.network.ServerGamePacketListenerImpl game) {
			server.execute(() -> tell(game.player));
		}
	}

	/** Sends a waiting explanation to this player only, once per connection. */
	public static void tell(ServerPlayer player) {
		if (player.connection == null) return;
		Connection connection = ((ConnectionView) player.connection).easyeconomy$connection();
		String reason = UNTOLD.remove(connection);
		if (reason == null || !dev.easyeconomy.util.ClientSupport.drawsWorldMenu(player.getUUID())
				|| Bedrock.isBedrock(player.getUUID()) || TOLD.put(connection, true) != null) return;
		player.sendSystemMessage(net.minecraft.network.chat.Component.literal(reason)
				.withStyle(net.minecraft.ChatFormatting.YELLOW));
	}

	/** True only when the player reports loading this server build's EasyEconomy pack. */
	public static boolean matchingPackLoaded(ServerPlayer player) {
		var pack = EasyEconomyMod.pack();
		if (pack == null || player.connection == null || Bedrock.isBedrock(player.getUUID())) return false;
		return pack.sha1().equalsIgnoreCase(LOADED.get(((ConnectionView) player.connection).easyeconomy$connection()));
	}

	public static boolean loaded(ServerPlayer player) {
		return dev.easyeconomy.util.ClientSupport.drawsWorldMenu(player.getUUID()) && matchingPackLoaded(player);
	}
}
