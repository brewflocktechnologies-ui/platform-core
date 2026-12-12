package com.brewflock.platformservice;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModularityTest {
    @Test
    void modulesHaveNoCyclesAndUseOnlyExposedTypes() {
        ApplicationModules modules = ApplicationModules.of(PlatformServiceApplication.class);
        modules.verify();
    }
}
