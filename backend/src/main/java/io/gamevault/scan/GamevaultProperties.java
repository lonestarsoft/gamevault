package io.gamevault.scan;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param gamesRoot  folder holding one subfolder per console
 * @param gameDepths per-console game depth overrides, e.g. "3ds=2, n3ds=2"
 */
@ConfigurationProperties("gamevault")
public record GamevaultProperties(Path gamesRoot, String gameDepths) {
}
