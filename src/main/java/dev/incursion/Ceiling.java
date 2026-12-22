package dev.incursion;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.Arrays;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Random;

/**
 * The other world, hanging upside down over this one at full size. It is built from real blocks, so
 * it reaches the horizon and costs the game no more than ordinary land. Only a thin shell of the
 * surface is placed. Craters on the real planet are copied onto it.
 */
final class Ceiling {
	/** What the other world looks like past the edge of its planet, in its own coordinates. */
	interface Land {
		/** Highest filled block, or below -THICK if there is none. */
		int top(int x, int z);
		BlockState block(int x, int height, int z);
	}

	private static final int THICK = 4;
	private static final short EMPTY = Short.MIN_VALUE;
	private static final int BOTTOM_Y = 32, LAYERS = 224;

	private final Planet shown, viewer;
	private final Land land;
	private final int radius, side;
	private final short[] top, low, gapOf;
	private final BlockState[][] columns;
	private final int[] order;
	private final BitSet mine = new BitSet();
	private final Map<BlockState, BlockState> hanging = new IdentityHashMap<>();
	private final Random random = new Random();
	private int gap, built, topsDone, moving, watching;

	Ceiling(Planet shown, Planet viewer, Land land, int radius, int gap) {
		this.shown = shown;
		this.viewer = viewer;
		this.land = land;
		this.radius = radius;
		this.side = radius * 2;
		this.gap = gap;
		this.top = new short[side * side];
		this.low = new short[side * side];
		this.gapOf = new short[side * side];
		this.columns = new BlockState[side * side][];
		Arrays.fill(top, EMPTY);
		// Nearest first, with a ragged front, so every movement ripples outward.
		this.order = java.util.stream.IntStream.range(0, side * side)
				.filter(c -> Math.hypot(x(c) + 0.5, z(c) + 0.5) <= radius).boxed()
				.sorted(java.util.Comparator.comparingDouble(c -> Math.hypot(x(c), z(c)) + (c * 2654435761L >>> 20 & 15)))
				.mapToInt(Integer::intValue).toArray();
		this.moving = order.length;
		viewer.overhead = this;
	}

	private int x(int c) { return c % side - radius; }
	private int z(int c) { return c / side - radius; }

	/** Builds for up to the given time. Returns true when the whole ceiling is there. */
	boolean build(long nanos) {
		long end = System.nanoTime() + nanos;
		while (topsDone < order.length) {
			int c = order[topsDone++];
			top[c] = (short) findTop(c);
			if ((topsDone & 63) == 0 && System.nanoTime() > end) return false;
		}
		while (built < order.length) {
			int c = order[built++];
			gapOf[c] = (short) gap;
			load(c);
			place(c);
			if ((built & 63) == 0 && System.nanoTime() > end) return false;
		}
		return true;
	}

	/** Asks for a new distance between the two grounds. */
	boolean moveTo(int newGap) {
		if (newGap == gap) return false;
		gap = newGap;
		moving = 0;
		return true;
	}

	boolean isMoving() { return moving < order.length; }

	void move(long nanos) {
		long end = System.nanoTime() + nanos;
		while (moving < order.length) {
			int c = order[moving++];
			if (gapOf[c] != gap) shift(c, gap);
			if ((moving & 31) == 0 && System.nanoTime() > end) return;
		}
	}

