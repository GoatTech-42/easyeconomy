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

/** Viewer-only economy menu for stock Java clients. */
public final class WorldMenu {
	private static final Map<ServerPlayer, WorldMenu> OPEN = new IdentityHashMap<>();
	private static final int SESSION_TICKS = 20 * 60;
	private static final int HURT_COOLDOWN = 20 * 5;
	static final double LEASH = 2.6;
	private static final double LEASH_SQUARED = LEASH * LEASH;
	private static final Map<ServerPlayer, Long> LAST_HURT = new IdentityHashMap<>();
	private final ServerPlayer player;
	private final ServerLevel level;
	private final Vec3 origin;
	private final Vec3 eye;
	private final MenuPlane plane;
	private final PrivateDisplays displays;
	private final PrivateDisplays highlight;
	private final WorldCanvas highlightCanvas;
	private Target hovered;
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
	private MenuSound feedback = MenuSound.CLICK;
	private long expires;
	private static final int INTRO_TICKS = Paper.WAD + 6;
	/** Paper unfold and crumple; false keeps the coin title and the collapse to a point. */
	private static final boolean PAPER = !Paper.STYLE.equals("none");
	private long introUntil;
	private Runnable introMotion;
	private boolean shellBuilt;

	private record Target(int x, int y, int w, int h, Runnable action) { }

	private WorldMenu(ServerPlayer player) {
		this.player = player;
		level = player.level();
		origin = player.position();
		eye = player.getEyePosition();
		plane = MenuPlane.capture(player.getEyePosition(), player.getYRot(), player.getXRot());
		displays = new PrivateDisplays(player, plane);
		canvas = new WorldCanvas(displays);
		highlight = new PrivateDisplays(player, plane);
		highlightCanvas = new WorldCanvas(highlight);
		expires = level.getGameTime() + SESSION_TICKS;
		selectDefaultCategory();
	}

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			LAST_HURT.entrySet().removeIf(e -> e.getKey().level().getGameTime() > e.getValue() + HURT_COOLDOWN);
			TEXT.entrySet().removeIf(e -> e.getKey().level().getGameTime() > e.getValue().expires());
			advanceClosing();
			for (var e : List.copyOf(OPEN.entrySet())) {
				var scene = e.getValue();
				scene.displays.tick();
				scene.highlight.tick();
				if (scene.introUntil == 0 && OPEN.get(e.getKey()) == scene) scene.hover();
				if (e.getKey().isShiftKeyDown() || scene.walkedAway()) scene.closeByPlayer();
				else if (!scene.valid()) close(e.getKey());
				else if (scene.introUntil != 0 && scene.level.getGameTime() >= scene.introUntil) {
					scene.introUntil = 0;
					scene.introMotion = null;
					try {
						if (PAPER) {
							scene.canvas.panel(0, 0, 1040, 588, 0, BACKPLATE);
							scene.displays.paperToBackplate();
						} else scene.draw();
					}
					catch (RuntimeException error) {
						EasyEconomyMod.LOGGER.error("World menu intro could not finish for {}", e.getKey().getUUID(), error);
						close(e.getKey());
					}
				} else if (PAPER && scene.introUntil != 0) {
					// Hold the wad long enough to be drawn, then open it one frame a tick.
					int frame = (int) Math.min(Paper.WAD, scene.introUntil - 1 - scene.level.getGameTime());
					if (frame < Paper.WAD) scene.displays.fold(Math.max(0, frame));
				} else if (scene.introMotion != null && scene.level.getGameTime() >= scene.introUntil - INTRO_TICKS + 6) {
					var motion = scene.introMotion;
					scene.introMotion = null;
					try { motion.run(); }
					catch (RuntimeException error) { EasyEconomyMod.LOGGER.warn("World menu intro motion unavailable", error); }
				}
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
		scene.introUntil = scene.level.getGameTime() + INTRO_TICKS;
		OPEN.put(player, scene);
		try { scene.draw(); }
		catch (RuntimeException error) {
			EasyEconomyMod.LOGGER.error("World menu could not open for {}", player.getUUID(), error);
			close(player);
			return;
		}
		MenuSound.OPEN.play(player);
	}

	private static final int CLOSE_TICKS = 8;
	private static final Map<ServerPlayer, Closing> CLOSING = new IdentityHashMap<>();
	private static final class Closing {
		final PrivateDisplays displays;
		int age;
		boolean crumple;
		Closing(PrivateDisplays displays) { this.displays = displays; }
	}

