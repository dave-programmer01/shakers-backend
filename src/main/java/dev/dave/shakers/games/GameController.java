package dev.dave.shakers.games;

import dev.dave.shakers.common.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/games")
@RequiredArgsConstructor
public class GameController {

    private final GameRepository gameRepository;
    private final GameTableRepository tableRepository;

    @GetMapping
    public List<GameResponse> games() {
        return gameRepository.findByActiveTrueOrderByName().stream().map(GameResponse::from).toList();
    }

    @GetMapping("/{id}/tables")
    public List<TableResponse> tables(@PathVariable UUID id) {
        gameRepository.findById(id)
                .filter(Game::isActive)
                .orElseThrow(() -> new NotFoundException("Game not found"));
        return tableRepository.findByGameIdAndActiveTrueOrderByName(id).stream().map(TableResponse::from).toList();
    }
}
