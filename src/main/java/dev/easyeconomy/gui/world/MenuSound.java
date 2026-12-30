package dev.easyeconomy.gui.world;

import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

/** Feedback sent only to the player using the floating menu. */
enum MenuSound {
	OPEN(SoundEvents.BOOK_PAGE_TURN, .5f, 1.2f),
	CLOSE(SoundEvents.BOOK_PAGE_TURN, .4f, .9f),
	CLICK(SoundEvents.UI_BUTTON_CLICK, .25f, 1f),
	ON(SoundEvents.UI_BUTTON_CLICK, .25f, 1.2f),
	OFF(SoundEvents.UI_BUTTON_CLICK, .25f, .9f),
	TRADE(Holder.direct(SoundEvents.EXPERIENCE_ORB_PICKUP), .4f, 1f),
	SAVE(SoundEvents.NOTE_BLOCK_PLING, .4f, 1.4f),
	REFUSED(SoundEvents.NOTE_BLOCK_BASS, .5f, .7f),
	SILENT((Holder<SoundEvent>) null, 0, 0);

	private final Holder<SoundEvent> event;
	private final float volume;
	private final float pitch;

	MenuSound(SoundEvent event, float volume, float pitch) { this(Holder.direct(event), volume, pitch); }

	MenuSound(Holder<SoundEvent> event, float volume, float pitch) {
		this.event = event;
		this.volume = volume;
		this.pitch = pitch;
	}

	/** Game time each player last heard each sound, so repeats can't pile up. */
	private static final java.util.Map<ServerPlayer, long[]> LAST = new java.util.WeakHashMap<>();

	void play(ServerPlayer player) {
		if (event == null || player.connection == null || player.hasDisconnected()) return;
		long now = player.level().getGameTime();
		long[] last = LAST.computeIfAbsent(player, k -> new long[values().length]);
		int gap = this == OPEN || this == CLOSE ? 10 : 4;
		if (last[ordinal()] != 0 && now - last[ordinal()] >= 0 && now - last[ordinal()] < gap) return;
		last[ordinal()] = now;
		player.connection.send(new ClientboundSoundEntityPacket(event, SoundSource.UI, player, volume, pitch, player.getRandom().nextLong()));
	}
}
