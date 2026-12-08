package dev.easyeconomy.shop;

import java.util.ArrayList;
import java.util.List;

public final class ShopConfig {
	public List<Category> categories = new ArrayList<>();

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
