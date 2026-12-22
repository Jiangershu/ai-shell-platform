package com.example.aishell.model;

/**
 * 产品层可选的模型版本配置：version 为前端/草稿保存的版本标识，modelId 为底层方舟模型ID。
 */
public record ModelSpec(TaskType taskType, String version, String displayName, String modelId) {
}
