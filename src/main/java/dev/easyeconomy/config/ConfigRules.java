package dev.easyeconomy.config;

import dev.easyeconomy.currency.CurrencyMath;

import java.util.ArrayList;
import java.util.List;

import java.util.function.Predicate;

// Strict validation for admin edits (the in-game config gui). Pure java,
// no minecraft imports, so the core tests can exercise every rule. Where
// ConfigManager.load() clamps a hand-edited json back into shape, this
// class refuses: an admin looking at the gui gets an error and the old
// value stays, never a silent change. Every check runs against the whole
// candidate config, so cross-field rules (startingBalance <= maxBalance)
// hold no matter which single field was edited.
public final class ConfigRules {
	private ConfigRules() {
	}

	// sanity ceilings for the stepper editors; not config semantics, just
	// keeping dialed values in a range a human can reason about
	public static final long MAX_DIALABLE = 1_000_000_000_000L;
	public static final int MAX_LISTINGS_CAP = 10_000;
	public static final int MAX_DENOMINATIONS = 64;
	public static final int MAX_NAME_LENGTH = 32;

	// Returns null when the candidate is fully valid, else a short
	// player-facing reason. itemExists answers "is this a real, non-air
	// item id" (the registry lookup stays outside this pure class).
	public static String check(EeConfig c, Predicate<String> itemExists) {
		if (c == null) {
			return "no config";
		}
		String name = checkName(c.currencySingular);
		if (name != null) {
			return "currencySingular: " + name;
		}
		name = checkName(c.currencyPlural);
		if (name != null) {
			return "currencyPlural: " + name;
		}
		if (c.maxBalance < 1 || c.maxBalance > MAX_DIALABLE) {
			return "maxBalance must be between 1 and " + MAX_DIALABLE;
		}
		if (c.startingBalance < 0 || c.startingBalance > c.maxBalance) {
			return "startingBalance must be between 0 and maxBalance (" + c.maxBalance + ")";
		}
		if (c.minPayAmount < 1 || c.minPayAmount > c.maxBalance) {
			return "minPayAmount must be between 1 and maxBalance (" + c.maxBalance + ")";
		}
		if (c.autosaveMinutes < 1 || c.autosaveMinutes > 1440) {
			return "autosaveMinutes must be between 1 and 1440";
		}
		if (c.maxListingsPerPlayer < 1 || c.maxListingsPerPlayer > MAX_LISTINGS_CAP) {
			return "maxListingsPerPlayer must be between 1 and " + MAX_LISTINGS_CAP;
		}
		try {
			List<Long> denoms = CurrencyMath.validate(c.denominations);
			if (denoms.size() > MAX_DENOMINATIONS) {
				return "at most " + MAX_DENOMINATIONS + " denominations";
			}
		} catch (IllegalArgumentException e) {
			return "denominations: " + e.getMessage();
		}
		if (!looksLikeItemId(c.currencyBaseItem)) {
			return "currencyBaseItem is not an item id (like minecraft:paper)";
		}
		if (itemExists != null && !itemExists.test(c.currencyBaseItem)) {
			return "unknown item " + c.currencyBaseItem;
		}
		if (c.bedrockPack == null) {
			return "bedrockPack section missing";
		}
		if (c.packUrl == null || !c.packUrl.isEmpty() && (!c.packUrl.matches("https?://\\S+") || c.packUrl.length() > 2000)) {
			return "packUrl must be empty or an http(s) link without spaces";
		}
		if (c.packServer == null) {
			return "packServer section missing";
		}
		if (c.packServer.bind == null || c.packServer.bind.isBlank()
				|| c.packServer.bind.length() > 253 || c.packServer.bind.chars().anyMatch(Character::isWhitespace)) {
			return "packServer.bind must be a host or address without spaces";
		}
		if (c.packServer.port < 1 || c.packServer.port > 65535) {
			return "packServer.port must be between 1 and 65535";
		}
		return null;
	}

	private static String checkName(String value) {
		if (value == null || value.isBlank()) {
			return "must not be blank";
		}
		if (value.length() > MAX_NAME_LENGTH) {
			return "at most " + MAX_NAME_LENGTH + " characters";
		}
		for (int i = 0; i < value.length(); i++) {
			char ch = value.charAt(i);
			if (Character.isISOControl(ch)) {
				return "no control characters";
			}
		}
		return null;
	}

