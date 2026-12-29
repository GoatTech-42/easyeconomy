package dev.easyeconomy.challenge;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;

/** Read-only indicator for Disable Dimensions v0.12. Never enforces access or writes rules. */
final class DimensionAccess {
	private static final Identifier CONFIG = Identifier.fromNamespaceAndPath("disable_dimensions", "config");
	private DimensionAccess() { }

	static String hint(MinecraftServer server, String dimension) {
		var dimensions = server.getCommandStorage().get(CONFIG).getListOrEmpty("dimensions");
		for (int i = 0; i < dimensions.size(); i++) {
			var rule = dimensions.getCompoundOrEmpty(i);
			if (!dimension.equals(rule.getStringOr("id", ""))) continue;
			// Only assert a lock for unconditional rules. The gate mod evaluates
			// its own per-player policy, including rules unknown to EasyEconomy.
			var conditions = rule.getList("conditions");
			if (conditions.isEmpty() || !conditions.get().isEmpty()) return "Portal rules apply";
			return rule.getBooleanOr("disabled", false) ? "Portal access locked" : "";
		}
		return "";
	}
}
