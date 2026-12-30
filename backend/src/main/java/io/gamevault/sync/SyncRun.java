package io.gamevault.sync;

import java.time.Instant;
import java.util.List;

/**
 * A verify or upload job, as returned by the API.
 *
 * @param path      game or file path inside the console; null for the whole console
 * @param phase     what the current file is doing: listing, hashing, uploading, verifying
 * @param speed     upload speed in bytes per second, while uploading
 * @param note      what rclone is doing right now when it isn't obvious from the progress
 *                  (e.g. pre-reading a large file, or an error it is retrying)
 * @param cancelRequested cancel was requested; the job stops at the next check
 * @param issues    files that failed or don't match B2
 */
public record SyncRun(
		long id,
		String console,
		String path,
		String action,
		String status,
		Instant createdAt,
		Instant startedAt,
		Instant finishedAt,
		int filesTotal,
		int filesDone,
		long bytesTotal,
		long bytesDone,
		String currentFile,
		String phase,
		long speed,
		String note,
		boolean cancelRequested,
		int uploaded,
		int verified,
		int mismatched,
		int notSynced,
		int remoteOnly,
		String message,
		List<Issue> issues) {

	public static final String VERIFY = "verify";
	public static final String UPLOAD = "upload";

	public static final String QUEUED = "queued";
	public static final String RUNNING = "running";
	public static final String SUCCEEDED = "succeeded";
	public static final String FAILED = "failed";
	public static final String CANCELLED = "cancelled";

	public record Issue(String path, String message) {
	}

	public boolean active() {
		return QUEUED.equals(status) || RUNNING.equals(status);
	}
}
