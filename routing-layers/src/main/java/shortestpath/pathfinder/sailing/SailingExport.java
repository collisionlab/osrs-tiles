package shortestpath.pathfinder.sailing;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import net.runelite.api.Quest;
import net.runelite.api.Skill;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.SplitFlagMap;
import shortestpath.requirement.model.VarRequirement;
import shortestpath.sailing.BoatSpeed;
import shortestpath.sailing.SeaArea;

/**
 * The plugin's sailing layer as files for the routing layers' viewers (docs/routing-layers.md, "Sailing"): the sea
 * tile by tile ({@link #forEachSeaTile}, which the pyramids draw), {@code sailing/moorings.json}, each mooring's
 * stored legs in {@code sailing/legs/<id>.json}, and the moorings nearest each patch of sea in
 * {@code sailing/nearby.json}. Everything is read from the plugin's own data and classes; nothing is worked out here.
 * In the plugin's package to read the layer's package-private parts.
 */
public final class SailingExport
{
	private static final Gson JSON = new Gson();
	private static final SailingVessel.Kind[] KINDS = SailingVessel.Kind.values();
	private static final SeaArea[] AREAS = SeaArea.values();

	private SailingExport()
	{
	}

	/** Whether {@code collision} has a sailing layer. */
	public static boolean present(CollisionMap collision)
	{
		return SeaFlags.of(collision).present();
	}

	/** What a sea tile holds, as {@link #forEachSeaTile} reports it. */
	public interface SeaTile
	{
		/**
		 * @param area 0 for open water, else 1 + the restricted {@link SeaArea}'s ordinal
		 * @param fits a bit per boat kind (by ordinal) that can be there, with every part its kind takes
		 * @param wide a bit per boat kind for which the tile is wide: no hull check on it
		 */
		void accept(int x, int y, int area, int fits, int wide);
	}

	/** Every tile of the plugin's sea, on plane 0. */
	public static void forEachSeaTile(CollisionMap collision, SeaTile visitor)
	{
		SeaFlags flags = SeaFlags.of(collision);
		SailingVessel[] vessels = new SailingVessel[KINDS.length];
		for (SailingVessel.Kind kind : KINDS) vessels[kind.ordinal()] = SailingVessel.of(kind, BoatSpeed.ESTIMATED).fullyFitted();
		SplitFlagMap.RegionExtent extent = collision.regionExtent();
		for (int ry = extent.minY; ry <= extent.maxY; ry++)
		{
			for (int rx = extent.minX; rx <= extent.maxX; rx++)
			{
				for (int i = 0; i < 64 * 64; i++)
				{
					int x = rx * 64 + (i & 63), y = ry * 64 + (i >> 6), tile = WorldPointUtil.packWorldPoint(x, y, 0);
					if (!flags.contains(tile)) continue;
					SeaArea area = flags.area(tile);
					int fits = 0, wide = 0;
					for (SailingVessel.Kind kind : KINDS)
					{
						if (flags.water(vessels[kind.ordinal()], x, y)) fits |= 1 << kind.ordinal();
						if (flags.wide(kind, x, y)) wide |= 1 << kind.ordinal();
					}
					visitor.accept(x, y, area == null ? 0 : area.ordinal() + 1, fits, wide);
				}
			}
		}
	}

	/** The JSON files by path. */
	public static SortedMap<String, byte[]> files(CollisionMap collision)
	{
		SeaFlags flags = SeaFlags.of(collision);
		SortedMap<String, byte[]> files = new TreeMap<>();
		if (!flags.present()) return files;
		SailingLegs legs = flags.legs();
		files.put("sailing/moorings.json", bytes(moorings(flags, legs)));
		for (SailingMooring mooring : SailingMoorings.all())
		{
			files.put("sailing/legs/" + mooring.id() + ".json", bytes(legsFrom(mooring, legs)));
		}
		files.put("sailing/nearby.json", bytes(nearby(collision, flags)));
		return files;
	}

