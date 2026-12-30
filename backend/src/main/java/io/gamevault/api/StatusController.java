package io.gamevault.api;

import io.gamevault.sync.SyncService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Health of the B2 connection, so the UI can explain setup problems before a job fails. */
@RestController
class StatusController {

	private final SyncService sync;

	StatusController(SyncService sync) {
		this.sync = sync;
	}

	/** @param rcloneProblem null when rclone is reachable, its config loads and the remote exists */
	record Status(boolean rcloneOk, String rcloneProblem) {
	}

	@GetMapping("/api/status")
	Status status() {
		String problem = sync.remoteProblem().orElse(null);
		return new Status(problem == null, problem);
	}
}
