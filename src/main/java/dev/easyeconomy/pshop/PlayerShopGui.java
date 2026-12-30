package dev.easyeconomy.pshop;

import dev.easyeconomy.economy.EconomyService;
import dev.easyeconomy.gui.MenuGui;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryOps;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

// /playershop: browse everyone's listings, buy with a click. The "my
// listings" view lets a seller cancel and take the item back, and the
// sell button opens the price-picker gui (SellItemGui) so an item can be
// listed without a command.
public final class PlayerShopGui extends MenuGui {
	private static final int CONTENT = 45;
	private static final int PREV = 45;
	private static final int NEXT = 53;
	private static final int TOGGLE = 49;
	private static final int SELL = 50;

	private final PlayerShopService service;
	private final EconomyService economy;
	private final boolean mineOnly;
	private final int page;
	private List<Listing> shown = List.of();

	private PlayerShopGui(ServerPlayer player, PlayerShopService service, EconomyService economy, boolean mineOnly, int page) {
		super(player, 6);
		this.service = service;
		this.economy = economy;
		this.mineOnly = mineOnly;
		this.page = page;
		fill();
	}

	public static void open(ServerPlayer player, PlayerShopService service, EconomyService economy) {
		new PlayerShopGui(player, service, economy, false, 0).open();
	}

	// Re-entry point for the sell gui: back returns to the view the seller
	// came from, a fresh listing lands on my listings page 0.
	public static void open(ServerPlayer player, PlayerShopService service, EconomyService economy,
			boolean mineOnly, int page) {
		new PlayerShopGui(player, service, economy, mineOnly, page).open();
	}

	@Override
	protected Component title() {
		return styledTitle(fitTitle(mineOnly ? "My Listings" : "Player Shop",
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
		new PlayerShopGui(player, service, economy, mineOnly, page).open();
	}

	private void fill() {
		shown = mineOnly ? service.of(player.getUUID()) : service.all();
		int from = page * CONTENT;
		for (int i = 0; i < CONTENT; i++) {
			int index = from + i;
			if (index < shown.size()) {
				set(i, button(shown.get(index)));
			} else {
				set(i, ItemStack.EMPTY);
			}
		}
		set(PREV, display(Items.ARROW, "nav_prev", "Previous Page", List.of()));
		set(NEXT, display(Items.ARROW, "nav_next", "Next Page", List.of()));
		set(TOGGLE, display(mineOnly ? Items.CHEST : Items.ENDER_CHEST,
				mineOnly ? "listings_all" : "listings_mine",
				mineOnly ? "Back to All Listings" : "My Listings",
				List.of(mineOnly ? "" : "Click to manage your listings.")));
		set(SELL, display(Items.NAME_TAG, "sell", "List an Item",
				List.of("Hold an item in your main hand,",
						"click here to set its price.")));
	}

	private ItemStack button(Listing listing) {
		ItemStack stack = listing.stack(RegistryOps.create(NbtOps.INSTANCE, player.level().registryAccess()));
		List<Component> lore = new ArrayList<>();
		if (stack.has(DataComponents.LORE)) {
			lore.addAll(stack.get(DataComponents.LORE).lines());
		}
		lore.add(Component.literal("Seller: " + listing.sellerName + "."));
		lore.add(Component.literal("Price: " + economy.format(listing.price) + "."));
		lore.add(Component.literal(mineOnly ? "Click to cancel and take back." : "Click to buy."));
		stack.set(DataComponents.LORE, new net.minecraft.world.item.component.ItemLore(lore));
		return stack;
	}

	@Override
	protected void onClick(int slot, int buttonId, ContainerInput input) {
		if (slot == PREV) {
			if (page > 0) {
				new PlayerShopGui(player, service, economy, mineOnly, page - 1).open();
			}
			return;
		}
		if (slot == NEXT) {
			if ((page + 1) * CONTENT < shown.size()) {
				new PlayerShopGui(player, service, economy, mineOnly, page + 1).open();
			}
			return;
		}
		if (slot == TOGGLE) {
			new PlayerShopGui(player, service, economy, !mineOnly, 0).open();
			return;
		}
		if (slot == SELL) {
			SellItemGui.open(player, service, economy, mineOnly, page);
			return;
		}
		int index = page * CONTENT + slot;
		if (slot < 0 || slot >= CONTENT || index >= shown.size()) {
			return;
		}
		Listing listing = shown.get(index);
		if (mineOnly) {
			player.sendSystemMessage(Component.literal(switch (service.cancelListing(player, listing.id)) {
				case OK -> "Listing cancelled, item returned.";
				case NO_ROOM -> "Make room in your inventory first. Your listing is still active.";
				case NOT_FOUND -> "That listing is gone.";
				case SOURCE_UNAVAILABLE -> "World save not ready. Your listing is still active.";
				case FAILED -> "Could not cancel the listing. Try again or tell an admin.";
			}));
			new PlayerShopGui(player, service, economy, true, page).open();
			return;
		}
		PlayerShopService.BuyResult result = service.buy(player, listing.id);
		switch (result) {
			case OK -> {
				player.sendSystemMessage(Component.literal("Bought from " + listing.sellerName + " for " + economy.format(listing.price) + "."));
				new PlayerShopGui(player, service, economy, false, page).open();
			}
			case NOT_FOUND -> {
				player.sendSystemMessage(Component.literal("That listing is gone."));
				new PlayerShopGui(player, service, economy, false, page).open();
			}
			case OWN_LISTING -> player.sendSystemMessage(Component.literal("That's your listing - cancel it in My Listings."));
			case INSUFFICIENT_FUNDS -> player.sendSystemMessage(Component.literal("Not enough " + dev.easyeconomy.config.ConfigManager.get().currencyPlural + "."));
			case SELLER_OVER_MAX -> player.sendSystemMessage(Component.literal("Seller can't hold that much right now."));
			case NO_ROOM -> player.sendSystemMessage(Component.literal("Your inventory is full."));
			case SOURCE_UNAVAILABLE -> { /* service supplied the save reason */ }
			case FAILED -> player.sendSystemMessage(Component.literal("Sale failed safely - nothing was charged."));
		}
	}

	@Override
	protected boolean formVisible(int slot) {
		if (slot == PREV) {
			return page > 0;
		}
		if (slot == NEXT) {
			return (page + 1) * CONTENT < shown.size();
		}
		return true;
	}

	// a tap on a listing asks first: one tap must not spend coins or cancel
	// a listing by accident
	@Override
	protected String formConfirm(int slot) {
		int index = page * CONTENT + slot;
		if (slot < 0 || slot >= CONTENT || index >= shown.size()) {
			return null;
		}
		Listing listing = shown.get(index);
		return mineOnly
				? "Cancel your listing and take the item back?"
				: "Buy from " + listing.sellerName + " for " + economy.format(listing.price) + "?";
	}
}
