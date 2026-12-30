package com.tutict.finalassignmentbackend.appeal.domain.policy;
import java.util.List;
public final class AppealEventTransitions {
    private AppealEventTransitions() {}
    public record Transition(String source, String event, String target) {}
    public static final List<Transition> ALL = List.of(
            new Transition("Unprocessed", "START_REVIEW", "Under_Review"),
            new Transition("Under_Review", "APPROVE", "Approved"),
            new Transition("Under_Review", "REJECT", "Rejected"),
            new Transition("Rejected", "REOPEN_REVIEW", "Under_Review"),
            new Transition("Unprocessed", "WITHDRAW", "Withdrawn"),
            new Transition("Under_Review", "WITHDRAW", "Withdrawn"));
    public static String target(String source, String event) {
        return ALL.stream().filter(item -> item.source().equals(source) && item.event().equals(event))
                .map(Transition::target).findFirst().orElse(null);
    }
}
