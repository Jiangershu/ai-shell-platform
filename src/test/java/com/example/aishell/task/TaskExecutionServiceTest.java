package com.example.aishell.task;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.aishell.account.BalanceService;
import com.example.aishell.config.AiProperties;
import com.example.aishell.config.TaskProperties;
import com.example.aishell.model.TaskType;
import com.example.aishell.record.GenerationRecordRepository;
import com.example.aishell.storage.ArtifactStorage;
import com.example.aishell.storage.StoredObject;
import com.example.aishell.task.gateway.GeneratedArtifact;
import com.example.aishell.task.gateway.ModelGateway;
import com.example.aishell.task.gateway.PollResult;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class TaskExecutionServiceTest {

    @Test
    void storesArtifactsOutsideDatabaseTransaction() {
        Fixture f = new Fixture();
        f.prepareRunningTask();

        f.executionService.scheduledPoll();

        InOrder order = inOrder(f.artifactStorage, f.transactionTemplate);
        order.verify(f.artifactStorage).store(any(String.class), any(GeneratedArtifact.class));
        order.verify(f.transactionTemplate).execute(any());
    }

    @Test
    void cleansUpStoredArtifactWhenRecordWriteFails() {
        Fixture f = new Fixture();
        f.prepareRunningTask();
        when(f.generationRecordRepository.save(any())).thenThrow(new IllegalStateException("数据库写入失败"));

        // pollRunning 会捕获异常并等待下次轮询，但必须清理已转存的对象避免孤儿文件
        f.executionService.pollRunning();

        verify(f.artifactStorage).delete("tasks/1/seg-1.mp4");
    }

    @Test
    void comicSegmentFailureKeepsSucceededRecordsAndRefundsOnlyFailedSeconds() {
        Fixture f = new Fixture();
        f.prepareComicWithSecondSegmentFailing();

        f.executionService.pollRunning();

        verify(f.aiTaskRepository).markFinished(eq(1L), eq(TaskStatus.RUNNING), eq(TaskStatus.FAILED),
                anyString(), any());
        verify(f.balanceService).refund(eq(5L), eq("TASK-1"), eq(new BigDecimal("1000.0000")), anyString());
        ArgumentCaptor<String> errorMessage = ArgumentCaptor.forClass(String.class);
        verify(f.aiTaskRepository).markFinished(eq(1L), eq(TaskStatus.RUNNING), eq(TaskStatus.FAILED),
                errorMessage.capture(), any());
        assertThat(errorMessage.getValue()).contains("第 2 个分镜生成失败");
    }

    private static final class Fixture {
        final AiTaskRepository aiTaskRepository = mock(AiTaskRepository.class);
        final GenerationRecordRepository generationRecordRepository = mock(GenerationRecordRepository.class);
        final ModelGateway modelGateway = mock(ModelGateway.class);
        final ArtifactStorage artifactStorage = mock(ArtifactStorage.class);
        final BalanceService balanceService = mock(BalanceService.class);
        final TaskProperties taskProperties = new TaskProperties();
        final AiProperties aiProperties = new AiProperties();
        final TransactionTemplate transactionTemplate = mock(TransactionTemplate.class);
        final TaskExecutionService executionService = new TaskExecutionService(
                aiTaskRepository, generationRecordRepository, modelGateway, artifactStorage,
                balanceService, taskProperties, aiProperties, transactionTemplate, JsonMapper.builder().build());

        @SuppressWarnings("unchecked")
        void prepareRunningTask() {
            AiTask task = new AiTask();
            task.setId(1L);
            task.setUserId(5L);
            task.setTaskType(TaskType.VIDEO);
            task.setModelId("doubao-seedance-2-0-260128");
            task.setPrompt("雨夜街道");
            task.setStatus(TaskStatus.RUNNING);
            when(aiTaskRepository.findByStatusOrderByIdAsc(eq(TaskStatus.RUNNING), any()))
                    .thenReturn(List.of(task));
            when(aiTaskRepository.findById(1L)).thenReturn(Optional.of(task));
            when(aiTaskRepository.markFinished(any(), any(), any(), any(), any())).thenReturn(1);
            when(modelGateway.poll(task)).thenReturn(PollResult.succeeded(List.of(
                    GeneratedArtifact.video(1, "https://example.com/video.mp4", null, null, 5, null, null))));
            when(artifactStorage.store(any(String.class), any(GeneratedArtifact.class)))
                    .thenReturn(new StoredObject("tasks/1/seg-1.mp4", "/api/files/tasks/1/seg-1.mp4"));
            when(transactionTemplate.execute(any(TransactionCallback.class))).thenAnswer(invocation -> {
                TransactionCallback<?> callback = invocation.getArgument(0);
                return callback.doInTransaction(mock(TransactionStatus.class));
            });
        }

        @SuppressWarnings("unchecked")
        void prepareComicWithSecondSegmentFailing() {
            AiTask task = new AiTask();
            task.setId(1L);
            task.setUserId(5L);
            task.setTaskType(TaskType.COMIC);
            task.setModelId("doubao-seedance-2-0-260128");
            task.setPrompt("雨夜霓虹街道，赛博风格");
            task.setCostAmount(new BigDecimal("3000.0000"));
            task.setStatus(TaskStatus.RUNNING);
            task.setExtraJson("""
                    {"totalDuration":15,"segmentDuration":5,"segments":3,"planning":"AI_STORYBOARD","items":[
                      {"no":1,"duration":5,"prompt":"开场","status":"SUCCEEDED","attempts":1},
                      {"no":2,"duration":5,"prompt":"中景","status":"RUNNING","providerTaskId":"mock-seg-2","attempts":2},
                      {"no":3,"duration":5,"prompt":"收尾","status":"PENDING","attempts":0}
                    ]}""");
            when(aiTaskRepository.findByStatusOrderByIdAsc(eq(TaskStatus.RUNNING), any()))
                    .thenReturn(List.of(task));
            when(aiTaskRepository.findById(1L)).thenReturn(Optional.of(task));
            when(aiTaskRepository.markFinished(any(), any(), any(), any(), any())).thenReturn(1);
            when(modelGateway.poll(any(AiTask.class))).thenReturn(PollResult.failed("上游拒绝生成"));
            when(transactionTemplate.execute(any(TransactionCallback.class))).thenAnswer(invocation -> {
                TransactionCallback<?> callback = invocation.getArgument(0);
                return callback.doInTransaction(mock(TransactionStatus.class));
            });
            org.mockito.Mockito.doAnswer(invocation -> {
                        java.util.function.Consumer<TransactionStatus> callback = invocation.getArgument(0);
                        callback.accept(mock(TransactionStatus.class));
                        return null;
                    }).when(transactionTemplate).executeWithoutResult(
                            org.mockito.ArgumentMatchers.<java.util.function.Consumer<TransactionStatus>>any());
        }
    }
}
