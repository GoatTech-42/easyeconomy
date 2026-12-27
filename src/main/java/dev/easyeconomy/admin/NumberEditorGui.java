package dev.easyeconomy.admin;

import dev.easyeconomy.config.ConfigManager;
import dev.easyeconomy.config.ConfigRules;
import dev.easyeconomy.config.EeConfig;
import dev.easyeconomy.gui.MenuGui;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Items;

import java.util.List;

// Stepper editor for one numeric config field, opened from AdminConfigGui.
// Same layout as the sell price picker: saturating +/- steppers, the value
// on display, confirm and back. The bounds come from ConfigRules against
// the live config, so cross-field rules (startingBalance <= maxBalance)
// hold no matter how the admin dials. Nothing changes until confirm, and
// confirm goes through AdminConfigGui.apply like every other edit.
public final class NumberEditorGui extends MenuGui {
	private static final int VALUE_DISPLAY = 13;
	private static final int BACK = 30;
	private static final int CONFIRM = 32;
	private static final int[] STEPPER_SLOTS = {
			9, 10, 11, 12, 14, 15, 16, 17, 18, 19, 20, 24, 25, 26 };
	private static final long[] STEPPER_DELTAS = {
			-1_000, -100, -10, -1, 1, 10, 100, 1_000,
			-1_000_000, -100_000, -10_000, 10_000, 100_000, 1_000_000 };

	private final String fieldKey;
	private final String fieldLabel;
	private final long min;
	private final long max;
	private final long value;
	private final String note;
	// generalized confirm/back pair for non-config numbers (the shop admin
	// gui): confirm returns true when the value was applied, and back leads
	// to the view the admin came from. both null on the config-field path.
	private final java.util.function.LongPredicate confirm;
	private final Runnable back;

	private NumberEditorGui(ServerPlayer player, String fieldKey, String fieldLabel,
			long value, long min, long max, String note) {
		this(player, fieldKey, fieldLabel, value, min, max, note, null, null);
	}

	private NumberEditorGui(ServerPlayer player, String fieldKey, String fieldLabel,
			long value, long min, long max, String note,
			java.util.function.LongPredicate confirm, Runnable back) {
		super(player, 4);
		this.fieldKey = fieldKey;
		this.fieldLabel = fieldLabel;
		this.min = min;
		this.max = max;
		this.value = clamp(value, min, max);
		this.note = note;
		this.confirm = confirm;
		this.back = back;
		fill();
	}

	public static void open(ServerPlayer player, String fieldKey, String fieldLabel,
			long value, long min, long max, String note) {
		if (!AdminConfigGui.allowed(player)) {
			player.sendSystemMessage(Component.literal("The EasyEconomy config gui needs operator permission."));
			return;
		}
		new NumberEditorGui(player, fieldKey, fieldLabel, value, min, max, note).open();
	}

	// Stepper editor for one number that is not an EeConfig field: confirm
	// and back decide what applying and leaving mean.
	public static void open(ServerPlayer player, String fieldLabel,
			long value, long min, long max, String note,
			java.util.function.LongPredicate confirm, Runnable back) {
		if (!AdminConfigGui.allowed(player)) {
			player.sendSystemMessage(Component.literal("The EasyEconomy config gui needs operator permission."));
			return;
		}
		new NumberEditorGui(player, null, fieldLabel, value, min, max, note, confirm, back).open();
	}

	@Override
	protected boolean formSupported() {
		return false;
	}

	@Override
	protected Component title() {
		return styledTitle(fieldLabel);
	}

	@Override
	protected void reopenSelf() {
		new NumberEditorGui(player, fieldKey, fieldLabel, value, min, max, note, confirm, back).open();
	}

	private void fill() {
		set(VALUE_DISPLAY, display(Items.IRON_NUGGET, "hash",
				fieldLabel + ": " + value,
				List.of("Between " + min + " and " + max + ".",
						"Dial with the arrows, then confirm.")));
		for (int i = 0; i < STEPPER_SLOTS.length; i++) {
			long delta = STEPPER_DELTAS[i];
			String name = (delta > 0 ? "+" : "-") + stepLabel(Math.abs(delta));
			set(STEPPER_SLOTS[i], display(Items.ARROW, delta > 0 ? "plus" : "minus", name, List.of()));
		}
		set(BACK, display(Items.ARROW, "back", confirm == null ? "Back to Config" : "Back", List.of("Nothing is changed yet.")));
		set(CONFIRM, display(Items.DYE.lime(), "confirm", "Set to " + value,
				List.of(confirm == null ? "Writes config.json and reloads." : "Writes shop.json and reloads.")));
	}

	@Override
	protected void onClick(int slot, int button, ContainerInput input) {
		if (!AdminConfigGui.allowed(player)) {
			player.closeContainer();
			player.sendSystemMessage(Component.literal("The EasyEconomy config gui needs operator permission."));
			return;
		}
		if (slot == BACK) {
			if (back != null) {
				back.run();
			} else {
				AdminConfigGui.open(player);
			}
			return;
		}
		for (int i = 0; i < STEPPER_SLOTS.length; i++) {
			if (slot == STEPPER_SLOTS[i]) {
				long adjusted = clamp(value + STEPPER_DELTAS[i], min, max);
				// re-dial with the clamped value: saturating, so a big step
				// can never wrap past a bound
				if (adjusted != value) {
					new NumberEditorGui(player, fieldKey, fieldLabel, adjusted, min, max, note, confirm, back).open();
				}
				return;
			}
		}
		if (slot != CONFIRM) {
			return;
		}
		if (confirm != null) {
			if (confirm.test(value) && back != null) {
				back.run();
			}
			return;
		}
		EeConfig candidate = ConfigManager.get().copy();
		ConfigRules.setNumber(candidate, fieldKey, value);
		if (AdminConfigGui.apply(player, candidate, fieldLabel + " is now " + value, note)) {
			AdminConfigGui.open(player);
		}
	}

	private static long clamp(long v, long min, long max) {
		return Math.max(min, Math.min(max, v));
	}

	private static String stepLabel(long step) {
		if (step >= 1_000_000) {
			return (step / 1_000_000) + "M";
		}
		if (step >= 1_000) {
			return (step / 1_000) + "k";
		}
		return Long.toString(step);
	}
}
