package com.example.aishell.storage;

import org.springframework.core.io.Resource;

/**
 * 支持服务端按字节区间读取的资源。
 * <p>
 * 本地磁盘可由 Spring 的 {@code ResourceRegion} 自行 skip；对象存储（S3）必须在 getObject 时
 * 透传 Range 请求头，否则会把整个对象拉回服务端再跳过，无法实现真正的分段流式读取。
 */
interface RangeAwareStorageResource {

    /** 返回仅读取 [start, end]（含两端）字节的资源，其 contentLength 为区间长度。 */
    Resource range(long start, long end);
}
