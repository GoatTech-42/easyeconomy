package dev.easyeconomy.forms;

import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.Form;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;

import java.util.function.Consumer;

// Turns a FormModel into a cumulus form. Only loaded when floodgate (and so
// cumulus) is present. Results are handed to `run`, which moves them onto
// the server thread: cumulus calls handlers on the network thread.
final class CumulusRender {
	private CumulusRender() {
	}

	static Form render(FormModel model, Consumer<Runnable> run) {
		return switch (model) {
			case FormModel.Menu m -> menu(m, run);
			case FormModel.Amount a -> a.max() > a.min() ? amount(a, run) : confirmOne(a, run);
			case FormModel.Confirm c -> confirm(c, run);
		};
	}

	private static Form menu(FormModel.Menu m, Consumer<Runnable> run) {
		SimpleForm.Builder b = SimpleForm.builder().title(m.title()).content(m.content());
		for (String label : m.buttons()) {
			b.button(label);
		}
		b.validResultHandler(r -> {
			int id = r.clickedButtonId();
			run.accept(() -> m.onPick().accept(id));
		});
		b.closedOrInvalidResultHandler(() -> {
			if (m.onClose() != null) {
				run.accept(m.onClose());
			}
		});
		return b.build();
	}

	private static Form amount(FormModel.Amount a, Consumer<Runnable> run) {
		CustomForm.Builder b = CustomForm.builder().title(a.title());
		if (a.info() != null && !a.info().isEmpty()) {
			b.label(a.info());
		}
		b.slider("Amount", a.min(), a.max(), 1, Math.max(a.min(), Math.min(a.max(), a.initial())));
		b.validResultHandler(r -> {
			int value = Math.round(r.asSlider());
			int clamped = Math.max(a.min(), Math.min(a.max(), value));
			run.accept(() -> a.onSubmit().accept(clamped));
		});
		b.closedOrInvalidResultHandler(() -> {
			if (a.onClose() != null) {
				run.accept(a.onClose());
			}
		});
		return b.build();
	}

	private static Form confirmOne(FormModel.Amount a, Consumer<Runnable> run) {
		String text = (a.info() == null ? "" : a.info() + "\n\n") + "Amount: " + a.min();
		ModalForm.Builder b = ModalForm.builder().title(a.title()).content(text).button1("Confirm").button2("Cancel");
		b.validResultHandler(r -> {
			if (r.clickedFirst()) {
				run.accept(() -> a.onSubmit().accept(a.min()));
			} else if (a.onClose() != null) {
				run.accept(a.onClose());
			}
		});
		b.closedOrInvalidResultHandler(() -> {
			if (a.onClose() != null) {
				run.accept(a.onClose());
			}
		});
		return b.build();
	}

	private static Form confirm(FormModel.Confirm c, Consumer<Runnable> run) {
		ModalForm.Builder b = ModalForm.builder().title(c.title()).content(c.text()).button1(c.yes()).button2(c.no());
		b.validResultHandler(r -> {
			Runnable next = r.clickedFirst() ? c.onYes() : c.onNo();
			if (next != null) {
				run.accept(next);
			}
		});
		b.closedOrInvalidResultHandler(() -> {
			if (c.onNo() != null) {
				run.accept(c.onNo());
			}
		});
		return b.build();
	}
}
