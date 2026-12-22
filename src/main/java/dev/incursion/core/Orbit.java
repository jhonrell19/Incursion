package dev.incursion.core;

/** Where the enemy planet hangs in the sky, measured from the middle of the planet you stand on. */
public record Orbit(double x, double y, double z, double yaw, double pitch) {
	public static final double FAR = 95, NEAR = 36;

	/** progress runs from 0 (start) to 1 (impact). The planet circles while closing in and climbing overhead. */
	public static Orbit at(double progress, double orbits) {
		double p = Math.clamp(progress, 0, 1);
		return place(FAR + (NEAR - FAR) * p, Math.toRadians(38 + 47 * p * p), Math.PI * 2 * orbits * p);
	}

	/** The last plunge after time runs out: t runs from 0 to 1. */
	public static Orbit falling(double t, double orbits) {
		double p = Math.clamp(t, 0, 1);
		return place(NEAR + (6 - NEAR) * p * p, Math.toRadians(85), Math.PI * 2 * orbits);
	}

	private static Orbit place(double distance, double up, double around) {
		double flat = Math.cos(up) * distance;
		// Turned so that the enemy's ground always faces you.
		return new Orbit(Math.cos(around) * flat, Math.sin(up) * distance, Math.sin(around) * flat,
				Math.toDegrees(Math.atan2(-Math.cos(around), Math.sin(around))), 90 - Math.toDegrees(up));
	}
}
