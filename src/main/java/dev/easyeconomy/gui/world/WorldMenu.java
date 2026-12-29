package dev.easyeconomy.gui.world;

import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.challenge.ChallengeConfig;
import dev.easyeconomy.challenge.ChallengeTrack;
import dev.easyeconomy.admin.AdminConfigGui;
import dev.easyeconomy.config.ConfigManager;
import dev.easyeconomy.config.ConfigRules;
import dev.easyeconomy.config.EeConfig;
import java.util.function.Consumer;
import dev.easyeconomy.shop.ShopConfig;
import dev.easyeconomy.shop.ShopGroups;
import dev.easyeconomy.util.ItemNames;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static dev.easyeconomy.gui.world.WorldCanvas.*;
import static dev.easyeconomy.gui.world.WorldCanvas.Surface.*;

/** Private, read-only prototype to verify the renderer and input in a stock Java client. */
public final class WorldMenu {
	private static final Map<ServerPlayer, WorldMenu> OPEN = new IdentityHashMap<>();
	private static final int SESSION_TICKS = 20 * 60;
	private static final int HURT_COOLDOWN = 20 * 5;
	private static final double LEASH_SQUARED = 1.3 * 1.3;
	private static final Map<ServerPlayer, Long> LAST_HURT = new IdentityHashMap<>();
	private final ServerPlayer player;
	private final ServerLevel level;
	private final Vec3 origin;
	private final Vec3 eye;
	private final MenuPlane plane;
	private final PrivateDisplays displays;
	private final WorldCanvas canvas;
	private final List<Target> targets = new ArrayList<>();
	public enum Tab { SHOP, MARKET, SELL, CHALLENGES, ADMIN, LEADERBOARD }
	private Tab tab = Tab.SHOP;
	private int quantity = 1;
	private Runnable reviewAction;
	private String reviewTitle;
	private String reviewDetail;
	private final java.util.NavigableMap<Integer, WorldSales.Line> sellLines = new java.util.TreeMap<>();
	private boolean marketMine;
	private int marketPage;
	private boolean listView;
	private int listPage;
	private int listSlot = -1;
	private ItemStack listStack = ItemStack.EMPTY;
	private long listPrice;
	private boolean settings;
	private int settingsPage;
	private AdminConfigGui.Field field;
	private EeConfig settingsBase;
	private long number;
	private String numberText;
	private long minNumber;
	private long maxNumber;
	private Consumer<Long> saveNumber;
	private ShopConfig adminBase;
	private int adminCategory;
	private int adminEntry = -1;
	private int adminPage;
	private int adminCategoryPage;
	private int groupPage;
	private boolean groupView;
	private String editGroup;
	private boolean categoryView;
	private ShopConfig.Entry adminDraft;
	private static final Map<ServerPlayer, TextEdit> TEXT = new IdentityHashMap<>();
	private record TextEdit(long expires, Consumer<String> apply, Consumer<WorldMenu> resume) { }
	private ShopConfig.Category category;
	private ShopConfig.Entry selected;
	private String group;
	private int itemPage;
	private int categoryPage;
	private int challengePage;
	private ChallengeTrack challengeTrack = ChallengeTrack.ALL;
	private int leaderboardPage;
	private long lastClick;
	private long expires;

	private record Target(int x, int y, int w, int h, Runnable action) { }

