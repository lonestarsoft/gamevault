package io.gamevault.model;

/** A folder above game level inside a console, e.g. "USA" in the 3DS folder. */
public record GroupSummary(
		String path,
		int gameCount,
		int fileCount,
		long sizeBytes,
		StatusCounts statusCounts,
		StatusCounts fileStatusCounts) {
}