	/** The manifest's summary: counts, the docking range, the nearby patches' size, and each kind's legs. */
	public static JsonObject summary(CollisionMap collision)
	{
		SailingLegs legs = SeaFlags.of(collision).legs();
		JsonObject counts = new JsonObject();
		for (SailingVessel.Kind kind : KINDS)
		{
			int count = 0;
			for (SailingMooring from : SailingMoorings.all())
			{
				for (SailingMooring to : SailingMoorings.all()) count += stored(legs, kind, from, to).size();
			}
			counts.addProperty(name(kind), count);
		}
		JsonObject summary = new JsonObject();
		summary.addProperty("moorings", SailingMoorings.all().size());
		summary.addProperty("dockingRange", SailingMooring.DOCKING_RANGE);
		summary.addProperty("patch", SeaFlags.PATCH);
		summary.addProperty("inputs", SeaFlags.of(collision).inputs());
		summary.add("legs", counts);
		JsonArray areas = new JsonArray();
		for (SeaArea area : AREAS) areas.add(area.name().toLowerCase(Locale.ROOT));
		summary.add("areas", areas);
		return summary;
	}

	/**
	 * Every stored leg of {@code kind} from {@code from} to {@code to}: one per set of parts that changes the path. The
	 * plugin picks the cheapest a boat's parts allow, so asking for each set of parts finds them all.
	 */
	static List<SailingLegs.Leg> stored(SailingLegs legs, SailingVessel.Kind kind, SailingMooring from, SailingMooring to)
	{
		Map<SailingLegs.Leg, Boolean> found = new IdentityHashMap<>();
		List<SailingLegs.Leg> result = new ArrayList<>();
		if (from == to) return result;
		for (int parts = 0; parts < 1 << AREAS.length; parts++)
		{
			Set<SeaArea> areas = EnumSet.noneOf(SeaArea.class);
			for (SeaArea area : AREAS) if ((parts & 1 << area.ordinal()) != 0) areas.add(area);
			SailingLegs.Leg leg = legs.leg(SailingVessel.of(kind, BoatSpeed.FASTEST).withAreas(areas), from, to);
			if (leg != null && found.put(leg, Boolean.TRUE) == null) result.add(leg);
		}
		return result;
	}

	static JsonArray moorings(SeaFlags flags, SailingLegs legs)
	{
		JsonArray all = new JsonArray();
		for (SailingMooring mooring : SailingMoorings.all())
		{
			JsonObject row = new JsonObject();
			row.addProperty("id", mooring.id());
			row.addProperty("name", mooring.name());
			row.add("land", point(mooring.landTile()));
			row.add("berth", point(mooring.berthTile()));
			JsonArray vessels = new JsonArray();
			mooring.vessels().forEach(kind -> vessels.add(name(kind)));
			row.add("vessels", vessels);
			JsonObject skills = new JsonObject();
			for (Skill skill : Skill.values())
			{
				int level = mooring.requirements().getSkillLevels().get(skill);
				if (level > 0) skills.addProperty(skill.getName(), level);
			}
			row.add("skills", skills);
			JsonArray quests = new JsonArray();
			for (Quest quest : mooring.requirements().getQuests()) quests.add(quest.getName());
			row.add("quests", quests);
			JsonArray varbits = new JsonArray();
			for (VarRequirement varbit : mooring.requirements().getVarbits()) varbits.add(varbit.toString());
			row.add("varbits", varbits);
			if (mooring.dock() >= 0) row.addProperty("dock", mooring.dock());
			row.addProperty("shipwright", mooring.shipwright());
			// Per kind, with every part fitted: which tiles of the docking box the boat can cast off from, as a string
			// of 0 and 1 a row at a time from the box's south-west corner, and how many moorings it has legs to
			JsonObject castOff = new JsonObject(), legCounts = new JsonObject();
			int range = SailingMooring.DOCKING_RANGE, side = 2 * range + 1;
			int bx = WorldPointUtil.unpackWorldX(mooring.berthTile()), by = WorldPointUtil.unpackWorldY(mooring.berthTile());
			for (SailingVessel.Kind kind : KINDS)
			{
				SailingVessel vessel = SailingVessel.of(kind, BoatSpeed.ESTIMATED).fullyFitted();
				char[] box = new char[side * side];
				java.util.Arrays.fill(box, '0');
				for (int tile : flags.castOff(mooring, vessel))
				{
					int dx = WorldPointUtil.unpackWorldX(tile) - bx + range, dy = WorldPointUtil.unpackWorldY(tile) - by + range;
					box[dy * side + dx] = '1';
				}
				castOff.addProperty(name(kind), new String(box));
				int reached = 0;
				for (SailingMooring to : SailingMoorings.all()) if (!stored(legs, kind, mooring, to).isEmpty()) reached++;
				legCounts.addProperty(name(kind), reached);
			}
			row.add("castOff", castOff);
			row.add("legsTo", legCounts);
			all.add(row);
		}
		return all;
	}

