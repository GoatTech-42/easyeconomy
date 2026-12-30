package dev.easyeconomy;

import dev.easyeconomy.command.EasyEconomyCommands;
import dev.easyeconomy.config.ConfigManager;
import dev.easyeconomy.economy.EconomyService;
import dev.easyeconomy.pack.PackBuilder;
import dev.easyeconomy.pack.PackServer;
import dev.easyeconomy.shop.ShopService;
import dev.easyeconomy.pshop.PlayerShopService;
import dev.easyeconomy.challenge.ChallengeService;
import dev.easyeconomy.util.Bedrock;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class EasyEconomyMod implements ModInitializer {
	public static final String MOD_ID = "easyeconomy";
	public static final Logger LOGGER = LoggerFactory.getLogger("EasyEconomy");

	private static EconomyService economy;
	private static ShopService shop;
	private static PlayerShopService playerShop;
	private static ChallengeService challenges;
	private static final PackServer packServer = new PackServer();
	private static PackBuilder.Built pack;
	private static net.minecraft.server.MinecraftServer running;

	@Override
	public void onInitialize() {
		dev.easyeconomy.gui.world.WorldMenu.register();
		ConfigManager.load();
		economy = new EconomyService(ConfigManager.get());
		shop = new ShopService(economy);
		playerShop = new PlayerShopService(economy);
		challenges = new ChallengeService(economy);
		dev.easyeconomy.challenge.ChallengeSources.register();
		ServerLifecycleEvents.SERVER_STARTING.register(server -> {
			dev.easyeconomy.util.SourceCheckpoint.reset();
			economy.load();
			shop.load();
			playerShop.load(server.registryAccess());
		});
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			dev.easyeconomy.forms.BedrockForms.setMainThread(server);
			playerShop.setServer(server);
			challenges.onServerStarted(server);
			running = server;
			rebuildPack();
		});
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			if (Bedrock.isBedrock(handler.player.getUUID())) {
				LOGGER.info("bedrock player joined via geyser: {}", handler.player.getGameProfile().name());
			}
			dev.easyeconomy.pack.AutoPack.offer(server, handler.player,
					((dev.easyeconomy.gui.world.WorldPack.ConnectionView) handler).easyeconomy$connection());
			dev.easyeconomy.gui.world.WorldPack.tell(handler.player);
		});
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
			dev.easyeconomy.admin.AdminConfigGui.handleDisconnect(handler.player);
			dev.easyeconomy.admin.ShopAdminGui.handleDisconnect(handler.player);
		});
		// the admin guis' typed values: a pending prompt consumes the chat
		// message so a config or shop value is never broadcast to players.
		// the config prompt gets first refusal, then the shop prompt
		net.fabricmc.fabric.api.message.v1.ServerMessageEvents.ALLOW_CHAT_MESSAGE.register(
				(message, sender, params) -> dev.easyeconomy.gui.world.WorldMenu.handleChat(sender, message.decoratedContent().getString())
						&& dev.easyeconomy.admin.AdminConfigGui.handleChat(
						sender, message.decoratedContent().getString())
						&& dev.easyeconomy.admin.ShopAdminGui.handleChat(
								sender, message.decoratedContent().getString()));
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			running = null;
			dev.easyeconomy.pack.AutoPack.update(null, null);
			packServer.stop();
			shop.saveLimits();
			challenges.saveProgress();
			economy.save();
		});
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			economy.autosaveTick();
			shop.autosaveTick();
			challenges.tick(server);
			dev.easyeconomy.gui.MenuGui.tickRefresh(economy);
			dev.easyeconomy.challenge.ChallengeToast.tick(server);
		});
		CommandRegistrationCallback.EVENT.register((dispatcher, access, env) ->
				EasyEconomyCommands.register(dispatcher, economy, shop, playerShop, challenges));
		if (dev.easyeconomy.selftest.SelfTest.enabled()) {
			LOGGER.warn("selftest mode active - this is a test server, not for play");
			dev.easyeconomy.selftest.SelfTest.register();
		}
		LOGGER.info("easyeconomy loaded");
	}

	public static EconomyService economy() {
		return economy;
	}

	public static ShopService shop() {
		return shop;
	}

	public static PlayerShopService playerShop() {
		return playerShop;
	}

	public static ChallengeService challenges() {
		return challenges;
	}

	public static PackBuilder.Built pack() {
		return pack;
	}

	public static void reloadAll() {
		// flush runtime state first: shop.load() and challenges.load()
		// re-read their limits/progress from disk, so reloading with unsaved
		// state would roll it back to the last autosave
		shop.saveLimits();
		challenges.saveProgress();
		economy.reload();
		shop.load();
		challenges.load();
		rebuildPack();
	}

	// Shop-only reload for the shop admin gui: flush per-player buy windows
	// first, because load() re-reads them from disk and would roll unsaved
	// windows back to the last autosave.
	public static void reloadShop() {
		shop.saveLimits();
		shop.load();
	}

	private static synchronized void rebuildPack() {
		dev.easyeconomy.config.EeConfig config = ConfigManager.get();
		try {
			pack = PackBuilder.build(economy.dataDir().resolve("easyeconomy-pack.zip"), config);
		} catch (Exception e) {
			LOGGER.error("failed to build resource pack", e);
			pack = null;
		}
		dev.easyeconomy.pack.AutoPack.update(running, pack);
		try {
			if (config.bedrockPack.enabled) {
				dev.easyeconomy.pack.BedrockPackBuilder.Built bedrock = dev.easyeconomy.pack.BedrockPackBuilder
						.build(economy.dataDir(), config);
				if (config.bedrockPack.installIntoGeyser) {
					dev.easyeconomy.pack.BedrockPackBuilder.installIntoGeyser(bedrock);
				}
			}
		} catch (Exception e) {
			// the bedrock pack is an add-on; a failure here must never take
			// down the java pack or the server
			LOGGER.error("failed to build the bedrock resource pack", e);
		}
		try {
			if (config.packServer.enabled && pack != null) {
				packServer.start(config.packServer, pack.zip());
			} else {
				packServer.stop();
			}
		} catch (Exception e) {
			LOGGER.error("failed to start pack server", e);
		}
	}
}
