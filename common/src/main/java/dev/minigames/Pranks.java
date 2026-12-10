package dev.minigames;

import dev.minigames.mc.Ghost;
import dev.minigames.mc.Mc;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Harmless prank effects an admin can send (see {@link Admin#onPrank}). Every timed one switches itself
 * off, and "Stop pranks" ends them all. Nothing here is saved, except Potato mode's real video settings,
 * which are written down first so they come back even if the game closes mid-prank.
 */
public final class Pranks {
	private static long dinnerboneUntil, hotbarUntil, potatoUntil, herobrineUntil;
	private static int hbCooldown, hbSeen, hbAge;
	/** CI screenshot check only: leave the figure alone. */
	public static boolean holdGhost;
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
			case "herobrine" -> {
				herobrineUntil = until;
				if (!Ghost.exists()) hbCooldown = 60; // first sighting about 3 seconds in
			}
			default -> {
			}
		}
		tick();
	}

	/** Ends every prank (the James ones too). */
	public static void stopAll() {
		MinigamesConfig.endPrank();
		dinnerboneUntil = hotbarUntil = potatoUntil = herobrineUntil = 0;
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
		herobrineTick(now < herobrineUntil && Mc.inWorld());
		boolean potato = now < potatoUntil;
		if (potato != potatoOn) {
			potatoOn = potato;
			if (potato) potatoStart();
			else restoreVideo();
		}
	}

	// ----- Herobrine: a figure at the edge of their view that stares, and vanishes once they look -----

	private static void herobrineTick(boolean on) {
		if (holdGhost) return;
		if (!on) {
			Ghost.remove();
			return;
		}
		Player p = Minecraft.getInstance().player;
		if (p == null) return;
		if (!Ghost.exists()) {
			if (--hbCooldown > 0) return;
			Vec3 spot = herobrineSpot(p);
			if (spot == null) {
				hbCooldown = 20;
				return;
			}
			Ghost.spawn(spot.x, spot.y, spot.z);
			hbSeen = hbAge = 0;
			return;
		}
		hbAge++;
		Vec3 eye = p.getEyePosition();
		Ghost.face(eye);
		Vec3 head = Ghost.pos().add(0, 1.6, 0);
		Vec3 to = head.subtract(eye);
		double dist = to.length();
		boolean looking = dist < 1e-3 || p.getViewVector(1f).dot(to.scale(1 / dist)) > 0.965; // within about 15 degrees
		hbSeen = looking || dist < 9 ? hbSeen + 1 : 0;
		if (hbSeen >= 3 || hbAge > 20 * 30) {
			if (hbSeen >= 3 && Math.random() < 0.35) Mc.playSoundId("minecraft:ambient.cave", 1f, false);
			Ghost.remove();
			hbCooldown = 20 * (8 + (int) (Math.random() * 15)); // back in 8 to 23 seconds
		}
	}

	/** A standing spot 14 to 24 blocks away, just inside the edge of their view. */
	private static Vec3 herobrineSpot(Player p) {
		Level level = p.level();
		Vec3 look = p.getViewVector(1f);
		double base = Math.atan2(look.z, look.x);
		for (int tries = 0; tries < 24; tries++) {
			double side = Math.random() < 0.5 ? -1 : 1;
			double ang = base + side * Math.toRadians(36 + Math.random() * 12);
			double d = 14 + Math.random() * 10;
			int bx = (int) Math.floor(p.getX() + Math.cos(ang) * d), bz = (int) Math.floor(p.getZ() + Math.sin(ang) * d);
			int ey = (int) Math.floor(p.getEyeY());
			for (int dy = 4; dy >= -8; dy--) {
				BlockPos feet = new BlockPos(bx, ey + dy, bz);
				if (solid(level, feet.below()) && !solid(level, feet) && !solid(level, feet.above())
						&& level.getFluidState(feet).isEmpty()) {
					return new Vec3(bx + 0.5, feet.getY(), bz + 0.5);
				}
			}
		}
		return null;
	}

	private static boolean solid(Level level, BlockPos pos) {
		return !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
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
