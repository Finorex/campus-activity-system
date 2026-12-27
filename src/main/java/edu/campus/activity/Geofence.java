package edu.campus.activity;

import static java.lang.Math.*;

record Geofence(double latitude, double longitude, int radius) {
    enum Decision { ALLOW, OUTSIDE, RETRY, NO_FIX }

    private static final double EPSILON = 0.001; // One millimetre of tolerance at the boundary.
    static final int MAX_RADIUS = 2000;

    Geofence {
        validatePoint(latitude, longitude);
        if (radius < 1 || radius > MAX_RADIUS) throw new IllegalArgumentException("Invalid radius");
    }

    record Fix(double latitude, double longitude, double accuracy) {
        Fix {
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

    double distance(double lat, double lon) {
        double a = pow(sin(toRadians(lat - latitude) / 2), 2)
                + cos(toRadians(latitude)) * cos(toRadians(lat)) * pow(sin(toRadians(lon - longitude) / 2), 2);
        return 2 * 6_371_000 * asin(min(1, sqrt(a)));
    }

    Decision decide(Fix fix) {
        if (fix == null) return Decision.NO_FIX;
        double meters = distance(fix.latitude, fix.longitude);
        if (meters + fix.accuracy < radius - EPSILON) return Decision.ALLOW;
        if (meters - fix.accuracy > radius + EPSILON) return Decision.OUTSIDE;
        return Decision.RETRY;
    }
}
