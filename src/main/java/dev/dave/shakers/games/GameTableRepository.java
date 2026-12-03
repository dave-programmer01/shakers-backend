package dev.dave.shakers.games;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface GameTableRepository extends JpaRepository<GameTable, UUID> {

    List<GameTable> findByGameIdAndActiveTrueOrderByName(UUID gameId);
}
