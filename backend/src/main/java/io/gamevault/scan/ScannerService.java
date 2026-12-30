package io.gamevault.scan;

import io.gamevault.model.ConsoleSummary;
import io.gamevault.model.Game;
import io.gamevault.model.GameFile;
import io.gamevault.model.GameStatus;
import io.gamevault.model.GroupSummary;
import io.gamevault.model.ScanResult;
import io.gamevault.model.StatusCounts;
import io.gamevault.sync.FileState;
import io.gamevault.sync.FileStateRepository;
import io.gamevault.sync.SyncRun;
import io.gamevault.sync.SyncRunRepository;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Walks the games folder: every first-level folder is a console, and files inside
 * are grouped into games by {@link GameLayout}. Walking only reads names, sizes and
 * mtimes (no hashing), so rescans are cheap. Statuses come from the stored per-file
 * state ({@link FileStateRepository}); files known to be in B2 but missing locally
 * are included as {@code remote_only}.
 */
@Service
public class ScannerService {

	private static final Logger log = LoggerFactory.getLogger(ScannerService.class);

	// OS and NAS clutter that is never part of a game
	private static final Set<String> JUNK = Set.of("Thumbs.db", "desktop.ini", "@eaDir", "#recycle", "$RECYCLE.BIN",
			"System Volume Information", "lost+found");

	private static final Comparator<String> BY_NAME = String.CASE_INSENSITIVE_ORDER;

	private final Path gamesRoot;
	private final GameLayout layout;
	private final FileStateRepository states;
	private final SyncRunRepository runs;

	// Ids stay stable across rescans for the life of the process (keyed by path)
	private final Map<String, Long> ids = new ConcurrentHashMap<>();
	private final AtomicLong nextConsoleId = new AtomicLong(1);
	private final AtomicLong nextGameId = new AtomicLong(1);

	/** Local files per console from the last walk. */
	private volatile Map<String, List<LocalFile>> localFiles;
	private volatile ScanResult lastScan;
	private volatile Inventory inventory;

	public ScannerService(GamevaultProperties props, GameLayout layout, FileStateRepository states,
			SyncRunRepository runs) {
		this.gamesRoot = props.gamesRoot();
		this.layout = layout;
		this.states = states;
		this.runs = runs;
	}

	/** A file on disk; {@code relPath} is relative to its console folder, '/'-separated. */
	public record LocalFile(String relPath, long size, Instant modifiedAt) {
		public long mtimeMillis() {
			return modifiedAt.toEpochMilli();
		}
	}

	/** Latest inventory, scanning first if none has run yet. */
	public Inventory inventory() {
		Inventory current = inventory;
		return current != null ? current : scan();
	}

	public Path gamesRoot() {
		return gamesRoot;
	}

	/**
	 * Rescans the games folder and records what changed since the previous scan.
	 * Calls are serialized; a request that arrives during a scan waits and then rescans.
	 */
	public synchronized Inventory scan() {
		long started = System.nanoTime();
		Instant scannedAt = Instant.now();

		Map<String, List<LocalFile>> walked = new TreeMap<>(BY_NAME);
		if (!Files.isDirectory(gamesRoot)) {
			log.warn("Games root {} is not a directory; nothing to scan", gamesRoot);
		} else {
			for (Path dir : listConsoleDirs()) {
				walked.put(dir.getFileName().toString(), walk(dir, dir));
			}
		}

		Map<String, Integer> fingerprints = fingerprints(walked);
		ScanResult result = compare(walked, fingerprints, scannedAt, (System.nanoTime() - started) / 1_000_000);
		localFiles = walked;
		lastScan = result;
		Inventory built = build(fingerprints);
		log.info("Scanned {} consoles, {} games in {} ms (+{} -{} ~{} games)", result.consoleCount(),
				result.gameCount(), result.durationMs(), result.addedGames().size(), result.removedGames().size(),
				result.changedGames().size());
		return built;
	}

	/** Rebuilds statuses from stored state without walking the disk (e.g. while a job runs). */
	public synchronized Inventory refreshStatuses() {
		if (localFiles == null) {
			return scan();
		}
		return build(inventory.fingerprints());
	}

	/** Local files at or under {@code scope} (a game or file path; null for the whole console). */
	public List<LocalFile> walkScope(String console, String scope) {
		Path consoleDir = gamesRoot.resolve(console);
		Path start = scope == null ? consoleDir : consoleDir.resolve(scope);
		if (!start.normalize().startsWith(consoleDir.normalize())) {
			throw new IllegalArgumentException("Path escapes the console folder: " + scope);
		}
		if (!Files.exists(start, LinkOption.NOFOLLOW_LINKS)) {
			return List.of();
		}
		return walk(consoleDir, start);
	}

