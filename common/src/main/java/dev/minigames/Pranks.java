package dev.minigames;

import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

/** Harmless prank effects an admin can send (see {@link Admin#onPrank}). */
public final class Pranks {
	private Pranks() {
	}

	/** A random spooky sound: a creeper hiss, a ghast or an enderman. */
	public static void sound() {
		SoundEvent[] pick = {SoundEvents.CREEPER_PRIMED, SoundEvents.GHAST_SCREAM, SoundEvents.ENDERMAN_SCREAM};
		Sounds.game(pick[(int) (Math.random() * pick.length)], 1f, 1f);
	}
}
