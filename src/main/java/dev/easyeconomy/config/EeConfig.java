package dev.easyeconomy.config;

public final class EeConfig {
	public String currencySingular = "coin";
	public String currencyPlural = "coins";
	public long startingBalance = 50;
	public long maxBalance = 1_000_000_000L;
	public long minPayAmount = 1;
	public int autosaveMinutes = 5;
	public String currencyBaseItem = "minecraft:paper";
	public java.util.List<Long> denominations = java.util.List.of(1L, 5L, 10L, 50L, 100L);
	public int maxListingsPerPlayer = 10;
	// percent of a player-market sale that is taken from the seller and destroyed
	public int marketTaxPercent = 0;
	// skin chest menus with the pack's dark gui theme (custom backgrounds
	// drawn through the title font, pack icons on menu buttons). only turn
	// this on when the resource pack is enforced on the server; without the
	// pack the skin glyphs render as boxes. the font-drawn menu skin is
	// java-only, but menu button icons reach bedrock players too when the
	// bedrock pack below is installed in geyser.
	public boolean guiTheme = false;
	// legacy alias for guiTheme, kept so existing configs keep working
	public boolean guiTitleBadge = false;
	// bedrock players through geyser: build a bedrock resource pack
	// (.mcpack) and a geyser custom-item mapping so menu button icons and
	// coins show the pack art on bedrock clients. with installIntoGeyser
	// (and geyser installed) both files are copied into geyser's folders
	// (config/Geyser-Fabric/packs and config/Geyser-Fabric/custom_mappings);
	// a restart is needed when they change, and geyser's
	// enable-custom-content option must be on. the menu frame and title
	// stay vanilla on bedrock - only item icons carry over.
	public BedrockPack bedrockPack = new BedrockPack();
	// bedrock players (floodgate) get the menus as native bedrock forms
	// instead of chest guis. java players are never affected. turn off to
	// give bedrock players the chest menus again.
	public boolean bedrockForms = true;
	public boolean worldMenus = true;
	public PackServer packServer = new PackServer();
	// offer the java pack to players on join, served from the minecraft port
	public boolean autoPack = true;
	// manual override: where players download the pack from. empty = automatic
	public String packUrl = "";

	// Deep copy for candidate edits: the admin gui mutates a copy, validates
	// the whole thing, and only then replaces the live values, so a bad
	// edit never leaves the live config half-changed.
	public EeConfig copy() {
		EeConfig c = new EeConfig();
		c.currencySingular = currencySingular;
		c.currencyPlural = currencyPlural;
		c.startingBalance = startingBalance;
		c.maxBalance = maxBalance;
		c.minPayAmount = minPayAmount;
		c.autosaveMinutes = autosaveMinutes;
		c.currencyBaseItem = currencyBaseItem;
		c.denominations = denominations == null ? null : java.util.List.copyOf(denominations);
		c.maxListingsPerPlayer = maxListingsPerPlayer;
		c.marketTaxPercent = marketTaxPercent;
		c.guiTheme = guiTheme;
		c.guiTitleBadge = guiTitleBadge;
		c.bedrockForms = bedrockForms;
		c.worldMenus = worldMenus;
		c.autoPack = autoPack;
		c.packUrl = packUrl;
		c.bedrockPack = new BedrockPack();
		if (bedrockPack != null) {
			c.bedrockPack.enabled = bedrockPack.enabled;
			c.bedrockPack.installIntoGeyser = bedrockPack.installIntoGeyser;
		}
		c.packServer = new PackServer();
		if (packServer != null) {
			c.packServer.enabled = packServer.enabled;
			c.packServer.bind = packServer.bind;
			c.packServer.port = packServer.port;
		}
		return c;
	}

	public static final class BedrockPack {
		public boolean enabled = true;
		public boolean installIntoGeyser = true;
	}

	public static final class PackServer {
		public boolean enabled = false;
		public String bind = "127.0.0.1";
		public int port = 8180;
	}
}
