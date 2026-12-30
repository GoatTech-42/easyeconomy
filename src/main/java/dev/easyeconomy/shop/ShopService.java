package dev.easyeconomy.shop;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.config.ConfigManager;
import dev.easyeconomy.currency.CurrencyItems;
import dev.easyeconomy.economy.EconomyCore;
import dev.easyeconomy.economy.EconomyService;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

// Server shop: players buy configured items from the server and sell items
// back. Per-player buy limits persist across restarts so relogging or a
// reboot can't reset them.
public final class ShopService {
	public enum BuyResult { SOURCE_UNAVAILABLE, SAVE_FAILED, OK, OK_PARTIAL, OK_SAVE_UNVERIFIED, OK_PARTIAL_SAVE_UNVERIFIED, NO_PRICE, INSUFFICIENT_FUNDS, OVER_MAX, LIMIT_REACHED, BAD_ITEM, NO_ROOM }

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final Type LIMITS_TYPE = new TypeToken<Map<String, Map<String, long[]>>>() {
	}.getType();

	private final EconomyService economy;
	private final Path file;
	private final Path limitsFile;
	private ShopConfig config = new ShopConfig();
	private final Map<String, Item> itemCache = new HashMap<>();
	// player -> entry key -> [windowStartMillis, countInWindow]
	private final Map<String, Map<String, long[]>> limits = new HashMap<>();
	private boolean dirty;
	private long ticksSinceSave;

	public ShopService(EconomyService economy) {
		this.economy = economy;
		this.file = FabricLoader.getInstance().getConfigDir().resolve("easyeconomy").resolve("shop.json");
		this.limitsFile = economy.dataDir().resolve("shop-limits.json");
	}

	public ShopConfig config() {
		return config;
	}

	public Path file() {
		return file;
	}

	// Saves a validated candidate as the live shop file. The atomic write
	// means a crash mid-save can never leave a half-written json. Callers
	// reload (EasyEconomyMod.reloadShop) so the live object is the one
	// load() re-reads and re-validates, never the hand-built candidate.
	// Gson writes plain json: a gui save drops the hand-written comments
	// the default file ships with, and the file stays hand-editable after.
	public synchronized void save(ShopConfig candidate) throws java.io.IOException {
		Files.createDirectories(file.getParent());
		ConfigManager.writeAtomic(file, GSON.toJson(ShopGroups.collapse(candidate)));
	}

	public Item itemOf(ShopConfig.Entry entry) {
		return itemCache.computeIfAbsent(entry.item, id -> {
			Identifier parsed = Identifier.tryParse(id);
			Item item = parsed == null ? null : BuiltInRegistries.ITEM.getValue(parsed);
			return item == null ? Items.AIR : item;
		});
	}

	private static ShopConfig parse(JsonReader reader) {
		reader.setLenient(true);
		ShopConfig loaded = GSON.fromJson(reader, ShopConfig.class);
		return loaded != null && loaded.categories != null ? loaded : new ShopConfig();
	}

	public Item itemById(String id) {
		Identifier parsed = Identifier.tryParse(id);
		Item item = parsed == null ? null : BuiltInRegistries.ITEM.getValue(parsed);
		return item == null || item == Items.AIR ? null : item;
	}

	public synchronized void load() {
		itemCache.clear();
		try {
			Files.createDirectories(file.getParent());
			if (Files.exists(file)) {
				try (JsonReader reader = new JsonReader(Files.newBufferedReader(file, StandardCharsets.UTF_8))) {
					config = parse(reader);
				}
			} else {
				Files.writeString(file, DEFAULT_SHOP, StandardCharsets.UTF_8);
				config = parse(new JsonReader(new java.io.StringReader(DEFAULT_SHOP)));
			}
			if (config.groups == null) {
				config.groups = new java.util.LinkedHashMap<>();
			}
			int badGroups = ShopGroups.expand(config);
			if (badGroups > 0) {
				EasyEconomyMod.LOGGER.warn("dropped {} shop entries naming a missing or empty group", badGroups);
			}
			// validate entries once at load; bad items are dropped with a log
			int removed = 0;
			for (ShopConfig.Category cat : config.categories) {
				if (cat.items == null) {
					cat.items = new java.util.ArrayList<>();
				}
				for (int i = cat.items.size() - 1; i >= 0; i--) {
					ShopConfig.Entry e = cat.items.get(i);
					if (e == null || itemOf(e) == Items.AIR) {
						cat.items.remove(i);
						removed++;
					}
				}
			}
			if (removed > 0) {
				EasyEconomyMod.LOGGER.warn("dropped {} shop entries with unknown items", removed);
			}
			EasyEconomyMod.LOGGER.info("shop loaded: {} categories", config.categories.size());
		} catch (Exception e) {
			EasyEconomyMod.LOGGER.error("failed to load shop.json, shop empty", e);
			config = new ShopConfig();
		}
		loadLimits();
	}

