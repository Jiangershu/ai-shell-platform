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
import tools.jackson.databind.json.JsonMapper;

@Service
public class PromptService {

    private final PromptDraftRepository promptDraftRepository;
    private final ModelCatalog modelCatalog;
    private final PricingService pricingService;
    private final PromptOptimizer promptOptimizer;
    private final ComicStoryboardPlanner comicStoryboardPlanner;
    private final BalanceService balanceService;
    private final AiTaskRepository aiTaskRepository;
    private final TransactionTemplate transactionTemplate;
    private final JsonMapper jsonMapper;

    public PromptService(PromptDraftRepository promptDraftRepository,
                         ModelCatalog modelCatalog,
                         PricingService pricingService,
                         PromptOptimizer promptOptimizer,
                         ComicStoryboardPlanner comicStoryboardPlanner,
                         BalanceService balanceService,
                         AiTaskRepository aiTaskRepository,
                         TransactionTemplate transactionTemplate,
                         JsonMapper jsonMapper) {
        this.promptDraftRepository = promptDraftRepository;
        this.modelCatalog = modelCatalog;
        this.pricingService = pricingService;
        this.promptOptimizer = promptOptimizer;
        this.comicStoryboardPlanner = comicStoryboardPlanner;
        this.balanceService = balanceService;
        this.aiTaskRepository = aiTaskRepository;
        this.transactionTemplate = transactionTemplate;
        this.jsonMapper = jsonMapper;
    }

