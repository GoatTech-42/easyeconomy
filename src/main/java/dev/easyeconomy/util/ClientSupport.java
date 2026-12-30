package dev.easyeconomy.util;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;

import java.util.UUID;

/**
 * What a Java client can draw. Without ViaVersion only clients on the server's
 * own version can connect. With it (ViaBackwards included) older and newer
 * clients join too, so ask Via which version each player is really on.
 */
public final class ClientSupport {
	/** Oldest client that gets the textured chest menus: 1.21.4, the first with item model definitions. */
	public static final int SKIN_MIN_PROTOCOL = 769;

	private ClientSupport() {
	}

	public static int serverProtocol() {
		return SharedConstants.getCurrentVersion().protocolVersion();
	}

	/** The client's protocol version, or -1 when ViaVersion is present but cannot say. */
	public static int protocol(UUID player) {
		if (!FabricLoader.getInstance().isModLoaded("viaversion")) return serverProtocol();
		try {
			Object api = Class.forName("com.viaversion.viaversion.api.Via").getMethod("getAPI").invoke(null);
			Object version = Class.forName("com.viaversion.viaversion.api.ViaAPI")
					.getMethod("getPlayerProtocolVersion", UUID.class).invoke(api, player);
			return (int) version.getClass().getMethod("getVersion").invoke(version);
		} catch (ReflectiveOperationException | RuntimeException e) {
			return -1;
		}
	}

	/** 1.21.2, the first version whose items can carry the item_model the menu panels use. */
	private static final int WORLD_MIN_PROTOCOL = 768;

	/** Whether this client can draw the floating menu; older ones get the chest menus. */
	public static boolean drawsWorldMenu(UUID player) {
		return protocol(player) >= WORLD_MIN_PROTOCOL;
	}
}
