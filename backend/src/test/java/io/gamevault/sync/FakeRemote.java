package io.gamevault.sync;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;

/** In-memory B2: console -> relPath -> file. Uploads hash the local file like B2 does. */
class FakeRemote implements RemoteStore {

	final Map<String, Map<String, RemoteFile>> files = new ConcurrentHashMap<>();
	final List<String> uploads = new ArrayList<>();
	private final Path gamesRoot;
	/** When set, {@link #check()} reports this problem. */
	volatile String problem;
	/** When set, uploads wait here (to hold a job "running" in tests). */
	volatile CountDownLatch gate;
	/** When set, listings wait here, like a stalled B2 listing. */
	volatile CountDownLatch listGate;
	/** Reported as the remote's retry error while a call waits on a gate. */
	volatile String retryError;

	FakeRemote(Path gamesRoot) {
		this.gamesRoot = gamesRoot;
	}

	void put(String console, String relPath, long size, String sha1) {
		files.computeIfAbsent(console, k -> new ConcurrentHashMap<>()).put(relPath, new RemoteFile(relPath, size, sha1));
	}

	@Override
	public Optional<String> check() {
		return Optional.ofNullable(problem);
	}

	@Override
	public Map<String, RemoteFile> list(String console, String dir, Monitor monitor) {
		await(listGate, monitor);
		Map<String, RemoteFile> result = new TreeMap<>();
		files.getOrDefault(console, Map.of()).forEach((path, f) -> {
			if (dir == null || path.startsWith(dir + "/")) {
				result.put(path, f);
			}
		});
		return result;
	}

	@Override
	public Optional<RemoteFile> stat(String console, String relPath, Monitor monitor) {
		return Optional.ofNullable(files.getOrDefault(console, Map.of()).get(relPath));
	}

	@Override
	public void upload(String console, String relPath, Monitor monitor) {
		if (files.getOrDefault(console, Map.of()).containsKey(relPath)) {
			throw new IllegalStateException("Immutable: refusing to overwrite " + relPath);
		}
		await(gate, monitor);
		Path file = gamesRoot.resolve(console).resolve(relPath);
		try {
			String sha1 = Hasher.sha1(file, n -> { }, () -> false);
			long size = Files.size(file);
			monitor.progress(size, 0, 0, null);
			put(console, relPath, size, sha1);
			synchronized (uploads) {
				uploads.add(console + "/" + relPath);
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** Blocks like a slow remote call, honouring cancellation and reporting progress. */
	private void await(CountDownLatch latch, Monitor monitor) {
		while (latch != null && latch.getCount() > 0) {
			if (monitor.cancelled()) {
				throw new CancelledException();
			}
			monitor.progress(0, 0, 0, retryError);
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				throw new CancelledException();
			}
		}
	}
}
