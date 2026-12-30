package io.gamevault.model;

import java.time.Instant;

/**
 * One file of a game. {@code relPath} is relative to the console folder.
 * {@code modifiedAt} is null for a file that only exists in B2; {@code localSha1}
 * is set once the file has been hashed (and it hasn't changed since).
 */
public record GameFile(
		String relPath,
		long sizeBytes,
		Instant modifiedAt,
		GameStatus status,
		String localSha1,
		String remoteSha1,
		Instant lastVerifiedAt,
		Instant lastUploadedAt) {
}
