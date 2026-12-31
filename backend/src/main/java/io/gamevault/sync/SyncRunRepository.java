package io.gamevault.sync;

import static io.gamevault.sync.FileStateRepository.instant;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SyncRunRepository {

	/** Keep the stored issue list bounded; a run over a whole console could produce many. */
	static final int MAX_STORED_ISSUES = 500;

	private final JdbcClient jdbc;

	public SyncRunRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public long insertQueued(String console, String path, String action, Instant createdAt) {
		return jdbc.sql("""
				INSERT INTO sync_runs (console, path, action, status, created_at) VALUES (?, ?, ?, 'queued', ?)
				RETURNING id
				""").params(console, path, action, createdAt.toEpochMilli()).query(Long.class).single();
	}

	public void save(SyncRun run) {
		StringBuilder issues = new StringBuilder();
		run.issues().stream().limit(MAX_STORED_ISSUES)
				.forEach(i -> issues.append(i.path().replace('\t', ' ').replace('\n', ' ')).append('\t')
						.append(i.message().replace('\n', ' ')).append('\n'));
		jdbc.sql("""
				UPDATE sync_runs SET status = ?, started_at = ?, finished_at = ?, files_total = ?, files_done = ?,
				    bytes_total = ?, bytes_done = ?, uploaded = ?, verified = ?, mismatched = ?, not_synced = ?,
				    remote_only = ?, message = ?, errors = ?
				WHERE id = ?
				""")
				.params(run.status(), millis(run.startedAt()), millis(run.finishedAt()), run.filesTotal(),
						run.filesDone(), run.bytesTotal(), run.bytesDone(), run.uploaded(), run.verified(),
						run.mismatched(), run.notSynced(), run.remoteOnly(), run.message(),
						issues.isEmpty() ? null : issues.toString(), run.id())
				.update();
	}

	public Optional<SyncRun> find(long id) {
		return jdbc.sql("SELECT * FROM sync_runs WHERE id = ?").param(id).query(SyncRunRepository::map).optional();
	}

	public List<SyncRun> findRecent(int limit) {
		return jdbc.sql("SELECT * FROM sync_runs WHERE hidden = 0 ORDER BY id DESC LIMIT ?").param(limit)
				.query(SyncRunRepository::map).list();
	}

	/** Latest finished whole-console run per console, for "last sync". */
	public Map<String, SyncRun> latestConsoleRuns() {
		Map<String, SyncRun> result = new HashMap<>();
		jdbc.sql("""
				SELECT r.* FROM sync_runs r
				JOIN (SELECT console, MAX(id) AS id FROM sync_runs
				      WHERE path IS NULL AND finished_at IS NOT NULL GROUP BY console) latest ON r.id = latest.id
				""").query(SyncRunRepository::map).list().forEach(r -> result.put(r.console(), r));
		return result;
	}

	/** Hides every finished run from the recent list. The rows stay in the database. */
	public int hideFinished() {
		return jdbc.sql("UPDATE sync_runs SET hidden = 1 WHERE hidden = 0 AND finished_at IS NOT NULL").update();
	}

	/** Runs left queued or running by a previous process can't resume. */
	public int failInterrupted(Instant now) {
		return jdbc.sql("""
				UPDATE sync_runs SET status = 'failed', finished_at = ?, message = 'Interrupted by an app restart'
				WHERE status IN ('queued', 'running')
				""").param(now.toEpochMilli()).update();
	}

	private static SyncRun map(ResultSet rs, int row) throws SQLException {
		List<SyncRun.Issue> issues = new ArrayList<>();
		String text = rs.getString("errors");
		if (text != null) {
			for (String line : text.split("\n")) {
				int tab = line.indexOf('\t');
				if (tab > 0) {
					issues.add(new SyncRun.Issue(line.substring(0, tab), line.substring(tab + 1)));
				}
			}
		}
		return new SyncRun(rs.getLong("id"), rs.getString("console"), rs.getString("path"), rs.getString("action"),
				rs.getString("status"), instant(rs, "created_at"), instant(rs, "started_at"),
				instant(rs, "finished_at"), rs.getInt("files_total"), rs.getInt("files_done"),
				rs.getLong("bytes_total"), rs.getLong("bytes_done"), null, null, 0, null, false, rs.getInt("uploaded"),
				rs.getInt("verified"), rs.getInt("mismatched"), rs.getInt("not_synced"), rs.getInt("remote_only"),
				rs.getString("message"), issues);
	}

	private static Long millis(Instant instant) {
		return instant == null ? null : instant.toEpochMilli();
	}
}
