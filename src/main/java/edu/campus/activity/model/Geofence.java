package edu.campus.activity.model;

import static java.lang.Math.*;

public record Geofence(double latitude, double longitude, int radius) {
    public enum Decision { ALLOW, OUTSIDE, RETRY, NO_FIX }

    private static final double EPSILON = 0.001; // One millimetre of tolerance at the boundary.
    public static final int MAX_RADIUS = 2000;

    public Geofence {
        validatePoint(latitude, longitude);
        if (radius < 1 || radius > MAX_RADIUS) throw new IllegalArgumentException("Invalid radius");
    }

    public record Fix(double latitude, double longitude, double accuracy) {
        public Fix {
            validatePoint(latitude, longitude);
            if (!Double.isFinite(accuracy) || accuracy <= 0) throw new IllegalArgumentException("Invalid accuracy");
        }
    }

    private static void validatePoint(double latitude, double longitude) {
        if (!Double.isFinite(latitude) || abs(latitude) > 90 ||
                !Double.isFinite(longitude) || abs(longitude) > 180) {
            throw new IllegalArgumentException("Invalid coordinates");
        }
    }

    public double distance(double lat, double lon) {
        double a = pow(sin(toRadians(lat - latitude) / 2), 2)
                + cos(toRadians(latitude)) * cos(toRadians(lat)) * pow(sin(toRadians(lon - longitude) / 2), 2);
        return 2 * 6_371_000 * asin(min(1, sqrt(a)));
    }

    public Decision decide(Fix fix) {
        if (fix == null) return Decision.NO_FIX;
        return evaluate(radius, distance(fix.latitude, fix.longitude), fix.accuracy);
    }

    public static Decision evaluate(int radius, double meters, double accuracy) {
        if (radius < 1 || radius > MAX_RADIUS || !Double.isFinite(meters) || meters < 0
                || !Double.isFinite(accuracy) || accuracy <= 0) return Decision.NO_FIX;
        if (meters + accuracy < radius - EPSILON) return Decision.ALLOW;
        if (meters - accuracy > radius + EPSILON) return Decision.OUTSIDE;
        return Decision.RETRY;
    }
}
