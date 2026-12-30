package io.gamevault.scan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.gamevault.model.ConsoleSummary;
import io.gamevault.model.Game;
import io.gamevault.model.GameStatus;
import io.gamevault.TestDb;
import io.gamevault.model.ScanResult;
import io.gamevault.sync.FileStateRepository;
import io.gamevault.sync.SyncRunRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ScannerServiceTest {

	@TempDir
	Path root;

	private ScannerService scanner;

	@BeforeEach
	void setUp() throws IOException {
		write("ps2/Paint Wolf.chd", 10);
		write("ps2/Fog Castle.chd", 5);
		write("gamecube/Orbit Hunter/a8f2c1.rvz", 30);
		write("gamecube/Orbit Hunter/a8f2c1.bca", 1);
		write("gamecube/Sprout Squad/77e0d9.rvz", 20);
		write("3ds/USA/Sword Quest.3ds", 40);
		write("3ds/USA/Moon Jumper.3ds", 35);
		write("3ds/Europe/Puzzle Pals/game.cia", 25);
		write("3ds/Europe/Puzzle Pals/update.cia", 2);
		// Clutter that must be ignored
		write("ps2/.DS_Store", 1);
		write("gamecube/Sprout Squad/Thumbs.db", 1);
		write(".hidden-console/x.bin", 1);

		scanner = scanner(root, "3ds=2");
	}

	@Test
	void findsConsolesSortedByName() {
		assertThat(scanner.scan().consoles()).extracting(ConsoleSummary::name)
				.containsExactly("3ds", "gamecube", "ps2");
	}

	@Test
	void singleFilesAreGames() {
		List<Game> games = gamesOf("ps2");
		assertThat(games).extracting(Game::name).containsExactly("Fog Castle.chd", "Paint Wolf.chd");
		assertThat(games).allSatisfy(g -> {
			assertThat(g.folder()).isFalse();
			assertThat(g.fileCount()).isEqualTo(1);
		});
	}

	@Test
	void foldersAreGamesWithAllTheirFiles() {
		List<Game> games = gamesOf("gamecube");
		assertThat(games).extracting(Game::name).containsExactly("Orbit Hunter", "Sprout Squad");
		Game orbitHunter = games.getFirst();
		assertThat(orbitHunter.folder()).isTrue();
		assertThat(orbitHunter.fileCount()).isEqualTo(2);
		assertThat(orbitHunter.sizeBytes()).isEqualTo(31);
		assertThat(scanner.inventory().files(orbitHunter.id()).orElseThrow())
				.extracting(f -> f.relPath()).containsExactly("Orbit Hunter/a8f2c1.bca", "Orbit Hunter/a8f2c1.rvz");
	}

	@Test
	void depthTwoConsoleHasGroupsAndCountsAtBothLevels() {
		Inventory inv = scanner.scan();
		ConsoleSummary threeDs = inv.consoles().getFirst();
		assertThat(threeDs.gameCount()).isEqualTo(3);
		assertThat(threeDs.fileCount()).isEqualTo(4);
		assertThat(threeDs.statusCounts().get(GameStatus.UNCHECKED)).isEqualTo(3);
		assertThat(threeDs.fileStatusCounts().get(GameStatus.UNCHECKED)).isEqualTo(4);

		assertThat(threeDs.groups()).extracting(g -> g.path(), g -> g.gameCount(), g -> g.fileCount())
				.containsExactly(
						tuple("Europe", 1, 2),
						tuple("USA", 2, 2));

		assertThat(gamesOf("3ds")).extracting(Game::relPath, Game::group)
				.containsExactly(
						tuple("Europe/Puzzle Pals", "Europe"),
						tuple("USA/Moon Jumper.3ds", "USA"),
						tuple("USA/Sword Quest.3ds", "USA"));
	}

	@Test
	void idsStayStableAcrossRescans() throws IOException {
		long paintWolf = idOf("ps2", "Paint Wolf.chd");
		write("ps2/Aardvark.chd", 1);
		scanner.scan();
		assertThat(idOf("ps2", "Paint Wolf.chd")).isEqualTo(paintWolf);
	}

	@Test
	void firstScanIsInitialWithNoChanges() {
		ScanResult result = scanner.scan().lastScan();
		assertThat(result.initial()).isTrue();
		assertThat(result.consoleCount()).isEqualTo(3);
		assertThat(result.gameCount()).isEqualTo(7);
		assertThat(result.fileCount()).isEqualTo(9);
		assertThat(result.addedGames()).isEmpty();
	}

	@Test
	void rescanReportsAddedRemovedAndChangedGamesAndConsoles() throws IOException {
		scanner.scan();

		write("ps2/Shrine Story.chd", 7);                        // new game
		Files.delete(root.resolve("ps2/Fog Castle.chd"));            // removed game
		write("gamecube/Sprout Squad/77e0d9.rvz", 99);              // changed size
		write("gamecube/Orbit Hunter/extra.bin", 1);         // new file in an existing game
		write("wii/Star Galaxy/b1.rvz", 3);            // new console
		deleteTree(root.resolve("3ds"));                      // removed console

		ScanResult result = scanner.scan().lastScan();
		assertThat(result.initial()).isFalse();
		assertThat(result.addedConsoles()).containsExactly("wii");
		assertThat(result.removedConsoles()).containsExactly("3ds");
		assertThat(result.addedGames()).containsExactly("ps2/Shrine Story.chd", "wii/Star Galaxy");
		assertThat(result.removedGames()).containsExactly("3ds/Europe/Puzzle Pals", "3ds/USA/Moon Jumper.3ds",
				"3ds/USA/Sword Quest.3ds", "ps2/Fog Castle.chd");
		assertThat(result.changedGames()).containsExactly("gamecube/Orbit Hunter", "gamecube/Sprout Squad");
	}

	@Test
	void rescanWithoutChangesReportsNothing() {
		scanner.scan();
		ScanResult result = scanner.scan().lastScan();
		assertThat(result.addedGames()).isEmpty();
		assertThat(result.removedGames()).isEmpty();
		assertThat(result.changedGames()).isEmpty();
		assertThat(result.addedConsoles()).isEmpty();
		assertThat(result.removedConsoles()).isEmpty();
	}

	@Test
	void missingRootGivesNoConsoles() {
		var empty = scanner(root.resolve("nope"), "");
		assertThat(empty.scan().consoles()).isEmpty();
	}

	@Test
	void rollUpTakesWorstStatus() {
		assertThat(GameStatus.rollUp(List.of(GameStatus.VERIFIED, GameStatus.NOT_SYNCED, GameStatus.UNCHECKED)))
				.isEqualTo(GameStatus.NOT_SYNCED);
		assertThat(GameStatus.rollUp(List.of(GameStatus.VERIFIED, GameStatus.VERIFIED))).isEqualTo(GameStatus.VERIFIED);
		assertThat(GameStatus.rollUp(List.of(GameStatus.REMOTE_ONLY, GameStatus.MISMATCH))).isEqualTo(GameStatus.MISMATCH);
	}

	@TempDir
	Path dbDir;

	private ScannerService scanner(Path gamesRoot, String depths) {
		var props = new GamevaultProperties(gamesRoot, depths);
		var jdbc = TestDb.create(dbDir);
		return new ScannerService(props, new GameLayout(props), new FileStateRepository(jdbc),
				new SyncRunRepository(jdbc));
	}

	private List<Game> gamesOf(String console) {
		Inventory inv = scanner.inventory();
		long id = inv.consoles().stream().filter(c -> c.name().equals(console)).findFirst().orElseThrow().id();
		return inv.gamesByConsole().get(id);
	}

	private long idOf(String console, String relPath) {
		return gamesOf(console).stream().filter(g -> g.relPath().equals(relPath)).findFirst().orElseThrow().id();
	}

	private static void deleteTree(Path dir) throws IOException {
		try (var paths = Files.walk(dir)) {
			for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.delete(p);
			}
		}
	}

	private void write(String relPath, int bytes) throws IOException {
		Path p = root.resolve(relPath);
		Files.createDirectories(p.getParent());
		Files.write(p, new byte[bytes]);
	}
}
