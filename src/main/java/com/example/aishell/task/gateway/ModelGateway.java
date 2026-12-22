package com.example.aishell.task.gateway;

import com.example.aishell.task.AiTask;

/**
 * 模型网关抽象：屏蔽火山方舟具体接口差异，dispatcher 只依赖本接口。
 */
public interface ModelGateway {

    String name();

    /** 提交生成任务：异步任务返回 providerTaskId，同步任务可直接返回结果。 */
    SubmitResult submit(AiTask task);

    /** 轮询任务状态；仅对异步任务调用。 */
    PollResult poll(AiTask task);
}
