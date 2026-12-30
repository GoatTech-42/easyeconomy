package dev.easyeconomy.admin;

import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.config.ConfigManager;
import dev.easyeconomy.config.ConfigRules;
import dev.easyeconomy.config.EeConfig;
import dev.easyeconomy.gui.MenuGui;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// /easyeconomy config (alias /easyeconomy settings): the in-game admin
// editor for config.json, so the file never has to be edited by hand.
// Operator-only: the command requires the admin permission level and every
// gui action re-checks it, so a deopped player can never keep editing
// through a menu that is already open. Numbers are dialed with steppers in
// a sub-gui (NumberEditorGui), booleans flip on click, and text values
// (names, item id, denominations, bind address) are typed in chat after a
// prompt. Every edit goes through the same path: copy the live config,
// change the one field, validate the whole candidate (ConfigRules), write
// the commented json atomically, then reload - so a rejected edit changes
// nothing and a crash mid-save never leaves a half-written file. The json
// stays hand-editable exactly as before; /easyeconomy reload still works.
public final class AdminConfigGui extends MenuGui {
	private static final int FIELD_SLOTS = 18;
	// entry point to the shop editor (ShopAdminGui): the shop's own
	// categories, prices and buy limits live in shop.json, edited there
	private static final int SHOP_SLOT = 49;

	public enum Kind {
		TOGGLE, NUMBER, TEXT, DENOMS
	}

	// One editable config field. note is an extra lore line (usually the
	// "needs a restart" hint), null when the change is fully live.
	public record Field(String key, String label, Kind kind, Item carrier, String icon, String note) {
	}

	public static final List<Field> FIELDS = List.of(
			new Field("currencySingular", "Currency name (one)", Kind.TEXT, Items.FEATHER, "edit", null),
			new Field("currencyPlural", "Currency name (many)", Kind.TEXT, Items.FEATHER, "edit", null),
			new Field("currencyBaseItem", "Coin base item", Kind.TEXT, Items.FEATHER, "edit",
					"Bedrock players get new coin art after a restart."),
			new Field("denominations", "Coin denominations", Kind.DENOMS, Items.GOLD_INGOT, "denoms",
					"Bedrock players get new coin art after a restart."),
			new Field("startingBalance", "Starting balance", Kind.NUMBER, Items.IRON_NUGGET, "hash", null),
			new Field("maxBalance", "Max balance", Kind.NUMBER, Items.IRON_NUGGET, "hash", null),
			new Field("minPayAmount", "Smallest /pay", Kind.NUMBER, Items.IRON_NUGGET, "hash", null),
			new Field("autosaveMinutes", "Autosave minutes", Kind.NUMBER, Items.IRON_NUGGET, "hash", null),
			new Field("maxListingsPerPlayer", "Max listings per player", Kind.NUMBER, Items.IRON_NUGGET, "hash", null),
			new Field("guiTheme", "Dark pack menus", Kind.TOGGLE, Items.LEVER, null, null),
			new Field("guiTitleBadge", "Legacy title badge", Kind.TOGGLE, Items.LEVER, null, null),
			new Field("bedrockForms", "Native Bedrock forms", Kind.TOGGLE, Items.LEVER, null, null),
			new Field("worldMenus", "Floating Java menus", Kind.TOGGLE, Items.LEVER, null, null),
			new Field("bedrockPack.enabled", "Bedrock pack", Kind.TOGGLE, Items.LEVER, null,
					"Applies after a server restart."),
			new Field("bedrockPack.installIntoGeyser", "Install pack into Geyser", Kind.TOGGLE, Items.LEVER, null,
					"Applies after a server restart."),
			new Field("packServer.enabled", "Pack web server", Kind.TOGGLE, Items.BARREL, "server", null),
			new Field("packServer.bind", "Pack server bind", Kind.TEXT, Items.BARREL, "server", null),
			new Field("packServer.port", "Pack server port", Kind.NUMBER, Items.BARREL, "server", null));

	// Chat prompts waiting for a typed value, keyed by the admin's uuid.
	private static final Map<UUID, String> PENDING = new ConcurrentHashMap<>();

	private AdminConfigGui(ServerPlayer player) {
		super(player, 6);
		fill();
	}

	public static void open(ServerPlayer player) {
		if (!allowed(player)) {
			player.sendSystemMessage(Component.literal("The EasyEconomy config gui needs operator permission."));
			return;
		}
		new AdminConfigGui(player).open();
	}

