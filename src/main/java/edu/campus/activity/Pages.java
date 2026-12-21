package edu.campus.activity;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

import static edu.campus.activity.CampusStore.*;

final class Pages {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter PRECISE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final String context;
    private final User user;
    private final String csrf;
    private final String message;

    Pages(String context, User user, String csrf, String message) {
        this.context = escape(context);
        this.user = user;
        this.csrf = escape(csrf);
        this.message = message;
    }

    String catalog(List<Activity> activities, LocalDateTime now) {
        StringBuilder cards = new StringBuilder();
        for (Activity activity : activities) {
            cards.append(card(activity, "", studentActions(activity, now)));
        }
        return page("校园活动", "<p>查看已审核发布的讲座、竞赛和文体活动。</p>"
                + grid(cards, "暂无已发布的活动。"));
    }

    String login() {
        return page("登录", form("/login", "stack form-panel") + """
                <label>账号 <input name="username" autocomplete="username" maxlength="40" required></label>
                <label>密码 <input type="password" name="password" autocomplete="current-password"
                       maxlength="128" required></label>
                <div><button type="submit">登录</button></div>
                </form>
                """);
    }

    String organizer(List<Activity> activities) {
        StringBuilder categories = new StringBuilder();
        for (String category : ActivityServlet.CATEGORIES) {
            categories.append("<option>").append(escape(category)).append("</option>");
        }
        String submission = """
                <section aria-labelledby="create-title">
                    <h2 id="create-title">提交活动</h2>
                    <p>日期和时间均按北京时间填写。</p>
                """ + form("/submit", "stack form-panel") + """
                    <div class="form-grid">
                        <label>活动名称 <input name="title" maxlength="100" required></label>
                        <label>类别 <select name="category" required>
                                <option value="">请选择</option>%s
                        </select></label>
                        <label>地点 <input name="location" maxlength="100" required></label>
                        <label>报名名额 <input type="number" name="capacity" min="1" max="10000" required></label>
                        <label>报名开始 <input type="datetime-local" name="registrationStart" required></label>
                        <label>报名截止 <input type="datetime-local" name="registrationEnd" required></label>
                        <label>活动开始 <input type="datetime-local" name="eventStart" required></label>
                        <label>活动结束 <input type="datetime-local" name="eventEnd" required></label>
                    </div>
                    <label>活动介绍 <textarea name="description" rows="4" maxlength="1500" required></textarea></label>
                    <div><button type="submit">提交审核</button></div>
                    </form>
                </section>
                """.formatted(categories);
        StringBuilder cards = new StringBuilder();
        for (Activity activity : activities) {
            cards.append(card(activity, activity.status().label,
                    link("/roster?activityId=" + activity.id(), "签到与报名名单")));
        }
        return page("活动组织工作台", submission + "<h2>我提交的活动</h2>" + grid(cards, "暂无提交的活动。"));
    }

    String admin(List<Activity> activities) {
        StringBuilder cards = new StringBuilder();
        for (Activity activity : activities) {
            String actions = form("/review", "actions") + activityField(activity.id())
                    + "<button name='decision' value='approve'>通过并发布</button>"
                    + "<button class='secondary' name='decision' value='reject'>驳回</button></form>";
            cards.append(card(activity, activity.status().label, actions));
        }
        return page("活动审核工作台", grid(cards, "暂无待审核的活动。"));
    }

    String registrations(List<Activity> activities, LocalDateTime now) {
        StringBuilder cards = new StringBuilder();
        for (Activity activity : activities) {
            cards.append(card(activity, activity.enrollment().label, studentActions(activity, now)));
        }
        return page("我的报名", grid(cards, "暂无报名记录。") + "<p>" + link("/", "浏览校园活动") + "</p>");
    }

    String roster(Roster roster, LocalDateTime now) {
        StringBuilder rows = new StringBuilder();
        int present = 0;
        for (Attendee attendee : roster.attendees()) {
            if (attendee.checkedInAt() != null) present++;
            rows.append("<tr><td>").append(escape(attendee.name())).append("</td><td>")
                    .append(escape(attendee.username())).append("</td><td>")
                    .append(time(attendee.registeredAt())).append("</td><td>")
                    .append(attendee.checkedInAt() == null ? "未签到" : PRECISE.format(attendee.checkedInAt()))
                    .append("</td></tr>");
        }
        int total = roster.attendees().size();
        String rate = total == 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", present * 100.0 / total);
        String stats = "<p class='notice'>已签到 " + present + " / " + total + " · 未签到 " + (total - present)
                + " · 到场率 " + rate + "</p>";
        String content = rows.isEmpty() ? "<p class='notice'>暂无有效报名。</p>" : """
                <div class="scroll"><table><thead><tr><th scope="col">学生</th><th scope="col">账号</th>
                <th scope="col">报名时间</th><th scope="col">签到时间</th></tr></thead><tbody>%s</tbody></table></div>
                """.formatted(rows);
        return page("签到与报名名单", "<h2>" + escape(roster.title()) + "</h2>" + checkInPanel(roster, now)
                + stats + link("/roster?activityId=" + roster.id(), "刷新到场统计") + content
                + "<p>" + link("/organizer", "返回组织工作台") + "</p>");
    }