	/** Draw the whole window into its middle point. Clicks stop working at once. */
	private static void dismiss(ServerPlayer player) {
		var scene = OPEN.remove(player);
		WorldInput.unbind(player);
		if (scene == null) return;
		scene.highlight.close();
		scene.displays.beginDismiss();
		boolean crumple = PAPER && scene.introUntil == 0;
		if (crumple) scene.displays.cutIntoPaper();
		else if (!PAPER || scene.introUntil == 0) scene.displays.collapse(.004f, .004f, CLOSE_TICKS, -1);
		else {
			scene.displays.close();
			return;
		}
		var closing = new Closing(scene.displays);
		closing.crumple = crumple;
		CLOSING.put(player, closing);
	}

	private static void advanceClosing() {
		for (var it = CLOSING.entrySet().iterator(); it.hasNext(); ) {
			var e = it.next();
			var closing = e.getValue();
			closing.age++;
			// The fold shuts half again as fast as it opens.
			boolean quick = Paper.STYLE.equals("fold");
			int frame = quick ? (closing.age - 1) * 3 / 2 : closing.age - 1;
			if (closing.crumple && closing.age >= 2 && frame <= Paper.END + (quick ? 1 : 0)) closing.displays.fold(Math.min(frame, Paper.END));
			if (closing.age >= (closing.crumple ? (quick ? Paper.END * 2 / 3 : Paper.END) + 3 : CLOSE_TICKS + 2) || !e.getKey().isAlive() || e.getKey().hasDisconnected()) {
				closing.displays.close();
				it.remove();
			}
		}
	}

	public static void close(ServerPlayer player) {
		var closing = CLOSING.remove(player);
		if (closing != null) closing.displays.close();
		var scene = OPEN.remove(player);
		WorldInput.unbind(player);
		if (scene != null) {
			scene.highlight.close();
			scene.displays.close();
		}
	}

