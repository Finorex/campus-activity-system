package edu.campus.activity;

import edu.campus.activity.service.CampusService;
import static edu.campus.activity.model.Campus.*;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;

public final class PreviewDataCheck {
    public static void main(String[] args) throws Exception {
        // Cross the month and year boundary while the live session is in progress.
        var zone = ZoneId.of("Asia/Shanghai");
        var now = LocalDateTime.of(2027, 1, 1, 0, 5);
        try (var app = CampusService.preview(Clock.fixed(now.atZone(zone).toInstant(), zone))) {
            User student = app.previewUser(Role.STUDENT);
            User owner = app.previewUser(Role.ORGANIZER);
            User admin = app.previewUser(Role.ADMIN);
            var totals = app.dashboard(admin, now);
            var personal = app.dashboard(owner, now);
            check(totals.total() == 12 && totals.booked() == 299 && totals.present() == 71, "all bookings");
            check(totals.endedBookings() == 67 && totals.endedAttendance() == 57, "completed events");
            check(personal.total() == 10 && personal.booked() == 276 && personal.present() == 58, "organizer");
            check(Arrays.stream(totals.bookings()).allMatch(count -> count > 0), "seven-day trend");
            check(app.pending().size() == 1 && app.allActivities().size() == 14, "review states");
            int booked = 0, present = 0;
            for (var a : app.catalog(student.id())) {
                check(a.status() == Status.APPROVED && a.registered() <= a.details().capacity(), "public catalog");
                Roster roster = app.roster(owner.id(), a.id());
                if (roster == null) continue;
                check(roster.attendees().size() == a.registered(), "registration count");
                for (var member : roster.attendees()) {
                    booked++;
                    check(!member.registeredAt().isBefore(a.details().registrationStart())
                            && member.registeredAt().isBefore(a.details().registrationEnd())
                            && !member.registeredAt().isAfter(now), "registration time");
                    if (member.checkedInAt() == null) continue;
                    present++;
                    check(!member.checkedInAt().isBefore(roster.start()) && member.checkedInAt().isBefore(roster.end())
                            && !member.checkedInAt().isAfter(now), "attendance time");
                }
            }
            check(booked == personal.booked() && present == personal.present(), "roster totals");
            var mine = app.registrations(student.id());
            var conflict = mine.stream().filter(a -> a.queue() == QueueState.CONFLICT).findFirst().orElseThrow();
            check(mine.stream().anyMatch(a -> a.enrollment() == Enrollment.REGISTERED
                    && a.details().eventStart().isBefore(conflict.details().eventEnd())
                    && a.details().eventEnd().isAfter(conflict.details().eventStart())), "time conflict");
            check(app.roster(owner.id(), conflict.id()) == null, "other organizer");
            var day = now.toLocalDate();
            var calendar = app.calendar(student.id(), now, day);
            check(calendar.get(day).get(0).details().fence().radius() == 100, "live fence");
            check(calendar.get(day.plusDays(1)).get(0).queue() == QueueState.PROMOTED, "promotion");
            check(calendar.get(day.plusDays(2)).size() == 1, "conflict not in calendar");
            check(calendar.get(day.plusDays(5)).get(0).position() == 2, "waiting position");
        }
        System.out.println("PASS: preview totals, time windows, scopes, conflict, calendar and queue across New Year.");
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }
}
