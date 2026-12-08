package dev.easyeconomy.pack;

import dev.easyeconomy.currency.CurrencyMath;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Pure builders for the bedrock-side files (no minecraft imports, so the
// plain-java core tests can exercise them):
//
// - the geyser custom-item mapping (goes in geyser's custom_mappings
//   folder) tying every item_model the mod sets - the six menu button
//   icons and one coin model per configured denomination - to a bedrock
//   custom item identifier
// - the bedrock pack's manifest.json and textures/item_texture.json
//
// The textures themselves are the java pack's own pngs, copied into the
// mcpack at zip time by BedrockPackBuilder, so bedrock players see the
// same art java players get. What does NOT carry over is the font-drawn
// menu skin (background and title): bedrock clients cannot draw java font
// glyphs, so the menu frame stays vanilla on bedrock.
public final class BedrockMapping {
	private BedrockMapping() {
	}

	// One mapped menu button: the java carrier item the menu code puts in
	// the slot, the item_model it sets (easyeconomy:gui/<model>), the
	// bedrock custom item it becomes, and the fallback display name. The
	// carriers must match the menu code exactly (ShopGui, PlayerShopGui).
	public record GuiIcon(String carrier, String model, String bedrockId, String display) {
	}

	public static final List<GuiIcon> GUI_ICONS = List.of(
			new GuiIcon("minecraft:arrow", "back", "gui_back", "Back"),
			new GuiIcon("minecraft:arrow", "nav_prev", "gui_nav_prev", "Previous Page"),
			new GuiIcon("minecraft:arrow", "nav_next", "gui_nav_next", "Next Page"),
			new GuiIcon("minecraft:chest", "listings_all", "gui_listings_all", "All Listings"),
			new GuiIcon("minecraft:ender_chest", "listings_mine", "gui_listings_mine", "My Listings"),
			new GuiIcon("minecraft:gold_nugget", "balance", "gui_balance", "Balance"),
			new GuiIcon("minecraft:name_tag", "sell", "gui_sell", "List an Item"),
			new GuiIcon("minecraft:arrow", "plus", "gui_plus", "Raise Price"),
			new GuiIcon("minecraft:arrow", "minus", "gui_minus", "Lower Price"),
			new GuiIcon("minecraft:lime_dye", "confirm", "gui_confirm", "Confirm"),
			new GuiIcon("minecraft:feather", "edit", "gui_edit", "Edit"),
			new GuiIcon("minecraft:iron_nugget", "hash", "gui_hash", "Number"),
			new GuiIcon("minecraft:gold_ingot", "denoms", "gui_denoms", "Denominations"),
			new GuiIcon("minecraft:lever", "toggle_on", "gui_toggle_on", "Enabled"),
			new GuiIcon("minecraft:lever", "toggle_off", "gui_toggle_off", "Disabled"),
			new GuiIcon("minecraft:barrel", "server", "gui_server", "Pack Server"));

	// Texture stems the mcpack carries under textures/items/ for the menu
	// buttons (gui_back.png and friends).
	public static List<String> guiTextureStems() {
		List<String> stems = new ArrayList<>();
		for (GuiIcon icon : GUI_ICONS) {
			stems.add(icon.bedrockId());
		}
		return stems;
	}

	// Geyser custom-item mapping file (format_version 2). Every item_model
	// the mod can set, listed under its carrier item. currencyBaseItem must
	// be the resolved carrier (CurrencyItems falls back to paper when the
	// config value is unusable), because a carrier can only be a key once -
	// when the currency base item happens to equal a button carrier, the
	// definitions share one array.
	public static String mappingJson(String currencyBaseItem, List<Long> denominations,
			String currencySingular, String currencyPlural) {
		Map<String, List<String>> byCarrier = new LinkedHashMap<>();
		for (GuiIcon icon : GUI_ICONS) {
			byCarrier.computeIfAbsent(icon.carrier(), k -> new ArrayList<>())
					.add(definition("easyeconomy:gui/" + icon.model(),
							"easyeconomy:" + icon.bedrockId(), icon.display()));
		}
		List<Long> denoms = CurrencyMath.validate(denominations);
		java.util.Set<String> seenModels = new java.util.LinkedHashSet<>();
		for (long d : denoms) {
			String modelName = CurrencyMath.coinItemModelName(d, denoms);
			// ranks past the shipped art clamp onto coin_tier7, so several
			// configured values can share one model; geyser requires a unique
			// bedrock_identifier per definition, so the shared definition is
			// emitted once (the fallback display name is the first value's -
			// the live name always comes from the stack anyway)
			if (!seenModels.add(modelName)) {
				continue;
			}
			byCarrier.computeIfAbsent(currencyBaseItem, k -> new ArrayList<>())
					.add(definition("easyeconomy:" + modelName,
							"easyeconomy:" + modelName, coinDisplay(d, currencySingular, currencyPlural)));
		}
		StringBuilder out = new StringBuilder();
		out.append("{\n  \"format_version\": 2,\n  \"items\": {");
		boolean first = true;
		for (Map.Entry<String, List<String>> entry : byCarrier.entrySet()) {
			if (!first) {
				out.append(',');
			}
			first = false;
			out.append("\n    ").append(quote(entry.getKey())).append(": [");
			for (int i = 0; i < entry.getValue().size(); i++) {
				if (i > 0) {
					out.append(',');
				}
				out.append("\n      ").append(entry.getValue().get(i));
			}
			out.append("\n    ]");
		}
		out.append("\n  }\n}\n");
		return out.toString();
	}

	// One custom item definition. The icon shorthand must exist in the
	// pack's item_texture.json; it equals the bedrock identifier. No
	// creative_category: these are menu/currency items, not creative
	// inventory content.
	private static String definition(String model, String bedrockId, String display) {
		return "{\"type\": \"definition\", \"model\": " + quote(model)
				+ ", \"bedrock_identifier\": " + quote(bedrockId)
				+ ", \"display_name\": " + quote(display)
				+ ", \"bedrock_options\": {\"icon\": " + quote(bedrockId) + "}}";
	}

	// textures/item_texture.json inside the mcpack. One entry per bedrock
	// identifier: the six buttons, then one per coin item_model name,
	// pointed at the tier art the java pack uses for the same value.
	public static String itemTextureJson(List<Long> denominations) {
		StringBuilder out = new StringBuilder();
		out.append("{\n  \"resource_pack_name\": \"easyeconomy\",\n")
				.append("  \"texture_name\": \"atlas.items\",\n")
				.append("  \"texture_data\": {");
		boolean first = true;
		for (String stem : guiTextureStems()) {
			first = textureEntry(out, first, "easyeconomy:" + stem, "textures/items/" + stem);
		}
		List<Long> denoms = CurrencyMath.validate(denominations);
		java.util.Set<String> seenModels = new java.util.LinkedHashSet<>();
		for (long d : denoms) {
			String modelName = CurrencyMath.coinItemModelName(d, denoms);
			if (!seenModels.add(modelName)) {
				continue; // clamped tier shared with an earlier value, see mappingJson
			}
			String tierName = CurrencyMath.coinModelName(d, denoms);
			first = textureEntry(out, first, "easyeconomy:" + modelName, "textures/items/" + tierName);
		}
		out.append("\n  }\n}\n");
		return out.toString();
	}

	private static boolean textureEntry(StringBuilder out, boolean first, String shorthand, String path) {
		if (!first) {
			out.append(',');
		}
		out.append("\n    ").append(quote(shorthand)).append(": {\"textures\": [").append(quote(path)).append("]}");
		return false;
	}

	// manifest.json inside the mcpack. format_version 2, one resources
	// module. The uuids come from BedrockPackBuilder and change whenever
	// the pack content changes (see contentUuid), so a rebuilt pack always
	// reads as a new pack to bedrock clients instead of a stale cached one.
	public static String manifestJson(String headerUuid, String moduleUuid) {
		return "{\n  \"format_version\": 2,\n  \"header\": {\n"
				+ "    \"name\": \"EasyEconomy\",\n"
				+ "    \"description\": \"easyeconomy menu icons and coins for bedrock players (geyser)\",\n"
				+ "    \"uuid\": " + quote(headerUuid) + ",\n"
				+ "    \"version\": [1, 0, 0],\n"
				+ "    \"min_engine_version\": [1, 21, 50]\n"
				+ "  },\n"
				+ "  \"modules\": [\n"
				+ "    {\n"
				+ "      \"type\": \"resources\",\n"
				+ "      \"uuid\": " + quote(moduleUuid) + ",\n"
				+ "      \"version\": [1, 0, 0]\n"
				+ "    }\n  ]\n}\n";
	}

	// Deterministic uuid for a pack content hash: same content, same pack
	// identity; new content, a brand-new pack bedrock clients must fetch.
	public static String contentUuid(String kind, byte[] contentHash) {
		byte[] basis = ("easyeconomy-bedrock-" + kind + ":" + HexFormatHolder.toHex(contentHash))
				.getBytes(StandardCharsets.UTF_8);
		return UUID.nameUUIDFromBytes(basis).toString();
	}

	// Display fallback mirrors CurrencyItems: "Coin" / "5 Coins". The live
	// name always comes from the item stack itself; geyser shows this only
	// when a stack carries no name component.
	static String coinDisplay(long denomination, String singular, String plural) {
		return denomination == 1
				? capitalize(singular)
				: denomination + " " + capitalize(plural);
	}

	private static String capitalize(String text) {
		if (text == null || text.isEmpty()) {
			return "Coin";
		}
		return text.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + text.substring(1);
	}

	// Json string quoting for the fixed vocabulary used here (identifiers,
	// display names, config currency names). Escapes the json specials and
	// every control character below U+0020 as a unicode escape - a currency
	// name with a stray control char must still produce valid json.
	private static String quote(String value) {
		StringBuilder out = new StringBuilder(value.length() + 2);
		out.append('"');
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			switch (c) {
				case '"' -> out.append("\\\"");
				case '\\' -> out.append("\\\\");
				default -> {
					if (c < 0x20) {
						out.append("\\u");
						for (int shift = 12; shift >= 0; shift -= 4) {
							out.append(Character.forDigit((c >> shift) & 0xF, 16));
						}
					} else {
						out.append(c);
					}
				}
			}
		}
		out.append('"');
		return out.toString();
	}

	// Small inline hex helper so this class stays dependency-free for the
	// plain-java test harness.
	private static final class HexFormatHolder {
		static String toHex(byte[] bytes) {
			StringBuilder out = new StringBuilder(bytes.length * 2);
			for (byte b : bytes) {
				out.append(Character.forDigit((b >> 4) & 0xF, 16));
				out.append(Character.forDigit(b & 0xF, 16));
			}
			return out.toString();
		}
	}
}
