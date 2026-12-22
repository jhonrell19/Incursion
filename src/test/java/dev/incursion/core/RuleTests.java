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

		Path f = Files.createTempDirectory("incursion").resolve("config/incursion.properties");
		Config first = Config.load(f);
		check(first.equals(Config.load(f)), "saved defaults load back the same");
		Files.writeString(f, "roundSeconds=5\nradiusChunks=999\ndepth=oops\n");
		Config odd = Config.load(f);
		check(odd.roundSeconds() == 30 && odd.radiusChunks() == 6 && odd.depth() == 32, "bad settings are corrected");
		System.out.println(passed + " rule checks passed");
	}

	private static void scanAll(PlanetHealth h, PlanetHealth.SolidAt w) {
		for (int i = 0; i < 2 * (h.total() / 1000 + 2); i++) h.scan(1000, w);
	}
}
