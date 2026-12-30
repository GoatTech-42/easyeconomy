package dev.easyeconomy.shop;

import dev.easyeconomy.economy.EconomyService;
import dev.easyeconomy.gui.MenuGui;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

// /shop: category menu, then one page per category. Left click buys 1,
// shift-click buys a stack. Clicking an entry while carrying a matching stack
// on the cursor sells that stack. Buy limits and sell prices show in the
// lore.
public final class ShopGui extends MenuGui {
	private final ShopService shop;
	private final EconomyService economy;
	private final ShopConfig.Category category;
	// when this page lists the members of one group, the category page to go back to
	private final ShopConfig.Category backTo;
	// what the page shows, one per slot: a plain entry, or one icon for a whole group
	private final List<Slot> view = new ArrayList<>();

	// group != null: one icon standing for every member of that group in the category
	public record Slot(ShopConfig.Entry entry, String group, List<ShopConfig.Entry> members) {
	}

	// Folds the entries that came from one group into a single slot, placed
	// where the group's first member is. Entries not from a group stay as is.
	public static List<Slot> slotsOf(ShopConfig.Category cat) {
		List<Slot> out = new ArrayList<>();
		java.util.Map<String, Slot> byGroup = new java.util.HashMap<>();
		for (ShopConfig.Entry e : cat.items) {
			if (e.fromGroup == null) {
				out.add(new Slot(e, null, null));
				continue;
			}
			Slot g = byGroup.get(e.fromGroup);
			if (g == null) {
				g = new Slot(e, e.fromGroup, new ArrayList<>());
				byGroup.put(e.fromGroup, g);
				out.add(g);
			}
			g.members().add(e);
		}
		return out;
	}

	private ShopGui(ServerPlayer player, ShopService shop, EconomyService economy, ShopConfig.Category category) {
		this(player, shop, economy, category, null);
	}

	private ShopGui(ServerPlayer player, ShopService shop, EconomyService economy, ShopConfig.Category category,
			ShopConfig.Category backTo) {
		// always the full 6-row chest: players asked for the bigger gui, and
		// the full tray leaves room for categories and entries to grow. the
		// last slot stays reserved - back in the item view, balance at the
		// root - so a full page never hides it and every displayed slot is
		// clickable.
		super(player, 6);
		this.shop = shop;
		this.economy = economy;
		this.category = category;
		this.backTo = backTo;
		if (category != null) {
			// a group's own member page lists its items plainly
			view.addAll(backTo != null ? plain(category) : slotsOf(category));
		}
		fill();
	}

	public static void openRoot(ServerPlayer player, ShopService shop, EconomyService economy) {
		new ShopGui(player, shop, economy, null).open();
	}

	@Override
	protected Component title() {
		// the balance sits in the title next to the pack's coin motif, so it
		// is always visible and not only in a hover tooltip. fitTitle keeps
		// the worst case inside the bar; the motif carries the unit.
		return styledTitle(fitTitle(category == null ? "Shop" : category.name,
				"\u00b7 " + dev.easyeconomy.economy.EconomyCore.compact(balanceForTitle())));
	}

	@Override
	protected boolean hasBalanceTitle() {
		return true;
	}

	@Override
	protected long balanceForTitle() {
		return economy.core().balance(player.getUUID());
	}

	@Override
	protected void reopenSelf() {
		new ShopGui(player, shop, economy, category, backTo).open();
	}

	private static List<Slot> plain(ShopConfig.Category cat) {
		List<Slot> out = new ArrayList<>();
		for (ShopConfig.Entry e : cat.items) {
			out.add(new Slot(e, null, null));
		}
		return out;
	}

	private void fill() {
		if (category == null) {
			int slot = 0;
			for (ShopConfig.Category cat : shop.config().categories) {
				// the last slot is reserved for the balance readout; categories
				// past capacity are simply not shown (same as before)
				if (slot >= container.getContainerSize() - 1) {
					break;
				}
				Item icon = itemOr(cat.icon, Items.CHEST);
				set(slot++, MenuGui.display(icon, cat.name, List.of(cat.items.size() + " items.", "Click to open.")));
			}
			set(container.getContainerSize() - 1,
					display(net.minecraft.world.item.Items.GOLD_NUGGET, "balance", "Balance",
							List.of("You have " + economy.format(economy.core().balance(player.getUUID())) + ".")));
		} else {
			int shown = Math.min(view.size(), container.getContainerSize() - 1);
			for (int i = 0; i < shown; i++) {
				Slot sl = view.get(i);
				set(i, sl.group() != null ? groupButton(sl) : entryButton(sl.entry()));
			}
			set(container.getContainerSize() - 1,
					display(Items.ARROW, "back", "Back", List.of("Back to categories.")));
		}
	}

