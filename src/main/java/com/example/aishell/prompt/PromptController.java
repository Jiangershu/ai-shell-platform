package com.example.aishell.prompt;

import com.example.aishell.auth.UserContext;
import com.example.aishell.prompt.dto.ConfirmRequest;
import com.example.aishell.prompt.dto.ConfirmResponse;
import com.example.aishell.prompt.dto.OptimizeRequest;
import com.example.aishell.prompt.dto.OptimizeResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/prompt")
public class PromptController {

    private final PromptService promptService;

    public PromptController(PromptService promptService) {
        this.promptService = promptService;
    }

    @PostMapping("/optimize")
    public OptimizeResponse optimize(@Valid @RequestBody OptimizeRequest request) {
        return promptService.optimize(UserContext.require(), request);
    }

    @PostMapping("/confirm")
    public ConfirmResponse confirm(@Valid @RequestBody ConfirmRequest request) {
        return promptService.confirm(UserContext.require(), request.draftId(),
                request.segmentDuration(), request.optimizedText(), request.aspectRatio());
    }
}
