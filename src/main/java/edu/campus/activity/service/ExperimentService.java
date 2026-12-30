package edu.campus.activity.service;

import edu.campus.activity.model.ExperimentReport;
import edu.campus.activity.model.Geofence;
import edu.campus.activity.model.Geofence.Decision;
import edu.campus.activity.repository.ExperimentArchive;
import edu.campus.activity.repository.ExperimentArchive.File;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static edu.campus.activity.model.ExperimentReport.*;

public final class ExperimentService {
    private final ExperimentArchive archive = new ExperimentArchive();

    public Decision simulate(int radius, double distance, double accuracy) {
        if (distance > 5000 || accuracy > 5000) return Decision.NO_FIX;
        return Geofence.evaluate(radius, distance, accuracy);
    }

    public ExperimentReport report() throws IOException {
        List<FenceCase> fences = new ArrayList<>();
        Geofence fence = new Geofence(0, 0, 100);
        for (var row : archive.read(File.GEOFENCE)) {
            double accuracy = Double.parseDouble(row.get("accuracy_m"));
            double lat = Double.parseDouble(row.get("lat"));
            double lon = Double.parseDouble(row.get("lon"));
            Decision current;
            try {
                current = fence.decide(new Geofence.Fix(lat, lon, accuracy));
            } catch (IllegalArgumentException missing) {
                current = Decision.NO_FIX;
            }
            fences.add(new FenceCase(row.get("sample"), Double.parseDouble(row.get("distance_m")), accuracy,
                    Decision.valueOf(row.get("expected")), Decision.valueOf(row.get("distance_only")), current));
        }
        var before = runs(File.BEFORE);
        var after = runs(File.AFTER);
        List<Level> levels = new ArrayList<>();
        for (int size : List.of(50, 100, 200, 300, 400, 500)) {
            var first = before.stream().filter(run -> run.accounts() == size).toList();
            var second = after.stream().filter(run -> run.accounts() == size).toList();
            if (first.size() != 3 || second.size() != 3) throw new IOException("Incomplete load level " + size);
            levels.add(new Level(size, first, second));
        }
        var states = archive.read(File.STATE).stream().collect(Collectors.toMap(r -> r.get("activity"), r -> r));
        List<AccessCase> access = new ArrayList<>();
        for (var row : archive.read(File.PERMISSIONS)) {
            var state = states.get(row.get("activity"));
            if (state == null) throw new IOException("Missing database evidence");
            int expected = number(row, "expected"), actual = number(row, "http");
            boolean ok = expected == actual && flag(row, "matched") && flag(state, "registration_unchanged")
                    && flag(state, "window_unchanged") && flag(state, "attendance_correct");
            access.add(new AccessCase(row.get("scenario"), expected, actual, row.get("expected_message"),
                    number(state, "before_count"), number(state, "after_count"), ok));
        }
        return new ExperimentReport(List.copyOf(fences), List.copyOf(levels), List.copyOf(access),
                repeat(before), repeat(after));
    }

    private static Run repeat(List<Run> runs) throws IOException {
        return runs.stream().filter(r -> r.accounts() == 1).findFirst()
                .orElseThrow(() -> new IOException("Missing repeat case"));
    }

    private List<Run> runs(File file) throws IOException {
        List<Run> runs = new ArrayList<>();
        for (var r : archive.read(file)) {
            int success = number(r, "success"), stored = number(r, "db_count");
            runs.add(new Run(number(r, "accounts"), success, number(r, "full"), number(r, "duplicate"),
                    Double.parseDouble(r.get("p95_ms")), stored,
                    success == stored && flag(r, "same_students") && flag(r, "pass")));
        }
        return runs;
    }

    private static int number(Map<String, String> row, String key) {
        return Integer.parseInt(row.get(key));
    }

    private static boolean flag(Map<String, String> row, String key) {
        return Boolean.parseBoolean(row.get(key));
    }
}
