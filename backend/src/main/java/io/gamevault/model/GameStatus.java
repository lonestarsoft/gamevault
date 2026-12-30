package io.gamevault.model;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Collection;

public enum GameStatus {
	// Declared worst-first: a game or folder takes the first status any of its files has
	MISMATCH("mismatch"),
	NOT_SYNCED("not_synced"),
	UNCHECKED("unchecked"),
	REMOTE_ONLY("remote_only"),
	VERIFIED("verified");

	private final String value;

	GameStatus(String value) {
		this.value = value;
	}

	@JsonValue
	public String value() {
		return value;
	}

	/** Rolls file statuses up to one status for a game or folder. */
	public static GameStatus rollUp(Collection<GameStatus> statuses) {
		GameStatus worst = VERIFIED;
		for (GameStatus s : statuses) {
			if (s.ordinal() < worst.ordinal()) {
				worst = s;
			}
		}
		return worst;
	}
}
