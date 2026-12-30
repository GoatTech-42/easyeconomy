package dev.easyeconomy.gui.world;

import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.currency.CurrencyItems;
import dev.easyeconomy.shop.ShopConfig;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Inventory sales: the quote is tied to specific stacks and the current shop snapshot. */
final class WorldSales {
	record Line(int slot, ItemStack stack, ShopConfig.Entry entry) { }

	static Map<Integer, Line> scan(ServerPlayer player, ShopConfig config) {
		var prices = new HashMap<String, ShopConfig.Entry>();
		for (var category : config.categories) {
			for (var entry : category.items) if (entry.sellPrice > 0) prices.putIfAbsent(entry.item, entry);
		}
		var lines = new LinkedHashMap<Integer, Line>();
		for (int i = 0; i < 36; i++) {
			ItemStack stack = player.getInventory().getItem(i);
			if (stack.isEmpty() || CurrencyItems.isCurrency(stack) || stack.isDamaged()
					|| !ItemStack.isSameItemSameComponents(stack, new ItemStack(stack.getItem()))) continue;
			var entry = prices.get(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
			if (entry != null) lines.put(i, new Line(i, stack.copy(), entry));
		}
		return lines;
	}

	static boolean matches(Line old, Line now) {
		return now != null && old.slot() == now.slot() && old.entry() == now.entry()
				&& ItemStack.matches(old.stack(), now.stack());
	}

	static long total(Collection<Line> lines) {
		try {
			long sum = 0;
			for (Line line : lines) sum = Math.addExact(sum, Math.multiplyExact(line.entry().sellPrice, line.stack().getCount()));
			return sum;
		} catch (ArithmeticException e) {
			return -1;
		}
	}

	static dev.easyeconomy.shop.ShopService.BatchSale sell(ServerPlayer player, ShopConfig snapshot, List<Line> lines, long quoted) {
		var shop = EasyEconomyMod.shop();
		if (snapshot != shop.config()) return new dev.easyeconomy.shop.ShopService.BatchSale(false, "The shop changed. Review the new prices.");
		if (quoted <= 0 || quoted != total(lines)) return new dev.easyeconomy.shop.ShopService.BatchSale(false, "The sale total changed. Review your selection.");
		var now = scan(player, snapshot);
		if (lines.stream().anyMatch(l -> !matches(l, now.get(l.slot())))) return new dev.easyeconomy.shop.ShopService.BatchSale(false, "Your inventory changed. Review your selection.");
		return shop.sellSelected(player, lines.stream().collect(java.util.stream.Collectors.toMap(Line::slot, Line::stack)), quoted);
	}
}
