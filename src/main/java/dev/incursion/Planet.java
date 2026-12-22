package dev.incursion;

import dev.incursion.core.HangingEnd;
import dev.incursion.core.PlanetHealth;
import dev.incursion.core.PlanetShape;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.Random;

/** One planet: a dimension holding a copy of some land, centred on x=0, z=0. */
final class Planet {
	static final int GROUND_Y = 64;
	/** Chunks kept loaded and cleared in each direction. One more than the largest hanging world. */
	static final int EDGE = 9;
	/** Send to clients, but skip neighbour updates, drops, block-entity side effects and placement reactions. */
	private static final int QUIET = 2 | 16 | 32 | 256 | 512;

	final String letter;
	final ServerLevel level;
	final PlanetShape shape;
	final PlanetHealth health;
	private final Random random = new Random();
	private int coreLeft = 27;
	private int skippedChunks;
	/** The world hanging over this one, if there is one. */
	Ceiling overhead;

	BlockPos home = BlockPos.ZERO;
	BlockPos rift = BlockPos.ZERO;

	Planet(String letter, ServerLevel level, PlanetShape shape) {
		this.letter = letter;
		this.level = level;
		this.shape = shape;
		this.health = new PlanetHealth(shape);
	}

	String dimension() { return level.dimension().identifier().toString(); }
	private int worldY(int y) { return GROUND_Y - shape.below() + y; }
	BlockPos at(int x, int y, int z) { return new BlockPos(x, worldY(y), z); }

	// ---- preparing ----

	void keepLoaded(boolean loaded) {
		// Four parts, because one command may cover at most 256 chunks.
		int far = EDGE * 16;
		for (int x = -far; x <= 0; x += far) for (int z = -far; z <= 0; z += far) {
			run("forceload " + (loaded ? "add " : "remove ") + x + " " + z + " " + (x + far - 1) + " " + (z + far - 1));
		}
	}

	boolean isLoaded() {
		for (int x = -EDGE; x < EDGE; x++) for (int z = -EDGE; z < EDGE; z++) {
			if (!level.hasChunk(x, z)) return false;
		}
		return true;
	}

	void removeEntities() {
		run("kill @e[type=!minecraft:player,distance=0..]");
	}

	static int clearSteps() { return EDGE * 2 * EDGE * 2; }

