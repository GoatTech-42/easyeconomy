import dev.easyeconomy.pack.BedrockMapping;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

// Icon coverage guarantee, both directions, against the real sources.
// v1.3.1 shipped menus whose icons were missing from the built pack
// (players saw the magenta/black missing texture); this test fails the
// build if that can ever happen again:
//
// 1. every gui icon model the menu code references (the 4-arg
//    MenuGui.display(item, "model", name, lore) form, and any
//    "easyeconomy:gui/<model>" literal) is listed in
//    BedrockMapping.GUI_ICONS - the list the pack builder and the bedrock
//    mapping are generated from
// 2. every GUI_ICONS model actually ships its three pack files in the
//    bundled resource tree (item definition, model, texture), and the
//    texture is a 16x16 png
//
// Runs from the project root (gradle JavaExec workingDir), reading the
// sources directly so there is no compiled-artifact drift.
public final class TestGuiIconCoverage {
	private static int checks;

	// display(<something>, "model", "...") - the 4-arg icon form only. The
	// 3-arg display(item, name, lore) has a string followed by a list, so
	// requiring a second string right after the model keeps plain-name
	// calls out. DOTALL: some calls wrap across lines.
	private static final Pattern DISPLAY_ICON = Pattern.compile(
			"display\\s*\\([^;]*?,\\s*\"([a-z0-9_]+)\"\\s*,\\s*\"", Pattern.DOTALL);
	private static final Pattern GUI_LITERAL = Pattern.compile("easyeconomy:gui/([a-z0-9_]+)");
	// AdminConfigGui field declarations pass the icon after the carrier
	// item constant, and its toggle pair is two plain literals
	private static final Pattern FIELD_ICON = Pattern.compile(
			"new Field\\([^;]*?Items\\.[A-Z_]+,\\s*\"([a-z0-9_]+)\"", Pattern.DOTALL);
	private static final Pattern TOGGLE_ICON = Pattern.compile("\"(toggle_on|toggle_off)\"");

	public static void main(String[] args) throws Exception {
		Path src = Path.of("src", "main", "java");
		check("source tree present", Files.isDirectory(src));

		Set<String> known = new LinkedHashSet<>();
		for (BedrockMapping.GuiIcon icon : BedrockMapping.GUI_ICONS) {
			known.add(icon.model());
		}
		check("icon list not empty", known.size() >= 10);
		check("icon models unique", known.size() == BedrockMapping.GUI_ICONS.size());

		Set<String> referenced = new LinkedHashSet<>();
		try (Stream<Path> walk = Files.walk(src)) {
			for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
				String text = Files.readString(file);
				Matcher m = DISPLAY_ICON.matcher(text);
				while (m.find()) {
					referenced.add(m.group(1));
				}
				m = GUI_LITERAL.matcher(text);
				while (m.find()) {
					referenced.add(m.group(1));
				}
				m = FIELD_ICON.matcher(text);
				while (m.find()) {
					referenced.add(m.group(1));
				}
				m = TOGGLE_ICON.matcher(text);
				while (m.find()) {
					referenced.add(m.group(1));
				}
			}
		}
		check("menus reference icons", referenced.size() >= 10);
		List<String> missing = new ArrayList<>();
		for (String model : referenced) {
			if (!known.contains(model)) {
				missing.add(model);
			}
		}
		check("every referenced icon is in GUI_ICONS (missing: " + missing + ")", missing.isEmpty());

		Path packRoot = Path.of("src", "main", "resources", "resourcepacks", "gui",
				"assets", "easyeconomy");
		// no vanilla overrides: the pack must only carry assets/easyeconomy.
		// v1.4.0 reskinned assets/minecraft/textures/gui/container/
		// generic_54.png and every plain chest in the world drew our skin
		Path vanilla = Path.of("src", "main", "resources", "resourcepacks", "gui",
				"assets", "minecraft");
		check("pack has no assets/minecraft overrides", !Files.exists(vanilla)
				|| Files.walk(vanilla).noneMatch(Files::isRegularFile));
		for (BedrockMapping.GuiIcon icon : BedrockMapping.GUI_ICONS) {
			String model = icon.model();
			check("carrier is an item id: " + model, icon.carrier().startsWith("minecraft:"));
			check("bedrock id set: " + model, icon.bedrockId() != null && !icon.bedrockId().isBlank());
			Path item = packRoot.resolve(Path.of("items", "gui", model + ".json"));
			Path modelFile = packRoot.resolve(Path.of("models", "item", "gui", model + ".json"));
			Path texture = packRoot.resolve(Path.of("textures", "item", "gui", model + ".png"));
			check("pack item file: " + model, Files.isRegularFile(item));
			check("pack model file: " + model, Files.isRegularFile(modelFile));
			check("pack texture file: " + model, Files.isRegularFile(texture));
			if (Files.isRegularFile(texture)) {
				byte[] png = Files.readAllBytes(texture);
				// png header: 8-byte signature, then IHDR length+type, then
				// width and height as big-endian ints at bytes 16..23
				check("texture is 16x16: " + model, png.length > 24
						&& intAt(png, 16) == 16 && intAt(png, 20) == 16);
			}
			if (Files.isRegularFile(item)) {
				check("item file points at the model: " + model,
						Files.readString(item).contains("easyeconomy:item/gui/" + model));
			}
			if (Files.isRegularFile(modelFile)) {
				check("model file points at the texture: " + model,
						Files.readString(modelFile).contains("easyeconomy:item/gui/" + model));
			}
		}
		System.out.println("PASS " + checks + " assertions");
	}

	private static int intAt(byte[] data, int offset) {
		return ((data[offset] & 0xff) << 24) | ((data[offset + 1] & 0xff) << 16)
				| ((data[offset + 2] & 0xff) << 8) | (data[offset + 3] & 0xff);
	}

	private static void check(String name, boolean ok) {
		checks++;
		if (!ok) {
			System.out.println("FAIL: " + name);
			System.exit(1);
		}
	}
}