	// Plain-syntax check only (namespace:path, lowercase); existence is the
	// itemExists predicate's job.
	public static boolean looksLikeItemId(String value) {
		if (value == null) {
			return false;
		}
		int colon = value.indexOf(':');
		if (colon <= 0 || colon == value.length() - 1 || value.indexOf(':', colon + 1) >= 0) {
			return false;
		}
		return value.chars().allMatch(ch ->
				(ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '_' || ch == '-' || ch == '.' || ch == '/' || ch == ':');
	}

	// Parses a chat-typed denomination list ("1 5 10 50 100" or
	// "1,5,10,50,100"). Throws with a player-facing reason on any junk.
	public static List<Long> parseDenominations(String text) {
		if (text == null || text.isBlank()) {
			throw new IllegalArgumentException("type the values separated by spaces, like: 1 5 10 50 100");
		}
		String[] parts = text.trim().split("[,\\s]+");
		if (parts.length > MAX_DENOMINATIONS) {
			throw new IllegalArgumentException("at most " + MAX_DENOMINATIONS + " denominations");
		}
		List<Long> out = new ArrayList<>();
		for (String part : parts) {
			out.add(parseLong(part, 1, Long.MAX_VALUE));
		}
		try {
			return CurrencyMath.validate(out);
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException(e.getMessage());
		}
	}

	// Exact long parse, no partial reads, no overflow, bounds-checked.
	public static long parseLong(String text, long min, long max) {
		if (text == null) {
			throw new IllegalArgumentException("not a number");
		}
		String t = text.trim();
		if (!t.matches("-?\\d{1,18}")) {
			throw new IllegalArgumentException("not a whole number: " + clip(t));
		}
		long value;
		try {
			value = Long.parseLong(t);
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException("number too big: " + clip(t));
		}
		if (value < min || value > max) {
			throw new IllegalArgumentException("must be between " + min + " and " + max);
		}
		return value;
	}

	private static String clip(String t) {
		return t.length() > 24 ? t.substring(0, 24) + "..." : t;
	}

	// Bounds for the stepper editors, derived from the candidate the admin
	// is editing so cross-field rules can never be broken by dialing.
	public static long minFor(String field, EeConfig base) {
		return switch (field) {
			case "startingBalance" -> 0;
			case "maxBalance" -> Math.max(1, Math.max(base.startingBalance, base.minPayAmount));
			case "minPayAmount" -> 1;
			case "autosaveMinutes" -> 1;
			case "maxListingsPerPlayer" -> 1;
			case "packServer.port" -> 1;
			default -> 0;
		};
	}

	public static long maxFor(String field, EeConfig base) {
		return switch (field) {
			case "startingBalance" -> base.maxBalance;
			case "maxBalance" -> MAX_DIALABLE;
			case "minPayAmount" -> base.maxBalance;
			case "autosaveMinutes" -> 1440;
			case "maxListingsPerPlayer" -> MAX_LISTINGS_CAP;
			case "packServer.port" -> 65535;
			default -> MAX_DIALABLE;
		};
	}

	// Applies one numeric field to the candidate. Unknown keys are a bug,
	// not something an admin can reach, so they throw.
	public static void setNumber(EeConfig c, String field, long value) {
		switch (field) {
			case "startingBalance" -> c.startingBalance = value;
			case "maxBalance" -> c.maxBalance = value;
			case "minPayAmount" -> c.minPayAmount = value;
			case "autosaveMinutes" -> c.autosaveMinutes = (int) value;
			case "maxListingsPerPlayer" -> c.maxListingsPerPlayer = (int) value;
			case "packServer.port" -> c.packServer.port = (int) value;
			default -> throw new IllegalArgumentException("not a numeric field: " + field);
		}
	}

	public static long getNumber(EeConfig c, String field) {
		return switch (field) {
			case "startingBalance" -> c.startingBalance;
			case "maxBalance" -> c.maxBalance;
			case "minPayAmount" -> c.minPayAmount;
			case "autosaveMinutes" -> c.autosaveMinutes;
			case "maxListingsPerPlayer" -> c.maxListingsPerPlayer;
			case "packServer.port" -> c.packServer.port;
			default -> throw new IllegalArgumentException("not a numeric field: " + field);
		};
	}

	// Applies one chat-typed string field, with the checks that do not need
	// the registry. The whole-candidate check() runs afterwards regardless.
	public static void setString(EeConfig c, String field, String value) {
		switch (field) {
			case "currencySingular" -> c.currencySingular = value.trim();
			case "currencyPlural" -> c.currencyPlural = value.trim();
			case "currencyBaseItem" -> c.currencyBaseItem = value.trim();
			case "packServer.bind" -> c.packServer.bind = value.trim();
			default -> throw new IllegalArgumentException("not a text field: " + field);
		}
	}
}
