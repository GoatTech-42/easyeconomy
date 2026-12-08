package dev.easyeconomy.admin;

import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.config.ConfigManager;
import dev.easyeconomy.currency.CurrencyItems;
import dev.easyeconomy.gui.MenuGui;
import dev.easyeconomy.shop.ShopConfig;
import dev.easyeconomy.shop.ShopRules;
import dev.easyeconomy.shop.ShopService;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// The shop half of /easyeconomy config: an in-game editor for shop.json
// (categories, entries, buy and sell prices, buy limits), opened from the
// "Server shop" button in AdminConfigGui. Same rules as the config gui:
// operator-only with the permission re-checked on every click and typed
// value, numbers dialed with steppers (NumberEditorGui), names and item
// ids typed in chat after a prompt, deletes behind a click-twice confirm.
// Every edit goes through the same path: copy the live shop, change the
// one thing, validate the whole candidate (ShopRules), write the json
// atomically, then reload - so a rejected edit changes nothing and a crash
// mid-save never leaves a half-written file. shop.json stays hand-editable
// exactly as before; /easyeconomy reload still picks up hand edits.
public final class ShopAdminGui extends MenuGui {
	// 5 content rows; the last row is navigation and actions
	private static final int CONTENT_SLOTS = 45;

	// root view bottom row
	private static final int ROOT_BACK = 45;
	private static final int ROOT_ADD_CATEGORY = 48;
	// category view bottom row
	private static final int CAT_BACK = 45;
	private static final int CAT_ADD_HELD = 47;
	private static final int CAT_ADD_TYPED = 48;
	private static final int CAT_RENAME = 49;
	private static final int CAT_ICON = 50;
	private static final int CAT_DELETE = 51;
	// entry view (4 rows)
	private static final int ENTRY_ITEM = 4;
	private static final int ENTRY_BUY = 10;
	private static final int ENTRY_SELL = 12;
	private static final int ENTRY_LIMIT_COUNT = 14;
	private static final int ENTRY_LIMIT_WINDOW = 15;
	private static final int ENTRY_REMOVE = 16;
	private static final int ENTRY_BACK = 30;

	private enum View {
		ROOT, CATEGORY, ENTRY
	}

	// Chat prompts waiting for a typed value, keyed by the admin's uuid.
	// kind: "newCategory", "renameCategory", "addItemId"; catIndex is the
	// category the prompt belongs to (-1 for a new category).
	private record Pending(String kind, int catIndex) {
	}

	private static final Map<UUID, Pending> PENDING = new ConcurrentHashMap<>();

	// Armed deletes, keyed by the admin's uuid. First click arms (with a
	// 10 second fuse), the second click within the fuse deletes.
	private record Armed(String key, long expiresAtMillis) {
	}

	private static final Map<UUID, Armed> ARMED = new ConcurrentHashMap<>();
	private static final long ARM_FUSE_MILLIS = 10_000;

	private final View view;
	private final int catIndex;
	private final int entryIndex;

	private ShopAdminGui(ServerPlayer player, View view, int catIndex, int entryIndex) {
		super(player, view == View.ENTRY ? 4 : 6);
		this.view = view;
		this.catIndex = catIndex;
		this.entryIndex = entryIndex;
		fill();
	}

	public static void openRoot(ServerPlayer player) {
		if (!AdminConfigGui.allowed(player)) {
			player.sendSystemMessage(Component.literal("The EasyEconomy config gui needs operator permission."));
			return;
		}
		new ShopAdminGui(player, View.ROOT, -1, -1).open();
	}

	private static void openCategory(ServerPlayer player, int catIndex) {
		new ShopAdminGui(player, View.CATEGORY, catIndex, -1).open();
	}

	private static void openEntry(ServerPlayer player, int catIndex, int entryIndex) {
		new ShopAdminGui(player, View.ENTRY, catIndex, entryIndex).open();
	}

