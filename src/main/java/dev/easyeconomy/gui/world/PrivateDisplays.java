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
import net.minecraft.network.syncher.SynchedEntityData;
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
import java.util.HashMap;
import java.util.Map;
import java.util.List;

/** Viewer-only scene. Displays are never tracked, saved, or added to the world. */
public final class PrivateDisplays {
	private static final int MAX_ELEMENTS = 640;
	private final ServerPlayer viewer;
	private final MenuPlane plane;
	private final List<Packet<? super ClientGamePacketListener>> packets = new ArrayList<>();
	private final List<Shown> visible = new ArrayList<>();
	private final List<Shown> queued = new ArrayList<>();
	/** Already hidden on the client, waiting to be removed. */
	private final java.util.ArrayDeque<List<Integer>> retiring = new java.util.ArrayDeque<>();
	private static final int RETIRE_TICKS = 4;
	private record Shown(int id, Entity entity, CompoundTag data, double x, double y, double depth, int piece) {
		Shown(int id, Entity entity, CompoundTag data, double x, double y, double depth) { this(id, entity, data, x, y, depth, -1); }
	}
	private final List<Shown> pinned = new ArrayList<>();

	public void pinLast() {
		pinned.add(queued.removeLast());
	}

	public PrivateDisplays(ServerPlayer viewer, MenuPlane plane) {
		this.viewer = viewer;
		this.plane = plane;
	}

