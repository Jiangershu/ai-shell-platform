package com.example.aishell.prompt;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 提示词短语规范化与去重：按中英文逗号、顿号、分号、换行切分短语，
 * 忽略大小写与空白差异，保证重复优化不会重复叠加同一修饰词。
 */
public final class PromptTextNormalizer {

    private static final Pattern SEPARATOR = Pattern.compile("[，,、;；。！？!?\\r\\n]+");
    private static final Pattern TRAILING_PUNCT = Pattern.compile("[。.!！?？;；]+$");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private PromptTextNormalizer() {
    }

    /** 切分输入为非空短语，并去掉每个短语首尾空白与末尾句点。 */
    public static List<String> split(String text) {
        List<String> phrases = new ArrayList<>();
        if (text == null) {
            return phrases;
        }
        for (String part : SEPARATOR.split(text)) {
            String cleaned = TRAILING_PUNCT.matcher(part.trim()).replaceAll("").trim();
            if (!cleaned.isEmpty()) {
                phrases.add(cleaned);
            }
        }
        return phrases;
    }

    /** 短语归一化：用于去重比对，不改变输出原文。 */
    public static String normalize(String phrase) {
        return WHITESPACE.matcher(phrase.trim()).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    /** 按首次出现顺序保留短语，剔除完全重复的短语，用中文逗号重新连接。 */
    public static String deduplicate(String text) {
        List<String> phrases = split(text);
        Set<String> seen = new LinkedHashSet<>();
        List<String> kept = new ArrayList<>();
        for (String phrase : phrases) {
            if (seen.add(normalize(phrase))) {
                kept.add(phrase);
            }
        }
        return String.join("，", kept);
    }
}