	// One icon for a whole group: named after the group, sells any member.
	private net.minecraft.world.item.ItemStack groupButton(Slot sl) {
		ShopConfig.Entry first = sl.entry();
		List<String> lore = new ArrayList<>();
		lore.add(sl.members().size() + " items in this group.");
		if (first.sellPrice > 0) {
			lore.add("Sells to server for " + economy.format(first.sellPrice) + " each, any item in the group.");
			lore.add("Click with the stack on your cursor to sell.");
			lore.add("Shift-click sells every matching stack.");
		}
		if (first.buyPrice > 0) {
			lore.add("Buy: " + economy.format(first.buyPrice) + " each.");
			lore.add("Click with an empty cursor to pick an item.");
		} else {
			lore.add("Not for sale.");
		}
		return MenuGui.display(shop.itemOf(first), sl.group(), lore);
	}

	private net.minecraft.world.item.ItemStack entryButton(ShopConfig.Entry entry) {
		Item item = shop.itemOf(entry);
		List<String> lore = new ArrayList<>();
		if (entry.buyPrice > 0) {
			lore.add("Buy: " + economy.format(entry.buyPrice) + " each.");
			int remaining = shop.limitRemaining(player.getUUID(), entry);
			if (remaining >= 0) {
				lore.add("Limit left: " + remaining + ".");
			}
			lore.add("Click to buy 1, shift-click for a stack.");
		} else {
			lore.add("Not for sale.");
		}
		if (entry.sellPrice > 0) {
			lore.add("Sells to server for " + economy.format(entry.sellPrice) + ".");
			int sellLeft = shop.sellRemaining(player.getUUID(), entry.item);
			if (sellLeft >= 0) lore.add("You can sell " + sellLeft + " more today.");
			lore.add("Click with the stack on your cursor to sell.");
			lore.add("Shift-click sells every matching stack.");
		}
		return MenuGui.display(item, displayName(entry, item), lore);
	}

	private boolean isEntryItem(ShopConfig.Entry entry, net.minecraft.world.item.ItemStack stack) {
		Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
		return id != null && id.toString().equals(entry.item);
	}

	// Comparing the effective components with a fresh stack also protects
	// container contents, custom data and future components, without a
	// fragile allowlist of special item types.
	private static boolean plainSaleStack(net.minecraft.world.item.ItemStack stack) {
		return net.minecraft.world.item.ItemStack.isSameItemSameComponents(stack,
				new net.minecraft.world.item.ItemStack(stack.getItem()));
	}

