package dev.incursion;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * A copy of the land around an incursion, chests included, kept in a hidden dimension at the same
 * coordinates. A note in the world folder says it exists, so the land also comes back after a crash.
 */
final class WorldBackup {
	static final int REACH = 8;
	private static final int DEEP = 48;

	private final MinecraftServer server;
	final ServerLevel world;
	private final ServerLevel copy;
	private final int chunkX, chunkZ, firstSection;
	final long clock;
	final boolean monsters;
	private int step;

	WorldBackup(ServerLevel world, BlockPos centre, boolean monsters) {
		this(world, (centre.getX() + 8 >> 4) - REACH, (centre.getZ() + 8 >> 4) - REACH,
				Math.max(0, centre.getY() - DEEP - world.getMinY() >> 4), world.getOverworldClockTime(), monsters);
	}

	private WorldBackup(ServerLevel world, int chunkX, int chunkZ, int firstSection, long clock, boolean monsters) {
		this.server = world.getServer();
		this.world = world;
		this.copy = server.getLevel(Round.PLANET_A);
		this.chunkX = chunkX;
		this.chunkZ = chunkZ;
		this.firstSection = firstSection;
		this.clock = clock;
		this.monsters = monsters;
	}

	void keepLoaded(boolean loaded) {
		String area = (loaded ? "add " : "remove ") + chunkX * 16 + " " + chunkZ * 16 + " "
				+ ((chunkX + REACH * 2) * 16 - 1) + " " + ((chunkZ + REACH * 2) * 16 - 1);
		for (ServerLevel level : new ServerLevel[] {world, copy}) {
			Round.run(server, "execute in " + level.dimension().identifier() + " run forceload " + area);
		}
	}

	boolean isLoaded() {
		for (int x = 0; x < REACH * 2; x++) for (int z = 0; z < REACH * 2; z++) {
			if (!world.hasChunk(chunkX + x, chunkZ + z) || !copy.hasChunk(chunkX + x, chunkZ + z)) return false;
		}
		return true;
	}

	boolean covers(int x, int z) {
		return x >> 4 >= chunkX && x >> 4 < chunkX + REACH * 2 && z >> 4 >= chunkZ && z >> 4 < chunkZ + REACH * 2;
	}

	/** What stood here before the incursion. */
	BlockState before(BlockPos pos) { return copy.getBlockState(pos); }

	void rewind() { step = 0; }
	boolean save(long nanos) { return transfer(world, copy, nanos); }
	boolean restore(long nanos) { return transfer(copy, world, nanos); }

	private boolean transfer(ServerLevel from, ServerLevel to, long nanos) {
		int firstY = Math.max(world.getMinY() + firstSection * 16, Math.max(from.getMinY(), to.getMinY()));
		int sections = (Math.min(top(from), top(to)) - firstY) / 16, steps = REACH * 2 * REACH * 2 * sections;
		for (long end = System.nanoTime() + nanos; step < steps && System.nanoTime() < end; step++) {
			int bottom = firstY + step % sections * 16, column = step / sections;
			int cx = chunkX + column % (REACH * 2), cz = chunkZ + column / (REACH * 2);
			LevelChunkSection source = from.getChunk(cx, cz).getSections()[bottom - from.getMinY() >> 4];
			LevelChunkSection target = to.getChunk(cx, cz).getSections()[bottom - to.getMinY() >> 4];
			if (source.hasOnlyAir()) {
				if (target.hasOnlyAir()) continue;
				for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
					if (!target.getBlockState(x, y, z).isAir()) {
						to.setBlock(new BlockPos(cx * 16 + x, bottom + y, cz * 16 + z), Blocks.AIR.defaultBlockState(), Planet.QUIET);
					}
				}
				continue;
			}
			String corner = cx * 16 + " " + bottom + " " + cz * 16;
			Round.run(server, "clone from " + from.dimension().identifier() + " " + corner + " " + (cx * 16 + 15) + " "
					+ (bottom + 15) + " " + (cz * 16 + 15) + " to " + to.dimension().identifier() + " " + corner + " strict");
		}
		return step >= steps;
	}

	private int top(ServerLevel level) { return level.getMinY() + level.getChunk(chunkX, chunkZ).getSections().length * 16; }

	/** Clears spilled water after a win, where there was none before. */
	boolean dryUp(int fromY, long nanos) {
		int sections = world.getChunk(chunkX, chunkZ).getSections().length;
		int first = Math.max(firstSection, fromY - world.getMinY() >> 4), steps = REACH * 2 * REACH * 2 * (sections - first);
		for (long end = System.nanoTime() + nanos; step < steps && System.nanoTime() < end; step++) {
			int section = first + step % (sections - first), column = step / (sections - first);
			int cx = chunkX + column % (REACH * 2), cz = chunkZ + column / (REACH * 2);
			LevelChunkSection here = world.getChunk(cx, cz).getSections()[section];
			if (!here.hasFluid()) continue;
			for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
				if (here.getFluidState(x, y, z).isEmpty()) continue;
				BlockPos pos = new BlockPos(cx * 16 + x, world.getMinY() + section * 16 + y, cz * 16 + z);
				if (before(pos).isAir()) world.setBlock(pos, Blocks.AIR.defaultBlockState(), Planet.QUIET);
			}
		}
		return step >= steps;
	}

	// ---- the note that survives a crash ----

	private static Path note(MinecraftServer server) {
		return server.getWorldPath(LevelResource.ROOT).resolve("incursion").resolve("unfinished.properties");
	}

	void writeNote() throws IOException {
		Properties p = new Properties();
		p.setProperty("dimension", world.dimension().identifier().toString());
		p.setProperty("chunkX", "" + chunkX);
		p.setProperty("chunkZ", "" + chunkZ);
		p.setProperty("firstSection", "" + firstSection);
		p.setProperty("clock", "" + clock);
		p.setProperty("monsters", "" + monsters);
		Path note = note(server);
		Files.createDirectories(note.getParent());
		// The copy must be safely on disk before anything in the real world changes.
		server.saveEverything(true, true, true);
		try (Writer w = Files.newBufferedWriter(note)) { p.store(w, "An incursion is running. Do not delete this file."); }
	}
	static void eraseNote(MinecraftServer server) throws IOException { Files.deleteIfExists(note(server)); }

	/** A backup left behind by a crash, or null. */
	static WorldBackup unfinished(MinecraftServer server) throws IOException {
		Path note = note(server);
		if (!Files.exists(note) || server.getLevel(Round.PLANET_A) == null) return null;
		Properties p = new Properties();
		try (Reader r = Files.newBufferedReader(note)) { p.load(r); }
		ServerLevel world = server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse(p.getProperty("dimension"))));
		if (world == null) return null;
		return new WorldBackup(world, Integer.parseInt(p.getProperty("chunkX")), Integer.parseInt(p.getProperty("chunkZ")),
				Integer.parseInt(p.getProperty("firstSection")), Long.parseLong(p.getProperty("clock")),
				Boolean.parseBoolean(p.getProperty("monsters")));
	}

	void restoreEverything() throws IOException {
		keepLoaded(true);
		rewind();
		while (!restore(1_000_000_000L)) { }
		restoreSky();
		server.saveEverything(true, true, true);
		eraseNote(server);
		keepLoaded(false);
	}

	void restoreSky() {
		Round.run(server, "time set " + clock);
		Round.run(server, "time resume");
		Round.run(server, "gamerule spawn_monsters " + monsters);
	}
}
