package io.gamevault;

import java.nio.file.Path;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.sqlite.SQLiteDataSource;

/** A migrated SQLite database in a temp folder. */
public final class TestDb {

	private TestDb() {
	}

	public static JdbcClient create(Path dir) {
		SQLiteDataSource ds = new SQLiteDataSource();
		ds.setUrl("jdbc:sqlite:" + dir.resolve("test.db") + "?busy_timeout=10000");
		Flyway.configure().dataSource(ds).load().migrate();
		return JdbcClient.create(ds);
	}
}
