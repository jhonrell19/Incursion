package dev.incursion.core;

/** Decides which stage a round is in and who has won. */
public record RoundRules(int totalTicks, int riftOpenPercent, double destroyPercent, boolean coreEnabled) {
	public enum Outcome { NONE, A_SURVIVES, B_SURVIVES, IMPACT, MUTUAL_DESTRUCTION }

	public boolean riftsOpen(int elapsedTicks) {
		return elapsedTicks >= (long) totalTicks * riftOpenPercent / 100;
	}

	public boolean broken(double destroyed, int coreBlocksLeft) {
		return destroyed >= destroyPercent || (coreEnabled && coreBlocksLeft == 0);
	}

	public Outcome outcome(int elapsedTicks, double destroyedA, int coreA, double destroyedB, int coreB) {
		boolean a = broken(destroyedA, coreA);
		boolean b = broken(destroyedB, coreB);
		if (a && b) return Outcome.MUTUAL_DESTRUCTION;
		if (a) return Outcome.B_SURVIVES;
		if (b) return Outcome.A_SURVIVES;
		return elapsedTicks >= totalTicks ? Outcome.IMPACT : Outcome.NONE;
	}

	public static String clock(int ticksLeft) {
		int s = Math.max(0, (ticksLeft + 19) / 20);
		return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
	}
}
