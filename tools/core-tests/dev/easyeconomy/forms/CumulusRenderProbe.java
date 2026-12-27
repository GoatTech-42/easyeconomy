package dev.easyeconomy.forms;

import org.geysermc.cumulus.form.Form;

import java.util.function.Consumer;

// Test-only door to the package-private renderer.
public final class CumulusRenderProbe {
	private CumulusRenderProbe() {
	}

	public static Form render(FormModel model, Consumer<Runnable> run) {
		return CumulusRender.render(model, run);
	}
}
