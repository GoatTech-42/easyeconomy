package dev.easyeconomy.gui.world;

import com.mojang.math.Transformation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** Viewer-only scene. Displays are never tracked, saved, or added to the world. */
public final class PrivateDisplays {
	private static final int MAX_ELEMENTS = 192;
	private final ServerPlayer viewer;
	private final MenuPlane plane;
	private final List<Packet<? super ClientGamePacketListener>> packets = new ArrayList<>();
	private final List<Integer> visible = new ArrayList<>();
	private final List<Integer> queued = new ArrayList<>();

	public PrivateDisplays(ServerPlayer viewer, MenuPlane plane) {
		this.viewer = viewer;
		this.plane = plane;
	}

	public void text(double x, double y, double depth, float scale, Component text, int background) {
		CompoundTag data = flags(scale, scale, scale);
		data.store("text", ComponentSerialization.CODEC, viewer.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), text);
		data.putInt("background", background);
		data.putInt("line_width", 1024);
		data.putBoolean("see_through", true);
		data.putBoolean("default_background", false);
		add(new Display.TextDisplay(EntityTypes.TEXT_DISPLAY, viewer.level()), data, x, y, depth);
	}

	public void item(double x, double y, double depth, float scale, ItemStack stack) {
		item(x, y, depth, scale, scale, scale, stack);
	}

	public void item(double x, double y, double depth, float width, float height, float thickness, ItemStack stack) {
		if (stack.isEmpty()) return;
		CompoundTag data = flags(width, height, thickness);
		data.store("item", ItemStack.CODEC, viewer.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), stack.copyWithCount(1));
		data.putString("item_display", "gui");
		add(new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, viewer.level()), data, x, y, depth);
	}

	private static CompoundTag flags(float width, float height, float thickness) {
		CompoundTag data = new CompoundTag();
		data.store(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC,
				new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(width, height, thickness), new Quaternionf()));
		CompoundTag light = new CompoundTag();
		light.putInt("block", 15);
		light.putInt("sky", 15);
		data.put(Display.TAG_BRIGHTNESS, light);
		return data;
	}

	private void add(Entity entity, CompoundTag data, double x, double y, double depth) {
		if (queued.size() >= MAX_ELEMENTS) throw new IllegalStateException("world menu element budget exceeded");
		entity.load(TagValueInput.create(ProblemReporter.DISCARDING, viewer.registryAccess(), data));
		Vec3 p = plane.point(x, y, depth);
		queued.add(entity.getId());
		packets.add(new ClientboundAddEntityPacket(entity.getId(), entity.getUUID(), p.x, p.y, p.z,
				-plane.pitch(), plane.yaw() - 180, entity.getType(), 0, Vec3.ZERO, plane.yaw() - 180));
		var synced = entity.getEntityData().getNonDefaultValues();
		if (synced != null && !synced.isEmpty()) packets.add(new ClientboundSetEntityDataPacket(entity.getId(), synced));
	}

	/**
	 * A clickable box around the viewer's eye: every click lands on it wherever
	 * they aim, so nothing behind the menu can be hit, and empty hands work.
	 */
	public int hitbox(Vec3 eye) {
		var entity = new net.minecraft.world.entity.Interaction(EntityTypes.INTERACTION, viewer.level());
		CompoundTag data = new CompoundTag();
		// The viewer can sidestep a little, while always remaining inside the
		// hitbox (the server still projects the actual eye ray onto the panel).
		data.putFloat("width", 3f);
		data.putFloat("height", 3f);
		entity.load(TagValueInput.create(ProblemReporter.DISCARDING, viewer.registryAccess(), data));
		queued.add(entity.getId());
		packets.add(new ClientboundAddEntityPacket(entity.getId(), entity.getUUID(), eye.x, eye.y - 1.5, eye.z,
				0, 0, entity.getType(), 0, Vec3.ZERO, 0));
		var synced = entity.getEntityData().getNonDefaultValues();
		if (synced != null && !synced.isEmpty()) packets.add(new ClientboundSetEntityDataPacket(entity.getId(), synced));
		return entity.getId();
	}

	public void publish() {
		if (!visible.isEmpty()) packets.addFirst(removeVisible());
		if (!packets.isEmpty()) viewer.connection.send(new ClientboundBundlePacket(List.copyOf(packets)));
		visible.clear();
		visible.addAll(queued);
		queued.clear();
		packets.clear();
	}

	public void close() {
		if (!visible.isEmpty()) viewer.connection.send(removeVisible());
		visible.clear();
		queued.clear();
		packets.clear();
	}

	private ClientboundRemoveEntitiesPacket removeVisible() {
		return new ClientboundRemoveEntitiesPacket(visible.stream().mapToInt(Integer::intValue).toArray());
	}
}
