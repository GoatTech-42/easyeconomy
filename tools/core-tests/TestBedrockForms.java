import dev.easyeconomy.forms.CumulusRenderProbe;
import dev.easyeconomy.forms.FormModel;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.Form;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.impl.FormDefinitions;

import java.util.ArrayList;
import java.util.List;

// Renders each FormModel to a real cumulus form, then feeds it the raw
// client responses a bedrock client sends (through cumulus's own decoder,
// the same call floodgate makes) and checks the model callbacks fire with
// the right values. Plain java, prints PASS or the first failure.
public final class TestBedrockForms {
	private static int checks;
	private static final List<String> log = new ArrayList<>();

	public static void main(String[] args) throws Exception {
		// ---- menu (SimpleForm)
		FormModel.Menu menu = new FormModel.Menu("Shop \u00b7 50", "Balance: 50 coins.",
				List.of("Blocks\n12 items.", "Valuables\n3 items."),
				i -> log.add("pick" + i), () -> log.add("closed"));
		Form f = CumulusRenderProbe.render(menu, Runnable::run);
		check("menu is a SimpleForm", f instanceof SimpleForm);
		SimpleForm sf = (SimpleForm) f;
		check("menu title", sf.title().equals("Shop \u00b7 50"));
		check("menu content", sf.content().equals("Balance: 50 coins."));
		check("menu has two buttons", sf.buttons().size() == 2);
		check("menu button text", sf.buttons().get(1).text().equals("Valuables\n3 items."));
		respond(f, "1");
		check("menu tap picks button 1", log.equals(List.of("pick1")));
		log.clear();
		respond(f, "null");
		check("menu dismiss runs onClose", log.equals(List.of("closed")));
		log.clear();

		// ---- thread hop: handlers must go through the executor
		List<Runnable> queued = new ArrayList<>();
		Form hop = CumulusRenderProbe.render(menu, queued::add);
		respond(hop, "0");
		check("handler is queued, not run inline", queued.size() == 1 && log.isEmpty());
		queued.get(0).run();
		check("queued handler then runs", log.equals(List.of("pick0")));
		log.clear();

		// ---- amount (CustomForm slider)
		FormModel.Amount amount = new FormModel.Amount("Diamond", "Buy: 100 coins each.", 1, 16, 1,
				n -> log.add("amount" + n), () -> log.add("closed"));
		Form a = CumulusRenderProbe.render(amount, Runnable::run);
		check("amount is a CustomForm", a instanceof CustomForm);
		check("amount title", a.title().equals("Diamond"));
		respond(a, "[null, 5.0]");
		check("slider value 5 submitted", log.equals(List.of("amount5")));
		log.clear();
		respond(a, "[null, 99.0]");
		check("slider value clamped to max", log.equals(List.of("amount16")));
		log.clear();
		respond(a, "null");
		check("amount dismiss runs onClose", log.equals(List.of("closed")));
		log.clear();

		// ---- amount with no range falls back to a yes/no form
		FormModel.Amount one = new FormModel.Amount("Netherite", "Limit left: 1.", 1, 1, 1,
				n -> log.add("amount" + n), () -> log.add("closed"));
		Form o = CumulusRenderProbe.render(one, Runnable::run);
		check("single amount is a ModalForm", o instanceof ModalForm);
		respond(o, "true");
		check("confirm yes buys 1", log.equals(List.of("amount1")));
		log.clear();
		respond(o, "false");
		check("confirm no cancels", log.equals(List.of("closed")));
		log.clear();

		// ---- confirm (ModalForm)
		FormModel.Confirm confirm = new FormModel.Confirm("Confirm", "Buy for 5 coins?", "Yes", "No",
				() -> log.add("yes"), () -> log.add("no"));
		Form c = CumulusRenderProbe.render(confirm, Runnable::run);
		check("confirm is a ModalForm", c instanceof ModalForm);
		respond(c, "true");
		check("yes runs onYes", log.equals(List.of("yes")));
		log.clear();
		respond(c, "false");
		check("no runs onNo", log.equals(List.of("no")));
		log.clear();
		respond(c, "null");
		check("dismiss counts as no", log.equals(List.of("no")));

		System.out.println("PASS " + checks + " checks");
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void respond(Form form, String raw) throws Exception {
		var def = (org.geysermc.cumulus.form.impl.FormDefinition) FormDefinitions.instance().definitionFor(form);
		def.handleFormResponse(form, raw);
	}

	private static void check(String name, boolean ok) {
		checks++;
		if (!ok) {
			System.out.println("FAIL: " + name + " log=" + log);
			System.exit(1);
		}
	}
}