	// Sells the carried stack at the clicked entry's own price, with the
	// same crash discipline as /sell: the stacks leave the inventory and
	// that removal is forced to disk first, then the payout, then the
	// balance save. These writes are not a joint commit. The
	// cursor slot itself is never part of a player save (vanilla keeps it
	// in memory only), so a failure puts the stack back on the cursor,
	// where the usual menu-close settling applies. A shift-click also sells
	// every matching stack in the inventory; each is remembered by slot so
	// an abort returns it exactly where the player had it.
	private void sellCarried(ShopConfig.Entry entry, net.minecraft.world.item.ItemStack carried, boolean sellAll) {
		if (dev.easyeconomy.currency.CurrencyItems.isCurrency(carried)) {
			player.sendSystemMessage(Component.literal("that's currency - use /deposit"));
			return;
		}
		if (!plainSaleStack(carried)) {
			player.sendSystemMessage(Component.literal("the server buys only plain, undamaged items"));
			return;
		}
		// damaged goods are refused up front, before the cursor is touched:
		// the listed price is for a whole item and repair first feeds the
		// repair economy
		if (carried.isDamaged()) {
			player.sendSystemMessage(Component.literal("the server doesn't buy damaged goods"));
			return;
		}
		net.minecraft.world.item.ItemStack taken = carried.copy();
		java.util.List<Integer> takenSlots = new java.util.ArrayList<>();
		java.util.List<net.minecraft.world.item.ItemStack> takenStacks = new java.util.ArrayList<>();
		int total = taken.getCount();
		int sellLeft = shop.sellRemaining(player.getUUID(), entry.item);
		if (sellAll) {
			// main inventory only - the hotbar plus the 27 storage slots. armor
			// and offhand sit inside getContainerSize() too and must never be
			// sold out from under the player
			int main = Math.min(36, player.getInventory().getContainerSize());
			for (int i = 0; i < main; i++) {
				net.minecraft.world.item.ItemStack s = player.getInventory().getItem(i);
				// plain stacks only: a renamed, enchanted or damaged stack can be
				// worth more than the listed price (or less, once repaired), so
				// the sweep leaves it alone
				if (!s.isEmpty() && isEntryItem(entry, s)
						&& !dev.easyeconomy.currency.CurrencyItems.isCurrency(s)
						&& plainSaleStack(s) && (sellLeft < 0 || total + s.getCount() <= sellLeft)) {
					takenSlots.add(i);
					takenStacks.add(s.copy());
					total += s.getCount();
				}
			}
		}
		net.minecraft.world.item.ItemStack combined = taken.copy();
		combined.setCount(total);
		var initial = shop.quoteSale(player, combined, entry);
		if (initial.result() != ShopService.SellResult.OK) {
			player.sendSystemMessage(Component.literal(saleFailure(initial)));
			return;
		}
		var snapshot = shop.config();
		var saleMenu = player.containerMenu;
		try (var trade = dev.easyeconomy.util.SourceCheckpoint.begin(player.level().getServer())) {
			String checkpoint = trade.error();
			if (checkpoint != null) {
				player.sendSystemMessage(Component.literal(checkpoint));
				return;
			}
			if (saleMenu != player.containerMenu || !net.minecraft.world.item.ItemStack.matches(taken, saleMenu.getCarried())) return;
			for (int i = 0; i < takenSlots.size(); i++) {
				if (!net.minecraft.world.item.ItemStack.matches(takenStacks.get(i), player.getInventory().getItem(takenSlots.get(i)))) return;
			}
			var current = shop.quoteSale(player, combined, entry);
			if (snapshot != shop.config() || !current.equals(initial)) {
				player.sendSystemMessage(Component.literal(current.result() == ShopService.SellResult.OK
						? "The sale changed. No items sold." : saleFailure(current)));
				return;
			}
			player.containerMenu.setCarried(net.minecraft.world.item.ItemStack.EMPTY);
			for (int slot : takenSlots) {
				player.getInventory().setItem(slot, net.minecraft.world.item.ItemStack.EMPTY);
			}
			if (!dev.easyeconomy.util.PlayerSaves.saveAllVerified(player.level().getServer(), player)) {
				restoreTaken(taken, takenSlots, takenStacks);
				dev.easyeconomy.util.PlayerSaves.saveAllVerified(player.level().getServer(), player);
				player.sendSystemMessage(Component.literal("could not save your inventory; nothing sold"));
				return;
			}
			ShopService.SellOutcome outcome = shop.sell(player, combined, entry);
			if (outcome.result() == ShopService.SellResult.OK && !saveMoney()) {
				dev.easyeconomy.economy.EconomyCore.Result undo = economy.core().withdraw(player.getUUID(), outcome.value(), "sell-unwind");
				if (undo != dev.easyeconomy.economy.EconomyCore.Result.OK) {
					dev.easyeconomy.EasyEconomyMod.LOGGER.error("sell unwind: withdraw returned {} for {}; the balance may keep the sale credit",
							undo, player.getUUID());
				}
				outcome = new ShopService.SellOutcome(ShopService.SellResult.FAILED, 0, 0);
			}
			if (outcome.result() != ShopService.SellResult.OK) {
				restoreTaken(taken, takenSlots, takenStacks);
				if (!dev.easyeconomy.util.PlayerSaves.saveAllVerified(player.level().getServer(), player)) {
					dev.easyeconomy.EasyEconomyMod.LOGGER.error("gui sell abort: item returned to {} but the save is unverified",
							player.getUUID());
				}
			}
			if (outcome.result() == ShopService.SellResult.OK) {
				player.sendSystemMessage(Component.literal("sold " + outcome.count() + " for " + economy.format(outcome.value())));
				reopenSelf();
			} else {
				player.sendSystemMessage(Component.literal(saleFailure(outcome)));
			}
		}
	}

	private static String saleFailure(ShopService.SellOutcome quote) {
		return switch (quote.result()) {
			case LIMIT_REACHED -> "you can sell " + quote.count() + " more of that today";
			case FAILED -> "could not save your balance; item returned";
			case OVER_MAX -> "that would put you over the max balance";
			case IS_CURRENCY -> "that's currency - use /deposit";
			case DAMAGED -> "the server doesn't buy damaged goods";
			case NOT_PLAIN -> "the server buys only plain items (no names, enchantments or contents)";
			case NO_PRICE -> "the server doesn't buy that";
			default -> "can't sell that";
		};
	}