	/**
	 * Every stored leg from {@code from}: per leg its kind, the mooring it docks at, its ticks at the fastest hull speed,
	 * the restricted areas it crosses (a bit per area), its turning-weighted cost, the boat's tile where it casts off and
	 * after each run (its corners), and its runs as {@code [heading, slowed, ticks]}.
	 */
	static JsonObject legsFrom(SailingMooring from, SailingLegs legs)
	{
		JsonArray all = new JsonArray();
		for (SailingVessel.Kind kind : KINDS)
		{
			for (SailingMooring to : SailingMoorings.all())
			{
				for (SailingLegs.Leg leg : stored(legs, kind, from, to))
				{
					JsonObject row = new JsonObject();
					row.addProperty("kind", name(kind));
					row.addProperty("to", to.id());
					row.addProperty("ticks", leg.ticks);
					row.addProperty("areas", leg.areas);
					row.addProperty("cost", leg.cost);
					row.addProperty("heading", leg.heading);
					row.add("corners", corners(leg));
					JsonArray runs = new JsonArray();
					for (int run : leg.runs)
					{
						JsonArray each = new JsonArray();
						each.add(run & (SailingMoves.HEADINGS - 1));
						each.add((run & 1 << 4) != 0 ? 1 : 0);
						each.add(run >>> 5);
						runs.add(each);
					}
					row.add("runs", runs);
					all.add(row);
				}
			}
		}
		JsonObject out = new JsonObject();
		out.addProperty("from", from.id());
		out.add("legs", all);
		return out;
	}

	// The leg's tiles where it casts off, where it turns and where it ends, as a flat [x, y, ...]: the line between
	// each is straight
	private static JsonArray corners(SailingLegs.Leg leg)
	{
		int[] tiles = SailingLegs.tiles(leg);
		JsonArray flat = new JsonArray();
		add(flat, tiles[0]);
		for (int i = 1; i < tiles.length; i++)
		{
			if (i + 1 < tiles.length && step(tiles[i - 1], tiles[i]) == step(tiles[i], tiles[i + 1])) continue;
			add(flat, tiles[i]);
		}
		return flat;
	}

	private static long step(int from, int to)
	{
		return (long) (WorldPointUtil.unpackWorldX(to) - WorldPointUtil.unpackWorldX(from)) << 32
			| (WorldPointUtil.unpackWorldY(to) - WorldPointUtil.unpackWorldY(from)) & 0xFFFFFFFFL;
	}

	/** The moorings each kind reaches quickest from each patch of sea, by the plugin's {@code nearby} entry. */
	static JsonObject nearby(CollisionMap collision, SeaFlags flags)
	{
		int patch = SeaFlags.PATCH;
		JsonArray patches = new JsonArray();
		SplitFlagMap.RegionExtent extent = collision.regionExtent();
		for (int py = extent.minY * 64 / patch; py < (extent.maxY + 1) * 64 / patch; py++)
		{
			for (int px = extent.minX * 64 / patch; px < (extent.maxX + 1) * 64 / patch; px++)
			{
				int tile = WorldPointUtil.packWorldPoint(px * patch, py * patch, 0);
				JsonArray row = new JsonArray();
				row.add(px);
				row.add(py);
				boolean any = false;
				for (SailingVessel.Kind kind : KINDS)
				{
					int[] ids = flags.nearby(kind, tile);
					any |= ids.length > 0;
					row.add(JSON.toJsonTree(ids));
				}
				if (any) patches.add(row);
			}
		}
		JsonObject out = new JsonObject();
		out.addProperty("patch", patch);
		JsonArray kinds = new JsonArray();
		for (SailingVessel.Kind kind : KINDS) kinds.add(name(kind));
		out.add("kinds", kinds);
		out.add("patches", patches);
		return out;
	}

	private static void add(JsonArray flat, int packed)
	{
		flat.add(WorldPointUtil.unpackWorldX(packed));
		flat.add(WorldPointUtil.unpackWorldY(packed));
	}

	private static JsonArray point(int packed)
	{
		JsonArray point = new JsonArray();
		point.add(WorldPointUtil.unpackWorldX(packed));
		point.add(WorldPointUtil.unpackWorldY(packed));
		point.add(WorldPointUtil.unpackWorldPlane(packed));
		return point;
	}

	static String name(SailingVessel.Kind kind)
	{
		return kind.name().toLowerCase(Locale.ROOT);
	}

	private static byte[] bytes(Object json)
	{
		return (JSON.toJson(json) + "\n").getBytes(StandardCharsets.UTF_8);
	}
}