	private static ShopService shop() {
		return EasyEconomyMod.shop();
	}

	@Override
	protected Component title() {
		String base = switch (view) {
			case ROOT -> "Shop Config";
			case CATEGORY -> {
				ShopConfig.Category cat = categoryAt(shop().config(), catIndex);
				yield cat == null ? "Shop Config" : fitTitle("Shop: " + cat.name, "");
			}
			case ENTRY -> "Shop Item";
		};
		return styledTitle(base);
	}

	@Override
	protected void reopenSelf() {
		new ShopAdminGui(player, view, catIndex, entryIndex).open();
	}

	private static ShopConfig.Category categoryAt(ShopConfig config, int index) {
		if (config == null || config.categories == null
				|| index < 0 || index >= config.categories.size()) {
			return null;
		}
		return config.categories.get(index);
	}

	private void fill() {
		ShopConfig config = shop().config();
		switch (view) {
			case ROOT -> {
				int slot = 0;
				for (ShopConfig.Category cat : config.categories) {
					if (slot >= CONTENT_SLOTS) {
						break;
					}
					set(slot++, display(itemOr(cat.icon), cat.name, List.of(
							cat.items.size() + " items.",
							"Click to edit this category.")));
				}
				set(ROOT_BACK, display(Items.ARROW, "back", "Back to Config", List.of()));
				set(ROOT_ADD_CATEGORY, display(Items.ARROW, "plus", "Add Category",
						List.of("Click, then type the name in chat.",
								config.categories.size() >= ShopRules.MAX_CATEGORIES
										? "The shop is full (" + ShopRules.MAX_CATEGORIES + " categories)."
										: "The icon starts as a chest; change it inside.")));
			}
			case CATEGORY -> {
				ShopConfig.Category cat = categoryAt(config, catIndex);
				if (cat == null) {
					set(CAT_BACK, display(Items.ARROW, "back", "Back (category gone)", List.of()));
					return;
				}
				for (int i = 0; i < cat.items.size() && i < CONTENT_SLOTS; i++) {
					ShopConfig.Entry e = cat.items.get(i);
					set(i, display(shop().itemOf(e), entryName(e), entryLore(e)));
				}
				set(CAT_BACK, display(Items.ARROW, "back", "Back to Categories", List.of()));
				set(CAT_ADD_HELD, display(Items.ARROW, "plus", "Add Held Item",
						List.of("Adds the item in your main hand.",
								"Prices start at 0 (off); dial them inside.")));
				set(CAT_ADD_TYPED, display(Items.FEATHER, "edit", "Add Item by Id",
						List.of("Click, then type the item id in chat.",
								"Like minecraft:diamond.")));
				set(CAT_RENAME, display(Items.FEATHER, "edit", "Rename Category",
						List.of("Now: " + cat.name, "Click, then type the name in chat.")));
				set(CAT_ICON, display(Items.FEATHER, "edit", "Icon from Held Item",
						List.of("Now: " + cat.icon,
								"Hold the new icon item and click.")));
				set(CAT_DELETE, display(Items.ARROW, "minus", "Delete Category",
						List.of(isArmed("cat:" + catIndex)
								? "Click again within 10 seconds to delete \"" + cat.name + "\" and its "
										+ cat.items.size() + " items."
								: "Click twice to delete this category.")));
			}
			case ENTRY -> {
				ShopConfig.Category cat = categoryAt(config, catIndex);
				ShopConfig.Entry e = cat != null && entryIndex >= 0 && entryIndex < cat.items.size()
						? cat.items.get(entryIndex) : null;
				if (e == null) {
					set(ENTRY_BACK, display(Items.ARROW, "back", "Back (entry gone)", List.of()));
					return;
				}
				set(ENTRY_ITEM, display(shop().itemOf(e), entryName(e), entryLore(e)));
				set(ENTRY_BUY, display(Items.IRON_NUGGET, "hash", "Buy price: " + e.buyPrice,
						List.of("What a player pays the server for one.",
								"0 means not for sale.", "Click to dial a new value.")));
				set(ENTRY_SELL, display(Items.IRON_NUGGET, "hash", "Sell price: " + e.sellPrice,
						List.of("What the server pays a player for one.",
								"0 means the server does not buy it.", "Click to dial a new value.")));
				long count = ShopRules.getNumber(e, "limitCount");
				long window = ShopRules.getNumber(e, "limitSeconds");
				set(ENTRY_LIMIT_COUNT, display(Items.GOLD_INGOT, "denoms", "Buy limit: " + (count > 0 ? count : "none"),
						List.of("At most this many buys per player per window.",
								"Takes effect once the window is set too.",
								"Click to dial a new value.")));
				set(ENTRY_LIMIT_WINDOW, display(Items.GOLD_INGOT, "denoms",
						"Limit window: " + (window > 0 ? window + "s" : "none"),
						List.of("The window the buy limit counts in, in seconds.",
								"86400 is a day. Click to dial a new value.")));
				set(ENTRY_REMOVE, display(Items.ARROW, "minus", "Remove Item",
						List.of(isArmed("entry:" + catIndex + ":" + entryIndex)
								? "Click again within 10 seconds to remove " + e.item + "."
								: "Click twice to remove this item from the shop.")));
				set(ENTRY_BACK, display(Items.ARROW, "back", "Back to Category", List.of()));
			}
		}
	}

