package com.brewflock.platformservice.grpc;

import com.brewflock.platformservice.ApiClient;
import com.brewflock.platformservice.ApiClient.Person;
import com.brewflock.platformservice.PlatformDatabase;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import com.google.rpc.ErrorInfo;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.protobuf.StatusProto;
import io.grpc.stub.AbstractStub;
import io.grpc.stub.MetadataUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.grpc.test.autoconfigure.LocalGrpcServerPort;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the parity tests share: a gRPC reply is turned into the REST JSON it must equal. */
abstract class GrpcParity {

    final JdbcTemplate admin = PlatformDatabase.start().admin();
    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    int restPort;

    @LocalGrpcServerPort
    int grpcPort;

    ManagedChannel channel;
    ApiClient api;
    Person platformAdmin;
    Person owner;
    String tenant;

    @BeforeEach
    void aTenantWithItsOwner() {
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", grpcPort).usePlaintext().build();
        api = new ApiClient(restPort);
        platformAdmin = api.person("platform-admin");
        owner = api.person();
        tenant = api.tenantOwnedBy(platformAdmin, owner);
    }

    @AfterEach
    void close() {
        channel.shutdownNow();
    }

    <S extends AbstractStub<S>> S as(S stub, Person person, String tenantId) {
        var headers = new Metadata();
        headers.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + person.token());
        if (tenantId != null) {
            headers.put(Metadata.Key.of("x-tenant-id", Metadata.ASCII_STRING_MARSHALLER), tenantId);
        }
        return stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }

    // ---- REST ----

    record Rest(int status, Map<String, Object> body, String text) {
    }

    Rest send(String method, String path, String body, String... headers) {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + restPort + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        for (int i = 0; i < headers.length; i += 2) {
            if (headers[i + 1] != null) {
                request.header(headers[i], headers[i + 1]);
            }
        }
        var response = http.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString()).join();
        String text = response.body();
        return new Rest(response.statusCode(),
                text.startsWith("{") ? JsonParserFactory.getJsonParser().parseMap(text) : Map.of(), text);
    }

    Rest rest(String method, String path, Person as, String tenantId, String body) {
        return send(method, path, body, "Authorization", "Bearer " + as.token(), "X-Tenant-ID", tenantId);
    }

    // ---- parity ----

    /** The reply says what the successful REST answer says: every field, and no other. */
    static void same(Message reply, Rest answer) {
        assertThat(answer.status()).as(answer.text()).isIn(200, 201);
        same(reply, answer.body());
    }

    static void same(Message reply, Object json) {
        assertThat(json(reply)).isEqualTo(normal(json));
    }

    static Map<String, Object> json(Message message) {
        var map = new LinkedHashMap<String, Object>();
        for (FieldDescriptor field : message.getDescriptorForType().getFields()) {
            if (field.hasPresence() && !message.hasField(field)) {
                continue;
            }
            Object value = message.getField(field);
            // A plain string cannot be null: empty stands for it
            if ("".equals(value)) {
                continue;
            }
            map.put(field.getJsonName(), value instanceof List<?> list
                    ? list.stream().map(GrpcParity::element).toList() : element(value));
        }
        return map;
    }

    private static Object element(Object value) {
        return switch (value) {
            case EnumValueDescriptor e -> {
                String zero = e.getType().getValues().getFirst().getName();
                yield e.getName().substring(zero.length() - "UNSPECIFIED".length());
            }
            case Timestamp t -> Instant.ofEpochSecond(t.getSeconds(), t.getNanos());
            case Message m -> json(m);
            case Integer i -> i.longValue();
            default -> value;
        };
    }

    /** REST JSON with its nulls left out, whole numbers as long and instants parsed. */
    private static Object normal(Object value) {
        return switch (value) {
            case Map<?, ?> map -> {
                var out = new LinkedHashMap<Object, Object>();
                map.forEach((name, item) -> {
                    if (item != null) {
                        out.put(name, normal(item));
                    }
                });
                yield out;
            }
            case List<?> list -> list.stream().map(GrpcParity::normal).toList();
            case Integer i -> i.longValue();
            case String s when s.matches("\\d{4}-\\d\\d-\\d\\dT.*Z") -> Instant.parse(s);
            default -> value;
        };
    }

    // ---- refusals ----

    static void refused(Status.Code code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(StatusRuntimeException.class,
                e -> assertThat(e.getStatus().getCode()).as(e.getStatus().toString()).isEqualTo(code));
    }

    static void invalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        refused(Status.Code.INVALID_ARGUMENT, call);
    }

    /** A domain refusal: the status REST answers, and its problem code (or else the kind) as ErrorInfo reason. */
    static void refusedAs(String kind, Rest answer, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        var expected = switch (kind) {
            case "NOT_FOUND" -> Map.entry(404, Status.Code.NOT_FOUND);
            case "CONFLICT" -> Map.entry(409, Status.Code.FAILED_PRECONDITION);
            case "UNPROCESSABLE" -> Map.entry(422, Status.Code.FAILED_PRECONDITION);
            case "DENIED" -> Map.entry(403, Status.Code.PERMISSION_DENIED);
            case "TOO_LARGE" -> Map.entry(413, Status.Code.RESOURCE_EXHAUSTED);
            default -> throw new IllegalArgumentException(kind);
        };
        assertThat(answer.status()).as(answer.text()).isEqualTo(expected.getKey());
        assertThatThrownBy(call).isInstanceOfSatisfying(StatusRuntimeException.class, e -> {
            assertThat(e.getStatus().getCode()).as(e.getStatus().toString()).isEqualTo(expected.getValue());
            var info = errorInfo(e);
            assertThat(info.getMetadataMap()).containsEntry("kind", kind);
            assertThat(info.getReason())
                    .isEqualTo(answer.body().get("code") != null ? answer.body().get("code") : kind);
        });
    }

    private static ErrorInfo errorInfo(StatusRuntimeException e) {
        try {
            return StatusProto.fromThrowable(e).getDetails(0).unpack(ErrorInfo.class);
        } catch (InvalidProtocolBufferException broken) {
            throw new AssertionError(broken);
        }
    }
}
