package edu.campus.activity.repository;

import edu.campus.activity.model.Campus.Content;
import edu.campus.activity.model.Campus.Draft;
import edu.campus.activity.model.Geofence;
import edu.campus.activity.security.Passwords;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Only called by the in-memory preview factory, after the shared showcase is created. */
final class PreviewData {
    private PreviewData() {}

    static void populate(Connection db, LocalDateTime now) throws SQLException {
        long owner = CampusStore.userId(db, "demo-organizer");
        long other = CampusStore.userId(db, "demo-organizer2");
        long reviewer = CampusStore.userId(db, "demo-admin");
        long student = CampusStore.userId(db, "demo-student");
        List<Long> peers = new ArrayList<>();
        String hash = Passwords.hash(Passwords.token());
        for (int i = 1; i <= 52; i++) {
            String name = "preview-" + i;
            update(db, "INSERT INTO campus_users(username, display_name, role, password_hash) VALUES (?, ?, 'STUDENT', ?)",
                    name, "模拟同学 " + i, hash);
            peers.add(CampusStore.userId(db, name));
        }

        // Spread registrations across seven days without changing the full application's examples.
        update(db, "UPDATE activities SET registration_start=?, reviewed_at=?", now.minusDays(7), now.minusDays(8));
        long photo = event(db, "冬日光影 · 校园摄影漫步");
        long talk = event(db, "从大模型到智能体：AI 前沿讲座");
        long library = event(db, "图书馆整理与导览志愿服务");
        long onsite = event(db, "现场签到体验课");
        update(db, "INSERT INTO activity_fences VALUES (?, 0, 0, 100)", onsite);
        update(db, "UPDATE activities SET description=? WHERE id=?",
                "在图书馆报告厅体验两步签到。先核对现场签到码，再由系统根据定位精度和与场地中心的距离判断是否在场。", onsite);
        CampusStore.saveContent(db, onsite, new Content("学生发展中心", "campus1", 1,
                "签到演示 了解五分钟有效期与重复签到限制。\n围栏体验 比较场内、边界和场外的定位结果。",
                "预览使用模拟位置。管理员可在实验验证中心调整距离、半径和精度。"));

        register(db, peers, onsite, 17, now.minusHours(2));
        attend(db, peers, onsite, 14, now.minusMinutes(10));
        register(db, peers, photo, 49, now);
        update(db, "INSERT INTO registrations VALUES (?, ?, 'REGISTERED', ?)", photo, student, now.minusHours(1));
        update(db, "INSERT INTO registrations VALUES (?, ?, 'CANCELLED', ?)", photo, peers.get(50), now.minusHours(1));
        update(db, "INSERT INTO waitlist(activity_id, student_id, state) VALUES (?, ?, 'PROMOTED')", photo, student);
        register(db, peers, talk, 41, now);
        update(db, "INSERT INTO registrations VALUES (?, ?, 'REGISTERED', ?)", talk, student, now.minusDays(1));
        register(db, peers, library, 30, now);
        update(db, "INSERT INTO waitlist(activity_id, student_id, state) VALUES (?, ?, 'WAITING'), (?, ?, 'WAITING')",
                library, peers.get(35), library, student);
        register(db, peers, event(db, "岁末回响 · 跨年草地音乐会"), 38, now);
        register(db, peers, event(db, "校园创新创意挑战赛"), 21, now);
        register(db, peers, event(db, "红砖建筑与校园记忆"), 16, now);
        register(db, peers, event(db, "校园摄影交流会"), 9, now);

        // The second organizer's workshop overlaps the student's confirmed AI lecture.
        LocalDateTime overlap = now.toLocalDate().plusDays(2).atTime(15, 30);
        long workshop = activity(db, other, reviewer, "小组工作坊 · 设计第一张海报", "其他", "创新中心 202",
                "从信息层级、字体和配色入手，为校园社团设计一张招新海报。", overlap, 8);
        register(db, peers.subList(41, 49), workshop, 8, now);
        update(db, "INSERT INTO waitlist(activity_id, student_id, state) VALUES (?, ?, 'CONFLICT')", workshop, student);

        LocalDateTime last = now.toLocalDate().minusDays(1).atTime(14, 0);
        long walk = activity(db, owner, reviewer, "红砖寻踪 · 校园建筑导览", "文体活动", "老图书馆前广场",
                "沿老图书馆、红砖小楼和林荫道，寻找窗框、拱券和屋顶的设计细节。每组用一张速写记录最喜欢的角落。", last, 24);
        CampusStore.saveContent(db, walk, new Content("建筑学社", "campus3", 3,
                "14:00 广场集合 领取手绘地图。\n14:15 分组导览 观察拱券和砖墙的砌筑细节。\n15:10 草坪分享 交换速写和照片。",
                "请尊重教学秩序，沿室外路线参观。"));
        register(db, peers, walk, 19, last.minusHours(1));
        update(db, "INSERT INTO registrations VALUES (?, ?, 'REGISTERED', ?)", walk, student, last.minusDays(2));
        attend(db, peers, walk, 17, last);
        update(db, "INSERT INTO attendance VALUES (?, ?, ?)", walk, student, last.plusMinutes(2));
        update(db, "INSERT INTO feedback VALUES (?, ?, 5, ?), (?, ?, 4, ?), (?, ?, 5, ?)",
                walk, student, "以前每天路过图书馆，今天才注意到拱门上的砖纹。",
                walk, peers.get(0), "手绘路线很实用，希望下次留更多时间拍照。",
                walk, peers.get(1), "最喜欢对照老照片找建筑细节的环节。");
        long debate = activity(db, owner, reviewer, "思辨之夜 · 新生辩论赛", "竞赛", "学生活动中心 301",
                "围绕大学生如何使用人工智能辅助学习展开辩论，赛后由评委逐轮复盘。", last.minusDays(2), 40);
        register(db, peers, debate, 31, last.minusDays(2).minusHours(1));
        update(db, "INSERT INTO registrations VALUES (?, ?, 'REGISTERED', ?)", debate, student, last.minusDays(4));
        attend(db, peers, debate, 26, last.minusDays(2));
        long reading = activity(db, other, reviewer, "为你读诗 · 有声书录制", "志愿服务", "图书馆录音室",
                "练习分角色朗读与录音剪辑，为无障碍阅读角制作一段原创诗歌音频。", last.minusDays(4), 16);
        register(db, peers, reading, 15, last.minusDays(4).minusHours(1));
        attend(db, peers, reading, 13, last.minusDays(4));

        LocalDateTime future = now.toLocalDate().plusDays(10).atTime(14, 0);
        CampusStore.insertActivity(db, owner, new Draft("校园定向 · 寻找春天", "文体活动", "中心草坪",
                "四人组队，按地图依次寻找五个校园地标。终点设在中心草坪，使用签到码和百米电子围栏核验到场。",
                now.plusDays(1), future.minusHours(1), future, future.plusHours(2), 48, new Geofence(0, 0, 100)));
        long rejected = CampusStore.insertActivity(db, owner, new Draft("社团招新说明会", "其他", "场地待定",
                "各社团介绍本学期的活动与招新安排。", now.plusDays(1), future, future, future.plusHours(1), 80, null));
        update(db, "UPDATE activities SET status='REJECTED', reviewer_id=?, reviewed_at=? WHERE id=?", reviewer, now, rejected);
    }