	private static String entryName(ShopConfig.Entry e) {
		return e.item.contains(":") ? e.item.substring(e.item.indexOf(':') + 1) : e.item;
	}

	private static List<String> entryLore(ShopConfig.Entry e) {
		List<String> lore = new ArrayList<>();
		lore.add(e.buyPrice > 0 ? "Buy: " + e.buyPrice + " each." : "Not for sale.");
		lore.add(e.sellPrice > 0 ? "Sells for: " + e.sellPrice + " each." : "Server does not buy it.");
		if (e.buyLimit != null && e.buyLimit.count > 0 && e.buyLimit.seconds > 0) {
			lore.add("Limit: " + e.buyLimit.count + " per " + e.buyLimit.seconds + "s per player.");
		}
		lore.add("Click to edit.");
		return lore;
	}

	private static net.minecraft.world.item.Item itemOr(String id) {
		Identifier parsed = Identifier.tryParse(id == null ? "" : id);
		net.minecraft.world.item.Item item = parsed == null ? null : BuiltInRegistries.ITEM.getValue(parsed);
		return item == null || item == Items.AIR ? Items.CHEST : item;
	}

	private boolean isArmed(String key) {
		Armed armed = ARMED.get(player.getUUID());
		return armed != null && armed.key().equals(key) && System.currentTimeMillis() < armed.expiresAtMillis();
	}

	private void arm(String key) {
		ARMED.put(player.getUUID(), new Armed(key, System.currentTimeMillis() + ARM_FUSE_MILLIS));
	}

	private boolean consumeArmed(String key) {
		boolean armed = isArmed(key);
		ARMED.remove(player.getUUID());
		return armed;
	}

