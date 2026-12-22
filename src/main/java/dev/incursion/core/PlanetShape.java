package dev.incursion.core;

/**
 * The shape of a planet, in local coordinates: x and z run from -blocks to blocks-1,
 * y from 0 to height-1. The ground sits at y = below; underneath, the land narrows into a bowl.
 */
public record PlanetShape(int radiusChunks, int below, int above) {
	public int blocks() { return radiusChunks * 16; }
	public int width() { return blocks() * 2; }
	public int height() { return below + above; }
	public int volume() { return width() * width() * height(); }

	public boolean contains(int x, int y, int z) {
		if (y < 0 || y >= height()) return false;
		double r = blocks();
		double flat = ((x + 0.5) * (x + 0.5) + (z + 0.5) * (z + 0.5)) / (r * r);
		if (flat > 1) return false;
		if (y >= below) return true;
		double down = (below - y) / (double) below;
		return flat + down * down <= 1;
	}

	public int index(int x, int y, int z) {
		return ((y * width()) + (z + blocks())) * width() + (x + blocks());
	}
	public int x(int index) { return index % width() - blocks(); }
	public int z(int index) { return index / width() % width() - blocks(); }
	public int y(int index) { return index / width() / width(); }
}
