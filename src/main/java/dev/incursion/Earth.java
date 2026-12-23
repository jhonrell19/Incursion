package dev.incursion;

import dev.incursion.core.Globe;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

/**
 * The other Earth, standing in a real world as real blocks. It only ever fills air, remembers every
 * block it placed, and carries holes and new buildings along when it sinks.
 */
final class Earth {
	private static final String[] NAMES = {"air", "grass_block", "moss_block", "dirt", "stone", "deepslate", "smooth_sandstone",
			"snow_block", "packed_ice", "water", "blue_concrete", "white_stained_glass", "oak_log", "oak_log", "oak_log", "oak_leaves",
			"spruce_log", "spruce_log", "spruce_log", "spruce_leaves", "coal_ore", "iron_ore", "deepslate_gold_ore",
			"deepslate_diamond_ore", "glowstone", "crying_obsidian", "magma_block", "polished_deepslate", "smooth_red_sandstone"};

	private final ServerLevel level;
	private final Globe globe;
	private final int x0, z0;
	/** Height of the middle, wanted and per column. */
	private int middle;
	private final short[] middleOf;
	private final short[] floor;
	private final int[] order;
	private final BitSet mine;
	private final List<BlockState> palette = new ArrayList<>();
	private final Map<BlockState, Short> kinds = new IdentityHashMap<>();
	private final Random random = new Random();
	private int built, moving, watching, removed;
	private int total, missing;

