package dev.easyeconomy.pshop;

import dev.easyeconomy.config.ConfigManager;
import dev.easyeconomy.economy.EconomyCore;
import dev.easyeconomy.economy.EconomyService;
import dev.easyeconomy.gui.MenuGui;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

// GUI listing for the player shop: hold an item, open this from the player
// shop, set a price with the steppers, confirm. The item never enters the
// chest rows (MenuGui blocks every path in), so this gui holds no escrow
// of its own: the confirm runs the same journaled transaction as
// /playershop sell, taking whatever is in the seller's main hand at that
// moment. The captured display stack is a what-you-see-is-what-you-sell
// guard: the player rows stay usable while this gui is open, so the main
// hand can change (a hotbar swap, a shift-move). Confirm lists only the
// stack currently on display; a changed hand repaints once instead of
// listing something the seller was not looking at.
public final class SellItemGui extends MenuGui {
	private static final int ITEM_DISPLAY = 4;
	private static final int PRICE_DISPLAY = 13;
	private static final int BACK = 30;
	private static final int CONFIRM = 32;
	// stepper buttons and their signed price deltas
	private static final int[] STEPPER_SLOTS = {
			9, 10, 11, 12, 14, 15, 16, 17, 18, 19, 20, 24, 25, 26 };
	private static final long[] STEPPER_DELTAS = {
			-1_000, -100, -10, -1, 1, 10, 100, 1_000,
			-1_000_000, -100_000, -10_000, 10_000, 100_000, 1_000_000 };

	private final PlayerShopService service;
	private final EconomyService economy;
	private final boolean returnToMine;
	private final int returnPage;
	private final long price;
	private ItemStack captured = ItemStack.EMPTY;

	private SellItemGui(ServerPlayer player, PlayerShopService service, EconomyService economy,
			boolean returnToMine, int returnPage, long price) {
		super(player, 4);
		this.service = service;
		this.economy = economy;
		this.returnToMine = returnToMine;
		this.returnPage = returnPage;
		this.price = clamp(price);
		capture();
		fill();
	}

	public static void open(ServerPlayer player, PlayerShopService service, EconomyService economy,
			boolean returnToMine, int returnPage) {
		new SellItemGui(player, service, economy, returnToMine, returnPage, 1).open();
	}

	@Override
	protected boolean formSupported() {
		return false;
	}

	@Override
	protected Component title() {
		return styledTitle(fitTitle("Sell an Item",
				"\u00b7 " + EconomyCore.compact(balanceForTitle())));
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
		// keep the price being dialed in; the held item is re-captured
		new SellItemGui(player, service, economy, returnToMine, returnPage, price).open();
	}

	private void capture() {
		captured = player.getMainHandItem().copy();
	}

	private void fill() {
		paintItem();
		paintPrice();
		for (int i = 0; i < STEPPER_SLOTS.length; i++) {
			long delta = STEPPER_DELTAS[i];
			String name = (delta > 0 ? "+" : "-") + stepLabel(Math.abs(delta));
			set(STEPPER_SLOTS[i], display(Items.ARROW, delta > 0 ? "plus" : "minus", name, List.of()));
		}
		set(BACK, display(Items.ARROW, "back",
				returnToMine ? "Back to My Listings" : "Back to Player Shop",
				List.of("Nothing is listed yet.")));
		paintConfirm();
	}

	// The held stack on display, as a copy with a hint line. Clicking the
	// slot re-captures, so a player who moved an item into their hand with
	// the gui open can show it.
	private void paintItem() {
		if (captured.isEmpty()) {
			set(ITEM_DISPLAY, display(Items.DYE.gray(), "No Item Held",
					List.of("Hold an item in your main hand,",
							"or move one into it below,",
							"then click here.")));
			return;
		}
		ItemStack stack = captured.copy();
		List<Component> lore = new ArrayList<>();
		if (stack.has(DataComponents.LORE)) {
			lore.addAll(stack.get(DataComponents.LORE).lines());
		}
		lore.add(Component.literal("This is the item you will list."));
		lore.add(Component.literal("Click if you changed your hand."));
		stack.set(DataComponents.LORE, new ItemLore(lore));
		set(ITEM_DISPLAY, stack);
	}

