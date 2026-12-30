package io.gamevault.sync;

import java.util.Map;
import java.util.Optional;

/**
 * The backup destination (B2 through rclone). Never deletes or overwrites anything.
 * Every call can be cancelled through its {@link Monitor}, and reports what the
 * remote side is doing while it runs.
 */
public interface RemoteStore {

	/** All files at or under {@code dir} (null or "" for the whole console), keyed by relPath. */
	Map<String, RemoteFile> list(String console, String dir, Monitor monitor);

	/** One file, if it exists. */
	Optional<RemoteFile> stat(String console, String relPath, Monitor monitor);

	/** Uploads one local file. Fails rather than overwrite if the file already exists in B2. */
	void upload(String console, String relPath, Monitor monitor);

	/**
	 * Checks that the destination is usable (reachable, config readable, remote defined).
	 *
	 * @return a plain-language description of the problem, or empty if all is well
	 */
	default Optional<String> check() {
		return Optional.empty();
	}

	/** Lets a running call be cancelled and see its progress. */
	interface Monitor {

		Monitor NONE = new Monitor() {
		};

		/** Polled while a call runs; true stops it (it then throws {@link CancelledException}). */
		default boolean cancelled() {
			return false;
		}

		/**
		 * Live state of the call.
		 *
		 * @param bytes      bytes transferred so far (uploads)
		 * @param speed      bytes per second (uploads)
		 * @param listed     entries the remote has returned so far (listings)
		 * @param retryError the remote's latest error while it retries, or null
		 */
		default void progress(long bytes, long speed, long listed, String retryError) {
		}
	}

	class CancelledException extends RuntimeException {
		public CancelledException() {
			super("Cancelled");
		}
	}
}
