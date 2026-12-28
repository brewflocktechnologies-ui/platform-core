package com.brewflock.platformservice.grpc;

import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.aot.hint.TypeReference;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.ImportRuntimeHints;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.io.UncheckedIOException;

/** protobuf-java reads generated messages by reflection, which the native image only does for listed classes. */
@Configuration
@ImportRuntimeHints(GrpcNativeHints.Registrar.class)
class GrpcNativeHints {

    static class Registrar implements RuntimeHintsRegistrar {

        @Override
        public void registerHints(RuntimeHints hints, ClassLoader loader) {
            // grpc-java creates its call counters by name: without this the server does not start
            hints.reflection().registerType(java.util.concurrent.atomic.LongAdder.class,
                    MemberCategory.INVOKE_PUBLIC_CONSTRUCTORS, MemberCategory.INVOKE_PUBLIC_METHODS);
            var resolver = new PathMatchingResourcePatternResolver(loader);
            for (String pattern : new String[] {"com/brewflock/contracts/**/*.class", "com/google/rpc/ErrorInfo*.class",
                    "com/google/rpc/Status*.class", "com/google/protobuf/Timestamp*.class",
                    "com/google/protobuf/Any*.class"}) {
                try {
                    for (var resource : resolver.getResources("classpath*:" + pattern)) {
                        String url = resource.getURL().toString();
                        String name = url.substring(url.lastIndexOf("com/"), url.length() - ".class".length());
                        hints.reflection().registerType(TypeReference.of(name.replace('/', '.')),
                                MemberCategory.INVOKE_PUBLIC_METHODS, MemberCategory.ACCESS_DECLARED_FIELDS);
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
    }
}
