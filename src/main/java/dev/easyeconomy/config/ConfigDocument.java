package dev.easyeconomy.config;

// The commented config.json document, rendered from values. Pure java
// (no minecraft, no gson) so the core tests can pin the layout:
// render(new EeConfig()) must equal DEFAULT_TEXT byte for byte, so a
// file written by the in-game config gui keeps the exact commented
// layout of the first-boot file and hand editing keeps working.
public final class ConfigDocument {
	private ConfigDocument() {
	}

	// The first-boot config document.
	public static final String DEFAULT_TEXT = """
		{
		  // easyeconomy config. lines starting with // are comments.

		  // name of the currency in messages, one and many
		  "currencySingular": "coin",
		  "currencyPlural": "coins",

		  // balance a brand new player starts with
		  "startingBalance": 50,

		  // nobody can ever hold more than this
		  "maxBalance": 1000000000,

		  // smallest amount /pay accepts
		  "minPayAmount": 1,

		  // how often balances are written to disk, in minutes
		  "autosaveMinutes": 5,

		  // vanilla item the coins are built on. must stay an item every
		  // vanilla client already has, or players get kicked on join.
		  "currencyBaseItem": "minecraft:paper",

		  // coin denominations, biggest used first. must contain 1.
		  "denominations": [1, 5, 10, 50, 100],

		  // most listings one player can have open in the player shop
		  "maxListingsPerPlayer": 10,

		  // percent of each player-market sale taken from the seller and destroyed
		  "marketTaxPercent": 0,

		  // skin chest menus with the pack's dark gui theme (custom drawn
		  // backgrounds, pack icons on menu buttons). enable only when the
		  // resource pack is enforced in server.properties, or the skin
		  // glyphs show as boxes for players without the pack. bedrock
		  // players through geyser always keep the plain look
		  "guiTheme": false,

		  // legacy alias for guiTheme, kept so existing configs keep working
		  "guiTitleBadge": false,

		  // native forms for bedrock players. false keeps chest menus.
		  "bedrockForms": true,

		  // use the floating menu when Java has loaded the matching server pack.
		  "worldMenus": true,

		  // send java players the resource pack when they join, with nothing to set
		  // up: it downloads from the minecraft port, and anyone it fails for gets
		  // the chest menus. a pack in server.properties is left alone.
		  "autoPack": true,

		  // only if the automatic download can't reach your server (for example
		  // behind a velocity or bungeecord proxy): host
		  // easyeconomy/easyeconomy-pack.zip yourself and put its url here.
		  "packUrl": "",

		  // built-in resource pack web server. off by default.
		  // it serves one static pack file at one fixed path
		  // (/easyeconomy-pack.zip), nothing else, with per-client rate
		  // limiting. if you turn it on, point resource-pack= in
		  // server.properties at http://<this-server>:<port>/easyeconomy-pack.zip
		  // and set resource-pack-sha1 to the hash the mod logs at startup.
		  // better: host the generated pack (easyeconomy/easyeconomy-pack.zip)
		  // yourself and put that url in server.properties, then leave this off.
		  "packServer": {
		    "enabled": false,
		    "bind": "127.0.0.1",
		    "port": 8180
		  }
		}
		""";

