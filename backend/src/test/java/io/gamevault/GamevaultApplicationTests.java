package io.gamevault;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "spring.datasource.url=jdbc:sqlite:${java.io.tmpdir}/gamevault-context-test.db")
class GamevaultApplicationTests {

	@Test
	void contextLoads() {
	}

}
