package io.gamevault.scan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class GameLayoutTest {

	private final GameLayout layout = new GameLayout(new GamevaultProperties(null, "3DS=2, n3ds = 3"));

	@Test
	void depthDefaultsToOneAndOverridesIgnoreCase() {
		assertThat(layout.depthFor("ps2")).isEqualTo(1);
		assertThat(layout.depthFor("3ds")).isEqualTo(2);
		assertThat(layout.depthFor("N3DS")).isEqualTo(3);
	}

	@Test
	void fileAtTopLevelIsItsOwnGame() {
		assertThat(layout.place("Paint Wolf.chd", 1)).isEqualTo(new GameLayout.Placement("Paint Wolf.chd", null));
	}

	@Test
	void filesInATopLevelFolderBelongToThatFolder() {
		assertThat(layout.place("Orbit Hunter/x7f3.rvz", 1))
				.isEqualTo(new GameLayout.Placement("Orbit Hunter", null));
		assertThat(layout.place("Orbit Hunter/sub/deep.bin", 1))
				.isEqualTo(new GameLayout.Placement("Orbit Hunter", null));
	}

	@Test
	void depthTwoMakesTopFoldersGroups() {
		assertThat(layout.place("USA/Sword Quest.3ds", 2))
				.isEqualTo(new GameLayout.Placement("USA/Sword Quest.3ds", "USA"));
		assertThat(layout.place("Europe/Sword Quest/game.cia", 2))
				.isEqualTo(new GameLayout.Placement("Europe/Sword Quest", "Europe"));
		// A stray file above game depth is still a game, with no group
		assertThat(layout.place("readme.txt", 2)).isEqualTo(new GameLayout.Placement("readme.txt", null));
	}

	@Test
	void rejectsMalformedDepths() {
		assertThatThrownBy(() -> GameLayout.parseDepths("3ds")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> GameLayout.parseDepths("3ds=0")).isInstanceOf(IllegalArgumentException.class);
	}
}
