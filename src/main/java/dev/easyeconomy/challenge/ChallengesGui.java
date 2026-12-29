package dev.easyeconomy.challenge;

import dev.easyeconomy.economy.EconomyService;
import dev.easyeconomy.gui.MenuGui;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;

import java.util.ArrayList;
import java.util.List;

// /challenges: one button per challenge with live progress in the lore.
public final class ChallengesGui extends MenuGui {
	private final ChallengeService service;
	private final EconomyService economy;
	private static final int PAGE_SIZE = 18;
	private final int page;
	private final int lastPage;

	private ChallengesGui(ServerPlayer player, ChallengeService service, EconomyService economy, int requested) {
		super(player, 3);
		lastPage = Math.max(0, (service.config().challenges.size() - 1) / PAGE_SIZE);
		page = Math.max(0, Math.min(lastPage, requested));
		this.service = service;
		this.economy = economy;
		fill();
	}

	public static void open(ServerPlayer player, ChallengeService service, EconomyService economy) {
		new ChallengesGui(player, service, economy, 0).open();
	}

	@Override
	protected Component title() {
		return styledTitle(fitTitle("Challenges",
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
		new ChallengesGui(player, service, economy, page).open();
	}

	private String pageLabel() { return "Page " + (page + 1) + " of " + (lastPage + 1); }

	@Override
	protected String formContent() { return super.formContent() + "\n" + pageLabel(); }

	@Override
	protected boolean formVisible(int slot) { return slot != 22; }

	private void fill() {
		List<ChallengeConfig.Challenge> challenges = service.config().challenges;
		for (int i = 0; i < PAGE_SIZE && page * PAGE_SIZE + i < challenges.size(); i++) {
			ChallengeConfig.Challenge c = challenges.get(page * PAGE_SIZE + i);
			List<String> lore = new ArrayList<>();
			String gate = service.dimensionHint(c);
			if (!gate.isEmpty() && !service.isDone(player.getUUID(), c.id)) lore.add(gate);
			if (!c.description.isEmpty()) lore.add(c.description);
			lore.add("Reward: " + economy.format(c.reward) + ".");
			long pending = service.pendingOf(player.getUUID(), c.id);
			if (pending > 0) {
				lore.add("Payment pending - make room in your balance.");
			}
			if (service.isDone(player.getUUID(), c.id) && !c.repeatable) {
				lore.add("Completed.");
			} else {
				long cooldown = service.cooldownLeft(player.getUUID(), c.id);
				if (cooldown > 0) {
					lore.add("Again in " + (cooldown / 3600) + "h " + (cooldown % 3600) / 60 + "m.");
				} else if (!"advancement".equals(c.type)) {
					int progress = Math.max(0, service.progressOf(player.getUUID(), c.id));
					lore.add("Progress: " + progress + "/" + service.goal(c) + ".");
				}
			}
			set(i, MenuGui.display(service.iconOf(c), c.name, lore));
		}
		if (lastPage > 0) set(22, MenuGui.display(net.minecraft.world.item.Items.PAPER, pageLabel(), List.of()));
		if (page > 0) set(18, MenuGui.display(net.minecraft.world.item.Items.ARROW, "Previous page", List.of()));
		if (page < lastPage) set(26, MenuGui.display(net.minecraft.world.item.Items.ARROW, "Next page", List.of()));
	}

	@Override
	protected void onClick(int slot, int button, ContainerInput input) {
		if (slot == 18 && page > 0) new ChallengesGui(player, service, economy, page - 1).open();
		else if (slot == 26 && page < lastPage) new ChallengesGui(player, service, economy, page + 1).open();
		else if (slot < PAGE_SIZE) reopenSelf();
	}
}
