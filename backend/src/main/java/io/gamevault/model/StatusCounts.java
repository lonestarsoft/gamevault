package io.gamevault.model;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Count of items per status, serialized as {"verified": 3, "mismatch": 0, ...}. */
public final class StatusCounts {

	private final EnumMap<GameStatus, Integer> counts = new EnumMap<>(GameStatus.class);

	public StatusCounts() {
		for (GameStatus s : GameStatus.values()) {
			counts.put(s, 0);
		}
	}

	public void add(GameStatus status) {
		counts.merge(status, 1, Integer::sum);
	}

	public void addAll(StatusCounts other) {
		other.counts.forEach((s, n) -> counts.merge(s, n, Integer::sum));
	}

	public int get(GameStatus status) {
		return counts.get(status);
	}

	@JsonValue
	Map<String, Integer> toJson() {
		Map<String, Integer> json = new LinkedHashMap<>();
		counts.forEach((s, n) -> json.put(s.value(), n));
		return json;
	}
}
