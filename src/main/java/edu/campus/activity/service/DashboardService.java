package edu.campus.activity.service;

import edu.campus.activity.model.Dashboard;
import edu.campus.activity.model.Campus.Participation;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class DashboardService {
    private static final class Event {
        final Participation info;
        int booked;
        int present;

        Event(Participation info) {
            this.info = info;
        }
    }

    static Dashboard summarize(List<Participation> rows, LocalDateTime now) {
        Map<Long, Event> events = new LinkedHashMap<>();
        Map<String, Integer> categories = new LinkedHashMap<>();
        int[] bookings = new int[7], arrivals = new int[7];
        LocalDate start = now.toLocalDate().minusDays(6);
        int booked = 0, present = 0, ended = 0, attended = 0;
        for (Participation p : rows) {
            Event event = events.computeIfAbsent(p.id(), key -> new Event(p));
            event.booked += p.count();
            booked += p.count();
            addDay(bookings, start, p.registered(), p.count());
            if (p.attended() != null) {
                present += p.count();
                event.present += p.count();
                addDay(arrivals, start, p.attended(), p.count());
            }
        }
        for (Event event : events.values()) {
            categories.merge(event.info.category(), 1, Integer::sum);
            if (!now.isBefore(event.info.end())) {
                ended += event.booked;
                attended += event.present;
            }
        }
        var ranking = events.values().stream()
                .sorted(Comparator.comparingInt((Event v) -> v.booked).reversed()).limit(5)
                .map(e -> new Dashboard.Rank(e.info.id(), e.info.title(), e.info.category(),
                        e.booked, e.present, !now.isBefore(e.info.end())))
                .toList();
        return new Dashboard(events.size(), booked, present, ended, attended, start, bookings, arrivals,
                categories, ranking);
    }

    private static void addDay(int[] series, LocalDate start, LocalDate day, int count) {
        if (day == null) return;
        long index = day.toEpochDay() - start.toEpochDay();
        if (index >= 0 && index < series.length) series[(int) index] += count;
    }
}
