import dev.easyeconomy.shop.ShopConfig;
import dev.easyeconomy.shop.ShopRules;

import java.util.List;

// Plain java harness for the shop gui's validation rules. No server:
// ShopRules is pure. Walks every rule the gui relies on, plus the copy and
// number-stepper helpers.
public final class TestShopRules {
	private static int checks;

	public static void main(String[] args) {
		// ---- a valid default-shaped shop passes ----
		ShopConfig shop = new ShopConfig();
		ShopConfig.Category valuables = category("Valuables", "minecraft:diamond");
		valuables.items.add(entry("minecraft:diamond", 100, 40, 0, 0));
		valuables.items.add(entry("minecraft:netherite_ingot", 2500, 900, 2, 86400));
		shop.categories.add(valuables);
		shop.categories.add(category("Blocks", "minecraft:grass_block"));
		check("valid shop passes", ShopRules.check(shop, id -> true) == null);

		// ---- categories ----
		ShopConfig bad = shop.copy();
		bad.categories.get(0).name = "  ";
		check("blank category name rejected", ShopRules.check(bad, id -> true) != null);
		bad = shop.copy();
		bad.categories.get(0).name = "x".repeat(ShopRules.MAX_NAME_LENGTH + 1);
		check("over-long category name rejected", ShopRules.check(bad, id -> true) != null);
		bad = shop.copy();
		bad.categories.get(0).name = "bad\tname";
		check("control character in name rejected", ShopRules.check(bad, id -> true) != null);
		bad = shop.copy();
		bad.categories.get(1).name = "Valuables";
		check("duplicate category names rejected", ShopRules.check(bad, id -> true) != null);
		bad = shop.copy();
		bad.categories.get(0).icon = "not an item";
		check("bad icon id rejected", ShopRules.check(bad, id -> true) != null);
		bad = shop.copy();
		bad.categories.get(0).icon = "minecraft:unknown_thing";
		check("unknown icon item rejected", ShopRules.check(bad, id -> !id.contains("unknown")) != null);
		bad = shop.copy();
		for (int i = 0; i < ShopRules.MAX_CATEGORIES; i++) {
			bad.categories.add(category("cat" + i, "minecraft:chest"));
		}
		check("too many categories rejected", ShopRules.check(bad, id -> true) != null);

		// ---- entries ----
		check("negative buy price rejected",
				ShopRules.checkEntry(entry("minecraft:diamond", -1, 0, 0, 0), id -> true) != null);
		check("buy price above the ceiling rejected",
				ShopRules.checkEntry(entry("minecraft:diamond", ShopRules.MAX_PRICE + 1, 0, 0, 0), id -> true) != null);
		check("negative sell price rejected",
				ShopRules.checkEntry(entry("minecraft:diamond", 0, -5, 0, 0), id -> true) != null);
		check("zero prices allowed (both directions off)",
				ShopRules.checkEntry(entry("minecraft:diamond", 0, 0, 0, 0), id -> true) == null);
		check("blank item id rejected",
				ShopRules.checkEntry(entry("", 1, 0, 0, 0), id -> true) != null);
		check("malformed item id rejected",
				ShopRules.checkEntry(entry("Minecraft:Diamond", 1, 0, 0, 0), id -> true) != null);
		check("unknown item rejected",
				ShopRules.checkEntry(entry("minecraft:unknown_thing", 1, 0, 0, 0), id -> !id.contains("unknown")) != null);
		check("half-set limit passes (inert until both halves are set)",
				ShopRules.checkEntry(entry("minecraft:diamond", 1, 0, 5, 0), id -> true) == null);
		check("window without a count passes (inert)",
				ShopRules.checkEntry(entry("minecraft:diamond", 1, 0, 0, 60), id -> true) == null);
		check("limit count above the ceiling rejected",
				ShopRules.checkEntry(entry("minecraft:diamond", 1, 0, ShopRules.MAX_LIMIT_COUNT + 1, 60), id -> true) != null);
		check("limit window above the ceiling rejected",
				ShopRules.checkEntry(entry("minecraft:diamond", 1, 0, 5, ShopRules.MAX_LIMIT_SECONDS + 1), id -> true) != null);
		check("paired limit passes",
				ShopRules.checkEntry(entry("minecraft:diamond", 1, 0, 5, 60), id -> true) == null);
		bad = shop.copy();
		for (int i = 0; i < ShopRules.MAX_ENTRIES; i++) {
			bad.categories.get(0).items.add(entry("minecraft:stone", 1, 0, 0, 0));
		}
		check("too many entries rejected", ShopRules.check(bad, id -> true) != null);

		// ---- copy is deep ----
		ShopConfig copy = shop.copy();
		copy.categories.get(0).items.get(0).buyPrice = 999;
		copy.categories.get(0).items.get(1).buyLimit.count = 99;
		copy.categories.get(0).name = "Changed";
		check("copy does not alias the original",
				shop.categories.get(0).items.get(0).buyPrice == 100
						&& shop.categories.get(0).items.get(1).buyLimit.count == 2
						&& shop.categories.get(0).name.equals("Valuables"));

		// ---- stepper numbers ----
		ShopConfig.Entry e = entry("minecraft:diamond", 10, 0, 0, 0);
		ShopRules.setNumber(e, "buyPrice", 500);
		check("buy price set", e.buyPrice == 500);
		ShopRules.setNumber(e, "limitSeconds", 3600);
		check("window set creates the limit block", e.buyLimit != null && e.buyLimit.seconds == 3600);
		ShopRules.setNumber(e, "limitCount", 12);
		check("count set", e.buyLimit.count == 12);
		ShopRules.setNumber(e, "limitCount", 0);
		ShopRules.setNumber(e, "limitSeconds", 0);
		check("zeroed pair collapses to no limit", e.buyLimit == null);
		check("stepper bounds", ShopRules.maxFor("buyPrice") == ShopRules.MAX_PRICE
				&& ShopRules.maxFor("limitSeconds") == ShopRules.MAX_LIMIT_SECONDS
				&& ShopRules.minFor("sellPrice") == 0);

		System.out.println("PASS " + checks + " assertions");
	}

	private static ShopConfig.Category category(String name, String icon) {
		ShopConfig.Category cat = new ShopConfig.Category();
		cat.name = name;
		cat.icon = icon;
		return cat;
	}

	private static ShopConfig.Entry entry(String item, long buy, long sell, int limitCount, long limitSeconds) {
		ShopConfig.Entry e = new ShopConfig.Entry();
		e.item = item;
		e.buyPrice = buy;
		e.sellPrice = sell;
		if (limitCount > 0 || limitSeconds > 0) {
			e.buyLimit = new ShopConfig.BuyLimit();
			e.buyLimit.count = limitCount;
			e.buyLimit.seconds = limitSeconds;
		}
		return e;
	}

	private static void check(String name, boolean ok) {
		checks++;
		if (!ok) {
			throw new IllegalStateException("FAIL: " + name);
		}
	}
}
