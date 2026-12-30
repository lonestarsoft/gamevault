package io.gamevault.model;

import java.time.Instant;

/**
 * One game: a single file (e.g. a .chd) or a folder of files (e.g. .rvz + .bca).
 * {@code relPath} is relative to the console folder; {@code group} is the folder
 * above game level it sits in, or null.
 */
public record Game(
		long id,
		long consoleId,
		String name,
		String relPath,
		String group,
		boolean folder,
		int fileCount,
		long sizeBytes,
		GameStatus status,
		StatusCounts fileStatusCounts,
		Instant lastVerifiedAt,
		Instant lastUploadedAt) {
}