    private static long activity(Connection db, long owner, long reviewer, String title, String category,
                                 String place, String description, LocalDateTime start, int capacity) throws SQLException {
        long id = CampusStore.insertActivity(db, owner, new Draft(title, category, place, description,
                start.minusDays(9), start, start, start.plusMinutes(90), capacity, null));
        update(db, "UPDATE activities SET status='APPROVED', reviewer_id=?, reviewed_at=? WHERE id=?",
                reviewer, start.minusDays(10), id);
        return id;
    }

    private static void register(Connection db, List<Long> students, long id, int count, LocalDateTime before)
            throws SQLException {
        for (int i = 0; i < count; i++) {
            update(db, "INSERT INTO registrations VALUES (?, ?, 'REGISTERED', ?)",
                    id, students.get(i), before.minusDays((i * 3 + id) % 7).minusMinutes(5L * (i + 1)));
        }
    }

    private static void attend(Connection db, List<Long> students, long id, int count, LocalDateTime start)
            throws SQLException {
        for (int i = 0; i < count; i++) {
            update(db, "INSERT INTO attendance VALUES (?, ?, ?)", id, students.get(i), start.plusSeconds(i * 19L));
        }
    }

    private static long event(Connection db, String title) throws SQLException {
        try (var query = db.prepareStatement("SELECT id FROM activities WHERE title=?")) {
            query.setString(1, title);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw new SQLException("Missing showcase activity: " + title);
                return rows.getLong(1);
            }
        }
    }

    private static void update(Connection db, String sql, Object... values) throws SQLException {
        try (var statement = db.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) statement.setObject(i + 1, values[i]);
            statement.executeUpdate();
        }
    }
}
