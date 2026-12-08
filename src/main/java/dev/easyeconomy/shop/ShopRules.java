package dev.easyeconomy.shop;

import java.util.function.Predicate;

// Strict validation for admin edits to the server shop (the in-game shop
// config gui). Pure java, no minecraft imports, so the core tests can
// exercise every rule. Where ShopService.load() drops a hand-edited bad
// entry with a log line, this class refuses: an admin looking at the gui
// gets an error and the old shop stays, never a silent change. Every check
// runs against the whole candidate shop, so a bad entry anywhere blocks
// the save, not just the entry that was being edited.
public final class ShopRules {
	private ShopRules() {
	}

	// sanity ceilings for the stepper editors; not shop semantics, just
	// keeping dialed values in a range a human can reason about
	public static final long MAX_PRICE = 1_000_000_000_000L;
	public static final int MAX_LIMIT_COUNT = 1_000_000;
	// one year in seconds; a buy window longer than that is a typo
	public static final long MAX_LIMIT_SECONDS = 31_536_000L;
	// the gui shows 45 content slots (5 rows) with the last row reserved
	// for navigation; beyond this entries would be silently hidden
	public static final int MAX_CATEGORIES = 45;
	public static final int MAX_ENTRIES = 45;
	public static final int MAX_NAME_LENGTH = 32;

	// Returns null when the candidate is fully valid, else a short
	// player-facing reason. itemExists answers "is this a real, non-air
	// item id" (the registry lookup stays outside this pure class).
	public static String check(ShopConfig c, Predicate<String> itemExists) {
		if (c == null || c.categories == null) {
			return "no shop config";
		}
		if (c.categories.size() > MAX_CATEGORIES) {
			return "at most " + MAX_CATEGORIES + " categories";
		}
		if (c.groups != null) {
			for (java.util.Map.Entry<String, java.util.List<String>> g : c.groups.entrySet()) {
				String gn = checkName(g.getKey());
				if (gn != null) {
					return "group name: " + gn;
				}
				if (g.getValue() == null) {
					return "group \"" + g.getKey() + "\" has no item list";
				}
				for (String gid : g.getValue()) {
					String bad = checkItem(gid, itemExists);
					if (bad != null) {
						return "group \"" + g.getKey() + "\": " + bad;
					}
				}
			}
		}
		java.util.Set<String> names = new java.util.HashSet<>();
		for (ShopConfig.Category cat : c.categories) {
			if (cat == null) {
				return "an empty category";
			}
			String name = checkName(cat.name);
			if (name != null) {
				return "category name: " + name;
			}
			if (!names.add(cat.name)) {
				return "two categories named \"" + cat.name + "\"";
			}
			String icon = checkItem(cat.icon, itemExists);
			if (icon != null) {
				return "category \"" + cat.name + "\" icon: " + icon;
			}
			if (cat.items == null) {
				return "category \"" + cat.name + "\" has no item list";
			}
			if (cat.items.size() > MAX_ENTRIES) {
				return "category \"" + cat.name + "\" holds at most " + MAX_ENTRIES + " items";
			}
			for (ShopConfig.Entry e : cat.items) {
				String entry = checkEntry(e, itemExists);
				if (entry != null) {
					return cat.name + ": " + entry;
				}
			}
		}
		return null;
	}