	private static void forget(ServerPlayer player) {
		OPEN.remove(player);
		CLOSING.remove(player);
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

	private boolean walkedAway() {
		return player.isAlive() && !player.hasDisconnected() && player.level() == level
				&& player.position().distanceToSqr(origin) > LEASH_SQUARED;
	}

	private void closeByPlayer() {
		feedback = MenuSound.SILENT;
		MenuSound.CLOSE.play(player);
		dismiss(player);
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
		if (PAPER && introUntil != 0) return;
		if (player.isShiftKeyDown() || walkedAway()) { closeByPlayer(); return; }
		if (!valid()) { close(player); return; }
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
					feedback = MenuSound.CLICK;
					t.action.run();
					if (OPEN.get(player) == this) draw();
					feedback.play(player);
				} catch (RuntimeException error) {
					EasyEconomyMod.LOGGER.error("World menu failed for {}", player.getUUID(), error);
					close(player);
					status("EasyEconomy menu closed after an error. Check the server log.");
					MenuSound.REFUSED.play(player);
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

	/** Lights up whatever the viewer is aiming at. */
	private void hover() {
		var cursor = plane.pick(player.getEyePosition(), player.getYRot(), player.getXRot());
		Target over = null;
		if (cursor != null) {
			for (Target t : targets) {
				if (cursor.inside(t.x, t.y, t.w, t.h)) { over = t; break; }
			}
		}
		if (java.util.Objects.equals(over, hovered)) return;
		hovered = over;
		if (over == null) { highlight.close(); return; }
		if (canvas.hover(highlightCanvas, over.x, over.y, over.w, over.h)) highlight.publish();
		else highlight.close();
	}

	private void draw() {
		targets.clear();
		canvas.clear();
		hovered = null;
		highlight.close();
		selectDefaultCategory();
		if (!shellBuilt) {
			if (PAPER && introUntil != 0) {
				displays.paper(Paper.WAD);
			} else {
				canvas.panel(0, 0, 1040, 588, 0, BACKPLATE);
				displays.pinLast();
			}
			{
				int hitbox = displays.hitbox(eye);
				displays.pinLast();
				WorldInput.bind(player, hitbox, this::click);
			}
			shellBuilt = true;
		}
		if (!PAPER && introUntil != 0) {
			introMotion = displays.introCoin(520, 130, .00342, .05f, .40f, .10f, new ItemStack(Items.GOLD_NUGGET));
			bold(520, 270, "EasyEconomy", 860, 55, WHITE);
			button(980, 21, 36, 32, "×", false, this::closeByPlayer);
			publish();
			return;
		}
		canvas.icon(40, 37, .019, 52, new ItemStack(Items.GOLD_NUGGET));
		left(64, 26, "Your balance", 13, SUBTLE);
		String balanceLabel = coins(balance());
		int balanceSize = 27;
		while (balanceSize > 15 && WorldAssets.width(balanceLabel, balanceSize, true) > 280) balanceSize--;
		boldLeft(64, 49, balanceLabel, 280, balanceSize);
		button(980, 21, 36, 32, "×", false, this::closeByPlayer);
		if (reviewAction != null) {
			renderReview();
		} else if (saveNumber != null && admin()) {
			renderNumber();
		} else {
			nav(396, 80, "Shop", Tab.SHOP);
			nav(482, 90, "Market", Tab.MARKET);
			nav(578, 72, "Sell", Tab.SELL);
			nav(656, 128, "Challenges", Tab.CHALLENGES);
			nav(790, 66, "Top", Tab.LEADERBOARD);
			if (admin()) nav(862, 84, "Admin", Tab.ADMIN);
			switch (tab) {
				case SHOP -> renderShop();
				case SELL -> renderSell();
				case MARKET -> { if (listView) renderList(); else renderMarket(); }
				case CHALLENGES -> renderChallenges();
				case LEADERBOARD -> renderLeaderboard();
				case ADMIN -> renderAdmin();
			}
		}
		publish();
	}

	private void publish() {
		if (PAPER && introUntil != 0) displays.crumpleQueued(Paper.WAD);
		displays.publish();
	}

	private void renderShop() {
		var shop = EasyEconomyMod.shop();
		var categories = shop.config().categories;
		categoryPage = page(categoryPage, categories.size(), 9);
		for (int i = 0; i < 9 && categoryPage * 9 + i < categories.size(); i++) {
			var c = categories.get(categoryPage * 9 + i);
			rail(i, c.name, category == c, () -> selectCategory(c));
		}
		pager(19, 520, 181, categoryPage, categories.size(), 9, p -> categoryPage = p);
		if (category == null) { title(227, "Shop", "No categories yet"); return; }
		title(227, group == null ? category.name : group, "Pick an item to buy");

		List<ShopConfig.Entry> entries = new ArrayList<>();
		Set<String> groups = new HashSet<>();
		for (var item : category.items) {
			if (group == null && (item.fromGroup == null || groups.add(item.fromGroup))) entries.add(item);
			else if (group != null && group.equals(item.fromGroup)) entries.add(item);
		}
		if (group != null) button(227, 546, 70, 34, "Back", false, () -> selectCategory(category));
		itemPage = page(itemPage, entries.size(), 9);
		var visible = entries.subList(itemPage * 9, Math.min(entries.size(), itemPage * 9 + 9));
		if (!visible.contains(selected)) { selected = visible.isEmpty() ? null : visible.getFirst(); quantity = 1; }
		for (int i = 0; i < visible.size(); i++) {
			var item = visible.get(i);
			int x = 227 + (i % 3) * 160, y = 154 + (i / 3) * 132;
			canvas.panel(x, y, 150, 122, .007, item == selected ? SELECTED : TILE);
			String name = group == null && item.fromGroup != null ? item.fromGroup : ItemNames.pretty(item.item);
			int labelSize = WorldAssets.width(name, 15, true) <= 136 ? 15 : 14;
			var lines = WorldAssets.twoLines(name, 136, labelSize);
			canvas.icon(x + 75, y + (lines.length == 1 ? 42 : 37), .02, 53, new ItemStack(shop.itemOf(item)));
			if (lines.length == 1) bold(x + 75, y + 84, lines[0], 136, labelSize, WHITE);
			else {
				bold(x + 75, y + 73, lines[0], 136, 14, WHITE);
				bold(x + 75, y + 89, lines[1], 136, 14, WHITE);
			}
			text(x + 75, y + 106, item.buyPrice > 0 ? WorldAssets.fit(coins(item.buyPrice), 136, 13) : "Sell only", 13, SUBTLE);
			hit(x, y, 150, 122, () -> { selected = item; quantity = 1; });
		}
		pageTop(itemPage, entries.size(), 9, p -> itemPage = p);
		if (selected == null) { text(620, 300, "No items here", 18, SUBTLE); return; }
		var entry = selected;
		canvas.panel(715, 154, 299, 386, .009, DETAIL);
		canvas.icon(864, 214, .023, 94, new ItemStack(shop.itemOf(entry)));
		String name = group == null && entry.fromGroup != null ? entry.fromGroup : ItemNames.pretty(entry.item);
		if (WorldAssets.width(name, 23, true) <= 272) bold(864, 282, name, 272, 23, WHITE);
		else {
			var lines = WorldAssets.twoLines(name, 272, 19);
			if (lines.length == 1) bold(864, 282, lines[0], 272, 19, WHITE);
			else { bold(864, 272, lines[0], 272, 19, WHITE); bold(864, 293, lines[1], 272, 19, WHITE); }
		}
		text(864, 312, entry.buyPrice > 0 ? WorldAssets.fit(coins(entry.buyPrice) + " each", 275, 16) : "Not for sale", 16, SUBTLE);
		if (entry.sellPrice > 0) {
			int sellLeft = shop.sellRemaining(player.getUUID(), entry.item);
			text(864, 334, WorldAssets.fit("Sells for " + coins(entry.sellPrice) + (sellLeft < 0 ? "" : " · " + sellLeft + " left"), 275, 14), 14, SUBTLE);
		}
		int limit = shop.limitRemaining(player.getUUID(), entry);
		if (limit >= 0) text(864, 388, "Limit left: " + limit, 14, SUBTLE);
		if (group == null && entry.fromGroup != null) {
			button(732, 400, 265, 46, "Show items", true, () -> { group = entry.fromGroup; itemPage = 0; });
			return;
		}
		if (entry.buyPrice <= 0) return;
		int max = (int) Math.min(64L, balance() / entry.buyPrice);
		if (limit >= 0) max = Math.min(max, limit);
		if (max <= 0) {
			text(864, 423, limit == 0 ? "Buy limit reached" : "Not enough " + moneyName(), 16, SUBTLE);
			return;
		}
		quantity = Math.min(quantity, max);
		int[] choices = java.util.stream.IntStream.of(1, Math.min(16, max), max).distinct().toArray();
		for (int i = 0; i < choices.length; i++) {
			int n = choices[i];
			button(732 + i * 91, 350, 83, 36, Integer.toString(n), quantity == n, () -> quantity = n);
		}
		int count = quantity;
		long total = count * entry.buyPrice; // bounded by available balance above
		ShopConfig snapshot = shop.config();
		button(732, 400, 265, 46, "Buy " + count + " for " + coins(total), true,
				() -> review("Buy " + count + " × " + name, "Total: " + coins(total), () -> {
					if (snapshot != shop.config()) { result(false, MenuSound.TRADE); status("The shop changed. Review the new prices."); return; }
					var result = shop.buy(player, player.level(), entry, count);
					result(result == dev.easyeconomy.shop.ShopService.BuyResult.OK, MenuSound.TRADE);
					status(switch (result) {
						case OK -> "Bought " + count + " × " + name + " for " + coins(total) + ".";
						case OK_PARTIAL, OK_SAVE_UNVERIFIED, OK_PARTIAL_SAVE_UNVERIFIED -> "Purchase recorded, but delivery or inventory save needs an admin check.";
						case INSUFFICIENT_FUNDS -> "Not enough " + moneyName() + ".";
						case LIMIT_REACHED -> "Your buy limit changed. Review the amount.";
						case NO_ROOM -> "Your inventory is full.";
						case SOURCE_UNAVAILABLE -> "World save not ready. Nothing bought.";
						case SAVE_FAILED -> "Balance could not be saved. Nothing bought.";
						default -> "This item couldn't be bought.";
					});
				}));
	}

	private boolean admin() { return dev.easyeconomy.admin.AdminConfigGui.allowed(player); }
	private long balance() { return EasyEconomyMod.economy().core().balance(player.getUUID()); }
	private String coins(long amount) {
		var cfg = ConfigManager.get();
		return String.format(java.util.Locale.ROOT, "%,d %s", amount, amount == 1 ? cfg.currencySingular : cfg.currencyPlural);
	}
	private String moneyName() { return dev.easyeconomy.config.ConfigManager.get().currencyPlural; }
	private void result(boolean ok, MenuSound success) { feedback = ok ? success : MenuSound.REFUSED; }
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
		bold(520, 195, reviewTitle, 630, 27, WHITE);
		text(520, 253, WorldAssets.fit(reviewDetail, 625, 17), 17, SUBTLE);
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
			boldLeft(43, y + 21, f.label(), 229, 17);
			right(447, y + 21, WorldAssets.fit(AdminConfigGui.valueText(config, f).replace("minecraft:", ""), 150, 16), 16, SUBTLE);
			hit(23, y, 440, 43, () -> field = f);
		}
		pager(23, 517, 440, settingsPage, fields.size(), 7, p -> settingsPage = p);
		if (field == null) { text(734, 292, "Select a setting", 26, SUBTLE); return; }
		var f = field;
		canvas.panel(480, 141, 532, 400, .008, DETAIL);
		bold(746, 229, f.label(), 490, 26, WHITE);
		text(746, 317, WorldAssets.fit(AdminConfigGui.valueText(config, f), 500, 21), 21, SUBTLE);
		if (f.note() != null) text(746, 366, fit(f.note(), 54), 17, SUBTLE);
		button(603, 424, 286, 47, "Edit value", true, () -> {
			switch (f.kind()) {
				case TOGGLE -> {
					boolean next = !AdminConfigGui.getToggle(config, f.key());
					review(f.label(), next ? "Turn on" : "Turn off", () -> {
						var candidate = config.copy();
						AdminConfigGui.setToggle(candidate, f.key(), next);
						if (applySetting(config, candidate, f)) feedback = next ? MenuSound.ON : MenuSound.OFF;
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

	private boolean applySetting(EeConfig old, EeConfig candidate, AdminConfigGui.Field f) {
		if (!admin()) { result(false, MenuSound.SAVE); return false; }
		if (ConfigManager.get() != old) { result(false, MenuSound.SAVE); status("Settings changed. Open Settings again to review them."); return false; }
		boolean saved = AdminConfigGui.apply(player, candidate, f.label() + ": " + AdminConfigGui.valueText(candidate, f), f.note());
		result(saved, MenuSound.SAVE);
		if (!ConfigManager.get().worldMenus || !WorldPack.loaded(player)) close(player);
		return saved;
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
		bold(520, 115, numberText, 545, 26, WHITE);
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
			button(719, 203 + 45 * i, 267, 43, label + ": " + value, false, () -> editNumber(label, value,
					dev.easyeconomy.shop.ShopRules.minFor(key), dev.easyeconomy.shop.ShopRules.maxFor(key),
					v -> dev.easyeconomy.shop.ShopRules.setNumber(draft, key, v)));
		}
		int cat = adminCategory, entry = adminEntry;
		button(719, 389, 267, 43, "Save item", true, () -> {
			if (!admin() || current != shop.config()) { status("The shop changed. Review the item again."); return; }
			var candidate = current.copy();
			candidate.categories.get(cat).items.set(entry, draft);
			result(dev.easyeconomy.admin.ShopAdminGui.apply(player, candidate, "Saved " + ItemNames.pretty(draft.item)), MenuSound.SAVE);
		});
		button(719, 441, 267, 36, "Remove item", false, () -> review("Remove " + ItemNames.pretty(draft.item), "This takes the item out of the server shop.", () -> {
			if (!admin() || current != shop.config()) { status("The shop changed. Review the item again."); return; }
			var candidate = current.copy();
			candidate.categories.get(cat).items.remove(entry);
			result(dev.easyeconomy.admin.ShopAdminGui.apply(player, candidate, "Removed " + ItemNames.pretty(draft.item)), MenuSound.SAVE);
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
		result(dev.easyeconomy.admin.ShopAdminGui.apply(player, candidate, summary), MenuSound.SAVE);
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
		button(426, 450, 440, 40, "Remove group from this category", false, () ->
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
		title(19, "Sell", "Pick stacks. Plain items only.");
		button(432, 83, 100, 34, "Select all", false, () -> sellLines.putAll(stock));
		button(540, 83, 80, 34, "Clear", false, sellLines::clear);
		for (int i = 0; i < 36; i++) {
			int slot = i < 27 ? i + 9 : i - 27;
			var line = stock.get(slot);
			int x = 19 + i % 9 * 67, y = 154 + i / 9 * 67 + (i >= 27 ? 14 : 0);
			cell(x, y, 61, player.getInventory().getItem(slot), sellLines.containsKey(slot), line != null);
			if (line != null) hit(x, y, 61, 61, () -> {
				if (sellLines.remove(slot) == null) sellLines.put(slot, line);
			});
		}
		canvas.panel(638, 154, 376, 386, .007, DETAIL);
		var groups = new java.util.LinkedHashMap<String, List<WorldSales.Line>>();
		for (var line : sellLines.values()) groups.computeIfAbsent(line.entry().item, id -> new ArrayList<>()).add(line);
		if (groups.isEmpty()) left(656, 189, "Nothing selected", 16, SUBTLE);
		int row = 0;
		for (var e : groups.entrySet()) {
			if (row == 3) { left(656, 302, "+ " + (groups.size() - row) + " more", 14, SUBTLE); break; }
			int y = 186 + 40 * row++;
			var lines = e.getValue();
			int count = lines.stream().mapToInt(l -> l.stack().getCount()).sum();
			canvas.icon(668, y, .02, 28, iconCopy(lines.getFirst().stack()));
			boldLeft(694, y, ItemNames.pretty(e.getKey()) + " × " + count, 173, 16);
			long subtotal = WorldSales.total(lines);
			right(994, y, subtotal < 0 ? "Too large" : WorldAssets.fit(coins(subtotal), 116, 15), 15, SUBTLE);
		}
		long value = WorldSales.total(sellLines.values());
		left(656, 350, "Total", 16, SUBTLE);
		boldRight(996, 350, value < 0 ? "Too large" : coins(value), 281, 25, WHITE);
		if (value > 0) {
			var selected = List.copyOf(sellLines.values());
			int count = selected.stream().mapToInt(l -> l.stack().getCount()).sum();
			button(656, 388, 340, 48, "Sell for " + coins(value), true,
					() -> review("Sell " + count + " items", "Total: " + coins(value), () -> {
						var receipt = WorldSales.sell(player, snapshot, selected, value);
						result(receipt.success(), MenuSound.TRADE);
						status(receipt.message());
						sellLines.clear();
					}));
		}
	}

	private void cell(int x, int y, int size, ItemStack stack, boolean selected, boolean enabled) {
		canvas.panel(x, y, size, size, .009, selected ? SELECTED : enabled ? TILE : DETAIL);
		if (!stack.isEmpty()) {
			canvas.icon(x + size / 2, y + size / 2 - 2, .019, enabled ? size - 19 : size - 23, iconCopy(stack));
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
		marketRail();
		title(227, marketMine ? "My listings" : "Market", marketMine ? "Manage the items you're selling" : "Buy from other players");
		marketPage = page(marketPage, listings.size(), 4);
		if (listings.isEmpty()) text(520, 312, "No listings yet", 26, SUBTLE);
		for (int i = 0; i < 4 && marketPage * 4 + i < listings.size(); i++) {
			var listing = listings.get(marketPage * 4 + i);
			ItemStack stack = listing.stack(ops);
			String name = label(stack);
			boolean own = listing.seller.equals(player.getUUID());
			int y = 154 + i * 77;
			itemRow(y, stack, name, own ? "Your listing" : "From " + listing.sellerName, 430);
			right(890, y + 33, WorldAssets.fit(coins(listing.price), 150, 17), 17, WHITE);
			button(912, y + 16, 86, 35, own ? "Cancel" : "Buy", false, () ->
				review((own ? "Cancel: " : "Buy: ") + name,
						own ? "The stack will be returned to you." : "From " + listing.sellerName + " for " + coins(listing.price),
						() -> {
							if (own) {
								var receipt = service.cancelListing(player, listing.id);
								result(receipt == dev.easyeconomy.pshop.PlayerShopService.CancelResult.OK, MenuSound.CLICK);
								status(switch (receipt) {
									case OK -> "Listing cancelled. Item returned.";
									case NO_ROOM -> "Make room in your inventory first. Your listing is still active.";
									case NOT_FOUND -> "This listing is gone.";
									case SOURCE_UNAVAILABLE -> "World save not ready. Your listing is still active.";
									case FAILED -> "The listing could not be cancelled.";
								});
							} else {
							var receipt = service.buy(player, listing.id);
							result(receipt == dev.easyeconomy.pshop.PlayerShopService.BuyResult.OK, MenuSound.TRADE);
							status(switch (receipt) {
								case OK -> "Bought " + name + " from " + listing.sellerName + " for " + coins(listing.price) + ".";
								case NOT_FOUND -> "This listing is gone.";
								case OWN_LISTING -> "That listing is yours.";
								case INSUFFICIENT_FUNDS -> "Not enough " + moneyName() + ".";
								case SELLER_OVER_MAX -> "The seller can't hold any more " + moneyName() + ".";
								case NO_ROOM -> "Your inventory is full.";
								case SOURCE_UNAVAILABLE -> "World save not ready. Nothing bought.";
								case FAILED -> "The sale couldn't be completed.";
							});
							}
						}));
		}
		pageTop(marketPage, listings.size(), 4, p -> marketPage = p);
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
		marketRail();
		title(227, "List an item", "Pick a stack, then set its price");
		var slots = new ArrayList<Integer>();
		for (int i = 0; i < 36; i++) {
			var stack = inv.getItem(i);
			if (!stack.isEmpty() && !dev.easyeconomy.currency.CurrencyItems.isCurrency(stack)) slots.add(i);
		}
		listPage = page(listPage, slots.size(), 16);
		for (int i = 0; i < 16 && listPage * 16 + i < slots.size(); i++) {
			int slot = slots.get(listPage * 16 + i);
			var stack = inv.getItem(slot);
			int x = 227 + i % 4 * 67, y = 161 + i / 4 * 67;
			cell(x, y, 61, stack, listSlot == slot, true);
			ItemStack shown = stack.copy();
			hit(x, y, 61, 61, () -> { listSlot = slot; listStack = shown; });
		}
		pager(227, 437, 262, listPage, slots.size(), 16, p -> listPage = p);

		canvas.panel(502, 161, 265, 358, .008, DETAIL);
		text(634, 190, "Price for the whole stack", 16, SUBTLE);
		bold(634, 241, coins(listPrice), 242, 28, WHITE);
		var keys = List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "C", "0", "00");
		for (int i = 0; i < 12; i++) {
			String key = keys.get(i);
			button(510 + i % 3 * 84, 273 + i / 3 * 52, 80, 44, key, false, () -> {
				if (key.equals("C")) { listPrice = 0; return; }
				long n;
				try { n = Long.parseLong(listPrice + key); }
				catch (NumberFormatException e) { return; }
				if (n <= dev.easyeconomy.config.ConfigManager.get().maxBalance) listPrice = n;
			});
		}
		canvas.panel(779, 161, 235, 358, .008, DETAIL);
		if (listStack.isEmpty()) {
			text(896, 317, "Select a stack", 18, SUBTLE);
			return;
		}
		canvas.icon(896, 244, .02, 86, iconCopy(listStack));
		String name = label(listStack);
		bold(896, 318, name, 211, 20, WHITE);
		int tax = dev.easyeconomy.config.ConfigManager.get().marketTaxPercent;
		text(896, 372, tax > 0 ? "Market tax " + tax + "% when it sells" : "Cancel from My listings", 15, SUBTLE);
		if (listPrice <= 0) return;
		int slot = listSlot;
		long ask = listPrice;
		var stack = listStack;
		button(793, 435, 207, 46, "List for " + coins(ask), true, () ->
			review("List " + name, "Whole stack for " + coins(ask) + (dev.easyeconomy.pshop.PlayerShopService.payout(ask) < ask
				? " · you get " + dev.easyeconomy.pshop.PlayerShopService.payout(ask) + " after tax" : ""), () -> {
				var result = EasyEconomyMod.playerShop().listSlot(player, slot, stack, ask);
				result(result == dev.easyeconomy.pshop.PlayerShopService.ListResult.OK, MenuSound.TRADE);
				status(switch (result) {
					case OK -> "Listed for " + coins(ask) + ".";
					case NO_ITEM -> "That stack changed. Select it again.";
					case IS_CURRENCY -> "Currency items can't be listed.";
					case BAD_PRICE -> "That price isn't allowed.";
					case TOO_MANY -> "You already have too many listings.";
					case SOURCE_UNAVAILABLE -> "World save not ready. No items taken.";
					case FAILED -> "The listing couldn't be saved.";
				});
				if (result == dev.easyeconomy.pshop.PlayerShopService.ListResult.OK) {
					listView = false;
					marketMine = true;
					marketPage = 0;
				}
			}));
	}

	private void marketRail() {
		rail(0, "All listings", !marketMine && !listView, () -> { marketMine = false; listView = false; marketPage = 0; });
		rail(1, "My listings", marketMine && !listView, () -> { marketMine = true; listView = false; marketPage = 0; });
		rail(2, "List an item", listView, () -> {
			if (listView) return;
			listView = true;
			listSlot = -1;
			listStack = ItemStack.EMPTY;
			listPage = 0;
			listPrice = 0;
		});
	}

	private void renderLeaderboard() {
		var rows = EasyEconomyMod.economy().leaderboard(level.getServer());
		var me = rows.stream().filter(row -> row.id().equals(player.getUUID())).findFirst().orElse(null);
		title(19, "Top balances", me == null ? "Your rank: unranked" : "Your rank: #" + me.rank());
		leaderboardPage = page(leaderboardPage, rows.size(), 7);
		if (rows.isEmpty()) text(520, 286, "No ranked accounts yet", 19, SUBTLE);
		for (int i = 0; i < 7 && leaderboardPage * 7 + i < rows.size(); i++) {
			var row = rows.get(leaderboardPage * 7 + i);
			int y = 154 + i * 50;
			boolean yours = row.id().equals(player.getUUID());
			canvas.panel(19, y, 995, 43, .007, yours ? SELECTED : TILE);
			text(46, y + 21, Integer.toString(row.rank()), 16, SUBTLE);
			canvas.icon(94, y + 21, .02, 32, dev.easyeconomy.util.Heads.of(level.getServer(), row.id()));
			boldLeft(120, y + 21, yours ? "You" : row.name(), 610, 17);
			right(994, y + 21, WorldAssets.fit(coins(row.balance()), 246, 17), 17, WHITE);
		}
		pageTop(leaderboardPage, rows.size(), 7, p -> leaderboardPage = p);
	}

	private void renderChallenges() {
		var service = EasyEconomyMod.challenges();
		var catalog = service.config().challenges;
		var standard = List.of(ChallengeTrack.OVERWORLD, ChallengeTrack.NETHER, ChallengeTrack.END);
		// Keep custom-dimension challenges reachable rather than hiding them behind the three vanilla tracks.
		boolean needsAll = catalog.stream().anyMatch(c -> standard.stream().noneMatch(t -> t.includes(c)));
		var tracks = java.util.Arrays.stream(ChallengeTrack.values())
				.filter(t -> t == ChallengeTrack.ALL ? needsAll : catalog.stream().anyMatch(t::includes)).toList();
		if (tracks.isEmpty()) { title(227, "Challenges", "No challenges yet"); return; }
		if (!tracks.contains(challengeTrack)) { challengeTrack = tracks.getFirst(); challengePage = 0; }
		for (int i = 0; i < tracks.size(); i++) {
			var choice = tracks.get(i);
			String gate = service.dimensionHint(choice.dimension);
			String label = choice.title + (gate.equals("Portal access locked") ? " · Locked" : gate.isEmpty() ? "" : " · Rules");
			rail(i, label, choice == challengeTrack, () -> { challengeTrack = choice; challengePage = 0; });
		}
		String gate = service.dimensionHint(challengeTrack.dimension);
		title(227, challengeTrack.title, gate.isEmpty() ? "Finish a challenge to earn " + moneyName() : gate);
		var challenges = challengeTrack.filter(catalog);
		var uuid = player.getUUID();
		challengePage = page(challengePage, challenges.size(), 4);
		for (int i = 0; i < 4 && challengePage * 4 + i < challenges.size(); i++) {
			var challenge = challenges.get(challengePage * 4 + i);
			int y = 154 + i * 77;
			itemRow(y, new ItemStack(service.iconOf(challenge)), challenge.name, challenge.description, 476);
			long cooldown = service.cooldownLeft(uuid, challenge.id);
			boolean done = service.isDone(uuid, challenge.id);
			boldRight(994, y + 23, "+" + coins(challenge.reward), 198, 17, done ? SUBTLE : WHITE);
			long goal = Math.max(1, service.goal(challenge));
			long progress = Math.max(0, Math.min(goal, service.progressOf(uuid, challenge.id)));
			String status = service.pendingOf(uuid, challenge.id) > 0 ? "Reward pending" :
					cooldown > 0 ? "Cooldown · " + ((cooldown + 59) / 60) + " min" : done ? "Done" :
					"advancement".equals(challenge.type) ? "" : progress + " / " + goal;
			if (!status.isEmpty() && status.contains(" / ") && WorldAssets.width(status, 13) <= 58) {
				canvas.panel(800, y + 44, 130, 6, .014, BAR);
				if (progress > 0) canvas.panel(800, y + 44, (int) Math.max(1, 130.0 * progress / goal), 6, .016, PRIMARY);
			}
			if (!status.isEmpty()) right(994, y + 47, WorldAssets.fit(status, 194, 13), 13, SUBTLE);
		}
		pageTop(challengePage, challenges.size(), 4, p -> challengePage = p);
	}

	private void nav(int x, int width, String name, Tab next) { button(x, 21, width, 32, name, tab == next, () -> choose(next)); }
	private void rail(int row, String name, boolean active, Runnable run) { button(19, 85 + row * 47, 181, 38, name, active, run); }
	private void title(int x, String heading, String desc) {
		boldLeft(x, 100, heading, 560, 28);
		left(x, 132, WorldAssets.fit(desc, 670, 14), 14, SUBTLE);
	}
	private void itemRow(int y, ItemStack icon, String name, String detail, int width) {
		canvas.panel(227, y, 787, 67, .009, TILE);
		canvas.icon(265, y + 33, .020, 41, iconCopy(icon));
		boldLeft(297, y + 23, name, width, 17);
		left(297, y + 47, WorldAssets.fit(detail, width, 14), 14, SUBTLE);
	}
	private void pageTop(int p, int count, int capacity, java.util.function.IntConsumer action) {
		int max = page(Integer.MAX_VALUE, count, capacity);
		if (max == 0) return;
		if (p > 0) button(781, 83, 70, 34, "Prev", false, () -> action.accept(p - 1));
		text(890, 100, (p + 1) + " / " + (max + 1), 14, SUBTLE);
		if (p < max) button(944, 83, 70, 34, "Next", false, () -> action.accept(p + 1));
	}
	private void bold(int x, int y, String t, int max, int size, int color) {
		canvas.text(x, y, .027, WorldAssets.fit(t, max, size, true), size, color, true);
	}
	private void boldLeft(int x, int y, String t, int max, int size) {
		t = WorldAssets.fit(t, max, size, true);
		bold(x + WorldAssets.width(t, size, true) / 2, y, t, max, size, WHITE);
	}
	private void boldRight(int x, int y, String t, int max, int size, int color) {
		t = WorldAssets.fit(t, max, size, true);
		bold(x - WorldAssets.width(t, size, true) / 2, y, t, max, size, color);
	}
	private void text(int x, int y, String text, int size, int color) { canvas.text(x, y, .027, text, size, color, false); }
	private void left(int x, int y, String text, int size, int color) { text(x + WorldAssets.width(text, size) / 2, y, text, size, color); }
	private void right(int x, int y, String text, int size, int color) { text(x - WorldAssets.width(text, size) / 2, y, text, size, color); }

	private void button(int x, int y, int w, int h, String label, boolean primary, Runnable action) {
		canvas.panel(x, y, w, h, .014, primary ? PRIMARY : BUTTON);
		int size = h <= 38 ? (w == 36 ? 19 : 15) : Math.min(19, h / 2);
		text(x + w / 2, y + h / 2, WorldAssets.fit(label, w - (h == 32 && w == 92 ? 6 : 14), size), size, primary ? INK : WHITE);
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
