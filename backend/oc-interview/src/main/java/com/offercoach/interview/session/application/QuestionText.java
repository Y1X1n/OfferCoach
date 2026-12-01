package com.offercoach.interview.session.application;

import java.text.Normalizer;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

final class QuestionText {

    private QuestionText() {}

    static boolean duplicates(String text, Collection<String> chosen) {
        String normalized = normalize(text);
        return normalized.isEmpty() || chosen.stream().anyMatch(existing -> similar(normalized, normalize(existing)));
    }

    private static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return Normalizer.normalize(text, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static boolean similar(String left, String right) {
        if (left.equals(right)) {
            return true;
        }
        if (left.length() < 8 || right.length() < 8) {
            return false;
        }
        Set<String> a = trigrams(left);
        Set<String> b = trigrams(right);
        int before = a.size();
        a.retainAll(b);
        return (double) a.size() / (before + b.size() - a.size()) >= 0.80;
    }

    private static Set<String> trigrams(String value) {
        Set<String> grams = new HashSet<>();
        for (int index = 0; index + 3 <= value.length(); index++) {
            grams.add(value.substring(index, index + 3));
        }
        return grams;
    }
}
