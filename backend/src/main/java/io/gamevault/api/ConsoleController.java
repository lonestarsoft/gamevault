package io.gamevault.api;

import io.gamevault.model.ConsoleSummary;
import io.gamevault.model.Game;
import io.gamevault.model.GameFile;
import io.gamevault.model.ScanResult;
import io.gamevault.scan.ScannerService;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
class ConsoleController {

	private final ScannerService scanner;

	ConsoleController(ScannerService scanner) {
		this.scanner = scanner;
	}

	@GetMapping("/consoles")
	List<ConsoleSummary> list() {
		return scanner.inventory().consoles();
	}

	@GetMapping("/consoles/{id}")
	ConsoleSummary get(@PathVariable long id) {
		return scanner.inventory().console(id).orElseThrow(ConsoleController::notFound);
	}

	@GetMapping("/consoles/{id}/games")
	List<Game> games(@PathVariable long id) {
		var inventory = scanner.inventory();
		inventory.console(id).orElseThrow(ConsoleController::notFound);
		return inventory.gamesByConsole().get(id);
	}

	@GetMapping("/games/{id}/files")
	List<GameFile> files(@PathVariable long id) {
		return scanner.inventory().files(id).orElseThrow(ConsoleController::notFound);
	}

	/** Rescans the games folder for added, removed or changed games (no hashing, no upload). */
	@PostMapping("/scan")
	ScanResult scan() {
		return scanner.scan().lastScan();
	}

	/** Result of the most recent scan. */
	@GetMapping("/scan")
	ScanResult lastScan() {
		return scanner.inventory().lastScan();
	}

	private static ResponseStatusException notFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND);
	}
}
