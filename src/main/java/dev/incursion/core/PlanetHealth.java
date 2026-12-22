package dev.incursion.core;

import java.util.BitSet;

/**
 * Remembers which blocks a planet started with and keeps re-checking them a few at a time.
 * It never asks what removed a block, so weapons from any mod count.
 */
public final class PlanetHealth {
	@FunctionalInterface
	public interface SolidAt { boolean test(int x, int y, int z); }

	private final PlanetShape shape;
	private final BitSet original = new BitSet();
	private int total;
	private int cursor;
	private int missingThisPass;
	private int missing;

	public PlanetHealth(PlanetShape shape) { this.shape = shape; }

	public void remember(int x, int y, int z) {
		int i = shape.index(x, y, z);
		if (!original.get(i)) {
			original.set(i);
			total++;
		}
	}

	public void scan(int blocksToCheck, SolidAt world) {
		if (total == 0) return;
		for (int n = 0; n < blocksToCheck; n++) {
			int i = original.nextSetBit(cursor);
			if (i < 0) {
				missing = missingThisPass;
				missingThisPass = 0;
				cursor = 0;
				return;
			}
			if (!world.test(shape.x(i), shape.y(i), shape.z(i))) missingThisPass++;
			cursor = i + 1;
		}
	}

	/** Whether this spot was solid when the round began. */
	public boolean isOriginal(int x, int y, int z) { return shape.contains(x, y, z) && original.get(shape.index(x, y, z)); }

	public int total() { return total; }
	public double destroyedPercent() { return total == 0 ? 0 : 100.0 * missing / total; }
}
