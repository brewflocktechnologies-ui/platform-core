package com.brewflock.platformservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PlatformServiceApplicationTests {

	@Test
	void contextLoads() {
		// Passes if the Spring application context starts successfully
	}
}