    private String checkInPanel(Roster roster, LocalDateTime now) {
        if (roster.status() != Status.APPROVED) return "<p>活动尚未通过审核。</p>";
        if (now.isBefore(roster.start())) return "<p>可在 " + time(roster.start()) + " 活动开始后生成签到码。</p>";
        if (!now.isBefore(roster.end())) return "<p>活动已结束，签到已关闭。</p>";
        boolean valid = roster.code() != null && now.isBefore(roster.expiresAt());
        String hint = valid ? "<strong class='checkin-code'>" + escape(roster.code()) + "</strong>有效至 "
                + PRECISE.format(roster.expiresAt()) + "（北京时间），换码后原码立即失效。"
                : "签到码最长有效 " + CODE_MINUTES + " 分钟，活动结束时自动失效。";
        return form("/open-checkin", "stack form-panel") + activityField(roster.id()) + "<div>" + hint + "</div>"
                + "<button>" + (valid ? "更换签到码" : "生成签到码") + "</button></form>";
    }

    String problem(String detail, String back) {
        return page("暂时无法完成", "<p class='notice'>" + escape(detail) + "</p><p>"
                + link(back, "返回并重试") + "</p>");
    }

    private String studentActions(Activity activity, LocalDateTime now) {
        boolean registered = activity.enrollment() == Enrollment.REGISTERED;
        boolean before = now.isBefore(activity.details().registrationStart());
        boolean after = !now.isBefore(activity.details().registrationEnd());
        if (registered) {
            if (activity.checkedInAt() != null) return "<p class='notice'>已签到 · " + PRECISE.format(activity.checkedInAt()) + "</p>";
            if (!now.isBefore(activity.details().eventEnd())) return "<p>活动已结束 · 未签到</p>";
            if (!now.isBefore(activity.details().eventStart())) {
                return form("/check-in", "stack") + activityField(activity.id()) + """
                        <label>现场签到码<input name="code" inputmode="numeric" pattern="[0-9]{6}" maxlength="6"
                            autocomplete="off" placeholder="请输入六位数字" required></label>
                        <button>确认签到</button></form>
                        """;
            }
            return after ? "<p>已报名 · 报名已截止</p>" : form("/cancel", "")
                    + activityField(activity.id()) + "<button class='secondary'>取消报名</button></form>";
        }
        if (before) return "<p>报名尚未开始</p>";
        if (after) return "<p>报名已截止</p>";
        if (activity.registered() >= activity.details().capacity()) return "<p>报名名额已满</p>";
        if (user == null) return link("/login", "登录后报名");
        if (user.role() != Role.STUDENT) return "";
        return form("/register", "") + activityField(activity.id()) + "<button>报名</button></form>";
    }

    private String card(Activity activity, String status, String actions) {
        Draft draft = activity.details();
        String state = status.isEmpty() ? "" : " <span class='status'>" + escape(status) + "</span>";
        return """
                <article class="card" data-activity-id="%d">
                    <p class="category">%s%s</p>
                    <h3>%s</h3>
                    <p>%s</p>
                    <dl class="meta">
                        <dt>地点</dt><dd>%s</dd>
                        <dt>举办</dt><dd>%s 至 %s</dd>
                        <dt>报名</dt><dd>%s 至 %s</dd>
                        <dt>名额</dt><dd>%d / %d</dd>
                    </dl>
                    %s
                </article>
                """.formatted(activity.id(), escape(draft.category()), state, escape(draft.title()),
                escape(draft.description()), escape(draft.location()), time(draft.eventStart()),
                time(draft.eventEnd()), time(draft.registrationStart()), time(draft.registrationEnd()),
                activity.registered(), draft.capacity(), actions);
    }

    private String page(String title, String content) {
        String account;
        if (user == null) {
            account = link("/login", "登录");
        } else {
            String work = switch (user.role()) {
                case STUDENT -> link("/registrations", "我的报名");
                case ORGANIZER -> link("/organizer", "组织工作台");
                case ADMIN -> link("/admin", "审核工作台");
            };
            account = work + "<span class='identity'>" + escape(user.name()) + " · " + user.role().label + "</span>"
                    + form("/logout", "inline") + "<button class='secondary'>退出</button></form>";
        }
        String notification = message == null ? "" : "<p class='notice' role='status'>" + escape(message) + "</p>";
        return """
                <!doctype html>
                <html lang="zh-CN">
                <head>
                    <meta charset="utf-8">
                    <meta name="viewport" content="width=device-width, initial-scale=1">
                    <title>%s · 校园活动</title>
                    <link rel="stylesheet" href="%s/assets/site.css">
                </head>
                <body>
                    <nav aria-label="主导航"><div><a class="brand" href="%s/">校园活动</a>
                    <div class="nav-actions">%s%s</div></div></nav>
                    <main class="workspace"><h1>%s</h1>%s%s</main>
                </body></html>
                """.formatted(escape(title), context, context, link("/", "活动列表"), account,
                escape(title), notification, content);
    }

    private String form(String action, String classes) {
        return "<form method='post' action='" + context + "/app" + action + "' class='" + classes
                + "'><input type='hidden' name='csrf' value='" + csrf + "'>";
    }

    private String link(String path, String label) {
        return "<a href='" + context + "/app" + path + "'>" + escape(label) + "</a>";
    }

    private static String activityField(long id) {
        return "<input type='hidden' name='activityId' value='" + id + "'>";
    }

    private static String grid(StringBuilder cards, String empty) {
        return cards.isEmpty() ? "<p class='notice'>" + escape(empty) + "</p>"
                : "<div class='activity-grid'>" + cards + "</div>";
    }

    private static String time(LocalDateTime value) {
        return TIME.format(value);
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