    /**
     * AI 优化提示词：调用文本优化模型后落库为新的 DRAFT，旧的 DRAFT 置为 SUPERSEDED，
     * 并扣减 AI 优化积分（模型调用失败或积分不足时不会保存草稿、也不会扣费）。
     * 漫剧同时调用分镜规划模型生成非均分分镜表，两次 token 合并计费。
     * 此步骤不做任何自动确认。
     */
    public OptimizeResponse optimize(Long userId, OptimizeRequest request) {
        TaskType taskType = request.taskType();
        ModelSpec spec = modelCatalog.resolve(taskType, request.modelVersion());
        Integer duration = normalizeDuration(taskType, spec.version(), request.duration());
        int segmentDuration = resolveSegmentDuration(taskType, duration, request.segmentDuration());
        AspectRatio ratio = AspectRatio.from(request.aspectRatio());

        String originText = request.originText().trim();
        PromptOptimizer.OptimizedPrompt optimized = promptOptimizer.optimize(originText, taskType, spec);
        String optimizedText = optimized.text();
        long promptTokens = optimized.promptTokens();
        long completionTokens = optimized.completionTokens();
        Storyboard.Plan storyboard = null;
        if (taskType == TaskType.COMIC) {
            ComicStoryboardPlanner.PlanResult planResult = comicStoryboardPlanner.plan(
                    originText, optimizedText, spec, duration, segmentDuration, ratio.label());
            storyboard = planResult.plan();
            promptTokens += planResult.promptTokens();
            completionTokens += planResult.completionTokens();
        }
        BigDecimal estimatedCost = pricingService.estimate(taskType, spec.version(), duration);
        BigDecimal optimizeCost = pricingService.optimizeCost(promptTokens, completionTokens);
        final long totalPromptTokens = promptTokens;
        final long totalCompletionTokens = completionTokens;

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
                            + "，输入 " + totalPromptTokens + " tokens，输出 "
                            + totalCompletionTokens + " tokens）");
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
                storyboard == null ? null : storyboard.items().size(),
                estimatedCost,
                draft.getStatus().name(),
                ratio.label(),
                optimizeCost,
                result.balanceAfter(),
                promptTokens,
                completionTokens,
                storyboard == null ? null : Storyboard.toStoryboardJson(storyboard, jsonMapper));
    }

    private record OptimizeResult(PromptDraft draft, BigDecimal balanceAfter) {
    }

    /**
     * 不调用 AI 优化模型，为漫剧生成按参考分镜时长均分配平的可编辑分镜表草稿。
     * 不扣优化积分，也不发起生成任务；用户编辑分镜后确认生成时才按模型扣减积分。
     */
    public OptimizeResponse prepareStoryboard(Long userId, DirectGenerateRequest request) {
        TaskType taskType = request.taskType();
        if (taskType != TaskType.COMIC) {
            throw new BusinessException("仅漫剧支持分镜表预览");
        }
        ModelSpec spec = modelCatalog.resolve(taskType, request.modelVersion());
        Integer duration = normalizeDuration(taskType, spec.version(), request.duration());
        int segmentDuration = resolveSegmentDuration(taskType, duration, request.segmentDuration());
        AspectRatio ratio = AspectRatio.from(request.aspectRatio());
        String text = resolveOriginText(request.originText(), taskType, null);
        Storyboard.Plan plan = Storyboard.even(duration, segmentDuration,
                ModelCatalog.maxDurationByModelId(spec.modelId()));
        BigDecimal estimatedCost = pricingService.estimate(taskType, spec.version(), duration);
        OptimizeResult result = transactionTemplate.execute(tx -> {
            promptDraftRepository.supersedeDrafts(
                    userId, DraftStatus.DRAFT, DraftStatus.SUPERSEDED, LocalDateTime.now());
            PromptDraft entity = new PromptDraft();
            entity.setUserId(userId);
            entity.setOriginText(text);
            entity.setOptimizedText(text);
            entity.setTaskType(taskType);
            entity.setModelId(spec.version());
            entity.setDuration(duration);
            entity.setAspectRatio(ratio.label());
            entity.setStatus(DraftStatus.DRAFT);
            PromptDraft saved = promptDraftRepository.save(entity);
            return new OptimizeResult(saved, balanceService.getBalance(userId));
        });
        if (result == null) {
            throw new BusinessException("保存分镜草稿失败");
        }
        return new OptimizeResponse(
                result.draft().getId(),
                text,
                text,
                taskType,
                spec.version(),
                spec.displayName(),
                spec.modelId(),
                duration,
                segmentDuration,
                plan.items().size(),
                estimatedCost,
                DraftStatus.DRAFT.name(),
                ratio.label(),
                BigDecimal.ZERO,
                result.balanceAfter(),
                0L,
                0L,
                Storyboard.toStoryboardJson(plan, jsonMapper));
    }

    /**
     * 确认草稿并创建生成任务：检查积分并预扣 → 创建 QUEUED 任务 → 草稿置为 CONFIRMED。
     * 任一步骤失败整体回滚，不会出现扣费但没有任务的情况。
     */
    @Transactional
    public ConfirmResponse confirm(Long userId, Long draftId, Integer segmentDuration,
                                   String optimizedText, String aspectRatio, String storyboardJson) {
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
        ModelSpec spec = modelCatalog.resolve(draft.getTaskType(), draft.getModelId());
        Storyboard.Plan plan = resolvePlan(draft.getTaskType(), draft.getDuration(), resolvedSegmentDuration,
                spec.modelId(), storyboardJson);
        int updated = promptDraftRepository.markConfirmed(
                draft.getId(), userId, DraftStatus.DRAFT, DraftStatus.CONFIRMED, LocalDateTime.now());
        if (updated != 1) {
            throw new BusinessException("该提示词草稿已确认或已失效，请重新优化");
        }
        return createTaskFromDraft(userId, draft, resolvedSegmentDuration, plan);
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
        String text = resolveOriginText(request.originText(), taskType, request.storyboardJson());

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
        Storyboard.Plan plan = resolvePlan(taskType, duration, segmentDuration, spec.modelId(),
                request.storyboardJson());
        return createTaskFromDraft(userId, saved, segmentDuration, plan);
    }

    private ConfirmResponse createTaskFromDraft(Long userId, PromptDraft draft,
                                                int referenceSegmentDuration, Storyboard.Plan plan) {
        ModelSpec spec = modelCatalog.resolve(draft.getTaskType(), draft.getModelId());
        BigDecimal cost = pricingService.estimate(draft.getTaskType(), draft.getModelId(), draft.getDuration());

        AiTask task = new AiTask();
        task.setUserId(userId);
        task.setTaskType(draft.getTaskType());
        task.setModelId(spec.modelId());
        task.setModelVersion(spec.version());
        task.setDraftId(draft.getId());
        // 全局设定/风格锚点，执行器逐段拼接分镜描述
        task.setPrompt(draft.getOptimizedText());
        task.setDuration(draft.getDuration());
        task.setAspectRatio(AspectRatio.from(draft.getAspectRatio()).label());
        task.setCostAmount(cost);
        task.setStatus(TaskStatus.QUEUED);
        if (plan != null) {
            task.setExtraJson(Storyboard.toPlanJson(plan, draft.getDuration(), referenceSegmentDuration, jsonMapper));
        }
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
     * 按时长约束单次生成量：视频与漫剧共用同一 Seedance 内容生成接口，
     * 每个分镜作为一次独立调用，因此总时长落在所选模型允许的区间内（2.0 为 4/5-15 秒，2.5/2.6 为 4/5-30 秒）。
     */
    private Integer normalizeDuration(TaskType taskType, String modelVersion, Integer duration) {
        if (taskType == TaskType.IMAGE) {
            return null;
        }
        if (duration == null) {
            throw new BusinessException("请设置生成时长（秒）");
        }
        int min = taskType == TaskType.VIDEO ? 4 : 5;
        int max = ModelCatalog.maxDurationSeconds(modelVersion);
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
        if (Math.ceil((duration == null ? 0 : duration) / (double) segment) > Storyboard.MAX_SEGMENT_COUNT) {
            throw new BusinessException("分镜数量不能超过 " + Storyboard.MAX_SEGMENT_COUNT + " 个，请调整总时长或分镜时长");
        }
        return segment;
    }

    /**
     * 文字描述与漫剧分镜表至少填写一项：图片/视频必须有文字描述；
     * 漫剧允许只填分镜表，此时从各镜描述拼出主提示词用于历史展示与继续优化。
     */
    private String resolveOriginText(String originText, TaskType taskType, String storyboardJson) {
        String text = originText == null ? "" : originText.trim();
        if (!text.isBlank()) {
            return text;
        }
        if (taskType == TaskType.COMIC && storyboardJson != null && !storyboardJson.isBlank()) {
            String composed = Storyboard.composeTextFromStoryboard(storyboardJson, jsonMapper);
            if (!composed.isBlank()) {
                return composed;
            }
        }
        throw new BusinessException("请填写文字描述，漫剧也可只填写分镜表");
    }

    private Storyboard.Plan resolvePlan(TaskType taskType, Integer duration, int segmentDuration,
                                        String modelId, String storyboardJson) {
        if (taskType != TaskType.COMIC) {
            return null;
        }
        int maxModelDuration = ModelCatalog.maxDurationByModelId(modelId);
        if (storyboardJson != null && !storyboardJson.isBlank()) {
            return Storyboard.parse(storyboardJson, jsonMapper, duration == null ? 0 : duration, maxModelDuration);
        }
        return Storyboard.even(duration == null ? 0 : duration, segmentDuration, maxModelDuration);
    }
}
