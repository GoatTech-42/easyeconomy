package dev.easyeconomy.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.stream.JsonReader;
import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.currency.CurrencyMath;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

public final class ConfigManager {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static EeConfig config = new EeConfig();

	private ConfigManager() {
	}

	public static Path dir() {
		return FabricLoader.getInstance().getConfigDir().resolve("easyeconomy");
	}

	public static Path file() {
		return dir().resolve("config.json");
	}

	public static EeConfig get() {
		return config;
	}

	public static synchronized void load() {
		try {
			Files.createDirectories(dir());
			if (Files.exists(file())) {
				try (JsonReader reader = new JsonReader(Files.newBufferedReader(file(), StandardCharsets.UTF_8))) {
					reader.setLenient(true);
					EeConfig loaded = GSON.fromJson(reader, EeConfig.class);
					if (loaded != null) {
						config = loaded;
					}
				}
			} else {
				config = new EeConfig();
				Files.writeString(file(), DEFAULT_CONFIG, StandardCharsets.UTF_8);
			}
		} catch (Exception e) {
			EasyEconomyMod.LOGGER.error("failed to load config, using defaults", e);
			config = new EeConfig();
		}
		try {
			CurrencyMath.validate(config.denominations);
		} catch (IllegalArgumentException e) {
			EasyEconomyMod.LOGGER.error("bad denominations in config ({}), using defaults", e.getMessage());
			config.denominations = new EeConfig().denominations;
		}
		// every value an admin can type is checked; anything impossible is
		// replaced by the default with a loud log, never used silently
		EeConfig defaults = new EeConfig();
		if (config.maxBalance <= 0) {
			EasyEconomyMod.LOGGER.error("maxBalance must be positive ({}), using {}", config.maxBalance, defaults.maxBalance);
			config.maxBalance = defaults.maxBalance;
		}
		if (config.startingBalance < 0 || config.startingBalance > config.maxBalance) {
			long fallback = Math.min(defaults.startingBalance, config.maxBalance);
			EasyEconomyMod.LOGGER.error("startingBalance must be between 0 and maxBalance ({}), using {}",
					config.startingBalance, fallback);
			config.startingBalance = fallback;
		}
		if (config.minPayAmount < 1 || config.minPayAmount > config.maxBalance) {
			EasyEconomyMod.LOGGER.error("minPayAmount must be between 1 and maxBalance ({}), using {}",
					config.minPayAmount, defaults.minPayAmount);
			config.minPayAmount = defaults.minPayAmount;
		}
		if (config.autosaveMinutes < 1 || config.autosaveMinutes > 1440) {
			EasyEconomyMod.LOGGER.error("autosaveMinutes must be 1-1440 ({}), using {}",
					config.autosaveMinutes, defaults.autosaveMinutes);
			config.autosaveMinutes = defaults.autosaveMinutes;
		}
		if (config.marketTaxPercent < 0 || config.marketTaxPercent > 90) {
			EasyEconomyMod.LOGGER.error("marketTaxPercent must be 0-90 ({}), using 0", config.marketTaxPercent);
			config.marketTaxPercent = 0;
		}
		if (config.maxListingsPerPlayer < 1) {
			EasyEconomyMod.LOGGER.error("maxListingsPerPlayer must be at least 1 ({}), using {}",
					config.maxListingsPerPlayer, defaults.maxListingsPerPlayer);
			config.maxListingsPerPlayer = defaults.maxListingsPerPlayer;
		}
		if (config.currencySingular == null || config.currencySingular.isBlank()) {
			config.currencySingular = defaults.currencySingular;
		}
		if (config.currencyPlural == null || config.currencyPlural.isBlank()) {
			config.currencyPlural = defaults.currencyPlural;
		}
		net.minecraft.resources.Identifier baseId = net.minecraft.resources.Identifier.tryParse(config.currencyBaseItem == null ? "" : config.currencyBaseItem);
		if (baseId == null || net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(baseId) == net.minecraft.world.item.Items.AIR) {
			EasyEconomyMod.LOGGER.error("unknown currencyBaseItem ({}), coins fall back to {}",
					config.currencyBaseItem, defaults.currencyBaseItem);
			config.currencyBaseItem = defaults.currencyBaseItem;
		}
		if (config.packUrl == null || !config.packUrl.isBlank() && !config.packUrl.trim().matches("https?://\\S+")) {
			EasyEconomyMod.LOGGER.warn("packUrl is not an http(s) link, using the automatic download");
			config.packUrl = "";
		}
		config.packUrl = config.packUrl.trim();
		if (config.packServer == null) {
			config.packServer = new EeConfig.PackServer();
		}
		if (config.packServer.bind == null || config.packServer.bind.isBlank()) {
			config.packServer.bind = defaults.packServer.bind;
		}
		if (config.packServer.port < 1 || config.packServer.port > 65535) {
			EasyEconomyMod.LOGGER.error("pack server port must be 1-65535 ({}), using {}",
					config.packServer.port, defaults.packServer.port);
			config.packServer.port = defaults.packServer.port;
		}
	}

	public static void writeAtomic(Path target, String content) throws IOException {
		dev.easyeconomy.util.AtomicFiles.writeAtomic(target, content);
	}

	// Registry-backed item check for the admin gui's validation predicate.
	public static boolean itemExists(String id) {
		net.minecraft.resources.Identifier parsed = net.minecraft.resources.Identifier.tryParse(id == null ? "" : id);
		return parsed != null
				&& net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(parsed) != net.minecraft.world.item.Items.AIR;
	}

	// Saves a validated candidate as the live config file. The atomic write
	// means a crash mid-save can never leave a half-written json. Callers
	// reload (EasyEconomyMod.reloadAll) so the live object is the one
	// load() re-reads and re-clamps, never the hand-built candidate.
	public static void save(EeConfig candidate) throws IOException {
		Files.createDirectories(dir());
		writeAtomic(file(), ConfigDocument.render(candidate));
	}

	private static final String DEFAULT_CONFIG = ConfigDocument.DEFAULT_TEXT;
}
