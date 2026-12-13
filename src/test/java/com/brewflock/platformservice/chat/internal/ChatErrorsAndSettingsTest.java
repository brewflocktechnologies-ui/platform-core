package com.brewflock.platformservice.chat.internal;

import com.brewflock.platformservice.allocation.AllocationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Error answers, and what happens when each optional chat setting is left out. */
class ChatErrorsAndSettingsTest {
    private final ChatErrors errors = new ChatErrors();

    private static ChatProperties properties(String value) {
        return new ChatProperties(false, value, value, value, value, value);
    }

    @Test
    void anInvalidBodyNamesTheFieldWhenThereIsOne() {
        MethodArgumentNotValidException exception = mock(MethodArgumentNotValidException.class);
        BindingResult result = mock(BindingResult.class);
        when(exception.getBindingResult()).thenReturn(result);
        when(result.getFieldError()).thenReturn(new FieldError("request", "content", "blank"), (FieldError) null);

        assertThat(errors.invalid(exception).error()).isEqualTo("Invalid value for content");
        assertThat(errors.invalid(exception).error()).isEqualTo("Invalid request");
    }

    @Test
    void unreadableAndConflictingRequestsHideTheCause() {
        assertThat(errors.unreadable(new IllegalStateException("internal")).error()).isEqualTo("Invalid request");
        assertThat(errors.conflict(new DataIntegrityViolationException("internal")).error())
                .isEqualTo("Conflicting update, please retry");
    }

    @ParameterizedTest
    @NullAndEmptySource
    void nothingIsServedSignedOrRelayedWithoutSettings(String blank) {
        ResourceHandlerRegistry registry = mock(ResourceHandlerRegistry.class);
        RealtimeTokens tokens = new RealtimeTokens(properties(blank), JsonMapper.builder().build());
        List<String> channels = List.of();

        new ChatConfig(properties(blank)).addResourceHandlers(registry);

        verify(registry, never()).addResourceHandler(anyString());
        assertThat(properties(blank).realtimeEnabled()).isFalse();
        assertThatThrownBy(() -> tokens.sign("agent:1", channels)).isInstanceOf(AllocationException.class);
    }

    @Test
    void aConfiguredSimulatorFolderIsServed() {
        ResourceHandlerRegistry registry = mock(ResourceHandlerRegistry.class, RETURNS_DEEP_STUBS);

        new ChatConfig(properties("pages")).addResourceHandlers(registry);

        verify(registry).addResourceHandler("/simulator/**");
    }
}
