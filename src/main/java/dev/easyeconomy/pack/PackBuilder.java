package dev.easyeconomy.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.easyeconomy.EasyEconomyMod;
import dev.easyeconomy.currency.CurrencyMath;
import dev.easyeconomy.config.EeConfig;
import net.minecraft.DetectedVersion;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackType;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

// Builds easyeconomy-pack.zip from the pack tree under
// src/main/resources/resourcepacks/gui (crafted by tools/pack-art/gen_art.py):
// the vanilla-light gui skins drawn over chest menus through a font glyph,
// coin and menu-icon item models, the title badge glyph, and pack.mcmeta.
// The same tree is registered on clients as an always-enabled builtin pack
// (EasyEconomyClientPack), so the zip is only the fallback for clients
// without the mod: it goes in the server run dir so an admin can host it
// anywhere, and the built-in PackServer can serve it when enabled.
//
// Denominations are config-driven, so one small items/coin_<value>.json per
// denomination is generated here and pointed at the tier texture for its
// rank, replacing the static default-denomination files the builtin pack
// carries.
public final class PackBuilder {
	private static final int MAX_TIER = CurrencyMath.MAX_COIN_TIER;

	// everything under /resourcepacks/gui/ except pack.mcmeta, pack.png and
	// the config-driven coin item files, copied verbatim (real pack layout)
	private static final String[] STATIC_FILES = staticFiles();

	public record Built(Path zip, String sha1) {
	}

	public static Built build(Path outZip, EeConfig config) throws Exception {
		List<Long> denoms = CurrencyMath.validate(config.denominations);
		Path tmp = outZip.resolveSibling(outZip.getFileName() + ".tmp");
		Files.createDirectories(outZip.getParent());
		try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(tmp))) {
			put(zip, "pack.mcmeta", packMeta());
			byte[] icon = resourceBytes("/assets/easyeconomy/icon.png");
			if (icon != null) {
				put(zip, "pack.png", icon);
			}
			for (String file : STATIC_FILES) {
				byte[] data = resourceBytes("/resourcepacks/gui/" + file);
				if (data == null) {
					throw new IllegalStateException("missing bundled pack file: /resourcepacks/gui/" + file);
				}
				put(zip, file, data);
			}
			int tier = 0;
			for (long d : denoms) {
				String model = "easyeconomy:item/coin_tier" + Math.min(tier++, MAX_TIER);
				put(zip, "assets/easyeconomy/items/coin_" + d + ".json",
						("{\"model\":{\"type\":\"minecraft:model\",\"model\":\"" + model + "\"}}")
								.getBytes(StandardCharsets.UTF_8));
			}
		}
		Files.move(tmp, outZip, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		String sha1 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(Files.readAllBytes(outZip)));
		EasyEconomyMod.LOGGER.info("resource pack built at {} (sha1 {})", outZip, sha1);
		return new Built(outZip, sha1);
	}

	private static String[] staticFiles() {
		java.util.List<String> files = new java.util.ArrayList<>();
		files.add("assets/easyeconomy/font/gui.json");
		files.addAll(dev.easyeconomy.gui.world.WorldAssets.PACK_FILES);
		files.add("assets/easyeconomy/textures/font/gui_title.png");
		// no vanilla texture overrides: 26.3 draws menu labels before slot
		// items (extractLabels before extractSlots), so the gui glyph paints
		// its own wells and plain chests keep the vanilla look
		// every menu icon the bedrock mapping knows, so a new button can
		// never be left out of the java pack (v1.3.1 shipped without the
		// sell/plus/minus/confirm models and players saw missing textures)
		java.util.List<String> guiIcons = BedrockMapping.GUI_ICONS.stream().map(BedrockMapping.GuiIcon::model).toList();
		for (int rows = 1; rows <= 6; rows++) {
			files.add("assets/easyeconomy/textures/font/gui_bg_" + rows + ".png");
		}
		for (int tier = 0; tier <= MAX_TIER; tier++) {
			files.add("assets/easyeconomy/textures/item/coin_tier" + tier + ".png");
			files.add("assets/easyeconomy/models/item/coin_tier" + tier + ".json");
			files.add("assets/easyeconomy/items/coin_tier" + tier + ".json");
		}
		for (String icon : guiIcons) {
			files.add("assets/easyeconomy/textures/item/gui/" + icon + ".png");
			files.add("assets/easyeconomy/models/item/gui/" + icon + ".json");
			files.add("assets/easyeconomy/items/gui/" + icon + ".json");
		}
		return files.toArray(new String[0]);
	}

	// The fallback zip tops out at the running game's pack format and reaches
	// back to 1.21.4, so older clients coming in through ViaBackwards can load
	// it too: they need pack_format and supported_formats, newer ones read
	// min_format and max_format. The builtin pack's static pack.mcmeta
	// (src/main/resources/resourcepacks/gui/pack.mcmeta) is pinned by hand:
	// bump it when retargeting the mod to a newer Minecraft.
	private static byte[] packMeta() {
		int newest = DetectedVersion.BUILT_IN.packVersion(PackType.CLIENT_RESOURCES).major();
		JsonArray supported = new JsonArray();
		supported.add(OLDEST_PACK_FORMAT);
		supported.add(newest);
		JsonObject pack = new JsonObject();
		pack.addProperty("description", "easyeconomy gui skins and coin models");
		pack.addProperty("pack_format", OLDEST_PACK_FORMAT);
		pack.add("supported_formats", supported);
		pack.addProperty("min_format", OLDEST_PACK_FORMAT);
		pack.addProperty("max_format", newest);
		JsonObject root = new JsonObject();
		root.add("pack", pack);
		return root.toString().getBytes(StandardCharsets.UTF_8);
	}

	private static final int OLDEST_PACK_FORMAT = 46;

	private static byte[] resourceBytes(String path) throws Exception {
		try (InputStream in = PackBuilder.class.getResourceAsStream(path)) {
			return in == null ? null : in.readAllBytes();
		}
	}

	private static void put(ZipOutputStream zip, String name, byte[] data) throws Exception {
		ZipEntry entry = new ZipEntry(name);
		// fixed timestamps keep the zip byte-identical across server boots,
		// so the logged sha1 stays valid in server.properties
		entry.setTime(0L);
		zip.putNextEntry(entry);
		zip.write(data);
		zip.closeEntry();
	}
}
