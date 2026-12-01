package com.offercoach.interview.session.application;

import com.offercoach.interview.qbank.QuestionRetriever.RetrievedQuestion;
import com.offercoach.interview.session.domain.QuestionPlan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 题库选题：每个槽位优先同维度、同难度的召回题目，按相关度降序，且不重复使用。
 */
public final class QuestionSelection {

    private static final int MAX_PER_TOPIC = 2;

    private QuestionSelection() {}

    /**
     * 返回与槽位一一对应的选题结果；题库不足时对应位置为 null，由调用方用 AI 或模板补齐。
     */
    public static List<Selected> select(List<QuestionPlan.Slot> slots, List<RetrievedQuestion> candidates) {
        List<RetrievedQuestion> pool = candidates == null ? List.of() : candidates;
        Map<String, List<RetrievedQuestion>> byDimension = new HashMap<>();
        for (RetrievedQuestion candidate : pool) {
            if (candidate.dimension() == null) {
                continue;
            }
            byDimension
                    .computeIfAbsent(candidate.dimension(), key -> new ArrayList<>())
                    .add(candidate);
        }
        Set<Long> used = new HashSet<>();
        List<String> stems = new ArrayList<>();
        Map<String, Integer> topics = new HashMap<>();
        List<Selected> result = new ArrayList<>(slots.size());
        for (QuestionPlan.Slot slot : slots) {
            RetrievedQuestion picked = byDimension.getOrDefault(slot.dimension(), List.of()).stream()
                    .filter(candidate -> slot.difficulty().equalsIgnoreCase(candidate.difficulty()))
                    .filter(candidate -> !used.contains(candidate.id()))
                    .filter(candidate -> !QuestionText.duplicates(candidate.stem(), stems))
                    .filter(candidate -> topics.getOrDefault(topic(candidate), 0) < MAX_PER_TOPIC)
                    .findFirst()
                    .orElse(null);
            if (picked != null) {
                used.add(picked.id());
                stems.add(picked.stem());
                String topic = topic(picked);
                if (!topic.isBlank()) {
                    topics.merge(topic, 1, Integer::sum);
                }
            }
            result.add(new Selected(slot, picked));
        }
        return result;
    }

    private static String topic(RetrievedQuestion question) {
        return question.tags().stream()
                .filter(tag -> tag != null && !tag.isBlank())
                .findFirst()
                .map(tag -> tag.strip().toLowerCase(java.util.Locale.ROOT))
                .orElse("");
    }

    public record Selected(QuestionPlan.Slot slot, RetrievedQuestion question) {

        public boolean fromBank() {
            return question != null;
        }
    }
}
