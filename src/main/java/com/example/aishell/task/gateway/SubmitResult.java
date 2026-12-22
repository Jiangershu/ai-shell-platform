package com.example.aishell.task.gateway;

/**
 * 提交结果：异步任务返回 providerTaskId；同步接口（如 Seedream 图片生成）直接返回最终结果。
 */
public record SubmitResult(String providerTaskId, PollResult immediateResult) {

    public static SubmitResult async(String providerTaskId) {
        return new SubmitResult(providerTaskId, null);
    }

    public static SubmitResult immediate(PollResult result) {
        return new SubmitResult(null, result);
    }
}
