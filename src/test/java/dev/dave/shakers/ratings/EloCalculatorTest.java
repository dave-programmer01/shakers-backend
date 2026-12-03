package dev.dave.shakers.ratings;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class EloCalculatorTest {

    @Test
    void evenMatchIsWorthHalfOfK() {
        assertThat(EloCalculator.delta(1200, 1200)).isEqualTo(16);
    }

    @Test
    void favouriteWinningGainsLittleAndAnUpsetGainsALot() {
        assertThat(EloCalculator.delta(1400, 1200)).isEqualTo(8);
        assertThat(EloCalculator.delta(1200, 1400)).isEqualTo(24);
    }

    // Whoever wins a pairing, the two possible deltas add up to K, give or take 1 for rounding
    @Test
    void theTwoOutcomesOfAnyPairingAddUpToK() {
        Random random = new Random(20261202); // fixed seed, so a failure can be reproduced
        for (int i = 0; i < 500; i++) {
            int a = 600 + random.nextInt(1800);
            int b = 600 + random.nextInt(1800);

            assertThat(EloCalculator.delta(a, b) + EloCalculator.delta(b, a))
                    .as("%d vs %d", a, b)
                    .isBetween(EloCalculator.K - 1, EloCalculator.K + 1);
        }
    }

    @Test
    void doublesUsesEachTeamsAverageRating() {
        assertThat(EloCalculator.teamDelta(List.of(1300, 1100), List.of(1200, 1200)))
                .isEqualTo(EloCalculator.delta(1200, 1200))
                .isEqualTo(16);
    }
}
