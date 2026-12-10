package dev.minigames;

import dev.minigames.mc.Mc;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/**
 * Harmless prank effects an admin can send (see {@link Admin#onPrank}). Every timed one switches itself
 * off, and "Stop pranks" ends them all. Nothing here is saved, except Potato mode's real video settings,
 * which are written down first so they come back even if the game closes mid-prank.
 */
public final class Pranks {
	private static long dinnerboneUntil, hotbarUntil, potatoUntil;
	private static int nextShuffle;
	private static boolean potatoOn;

	/** Potato mode's look: render distance 2 and 10 FPS. */
	private static final int POTATO_DISTANCE = 2, POTATO_FPS = 10;

	private Pranks() {
	}

	/** A random spooky sound: a creeper hiss, a ghast or an enderman. */
	public static void sound() {
		SoundEvent[] pick = {SoundEvents.CREEPER_PRIMED, SoundEvents.GHAST_SCREAM, SoundEvents.ENDERMAN_SCREAM};
		Sounds.game(pick[(int) (Math.random() * pick.length)], 1f, 1f);
	}

	/** Any Minecraft sound by id, either "in their head" or a couple of blocks behind them. */
	public static void sound(String id, boolean behind, float pitch) {
		Mc.playSoundId(id, pitch, behind);
	}

	/** Starts a timed prank: "dinnerbone", "hotbar" or "potato". */
	public static void start(String effect, int seconds) {
		long until = MinigamesClient.now() + seconds * 1000L;
		switch (effect) {
			case "dinnerbone" -> dinnerboneUntil = until;
			case "hotbar" -> {
				hotbarUntil = until;
				nextShuffle = 0;
			}
			case "potato" -> potatoUntil = until;
			default -> {
			}
		}
		tick();
	}

	/** Ends every prank (the James ones too). */
	public static void stopAll() {
		MinigamesConfig.endPrank();
		dinnerboneUntil = hotbarUntil = potatoUntil = 0;
		tick();
	}

	/** Called by the render mixins: true while every mob and player should be drawn upside down. */
	public static boolean dinnerbone() {
		return MinigamesClient.now() < dinnerboneUntil;
	}

	/** Once per client tick. */
	public static void tick() {
		long now = MinigamesClient.now();
		if (now < hotbarUntil && Mc.inWorld()) {
			if (--nextShuffle <= 0) {
				int cur = Mc.hotbarSlot(), slot = (int) (Math.random() * 8);
				Mc.setHotbarSlot(slot >= cur ? slot + 1 : slot); // always a different slot
				nextShuffle = 20 + (int) (Math.random() * 40); // every 1 to 3 seconds
			}
		}
		boolean potato = now < potatoUntil;
		if (potato != potatoOn) {
			potatoOn = potato;
			if (potato) potatoStart();
			else restoreVideo();
		}
	}

	private static void potatoStart() {
		MinigamesConfig cfg = MinigamesClient.config();
		if (cfg == null) return;
		if (cfg.potatoSavedDistance < 0) { // keep the first saved values if a prank is re-sent
			cfg.potatoSavedDistance = Mc.renderDistance();
			cfg.potatoSavedFps = Mc.framerateLimit();
			cfg.save();
		}
		Mc.setRenderDistance(POTATO_DISTANCE);
		Mc.setFramerateLimit(POTATO_FPS);
	}

	/**
	 * Puts back the video settings Potato mode changed. Also runs once at start-up, in case the game was
	 * closed while the prank was on.
	 */
	public static void restoreVideo() {
		MinigamesConfig cfg = MinigamesClient.config();
		if (cfg == null || cfg.potatoSavedDistance < 0) return;
		Mc.setRenderDistance(cfg.potatoSavedDistance);
		Mc.setFramerateLimit(cfg.potatoSavedFps);
		Mc.saveOptions();
		cfg.potatoSavedDistance = cfg.potatoSavedFps = -1;
		cfg.save();
	}
}
