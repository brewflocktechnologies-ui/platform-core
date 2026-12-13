package com.brewflock.platformservice.chat.internal;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Path;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(ChatProperties.class)
class ChatConfig implements WebMvcConfigurer {
    private final ChatProperties properties;

    ChatConfig(ChatProperties properties) {
        this.properties = properties;
    }

    /** The simulator pages come from a folder on disk, so they are never part of the deployed artifact. */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String dir = properties.simulatorDir();
        if (dir != null && !dir.isBlank()) {
            registry.addResourceHandler("/simulator/**")
                    .addResourceLocations(Path.of(dir).toAbsolutePath().toUri().toString() + "/");
        }
    }
}