	@Override
	protected void onClick(int slot, int button, ContainerInput input) {
		if (!AdminConfigGui.allowed(player)) {
			player.closeContainer();
			player.sendSystemMessage(Component.literal("The EasyEconomy config gui needs operator permission."));
			return;
		}
		ShopConfig config = shop().config();
		switch (view) {
			case ROOT -> {
				if (slot == ROOT_BACK) {
					AdminConfigGui.open(player);
					return;
				}
				if (slot == ROOT_ADD_CATEGORY) {
					if (config.categories.size() >= ShopRules.MAX_CATEGORIES) {
						player.sendSystemMessage(Component.literal(
								"The shop already holds " + ShopRules.MAX_CATEGORIES + " categories."));
						return;
					}
					prompt(new Pending("newCategory", -1));
					player.sendSystemMessage(Component.literal(
							"Type the new category's name in chat. Type \"cancel\" to keep the shop as it is."));
					return;
				}
				if (slot >= 0 && slot < Math.min(config.categories.size(), CONTENT_SLOTS)) {
					openCategory(player, slot);
				}
			}
			case CATEGORY -> {
				ShopConfig.Category cat = categoryAt(config, catIndex);
				if (slot == CAT_BACK || cat == null) {
					openRoot(player);
					return;
				}
				if (slot == CAT_ADD_HELD) {
					addHeldItem(cat);
					return;
				}
				if (slot == CAT_ADD_TYPED) {
					prompt(new Pending("addItemId", catIndex));
					player.sendSystemMessage(Component.literal(
							"Type the item id to add to \"" + cat.name + "\" (like minecraft:diamond)."
									+ " Type \"cancel\" to keep the shop as it is."));
					return;
				}
				if (slot == CAT_RENAME) {
					prompt(new Pending("renameCategory", catIndex));
					player.sendSystemMessage(Component.literal("Type the new name for \"" + cat.name
							+ "\" in chat. Type \"cancel\" to keep it."));
					return;
				}
				if (slot == CAT_ICON) {
					iconFromHeld(cat);
					return;
				}
				if (slot == CAT_DELETE) {
					String key = "cat:" + catIndex;
					if (consumeArmed(key)) {
						ShopConfig candidate = config.copy();
						candidate.categories.remove(catIndex);
						apply(player, candidate, "Category \"" + cat.name + "\" deleted");
						openRoot(player);
					} else {
						arm(key);
						reopenSelf();
					}
					return;
				}
				if (slot >= 0 && slot < Math.min(cat.items.size(), CONTENT_SLOTS)) {
					openEntry(player, catIndex, slot);
				}
			}
			case ENTRY -> {
				ShopConfig.Category cat = categoryAt(config, catIndex);
				ShopConfig.Entry e = cat != null && entryIndex >= 0 && entryIndex < cat.items.size()
						? cat.items.get(entryIndex) : null;
				if (slot == ENTRY_BACK || e == null) {
					openCategory(player, catIndex);
					return;
				}
				if (slot == ENTRY_BUY || slot == ENTRY_SELL
						|| slot == ENTRY_LIMIT_COUNT || slot == ENTRY_LIMIT_WINDOW) {
					String kind = switch (slot) {
						case ENTRY_BUY -> "buyPrice";
						case ENTRY_SELL -> "sellPrice";
						case ENTRY_LIMIT_COUNT -> "limitCount";
						default -> "limitSeconds";
					};
					String label = switch (kind) {
						case "buyPrice" -> "Buy price";
						case "sellPrice" -> "Sell price";
						case "limitCount" -> "Buy limit";
						default -> "Limit window (seconds)";
					};
					NumberEditorGui.open(player, label + " (" + entryName(e) + ")",
							ShopRules.getNumber(e, kind), ShopRules.minFor(kind), ShopRules.maxFor(kind), null,
							value -> applyNumber(player, catIndex, entryIndex, kind, value),
							() -> openEntry(player, catIndex, entryIndex));
					return;
				}
				if (slot == ENTRY_REMOVE) {
					String key = "entry:" + catIndex + ":" + entryIndex;
					if (consumeArmed(key)) {
						ShopConfig candidate = config.copy();
						candidate.categories.get(catIndex).items.remove(entryIndex);
						apply(player, candidate, entryName(e) + " removed from \"" + cat.name + "\"");
						openCategory(player, catIndex);
					} else {
						arm(key);
						reopenSelf();
					}
				}
			}
		}
	}

