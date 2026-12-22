package com.example.aishell.storage;

import com.example.aishell.record.MediaKind;
import java.util.Locale;
import java.util.Map;

public final class ContentTypes {

    private static final Map<String, String> BY_EXTENSION = Map.ofEntries(
            Map.entry("svg", "image/svg+xml"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("webp", "image/webp"),
            Map.entry("gif", "image/gif"),
            Map.entry("mp4", "video/mp4"),
            Map.entry("webm", "video/webm"),
            Map.entry("mov", "video/quicktime"));

    private static final Map<String, String> EXTENSION_BY_TYPE = Map.ofEntries(
            Map.entry("image/svg+xml", "svg"),
            Map.entry("image/png", "png"),
            Map.entry("image/jpeg", "jpg"),
            Map.entry("image/jpg", "jpg"),
            Map.entry("image/webp", "webp"),
            Map.entry("image/gif", "gif"),
            Map.entry("video/mp4", "mp4"),
            Map.entry("video/webm", "webm"),
            Map.entry("video/quicktime", "mov"));

    private ContentTypes() {
    }

    public static String extensionFor(String contentType, String sourceUrl, MediaKind mediaKind) {
        if (contentType != null && !contentType.isBlank()) {
            String normalized = contentType.split(";")[0].trim().toLowerCase(Locale.ROOT);
            String ext = EXTENSION_BY_TYPE.get(normalized);
            if (ext != null) {
                return ext;
            }
        }
        if (sourceUrl != null) {
            String path = sourceUrl.split("\\?")[0];
            int dot = path.lastIndexOf('.');
            if (dot >= 0 && dot < path.length() - 1) {
                String ext = path.substring(dot + 1).toLowerCase(Locale.ROOT);
                if (BY_EXTENSION.containsKey(ext)) {
                    return ext;
                }
            }
        }
        return mediaKind == MediaKind.IMAGE ? "png" : "mp4";
    }

    public static String contentTypeForKey(String objectKey) {
        if (objectKey == null) {
            return "application/octet-stream";
        }
        int dot = objectKey.lastIndexOf('.');
        if (dot < 0 || dot == objectKey.length() - 1) {
            return "application/octet-stream";
        }
        String ext = objectKey.substring(dot + 1).toLowerCase(Locale.ROOT);
        return BY_EXTENSION.getOrDefault(ext, "application/octet-stream");
    }
}
