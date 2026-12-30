package io.gamevault.scan;

import io.gamevault.model.ConsoleSummary;
import io.gamevault.model.Game;
import io.gamevault.model.GameFile;
import io.gamevault.model.ScanResult;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Immutable result of one scan of the games folder.
 *
 * @param fingerprints per game ("console/relPath"), a hash of its files' paths, sizes
 *                     and mtimes; used to spot changed games on the next scan
 */
public record Inventory(
		List<ConsoleSummary> consoles,
		Map<Long, List<Game>> gamesByConsole,
		Map<Long, List<GameFile>> filesByGame,
		Map<String, Integer> fingerprints,
		ScanResult lastScan) {

	public Optional<ConsoleSummary> console(long id) {
		return consoles.stream().filter(c -> c.id() == id).findFirst();
	}

	public Optional<List<GameFile>> files(long gameId) {
		return Optional.ofNullable(filesByGame.get(gameId));
	}
}
