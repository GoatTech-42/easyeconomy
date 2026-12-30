package dev.easyeconomy.selftest;

import com.mojang.authlib.GameProfile;
import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.challenge.ChallengeService;
import dev.easyeconomy.currency.CurrencyItems;
import dev.easyeconomy.economy.EconomyService;
import dev.easyeconomy.gui.MenuGui;
import dev.easyeconomy.pshop.PlayerShopGui;
import dev.easyeconomy.pshop.PlayerShopService;
import dev.easyeconomy.shop.ShopGui;
import dev.easyeconomy.shop.ShopService;
import dev.easyeconomy.util.PlayerSaves;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.server.level.ParticleStatus;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.UUID;

// End-to-end integration suite, run inside a real headless server with
// fake players: gradle runServer -PeeSelftest=run, then =verify. The run
// phase walks every command and gui flow against real services, forces
// saves, and records expected state; the verify phase boots a fresh server
// and checks that state survived. Not active in normal play: everything
// here is gated on -Deasyeconomy.selftest.
public final class SelfTest {
	private static boolean started;
	private static boolean failed;
	private static int tick;
	private static MinecraftServer server;
	private static ServerPlayer a;
	private static ServerPlayer b;
	private static ServerPlayer opPlayer;
	private static final Map<Integer, Runnable> stages = new TreeMap<>();

	private SelfTest() {
	}

	// Only real test modes enable the selftest. The gradle dev runtime
	// passes -Deasyeconomy.selftest=off by default, and "off" (or anything
	// else unexpected) must mean off: otherwise every dev server would run
	// the verify plan against a world that was never staged.
	public static boolean enabled() {
		String mode = System.getProperty("easyeconomy.selftest");
		return "run".equals(mode) || "verify".equals(mode) || "checkpoint".equals(mode);
	}

	// thrown after a failed check so the rest of the stage does not run
	// against a server that is already halting
	private static final class SelfTestFailure extends RuntimeException {
		SelfTestFailure(String name) {
			super(name, null, false, false);
		}
	}

	public static void register() {
		ServerLifecycleEvents.SERVER_STARTED.register(s -> {
			server = s;
			started = true;
		});
		switch (System.getProperty("easyeconomy.selftest")) {
			case "run" -> planRun();
			case "checkpoint" -> planCheckpoint();
			default -> planVerify();
		}
		ServerTickEvents.END_SERVER_TICK.register(s -> {
			if (!started || failed) {
				return;
			}
			tick++;
			Runnable stage = stages.remove(tick);
			if (stage != null) {
				try {
					stage.run();
				} catch (SelfTestFailure t) {
					// already logged by check(); just stop
				} catch (Throwable t) {
					EasyEconomyMod.LOGGER.error("SELFTEST FAIL: stage threw", t);
					failed = true;
					s.halt(false);
				}
			}
		});
	}

