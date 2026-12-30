package io.gamevault.scan;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Decides which paths inside a console folder are games.
 *
 * <p>Each console has a game depth (default 1): entries that many levels below the
 * console folder are games, and folders above that level are groups. Examples:
 * <ul>
 * <li>ps2, depth 1: {@code Sample Adventure.chd} is a game.
 * <li>gamecube, depth 1: {@code Sample Explorer/} is a game holding {@code x7f3.rvz} and {@code x7f3.bca}.
 * <li>3ds, depth 2: {@code USA/} is a group; {@code USA/Sample Dungeon.3ds} is a game.
 * </ul>
 * A file sitting above game depth (e.g. {@code 3ds/readme.txt}) is its own game.
 *
 * <p>Grouping uses only the file's relative path, so local scans and remote (B2)
 * listings map files to the same games.
 */
@Component
public class GameLayout {

	static final int DEFAULT_DEPTH = 1;

	private final Map<String, Integer> depths;

	public GameLayout(GamevaultProperties props) {
		this.depths = parseDepths(props.gameDepths());
	}

	public int depthFor(String console) {
		return depths.getOrDefault(console.toLowerCase(Locale.ROOT), DEFAULT_DEPTH);
	}

	/** Where a file belongs: its game's path and the group above it (null when none). */
	public record Placement(String gameKey, String group) {
	}

	/** @param relPath file path relative to the console folder, '/'-separated */
	public Placement place(String relPath, int depth) {
		String[] parts = relPath.split("/");
		int n = Math.min(depth, parts.length);
		String gameKey = String.join("/", Arrays.copyOf(parts, n));
		String group = n > 1 ? String.join("/", Arrays.copyOf(parts, n - 1)) : null;
		return new Placement(gameKey, group);
	}

	static Map<String, Integer> parseDepths(String spec) {
		Map<String, Integer> result = new HashMap<>();
		if (spec == null || spec.isBlank()) {
			return result;
		}
		for (String entry : spec.split(",")) {
			String[] kv = entry.trim().split("=");
			if (kv.length != 2) {
				throw new IllegalArgumentException("Bad GAME_DEPTHS entry '" + entry.trim() + "', expected console=depth");
			}
			int depth = Integer.parseInt(kv[1].trim());
			if (depth < 1) {
				throw new IllegalArgumentException("Game depth for '" + kv[0].trim() + "' must be at least 1");
			}
			result.put(kv[0].trim().toLowerCase(Locale.ROOT), depth);
		}
		return result;
	}
}
