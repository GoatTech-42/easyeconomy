package dev.easyeconomy.pack;

import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.config.EeConfig;
import dev.easyeconomy.currency.CurrencyItems;
import dev.easyeconomy.currency.CurrencyMath;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

// Builds the bedrock half of the pack work: easyeconomy-bedrock.mcpack and
// easyeconomy-geyser-mappings.json, written next to the java pack zip in
// the mod's data dir. With installIntoGeyser (default on) and geyser
// present, both are also copied into geyser's folders -
// config/Geyser-Fabric/packs and config/Geyser-Fabric/custom_mappings - so
// bedrock players get the menu icons and coin art with no manual steps.
// Geyser loads packs and mappings at startup only, so a changed file is
// logged as restart-needed. Geyser's enable-custom-content option must be
// on (its default); a config.yml that says otherwise gets a warning.
public final class BedrockPackBuilder {
	public static final String MCPACK_NAME = "easyeconomy-bedrock.mcpack";
	public static final String MAPPING_NAME = "easyeconomy-geyser-mappings.json";

	private BedrockPackBuilder() {
	}

	public record Built(Path mcpack, Path mapping, boolean mcpackChanged, boolean mappingChanged) {
	}

	public static Built build(Path dataDir, EeConfig config) throws Exception {
		List<Long> denoms = CurrencyMath.validate(config.denominations);
		String baseItem = BuiltInRegistries.ITEM.getKey(CurrencyItems.baseItem()).toString();
		String mapping = BedrockMapping.mappingJson(baseItem, denoms,
				config.currencySingular, config.currencyPlural);

		// texture bytes first: the manifest uuids derive from the content
		// hash, so any art or denomination change reads as a new pack to
		// bedrock clients (same idea as the java zip's stable sha1, but
		// bedrock caches by pack uuid, not by file hash)
		MessageDigest sha = MessageDigest.getInstance("SHA-256");
		byte[][] guiPngs = new byte[BedrockMapping.guiTextureStems().size()][];
		List<String> guiStems = BedrockMapping.guiTextureStems();
		for (int i = 0; i < guiStems.size(); i++) {
			// stem gui_back -> the java pack's textures/item/gui/back.png
			String source = guiStems.get(i).substring("gui_".length());
			guiPngs[i] = requiredResource(
					"/resourcepacks/gui/assets/easyeconomy/textures/item/gui/" + source + ".png");
			sha.update(guiPngs[i]);
		}
		byte[][] coinPngs = new byte[CurrencyMath.MAX_COIN_TIER + 1][];
		for (int tier = 0; tier <= CurrencyMath.MAX_COIN_TIER; tier++) {
			coinPngs[tier] = requiredResource(
					"/resourcepacks/gui/assets/easyeconomy/textures/item/coin_tier" + tier + ".png");
			sha.update(coinPngs[tier]);
		}
		byte[] packIcon = resourceBytes("/resourcepacks/gui/pack.png");
		if (packIcon != null) {
			sha.update(packIcon);
		}
		String itemTexture = BedrockMapping.itemTextureJson(denoms);
		sha.update(itemTexture.getBytes(StandardCharsets.UTF_8));
		byte[] hash = sha.digest();
		String manifest = BedrockMapping.manifestJson(
				BedrockMapping.contentUuid("header", hash),
				BedrockMapping.contentUuid("module", hash));

		Path mcpack = dataDir.resolve(MCPACK_NAME);
		Path tmp = mcpack.resolveSibling(MCPACK_NAME + ".tmp");
		Files.createDirectories(dataDir);
		try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(tmp))) {
			put(zip, "manifest.json", manifest.getBytes(StandardCharsets.UTF_8));
			if (packIcon != null) {
				put(zip, "pack_icon.png", packIcon);
			}
			put(zip, "textures/item_texture.json", itemTexture.getBytes(StandardCharsets.UTF_8));
			for (int i = 0; i < guiStems.size(); i++) {
				put(zip, "textures/items/" + guiStems.get(i) + ".png", guiPngs[i]);
			}
			for (int tier = 0; tier <= CurrencyMath.MAX_COIN_TIER; tier++) {
				put(zip, "textures/items/coin_tier" + tier + ".png", coinPngs[tier]);
			}
		}
		boolean mcpackChanged = !Files.exists(mcpack) || Files.mismatch(mcpack, tmp) != -1L;
		Files.move(tmp, mcpack, java.nio.file.StandardCopyOption.REPLACE_EXISTING);

		Path mappingFile = dataDir.resolve(MAPPING_NAME);
		byte[] mappingBytes = mapping.getBytes(StandardCharsets.UTF_8);
		boolean mappingChanged = !Files.exists(mappingFile)
				|| !java.util.Arrays.equals(Files.readAllBytes(mappingFile), mappingBytes);
		if (mappingChanged) {
			Files.write(mappingFile, mappingBytes);
		}
		EasyEconomyMod.LOGGER.info("bedrock pack built at {} (mapping {})", mcpack, mappingFile);
		return new Built(mcpack, mappingFile, mcpackChanged, mappingChanged);
	}

	// Copies the built files into geyser's folders. Skips quietly when
	// geyser is not installed (no config/Geyser-Fabric directory); warns
	// when the copy changed files (geyser reads them only at startup) or
	// when geyser's own config has custom content disabled.
	public static void installIntoGeyser(Built built) {
		Path geyserDir = FabricLoader.getInstance().getConfigDir().resolve("Geyser-Fabric");
		if (!Files.isDirectory(geyserDir)) {
			return;
		}
		boolean changed = false;
		try {
			Path packs = geyserDir.resolve("packs");
			Path mappings = geyserDir.resolve("custom_mappings");
			Files.createDirectories(packs);
			Files.createDirectories(mappings);
			changed |= copyIfDifferent(built.mcpack(), packs.resolve(MCPACK_NAME));
			changed |= copyIfDifferent(built.mapping(), mappings.resolve("easyeconomy.json"));
		} catch (Exception e) {
			EasyEconomyMod.LOGGER.warn("could not install the bedrock pack into geyser: {}", e.getMessage());
			return;
		}
		if (changed) {
			EasyEconomyMod.LOGGER.warn(
					"bedrock pack files were installed/updated under {}; restart the server for geyser to load them",
					geyserDir);
		}
		try {
			Path geyserConfig = geyserDir.resolve("config.yml");
			if (Files.isRegularFile(geyserConfig)) {
				for (String line : Files.readAllLines(geyserConfig)) {
					String trimmed = line.trim();
					if (trimmed.startsWith("enable-custom-content:") && trimmed.endsWith("false")) {
						EasyEconomyMod.LOGGER.warn(
								"geyser's enable-custom-content is off; bedrock players will not see the easyeconomy icons");
						break;
					}
				}
			}
		} catch (Exception e) {
			EasyEconomyMod.LOGGER.warn("could not check geyser's config.yml: {}", e.getMessage());
		}
	}

	private static boolean copyIfDifferent(Path from, Path to) throws Exception {
		byte[] data = Files.readAllBytes(from);
		if (Files.exists(to) && java.util.Arrays.equals(Files.readAllBytes(to), data)) {
			return false;
		}
		Files.write(to, data);
		return true;
	}

	private static byte[] requiredResource(String path) throws Exception {
		byte[] data = resourceBytes(path);
		if (data == null) {
			throw new IllegalStateException("missing bundled pack file: " + path);
		}
		return data;
	}

	private static byte[] resourceBytes(String path) throws Exception {
		try (InputStream in = BedrockPackBuilder.class.getResourceAsStream(path)) {
			return in == null ? null : in.readAllBytes();
		}
	}

	private static void put(ZipOutputStream zip, String name, byte[] data) throws Exception {
		ZipEntry entry = new ZipEntry(name);
		// fixed timestamps keep the zip byte-identical across server boots
		// when the content is unchanged, like the java pack zip
		entry.setTime(0L);
		zip.putNextEntry(entry);
		zip.write(data);
		zip.closeEntry();
	}
}
