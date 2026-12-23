package com.example.aishell.prompt;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.aishell.model.ModelSpec;
import com.example.aishell.model.TaskType;
import org.junit.jupiter.api.Test;

class MockPromptOptimizerTest {

    private final MockPromptOptimizer optimizer = new MockPromptOptimizer();
    private final ModelSpec imageSpec = new ModelSpec(
            TaskType.IMAGE, "seedream-5.0", "Seedream 5.0", "doubao-seedream-5-0-pro-260628");

    @Test
    void optimizingAlreadyOptimizedTextDoesNotDuplicateEnhancements() {
        String first = optimizer.optimize("平安夜，圣诞节", TaskType.IMAGE, imageSpec);
        assertThat(first).isEqualTo("平安夜，圣诞节，主体清晰突出，构图完整，电影级光影层次，"
                + "材质细节丰富，色彩和谐，超高分辨率，专业摄影质感");

        String second = optimizer.optimize(first, TaskType.IMAGE, imageSpec);
        assertThat(second).isEqualTo(first);

        String third = optimizer.optimize(second + "。", TaskType.IMAGE, imageSpec);
        assertThat(third).isEqualTo(first);
    }

    @Test
    void deduplicatesInputPhrasesRegardlessOfPunctuationAndWhitespace() {
        String result = optimizer.optimize(
                "平安夜， 圣诞节；主体清晰突出。构图完整，主体清晰突出，film grade lighting",
                TaskType.IMAGE, imageSpec);
        assertThat(result.split("主体清晰突出", -1).length - 1).isEqualTo(1);
        assertThat(result.split("构图完整", -1).length - 1).isEqualTo(1);
        assertThat(result).contains("平安夜", "圣诞节", "film grade lighting");
    }

    @Test
    void eachTaskTypeUsesItsOwnEnhancementsIdempotently() {
        for (TaskType type : TaskType.values()) {
            ModelSpec spec = new ModelSpec(type, "v", "v", "m");
            String first = optimizer.optimize("雪夜小镇", type, spec);
            assertThat(optimizer.optimize(first, type, spec)).isEqualTo(first);
        }
    }
}
