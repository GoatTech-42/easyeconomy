package dev.easyeconomy.forms;

import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.BiPredicate;

// Sends native bedrock forms through floodgate. Floodgate and cumulus are
// compile-only, so every reference to them sits in Sender (loaded lazily)
// and the mod works unchanged when floodgate is absent: show() just
// returns false and the caller keeps the chest gui.
public final class BedrockForms {
	private static volatile Executor mainThread = Runnable::run;
	private static volatile BiPredicate<UUID, FormModel> sender = BedrockForms::floodgateSend;

	private BedrockForms() {
	}

	// Form results arrive on the network thread; the server thread executor
	// (server::execute) is set once the server has started.
	public static void setMainThread(Executor executor) {
		mainThread = executor == null ? Runnable::run : executor;
	}

	// Test hook: replaces the floodgate send. Pass null to restore it.
	public static void setSender(BiPredicate<UUID, FormModel> replacement) {
		sender = replacement == null ? BedrockForms::floodgateSend : replacement;
	}

	// True when the form was handed to the player's client.
	public static boolean show(UUID player, FormModel model) {
		try {
			return sender.test(player, model);
		} catch (Throwable t) {
			// a form problem must never break a menu: report false so the
			// caller falls back to the chest gui
			dev.easyeconomy.EasyEconomyMod.LOGGER.warn("bedrock form could not be sent, using the chest gui: {}", t.toString());
			return false;
		}
	}

	private static boolean floodgateSend(UUID player, FormModel model) {
		return Sender.send(player, model, mainThread::execute);
	}

	private static final class Sender {
		static boolean send(UUID player, FormModel model, java.util.function.Consumer<Runnable> run) {
			return org.geysermc.floodgate.api.FloodgateApi.getInstance().sendForm(player, CumulusRender.render(model, run));
		}
	}
}
