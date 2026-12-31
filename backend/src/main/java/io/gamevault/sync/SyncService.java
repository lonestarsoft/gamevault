package io.gamevault.sync;

import io.gamevault.scan.ScannerService;
import io.gamevault.scan.ScannerService.LocalFile;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Runs verify and upload jobs for a console, a game or a single file. There is no
 * job for everything at once: at a terabyte or more, that is left to the user one
 * console at a time.
 *
 * <p>Jobs run one at a time on a single worker, so uploads never compete for
 * bandwidth and hashing never competes for the disk. Others wait in a queue.
 * A job that overlaps a queued or running job (same file, a game inside a console
 * being processed, ...) is rejected.
 *
 * <ul>
 * <li><b>verify</b>: re-hashes every local file in scope, lists B2, and compares SHA-1s.
 * Never uploads. Files missing from B2 become not_synced.
 * <li><b>upload</b>: uploads files missing from B2 (with Immutable, so nothing in B2 is
 * ever overwritten), then reads B2's SHA-1 back to confirm. Files already in B2 are
 * compared using the cached local hash. Mismatches are reported, never re-uploaded.
 * </ul>
 */
@Service
public class SyncService {

	private static final Logger log = LoggerFactory.getLogger(SyncService.class);
	private static final long REFRESH_EVERY_MS = 2000;
	/** rclone uploads files above this size to B2 in parts, after reading them once for their SHA-1. */
	private static final long B2_LARGE_FILE = 200L * 1024 * 1024;
	/** After this long, a listing shows how many entries B2 has returned so far. */
	private static final long LISTING_NOTE_SECONDS = 3;
	/** After this long with nothing moving, a job explains that it is still waiting on B2. */
	private static final long SLOW_CALL_SECONDS = 15;

