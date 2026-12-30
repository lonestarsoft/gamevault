package io.gamevault.sync;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/**
 * {@link RemoteStore} backed by the rclone RC API ({@code rclone rcd}).
 * Uses operations/list and operations/stat for B2 listings with SHA-1s, and
 * operations/copyfile with Immutable set for uploads (never sync, never delete).
 * Each runs as an rclone background job ({@code _async}) that is polled, so it can
 * be cancelled and its progress seen.
 */
@Component
class RcloneRemote implements RemoteStore {

	private static final Logger log = LoggerFactory.getLogger(RcloneRemote.class);
	private static final Duration FAST_POLL = Duration.ofMillis(100);
	private static final Duration POLL = Duration.ofMillis(500);

	private final RcloneProperties props;
	private final RestClient http;
	private final AtomicLong jobCounter = new AtomicLong();

	RcloneRemote(RcloneProperties props) {
		this.props = props;
		var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
		var factory = new JdkClientHttpRequestFactory(client);
		// Long operations run as rclone background jobs, so every call here returns quickly
		factory.setReadTimeout(Duration.ofMinutes(2));
		this.http = RestClient.builder()
				.baseUrl(props.url())
				.requestFactory(factory)
				.defaultHeaders(h -> h.setBasicAuth(props.user(), props.pass() == null ? "" : props.pass()))
				.build();
	}

	record Item(@JsonProperty("Path") String path, @JsonProperty("Size") long size,
			@JsonProperty("IsDir") boolean dir, @JsonProperty("Hashes") Map<String, String> hashes) {
	}

	record ListResponse(List<Item> list) {
	}

	record StatResponse(Item item) {
	}

	record JobId(long jobid) {
	}

	/** job/status; {@code output} is the operation's result once finished. */
	record JobResult<T>(boolean finished, boolean success, String error, T output) {
	}

	record Stats(long bytes, double speed, long listed, long errors, String lastError) {
	}

	record ErrorBody(String error) {
	}

	record Remotes(List<String> remotes) {
	}

	@Override
	public Optional<String> check() {
		if (!props.configured()) {
			return Optional.of("B2 is not configured: set RCLONE_REMOTE and B2_BUCKET.");
		}
		Remotes res;
		try {
			res = call("config/listremotes", Map.of(), Remotes.class);
		} catch (ResourceAccessException e) {
			return Optional.of("Can't reach rclone at " + props.url() + ". Is the rclone container running?");
		} catch (RcloneException e) {
			if (e.getMessage().contains("is a directory")) {
				return Optional.of("rclone's config is a folder, not a file. RCLONE_CONF must be the absolute path of "
						+ "your rclone.conf file on the server. If the path didn't exist, Docker created an empty "
						+ "folder there: delete that folder, put rclone.conf at that path, and redeploy.");
			}
			if (e.getMessage().contains("401") || e.getMessage().toLowerCase().contains("unauthorized")) {
				return Optional.of("rclone rejected the login: RC_USER/RC_PASS don't match the rclone container.");
			}
			return Optional.of("rclone config problem: " + e.getMessage());
		}
		List<String> remotes = res.remotes() == null ? List.of() : res.remotes();
		if (!remotes.contains(props.remote())) {
			return Optional.of("rclone.conf has no remote named \"" + props.remote() + "\" (RCLONE_REMOTE). "
					+ (remotes.isEmpty() ? "It defines no remotes; is it the right file?"
							: "It defines: " + String.join(", ", remotes) + "."));
		}
		return Optional.empty();
	}

	@Override
	public Map<String, RemoteFile> list(String console, String dir, Monitor monitor) {
		requireConfigured();
		String base = dir == null ? "" : dir;
		ListResponse res;
		try {
			res = runJob("operations/list", Map.of("fs", props.remoteFs(console), "remote", base,
					"opt", Map.of("recurse", true, "filesOnly", true, "showHash", true, "hashTypes", List.of("sha1"),
							"noMimeType", true, "noModTime", true)),
					new ParameterizedTypeReference<>() {
					}, monitor);
		} catch (RcloneException e) {
			// A folder that was never uploaded doesn't exist in B2 yet
			if (e.getMessage().contains("directory not found")) {
				return Map.of();
			}
			throw e;
		}
		Map<String, RemoteFile> files = new HashMap<>();
		for (Item item : res == null || res.list() == null ? List.<Item>of() : res.list()) {
			// Path is relative to the console folder in current rclone; prefix defensively if relative to dir
			String path = base.isEmpty() || item.path().startsWith(base + "/") ? item.path() : base + "/" + item.path();
			files.put(path, toRemote(path, item));
		}
		return files;
	}