	public synchronized BuyResult buy(ServerPlayer player, ServerLevel level, ShopConfig.Entry entry, int count) {
		if (entry.buyPrice <= 0) {
			return BuyResult.NO_PRICE;
		}
		Item item = itemOf(entry);
		if (item == Items.AIR) {
			return BuyResult.BAD_ITEM;
		}
		long price;
		try {
			price = Math.multiplyExact(entry.buyPrice, count);
		} catch (ArithmeticException e) {
			return BuyResult.OVER_MAX;
		}
		if (!limitAllows(player.getUUID(), entry, count)) {
			return BuyResult.LIMIT_REACHED;
		}
		// capacity first: a delivery that cannot fit would spill into dropped
		// entities, and those can never be recalled safely if the inventory
		// save afterwards cannot be verified
		java.util.List<ItemStack> delivery = new java.util.ArrayList<>();
		long toMake = count;
		while (toMake > 0) {
			int n = (int) Math.min(item.getDefaultMaxStackSize(), toMake);
			toMake -= n;
			delivery.add(new ItemStack(item, n));
		}
		if (!dev.easyeconomy.util.Inventories.canAbsorb(player.getInventory(), delivery)) {
			return BuyResult.NO_ROOM;
		}
		if (economy.core().balance(player.getUUID()) < price) return BuyResult.INSUFFICIENT_FUNDS;
		try (var trade = dev.easyeconomy.util.SourceCheckpoint.begin(level.getServer())) {
			if (trade.error() != null) {
				player.sendSystemMessage(net.minecraft.network.chat.Component.literal(trade.error()));
				return BuyResult.SOURCE_UNAVAILABLE;
			}
			if (!limitAllows(player.getUUID(), entry, count)) return BuyResult.LIMIT_REACHED;
			if (!dev.easyeconomy.util.Inventories.canAbsorb(player.getInventory(), delivery)) return BuyResult.NO_ROOM;
			EconomyCore.Result pay = economy.core().withdraw(player.getUUID(), price, "shop-buy:" + entry.item + "x" + count);
			if (pay == EconomyCore.Result.INSUFFICIENT_FUNDS) {
				return BuyResult.INSUFFICIENT_FUNDS;
			}
			if (pay != EconomyCore.Result.OK) {
				return BuyResult.OVER_MAX;
			}
			// the payment must reach disk before the items do: a crash may then
			// lose items, but can never leave both the balance and the items
			if (!economy.save()) {
				economy.core().deposit(player.getUUID(), price, "shop-buy-unwind:" + entry.item);
				economy.save();
				EasyEconomyMod.LOGGER.error("shop buy aborted: balance save failed, payment reversed");
				return BuyResult.SAVE_FAILED;
			}
			// limit is only recorded once the money actually moved
			recordLimit(player.getUUID(), entry, count);
			boolean voided = false;
			for (ItemStack stack : delivery) {
				player.getInventory().add(stack);
				if (!stack.isEmpty()) {
					// capacity was checked before payment, so a remainder here means
					// the inventory changed in between. never spill it into a dropped
					// entity; void it, keep the sale, and say so loudly
					EasyEconomyMod.LOGGER.error("shop buy overflow: voided {} x {} for {}; the sale stands, an admin should refund",
							stack.getCount(), entry.item, player.getUUID());
					stack.setCount(0);
					voided = true;
				}
			}
			// force the new items to disk and verify by read-back. if the save
			// cannot be verified the items may already be durable, so the sale
			// stands: refunding there could leave both the money and the items.
			// a crash may then lose the delivered items, never duplicate them
			if (!dev.easyeconomy.util.PlayerSaves.saveAllVerified(level.getServer(), player)) {
				EasyEconomyMod.LOGGER.error("shop buy: inventory save unverified for {}; the sale stands, a crash now may lose the delivered items",
						player.getUUID());
				return voided ? BuyResult.OK_PARTIAL_SAVE_UNVERIFIED : BuyResult.OK_SAVE_UNVERIFIED;
			}
			return voided ? BuyResult.OK_PARTIAL : BuyResult.OK;
		}
	}

