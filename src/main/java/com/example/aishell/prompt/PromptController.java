package com.example.aishell.prompt;

import com.example.aishell.auth.UserContext;
import com.example.aishell.prompt.dto.ConfirmRequest;
import com.example.aishell.prompt.dto.ConfirmResponse;
import com.example.aishell.prompt.dto.DirectGenerateRequest;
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
                request.segmentDuration(), request.optimizedText(), request.aspectRatio(),
                request.storyboardJson());
    }

    /** 不经过 AI 优化，直接生成均分的可编辑漫剧分镜表草稿，不扣优化积分。 */
    @PostMapping("/storyboard")
    public OptimizeResponse storyboard(@Valid @RequestBody DirectGenerateRequest request) {
        return promptService.prepareStoryboard(UserContext.require(), request);
    }

    /** 不经过 AI 优化，直接用原始描述扣费创建任务。 */
    @PostMapping("/direct")
    public ConfirmResponse direct(@Valid @RequestBody DirectGenerateRequest request) {
        return promptService.direct(UserContext.require(), request);
    }
}
