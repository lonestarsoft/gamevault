package io.gamevault.sync;

import io.gamevault.model.GameStatus;
import java.time.Instant;
import java.util.Objects;

/** Stored state of one file (a row of file_state). Times are null when unknown. */
public record FileState(
		String console,
		String relPath,
		Long localSize,
		Long localMtime,
		String localSha1,
		Instant remoteCheckedAt,
		Long remoteSize,
		String remoteSha1,
		Instant lastVerifiedAt,
		Instant lastUploadedAt) {

	/** The cached local SHA-1, if the file still has the size and mtime it was hashed at. */
	public String cachedSha1(long size, long mtimeMillis) {
		return localSha1 != null && Objects.equals(localSize, size) && Objects.equals(localMtime, mtimeMillis)
				? localSha1
				: null;
	}

	public boolean remotePresent() {
		return remoteCheckedAt != null && remoteSize != null;
	}

	/**
	 * Status of a file that exists locally with this size and mtime.
	 * Never-checked files are unchecked; a size difference is a mismatch even before hashing.
	 */
	public static GameStatus statusOf(FileState state, long size, long mtimeMillis) {
		if (state == null || state.remoteCheckedAt == null) {
			return GameStatus.UNCHECKED;
		}
		if (state.remoteSize == null) {
			return GameStatus.NOT_SYNCED;
		}
		if (state.remoteSize != size) {
			return GameStatus.MISMATCH;
		}
		String local = state.cachedSha1(size, mtimeMillis);
		if (local == null || state.remoteSha1 == null) {
			return GameStatus.UNCHECKED;
		}
		return local.equalsIgnoreCase(state.remoteSha1) ? GameStatus.VERIFIED : GameStatus.MISMATCH;
	}
}
