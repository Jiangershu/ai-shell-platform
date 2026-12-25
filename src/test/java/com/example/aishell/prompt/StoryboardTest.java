package com.example.aishell.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.aishell.common.BusinessException;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class StoryboardTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Test
    void evenSplitKeepsEverySegmentWithinBoundsAndMatchesTotal() {
        Storyboard.Plan plan = Storyboard.even(15, 5, 15);
        assertThat(plan.items()).extracting(Storyboard.Segment::duration).containsExactly(5, 5, 5);
        assertThat(plan.planning()).isEqualTo("EVEN_SPLIT");

        Storyboard.Plan longPlan = Storyboard.even(30, 4, 30);
        assertThat(longPlan.totalSeconds()).isEqualTo(30);
        assertThat(longPlan.items().size()).isLessThanOrEqualTo(8);
        assertThat(longPlan.items()).allSatisfy(segment -> {
            assertThat(segment.duration()).isBetween(4, 15);
            assertThat(segment.prompt()).isNotBlank();
        });
    }

    @Test
    void parseAcceptsNonUniformPlanAndRejectsInvalidTotals() {
        String json = """
                {"segments":[
                  {"no":1,"duration":10,"prompt":"远景奔跑"},
                  {"no":2,"duration":5,"prompt":"近景回身"}
                ]}""";
        Storyboard.Plan plan = Storyboard.parse(json, jsonMapper, 15, 15);
        assertThat(plan.items()).extracting(Storyboard.Segment::duration).containsExactly(10, 5);
        assertThat(plan.planning()).isEqualTo("AI_STORYBOARD");

        assertThatThrownBy(() -> Storyboard.parse(json, jsonMapper, 12, 15))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("分镜时长之和");
        assertThatThrownBy(() -> Storyboard.parse(
                "{\"segments\":[{\"no\":1,\"duration\":16,\"prompt\":\"过长\"}]}", jsonMapper, 16, 30))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("4-15");
    }

    @Test
    void composePromptPrependsGlobalAnchorAndPreviousSegmentSummary() {
        List<Storyboard.Segment> segments = List.of(
                new Storyboard.Segment(1, 10, "远景奔跑"),
                new Storyboard.Segment(2, 5, "近景回身"));
        assertThat(Storyboard.composePrompt("雨夜霓虹街道，赛博风格", segments, 0))
                .contains("雨夜霓虹街道，赛博风格")
                .contains("远景奔跑")
                .doesNotContain("上一分镜");
        assertThat(Storyboard.composePrompt("雨夜霓虹街道，赛博风格", segments, 1))
                .contains("雨夜霓虹街道，赛博风格")
                .contains("上一分镜：远景奔跑")
                .contains("本镜要求：近景回身");
    }
}