	// A dialed number onto one entry, through the standard
	// copy-validate-save-reload path. Runs on the NumberEditorGui's
	// confirm; the entry is resolved against the live shop, so a stale
	// index just reports instead of corrupting anything.
	private static boolean applyNumber(ServerPlayer admin, int cat, int entry, String kind, long value) {
		ShopConfig candidate = shop().config().copy();
		ShopConfig.Category category = categoryAt(candidate, cat);
		ShopConfig.Entry e = category != null && entry >= 0 && entry < category.items.size()
				? category.items.get(entry) : null;
		if (e == null) {
			admin.sendSystemMessage(Component.literal("That shop entry is gone; open the shop config again."));
			return false;
		}
		ShopRules.setNumber(e, kind, value);
		String label = switch (kind) {
			case "buyPrice" -> "Buy price";
			case "sellPrice" -> "Sell price";
			case "limitCount" -> "Buy limit";
			default -> "Limit window";
		};
		return apply(admin, candidate, entryName(e) + " " + label.toLowerCase() + " is now " + value);
	}

	// ---- held-item helpers ----

	private void addHeldItem(ShopConfig.Category cat) {
		ItemStack held = player.getMainHandItem();
		if (held.isEmpty()) {
			player.sendSystemMessage(Component.literal("Hold the item to add in your main hand, then click again."));
			return;
		}
		if (CurrencyItems.denominationOf(held) > 0) {
			player.sendSystemMessage(Component.literal(
					"That's a coin, not a shop item. Use \"Add Item by Id\" for the base item if you really want it."));
			return;
		}
		Identifier id = BuiltInRegistries.ITEM.getKey(held.getItem());
		if (id == null) {
			player.sendSystemMessage(Component.literal("That item has no id; it can't go in the shop."));
			return;
		}
		addEntry(id.toString(), cat);
	}

	private void addEntry(String itemId, ShopConfig.Category cat) {
		addEntry(player, catIndex, itemId);
	}

	private static void addEntry(ServerPlayer admin, int catIndex, String itemId) {
		ShopConfig candidate = shop().config().copy();
		ShopConfig.Category target = categoryAt(candidate, catIndex);
		if (target == null) {
			admin.sendSystemMessage(Component.literal("That category is gone; open the shop config again."));
			return;
		}
		if (target.items.size() >= ShopRules.MAX_ENTRIES) {
			admin.sendSystemMessage(Component.literal(
					"\"" + target.name + "\" already holds " + ShopRules.MAX_ENTRIES + " items."));
			return;
		}
		ShopConfig.Entry e = new ShopConfig.Entry();
		e.item = itemId;
		target.items.add(e);
		if (apply(admin, candidate, itemId + " added to \"" + target.name + "\" (prices 0, so off for now)")) {
			openEntry(admin, catIndex, target.items.size() - 1);
		} else {
			openCategory(admin, catIndex);
		}
	}

	private void iconFromHeld(ShopConfig.Category cat) {
		ItemStack held = player.getMainHandItem();
		if (held.isEmpty()) {
			player.sendSystemMessage(Component.literal("Hold the new icon item in your main hand, then click again."));
			return;
		}
		Identifier id = BuiltInRegistries.ITEM.getKey(held.getItem());
		if (id == null) {
			player.sendSystemMessage(Component.literal("That item has no id; it can't be an icon."));
			return;
		}
		ShopConfig candidate = shop().config().copy();
		ShopConfig.Category target = categoryAt(candidate, catIndex);
		if (target == null) {
			player.sendSystemMessage(Component.literal("That category is gone; open the shop config again."));
			return;
		}
		target.icon = id.toString();
		if (apply(player, candidate, "\"" + target.name + "\" icon is now " + id)) {
			openCategory(player, catIndex);
		}
	}

	private void prompt(Pending pending) {
		PENDING.put(player.getUUID(), pending);
		player.closeContainer();
	}

	// ---- chat-typed values ----

