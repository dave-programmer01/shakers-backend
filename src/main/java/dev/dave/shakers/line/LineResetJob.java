package dev.dave.shakers.line;

import dev.dave.shakers.games.Game;
import dev.dave.shakers.games.GameRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// At closing time every line ends, so nothing carries over into the next day
@Slf4j
@Component
@RequiredArgsConstructor
public class LineResetJob {

    private final GameRepository games;
    private final LineService lineService;

    // Not @Transactional: each game gets its own transaction and its own lock, inside LineService.closeLine
    @Scheduled(cron = "${app.line.reset-cron}", zone = "America/New_York")
    public void closeAllLines() {
        for (Game game : games.findAll()) {
            int closed = lineService.closeLine(game.getId());
            if (closed > 0) {
                log.info("Closed {} parties in the {} line", closed, game.getSlug());
            }
        }
    }
}
