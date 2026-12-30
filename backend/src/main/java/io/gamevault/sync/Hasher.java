package io.gamevault.sync;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/** Streams a file through SHA-1 with a 1 MB buffer; never loads the file into memory. */
final class Hasher {

	private static final int BUFFER = 1024 * 1024;

	private Hasher() {
	}

	/**
	 * @param progress  receives bytes read so far
	 * @param cancelled checked after every buffer
	 */
	static String sha1(Path file, LongConsumer progress, BooleanSupplier cancelled) throws IOException {
		MessageDigest digest;
		try {
			digest = MessageDigest.getInstance("SHA-1");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
		byte[] buffer = new byte[BUFFER];
		long total = 0;
		try (InputStream in = Files.newInputStream(file)) {
			int n;
			while ((n = in.read(buffer)) > 0) {
				if (cancelled.getAsBoolean()) {
					throw new RemoteStore.CancelledException();
				}
				digest.update(buffer, 0, n);
				total += n;
				progress.accept(total);
			}
		}
		return HexFormat.of().formatHex(digest.digest());
	}
}
