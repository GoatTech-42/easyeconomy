package dev.easyeconomy.forms;

import java.util.List;
import java.util.function.IntConsumer;

// Plain description of a bedrock form. No minecraft and no floodgate types,
// so the menu logic can be tested without a bedrock client and the same
// model renders to cumulus forms in CumulusRender. Callbacks run on the
// server thread (BedrockForms hops threads before calling them).
public sealed interface FormModel {
	// A list of buttons (SimpleForm). onPick gets the button index.
	// onClose runs when the player dismisses the form; it may be null.
	record Menu(String title, String content, List<String> buttons, IntConsumer onPick, Runnable onClose)
			implements FormModel {
	}

	// A number picker (CustomForm with a slider). Falls back to a yes/no
	// form when min == max, since a slider needs a range.
	record Amount(String title, String info, int min, int max, int initial, IntConsumer onSubmit, Runnable onClose)
			implements FormModel {
	}

	// A yes/no question (ModalForm).
	record Confirm(String title, String text, String yes, String no, Runnable onYes, Runnable onNo)
			implements FormModel {
	}
}
