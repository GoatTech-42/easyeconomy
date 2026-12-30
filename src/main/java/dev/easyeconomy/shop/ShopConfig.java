package dev.easyeconomy.shop;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ShopConfig {
	public List<Category> categories = new ArrayList<>();
	// named item groups, see ShopGroups
	public Map<String, List<String>> groups = new LinkedHashMap<>();

	public static final class Category {
		public String name = "category";
		public String icon = "minecraft:chest";
		public List<Entry> items = new ArrayList<>();
	}

	public static final class Entry {
		public String item = "";
		public long buyPrice = 0;
		public long sellPrice = 0;
		public BuyLimit buyLimit;
		// same shape as buyLimit: how many the server buys from one player per window
		public BuyLimit sellLimit;
		// set instead of item: one entry for every item in that group
		public String group;
		// runtime only, never written: the group this entry was expanded from
		public transient String fromGroup;

		public String key() {
			return item + "@" + buyPrice;
		}
	}

	public static final class BuyLimit {
		public int count = 0;
		public long seconds = 0;
	}

	// Deep copy for candidate edits: the admin gui mutates a copy, validates
	// the whole shop, and only then saves it, so a bad edit never leaves the
	// live shop half-changed.
	public ShopConfig copy() {
		ShopConfig c = new ShopConfig();
		c.categories = new ArrayList<>();
		c.groups = new LinkedHashMap<>();
		if (groups != null) {
			for (Map.Entry<String, List<String>> g : groups.entrySet()) {
				c.groups.put(g.getKey(), g.getValue() == null ? new ArrayList<>() : new ArrayList<>(g.getValue()));
			}
		}
		if (categories != null) {
			for (Category cat : categories) {
				if (cat == null) {
					continue;
				}
				Category cc = new Category();
				cc.name = cat.name;
				cc.icon = cat.icon;
				cc.items = new ArrayList<>();
				if (cat.items != null) {
					for (Entry e : cat.items) {
						if (e == null) {
							continue;
						}
						Entry ee = new Entry();
						ee.item = e.item;
						ee.buyPrice = e.buyPrice;
						ee.sellPrice = e.sellPrice;
						ee.group = e.group;
						ee.fromGroup = e.fromGroup;
						if (e.sellLimit != null) {
							ee.sellLimit = new BuyLimit();
							ee.sellLimit.count = e.sellLimit.count;
							ee.sellLimit.seconds = e.sellLimit.seconds;
						}
						if (e.buyLimit != null) {
							ee.buyLimit = new BuyLimit();
							ee.buyLimit.count = e.buyLimit.count;
							ee.buyLimit.seconds = e.buyLimit.seconds;
						}
						cc.items.add(ee);
					}
				}
				c.categories.add(cc);
			}
		}
		return c;
	}
}
