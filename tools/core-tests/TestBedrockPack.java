import dev.easyeconomy.currency.CurrencyMath;
import dev.easyeconomy.pack.BedrockMapping;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Plain java harness for the bedrock pack builders (BedrockMapping). No
// minecraft, no framework: prints PASS and exits 0, or prints the failure
// and exits 1. Validates the geyser mapping and the mcpack's json files
// structurally (a small recursive-descent parser) and semantically against
// the menu code's carrier items and the coin tier rules.
public final class TestBedrockPack {
	private static int checks;
	private static final List<Long> DEFAULTS = List.of(1L, 5L, 10L, 50L, 100L);

	public static void main(String[] args) throws Exception {
		Map<String, Object> mapping = obj(BedrockMapping.mappingJson("minecraft:paper", DEFAULTS, "coin", "coins"));
		check("mapping format_version 2", num(mapping.get("format_version")) == 2);
		Map<String, Object> items = cast(mapping.get("items"));

		// the menu buttons sit on the carriers the menu code uses
		check("arrow carrier present", items.containsKey("minecraft:arrow"));
		check("chest carrier present", items.containsKey("minecraft:chest"));
		check("ender chest carrier present", items.containsKey("minecraft:ender_chest"));
		check("gold nugget carrier present", items.containsKey("minecraft:gold_nugget"));
		List<Object> arrows = list(items.get("minecraft:arrow"));
		check("five arrow button definitions", arrows.size() == 5);
		check("back model", str(cast(arrows.get(0)).get("model")).equals("easyeconomy:gui/back"));
		check("nav_prev model", str(cast(arrows.get(1)).get("model")).equals("easyeconomy:gui/nav_prev"));
		check("nav_next model", str(cast(arrows.get(2)).get("model")).equals("easyeconomy:gui/nav_next"));
		check("plus model", str(cast(arrows.get(3)).get("model")).equals("easyeconomy:gui/plus"));
		check("minus model", str(cast(arrows.get(4)).get("model")).equals("easyeconomy:gui/minus"));
		check("listings_all carrier",
				str(cast(list(items.get("minecraft:chest")).get(0)).get("model")).equals("easyeconomy:gui/listings_all"));
		check("listings_mine carrier",
				str(cast(list(items.get("minecraft:ender_chest")).get(0)).get("model")).equals("easyeconomy:gui/listings_mine"));
		check("balance carrier",
				str(cast(list(items.get("minecraft:gold_nugget")).get(0)).get("model")).equals("easyeconomy:gui/balance"));
		check("sell carrier",
				str(cast(list(items.get("minecraft:name_tag")).get(0)).get("model")).equals("easyeconomy:gui/sell"));
		check("confirm carrier",
				str(cast(list(items.get("minecraft:lime_dye")).get(0)).get("model")).equals("easyeconomy:gui/confirm"));

		// coins ride the resolved currency base item, one definition per
		// configured denomination, named like the java item_model
		List<Object> coins = list(items.get("minecraft:paper"));
		check("five default coin definitions", coins.size() == 5);
		String[] expectedModels = {"coin_1", "coin_5", "coin_10", "coin_50", "coin_100"};
		for (int i = 0; i < expectedModels.length; i++) {
			Map<String, Object> def = cast(coins.get(i));
			check("coin model " + expectedModels[i],
					str(def.get("model")).equals("easyeconomy:" + expectedModels[i]));
			check("coin id " + expectedModels[i],
					str(def.get("bedrock_identifier")).equals("easyeconomy:" + expectedModels[i]));
		}
		check("coin display singular",
				str(cast(coins.get(0)).get("display_name")).equals("Coin"));
		check("coin display plural",
				str(cast(coins.get(1)).get("display_name")).equals("5 Coins"));

		// every definition is well-formed for geyser: definition type,
		// identifier outside the minecraft namespace, icon set to the id
		for (Map.Entry<String, Object> entry : items.entrySet()) {
			check("carrier is a minecraft item: " + entry.getKey(), entry.getKey().startsWith("minecraft:"));
			for (Object raw : list(entry.getValue())) {
				Map<String, Object> def = cast(raw);
				check("definition type", str(def.get("type")).equals("definition"));
				String id = str(def.get("bedrock_identifier"));
				check("bedrock id namespace", id.startsWith("easyeconomy:"));
				check("bedrock id charset", id.matches("[a-z0-9_.:/-]+"));
				Map<String, Object> options = cast(def.get("bedrock_options"));
				check("icon equals bedrock id", str(options.get("icon")).equals(id));
				check("no creative category", !options.containsKey("creative_category"));
			}
		}

		// custom denominations follow CurrencyMath's model names
		List<Long> custom = List.of(1L, 3L, 7L);
		Map<String, Object> customMapping = obj(BedrockMapping.mappingJson("minecraft:paper", custom, "coin", "coins"));
		List<Object> customCoins = list(cast(customMapping.get("items")).get("minecraft:paper"));
		check("custom coin_1 kept", str(cast(customCoins.get(0)).get("model")).equals("easyeconomy:coin_1"));
		check("custom 3 uses tier1", str(cast(customCoins.get(1)).get("model")).equals("easyeconomy:coin_tier1"));
		check("custom 7 uses tier2", str(cast(customCoins.get(2)).get("model")).equals("easyeconomy:coin_tier2"));

		// a currency base item that collides with a button carrier merges
		// into one array instead of a duplicate json key
		Map<String, Object> merged = obj(BedrockMapping.mappingJson("minecraft:arrow", DEFAULTS, "coin", "coins"));
		Map<String, Object> mergedItems = cast(merged.get("items"));
		check("merged carrier has no paper entry", !mergedItems.containsKey("minecraft:paper"));
		check("merged arrow holds buttons and coins", list(mergedItems.get("minecraft:arrow")).size() == 5 + 5);

		// item_texture.json: one shorthand per mapped identifier, pointing
		// at the tier art CurrencyMath picks
		Map<String, Object> itemTexture = obj(BedrockMapping.itemTextureJson(DEFAULTS));
		Map<String, Object> textureData = cast(itemTexture.get("texture_data"));
		check("texture count", textureData.size() == 16 + 5);
		check("balance texture", texturePath(textureData, "easyeconomy:gui_balance")
				.equals("textures/items/gui_balance"));
		check("coin_100 texture is tier4", texturePath(textureData, "easyeconomy:coin_100")
				.equals("textures/items/" + CurrencyMath.coinModelName(100, DEFAULTS)));
		for (Map.Entry<String, Object> entry : items.entrySet()) {
			for (Object raw : list(entry.getValue())) {
				String id = str(cast(raw).get("bedrock_identifier"));
				check("mapped id has a texture: " + id, textureData.containsKey(id));
			}
		}
		Map<String, Object> customTextures = cast(obj(BedrockMapping.itemTextureJson(custom)).get("texture_data"));
		check("custom coin_tier1 texture", texturePath(customTextures, "easyeconomy:coin_tier1")
				.equals("textures/items/coin_tier1"));

		// every texture the mcpack ships must exist in the bundled java pack
		for (String stem : BedrockMapping.guiTextureStems()) {
			String source = stem.substring("gui_".length());
			check("gui texture shipped: " + stem, resourceExists(
					"/resourcepacks/gui/assets/easyeconomy/textures/item/gui/" + source + ".png"));
		}
		for (int tier = 0; tier <= CurrencyMath.MAX_COIN_TIER; tier++) {
			check("coin tier texture shipped: " + tier, resourceExists(
					"/resourcepacks/gui/assets/easyeconomy/textures/item/coin_tier" + tier + ".png"));
		}
		check("pack icon shipped", resourceExists("/resourcepacks/gui/pack.png"));

		// manifest: format 2, the uuids passed in, one resources module
		String header = UUID.randomUUID().toString();
		String module = UUID.randomUUID().toString();
		Map<String, Object> manifest = obj(BedrockMapping.manifestJson(header, module));
		Map<String, Object> manifestHeader = cast(manifest.get("header"));
		check("manifest format 2", num(manifest.get("format_version")) == 2);
		check("manifest header uuid", str(manifestHeader.get("uuid")).equals(header));
		check("manifest min engine", list(manifestHeader.get("min_engine_version")).size() == 3);
		List<Object> modules = list(manifest.get("modules"));
		check("one module", modules.size() == 1);
		check("resources module", str(cast(modules.get(0)).get("type")).equals("resources"));
		check("module uuid", str(cast(modules.get(0)).get("uuid")).equals(module));

		// pack identity: stable for stable content, new for new content
		byte[] hashA = "content-a".getBytes();
		byte[] hashB = "content-b".getBytes();
		String a1 = BedrockMapping.contentUuid("header", hashA);
		check("content uuid stable", a1.equals(BedrockMapping.contentUuid("header", hashA)));
		check("content uuid valid", UUID.fromString(a1).toString().equals(a1));
		check("content uuid changes with content", !a1.equals(BedrockMapping.contentUuid("header", hashB)));
		check("content uuid changes with kind", !a1.equals(BedrockMapping.contentUuid("module", hashA)));

		// more configured values than art tiers: ranks past the last tier
		// clamp onto coin_tier7, so the shared definition must be emitted
		// once - geyser requires every bedrock_identifier to be unique
		List<Long> ten = List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
		Map<String, Object> tenMapping = obj(BedrockMapping.mappingJson("minecraft:paper", ten, "coin", "coins"));
		List<Object> tenCoins = list(cast(tenMapping.get("items")).get("minecraft:paper"));
		check("ten values collapse to unique models", tenCoins.size() == 8);
		java.util.Set<String> ids = new java.util.HashSet<>();
		int idCount = 0;
		for (Map.Entry<String, Object> entry : cast(tenMapping.get("items")).entrySet()) {
			for (Object raw : list(entry.getValue())) {
				ids.add(str(cast(raw).get("bedrock_identifier")));
				idCount++;
			}
		}
		check("every bedrock id unique", ids.size() == idCount);
		check("clamped coin_tier7 present", ids.contains("easyeconomy:coin_tier7"));
		Map<String, Object> tenTextures = cast(obj(BedrockMapping.itemTextureJson(ten)).get("texture_data"));
		check("ten-value texture count", tenTextures.size() == 16 + 8);
		check("ten-value tier7 texture", texturePath(tenTextures, "easyeconomy:coin_tier7")
				.equals("textures/items/coin_tier7"));

		// control characters in a config currency name still produce valid
		// json, and the parser here rejects them raw (so this also proves
		// the generator really escapes them)
		String nasty = "co\b\tin\"x\\";
		Map<String, Object> nastyMapping = obj(BedrockMapping.mappingJson("minecraft:paper", List.of(1L), nasty, nasty));
		List<Object> nastyCoins = list(cast(nastyMapping.get("items")).get("minecraft:paper"));
		// coinDisplay capitalizes the first character (same as CurrencyItems);
		// the rest of the string, control chars included, must round-trip
		String nastyExpected = "C" + nasty.substring(1);
		check("control chars round-trip", str(cast(nastyCoins.get(0)).get("display_name")).equals(nastyExpected));

		// the parser's own guards: raw control chars and duplicate keys fail
		check("parser rejects raw control char", parsesFail("{\"a\": \"x\by\"}"));
		check("parser rejects duplicate keys", parsesFail("{\"a\": 1, \"a\": 2}"));

		System.out.println("PASS " + checks + " assertions");
	}