	private Inventory build(Map<String, Integer> fingerprints) {
		Map<String, Map<String, FileState>> stored = states.findAll();
		Map<String, SyncRun> lastRuns = runs.latestConsoleRuns();

		// Consoles on disk, plus consoles that only have files in B2 now
		Set<String> names = new TreeSet<>(BY_NAME);
		names.addAll(localFiles.keySet());
		stored.forEach((console, files) -> {
			if (files.values().stream().anyMatch(FileState::remotePresent)) {
				names.add(console);
			}
		});

		List<ConsoleSummary> consoles = new ArrayList<>();
		Map<Long, List<Game>> gamesByConsole = new HashMap<>();
		Map<Long, List<GameFile>> filesByGame = new HashMap<>();

		for (String name : names) {
			long consoleId = ids.computeIfAbsent("console:" + name, k -> nextConsoleId.getAndIncrement());
			int depth = layout.depthFor(name);
			List<GameFile> files = filesOf(localFiles.getOrDefault(name, List.of()),
					stored.getOrDefault(name, Map.of()));

			List<Game> gameRows = new ArrayList<>();
			Map<String, GroupBuilder> groups = new TreeMap<>(BY_NAME);
			GroupBuilder total = new GroupBuilder(null);

			for (GameBuilder g : groupIntoGames(depth, files)) {
				long gameId = ids.computeIfAbsent("game:" + name + "/" + g.key, k -> nextGameId.getAndIncrement());
				Game game = g.build(gameId, consoleId);
				gameRows.add(game);
				filesByGame.put(gameId, List.copyOf(g.files));
				total.add(game);
				if (g.group != null) {
					groups.computeIfAbsent(g.group, GroupBuilder::new).add(game);
				}
			}

			SyncRun lastRun = lastRuns.get(name);
			gamesByConsole.put(consoleId, List.copyOf(gameRows));
			consoles.add(new ConsoleSummary(consoleId, name, gamesRoot.resolve(name).toString(), depth,
					lastRun == null ? null : lastRun.finishedAt(), lastRun == null ? null : lastRun.status(),
					total.games, total.files, total.size, total.statusCounts, total.fileStatusCounts,
					groups.values().stream().map(GroupBuilder::build).toList()));
		}

		inventory = new Inventory(List.copyOf(consoles), Map.copyOf(gamesByConsole), Map.copyOf(filesByGame),
				fingerprints, lastScan);
		return inventory;
	}

	/** Local files with their status, plus files that are only in B2. */
	private static List<GameFile> filesOf(List<LocalFile> local, Map<String, FileState> stored) {
		List<GameFile> files = new ArrayList<>();
		Set<String> localPaths = new HashSet<>();
		for (LocalFile f : local) {
			localPaths.add(f.relPath());
			FileState s = stored.get(f.relPath());
			GameStatus status = FileState.statusOf(s, f.size(), f.mtimeMillis());
			files.add(new GameFile(f.relPath(), f.size(), f.modifiedAt(), status,
					s == null ? null : s.cachedSha1(f.size(), f.mtimeMillis()),
					s == null || !s.remotePresent() ? null : s.remoteSha1(),
					status == GameStatus.VERIFIED ? s.lastVerifiedAt() : null,
					s == null ? null : s.lastUploadedAt()));
		}
		for (FileState s : stored.values()) {
			if (s.remotePresent() && !localPaths.contains(s.relPath())) {
				files.add(new GameFile(s.relPath(), s.remoteSize(), null, GameStatus.REMOTE_ONLY, null,
						s.remoteSha1(), null, s.lastUploadedAt()));
			}
		}
		return files;
	}

	private ScanResult compare(Map<String, List<LocalFile>> walked, Map<String, Integer> fingerprints,
			Instant scannedAt, long durationMs) {
		int games = fingerprints.size();
		int files = walked.values().stream().mapToInt(List::size).sum();
		Inventory previous = inventory;
		if (previous == null) {
			return new ScanResult(scannedAt, durationMs, true, walked.size(), games, files,
					List.of(), List.of(), List.of(), List.of(), List.of());
		}

		Set<String> before = localFiles.keySet();
		Set<String> after = walked.keySet();
		Map<String, Integer> old = previous.fingerprints();

		return new ScanResult(scannedAt, durationMs, false, walked.size(), games, files,
				sorted(after.stream().filter(c -> !before.contains(c))),
				sorted(before.stream().filter(c -> !after.contains(c))),
				sorted(fingerprints.keySet().stream().filter(k -> !old.containsKey(k))),
				sorted(old.keySet().stream().filter(k -> !fingerprints.containsKey(k))),
				sorted(fingerprints.keySet().stream()
						.filter(k -> old.containsKey(k) && !Objects.equals(old.get(k), fingerprints.get(k)))));
	}

