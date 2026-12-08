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

		// ---- item display names ----
		check("name: netherite ingot", dev.easyeconomy.util.ItemNames.pretty("minecraft:netherite_ingot").equals("Netherite Ingot"));
		check("name: no namespace", dev.easyeconomy.util.ItemNames.pretty("diamond_sword").equals("Diamond Sword"));
		check("name: modded namespace", dev.easyeconomy.util.ItemNames.pretty("somemod:ruby_gem").equals("Ruby Gem"));
		check("name: small words", dev.easyeconomy.util.ItemNames.pretty("minecraft:eye_of_ender").equals("Eye of Ender"));
		check("name: digits kept", dev.easyeconomy.util.ItemNames.pretty("minecraft:music_disc_13").equals("Music Disc 13"));
		check("name: blank and null", dev.easyeconomy.util.ItemNames.pretty("").isEmpty() && dev.easyeconomy.util.ItemNames.pretty(null).isEmpty());
		check("raw detection", dev.easyeconomy.util.ItemNames.looksRaw("netherite_ingot", "minecraft:netherite_ingot")
				&& dev.easyeconomy.util.ItemNames.looksRaw("item.minecraft.x", null)
				&& !dev.easyeconomy.util.ItemNames.looksRaw("Netherite Ingot", "minecraft:netherite_ingot"));
		ShopConfig named = shop.copy();
		named.categories.get(0).items.get(0).buyPrice = -1;
		check("error text uses the readable name", ShopRules.check(named, id -> true).contains("Diamond buy price"));

		// ---- item groups ----
		ShopConfig g = new ShopConfig();
		g.groups.put("diamond gear", new java.util.ArrayList<>(List.of("minecraft:diamond_sword", "minecraft:diamond_pickaxe", "minecraft:diamond_axe", "minecraft:diamond_sword")));
		ShopConfig.Category gear = category("Gear", "minecraft:diamond_sword");
		gear.items.add(entry("minecraft:diamond_axe", 999, 0, 0, 0));
		ShopConfig.Entry ge = new ShopConfig.Entry();
		ge.item = "";
		ge.group = "diamond gear";
		ge.buyPrice = 500;
		ge.sellPrice = 100;
		ge.buyLimit = new ShopConfig.BuyLimit();
		ge.buyLimit.count = 2;
		ge.buyLimit.seconds = 60;
		gear.items.add(ge);
		g.categories.add(gear);
		g.categories.add(category("Bad", "minecraft:stone"));
		ShopConfig.Entry missing = new ShopConfig.Entry();
		missing.group = "nope";
		g.categories.get(1).items.add(missing);
		ShopConfig.Entry emptyG = new ShopConfig.Entry();
		emptyG.group = "empty";
		g.groups.put("empty", new java.util.ArrayList<>());
		g.categories.get(1).items.add(emptyG);
		ShopConfig expandedSrc = g.copy();
		int dropped = dev.easyeconomy.shop.ShopGroups.expand(g);
		check("missing and empty groups are dropped", dropped == 2 && g.categories.get(1).items.isEmpty());
		List<ShopConfig.Entry> items = g.categories.get(0).items;
		check("group expands to one entry per distinct item, minus plain duplicates", items.size() == 3);
		check("plain entry untouched", items.get(0).item.equals("minecraft:diamond_axe") && items.get(0).buyPrice == 999 && items.get(0).fromGroup == null);
		check("members carry price and sell price", items.get(1).item.equals("minecraft:diamond_sword") && items.get(1).buyPrice == 500 && items.get(2).sellPrice == 100);
		check("members get their own limit object", items.get(1).buyLimit != items.get(2).buyLimit && items.get(2).buyLimit.count == 2 && items.get(2).buyLimit.seconds == 60);
		check("expanded shop validates", ShopRules.check(g, id -> true) == null);
		check("group with an unknown item is refused", ShopRules.check(g, id -> !id.endsWith("pickaxe")) != null);
		ShopConfig folded = dev.easyeconomy.shop.ShopGroups.collapse(g);
		List<ShopConfig.Entry> fi = folded.categories.get(0).items;
		check("untouched group folds to one entry", fi.size() == 2 && "diamond gear".equals(fi.get(1).group) && fi.get(1).item.isEmpty() && fi.get(1).buyPrice == 500);
		ShopConfig reload = folded.copy();
		dev.easyeconomy.shop.ShopGroups.expand(reload);
		check("fold then expand round trips", reload.categories.get(0).items.size() == 3 && reload.categories.get(0).items.get(2).item.equals("minecraft:diamond_pickaxe"));
		ShopConfig edited = g.copy();
		edited.categories.get(0).items.get(1).buyPrice = 450;
		ShopConfig keep = dev.easyeconomy.shop.ShopGroups.collapse(edited);
		check("a changed member keeps the group expanded", keep.categories.get(0).items.size() == 3 && keep.categories.get(0).items.get(1).buyPrice == 450);
		ShopConfig removed = g.copy();
		removed.categories.get(0).items.remove(2);
		ShopConfig keep2 = dev.easyeconomy.shop.ShopGroups.collapse(removed);
		check("a removed member is not brought back", keep2.categories.get(0).items.size() == 2 && keep2.categories.get(0).items.stream().noneMatch(x -> x.group != null));
		check("fromGroup is not written to json", fromGroupIsTransient());
		check("expandedSrc copy keeps group entry", expandedSrc.categories.get(0).items.get(1).group.equals("diamond gear"));
		ShopConfig none = new ShopConfig();
		none.groups = null;
		check("null groups are safe", dev.easyeconomy.shop.ShopGroups.expand(none) == 0 && ShopRules.check(none, id -> true) == null);

		// ---- group authoring helpers ----
		ShopConfig ga = new ShopConfig();
		ga.categories.add(category("Gear", "minecraft:stone"));
		check("create refuses blank", dev.easyeconomy.shop.ShopGroups.create(ga, " ", List.of("minecraft:stone")) != null);
		check("create refuses empty", dev.easyeconomy.shop.ShopGroups.create(ga, "g", List.of()) != null);
		check("create dedupes", dev.easyeconomy.shop.ShopGroups.create(ga, "g", List.of("minecraft:stone", "minecraft:stone", "minecraft:dirt")) == null && ga.groups.get("g").size() == 2);
		check("create refuses a duplicate name", dev.easyeconomy.shop.ShopGroups.create(ga, "g", List.of("minecraft:dirt")) != null);
		check("add item", dev.easyeconomy.shop.ShopGroups.addItem(ga, "g", "minecraft:sand") == null && ga.groups.get("g").size() == 3);
		check("add twice refused", dev.easyeconomy.shop.ShopGroups.addItem(ga, "g", "minecraft:sand") != null);
		check("add to a missing group refused", dev.easyeconomy.shop.ShopGroups.addItem(ga, "zz", "minecraft:sand") != null);
		java.util.List<String> many = new java.util.ArrayList<>();
		for (int i = 0; i < dev.easyeconomy.shop.ShopGroups.MAX_GROUP_ITEMS + 1; i++) {
			many.add("minecraft:i" + i);
		}
		check("create refuses an oversize group", dev.easyeconomy.shop.ShopGroups.create(ga, "big", many) != null && !ga.groups.containsKey("big"));
		ShopConfig.Entry gu = new ShopConfig.Entry();
		gu.group = "g";
		gu.buyPrice = 4;
		ga.categories.get(0).items.add(gu);
		check("in use detected", dev.easyeconomy.shop.ShopGroups.inUse(ga, "g"));
		check("delete in use refused", dev.easyeconomy.shop.ShopGroups.delete(ga, "g", false) != null && ga.groups.containsKey("g"));
		dev.easyeconomy.shop.ShopGroups.expand(ga);
		check("remove drops the shop entry", dev.easyeconomy.shop.ShopGroups.removeItem(ga, "g", "minecraft:dirt") == null
				&& ga.categories.get(0).items.stream().noneMatch(q -> "minecraft:dirt".equals(q.item)) && ga.categories.get(0).items.size() == 2);
		check("remove missing item refused", dev.easyeconomy.shop.ShopGroups.removeItem(ga, "g", "minecraft:dirt") != null);
		check("force delete takes the entries along", dev.easyeconomy.shop.ShopGroups.delete(ga, "g", true) == null
				&& ga.categories.get(0).items.isEmpty() && !ga.groups.containsKey("g"));
		check("delete missing refused", dev.easyeconomy.shop.ShopGroups.delete(ga, "g", false) != null);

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

	private static boolean fromGroupIsTransient() {
		try {
			return java.lang.reflect.Modifier.isTransient(ShopConfig.Entry.class.getField("fromGroup").getModifiers());
		} catch (NoSuchFieldException ex) {
			return false;
		}
	}

	private static void check(String name, boolean ok) {
		checks++;
		if (!ok) {
			throw new IllegalStateException("FAIL: " + name);
		}
	}
}
