package com.brewflock.platformservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;

import static org.mockito.Mockito.mockStatic;

class PlatformServiceApplicationMainTest {

    @Test
    void mainStartsTheApplication() {
        String[] args = {};
        try (var spring = mockStatic(SpringApplication.class)) {
            PlatformServiceApplication.main(args);

            spring.verify(() -> SpringApplication.run(PlatformServiceApplication.class, args));
        }
    }
}
