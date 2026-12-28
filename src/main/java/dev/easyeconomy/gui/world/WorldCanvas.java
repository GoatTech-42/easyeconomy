package dev.easyeconomy.gui.world;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** The visual primitives for the floating economy window. Coordinates are in design units. */
public final class WorldCanvas {
	public enum Surface { BACKPLATE, TILE, SELECTED, BUTTON, PRIMARY, DETAIL, BAR }
	public static final int WHITE = 0xf4f4f6;
	public static final int SUBTLE = 0xaaaaaf;
	public static final int INK = 0x151517;
	private final PrivateDisplays scene;

	public WorldCanvas(PrivateDisplays scene) {
		this.scene = scene;
	}

	public void panel(int x, int y, int w, int h, double depth, Surface surface) {
		ItemStack tile = new ItemStack(Items.PAPER);
		tile.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("easyeconomy", "world/" + surface.name().toLowerCase(java.util.Locale.ROOT) + "_" + w + "x" + h));
		scene.item(x + w / 2.0, y + h / 2.0, depth, units(w), units(h), 0.01f, tile);
	}

	public void text(int x, int y, double depth, String message, int size, int color) {
		Component text = Component.literal(message).withStyle(style -> style.withColor(color)
				.withFont(new net.minecraft.network.chat.FontDescription.Resource(Identifier.fromNamespaceAndPath("easyeconomy", "world"))));
		// Display text is ten layout pixels high per line and anchors at its bottom; the
		// capitals sit above that line's middle, so drop it to centre them on y.
		scene.text(x, y + size * 0.64, depth, (float)(MenuPlane.UNIT * size / 0.25), text, 0);
	}

	public void icon(int x, int y, double depth, int size, ItemStack stack) {
		scene.item(x, y, depth, units(size), stack);
	}

	private static float units(int visual) {
		return (float) (visual * MenuPlane.UNIT);
	}
}
