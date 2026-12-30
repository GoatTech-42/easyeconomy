package dev.easyeconomy.gui;

import dev.easyeconomy.economy.BalanceBoard;
import dev.easyeconomy.economy.EconomyService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Items;

import java.util.List;

/** Textured (or plain) chest and native Bedrock form share the same ranks. */
public final class LeaderboardGui extends MenuGui {
	private static final int CAPACITY = 9;
	private final EconomyService economy;
	private final int page;
	private final int lastPage;
	private final String personalRank;

	public static void open(ServerPlayer player, EconomyService economy, int page) {
		new LeaderboardGui(player, economy, page).open();
	}

	private LeaderboardGui(ServerPlayer player, EconomyService economy, int requested) {
		super(player, 2);
		this.economy = economy;
		var rows = economy.leaderboard(player.level().getServer());
		lastPage = Math.max(0, (rows.size() - 1) / CAPACITY);
		page = Math.max(0, Math.min(lastPage, requested));
		personalRank = rows.stream().filter(r -> r.id().equals(player.getUUID())).findFirst()
				.map(r -> "Your rank: #" + r.rank()).orElse("Your rank: unranked");
		for (int i = 0; i < CAPACITY && page * CAPACITY + i < rows.size(); i++) {
			BalanceBoard.Row r = rows.get(page * CAPACITY + i);
			var entry = display(Items.PLAYER_HEAD, "#" + r.rank() + "  " + r.name(), List.of(economy.format(r.balance())));
			entry.set(net.minecraft.core.component.DataComponents.PROFILE, dev.easyeconomy.util.Heads
					.of(player.level().getServer(), r.id()).get(net.minecraft.core.component.DataComponents.PROFILE));
			set(i, entry);
		}
		if (rows.isEmpty()) set(4, display(Items.PAPER, "No ranked accounts yet", List.of()));
		if (page > 0) set(9, display(Items.ARROW, "Previous page", List.of()));
		set(13, display(Items.PAPER, personalRank, List.of("Wallet balances only", "Click to refresh")));
		if (page < lastPage) set(17, display(Items.ARROW, "Next page", List.of()));
	}

	@Override protected Component title() { return styledTitle("Rich list " + (page + 1) + "/" + (lastPage + 1)); }
	@Override protected void reopenSelf() { open(player, economy, page); }
	@Override protected String formContent() { return personalRank + "\nWallet balances only."; }
	@Override protected void onClick(int slot, int button, ContainerInput input) {
		if (slot == 9 && page > 0) open(player, economy, page - 1);
		else if (slot == 17 && page < lastPage) open(player, economy, page + 1);
		else if (slot == 13) open(player, economy, page);
	}
}