	private static boolean parsesFail(String json) {
		try {
			obj(json);
			return false;
		} catch (RuntimeException e) {
			return true;
		}
	}

	private static String texturePath(Map<String, Object> textureData, String shorthand) {
		return str(list(cast(textureData.get(shorthand)).get("textures")).get(0));
	}

	private static boolean resourceExists(String path) throws Exception {
		try (InputStream in = TestBedrockPack.class.getResourceAsStream(path)) {
			return in != null;
		}
	}

	private static void check(String name, boolean ok) {
		checks++;
		if (!ok) {
			System.out.println("FAIL: " + name);
			System.exit(1);
		}
	}

	// ------------------------------------------------------------- tiny json
	// Just enough json for the generated files: objects, arrays, strings,
	// numbers, booleans, null. Throws on anything malformed, so a broken
	// generator fails the test even when no assertion looked at the damage.
	private static Map<String, Object> obj(String json) {
		Object value = new Parser(json).parse();
		return cast(value);
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> cast(Object value) {
		return (Map<String, Object>) value;
	}

	@SuppressWarnings("unchecked")
	private static List<Object> list(Object value) {
		return (List<Object>) value;
	}

	private static String str(Object value) {
		return (String) value;
	}

	private static double num(Object value) {
		return ((Number) value).doubleValue();
	}

	private static final class Parser {
		private final String text;
		private int pos;

		Parser(String text) {
			this.text = text;
		}

		Object parse() {
			Object value = value();
			ws();
			if (pos != text.length()) {
				throw new IllegalArgumentException("trailing content at " + pos);
			}
			return value;
		}

		private Object value() {
			ws();
			char c = text.charAt(pos);
			return switch (c) {
				case '{' -> object();
				case '[' -> array();
				case '"' -> string();
				case 't' -> literal("true", Boolean.TRUE);
				case 'f' -> literal("false", Boolean.FALSE);
				case 'n' -> literal("null", null);
				default -> number();
			};
		}

		private Map<String, Object> object() {
			expect('{');
			Map<String, Object> out = new LinkedHashMap<>();
			ws();
			if (peek('}')) {
				pos++;
				return out;
			}
			while (true) {
				ws();
				String key = string();
				ws();
				expect(':');
				Object value = value();
				if (out.containsKey(key)) {
					throw new IllegalArgumentException("duplicate key: " + key);
				}
				out.put(key, value);
				ws();
				if (peek('}')) {
					pos++;
					return out;
				}
				expect(',');
			}
		}

		private List<Object> array() {
			expect('[');
			List<Object> out = new ArrayList<>();
			ws();
			if (peek(']')) {
				pos++;
				return out;
			}
			while (true) {
				out.add(value());
				ws();
				if (peek(']')) {
					pos++;
					return out;
				}
				expect(',');
			}
		}

		private String string() {
			expect('"');
			StringBuilder out = new StringBuilder();
			while (true) {
				char c = text.charAt(pos++);
				if (c == '"') {
					return out.toString();
				}
				if (c == '\\') {
					char esc = text.charAt(pos++);
					switch (esc) {
						case 'n' -> out.append('\n');
						case 'r' -> out.append('\r');
						case 't' -> out.append('\t');
						case 'b' -> out.append('\b');
						case 'f' -> out.append('\f');
						case '"' -> out.append('"');
						case '/' -> out.append('/');
						case '\\' -> out.append('\\');
						case 'u' -> {
							out.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
							pos += 4;
						}
						default -> throw new IllegalArgumentException("bad escape at " + pos);
					}
				} else {
					if (c < 0x20) {
						throw new IllegalArgumentException("raw control character in string at " + pos);
					}
					out.append(c);
				}
			}
		}

		private Object number() {
			int start = pos;
			while (pos < text.length() && "-0123456789.eE+".indexOf(text.charAt(pos)) >= 0) {
				pos++;
			}
			return Double.parseDouble(text.substring(start, pos));
		}

		private Object literal(String word, Object value) {
			if (!text.startsWith(word, pos)) {
				throw new IllegalArgumentException("bad literal at " + pos);
			}
			pos += word.length();
			return value;
		}

		private boolean peek(char c) {
			return pos < text.length() && text.charAt(pos) == c;
		}

		private void expect(char c) {
			if (!peek(c)) {
				throw new IllegalArgumentException("expected '" + c + "' at " + pos);
			}
			pos++;
		}

		private void ws() {
			while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) {
				pos++;
			}
		}
	}
}