	// Puts an aborted sale's stacks back: the carried one on the cursor and
	// each inventory one in the slot it was taken from.
	private void restoreTaken(net.minecraft.world.item.ItemStack taken, java.util.List<Integer> takenSlots,
			java.util.List<net.minecraft.world.item.ItemStack> takenStacks) {
		player.containerMenu.setCarried(taken);
		for (int i = 0; i < takenSlots.size(); i++) {
			player.getInventory().setItem(takenSlots.get(i), takenStacks.get(i));
		}
	}

	private boolean saveMoney() {
		try {
			if (economy.save()) {
				return true;
			}
		} catch (Exception e) {
			dev.easyeconomy.EasyEconomyMod.LOGGER.error("forced balance save failed", e);
		}
		dev.easyeconomy.EasyEconomyMod.LOGGER.error("forced balance save failed");
		return false;
	}

	private String displayName(ShopConfig.Entry entry, Item item) {
		Component name = item.getName(new net.minecraft.world.item.ItemStack(item));
		String text = name.getString();
		return dev.easyeconomy.util.ItemNames.looksRaw(text, entry.item) ? dev.easyeconomy.util.ItemNames.pretty(entry.item) : text;
	}

	private Item itemOr(String id, Item fallback) {
		Item item = shop.itemById(id);
		return item == null ? fallback : item;
	}

	@Override
	protected void onClick(int slot, int button, ContainerInput input) {
		if (category == null) {
			// clicks on the player's own inventory rows carry slot ids past
			// the gui container; never let those resolve to a category. the
			// last slot is the balance readout, which never opens a category
			List<ShopConfig.Category> cats = shop.config().categories;
			if (slot >= 0 && slot < cats.size() && slot < container.getContainerSize() - 1) {
				new ShopGui(player, shop, economy, cats.get(slot)).open();
			}
			return;
		}
		if (slot == container.getContainerSize() - 1) {
			if (backTo != null) {
				new ShopGui(player, shop, economy, backTo).open();
			} else {
				openRoot(player, shop, economy);
			}
			return;
		}
		if (slot < 0 || slot >= view.size() || slot >= container.getContainerSize() - 1) {
			return;
		}
		Slot clicked = view.get(slot);
		net.minecraft.world.item.ItemStack carried = player.containerMenu.getCarried();
		ShopConfig.Entry entry = clicked.entry();
		if (clicked.group() != null) {
			// selling: the stack on the cursor sells if it is any member of the group
			if (!carried.isEmpty()) {
				ShopConfig.Entry member = null;
				for (ShopConfig.Entry m : clicked.members()) {
					if (m.sellPrice > 0 && isEntryItem(m, carried)) {
						member = m;
						break;
					}
				}
				if (member != null) {
					if (button != 0 || (input != ContainerInput.PICKUP && input != ContainerInput.QUICK_MOVE)) {
						return;
					}
					sellCarried(member, carried, input == ContainerInput.QUICK_MOVE);
					return;
				}
				player.sendSystemMessage(Component.literal("that item is not in the " + clicked.group() + " group"));
				return;
			}
			// buying: open the group's items
			ShopConfig.Category sub = new ShopConfig.Category();
			sub.name = clicked.group();
			sub.icon = category.icon;
			sub.items = new ArrayList<>(clicked.members());
			new ShopGui(player, shop, economy, sub, category).open();
			return;
		}
		if (!carried.isEmpty() && entry.sellPrice > 0 && isEntryItem(entry, carried)) {
			if (button != 0 || (input != ContainerInput.PICKUP && input != ContainerInput.QUICK_MOVE)) {
				return;
			}
			sellCarried(entry, carried, input == net.minecraft.world.inventory.ContainerInput.QUICK_MOVE);
			return;
		}
		int count = input == net.minecraft.world.inventory.ContainerInput.QUICK_MOVE ? stackCount(entry) : 1;
		buy(entry, count);
	}

	// Shift-click buys a full stack, or as much of one as the balance and the
	// buy limit allow. Never below 1, so buy() still explains a refusal.
	private int stackCount(ShopConfig.Entry entry) {
		long count = shop.itemOf(entry).getDefaultMaxStackSize();
		if (entry.buyPrice > 0) count = Math.min(count, economy.core().balance(player.getUUID()) / entry.buyPrice);
		int limit = shop.limitRemaining(player.getUUID(), entry);
		if (limit >= 0) count = Math.min(count, limit);
		return (int) Math.max(1, count);
	}

