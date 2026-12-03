package dev.dave.shakers.ratings;

import java.util.List;

public final class EloCalculator {

    static final int K = 32;

    private EloCalculator() {
    }

    /**
     * The points the winner gains and the loser loses. Rounded once and used for both sides, so the total
     * number of points never changes. Rounding each side separately would let every rating slowly creep up.
     */
    public static int delta(double winnerRating, double loserRating) {
        double expected = 1 / (1 + Math.pow(10, (loserRating - winnerRating) / 400));
        return (int) Math.round(K * (1 - expected));
    }

    // Each side's average rating; every player on both sides then moves by the same delta. Singles is a team of one.
    public static int teamDelta(List<Integer> winnerRatings, List<Integer> loserRatings) {
        return delta(average(winnerRatings), average(loserRatings));
    }

    private static double average(List<Integer> ratings) {
        return ratings.stream().mapToInt(Integer::intValue).average().orElseThrow();
    }
}