	private final ScannerService scanner;
	private final FileStateRepository states;
	private final SyncRunRepository runs;
	private final RemoteStore remote;
	private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "sync-worker");
		t.setDaemon(true);
		return t;
	});

	/** Queued and running jobs, in order. */
	private final Map<Long, Job> active = Collections.synchronizedMap(new LinkedHashMap<>());

	public SyncService(ScannerService scanner, FileStateRepository states, SyncRunRepository runs,
			RemoteStore remote) {
		this.scanner = scanner;
		this.states = states;
		this.runs = runs;
		this.remote = remote;
	}

	@EventListener(ApplicationReadyEvent.class)
	void failInterruptedRuns() {
		int n = runs.failInterrupted(Instant.now());
		if (n > 0) {
			log.warn("Marked {} unfinished sync run(s) from a previous run of the app as failed", n);
		}
	}

	/**
	 * Queues a job.
	 *
	 * @param path a game or file path inside the console, or null for the whole console
	 * @throws ConflictException if it overlaps a queued or running job
	 */
	public SyncRun start(String console, String path, String action) {
		if (!SyncRun.VERIFY.equals(action) && !SyncRun.UPLOAD.equals(action)) {
			throw new IllegalArgumentException("action must be verify or upload");
		}
		String scope = path == null || path.isBlank() ? null : path.replaceAll("^/+|/+$", "");
		if (scope != null && (scope.contains("..") || scope.contains("\\"))) {
			throw new IllegalArgumentException("Invalid path: " + path);
		}
		Job job;
		synchronized (active) {
			for (Job other : active.values()) {
				if (other.console.equals(console) && overlaps(other.path, scope)) {
					throw new ConflictException("Already " + other.status + ": " + other.describe());
				}
			}
			Instant now = Instant.now();
			long id = runs.insertQueued(console, scope, action, now);
			job = new Job(id, console, scope, action, now);
			active.put(id, job);
		}
		worker.submit(() -> run(job));
		return job.snapshot();
	}

	/** Cancels a queued job, or stops a running one after aborting its current file. */
	public Optional<SyncRun> cancel(long id) {
		synchronized (active) {
			Job job = active.get(id);
			if (job == null) {
				return runs.find(id);
			}
			job.cancelled = true;
			log.info("Sync run {}: cancel requested", id);
			if (SyncRun.QUEUED.equals(job.status)) {
				// Leave the queue now rather than when the worker reaches it
				job.finish(SyncRun.CANCELLED, "Cancelled before it started", Instant.now());
				runs.save(job.snapshot());
				active.remove(id);
			}
			return Optional.of(job.snapshot());
		}
	}

	/** A problem with the B2 connection (rclone unreachable, bad config, unknown remote), if any. */
	public Optional<String> remoteProblem() {
		return remote.check();
	}

	public Optional<SyncRun> find(long id) {
		synchronized (active) {
			Job job = active.get(id);
			if (job != null) {
				return Optional.of(job.snapshot());
			}
		}
		return runs.find(id);
	}

	/** Active jobs (queue order) followed by recent finished ones (newest first). */
	public List<SyncRun> list(int recent) {
		List<SyncRun> result = new ArrayList<>();
		Set<Long> seen = new HashSet<>();
		synchronized (active) {
			for (Job job : active.values()) {
				result.add(job.snapshot());
				seen.add(job.id);
			}
		}
		for (SyncRun run : runs.findRecent(recent + seen.size())) {
			if (!seen.contains(run.id()) && result.size() < recent + seen.size()) {
				result.add(run);
			}
		}
		return result;
	}

	/** Removes finished jobs from the recent list; queued and running jobs are untouched. */
	public int clearFinished() {
		return runs.hideFinished();
	}

	static boolean overlaps(String a, String b) {
		return a == null || b == null || a.equals(b) || a.startsWith(b + "/") || b.startsWith(a + "/");
	}

	private void run(Job job) {
		synchronized (active) {
			if (job.cancelled) {
				return; // cancelled while queued; already recorded
			}
			job.status = SyncRun.RUNNING;
			job.startedAt = Instant.now();
		}
		log.info("Sync run {} started: {}", job.id, job.describe());
		String status;
		String message;
		try {
			runs.save(job.snapshot());
			execute(job);
			status = job.cancelled ? SyncRun.CANCELLED : job.failures > 0 ? SyncRun.FAILED : SyncRun.SUCCEEDED;
			message = job.summary();
		} catch (RemoteStore.CancelledException e) {
			status = SyncRun.CANCELLED;
			message = job.summary();
		} catch (RemoteUnavailableException e) {
			log.warn("Sync run {} not started: {}", job.id, e.getMessage());
			status = SyncRun.FAILED;
			message = e.getMessage();
		} catch (RuntimeException e) {
			log.error("Sync run {} failed", job.id, e);
			status = SyncRun.FAILED;
			message = e.getMessage();
		}

		// Save and refresh statuses before the job leaves the active list, so whoever
		// sees it finished also sees its results
		Instant finishedAt = Instant.now();
		log.info("Sync run {} {}: {}", job.id, status, message);
		try {
			runs.save(job.finishedSnapshot(status, message, finishedAt));
			scanner.refreshStatuses();
		} catch (RuntimeException e) {
			log.error("Could not record the end of sync run {}", job.id, e);
		} finally {
			synchronized (active) {
				job.finish(status, message, finishedAt);
				active.remove(job.id);
			}
		}
	}

	private void execute(Job job) {
		String console = job.console;
		Path consoleDir = scanner.gamesRoot().resolve(console);
		List<LocalFile> local = scanner.walkScope(console, job.path);

		// 0. Fail fast with a clear message if rclone/B2 isn't usable
		job.phase = "listing";
		remote.check().ifPresent(problem -> {
			throw new RemoteUnavailableException(problem);
		});

		// 1. What is in B2 for this scope
		Map<String, RemoteFile> inB2 = listRemote(job, consoleDir);
		job.note = null;
		recordRemote(job, local, inB2);
		scanner.refreshStatuses();

		// 2. Plan: what needs hashing and uploading, for progress
		Map<String, FileState> stored = states.findInScope(console, job.path);
		boolean verify = SyncRun.VERIFY.equals(job.action);
		job.filesTotal = local.size();
		for (LocalFile f : local) {
			FileState s = stored.get(f.relPath());
			if (verify || s == null || s.cachedSha1(f.size(), f.mtimeMillis()) == null) {
				job.bytesTotal += f.size();
			}
			if (!verify && !inB2.containsKey(f.relPath())) {
				job.bytesTotal += f.size();
			}
		}

		// 3. Each file in turn
		long lastRefresh = System.currentTimeMillis();
		for (LocalFile f : local) {
			if (job.cancelled) {
				throw new RemoteStore.CancelledException();
			}
			job.currentFile = f.relPath();
			try {
				processFile(job, consoleDir, f, stored.get(f.relPath()), inB2.get(f.relPath()), verify);
			} catch (RemoteStore.CancelledException e) {
				throw e;
			} catch (Exception e) {
				job.failures++;
				job.issue(f.relPath(), e.getMessage() == null ? e.toString() : e.getMessage());
				log.warn("Sync run {}: {} failed: {}", job.id, f.relPath(), e.toString());
			}
			job.filesDone++;
			if (System.currentTimeMillis() - lastRefresh > REFRESH_EVERY_MS) {
				scanner.refreshStatuses();
				lastRefresh = System.currentTimeMillis();
			}
		}
		job.currentFile = null;
		job.phase = null;
	}

	private Map<String, RemoteFile> listRemote(Job job, Path consoleDir) {
		RemoteStore.Monitor monitor = job.monitor(null);
		if (job.path == null) {
			return remote.list(job.console, null, monitor);
		}
		Path target = consoleDir.resolve(job.path);
		if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
			return remote.stat(job.console, job.path, monitor).map(r -> Map.of(r.relPath(), r)).orElse(Map.of());
		}
		Map<String, RemoteFile> listed = remote.list(job.console, job.path, monitor);
		if (listed.isEmpty() && !Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)) {
			// Gone locally; might be a single remote-only file
			return remote.stat(job.console, job.path, monitor).map(r -> Map.of(r.relPath(), r)).orElse(Map.of());
		}
		return listed;
	}

	/** Stores the B2 listing for the scope, and forgets files that are neither local nor in B2. */
	private void recordRemote(Job job, List<LocalFile> local, Map<String, RemoteFile> inB2) {
		Instant now = Instant.now();
		Set<String> localPaths = new HashSet<>();
		for (LocalFile f : local) {
			localPaths.add(f.relPath());
			RemoteFile r = inB2.get(f.relPath());
			states.saveRemote(job.console, f.relPath(), now, r == null ? null : r.size(), r == null ? null : r.sha1());
		}
		for (RemoteFile r : inB2.values()) {
			if (!localPaths.contains(r.relPath())) {
				states.saveRemote(job.console, r.relPath(), now, r.size(), r.sha1());
				job.remoteOnly++;
			}
		}
		for (String relPath : states.findInScope(job.console, job.path).keySet()) {
			if (!localPaths.contains(relPath) && !inB2.containsKey(relPath)) {
				states.delete(job.console, relPath);
			}
		}
	}

	private void processFile(Job job, Path consoleDir, LocalFile f, FileState state, RemoteFile inB2, boolean verify)
			throws Exception {
		String sha1 = state == null ? null : state.cachedSha1(f.size(), f.mtimeMillis());
		if (verify || sha1 == null) {
			job.phase = "hashing";
			long base = job.bytesDone;
			sha1 = Hasher.sha1(consoleDir.resolve(f.relPath()), n -> job.bytesDone = base + n, () -> job.cancelled);
			job.bytesDone = base + f.size();
			states.saveLocalHash(job.console, f.relPath(), f.size(), f.mtimeMillis(), sha1);
		}

		if (inB2 != null) {
			job.phase = "verifying";
			compare(job, f, sha1, inB2);
			return;
		}
		if (verify) {
			job.notSynced++;
			return;
		}

		job.phase = "uploading";
		long base = job.bytesDone;
		log.info("Sync run {}: uploading {}/{} ({} bytes)", job.id, job.console, f.relPath(), f.size());
		remote.upload(job.console, f.relPath(), job.monitor(new UploadProgress(base, f.size())));
		job.bytesDone = base + f.size();
		job.speed = 0;
		job.note = null;
		Instant uploadedAt = Instant.now();

		job.phase = "verifying";
		RemoteFile uploaded = remote.stat(job.console, f.relPath(), job.monitor(null))
				.orElseThrow(() -> new IllegalStateException("Uploaded, but B2 doesn't list the file"));
		job.note = null;
		states.saveRemote(job.console, f.relPath(), Instant.now(), uploaded.size(), uploaded.sha1());
		states.markUploaded(job.console, f.relPath(), uploadedAt);
		job.uploaded++;
		compare(job, f, sha1, uploaded);
	}

	private void compare(Job job, LocalFile f, String localSha1, RemoteFile inB2) {
		if (inB2.size() != f.size()) {
			job.mismatched++;
			job.issue(f.relPath(), "Mismatch: size is " + f.size() + " bytes locally but " + inB2.size() + " in B2");
		} else if (inB2.sha1() == null) {
			job.failures++;
			job.issue(f.relPath(), "B2 has no SHA-1 for this file, so it can't be verified");
		} else if (inB2.sha1().equalsIgnoreCase(localSha1)) {
			states.markVerified(job.console, f.relPath(), Instant.now());
			job.verified++;
		} else {
			job.mismatched++;
			job.issue(f.relPath(), "Mismatch: SHA-1 is " + localSha1 + " locally but " + inB2.sha1() + " in B2");
		}
	}

	/** Mutable state of a queued or running job; fields are read by API threads while it runs. */
	private final class Job {
		final long id;
		final String console;
		final String path;
		final String action;
		final Instant createdAt;
		volatile String status = SyncRun.QUEUED;
		volatile boolean cancelled;
		volatile Instant startedAt;
		volatile Instant finishedAt;
		volatile int filesTotal;
		volatile int filesDone;
		volatile long bytesTotal;
		volatile long bytesDone;
		volatile String currentFile;
		volatile String phase;
		volatile long speed;
		volatile String note;
		volatile int uploaded;
		volatile int verified;
		volatile int mismatched;
		volatile int notSynced;
		volatile int remoteOnly;
		volatile int failures;
		volatile String message;
		final List<SyncRun.Issue> issues = Collections.synchronizedList(new ArrayList<>());

		Job(long id, String console, String path, String action, Instant createdAt) {
			this.id = id;
			this.console = console;
			this.path = path;
			this.action = action;
			this.createdAt = createdAt;
		}

		/**
		 * Lets remote calls see cancellation and report progress.
		 *
		 * @param upload set while uploading, to track bytes and explain a long wait at 0 bytes
		 */
		RemoteStore.Monitor monitor(UploadProgress upload) {
			long callStarted = System.nanoTime();
			return new RemoteStore.Monitor() {
				@Override
				public boolean cancelled() {
					return cancelled;
				}

				@Override
				public void progress(long bytes, long bytesPerSecond, long listed, String retryError) {
					if (upload != null) {
						bytesDone = upload.base() + bytes;
						speed = bytesPerSecond;
					}
					long waited = (System.nanoTime() - callStarted) / 1_000_000_000;
					if (retryError != null) {
						note = "rclone hit an error and is retrying: " + retryError;
					} else if (upload == null && listed > 0 && waited >= LISTING_NOTE_SECONDS) {
						// Slow but moving: show it so it isn't mistaken for a hang
						note = "B2 has listed " + listed + " entries so far (" + waited + "s).";
					} else if (upload != null && bytes == 0 && upload.size() > B2_LARGE_FILE) {
						note = "rclone is reading this file once to compute its SHA-1 before uploading (B2 stores "
								+ "it with large files). For a big file this takes a while; the upload starts after.";
					} else if (bytes == 0 && waited >= SLOW_CALL_SECONDS) {
						// Nothing moving and no error reported: say so rather than sit silently at 0
						note = "Waiting on B2 for " + waited + "s with no response yet. rclone keeps retrying "
								+ "network problems for a while; if this doesn't move, check that the server can "
								+ "reach B2 and look at the rclone container's logs. Cancel works at any time.";
					} else {
						note = null;
					}
				}
			};
		}

		void issue(String relPath, String text) {
			issues.add(new SyncRun.Issue(relPath, text));
		}

		void finish(String finalStatus, String finalMessage, Instant at) {
			status = finalStatus;
			message = finalMessage;
			finishedAt = at;
			currentFile = null;
			phase = null;
			speed = 0;
			note = null;
		}

		String describe() {
			return action + " " + console + (path == null ? "" : "/" + path);
		}

		String summary() {
			List<String> parts = new ArrayList<>();
			if (uploaded > 0) parts.add(uploaded + " uploaded");
			parts.add(verified + " verified");
			if (mismatched > 0) parts.add(mismatched + " mismatched");
			if (notSynced > 0) parts.add(notSynced + " not in B2");
			if (remoteOnly > 0) parts.add(remoteOnly + " only in B2");
			if (failures > 0) parts.add(failures + " failed");
			return String.join(", ", parts);
		}

		SyncRun snapshot() {
			return snapshot(status, message, finishedAt, currentFile, phase, speed, note);
		}

		/** The job as it will look once finished, before it is marked finished. */
		SyncRun finishedSnapshot(String finalStatus, String finalMessage, Instant at) {
			return snapshot(finalStatus, finalMessage, at, null, null, 0, null);
		}

		private SyncRun snapshot(String status, String message, Instant finishedAt, String currentFile, String phase,
				long speed, String note) {
			List<SyncRun.Issue> copy;
			synchronized (issues) {
				copy = List.copyOf(issues);
			}
			return new SyncRun(id, console, path, action, status, createdAt, startedAt, finishedAt, filesTotal,
					filesDone, bytesTotal, Math.min(bytesDone, bytesTotal), currentFile, phase, speed, note,
					cancelled && (SyncRun.QUEUED.equals(status) || SyncRun.RUNNING.equals(status)), uploaded, verified, mismatched, notSynced, remoteOnly, message, copy);
		}
	}

	/** B2 can't be used at all (setup problem); the job stops before touching any file. */
	private static class RemoteUnavailableException extends RuntimeException {
		RemoteUnavailableException(String message) {
			super(message);
		}
	}

	private record UploadProgress(long base, long size) {
	}

	public static class ConflictException extends RuntimeException {
		ConflictException(String message) {
			super(message);
		}
	}
}