	@Override
	public Optional<RemoteFile> stat(String console, String relPath, Monitor monitor) {
		requireConfigured();
		StatResponse res = runJob("operations/stat", Map.of("fs", props.remoteFs(console), "remote", relPath,
				"opt", Map.of("showHash", true, "hashTypes", List.of("sha1"), "noMimeType", true)),
				new ParameterizedTypeReference<>() {
				}, monitor);
		return res == null || res.item() == null || res.item().dir() ? Optional.empty()
				: Optional.of(toRemote(relPath, res.item()));
	}

	@Override
	public void upload(String console, String relPath, Monitor monitor) {
		requireConfigured();
		runJob("operations/copyfile", Map.of(
				"srcFs", props.localFs(console), "srcRemote", relPath,
				"dstFs", props.remoteFs(console), "dstRemote", relPath,
				// Error out instead of overwriting a file that changed in B2
				"_config", Map.of("Immutable", true)),
				new ParameterizedTypeReference<JobResult<Map<String, Object>>>() {
				}, monitor);
	}

	/**
	 * Runs an rclone operation as a background rclone job and polls it, so it can be
	 * cancelled (job/stop) at any point and its live stats (bytes, speed, errors it is
	 * retrying) are reported, even while a single call takes minutes.
	 */
	private <T> T runJob(String path, Map<String, ?> params, ParameterizedTypeReference<JobResult<T>> resultType,
			Monitor monitor) {
		String group = "gamevault-" + jobCounter.incrementAndGet();
		Map<String, Object> body = new HashMap<>(params);
		body.put("_async", true);
		body.put("_group", group);
		long jobId = call(path, body, JobId.class).jobid();
		try {
			for (int poll = 0;; poll++) {
				if (monitor.cancelled()) {
					stopQuietly(jobId);
					throw new CancelledException();
				}
				JobResult<T> status = callTyped("job/status", Map.of("jobid", jobId), resultType);
				Stats stats = call("core/stats", Map.of("group", group), Stats.class);
				// rclone retries failed requests quietly; surface the latest error while it does
				String retryError = stats.errors() > 0 && stats.lastError() != null && !stats.lastError().isBlank()
						? stats.lastError()
						: null;
				monitor.progress(stats.bytes(), (long) stats.speed(), stats.listed(), retryError);
				if (status.finished()) {
					if (!status.success()) {
						throw new RcloneException(path + ": " + status.error());
					}
					return status.output();
				}
				// Quick calls (stat, small listings) finish fast; long ones are polled twice a second
				sleep(poll < 5 ? FAST_POLL : POLL);
			}
		} finally {
			callQuietly("core/stats-delete", Map.of("group", group));
		}
	}

	private static RemoteFile toRemote(String relPath, Item item) {
		String sha1 = item.hashes() == null ? null : item.hashes().get("sha1");
		return new RemoteFile(relPath, item.size(), sha1 == null || sha1.isBlank() ? null : sha1.toLowerCase());
	}

	private <T> T call(String path, Map<String, ?> body, Class<T> type) {
		return callTyped(path, body, ParameterizedTypeReference.forType(type));
	}

	private <T> T callTyped(String path, Map<String, ?> body, ParameterizedTypeReference<T> type) {
		try {
			return http.post().uri("/" + path).body(body).retrieve().body(type);
		} catch (HttpStatusCodeException e) {
			// rclone returns {"error": "...", ...} with a 4xx/5xx status
			ErrorBody error = null;
			try {
				error = e.getResponseBodyAs(ErrorBody.class);
			} catch (RuntimeException ignored) {
				// not JSON; fall back to the raw body
			}
			String message = error != null && error.error() != null ? error.error()
					: e.getStatusCode().value() + " " + e.getResponseBodyAsString();
			throw new RcloneException(path + ": " + message);
		}
	}

	private void callQuietly(String path, Map<String, ?> body) {
		try {
			call(path, body, Map.class);
		} catch (RuntimeException e) {
			log.debug("rclone {} failed: {}", path, e.getMessage());
		}
	}

	private void stopQuietly(long jobId) {
		callQuietly("job/stop", Map.of("jobid", jobId));
	}

	private void requireConfigured() {
		if (!props.configured()) {
			throw new RcloneException("B2 is not configured: set RCLONE_REMOTE and B2_BUCKET");
		}
	}

	private static void sleep(Duration duration) {
		try {
			Thread.sleep(duration);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new CancelledException();
		}
	}

	static class RcloneException extends RuntimeException {
		RcloneException(String message) {
			super(message);
		}
	}
}
