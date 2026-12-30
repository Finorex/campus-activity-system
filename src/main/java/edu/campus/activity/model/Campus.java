package edu.campus.activity.model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class Campus {
    private Campus() {}
    public static final int CODE_MINUTES = 5;

    public enum Role {
        STUDENT("学生"), ORGANIZER("活动组织者"), ADMIN("系统管理员");
        public final String label;
        Role(String label) { this.label = label; }
    }

    public enum Status {
        PENDING("待审核"), APPROVED("已通过"), REJECTED("已驳回");
        public final String label;
        Status(String label) { this.label = label; }
    }

    public enum Enrollment {
        REGISTERED("已报名"), CANCELLED("已取消");
        public final String label;
        Enrollment(String label) { this.label = label; }
    }

    public enum BookingResult { SUCCESS, MISSING, CLOSED, DUPLICATE, FULL, NOT_REGISTERED,
                         DISABLED, CONFLICT, AVAILABLE, QUEUED, NOT_WAITING }
    public enum QueueState { WAITING, PROMOTED, CONFLICT, DISABLED }
    public enum FeedbackResult { SUCCESS, INVALID, MISSING, TOO_EARLY, ABSENT, DUPLICATE }
    public record Feedback(int stars, String comment) {}
    public record Category(String name, boolean enabled) {}
    public record Account(long id, String username, String name, Role role, boolean enabled) {}

    public record User(long id, String name, Role role, long version) implements java.io.Serializable {}
    public record Draft(String title, String category, String location, String description,
                 LocalDateTime registrationStart, LocalDateTime registrationEnd,
                 LocalDateTime eventStart, LocalDateTime eventEnd, int capacity, Geofence fence) {}
    public enum CheckInResult {
        SUCCESS, MISSING, OUTSIDE_EVENT, NOT_REGISTERED, DUPLICATE, EXPIRED, WRONG_CODE,
        LOCATION_REQUIRED, OUTSIDE_FENCE, RETRY_LOCATION
    }

    public record Content(String host, String cover, int spot, String agenda, String notes) {}
    public record Activity(long id, Draft details, Status status, int registered, Enrollment enrollment,
                    LocalDateTime checkedInAt, QueueState queue, int position, int stars, Content content) {}
    public record Attendee(String name, String username, LocalDateTime registeredAt, LocalDateTime checkedInAt) {}
    public record Roster(long id, String title, Status status, LocalDateTime start, LocalDateTime end,
                  String code, LocalDateTime expiresAt, List<Attendee> attendees, List<Feedback> feedback) {}

    public record Participation(long id, String title, String category, LocalDateTime end,
                         LocalDate registered, LocalDate attended, int count) {}

}
