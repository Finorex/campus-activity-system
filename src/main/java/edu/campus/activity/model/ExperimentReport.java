package edu.campus.activity.model;

import java.util.List;
import edu.campus.activity.model.Geofence.Decision;

public record ExperimentReport(List<FenceCase> fences, List<Level> levels, List<AccessCase> access,
                               Run repeatBefore, Run repeatAfter) {
    public record FenceCase(String name, double distance, double accuracy, Decision expected,
                            Decision simple, Decision current) {}

    public record Run(int accounts, int success, int full, int duplicate, double p95,
                      int stored, boolean consistent) {}

    public record Level(int accounts, List<Run> before, List<Run> after) {
        public double median(boolean optimized) {
            return (optimized ? after : before).stream().mapToDouble(Run::p95).sorted().skip(1).findFirst().orElseThrow();
        }
    }

    public record AccessCase(String scenario, int expected, int actual, String message,
                             int before, int after, boolean passed) {}
}