	// Buys count of the entry and tells the player how it went. Returns true
	// when the menu was reopened (a successful buy), false otherwise.
	private boolean buy(ShopConfig.Entry entry, int count) {
		ShopService.BuyResult result = shop.buy(player, player.level(), entry, count);
		switch (result) {
			case OK -> player.sendSystemMessage(Component.literal("Bought " + count + " x " + displayName(entry, shop.itemOf(entry)) + " for " + economy.format(entry.buyPrice * count)));
			case OK_PARTIAL -> player.sendSystemMessage(Component.literal("Bought " + count + " x " + displayName(entry, shop.itemOf(entry)) + ", but some of it could not be delivered; an admin has been notified."));
			case OK_SAVE_UNVERIFIED -> player.sendSystemMessage(Component.literal("Bought " + count + " x " + displayName(entry, shop.itemOf(entry)) + ", but your inventory could not be saved safely; a crash may lose it - tell an admin if it vanishes."));
			case OK_PARTIAL_SAVE_UNVERIFIED -> player.sendSystemMessage(Component.literal("Bought " + count + " x " + displayName(entry, shop.itemOf(entry)) + ", but some of it was lost in delivery and your inventory could not be saved safely; a crash may lose the rest - an admin has been notified."));
			case NO_PRICE -> player.sendSystemMessage(Component.literal("Not for sale."));
			case INSUFFICIENT_FUNDS -> player.sendSystemMessage(Component.literal("Not enough " + dev.easyeconomy.config.ConfigManager.get().currencyPlural + "."));
			case LIMIT_REACHED -> player.sendSystemMessage(Component.literal("Buy limit reached for this item."));
			case SOURCE_UNAVAILABLE -> { /* service supplied the save reason */ }
			case SAVE_FAILED -> player.sendSystemMessage(Component.literal("Could not save your balance; nothing bought."));
			case NO_ROOM -> player.sendSystemMessage(Component.literal("Your inventory is full."));
			default -> player.sendSystemMessage(Component.literal("Can't buy that."));
		}
		if (result == ShopService.BuyResult.OK || result == ShopService.BuyResult.OK_PARTIAL
				|| result == ShopService.BuyResult.OK_SAVE_UNVERIFIED
				|| result == ShopService.BuyResult.OK_PARTIAL_SAVE_UNVERIFIED) {
			// reopen so both the limit counts and the title balance refresh
			reopenSelf();
			return true;
		}
		return false;
	}

	@Override
	protected String formContent() {
		return category == null
				? super.formContent() + "\nTo sell, hold the item and use /sell."
				: super.formContent() + "\nTap an item to pick how many to buy. To sell, hold the item and use /sell.";
	}

	@Override
	protected boolean formVisible(int slot) {
		// the root view's last slot is the balance readout, shown as text
		return !(category == null && slot == container.getContainerSize() - 1);
	}

	// Bedrock has no shift-click or cursor, so a tapped item opens an amount
	// picker. The same shop.buy path then does the checks and the charge.
	@Override
	protected void onFormPick(int slot) {
		if (category == null || slot < 0 || slot >= category.items.size()
				|| slot >= container.getContainerSize() - 1) {
			super.onFormPick(slot);
			return;
		}
		ShopConfig.Entry entry = category.items.get(slot);
		if (entry.buyPrice <= 0) {
			player.sendSystemMessage(Component.literal("Not for sale."));
			reopenSelf();
			return;
		}
		int max = 64;
		int remaining = shop.limitRemaining(player.getUUID(), entry);
		if (remaining >= 0) {
			max = Math.min(max, remaining);
		}
		long affordable = economy.core().balance(player.getUUID()) / entry.buyPrice;
		if (remaining == 0) {
			player.sendSystemMessage(Component.literal("Buy limit reached for this item."));
			reopenSelf();
			return;
		}
		if (affordable < 1) {
			player.sendSystemMessage(Component.literal("Not enough " + dev.easyeconomy.config.ConfigManager.get().currencyPlural + "."));
			reopenSelf();
			return;
		}
		max = (int) Math.min(max, affordable);
		String name = displayName(entry, shop.itemOf(entry));
		String info = "Buy: " + economy.format(entry.buyPrice) + " each."
				+ (remaining >= 0 ? " Limit left: " + remaining + "." : "")
				+ "\nBalance: " + economy.format(economy.core().balance(player.getUUID())) + ".";
		dev.easyeconomy.forms.BedrockForms.show(player.getUUID(), new dev.easyeconomy.forms.FormModel.Amount(
				name, info, 1, max, 1, amount -> {
					if (!buy(entry, amount)) {
						reopenSelf();
					}
				}, this::reopenSelf));
	}
}
