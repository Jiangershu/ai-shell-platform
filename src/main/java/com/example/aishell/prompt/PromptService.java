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
     * 优化提示词：调用文本优化模型后落库为新的 DRAFT，旧的 DRAFT 置为 SUPERSEDED。
     * 此步骤不做任何自动确认。
     */
    public OptimizeResponse optimize(Long userId, OptimizeRequest request) {
        TaskType taskType = request.taskType();
        ModelSpec spec = modelCatalog.resolve(taskType, request.modelVersion());
        Integer duration = normalizeDuration(taskType, request.duration());
        int segmentDuration = resolveSegmentDuration(taskType, duration, request.segmentDuration());
        int segmentCount = taskType == TaskType.COMIC ? computeSegmentCount(duration, segmentDuration) : 0;
        AspectRatio ratio = AspectRatio.from(request.aspectRatio());

        String originText = request.originText().trim();
        String optimizedText = promptOptimizer.optimize(originText, taskType, spec);
        BigDecimal estimatedCost = pricingService.estimate(taskType, duration);

        PromptDraft draft = transactionTemplate.execute(tx -> {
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
            return promptDraftRepository.save(entity);
        });
        if (draft == null) {
            throw new BusinessException("保存提示词草稿失败");
        }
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
                ratio.label());
    }

    /**
     * 确认草稿并创建生成任务：检查余额并预扣费用 → 创建 QUEUED 任务 → 草稿置为 CONFIRMED。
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
        ModelSpec spec = modelCatalog.resolve(draft.getTaskType(), draft.getModelId());
        BigDecimal cost = pricingService.estimate(draft.getTaskType(), draft.getDuration());
        int resolvedSegmentDuration = resolveSegmentDuration(draft.getTaskType(), draft.getDuration(), segmentDuration);

        int updated = promptDraftRepository.markConfirmed(
                draft.getId(), userId, DraftStatus.DRAFT, DraftStatus.CONFIRMED, LocalDateTime.now());
        if (updated != 1) {
            throw new BusinessException("该提示词草稿已确认或已失效，请重新优化");
        }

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
                userId, "TASK-" + task.getId(), cost, "生成任务预扣费用（" + task.getTaskType() + "）");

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

    private Integer normalizeDuration(TaskType taskType, Integer duration) {
        if (taskType == TaskType.IMAGE) {
            return null;
        }
        if (duration == null) {
            throw new BusinessException("请设置生成时长（秒）");
        }
        int min = taskType == TaskType.VIDEO ? 2 : 5;
        int max = taskType == TaskType.VIDEO ? 120 : 600;
        if (duration < min || duration > max) {
            throw new BusinessException("生成时长需在 " + min + "-" + max + " 秒之间");
        }
        return duration;
    }

    private int resolveSegmentDuration(TaskType taskType, Integer duration, Integer segmentDuration) {
        if (taskType != TaskType.COMIC) {
            return 0;
        }
        int segment = segmentDuration == null ? 5 : segmentDuration;
        if (segment < 2 || segment > 30) {
            throw new BusinessException("分镜时长需在 2-30 秒之间");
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