	// One entry, for the error paths and the core tests.
	public static String checkEntry(ShopConfig.Entry e, Predicate<String> itemExists) {
		if (e == null) {
			return "an empty entry";
		}
		String item = checkItem(e.item, itemExists);
		if (item != null) {
			return item;
		}
		if (e.buyPrice < 0 || e.buyPrice > MAX_PRICE) {
			return dev.easyeconomy.util.ItemNames.pretty(e.item) + " buy price must be between 0 and " + MAX_PRICE;
		}
		if (e.sellPrice < 0 || e.sellPrice > MAX_PRICE) {
			return dev.easyeconomy.util.ItemNames.pretty(e.item) + " sell price must be between 0 and " + MAX_PRICE;
		}
		if (e.buyLimit != null) {
			// a half-set limit is not corrupt: ShopService treats count<=0 or
			// seconds<=0 as no limit, same as a hand-edited json. only
			// out-of-range values are refused
			if (e.buyLimit.count < 0 || e.buyLimit.count > MAX_LIMIT_COUNT) {
				return dev.easyeconomy.util.ItemNames.pretty(e.item) + " buy limit count must be between 1 and " + MAX_LIMIT_COUNT;
			}
			if (e.buyLimit.seconds < 0 || e.buyLimit.seconds > MAX_LIMIT_SECONDS) {
				return dev.easyeconomy.util.ItemNames.pretty(e.item) + " buy limit window must be between 1 and " + MAX_LIMIT_SECONDS + " seconds";
			}
		}
		return null;
	}

	private static String checkItem(String id, Predicate<String> itemExists) {
		if (!dev.easyeconomy.config.ConfigRules.looksLikeItemId(id)) {
			return (id == null || id.isBlank() ? "item id is blank" : id + " is not an item id (like minecraft:diamond)");
		}
		if (itemExists != null && !itemExists.test(id)) {
			return "unknown item " + id;
		}
		return null;
	}

	private static String checkName(String value) {
		if (value == null || value.isBlank()) {
			return "must not be blank";
		}
		if (value.length() > MAX_NAME_LENGTH) {
			return "at most " + MAX_NAME_LENGTH + " characters";
		}
		for (int i = 0; i < value.length(); i++) {
			if (Character.isISOControl(value.charAt(i))) {
				return "no control characters";
			}
		}
		return null;
	}

	// Bounds for the stepper editors. kind is "buyPrice", "sellPrice",
	// "limitCount" or "limitSeconds"; 0 is dialable everywhere because a
	// zero price disables that direction and a zeroed limit pair means no
	// limit.
	public static long minFor(String kind) {
		return 0;
	}

	public static long maxFor(String kind) {
		return switch (kind) {
			case "buyPrice", "sellPrice" -> MAX_PRICE;
			case "limitCount" -> MAX_LIMIT_COUNT;
			case "limitSeconds" -> MAX_LIMIT_SECONDS;
			default -> throw new IllegalArgumentException("not a numeric shop field: " + kind);
		};
	}

	public static long getNumber(ShopConfig.Entry e, String kind) {
		return switch (kind) {
			case "buyPrice" -> e.buyPrice;
			case "sellPrice" -> e.sellPrice;
			case "limitCount" -> e.buyLimit == null ? 0 : e.buyLimit.count;
			case "limitSeconds" -> e.buyLimit == null ? 0 : e.buyLimit.seconds;
			default -> throw new IllegalArgumentException("not a numeric shop field: " + kind);
		};
	}

	// Applies one dialed number to the entry. A zero count paired with a
	// zero window collapses the limit to null (no limit), so the saved json
	// never carries a half-dead limit block.
	public static void setNumber(ShopConfig.Entry e, String kind, long value) {
		switch (kind) {
			case "buyPrice" -> e.buyPrice = value;
			case "sellPrice" -> e.sellPrice = value;
			case "limitCount" -> {
				ensureLimit(e);
				e.buyLimit.count = (int) value;
			}
			case "limitSeconds" -> {
				ensureLimit(e);
				e.buyLimit.seconds = value;
			}
			default -> throw new IllegalArgumentException("not a numeric shop field: " + kind);
		}
		if (e.buyLimit != null && e.buyLimit.count == 0 && e.buyLimit.seconds == 0) {
			e.buyLimit = null;
		}
	}

	private static void ensureLimit(ShopConfig.Entry e) {
		if (e.buyLimit == null) {
			e.buyLimit = new ShopConfig.BuyLimit();
		}
	}
}
