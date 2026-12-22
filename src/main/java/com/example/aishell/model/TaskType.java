package com.example.aishell.model;

public enum TaskType {
    /** 文生图片，路由到 Seedream */
    IMAGE,
    /** 文生视频，路由到 Seedance */
    VIDEO,
    /** 文生漫剧，路由到 Managed Agent / 自建分镜编排 */
    COMIC
}
