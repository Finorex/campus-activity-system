package edu.campus.activity;

import edu.campus.activity.model.Geofence;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static java.lang.Math.*;
import edu.campus.activity.model.Geofence.Decision;
import static edu.campus.activity.model.Geofence.Decision.*;

public final class GeofenceExperiment {
    private record Sample(String name, double lat, double lon, double accuracy, int meters, Decision expected) {}
    private static final Geofence FENCE = new Geofence(0, 0, 100);
    private static final double EPSILON = 0.001; // Allow for rounding of the synthetic coordinates.

    private static Decision distanceOnly(double d, double error) {
        if (!Double.isFinite(d) || !Double.isFinite(error) || error <= 0) return NO_FIX;
        return d <= FENCE.radius() + EPSILON ? ALLOW : OUTSIDE;
    }

    public static void main(String[] args) throws Exception {
        // Synthetic points relative to (0,0), with measured and synthetic accuracy values.
        List<Sample> samples = List.of(
                new Sample("center", 0, 0, 16.8, 0, ALLOW),
                new Sample("inside", 0.0005395930, 0, 20.3, 60, ALLOW),
                new Sample("same-point-poor-fix", 0.0005395930, 0, 67.3, 60, RETRY),
                new Sample("inside-near-edge", 0, -0.0008543555, 15.9, 95, RETRY),
                new Sample("on-edge", 0.0008993216, 0, 16.4, 100, RETRY),
                new Sample("outside-near-edge", -0.0009442877, 0, 16.4, 105, RETRY),
                new Sample("outside", 0, 0.0016187789, 67.3, 180, OUTSIDE),
                new Sample("touch-from-inside", 0.0005395930, 0, 40, 60, RETRY),
                new Sample("touch-from-outside", 0, 0.0011691181, 30, 130, RETRY),
                new Sample("missing-fix", Double.NaN, Double.NaN, Double.NaN, -1, NO_FIX),
                new Sample("invalid-accuracy", 0, 0, 0, 0, NO_FIX));
        int mismatches = 0;
        int errors = 0;
        try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(args[0], "geofence.csv")))) {
            out.println("sample,lat,lon,distance_m,accuracy_m,expected,distance_only,with_accuracy");
            for (Sample s : samples) {
                double d = FENCE.distance(s.lat, s.lon);
                if (s.meters >= 0 && (!Double.isFinite(d) || abs(d - s.meters) > EPSILON)) {
                    throw new AssertionError("Distance error: " + s.name);
                }
                Decision simple = distanceOnly(d, s.accuracy);
                Geofence.Fix fix;
                try {
                    fix = new Geofence.Fix(s.lat, s.lon, s.accuracy);
                } catch (IllegalArgumentException invalid) {
                    fix = null;
                }
                Decision precise = FENCE.decide(fix);
                if (simple != s.expected) mismatches++;
                if (precise != s.expected) errors++;
                out.printf(Locale.ROOT, "%s,%.10f,%.10f,%.3f,%.1f,%s,%s,%s%n",
                        s.name, s.lat, s.lon, d, s.accuracy, s.expected, simple, precise);
            }
            if (out.checkError()) throw new java.io.IOException("Could not save geofence data");
        }
        System.out.printf("Fence: %d cases, distance-only mismatches=%d, accuracy-aware mismatches=%d%n",
                samples.size(), mismatches, errors);
        if (errors != 0) throw new AssertionError("Accuracy-aware decision differs from expected");
    }
}
