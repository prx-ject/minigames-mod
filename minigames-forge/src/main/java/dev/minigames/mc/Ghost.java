package dev.minigames.mc;

import java.util.UUID;

import com.mojang.authlib.GameProfile;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * The Herobrine prank's figure (Forge 1.20.1): a player that exists only in this client's world, so
 * nobody else (and not the server) ever sees it. It has no name tag and never moves on its own.
 */
public final class Ghost {
	private static final int ID = -0x4D47_0001;
	private static final ResourceLocation SKIN = new ResourceLocation("minigames", "textures/entity/herobrine.png");
	private static Figure figure;

	private Ghost() {
	}

	private static final class Figure extends RemotePlayer {
		Figure(ClientLevel level) {
			super(level, new GameProfile(UUID.fromString("4d470000-0000-4000-8000-00000000b001"), "Herobrine"));
		}

		@Override
		public ResourceLocation getSkinTextureLocation() {
			return SKIN;
		}

		@Override
		public boolean isSkinLoaded() {
			return true;
		}

		@Override
		public String getModelName() {
			return "default";
		}

		@Override
		public boolean isInvisibleTo(Player player) {
			return true; // hides the name tag; the body still draws
		}
	}

	/** True while the figure is standing in the current world. */
	public static boolean exists() {
		Minecraft mc = Minecraft.getInstance();
		if (figure != null && (figure.isRemoved() || figure.level() != mc.level)) figure = null;
		return figure != null;
	}

	public static void spawn(double x, double y, double z) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) return;
		remove();
		Figure f = new Figure(mc.level);
		f.moveTo(x, y, z, 0, 0);
		mc.level.addPlayer(ID, f);
		figure = f;
	}

	public static Vec3 pos() {
		return figure == null ? Vec3.ZERO : figure.position();
	}

	/** Turns head and body to stare at a point. */
	public static void face(Vec3 target) {
		if (figure == null) return;
		double dx = target.x - figure.getX(), dy = target.y - figure.getEyeY(), dz = target.z - figure.getZ();
		float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
		float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
		figure.setYRot(yaw);
		figure.setXRot(pitch);
		figure.setYHeadRot(yaw);
		figure.setYBodyRot(yaw);
		figure.yRotO = yaw;
		figure.xRotO = pitch;
		figure.yHeadRotO = yaw;
		figure.yBodyRotO = yaw;
	}

	public static void remove() {
		Minecraft mc = Minecraft.getInstance();
		if (figure != null && mc.level != null && figure.level() == mc.level) mc.level.removeEntity(figure.getId(), Entity.RemovalReason.DISCARDED);
		figure = null;
	}
}
