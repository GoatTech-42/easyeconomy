package dev.easyeconomy.shop;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

// Item groups for shop.json. "groups" maps a name to a list of item ids. A
// category entry with a "group" instead of an "item" stands for every item
// in that group, with the same prices and buy limit. The server expands it
// into ordinary entries when the shop loads, so buying and selling never
// know about groups. Saving from the gui folds an untouched group back
// into one entry; if the admin changed or removed any member, the members
// are saved as plain entries so nothing is lost or brought back.
// Pure java, no minecraft imports.
public final class ShopGroups {
	private ShopGroups() {
	}

	// Expands group entries in place. Returns how many group entries were
	// dropped because the group is missing or empty.
	public static int expand(ShopConfig c) {
		int dropped = 0;
		if (c == null || c.categories == null) {
			return 0;
		}
		for (ShopConfig.Category cat : c.categories) {
			if (cat == null || cat.items == null) {
				continue;
			}
			List<ShopConfig.Entry> out = new ArrayList<>();
			for (ShopConfig.Entry e : cat.items) {
				if (e != null && isGroupEntry(e)) {
					List<String> ids = c.groups == null ? null : c.groups.get(e.group);
					if (ids == null || ids.isEmpty()) {
						dropped++;
						continue;
					}
					for (String id : members(cat, c, e.group)) {
						ShopConfig.Entry m = new ShopConfig.Entry();
						m.item = id;
						m.buyPrice = e.buyPrice;
						m.sellPrice = e.sellPrice;
						m.buyLimit = copyLimit(e.buyLimit);
						m.fromGroup = e.group;
						out.add(m);
					}
				} else {
					out.add(e);
				}
			}
			cat.items = out;
		}
		return dropped;
	}

	// The ids a group contributes to a category: the group's list without
	// duplicates, minus items the category already lists on their own.
	private static List<String> members(ShopConfig.Category cat, ShopConfig c, String group) {
		Set<String> explicit = new LinkedHashSet<>();
		for (ShopConfig.Entry e : cat.items) {
			if (e != null && !isGroupEntry(e) && e.fromGroup == null && e.item != null) {
				explicit.add(e.item);
			}
		}
		Set<String> ids = new LinkedHashSet<>();
		for (String id : c.groups.get(group)) {
			if (id != null && !explicit.contains(id)) {
				ids.add(id);
			}
		}
		return new ArrayList<>(ids);
	}

	public static boolean isGroupEntry(ShopConfig.Entry e) {
		return e.group != null && !e.group.isBlank() && (e.item == null || e.item.isBlank());
	}

	// A copy for writing to disk: untouched groups fold back to one entry.
	public static ShopConfig collapse(ShopConfig candidate) {
		ShopConfig c = candidate.copy();
		for (ShopConfig.Category cat : c.categories) {
			List<ShopConfig.Entry> out = new ArrayList<>();
			Set<String> done = new LinkedHashSet<>();
			for (ShopConfig.Entry e : cat.items) {
				String g = e.fromGroup;
				if (g == null || c.groups == null || !c.groups.containsKey(g)) {
					out.add(e);
					continue;
				}
				if (done.contains(g)) {
					continue;
				}
				if (foldable(cat, c, g)) {
					done.add(g);
					ShopConfig.Entry ge = new ShopConfig.Entry();
					ge.item = "";
					ge.group = g;
					ge.buyPrice = e.buyPrice;
					ge.sellPrice = e.sellPrice;
					ge.buyLimit = copyLimit(e.buyLimit);
					out.add(ge);
				} else {
					out.add(e);
				}
			}
			cat.items = out;
		}
		return c;
	}

	private static boolean foldable(ShopConfig.Category cat, ShopConfig c, String g) {
		// members as they stand in the category, in order
		List<ShopConfig.Entry> mine = new ArrayList<>();
		for (ShopConfig.Entry e : cat.items) {
			if (g.equals(e.fromGroup)) {
				mine.add(e);
			}
		}
		// what an untouched expansion would hold, computed against the
		// category's own plain entries
		ShopConfig.Category probe = new ShopConfig.Category();
		probe.items = new ArrayList<>();
		for (ShopConfig.Entry e : cat.items) {
			if (e.fromGroup == null) {
				probe.items.add(e);
			}
		}
		List<String> want = members(probe, c, g);
		if (want.size() != mine.size() || mine.isEmpty()) {
			return false;
		}
		ShopConfig.Entry first = mine.get(0);
		for (int i = 0; i < mine.size(); i++) {
			ShopConfig.Entry m = mine.get(i);
			if (!want.get(i).equals(m.item) || m.buyPrice != first.buyPrice || m.sellPrice != first.sellPrice
					|| !sameLimit(m.buyLimit, first.buyLimit)) {
				return false;
			}
		}
		return true;
	}

	private static boolean sameLimit(ShopConfig.BuyLimit a, ShopConfig.BuyLimit b) {
		if (a == null || b == null) {
			return a == b;
		}
		return a.count == b.count && a.seconds == b.seconds;
	}

	private static ShopConfig.BuyLimit copyLimit(ShopConfig.BuyLimit l) {
		if (l == null) {
			return null;
		}
		ShopConfig.BuyLimit n = new ShopConfig.BuyLimit();
		n.count = l.count;
		n.seconds = l.seconds;
		return n;
	}
}
