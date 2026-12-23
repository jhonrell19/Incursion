package dev.incursion.core;

import java.util.Random;

/**
 * A small Earth: a hollow ball of land with oceans, continents, climates, forests, ice caps and
 * clouds. Local coordinates have the middle of the planet at 0. Contains no Minecraft code.
 */
public final class Globe {
	/** Room outside the sea level for mountains, trees and clouds. */
	public static final int MARGIN = 17;
	public static final int SHELL = 12, SHAFT_X = 24, SHAFT_RADIUS = 4;

	public static final short AIR = 0, GRASS = 1, MOSS = 2, DIRT = 3, STONE = 4, DEEP = 5, SAND = 6, SNOW = 7, ICE = 8,
			WATER = 9, OCEAN = 10, CLOUD = 11, LOG_X = 12, LOG_Y = 13, LOG_Z = 14, LEAVES = 15, PINE_X = 16, PINE_Y = 17,
			PINE_Z = 18, NEEDLES = 19, COAL = 20, IRON = 21, GOLD = 22, DIAMOND = 23, GLOW = 24, CORE = 25, MAGMA = 26,
			LINING = 27, RED_SAND = 28, KINDS = 29;

	public final int radius, half, size;
	private final short[] cells;
	private final long seed;

	public Globe(int radius, long seed) {
		this.radius = radius;
		this.half = radius + MARGIN;
		this.size = half * 2;
		this.cells = new short[size * size * size];
		this.seed = seed;
		shape();
		forests();
		finish();
	}

	public int index(int x, int y, int z) { return ((z + half) * size + x + half) * size + y + half; }
	public boolean inside(int x, int y, int z) {
		return x >= -half && y >= -half && z >= -half && x < half && y < half && z < half;
	}
	public short get(int x, int y, int z) { return inside(x, y, z) ? cells[index(x, y, z)] : AIR; }
	public void set(int x, int y, int z, short kind) { cells[index(x, y, z)] = kind; }

	/** Height of the land above the sea in one direction. Negative is sea floor. */
	public double height(double dx, double dy, double dz) {
		double e = noise(dx, dy, dz, 1.7, 1) * 0.62 + noise(dx, dy, dz, 3.9, 2) * 0.27 + noise(dx, dy, dz, 8.3, 3) * 0.11;
		e = (e - 0.5) * 4.2 + 0.04;
		return e > 0 ? 0.6 + Math.pow(Math.min(e, 1.3), 1.5) * 8.5 : Math.max(-6, e * 6 - 0.6);
	}

	/** 0 is the ice cap and 1 is the equator. The axis is tilted, like Earth's. */
	private double warmth(double dx, double dy, double dz) {
		double pole = Math.abs(dx * 0.40 + dy * 0.18 + dz * 0.899);
		return 1 - pole * 1.12 + (noise(dx, dy, dz, 5, 4) - 0.5) * 0.35;
	}
	private double wet(double dx, double dy, double dz) { return noise(dx, dy, dz, 2.6, 5); }

	private void shape() {
		for (int z = -half; z < half; z++) for (int x = -half; x < half; x++) for (int y = -half; y < half; y++) {
			double px = x + 0.5, py = y + 0.5, pz = z + 0.5, r = Math.sqrt(px * px + py * py + pz * pz);
			if (r < radius - SHELL || r > radius + 16) continue;
			double dx = px / r, dy = py / r, dz = pz / r;
			if (r > radius + 11) {
				if (r >= radius + 14 && r < radius + 15.2) {
					double c = noise(dx + dz * 0.5, dy * 2.1, dz - dx * 0.5, 3.2, 6) * 0.65 + noise(dx, dy, dz, 9.5, 7) * 0.35;
					if (c > 0.60) set(x, y, z, CLOUD);
				}
				continue;
			}
			double h = height(dx, dy, dz), depth = radius + h - r, warm = warmth(dx, dy, dz);
			if (depth < 0) {
				if (r <= radius) set(x, y, z, warm < 0.13 && r > radius - 1.3 ? ICE : r < radius - 4.5 ? OCEAN : WATER);
				continue;
			}
			short kind;
			if (depth < 1.2) {
				boolean dry = warm > 0.62 && wet(dx, dy, dz) < 0.47;
				if (h < 0.2) kind = SAND;
				else if (warm < 0.13 || h > 8.6) kind = SNOW;
				else if (h > 6.6) kind = STONE;
				else if (dry) kind = wet(dx, dy, dz) < 0.36 ? RED_SAND : SAND;
				else if (h < 1.0) kind = SAND;
				else kind = dy > 0.45 ? GRASS : MOSS;
			} else if (depth < 3.8 && h > 0.2 && h < 6.6) {
				kind = DIRT;
			} else {
				kind = r < radius - SHELL + 4 ? DEEP : STONE;
				int roll = (int) (hash(x, y, z, 9) % 1000);
				if (roll < 14) kind = COAL;
				else if (roll < 25) kind = IRON;
				else if (roll < 30 && kind == DEEP) kind = GOLD;
				else if (roll < 34 && kind == DEEP) kind = DIAMOND;
				if (r < radius - SHELL + 1.1 && roll > 975) kind = GLOW;
			}
			set(x, y, z, kind);
		}
	}

