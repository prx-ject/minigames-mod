package dev.minigames;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/**
 * Every sound the mod plays goes through here, so the Settings tab's SOUNDS section (master volume
 * plus one switch per kind) applies everywhere.
 */
public final class Sounds {
	/** What a sound is for; each kind has its own on/off switch in Settings. */
	public enum Kind { UI_CLICK, YOUR_TURN, CHAT, MENTION, GAME, WIN_LOSE, INVITE }

	private Sounds() {
	}

	/** True if this kind is switched on and the master volume isn't 0. */
	public static boolean enabled(Kind kind) {
		MinigamesConfig cfg = MinigamesClient.config();
		if (cfg == null) return true;
		if (cfg.soundVolume <= 0) return false;
		// Do Not Disturb keeps invites and chat quiet (games still make their sounds)
		if (cfg.doNotDisturb && (kind == Kind.INVITE || kind == Kind.CHAT || kind == Kind.MENTION)) return false;
		return switch (kind) {
			case UI_CLICK -> cfg.soundClicks;
			case YOUR_TURN -> cfg.soundTurn;
			case CHAT -> cfg.soundChat;
			case MENTION -> cfg.soundMention;
			case GAME -> cfg.soundGame;
			case WIN_LOSE -> cfg.soundWinLose;
			case INVITE -> cfg.soundInvite;
		};
	}

	/** Plays a UI sound (no position) if its kind is on, scaled by the master volume. */
	public static void play(Kind kind, SoundEvent event, float pitch, float volume) {
		if (!enabled(kind)) return;
		MinigamesConfig cfg = MinigamesClient.config();
		float master = cfg == null ? 1f : cfg.soundVolume / 100f;
		float v = volume * master;
		if (v <= 0.001f) return;
		Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, v));
	}

	/** A button click in the mod's screens. */
	public static void click() {
		play(Kind.UI_CLICK, SoundEvents.UI_BUTTON_CLICK.value(), 1.0F, 0.25F);
	}

	/** The other player moved: it's my turn now. */
	public static void yourTurn() {
		play(Kind.YOUR_TURN, SoundEvents.UI_BUTTON_CLICK.value(), 1.6F, 0.4F);
	}

	/** Something that wants an answer in a game, such as a draw offer. */
	public static void gameAlert() {
		play(Kind.YOUR_TURN, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.4F, 0.25F);
	}

	/** The invite sound even with Do Not Disturb on (staff announcements and such). */
	public static void alert() {
		MinigamesConfig cfg = MinigamesClient.config();
		if (cfg != null && (cfg.soundVolume <= 0 || !cfg.soundInvite)) return;
		float v = 0.25F * (cfg == null ? 1f : cfg.soundVolume / 100f);
		Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.4F, v));
	}

	/** An invite arrived, or a match I was invited to has started. */
	public static void invite() {
		play(Kind.INVITE, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.4F, 0.25F);
	}

	/** A chat message arrived while the Chat tab isn't open. */
	public static void chatPing() {
		play(Kind.CHAT, SoundEvents.UI_BUTTON_CLICK.value(), 1.6F, 0.4F);
	}

	/** Someone wrote @me in chat. */
	public static void mention() {
		play(Kind.MENTION, SoundEvents.NOTE_BLOCK_BELL.value(), 1.7F, 0.35F);
	}

	/** A game effect (cards, pieces, Snake and Updraft). */
	public static void game(SoundEvent event, float pitch, float volume) {
		play(Kind.GAME, event, pitch, volume);
	}

	/** End-of-match sting: 1 win, 0 draw, -1 loss. */
	public static void sting(int outcome) {
		if (outcome > 0) play(Kind.WIN_LOSE, SoundEvents.PLAYER_LEVELUP, 1.25F, 0.35F);
		else if (outcome < 0) play(Kind.WIN_LOSE, SoundEvents.NOTE_BLOCK_BASS.value(), 0.6F, 0.6F);
		else play(Kind.WIN_LOSE, SoundEvents.NOTE_BLOCK_CHIME.value(), 1.0F, 0.35F);
	}
}