	private WorldMenu(ServerPlayer player) {
		this.player = player;
		level = player.level();
		origin = player.position();
		eye = player.getEyePosition();
		plane = MenuPlane.capture(player.getEyePosition(), player.getYRot(), player.getXRot());
		displays = new PrivateDisplays(player, plane);
		canvas = new WorldCanvas(displays);
		expires = level.getGameTime() + SESSION_TICKS;
		selectDefaultCategory();
	}

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			LAST_HURT.entrySet().removeIf(e -> e.getKey().level().getGameTime() > e.getValue() + HURT_COOLDOWN);
			TEXT.entrySet().removeIf(e -> e.getKey().level().getGameTime() > e.getValue().expires());
			for (var e : List.copyOf(OPEN.entrySet())) {
				var scene = e.getValue();
				if (!scene.valid() || e.getKey().isShiftKeyDown()) close(e.getKey());
			}
		});
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> forget(handler.player));
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
			if (entity instanceof ServerPlayer viewer && (taken > 0 || blocked)) {
				LAST_HURT.put(viewer, viewer.level().getGameTime());
				close(viewer);
				TEXT.remove(viewer);
			}
		});
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer viewer) { close(viewer); TEXT.remove(viewer); }
		});
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> forget(oldPlayer));
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			for (var viewer : List.copyOf(OPEN.keySet())) close(viewer);
			TEXT.clear();
			LAST_HURT.clear();
		});
	}

	public static boolean tryOpen(ServerPlayer player, Tab tab) {
		close(player);
		TEXT.remove(player);
		if (!dev.easyeconomy.config.ConfigManager.get().worldMenus || !WorldPack.loaded(player)
				|| player.isShiftKeyDown() || !standing(player) || recentlyHurt(player) || !player.isAlive()
				|| player.containerMenu != player.inventoryMenu
				|| tab == Tab.ADMIN && !dev.easyeconomy.admin.AdminConfigGui.allowed(player)) return false;
		open(player, tab);
		return OPEN.containsKey(player);
	}

	static void open(ServerPlayer player, Tab tab) {
		close(player);
		var scene = new WorldMenu(player);
		scene.tab = tab;
		OPEN.put(player, scene);
		try { scene.draw(); }
		catch (RuntimeException error) {
			EasyEconomyMod.LOGGER.error("World menu could not open for {}", player.getUUID(), error);
			close(player);
			return;
		}
		player.sendOverlayMessage(Component.literal("Click to choose. Sneak to close."));
	}

	public static void close(ServerPlayer player) {
		var scene = OPEN.remove(player);
		WorldInput.unbind(player);
		if (scene != null) scene.displays.close();
	}

	private static void forget(ServerPlayer player) {
		OPEN.remove(player);
		WorldInput.unbind(player);
		TEXT.remove(player);
		LAST_HURT.remove(player);
	}

	private static boolean recentlyHurt(ServerPlayer player) {
		Long last = LAST_HURT.get(player);
		return last != null && player.level().getGameTime() <= last + HURT_COOLDOWN;
	}

	private static boolean standing(ServerPlayer player) {
		return player.onGround() && !player.isSpectator() && !player.getAbilities().flying
				&& !player.isPassenger() && !player.isSwimming() && !player.isSleeping() && player.fallDistance == 0;
	}

	private boolean valid() {
		return player.isAlive() && standing(player) && !player.hasDisconnected() && player.level() == level
				&& player.position().distanceToSqr(origin) <= LEASH_SQUARED
				&& plane.inFront(player.getEyePosition()) && level.getGameTime() <= expires
				&& player.containerMenu == player.inventoryMenu && (tab != Tab.ADMIN || admin());
	}

	public static void reposition(ServerPlayer player, Vec3 destination) {
		// A pure rotation (no position change) isn't a teleport for a world menu.
		if (player.position().distanceToSqr(destination) > 1e-10) {
			close(player);
			TEXT.remove(player);
		}
	}

	private void click() {
		if (!valid() || player.isShiftKeyDown()) { close(player); return; }
		var cursor = plane.pick(player.getEyePosition(), player.getYRot(), player.getXRot());
		if (cursor == null || !cursor.inside(0, 0, MenuPlane.WIDTH, MenuPlane.HEIGHT)) return;
		// Don't let a rendered-through-terrain legend become a clickable blind button.
		var hit = level.clip(new net.minecraft.world.level.ClipContext(player.getEyePosition(),
				plane.point(cursor.x(), cursor.y(), 0.02), net.minecraft.world.level.ClipContext.Block.COLLIDER,
				net.minecraft.world.level.ClipContext.Fluid.NONE, player));
		if (hit.getType() != net.minecraft.world.phys.HitResult.Type.MISS) { close(player); return; }
		long now = level.getGameTime();
		if (now - lastClick < 10) return;
		lastClick = now;
		expires = now + SESSION_TICKS;
		for (Target t : targets) {
			if (cursor.inside(t.x, t.y, t.w, t.h)) {
				try {
					t.action.run();
					if (OPEN.get(player) == this) draw();
				} catch (RuntimeException error) {
					EasyEconomyMod.LOGGER.error("World menu failed for {}", player.getUUID(), error);
					close(player);
					status("EasyEconomy menu closed after an error. Check the server log.");
				}
				break;
			}
		}
	}

	private void selectDefaultCategory() {
		var categories = EasyEconomyMod.shop().config().categories;
		if (!categories.contains(category)) selectCategory(categories.isEmpty() ? null : categories.getFirst());
	}

	private void selectCategory(ShopConfig.Category next) {
		category = next;
		itemPage = 0;
		group = null;
		quantity = 1;
		selected = category == null || category.items.isEmpty() ? null : category.items.getFirst();
	}

	private void draw() {
		targets.clear();
		selectDefaultCategory();
		canvas.panel(0, 0, 1040, 588, 0, BACKPLATE);
		canvas.icon(46, 42, .013, 32, new ItemStack(Items.GOLD_NUGGET));
		left(66, 42, "EasyEconomy", 25, WHITE);
		if (reviewAction == null && saveNumber == null) {
			button(237, 22, 138, 42, "Top · " + dev.easyeconomy.economy.EconomyCore.compact(balance()),
					tab == Tab.LEADERBOARD, () -> choose(Tab.LEADERBOARD));
		}
		button(957, 22, 55, 42, "×", false, () -> close(player));
		if (reviewAction != null) {
			renderReview();
		} else if (saveNumber != null && admin()) {
			renderNumber();
		} else {
			button(407, 22, 91, 42, "Shop", tab == Tab.SHOP, () -> choose(Tab.SHOP));
			button(507, 22, 104, 42, "Market", tab == Tab.MARKET, () -> choose(Tab.MARKET));
			button(620, 22, 77, 42, "Sell", tab == Tab.SELL, () -> choose(Tab.SELL));
			button(706, 22, 138, 42, "Challenges", tab == Tab.CHALLENGES, () -> choose(Tab.CHALLENGES));
			if (admin()) button(853, 22, 95, 42, "Admin", tab == Tab.ADMIN, () -> choose(Tab.ADMIN));
			switch (tab) {
				case SHOP -> renderShop();
				case SELL -> renderSell();
				case MARKET -> { if (listView) renderList(); else renderMarket(); }
				case CHALLENGES -> renderChallenges();
				case LEADERBOARD -> renderLeaderboard();
				case ADMIN -> renderAdmin();
			}
		}
		WorldInput.bind(player, displays.hitbox(eye), this::click);
		displays.publish();
	}

	private void renderShop() {
		var shop = EasyEconomyMod.shop();
		var categories = shop.config().categories;
		categoryPage = page(categoryPage, categories.size(), 8);
		for (int i = 0; i < 8 && categoryPage * 8 + i < categories.size(); i++) {
			var c = categories.get(categoryPage * 8 + i);
			int y = 92 + i * 51;
			boolean active = category == c;
			canvas.panel(23, y, 185, 43, .005, active ? PRIMARY : BUTTON);
			var item = shop.itemById(c.icon);
			canvas.icon(45, y + 21, .018, 27, new ItemStack(item == null ? Items.CHEST : item));
			left(68, y + 22, WorldAssets.fit(c.name, 132, 17), 17, active ? INK : WHITE);
			hit(23, y, 185, 43, () -> selectCategory(c));
		}
		pager(25, 526, 185, categoryPage, categories.size(), 8, p -> categoryPage = p);
		if (category == null) { text(530, 285, "Shop is empty", 29, SUBTLE); return; }

		List<ShopConfig.Entry> entries = new ArrayList<>();
		Set<String> groups = new HashSet<>();
		for (var item : category.items) {
			if (group == null && (item.fromGroup == null || groups.add(item.fromGroup))) entries.add(item);
			else if (group != null && group.equals(item.fromGroup)) entries.add(item);
		}
		if (group != null) button(224, 510, 141, 41, "Back", false, () -> selectCategory(category));
		itemPage = page(itemPage, entries.size(), 9);
		for (int i = 0; i < 9 && itemPage * 9 + i < entries.size(); i++) {
			var item = entries.get(itemPage * 9 + i);
			int x = 224 + (i % 3) * 156, y = 92 + (i / 3) * 137;
			canvas.panel(x, y, 146, 128, .007, item == selected ? SELECTED : TILE);
			canvas.icon(x + 73, y + 47, .02, 62, new ItemStack(shop.itemOf(item)));
			String name = group == null && item.fromGroup != null ? item.fromGroup : ItemNames.pretty(item.item);
			text(x + 73, y + 92, WorldAssets.fit(name, 136, 17), 17, WHITE);
			text(x + 73, y + 112, item.buyPrice > 0 ? Long.toString(item.buyPrice) : "Sell only", 17, SUBTLE);
			hit(x, y, 146, 128, () -> { selected = item; quantity = 1; });
		}
		pager(375, 511, 307, itemPage, entries.size(), 9, p -> itemPage = p);
		if (selected == null) return;
		var entry = selected;
		canvas.panel(703, 92, 310, 459, .009, DETAIL);
		canvas.icon(858, 203, .023, 108, new ItemStack(shop.itemOf(entry)));
		String name = group == null && entry.fromGroup != null ? entry.fromGroup : ItemNames.pretty(entry.item);
		text(858, 278, fit(name, 21), 24, WHITE);
		text(858, 333, entry.buyPrice > 0 ? "Buy · " + entry.buyPrice + " each" : "Not for sale", 21, SUBTLE);
		text(858, 366, entry.sellPrice > 0 ? "Server pays · " + entry.sellPrice + " each" : "No server buyback", 21, SUBTLE);
		int limit = shop.limitRemaining(player.getUUID(), entry);
		if (limit >= 0) text(858, 399, "Limit left · " + limit, 20, SUBTLE);
		if (group == null && entry.fromGroup != null) {
			button(734, 477, 248, 42, "Show items", true, () -> { group = entry.fromGroup; itemPage = 0; });
			return;
		}
		long sellable = WorldSales.scan(player, shop.config()).values().stream()
				.filter(line -> line.entry().item.equals(entry.item)).mapToInt(line -> line.stack().getCount()).sum();
		if (sellable > 0) button(724, 510, 267, 34, "Select " + sellable + " to sell", false, () -> {
			choose(Tab.SELL);
			for (var line : WorldSales.scan(player, shop.config()).values()) {
				if (line.entry().item.equals(entry.item)) sellLines.put(line.slot(), line);
			}
		});
		if (entry.buyPrice <= 0) return;
		int max = (int) Math.min(64L, balance() / entry.buyPrice);
		if (limit >= 0) max = Math.min(max, limit);
		if (max <= 0) {
			text(858, 493, limit == 0 ? "Buy limit reached" : "Not enough " + moneyName(), 21, SUBTLE);
			return;
		}
		quantity = Math.min(quantity, max);
		int[] choices = java.util.stream.IntStream.of(1, Math.min(16, max), max).distinct().toArray();
		for (int i = 0; i < choices.length; i++) {
			int n = choices[i];
			button(724 + i * 92, 419, 82, 36, Integer.toString(n), quantity == n, () -> quantity = n);
		}
		int count = quantity;
		long total = count * entry.buyPrice; // bounded by available balance above
		ShopConfig snapshot = shop.config();
		button(724, 463, 267, 43, "Buy " + count + " for " + total, true,
				() -> review("Buy " + count + " × " + name, "Total: " + coins(total), () -> {
					if (snapshot != shop.config()) { status("The shop changed. Review the new prices."); return; }
					var result = shop.buy(player, player.level(), entry, count);
					status(switch (result) {
						case OK -> "Bought " + count + " × " + name + " for " + coins(total) + ".";
						case OK_PARTIAL, OK_SAVE_UNVERIFIED, OK_PARTIAL_SAVE_UNVERIFIED -> "Purchase recorded, but delivery or inventory save needs an admin check.";
						case INSUFFICIENT_FUNDS -> "Not enough " + moneyName() + ".";
						case LIMIT_REACHED -> "Your buy limit changed. Review the amount.";
						case NO_ROOM -> "Your inventory is full.";
						case SAVE_FAILED -> "Balance could not be saved. Nothing bought.";
						default -> "This item couldn't be bought.";
					});
				}));
	}

	private boolean admin() { return dev.easyeconomy.admin.AdminConfigGui.allowed(player); }
	private long balance() { return EasyEconomyMod.economy().core().balance(player.getUUID()); }
	private String coins(long amount) { return EasyEconomyMod.economy().format(amount); }
	private String moneyName() { return dev.easyeconomy.config.ConfigManager.get().currencyPlural; }
	private void status(String message) { player.sendSystemMessage(Component.literal(message)); }

	private void choose(Tab next) {
		tab = next;
		reviewAction = null;
		sellLines.clear();
		listView = false;
	}

	private void review(String title, String detail, Runnable action) {
		reviewTitle = title;
		reviewDetail = detail;
		reviewAction = action;
	}

	private void renderReview() {
		canvas.panel(184, 132, 672, 320, .007, DETAIL);
		text(520, 195, fit(reviewTitle, 38), 27, WHITE);
		text(520, 253, fit(reviewDetail, 55), 21, SUBTLE);
		button(276, 332, 222, 51, "Back", false, () -> reviewAction = null);
		button(542, 332, 222, 51, "Confirm", true, () -> {
			Runnable action = reviewAction;
			reviewAction = null;
			action.run();
		});
	}

	private void renderAdmin() {
		if (!admin()) { text(520, 274, "Operator permission required", 26, SUBTLE); return; }
		button(23, 87, 107, 35, "Shop", !settings, () -> { settings = false; field = null; });
		button(140, 87, 120, 35, "Settings", settings, () -> { settings = true; field = null; });
		if (settings) renderSettings(); else renderShopEditor();
	}

	private void renderSettings() {
		var config = ConfigManager.get();
		var fields = AdminConfigGui.FIELDS;
		if (config != settingsBase) { settingsBase = config; field = null; }
		settingsPage = page(settingsPage, fields.size(), 7);
		for (int i = 0; i < 7 && settingsPage * 7 + i < fields.size(); i++) {
			var f = fields.get(settingsPage * 7 + i);
			int y = 142 + i * 52;
			canvas.panel(23, y, 440, 43, .007, f == field ? SELECTED : TILE);
			canvas.icon(51, y + 22, .019, 30, new ItemStack(f.carrier()));
			left(80, y + 21, WorldAssets.fit(f.label(), 210, 18), 18, WHITE);
			right(447, y + 21, WorldAssets.fit(AdminConfigGui.valueText(config, f).replace("minecraft:", ""), 150, 16), 16, SUBTLE);
			hit(23, y, 440, 43, () -> field = f);
		}
		pager(23, 517, 440, settingsPage, fields.size(), 7, p -> settingsPage = p);
		if (field == null) { text(734, 292, "Select a setting", 26, SUBTLE); return; }
		var f = field;
		canvas.panel(480, 141, 532, 400, .008, DETAIL);
		canvas.icon(746, 205, .018, 61, new ItemStack(f.carrier()));
		text(746, 263, f.label(), 26, WHITE);
		text(746, 317, WorldAssets.fit(AdminConfigGui.valueText(config, f), 500, 21), 21, SUBTLE);
		if (f.note() != null) text(746, 366, fit(f.note(), 54), 17, SUBTLE);
		button(603, 435, 286, 47, "Edit value", true, () -> {
			switch (f.kind()) {
				case TOGGLE -> {
					boolean next = !AdminConfigGui.getToggle(config, f.key());
					review(f.label(), next ? "Turn on" : "Turn off", () -> {
						var candidate = config.copy();
						AdminConfigGui.setToggle(candidate, f.key(), next);
						applySetting(config, candidate, f);
					});
				}
				case NUMBER -> editNumber(f.label(), ConfigRules.getNumber(config, f.key()),
						ConfigRules.minFor(f.key(), config), ConfigRules.maxFor(f.key(), config), value -> {
							var candidate = config.copy();
							ConfigRules.setNumber(candidate, f.key(), value);
							applySetting(config, candidate, f);
						});
				case TEXT, DENOMS -> editText(f.label(), value -> {
					var candidate = config.copy();
					if (f.kind() == AdminConfigGui.Kind.DENOMS) candidate.denominations = ConfigRules.parseDenominations(value);
					else ConfigRules.setString(candidate, f.key(), value);
					applySetting(config, candidate, f);
				});
			}
		});
	}

	private void applySetting(EeConfig old, EeConfig candidate, AdminConfigGui.Field f) {
		if (!admin()) return;
		if (ConfigManager.get() != old) { status("Settings changed. Open Settings again to review them."); return; }
		AdminConfigGui.apply(player, candidate, f.label() + ": " + AdminConfigGui.valueText(candidate, f), f.note());
		if (!ConfigManager.get().worldMenus || !WorldPack.loaded(player)) close(player);
	}

	private void editText(String label, Consumer<String> save) {
		if (!admin()) return;
		close(player);
		TEXT.put(player, new TextEdit(player.level().getGameTime() + 20 * 45, save, menu -> {
			menu.settings = settings;
			menu.adminCategory = adminCategory;
			menu.adminCategoryPage = adminCategoryPage;
			menu.categoryView = categoryView;
			menu.groupView = groupView;
			menu.editGroup = editGroup;
			menu.groupPage = groupPage;
		}));
		status("Type a new value for " + label + " in chat within 45 seconds, or type cancel. This won't go to public chat.");
	}

	public static boolean handleChat(ServerPlayer player, String message) {
		var edit = TEXT.remove(player);
		if (edit == null) return true;
		if (!AdminConfigGui.allowed(player) || player.level().getGameTime() > edit.expires()) return false;
		if (!message.strip().equalsIgnoreCase("cancel")) {
			try { edit.apply().accept(message.strip()); }
			catch (IllegalArgumentException e) { player.sendSystemMessage(Component.literal("Not applied: " + e.getMessage())); }
		}
		if (tryOpen(player, Tab.ADMIN)) {
			var menu = OPEN.get(player);
			edit.resume().accept(menu);
			menu.draw();
		}
		return false;
	}

	private void editNumber(String title, long value, long min, long max, Consumer<Long> save) {
		number = value;
		numberText = title;
		minNumber = min;
		maxNumber = max;
		saveNumber = save;
	}

	private void renderNumber() {
		canvas.panel(224, 85, 592, 451, .008, DETAIL);
		text(520, 115, fit(numberText, 41), 26, WHITE);
		text(520, 165, Long.toString(number), 36, WHITE);
		text(520, 199, minNumber + " to " + maxNumber, 18, SUBTLE);
		var keys = List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "C", "0", "<");
		for (int i = 0; i < 12; i++) {
			String key = keys.get(i);
			button(345 + i % 3 * 120, 222 + i / 3 * 52, 110, 45, key, false, () -> {
				if (key.equals("C")) number = 0;
				else if (key.equals("<")) number /= 10;
				else if (number <= (Long.MAX_VALUE - Integer.parseInt(key)) / 10) number = number * 10 + Integer.parseInt(key);
			});
		}
		button(272, 457, 211, 46, "Back", false, () -> saveNumber = null);
		if (number >= minNumber && number <= maxNumber) button(556, 457, 211, 46, "Save value", true, () -> {
			var action = saveNumber;
			saveNumber = null;
			action.accept(number);
		});
	}

	private void renderShopEditor() {
		var shop = EasyEconomyMod.shop();
		var current = shop.config();
		if (current != adminBase) {
			adminBase = current;
			adminEntry = -1;
			adminDraft = null;
		}
		button(275, 87, 122, 35, "+ Category", false, () -> editText("new category name", name -> shopEdit(current, candidate -> {
			var cat = new ShopConfig.Category();
			cat.name = name;
			candidate.categories.add(cat);
		}, "Created category " + name)));
		button(407, 87, 114, 35, "Groups", groupView, () -> { groupView = !groupView; categoryView = false; });
		if (groupView) { renderGroups(current); return; }

		var categories = current.categories;
		adminCategoryPage = page(adminCategoryPage, categories.size(), 7);
		for (int i = 0; i < 7 && adminCategoryPage * 7 + i < categories.size(); i++) {
			int n = adminCategoryPage * 7 + i;
			button(23, 141 + 49 * i, 185, 42, fit(categories.get(n).name, 16), adminCategory == n, () -> {
				adminCategory = n;
				adminEntry = -1;
				adminPage = 0;
				adminDraft = null;
			});
		}
		pager(23, 505, 185, adminCategoryPage, categories.size(), 7, p -> adminCategoryPage = p);
		if (categories.isEmpty()) return;
		adminCategory = Math.min(adminCategory, categories.size() - 1);
		var category = categories.get(adminCategory);
		int active = adminCategory;
		button(531, 87, 143, 35, "Edit category", categoryView, () -> categoryView = !categoryView);
		if (categoryView) { renderCategoryEditor(current, category, active); return; }
		button(684, 87, 102, 35, "+ Held", false, () -> {
			var stack = player.getMainHandItem();
			if (stack.isEmpty() || dev.easyeconomy.currency.CurrencyItems.isCurrency(stack)) { status("Hold a non-currency item first."); return; }
			addShopItem(current, active, itemId(stack));
		});
		button(796, 87, 102, 35, "+ By ID", false, () -> editText("item ID (e.g. minecraft:diamond)", id -> addShopItem(current, active, id)));
		button(908, 87, 105, 35, "+ Group", false, () -> {
			groupView = true;
			editGroup = null;
		});
		adminPage = page(adminPage, category.items.size(), 9);
		for (int i = 0; i < 9 && adminPage * 9 + i < category.items.size(); i++) {
			int n = adminPage * 9 + i;
			var entry = category.items.get(n);
			int x = 223 + (i % 3) * 156, y = 141 + (i / 3) * 117;
			canvas.panel(x, y, 146, 106, .007, n == adminEntry ? SELECTED : TILE);
			canvas.icon(x + 73, y + 36, .019, 54, new ItemStack(shop.itemOf(entry)));
			text(x + 73, y + 80, WorldAssets.fit(ItemNames.pretty(entry.item), 134, 16), 16, WHITE);
			hit(x, y, 146, 106, () -> {
				adminEntry = n;
				adminDraft = current.copy().categories.get(adminCategory).items.get(n);
			});
		}
		pager(223, 505, 458, adminPage, category.items.size(), 9, p -> adminPage = p);
		if (adminDraft == null) return;
		var draft = adminDraft;
		canvas.panel(695, 141, 317, 400, .008, DETAIL);
		text(853, 173, fit(ItemNames.pretty(draft.item), 22), 25, WHITE);
		if (draft.fromGroup != null) {
			text(853, 264, "Part of " + fit(draft.fromGroup, 21), 21, SUBTLE);
			button(723, 310, 260, 42, "Edit group prices", true, () -> {
				String g = draft.fromGroup;
				groupView = true;
				editGroup = g;
			});
			return;
		}
		String[] keys = { "buyPrice", "sellPrice", "limitCount", "limitSeconds" };
		String[] labels = { "Buy price", "Sell price", "Buy limit", "Window (sec)" };
		for (int i = 0; i < keys.length; i++) {
			String key = keys[i], label = labels[i];
			long value = dev.easyeconomy.shop.ShopRules.getNumber(draft, key);
			button(719, 211 + 51 * i, 267, 43, label + ": " + value, false, () -> editNumber(label, value,
					dev.easyeconomy.shop.ShopRules.minFor(key), dev.easyeconomy.shop.ShopRules.maxFor(key),
					v -> dev.easyeconomy.shop.ShopRules.setNumber(draft, key, v)));
		}
		int cat = adminCategory, entry = adminEntry;
		button(719, 433, 267, 43, "Save item", true, () -> {
			if (!admin() || current != shop.config()) { status("The shop changed. Review the item again."); return; }
			var candidate = current.copy();
			candidate.categories.get(cat).items.set(entry, draft);
			dev.easyeconomy.admin.ShopAdminGui.apply(player, candidate, "Saved " + ItemNames.pretty(draft.item));
		});
		button(719, 486, 267, 36, "Remove item", false, () -> review("Remove " + ItemNames.pretty(draft.item), "This takes the item out of the server shop.", () -> {
			if (!admin() || current != shop.config()) { status("The shop changed. Review the item again."); return; }
			var candidate = current.copy();
			candidate.categories.get(cat).items.remove(entry);
			dev.easyeconomy.admin.ShopAdminGui.apply(player, candidate, "Removed " + ItemNames.pretty(draft.item));
		}));
	}

	private static String itemId(ItemStack stack) {
		return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
	}

	private void shopEdit(ShopConfig snapshot, Consumer<ShopConfig> edit, String summary) {
		if (!admin()) return;
		if (snapshot != EasyEconomyMod.shop().config()) { status("The shop changed. Review it again before editing."); return; }
		var candidate = ShopGroups.collapse(snapshot);
		try { edit.accept(candidate); }
		catch (IllegalArgumentException e) { status("Not applied: " + e.getMessage()); return; }
		if (ShopGroups.expand(candidate) != 0) { status("Not applied: a category uses an empty or missing group."); return; }
		dev.easyeconomy.admin.ShopAdminGui.apply(player, candidate, summary);
	}

	private static void requireNoError(String problem) {
		if (problem != null) throw new IllegalArgumentException(problem);
	}

	private void addShopItem(ShopConfig snapshot, int category, String id) {
		shopEdit(snapshot, candidate -> {
			var entry = new ShopConfig.Entry();
			entry.item = id;
			candidate.categories.get(category).items.add(entry);
		}, "Added " + id + " with prices set to 0");
	}

	private void renderCategoryEditor(ShopConfig snapshot, ShopConfig.Category category, int index) {
		canvas.panel(225, 145, 785, 396, .009, DETAIL);
		text(617, 183, fit(category.name, 32), 28, WHITE);
		text(617, 220, "Icon: " + fit(category.icon, 42), 19, SUBTLE);
		button(264, 269, 212, 43, "Rename", false, () -> editText("category name", name ->
				shopEdit(snapshot, c -> c.categories.get(index).name = name, "Renamed category to " + name)));
		button(500, 269, 230, 43, "Use held icon", false, () -> {
			var held = player.getMainHandItem();
			if (held.isEmpty()) { status("Hold the icon item first."); return; }
			shopEdit(snapshot, c -> c.categories.get(index).icon = itemId(held), "Changed category icon");
		});
		button(751, 269, 220, 43, "Set icon by ID", false, () -> editText("icon ID", id ->
				shopEdit(snapshot, c -> c.categories.get(index).icon = id, "Changed category icon")));
		var existing = new HashSet<String>();
		for (var e : category.items) existing.add(e.item);
		var adding = new java.util.LinkedHashSet<String>();
		for (int i = 0; i < 36; i++) {
			var stack = player.getInventory().getItem(i);
			if (!stack.isEmpty() && !dev.easyeconomy.currency.CurrencyItems.isCurrency(stack)
					&& !existing.contains(itemId(stack))) adding.add(itemId(stack));
		}
		if (!adding.isEmpty()) button(326, 349, 255, 45, "+ Inventory (" + adding.size() + ")", false, () ->
			review("Add " + adding.size() + " item types", "All prices start at 0. No items are taken.", () ->
				shopEdit(snapshot, c -> {
					for (String id : adding) {
						var entry = new ShopConfig.Entry(); entry.item = id; c.categories.get(index).items.add(entry);
					}
				}, "Added " + adding.size() + " inventory items")));
		button(647, 349, 255, 45, "Remove category", false, () ->
			review("Remove " + category.name, "Every shop entry in this category will be removed.", () -> {
				shopEdit(snapshot, c -> c.categories.remove(index), "Removed " + category.name);
				categoryView = false;
			}));
		button(466, 449, 302, 47, "Back to items", true, () -> categoryView = false);
	}

	private void renderGroups(ShopConfig snapshot) {
		var groups = new ArrayList<>(snapshot.groups.keySet());
		groupPage = page(groupPage, groups.size(), 7);
		button(23, 141, 223, 39, "+ Create group", false, () -> editText("group name | item IDs separated by spaces", text -> {
			String[] bits = text.split("\\|", 2);
			if (bits.length != 2 || bits[1].isBlank()) throw new IllegalArgumentException("use a name, then |, then one or more item IDs");
			String name = bits[0].strip();
			shopEdit(snapshot, c -> requireNoError(ShopGroups.create(c, name, List.of(bits[1].strip().split("[ ,]+")))), "Created group " + name);
			editGroup = name;
		}));
		for (int i = 0; i < 7 && groupPage * 7 + i < groups.size(); i++) {
			String g = groups.get(groupPage * 7 + i);
			button(23, 190 + i * 45, 223, 38, fit(g, 18), g.equals(editGroup), () -> editGroup = g);
		}
		pager(23, 517, 223, groupPage, groups.size(), 7, p -> groupPage = p);
		if (editGroup == null || !snapshot.groups.containsKey(editGroup)) return;
		String g = editGroup;
		var items = snapshot.groups.get(g);
		canvas.panel(271, 146, 741, 398, .008, DETAIL);
		text(643, 184, fit(g, 31), 26, WHITE);
		text(643, 226, items.size() + " item types", 20, SUBTLE);
		text(643, 262, fit(String.join(", ", items.stream().limit(3).map(ItemNames::pretty).toList()), 51), 18, SUBTLE);
		button(304, 305, 213, 43, "+ Add item ID", false, () -> editText("item ID to add", id ->
				shopEdit(snapshot, c -> requireNoError(ShopGroups.addItem(c, g, id)), "Added " + id + " to " + g)));
		button(534, 305, 211, 43, "Remove item ID", false, () -> editText("item ID to remove", id ->
				shopEdit(snapshot, c -> requireNoError(ShopGroups.removeItem(c, g, id)), "Removed " + id + " from " + g)));
		button(763, 305, 211, 43, "Delete group", false, () -> review("Delete " + g, "Only unused groups can be deleted here.", () ->
				shopEdit(snapshot, c -> requireNoError(ShopGroups.delete(c, g, false)), "Deleted group " + g)));
		if (snapshot.categories.isEmpty()) return;
		int index = Math.min(adminCategory, snapshot.categories.size() - 1);
		var category = snapshot.categories.get(index);
		var folded = ShopGroups.collapse(snapshot);
		var groupEntry = folded.categories.get(index).items.stream().filter(e -> g.equals(e.group)).findFirst().orElse(null);
		text(643, 383, "Category: " + fit(category.name, 28), 21, WHITE);
		if (groupEntry == null) {
			button(390, 427, 503, 44, "Add group to this category", true, () -> shopEdit(snapshot, c -> {
				var e = new ShopConfig.Entry(); e.group = g; c.categories.get(index).items.add(e);
			}, "Added group " + g + " with prices set to 0"));
			return;
		}
		String[] keys = { "buyPrice", "sellPrice", "limitCount", "limitSeconds" };
		String[] labels = { "Buy", "Sell", "Limit", "Seconds" };
		for (int i = 0; i < keys.length; i++) {
			String key = keys[i];
			long value = dev.easyeconomy.shop.ShopRules.getNumber(groupEntry, key);
			button(288 + i * 176, 418, 165, 39, labels[i] + ": " + value, false, () -> editNumber(labelsForGroup(key), value,
					dev.easyeconomy.shop.ShopRules.minFor(key), dev.easyeconomy.shop.ShopRules.maxFor(key), n ->
					shopEdit(snapshot, c -> c.categories.get(index).items.stream().filter(e -> g.equals(e.group)).findFirst()
							.ifPresent(e -> dev.easyeconomy.shop.ShopRules.setNumber(e, key, n)), "Updated group " + g)));
		}
		button(426, 478, 440, 40, "Remove group from this category", false, () ->
			review("Remove " + g + " from shop", "The group itself is kept.", () ->
				shopEdit(snapshot, c -> c.categories.get(index).items.removeIf(e -> g.equals(e.group) || g.equals(e.fromGroup)), "Removed group from " + category.name)));
	}

	private static String labelsForGroup(String key) {
		return switch (key) {
			case "buyPrice" -> "Group buy price";
			case "sellPrice" -> "Group sell price";
			case "limitCount" -> "Group buy limit";
			default -> "Group limit window (seconds)";
		};
	}

	private void renderSell() {
		var shop = EasyEconomyMod.shop();
		var snapshot = shop.config();
		var stock = WorldSales.scan(player, snapshot);
		sellLines.values().removeIf(l -> !WorldSales.matches(l, stock.get(l.slot())));
		left(23, 103, "Sell", 28, WHITE);
		left(23, 138, "Click stacks to select what you want to sell.", 20, SUBTLE);
		for (int i = 0; i < 36; i++) {
			int slot = i < 27 ? i + 9 : i - 27;
			var line = stock.get(slot);
			int x = 23 + i % 9 * 66, y = 172 + i / 9 * 75 + (i >= 27 ? 10 : 0);
			cell(x, y, 60, player.getInventory().getItem(slot), sellLines.containsKey(slot), line != null);
			if (line != null) hit(x, y, 60, 60, () -> {
				if (sellLines.remove(slot) == null) sellLines.put(slot, line);
			});
		}
		canvas.panel(638, 92, 374, 451, .007, DETAIL);
		text(825, 126, "You are selling", 24, WHITE);
		var groups = new java.util.LinkedHashMap<String, Integer>();
		for (var line : sellLines.values()) groups.merge(ItemNames.pretty(line.entry().item), line.stack().getCount(), Integer::sum);
		int row = 0;
		for (var e : groups.entrySet()) {
			if (row == 5) { text(825, 371, "+ " + (groups.size() - row) + " more item types", 17, SUBTLE); break; }
			text(825, 175 + 39 * row++, fit(e.getKey(), 21) + " × " + e.getValue(), 20, WHITE);
		}
		long value = WorldSales.total(sellLines.values());
		text(825, 406, value < 0 ? "Total is too large" : "Total: " + coins(value), 24, WHITE);
		if (value > 0) {
			var selected = List.copyOf(sellLines.values());
			int count = selected.stream().mapToInt(l -> l.stack().getCount()).sum();
			button(668, 434, 313, 42, "Sell for " + value, true,
					() -> review("Sell " + count + " items", "Total: " + coins(value), () -> {
						status(WorldSales.sell(player, snapshot, selected, value));
						sellLines.clear();
					}));
		}
		button(668, 487, 151, 38, "Select all", false, () -> sellLines.putAll(stock));
		button(830, 487, 151, 38, "Clear", false, sellLines::clear);
	}

	private void cell(int x, int y, int size, ItemStack stack, boolean selected, boolean enabled) {
		canvas.panel(x, y, size, size, .009, selected ? SELECTED : enabled ? TILE : DETAIL);
		if (!stack.isEmpty()) {
			canvas.icon(x + size / 2, y + size / 2 - 4, .019, enabled ? size - 16 : size - 29, iconCopy(stack));
			if (stack.getCount() > 1) right(x + size - 5, y + size - 12, Integer.toString(stack.getCount()), 14, enabled ? WHITE : SUBTLE);
		}
	}

	private static ItemStack iconCopy(ItemStack stack) {
		// Real item art, without sending unneeded inventory/listing metadata.
		return new ItemStack(stack.getItem());
	}

	private void renderMarket() {
		var service = EasyEconomyMod.playerShop();
		var listings = marketMine ? service.of(player.getUUID()) : service.all();
		var ops = player.registryAccess().createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
		left(23, 109, marketMine ? "My listings" : "Player market", 28, WHITE);
		button(674, 90, 150, 40, marketMine ? "All listings" : "My listings", false, () -> {
			marketMine = !marketMine;
			marketPage = 0;
		});
		button(836, 90, 175, 40, "List an item", true, () -> {
			listView = true;
			listSlot = -1;
			listStack = ItemStack.EMPTY;
			listPage = 0;
			listPrice = 0;
		});
		marketPage = page(marketPage, listings.size(), 5);
		if (listings.isEmpty()) text(520, 312, "No listings yet", 26, SUBTLE);
		for (int i = 0; i < 5 && marketPage * 5 + i < listings.size(); i++) {
			var listing = listings.get(marketPage * 5 + i);
			ItemStack stack = listing.stack(ops);
			String name = label(stack);
			boolean own = listing.seller.equals(player.getUUID());
			int y = 148 + i * 72;
			canvas.panel(23, y, 988, 62, .009, TILE);
			canvas.icon(66, y + 31, .019, 46, iconCopy(stack));
			left(104, y + 31, WorldAssets.fit(name, 370, 20), 20, WHITE);
			left(500, y + 31, WorldAssets.fit(listing.sellerName, 180, 18), 18, SUBTLE);
			right(868, y + 31, WorldAssets.fit(coins(listing.price), 180, 20), 20, WHITE);
			button(889, y + 11, 100, 40, own ? "Cancel" : "Buy", false, () ->
				review((own ? "Cancel: " : "Buy: ") + name,
						own ? "The stack will be returned to you." : "From " + listing.sellerName + " for " + coins(listing.price),
						() -> {
							if (own) status(service.cancel(player, listing.id)
									? "Listing cancelled. Item returned." : "Could not cancel this listing. Check inventory space.");
							else status(switch (service.buy(player, listing.id)) {
								case OK -> "Bought " + name + " from " + listing.sellerName + " for " + coins(listing.price) + ".";
								case NOT_FOUND -> "This listing is gone.";
								case OWN_LISTING -> "That listing is yours.";
								case INSUFFICIENT_FUNDS -> "Not enough " + moneyName() + ".";
								case SELLER_OVER_MAX -> "The seller can't hold any more " + moneyName() + ".";
								case NO_ROOM -> "Your inventory is full.";
								case FAILED -> "The sale couldn't be completed.";
							});
						}));
		}
		pager(330, 521, 380, marketPage, listings.size(), 5, p -> marketPage = p);
	}

	private static String label(ItemStack stack) {
		String name = stack.getHoverName().getString();
		String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
		if (ItemNames.looksRaw(name, id)) name = ItemNames.pretty(id);
		return name + (stack.getCount() > 1 ? " × " + stack.getCount() : "");
	}

	private void renderList() {
		var inv = player.getInventory();
		if (listSlot >= 0 && !ItemStack.matches(listStack, inv.getItem(listSlot))) {
			listSlot = -1;
			listStack = ItemStack.EMPTY;
		}
		left(23, 101, "List an item", 28, WHITE);
		left(23, 134, "Pick a stack from your inventory, then set its price.", 19, SUBTLE);
		var slots = new ArrayList<Integer>();
		for (int i = 0; i < 36; i++) {
			var stack = inv.getItem(i);
			if (!stack.isEmpty() && !dev.easyeconomy.currency.CurrencyItems.isCurrency(stack)) slots.add(i);
		}
		listPage = page(listPage, slots.size(), 16);
		for (int i = 0; i < 16 && listPage * 16 + i < slots.size(); i++) {
			int slot = slots.get(listPage * 16 + i);
			var stack = inv.getItem(slot);
			int x = 23 + i % 4 * 82, y = 161 + i / 4 * 82;
			cell(x, y, 74, stack, listSlot == slot, true);
			ItemStack shown = stack.copy();
			hit(x, y, 74, 74, () -> { listSlot = slot; listStack = shown; });
		}
		pager(23, 493, 320, listPage, slots.size(), 16, p -> listPage = p);
		button(23, 535, 123, 36, "Back", false, () -> listView = false);
		canvas.panel(370, 161, 303, 358, .008, DETAIL);
		text(521, 190, "Price for the whole stack", 21, SUBTLE);
		text(521, 241, Long.toString(listPrice), 32, WHITE);
		var keys = List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "C", "0", "00");
		for (int i = 0; i < 12; i++) {
			String key = keys.get(i);
			button(390 + i % 3 * 88, 273 + i / 3 * 52, 80, 44, key, false, () -> {
				if (key.equals("C")) { listPrice = 0; return; }
				long n;
				try { n = Long.parseLong(listPrice + key); }
				catch (NumberFormatException e) { return; }
				if (n <= dev.easyeconomy.config.ConfigManager.get().maxBalance) listPrice = n;
			});
		}
		canvas.panel(696, 161, 315, 358, .008, DETAIL);
		if (listStack.isEmpty()) {
			text(853, 317, "Select a stack", 24, SUBTLE);
			return;
		}
		canvas.icon(853, 244, .02, 96, iconCopy(listStack));
		String name = label(listStack);
		text(853, 318, fit(name, 23), 25, WHITE);
		text(853, 372, "Cancel any time in My Listings.", 18, SUBTLE);
		if (listPrice <= 0) return;
		int slot = listSlot;
		long ask = listPrice;
		var stack = listStack;
		button(719, 435, 270, 50, "List for " + ask, true, () ->
			review("List " + name, "Whole stack for " + coins(ask), () -> {
				var result = EasyEconomyMod.playerShop().listSlot(player, slot, stack, ask);
				status(switch (result) {
					case OK -> "Listed for " + coins(ask) + ".";
					case NO_ITEM -> "That stack changed. Select it again.";
					case IS_CURRENCY -> "Currency items can't be listed.";
					case BAD_PRICE -> "That price isn't allowed.";
					case TOO_MANY -> "You already have too many listings.";
					case FAILED -> "The listing couldn't be saved.";
				});
				if (result == dev.easyeconomy.pshop.PlayerShopService.ListResult.OK) {
					listView = false;
					marketMine = true;
					marketPage = 0;
				}
			}));
	}

	private void renderLeaderboard() {
		var rows = EasyEconomyMod.economy().leaderboard(level.getServer());
		var me = rows.stream().filter(row -> row.id().equals(player.getUUID())).findFirst().orElse(null);
		left(23, 107, "Wallet balance leaderboard", 28, WHITE);
		right(1014, 107, me == null ? "Your rank: unranked" : "Your rank: #" + me.rank(), 19, SUBTLE);
		leaderboardPage = page(leaderboardPage, rows.size(), 6);
		if (rows.isEmpty()) text(520, 286, "No ranked accounts yet", 22, SUBTLE);
		for (int i = 0; i < 6 && leaderboardPage * 6 + i < rows.size(); i++) {
			var row = rows.get(leaderboardPage * 6 + i);
			int x = 23 + (i % 2) * 500, y = 139 + (i / 2) * 129;
			boolean yours = row.id().equals(player.getUUID());
			canvas.panel(x, y, 491, 117, .007, yours ? SELECTED : TILE);
			text(x + 54, y + 50, "#" + row.rank(), 26, WHITE);
			left(x + 106, y + 35, WorldAssets.fit(yours ? row.name() + " (you)" : row.name(), 350, 22), 22, WHITE);
			left(x + 106, y + 78, WorldAssets.fit(coins(row.balance()), 350, 24), 24, SUBTLE);
		}
		pager(343, 530, 354, leaderboardPage, rows.size(), 6, p -> leaderboardPage = p);
	}

	private void renderChallenges() {
		var service = EasyEconomyMod.challenges();
		var catalog = service.config().challenges;
		var tracks = ChallengeTrack.visible(catalog);
		if (!tracks.contains(challengeTrack)) challengeTrack = ChallengeTrack.ALL;
		var challenges = challengeTrack.filter(catalog);
		var uuid = player.getUUID();
		left(23, 107, "Challenges", 28, WHITE);
		if (tracks.size() > 1) for (int i = 0; i < tracks.size(); i++) {
			var choice = tracks.get(i);
			String gate = service.dimensionHint(choice.dimension);
			String label = choice.title + (gate.equals("Portal access locked") ? " · Locked" : gate.isEmpty() ? "" : " · Rules");
			int x = 322 + i * 176;
			boolean selectedTrack = choice == challengeTrack;
			canvas.panel(x, 84, 138, 42, .014, selectedTrack ? PRIMARY : BUTTON);
			text(x + 69, 105, label, 15, selectedTrack ? INK : WHITE);
			hit(x, 84, 138, 42, () -> {
				challengeTrack = choice;
				challengePage = 0;
			});
		}
		challengePage = page(challengePage, challenges.size(), 6);
		for (int i = 0; i < 6 && challengePage * 6 + i < challenges.size(); i++) {
			ChallengeConfig.Challenge challenge = challenges.get(challengePage * 6 + i);
			int x = 23 + (i % 2) * 500, y = 139 + (i / 2) * 129;
			canvas.panel(x, y, 491, 117, .007, TILE);
			canvas.icon(x + 49, y + 48, .021, 59, new ItemStack(service.iconOf(challenge)));
			left(x + 92, y + 30, WorldAssets.fit(challenge.name, 300, 22), 22, WHITE);
			left(x + 92, y + 60, WorldAssets.fit(challenge.description, 380, 16), 16, SUBTLE);
			right(x + 470, y + 30, "+" + challenge.reward, 22, WHITE);
			long cooldown = service.cooldownLeft(uuid, challenge.id);
			String status = service.pendingOf(uuid, challenge.id) > 0 ? "Reward pending" :
					cooldown > 0 ? "Cooldown · " + ((cooldown + 59) / 60) + " min" :
					service.isDone(uuid, challenge.id) ? "Completed" :
					"advancement".equals(challenge.type) ? "Not yet complete" :
					Math.max(0, service.progressOf(uuid, challenge.id)) + " / " + service.goal(challenge);
			String gate = service.dimensionHint(challenge);
			if (!gate.isEmpty() && !service.isDone(uuid, challenge.id) && service.pendingOf(uuid, challenge.id) == 0) status = gate;
			long goal = Math.max(1, service.goal(challenge));
			long progress = cooldown > 0 || service.isDone(uuid, challenge.id)
					? goal : Math.max(0, Math.min(goal, service.progressOf(uuid, challenge.id)));
			canvas.panel(x + 21, y + 91, 245, 8, .014, BAR);
			if (progress > 0) canvas.panel(x + 21, y + 91, (int) (245L * progress / goal), 8, .016, PRIMARY);
			right(x + 470, y + 95, status, 15, SUBTLE);
		}
		pager(343, 530, 354, challengePage, challenges.size(), 6, p -> challengePage = p);
	}

	private void text(int x, int y, String text, int size, int color) { canvas.text(x, y, .027, text, size, color); }
	private void left(int x, int y, String text, int size, int color) { text(x + WorldAssets.width(text, size) / 2, y, text, size, color); }
	private void right(int x, int y, String text, int size, int color) { text(x - WorldAssets.width(text, size) / 2, y, text, size, color); }

	private void button(int x, int y, int w, int h, String label, boolean primary, Runnable action) {
		canvas.panel(x, y, w, h, .014, primary ? PRIMARY : BUTTON);
		int size = Math.min(19, h / 2);
		text(x + w / 2, y + h / 2, WorldAssets.fit(label, w - 14, size), size, primary ? INK : WHITE);
		hit(x, y, w, h, action);
	}

	private void hit(int x, int y, int w, int h, Runnable action) { targets.add(new Target(x, y, w, h, action)); }

	private void pager(int x, int y, int w, int p, int count, int capacity, java.util.function.IntConsumer action) {
		int max = page(Integer.MAX_VALUE, count, capacity);
		if (max == 0) return;
		if (p > 0) button(x, y, 40, 36, "‹", false, () -> action.accept(p - 1));
		text(x + w / 2, y + 18, (p + 1) + " / " + (max + 1), 17, SUBTLE);
		if (p < max) button(x + w - 40, y, 40, 36, "›", false, () -> action.accept(p + 1));
	}

	private static int page(int page, int count, int capacity) { return Math.min(page, Math.max(0, (count - 1) / capacity)); }

	private static String fit(String text, int n) {
		if (text == null) return "";
		text = text.replaceAll("[\\p{Cntrl}]", " ");
		return text.codePointCount(0, text.length()) > n ? text.substring(0, text.offsetByCodePoints(0, n - 1)) + "…" : text;
	}
}