	private void forests() {
		Random random = new Random(seed);
		int wanted = radius * radius / 4;
		for (int n = 0; n < wanted; n++) {
			double dy = random.nextDouble() * 2 - 1, a = random.nextDouble() * Math.PI * 2, f = Math.sqrt(1 - dy * dy);
			double dx = Math.cos(a) * f, dz = Math.sin(a) * f, h = height(dx, dy, dz), warm = warmth(dx, dy, dz);
			if (h < 1.3 || h > 6 || warm < 0.1 || wet(dx, dy, dz) < 0.5) continue;
			if (Math.abs(dx * radius - SHAFT_X) < 9 && Math.abs(dz * radius) < 9) continue;
			boolean pine = warm < 0.4;
			int tall = 4 + random.nextInt(3);
			// Trunks point away from the middle, so trees stand up everywhere on the planet.
			double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
			short log = (short) ((pine ? PINE_X : LOG_X) + (ay >= ax && ay >= az ? 1 : ax >= az ? 0 : 2));
			double top = radius + h + tall;
			for (int x = -3; x <= 3; x++) for (int y = -3; y <= 3; y++) for (int z = -3; z <= 3; z++) {
				double up = x * dx + y * dy + z * dz, d = x * x + y * y + z * z, side = Math.sqrt(Math.max(0, d - up * up));
				boolean leaf = pine ? up > -3 && side < 2.3 - (up + 3) * 0.33 : d <= 6.3 - (hash(x, y, z + n, 3) & 1);
				if (leaf) grow((int) Math.floor(dx * top) + x, (int) Math.floor(dy * top) + y, (int) Math.floor(dz * top) + z,
						pine ? NEEDLES : LEAVES);
			}
			for (double r = radius + h - 1; r < top; r += 0.5) {
				int x = (int) Math.floor(dx * r), y = (int) Math.floor(dy * r), z = (int) Math.floor(dz * r);
				short there = get(x, y, z);
				if (there == AIR || there == LEAVES || there == NEEDLES) set(x, y, z, log);
			}
		}
	}
	private void grow(int x, int y, int z, short kind) {
		if (inside(x, y, z) && get(x, y, z) == AIR) set(x, y, z, kind);
	}

	private void finish() {
		// A shaft from pole to pole lets people in from below and out at the top.
		for (int z = -SHAFT_RADIUS - 2; z <= SHAFT_RADIUS + 2; z++) for (int x = -SHAFT_RADIUS - 2; x <= SHAFT_RADIUS + 2; x++) {
			double d = Math.sqrt(x * x + z * z);
			if (d > SHAFT_RADIUS + 1.3) continue;
			for (int y = -half; y < half; y++) {
				short there = get(x + SHAFT_X, y, z);
				if (there != AIR) set(x + SHAFT_X, y, z, d <= SHAFT_RADIUS + 0.3 ? AIR : there == CLOUD ? AIR : LINING);
			}
		}
		for (int z = -7; z <= 7; z++) for (int x = -7; x <= 7; x++) for (int y = -7; y <= 7; y++) {
			double r = Math.sqrt(x * x + y * y + z * z);
			if (Math.abs(x) <= 1 && Math.abs(y) <= 1 && Math.abs(z) <= 1) set(x, y, z, CORE);
			else if (r < 6.6) set(x, y, z, (hash(x, y, z, 8) & 3) == 0 ? GLOW : MAGMA);
		}
	}

	private double noise(double x, double y, double z, double scale, int layer) {
		x = x * scale + layer * 31.7;
		y = y * scale + layer * 17.3;
		z = z * scale + layer * 53.9;
		int ix = (int) Math.floor(x), iy = (int) Math.floor(y), iz = (int) Math.floor(z);
		double fx = soft(x - ix), fy = soft(y - iy), fz = soft(z - iz);
		double low = mix(mix(at(ix, iy, iz, layer), at(ix + 1, iy, iz, layer), fx),
				mix(at(ix, iy, iz + 1, layer), at(ix + 1, iy, iz + 1, layer), fx), fz);
		double high = mix(mix(at(ix, iy + 1, iz, layer), at(ix + 1, iy + 1, iz, layer), fx),
				mix(at(ix, iy + 1, iz + 1, layer), at(ix + 1, iy + 1, iz + 1, layer), fx), fz);
		return mix(low, high, fy);
	}
	private static double soft(double t) { return t * t * (3 - 2 * t); }
	private static double mix(double a, double b, double t) { return a + (b - a) * t; }
	private double at(int x, int y, int z, int layer) { return (hash(x, y, z, layer) & 0xffff) / 65535.0; }
	private long hash(int x, int y, int z, int layer) {
		long h = seed * 31 + x * 0x9E3779B97F4A7C15L + y * 0xC2B2AE3D27D4EB4FL + z * 0x165667B19E3779F9L + layer * 0x27D4EB2F165667C5L;
		h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
		h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
		return (h ^ (h >>> 31)) & Long.MAX_VALUE;
	}
}
