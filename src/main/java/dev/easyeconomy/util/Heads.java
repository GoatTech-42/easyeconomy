package dev.easyeconomy.util;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;

/** Player heads that carry the skin, resolved here so older clients get it too. */
public final class Heads {
	private Heads() { }

	private static final Map<UUID, ResolvableProfile> CACHE = new ConcurrentHashMap<>();

	public static ItemStack of(MinecraftServer server, UUID id) {
		var online = server.getPlayerList().getPlayer(id);
		if (online != null) CACHE.put(id, ResolvableProfile.createResolved(online.getGameProfile()));
		var profile = CACHE.computeIfAbsent(id, key -> {
			var pending = ResolvableProfile.createUnresolved(key);
			// Shows the default skin until the lookup answers; later opens use the real one.
			pending.resolveProfile(server.services().profileResolver())
					.thenAccept(found -> CACHE.put(key, ResolvableProfile.createResolved(found)));
			return pending;
		});
		var head = new ItemStack(Items.PLAYER_HEAD);
		head.set(DataComponents.PROFILE, profile);
		return head;
	}
}
