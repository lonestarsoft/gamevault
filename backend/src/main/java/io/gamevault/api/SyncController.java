package io.gamevault.api;

import io.gamevault.scan.Inventory;
import io.gamevault.scan.ScannerService;
import io.gamevault.sync.SyncRun;
import io.gamevault.sync.SyncService;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Verify and upload jobs for a console, a game, or a single file. */
@RestController
@RequestMapping("/api/sync-runs")
class SyncController {

	private final SyncService sync;
	private final ScannerService scanner;

	SyncController(SyncService sync, ScannerService scanner) {
		this.sync = sync;
		this.scanner = scanner;
	}

	/**
	 * @param path   a game's or file's relPath inside the console; omit for the whole console
	 * @param action "verify" or "upload"
	 */
	record StartRequest(long consoleId, String path, String action) {
	}

	@PostMapping
	@ResponseStatus(HttpStatus.ACCEPTED)
	SyncRun start(@RequestBody StartRequest req) {
		Inventory inventory = scanner.inventory();
		var console = inventory.console(req.consoleId())
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown console"));
		String path = req.path() == null || req.path().isBlank() ? null : req.path();
		if (path != null && !knownPath(inventory, req.consoleId(), path)) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No game or file " + path + " in " + console.name());
		}
		try {
			return sync.start(console.name(), path, req.action());
		} catch (SyncService.ConflictException e) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage());
		} catch (IllegalArgumentException e) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
		}
	}

	/** Queued and running jobs first, then the most recent finished ones. */
	@GetMapping
	List<SyncRun> list(@RequestParam(defaultValue = "10") int recent) {
		return sync.list(Math.clamp(recent, 0, 100));
	}

	/** Hides all finished jobs from the recent list. Queued and running jobs stay. */
	@PostMapping("/clear-finished")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void clearFinished() {
		sync.clearFinished();
	}

	@GetMapping("/{id}")
	SyncRun get(@PathVariable long id) {
		return sync.find(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
	}

	@PostMapping("/{id}/cancel")
	SyncRun cancel(@PathVariable long id) {
		return sync.cancel(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
	}

	private static boolean knownPath(Inventory inventory, long consoleId, String path) {
		return inventory.gamesByConsole().getOrDefault(consoleId, List.of()).stream().anyMatch(g ->
				g.relPath().equals(path) || inventory.files(g.id()).orElse(List.of()).stream()
						.anyMatch(f -> f.relPath().equals(path)));
	}
}
