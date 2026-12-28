import dev.easyeconomy.config.ConfigDocument;
import dev.easyeconomy.config.ConfigRules;
import dev.easyeconomy.config.EeConfig;

import java.util.List;

// Plain java harness for the config gui's rules and the config file
// renderer. No server: ConfigRules is pure, and render() only touches
// strings. Pins render(defaults) to the shipped DEFAULT_CONFIG text so the
// gui-written file keeps the commented hand-editable layout forever, and
// walks the validation rules the gui relies on.
public final class TestConfigRules {
	private static int checks;

	public static void main(String[] args) {
		EeConfig defaults = new EeConfig();

		// ---- renderer ----
		check("render(defaults) is the default config text",
				ConfigDocument.render(defaults).equals(ConfigDocument.DEFAULT_TEXT));
		EeConfig renamed = defaults.copy();
		renamed.currencySingular = "credit";
		renamed.currencyPlural = "credits";
		String rendered = ConfigDocument.render(renamed);
		check("rendered singular", rendered.contains("\"currencySingular\": \"credit\","));
		check("rendered plural", rendered.contains("\"currencyPlural\": \"credits\","));
		check("rendered keeps comments", rendered.contains("// easyeconomy config"));
		EeConfig escaping = defaults.copy();
		escaping.currencySingular = "co\"in";
		check("quotes escaped", ConfigDocument.render(escaping).contains("\"currencySingular\": \"co\\\"in\","));
		EeConfig bedrockOff = defaults.copy();
		bedrockOff.bedrockPack.enabled = false;
		check("non-default bedrockPack written",
				ConfigDocument.render(bedrockOff).contains("\"bedrockPack\": {"));
		check("default bedrockPack omitted", !rendered.contains("\"bedrockPack\": {"));

		bedrockOff.bedrockForms = false;
		check("non-default bedrockForms survives an edit and save",
				ConfigDocument.render(bedrockOff.copy()).contains("\"bedrockForms\": false,"));

		// ---- copy ----
		EeConfig copy = defaults.copy();
		copy.startingBalance = 999;
		copy.packServer.port = 9999;
		check("copy does not alias the original",
				defaults.startingBalance == 50 && defaults.packServer.port == 8180);

		// ---- whole-candidate validation ----
		check("defaults valid", ConfigRules.check(new EeConfig(), id -> true) == null);
		EeConfig bad = new EeConfig();
		bad.maxBalance = 0;
		check("zero maxBalance rejected", ConfigRules.check(bad, id -> true) != null);
		bad = new EeConfig();
		bad.startingBalance = bad.maxBalance + 1;
		check("startingBalance above maxBalance rejected", ConfigRules.check(bad, id -> true) != null);
		bad = new EeConfig();
		bad.minPayAmount = 0;
		check("zero minPayAmount rejected", ConfigRules.check(bad, id -> true) != null);
		bad = new EeConfig();
		bad.autosaveMinutes = 1441;
		check("autosave above 1440 rejected", ConfigRules.check(bad, id -> true) != null);
		bad = new EeConfig();
		bad.autosaveMinutes = 0;
		check("zero autosave rejected", ConfigRules.check(bad, id -> true) != null);
		bad = new EeConfig();
		bad.maxListingsPerPlayer = 0;
		check("zero listings cap rejected", ConfigRules.check(bad, id -> true) != null);
		bad = new EeConfig();
		bad.currencySingular = "  ";
		check("blank currency name rejected", ConfigRules.check(bad, id -> true) != null);
		bad = new EeConfig();
		bad.currencySingular = "x".repeat(200);
		check("oversized currency name rejected", ConfigRules.check(bad, id -> true) != null);
		bad = new EeConfig();
		bad.currencyBaseItem = "not an item";
		check("broken item id rejected", ConfigRules.check(bad, id -> true) != null);
		bad = new EeConfig();
		bad.currencyBaseItem = "minecraft:missing";
		check("unknown item rejected by the predicate",
				ConfigRules.check(bad, id -> !id.endsWith("missing")) != null);
		bad = new EeConfig();
		bad.denominations = List.of(5L, 10L);
		check("denominations without 1 rejected", ConfigRules.check(bad, id -> true) != null);
		bad = new EeConfig();
		bad.packServer.port = 70000;
		check("bad port rejected", ConfigRules.check(bad, id -> true) != null);
		bad = new EeConfig();
		bad.packServer.bind = "has space";
		check("bind with a space rejected", ConfigRules.check(bad, id -> true) != null);

		// ---- chat parsing ----
		check("denominations parse", ConfigRules.parseDenominations("1 5 10 50 100")
				.equals(List.of(1L, 5L, 10L, 50L, 100L)));
		check("denominations parse with commas", ConfigRules.parseDenominations("1, 5,10")
				.equals(List.of(1L, 5L, 10L)));
		check("denominations sorted and deduped by validation",
				ConfigRules.parseDenominations("50 1 10").equals(List.of(1L, 10L, 50L)));
		checkParseFails("denominations junk", "1 5 fish");
		checkParseFails("denominations empty", "  ");
		checkParseFails("denominations negative", "1 -5");
		checkParseFails("denominations huge", "1 99999999999999999999999");
		checkParseFails("denominations duplicate", "1 5 5");
		checkParseFails("denominations missing 1", "5 10 50");

		check("long parse", ConfigRules.parseLong("42", 0, 100) == 42);
		checkParseFails("long junk", () -> ConfigRules.parseLong("4.2", 0, 100));
		checkParseFails("long overflow", () -> ConfigRules.parseLong("99999999999999999999", 0, Long.MAX_VALUE));
		checkParseFails("long above max", () -> ConfigRules.parseLong("101", 0, 100));
		checkParseFails("long below min", () -> ConfigRules.parseLong("-1", 0, 100));

		// ---- numeric field bounds and access ----
		EeConfig base = new EeConfig();
		check("maxBalance floor respects startingBalance",
				ConfigRules.minFor("maxBalance", base) == Math.max(1, Math.max(base.startingBalance, base.minPayAmount)));
		check("startingBalance ceiling is maxBalance",
				ConfigRules.maxFor("startingBalance", base) == base.maxBalance);
		check("autosave ceiling 1440", ConfigRules.maxFor("autosaveMinutes", base) == 1440);
		check("port ceiling 65535", ConfigRules.maxFor("packServer.port", base) == 65535);
		EeConfig num = new EeConfig();
		ConfigRules.setNumber(num, "autosaveMinutes", 10);
		check("setNumber/getNumber round-trip", ConfigRules.getNumber(num, "autosaveMinutes") == 10);
		ConfigRules.setNumber(num, "packServer.port", 1234);
		check("nested setNumber", num.packServer.port == 1234);
		ConfigRules.setString(num, "currencySingular", "  credit ");
		check("setString trims", num.currencySingular.equals("credit"));

		System.out.println("PASS " + checks + " assertions");
	}

	private static void checkParseFails(String name, String text) {
		checkParseFails(name, () -> ConfigRules.parseDenominations(text));
	}

	private static void checkParseFails(String name, Runnable r) {
		try {
			r.run();
			check(name + " should have failed", false);
		} catch (IllegalArgumentException expected) {
			check(name, true);
		}
	}

	private static void check(String name, boolean ok) {
		checks++;
		if (!ok) {
			System.out.println("FAIL: " + name);
			System.exit(1);
		}
	}
}
