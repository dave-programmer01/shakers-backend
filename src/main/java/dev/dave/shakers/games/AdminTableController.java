package dev.dave.shakers.games;

import dev.dave.shakers.line.LineService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

// /admin/** requires ROLE_ADMIN (SecurityConfig).
// Table changes go through LineService: they take the game lock and fill the new or reactivated table from the line.
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
public class AdminTableController {

    private final LineService lineService;

    @PostMapping("/games/{gameId}/tables")
    @ResponseStatus(HttpStatus.CREATED)
    public TableResponse createTable(@PathVariable UUID gameId, @Valid @RequestBody CreateTableRequest request) {
        return TableResponse.from(lineService.addTable(gameId, request.name()));
    }

    // Tables are deactivated, never deleted: past matches will point at them
    @PatchMapping("/tables/{id}")
    public TableResponse updateTable(@PathVariable UUID id, @Valid @RequestBody UpdateTableRequest request) {
        return TableResponse.from(lineService.setTableActive(id, request.active()));
    }
}
