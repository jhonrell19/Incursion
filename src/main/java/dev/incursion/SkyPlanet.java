package dev.incursion;

import dev.incursion.core.Orbit;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * A small model of one planet, shown in the sky of the other. It is made of block displays, so it
 * needs nothing on the client and never touches real blocks. Only the outer cells are shown, and
 * cells are re-checked all the time, so craters on the real planet appear on the model.
 */
final class SkyPlanet {
	private static final String TAG = "incursion_sky";
	private static final int SAMPLES = 4;

	private final Planet shown, viewer;
	private final int across, rows;
	private final double cell, scale;
	private final boolean[] filled;
	private final String[] look;
	private final Map<Integer, UUID> parts = new HashMap<>();
	private final Random random = new Random();
	private Orbit orbit;
	private int cursor;
	private boolean shattered;

	SkyPlanet(Planet shown, Planet viewer, int detail, int radius) {
		this.shown = shown;
		this.viewer = viewer;
		this.across = detail;
		this.cell = shown.shape.width() / (double) detail;
		this.rows = (int) Math.ceil(shown.shape.height() / cell);
		this.scale = radius * 2.0 / detail;
		this.filled = new boolean[across * across * rows];
		this.look = new String[filled.length];
	}

	void appear(Orbit at) {
		orbit = at;
		for (int i = 0; i < filled.length; i++) sample(i);
		for (int i = 0; i < filled.length; i++) refresh(i);
	}

	int parts() { return parts.size(); }

	/** Glides to a new place. Call every 5 ticks: clients smooth the movement in between. */
	void moveTo(Orbit to) {
		if (shattered) return;
		orbit = to;
		run("tp @e[type=minecraft:block_display,tag=" + TAG + ",distance=0..] " + where(to.x(), to.y(), to.z()) + facing());
	}

	/** Looks for new craters, a few cells at a time. */
	void update(int cells) {
		if (shattered) return;
		for (int n = 0; n < cells; n++) {
			int i = cursor;
			cursor = (cursor + 1) % filled.length;
			boolean before = filled[i];
			sample(i);
			if (before == filled[i]) continue;
			refresh(i);
			int x = i % across, z = i / across % across, y = i / across / across;
			if (x > 0) refresh(i - 1);
			if (x < across - 1) refresh(i + 1);
			if (z > 0) refresh(i - across);
			if (z < across - 1) refresh(i + across);
			if (y > 0) refresh(i - across * across);
			if (y < rows - 1) refresh(i + across * across);
		}
	}

	/** Breaks the model apart. The pieces drift for three seconds. */
	void shatter() {
		if (shattered) return;
		shattered = true;
		run("execute as @e[type=minecraft:block_display,tag=" + TAG + ",distance=0..] run data merge entity @s {teleport_duration:59}");
		for (UUID id : parts.values()) {
			double around = random.nextDouble() * Math.PI * 2, up = random.nextDouble() * 1.6 - 0.8;
			double far = 14 + random.nextDouble() * 34, flat = Math.sqrt(1 - up * up) * far;
			run("tp " + id + " " + where(orbit.x() + Math.cos(around) * flat, orbit.y() + up * far,
					orbit.z() + Math.sin(around) * flat)
					+ String.format(Locale.ROOT, " %.1f %.1f", random.nextDouble() * 360 - 180, random.nextDouble() * 120 - 60));
		}
		run("particle minecraft:explosion_emitter " + where(orbit.x(), orbit.y(), orbit.z()) + " 8 8 8 0 24 force");
	}

	void vanish() {
		run("kill @e[type=minecraft:block_display,tag=" + TAG + ",distance=0..]");
		parts.clear();
	}

	private void sample(int i) {
		int cx = i % across, cz = i / across % across, cy = i / across / across;
		int hits = 0, inside = 0;
		String top = null;
		for (int sy = SAMPLES - 1; sy >= 0; sy--) for (int sz = 0; sz < SAMPLES; sz++) for (int sx = 0; sx < SAMPLES; sx++) {
			int x = (int) ((cx + (sx + 0.5) / SAMPLES) * cell) - shown.shape.blocks();
			int y = (int) ((cy + (sy + 0.5) / SAMPLES) * cell);
			int z = (int) ((cz + (sz + 0.5) / SAMPLES) * cell) - shown.shape.blocks();
			if (!shown.shape.contains(x, y, z)) continue;
			inside++;
			BlockPos pos = shown.at(x, y, z);
			BlockState state = shown.level.getBlockState(pos);
			if (state.isAir()) continue;
			hits++;
			if (top == null) top = name(state, pos);
		}
		filled[i] = hits * 5 >= SAMPLES * SAMPLES * SAMPLES * 2 || (inside > 8 && hits * 2 >= inside);
		if (filled[i]) look[i] = top == null ? "minecraft:stone" : top;
	}

	/** Block displays can't draw liquids, so those use a solid stand-in. Odd shapes are skipped. */
	private String name(BlockState state, BlockPos pos) {
		if (state.is(Blocks.WATER)) return "minecraft:blue_concrete";
		if (state.is(Blocks.LAVA)) return "minecraft:magma_block";
		if (!state.isCollisionShapeFullBlock(shown.level, pos)) return null;
		return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
	}

	private boolean visible(int i) {
		if (!filled[i]) return false;
		int x = i % across, z = i / across % across, y = i / across / across;
		return x == 0 || x == across - 1 || z == 0 || z == across - 1 || y == 0 || y == rows - 1
				|| !filled[i - 1] || !filled[i + 1] || !filled[i - across] || !filled[i + across]
				|| !filled[i - across * across] || !filled[i + across * across];
	}

	private void refresh(int i) {
		boolean want = visible(i);
		if (want == parts.containsKey(i)) return;
		if (!want) {
			run("kill " + parts.remove(i));
			return;
		}
		UUID id = new UUID(random.nextLong(), random.nextLong());
		parts.put(i, id);
		// Turned upside down around the ground, so the two surfaces face each other.
		double x = -((i % across) - across / 2.0) * scale;
		double z = ((i / across % across) - across / 2.0) * scale;
		double y = -((i / across / across) - shown.shape.below() / cell) * scale;
		run(String.format(Locale.ROOT, "summon minecraft:block_display %s {UUID:[I;%d,%d,%d,%d],Tags:[\"%s\"],"
				+ "Rotation:[%.2ff,%.2ff],block_state:{id:\"%s\",Name:\"%s\"},teleport_duration:6,view_range:16f,"
				+ "brightness:{sky:15,block:15},transformation:{left_rotation:[0f,0f,1f,0f],right_rotation:[0f,0f,0f,1f],"
				+ "translation:[%.3ff,%.3ff,%.3ff],scale:[%.3ff,%.3ff,%.3ff]}}",
				where(orbit.x(), orbit.y(), orbit.z()),
				(int) (id.getMostSignificantBits() >> 32), (int) id.getMostSignificantBits(),
				(int) (id.getLeastSignificantBits() >> 32), (int) id.getLeastSignificantBits(),
				TAG, orbit.yaw(), orbit.pitch(), look[i], look[i], x, y, z, scale, scale, scale));
	}

	private String facing() { return String.format(Locale.ROOT, " %.2f %.2f", orbit.yaw(), orbit.pitch()); }
	private static String where(double x, double y, double z) {
		return String.format(Locale.ROOT, "%.3f %.3f %.3f", x, Planet.GROUND_Y + y, z);
	}
	private void run(String command) { viewer.run(command); }
}
