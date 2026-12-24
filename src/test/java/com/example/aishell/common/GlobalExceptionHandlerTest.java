package com.example.aishell.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void clientDisconnectReturnsNoBody() {
        ResponseEntity<Void> response = handler.handleClientDisconnect(
                new AsyncRequestNotUsableException("disconnected client"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(response.getBody()).isNull();
    }

    @Test
    void unexpectedHandlerTreatsClientAbortAsDisconnect() {
        IllegalStateException wrapped = new IllegalStateException(
                "ServletOutputStream failed to write",
                new IOException("Connection reset by peer"));

        ResponseEntity<?> response = handler.handleUnexpected(wrapped);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(response.getBody()).isNull();
    }

    @Test
    void unexpectedHandlerStillReportsRealErrors() {
        ResponseEntity<?> response = handler.handleUnexpected(new IllegalStateException("boom"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isInstanceOf(java.util.Map.class);
    }
}
