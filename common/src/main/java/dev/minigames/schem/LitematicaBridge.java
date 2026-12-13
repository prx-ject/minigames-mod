package dev.minigames.schem;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import dev.minigames.MinigamesClient;

/**
 * The one place that talks to Litematica, through reflection so the mod runs the same with or without it.
 * Everything here is optional: {@link #available()} is false when Litematica isn't installed, or when its
 * code has changed so much that a method we use is gone (then the feature switches itself off instead of
 * crashing). Placements go back and forth as Litematica's own placement JSON
 * ({@code SchematicPlacement.toJson / fromJson}), so origin, rotation, mirror and every sub-region come along.
 * Game thread only.
 */
public final class LitematicaBridge {
	/** A placement in this player's Litematica. handle is Litematica's own SchematicPlacement. */
	public record Placement(Object handle, String name, Path file, String hash, int x, int y, int z) {
	}

	private static boolean tried, ok;
	private static Method getManager, getAll, add, remove, toJson, fromJson, getName, getFile, getHash, getOrigin, baseDir;
	private static Method posX, posY, posZ;

	private LitematicaBridge() {
	}

	/** Litematica is installed and has everything this needs. */
	public static boolean available() {
		if (!tried) init();
		return ok;
	}

	private static void init() {
		tried = true;
		try {
			ClassLoader cl = LitematicaBridge.class.getClassLoader();
			Class<?> data = Class.forName("fi.dy.masa.litematica.data.DataManager", false, cl);
			Class<?> manager = Class.forName("fi.dy.masa.litematica.schematic.placement.SchematicPlacementManager", false, cl);
			Class<?> placement = Class.forName("fi.dy.masa.litematica.schematic.placement.SchematicPlacement", false, cl);
			getManager = data.getMethod("getSchematicPlacementManager");
			baseDir = data.getMethod("getSchematicsBaseDirectory");
			getAll = manager.getMethod("getAllSchematicsPlacements");
			add = manager.getMethod("addSchematicPlacement", placement, boolean.class);
			remove = manager.getMethod("removeSchematicPlacement", placement);
			toJson = placement.getMethod("toJson");
			fromJson = placement.getMethod("fromJson", JsonObject.class);
			getName = placement.getMethod("getName");
			getFile = placement.getMethod("getSchematicFile");
			getHash = placement.getMethod("getHashId");
			getOrigin = placement.getMethod("getOrigin");
			Class<?> pos = getOrigin.getReturnType();
			posX = pos.getMethod("getX");
			posY = pos.getMethod("getY");
			posZ = pos.getMethod("getZ");
			ok = true;
			MinigamesClient.LOGGER.info("Litematica found: schematic sharing is on");
		} catch (ClassNotFoundException e) {
			ok = false; // not installed: nothing to say
		} catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
			ok = false;
			MinigamesClient.LOGGER.warn("This Litematica version isn't supported for schematic sharing: {}", e.toString());
		}
	}

	private static Object manager() throws ReflectiveOperationException {
		return getManager.invoke(null);
	}

	/** This player's placements (empty without Litematica or outside a world). */
	public static List<Placement> placements() {
		List<Placement> out = new ArrayList<>();
		if (!available()) return out;
		try {
			Object m = manager();
			if (m == null) return out;
			for (Object p : new ArrayList<>((List<?>) getAll.invoke(m))) {
				Object file = getFile.invoke(p);
				if (!(file instanceof Path path)) continue; // an in-memory schematic: no file to share
				Object origin = getOrigin.invoke(p);
				Object hash = getHash.invoke(p);
				out.add(new Placement(p, displayName(String.valueOf(getName.invoke(p)), path), path, hash == null ? "" : hash.toString(),
						(int) posX.invoke(origin), (int) posY.invoke(origin), (int) posZ.invoke(origin)));
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			broke(e);
		}
		return out;
	}

	/** The placement as Litematica's JSON, minus the bits that only make sense on this computer. Null if it can't. */
	public static JsonObject shareJson(Placement p) {
		if (!available()) return null;
		try {
			Object o = toJson.invoke(p.handle());
			if (!(o instanceof JsonObject json)) return null;
			JsonObject copy = json.deepCopy();
			copy.remove("schematic");      // a path on this computer
			copy.remove("material_list");  // this player's own progress
			copy.remove("selected_region");
			copy.addProperty("name", p.name()); // "Unnamed" becomes the file's name
			return copy;
		} catch (ReflectiveOperationException | RuntimeException e) {
			broke(e);
			return null;
		}
	}

	/** Litematica's schematics folder (null if it can't say). */
	public static Path schematicsDir() {
		if (!available()) return null;
		try {
			return (Path) baseDir.invoke(null);
		} catch (ReflectiveOperationException | RuntimeException e) {
			broke(e);
			return null;
		}
	}

	/**
	 * Places a shared schematic file with the sharer's placement. A placement already here with the same id (an
	 * earlier share of the same one) is replaced. Returns null when it worked, or what went wrong.
	 */
	public static String place(Path file, JsonObject shared, String fallbackName) {
		if (!available()) return "Litematica isn't installed";
		try {
			JsonObject json = clean(shared, fallbackName);
			json.addProperty("schematic", file.toAbsolutePath().toString());
			Object m = manager();
			if (m == null) return "Join a world first";
			String hash = json.has("hash_code") ? json.get("hash_code").getAsString() : "";
			if (!hash.isEmpty()) {
				for (Object p : new ArrayList<>((List<?>) getAll.invoke(m))) {
					Object h = getHash.invoke(p);
					if (h != null && hash.equalsIgnoreCase(h.toString())) remove.invoke(m, p);
				}
			}
			Object placement = fromJson.invoke(null, json);
			if (placement == null) return "Litematica couldn't read that schematic";
			add.invoke(m, placement, true);
			return null;
		} catch (ReflectiveOperationException | RuntimeException e) {
			broke(e);
			return "Litematica couldn't place it (see the log)";
		}
	}

	/** Only the fields Litematica's placement JSON uses, with safe types, plus what fromJson insists on. */
	static JsonObject clean(JsonObject in, String fallbackName) {
		JsonObject out = new JsonObject();
		String name = str(in, "name");
		if (unnamed(name)) name = fallbackName;
		out.addProperty("name", name.length() > 64 ? name.substring(0, 64) : name);
		JsonArray origin = new JsonArray();
		JsonArray o = in.has("origin") && in.get("origin").isJsonArray() ? in.getAsJsonArray("origin") : new JsonArray();
		for (int i = 0; i < 3; i++) origin.add(o.size() > i && o.get(i).isJsonPrimitive() ? clampCoord(o.get(i).getAsDouble()) : 0);
		out.add("origin", origin);
		out.addProperty("rotation", pick(str(in, "rotation"), "NONE", "CLOCKWISE_90", "CLOCKWISE_180", "COUNTERCLOCKWISE_90"));
		out.addProperty("mirror", pick(str(in, "mirror"), "NONE", "LEFT_RIGHT", "FRONT_BACK"));
		out.addProperty("ignore_entities", bool(in, "ignore_entities", false));
		out.addProperty("enabled", bool(in, "enabled", true));
		out.addProperty("enable_render", bool(in, "enable_render", true));
		out.addProperty("render_enclosing_box", bool(in, "render_enclosing_box", true));
		out.addProperty("locked", bool(in, "locked", false));
		out.addProperty("locked_coords", in.has("locked_coords") && in.get("locked_coords").isJsonPrimitive() ? in.get("locked_coords").getAsInt() & 0xFF : 0);
		if (in.has("bb_color") && in.get("bb_color").isJsonPrimitive()) out.addProperty("bb_color", in.get("bb_color").getAsInt());
		String hash = str(in, "hash_code");
		if (hash.matches("[0-9a-fA-F-]{36}")) out.addProperty("hash_code", hash);
		// sub-regions: Litematica's own SubRegionPlacement JSON, passed on as it is
		JsonArray regions = new JsonArray();
		if (in.has("placements") && in.get("placements").isJsonArray()) {
			for (JsonElement e : in.getAsJsonArray("placements")) {
				if (e.isJsonObject() && regions.size() < 64) regions.add(e.deepCopy());
			}
		}
		out.add("placements", regions);
		return out;
	}

	/**
	 * The name to show for a placement: Litematica's own, unless the schematic was saved without one (blank or
	 * "Unnamed"), then the file's name without .litematic.
	 */
	static String displayName(String name, Path file) {
		if (!unnamed(name)) return name;
		String stem = file.getFileName().toString().replaceAll("(?i)\\.litematic$", "");
		return stem.isBlank() ? "Unnamed" : stem;
	}

	private static boolean unnamed(String name) {
		return name == null || name.isBlank() || name.trim().equalsIgnoreCase("unnamed") || name.equals("null");
	}

	private static int clampCoord(double v) {
		return (int) Math.max(-30_000_000, Math.min(30_000_000, v));
	}

	private static String str(JsonObject o, String key) {
		try {
			return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
		} catch (RuntimeException e) {
			return "";
		}
	}

	private static boolean bool(JsonObject o, String key, boolean def) {
		try {
			return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsBoolean() : def;
		} catch (RuntimeException e) {
			return def;
		}
	}

	private static String pick(String value, String... allowed) {
		for (String a : allowed) if (a.equals(value)) return a;
		return allowed[0];
	}

	/** Something we call has changed shape: switch sharing off for this session rather than keep failing. */
	private static void broke(Throwable e) {
		Throwable cause = e instanceof java.lang.reflect.InvocationTargetException ite && ite.getCause() != null ? ite.getCause() : e;
		MinigamesClient.LOGGER.warn("Litematica call failed", cause);
		if (e instanceof NoSuchMethodException || e instanceof IllegalAccessException || e instanceof ClassCastException) ok = false;
	}
}