	Earth(ServerLevel level, Globe globe, int x0, int z0, int middle) {
		this.level = level;
		this.globe = globe;
		this.x0 = x0;
		this.z0 = z0;
		this.middle = middle;
		for (int i = 0; i < Globe.KINDS; i++) {
			BlockState state = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(NAMES[i])).defaultBlockState();
			if (state.hasProperty(BlockStateProperties.PERSISTENT)) state = state.setValue(BlockStateProperties.PERSISTENT, true);
			if (i == Globe.LOG_X || i == Globe.PINE_X) state = state.setValue(BlockStateProperties.AXIS, Direction.Axis.X);
			if (i == Globe.LOG_Z || i == Globe.PINE_Z) state = state.setValue(BlockStateProperties.AXIS, Direction.Axis.Z);
			palette.add(state);
			kinds.putIfAbsent(state, (short) i);
		}
		int size = globe.size;
		middleOf = new short[size * size];
		floor = new short[size * size];
		mine = new BitSet(size * size * 384);
		order = IntStream.range(0, size * size).filter(c -> Math.hypot(x(c) + 0.5, z(c) + 0.5) < globe.half).boxed()
				.sorted(java.util.Comparator.comparingDouble(c -> Math.hypot(x(c), z(c)) + (c * 2654435761L >>> 20 & 15)))
				.mapToInt(Integer::intValue).toArray();
		moving = order.length;
	}

	private int x(int c) { return c % globe.size - globe.half; }
	private int z(int c) { return c / globe.size - globe.half; }
	private int column(int x, int z) {
		int lx = x - x0 + globe.half, lz = z - z0 + globe.half;
		return lx < 0 || lz < 0 || lx >= globe.size || lz >= globe.size ? -1 : lz * globe.size + lx;
	}
	private int mineIndex(int c, int wy) {
		int y = wy - level.getMinY();
		return y < 0 || y >= 384 ? -1 : c * 384 + y;
	}

	boolean build(long nanos) {
		long end = System.nanoTime() + nanos;
		while (built < order.length) {
			int c = order[built++];
			middleOf[c] = (short) middle;
			BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
			short ground = (short) level.getMinY();
			for (int wy = middle - globe.half - 1; wy > level.getMinY(); wy--) {
				if (!level.getBlockState(pos.set(x0 + x(c), wy, z0 + z(c))).isAir()) {
					ground = (short) wy;
					break;
				}
			}
			floor[c] = ground;
			for (int y = -globe.half; y < globe.half; y++) {
				short kind = globe.get(x(c), y, z(c));
				if (kind == Globe.AIR) continue;
				if (put(c, middle + y, kind)) total++;
				else globe.set(x(c), y, z(c), Globe.AIR);
			}
			if ((built & 7) == 0 && System.nanoTime() > end) return false;
		}
		return true;
	}
	double builtPart() { return built / (double) order.length; }

	private boolean put(int c, int wy, short kind) {
		int i = mineIndex(c, wy);
		if (i < 0) return false;
		BlockPos pos = new BlockPos(x0 + x(c), wy, z0 + z(c));
		if (!mine.get(i) && !level.getBlockState(pos).isAir()) return false;
		level.setBlock(pos, palette.get(kind), Planet.QUIET);
		mine.set(i);
		return true;
	}
	private void take(int c, int wy) {
		int i = mineIndex(c, wy);
		if (i < 0 || !mine.get(i)) return;
		mine.clear(i);
		level.setBlock(new BlockPos(x0 + x(c), wy, z0 + z(c)), Blocks.AIR.defaultBlockState(), Planet.QUIET);
	}

	/** Brings the plan up to date with the real blocks: holes, and things people built. */
	private void look(int c) {
		int x = x(c), z = z(c), flat = x * x + z * z;
		int outer = globe.radius + 9, inner = globe.radius - Globe.SHELL - 2;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int y = -globe.half; y < globe.half; y++) {
			int r = flat + y * y;
			short plan = globe.get(x, y, z);
			if (plan == Globe.AIR && (r > outer * outer || r < inner * inner)) continue;
			int wy = middleOf[c] + y, i = mineIndex(c, wy);
			if (i < 0) continue;
			boolean own = mine.get(i);
			if (plan != Globe.AIR && !own) continue;
			if (plan == Globe.AIR && wy <= floor[c]) continue;
			BlockState real = level.getBlockState(pos.set(x0 + x, wy, z0 + z));
			if (plan != Globe.AIR) {
				if (!real.isAir()) continue;
				globe.set(x, y, z, Globe.AIR);
				mine.clear(i);
				missing++;
			} else if (!real.isAir() && !(real.getBlock() instanceof LiquidBlock) && !real.hasBlockEntity()) {
				Short kind = kinds.get(real);
				if (kind == null) {
					if (palette.size() >= Short.MAX_VALUE) continue;
					kind = (short) palette.size();
					palette.add(real);
					kinds.put(real, kind);
				}
				globe.set(x, y, z, kind);
				mine.set(i);
				total++;
			}
		}
	}

	void watch(long nanos) {
		for (long end = System.nanoTime() + nanos; System.nanoTime() < end; watching = (watching + 1) % order.length) look(order[watching]);
	}

	boolean isMoving() { return moving < order.length; }
	void sinkTo(int newMiddle) {
		if (newMiddle == middle) return;
		middle = newMiddle;
		moving = 0;
	}
	int middle() { return middle; }
	/** Height of the middle at one place, which lags behind while the planet moves. */
	int middleAt(int x, int z) {
		int c = column(x, z);
		return c < 0 ? middle : middleOf[c];
	}

	void move(long nanos) {
		long end = System.nanoTime() + nanos;
		while (moving < order.length) {
			int c = order[moving++], old = middleOf[c];
			if (old != middle) {
				look(c);
				int x = x(c), z = z(c);
				for (int wy = Math.min(old, middle) - globe.half; wy < Math.max(old, middle) + globe.half; wy++) {
					short was = globe.get(x, wy - old, z), will = globe.get(x, wy - middle, z);
					if (was == will) continue;
					if (will == Globe.AIR) take(c, wy);
					else put(c, wy, will);
				}
				middleOf[c] = (short) middle;
			}
			if ((moving & 15) == 0 && System.nanoTime() > end) return;
		}
	}

	/** Takes the planet out of the world. */
	boolean remove(long nanos) {
		for (long end = System.nanoTime() + nanos; removed < order.length && System.nanoTime() < end; removed++) {
			int c = order[order.length - 1 - removed];
			for (int i = mine.nextSetBit(c * 384); i >= 0 && i < (c + 1) * 384; i = mine.nextSetBit(i + 1)) {
				level.setBlock(new BlockPos(x0 + x(c), level.getMinY() + i % 384, z0 + z(c)), Blocks.AIR.defaultBlockState(), Planet.QUIET);
			}
			mine.clear(c * 384, (c + 1) * 384);
		}
		return removed >= order.length;
	}

	/** Blasts a crater. Returns how much was hit. */
	int strike(int radius, boolean debris) {
		double dy = random.nextDouble() * 2 - 1, a = random.nextDouble() * Math.PI * 2, f = Math.sqrt(1 - dy * dy);
		int sx = (int) (Math.cos(a) * f * globe.radius), sy = (int) (dy * globe.radius), sz = (int) (Math.sin(a) * f * globe.radius);
		int hit = 0, fell = 0;
		for (int z = sz - radius; z <= sz + radius; z++) for (int x = sx - radius; x <= sx + radius; x++) {
			int c = column(x0 + x, z0 + z);
			if (c < 0) continue;
			for (int y = sy - radius; y <= sy + radius; y++) {
				if ((x - sx) * (x - sx) + (y - sy) * (y - sy) + (z - sz) * (z - sz) > radius * radius) continue;
				int wy = middleOf[c] + y, i = mineIndex(c, wy);
				if (i < 0 || !mine.get(i)) continue;
				BlockPos pos = new BlockPos(x0 + x, wy, z0 + z);
				BlockState state = level.getBlockState(pos);
				if (state.isAir() || state.is(Blocks.CRYING_OBSIDIAN)) continue;
				level.setBlock(pos, Blocks.AIR.defaultBlockState(), Planet.QUIET);
				hit++;
				if (debris && fell < 8 && !(state.getBlock() instanceof LiquidBlock) && random.nextInt(150) == 0) {
					fell++;
					String id = Planet.name(state);
					run("summon minecraft:falling_block " + (x0 + x + 0.5) + " " + wy + " " + (z0 + z + 0.5)
							+ " {BlockState:{id:\"" + id + "\",Name:\"" + id + "\"},Time:1,DropItem:0b,CancelDrop:1b}");
				}
			}
		}
		String where = (x0 + sx) + " " + (middle + sy) + " " + (z0 + sz);
		run("particle minecraft:explosion_emitter " + where + " 5 5 5 0 6 force");
		run("playsound minecraft:entity.generic.explode master @a " + where + " 12 0.6");
		return hit;
	}

	int coreLeft() {
		int left = 0;
		int m = middleAt(x0, z0);
		for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) {
			int cm = middleAt(x0 + x, z0 + z);
			if (level.getBlockState(new BlockPos(x0 + x, cm + y, z0 + z)).is(Blocks.CRYING_OBSIDIAN)) left++;
		}
		return left;
	}
	double destroyedPercent() { return total == 0 ? 0 : 100.0 * missing / total; }
	int total() { return total; }
	int blocks() { return mine.cardinality(); }

	/** First free height on the outside of the planet, over its middle. */
	int landing() {
		for (int y = globe.radius + 12; y > 0; y--) if (globe.get(0, y, 0) != Globe.AIR) return middle + y + 1;
		return middle + globe.radius;
	}
	/** Height of the original ground at a place. */
	int ground(int x, int z) {
		int c = column(x, z);
		return c < 0 ? level.getMinY() : floor[c];
	}
	boolean owns(BlockPos pos) {
		int c = column(pos.getX(), pos.getZ());
		int i = c < 0 ? -1 : mineIndex(c, pos.getY());
		return i >= 0 && mine.get(i);
	}
	private void run(String command) {
		Round.run(level.getServer(), "execute in " + level.dimension().identifier() + " run " + command);
	}
}
