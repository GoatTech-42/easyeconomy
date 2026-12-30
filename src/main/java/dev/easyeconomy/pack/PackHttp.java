package dev.easyeconomy.pack;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.Future;
import java.util.function.Function;

/**
 * Sits in front of the Minecraft protocol on each new connection. Only a request
 * that starts "GET /easyeconomy/" is handled; anything else, including another
 * mod's download on the same port, is passed on untouched and this handler
 * leaves the pipeline.
 *
 * Anyone who can reach the port can talk to this, so it is bounded: a request is
 * admitted or dropped as soon as the prefix matches, never buffers more than
 * {@link #MAX_REQUEST} bytes, and has a short deadline for its header and a
 * separate one for sending the answer.
 */
public final class PackHttp extends ChannelInboundHandlerAdapter {
	private static final byte[] OURS = "GET /easyeconomy/".getBytes(StandardCharsets.US_ASCII);
	static final int MAX_REQUEST = 8192;
	static final int MAX_REQUESTS = 32;
	static final int HEADER_SECONDS = 5;
	static final int SEND_SECONDS = 120;
	static final AtomicInteger ACTIVE = new AtomicInteger();

	/** The bytes to serve for a request path, or null for a 404. */
	private final Function<String, byte[]> files;
	private ByteBuf held;
	private int matched;
	private boolean admitted;
	private boolean done;
	private Future<?> deadline;

	public PackHttp(Function<String, byte[]> files) {
		this.files = files;
	}

	@Override
	public void channelRead(ChannelHandlerContext ctx, Object message) {
		if (!(message instanceof ByteBuf in)) {
			ctx.fireChannelRead(message);
			return;
		}
		if (done) {
			in.release();
			return;
		}
		if (!admitted) {
			while (matched < OURS.length && matched - heldBytes() < in.readableBytes()) {
				if (in.getByte(in.readerIndex() + matched - heldBytes()) != OURS[matched]) {
					pass(ctx, in);
					return;
				}
				matched++;
			}
		}
		if (heldBytes() + in.readableBytes() > MAX_REQUEST && matched == OURS.length) {
			in.release();
			drop(ctx);
			return;
		}
		if (held == null) {
			held = ctx.alloc().buffer(256, MAX_REQUEST);
		}
		held.writeBytes(in);
		in.release();
		if (matched < OURS.length) {
			return;
		}
		if (!admitted && !admit(ctx)) {
			return;
		}
		int end = headerEnd();
		if (end >= 0) {
			answer(ctx);
		}
	}

	private int heldBytes() {
		return held == null ? 0 : held.readableBytes();
	}

	private boolean admit(ChannelHandlerContext ctx) {
		if (ACTIVE.incrementAndGet() > MAX_REQUESTS) {
			ACTIVE.decrementAndGet();
			drop(ctx);
			return false;
		}
		admitted = true;
		// the game's read timeout never sees these bytes; our own deadlines replace it
		if (ctx.pipeline().get("timeout") != null) {
			ctx.pipeline().remove("timeout");
		}
		closeAfter(ctx, HEADER_SECONDS);
		return true;
	}

	private int headerEnd() {
		for (int i = held.readerIndex(); i + 3 < held.writerIndex(); i++) {
			if (held.getByte(i) == '\r' && held.getByte(i + 1) == '\n'
					&& held.getByte(i + 2) == '\r' && held.getByte(i + 3) == '\n') {
				return i;
			}
		}
		return -1;
	}

	/** Not ours: hand over every byte seen so far, in order, and step aside. */
	private void pass(ChannelHandlerContext ctx, ByteBuf in) {
		done = true;
		ByteBuf earlier = held;
		held = null;
		if (earlier != null) {
			ctx.fireChannelRead(earlier);
		}
		ctx.fireChannelRead(in);
		ctx.pipeline().remove(this);
	}

	private void drop(ChannelHandlerContext ctx) {
		done = true;
		releaseHeld();
		ctx.channel().close();
	}

	private void answer(ChannelHandlerContext ctx) {
		done = true;
		int lineEnd = held.indexOf(held.readerIndex(), held.writerIndex(), (byte) '\r');
		String[] parts = held.toString(held.readerIndex(), lineEnd - held.readerIndex(), StandardCharsets.ISO_8859_1).split(" ");
		releaseHeld();
		byte[] body = parts.length == 3 ? files.apply(parts[1]) : null;
		String status = body == null ? "404 Not Found" : "200 OK";
		if (body == null) {
			body = new byte[0];
		}
		byte[] head = ("HTTP/1.1 " + status + "\r\nContent-Type: application/zip\r\nContent-Length: " + body.length
				+ "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
		closeAfter(ctx, SEND_SECONDS);
		ctx.writeAndFlush(Unpooled.wrappedBuffer(head, body)).addListener(ChannelFutureListener.CLOSE);
	}

	private void closeAfter(ChannelHandlerContext ctx, int seconds) {
		cancelDeadline();
		deadline = ctx.executor().schedule(() -> {
			ctx.channel().close();
		}, seconds, TimeUnit.SECONDS);
	}

	private void cancelDeadline() {
		if (deadline != null) {
			deadline.cancel(false);
			deadline = null;
		}
	}

	private void releaseHeld() {
		if (held != null) {
			held.release();
			held = null;
		}
	}

	/** Runs on close and on removal; safe to run twice. */
	private void cleanUp() {
		done = true;
		releaseHeld();
		cancelDeadline();
		if (admitted) {
			admitted = false;
			ACTIVE.decrementAndGet();
		}
	}

	@Override
	public void handlerRemoved(ChannelHandlerContext ctx) {
		cleanUp();
	}

	@Override
	public void channelInactive(ChannelHandlerContext ctx) {
		cleanUp();
		ctx.fireChannelInactive();
	}
}
