package com.example.aishell.prompt;

import com.example.aishell.model.ModelCatalog;
import com.example.aishell.model.ModelSpec;

/** 本地模拟分镜规划：按参考时长均分配平，不额外消耗 token。 */
public class MockComicStoryboardPlanner implements ComicStoryboardPlanner {

    @Override
    public PlanResult plan(String originText, String optimizedText, ModelSpec spec,
                           int totalDuration, int targetSegmentDuration, String aspectRatio) {
        Storyboard.Plan plan = Storyboard.even(totalDuration, targetSegmentDuration,
                ModelCatalog.maxDurationByModelId(spec.modelId()));
        return new PlanResult(plan, 0L, 0L);
    }
}
