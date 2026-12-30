package io.gamevault.sync;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param url       rclone RC API, e.g. http://rclone:5572
 * @param remote    rclone remote name for B2 (from rclone.conf)
 * @param bucket    B2 bucket
 * @param prefix    optional folder inside the bucket
 * @param gamesRoot the games folder as the rclone container sees it
 */
@ConfigurationProperties("gamevault.rclone")
public record RcloneProperties(String url, String user, String pass, String remote, String bucket, String prefix,
		String gamesRoot) {

	/** rclone path of a console's folder in B2, e.g. "b2:my-bucket/games/ps2". */
	String remoteFs(String console) {
		StringBuilder path = new StringBuilder(bucket == null ? "" : strip(bucket));
		if (prefix != null && !strip(prefix).isEmpty()) {
			path.append('/').append(strip(prefix));
		}
		path.append('/').append(console);
		return remote + ":" + path;
	}

	/** rclone path of a console's local folder, e.g. "/data/ps2". */
	String localFs(String console) {
		return gamesRoot.replaceAll("/+$", "") + "/" + console;
	}

	boolean configured() {
		return remote != null && !remote.isBlank() && bucket != null && !bucket.isBlank();
	}

	private static String strip(String s) {
		return s.replaceAll("^/+|/+$", "");
	}
}
