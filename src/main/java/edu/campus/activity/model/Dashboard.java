package edu.campus.activity.model;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public record Dashboard(int total, int booked, int present, int endedBookings, int endedAttendance,
                        LocalDate firstDay, int[] bookings, int[] arrivals, Map<String, Integer> categories,
                        List<Rank> ranking) {
    public record Rank(long id, String title, String category, int booked, int present, boolean ended) {}
}
