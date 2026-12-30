package io.gamevault.model;

import java.time.Instant;
import java.util.List;

/**
 * A console folder. {@code statusCounts} counts games; {@code fileStatusCounts}
 * counts individual files. {@code groups} lists the folders above game level
 * (e.g. 3DS "USA"/"Europe" region folders), empty for flat consoles.
 */
public record ConsoleSummary(
		long id,
		String name,
		String path,
		int gameDepth,
		Instant lastSyncAt,
		String lastSyncStatus,
		int gameCount,
		int fileCount,
		long sizeBytes,
		StatusCounts statusCounts,
		StatusCounts fileStatusCounts,
		List<GroupSummary> groups) {
}
