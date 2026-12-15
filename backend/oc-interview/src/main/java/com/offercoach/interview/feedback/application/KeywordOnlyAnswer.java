package com.offercoach.interview.feedback.application;

import java.util.Arrays;
import java.util.regex.Pattern;

/** 只识别无谓语的短术语列表，完整句子和简洁的步骤回答保留原评分路径。 */
final class KeywordOnlyAnswer {

    private static final Pattern SEPARATOR = Pattern.compile("[,，、;；\\n]+");
    private static final Pattern ENGLISH_SENTENCE =
            Pattern.compile("(?iu)\\b(?:i|we|because|then|first|after|before|would|using|with|against|"
                    + "if|so that|in order to|therefore)\\b");
    private static final Pattern ASIAN_SENTENCE = Pattern.compile(
            "我|我们|因为|所以|先将|然后|再用|接着|通过|避免|用于|之前|之后|如果|" + "します|しました|でした|ので|ために|から|場合は|まず|それから|次に|することで");
    private static final Pattern IMPERATIVE =
            Pattern.compile("(?iu)^(?:lock|log|record|check|compare|review|notify|flag|store|secure|verify|stop|"
                    + "hold|test|report|measure|monitor)\\s+(?:the|a|an|each|both|all|any|it|them)\\b");
    private static final Pattern CHINESE_ACTION = Pattern.compile(
            "^(?:先|再|随后|必要时)?(?:分时|按时段)?" + "(?:核对|记录|汇报|比对|比较|停用|校验|标记|锁定|检查|复核|通知|验证|试行|对照|增开)[\\p{IsHan}]{2,}");
    private static final Pattern GENERIC_TAIL = Pattern.compile("(?iu)^(?:这些(?:词|关键词|术语)|以上(?:术语|词|关键词)|这些(?:概念|内容)|"
            + "these (?:words|terms|keywords)|以上の(?:用語|キーワード)).*$");
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Pattern EAST_ASIAN = Pattern.compile("[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}]");

    private KeywordOnlyAnswer() {}

    static boolean matches(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        var items = Arrays.stream(SEPARATOR.split(text))
                .map(String::strip)
                .filter(item -> !item.isEmpty())
                .filter(item -> !GENERIC_TAIL.matcher(item).matches())
                .toList();
        return items.size() >= 3 && items.stream().allMatch(KeywordOnlyAnswer::isShortTerm);
    }

    private static boolean isShortTerm(String item) {
        if (ENGLISH_SENTENCE.matcher(item).find()
                || ASIAN_SENTENCE.matcher(item).find()
                || IMPERATIVE.matcher(item).find()
                || CHINESE_ACTION.matcher(item).find()
                || item.strip().replaceFirst("[。.!?！？]+$", "").matches(".*[。.!?！？].*")) {
            return false;
        }
        if (EAST_ASIAN.matcher(item).find()) {
            return item.codePointCount(0, item.length()) <= 13;
        }
        return WORD.matcher(item).results().count() <= 4;
    }
}
