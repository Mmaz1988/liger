package de.ukon.liger.webservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class DemoApplicationTests {

	/** Not the real one: it would restore what the LiGER on this machine has loaded. */
	@org.springframework.test.context.bean.override.mockito.MockitoBean
	LigerStateService state;

	@Test
	void contextLoads() {
	}

}