	/** Compares the ceiling with the real planet, a few columns at a time. */
	void watch(int amount) {
		for (int n = 0; n < amount; n++) {
			int c = order[watching];
			watching = (watching + 1) % order.length;
			if (top[c] == EMPTY || !onPlanet(c)) continue;
			int now = findTop(c);
			if (now >= top[c]) continue;
			top[c] = (short) now;
			for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
				int nx = x(c) + dx + radius, nz = z(c) + dz + radius;
				if (nx < 0 || nz < 0 || nx >= side || nz >= side) continue;
				int near = nz * side + nx;
				if (columns[near] == null) continue;
				remove(near);
				load(near);
				place(near);
			}
		}
	}

	/** Knocks a hole in the ceiling and drops some of it. */
	void crumble() {
		int hit = order[random.nextInt(order.length * 2 / 3)], hole = 9 + random.nextInt(9);
		int fell = 0;
		for (int dz = -hole; dz <= hole; dz++) for (int dx = -hole; dx <= hole; dx++) {
			int nx = x(hit) + dx + radius, nz = z(hit) + dz + radius;
			if (dx * dx + dz * dz > hole * hole + random.nextInt(20) || nx < 0 || nz < 0 || nx >= side || nz >= side) continue;
			int c = nz * side + nx;
			if (columns[c] == null || columns[c].length == 0) continue;
			BlockState piece = columns[c][columns[c].length - 1];
			int y = Planet.GROUND_Y + gapOf[c] - top[c];
			remove(c);
			columns[c] = null;
			if (piece != null && fell < 10 && random.nextInt(30) == 0) {
				fell++;
				String id = Planet.name(piece);
				viewer.run("summon minecraft:falling_block " + (x(c) + 0.5) + " " + (y - 1) + " " + (z(c) + 0.5)
						+ " {BlockState:{id:\"" + id + "\",Name:\"" + id + "\"},Time:1,DropItem:0b,CancelDrop:1b}");
			}
		}
		viewer.run("particle minecraft:explosion_emitter " + x(hit) + " " + (Planet.GROUND_Y + gap - 4) + " " + z(hit)
				+ " 5 2 5 0 5 force");
	}

	/** Whether the ceiling put a block here, so nothing mistakes it for the ground. */
	boolean owns(int x, int y, int z) {
		int i = index(x, y, z);
		return i >= 0 && mine.get(i);
	}
	int blocks() { return mine.cardinality(); }

	// ---- one column ----

	private boolean onPlanet(int c) { return shown.shape.contains(-x(c) - 1, shown.shape.below(), z(c)); }

	private int findTop(int c) {
		int sx = -x(c) - 1, sz = z(c);
		if (!onPlanet(c)) return land.top(sx, sz);
		int from = top[c] == EMPTY ? shown.shape.above() - 1 : top[c];
		for (int h = from; h > -shown.shape.below(); h--) if (shown.isLand(sx, h, sz)) return h;
		return -shown.shape.below();
	}

	/** Reads the surface shell: deep enough to have no gaps next to lower neighbours. */
	private void load(int c) {
		int lowest = top[c];
		for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
			int nx = x(c) + dx + radius, nz = z(c) + dz + radius;
			if (nx >= 0 && nz >= 0 && nx < side && nz < side && top[nz * side + nx] != EMPTY) {
				lowest = Math.min(lowest, top[nz * side + nx]);
			}
		}
		low[c] = (short) (lowest - THICK + 1);
		BlockState[] column = new BlockState[top[c] - low[c] + 1];
		int sx = -x(c) - 1, sz = z(c);
		boolean planet = onPlanet(c);
		for (int i = 0; i < column.length; i++) {
			int h = low[c] + i;
			BlockState state;
			if (!planet) state = land.block(sx, h, sz);
			else state = h > -shown.shape.below() && shown.isLand(sx, h, sz)
					? shown.level.getBlockState(new BlockPos(sx, Planet.GROUND_Y + h, sz)) : null;
			column[i] = state == null || state.isAir() ? null : hanging.computeIfAbsent(state, this::hang);
		}
		columns[c] = column;
	}

	private void place(int c) {
		BlockState[] column = columns[c];
		for (int i = 0; i < column.length; i++) {
			if (column[i] != null) put(x(c), Planet.GROUND_Y + gapOf[c] - low[c] - i, z(c), column[i]);
		}
	}

	private void remove(int c) {
		BlockState[] column = columns[c];
		for (int i = 0; i < column.length; i++) take(x(c), Planet.GROUND_Y + gapOf[c] - low[c] - i, z(c));
	}

	private void shift(int c, int to) {
		BlockState[] column = columns[c];
		int down = gapOf[c] - to;
		if (column == null) return;
		for (int i = 0; i < column.length; i++) {
			// Clear a spot only if no block of this column moves into it.
			int next = i - down;
			if (next < 0 || next >= column.length || column[next] == null) {
				take(x(c), Planet.GROUND_Y + gapOf[c] - low[c] - i, z(c));
			}
		}
		gapOf[c] = (short) to;
		place(c);
	}

	private void put(int x, int y, int z, BlockState state) {
		int i = index(x, y, z);
		if (i < 0) return;
		BlockPos pos = new BlockPos(x, y, z);
		BlockState there = viewer.level.getBlockState(pos);
		if (there == state) {
			mine.set(i);
		} else if (mine.get(i) || there.isAir()) {
			// Never replaces the ground of the planet it hangs over.
			viewer.set(pos, state);
			mine.set(i);
		}
	}
	private void take(int x, int y, int z) {
		int i = index(x, y, z);
		if (i < 0 || !mine.get(i)) return;
		mine.clear(i);
		viewer.set(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
	}
	private int index(int x, int y, int z) {
		if (x < -radius || z < -radius || x >= radius || z >= radius || y < BOTTOM_Y || y >= BOTTOM_Y + LAYERS) return -1;
		return ((y - BOTTOM_Y) * side + z + radius) * side + x + radius;
	}

	/** Turns a block upside down. Anything that would fall, flow, or look wrong gets a solid stand-in. */
	private BlockState hang(BlockState state) {
		Block block = state.getBlock();
		if (block == Blocks.GRASS_BLOCK) return Blocks.MOSS_BLOCK.defaultBlockState();
		if (block == Blocks.LAVA) return Blocks.SHROOMLIGHT.defaultBlockState();
		if (block instanceof LiquidBlock) return Blocks.BLUE_ICE.defaultBlockState();
		if (block == Blocks.SAND) return Blocks.SMOOTH_SANDSTONE.defaultBlockState();
		if (block == Blocks.RED_SAND) return Blocks.SMOOTH_RED_SANDSTONE.defaultBlockState();
		if (block instanceof FallingBlock) return Blocks.ANDESITE.defaultBlockState();
		if (state.hasBlockEntity()) return null;
		state = state.mirror(Mirror.FRONT_BACK);
		if (state.hasProperty(BlockStateProperties.PERSISTENT)) return state.setValue(BlockStateProperties.PERSISTENT, true);
		if (state.hasProperty(BlockStateProperties.SLAB_TYPE)) {
			SlabType type = state.getValue(BlockStateProperties.SLAB_TYPE);
			return type == SlabType.DOUBLE ? state
					: state.setValue(BlockStateProperties.SLAB_TYPE, type == SlabType.TOP ? SlabType.BOTTOM : SlabType.TOP);
		}
		if (state.hasProperty(BlockStateProperties.STAIRS_SHAPE)) {
			return state.setValue(BlockStateProperties.HALF,
					state.getValue(BlockStateProperties.HALF) == Half.TOP ? Half.BOTTOM : Half.TOP);
		}
		return state.isCollisionShapeFullBlock(viewer.level, BlockPos.ZERO) ? state : null;
	}
}
