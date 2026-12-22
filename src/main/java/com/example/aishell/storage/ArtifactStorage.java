package com.example.aishell.storage;

import com.example.aishell.task.gateway.GeneratedArtifact;
import org.springframework.core.io.Resource;

/**
 * 生成产物对象存储抽象：模型产物生成成功后立即转存，数据库只保存永久 URL 与对象键。
 */
public interface ArtifactStorage {

    StoredObject store(String keyPrefix, GeneratedArtifact artifact);

    Resource load(String objectKey);

    String provider();
}