	public void text(double x, double y, double depth, float scale, Component text, int background) {
		scale *= (float) MenuPlane.shrink(depth);
		CompoundTag data = flags(scale, scale, scale);
		data.store("text", ComponentSerialization.CODEC, viewer.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), text);
		data.putInt("background", background);
		data.putInt("line_width", 1024);
		// see_through text is dropped by clients joining through ViaBackwards
		data.putBoolean("see_through", false);
		data.putBoolean("default_background", false);
		add(new Display.TextDisplay(EntityTypes.TEXT_DISPLAY, viewer.level()), data, x, y, depth);
	}

	public void item(double x, double y, double depth, float width, float height, float thickness, ItemStack stack) {
		if (stack.isEmpty()) return;
		float k = (float) MenuPlane.shrink(depth);
		CompoundTag data = flags(width * k, height * k, thickness);
		data.store("item", ItemStack.CODEC, viewer.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), stack.copyWithCount(1));
		data.putString("item_display", "gui");
		add(new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, viewer.level()), data, x, y, depth);
	}

	/**
	 * An item drawn the way the inventory draws it: turned to face the viewer and
	 * pressed flat, so blocks can't stick out of the window or slide off their
	 * tile when the viewer looks from the side.
	 */
	public void icon(double x, double y, double depth, float size, ItemStack stack) {
		if (stack.isEmpty()) return;
		size *= (float) MenuPlane.shrink(depth);
		CompoundTag data = flags(size, size, Math.min(size * 0.05f, 0.0018f));
		data.store(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC, new Transformation(new Vector3f(),
				new Quaternionf(), new Vector3f(size, size, Math.min(size * 0.05f, 0.0018f)), new Quaternionf().rotationY((float) Math.PI)));
		data.store("item", ItemStack.CODEC, viewer.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), stack.copyWithCount(1));
		data.putString("item_display", "gui");
		add(new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, viewer.level()), data, x, y, depth);
	}

	/** Animate a single existing display, without replacing the backdrop or retriggering the intro. */
	public Runnable introCoin(double x, double y, double depth, float small, float large, float drop, ItemStack stack) {
		float k = (float) MenuPlane.shrink(depth);
		var entity = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, viewer.level());
		add(entity, introCoinData(small * k, 0, -0.60f, 0, stack), x, y, depth);
		return () -> {
			entity.getEntityData().packDirty(); // discard initial spawn state
			var target = introCoinData(large * k, -drop * k, 0, 10, stack);
			entity.load(TagValueInput.create(ProblemReporter.DISCARDING, viewer.registryAccess(), target));
			var updated = entity.getEntityData().packDirty();
			if (updated != null && !updated.isEmpty()) viewer.connection.send(new ClientboundSetEntityDataPacket(entity.getId(), updated));
		};
	}

	private CompoundTag introCoinData(float size, float drop, float roll, int duration, ItemStack stack) {
		float z = Math.min(size * 0.05f, 0.0018f);
		CompoundTag data = flags(size, size, z);
		data.store(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC, new Transformation(new Vector3f(0, drop, 0),
				new Quaternionf().rotationZ(roll), new Vector3f(size, size, z), new Quaternionf().rotationY((float) Math.PI)));
		data.putInt(Display.TAG_TRANSFORMATION_INTERPOLATION_DURATION, duration);
		data.putInt(Display.TAG_TRANSFORMATION_START_INTERPOLATION, duration == 0 ? -1 : 0);
		data.store("item", ItemStack.CODEC, viewer.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), stack);
		data.putString("item_display", "gui");
		return data;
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
		if (queued.size() + pinned.size() >= MAX_ELEMENTS) throw new IllegalStateException("world menu element budget exceeded");
		entity.load(TagValueInput.create(ProblemReporter.DISCARDING, viewer.registryAccess(), data));
		Vec3 p = plane.point(x, y, depth);
		queued.add(new Shown(entity.getId(), entity, data, x, y, depth));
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
		// Keep the viewer inside the client-only hitbox throughout the walk radius.
		// The actual eye ray and a fresh block clip still control every click.
		float diameter = (float) (WorldMenu.LEASH * 2 + 0.4);
		data.putFloat("width", diameter);
		data.putFloat("height", 3f);
		entity.load(TagValueInput.create(ProblemReporter.DISCARDING, viewer.registryAccess(), data));
		queued.add(new Shown(entity.getId(), entity, null, 0, 0, 0));
		packets.add(new ClientboundAddEntityPacket(entity.getId(), entity.getUUID(), eye.x, eye.y - 1.5, eye.z,
				0, 0, entity.getType(), 0, Vec3.ZERO, 0));
		var synced = entity.getEntityData().getNonDefaultValues();
		if (synced != null && !synced.isEmpty()) packets.add(new ClientboundSetEntityDataPacket(entity.getId(), synced));
		return entity.getId();
	}

	/**
	 * Swaps pages without a blank frame. A new display is first drawn on the
	 * client's next tick, while a removal takes effect at once, so removing the
	 * old page here would flash. Shrinking it to nothing is applied on that same
	 * tick; the hidden entities are removed a few server ticks later.
	 */
	public void publish() {
		List<Integer> old = new ArrayList<>();
		for (Shown shown : visible) {
			packets.add(hide(shown));
			old.add(shown.id());
		}
		if (!packets.isEmpty()) viewer.connection.send(new ClientboundBundlePacket(List.copyOf(packets)));
		if (!old.isEmpty()) {
			retiring.add(old);
			while (retiring.size() > RETIRE_TICKS) remove(retiring.poll());
		}
		visible.clear();
		visible.addAll(queued);
		queued.clear();
		packets.clear();
		age = 0;
	}

	private int age;

	/** Removes pages that have been hidden long enough. Call once per server tick. */
	public void tick() {
		if (retiring.isEmpty() || ++age < RETIRE_TICKS) return;
		while (!retiring.isEmpty()) remove(retiring.poll());
	}

	private ClientboundSetEntityDataPacket hide(Shown shown) {
		CompoundTag data = shown.data().copy();
		data.store(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC,
				new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(), new Quaternionf()));
		data.putInt(Display.TAG_TRANSFORMATION_INTERPOLATION_DURATION, 0);
		var synced = shown.entity().getEntityData();
		synced.packDirty();
		shown.entity().load(TagValueInput.create(ProblemReporter.DISCARDING, viewer.registryAccess(), data));
		return new ClientboundSetEntityDataPacket(shown.id(), synced.packDirty());
	}

	/** Drops hidden pages and the click box so only what is on screen is left to animate. */
	public void beginDismiss() {
		while (!retiring.isEmpty()) remove(retiring.poll());
		List<Integer> boxes = new ArrayList<>();
		pinned.removeIf(shown -> shown.data() == null && boxes.add(shown.id()));
		if (!boxes.isEmpty()) remove(boxes);
	}

	/**
	 * One step of the closing animation: the whole window scales about its centre.
	 * The start delta must differ between steps or the client never restarts.
	 */
	public void collapse(float scaleX, float scaleY, int ticks, int startDelta) {
		List<Packet<? super ClientGamePacketListener>> step = new ArrayList<>();
		for (List<Shown> group : List.of(pinned, visible)) for (Shown shown : group) {
			CompoundTag data = shown.data().copy();
			Transformation from = data.read(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC).orElseThrow();
			double unit = MenuPlane.UNIT * MenuPlane.shrink(shown.depth());
			Vector3f move = new Vector3f(from.translation()).add(
					(float) ((scaleX - 1) * (shown.x() - MenuPlane.WIDTH / 2.0) * unit),
					(float) ((scaleY - 1) * (MenuPlane.HEIGHT / 2.0 - shown.y()) * unit), 0);
			Vector3f size = new Vector3f(from.scale()).mul(scaleX, scaleY, 1);
			data.store(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC,
					new Transformation(move, new Quaternionf(from.leftRotation()), size, new Quaternionf(from.rightRotation())));
			data.putInt(Display.TAG_TRANSFORMATION_INTERPOLATION_DURATION, ticks);
			data.putInt(Display.TAG_TRANSFORMATION_START_INTERPOLATION, startDelta);
			var synced = shown.entity().getEntityData();
			synced.packDirty();
			shown.entity().load(TagValueInput.create(ProblemReporter.DISCARDING, viewer.registryAccess(), data));
			var changed = synced.packDirty();
			if (changed != null) step.add(new ClientboundSetEntityDataPacket(shown.id(), changed));
		}
		if (!step.isEmpty()) viewer.connection.send(new ClientboundBundlePacket(step));
	}

	/** Adds the whole sheet, already in the given frame. */
	public void paper(int frame) {
		shownFrame = frame;
		for (int i = 0; i < Paper.count(); i++) {
			CompoundTag data = sheet(i, frame, -1);
			var entity = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, viewer.level());
			add(entity, data, MenuPlane.WIDTH / 2.0, MenuPlane.HEIGHT / 2.0, 0);
			queued.set(queued.size() - 1, new Shown(entity.getId(), entity, data, 0, 0, 0, i));
		}
	}

	private CompoundTag sheet(int triangle, int frame, int startDelta) {
		CompoundTag data = flags(1, 1, 1);
		data.store(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC, Paper.piece(triangle, frame));
		data.putInt(Display.TAG_TRANSFORMATION_INTERPOLATION_DURATION, Paper.GLIDE);
		data.putInt(Display.TAG_TRANSFORMATION_START_INTERPOLATION, startDelta);
		ItemStack tile = new ItemStack(net.minecraft.world.item.Items.PAPER);
		tile.set(net.minecraft.core.component.DataComponents.ITEM_MODEL, net.minecraft.resources.Identifier.fromNamespaceAndPath(
				"easyeconomy", Paper.look(triangle, frame)));
		data.store("item", ItemStack.CODEC, viewer.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE), tile);
		data.putString("item_display", "gui");
		return data;
	}

	/** Ink stays on the paper while it is nearly flat and is lost in the creases after that. */
	private CompoundTag printed(Shown shown, int frame, int startDelta) {
		CompoundTag data = shown.data().copy();
		Transformation from = data.read(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC).orElseThrow();
		float x = (float) (shown.x() - MenuPlane.WIDTH / 2.0), y = (float) (MenuPlane.HEIGHT / 2.0 - shown.y());
		float lift = frame == 0 ? 0 : .004f;
		// A print follows one triangle only, so a plate wider than a cell would stick out as a shard.
		boolean plate = shown.entity() instanceof Display.ItemDisplay && from.scale().x() > MenuPlane.WIDTH * MenuPlane.UNIT / 16;
		var moved = frame <= (Paper.STYLE.equals("fold") ? plate ? 2 : 3 : plate ? 0 : 1)
				? new Transformation(Paper.under(x, y, frame).translate(0, 0, lift).mul(from.getMatrix()))
				: new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(), new Quaternionf());
		data.store(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC, moved);
		// Print that is appearing must not fly in from the middle.
		data.putInt(Display.TAG_TRANSFORMATION_INTERPOLATION_DURATION, shownFrame > 3 ? 0 : Paper.GLIDE);
		data.putInt(Display.TAG_TRANSFORMATION_START_INTERPOLATION, startDelta);
		return data;
	}

	private ClientboundSetEntityDataPacket change(Shown shown, CompoundTag data) {
		var synced = shown.entity().getEntityData();
		synced.packDirty();
		shown.entity().load(TagValueInput.create(ProblemReporter.DISCARDING, viewer.registryAccess(), data));
		var changed = synced.packDirty();
		return changed == null ? null : new ClientboundSetEntityDataPacket(shown.id(), changed);
	}

	/** Every synced field of a triangle in a frame. Nothing in it depends on the viewer, so it is built once. */
	private static final Map<Integer, List<SynchedEntityData.DataValue<?>>> SHEET = new HashMap<>();
	private Display.ItemDisplay scratch;

	private ClientboundSetEntityDataPacket sheetStep(Shown shown, int frame) {
		var values = SHEET.computeIfAbsent(frame * 4096 + shown.piece(), key -> bake(shown.piece(), frame));
		// A sent stack makes the client rebuild it. Only send it when the triangle's greys change.
		if (Paper.look(shown.piece(), frame).equals(Paper.look(shown.piece(), shownFrame)))
			values = values.stream().filter(v -> !(v.value() instanceof ItemStack)).toList();
		return new ClientboundSetEntityDataPacket(shown.id(), values);
	}

	private List<SynchedEntityData.DataValue<?>> bake(int triangle, int frame) {
		if (scratch == null) scratch = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, viewer.level());
		// Start from values no frame uses, so that every field of the frame reads as changed.
		CompoundTag other = flags(2, 2, 2);
		other.store(Display.TAG_TRANSFORMATION, Transformation.EXTENDED_CODEC, new Transformation(new Vector3f(9, 9, 9),
				new Quaternionf().rotationX(.3f), new Vector3f(2, 2, 2), new Quaternionf().rotationY(.3f)));
		other.putInt(Display.TAG_TRANSFORMATION_INTERPOLATION_DURATION, 7);
		other.putInt(Display.TAG_TRANSFORMATION_START_INTERPOLATION, 7);
		var input = viewer.registryAccess();
		scratch.load(TagValueInput.create(ProblemReporter.DISCARDING, input, other));
		scratch.getEntityData().packDirty();
		scratch.load(TagValueInput.create(ProblemReporter.DISCARDING, input, sheet(triangle, frame, 0)));
		var values = scratch.getEntityData().packDirty();
		return values == null ? List.of() : List.copyOf(values);
	}

	/** Prints the queued page onto the sheet before it is first drawn. */
	public void crumpleQueued(int frame) {
		for (Shown shown : queued) {
			if (shown.data() == null || shown.piece() >= 0) continue;
			var packet = change(shown, printed(shown, frame, -1));
			if (packet != null) packets.add(packet);
		}
	}

	/** The frame the client has, so unchanged greys stay off the wire. */
	private int shownFrame;

	/** Moves the sheet and its print to one baked frame. */
	public void fold(int frame) {
		long started = System.nanoTime();
		List<Packet<? super ClientGamePacketListener>> step = new ArrayList<>();
		for (List<Shown> group : List.of(pinned, visible)) for (Shown shown : group) {
			if (shown.data() == null) continue;
			// Ink that is hidden and stays hidden has nothing to send.
			if (shown.piece() < 0 && frame > 3 && shownFrame > 3) continue;
			var packet = shown.piece() >= 0 ? sheetStep(shown, frame) : change(shown, printed(shown, frame, 0));
			if (packet != null) step.add(packet);
		}
		shownFrame = frame;
		if (!step.isEmpty()) viewer.connection.send(new ClientboundBundlePacket(step));
		if (Boolean.getBoolean("easyeconomy.paperStats")) {
			long work = System.nanoTime() - started;
			var buffer = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), viewer.registryAccess());
			for (var packet : step) ClientboundSetEntityDataPacket.STREAM_CODEC.encode(buffer, (ClientboundSetEntityDataPacket) packet);
			dev.easyeconomy.EasyEconomyMod.LOGGER.info("PAPERSTAT frame {} packets {} bytes {} micros {}", frame, step.size(), buffer.readableBytes(), work / 1000);
			buffer.release();
		}
	}

	/** Once flat, trades the sheet for the queued backplate on one client tick. */
	public void paperToBackplate() {
		List<Integer> old = new ArrayList<>();
		for (Shown shown : visible) if (shown.piece() >= 0) {
			packets.add(hide(shown));
			old.add(shown.id());
		}
		visible.removeIf(shown -> shown.piece() >= 0);
		viewer.connection.send(new ClientboundBundlePacket(List.copyOf(packets)));
		packets.clear();
		pinned.addAll(queued);
		queued.clear();
		retiring.add(old);
		age = 0;
	}

	/** Trades the plain backplate for the sheet on one client tick, with the contents left in place. */
	public void cutIntoPaper() {
		List<Integer> old = new ArrayList<>();
		var keep = new ArrayList<>(visible);
		visible.clear();
		paper(0);
		for (Shown shown : pinned) if (shown.data() != null) {
			packets.add(hide(shown));
			old.add(shown.id());
		}
		pinned.removeIf(shown -> shown.data() != null);
		viewer.connection.send(new ClientboundBundlePacket(List.copyOf(packets)));
		packets.clear();
		retiring.add(old);
		visible.addAll(keep);
		visible.addAll(queued);
		queued.clear();
		age = 0;
	}

	public void close() {
		List<Integer> all = new ArrayList<>();
		for (Shown shown : pinned) all.add(shown.id());
		for (Shown shown : visible) all.add(shown.id());
		retiring.forEach(all::addAll);
		if (!all.isEmpty()) remove(all);
		retiring.clear();
		pinned.clear();
		visible.clear();
		queued.clear();
		packets.clear();
	}

	private void remove(List<Integer> ids) {
		viewer.connection.send(new ClientboundRemoveEntitiesPacket(ids.stream().mapToInt(Integer::intValue).toArray()));
	}
}
