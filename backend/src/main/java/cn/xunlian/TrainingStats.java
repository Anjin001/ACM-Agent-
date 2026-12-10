package cn.xunlian;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;

import static cn.xunlian.Models.Feedback;

final class TrainingStats {
    private TrainingStats() {}

    static List<Feedback> feedbackBetween(List<Feedback> feedback, Instant from, Instant to) {
        return feedback.stream().filter(item -> {
            if (item.createdAt == null) return false;
            try {
                Instant recorded = Instant.parse(item.createdAt);
                return !recorded.isBefore(from) && recorded.isBefore(to);
            } catch (DateTimeParseException ex) {
                return false;
            }
        }).toList();
    }

    static int minutes(List<Feedback> feedback) {
        return feedback.stream().mapToInt(item -> item.minutes).sum();
    }

    static double independentRate(List<Feedback> feedback) {
        return feedback.isEmpty() ? 0 : (double) feedback.stream().filter(item -> "independent".equals(item.outcome)).count() / feedback.size();
    }
}
