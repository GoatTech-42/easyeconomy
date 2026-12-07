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
// shift-click buys 16. Clicking an entry while carrying a matching stack
// on the cursor sells that stack. Buy limits and sell prices show in the
// lore.
public final class ShopGui extends MenuGui {
	private final ShopService shop;
	private final EconomyService economy;
	private final ShopConfig.Category category;

	private ShopGui(ServerPlayer player, ShopService shop, EconomyService economy, ShopConfig.Category category) {
		// +1 in the item view reserves the back slot, so a full page of
		// items never hides it and every displayed slot is clickable. the
		// root view also reserves one slot, for the balance readout
		super(player, rowsFor(category == null ? shop.config().categories.size() + 1 : category.items.size() + 1));
		this.shop = shop;
		this.economy = economy;
		this.category = category;
		fill();
	}

	public static void openRoot(ServerPlayer player, ShopService shop, EconomyService economy) {
		new ShopGui(player, shop, economy, null).open();
	}

	private static int rowsFor(int entries) {
		return Math.min(6, 1 + (Math.max(1, entries) + 8) / 9);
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
		new ShopGui(player, shop, economy, category).open();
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
			int shown = Math.min(category.items.size(), container.getContainerSize() - 1);
			for (int i = 0; i < shown; i++) {
				ShopConfig.Entry entry = category.items.get(i);
				set(i, entryButton(entry));
			}
			set(container.getContainerSize() - 1,
					display(Items.ARROW, "back", "Back", List.of("Back to categories.")));
		}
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
			lore.add("Click to buy 1, shift-click for 16.");
		} else {
			lore.add("Not for sale.");
		}
		if (entry.sellPrice > 0) {
			lore.add("Sells to server for " + economy.format(entry.sellPrice) + ".");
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
	// balance save - a crash can lose the sale, never duplicate it. The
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
						&& plainSaleStack(s)) {
					takenSlots.add(i);
					takenStacks.add(s.copy());
					total += s.getCount();
				}
			}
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
		net.minecraft.world.item.ItemStack combined = taken.copy();
		combined.setCount(total);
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
		switch (outcome.result()) {
			case OK -> {
				player.sendSystemMessage(Component
						.literal("sold " + outcome.count() + " for " + economy.format(outcome.value())));
				// reopen so the title balance refreshes
				reopenSelf();
			}
			case FAILED -> player.sendSystemMessage(Component.literal("could not save your balance; item returned"));
			case OVER_MAX -> player.sendSystemMessage(Component.literal("that would put you over the max balance"));
			case IS_CURRENCY -> player.sendSystemMessage(Component.literal("that's currency - use /deposit"));
			case DAMAGED -> player.sendSystemMessage(Component.literal("the server doesn't buy damaged goods"));
			case NO_PRICE -> player.sendSystemMessage(Component.literal("the server doesn't buy that"));
			default -> player.sendSystemMessage(Component.literal("can't sell that"));
		}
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
		return name.getString();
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
			openRoot(player, shop, economy);
			return;
		}
		if (slot < 0 || slot >= category.items.size() || slot >= container.getContainerSize() - 1) {
			return;
		}
		ShopConfig.Entry entry = category.items.get(slot);
		net.minecraft.world.item.ItemStack carried = player.containerMenu.getCarried();
		if (!carried.isEmpty() && entry.sellPrice > 0 && isEntryItem(entry, carried)) {
			if (button != 0 || (input != ContainerInput.PICKUP && input != ContainerInput.QUICK_MOVE)) {
				return;
			}
			sellCarried(entry, carried, input == net.minecraft.world.inventory.ContainerInput.QUICK_MOVE);
			return;
		}
		int count = input == net.minecraft.world.inventory.ContainerInput.QUICK_MOVE ? 16 : 1;
		buy(entry, count);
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