	// The one permission check every path funnels through: opening the gui,
	// every click in it, and every typed value.
	public static boolean allowed(ServerPlayer player) {
		return player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_ADMIN);
	}

	@Override
	protected boolean formSupported() {
		return false;
	}

	@Override
	protected Component title() {
		return styledTitle("EasyEconomy Config");
	}

	@Override
	protected void reopenSelf() {
		open(player);
	}

	private void fill() {
		EeConfig config = ConfigManager.get();
		for (int i = 0; i < FIELDS.size() && i < FIELD_SLOTS; i++) {
			Field field = FIELDS.get(i);
			java.util.List<String> lore = new java.util.ArrayList<>();
			lore.add("Now: " + valueText(config, field));
			switch (field.kind()) {
				case TOGGLE -> lore.add("Click to flip it.");
				case NUMBER -> lore.add("Click to dial a new value.");
				case TEXT -> lore.add("Click, then type the value in chat.");
				case DENOMS -> lore.add("Click, then type them in chat: 1 5 10 50 100");
			}
			if (field.note() != null) {
				lore.add(field.note());
			}
			String icon = field.kind() == Kind.TOGGLE
					? (getToggle(config, field.key()) ? "toggle_on" : "toggle_off")
					: field.icon();
			set(i, display(field.carrier(), icon, field.label(), lore));
		}
		set(SHOP_SLOT, display(net.minecraft.world.item.Items.CHEST, "listings_all", "Server Shop",
				java.util.List.of("Edit categories, items, prices", "and buy limits in shop.json.")));
	}

	@Override
	protected void onClick(int slot, int button, ContainerInput input) {
		if (!allowed(player)) {
			player.closeContainer();
			player.sendSystemMessage(Component.literal("The EasyEconomy config gui needs operator permission."));
			return;
		}
		if (slot == SHOP_SLOT) {
			ShopAdminGui.openRoot(player);
			return;
		}
		if (slot < 0 || slot >= FIELDS.size() || slot >= FIELD_SLOTS) {
			return;
		}
		Field field = FIELDS.get(slot);
		EeConfig current = ConfigManager.get();
		switch (field.kind()) {
			case TOGGLE -> {
				EeConfig candidate = current.copy();
				setToggle(candidate, field.key(), !getToggle(current, field.key()));
				if (apply(player, candidate, field.label() + " is now "
						+ (getToggle(candidate, field.key()) ? "on" : "off"), field.note())) {
					open(player);
				}
			}
			case NUMBER -> NumberEditorGui.open(player, field.key(), field.label(),
					ConfigRules.getNumber(current, field.key()),
					ConfigRules.minFor(field.key(), current), ConfigRules.maxFor(field.key(), current),
					field.note());
			case TEXT, DENOMS -> {
				PENDING.put(player.getUUID(), field.key());
				player.closeContainer();
				player.sendSystemMessage(Component.literal("Type the new value for \"" + field.label()
						+ "\" in chat. Now: " + valueText(current, field)
						+ (field.kind() == Kind.DENOMS ? ". Separate values with spaces" : "")
						+ ". Type \"cancel\" to keep it."));
			}
		}
	}

	// ---- chat-typed values ----

	// Fabric chat hook (registered in EasyEconomyMod): true lets the message
	// through as normal chat. A pending config value consumes the message -
	// typed values are never broadcast to other players.
	public static boolean handleChat(ServerPlayer sender, String text) {
		String key = PENDING.remove(sender.getUUID());
		if (key == null) {
			return true;
		}
		if (!allowed(sender)) {
			sender.sendSystemMessage(Component.literal("The EasyEconomy config gui needs operator permission."));
			return false;
		}
		if (text.trim().equalsIgnoreCase("cancel")) {
			sender.sendSystemMessage(Component.literal("Config edit cancelled."));
			open(sender);
			return false;
		}
		Field field = null;
		for (Field f : FIELDS) {
			if (f.key().equals(key)) {
				field = f;
			}
		}
		if (field == null) {
			sender.sendSystemMessage(Component.literal("Config edit expired; open the config gui again."));
			return false;
		}
		EeConfig candidate = ConfigManager.get().copy();
		try {
			if (field.kind() == Kind.DENOMS) {
				candidate.denominations = ConfigRules.parseDenominations(text);
			} else {
				ConfigRules.setString(candidate, field.key(), text);
			}
		} catch (IllegalArgumentException e) {
			sender.sendSystemMessage(Component.literal("Not applied: " + e.getMessage()));
			open(sender);
			return false;
		}
		apply(sender, candidate, field.label() + " is now " + valueText(candidate, field), field.note());
		open(sender);
		return false;
	}

	// Drops a pending prompt when the admin disconnects mid-edit.
	public static void handleDisconnect(ServerPlayer player) {
		PENDING.remove(player.getUUID());
	}

	// ---- applying ----

	// Validates the whole candidate, writes it, reloads. On any failure the
	// live config and the file are untouched. Returns true when applied.
	public static boolean apply(ServerPlayer player, EeConfig candidate, String summary, String note) {
		if (!allowed(player)) return false;
		String error = ConfigRules.check(candidate, ConfigManager::itemExists);
		if (error != null) {
			player.sendSystemMessage(Component.literal("Not applied: " + error));
			return false;
		}
		String oldSha = EasyEconomyMod.pack() == null ? null : EasyEconomyMod.pack().sha1();
		try {
			ConfigManager.save(candidate);
		} catch (IOException e) {
			EasyEconomyMod.LOGGER.error("config gui save failed", e);
			player.sendSystemMessage(Component.literal("Not applied: the config file could not be written (see server log)."));
			return false;
		}
		try {
			EasyEconomyMod.reloadAll();
		} catch (Exception e) {
			// the file on disk is valid (it passed the same checks load()
			// runs), so a reload problem is a bug to surface, not a risk to
			// the data: balances and listings are untouched by it
			EasyEconomyMod.LOGGER.error("config gui reload failed", e);
			player.sendSystemMessage(Component.literal("Saved, but the live reload hit an error (see server log)."));
			return false;
		}
		StringBuilder message = new StringBuilder(summary).append('.');
		if (note != null) {
			message.append(' ').append(note);
		}
		String newSha = EasyEconomyMod.pack() == null ? null : EasyEconomyMod.pack().sha1();
		if (newSha != null && !newSha.equals(oldSha)) {
			message.append(" Resource pack hash changed: ").append(newSha)
					.append(" - update resource-pack-sha1 in server.properties if you set it there.");
		}
		player.sendSystemMessage(Component.literal(message.toString()));
		EasyEconomyMod.LOGGER.info("{} changed the config via the gui: {}", player.getGameProfile().name(), summary);
		return true;
	}

	// ---- field access ----

	public static boolean getToggle(EeConfig c, String key) {
		return switch (key) {
			case "guiTheme" -> c.guiTheme;
			case "guiTitleBadge" -> c.guiTitleBadge;
			case "bedrockForms" -> c.bedrockForms;
			case "worldMenus" -> c.worldMenus;
			case "bedrockPack.enabled" -> c.bedrockPack.enabled;
			case "bedrockPack.installIntoGeyser" -> c.bedrockPack.installIntoGeyser;
			case "packServer.enabled" -> c.packServer.enabled;
			default -> throw new IllegalArgumentException("not a toggle: " + key);
		};
	}

	public static void setToggle(EeConfig c, String key, boolean value) {
		switch (key) {
			case "guiTheme" -> c.guiTheme = value;
			case "guiTitleBadge" -> c.guiTitleBadge = value;
			case "bedrockForms" -> c.bedrockForms = value;
			case "worldMenus" -> c.worldMenus = value;
			case "bedrockPack.enabled" -> c.bedrockPack.enabled = value;
			case "bedrockPack.installIntoGeyser" -> c.bedrockPack.installIntoGeyser = value;
			case "packServer.enabled" -> c.packServer.enabled = value;
			default -> throw new IllegalArgumentException("not a toggle: " + key);
		}
	}

	public static String valueText(EeConfig c, Field field) {
		return switch (field.kind()) {
			case TOGGLE -> getToggle(c, field.key()) ? "on" : "off";
			case NUMBER -> Long.toString(ConfigRules.getNumber(c, field.key()));
			case DENOMS -> {
				StringBuilder out = new StringBuilder();
				for (long d : c.denominations) {
					if (out.length() > 0) {
						out.append(' ');
					}
					out.append(d);
				}
				yield out.toString();
			}
			case TEXT -> switch (field.key()) {
				case "currencySingular" -> c.currencySingular;
				case "currencyPlural" -> c.currencyPlural;
				case "currencyBaseItem" -> c.currencyBaseItem;
				case "packServer.bind" -> c.packServer.bind;
				default -> throw new IllegalArgumentException("not a text field: " + field.key());
			};
		};
	}
}
