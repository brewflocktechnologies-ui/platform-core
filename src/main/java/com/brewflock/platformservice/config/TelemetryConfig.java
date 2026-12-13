package com.brewflock.platformservice.config;

import io.micrometer.observation.ObservationPredicate;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.AbstractProtocol;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

import java.net.InetAddress;
import java.net.UnknownHostException;

@Configuration
public class TelemetryConfig {

    /**
     * A second port for Prometheus. SecurityConfig lets /actuator/prometheus through without a password only
     * here; the gateway routes to the main port, so it never reaches the metrics. 0 (the default) adds none.
     */
    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> metricsConnector(
            @Value("${app.metrics.port:0}") int port, @Value("${app.metrics.address:}") String address) {
        return factory -> {
            if (port > 0) {
                Connector connector = new Connector();
                connector.setPort(port);
                if (!address.isBlank()) {
                    // Set directly: connector.setProperty uses reflection, which the native image refuses
                    ((AbstractProtocol<?>) connector.getProtocolHandler()).setAddress(resolve(address));
                }
                factory.addAdditionalConnectors(connector);
            }
        };
    }

    private static InetAddress resolve(String address) {
        try {
            return InetAddress.getByName(address);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("METRICS_ADDRESS is not an address: " + address, e);
        }
    }

    /** Health checks and scrapes arrive every few seconds and would bury the real requests. */
    @Bean
    ObservationPredicate actuatorRequestsAreNotObserved() {
        return (name, context) -> !(context instanceof ServerRequestObservationContext server
                && server.getCarrier().getRequestURI().startsWith("/actuator"));
    }
}
