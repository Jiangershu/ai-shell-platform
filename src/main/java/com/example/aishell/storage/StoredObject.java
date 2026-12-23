package com.example.aishell.storage;

/**
 * 转存结果：objectKey 为对象键，url 为内部访问路径（下发接口时替换为带有效期的签名 URL）。
 */
public record StoredObject(String objectKey, String url) {
}