	// Sells the whole held stack at its configured sell price.
	public synchronized SellOutcome sell(ServerPlayer player, ItemStack held) {
		return commitSale(player, held, quoteSale(player, held));
	}

	public synchronized SellOutcome quoteSale(ServerPlayer player, ItemStack held) {
		if (held.isEmpty()) {
			return new SellOutcome(SellResult.NO_ITEM, 0, 0);
		}
		if (CurrencyItems.denominationOf(held) > 0) {
			return new SellOutcome(SellResult.IS_CURRENCY, 0, 0);
		}
		Identifier id = BuiltInRegistries.ITEM.getKey(held.getItem());
		if (id == null) {
			return new SellOutcome(SellResult.NO_PRICE, 0, 0);
		}
		// same guard order in both overloads: whole items only, then the scan
		if (held.isDamaged()) {
			return new SellOutcome(SellResult.DAMAGED, 0, 0);
		}
		// names, enchantments, contents and other extras are never sold at the plain price
		if (!ItemStack.isSameItemSameComponents(held, new ItemStack(held.getItem()))) {
			return new SellOutcome(SellResult.NOT_PLAIN, 0, 0);
		}
		ShopConfig.Entry match = null;
		for (ShopConfig.Category cat : config.categories) {
			for (ShopConfig.Entry e : cat.items) {
				if (e.sellPrice > 0 && id.toString().equals(e.item)) {
					match = e;
					break;
				}
			}
			if (match != null) {
				break;
			}
		}
		if (match == null) {
			return new SellOutcome(SellResult.NO_PRICE, 0, 0);
		}
		return quoteAt(player, held, match, id);
	}

	// Sells the whole held stack at the price of the exact entry the seller
	// chose, such as the shop button they clicked. /sell keeps the first
	// match above; when two entries list the same item at different sell
	// prices, this path pays the price the clicked entry advertised.
	public synchronized SellOutcome sell(ServerPlayer player, ItemStack held, ShopConfig.Entry entry) {
		return commitSale(player, held, quoteSale(player, held, entry));
	}

	public synchronized SellOutcome quoteSale(ServerPlayer player, ItemStack held, ShopConfig.Entry entry) {
		if (held.isEmpty()) {
			return new SellOutcome(SellResult.NO_ITEM, 0, 0);
		}
		if (CurrencyItems.denominationOf(held) > 0) {
			return new SellOutcome(SellResult.IS_CURRENCY, 0, 0);
		}
		Identifier id = BuiltInRegistries.ITEM.getKey(held.getItem());
		if (id == null) {
			return new SellOutcome(SellResult.NO_PRICE, 0, 0);
		}
		// same guard order in both overloads: whole items only, then the
		// entry-specific lookup
		if (held.isDamaged()) {
			return new SellOutcome(SellResult.DAMAGED, 0, 0);
		}
		// names, enchantments, contents and other extras are never sold at the plain price
		if (!ItemStack.isSameItemSameComponents(held, new ItemStack(held.getItem()))) {
			return new SellOutcome(SellResult.NOT_PLAIN, 0, 0);
		}
		if (entry.sellPrice <= 0 || !id.toString().equals(entry.item)) {
			return new SellOutcome(SellResult.NO_PRICE, 0, 0);
		}
		return quoteAt(player, held, entry, id);
	}