	/** Per local game ("console/relPath"): changes when a file is added, removed, resized or touched. */
	private Map<String, Integer> fingerprints(Map<String, List<LocalFile>> walked) {
		Map<String, List<Integer>> perGame = new HashMap<>();
		walked.forEach((console, files) -> {
			int depth = layout.depthFor(console);
			for (LocalFile f : files) {
				String key = console + "/" + layout.place(f.relPath(), depth).gameKey();
				perGame.computeIfAbsent(key, k -> new ArrayList<>())
						.add(Objects.hash(f.relPath(), f.size(), f.modifiedAt()));
			}
		});
		Map<String, Integer> result = new HashMap<>();
		perGame.forEach((key, hashes) -> result.put(key, hashes.stream().sorted().toList().hashCode()));
		return Map.copyOf(result);
	}

	private static List<String> sorted(Stream<String> items) {
		return items.sorted(BY_NAME).toList();
	}

	private List<Path> listConsoleDirs() {
		try (Stream<Path> entries = Files.list(gamesRoot)) {
			return entries
					.filter(p -> Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS) && !isIgnored(p))
					.sorted(Comparator.comparing(p -> p.getFileName().toString(), BY_NAME))
					.toList();
		} catch (IOException e) {
			log.error("Cannot list games root {}", gamesRoot, e);
			return List.of();
		}
	}

	/** Regular files under {@code start}, with paths relative to {@code consoleDir}. Symlinks are not followed. */
	private static List<LocalFile> walk(Path consoleDir, Path start) {
		List<LocalFile> files = new ArrayList<>();
		try {
			Files.walkFileTree(start, new SimpleFileVisitor<>() {
				@Override
				public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
					return !dir.equals(consoleDir) && isIgnored(dir) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
					if (attrs.isRegularFile() && !isIgnored(file)) {
						String rel = consoleDir.relativize(file).toString().replace('\\', '/');
						files.add(new LocalFile(rel, attrs.size(), attrs.lastModifiedTime().toInstant()));
					}
					return FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFileFailed(Path file, IOException e) {
					log.warn("Skipping unreadable {}: {}", file, e.getMessage());
					return FileVisitResult.CONTINUE;
				}
			});
		} catch (IOException e) {
			log.error("Failed to scan {}", start, e);
		}
		files.sort(Comparator.comparing(LocalFile::relPath, BY_NAME));
		return files;
	}

	private List<GameBuilder> groupIntoGames(int depth, List<GameFile> files) {
		Map<String, GameBuilder> games = new TreeMap<>(BY_NAME);
		for (GameFile f : files) {
			GameLayout.Placement p = layout.place(f.relPath(), depth);
			games.computeIfAbsent(p.gameKey(), k -> new GameBuilder(k, p.group())).files.add(f);
		}
		return List.copyOf(games.values());
	}

	private static boolean isIgnored(Path p) {
		String name = p.getFileName().toString();
		return name.startsWith(".") || JUNK.contains(name);
	}

	private static final class GameBuilder {
		final String key;
		final String group;
		final List<GameFile> files = new ArrayList<>();

		GameBuilder(String key, String group) {
			this.key = key;
			this.group = group;
		}

		Game build(long id, long consoleId) {
			files.sort(Comparator.comparing(GameFile::relPath, BY_NAME));
			StatusCounts counts = new StatusCounts();
			long size = 0;
			Instant verified = null;
			Instant uploaded = null;
			for (GameFile f : files) {
				counts.add(f.status());
				size += f.sizeBytes();
				if (f.lastUploadedAt() != null && (uploaded == null || f.lastUploadedAt().isAfter(uploaded))) {
					uploaded = f.lastUploadedAt();
				}
			}
			GameStatus status = GameStatus.rollUp(files.stream().map(GameFile::status).toList());
			if (status == GameStatus.VERIFIED) {
				// The game is only as recently verified as its least recently verified file
				verified = files.stream().map(GameFile::lastVerifiedAt).filter(Objects::nonNull)
						.min(Comparator.naturalOrder()).orElse(null);
			}
			// A single file whose path is the game key is a file game; anything else is a folder game
			boolean folder = files.size() > 1 || !files.getFirst().relPath().equals(key);
			String name = key.substring(key.lastIndexOf('/') + 1);
			return new Game(id, consoleId, name, key, group, folder, files.size(), size, status, counts, verified,
					uploaded);
		}
	}

	private static final class GroupBuilder {
		final String path;
		int games;
		int files;
		long size;
		final StatusCounts statusCounts = new StatusCounts();
		final StatusCounts fileStatusCounts = new StatusCounts();

		GroupBuilder(String path) {
			this.path = path;
		}

		void add(Game game) {
			games++;
			files += game.fileCount();
			size += game.sizeBytes();
			statusCounts.add(game.status());
			fileStatusCounts.addAll(game.fileStatusCounts());
		}

		GroupSummary build() {
			return new GroupSummary(path, games, files, size, statusCounts, fileStatusCounts);
		}
	}
}
