package io.gamevault.sync;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class FileStateRepository {

	private final JdbcClient jdbc;

	public FileStateRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** All stored states, keyed by console then relPath. */
	public Map<String, Map<String, FileState>> findAll() {
		Map<String, Map<String, FileState>> result = new HashMap<>();
		jdbc.sql("SELECT * FROM file_state").query(FileStateRepository::map).list()
				.forEach(s -> result.computeIfAbsent(s.console(), k -> new HashMap<>()).put(s.relPath(), s));
		return result;
	}

	/** States of one console at or under {@code scope} (a file or folder path; null for the whole console). */
	public Map<String, FileState> findInScope(String console, String scope) {
		Map<String, FileState> result = new HashMap<>();
		List<FileState> rows = scope == null
				? jdbc.sql("SELECT * FROM file_state WHERE console = ?").param(console)
						.query(FileStateRepository::map).list()
				: jdbc.sql("SELECT * FROM file_state WHERE console = ? AND (rel_path = ? OR substr(rel_path, 1, ?) = ?)")
						.params(console, scope, scope.length() + 1, scope + "/")
						.query(FileStateRepository::map).list();
		rows.forEach(s -> result.put(s.relPath(), s));
		return result;
	}

	public void saveLocalHash(String console, String relPath, long size, long mtimeMillis, String sha1) {
		jdbc.sql("""
				INSERT INTO file_state (console, rel_path, local_size, local_mtime, local_sha1) VALUES (?, ?, ?, ?, ?)
				ON CONFLICT (console, rel_path) DO UPDATE SET
				    local_size = excluded.local_size, local_mtime = excluded.local_mtime, local_sha1 = excluded.local_sha1
				""").params(console, relPath, size, mtimeMillis, sha1).update();
	}

	/** Records a B2 check; {@code remoteSize} null means the file was not in B2. */
	public void saveRemote(String console, String relPath, Instant checkedAt, Long remoteSize, String remoteSha1) {
		jdbc.sql("""
				INSERT INTO file_state (console, rel_path, remote_checked_at, remote_size, remote_sha1) VALUES (?, ?, ?, ?, ?)
				ON CONFLICT (console, rel_path) DO UPDATE SET
				    remote_checked_at = excluded.remote_checked_at, remote_size = excluded.remote_size,
				    remote_sha1 = excluded.remote_sha1
				""").params(console, relPath, checkedAt.toEpochMilli(), remoteSize, remoteSha1).update();
	}

	public void markVerified(String console, String relPath, Instant at) {
		jdbc.sql("UPDATE file_state SET last_verified_at = ? WHERE console = ? AND rel_path = ?")
				.params(at.toEpochMilli(), console, relPath).update();
	}

	public void markUploaded(String console, String relPath, Instant at) {
		jdbc.sql("UPDATE file_state SET last_uploaded_at = ? WHERE console = ? AND rel_path = ?")
				.params(at.toEpochMilli(), console, relPath).update();
	}

	public void delete(String console, String relPath) {
		jdbc.sql("DELETE FROM file_state WHERE console = ? AND rel_path = ?").params(console, relPath).update();
	}

	private static FileState map(ResultSet rs, int row) throws SQLException {
		return new FileState(rs.getString("console"), rs.getString("rel_path"),
				nullableLong(rs, "local_size"), nullableLong(rs, "local_mtime"), rs.getString("local_sha1"),
				instant(rs, "remote_checked_at"), nullableLong(rs, "remote_size"), rs.getString("remote_sha1"),
				instant(rs, "last_verified_at"), instant(rs, "last_uploaded_at"));
	}

	static Long nullableLong(ResultSet rs, String column) throws SQLException {
		long v = rs.getLong(column);
		return rs.wasNull() ? null : v;
	}

	static Instant instant(ResultSet rs, String column) throws SQLException {
		Long v = nullableLong(rs, column);
		return v == null ? null : Instant.ofEpochMilli(v);
	}
}
