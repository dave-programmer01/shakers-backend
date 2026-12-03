package dev.dave.shakers.ratings;

import dev.dave.shakers.matches.MatchFormat;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class RatingController {

    private final RatingService ratingService;

    // Top 100 active players (played in the last 30 days). format is required: SINGLES or DOUBLES.
    @GetMapping("/games/{gameId}/leaderboard")
    public List<LeaderboardEntry> leaderboard(@PathVariable UUID gameId, @RequestParam MatchFormat format) {
        return ratingService.leaderboard(gameId, format);
    }

    @GetMapping("/users/{userId}")
    public ProfileResponse profile(@PathVariable UUID userId) {
        return ratingService.profile(userId);
    }
}
