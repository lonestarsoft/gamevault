package io.gamevault.model;

import java.time.Instant;
import java.util.List;

/**
 * Outcome of one scan of the games folder, compared with the scan before it.
 * Games are named "console/relPath". On the first scan after startup
 * {@code initial} is true and the change lists are empty.
 */
public record ScanResult(
		Instant scannedAt,
		long durationMs,
		boolean initial,
		int consoleCount,
		int gameCount,
		int fileCount,
		List<String> addedConsoles,
		List<String> removedConsoles,
		List<String> addedGames,
		List<String> removedGames,
		List<String> changedGames) {
}