	// The commented config document for a set of values, byte-identical to
	// DEFAULT_TEXT for an all-default config. The bedrockPack section is
	// only written when it differs from the defaults, matching how
	// DEFAULT_TEXT leaves it out.
	public static String render(EeConfig c) {
		StringBuilder out = new StringBuilder();
		out.append("{\n");
		out.append("  // easyeconomy config. lines starting with // are comments.\n");
		out.append('\n');
		out.append("  // name of the currency in messages, one and many\n");
		out.append("  \"currencySingular\": ").append(quote(c.currencySingular)).append(",\n");
		out.append("  \"currencyPlural\": ").append(quote(c.currencyPlural)).append(",\n");
		out.append('\n');
		out.append("  // balance a brand new player starts with\n");
		out.append("  \"startingBalance\": ").append(c.startingBalance).append(",\n");
		out.append('\n');
		out.append("  // nobody can ever hold more than this\n");
		out.append("  \"maxBalance\": ").append(c.maxBalance).append(",\n");
		out.append('\n');
		out.append("  // smallest amount /pay accepts\n");
		out.append("  \"minPayAmount\": ").append(c.minPayAmount).append(",\n");
		out.append('\n');
		out.append("  // how often balances are written to disk, in minutes\n");
		out.append("  \"autosaveMinutes\": ").append(c.autosaveMinutes).append(",\n");
		out.append('\n');
		out.append("  // vanilla item the coins are built on. must stay an item every\n");
		out.append("  // vanilla client already has, or players get kicked on join.\n");
		out.append("  \"currencyBaseItem\": ").append(quote(c.currencyBaseItem)).append(",\n");
		out.append('\n');
		out.append("  // coin denominations, biggest used first. must contain 1.\n");
		out.append("  \"denominations\": [");
		java.util.List<Long> denoms = c.denominations == null ? java.util.List.of() : c.denominations;
		for (int i = 0; i < denoms.size(); i++) {
			if (i > 0) {
				out.append(", ");
			}
			out.append(denoms.get(i));
		}
		out.append("],\n");
		out.append('\n');
		out.append("  // most listings one player can have open in the player shop\n");
		out.append("  \"maxListingsPerPlayer\": ").append(c.maxListingsPerPlayer).append(",\n");
		out.append('\n');
		out.append("  // percent of each player-market sale taken from the seller and destroyed\n");
		out.append("  \"marketTaxPercent\": ").append(c.marketTaxPercent).append(",\n");
		out.append('\n');
		out.append("  // skin chest menus with the pack's dark gui theme (custom drawn\n");
		out.append("  // backgrounds, pack icons on menu buttons). enable only when the\n");
		out.append("  // resource pack is enforced in server.properties, or the skin\n");
		out.append("  // glyphs show as boxes for players without the pack. bedrock\n");
		out.append("  // players through geyser always keep the plain look\n");
		out.append("  \"guiTheme\": ").append(c.guiTheme).append(",\n");
		out.append('\n');
		out.append("  // legacy alias for guiTheme, kept so existing configs keep working\n");
		out.append("  \"guiTitleBadge\": ").append(c.guiTitleBadge).append(",\n");
		out.append('\n');
		out.append("  // native forms for bedrock players. false keeps chest menus.\n");
		out.append("  \"bedrockForms\": ").append(c.bedrockForms).append(",\n");
		out.append("\n");
		out.append("  // use the floating menu when Java has loaded the matching server pack.\n");
		out.append("  \"worldMenus\": ").append(c.worldMenus).append(",\n");
		EeConfig defaults = new EeConfig();
		if (c.bedrockPack != null && (c.bedrockPack.enabled != defaults.bedrockPack.enabled
				|| c.bedrockPack.installIntoGeyser != defaults.bedrockPack.installIntoGeyser)) {
			out.append('\n');
			out.append("  // bedrock resource pack for geyser players. a server restart\n");
			out.append("  // is needed when these change.\n");
			out.append("  \"bedrockPack\": {\n");
			out.append("    \"enabled\": ").append(c.bedrockPack.enabled).append(",\n");
			out.append("    \"installIntoGeyser\": ").append(c.bedrockPack.installIntoGeyser).append('\n');
			out.append("  },\n");
		}
		out.append('\n');
		out.append("  // send java players the resource pack when they join, with nothing to set\n");
		out.append("  // up: it downloads from the minecraft port, and anyone it fails for gets\n");
		out.append("  // the chest menus. a pack in server.properties is left alone.\n");
		out.append("  \"autoPack\": ").append(c.autoPack).append(",\n");
		out.append('\n');
		out.append("  // only if the automatic download can't reach your server (for example\n");
		out.append("  // behind a velocity or bungeecord proxy): host\n");
		out.append("  // easyeconomy/easyeconomy-pack.zip yourself and put its url here.\n");
		out.append("  \"packUrl\": ").append(quote(c.packUrl)).append(",\n");
		out.append('\n');
		out.append("  // built-in resource pack web server. off by default.\n");
		out.append("  // it serves one static pack file at one fixed path\n");
		out.append("  // (/easyeconomy-pack.zip), nothing else, with per-client rate\n");
		out.append("  // limiting. if you turn it on, point resource-pack= in\n");
		out.append("  // server.properties at http://<this-server>:<port>/easyeconomy-pack.zip\n");
		out.append("  // and set resource-pack-sha1 to the hash the mod logs at startup.\n");
		out.append("  // better: host the generated pack (easyeconomy/easyeconomy-pack.zip)\n");
		out.append("  // yourself and put that url in server.properties, then leave this off.\n");
		out.append("  \"packServer\": {\n");
		out.append("    \"enabled\": ").append(c.packServer.enabled).append(",\n");
		out.append("    \"bind\": ").append(quote(c.packServer.bind)).append(",\n");
		out.append("    \"port\": ").append(c.packServer.port).append('\n');
		out.append("  }\n");
		out.append("}\n");
		return out.toString();
	}

	// Json string escaping matching Gson with disableHtmlEscaping: quotes,
	// backslashes and control characters are escaped, everything else is
	// written as-is.
	private static String quote(String value) {
		StringBuilder out = new StringBuilder("\"");
		for (int i = 0; i < value.length(); i++) {
			char ch = value.charAt(i);
			switch (ch) {
				case '"' -> out.append("\\\"");
				case '\\' -> out.append("\\\\");
				case '\n' -> out.append("\\n");
				case '\r' -> out.append("\\r");
				case '\t' -> out.append("\\t");
				default -> {
					if (ch < 0x20) {
						out.append(String.format("\\u%04x", (int) ch));
					} else {
						out.append(ch);
					}
				}
			}
		}
		return out.append('"').toString();
	}
}