	private SellOutcome quoteAt(ServerPlayer player, ItemStack held, ShopConfig.Entry entry, Identifier id) {
		int left = sellRemaining(player.getUUID(), id.toString());
		if (left >= 0 && held.getCount() > left) {
			return new SellOutcome(SellResult.LIMIT_REACHED, 0, left);
		}
		long value;
		try {
			value = Math.multiplyExact(entry.sellPrice, held.getCount());
		} catch (ArithmeticException e) {
			return new SellOutcome(SellResult.OVER_MAX, 0, 0);
		}
		if (value > economy.core().maxBalance() - economy.core().balance(player.getUUID())) {
			return new SellOutcome(SellResult.OVER_MAX, 0, 0);
		}
		return new SellOutcome(SellResult.OK, value, held.getCount());
	}

	private SellOutcome commitSale(ServerPlayer player, ItemStack held, SellOutcome quote) {
		if (quote.result() != SellResult.OK) return quote;
		Identifier id = BuiltInRegistries.ITEM.getKey(held.getItem());
		EconomyCore.Result result = economy.core().deposit(player.getUUID(), quote.value(), "shop-sell:" + id + "x" + held.getCount());
		if (result == EconomyCore.Result.OVER_MAX_BALANCE) {
			return new SellOutcome(SellResult.OVER_MAX, 0, 0);
		}
		if (result != EconomyCore.Result.OK) {
			return new SellOutcome(SellResult.FAILED, 0, 0);
		}
		recordSale(player.getUUID(), id.toString(), held.getCount());
		economy.changed();
		return quote;
	}

	public record BatchSale(boolean success, String message) { }

	private record BatchQuote(long total, int count, Map<String, Integer> selling, String error) {
		static BatchQuote rejected(String error) { return new BatchQuote(0, 0, Map.of(), error); }
	}