	private static void planCheckpoint() {
		stages.put(20, () -> {
			a = fakePlayer("itest_a");
			b = fakePlayer("itest_b");
			var ps = EasyEconomyMod.playerShop();
			var hand = net.minecraft.world.InteractionHand.MAIN_HAND;
			a.setItemInHand(hand, new ItemStack(Items.IRON_INGOT, 3));
			dev.easyeconomy.util.SourceCheckpoint.refuseNextForTesting();
			check("listing refuses a rejected world save before removing anything",
				ps.list(a, 5) == PlayerShopService.ListResult.SOURCE_UNAVAILABLE
					&& a.getMainHandItem().getCount() == 3 && ps.all().isEmpty());
			PlayerSaves.scriptForTesting(PlayerSaves.TestFault.SKIP_AND_UNVERIFIED);
			check("listing refuses an unverified player save without making escrow",
				ps.list(a, 5) == PlayerShopService.ListResult.FAILED
					&& countItem(a, Items.IRON_INGOT) == 3 && ps.all().isEmpty());
			a.getInventory().clearContent();
			a.setItemInHand(hand, new ItemStack(Items.IRON_INGOT, 3));
			check("ordinary listing succeeds after source saves",
				ps.list(a, 5) == PlayerShopService.ListResult.OK && ps.all().size() == 1
					&& countItem(a, Items.IRON_INGOT) == 0);
			long before = bal(a);
			long buyerBefore = bal(b);
			var market = ps.all().getFirst();
			dev.easyeconomy.util.SourceCheckpoint.refuseNextForTesting();
			check("market buy refuses a rejected world save before payment or delivery",
				ps.buy(b, market.id) == PlayerShopService.BuyResult.SOURCE_UNAVAILABLE
					&& bal(b) == buyerBefore && bal(a) == before && ps.all().size() == 1 && countItem(b, Items.IRON_INGOT) == 0);
			dev.easyeconomy.util.SourceCheckpoint.refuseNextForTesting();
			check("market cancel refuses a rejected world save before returning escrow",
				ps.cancelListing(a, market.id) == PlayerShopService.CancelResult.SOURCE_UNAVAILABLE
					&& ps.all().size() == 1 && countItem(a, Items.IRON_INGOT) == 0);
			check("market buy succeeds with a clean save", ps.buy(b, market.id) == PlayerShopService.BuyResult.OK
				&& bal(b) == buyerBefore - 5 && bal(a) == before + 5 && ps.all().isEmpty() && countItem(b, Items.IRON_INGOT) == 3);
			var shop = EasyEconomyMod.shop();
			var stone = shopEntry("minecraft:stone", 2, 0, 0, 0);
			dev.easyeconomy.util.SourceCheckpoint.refuseNextForTesting();
			check("shop buy refuses a rejected world save before payment or delivery",
				shop.buy(b, b.level(), stone, 2) == ShopService.BuyResult.SOURCE_UNAVAILABLE
					&& bal(b) == buyerBefore - 5 && countItem(b, Items.STONE) == 0);
			check("shop buy succeeds with a clean save", shop.buy(b, b.level(), stone, 2) == ShopService.BuyResult.OK
				&& bal(b) == buyerBefore - 9 && countItem(b, Items.STONE) == 2);
			dev.easyeconomy.util.SourceCheckpoint.refuseNextForTesting();
			as(a, "withdraw 5");
			check("withdraw refuses a rejected world save before debit or delivery", coinValue(a) == 0 && bal(a) == before + 5);
			as(a, "withdraw 5");
			check("withdraw makes 5 coins available", coinValue(a) == 5 && bal(a) == before);
			dev.easyeconomy.util.SourceCheckpoint.refuseNextForTesting();
			as(a, "deposit all");
			check("deposit refuses a rejected world save", coinValue(a) == 5 && bal(a) == before);
			as(a, "deposit all");
			check("ordinary deposit succeeds after source saves", coinValue(a) == 0 && bal(a) == before + 5);
			var playerDir = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR);
			var aFile = playerDir.resolve(a.getStringUUID() + ".dat");
			var bFile = playerDir.resolve(b.getStringUUID() + ".dat");
			try {
				byte[] aPrior = Files.readAllBytes(aFile);
				byte[] bPrior = Files.readAllBytes(bFile);
				a.getInventory().add(new ItemStack(Items.OAK_PLANKS));
				b.getInventory().add(new ItemStack(Items.SPRUCE_PLANKS));
				dev.easyeconomy.util.SourceCheckpoint.refuseNextForTesting();
				check("standalone forced player save requires a world checkpoint", !PlayerSaves.saveAllVerified(server, a));
				check("world save refusal leaves both primary player files untouched",
					java.util.Arrays.equals(aPrior, Files.readAllBytes(aFile)) && java.util.Arrays.equals(bPrior, Files.readAllBytes(bFile)));
				check("successful forced save writes both current player inventories", PlayerSaves.saveAllVerified(server, a)
					&& !java.util.Arrays.equals(aPrior, Files.readAllBytes(aFile)) && !java.util.Arrays.equals(bPrior, Files.readAllBytes(bFile)));
			} catch (java.io.IOException e) {
				throw new java.io.UncheckedIOException(e);
			}
			// This clock runs the same shared cooldown check as production.
			dev.easyeconomy.util.SourceCheckpoint.rateClockForTesting(0);
			var glass = shop.config().categories.stream().flatMap(category -> category.items.stream())
				.filter(entry -> entry.item.equals("minecraft:glass")).findFirst().orElseThrow();
			glass.sellLimit = new dev.easyeconomy.shop.ShopConfig.BuyLimit();
			glass.sellLimit.count = 1;
			glass.sellLimit.seconds = 3600;
			long beforeSaleA = bal(a), beforeSaleB = bal(b);
			as(a, "withdraw " + (beforeSaleA + 1));
			check("unaffordable withdrawal does not debit or deliver coins", bal(a) == beforeSaleA && coinValue(a) == 0);
			long cap = EasyEconomyMod.economy().core().maxBalance();
			console("eco set itest_a " + cap);
			check("deposit cap fixture is active", bal(a) == cap);
			a.setItemInHand(hand, CurrencyItems.coin(1, 1));
			as(a, "deposit");
			check("over-cap hand deposit leaves coins in the hand", bal(a) == cap && CurrencyItems.denominationOf(a.getMainHandItem()) == 1);
			a.getInventory().setItem(7, CurrencyItems.coin(1, 3));
			as(a, "deposit all");
			check("over-cap deposit all leaves both stacks untouched", bal(a) == cap && coinValue(a) == 4
				&& a.getInventory().getItem(7).getCount() == 3 && a.getMainHandItem().getCount() == 1);
			a.getInventory().setItem(7, ItemStack.EMPTY);
			console("eco set itest_a " + beforeSaleA);
			a.setItemInHand(hand, new ItemStack(Items.STONE));
			as(a, "sell");
			check("unpriced held sale leaves the item and balance untouched", a.getMainHandItem().is(Items.STONE) && bal(a) == beforeSaleA);
			a.setItemInHand(hand, new ItemStack(Items.GLASS, 2));
			as(a, "sell");
			check("over-limit held sale leaves the full stack", a.getMainHandItem().getCount() == 2 && bal(a) == beforeSaleA);
			a.getInventory().setItem(8, new ItemStack(Items.GLASS, 2));
			var refused = shop.sellSelected(a, java.util.Map.of(8, new ItemStack(Items.GLASS, 2)), 2);
			check("over-limit inventory sale does not consume its stack", !refused.success() && a.getInventory().getItem(8).getCount() == 2);
			b.setItemInHand(hand, new ItemStack(Items.GLASS));
			as(b, "sell");
			check("valid sale can immediately follow declined withdrawals, deposits and sales", b.getMainHandItem().isEmpty() && bal(b) == beforeSaleB + 1);
			a.getInventory().setItem(8, new ItemStack(Items.GLASS));
			var blocked = shop.sellSelected(a, java.util.Map.of(8, new ItemStack(Items.GLASS)), 1);
			check("second player's valid sale is held by shared cooldown", !blocked.success()
				&& blocked.message().equals(dev.easyeconomy.util.SourceCheckpoint.BUSY) && bal(a) == beforeSaleA);
			dev.easyeconomy.util.SourceCheckpoint.rateClockForTesting(999_999_999);
			check("cooldown still active just below one second",
				!shop.sellSelected(a, java.util.Map.of(8, new ItemStack(Items.GLASS)), 1).success());
			dev.easyeconomy.util.SourceCheckpoint.rateClockForTesting(1_000_000_000);
			check("valid inventory sale resumes at one second",
				shop.sellSelected(a, java.util.Map.of(8, new ItemStack(Items.GLASS)), 1).success()
					&& a.getInventory().getItem(8).isEmpty() && bal(a) == beforeSaleA + 1);
			EasyEconomyMod.LOGGER.info("SELFTEST CHECKPOINT DONE");
			server.halt(false);
		});
	}

	// ---------- run phase ----------

	private static void planRun() {
		stages.put(20, () -> {
			a = fakePlayer("itest_a");
			b = fakePlayer("itest_b");
			check("fake players joined", server.getPlayerList().getPlayers().size() >= 2);
		});
		stages.put(22, SelfTest::bedrockFormsStage);
		stages.put(25, () -> {
			console("eco give itest_a 100");
			check("eco give", bal(a) == 150);
		});
		stages.put(30, () -> {
			as(a, "pay itest_b 40");
			check("pay debits", bal(a) == 110);
			check("pay credits", bal(b) == 90);
		});
		stages.put(35, () -> {
			as(a, "withdraw 37");
			check("withdraw debits", bal(a) == 73);
			check("withdraw gives coins", coinValue(a) == 37);
		});
		stages.put(40, () -> {
			as(a, "deposit all");
			check("deposit all credits", bal(a) == 110);
			check("deposit all clears coins", coinValue(a) == 0);
		});
		stages.put(45, () -> {
			// forged by name only: anvil renames must not count as money
			ItemStack fake = new ItemStack(Items.PAPER);
			fake.set(DataComponents.CUSTOM_NAME, Component.literal("5 coins"));
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, fake);
			as(a, "deposit");
			check("name-forged coin rejected", bal(a) == 110 && a.getMainHandItem().is(Items.PAPER));
			// forged tag on the wrong base item must not count either
			CompoundTag inner = new CompoundTag();
			inner.putLong("d", 5L);
			CompoundTag tag = new CompoundTag();
			tag.put("easyeconomy", inner);
			ItemStack wrongBase = new ItemStack(Items.STONE);
			wrongBase.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, wrongBase);
			as(a, "deposit");
			check("wrong-base forged coin rejected", bal(a) == 110 && a.getMainHandItem().is(Items.STONE));
			// a real coin deposits fine
			as(a, "withdraw 5");
			for (int i = 0; i < a.getInventory().getContainerSize(); i++) {
				ItemStack s = a.getInventory().getItem(i);
				if (CurrencyItems.denominationOf(s) > 0) {
					a.getInventory().setItem(i, ItemStack.EMPTY);
					a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, s);
					break;
				}
			}
			as(a, "deposit");
			check("real coin deposits", bal(a) == 110 && a.getMainHandItem().isEmpty());
		});
		stages.put(60, () -> {
			ShopService shop = EasyEconomyMod.shop();
			ShopGui.openRoot(a, shop, EasyEconomyMod.economy());
			check("shop menu open", a.containerMenu instanceof net.minecraft.world.inventory.ChestMenu);
			click(a, 0, ContainerInput.PICKUP); // valuables category
			click(a, 0, ContainerInput.PICKUP); // diamond x1 @100
			check("shop buy debits", bal(a) == 10);
			check("shop buy delivers", countItem(a, Items.DIAMOND) == 1);
			click(a, 1, ContainerInput.PICKUP); // netherite, can't afford
			check("shop buy rejects poor", bal(a) == 10);
			console("eco give itest_a 10000");
			click(a, 1, ContainerInput.PICKUP);
			check("netherite buy 1", bal(a) == 7510);
			click(a, 1, ContainerInput.PICKUP);
			check("netherite buy 2", bal(a) == 5010);
			click(a, 1, ContainerInput.PICKUP);
			check("buy limit blocks third", bal(a) == 5010);
			var netherite = shop.config().categories.get(0).items.get(1);
			check("limit recorded", shop.limitRemaining(a.getUUID(), netherite) == 0);
			// back button is the last slot of the chest container; the menu
			// also exposes the player's 36 inventory slots after it
			click(a, a.containerMenu.slots.size() - 36 - 1, ContainerInput.PICKUP);
			click(a, 1, ContainerInput.PICKUP); // blocks category
			click(a, 0, ContainerInput.QUICK_MOVE); // stone x16 @32
			check("shift buy a stack of stone", bal(a) == 4882 && countItem(a, Items.STONE) == 64);
			a.closeContainer();
		});
		stages.put(62, () -> {
			// click-to-sell: carrying a stack whose item matches a sellable shop
			// entry, then clicking that entry, sells the stack at its sell price
			ShopService shop = EasyEconomyMod.shop();
			EconomyService eco = EasyEconomyMod.economy();
			// snapshot and restore the inventory around this stage so later
			// stages keep the items earlier stages left behind
			var savedInv = new ArrayList<ItemStack>();
			for (int i = 0; i < a.getInventory().getContainerSize(); i++) {
				savedInv.add(a.getInventory().getItem(i).copy());
			}
			a.getInventory().clearContent();
			console("eco set itest_a 100");
			check("sell stage balance reset", bal(a) == 100);
			check("default shop slot layout matches sell fixture",
					shop.config().categories.size() >= 2
					&& shop.config().categories.get(0).items.get(0).item.equals("minecraft:diamond")
					&& shop.config().categories.get(0).items.get(0).sellPrice == 40
					&& shop.config().categories.get(1).items.get(0).item.equals("minecraft:stone")
					&& shop.config().categories.get(1).items.get(0).buyPrice == 2);

			ShopGui.openRoot(a, shop, eco);
			click(a, 0, ContainerInput.PICKUP); // valuables category
			var gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
			int chest = gui.getContainer().getContainerSize();
			a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
			gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a); // hotbar 0 -> cursor
			check("sell precondition: 7 diamonds on cursor",
					gui.getCarried().is(Items.DIAMOND) && gui.getCarried().getCount() == 7);
			gui.clicked(0, 0, ContainerInput.PICKUP, a); // the diamond entry
			check("gui sell pays out", bal(a) == 100 + 7 * 40);
			check("gui sell clears cursor", a.containerMenu.getCarried().isEmpty());
			// an unsellable carried stack is never eaten: stone has no sell
			// price, and with no balance the buy it falls through to fails too.
			// (navigate first, then pick up: a reopen settles the cursor stack)
			console("eco set itest_a 0");
			click(a, a.containerMenu.slots.size() - 36 - 1, ContainerInput.PICKUP); // back
			click(a, 1, ContainerInput.PICKUP); // blocks category
			var gui2 = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
			int chest2 = gui2.getContainer().getContainerSize();
			a.getInventory().setItem(1, new ItemStack(Items.STONE, 4));
			gui2.clicked(chest2 + 27 + 1, 0, ContainerInput.PICKUP, a); // hotbar 1 -> cursor
			gui2.clicked(0, 0, ContainerInput.PICKUP, a); // the stone entry
			check("unsellable carried stack not eaten",
					a.containerMenu.getCarried().is(Items.STONE) && a.containerMenu.getCarried().getCount() == 4
							&& bal(a) == 0);
			a.closeContainer();
			// stage 80 expects the balance stage 60 left behind (4978 + a sell)
			console("eco set itest_a 4978");
			a.getInventory().clearContent();
			for (int i = 0; i < savedInv.size(); i++) {
				a.getInventory().setItem(i, savedInv.get(i));
			}
		});
		stages.put(63, () -> {
			// item groups and readable names through the real server: a shop.json
			// with a group is loaded by ShopService, a group member is bought with
			// a real chest click, the menu shows readable names, and a gui-style
			// save folds the untouched group back into one entry.
			ShopService shop = EasyEconomyMod.shop();
			EconomyService eco = EasyEconomyMod.economy();
			var savedInv = new ArrayList<ItemStack>();
			for (int i = 0; i < a.getInventory().getContainerSize(); i++) {
				savedInv.add(a.getInventory().getItem(i).copy());
			}
			long balBefore = bal(a);
			a.getInventory().clearContent();
			dev.easyeconomy.shop.ShopConfig original = shop.config();
			java.nio.file.Path file = shop.file();
			try {
				String originalText = java.nio.file.Files.readString(file);
				// load() re-reads the limits file; flush unsaved buys first
				shop.saveLimits();
				String json = "{\"groups\":{\"iron gear\":[\"minecraft:iron_sword\",\"minecraft:iron_pickaxe\",\"minecraft:netherite_ingot\"]},"
						+ "\"categories\":[{\"name\":\"Gear\",\"icon\":\"minecraft:iron_sword\",\"items\":["
						+ "{\"group\":\"iron gear\",\"buyPrice\":7,\"sellPrice\":3}]}]}";
				java.nio.file.Files.writeString(file, json);
				shop.load();
				var items = shop.config().categories.get(0).items;
				check("group expands on load", items.size() == 3 && items.get(0).item.equals("minecraft:iron_sword")
						&& items.get(2).item.equals("minecraft:netherite_ingot") && items.get(2).buyPrice == 7);
				ShopGui.openRoot(a, shop, eco);
				click(a, 0, ContainerInput.PICKUP); // Gear category
				var menu = a.containerMenu;
				// the whole group shows as ONE icon named after the group
				check("group shows as one icon", slotName(a, 0).equals("iron gear") && menu.getSlot(1).getItem().isEmpty());
				check("group icon uses a member item", menu.getSlot(0).getItem().is(Items.IRON_SWORD));
				console("eco give itest_a 100");
				long balMid = bal(a);
				// selling through the group icon: any member, the stack on the cursor
				menu.setCarried(new ItemStack(Items.NETHERITE_INGOT, 2));
				click(a, 0, ContainerInput.PICKUP);
				check("group icon sells any member at the group price", bal(a) == balMid + 6 && a.containerMenu.getCarried().isEmpty());
				balMid = bal(a);
				menu = a.containerMenu;
				menu.setCarried(new ItemStack(Items.DIAMOND, 1));
				click(a, 0, ContainerInput.PICKUP);
				check("group icon refuses a non-member", bal(a) == balMid && !a.containerMenu.getCarried().isEmpty());
				a.containerMenu.setCarried(ItemStack.EMPTY);
				// buying: an empty click opens the members, then buy one
				click(a, 0, ContainerInput.PICKUP);
				menu = a.containerMenu;
				String n0 = menu.getSlot(0).getItem().getHoverName().getString();
				String n2 = menu.getSlot(2).getItem().getHoverName().getString();
				check("member page shows readable names", n0.equals("Iron Sword") && n2.equals("Netherite Ingot"));
				check("no raw ids in menu names", !n0.contains("_") && !n2.contains("_"));
				click(a, 1, ContainerInput.PICKUP); // iron pickaxe @7
				check("group member buy debits", bal(a) == balMid - 7);
				check("group member buy delivers", countItem(a, Items.IRON_PICKAXE) == 1);
				// back from the member page returns to the category, not the root
				click(a, 53, ContainerInput.PICKUP);
				check("back goes to the category", slotName(a, 0).equals("iron gear"));
				a.closeContainer();
				java.nio.file.Files.writeString(file, "{}");
				shop.save(shop.config());
				String saved = java.nio.file.Files.readString(file);
				check("save folds untouched group", saved.contains("\"group\": \"iron gear\"") && saved.split("minecraft:iron_pickaxe", -1).length == 2 && !saved.contains("fromGroup"));
				shop.load();
				check("folded file reloads to the same three items", shop.config().categories.get(0).items.size() == 3);
				java.nio.file.Files.writeString(file, originalText);
				shop.load();
			} catch (java.io.IOException ex) {
				throw new IllegalStateException(ex);
			} finally {
				setShopConfig(shop, original);
				a.getInventory().clearContent();
				for (int i = 0; i < savedInv.size(); i++) {
					a.getInventory().setItem(i, savedInv.get(i));
				}
				console("eco set itest_a " + balBefore);
			}
		});
		stages.put(64, () -> {
			// duplicate-item pricing and the gui sell failure paths. two entries
			// for the same item at different sell prices must pay the price of
			// the entry that was clicked, not the first match in the config; and
			// every aborted sale must return the stack to the cursor with the
			// balance untouched
			ShopService shop = EasyEconomyMod.shop();
			EconomyService eco = EasyEconomyMod.economy();
			var savedInv = new ArrayList<ItemStack>();
			for (int i = 0; i < a.getInventory().getContainerSize(); i++) {
				savedInv.add(a.getInventory().getItem(i).copy());
			}
			a.getInventory().clearContent();
			dev.easyeconomy.shop.ShopConfig original = shop.config();
			dev.easyeconomy.shop.ShopConfig dup = new dev.easyeconomy.shop.ShopConfig();
			dev.easyeconomy.shop.ShopConfig.Category cat = new dev.easyeconomy.shop.ShopConfig.Category();
			cat.name = "dup";
			cat.icon = "minecraft:diamond";
			dev.easyeconomy.shop.ShopConfig.Entry cheap = new dev.easyeconomy.shop.ShopConfig.Entry();
			cheap.item = "minecraft:diamond";
			cheap.sellPrice = 40;
			dev.easyeconomy.shop.ShopConfig.Entry dear = new dev.easyeconomy.shop.ShopConfig.Entry();
			dear.item = "minecraft:diamond";
			dear.sellPrice = 90;
			// an armor entry, so the shift-sell scan can be proven to leave worn
			// armor alone
			dev.easyeconomy.shop.ShopConfig.Entry armor = new dev.easyeconomy.shop.ShopConfig.Entry();
			armor.item = "minecraft:diamond_chestplate";
			armor.sellPrice = 50;
			dev.easyeconomy.shop.ShopConfig.Entry stoneBuy = new dev.easyeconomy.shop.ShopConfig.Entry();
			stoneBuy.item = "minecraft:stone";
			stoneBuy.buyPrice = 5;
			cat.items.add(cheap);
			cat.items.add(dear);
			cat.items.add(armor);
			cat.items.add(stoneBuy);
			dev.easyeconomy.shop.ShopConfig.Entry hugeBuy = new dev.easyeconomy.shop.ShopConfig.Entry();
			hugeBuy.item = "minecraft:dirt";
			hugeBuy.buyPrice = 6_000_000_000_000_000_000L;
			dev.easyeconomy.shop.ShopConfig.Entry hugeSell = new dev.easyeconomy.shop.ShopConfig.Entry();
			hugeSell.item = "minecraft:emerald";
			hugeSell.sellPrice = 6_000_000_000_000_000_000L;
			cat.items.add(hugeBuy);
			cat.items.add(hugeSell);
			dup.categories.add(cat);
			setShopConfig(shop, dup);
			try {
				console("eco set itest_a 100");
				ShopGui.openRoot(a, shop, eco);
				click(a, 0, ContainerInput.PICKUP); // the dup category
				var gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
				int chest = gui.getContainer().getContainerSize();
				a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a); // hotbar 0 -> cursor
				gui.clicked(1, 0, ContainerInput.PICKUP, a); // the 90-price entry
				check("clicked entry price paid, not first match", bal(a) == 100 + 7 * 90);
				check("dup sell clears cursor", a.containerMenu.getCarried().isEmpty());
				// a successful sale reopens the menu; re-acquire it before clicking
				gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
				chest = gui.getContainer().getContainerSize();

				// over max balance: the sale is refused and the stack returns
				console("eco set itest_a " + eco.core().maxBalance());
				a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				gui.clicked(0, 0, ContainerInput.PICKUP, a); // the 40-price entry
				check("over max sale refused", bal(a) == eco.core().maxBalance());
				check("over max returns the stack",
						a.containerMenu.getCarried().is(Items.DIAMOND) && a.containerMenu.getCarried().getCount() == 7);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a); // cursor -> hotbar 0
				a.getInventory().clearContent();

				// the first save fails: nothing is sold and the stack returns
				console("eco set itest_a 100");
				a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				PlayerSaves.scriptForTesting(PlayerSaves.TestFault.SKIP_AND_UNVERIFIED);
				gui.clicked(0, 0, ContainerInput.PICKUP, a);
				check("save failure sells nothing", bal(a) == 100);
				check("save failure returns the stack",
						a.containerMenu.getCarried().is(Items.DIAMOND) && a.containerMenu.getCarried().getCount() == 7);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				a.getInventory().clearContent();

				// the balance save fails after the payout: the credit unwinds and
				// the stack returns, so a failed save never keeps both. player
				// data saves go to a different directory and stay writable
				try {
					var dirPerms = Files.getPosixFilePermissions(eco.dataDir());
					try {
						a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
						gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
						Files.setPosixFilePermissions(eco.dataDir(),
								java.nio.file.attribute.PosixFilePermissions.fromString("r-xr-xr-x"));
						gui.clicked(0, 0, ContainerInput.PICKUP, a);
					} finally {
						Files.setPosixFilePermissions(eco.dataDir(), dirPerms);
					}
				} catch (java.io.IOException e) {
					throw new IllegalStateException("gui sell failure-path stage failed", e);
				}
				check("balance save failure unwinds the payout", bal(a) == 100);
				check("balance save failure returns the stack",
						a.containerMenu.getCarried().is(Items.DIAMOND) && a.containerMenu.getCarried().getCount() == 7);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				a.getInventory().clearContent();

				// shift-sell never touches armor or offhand slots: carry one
				// chestplate while wearing another, and only the carried one sells
				console("eco set itest_a 100");
				a.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST,
						new ItemStack(Items.DIAMOND_CHESTPLATE));
				a.getInventory().setItem(0, new ItemStack(Items.DIAMOND_CHESTPLATE, 1));
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a); // hotbar 0 -> cursor
				gui.clicked(2, 0, ContainerInput.QUICK_MOVE, a); // shift-click the chestplate entry
				check("shift sell pays only for the carried armor", bal(a) == 100 + 50);
				check("shift sell leaves worn armor alone",
						a.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE));
				a.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, ItemStack.EMPTY);
				// a successful sale reopens the menu; re-acquire it before clicking
				gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
				chest = gui.getContainer().getContainerSize();

				// renamed or enchanted stacks are never swept up at the plain price
				console("eco set itest_a 100");
				a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
				var keepsake = new ItemStack(Items.DIAMOND, 3);
				keepsake.set(DataComponents.CUSTOM_NAME, Component.literal("Keepsake"));
				a.getInventory().setItem(9, keepsake);
				var shiny = new ItemStack(Items.DIAMOND, 2);
				shiny.enchant(server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
						.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING), 1);
				a.getInventory().setItem(10, shiny);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				gui.clicked(1, 0, ContainerInput.QUICK_MOVE, a); // shift-click the 90 entry
				check("shift sell skips renamed and enchanted stacks", bal(a) == 100 + 7 * 90);
				check("renamed stack untouched",
						a.getInventory().getItem(9).is(Items.DIAMOND) && a.getInventory().getItem(9).getCount() == 3
								&& a.getInventory().getItem(9).has(DataComponents.CUSTOM_NAME));
				check("enchanted stack untouched",
						a.getInventory().getItem(10).is(Items.DIAMOND) && a.getInventory().getItem(10).getCount() == 2
								&& !a.getInventory().getItem(10).getEnchantments().isEmpty());
				a.getInventory().clearContent();
				// a successful sale reopens the menu; re-acquire it before clicking
				gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
				chest = gui.getContainer().getContainerSize();

				// a multi-stack sale refused for max balance returns everything
				console("eco set itest_a " + eco.core().maxBalance());
				a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
				a.getInventory().setItem(9, new ItemStack(Items.DIAMOND, 5));
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				gui.clicked(1, 0, ContainerInput.QUICK_MOVE, a);
				check("multi-stack over max refused", bal(a) == eco.core().maxBalance());
				check("multi-stack over max returns the cursor stack",
						a.containerMenu.getCarried().is(Items.DIAMOND) && a.containerMenu.getCarried().getCount() == 7);
				check("multi-stack over max returns the inventory stack",
						a.getInventory().getItem(9).is(Items.DIAMOND) && a.getInventory().getItem(9).getCount() == 5);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				a.getInventory().clearContent();

				// a multi-stack balance save failure unwinds and returns everything
				console("eco set itest_a 100");
				try {
					var dirPerms = Files.getPosixFilePermissions(eco.dataDir());
					try {
						a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
						a.getInventory().setItem(9, new ItemStack(Items.DIAMOND, 5));
						gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
						Files.setPosixFilePermissions(eco.dataDir(),
								java.nio.file.attribute.PosixFilePermissions.fromString("r-xr-xr-x"));
						gui.clicked(1, 0, ContainerInput.QUICK_MOVE, a);
					} finally {
						Files.setPosixFilePermissions(eco.dataDir(), dirPerms);
					}
				} catch (java.io.IOException e) {
					throw new IllegalStateException("gui sell failure-path stage failed", e);
				}
				check("multi-stack balance save failure unwinds the payout", bal(a) == 100);
				check("multi-stack balance save failure returns the cursor stack",
						a.containerMenu.getCarried().is(Items.DIAMOND) && a.containerMenu.getCarried().getCount() == 7);
				check("multi-stack balance save failure returns the inventory stack to its slot",
						a.getInventory().getItem(9).is(Items.DIAMOND) && a.getInventory().getItem(9).getCount() == 5);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				a.getInventory().clearContent();

				// shift-click sells the carried stack and every matching inventory
				// stack, all at the clicked entry's price
				console("eco set itest_a 100");
				a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
				a.getInventory().setItem(9, new ItemStack(Items.DIAMOND, 5));
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a); // hotbar 0 -> cursor
				gui.clicked(1, 0, ContainerInput.QUICK_MOVE, a); // shift-click the 90 entry
				check("shift sell pays for every matching stack", bal(a) == 100 + 12 * 90);
				check("shift sell clears the cursor", a.containerMenu.getCarried().isEmpty());
				check("shift sell empties matching inventory stacks", countItem(a, Items.DIAMOND) == 0);
				// a successful sale reopens the menu; re-acquire it before clicking
				gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
				chest = gui.getContainer().getContainerSize();

				// an aborted shift sell returns every stack to its own slot
				console("eco set itest_a 100");
				a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
				a.getInventory().setItem(9, new ItemStack(Items.DIAMOND, 5));
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				PlayerSaves.scriptForTesting(PlayerSaves.TestFault.SKIP_AND_UNVERIFIED);
				gui.clicked(1, 0, ContainerInput.QUICK_MOVE, a);
				check("aborted shift sell sells nothing", bal(a) == 100);
				check("aborted shift sell returns the cursor stack",
						a.containerMenu.getCarried().is(Items.DIAMOND) && a.containerMenu.getCarried().getCount() == 7);
				check("aborted shift sell returns the inventory stack to its slot",
						a.getInventory().getItem(9).is(Items.DIAMOND) && a.getInventory().getItem(9).getCount() == 5);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a); // settle the cursor
				a.getInventory().clearContent();

				// damaged stacks are refused on the carried path: nothing is sold
				// and the stack never leaves the cursor. chestplate max damage 528
				console("eco set itest_a 100");
				var worn1 = new ItemStack(Items.DIAMOND_CHESTPLATE);
				worn1.setDamageValue(400); // about 24% durability left
				a.getInventory().setItem(0, worn1);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a); // hotbar 0 -> cursor
				gui.clicked(2, 0, ContainerInput.PICKUP, a); // carried click, chestplate entry
				check("carried damaged stack refused", bal(a) == 100);
				check("carried damaged stack stays on the cursor",
						a.containerMenu.getCarried().is(Items.DIAMOND_CHESTPLATE)
								&& a.containerMenu.getCarried().getDamageValue() == 400);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a); // settle the cursor
				a.getInventory().clearContent();

				// the sweep skips damaged stacks like renamed or enchanted ones
				console("eco set itest_a 100");
				a.getInventory().setItem(0, new ItemStack(Items.DIAMOND_CHESTPLATE, 1));
				var worn3 = new ItemStack(Items.DIAMOND_CHESTPLATE);
				worn3.setDamageValue(500); // about 5% left
				a.getInventory().setItem(9, worn3);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				gui.clicked(2, 0, ContainerInput.QUICK_MOVE, a); // shift-click the chestplate entry
				check("sweep sells only the undamaged stack", bal(a) == 100 + 50);
				check("sweep leaves the damaged stack untouched",
						a.getInventory().getItem(9).is(Items.DIAMOND_CHESTPLATE)
								&& a.getInventory().getItem(9).getDamageValue() == 500);
				a.getInventory().clearContent();
				// a successful sale reopens the menu; re-acquire it before clicking
				gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
				chest = gui.getContainer().getContainerSize();

				// /sell refuses a damaged held stack the same way
				console("eco set itest_a 100");
				var worn4 = new ItemStack(Items.DIAMOND_CHESTPLATE);
				worn4.setDamageValue(400);
				a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, worn4);
				as(a, "sell");
				check("/sell refuses a damaged held stack", bal(a) == 100);
				check("/sell returns the damaged stack", countItem(a, Items.DIAMOND_CHESTPLATE) == 1);
				a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
				a.getInventory().clearContent();

				// damage-zero controls: a damageable item that is not actually
				// damaged (damage component at 0) still sells on every path
				console("eco set itest_a 100");
				var fresh1 = new ItemStack(Items.DIAMOND_CHESTPLATE);
				fresh1.setDamageValue(0);
				a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, fresh1);
				as(a, "sell");
				check("damage-zero control sells via /sell", bal(a) == 100 + 50);
				a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
				a.getInventory().clearContent();

				console("eco set itest_a 100");
				var fresh2 = new ItemStack(Items.DIAMOND_CHESTPLATE);
				fresh2.setDamageValue(0);
				a.getInventory().setItem(0, fresh2);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a); // hotbar 0 -> cursor
				gui.clicked(2, 0, ContainerInput.PICKUP, a); // carried click, chestplate entry
				check("damage-zero control sells via carried click", bal(a) == 100 + 50);
				a.getInventory().clearContent();
				// a successful sale reopens the menu; re-acquire it before clicking
				gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
				chest = gui.getContainer().getContainerSize();

				// the /sell damaged refusal must return the stack with its damage
				// value and every other component intact
				console("eco set itest_a 100");
				var keepsake2 = new ItemStack(Items.DIAMOND_CHESTPLATE);
				keepsake2.setDamageValue(400);
				keepsake2.set(DataComponents.CUSTOM_NAME, Component.literal("Keepsake"));
				keepsake2.enchant(server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
						.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING), 1);
				a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, keepsake2);
				as(a, "sell");
				check("/sell refusal keeps the damaged stack refused", bal(a) == 100);
				net.minecraft.world.item.ItemStack returned4 = ItemStack.EMPTY;
				for (int i = 0; i < a.getInventory().getContainerSize(); i++) {
					if (a.getInventory().getItem(i).is(Items.DIAMOND_CHESTPLATE)) {
						returned4 = a.getInventory().getItem(i);
						break;
					}
				}
				check("/sell refusal preserves the damage value", returned4.getDamageValue() == 400);
				check("/sell refusal returns the exact custom name",
						Component.literal("Keepsake").equals(returned4.get(DataComponents.CUSTOM_NAME)));
				check("/sell refusal returns exactly unbreaking I",
						returned4.getEnchantments().size() == 1 && returned4.getEnchantments()
								.getLevel(server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
										.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING)) == 1);

				// undamaged but modified stacks are refused by /sell hand, like the menus
				a.getInventory().clearContent();
				console("eco set itest_a 100");
				var named = new ItemStack(Items.DIAMOND_CHESTPLATE);
				named.set(DataComponents.CUSTOM_NAME, Component.literal("Keepsake"));
				var enchanted = new ItemStack(Items.DIAMOND_CHESTPLATE);
				enchanted.enchant(server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
						.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING), 1);
				for (ItemStack special : new ItemStack[] {named, enchanted}) {
					a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, special.copy());
					long before = bal(a);
					as(a, "sell hand");
					check("/sell hand refuses modified item: " + special.getHoverName().getString() + " enchanted=" + special.isEnchanted(),
							bal(a) == before && ItemStack.matches(a.getMainHandItem(), special));
				}
				a.getInventory().clearContent();
				check("/sell refusal returns every component intact",
						ItemStack.isSameItemSameComponents(keepsake2, returned4));
				a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);
				a.getInventory().clearContent();

				// the sweep combines counts into one stack; several non-stackable
				// matches push the combined count past the max stack size. payout
				// and slot cleanup must still be right
				console("eco set itest_a 100");
				a.getInventory().setItem(0, new ItemStack(Items.DIAMOND_CHESTPLATE, 1));
				a.getInventory().setItem(9, new ItemStack(Items.DIAMOND_CHESTPLATE, 1));
				a.getInventory().setItem(10, new ItemStack(Items.DIAMOND_CHESTPLATE, 1));
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				gui.clicked(2, 0, ContainerInput.QUICK_MOVE, a); // shift-click the chestplate entry
				check("sweep sells multiple non-stackables at once", bal(a) == 100 + 3 * 50);
				check("non-stackable sweep empties every taken slot",
						countItem(a, Items.DIAMOND_CHESTPLATE) == 0 && a.containerMenu.getCarried().isEmpty());
				a.getInventory().clearContent();

				// price math overflow. price * count that overflows a long
				// must refuse cleanly: no charge, no delivery, sale stack returned
				console("eco set itest_a 100");
				ShopGui.openRoot(a, shop, eco);
				click(a, 0, ContainerInput.PICKUP);
				var ovGui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
				int ovChest = ovGui.getContainer().getContainerSize();
				ovGui.clicked(4, 0, ContainerInput.QUICK_MOVE, a); // shift-buy 16 dirt at 6e18
				check("overflowing buy charges nothing", bal(a) == 100);
				check("overflowing buy delivers nothing", countItem(a, Items.DIRT) == 0);
				a.getInventory().setItem(0, new ItemStack(Items.EMERALD, 7));
				ovGui.clicked(ovChest + 27, 0, ContainerInput.PICKUP, a); // emeralds -> cursor
				ovGui.clicked(5, 0, ContainerInput.PICKUP, a); // sell 7 at 6e18
				check("overflowing sale pays nothing", bal(a) == 100);
				check("overflowing sale returns the stack",
						a.containerMenu.getCarried().is(Items.EMERALD) && a.containerMenu.getCarried().getCount() == 7);
				ovGui.clicked(ovChest + 27, 0, ContainerInput.PICKUP, a); // cursor -> hotbar
				a.closeContainer();
				a.getInventory().clearContent();

				// a successful buy reopens the menu; vanilla settlement moves a
				// stack carried on the cursor back into the inventory, so nothing
				// is lost (see README, known limits)
				console("eco set itest_a 100");
				ShopGui.openRoot(a, shop, eco);
				click(a, 0, ContainerInput.PICKUP); // the dup category
				gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
				chest = gui.getContainer().getContainerSize();
				a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a); // diamonds -> cursor
				gui.clicked(3, 0, ContainerInput.PICKUP, a); // buy 1 stone while carrying
				check("buy with a carried stack pays", bal(a) == 100 - 5);
				check("buy with a carried stack delivers", countItem(a, Items.STONE) == 1);
				check("buy reopen settles the carried stack into the inventory",
						a.containerMenu.getCarried().isEmpty() && countItem(a, Items.DIAMOND) == 7);
				a.closeContainer();
				a.getInventory().clearContent();

				// reopen race: an outside balance change must never reopen the
				// menu from under a carried stack or a click in flight, and once
				// the debounce lapses the refresh must still land
				console("eco set itest_a 100");
				ShopGui.openRoot(a, shop, eco);
				click(a, 0, ContainerInput.PICKUP);
				var raceGui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
				int raceChest = raceGui.getContainer().getContainerSize();
				a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
				raceGui.clicked(raceChest + 27, 0, ContainerInput.PICKUP, a); // diamonds -> cursor
				console("eco give itest_a 50"); // an outside balance change
				dev.easyeconomy.gui.MenuGui.tickRefresh(eco);
				check("carried stack blocks the refresh reopen",
						a.containerMenu == raceGui && a.containerMenu.getCarried().is(Items.DIAMOND)
								&& a.containerMenu.getCarried().getCount() == 7);
				// same guard, but with the click debounce expired, so neither
				// guard can mask the other (mutation-isolation row)
				for (int i = 0; i < 12; i++) {
					dev.easyeconomy.gui.MenuGui.tickRefresh(eco);
				}
				check("carried stack blocks the refresh reopen after the debounce lapses",
						a.containerMenu == raceGui && a.containerMenu.getCarried().is(Items.DIAMOND)
								&& a.containerMenu.getCarried().getCount() == 7);
				raceGui.clicked(raceChest + 27, 0, ContainerInput.PICKUP, a); // diamonds back
				dev.easyeconomy.gui.MenuGui.tickRefresh(eco);
				check("a fresh click debounces the refresh reopen", a.containerMenu == raceGui);
				for (int i = 0; i < 12; i++) {
					dev.easyeconomy.gui.MenuGui.tickRefresh(eco);
				}
				check("refresh reopens once the debounce lapses", a.containerMenu != raceGui);
				check("refresh reopen keeps items and balance",
						countItem(a, Items.DIAMOND) == 7 && a.containerMenu.getCarried().isEmpty() && bal(a) == 150);
				a.closeContainer();
				a.getInventory().clearContent();

				// two rapid buys on the same entry, across the reopen between
				// them, each charge once and deliver once
				console("eco set itest_a 100");
				ShopGui.openRoot(a, shop, eco);
				click(a, 0, ContainerInput.PICKUP);
				((net.minecraft.world.inventory.ChestMenu) a.containerMenu).clicked(3, 0, ContainerInput.PICKUP, a);
				((net.minecraft.world.inventory.ChestMenu) a.containerMenu).clicked(3, 0, ContainerInput.PICKUP, a);
				check("two rapid buys each pay once", bal(a) == 90);
				check("two rapid buys deliver twice", countItem(a, Items.STONE) == 2);
				a.closeContainer();
				a.getInventory().clearContent();

				// menu titles under pack variants: what the client is actually
				// sent with the theme off, the theme on, and an over-long unicode
				// category name
				java.util.function.Supplier<net.minecraft.network.protocol.game.ClientboundOpenScreenPacket> lastOpen =
						() -> {
							net.minecraft.network.protocol.game.ClientboundOpenScreenPacket found = null;
							for (net.minecraft.network.protocol.Packet<?> pkt : dev.easyeconomy.selftest.FakeConnection.SENT) {
								if (pkt instanceof net.minecraft.network.protocol.game.ClientboundOpenScreenPacket p) {
									found = p;
								}
							}
							return found;
						};
				var eeCfg = dev.easyeconomy.config.ConfigManager.get();
				try {
					eeCfg.guiTheme = false;
					eeCfg.guiTitleBadge = false;
					ShopGui.openRoot(a, shop, eco);
					var plainTitle = lastOpen.get().getTitle();
					check("theme off sends a plain title without pack glyphs",
							plainTitle.getString().codePoints().noneMatch(cp -> cp >= 0xE010 && cp <= 0xE021));
					a.closeContainer();

					// the themed chest skin is only drawn for a player whose client loaded our pack
					dev.easyeconomy.gui.world.WorldPack.response(server, a.connection,
							((dev.easyeconomy.gui.world.WorldPack.ConnectionView) a.connection).easyeconomy$connection(),
							new net.minecraft.network.protocol.common.ServerboundResourcePackPacket(
									dev.easyeconomy.pack.AutoPack.current().id(),
									net.minecraft.network.protocol.common.ServerboundResourcePackPacket.Action.SUCCESSFULLY_LOADED));
					eeCfg.guiTheme = true;
					ShopGui.openRoot(a, shop, eco);
					var themedTitle = lastOpen.get().getTitle();
					String themed = themedTitle.getString();
					check("theme on frames the title with pack glyphs",
							themed.startsWith("\uE020") && themed.charAt(2) == '\uE021' && themed.substring(3).startsWith("Shop"));
					var sibs = themedTitle.getSiblings();
					check("themed title splits into frame and text runs", sibs.size() == 1);
					var frameFont = themedTitle.getStyle().getFont();
					check("frame run uses the pack font",
							frameFont instanceof net.minecraft.network.chat.FontDescription.Resource r
									&& r.id().equals(net.minecraft.resources.Identifier.fromNamespaceAndPath("easyeconomy", "gui")));
					var textStyle = sibs.get(0).getStyle();
					check("text run is white and bold on the dark skin",
							textStyle.isBold() && textStyle.getColor() != null && textStyle.getColor().getValue() == 0xF5F5F5);

					// an over-long unicode category name, with an emoji to prove
					// surrogate pairs survive truncation
					dev.easyeconomy.shop.ShopConfig.Category longCat = new dev.easyeconomy.shop.ShopConfig.Category();
					longCat.name = "Kategorie-mit-sehr-langem-Namen-\u6e80\u305f\u3055\u308c\u305f\u30ab\u30c6\u30b4\u30ea\u30fc-\u0440\u0430\u0437\u0434\u0435\u043b-\uD83D\uDC8E-tail";
					longCat.icon = "minecraft:stone";
					dev.easyeconomy.shop.ShopConfig.Entry only = new dev.easyeconomy.shop.ShopConfig.Entry();
					only.item = "minecraft:stone";
					only.buyPrice = 5;
					longCat.items.add(only);
					dup.categories.add(longCat);
					ShopGui.openRoot(a, shop, eco);
					click(a, 1, ContainerInput.PICKUP); // the long-name category
					String fitted = lastOpen.get().getTitle().getSiblings().get(0).getString();
					check("an over-long unicode name is ellipsized into the budget",
							fitted.contains("\u2026") && dev.easyeconomy.gui.TitleFit.width(fitted) <= dev.easyeconomy.gui.TitleFit.TITLE_BUDGET_PX);
					boolean pairsIntact = true;
					for (int i = 0; i < fitted.length(); i++) {
						char ch = fitted.charAt(i);
						if (Character.isHighSurrogate(ch) && (i + 1 >= fitted.length() || !Character.isLowSurrogate(fitted.charAt(i + 1)))) {
							pairsIntact = false;
						}
					}
					check("truncation never splits a surrogate pair", pairsIntact);
					a.closeContainer();
				} finally {
					dev.easyeconomy.config.ConfigManager.load(); // restore guiTheme
				}
			} finally {
				PlayerSaves.clearTestScript();
				setShopConfig(shop, original);
				a.closeContainer();
				a.getInventory().clearContent();
				for (int i = 0; i < savedInv.size(); i++) {
					a.getInventory().setItem(i, savedInv.get(i));
				}
				// stage 80 expects the balance stage 60 left behind (4978 + a sell)
				console("eco set itest_a 4978");
			}
		});
		stages.put(66, () -> {
			// A plain-paper sale must never sweep tagged paper currency into
			// its count. Exercise the real chest click and both carried paths.
			ShopService shop = EasyEconomyMod.shop();
			EconomyService eco = EasyEconomyMod.economy();
			var original = shop.config();
			var savedInv = new ArrayList<ItemStack>();
			for (int i = 0; i < a.getInventory().getContainerSize(); i++) savedInv.add(a.getInventory().getItem(i).copy());
			var cfg = new dev.easyeconomy.shop.ShopConfig();
			var cat = new dev.easyeconomy.shop.ShopConfig.Category();
			cat.name = "paper";
			cat.icon = "minecraft:paper";
			var entry = new dev.easyeconomy.shop.ShopConfig.Entry();
			entry.item = "minecraft:paper";
			entry.sellPrice = 2;
			cat.items.add(entry);
			cfg.categories.add(cat);
			setShopConfig(shop, cfg);
			try {
				a.getInventory().clearContent();
				console("eco set itest_a 100");
				ItemStack coins = dev.easyeconomy.currency.CurrencyItems.coin(5, 3);
				check("paper currency fixture is genuine tagged paper", coins.is(Items.PAPER) && dev.easyeconomy.currency.CurrencyItems.isCurrency(coins));
				check("first-match sell refuses currency", shop.sell(a, coins).result() == ShopService.SellResult.IS_CURRENCY && bal(a) == 100);
				check("clicked-entry sell refuses currency", shop.sell(a, coins, entry).result() == ShopService.SellResult.IS_CURRENCY && bal(a) == 100);
				ShopGui.openRoot(a, shop, eco);
				click(a, 0, ContainerInput.PICKUP);
				var gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
				int chest = gui.getContainer().getContainerSize();
				for (ContainerInput bad : new ContainerInput[] {ContainerInput.PICKUP_ALL, ContainerInput.QUICK_CRAFT, ContainerInput.SWAP, ContainerInput.THROW, ContainerInput.CLONE}) {
					a.getInventory().setItem(0, new ItemStack(Items.PAPER, 4));
					gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
					gui.clicked(0, 0, bad, a);
					check("non-sale input leaves carried paper and balance: " + bad, bal(a) == 100 && a.containerMenu.getCarried().is(Items.PAPER) && a.containerMenu.getCarried().getCount() == 4);
					gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				}
				a.getInventory().setItem(0, new ItemStack(Items.PAPER, 4));
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				gui.clicked(0, 1, ContainerInput.PICKUP, a);
				check("right click does not sell carried paper", bal(a) == 100 && a.containerMenu.getCarried().getCount() == 4);
				gui.clicked(0, 1, ContainerInput.QUICK_MOVE, a);
				check("shift right click does not sell carried paper", bal(a) == 100 && a.containerMenu.getCarried().is(Items.PAPER) && a.containerMenu.getCarried().getCount() == 4);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				a.getInventory().setItem(0, coins.copy());
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				gui.clicked(0, 0, ContainerInput.PICKUP, a);
				check("carried coin click pays nothing and returns genuine coins", bal(a) == 100 && ItemStack.isSameItemSameComponents(a.containerMenu.getCarried(), coins) && a.containerMenu.getCarried().getCount() == 3);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				a.getInventory().setItem(0, ItemStack.EMPTY);
				a.getInventory().setItem(9, coins.copy());
				a.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, new ItemStack(Items.PAPER, 8));
				ItemStack named = new ItemStack(Items.PAPER, 2);
				named.set(DataComponents.CUSTOM_NAME, Component.literal("keep"));
				a.getInventory().setItem(11, named.copy());
				a.getInventory().setItem(10, new ItemStack(Items.PAPER, 6));
				a.getInventory().setItem(0, new ItemStack(Items.PAPER, 4));
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				gui.clicked(0, 0, ContainerInput.QUICK_MOVE, a);
				check("plain-paper shift sale pays for ten plain papers only", bal(a) == 120);
				ItemStack kept = a.getInventory().getItem(9);
				check("plain-paper shift sale leaves genuine currency in its original slot", ItemStack.isSameItemSameComponents(kept, coins) && kept.getCount() == 3);
				check("plain-paper shift sale consumes only the ordinary paper", a.getInventory().getItem(10).isEmpty() && a.containerMenu.getCarried().isEmpty());
				check("sweep leaves offhand paper untouched", a.getOffhandItem().is(Items.PAPER) && a.getOffhandItem().getCount() == 8);
				check("sweep leaves named paper untouched", ItemStack.isSameItemSameComponents(a.getInventory().getItem(11), named) && a.getInventory().getItem(11).getCount() == 2);
				// carried special-component items are refused as well.
				gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
				chest = gui.getContainer().getContainerSize();
				a.getInventory().setItem(0, named.copy());
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
				gui.clicked(0, 0, ContainerInput.PICKUP, a);
				check("carried named paper is not sold", bal(a) == 120 && ItemStack.isSameItemSameComponents(a.containerMenu.getCarried(), named) && a.containerMenu.getCarried().getCount() == 2);
				gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);

			} finally {
				setShopConfig(shop, original);
				a.closeContainer();
				a.getInventory().clearContent();
				for (int i = 0; i < savedInv.size(); i++) a.getInventory().setItem(i, savedInv.get(i));
				console("eco set itest_a 4978");
			}
		});
		stages.put(67, () -> {
			ShopService shop = EasyEconomyMod.shop();
			EconomyService eco = EasyEconomyMod.economy();
			var original = shop.config();
			var savedInv = new ArrayList<ItemStack>();
			for (int i = 0; i < a.getInventory().getContainerSize(); i++) savedInv.add(a.getInventory().getItem(i).copy());
			var cfg = new dev.easyeconomy.shop.ShopConfig();
			var cat = new dev.easyeconomy.shop.ShopConfig.Category();
			cat.name = "component safety";
			cat.icon = "minecraft:shulker_box";
			var boxEntry = new dev.easyeconomy.shop.ShopConfig.Entry();
			boxEntry.item = "minecraft:shulker_box";
			boxEntry.sellPrice = 2;
			var swordEntry = new dev.easyeconomy.shop.ShopConfig.Entry();
			swordEntry.item = "minecraft:diamond_sword";
			swordEntry.sellPrice = 2;
			cat.items.add(boxEntry);
			cat.items.add(swordEntry);
			cfg.categories.add(cat);
			setShopConfig(shop, cfg);
			try {
				a.getInventory().clearContent();
				console("eco set itest_a 100");
				ItemStack loaded = new ItemStack(Items.SHULKER_BOX);
				loaded.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents.fromItems(java.util.List.of(new ItemStack(Items.DIAMOND, 12))));
				ItemStack enchanted = new ItemStack(Items.DIAMOND_SWORD);
				enchanted.enchant(server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT).getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING), 1);
				ItemStack[] special = {loaded, enchanted};
				for (int slot = 0; slot < special.length; slot++) {
					ShopGui.openRoot(a, shop, eco);
					click(a, 0, ContainerInput.PICKUP);
					var gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
					int chest = gui.getContainer().getContainerSize();
					a.getInventory().setItem(0, special[slot].copy());
					gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
					gui.clicked(slot, 0, ContainerInput.PICKUP, a);
					check("carried extra components refuse sale: " + slot, bal(a) == 100 && ItemStack.isSameItemSameComponents(a.containerMenu.getCarried(), special[slot]));
					gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
					a.getInventory().setItem(0, new ItemStack(special[slot].getItem()));
					a.getInventory().setItem(9, special[slot].copy());
					gui.clicked(chest + 27, 0, ContainerInput.PICKUP, a);
					gui.clicked(slot, 0, ContainerInput.QUICK_MOVE, a);
					check("sweep sells plain control only: " + slot, bal(a) == 102 && ItemStack.isSameItemSameComponents(a.getInventory().getItem(9), special[slot]));
					a.closeContainer();
					a.getInventory().clearContent();
					console("eco set itest_a 100");
				}
			} finally {
				setShopConfig(shop, original);
				a.closeContainer();
				a.getInventory().clearContent();
				for (int i = 0; i < savedInv.size(); i++) a.getInventory().setItem(i, savedInv.get(i));
				console("eco set itest_a 4978");
			}
		});
		stages.put(68, () -> {
			// The actual fallback zip, not a source-text check: custom values
			// and rank-clamping must resolve through files inside this zip.
			try {
				var cfg = new dev.easyeconomy.config.EeConfig();
				cfg.denominations = java.util.List.of(1L, 5L, 25L, 100L, 200L, 300L, 400L, 500L, 600L);
				Path zip = Path.of("ee-selftest-custom-pack.zip").toAbsolutePath();
				dev.easyeconomy.pack.PackBuilder.build(zip, cfg);
				try (var z = new java.util.zip.ZipFile(zip.toFile())) {
					for (int i = 0; i < cfg.denominations.size(); i++) {
						long d = cfg.denominations.get(i);
						String model = dev.easyeconomy.currency.CurrencyMath.coinItemModelName(d, cfg.denominations);
						var def = z.getEntry("assets/easyeconomy/items/" + model + ".json");
						check("custom pack contains issued model for " + d, def != null);
						String body = new String(z.getInputStream(def).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
						var json = com.google.gson.JsonParser.parseString(body).getAsJsonObject();
						String target = json.getAsJsonObject("model").get("model").getAsString();
						check("custom pack model uses correct art rank for " + d, target.equals("easyeconomy:item/coin_tier" + Math.min(i, 7)));
						check("custom pack carries target art model for " + d, z.getEntry("assets/easyeconomy/models/item/coin_tier" + Math.min(i, 7) + ".json") != null);
					}
				}
				Files.delete(zip);
			} catch (Exception e) {
				throw new IllegalStateException("custom pack build failed", e);
			}
		});
		stages.put(70, () -> {
			// regression: the shop root reserves its last slot for the balance
			// readout. at 54 categories (a full 6-row page) the last slot must
			// still show "Balance" and clicking it must not open the 54th
			// category - label and click routing agree
			ShopService shop = EasyEconomyMod.shop();
			dev.easyeconomy.shop.ShopConfig big = new dev.easyeconomy.shop.ShopConfig();
			for (int i = 0; i < 54; i++) {
				dev.easyeconomy.shop.ShopConfig.Category cat = new dev.easyeconomy.shop.ShopConfig.Category();
				cat.name = "cat" + i;
				dev.easyeconomy.shop.ShopConfig.Entry entry = new dev.easyeconomy.shop.ShopConfig.Entry();
				entry.item = "minecraft:stone";
				entry.buyPrice = 1;
				cat.items.add(entry);
				big.categories.add(cat);
			}
			dev.easyeconomy.shop.ShopConfig original = shop.config();
			setShopConfig(shop, big);
			try {
				ShopGui.openRoot(a, shop, EasyEconomyMod.economy());
				int last = a.containerMenu.slots.size() - 36 - 1;
				check("54-category root fills a 6-row page", last == 53);
				check("balance slot shows the balance readout", slotName(a, last).equals("Balance"));
				click(a, last, ContainerInput.PICKUP);
				check("balance click stays on the root menu",
						a.containerMenu.slots.size() - 36 == 54 && slotName(a, last).equals("Balance"));
				click(a, 0, ContainerInput.PICKUP);
				// the views are both 6-row chests now, so the category view is
				// told from the root by its back button in the last slot
				check("category slot still opens its category",
						a.containerMenu.slots.size() - 36 == 54
								&& slotName(a, a.containerMenu.slots.size() - 36 - 1).equals("Back"));
			} finally {
				setShopConfig(shop, original);
				a.closeContainer();
			}
		});
		stages.put(80, () -> {
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND, 3));
			as(a, "sell");
			check("sell pays out", bal(a) == 5098);
			check("sell clears hand", a.getMainHandItem().isEmpty());
		});
		stages.put(90, () -> {
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 16));
			as(a, "ps sell 25");
			check("listing created", EasyEconomyMod.playerShop().all().size() == 1);
			check("listing escrowed hand", a.getMainHandItem().isEmpty());
			PlayerShopGui.open(b, EasyEconomyMod.playerShop(), EasyEconomyMod.economy());
			click(b, 0, ContainerInput.PICKUP); // buy the listing
			check("buyer charged", bal(b) == 65);
			check("seller paid", bal(a) == 5123);
			check("buyer received item", countItem(b, Items.STONE) == 16);
			check("listing consumed", EasyEconomyMod.playerShop().all().isEmpty());
		});
		stages.put(100, () -> {
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 8));
			as(a, "ps sell 10");
			check("second listing created", EasyEconomyMod.playerShop().all().size() == 1);
			PlayerShopGui.open(a, EasyEconomyMod.playerShop(), EasyEconomyMod.economy());
			click(a, 49, ContainerInput.PICKUP); // toggle to my listings
			click(a, 0, ContainerInput.PICKUP); // cancel it
			check("cancel returns listing", EasyEconomyMod.playerShop().all().isEmpty());
			check("cancel returns item", countItem(a, Items.STONE) == 8 + 64);
		});
		stages.put(105, () -> {
			// stale player-shop views. a view keeps a snapshot of the
			// listings; a click after the list shifted must act on the listing
			// the viewer saw (by id), never on whatever slid into the slot
			var ps = EasyEconomyMod.playerShop();
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 4));
			as(a, "ps sell 7");
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 5));
			as(a, "ps sell 9");
			check("two listings created", ps.all().size() == 2);
			java.util.UUID firstId = ps.all().get(0).id;
			java.util.UUID secondId = ps.all().get(1).id;
			long bBefore = bal(b);
			int bStone = countItem(b, Items.STONE);
			PlayerShopGui.open(b, ps, EasyEconomyMod.economy());
			var staleView = (net.minecraft.world.inventory.ChestMenu) b.containerMenu;
			check("cancelled-from-under listing is removed", ps.cancel(a, firstId));
			staleView.clicked(0, 0, ContainerInput.PICKUP, b); // stale slot 0 = first listing
			check("stale buy of a gone listing charges nothing", bal(b) == bBefore);
			check("stale buy delivers nothing", countItem(b, Items.STONE) == bStone);
			check("the listing that slid into slot 0 is untouched",
					ps.all().size() == 1 && ps.all().get(0).id.equals(secondId));
			// stale double cancel: the old my-listings view clicked again
			PlayerShopGui.open(a, ps, EasyEconomyMod.economy());
			click(a, 49, ContainerInput.PICKUP); // my listings
			var mineView = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
			int aStone = countItem(a, Items.STONE);
			mineView.clicked(0, 0, ContainerInput.PICKUP, a); // cancel it
			mineView.clicked(0, 0, ContainerInput.PICKUP, a); // stale second click on the same menu
			check("double cancel returns the item exactly once", countItem(a, Items.STONE) == aStone + 5);
			check("no listings left", ps.all().isEmpty());
			a.closeContainer();
			b.closeContainer();
		});
		stages.put(106, () -> {
			// a damaged, renamed, enchanted stack survives list -> buy
			// through the escrow json round trip with every component intact
			var ps = EasyEconomyMod.playerShop();
			var orig = new ItemStack(Items.DIAMOND_CHESTPLATE);
			orig.setDamageValue(321);
			orig.set(DataComponents.CUSTOM_NAME, Component.literal("Heirloom"));
			orig.enchant(server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
					.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.UNBREAKING), 2);
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, orig.copy());
			as(a, "ps sell 5");
			check("damaged renamed stack lists", ps.all().size() == 1 && a.getMainHandItem().isEmpty());
			long aBefore = bal(a);
			long bBefore = bal(b);
			PlayerShopGui.open(b, ps, EasyEconomyMod.economy());
			click(b, 0, ContainerInput.PICKUP);
			ItemStack got = ItemStack.EMPTY;
			for (int i = 0; i < b.getInventory().getContainerSize(); i++) {
				if (b.getInventory().getItem(i).is(Items.DIAMOND_CHESTPLATE)) {
					got = b.getInventory().getItem(i);
				}
			}
			check("buyer charged and seller paid", bal(b) == bBefore - 5 && bal(a) == aBefore + 5);
			check("delivered stack equals the listed one, every component", ItemStack.isSameItemSameComponents(orig, got));
			check("delivered damage value kept", got.getDamageValue() == 321);
			got.setCount(0);
			console("eco set itest_b " + bBefore);
			console("eco set itest_a " + aBefore);
			b.closeContainer();
		});
		stages.put(107, () -> {
			// gui listing happy path: hold an item, dial a price, confirm. The
			// listing goes through the same journaled escrow as /ps sell.
			var ps = EasyEconomyMod.playerShop();
			EconomyService eco = EasyEconomyMod.economy();
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.EMERALD, 12));
			PlayerShopGui.open(a, ps, eco);
			check("sell button present", slotName(a, 50).equals("List an Item"));
			click(a, 50, ContainerInput.PICKUP); // List an Item
			check("sell gui is a 4-row chest", a.containerMenu.slots.size() - 36 == 36);
			check("sell gui shows the held stack",
					a.containerMenu.slots.get(4).getItem().is(Items.EMERALD)
							&& a.containerMenu.slots.get(4).getItem().getCount() == 12);
			check("price starts at 1", slotName(a, 13).equals("Price: " + eco.format(1)));
			click(a, 15, ContainerInput.PICKUP); // +10
			click(a, 15, ContainerInput.PICKUP); // +10
			click(a, 14, ContainerInput.PICKUP); // +1
			click(a, 14, ContainerInput.PICKUP); // +1 -> 23
			check("steppers dialed the price", slotName(a, 13).equals("Price: " + eco.format(23)));
			check("confirm names the price", slotName(a, 32).equals("List for " + eco.format(23)));
			click(a, 32, ContainerInput.PICKUP); // confirm
			check("gui listing created", ps.all().size() == 1);
			check("gui listing price", ps.all().get(0).price == 23);
			check("gui listing escrowed the hand", a.getMainHandItem().isEmpty());
			check("confirm lands on my listings", slotName(a, 49).equals("Back to All Listings"));
			click(a, 0, ContainerInput.PICKUP); // cancel it from my listings
			check("gui listing cancelled", ps.all().isEmpty());
			check("gui listed item returned", countItem(a, Items.EMERALD) == 12);
			a.closeContainer();
			// back returns to the view the seller came from without listing
			PlayerShopGui.open(a, ps, eco);
			click(a, 49, ContainerInput.PICKUP); // my listings
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.EMERALD, 12));
			click(a, 50, ContainerInput.PICKUP);
			click(a, 30, ContainerInput.PICKUP); // back
			check("back returns to my listings", slotName(a, 49).equals("Back to All Listings"));
			check("back listed nothing", ps.all().isEmpty());
			check("back kept the held item", a.getMainHandItem().is(Items.EMERALD));
			a.closeContainer();
			// clean up the emeralds
			for (int i = 0; i < a.getInventory().getContainerSize(); i++) {
				if (a.getInventory().getItem(i).is(Items.EMERALD)) {
					a.getInventory().setItem(i, ItemStack.EMPTY);
				}
			}
		});
		stages.put(108, () -> {
			// gui listing guards: price saturation, hand-change repaint, empty
			// hand, currency refusal
			var ps = EasyEconomyMod.playerShop();
			EconomyService eco = EasyEconomyMod.economy();
			long max = eco.core().maxBalance();

			// the steppers saturate: never below 1, never above max balance
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_INGOT, 5));
			PlayerShopGui.open(a, ps, eco);
			click(a, 50, ContainerInput.PICKUP);
			click(a, 18, ContainerInput.PICKUP); // -1M from 1
			check("price floors at 1", slotName(a, 13).equals("Price: " + eco.format(1)));
			int clicks = (int) Math.min(5_000, max / 1_000_000 + 10);
			for (int i = 0; i < clicks; i++) {
				click(a, 26, ContainerInput.PICKUP); // +1M
			}
			long expected = Math.min(max, 1 + clicks * 1_000_000L);
			check("price saturates at max balance", slotName(a, 13).equals("Price: " + eco.format(expected)));
			click(a, 26, ContainerInput.PICKUP); // one more past the cap
			check("price never exceeds max balance", slotName(a, 13).equals("Price: " + eco.format(expected)));
			click(a, 32, ContainerInput.PICKUP); // confirm at the cap
			check("max-price listing created", ps.all().size() == 1 && ps.all().get(0).price == expected);
			check("max-price listing escrowed the hand", a.getMainHandItem().isEmpty());
			click(a, 0, ContainerInput.PICKUP); // cancel from my listings
			check("max-price listing cancelled", ps.all().isEmpty() && countItem(a, Items.IRON_INGOT) == 5);
			a.closeContainer();

			// hand changed while the picker is open: confirm repaints instead
			// of listing a stack the seller was not looking at
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.GOLD_INGOT, 3));
			PlayerShopGui.open(a, ps, eco);
			click(a, 50, ContainerInput.PICKUP);
			check("picker shows the gold", a.containerMenu.slots.get(4).getItem().is(Items.GOLD_INGOT));
			// a hotbar swap inside the player rows swaps the main-hand stack
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.COPPER_INGOT, 7));
			click(a, 32, ContainerInput.PICKUP); // confirm
			check("changed hand lists nothing", ps.all().isEmpty());
			check("changed hand keeps the item",
					a.getMainHandItem().is(Items.COPPER_INGOT) && a.getMainHandItem().getCount() == 7);
			check("picker repainted to the new stack",
					a.containerMenu.slots.get(4).getItem().is(Items.COPPER_INGOT)
							&& a.containerMenu.slots.get(4).getItem().getCount() == 7);
			click(a, 15, ContainerInput.PICKUP); // +10 -> 11
			click(a, 32, ContainerInput.PICKUP); // confirm the refreshed display
			check("refreshed confirm lists the new stack", ps.all().size() == 1 && ps.all().get(0).price == 11);
			check("refreshed confirm escrowed the hand", a.getMainHandItem().isEmpty());
			click(a, 0, ContainerInput.PICKUP); // cancel from my listings
			check("guard test listing cleaned up", ps.all().isEmpty() && countItem(a, Items.COPPER_INGOT) == 7);
			a.closeContainer();

			// clean up the guard-test items; the cancel delivery may have put
			// the copper into the main hand, so clear it explicitly
			for (int i = 0; i < a.getInventory().getContainerSize(); i++) {
				ItemStack s = a.getInventory().getItem(i);
				if (s.is(Items.IRON_INGOT) || s.is(Items.GOLD_INGOT) || s.is(Items.COPPER_INGOT)) {
					a.getInventory().setItem(i, ItemStack.EMPTY);
				}
			}
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, ItemStack.EMPTY);

			// empty hand: confirm lists nothing and eats nothing
			PlayerShopGui.open(a, ps, eco);
			click(a, 50, ContainerInput.PICKUP);
			check("empty hand shows the placeholder", slotName(a, 4).equals("No Item Held"));
			click(a, 32, ContainerInput.PICKUP);
			check("empty hand lists nothing", ps.all().isEmpty());

			// currency: a coin in hand is refused, never eaten, no money moves
			as(a, "withdraw 5");
			for (int i = 0; i < a.getInventory().getContainerSize(); i++) {
				ItemStack s = a.getInventory().getItem(i);
				if (CurrencyItems.denominationOf(s) > 0) {
					a.getInventory().setItem(i, ItemStack.EMPTY);
					a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, s);
					break;
				}
			}
			long balBefore = bal(a);
			click(a, 4, ContainerInput.PICKUP); // refresh the capture to the coin
			click(a, 32, ContainerInput.PICKUP);
			check("coin listing refused", ps.all().isEmpty());
			check("coin not eaten", CurrencyItems.denominationOf(a.getMainHandItem()) > 0);
			check("coin listing moved no money", bal(a) == balBefore);
			a.closeContainer();
			as(a, "deposit");
			check("test coin re-deposited", a.getMainHandItem().isEmpty());
		});
		stages.put(111, () -> {
			// the java pack carries a model, item definition and texture for
			// every menu icon (v1.3.1 was missing the player-shop ones)
			try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(
					EasyEconomyMod.economy().dataDir().resolve("easyeconomy-pack.zip").toFile())) {
				for (var icon : dev.easyeconomy.pack.BedrockMapping.GUI_ICONS) {
					for (String f : new String[] {"items/gui/" + icon.model() + ".json",
							"models/item/gui/" + icon.model() + ".json", "textures/item/gui/" + icon.model() + ".png"}) {
						check("pack has " + f, z.getEntry("assets/easyeconomy/" + f) != null);
					}
				}
				// plain chests must stay vanilla: no assets/minecraft overrides
				// in the pack (v1.4.0 reskinned generic_54 and every chest in
				// the world drew our skin)
				boolean vanillaOverride = z.stream()
						.anyMatch(e -> e.getName().startsWith("assets/minecraft/"));
				check("pack has no vanilla overrides", !vanillaOverride);
			} catch (Exception e) {
				check("pack readable " + e, false);
			}
		});
		// ---- admin config gui ----
		stages.put(112, () -> {
			// permission gating: non-ops get nothing, by command or directly
			var beforeA = a.containerMenu;
			as(a, "easyeconomy config");
			check("non-op command opens no gui", a.containerMenu == beforeA);
			dev.easyeconomy.admin.AdminConfigGui.open(a);
			check("non-op direct open refused", a.containerMenu == beforeA);
			check("no chat prompt pending for a refused open",
					dev.easyeconomy.admin.AdminConfigGui.handleChat(a, "credit"));
			opPlayer = fakePlayer("itest_op");
			server.getPlayerList().op(new net.minecraft.server.players.NameAndId(opPlayer.getGameProfile()));
			check("opped player passes the gate", dev.easyeconomy.admin.AdminConfigGui.allowed(opPlayer));
			as(opPlayer, "easyeconomy config");
			check("op command opens the config gui",
					opPlayer.containerMenu instanceof net.minecraft.world.inventory.ChestMenu
						&& ((net.minecraft.world.inventory.ChestMenu) opPlayer.containerMenu).getContainer().getContainerSize() == 54);
			check("first field is the currency name", slotName(opPlayer, 0).equals("Currency name (one)"));
			check("a number field shows", slotName(opPlayer, 4).equals("Starting balance"));
			check("the theme toggle shows", slotName(opPlayer, 9).equals("Dark pack menus"));
			opPlayer.closeContainer();
			// the /easyeconomy settings alias opens the same gui
			as(opPlayer, "easyeconomy settings");
			check("settings alias opens the config gui",
					opPlayer.containerMenu instanceof net.minecraft.world.inventory.ChestMenu);
			opPlayer.closeContainer();
		});
		stages.put(113, () -> {
			// toggles: flip guiTheme, check live value + file, flip back
			try {
				java.nio.file.Path file = dev.easyeconomy.config.ConfigManager.file();
				boolean before = dev.easyeconomy.config.ConfigManager.get().guiTheme;
				dev.easyeconomy.admin.AdminConfigGui.open(opPlayer);
				click(opPlayer, 9, ContainerInput.PICKUP);
				check("toggle applies live", dev.easyeconomy.config.ConfigManager.get().guiTheme == !before);
				check("toggle keeps the gui open", opPlayer.containerMenu instanceof net.minecraft.world.inventory.ChestMenu);
				String json = Files.readString(file);
				check("toggle written to the file", json.contains("\"guiTheme\": " + !before));
				check("file keeps the comments", json.contains("// easyeconomy config"));
				click(opPlayer, 9, ContainerInput.PICKUP);
				check("toggle flips back", dev.easyeconomy.config.ConfigManager.get().guiTheme == before);
				check("file flipped back", Files.readString(file).contains("\"guiTheme\": " + before + ","));
				opPlayer.closeContainer();
			} catch (Exception e) {
				throw new IllegalStateException("config toggle stage failed", e);
			}
		});
		stages.put(114, () -> {
			// number editor: saturation at both bounds, confirm applies,
			// back cancels
			try {
				long before = dev.easyeconomy.config.ConfigManager.get().autosaveMinutes;
				dev.easyeconomy.admin.AdminConfigGui.open(opPlayer);
				click(opPlayer, 7, ContainerInput.PICKUP); // autosave minutes
				check("editor opened on the field", slotName(opPlayer, 13).startsWith("Autosave minutes: "));
				click(opPlayer, 26, ContainerInput.PICKUP); // +1M
				check("stepper saturates at the ceiling", slotName(opPlayer, 13).equals("Autosave minutes: 1440"));
				click(opPlayer, 18, ContainerInput.PICKUP); // -1M
				check("stepper saturates at the floor", slotName(opPlayer, 13).equals("Autosave minutes: 1"));
				click(opPlayer, 15, ContainerInput.PICKUP); // +10
				check("stepping up from the floor", slotName(opPlayer, 13).equals("Autosave minutes: 11"));
				click(opPlayer, 32, ContainerInput.PICKUP); // confirm
				check("confirm applies live", dev.easyeconomy.config.ConfigManager.get().autosaveMinutes == 11);
				check("confirm lands back on the config gui",
						slotName(opPlayer, 0).equals("Currency name (one)"));
				check("confirm wrote the file",
						Files.readString(dev.easyeconomy.config.ConfigManager.file()).contains("\"autosaveMinutes\": 11,"));
				// back cancels: dial a value, leave with back, nothing changes
				click(opPlayer, 7, ContainerInput.PICKUP);
				click(opPlayer, 16, ContainerInput.PICKUP); // +100 -> 111 dialed
				check("dialed but unconfirmed", slotName(opPlayer, 13).equals("Autosave minutes: 111"));
				click(opPlayer, 30, ContainerInput.PICKUP); // back
				check("back leaves the value alone", dev.easyeconomy.config.ConfigManager.get().autosaveMinutes == 11);
				check("back returns to the config gui", slotName(opPlayer, 0).equals("Currency name (one)"));
				// restore
				click(opPlayer, 7, ContainerInput.PICKUP);
				for (int i = 0; i < 6; i++) {
					click(opPlayer, 12, ContainerInput.PICKUP); // -1 from 11 to 5
				}
				click(opPlayer, 32, ContainerInput.PICKUP);
				check("autosave restored", dev.easyeconomy.config.ConfigManager.get().autosaveMinutes == before);
				opPlayer.closeContainer();
			} catch (Exception e) {
				throw new IllegalStateException("config number stage failed", e);
			}
		});
		stages.put(115, () -> {
			// chat-typed values: valid applies, invalid refuses, cancel cancels
			try {
				java.nio.file.Path file = dev.easyeconomy.config.ConfigManager.file();
				String beforeBytes = Files.readString(file);
				dev.easyeconomy.admin.AdminConfigGui.open(opPlayer);
				click(opPlayer, 0, ContainerInput.PICKUP); // currency name (one)
				check("text field closes the gui for chat",
						!(opPlayer.containerMenu instanceof net.minecraft.world.inventory.ChestMenu));
				check("typed value consumed, not broadcast",
						!dev.easyeconomy.admin.AdminConfigGui.handleChat(opPlayer, "credit"));
				check("chat value applied", dev.easyeconomy.config.ConfigManager.get().currencySingular.equals("credit"));
				check("format uses the new name", EasyEconomyMod.economy().format(1).equals("1 credit"));
				check("chat value in the file", Files.readString(file).contains("\"currencySingular\": \"credit\","));
				check("gui reopened after the edit", slotName(opPlayer, 0).equals("Currency name (one)"));
				// invalid item id: refused, value and file untouched
				click(opPlayer, 2, ContainerInput.PICKUP); // coin base item
				check("bad item id refused",
						!dev.easyeconomy.admin.AdminConfigGui.handleChat(opPlayer, "minecraft:not_a_real_item")
								&& dev.easyeconomy.config.ConfigManager.get().currencyBaseItem.equals("minecraft:paper"));
				check("refused edit never touches the file", Files.readString(file).equals(beforeBytes.replace(
						"\"currencySingular\": \"coin\"", "\"currencySingular\": \"credit\"")));
				// cancel keeps everything
				click(opPlayer, 2, ContainerInput.PICKUP);
				dev.easyeconomy.admin.AdminConfigGui.handleChat(opPlayer, "cancel");
				check("cancel keeps the value", dev.easyeconomy.config.ConfigManager.get().currencyBaseItem.equals("minecraft:paper"));
				// denominations: valid applies, junk and missing-1 refuse
				click(opPlayer, 3, ContainerInput.PICKUP);
				check("denominations applied",
						!dev.easyeconomy.admin.AdminConfigGui.handleChat(opPlayer, "1 5 20")
								&& dev.easyeconomy.config.ConfigManager.get().denominations.equals(java.util.List.of(1L, 5L, 20L)));
				click(opPlayer, 3, ContainerInput.PICKUP);
				dev.easyeconomy.admin.AdminConfigGui.handleChat(opPlayer, "5 10 20");
				check("denominations without 1 refused",
						dev.easyeconomy.config.ConfigManager.get().denominations.equals(java.util.List.of(1L, 5L, 20L)));
				dev.easyeconomy.admin.AdminConfigGui.handleChat(opPlayer, "1 5 fish");
				check("denominations junk refused",
						dev.easyeconomy.config.ConfigManager.get().denominations.equals(java.util.List.of(1L, 5L, 20L)));
				click(opPlayer, 3, ContainerInput.PICKUP);
				dev.easyeconomy.admin.AdminConfigGui.handleChat(opPlayer, "1 5 10 50 100");
				check("denominations restored",
						dev.easyeconomy.config.ConfigManager.get().denominations.equals(java.util.List.of(1L, 5L, 10L, 50L, 100L)));
				// restore the name
				click(opPlayer, 0, ContainerInput.PICKUP);
				dev.easyeconomy.admin.AdminConfigGui.handleChat(opPlayer, "coin");
				check("currency name restored", dev.easyeconomy.config.ConfigManager.get().currencySingular.equals("coin"));
				opPlayer.closeContainer();
			} catch (Exception e) {
				throw new IllegalStateException("config chat stage failed", e);
			}
		});
		stages.put(116, () -> {
			// cross-field bounds and the deop cutoff
			try {
				dev.easyeconomy.admin.AdminConfigGui.open(opPlayer);
				click(opPlayer, 5, ContainerInput.PICKUP); // max balance
				click(opPlayer, 18, ContainerInput.PICKUP); // -1M
				check("maxBalance dials down without wrapping",
						slotName(opPlayer, 13).equals("Max balance: 999000000"));
				// the floor itself (>= startingBalance and minPayAmount) is the
				// same clamp the autosave floor/ceiling checks above exercise,
				// with the bound derived in ConfigRules.minFor (core-tested)
				click(opPlayer, 30, ContainerInput.PICKUP); // back, no change
				check("maxBalance unchanged after back",
						dev.easyeconomy.config.ConfigManager.get().maxBalance == 1_000_000_000L);
				opPlayer.closeContainer();
				// the file on disk reloads clean and keeps every restored value
				dev.easyeconomy.config.ConfigManager.load();
				check("file round-trips through load",
						dev.easyeconomy.config.ConfigManager.get().currencySingular.equals("coin")
								&& dev.easyeconomy.config.ConfigManager.get().autosaveMinutes == 5
								&& dev.easyeconomy.config.ConfigManager.get().maxBalance == 1_000_000_000L);
				// deop: every path closes, including a prompt left pending
				dev.easyeconomy.admin.AdminConfigGui.open(opPlayer);
				click(opPlayer, 0, ContainerInput.PICKUP); // prompt pending
				server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(opPlayer.getGameProfile()));
				check("deopped player fails the gate", !dev.easyeconomy.admin.AdminConfigGui.allowed(opPlayer));
				check("deopped typed value refused and not applied",
						!dev.easyeconomy.admin.AdminConfigGui.handleChat(opPlayer, "credit")
								&& dev.easyeconomy.config.ConfigManager.get().currencySingular.equals("coin"));
				var before = opPlayer.containerMenu;
				as(opPlayer, "easyeconomy config");
				check("deopped command opens nothing", opPlayer.containerMenu == before);
				dev.easyeconomy.admin.AdminConfigGui.open(opPlayer);
				check("deopped direct open refused", opPlayer.containerMenu == before);
			} catch (Exception e) {
				throw new IllegalStateException("config bounds stage failed", e);
			}
		});
		// ---- shop config gui ----
		stages.put(117, () -> {
			// start from the default shop: the run directory persists between
			// selftest runs, so an aborted earlier run may leave edits behind
			try {
				EasyEconomyMod.shop().save(defaultShop());
				EasyEconomyMod.reloadShop();
			} catch (Exception e) {
				throw new IllegalStateException("shop reset failed", e);
			}
			// browsing and the permission gate (stage 116 left opPlayer deopped)
			server.getPlayerList().op(new net.minecraft.server.players.NameAndId(opPlayer.getGameProfile()));
			var beforeA = a.containerMenu;
			dev.easyeconomy.admin.ShopAdminGui.openRoot(a);
			check("non-op shop gui open refused", a.containerMenu == beforeA);
			check("no shop prompt pending for a refused open",
					dev.easyeconomy.admin.ShopAdminGui.handleChat(a, "whatever"));
			dev.easyeconomy.admin.AdminConfigGui.open(opPlayer);
			check("shop button shows in the config gui", slotName(opPlayer, 49).equals("Server Shop"));
			click(opPlayer, 49, ContainerInput.PICKUP);
			check("shop button opens the shop root",
					opPlayer.containerMenu instanceof net.minecraft.world.inventory.ChestMenu
						&& ((net.minecraft.world.inventory.ChestMenu) opPlayer.containerMenu).getContainer().getContainerSize() == 54);
			check("first category shows", slotName(opPlayer, 0).equals("Valuables"));
			check("second category shows", slotName(opPlayer, 1).equals("Blocks"));
			click(opPlayer, 0, ContainerInput.PICKUP); // open Valuables
			check("category view opens", slotName(opPlayer, 0).equals("Diamond"));
			check("second entry shows", slotName(opPlayer, 1).equals("Netherite Ingot"));
			click(opPlayer, 0, ContainerInput.PICKUP); // open the diamond entry
			check("entry editor opens", slotName(opPlayer, 10).equals("Buy price: 100"));
			check("sell price shows", slotName(opPlayer, 12).equals("Sell price: 40"));
			check("no limit shows", slotName(opPlayer, 14).equals("Buy limit: none"));
			click(opPlayer, 30, ContainerInput.PICKUP); // back to the category
			check("back to the category", slotName(opPlayer, 0).equals("Diamond"));
			click(opPlayer, 45, ContainerInput.PICKUP); // back to the root
			check("back to the root", slotName(opPlayer, 0).equals("Valuables"));
			click(opPlayer, 45, ContainerInput.PICKUP); // back to the config gui
			check("back lands on the config gui", slotName(opPlayer, 0).equals("Currency name (one)"));
			opPlayer.closeContainer();
		});
		stages.put(118, () -> {
			// the full edit cycle: add, dial, limit, rename, icon, delete
			try {
				java.nio.file.Path shopFile = EasyEconomyMod.shop().file();
				long balBefore = bal(opPlayer);
				dev.easyeconomy.admin.ShopAdminGui.openRoot(opPlayer);
				click(opPlayer, 48, ContainerInput.PICKUP); // Add Category
				check("add category closes the gui for chat",
						!(opPlayer.containerMenu instanceof net.minecraft.world.inventory.ChestMenu));
				check("category name consumed, not broadcast",
						!dev.easyeconomy.admin.ShopAdminGui.handleChat(opPlayer, "Test Cat"));
				check("category added live", EasyEconomyMod.shop().config().categories.size() == 3);
				check("opens on the new category", slotName(opPlayer, 45).equals("Back to Categories"));
				check("category written to the file", Files.readString(shopFile).contains("Test Cat"));
				// duplicate category names refused
				dev.easyeconomy.admin.ShopAdminGui.openRoot(opPlayer);
				click(opPlayer, 48, ContainerInput.PICKUP);
				dev.easyeconomy.admin.ShopAdminGui.handleChat(opPlayer, "Valuables");
				check("duplicate category name refused", EasyEconomyMod.shop().config().categories.size() == 3);
				click(opPlayer, 2, ContainerInput.PICKUP); // open Test Cat
				// add the held item
				opPlayer.getInventory().setItem(0, new ItemStack(Items.EMERALD, 1));
				click(opPlayer, 47, ContainerInput.PICKUP); // Add Held Item
				check("entry editor opens on the held item", slotName(opPlayer, 4).equals("Emerald"));
				check("held item kept", opPlayer.getMainHandItem().is(Items.EMERALD));
				// dial the buy price to 100
				click(opPlayer, 10, ContainerInput.PICKUP); // Buy price
				check("number editor opens", slotName(opPlayer, 13).equals("Buy price (Emerald): 0"));
				click(opPlayer, 16, ContainerInput.PICKUP); // +100
				check("buy price dialed", slotName(opPlayer, 13).equals("Buy price (Emerald): 100"));
				click(opPlayer, 32, ContainerInput.PICKUP); // confirm
				check("buy price applied live",
						EasyEconomyMod.shop().config().categories.get(2).items.get(0).buyPrice == 100);
				check("buy price in the file", Files.readString(shopFile).contains("\"buyPrice\": 100"));
				check("confirm returns to the entry editor", slotName(opPlayer, 4).equals("Emerald"));
				// sell price to 10
				click(opPlayer, 12, ContainerInput.PICKUP);
				click(opPlayer, 15, ContainerInput.PICKUP); // +10
				click(opPlayer, 32, ContainerInput.PICKUP);
				check("sell price applied",
						EasyEconomyMod.shop().config().categories.get(2).items.get(0).sellPrice == 10);
				// a limit count alone is inert (ShopService needs both halves);
				// it applies cleanly and the window turns it on
				click(opPlayer, 14, ContainerInput.PICKUP); // Buy limit
				click(opPlayer, 15, ContainerInput.PICKUP); // +10
				click(opPlayer, 32, ContainerInput.PICKUP); // confirm
				check("count applied, back in the entry editor", slotName(opPlayer, 4).equals("Emerald"));
				check("count stored, limit still inert",
						EasyEconomyMod.shop().config().categories.get(2).items.get(0).buyLimit != null
								&& EasyEconomyMod.shop().config().categories.get(2).items.get(0).buyLimit.count == 10
								&& EasyEconomyMod.shop().config().categories.get(2).items.get(0).buyLimit.seconds == 0);
				check("inert limit not shown as active", slotName(opPlayer, 14).equals("Buy limit: 10"));
				click(opPlayer, 15, ContainerInput.PICKUP); // Limit window
				click(opPlayer, 24, ContainerInput.PICKUP); // +10k seconds
				click(opPlayer, 32, ContainerInput.PICKUP);
				check("window applied, limit now active",
						EasyEconomyMod.shop().config().categories.get(2).items.get(0).buyLimit.seconds == 10000);
				check("shop edits move no money", bal(opPlayer) == balBefore);
				// remove the entry: click-twice confirm
				click(opPlayer, 16, ContainerInput.PICKUP); // arm
				check("first remove click only arms", slotName(opPlayer, 4).equals("Emerald")
						&& EasyEconomyMod.shop().config().categories.get(2).items.size() == 1);
				click(opPlayer, 16, ContainerInput.PICKUP); // confirm
				check("entry removed live", EasyEconomyMod.shop().config().categories.get(2).items.isEmpty());
				check("back in the category view", slotName(opPlayer, 45).equals("Back to Categories"));
				// typed item id: bad id refused, good id added
				click(opPlayer, 48, ContainerInput.PICKUP); // Add Item by Id
				dev.easyeconomy.admin.ShopAdminGui.handleChat(opPlayer, "minecraft:not_real");
				check("bad id refused", EasyEconomyMod.shop().config().categories.get(2).items.isEmpty());
				check("bad id never touches the file", !Files.readString(shopFile).contains("not_real"));
				click(opPlayer, 48, ContainerInput.PICKUP);
				dev.easyeconomy.admin.ShopAdminGui.handleChat(opPlayer, "minecraft:emerald");
				check("typed id added", EasyEconomyMod.shop().config().categories.get(2).items.size() == 1);
				click(opPlayer, 30, ContainerInput.PICKUP); // entry editor -> category
				// rename via chat
				click(opPlayer, 49, ContainerInput.PICKUP); // Rename Category
				dev.easyeconomy.admin.ShopAdminGui.handleChat(opPlayer, "Renamed Cat");
				check("category renamed", EasyEconomyMod.shop().config().categories.get(2).name.equals("Renamed Cat"));
				check("rename in the file", Files.readString(shopFile).contains("Renamed Cat"));
				// icon from the held item
				opPlayer.getInventory().setItem(0, new ItemStack(Items.REDSTONE, 1));
				click(opPlayer, 50, ContainerInput.PICKUP); // Icon from Held Item
				check("icon changed", EasyEconomyMod.shop().config().categories.get(2).icon.equals("minecraft:redstone"));
				// delete the category: click-twice confirm
				click(opPlayer, 51, ContainerInput.PICKUP); // arm
				check("first delete click only arms", EasyEconomyMod.shop().config().categories.size() == 3);
				click(opPlayer, 51, ContainerInput.PICKUP); // confirm
				check("category deleted", EasyEconomyMod.shop().config().categories.size() == 2);
				check("file no longer has it", !Files.readString(shopFile).contains("Renamed Cat"));
				check("default shop values untouched",
						EasyEconomyMod.shop().config().categories.get(0).items.get(0).buyPrice == 100
								&& EasyEconomyMod.shop().config().categories.get(0).items.get(1).buyLimit.count == 2);
				check("shop edits still moved no money", bal(opPlayer) == balBefore);
				opPlayer.getInventory().setItem(0, ItemStack.EMPTY);
				opPlayer.closeContainer();
			} catch (Exception e) {
				throw new IllegalStateException("shop config stage failed", e);
			}
		});
		stages.put(119, () -> {
			// the deop cutoff: every shop path closes, including a pending prompt
			dev.easyeconomy.admin.ShopAdminGui.openRoot(opPlayer);
			click(opPlayer, 48, ContainerInput.PICKUP); // prompt pending
			server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(opPlayer.getGameProfile()));
			check("deopped shop typed value refused and not applied",
					!dev.easyeconomy.admin.ShopAdminGui.handleChat(opPlayer, "Sneaky")
							&& EasyEconomyMod.shop().config().categories.size() == 2);
			var before = opPlayer.containerMenu;
			dev.easyeconomy.admin.ShopAdminGui.openRoot(opPlayer);
			check("deopped shop gui open refused", opPlayer.containerMenu == before);
		});
		stages.put(121, () -> {
			// in-game group authoring through the real command dispatcher: create
			// from the inventory, add and remove by held item, in-use delete is
			// refused, force delete removes the group and its entries, non-ops
			// are refused. checked against the live shop and the saved file.
			try {
				EasyEconomyMod.shop().save(defaultShop());
				EasyEconomyMod.reloadShop();
				server.getPlayerList().op(new net.minecraft.server.players.NameAndId(opPlayer.getGameProfile()));
				java.nio.file.Path shopFile = EasyEconomyMod.shop().file();
				for (int i = 0; i < opPlayer.getInventory().getContainerSize(); i++) {
					opPlayer.getInventory().setItem(i, ItemStack.EMPTY);
				}
				opPlayer.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
				opPlayer.getInventory().setItem(1, new ItemStack(Items.IRON_PICKAXE));
				opPlayer.getInventory().setItem(2, new ItemStack(Items.IRON_SWORD));
				as(opPlayer, "easyeconomy group create iron gear");
				var groups = EasyEconomyMod.shop().config().groups;
				check("group created from the inventory, distinct items",
						groups.containsKey("iron gear") && groups.get("iron gear").equals(java.util.List.of("minecraft:iron_sword", "minecraft:iron_pickaxe")));
				check("group file saved", Files.readString(shopFile).contains("iron gear"));
				as(opPlayer, "easyeconomy group create iron gear");
				check("duplicate group name refused", EasyEconomyMod.shop().config().groups.get("iron gear").size() == 2);
				opPlayer.getInventory().setItem(opPlayer.getInventory().getSelectedSlot(), new ItemStack(Items.IRON_AXE));
				as(opPlayer, "easyeconomy group add iron gear");
				check("held item added", EasyEconomyMod.shop().config().groups.get("iron gear").contains("minecraft:iron_axe"));
				as(opPlayer, "easyeconomy group add iron gear");
				check("adding twice changes nothing", EasyEconomyMod.shop().config().groups.get("iron gear").size() == 3);
				as(opPlayer, "easyeconomy group add nosuch");
				check("unknown group refused", !EasyEconomyMod.shop().config().groups.containsKey("nosuch"));
				// use the group in the shop: one entry, three slots after expansion
				var raw = dev.easyeconomy.shop.ShopGroups.collapse(EasyEconomyMod.shop().config());
				var ge = new dev.easyeconomy.shop.ShopConfig.Entry();
				ge.group = "iron gear";
				ge.buyPrice = 9;
				raw.categories.get(0).items.clear();
				raw.categories.get(0).items.add(ge);
				EasyEconomyMod.shop().save(raw);
				EasyEconomyMod.reloadShop();
				check("group entry expands to three items", EasyEconomyMod.shop().config().categories.get(0).items.size() == 3);
				as(opPlayer, "easyeconomy group remove iron gear");
				var items = EasyEconomyMod.shop().config().categories.get(0).items;
				check("removing the held item drops it from the shop too", items.size() == 2
						&& items.stream().noneMatch(e -> e.item.equals("minecraft:iron_axe")));
				as(opPlayer, "easyeconomy group delete iron gear");
				check("in-use group delete refused", EasyEconomyMod.shop().config().groups.containsKey("iron gear")
						&& EasyEconomyMod.shop().config().categories.get(0).items.size() == 2);
				as(opPlayer, "easyeconomy group forcedelete iron gear");
				check("force delete removes group and entries", !EasyEconomyMod.shop().config().groups.containsKey("iron gear")
						&& EasyEconomyMod.shop().config().categories.get(0).items.isEmpty());
				check("force delete saved", !Files.readString(shopFile).contains("iron gear"));
				as(opPlayer, "easyeconomy group create unused");
				as(opPlayer, "easyeconomy group delete unused");
				check("unused group deletes without force", !EasyEconomyMod.shop().config().groups.containsKey("unused"));
				server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(opPlayer.getGameProfile()));
				as(opPlayer, "easyeconomy group create sneaky");
				check("non-op group command refused", !EasyEconomyMod.shop().config().groups.containsKey("sneaky"));
				EasyEconomyMod.shop().save(defaultShop());
				EasyEconomyMod.reloadShop();
				opPlayer.getInventory().setItem(0, ItemStack.EMPTY);
				opPlayer.getInventory().setItem(1, ItemStack.EMPTY);
				opPlayer.getInventory().setItem(2, ItemStack.EMPTY);
				opPlayer.getInventory().setItem(opPlayer.getInventory().getSelectedSlot(), ItemStack.EMPTY);
			} catch (Exception e) {
				throw new IllegalStateException("group command stage failed", e);
			}
		});
		stages.put(122, () -> {
			// the shop config gui's Add Item Group button: pick a group by name in
			// chat, dial a price on the bulk screen, confirm; the group lands as
			// one entry in the file and one slot per item live
			try {
				EasyEconomyMod.shop().save(defaultShop());
				EasyEconomyMod.reloadShop();
				server.getPlayerList().op(new net.minecraft.server.players.NameAndId(opPlayer.getGameProfile()));
				java.nio.file.Path shopFile = EasyEconomyMod.shop().file();
				for (int i = 0; i < opPlayer.getInventory().getContainerSize(); i++) {
					opPlayer.getInventory().setItem(i, ItemStack.EMPTY);
				}
				opPlayer.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
				opPlayer.getInventory().setItem(1, new ItemStack(Items.IRON_PICKAXE));
				as(opPlayer, "easyeconomy group create iron gear");
				dev.easyeconomy.admin.ShopAdminGui.openRoot(opPlayer);
				click(opPlayer, 0, ContainerInput.PICKUP); // open Valuables
				check("add group button shows", slotName(opPlayer, 52).equals("Add Item Group"));
				click(opPlayer, 52, ContainerInput.PICKUP);
				check("unknown group name refused", dev.easyeconomy.admin.ShopAdminGui.handleChat(opPlayer, "nope") == false
						&& EasyEconomyMod.shop().config().categories.get(0).items.size() == 2);
				click(opPlayer, 52, ContainerInput.PICKUP);
				check("group chat prompt consumed", dev.easyeconomy.admin.ShopAdminGui.handleChat(opPlayer, "iron gear") == false);
				check("group bulk view names the group", slotName(opPlayer, 4).equals("Group: iron gear (2 items)"));
				click(opPlayer, 10, ContainerInput.PICKUP);
				for (int i = 0; i < 5; i++) {
					click(opPlayer, 15, ContainerInput.PICKUP); // +10
				}
				click(opPlayer, 32, ContainerInput.PICKUP);
				check("group buy staged", slotName(opPlayer, 10).equals("Buy price: 50"));
				check("staged only: the shop is unchanged", EasyEconomyMod.shop().config().categories.get(0).items.size() == 2);
				click(opPlayer, 16, ContainerInput.PICKUP);
				var gItems = EasyEconomyMod.shop().config().categories.get(0).items;
				check("group landed as two slots", gItems.size() == 4 && gItems.get(2).item.equals("minecraft:iron_sword")
						&& gItems.get(3).item.equals("minecraft:iron_pickaxe") && gItems.get(2).buyPrice == 50 && gItems.get(3).buyPrice == 50);
				String text = Files.readString(shopFile);
				check("file holds one group entry", text.contains("\"group\": \"iron gear\"") && text.split("minecraft:iron_pickaxe", -1).length == 2);
				click(opPlayer, 52, ContainerInput.PICKUP);
				dev.easyeconomy.admin.ShopAdminGui.handleChat(opPlayer, "iron gear");
				click(opPlayer, 16, ContainerInput.PICKUP);
				check("same group twice is refused", EasyEconomyMod.shop().config().categories.get(0).items.size() == 4);
				EasyEconomyMod.shop().save(defaultShop());
				EasyEconomyMod.reloadShop();
				for (int i = 0; i < opPlayer.getInventory().getContainerSize(); i++) {
					opPlayer.getInventory().setItem(i, ItemStack.EMPTY);
				}
				opPlayer.closeContainer();
				server.getPlayerList().deop(new net.minecraft.server.players.NameAndId(opPlayer.getGameProfile()));
			} catch (Exception e) {
				throw new IllegalStateException("group gui stage failed", e);
			}
		});
		stages.put(120, () -> {
			// bulk add: a whole inventory into one category, same settings each
			try {
				EasyEconomyMod.shop().save(defaultShop());
				EasyEconomyMod.reloadShop();
				server.getPlayerList().op(new net.minecraft.server.players.NameAndId(opPlayer.getGameProfile()));
				java.nio.file.Path shopFile = EasyEconomyMod.shop().file();
				for (int i = 0; i < opPlayer.getInventory().getContainerSize(); i++) {
					opPlayer.getInventory().setItem(i, ItemStack.EMPTY);
				}
				opPlayer.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 3));
				opPlayer.getInventory().setItem(1, new ItemStack(Items.EMERALD, 64));
				opPlayer.getInventory().setItem(2, new ItemStack(Items.EMERALD, 12));
				opPlayer.getInventory().setItem(3, new ItemStack(Items.REDSTONE, 10));
				opPlayer.getInventory().setItem(4, CurrencyItems.coin(5, 3));
				dev.easyeconomy.admin.ShopAdminGui.openRoot(opPlayer);
				click(opPlayer, 0, ContainerInput.PICKUP); // open Valuables
				check("bulk add button shows", slotName(opPlayer, 46).equals("Add Whole Inventory"));
				click(opPlayer, 46, ContainerInput.PICKUP);
				check("bulk view counts new items", slotName(opPlayer, 4).equals("2 new items in your inventory"));
				// buy price 50
				click(opPlayer, 10, ContainerInput.PICKUP);
				check("bulk number editor opens", slotName(opPlayer, 13).equals("Buy price (bulk add): 0"));
				for (int i = 0; i < 5; i++) {
					click(opPlayer, 15, ContainerInput.PICKUP); // +10
				}
				click(opPlayer, 32, ContainerInput.PICKUP); // confirm
				check("bulk buy staged", slotName(opPlayer, 10).equals("Buy price: 50"));
				// sell price 5
				click(opPlayer, 12, ContainerInput.PICKUP);
				for (int i = 0; i < 5; i++) {
					click(opPlayer, 14, ContainerInput.PICKUP); // +1
				}
				click(opPlayer, 32, ContainerInput.PICKUP);
				check("bulk sell staged", slotName(opPlayer, 12).equals("Sell price: 5"));
				// limit 2 per 60s
				click(opPlayer, 14, ContainerInput.PICKUP);
				click(opPlayer, 14, ContainerInput.PICKUP);
				click(opPlayer, 14, ContainerInput.PICKUP);
				click(opPlayer, 32, ContainerInput.PICKUP);
				click(opPlayer, 15, ContainerInput.PICKUP);
				for (int i = 0; i < 6; i++) {
					click(opPlayer, 15, ContainerInput.PICKUP); // +10
				}
				click(opPlayer, 32, ContainerInput.PICKUP);
				check("bulk limit staged", slotName(opPlayer, 14).equals("Buy limit: 2"));
				check("bulk window staged", slotName(opPlayer, 15).equals("Limit window: 60s"));
				check("staged only: the shop is unchanged",
						EasyEconomyMod.shop().config().categories.get(0).items.size() == 2);
				click(opPlayer, 16, ContainerInput.PICKUP); // confirm the bulk add
				check("bulk add lands back in the category", slotName(opPlayer, 45).equals("Back to Categories"));
				var bulkItems = EasyEconomyMod.shop().config().categories.get(0).items;
				check("two entries bulk added", bulkItems.size() == 4);
				check("existing entry untouched",
						bulkItems.get(0).item.equals("minecraft:diamond") && bulkItems.get(0).buyPrice == 100);
				var emerald = bulkItems.get(2);
				check("emerald added with the bulk settings", emerald.item.equals("minecraft:emerald")
						&& emerald.buyPrice == 50 && emerald.sellPrice == 5
						&& emerald.buyLimit != null && emerald.buyLimit.count == 2 && emerald.buyLimit.seconds == 60);
				check("redstone added with the bulk settings", bulkItems.get(3).item.equals("minecraft:redstone")
						&& bulkItems.get(3).buyPrice == 50 && bulkItems.get(3).sellPrice == 5);
				String coinId = net.minecraft.core.registries.BuiltInRegistries.ITEM
						.getKey(CurrencyItems.baseItem()).toString();
				check("coins never became an entry", bulkItems.stream().noneMatch(en -> en.item.equals(coinId)));
				check("bulk add written to the file", Files.readString(shopFile).contains("minecraft:emerald"));
				check("bulk add moves no inventory", countItem(opPlayer, Items.EMERALD) == 76
						&& countItem(opPlayer, Items.DIAMOND) == 3);
				// second pass: everything new is already there, nothing to add
				click(opPlayer, 46, ContainerInput.PICKUP);
				check("nothing new the second time", slotName(opPlayer, 4).equals("0 new items in your inventory"));
				click(opPlayer, 16, ContainerInput.PICKUP);
				check("empty bulk add changes nothing",
						EasyEconomyMod.shop().config().categories.get(0).items.size() == 4);
				click(opPlayer, 30, ContainerInput.PICKUP); // back to the category
				check("bulk back returns to the category", slotName(opPlayer, 45).equals("Back to Categories"));
				// restore the pristine shop for the later stages
				EasyEconomyMod.shop().save(defaultShop());
				EasyEconomyMod.reloadShop();
				for (int i = 0; i < opPlayer.getInventory().getContainerSize(); i++) {
					opPlayer.getInventory().setItem(i, ItemStack.EMPTY);
				}
				opPlayer.closeContainer();
			} catch (Exception e) {
				throw new IllegalStateException("bulk add stage failed", e);
			}
		});
		stages.put(109, () -> {
			// /shop always uses the full 6-row chest, in the root and in a
			// category view (players asked for the bigger gui)
			ShopGui.openRoot(a, EasyEconomyMod.shop(), EasyEconomyMod.economy());
			var root = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
			check("shop root is a 6-row chest", root.getContainer().getContainerSize() == 54);
			click(a, 0, ContainerInput.PICKUP); // open the first category
			var cat = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
			check("shop category is a 6-row chest", cat.getContainer().getContainerSize() == 54);
			a.closeContainer();
		});
		stages.put(110, () -> b.awardStat(Stats.ENTITY_KILLED.get(EntityTypes.ZOMBIE), 100));
		stages.put(145, () -> {
			ChallengeService challenges = EasyEconomyMod.challenges();
			check("zombie slayer complete", challenges.isDone(b.getUUID(), "zombie-slayer"));
			check("challenge paid", bal(b) == 115);
			// An ordinary inventory transfer does not qualify for an obtain reward.
			var level = (net.minecraft.server.level.ServerLevel) b.level();
			var ordinary = new net.minecraft.world.entity.item.ItemEntity(level, b.getX(), b.getY(), b.getZ(),
					new ItemStack(Items.WITHER_SKELETON_SKULL));
			ordinary.playerTouch(b);
			check("ordinary pickup pays nothing", bal(b) == 115);
			var loot = new net.minecraft.world.entity.item.ItemEntity(level, b.getX(), b.getY(), b.getZ(),
					new ItemStack(Items.WITHER_SKELETON_SKULL));
			dev.easyeconomy.challenge.ChallengeSources.markLoot(loot);
			check("eligible drop carries provenance", dev.easyeconomy.challenge.ChallengeSources.isWorldLoot(loot));
			loot.playerTouch(b);
		});
		stages.put(180, () -> {
			ChallengeService challenges = EasyEconomyMod.challenges();
			check("wither skull complete", challenges.cooldownLeft(b.getUUID(), "wither-skull") > 0);
			check("obtain challenge paid", bal(b) == 145);
		});
		stages.put(181, () -> {
			Path file = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("easyeconomy/challenges.json");
			String existing;
			try {
				existing = Files.readString(file);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
			var challenges = EasyEconomyMod.challenges();
			try {
				Files.writeString(file, """
						{"challenges":[{"id":"fixture-ore","target":"minecraft:raw_iron","type":"obtain","count":50,"reward":1}]}
						""");
				challenges.load();
				var level = (net.minecraft.server.level.ServerLevel) b.level();
				var ore = net.minecraft.world.level.block.Blocks.IRON_ORE.defaultBlockState();
				var pos = new net.minecraft.core.BlockPos(20, 101, 20);
				var tool = new ItemStack(Items.DIAMOND_PICKAXE);
				net.minecraft.world.level.block.Block.dropResources(ore, level, pos, null, b, tool);
				var drop = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
						new net.minecraft.world.phys.AABB(pos).inflate(2)).stream()
						.filter(item -> item.getItem().is(Items.RAW_IRON)).findFirst().orElseThrow();
				check("eligible block loot gets provenance", dev.easyeconomy.challenge.ChallengeSources.isWorldLoot(drop));
				int count = drop.getItem().getCount();
				drop.setNoPickUpDelay();
				drop.playerTouch(b);
				check("pickup credits exact quantity of world loot", challenges.progressOf(b.getUUID(), "fixture-ore") == count);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			} finally {
				try {
					Files.writeString(file, existing);
					challenges.load();
				} catch (Exception e) {
					throw new IllegalStateException(e);
				}
			}
		});
		stages.put(185, () -> {
			// fill the balance to the cap, then complete a challenge: the
			// reward must not vanish, it must go pending
			console("eco set itest_b 1000000000");
			// Natural ore fixtures exercise the real survival harvest path.
			var level = (net.minecraft.server.level.ServerLevel) b.level();
			var ore = net.minecraft.world.level.block.Blocks.DIAMOND_ORE.defaultBlockState();
			var pos = new net.minecraft.core.BlockPos(20, 100, 20);
			var hand = b.getMainHandItem().copy();
			b.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_PICKAXE));
			var placed = pos.above(3);
			var placement = new net.minecraft.world.item.context.BlockPlaceContext(b, net.minecraft.world.InteractionHand.MAIN_HAND,
					new ItemStack(Items.DIAMOND_ORE), new net.minecraft.world.phys.BlockHitResult(
							net.minecraft.world.phys.Vec3.atCenterOf(placed), net.minecraft.core.Direction.UP, placed, false));
			check("placement fixture", ((net.minecraft.world.item.BlockItem) Items.DIAMOND_ORE).place(placement).consumesAction());
			check("placed ore is ineligible", !dev.easyeconomy.challenge.ChallengeSources.eligibleBlock(level, placed, ore));
			check("ineligible ore still harvests", b.gameMode.destroyBlock(placed));
			check("no challenge progress for placed ore", EasyEconomyMod.challenges().progressOf(b.getUUID(), "diamond-miner") == 0);
			var crop = (net.minecraft.world.level.block.CropBlock) net.minecraft.world.level.block.Blocks.WHEAT;
			check("seedling ineligible", !dev.easyeconomy.challenge.ChallengeSources.eligibleBlock(level, placed, crop.defaultBlockState()));
			check("ripe crop eligible", dev.easyeconomy.challenge.ChallengeSources.eligibleBlock(level, placed, crop.getStateForAge(crop.getMaxAge())));
			// Leave one marked block in this chunk for the restart check.
			level.setBlock(placed, ore, 3);
			dev.easyeconomy.challenge.ChallengeSources.markPlacement(level, placed);
			for (int i = 0; i < 32; i++) {
				var here = pos.offset(i % 8, 0, i / 8);
				level.setBlock(here, ore, 3);
				check("fixture ore harvested", b.gameMode.destroyBlock(here));
			}
			b.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, hand);
		});
		stages.put(220, () -> {
			ChallengeService challenges = EasyEconomyMod.challenges();
			check("diamond miner done", challenges.isDone(b.getUUID(), "diamond-miner"));
			check("full balance not paid", bal(b) == 1_000_000_000L);
			check("reward pending", challenges.pendingOf(b.getUUID(), "diamond-miner") == 100);
			console("eco take itest_b 500000000");
		});
		stages.put(255, () -> {
			ChallengeService challenges = EasyEconomyMod.challenges();
			check("pending reward paid after room", bal(b) == 500_000_100L);
			check("pending cleared", challenges.pendingOf(b.getUUID(), "diamond-miner") == 0);
		});
		stages.put(256, () -> {
			// QA round-3 regression: a buyer whose 36 main slots are full has no
			// room, even though equipment/offhand are empty. The buy must be
			// refused, not completed with the item spilled at their feet.
			console("eco give itest_a 1000");
			for (int i = 0; i < a.getInventory().getNonEquipmentItems().size(); i++) {
				a.getInventory().setItem(i, new ItemStack(Items.DIRT, 64));
			}
			b.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND, 1));
			as(b, "ps sell 5");
			check("r3 listing created", EasyEconomyMod.playerShop().all().size() == 1);
			long before = bal(a);
			PlayerShopService.BuyResult result = EasyEconomyMod.playerShop().buy(a,
					EasyEconomyMod.playerShop().all().get(0).id);
			check("full-inventory pshop buy refused", result == PlayerShopService.BuyResult.NO_ROOM);
			check("full-inventory pshop buy left balance alone", bal(a) == before);
			check("refused listing still for sale", EasyEconomyMod.playerShop().all().size() == 1);
			var contents = b.getInventory().getNonEquipmentItems().stream().map(ItemStack::copy).toList();
			for (int i = 0; i < contents.size(); i++) b.getInventory().setItem(i, new ItemStack(Items.DIRT, 64));
			PlayerShopGui.open(b, EasyEconomyMod.playerShop(), EasyEconomyMod.economy());
			click(b, 49, ContainerInput.PICKUP); // my listings
			click(b, 0, ContainerInput.PICKUP);
			check("full-inventory cancel keeps listing in escrow", EasyEconomyMod.playerShop().all().size() == 1);
			for (int i = 0; i < contents.size(); i++) b.getInventory().setItem(i, contents.get(i));
			int diamonds = countItem(b, Items.DIAMOND);
			click(b, 0, ContainerInput.PICKUP); // retry with room
			check("r3 listing cancelled", EasyEconomyMod.playerShop().all().isEmpty());
			check("cancel after making room returns the whole stack", countItem(b, Items.DIAMOND) == diamonds + 1);
			a.getInventory().clearContent();
		});
		stages.put(257, () -> {
			// QA round-3 regression: the delivery save writes but its read-back
			// fails, then the removal save silently does not write. The sale must
			// stand: refunding there would leave the paid item durable on disk
			// AND the money back in the account.
			ShopService shop = EasyEconomyMod.shop();
			dev.easyeconomy.shop.ShopConfig.Entry entry = null;
			for (var cat : shop.config().categories) {
				for (var e : cat.items) {
					if (e.buyPrice > 0 && shop.limitRemaining(a.getUUID(), e) != 0) {
						entry = e;
						break;
					}
				}
				if (entry != null) {
					break;
				}
			}
			check("r3 shop entry available", entry != null);
			final var chosen = entry;
			var item = shop.itemOf(chosen);
			long beforeBal = bal(a);
			int beforeCount = countItem(a, item);
			PlayerSaves.scriptForTesting(PlayerSaves.TestFault.WRITE_BUT_UNVERIFIED,
					PlayerSaves.TestFault.SKIP_AND_UNVERIFIED);
			ShopService.BuyResult result = shop.buy(a, a.level(), chosen, 1);
			PlayerSaves.clearTestScript();
			check("unverified shop delivery: sale stands", result == ShopService.BuyResult.OK_SAVE_UNVERIFIED);
			check("unverified shop delivery: balance debited", bal(a) == beforeBal - chosen.buyPrice);
			check("unverified shop delivery: item kept", countItem(a, item) == beforeCount + 1);
		});
		stages.put(258, () -> {
			// Same fault pair on /withdraw: the coins may already be durable, so
			// the debit must stand and the coins stay in hand; refunding against
			// possibly-saved coins would dupe them.
			long beforeBal = bal(a);
			PlayerSaves.scriptForTesting(PlayerSaves.TestFault.WRITE_BUT_UNVERIFIED,
					PlayerSaves.TestFault.SKIP_AND_UNVERIFIED);
			as(a, "withdraw 5");
			PlayerSaves.clearTestScript();
			check("unverified withdraw: withdrawal stands", bal(a) == beforeBal - 5);
			check("unverified withdraw: coins kept", coinValue(a) == 5);
		});
		stages.put(259, () -> {
			// QA round-3: the cancel return-save window. Escrow removal is
			// durable before the returned item is provably saved; when that
			// save cannot be verified the cancel still stands (loss-biased,
			// never a dupe) and the failure must be loud.
			b.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.EMERALD, 3));
			as(b, "ps sell 7");
			check("r3 cancel listing created", EasyEconomyMod.playerShop().all().size() == 1);
			int emeraldsBefore = countItem(b, Items.EMERALD);
			PlayerSaves.scriptForTesting(PlayerSaves.TestFault.SKIP_AND_UNVERIFIED);
			PlayerShopGui.open(b, EasyEconomyMod.playerShop(), EasyEconomyMod.economy());
			click(b, 49, ContainerInput.PICKUP); // my listings
			click(b, 0, ContainerInput.PICKUP); // cancel it
			PlayerSaves.clearTestScript();
			check("cancel with unverified return save: escrow empty", EasyEconomyMod.playerShop().all().isEmpty());
			check("cancel with unverified return save: item kept in memory",
					countItem(b, Items.EMERALD) == emeraldsBefore + 3);
		});
		stages.put(260, () -> {
			// QA round-4: an over-balance withdraw must refuse before anything
			// proportional to the request is allocated. On unfixed code the
			// first command exhausts the heap building coin stacks.
			long before = bal(a);
			as(a, "withdraw 9223372036854775807");
			check("huge over-balance withdraw refused, balance untouched", bal(a) == before);
			as(a, "withdraw " + (before + 1));
			check("just-over-balance withdraw refused", bal(a) == before);
			check("no coins materialized", coinValue(a) == 5); // the 5 from stage 258
		});
		stages.put(254, () -> {
			// config validation: impossible admin values must be replaced by
			// defaults with a loud log, never used silently. The live config
			// is swapped, loaded, checked and restored inside one tick.
			try {
				java.nio.file.Path cfg = dev.easyeconomy.config.ConfigManager.file();
				String good = Files.readString(cfg);
				try {
					Files.writeString(cfg, "{ \"maxBalance\": -5, \"startingBalance\": 999999999999,"
							+ " \"minPayAmount\": 0, \"autosaveMinutes\": 0, \"maxListingsPerPlayer\": 0,"
							+ " \"packServer\": { \"port\": 70000 } }");
					dev.easyeconomy.config.ConfigManager.load();
					var c = dev.easyeconomy.config.ConfigManager.get();
					check("bad maxBalance clamped", c.maxBalance == 1_000_000_000L);
					check("bad startingBalance clamped", c.startingBalance == 50);
					check("bad minPayAmount clamped", c.minPayAmount == 1);
					check("bad autosaveMinutes clamped", c.autosaveMinutes == 5);
					check("bad maxListings clamped", c.maxListingsPerPlayer == 10);
					check("bad pack port clamped", c.packServer.port == 8180);
				} finally {
					Files.writeString(cfg, good);
					dev.easyeconomy.config.ConfigManager.load();
				}
				check("config restored", dev.easyeconomy.config.ConfigManager.get().maxBalance == 1_000_000_000L);

				// cross-field coherence: with maxBalance lowered alone, the
				// default startingBalance (50) violates the bound - the fallback
				// must clamp to max, not restore a still-illegal value
				try {
					Files.writeString(cfg, "{ \"maxBalance\": 10 }");
					dev.easyeconomy.config.ConfigManager.load();
					var c2 = dev.easyeconomy.config.ConfigManager.get();
					check("startingBalance fallback coherent with max", c2.startingBalance == 10 && c2.startingBalance <= c2.maxBalance);
				} finally {
					Files.writeString(cfg, good);
					dev.easyeconomy.config.ConfigManager.load();
				}

				// null currencyBaseItem: the fallback must actually be applied
				// to the config, and baseItem() must never throw on it
				try {
					Files.writeString(cfg, "{ \"currencyBaseItem\": null }");
					dev.easyeconomy.config.ConfigManager.load();
					var c3 = dev.easyeconomy.config.ConfigManager.get();
					boolean paperFallback;
					try {
						paperFallback = dev.easyeconomy.currency.CurrencyItems.baseItem() == net.minecraft.world.item.Items.PAPER;
					} catch (Exception e) {
						paperFallback = false;
					}
					check("null currencyBaseItem falls back", "minecraft:paper".equals(c3.currencyBaseItem) && paperFallback);
				} finally {
					Files.writeString(cfg, good);
					dev.easyeconomy.config.ConfigManager.load();
				}

				// autosaveMinutes near Integer.MAX_VALUE overflows an int tick
				// interval into an immediate save - clamp to the sane bound
				try {
					Files.writeString(cfg, "{ \"autosaveMinutes\": 2147483647 }");
					dev.easyeconomy.config.ConfigManager.load();
					check("autosaveMinutes upper-bounded", dev.easyeconomy.config.ConfigManager.get().autosaveMinutes == 5);
				} finally {
					Files.writeString(cfg, good);
					dev.easyeconomy.config.ConfigManager.load();
				}
			} catch (Exception e) {
				throw new IllegalStateException("config validation stage failed", e);
			}
		});
		stages.put(264, () -> {
			// the pack endpoint end to end: one file only, rate-limited, and
			// the rate-limit map stays bounded no matter how many source
			// addresses show up
			dev.easyeconomy.pack.PackServer packs = new dev.easyeconomy.pack.PackServer();
			try {
				java.nio.file.Path zip = EasyEconomyMod.economy().dataDir().resolve("selftest-pack.zip");
				Files.write(zip, new byte[64]);
				var cfg = new dev.easyeconomy.config.EeConfig.PackServer();
				cfg.bind = "127.0.0.1";
				cfg.port = 28180;
				packs.start(cfg, zip);
				String base = "http://127.0.0.1:28180";
				check("pack first get 200", httpGet(base + dev.easyeconomy.pack.PackServer.PACK_PATH, "GET") == 200);
				check("pack second get 429", httpGet(base + dev.easyeconomy.pack.PackServer.PACK_PATH, "GET") == 429);
				check("pack wrong path 404", httpGet(base + "/nope", "GET") == 404);
				check("pack post 405", httpGet(base + dev.easyeconomy.pack.PackServer.PACK_PATH, "POST") == 405);
				java.lang.reflect.Field f = dev.easyeconomy.pack.PackServer.class.getDeclaredField("lastServed");
				f.setAccessible(true);
				@SuppressWarnings("unchecked")
				Map<String, Long> seen = (Map<String, Long>) f.get(packs);
				long now = System.currentTimeMillis();
				synchronized (seen) {
					seen.clear();
					for (int i = 0; i < 4096; i++) {
						seen.put("10." + (i / 65536) + "." + ((i / 256) % 256) + "." + (i % 256), now);
					}
				}
				check("rate map full still 429", httpGet(base + dev.easyeconomy.pack.PackServer.PACK_PATH, "GET") == 429);
				java.lang.reflect.Field executorField = dev.easyeconomy.pack.PackServer.class.getDeclaredField("executor");
				executorField.setAccessible(true);
				var executor = (java.util.concurrent.ExecutorService) executorField.get(packs);
				packs.stop();
				check("pack stop terminates its request executor", executor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS));
				packs.start(cfg, zip);
				check("pack restart serves requests with a fresh executor", httpGet(base + dev.easyeconomy.pack.PackServer.PACK_PATH, "GET") == 200);

			} catch (Exception e) {
				throw new IllegalStateException("pack server stage failed", e);
			} finally {
				packs.stop();
			}
		});
		stages.put(263, () -> {
			// a malformed accounts.json row must be skipped, never wipe the
			// whole file: bad ids, null balances, negatives and over-max
			// values are dropped one by one with a warning
			try {
				EconomyService eco = EasyEconomyMod.economy();
				check("accounts flush before hostile load", eco.save());
				java.nio.file.Path accounts = eco.dataDir().resolve("accounts.json");
				String good = Files.readString(accounts);
				final long balA = bal(a);
				final long balB = bal(b);
				String hostile = "{\n"
						+ "  \"" + a.getUUID() + "\": " + balA + ",\n"
						+ "  \"" + b.getUUID() + "\": " + balB + ",\n"
						+ "  \"not-a-uuid\": 5,\n"
						+ "  \"" + UUID.randomUUID() + "\": null,\n"
						+ "  \"" + UUID.randomUUID() + "\": -10,\n"
						+ "  \"" + UUID.randomUUID() + "\": 999999999999999999\n"
						+ "}\n";
				Files.writeString(accounts, hostile);
				eco.load();
				check("hostile accounts: A intact", bal(a) == balA);
				check("hostile accounts: B intact", bal(b) == balB);
				check("hostile accounts: bad rows skipped", eco.core().snapshot().size() == 2);
				Files.writeString(accounts, good);
				eco.load();
				check("accounts restored", eco.core().snapshot().size() >= 2 && bal(a) == balA);

				// a nonnumeric balance is row-level corruption: skip that row
				// and keep its valid siblings, never quarantine the file
				String rowHostile = "{\"" + a.getUUID() + "\": " + balA + ", \"" + b.getUUID() + "\": \"not-a-balance\"}";
				Files.writeString(accounts, rowHostile);
				eco.load();
				check("hostile accounts: nonnumeric balance row skipped",
						eco.core().snapshot().size() == 1 && bal(a) == balA);
				check("hostile accounts: row corruption not quarantined", Files.exists(accounts));
				Files.writeString(accounts, good);
				eco.load();
				check("accounts restored after row skip", eco.core().snapshot().size() >= 2 && bal(a) == balA);

				// a fractional balance must not silently truncate: skip the
				// row with a warning, keep the valid sibling, no quarantine
				String fractional = "{\"" + a.getUUID() + "\": " + balA + ", \"" + b.getUUID() + "\": 75.9}";
				Files.writeString(accounts, fractional);
				eco.load();
				check("hostile accounts: fractional balance row skipped",
						eco.core().snapshot().size() == 1 && bal(a) == balA);
				check("hostile accounts: fractional row not quarantined", Files.exists(accounts));
				Files.writeString(accounts, good);
				eco.load();
				check("accounts restored after fractional skip", eco.core().snapshot().size() >= 2 && bal(a) == balA);
				// an unreadable file is quarantined (renamed aside, never
				// overwritten) so the next autosave cannot destroy it
				Files.writeString(accounts, "{ this is not json ");
				eco.load();
				check("garbage load keeps current state", bal(a) == balA);
				final boolean[] quarantined = { false };
				try (var stream = Files.list(eco.dataDir())) {
					quarantined[0] = stream.anyMatch(p -> p.getFileName().toString().startsWith("accounts.json.corrupt-"));
				}
				check("corrupt accounts file quarantined", quarantined[0]);
				check("original accounts file moved away", !Files.exists(accounts));
				Files.writeString(accounts, good);
				eco.load();
				check("accounts restored after quarantine", bal(a) == balA && eco.core().snapshot().size() >= 2);

				// if the quarantine rename itself fails, saves must fail
				// closed so a later autosave cannot overwrite the unreadable
				// original; a valid load re-enables them
				String blocked = "{ still not json ";
				Files.writeString(accounts, blocked);
				var dirPerms = Files.getPosixFilePermissions(eco.dataDir());
				try {
					Files.setPosixFilePermissions(eco.dataDir(),
							java.nio.file.attribute.PosixFilePermissions.fromString("r-xr-xr-x"));
					eco.load();
				} finally {
					Files.setPosixFilePermissions(eco.dataDir(), dirPerms);
				}
				check("failed quarantine keeps original bytes",
						Files.exists(accounts) && Files.readString(accounts).equals(blocked));
				check("failed quarantine blocks save", !eco.save());
				check("original bytes kept after blocked save", Files.readString(accounts).equals(blocked));
				Files.writeString(accounts, good);
				eco.load();
				check("save re-enabled after valid load", eco.save());
			} catch (Exception e) {
				throw new IllegalStateException("hostile accounts stage failed", e);
			}
		});
		// Regression stage for the independent QA findings on ecf3181: a gui
		// close must settle the cursor stack (super.removed), and the crafter
		// must never consume a coin through its real redstone craft path, with
		// plain paper still crafting as the control.
		stages.put(262, () -> {
			a.getInventory().clearContent();
			ShopGui.openRoot(a, EasyEconomyMod.shop(), EasyEconomyMod.economy());
			var gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
			int start = gui.getContainer().getContainerSize();
			a.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
			gui.clicked(start + 27, 0, ContainerInput.PICKUP, a);
			check("OWN pickup precondition", gui.getCarried().is(Items.DIAMOND) && gui.getCarried().getCount() == 7);
			a.closeContainer();
			int returned = a.getInventory().countItem(Items.DIAMOND);
			boolean cursorSettled = returned == 7 && gui.getCarried().isEmpty();
			EasyEconomyMod.LOGGER.info("OWN CURSOR returned={} oldCarried={} newCarried={} settled={}", returned,
					gui.getCarried(), a.containerMenu.getCarried(), cursorSettled);
			var level = (net.minecraft.server.level.ServerLevel) a.level();
			var pos = new net.minecraft.core.BlockPos(20, 100, 20);
			level.setBlock(pos, net.minecraft.world.level.block.Blocks.CRAFTER.defaultBlockState(), 3);
			var be = (net.minecraft.world.level.block.entity.CrafterBlockEntity) level.getBlockEntity(pos);
			var menu = new net.minecraft.world.inventory.CrafterMenu(98, a.getInventory(), be,
					new net.minecraft.world.inventory.SimpleContainerData(10));
			try {
				var fire = net.minecraft.world.level.block.CrafterBlock.class.getDeclaredMethod("dispenseFrom",
						net.minecraft.world.level.block.state.BlockState.class,
						net.minecraft.server.level.ServerLevel.class, net.minecraft.core.BlockPos.class);
				fire.setAccessible(true);
				menu.setCarried(new ItemStack(Items.PAPER));
				menu.clicked(0, 0, ContainerInput.PICKUP, a);
				be.setItem(1, new ItemStack(Items.GUNPOWDER));
				check("OWN plain paper manually enters crafter", be.getItem(0).is(Items.PAPER));
				fire.invoke(net.minecraft.world.level.block.Blocks.CRAFTER, level.getBlockState(pos), level, pos);
				boolean plainCrafted = be.getItem(0).isEmpty() && be.getItem(1).isEmpty();
				check("OWN plain paper redstone craft control", plainCrafted);
				menu.setCarried(CurrencyItems.coin(1, 1));
				menu.clicked(0, 0, ContainerInput.PICKUP, a);
				be.setItem(1, new ItemStack(Items.GUNPOWDER));
				boolean coinEntered = CurrencyItems.isCurrency(be.getItem(0));
				if (!coinEntered) {
					// placement refused at the slot: put a coin in directly so the
					// redstone path itself is still exercised against currency
					be.setItem(0, CurrencyItems.coin(1, 1));
				}
				fire.invoke(net.minecraft.world.level.block.Blocks.CRAFTER, level.getBlockState(pos), level, pos);
				boolean coinConsumed = be.getItem(0).isEmpty() && be.getItem(1).isEmpty();
				EasyEconomyMod.LOGGER.info("OWN CRAFTER entered={} consumed={} plainControl={}", coinEntered,
						coinConsumed, plainCrafted);
				check("OWN cursor items survive GUI close", cursorSettled);
				check("OWN coins never consumed by crafter", !coinConsumed);
				check("OWN currency blocked from crafter grid", !coinEntered);
			} catch (ReflectiveOperationException e) {
				throw new RuntimeException(e);
			}
		});
		stages.put(265, () -> {
			EconomyService eco = EasyEconomyMod.economy();
			// leave one live listing behind for the restart: the verify phase
			// must find it intact and buy it while its seller is offline
			var heir = new ItemStack(Items.DIAMOND_CHESTPLATE);
			heir.setDamageValue(321);
			heir.set(DataComponents.CUSTOM_NAME, Component.literal("Heirloom"));
			a.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, heir);
			as(a, "ps sell 11");
			check("restart listing created", EasyEconomyMod.playerShop().all().size() == 1 && a.getMainHandItem().isEmpty());
			pendingListingId = EasyEconomyMod.playerShop().all().get(0).id.toString();
			check("accounts flush", eco.save());
			EasyEconomyMod.shop().saveLimits();
			EasyEconomyMod.challenges().saveProgress();
			try {
				Properties props = new Properties();
				props.setProperty("uuidA", a.getUUID().toString());
				props.setProperty("uuidB", b.getUUID().toString());
				props.setProperty("balA", Long.toString(bal(a)));
				props.setProperty("balB", Long.toString(bal(b)));
				props.setProperty("listingId", pendingListingId);
				Path file = eco.dataDir().resolve("selftest.properties");
				Files.createDirectories(file.getParent());
				try (OutputStream out = Files.newOutputStream(file)) {
					props.store(out, "easyeconomy selftest");
				}
				EasyEconomyMod.LOGGER.info("SELFTEST RUN DONE balA={} balB={}", bal(a), bal(b));
			} catch (Exception e) {
				throw new IllegalStateException("failed to write expectations", e);
			}
			server.halt(false);
		});
		stages.put(261, () -> {
			// --- villager trading: coins are not paper ---
			net.minecraft.world.item.trading.MerchantOffer offer = new net.minecraft.world.item.trading.MerchantOffer(
					new net.minecraft.world.item.trading.ItemCost(Items.PAPER, 5), new ItemStack(Items.EMERALD), 16, 1, 0.05f);
			ItemStack coins5 = CurrencyItems.coin(1, 5);
			check("paper still pays a trade", offer.satisfiedBy(new ItemStack(Items.PAPER, 5), ItemStack.EMPTY));
			check("coin refused as trade payment", !offer.satisfiedBy(coins5, ItemStack.EMPTY));
			check("coin never taken by a trade", !offer.take(coins5.copy(), ItemStack.EMPTY));

			// --- player crafting: a coin in the grid blocks the result ---
			net.minecraft.world.inventory.InventoryMenu inv = a.inventoryMenu;
			inv.getSlot(1).set(new ItemStack(Items.PAPER));
			inv.getSlot(2).set(new ItemStack(Items.GUNPOWDER));
			inv.slotsChanged(inv.getSlot(1).container);
			check("paper crafts normally", inv.getSlot(0).getItem().is(Items.FIREWORK_ROCKET));
			inv.getSlot(1).set(CurrencyItems.coin(1, 1));
			inv.slotsChanged(inv.getSlot(1).container);
			check("coin blocks the crafting result", inv.getSlot(0).getItem().isEmpty());
			inv.getSlot(1).set(ItemStack.EMPTY);
			inv.getSlot(2).set(ItemStack.EMPTY);
			inv.slotsChanged(inv.getSlot(1).container);

			// --- cartography table: a coin cannot be used for map work ---
			var cart = new net.minecraft.world.inventory.CartographyTableMenu(97, a.getInventory(),
					net.minecraft.world.inventory.ContainerLevelAccess.create(
							(net.minecraft.server.level.ServerLevel) a.level(), net.minecraft.core.BlockPos.ZERO));
			ItemStack map = net.minecraft.world.item.MapItem.create(
					(net.minecraft.server.level.ServerLevel) a.level(), 0, 0, (byte) 0, true, false);
			cart.getSlot(net.minecraft.world.inventory.CartographyTableMenu.MAP_SLOT).set(map);
			cart.getSlot(net.minecraft.world.inventory.CartographyTableMenu.ADDITIONAL_SLOT).set(new ItemStack(Items.PAPER, 2));
			cart.slotsChanged(cart.container);
			check("map work with plain paper", !cart.getSlot(net.minecraft.world.inventory.CartographyTableMenu.RESULT_SLOT).getItem().isEmpty());
			cart.getSlot(net.minecraft.world.inventory.CartographyTableMenu.ADDITIONAL_SLOT).set(CurrencyItems.coin(1, 2));
			cart.slotsChanged(cart.container);
			check("coin blocks map work", cart.getSlot(net.minecraft.world.inventory.CartographyTableMenu.RESULT_SLOT).getItem().isEmpty());

			// --- chest guis: the player's own inventory stays usable ---
			ShopGui.openRoot(a, EasyEconomyMod.shop(), EasyEconomyMod.economy());
			check("gui open for movement test", a.containerMenu instanceof net.minecraft.world.inventory.ChestMenu);
			net.minecraft.world.inventory.ChestMenu gui = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
			int chestSize = gui.getContainer().getContainerSize();
			ItemStack firstButton = gui.getContainer().getItem(0).copy();
			a.getInventory().setItem(0, new ItemStack(Items.DIRT, 64));
			gui.clicked(chestSize + 27, 0, ContainerInput.QUICK_MOVE, a); // hotbar slot 0
			check("shift-click moves inside the player inventory",
					a.getInventory().getItem(9).is(Items.DIRT) && a.getInventory().getItem(0).isEmpty());
			boolean chestClean = true;
			for (int i = 0; i < chestSize; i++) {
				if (gui.getContainer().getItem(i).is(Items.DIRT)) {
					chestClean = false;
				}
			}
			check("shift-click never enters the gui rows", chestClean);
			gui.clicked(chestSize, 0, ContainerInput.QUICK_MOVE, a); // first main row slot back to the hotbar
			check("shift-click back to the hotbar", a.getInventory().getItem(0).is(Items.DIRT) && a.getInventory().getItem(9).isEmpty());
			gui.clicked(0, 0, ContainerInput.QUICK_CRAFT, a);
			check("drag paint blocked in the gui rows",
					ItemStack.isSameItemSameComponents(gui.getContainer().getItem(0), firstButton));
			gui.clicked(0, 0, ContainerInput.PICKUP_ALL, a);
			check("double-click gather blocked in the gui rows",
					gui.getCarried().isEmpty() && ItemStack.isSameItemSameComponents(gui.getContainer().getItem(0), firstButton));
			// the drag-paint click above already reached the button row (a chest-row
			// click of any input kind is forwarded) and opened a category, so the
			// final click needs a fresh root menu to be the thing under test
			ShopGui.openRoot(a, EasyEconomyMod.shop(), EasyEconomyMod.economy());
			check("fresh root menu before the final click: a new menu, slot 0 is the first button",
					a.containerMenu != gui && a.containerMenu instanceof net.minecraft.world.inventory.ChestMenu
							&& ItemStack.isSameItemSameComponents(
									((net.minecraft.world.inventory.ChestMenu) a.containerMenu).getContainer().getItem(0), firstButton));
			var root = (net.minecraft.world.inventory.ChestMenu) a.containerMenu;
			root.clicked(0, 0, ContainerInput.PICKUP, a); // a real button click still works
			check("a button click still acts: it opens the category", a.containerMenu != root);
			// the cursor of the replaced menu is settled into the inventory on
			// close, so a stolen button would show up there, not on the cursor
			check("button clicks take nothing: no button item lands in the inventory",
					countItem(a, firstButton.getItem()) == 0 && a.containerMenu.getCarried().isEmpty());
			check("button clicks leave the old gui row untouched",
					ItemStack.isSameItemSameComponents(root.getContainer().getItem(0), firstButton));
			a.closeContainer();
			a.getInventory().clearContent();

			// --- a completed challenge pops an advancement toast ---
			boolean toastSeen = dev.easyeconomy.selftest.FakeConnection.SENT.stream()
					.filter(pkt -> pkt instanceof net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket)
					.map(pkt -> (net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket) pkt)
					.anyMatch(pkt -> pkt.getProgress().keySet().stream().anyMatch(id ->
							"easyeconomy".equals(id.getNamespace()) && "toast/zombie-slayer".equals(id.getPath())));
			check("challenge completion toast sent", toastSeen);
		});
	}

	// ---------- bedrock forms ----------

	private static final ArrayList<dev.easyeconomy.forms.FormModel> sentForms = new ArrayList<>();

	private static dev.easyeconomy.forms.FormModel lastForm() {
		check("a form was sent", !sentForms.isEmpty());
		return sentForms.get(sentForms.size() - 1);
	}

	private static dev.easyeconomy.forms.FormModel.Menu lastMenu() {
		dev.easyeconomy.forms.FormModel form = lastForm();
		check("last form is a menu", form instanceof dev.easyeconomy.forms.FormModel.Menu);
		return (dev.easyeconomy.forms.FormModel.Menu) form;
	}

	// Bedrock players get native forms, not chest menus. The sender is
	// swapped for a capture (no bedrock client here), and the menu callbacks
	// are driven exactly as cumulus drives them after a tap. Uses its own two
	// players and leaves the player shop empty, so the other stages are
	// untouched.
	private static void bedrockFormsStage() {
		ServerPlayer c = fakePlayer("itest_bc");
		ServerPlayer d = fakePlayer("itest_bd");
		dev.easyeconomy.util.Bedrock.markForTest(c.getUUID());
		dev.easyeconomy.util.Bedrock.markForTest(d.getUUID());
		dev.easyeconomy.forms.BedrockForms.setSender((id, model) -> sentForms.add(model));
		try {
			ShopService shop = EasyEconomyMod.shop();
			EconomyService eco = EasyEconomyMod.economy();
			console("eco give itest_bc 10000");
			long start = bal(c);

			// root: a form, no chest, one button per category, balance as text
			ShopGui.openRoot(c, shop, eco);
			check("bedrock: no chest menu opens", !(c.containerMenu instanceof net.minecraft.world.inventory.ChestMenu));
			var root = lastMenu();
			check("bedrock root title", root.title().startsWith("Shop"));
			check("bedrock root: one button per category, balance hidden",
					root.buttons().size() == shop.config().categories.size());
			check("bedrock root shows the balance as text", root.content().contains("Balance"));
			check("bedrock root button carries name and detail",
					root.buttons().get(0).contains("\n") && root.buttons().get(0).startsWith(shop.config().categories.get(0).name));

			// category: item buttons plus Back
			root.onPick().accept(0);
			var cat = lastMenu();
			check("bedrock category title", cat.title().startsWith(shop.config().categories.get(0).name));
			check("bedrock category: items plus back",
					cat.buttons().size() == shop.config().categories.get(0).items.size() + 1);
			check("bedrock item button has price line", cat.buttons().get(0).contains("Buy:"));

			// diamond: amount picker, then the normal buy path
			cat.onPick().accept(0);
			check("bedrock item tap opens the amount picker", lastForm() instanceof dev.easyeconomy.forms.FormModel.Amount);
			var amount = (dev.easyeconomy.forms.FormModel.Amount) lastForm();
			check("bedrock amount range starts at 1", amount.min() == 1 && amount.max() >= 3);
			int before = sentForms.size();
			amount.onSubmit().accept(3);
			check("bedrock buy 3 diamonds debits 300", bal(c) == start - 300);
			check("bedrock buy 3 diamonds delivers", countItem(c, Items.DIAMOND) == 3);
			check("bedrock buy reopens the category form", sentForms.size() == before + 1 && lastMenu().title().startsWith(shop.config().categories.get(0).name));

			// buy limit: netherite is limited to 2
			lastMenu().onPick().accept(1);
			var nether = (dev.easyeconomy.forms.FormModel.Amount) lastForm();
			check("bedrock amount capped by the buy limit", nether.max() == 2);
			nether.onSubmit().accept(2);
			check("bedrock buy 2 netherite debits 5000", bal(c) == start - 300 - 5000);
			lastMenu().onPick().accept(1);
			check("bedrock limit reached: no amount picker, back to the menu",
					lastForm() instanceof dev.easyeconomy.forms.FormModel.Menu && bal(c) == start - 300 - 5000);

			// dismissing the picker returns to the menu, no charge
			lastMenu().onPick().accept(0);
			((dev.easyeconomy.forms.FormModel.Amount) lastForm()).onClose().run();
			check("bedrock dismissed picker costs nothing", lastForm() instanceof dev.easyeconomy.forms.FormModel.Menu
					&& bal(c) == start - 300 - 5000);

			// poor player: no picker
			ShopGui.openRoot(d, shop, eco);
			lastMenu().onPick().accept(0);
			lastMenu().onPick().accept(1);
			check("bedrock unaffordable item opens no picker, balance untouched",
					lastForm() instanceof dev.easyeconomy.forms.FormModel.Menu && bal(d) == 50);

			// back button returns to the root form
			var catMenu = lastMenu();
			catMenu.onPick().accept(catMenu.buttons().size() - 1);
			check("bedrock back returns to categories", lastMenu().buttons().size() == shop.config().categories.size());

			// player shop: confirm before buying, confirm before cancelling
			c.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 4));
			as(c, "ps sell 20");
			check("bedrock test listing created", EasyEconomyMod.playerShop().all().size() == 1);
			long dBefore = bal(d);
			PlayerShopGui.open(d, EasyEconomyMod.playerShop(), EasyEconomyMod.economy());
			var psMenu = lastMenu();
			check("bedrock player shop: prev/next hidden, listing, toggle and list-item shown", psMenu.buttons().size() == 3);
			psMenu.onPick().accept(0);
			check("bedrock listing tap asks first", lastForm() instanceof dev.easyeconomy.forms.FormModel.Confirm
					&& bal(d) == dBefore);
			var ask = (dev.easyeconomy.forms.FormModel.Confirm) lastForm();
			check("bedrock confirm names seller and price", ask.text().contains("itest_bc") && ask.text().contains("20"));
			ask.onNo().run();
			check("bedrock confirm No buys nothing", bal(d) == dBefore && countItem(d, Items.STONE) == 0
					&& EasyEconomyMod.playerShop().all().size() == 1);
			PlayerShopGui.open(d, EasyEconomyMod.playerShop(), EasyEconomyMod.economy());
			lastMenu().onPick().accept(0);
			((dev.easyeconomy.forms.FormModel.Confirm) lastForm()).onYes().run();
			check("bedrock confirm Yes buys", bal(d) == dBefore - 20 && countItem(d, Items.STONE) == 4
					&& EasyEconomyMod.playerShop().all().isEmpty());

			// my listings: cancel goes through the confirm too
			c.getInventory().clearContent();
			c.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(Items.STONE, 2));
			as(c, "ps sell 5");
			PlayerShopGui.open(c, EasyEconomyMod.playerShop(), EasyEconomyMod.economy());
			int toggle = lastMenu().buttons().size() - 2; // list-an-item sits after it
			lastMenu().onPick().accept(toggle);
			check("bedrock my-listings title", lastMenu().title().startsWith("My Listings"));
			lastMenu().onPick().accept(0);
			var cancel = (dev.easyeconomy.forms.FormModel.Confirm) lastForm();
			cancel.onYes().run();
			check("bedrock cancel returns the item", EasyEconomyMod.playerShop().all().isEmpty()
					&& countItem(c, Items.STONE) == 2);

			// challenges: a plain list, a tap just refreshes
			dev.easyeconomy.challenge.ChallengesGui.open(c, EasyEconomyMod.challenges(), eco);
			var ch = lastMenu();
			check("bedrock challenges title", ch.title().startsWith("Challenges"));
			check("bedrock challenges are buttons", !ch.buttons().isEmpty() && ch.buttons().get(0).contains("\n"));
			int n = sentForms.size();
			ch.onPick().accept(0);
			check("bedrock challenge tap refreshes the form", sentForms.size() == n + 1);

			// a failed send falls back to the chest menu
			dev.easyeconomy.forms.BedrockForms.setSender((id, model) -> false);
			ShopGui.openRoot(c, shop, eco);
			check("bedrock send failure falls back to the chest gui",
					c.containerMenu instanceof net.minecraft.world.inventory.ChestMenu);
			c.closeContainer();

			// config switch off: chest menu even for bedrock
			dev.easyeconomy.forms.BedrockForms.setSender((id, model) -> sentForms.add(model));
			dev.easyeconomy.config.ConfigManager.get().bedrockForms = false;
			int sent = sentForms.size();
			ShopGui.openRoot(c, shop, eco);
			check("bedrockForms=false keeps the chest gui",
					c.containerMenu instanceof net.minecraft.world.inventory.ChestMenu && sentForms.size() == sent);
			c.closeContainer();
			dev.easyeconomy.config.ConfigManager.get().bedrockForms = true;

			// a java player is never touched
			sent = sentForms.size();
			ShopGui.openRoot(a, shop, eco);
			check("java player still gets the chest gui, no form",
					a.containerMenu instanceof net.minecraft.world.inventory.ChestMenu && sentForms.size() == sent);
			a.closeContainer();
			EasyEconomyMod.LOGGER.info("SELFTEST bedrock forms ok");
		} finally {
			dev.easyeconomy.forms.BedrockForms.setSender(null);
		}
	}

	// ---------- verify phase ----------

	private static String pendingListingId = "";

	private static void planVerify() {
		stages.put(20, () -> {
			EconomyService eco = EasyEconomyMod.economy();
			try (InputStream in = Files.newInputStream(eco.dataDir().resolve("selftest.properties"))) {
				Properties props = new Properties();
				props.load(in);
				UUID uuidA = UUID.fromString(props.getProperty("uuidA"));
				UUID uuidB = UUID.fromString(props.getProperty("uuidB"));
				long balA = Long.parseLong(props.getProperty("balA"));
				long balB = Long.parseLong(props.getProperty("balB"));
				check("balance A survived restart", eco.core().balance(uuidA) == balA);
				check("balance B survived restart", eco.core().balance(uuidB) == balB);
				var netherite = EasyEconomyMod.shop().config().categories.get(0).items.get(1);
				check("buy limit survived restart", EasyEconomyMod.shop().limitRemaining(uuidA, netherite) == 0);
				var marked = new net.minecraft.core.BlockPos(20, 103, 20);
				var state = server.overworld().getBlockState(marked);
				check("placement provenance survived restart", state.is(net.minecraft.world.level.block.Blocks.DIAMOND_ORE)
						&& !dev.easyeconomy.challenge.ChallengeSources.eligibleBlock(server.overworld(), marked, state));
				check("challenge state survived restart", EasyEconomyMod.challenges().isDone(uuidB, "zombie-slayer"));
				check("challenge cooldown survived restart", EasyEconomyMod.challenges().cooldownLeft(uuidB, "wither-skull") > 0);
				var survivors = EasyEconomyMod.playerShop().all();
				check("escrow survived restart: the live listing is still there",
						survivors.size() == 1 && survivors.get(0).id.toString().equals(props.getProperty("listingId")));
				check("seller is offline after the restart", server.getPlayerList().getPlayer(uuidA) == null);
				ServerPlayer buyer = fakePlayer("itest_c");
				console("eco set itest_c 100");
				dev.easyeconomy.pshop.PlayerShopGui.open(buyer, EasyEconomyMod.playerShop(), eco);
				click(buyer, 0, ContainerInput.PICKUP);
				check("offline seller is paid by uuid", eco.core().balance(uuidA) == balA + 11);
				check("buyer charged for the restored listing", bal(buyer) == 100 - 11);
				ItemStack heir = ItemStack.EMPTY;
				for (int i = 0; i < buyer.getInventory().getContainerSize(); i++) {
					if (buyer.getInventory().getItem(i).is(Items.DIAMOND_CHESTPLATE)) {
						heir = buyer.getInventory().getItem(i);
					}
				}
				check("restored listing delivers the stack with damage and name",
						heir.getDamageValue() == 321 && Component.literal("Heirloom").equals(heir.get(DataComponents.CUSTOM_NAME)));
				check("restored listing is consumed by the buy", EasyEconomyMod.playerShop().all().isEmpty());
				EasyEconomyMod.LOGGER.info("SELFTEST VERIFY DONE");
			} catch (Exception e) {
				throw new IllegalStateException("verify phase failed", e);
			}
			server.halt(false);
		});
	}

	// ---------- helpers ----------

	private static ServerPlayer fakePlayer(String name) {
		GameProfile profile = new GameProfile(UUID.randomUUID(), name);
		ServerPlayer player = new ServerPlayer(server, server.overworld(), profile,
				new ClientInformation("en_us", 12, ChatVisiblity.FULL, true, 127,
						HumanoidArm.RIGHT, false, false, ParticleStatus.ALL));
		server.getPlayerList().placeNewPlayer(new FakeConnection(), player,
				CommonListenerCookie.createInitial(profile, false));
		return player;
	}

	private static long bal(ServerPlayer player) {
		return EasyEconomyMod.economy().core().balance(player.getUUID());
	}

	private static void console(String command) {
		server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command);
	}

	private static void as(ServerPlayer player, String command) {
		server.getCommands().performPrefixedCommand(player.createCommandSourceStack(), command);
	}

	private static void click(ServerPlayer player, int slot, ContainerInput input) {
		player.containerMenu.clicked(slot, 0, input, player);
	}

	// display name of the stack in a chest-menu slot, or "" when empty
	private static String slotName(ServerPlayer player, int slot) {
		ItemStack stack = player.containerMenu.slots.get(slot).getItem();
		Component name = stack.get(DataComponents.CUSTOM_NAME);
		return name == null ? "" : name.getString();
	}

	// the shop config has no setter; the 54-category regression swaps it via
	// reflection and always restores the original afterwards
	// the shipped default shop (ShopService.DEFAULT_SHOP is private),
	// rebuilt so the shop config stages always start from a known file
	private static dev.easyeconomy.shop.ShopConfig defaultShop() {
		dev.easyeconomy.shop.ShopConfig config = new dev.easyeconomy.shop.ShopConfig();
		dev.easyeconomy.shop.ShopConfig.Category valuables = new dev.easyeconomy.shop.ShopConfig.Category();
		valuables.name = "Valuables";
		valuables.icon = "minecraft:diamond";
		valuables.items.add(shopEntry("minecraft:diamond", 100, 40, 0, 0));
		valuables.items.add(shopEntry("minecraft:netherite_ingot", 2500, 900, 2, 86400));
		dev.easyeconomy.shop.ShopConfig.Category blocks = new dev.easyeconomy.shop.ShopConfig.Category();
		blocks.name = "Blocks";
		blocks.icon = "minecraft:grass_block";
		blocks.items.add(shopEntry("minecraft:stone", 2, 0, 0, 0));
		blocks.items.add(shopEntry("minecraft:glass", 4, 1, 0, 0));
		config.categories.add(valuables);
		config.categories.add(blocks);
		return config;
	}

	private static dev.easyeconomy.shop.ShopConfig.Entry shopEntry(
			String item, long buy, long sell, int limitCount, long limitSeconds) {
		dev.easyeconomy.shop.ShopConfig.Entry e = new dev.easyeconomy.shop.ShopConfig.Entry();
		e.item = item;
		e.buyPrice = buy;
		e.sellPrice = sell;
		if (limitCount > 0 || limitSeconds > 0) {
			e.buyLimit = new dev.easyeconomy.shop.ShopConfig.BuyLimit();
			e.buyLimit.count = limitCount;
			e.buyLimit.seconds = limitSeconds;
		}
		return e;
	}

	private static void setShopConfig(ShopService shop, dev.easyeconomy.shop.ShopConfig config) {
		try {
			java.lang.reflect.Field field = ShopService.class.getDeclaredField("config");
			field.setAccessible(true);
			field.set(shop, config);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	private static long coinValue(ServerPlayer player) {
		long total = 0;
		for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
			ItemStack s = player.getInventory().getItem(i);
			long d = CurrencyItems.denominationOf(s);
			if (d > 0) {
				total += d * s.getCount();
			}
		}
		return total;
	}

	private static int countItem(ServerPlayer player, net.minecraft.world.item.Item item) {
		int total = 0;
		for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
			ItemStack s = player.getInventory().getItem(i);
			if (s.is(item)) {
				total += s.getCount();
			}
		}
		return total;
	}

	private static int httpGet(String url, String method) throws Exception {
		java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URI(url).toURL().openConnection();
		conn.setRequestMethod(method);
		conn.setConnectTimeout(2000);
		conn.setReadTimeout(2000);
		try {
			return conn.getResponseCode();
		} finally {
			conn.disconnect();
		}
	}

	private static void check(String name, boolean ok) {
		if (ok) {
			EasyEconomyMod.LOGGER.info("selftest ok: {}", name);
		} else {
			EasyEconomyMod.LOGGER.error("SELFTEST FAIL: {}", name);
			failed = true;
			server.halt(false);
			// halt is asynchronous; abort the stage so later steps in it do
			// not keep running (and keep logging misleading oks) against a
			// server that is already going down
			throw new SelfTestFailure(name);
		}
	}
}
