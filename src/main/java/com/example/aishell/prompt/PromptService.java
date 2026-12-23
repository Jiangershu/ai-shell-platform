package com.example.aishell.prompt;

import com.example.aishell.account.BalanceService;
import com.example.aishell.common.BusinessException;
import com.example.aishell.common.ResourceNotFoundException;
import com.example.aishell.model.AspectRatio;
import com.example.aishell.model.ModelCatalog;
import com.example.aishell.model.ModelSpec;
import com.example.aishell.model.PricingService;
import com.example.aishell.model.TaskType;
import com.example.aishell.prompt.dto.ConfirmResponse;
import com.example.aishell.prompt.dto.DirectGenerateRequest;
import com.example.aishell.prompt.dto.OptimizeRequest;
import com.example.aishell.prompt.dto.OptimizeResponse;
import com.example.aishell.task.AiTask;
import com.example.aishell.task.AiTaskRepository;
import com.example.aishell.task.TaskStatus;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class PromptService {

    private final PromptDraftRepository promptDraftRepository;
    private final ModelCatalog modelCatalog;
    private final PricingService pricingService;
    private final PromptOptimizer promptOptimizer;
    private final BalanceService balanceService;
    private final AiTaskRepository aiTaskRepository;
    private final TransactionTemplate transactionTemplate;

    public PromptService(PromptDraftRepository promptDraftRepository,
                         ModelCatalog modelCatalog,
                         PricingService pricingService,
                         PromptOptimizer promptOptimizer,
                         BalanceService balanceService,
                         AiTaskRepository aiTaskRepository,
                         TransactionTemplate transactionTemplate) {
        this.promptDraftRepository = promptDraftRepository;
        this.modelCatalog = modelCatalog;
        this.pricingService = pricingService;
        this.promptOptimizer = promptOptimizer;
        this.balanceService = balanceService;
        this.aiTaskRepository = aiTaskRepository;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * AI 优化提示词：调用文本优化模型后落库为新的 DRAFT，旧的 DRAFT 置为 SUPERSEDED，
     * 并扣减 AI 优化积分（模型调用失败或积分不足时不会保存草稿、也不会扣费）。
     * 此步骤不做任何自动确认。
     */
    public OptimizeResponse optimize(Long userId, OptimizeRequest request) {
        TaskType taskType = request.taskType();
        ModelSpec spec = modelCatalog.resolve(taskType, request.modelVersion());
        Integer duration = normalizeDuration(taskType, spec.version(), request.duration());
        int segmentDuration = resolveSegmentDuration(taskType, duration, request.segmentDuration());
        int segmentCount = taskType == TaskType.COMIC ? computeSegmentCount(duration, segmentDuration) : 0;
        AspectRatio ratio = AspectRatio.from(request.aspectRatio());

        String originText = request.originText().trim();
        PromptOptimizer.OptimizedPrompt optimized = promptOptimizer.optimize(originText, taskType, spec);
        String optimizedText = optimized.text();
        BigDecimal estimatedCost = pricingService.estimate(taskType, spec.version(), duration);
        BigDecimal optimizeCost = pricingService.optimizeCost(optimized.promptTokens(), optimized.completionTokens());

        OptimizeResult result = transactionTemplate.execute(tx -> {
            promptDraftRepository.supersedeDrafts(userId, DraftStatus.DRAFT, DraftStatus.SUPERSEDED, LocalDateTime.now());
            PromptDraft entity = new PromptDraft();
            entity.setUserId(userId);
            entity.setOriginText(originText);
            entity.setOptimizedText(optimizedText);
            entity.setTaskType(taskType);
            entity.setModelId(spec.version());
            entity.setDuration(duration);
            entity.setAspectRatio(ratio.label());
            entity.setStatus(DraftStatus.DRAFT);
            PromptDraft saved = promptDraftRepository.save(entity);
            BigDecimal balanceAfter = balanceService.consume(
                    userId, "OPT-" + saved.getId(), optimizeCost,
                    "AI优化提示词消耗积分（" + pricingService.optimizeModel()
                            + "，输入 " + optimized.promptTokens() + " tokens，输出 "
                            + optimized.completionTokens() + " tokens）");
            return new OptimizeResult(saved, balanceAfter);
        });
        if (result == null) {
            throw new BusinessException("保存提示词草稿失败");
        }
        PromptDraft draft = result.draft();
        return new OptimizeResponse(
                draft.getId(),
                draft.getOriginText(),
                draft.getOptimizedText(),
                taskType,
                spec.version(),
                spec.displayName(),
                spec.modelId(),
                duration,
                taskType == TaskType.COMIC ? segmentDuration : null,
                taskType == TaskType.COMIC ? segmentCount : null,
                estimatedCost,
                draft.getStatus().name(),
                ratio.label(),
                optimizeCost,
                result.balanceAfter(),
                optimized.promptTokens(),
                optimized.completionTokens());
    }

    private record OptimizeResult(PromptDraft draft, BigDecimal balanceAfter) {
    }

    /**
     * 确认草稿并创建生成任务：检查积分并预扣 → 创建 QUEUED 任务 → 草稿置为 CONFIRMED。
     * 任一步骤失败整体回滚，不会出现扣费但没有任务的情况。
     */
    @Transactional
    public ConfirmResponse confirm(Long userId, Long draftId, Integer segmentDuration,
                                   String optimizedText, String aspectRatio) {
        PromptDraft draft = promptDraftRepository.findById(draftId)
                .filter(item -> item.getUserId().equals(userId))
                .orElseThrow(() -> new ResourceNotFoundException("提示词草稿不存在"));
        if (draft.getStatus() != DraftStatus.DRAFT) {
            throw new BusinessException("该提示词草稿已确认或已失效，请重新优化");
        }
        if (optimizedText != null && !optimizedText.isBlank()) {
            draft.setOptimizedText(optimizedText.trim());
        }
        if (aspectRatio != null && !aspectRatio.isBlank()) {
            draft.setAspectRatio(AspectRatio.from(aspectRatio).label());
        }
        int resolvedSegmentDuration = resolveSegmentDuration(draft.getTaskType(), draft.getDuration(), segmentDuration);
        int updated = promptDraftRepository.markConfirmed(
                draft.getId(), userId, DraftStatus.DRAFT, DraftStatus.CONFIRMED, LocalDateTime.now());
        if (updated != 1) {
            throw new BusinessException("该提示词草稿已确认或已失效，请重新优化");
        }
        return createTaskFromDraft(userId, draft, resolvedSegmentDuration);
    }

    /**
     * 跳过 AI 提示词优化，直接使用原始描述扣费创建生成任务。
     * 仍落一条 CONFIRMED 状态的草稿便于追溯，但不调用任何文本优化模型。
     */
    @Transactional
    public ConfirmResponse direct(Long userId, DirectGenerateRequest request) {
        TaskType taskType = request.taskType();
        ModelSpec spec = modelCatalog.resolve(taskType, request.modelVersion());
        Integer duration = normalizeDuration(taskType, spec.version(), request.duration());
        int segmentDuration = resolveSegmentDuration(taskType, duration, request.segmentDuration());
        AspectRatio ratio = AspectRatio.from(request.aspectRatio());
        String text = request.originText().trim();

        PromptDraft draft = new PromptDraft();
        draft.setUserId(userId);
        draft.setOriginText(text);
        draft.setOptimizedText(text);
        draft.setTaskType(taskType);
        draft.setModelId(spec.version());
        draft.setDuration(duration);
        draft.setAspectRatio(ratio.label());
        draft.setStatus(DraftStatus.CONFIRMED);
        PromptDraft saved = promptDraftRepository.save(draft);
        return createTaskFromDraft(userId, saved, segmentDuration);
    }

    private ConfirmResponse createTaskFromDraft(Long userId, PromptDraft draft, int resolvedSegmentDuration) {
        ModelSpec spec = modelCatalog.resolve(draft.getTaskType(), draft.getModelId());
        BigDecimal cost = pricingService.estimate(draft.getTaskType(), draft.getModelId(), draft.getDuration());

        AiTask task = new AiTask();
        task.setUserId(userId);
        task.setTaskType(draft.getTaskType());
        task.setModelId(spec.modelId());
        task.setModelVersion(spec.version());
        task.setDraftId(draft.getId());
        task.setPrompt(draft.getOptimizedText());
        task.setDuration(draft.getDuration());
        task.setAspectRatio(AspectRatio.from(draft.getAspectRatio()).label());
        task.setCostAmount(cost);
        task.setStatus(TaskStatus.QUEUED);
        task.setExtraJson(buildExtraJson(draft, resolvedSegmentDuration));
        aiTaskRepository.save(task);

        BigDecimal balanceAfter = balanceService.consume(
                userId, "TASK-" + task.getId(), cost, "生成任务消耗积分（" + task.getTaskType() + "）");

        return new ConfirmResponse(
                task.getId(),
                task.getStatus().name(),
                cost,
                balanceAfter,
                task.getTaskType(),
                task.getModelVersion(),
                task.getModelId(),
                task.getDuration());
    }

    /**
     * 按时长约束单次生成量：既匹配千星 Seedance 模型能力，也避免单个任务产出过多/过大的视频文件。
     * Seedance 2.0 单段最多 15 秒，2.5 / 2.6 Flash 最多 30 秒；漫剧总时长不超过 60 秒且最多 8 个分镜。
     */
    private Integer normalizeDuration(TaskType taskType, String modelVersion, Integer duration) {
        if (taskType == TaskType.IMAGE) {
            return null;
        }
        if (duration == null) {
            throw new BusinessException("请设置生成时长（秒）");
        }
        int min = taskType == TaskType.VIDEO ? 4 : 5;
        int max;
        if (taskType == TaskType.VIDEO) {
            max = "seedance-2.0".equals(modelVersion) ? 15 : 30;
        } else {
            max = 60;
        }
        if (duration < min || duration > max) {
            throw new BusinessException("生成时长需在 " + min + "-" + max + " 秒之间（限制时长可避免生成过大的文件）");
        }
        return duration;
    }

    private int resolveSegmentDuration(TaskType taskType, Integer duration, Integer segmentDuration) {
        if (taskType != TaskType.COMIC) {
            return 0;
        }
        int segment = segmentDuration == null ? 5 : segmentDuration;
        if (segment < 4 || segment > 15) {
            throw new BusinessException("分镜时长需在 4-15 秒之间");
        }
        if (computeSegmentCount(duration, segment) > 8) {
            throw new BusinessException("分镜数量不能超过 8 个，请调整总时长或分镜时长");
        }
        return segment;
    }

    private int computeSegmentCount(Integer duration, int segmentDuration) {
        int total = duration == null ? 0 : duration;
        return Math.max(1, (int) Math.ceil(total / (double) segmentDuration));
    }

    private String buildExtraJson(PromptDraft draft, int segmentDuration) {
        if (draft.getTaskType() != TaskType.COMIC) {
            return null;
        }
        int total = draft.getDuration() == null ? 0 : draft.getDuration();
        int segments = computeSegmentCount(total, segmentDuration);
        return "{\"totalDuration\":" + total
                + ",\"segmentDuration\":" + segmentDuration
                + ",\"segments\":" + segments + "}";
    }
}
