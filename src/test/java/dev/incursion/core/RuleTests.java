package dev.incursion.core;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/** Plain checks with no test library, so they run anywhere. */
public final class RuleTests {
	private static int passed;

	private static void check(boolean ok, String what) {
		if (!ok) throw new AssertionError("FAILED: " + what);
		passed++;
	}

	public static void main(String[] args) throws Exception {
		PlanetShape s = new PlanetShape(2, 32, 16);
		Set<Integer> seen = new HashSet<>();
		boolean roundTrip = true, mirrored = true;
		int inside = 0;
		for (int y = 0; y < s.height(); y++) for (int z = -32; z < 32; z++) for (int x = -32; x < 32; x++) {
			int i = s.index(x, y, z);
			seen.add(i);
			roundTrip &= s.x(i) == x && s.y(i) == y && s.z(i) == z;
			mirrored &= s.contains(x, y, z) == s.contains(-x - 1, y, z);
			if (s.contains(x, y, z)) inside++;
		}
		check(roundTrip, "index round trip");
		check(seen.size() == s.volume(), "every block has its own index");
		check(mirrored, "shape is the same when mirrored");
		check(!s.contains(31, 40, 31) && s.contains(31, 40, 0), "round outline");
		check(!s.contains(25, 2, 0) && s.contains(0, 2, 0), "bowl underside");

		boolean[] gone = new boolean[s.volume()];
		PlanetHealth h = new PlanetHealth(s);
		int[] order = new int[inside];
		int n = 0;
		for (int i = 0; i < s.volume(); i++) if (s.contains(s.x(i), s.y(i), s.z(i))) {
			h.remember(s.x(i), s.y(i), s.z(i));
			h.remember(s.x(i), s.y(i), s.z(i));
			order[n++] = i;
		}
		check(h.total() == inside, "blocks are counted once");
		PlanetHealth.SolidAt world = (x, y, z) -> !gone[s.index(x, y, z)];
		scanAll(h, world);
		check(h.destroyedPercent() == 0, "a whole planet has no damage");
		for (int i = 0; i < inside * 6 / 10 + 1; i++) gone[order[i]] = true;
		scanAll(h, world);
		check(h.destroyedPercent() >= 60 && h.destroyedPercent() < 60.1, "60% removed reads as 60%");
		java.util.Arrays.fill(gone, false);
		scanAll(h, world);
		check(h.destroyedPercent() == 0, "repaired blocks count again");
		check(new PlanetHealth(s).destroyedPercent() == 0, "an empty planet does not divide by zero");

		RoundRules r = new RoundRules(12000, 30, 60, true);
		check(!r.riftsOpen(3599) && r.riftsOpen(3600), "rifts open at 30%");
		check(r.outcome(100, 0, 27, 0, 27) == RoundRules.Outcome.NONE, "round goes on");
		check(r.outcome(100, 60, 27, 0, 27) == RoundRules.Outcome.B_SURVIVES, "A breaks by damage");
		check(r.outcome(100, 0, 27, 5, 0) == RoundRules.Outcome.A_SURVIVES, "B breaks by core");
		check(r.outcome(100, 60, 27, 60, 27) == RoundRules.Outcome.MUTUAL_DESTRUCTION, "both break");
		check(r.outcome(12000, 59.9, 1, 59.9, 1) == RoundRules.Outcome.IMPACT, "time runs out");
		check(r.outcome(12000, 0, 27, 60, 27) == RoundRules.Outcome.A_SURVIVES, "a last-tick win still counts");
		check(new RoundRules(100, 0, 60, false).outcome(1, 0, 0, 0, 0) == RoundRules.Outcome.NONE, "core can be off");
		check(RoundRules.clock(12000).equals("10:00") && RoundRules.clock(1).equals("0:01")
				&& RoundRules.clock(-5).equals("0:00"), "clock text");

		Orbit first0 = Orbit.at(0, 4), last = Orbit.at(1, 4), hit = Orbit.falling(1, 4);
		check(Math.abs(far(first0) - Orbit.FAR) < 1e-6 && Math.abs(far(last) - Orbit.NEAR) < 1e-6, "planet closes in");
		check(far(hit) < 7 && far(Orbit.falling(0, 4)) == far(last), "planet falls from where it was");
		boolean facing = true;
		for (int i = 0; i <= 100; i++) {
			Orbit o = Orbit.at(i / 100.0, 4);
			// Turn "down" the way the game turns a display, and check that it points back at the viewer.
			double p = Math.toRadians(o.pitch()), w = Math.toRadians(-o.yaw()), sz = -Math.sin(p);
			double dx = sz * Math.sin(w), dy = -Math.cos(p), dz = sz * Math.cos(w);
			facing &= -(dx * o.x() + dy * o.y() + dz * o.z()) / far(o) > 0.999;
		}
		check(facing, "its ground always faces you");

		Path f = Files.createTempDirectory("incursion").resolve("config/incursion.properties");
		Config first = Config.load(f);
		check(first.equals(Config.load(f)), "saved defaults load back the same");
		Files.writeString(f, "roundSeconds=5\nradiusChunks=999\ndepth=oops\n");
		Config odd = Config.load(f);
		check(odd.roundSeconds() == 30 && odd.radiusChunks() == 6 && odd.depth() == 32 && odd.sky().equals("world"), "bad settings are corrected");
		Files.writeString(f, "roundSeconds=60\n");
		Config.load(f);
		check(Files.readString(f).contains("roundSeconds=60") && Files.readString(f).contains("skyPlanet=true"),
				"new settings are added and old ones kept");
		Files.writeString(f, "radiusChunks=3\nheight=60\nenemyWorld=mirror\n");
		Config old = Config.load(f);
		check(old.radiusChunks() == 6 && old.height() == 60 && old.enemyWorld().equals("mirror") && old.mode().equals("auto") && old.equals(Config.load(f)),
				"old settings move to the bigger worlds, own choices stay");
		HangingEnd end = new HangingEnd(7, 160, 46, 48);
		boolean tops = true, clear = true;
		int pillars = 0;
		for (int z = -128; z < 128; z += 3) for (int x = -128; x < 128; x += 3) {
			int t = end.top(x, z);
			tops &= end.block(x, t, z) != HangingEnd.AIR && end.block(x, t + 1, z) == HangingEnd.AIR && t < 47 && t > -12;
			if (t > 15) pillars++;
		}
		for (int x = -50; x <= 50; x++) if (Math.abs(x) < 3 || Math.abs(x) > 45) clear &= end.top(x, 0) < 10;
		check(tops, "hanging land heights match its blocks");
		check(pillars > 40 && clear, "there are pillars, but none on the rifts");
		Files.writeString(f, "configVersion=3\nenemyWorld=end\nradiusChunks=3\n");
		check(Config.load(f).enemyWorld().equals("mirror") && Config.load(f).radiusChunks() == 3, "the End-like world is replaced once");
		Files.writeString(f, Files.readString(f).replace("enemyWorld=mirror", "enemyWorld=end"));
		check(Config.load(f).enemyWorld().equals("end"), "but it can be chosen again");

		long t = System.nanoTime();
		Globe g = new Globe(92, 12345);
		System.out.println("globe took " + (System.nanoTime() - t) / 1_000_000 + " ms");
		int[] count = new int[Globe.KINDS];
		int all = 0;
		for (int z = -g.half; z < g.half; z++) for (int x = -g.half; x < g.half; x++) for (int y = -g.half; y < g.half; y++) {
			count[g.get(x, y, z)]++;
			if (g.get(x, y, z) != Globe.AIR) all++;
		}
		System.out.println("globe has " + all + " blocks " + java.util.Arrays.toString(count));
		check(count[Globe.CORE] == 27, "the planet has a core");
		int land = 0, sea = 0;
		for (int i = 0; i < 5000; i++) {
			double y = 1 - 2 * (i + 0.5) / 5000, a = i * 2.399963, q = Math.sqrt(1 - y * y);
			if (g.height(Math.cos(a) * q, y, Math.sin(a) * q) > 0) land++; else sea++;
		}
		System.out.println("land " + land + " sea " + sea);
		check(land > 1200 && sea > 1200, "the planet has both land and sea");
		boolean shaft = true;
		for (int y = -g.half; y < g.half; y++) shaft &= g.get(Globe.SHAFT_X, y, 0) == Globe.AIR;
		check(shaft && g.get(Globe.SHAFT_X, 0, 0) == Globe.AIR, "the shaft goes all the way through");
		System.out.println(passed + " rule checks passed");
	}

	private static double far(Orbit o) { return Math.sqrt(o.x() * o.x() + o.y() * o.y() + o.z() * o.z()); }

	private static void scanAll(PlanetHealth h, PlanetHealth.SolidAt w) {
		for (int i = 0; i < 2 * (h.total() / 1000 + 2); i++) h.scan(1000, w);
	}
}
