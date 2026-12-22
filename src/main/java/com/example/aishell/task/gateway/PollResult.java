package com.example.aishell.task.gateway;

import java.util.List;

public record PollResult(GatewayStatus status, List<GeneratedArtifact> artifacts, String errorMessage) {

    public static PollResult running() {
        return new PollResult(GatewayStatus.RUNNING, List.of(), null);
    }

    public static PollResult succeeded(List<GeneratedArtifact> artifacts) {
        return new PollResult(GatewayStatus.SUCCEEDED, artifacts == null ? List.of() : List.copyOf(artifacts), null);
    }

    public static PollResult failed(String errorMessage) {
        return new PollResult(GatewayStatus.FAILED, List.of(), errorMessage);
    }
}