	// Fabric chat hook (registered in EasyEconomyMod, after AdminConfigGui's
	// prompt gets first refusal): true lets the message through as normal
	// chat. A pending shop value consumes the message - typed values are
	// never broadcast to other players.
	public static boolean handleChat(ServerPlayer sender, String text) {
		Pending pending = PENDING.remove(sender.getUUID());
		if (pending == null) {
			return true;
		}
		if (!AdminConfigGui.allowed(sender)) {
			sender.sendSystemMessage(Component.literal("The EasyEconomy config gui needs operator permission."));
			return false;
		}
		if (text.trim().equalsIgnoreCase("cancel")) {
			sender.sendSystemMessage(Component.literal("Shop edit cancelled."));
			reopenAfterPrompt(sender, pending);
			return false;
		}
		switch (pending.kind()) {
			case "newCategory" -> {
				ShopConfig candidate = shop().config().copy();
				ShopConfig.Category cat = new ShopConfig.Category();
				cat.name = text.trim();
				candidate.categories.add(cat);
				if (apply(sender, candidate, "Category \"" + cat.name + "\" added")) {
					openCategory(sender, candidate.categories.size() - 1);
				} else {
					openRoot(sender);
				}
			}
			case "renameCategory" -> {
				ShopConfig candidate = shop().config().copy();
				ShopConfig.Category cat = categoryAt(candidate, pending.catIndex());
				if (cat == null) {
					sender.sendSystemMessage(Component.literal("That category is gone; open the shop config again."));
					openRoot(sender);
					return false;
				}
				String old = cat.name;
				cat.name = text.trim();
				apply(sender, candidate, "Category \"" + old + "\" renamed to \"" + cat.name + "\"");
				openCategory(sender, pending.catIndex());
			}
			case "addItemId" -> {
				String id = text.trim();
				if (categoryAt(shop().config(), pending.catIndex()) == null) {
					sender.sendSystemMessage(Component.literal("That category is gone; open the shop config again."));
					openRoot(sender);
					return false;
				}
				// addEntry validates the whole candidate, so a bad or unknown
				// id is refused there with the reason
				addEntry(sender, pending.catIndex(), id);
			}
			default -> {
				sender.sendSystemMessage(Component.literal("Shop edit expired; open the shop config again."));
			}
		}
		return false;
	}

	private static void reopenAfterPrompt(ServerPlayer sender, Pending pending) {
		if (pending.catIndex() >= 0) {
			openCategory(sender, pending.catIndex());
		} else {
			openRoot(sender);
		}
	}

	// Drops a pending prompt or armed delete when the admin disconnects.
	public static void handleDisconnect(ServerPlayer player) {
		PENDING.remove(player.getUUID());
		ARMED.remove(player.getUUID());
	}

	// ---- applying ----

	// Validates the whole candidate, writes it, reloads. On any failure the
	// live shop and the file are untouched. Returns true when applied.
	static boolean apply(ServerPlayer player, ShopConfig candidate, String summary) {
		String error = ShopRules.check(candidate, ConfigManager::itemExists);
		if (error != null) {
			player.sendSystemMessage(Component.literal("Not applied: " + error));
			return false;
		}
		try {
			shop().save(candidate);
		} catch (IOException e) {
			EasyEconomyMod.LOGGER.error("shop config gui save failed", e);
			player.sendSystemMessage(Component.literal("Not applied: the shop file could not be written (see server log)."));
			return false;
		}
		try {
			EasyEconomyMod.reloadShop();
		} catch (Exception e) {
			// the file on disk is valid (it passed the same checks load()
			// runs), so a reload problem is a bug to surface, not a risk to
			// the data: balances and listings are untouched by it
			EasyEconomyMod.LOGGER.error("shop config gui reload failed", e);
			player.sendSystemMessage(Component.literal("Saved, but the live reload hit an error (see server log)."));
			return false;
		}
		player.sendSystemMessage(Component.literal(summary + "."));
		EasyEconomyMod.LOGGER.info("{} changed the shop via the config gui: {}", player.getGameProfile().name(), summary);
		return true;
	}
}
