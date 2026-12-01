package com.offercoach.interview.session.domain;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** 模型和离线题库均能提供的面试语言。 */
public enum InterviewLanguage {
    CHINESE("简体中文"),
    ENGLISH("English"),
    JAPANESE("日本語");

    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");
    private static final Pattern KANA = Pattern.compile("[\\p{IsHiragana}\\p{IsKatakana}]");
    private static final Pattern LATIN_WORD = Pattern.compile("[A-Za-z]{2,}");

    private final String promptName;

    InterviewLanguage(String promptName) {
        this.promptName = promptName;
    }

    public static Optional<InterviewLanguage> fromTag(String tag) {
        String lower = tag == null ? "" : tag.strip().toLowerCase(Locale.ROOT);
        if (lower.equals("zh") || lower.equals("zh-cn") || lower.equals("zh-hans") || lower.equals("zh-hans-cn")) {
            return Optional.of(CHINESE);
        }
        if (lower.equals("en") || lower.matches("en-[a-z]{2}")) {
            return Optional.of(ENGLISH);
        }
        if (lower.equals("ja") || lower.equals("ja-jp")) {
            return Optional.of(JAPANESE);
        }
        return Optional.empty();
    }

    public static InterviewLanguage forConfig(SessionConfig config) {
        return fromTag(config == null ? null : config.language()).orElse(CHINESE);
    }

    public String promptName() {
        return promptName;
    }

    public boolean matchesQuestion(String text) {
        return switch (this) {
            case CHINESE -> HAN.matcher(text).find() && !KANA.matcher(text).find();
            case ENGLISH -> LATIN_WORD.matcher(text).find()
                    && !HAN.matcher(text).find()
                    && !KANA.matcher(text).find();
            case JAPANESE -> KANA.matcher(text).find();
        };
    }
}
