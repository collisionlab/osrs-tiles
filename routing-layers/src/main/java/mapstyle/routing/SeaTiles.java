package mapstyle.routing;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.sailing.SailingExport;
import shortestpath.pathfinder.sailing.SailingVessel;
import shortestpath.sailing.SeaArea;

/**
 * The plugin's sea, from its collision map's sailing layer, as three tile pyramids in the layout of
 * {@link ComponentTiles} (drawn by {@link SeaClassTiles}):
 * <ul>
 * <li>{@code sea-areas/}: each sea tile as open water or the restricted {@link SeaArea} it lies in;</li>
 * <li>{@code boat-reach/}: the set of boat kinds that can be on it, with every part their kind takes (the layer's
 * "fits" bits: the hull is clear facing some heading, and a berth reaches it);</li>
 * <li>{@code sea-wide/}: the set of kinds for which it is wide, so a move over it needs no hull check.</li>
 * </ul>
 */
public final class SeaTiles
{
	/** Open water, then the areas in the plugin's {@link SeaArea} order. */
	public static final String[] AREA_CLASSES = areaClasses();
	public static final int[] AREA_RGB = {0x4FA3E0, 0xB04CE0, 0x8FBF2A, 0x3FE0E0, 0x1F8F4A, 0xF0F4FF};
	/** Each set of kinds by bit set (raft 1, skiff 2, sloop 4), its kinds' names joined by {@code +}; 0 is none. */
	public static final String[] KIND_CLASSES = kindClasses();
	public static final int[] KIND_RGB = {0xD6457A, 0xF2B33D, 0xA0D94A, 0x3CC07A, 0x4060FF, 0xFF8C42, 0x8A6CF6, 0x2E9BD6};
	public static final int ALPHA = 150;

	private SeaTiles()
	{
	}

	private static String[] areaClasses()
	{
		String[] names = new String[SeaArea.values().length + 1];
		names[0] = "open";
		for (SeaArea area : SeaArea.values()) names[area.ordinal() + 1] = area.name().toLowerCase(Locale.ROOT);
		return names;
	}

	private static String[] kindClasses()
	{
		SailingVessel.Kind[] kinds = SailingVessel.Kind.values();
		String[] names = new String[1 << kinds.length];
		for (int set = 0; set < names.length; set++)
		{
			StringBuilder name = new StringBuilder();
			for (SailingVessel.Kind kind : kinds)
			{
				if ((set & 1 << kind.ordinal()) == 0) continue;
				if (name.length() > 0) name.append('+');
				name.append(kind.name().toLowerCase(Locale.ROOT));
			}
			names[set] = set == 0 ? "none" : name.toString();
		}
		return names;
	}

	/** The three pyramids' files by path. */
	public static SortedMap<String, byte[]> tiles(CollisionMap collision)
	{
		// Per map square of plane 0: 0 for no sea, else the class + 1
		Map<Long, byte[]> areas = new HashMap<>(), reach = new HashMap<>(), wide = new HashMap<>();
		SailingExport.forEachSeaTile(collision, (x, y, area, fits, wideFor) ->
		{
			int sx = x >> 6, sy = y >> 6;
			if (sx < ComponentTiles.ORIGIN_X || sy < ComponentTiles.ORIGIN_Y) return;
			long key = SeaClassTiles.key(0, sx, sy);
			int i = (y & 63) * 64 + (x & 63);
			areas.computeIfAbsent(key, k -> new byte[4096])[i] = (byte) (area + 1);
			reach.computeIfAbsent(key, k -> new byte[4096])[i] = (byte) (fits + 1);
			wide.computeIfAbsent(key, k -> new byte[4096])[i] = (byte) (wideFor + 1);
		});
		SortedMap<String, byte[]> files = new TreeMap<>();
		files.putAll(SeaClassTiles.pyramid("sea-areas", areas, SeaClassTiles.model(AREA_RGB, ALPHA)));
		files.putAll(SeaClassTiles.pyramid("boat-reach", reach, SeaClassTiles.model(KIND_RGB, ALPHA)));
		files.putAll(SeaClassTiles.pyramid("sea-wide", wide, SeaClassTiles.model(KIND_RGB, ALPHA)));
		return files;
	}

	/** The manifest's classes and colours for each pyramid. */
	public static void describe(JsonObject sailing)
	{
		sailing.add("seaAreas", classes(AREA_CLASSES, AREA_RGB));
		sailing.add("boatReach", classes(KIND_CLASSES, KIND_RGB));
		sailing.add("seaWide", classes(KIND_CLASSES, KIND_RGB));
	}

	private static JsonObject classes(String[] names, int[] rgb)
	{
		JsonObject classes = new JsonObject();
		JsonArray list = new JsonArray(), palette = new JsonArray();
		for (String name : names) list.add(name);
		for (int colour : rgb) palette.add(String.format("#%06x", colour));
		classes.add("classes", list);
		classes.add("palette", palette);
		return classes;
	}
}