	private BatchQuote quoteBatch(ServerPlayer player, Map<Integer, ItemStack> expected, long quote) {
		Map<String, Long> prices = new HashMap<>();
		for (var category : config.categories) {
			for (var entry : category.items) if (entry.sellPrice > 0) prices.putIfAbsent(entry.item, entry.sellPrice);
		}
		var inventory = player.getInventory();
		long total = 0;
		int count = 0;
		for (var e : expected.entrySet()) {
			int slot = e.getKey();
			if (slot < 0 || slot >= 36) return BatchQuote.rejected("Invalid sale slot.");
			ItemStack stack = inventory.getItem(slot);
			if (stack.isEmpty() || CurrencyItems.isCurrency(stack) || stack.isDamaged()
					|| !ItemStack.matches(stack, e.getValue())
					|| !ItemStack.isSameItemSameComponents(stack, new ItemStack(stack.getItem()))) {
				return BatchQuote.rejected("Inventory changed. No items sold.");
			}
			long price = prices.getOrDefault(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), 0L);
			if (price <= 0) return BatchQuote.rejected("A selected item is no longer accepted.");
			try { total = Math.addExact(total, Math.multiplyExact(price, stack.getCount())); }
			catch (ArithmeticException ex) { return BatchQuote.rejected("Sale amount is too large."); }
			count += stack.getCount();
		}
		if (total != quote) return BatchQuote.rejected("Prices changed. No items sold.");
		Map<String, Integer> selling = new HashMap<>();
		for (var stack : expected.values()) selling.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
		for (var e : selling.entrySet()) {
			int left = sellRemaining(player.getUUID(), e.getKey());
			if (left >= 0 && e.getValue() > left) {
				return BatchQuote.rejected("You can sell " + left + " more " + e.getKey().substring(e.getKey().indexOf(':') + 1).replace('_', ' ') + " today. No items sold.");
			}
		}
		if (total > economy.core().maxBalance() - economy.core().balance(player.getUUID())) {
			return BatchQuote.rejected("That would put you over the max balance.");
		}
		return new BatchQuote(total, count, selling, null);
	}

	/** Buys selected whole, plain inventory stacks from a player as one save. */
	public synchronized BatchSale sellSelected(ServerPlayer player, Map<Integer, ItemStack> expected, long quote) {
		if (expected.isEmpty() || quote <= 0) return new BatchSale(false, "Nothing to sell.");
		var initial = quoteBatch(player, expected, quote);
		if (initial.error() != null) return new BatchSale(false, initial.error());
		final var server = player.level().getServer();
		try (var trade = dev.easyeconomy.util.SourceCheckpoint.begin(server)) {
			String checkpoint = trade.error();
			if (checkpoint != null) return new BatchSale(false, checkpoint);
			var current = quoteBatch(player, expected, quote);
			if (current.error() != null) return new BatchSale(false, current.error());
			var inventory = player.getInventory();
			long total = current.total();
			int count = current.count();
			var selling = current.selling();
			expected.keySet().forEach(slot -> inventory.setItem(slot, ItemStack.EMPTY));
			boolean inventorySaved = dev.easyeconomy.util.PlayerSaves.saveAllVerified(server, player);
			String failure = "Inventory could not be saved.";
			if (inventorySaved) {
				var result = economy.core().deposit(player.getUUID(), total, "shop-inventory-sell:" + count);
				if (result == EconomyCore.Result.OK) {
					economy.changed();
					selling.forEach((item, n) -> recordSale(player.getUUID(), item, n));
					if (economy.save()) return new BatchSale(true, "Sold " + count + (count == 1 ? " item for " : " items for ") + economy.format(total) + ".");
					var undo = economy.core().withdraw(player.getUUID(), total, "shop-inventory-sell-unwind");
					if (undo != EconomyCore.Result.OK) {
						EasyEconomyMod.LOGGER.error("Inventory sale unwind failed for {}", player.getUUID());
						return new BatchSale(false, "Sale needs an admin check. Your items were not restored because the credit could not be reversed.");
					}
					failure = "Balance could not be saved.";
				} else failure = result == EconomyCore.Result.OVER_MAX_BALANCE
						? "That would put you over the max balance." : "Sale was refused.";
			}
			expected.forEach((slot, stack) -> inventory.setItem(slot, stack.copy()));
			if (!dev.easyeconomy.util.PlayerSaves.saveAllVerified(server, player)) {
				EasyEconomyMod.LOGGER.error("Inventory sale rollback save unverified for {}", player.getUUID());
				return new BatchSale(false, failure + " Items restored for now, but the inventory save could not be verified.");
			}
			return new BatchSale(false, failure + " Items returned.");
		}
	}

	public enum SellResult { OK, NO_ITEM, NO_PRICE, IS_CURRENCY, DAMAGED, NOT_PLAIN, OVER_MAX, FAILED, LIMIT_REACHED }

	public record SellOutcome(SellResult result, long value, int count) {
	}

	// The sell limit belongs to the item, so two categories listing it share one window.
	private ShopConfig.BuyLimit sellLimit(String item) {
		for (var category : config.categories) {
			for (var entry : category.items) {
				if (item.equals(entry.item) && entry.sellLimit != null && entry.sellLimit.count > 0
						&& entry.sellLimit.seconds > 0) return entry.sellLimit;
			}
		}
		return null;
	}

	private long[] sellWindow(UUID player, String item, ShopConfig.BuyLimit limit) {
		long[] window = limits.computeIfAbsent(player.toString(), k -> new HashMap<>())
				.computeIfAbsent("sell:" + item, k -> new long[]{0, 0});
		long now = System.currentTimeMillis();
		if (window[0] == 0 || now - window[0] >= limit.seconds * 1000L) {
			window[0] = now;
			window[1] = 0;
		}
		return window;
	}

	// How many more of the item the server will buy now, or -1 when unlimited.
	public synchronized int sellRemaining(UUID player, String item) {
		var limit = sellLimit(item);
		if (limit == null) return -1;
		var byItem = limits.get(player.toString());
		long[] window = byItem == null ? null : byItem.get("sell:" + item);
		if (window == null || window[0] == 0 || System.currentTimeMillis() - window[0] >= limit.seconds * 1000L) return limit.count;
		return (int) Math.max(0, limit.count - window[1]);
	}

	private synchronized void recordSale(UUID player, String item, int count) {
		var limit = sellLimit(item);
		if (limit == null) return;
		sellWindow(player, item, limit)[1] += count;
		saveLimits();
	}

	// Remaining buys in the current window, or -1 when unlimited.
	public synchronized int limitRemaining(UUID player, ShopConfig.Entry entry) {
		if (entry.buyLimit == null || entry.buyLimit.count <= 0 || entry.buyLimit.seconds <= 0) {
			return -1;
		}
		long[] window = currentWindow(player, entry);
		return Math.max(0, entry.buyLimit.count - (int) window[1]);
	}

	private boolean limitAllows(UUID player, ShopConfig.Entry entry, int count) {
		if (entry.buyLimit == null || entry.buyLimit.count <= 0 || entry.buyLimit.seconds <= 0) {
			return true;
		}
		long[] window = currentWindow(player, entry);
		return window[1] + count <= entry.buyLimit.count;
	}

	private void recordLimit(UUID player, ShopConfig.Entry entry, int count) {
		if (entry.buyLimit == null || entry.buyLimit.count <= 0 || entry.buyLimit.seconds <= 0) {
			return;
		}
		long[] window = currentWindow(player, entry);
		window[1] += count;
		dirty = true;
	}

	private long[] currentWindow(UUID player, ShopConfig.Entry entry) {
		Map<String, long[]> byKey = limits.computeIfAbsent(player.toString(), k -> new HashMap<>());
		long[] window = byKey.computeIfAbsent(entry.key(), k -> new long[]{0, 0});
		long now = System.currentTimeMillis();
		if (window[0] == 0 || now - window[0] >= entry.buyLimit.seconds * 1000L) {
			window[0] = now;
			window[1] = 0;
		}
		return window;
	}

	public void autosaveTick() {
		long interval = (long) Math.max(1, ConfigManager.get().autosaveMinutes) * 20 * 60;
		if (++ticksSinceSave >= interval && dirty) {
			saveLimits();
		}
	}

	public synchronized void saveLimits() {
		try {
			ConfigManager.writeAtomic(limitsFile, GSON.toJson(limits));
			dirty = false;
			ticksSinceSave = 0;
		} catch (Exception e) {
			EasyEconomyMod.LOGGER.error("failed to save shop limits", e);
		}
	}

	private void loadLimits() {
		limits.clear();
		try {
			if (Files.exists(limitsFile)) {
				Map<String, Map<String, long[]>> raw = GSON.fromJson(
						Files.readString(limitsFile, StandardCharsets.UTF_8), LIMITS_TYPE);
				if (raw != null) {
					limits.putAll(raw);
				}
			}
		} catch (Exception e) {
			EasyEconomyMod.LOGGER.error("failed to load shop limits, starting fresh", e);
		}
	}

	private static final String DEFAULT_SHOP = """
		{
		  // easyeconomy server shop. /shop opens it.
		  // buyPrice: what a player pays the server for one of the item.
		  // sellPrice: what the server pays a player for one (used by /sell).
		  // a price of 0 (or left out) disables that direction.
		  // buyLimit: at most <count> buys per player per <seconds> window.
		  // limits survive server restarts. leave it out for no limit.
		  // groups: list items under "groups", then put
		  // {"group": "name", "buyPrice": 5} in a category instead of an item.
		  // it works like one entry per item in the group, with the same prices.
		  // example: "groups": {"diamond gear": ["minecraft:diamond_sword"]}
		  "categories": [
		    {
		      "name": "Valuables",
		      "icon": "minecraft:diamond",
		      "items": [
		        { "item": "minecraft:diamond", "buyPrice": 100, "sellPrice": 40 },
		        { "item": "minecraft:netherite_ingot", "buyPrice": 2500, "sellPrice": 900, "buyLimit": { "count": 2, "seconds": 86400 } }
		      ]
		    },
		    {
		      "name": "Blocks",
		      "icon": "minecraft:grass_block",
		      "items": [
		        { "item": "minecraft:stone", "buyPrice": 2 },
		        { "item": "minecraft:glass", "buyPrice": 4, "sellPrice": 1 }
		      ]
		    }
		  ]
		}
		""";
}
