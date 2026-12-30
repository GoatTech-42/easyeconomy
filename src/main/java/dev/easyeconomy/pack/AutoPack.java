package dev.easyeconomy.pack;

import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.config.ConfigManager;
import dev.easyeconomy.config.EeConfig;
import dev.easyeconomy.util.Bedrock;
import dev.easyeconomy.util.ClientSupport;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Gives Java players the pack with nothing to set up: it is offered when they
 * join, as its own optional server pack, and downloaded from the Minecraft port
 * through the address the player typed. A failed or refused download only means
 * chest menus.
 */
public final class AutoPack {
	public record Current(UUID id, String sha1, byte[] zip) {
	}

	private static final Map<Connection, String> ADDRESSES = Collections.synchronizedMap(new WeakHashMap<>());
	private static volatile Current current;

	private AutoPack() {
	}

	public static Current current() {
		return current;
	}

	public static String path(String sha1) {
		return "/easyeconomy/" + sha1 + ".zip";
	}

	/** Whether this server serves the download itself: off, or an external link, means no. */
	public static boolean serves() {
		EeConfig config = ConfigManager.get();
		return config.autoPack && config.packUrl.isEmpty();
	}

	/** What the Minecraft port answers for a request path. */
	public static byte[] file(String path) {
		Current pack = current;
		if (pack == null || !serves() || !path.equals(path(pack.sha1()))) {
			return null;
		}
		EasyEconomyMod.LOGGER.info("sending the resource pack to a player");
		return pack.zip();
	}

	/** Remembers the address this client used to reach the server. */
	public static void handshake(Connection connection, String host, int port) {
		String address = address(host, port);
		if (address != null) {
			ADDRESSES.put(connection, address);
		}
	}

	/** host:port for a URL, or null when the handshake name can't be one. */
	static String address(String host, int port) {
		if (host == null || port < 1 || port > 65535) {
			return null;
		}
		// proxies and mod loaders append data after a NUL
		int nul = host.indexOf('\0');
		if (nul >= 0) {
			host = host.substring(0, nul);
		}
		// newer clients send "resolved-name?_o=typed-address". The resolved name of a
		// typed IP is a reverse lookup, so use what was typed, except for a plain
		// domain on the default port, where the resolved name follows SRV records
		int query = host.indexOf('?');
		if (query >= 0) {
			String typed = null;
			for (String part : host.substring(query + 1).split("&")) {
				if (part.startsWith("_o=")) {
					try {
						typed = java.net.URLDecoder.decode(part.substring(3), StandardCharsets.UTF_8);
					} catch (IllegalArgumentException ignored) {
						// keep the resolved name
					}
				}
			}
			host = host.substring(0, query);
			if (typed != null) {
				var split = java.util.regex.Pattern.compile("(\\[[0-9A-Fa-f:.]+]|[^:\\[\\]]+)(?::(\\d{1,5}))?").matcher(typed);
				if (split.matches()) {
					String name = split.group(1);
					int typedPort = split.group(2) == null ? 25565 : Integer.parseInt(split.group(2));
					if (typedPort >= 1 && typedPort <= 65535
							&& (typedPort != 25565 || name.startsWith("[") || name.matches("\\d{1,3}(\\.\\d{1,3}){3}"))) {
						host = name;
						port = typedPort;
					}
				}
			}
		}
		// SRV targets arrive with the trailing dot
		while (host.endsWith(".")) {
			host = host.substring(0, host.length() - 1);
		}
		if (host.startsWith("[") && host.endsWith("]")) {
			host = host.substring(1, host.length() - 1);
		}
		if (!host.matches("[A-Za-z0-9._:-]{1,253}")) {
			return null;
		}
		return (host.indexOf(':') >= 0 ? "[" + host + "]" : host) + ":" + port;
	}

	/** Takes in a freshly built pack and, after a change, offers it to everyone online. */
	public static void update(MinecraftServer server, PackBuilder.Built built) {
		Current old = current;
		Current next = null;
		if (built != null) {
			try {
				next = new Current(UUID.nameUUIDFromBytes(("easyeconomy:" + built.sha1()).getBytes(StandardCharsets.UTF_8)),
						built.sha1(), Files.readAllBytes(built.zip()));
			} catch (Exception e) {
				EasyEconomyMod.LOGGER.error("could not read the resource pack for players", e);
			}
		}
		current = next;
		if (server == null) {
			return;
		}
		boolean changed = old != null && (next == null || !old.sha1().equals(next.sha1()) || !ConfigManager.get().autoPack);
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (changed) {
				player.connection.send(new ClientboundResourcePackPopPacket(Optional.of(old.id())));
			}
			if (old == null || changed) {
				offer(server, player, ((dev.easyeconomy.gui.world.WorldPack.ConnectionView) player.connection).easyeconomy$connection());
			}
		}
	}

	public static void offer(MinecraftServer server, ServerPlayer player, Connection connection) {
		Current pack = current;
		EeConfig config = ConfigManager.get();
		if (pack == null || !config.autoPack || !(config.worldMenus || config.guiTheme || config.guiTitleBadge)
				|| Bedrock.isBedrock(player.getUUID()) || !ClientSupport.drawsWorldMenu(player.getUUID())) {
			return;
		}
		// already set up by hand in server.properties: don't send it twice
		var manual = server.getServerResourcePack().orElse(null);
		if (manual != null && manual.hash().equalsIgnoreCase(pack.sha1())) {
			return;
		}
		String url = config.packUrl;
		if (url.isEmpty()) {
			String address = ADDRESSES.get(connection);
			if (address == null) {
				return;
			}
			url = "http://" + address + path(pack.sha1());
		}
		dev.easyeconomy.gui.world.WorldPack.offered(connection, pack.id());
		player.connection.send(new ClientboundResourcePackPushPacket(pack.id(), url, pack.sha1(), false,
				Optional.of(Component.literal("EasyEconomy menu textures. Without them you get chest menus."))));
	}
}
