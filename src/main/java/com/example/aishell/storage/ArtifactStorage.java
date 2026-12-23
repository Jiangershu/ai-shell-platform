package com.example.aishell.storage;

import com.example.aishell.task.gateway.GeneratedArtifact;
import org.springframework.core.io.Resource;

/**
 * 生成产物对象存储抽象：模型产物生成成功后立即流式转存，数据库只保存对象键与内部访问路径。
 * 读取一律返回可流式输出的 {@link Resource}，避免把文件整体载入内存。
 */
public interface ArtifactStorage {

    StoredObject store(String keyPrefix, GeneratedArtifact artifact);

    Resource load(String objectKey);

    /** 物理删除对象（彻底删除回收站记录时调用），对象不存在视为成功。 */
    void delete(String objectKey);

    String provider();
}
