package io.gamevault.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.gamevault.TestDb;
import io.gamevault.model.Game;
import io.gamevault.model.GameFile;
import io.gamevault.model.GameStatus;
import io.gamevault.scan.GameLayout;
import io.gamevault.scan.GamevaultProperties;
import io.gamevault.scan.Inventory;
import io.gamevault.scan.ScannerService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SyncServiceTest {

	@TempDir
	Path root;

	@TempDir
	Path dbDir;

	private FakeRemote remote;
	private ScannerService scanner;
	private SyncService sync;
	private SyncRunRepository runs;

	@BeforeEach
	void setUp() throws IOException {
		write("ps2/Paint Wolf.chd", "paint-wolf");
		write("ps2/Fog Castle.chd", "fog-castle");
		write("gamecube/Orbit Hunter/a1.rvz", "orbit-disc");
		write("gamecube/Orbit Hunter/a1.bca", "bca");

		var props = new GamevaultProperties(root, "");
		var jdbc = TestDb.create(dbDir);
		var states = new FileStateRepository(jdbc);
		runs = new SyncRunRepository(jdbc);
		remote = new FakeRemote(root);
		scanner = new ScannerService(props, new GameLayout(props), states, runs);
		sync = new SyncService(scanner, states, runs, remote);
		scanner.scan();
	}

	@Test
	void filesAreUncheckedBeforeAnyJob() {
		assertThat(game("ps2", "Paint Wolf.chd").status()).isEqualTo(GameStatus.UNCHECKED);
	}

	@Test
	void verifyMarksMissingFilesNotSyncedAndNeverUploads() {
		SyncRun run = await(sync.start("ps2", null, SyncRun.VERIFY));

		assertThat(run.status()).isEqualTo(SyncRun.SUCCEEDED);
		assertThat(run.notSynced()).isEqualTo(2);
		assertThat(remote.uploads).isEmpty();
		assertThat(game("ps2", "Paint Wolf.chd").status()).isEqualTo(GameStatus.NOT_SYNCED);
	}

	@Test
	void uploadCopiesMissingFilesAndVerifiesThem() {
		SyncRun run = await(sync.start("gamecube", "Orbit Hunter", SyncRun.UPLOAD));

		assertThat(run.status()).isEqualTo(SyncRun.SUCCEEDED);
		assertThat(run.uploaded()).isEqualTo(2);
		assertThat(run.verified()).isEqualTo(2);
		assertThat(remote.uploads).containsExactlyInAnyOrder("gamecube/Orbit Hunter/a1.rvz",
				"gamecube/Orbit Hunter/a1.bca");

		Game orbitHunter = game("gamecube", "Orbit Hunter");
		assertThat(orbitHunter.status()).isEqualTo(GameStatus.VERIFIED);
		assertThat(orbitHunter.lastVerifiedAt()).isNotNull();
		assertThat(orbitHunter.lastUploadedAt()).isNotNull();
		assertThat(files(orbitHunter)).allSatisfy(f -> assertThat(f.localSha1()).isEqualTo(f.remoteSha1()).isNotNull());
	}

	@Test
	void uploadOfOneFileLeavesTheRestAlone() {
		await(sync.start("ps2", "Paint Wolf.chd", SyncRun.UPLOAD));
		assertThat(remote.uploads).containsExactly("ps2/Paint Wolf.chd");
		assertThat(game("ps2", "Paint Wolf.chd").status()).isEqualTo(GameStatus.VERIFIED);
		assertThat(game("ps2", "Fog Castle.chd").status()).isEqualTo(GameStatus.UNCHECKED);
	}

	@Test
	void mismatchIsReportedAndNeverOverwritten() {
		remote.put("ps2", "Paint Wolf.chd", 5, "0000000000000000000000000000000000000000");

		SyncRun run = await(sync.start("ps2", null, SyncRun.UPLOAD));

		assertThat(run.mismatched()).isEqualTo(1);
		assertThat(run.issues()).extracting(SyncRun.Issue::path).containsExactly("Paint Wolf.chd");
		assertThat(remote.uploads).containsExactly("ps2/Fog Castle.chd");
		assertThat(game("ps2", "Paint Wolf.chd").status()).isEqualTo(GameStatus.MISMATCH);
		assertThat(game("ps2", "Fog Castle.chd").status()).isEqualTo(GameStatus.VERIFIED);
	}

	@Test
	void clearFinishedHidesRunsFromTheListButKeepsThem() {
		SyncRun run = await(sync.start("ps2", null, SyncRun.VERIFY));
		assertThat(sync.list(10)).extracting(SyncRun::id).contains(run.id());

		sync.clearFinished();

		assertThat(sync.list(10)).isEmpty();
		assertThat(sync.find(run.id())).isPresent();
		assertThat(runs.latestConsoleRuns()).containsKey("ps2");
	}

	@Test
	void sizeDifferenceIsAMismatch() {
		remote.put("ps2", "Fog Castle.chd", 999, "abc");
		SyncRun run = await(sync.start("ps2", "Fog Castle.chd", SyncRun.VERIFY));
		assertThat(run.mismatched()).isEqualTo(1);
		assertThat(game("ps2", "Fog Castle.chd").status()).isEqualTo(GameStatus.MISMATCH);
	}

	@Test
	void filesOnlyInB2ShowAsRemoteOnly() {
		remote.put("ps2", "Gone Game.chd", 10, "abc");
		remote.put("n64", "Mask Hunt.z64", 10, "def");

		SyncRun run = await(sync.start("ps2", null, SyncRun.VERIFY));
		assertThat(run.remoteOnly()).isEqualTo(1);
		assertThat(game("ps2", "Gone Game.chd").status()).isEqualTo(GameStatus.REMOTE_ONLY);
	}

	@Test
	void editingAFileAfterVerifyNeedsAnotherCheck() throws IOException {
		await(sync.start("ps2", "Fog Castle.chd", SyncRun.UPLOAD));
		assertThat(game("ps2", "Fog Castle.chd").status()).isEqualTo(GameStatus.VERIFIED);

		write("ps2/Fog Castle.chd", "fog-castle-changed!");
		scanner.scan();
		// Different size from the B2 copy: flagged without rehashing
		assertThat(game("ps2", "Fog Castle.chd").status()).isEqualTo(GameStatus.MISMATCH);
	}

	@Test
	void overlappingJobsAreRejectedButOthersQueue() {
		remote.gate = new CountDownLatch(1);
		SyncRun console = sync.start("ps2", null, SyncRun.UPLOAD);

		assertThatThrownBy(() -> sync.start("ps2", "Paint Wolf.chd", SyncRun.VERIFY))
				.isInstanceOf(SyncService.ConflictException.class);
		SyncRun other = sync.start("gamecube", "Orbit Hunter", SyncRun.VERIFY);
		assertThat(other.status()).isEqualTo(SyncRun.QUEUED);

		remote.gate.countDown();
		assertThat(await(console).status()).isEqualTo(SyncRun.SUCCEEDED);
		assertThat(await(other).status()).isEqualTo(SyncRun.SUCCEEDED);
	}

	@Test
	void cancelStopsARunningJob() throws InterruptedException {
		remote.gate = new CountDownLatch(1);
		SyncRun run = sync.start("ps2", null, SyncRun.UPLOAD);
		waitUntil(() -> SyncRun.RUNNING.equals(sync.find(run.id()).orElseThrow().status())
				&& "uploading".equals(sync.find(run.id()).orElseThrow().phase()));

		sync.cancel(run.id());
		SyncRun done = await(run);
		assertThat(done.status()).isEqualTo(SyncRun.CANCELLED);
		assertThat(remote.uploads).isEmpty();
		assertThat(runs.find(run.id()).orElseThrow().status()).isEqualTo(SyncRun.CANCELLED);
	}

	@Test
	void cancellingAQueuedJobRemovesItImmediately() {
		remote.gate = new CountDownLatch(1);
		SyncRun first = sync.start("ps2", null, SyncRun.UPLOAD);
		SyncRun queued = sync.start("gamecube", null, SyncRun.UPLOAD);

		assertThat(sync.cancel(queued.id()).orElseThrow().status()).isEqualTo(SyncRun.CANCELLED);
		remote.gate.countDown();
		await(first);
		assertThat(remote.uploads).noneMatch(u -> u.startsWith("gamecube/"));
	}

	@Test
	void jobFailsUpFrontWhenB2IsNotUsable() {
		remote.problem = "rclone's config is a folder, not a file.";
		SyncRun run = await(sync.start("ps2", null, SyncRun.UPLOAD));

		assertThat(run.status()).isEqualTo(SyncRun.FAILED);
		assertThat(run.message()).isEqualTo("rclone's config is a folder, not a file.");
		assertThat(run.filesDone()).isZero();
		assertThat(remote.uploads).isEmpty();
	}

	@Test
	void cancelWorksWhileB2ListingIsStuckAndShowsTheRetryError() {
		remote.listGate = new CountDownLatch(1);
		remote.retryError = "dial tcp: i/o timeout";
		SyncRun run = sync.start("ps2", null, SyncRun.UPLOAD);
		waitUntil(() -> sync.find(run.id()).orElseThrow().note() != null);

		SyncRun stuck = sync.find(run.id()).orElseThrow();
		assertThat(stuck.phase()).isEqualTo("listing");
		assertThat(stuck.note()).contains("retrying").contains("dial tcp: i/o timeout");

		assertThat(sync.cancel(run.id()).orElseThrow().cancelRequested()).isTrue();
		assertThat(await(run).status()).isEqualTo(SyncRun.CANCELLED);
		assertThat(remote.uploads).isEmpty();
	}

	@Test
	void overlapRules() {
		assertThat(SyncService.overlaps(null, "a")).isTrue();
		assertThat(SyncService.overlaps("a", "a/b.rvz")).isTrue();
		assertThat(SyncService.overlaps("a/b.rvz", "a")).isTrue();
		assertThat(SyncService.overlaps("a", "ab")).isFalse();
	}

	private SyncRun await(SyncRun started) {
		waitUntil(() -> !sync.find(started.id()).orElseThrow().active());
		return sync.find(started.id()).orElseThrow();
	}

	private static void waitUntil(java.util.function.BooleanSupplier condition) {
		long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
		while (!condition.getAsBoolean()) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("Timed out waiting");
			}
			try {
				Thread.sleep(10);
			} catch (InterruptedException e) {
				throw new AssertionError(e);
			}
		}
	}

	private Game game(String console, String relPath) {
		Inventory inv = scanner.inventory();
		long id = inv.consoles().stream().filter(c -> c.name().equals(console)).findFirst().orElseThrow().id();
		return inv.gamesByConsole().get(id).stream().filter(g -> g.relPath().equals(relPath)).findFirst()
				.orElseThrow();
	}

	private List<GameFile> files(Game game) {
		return scanner.inventory().files(game.id()).orElseThrow();
	}

	private void write(String relPath, String content) throws IOException {
		Path p = root.resolve(relPath);
		Files.createDirectories(p.getParent());
		Files.writeString(p, content);
	}
}
