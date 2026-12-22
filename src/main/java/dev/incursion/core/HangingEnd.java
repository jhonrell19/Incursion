package dev.incursion.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** The shape of an original End-like world: pale rolling ground with dark pillars and glowing tips. */
public final class HangingEnd {
	public static final int AIR = 0, GROUND = 1, PILLAR = 2, LIGHT = 3;
	private static final int CELL = 46;

	private record Pillar(int x, int z, double radius, int top) {}

	private final long seed;
	private final List<Pillar> pillars = new ArrayList<>();

	/** clearX is where the rift and the landing spot are, on both sides of the middle. */
	public HangingEnd(long seed, int blocks, int tallest, int clearX) {
		this.seed = seed;
		Random random = new Random(seed);
		int cells = blocks / CELL + 1;
		for (int cz = -cells; cz <= cells; cz++) for (int cx = -cells; cx <= cells; cx++) {
			int x = cx * CELL + random.nextInt(24) - 12, z = cz * CELL + random.nextInt(24) - 12;
			double radius = 3.2 + random.nextDouble() * 3.4;
			int top = (int) (tallest * (0.45 + 0.55 * random.nextDouble()));
			boolean near = Math.abs(z) < 14 && (Math.abs(x) < 10 || Math.abs(Math.abs(x) - clearX) < 14);
			if (!near && random.nextInt(8) > 0) pillars.add(new Pillar(x, z, radius, top));
		}
	}

	/** Ground height at a column, around 0. */
	public int ground(int x, int z) {
		double h = noise(x / 38.0, z / 38.0, 1) * 9 + noise(x / 13.0, z / 13.0, 2) * 3.4 - 6.2;
		// Flat terraces with sharp little cliffs between them.
		return (int) Math.floor(h);
	}

	public int block(int x, int h, int z) {
		if (h < ground(x, z)) return GROUND;
		for (Pillar p : pillars) {
			if (h > p.top) continue;
			double d = (x - p.x) * (x - p.x) + (z - p.z) * (z - p.z);
			if (h == p.top) {
				if (d <= 2) return LIGHT;
			} else if (d <= p.radius * p.radius) {
				return PILLAR;
			}
		}
		return AIR;
	}

	/** Highest filled block at a column. */
	public int top(int x, int z) {
		int top = ground(x, z) - 1;
		for (Pillar p : pillars) {
			double d = (x - p.x) * (x - p.x) + (z - p.z) * (z - p.z);
			if (d <= 2) top = Math.max(top, p.top);
			else if (d <= p.radius * p.radius) top = Math.max(top, p.top - 1);
		}
		return top;
	}

	private double noise(double x, double z, int layer) {
		int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
		double fx = x - ix, fz = z - iz;
		fx = fx * fx * (3 - 2 * fx);
		fz = fz * fz * (3 - 2 * fz);
		double a = dot(ix, iz, layer) * (1 - fx) + dot(ix + 1, iz, layer) * fx;
		double b = dot(ix, iz + 1, layer) * (1 - fx) + dot(ix + 1, iz + 1, layer) * fx;
		return a * (1 - fz) + b * fz;
	}
	private double dot(int x, int z, int layer) {
		long h = seed + layer * 7919L + x * 374761393L + z * 668265263L;
		h = (h ^ (h >>> 13)) * 1274126177L;
		return ((h ^ (h >>> 16)) & 0xffff) / 65535.0;
	}
}
