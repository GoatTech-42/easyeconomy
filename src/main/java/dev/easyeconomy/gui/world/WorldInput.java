package dev.easyeconomy.gui.world;

import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Routes clicks on a viewer-only hitbox to that viewer's open menu. Server thread only. */
public final class WorldInput {
	private record Hitbox(ServerPlayer viewer, int entityId, Runnable click) { }

	private static final Map<UUID, Hitbox> OPEN = new ConcurrentHashMap<>();

	static void bind(ServerPlayer viewer, int entityId, Runnable click) {
		OPEN.put(viewer.getUUID(), new Hitbox(viewer, entityId, click));
	}

	static void unbind(ServerPlayer viewer) {
		OPEN.remove(viewer.getUUID());
	}

	/** True when the packet was aimed at the menu and must not reach vanilla. */
	public static boolean click(ServerPlayer viewer, int entityId, boolean run) {
		Hitbox box = OPEN.get(viewer.getUUID());
		if (box == null || box.viewer() != viewer || box.entityId() != entityId) return false;
		if (run) box.click().run();
		return true;
	}
}