	/** Empties one chunk. Sections that are already empty cost almost nothing. */
	void clear(int step) {
		int cx = step % (EDGE * 2) - EDGE, cz = step / (EDGE * 2) - EDGE;
		LevelChunk chunk = level.getChunk(cx, cz);
		LevelChunkSection[] sections = chunk.getSections();
		for (int i = 0; i < sections.length; i++) {
			if (sections[i].hasOnlyAir()) continue;
			int bottom = level.getMinY() + i * 16;
			for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
				BlockPos pos = new BlockPos(cx * 16 + x, bottom + y, cz * 16 + z);
				if (!level.getBlockState(pos).isAir()) set(pos, Blocks.AIR.defaultBlockState());
			}
		}
	}

	int copySteps() {
		return shape.radiusChunks() * 2 * shape.radiusChunks() * 2 * ((shape.height() + 15) / 16);
	}

	/**
	 * Copies one 16x16x16 piece. Source chunks that aren't loaded stay empty, so the original
	 * world is only ever read and never made to generate new land.
	 */
	void copy(int step, ServerLevel source, BlockPos centre, boolean mirror) {
		int side = shape.radiusChunks() * 2;
		int cx = step % side - shape.radiusChunks();
		int cz = step / side % side - shape.radiusChunks();
		int bottom = step / side / side * 16;
		int top = Math.min(bottom + 16, shape.height());

		int fromChunkX = (centre.getX() >> 4) + (mirror ? -cx - 1 : cx);
		int fromChunkZ = (centre.getZ() >> 4) + cz;
		if (!source.hasChunk(fromChunkX, fromChunkZ)) {
			if (bottom == 0) skippedChunks++;
			return;
		}
		int fromY = centre.getY() - shape.below();

		if (!mirror) {
			// The game's own clone command also copies chest contents and other stored data.
			run("clone from " + source.dimension().identifier() + " "
					+ fromChunkX * 16 + " " + (fromY + bottom) + " " + fromChunkZ * 16 + " "
					+ (fromChunkX * 16 + 15) + " " + (fromY + top - 1) + " " + (fromChunkZ * 16 + 15)
					+ " to " + dimension() + " " + cx * 16 + " " + worldY(bottom) + " " + cz * 16 + " strict");
		}
		// Then every block is checked, which flips planet B and trims both into a planet shape.
		for (int y = bottom; y < top; y++) for (int dz = 0; dz < 16; dz++) for (int dx = 0; dx < 16; dx++) {
			int x = cx * 16 + dx, z = cz * 16 + dz;
			BlockState wanted = Blocks.AIR.defaultBlockState();
			if (shape.contains(x, y, z)) {
				wanted = source.getBlockState(new BlockPos(
						fromChunkX * 16 + (mirror ? 15 - dx : dx), fromY + y, fromChunkZ * 16 + dz));
				if (mirror) wanted = wanted.mirror(Mirror.FRONT_BACK);
			}
			BlockPos to = at(x, y, z);
			if (!level.getBlockState(to).equals(wanted)) set(to, wanted);
			if (isSolid(wanted)) health.remember(x, y, z);
		}
	}

	/** Builds one 16x16x16 piece of the End-like world instead of copying land. */
	void generate(int step, HangingEnd end) {
		int side = shape.radiusChunks() * 2;
		int cx = step % side - shape.radiusChunks(), cz = step / side % side - shape.radiusChunks();
		int bottom = step / side / side * 16;
		for (int y = bottom; y < Math.min(bottom + 16, shape.height()); y++) {
			for (int z = cz * 16; z < cz * 16 + 16; z++) for (int x = cx * 16; x < cx * 16 + 16; x++) {
				if (!shape.contains(x, y, z)) continue;
				BlockState state = endBlock(end.block(x, y - shape.below(), z));
				if (state == null) continue;
				set(at(x, y, z), state);
				health.remember(x, y, z);
			}
		}
	}

	static BlockState endBlock(int kind) {
		return switch (kind) {
			case HangingEnd.GROUND -> Blocks.END_STONE.defaultBlockState();
			case HangingEnd.PILLAR -> Blocks.OBSIDIAN.defaultBlockState();
			case HangingEnd.LIGHT -> Blocks.PEARLESCENT_FROGLIGHT.defaultBlockState();
			default -> null;
		};
	}

	/** Whether this planet's own land is here. The height is counted from the ground, not from the bottom. */
	boolean isLand(int x, int height, int z) {
		BlockState state = level.getBlockState(new BlockPos(x, GROUND_Y + height, z));
		if (state.isAir()) return false;
		return health.isOriginal(x, height + shape.below(), z) || state.getBlock() instanceof LiquidBlock;
	}

	static String name(BlockState state) {
		return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
	}

	int skippedChunks() { return skippedChunks; }

	/** Adds the core, the starting point and the rift. Team A and B get opposite sides. */
	void finish(boolean riftOnPositiveSide) {
		forCore((x, y, z) -> {
			set(at(x, y, z), Blocks.CRYING_OBSIDIAN.defaultBlockState());
			health.remember(x, y, z);
		});
		int side = shape.blocks() / 2 * (riftOnPositiveSide ? 1 : -1);
		home = landing(-side, 0);
		rift = landing(side, 0);
	}

	private BlockPos landing(int x, int z) {
		int y = surface(x, z);
		if (y <= level.getMinY()) {
			y = GROUND_Y + 1;
			for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
				set(new BlockPos(x + dx, y - 1, z + dz), Blocks.OBSIDIAN.defaultBlockState());
			}
		}
		return new BlockPos(x, y, z);
	}

	/** First free height above the ground. Ignores the world hanging overhead. */
	private int surface(int x, int z) {
		for (int y = worldY(shape.height() - 1); y >= worldY(0); y--) {
			if (overhead != null && overhead.owns(x, y, z)) continue;
			BlockPos pos = new BlockPos(x, y, z);
			BlockState state = level.getBlockState(pos);
			if (state.isAir()) continue;
			if (state.getBlock() instanceof LiquidBlock || !state.getCollisionShape(level, pos).isEmpty()) return y + 1;
		}
		return level.getMinY();
	}

	/** Current surface at a column, so arrivals stay on top even after the ground is bombed. */
	BlockPos safe(BlockPos wanted) { return landing(wanted.getX(), wanted.getZ()); }

	// ---- during a round ----

	void check(int tick) {
		health.scan(20_000, (x, y, z) -> isSolid(level.getBlockState(at(x, y, z))));
		if (tick % 10 == 0) {
			int[] left = {0};
			forCore((x, y, z) -> {
				if (level.getBlockState(at(x, y, z)).is(Blocks.CRYING_OBSIDIAN)) left[0]++;
			});
			coreLeft = left[0];
		}
	}

	int coreLeft() { return coreLeft; }

	/** Carves a crater at a random spot. Used for testing and for the breaking-apart ending. */
	void strike(int radius) {
		double angle = random.nextDouble() * Math.PI * 2;
		double out = Math.sqrt(random.nextDouble()) * shape.blocks();
		int x = (int) (Math.cos(angle) * out), z = (int) (Math.sin(angle) * out);
		int y = surface(x, z);
		if (y <= level.getMinY()) y = GROUND_Y - random.nextInt(shape.below());
		for (int dy = -radius; dy <= radius; dy++) for (int dz = -radius; dz <= radius; dz++) {
			for (int dx = -radius; dx <= radius; dx++) {
				if (dx * dx + dy * dy + dz * dz > radius * radius) continue;
				if (overhead != null && overhead.owns(x + dx, y + dy, z + dz)) continue;
				BlockPos pos = new BlockPos(x + dx, y + dy, z + dz);
				BlockState state = level.getBlockState(pos);
				if (!state.isAir() && !state.is(Blocks.CRYING_OBSIDIAN)) set(pos, Blocks.AIR.defaultBlockState());
			}
		}
		run("particle minecraft:explosion_emitter " + x + " " + y + " " + z + " 2 2 2 0 4 force");
		run("playsound minecraft:entity.generic.explode master @a[distance=0..] " + x + " " + y + " " + z + " 8 0.6");
	}

	void showRift() {
		run("particle minecraft:portal " + (rift.getX() + 0.5) + " " + (rift.getY() + 1) + " "
				+ (rift.getZ() + 0.5) + " 0.5 1.2 0.5 0.3 60 force");
		run("particle minecraft:end_rod " + (rift.getX() + 0.5) + " " + (rift.getY() + 16) + " "
				+ (rift.getZ() + 0.5) + " 0.05 14 0.05 0 40 force");
	}

	void run(String command) {
		Round.run(level.getServer(), "execute in " + dimension() + " positioned 0 64 0 run " + command);
	}
	void set(BlockPos pos, BlockState state) { level.setBlock(pos, state, QUIET); }
	private static boolean isSolid(BlockState state) {
		Block block = state.getBlock();
		return !state.isAir() && !(block instanceof LiquidBlock);
	}

	private interface Cell { void at(int x, int y, int z); }
	private void forCore(Cell cell) {
		int middle = shape.below() / 2;
		for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) {
			cell.at(x, middle + y, z);
		}
	}
}
