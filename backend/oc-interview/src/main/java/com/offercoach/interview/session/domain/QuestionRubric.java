package com.offercoach.interview.session.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 稳定 ID 基于题目保存的评分点顺序，历史题目也可使用相同的约定。 */
public final class QuestionRubric {

    private QuestionRubric() {}

    public static List<Point> points(List<String> references) {
        if (references == null) {
            return List.of();
        }
        List<Point> points = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int index = 0; index < references.size(); index++) {
            String text = references.get(index);
            if (text != null && !text.isBlank() && seen.add(text.strip().toLowerCase(Locale.ROOT))) {
                points.add(new Point("p" + (index + 1), text.strip()));
            }
        }
        return List.copyOf(points);
    }

    public record Point(String pointId, String text) {}
}
