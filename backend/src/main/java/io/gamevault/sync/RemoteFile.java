package io.gamevault.sync;

/** A file in B2. {@code relPath} is relative to the console folder; sha1 may be null if B2 has none. */
public record RemoteFile(String relPath, long size, String sha1) {
}
