package com.example.aishell.prompt;

import com.example.aishell.model.ModelSpec;
import com.example.aishell.model.TaskType;

/**
 * 文本优化模型抽象：不改变用户核心意图，输出适合图像/视频/漫剧生成的纯文本提示词。
 * 同时返回模型实际 token 用量，供积分计费按模型真实消耗结算。
 */
public interface PromptOptimizer {

    OptimizedPrompt optimize(String originText, TaskType taskType, ModelSpec spec);

    record OptimizedPrompt(String text, long promptTokens, long completionTokens) {
    }
}
