package dev.easyeconomy.pack;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class TestPackHttp {
	private static int checks;

	private static void check(String name, boolean ok) {
		checks++;
		if (!ok) throw new AssertionError(name);
	}

	private static EmbeddedChannel channel() {
		return new EmbeddedChannel(new PackHttp(p -> p.equals("/easyeconomy/a.zip") ? new byte[] {1, 2, 3} : null));
	}

	private static ByteBuf bytes(String s) {
		return Unpooled.copiedBuffer(s, StandardCharsets.ISO_8859_1);
	}

	private static String drain(java.util.function.Supplier<Object> next) {
		StringBuilder out = new StringBuilder();
		for (Object o = next.get(); o != null; o = next.get()) {
			ByteBuf b = (ByteBuf) o;
			out.append(b.toString(StandardCharsets.ISO_8859_1));
			b.release();
		}
		return out.toString();
	}

	public static void main(String[] args) {
		for (String other : List.of("\u0010\u0000minecraft", "GET /other/pack/x.zip HTTP/1.1\r\n\r\n", "GET / HTTP/1.1\r\n\r\n",
				"x".repeat(20000))) {
			for (int step : new int[] {1, 7, other.length()}) {
				if (other.length() > 100 && step == 1) continue;
				var c = channel();
				for (int i = 0; i < other.length(); i += step) c.writeInbound(bytes(other.substring(i, Math.min(i + step, other.length()))));
				check("passed on unchanged, step " + step, drain(c::readInbound).equals(other) && c.pipeline().get(PackHttp.class) == null && c.isOpen());
				c.finishAndReleaseAll();
			}
		}
		for (int step : new int[] {1, 5, 100}) {
			var c = channel();
			String req = "GET /easyeconomy/a.zip HTTP/1.1\r\nHost: h\r\n\r\n";
			for (int i = 0; i < req.length(); i += step) c.writeInbound(bytes(req.substring(i, Math.min(i + step, req.length()))));
			String out = drain(c::readOutbound);
			check("served " + step, out.startsWith("HTTP/1.1 200 OK") && out.endsWith("\u0001\u0002\u0003") && !c.isOpen());
			check("slot freed", PackHttp.ACTIVE.get() == 0);
			check("no timer left", c.runScheduledPendingTasks() == -1);
		}
		var missing = channel();
		missing.writeInbound(bytes("GET /easyeconomy/b.zip HTTP/1.1\r\n\r\n"));
		check("404", drain(missing::readOutbound).startsWith("HTTP/1.1 404"));
		for (String big : List.of("GET /easyeconomy/" + "a".repeat(9000), "GET /easyeconomy/a.zip HTTP/1.1\r\nX: " + "a".repeat(9000) + "\r\n\r\n")) {
			var c = channel();
			c.writeInbound(bytes(big));
			check("oversized dropped unanswered", !c.isOpen() && drain(c::readOutbound).isEmpty() && PackHttp.ACTIVE.get() == 0);
		}
		var slow = channel();
		slow.writeInbound(bytes("GET /easyeconomy/a"));
		check("admitted on prefix", PackHttp.ACTIVE.get() == 1 && slow.isOpen());
		slow.advanceTimeBy(PackHttp.HEADER_SECONDS + 1, TimeUnit.SECONDS);
		slow.runScheduledPendingTasks();
		check("header deadline", !slow.isOpen() && PackHttp.ACTIVE.get() == 0);
		List<EmbeddedChannel> waiting = new ArrayList<>();
		for (int i = 0; i < PackHttp.MAX_REQUESTS; i++) {
			var c = channel();
			c.writeInbound(bytes("GET /easyeconomy/"));
			waiting.add(c);
		}
		var extra = channel();
		extra.writeInbound(bytes("GET /easyeconomy/"));
		check("cap counts incomplete requests", !extra.isOpen() && PackHttp.ACTIVE.get() == PackHttp.MAX_REQUESTS);
		var game = channel();
		game.writeInbound(bytes("\u0010\u0000game"));
		check("players unaffected at the cap", game.isOpen() && drain(game::readInbound).endsWith("game"));
		waiting.forEach(EmbeddedChannel::close);
		check("all slots freed", PackHttp.ACTIVE.get() == 0);
		System.out.println("pack http: " + checks + " checks passed");
	}
}