	private void paintPrice() {
		var lore = new ArrayList<String>(List.of("Set it with the arrow buttons.",
				"/playershop sell <price> sets an exact price."));
		if (dev.easyeconomy.config.ConfigManager.get().marketTaxPercent > 0) {
			lore.add("Market tax: you get " + economy.format(PlayerShopService.payout(price)) + " when it sells.");
		}
		set(PRICE_DISPLAY, display(Items.GOLD_NUGGET, "balance",
				"Price: " + economy.format(price), lore));
	}

	private void paintConfirm() {
		if (captured.isEmpty()) {
			set(CONFIRM, display(Items.DYE.lime(), "confirm", "Hold an Item to List",
					List.of("Nothing in your main hand.")));
		} else {
			set(CONFIRM, display(Items.DYE.lime(), "confirm",
					"List for " + economy.format(price),
					List.of("The item leaves your hand into escrow.",
							"Cancel it anytime from My Listings.")));
		}
	}

	@Override
	protected void onClick(int slot, int buttonId, ContainerInput input) {
		if (slot == BACK) {
			PlayerShopGui.open(player, service, economy, returnToMine, returnPage);
			return;
		}
		if (slot == ITEM_DISPLAY) {
			capture();
			paintItem();
			paintConfirm();
			refresh();
			return;
		}
		for (int i = 0; i < STEPPER_SLOTS.length; i++) {
			if (slot == STEPPER_SLOTS[i]) {
				long adjusted = clamp(price + STEPPER_DELTAS[i]);
				// re-dial with the clamped value (saturating, so a huge step
				// can never wrap the price negative or past max balance)
				if (adjusted != price) {
					new SellItemGui(player, service, economy, returnToMine, returnPage, adjusted).open();
				}
				return;
			}
		}
		if (slot != CONFIRM) {
			return;
		}
		ItemStack held = player.getMainHandItem();
		if (held.isEmpty()) {
			player.sendSystemMessage(Component.literal("Hold the item you want to sell in your main hand."));
			if (!captured.isEmpty()) {
				capture();
				paintItem();
				paintConfirm();
				refresh();
			}
			return;
		}
		if (captured.isEmpty()
				|| !ItemStack.isSameItemSameComponents(held, captured)
				|| held.getCount() != captured.getCount()) {
			// not the stack on display: repaint, never list
			player.sendSystemMessage(Component.literal("Your main-hand item changed - showing the new item."));
			capture();
			paintItem();
			paintConfirm();
			refresh();
			return;
		}
		PlayerShopService.ListResult result = service.list(player, price);
		switch (result) {
			case OK -> {
				player.sendSystemMessage(Component.literal("Listed for " + economy.format(price) + "."));
				PlayerShopGui.open(player, service, economy, true, 0);
			}
			case NO_ITEM -> {
				player.sendSystemMessage(Component.literal("Hold the item you want to sell in your main hand."));
				capture();
				paintItem();
				paintConfirm();
				refresh();
			}
			case IS_CURRENCY -> player.sendSystemMessage(Component.literal("Currency items can't be listed."));
			case BAD_PRICE -> player.sendSystemMessage(Component.literal("Bad price."));
			case TOO_MANY -> player.sendSystemMessage(Component.literal("You have too many listings already."));
			case SOURCE_UNAVAILABLE -> { /* service supplied the save reason */ }
			case FAILED -> player.sendSystemMessage(Component.literal("Listing failed safely - your item was returned."));
		}
	}

	// Prices live in [1, maxBalance], the same bounds /playershop sell
	// enforces. The steppers saturate at both ends.
	private static long clamp(long value) {
		long max = Math.max(1, ConfigManager.get().maxBalance);
		return Math.max(1, Math.min(max, value));
	}

	private static String stepLabel(long step) {
		if (step >= 1_000_000) {
			return (step / 1_000_000) + "M";
		}
		if (step >= 1_000) {
			return (step / 1_000) + "k";
		}
		return Long.toString(step);
	}
}
