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

    String catalog(List<Activity> activities, LocalDateTime now, List<Category> categories,
                   String search, String category) {
        StringBuilder options = new StringBuilder();
        for (Category item : categories) {
            options.append(item.name().equals(category) ? "<option selected>" : "<option>")
                    .append(escape(item.name())).append("</option>");
        }
        String filters = """
                <form class="filters" method="get" action="%s/app/">
                    <label>活动名称<input name="q" type="search" maxlength="100" placeholder="输入关键词" value="%s"></label>
                    <label>分类<select name="category"><option value="">全部分类</option>%s</select></label>
                    <button>搜索</button><a href="%s/app/">重置</a>
                </form>
                """.formatted(context, escape(search), options, context);
        StringBuilder cards = new StringBuilder();
        for (Activity activity : activities) {
            cards.append(card(activity, "", studentActions(activity, now)));
        }
        return page("校园活动", filters + grid(cards, "没有符合条件的活动，请调整筛选条件。"));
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

    String organizer(List<Activity> activities, List<Category> available) {
        StringBuilder categories = new StringBuilder();
        for (Category category : available) {
            if (category.enabled()) categories.append("<option>").append(escape(category.name())).append("</option>");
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
                    <fieldset class="fence stack">
                        <legend>电子围栏签到（可选）</legend>
                        <p>三项都留空时只验证签到码。启用后，学生还需授权定位。请使用活动现场的浏览器坐标，建议半径 100 米。</p>
                        <div class="actions">
                            <button type="button" class="secondary" data-center>用当前位置填入中心</button>
                            <button type="button" class="secondary" data-clear>清除围栏</button>
                        </div>
                        <div class="form-grid">
                            <label>中心纬度<input name="centerLat" type="number" min="-90" max="90" step="any"></label>
                            <label>中心经度<input name="centerLon" type="number" min="-180" max="180" step="any"></label>
                            <label>半径（米）<input name="radius" type="number" min="1" max="%d" step="1" placeholder="100"></label>
                        </div>
                        <div role="status" class="geo-status"></div>
                    </fieldset>
                    <label>活动介绍 <textarea name="description" rows="4" maxlength="1500" required></textarea></label>
                    <div><button type="submit">提交审核</button></div>
                    </form>
                </section>
                """.formatted(categories, Geofence.MAX_RADIUS);
        StringBuilder cards = new StringBuilder();
        for (Activity activity : activities) {
            cards.append(card(activity, activity.status().label,
                    link("/roster?activityId=" + activity.id(), "签到与报名名单"), true));
        }
        return page("活动组织工作台", submission + "<h2>我提交的活动</h2>" + grid(cards, "暂无提交的活动。"));
    }

    String admin(List<Activity> activities) {
        StringBuilder cards = new StringBuilder();
        for (Activity activity : activities) {
            String actions = form("/review", "actions") + activityField(activity.id())
                    + "<button name='decision' value='approve'>通过并发布</button>"
                    + "<button class='secondary' name='decision' value='reject'>驳回</button></form>";
            cards.append(card(activity, activity.status().label, actions, true));
        }
        return page("活动审核工作台", adminLinks() + grid(cards, "暂无待审核的活动。"));
    }

    private String adminLinks() {
        return "<p class='actions'>" + link("/admin", "待审核") + link("/activities", "全部活动")
                + link("/management", "账号与分类") + "</p>";
    }

    String activities(List<Activity> activities, LocalDateTime now) {
        StringBuilder cards = new StringBuilder();
        for (Activity activity : activities) {
            Draft d = activity.details();
            String edit = "";
            if (now.isBefore(d.eventStart()) && activity.status() != Status.REJECTED) {
                edit = "<details><summary>修改活动信息</summary>" + form("/edit", "stack")
                        + activityField(activity.id()) + """
                        <label>活动名称<input name="title" required maxlength="100" value="%s"></label>
                        <label>活动介绍<textarea name="description" required maxlength="1500" rows="4">%s</textarea></label>
                        <button>保存修改</button></form></details>
                        """.formatted(escape(d.title()), escape(d.description()));
            }
            cards.append(card(activity, activity.status().label, edit, true));
        }
        return page("全部活动", adminLinks() + grid(cards, "暂无活动。"));
    }

    String management(List<Account> accounts, List<Category> categories) {
        StringBuilder body = new StringBuilder(adminLinks()).append("<h2>活动分类</h2>")
                .append(form("/category", "actions"))
                .append("<label>新分类<input name='category' required maxlength='20'></label>")
                .append("<button name='operation' value='add'>添加分类</button></form>")
                .append("<p>停用后不能再用此分类提交新活动，既有活动仍可检索。</p><div class='actions'>");
        for (Category category : categories) {
            body.append(form("/category", "setting")).append("<input type='hidden' name='category' value='")
                    .append(escape(category.name())).append("'>").append(escape(category.name()))
                    .append(toggle(category.enabled())).append("</form>");
        }
        body.append("</div><h2>账号管理</h2><p>停用后原会话失效，已报名记录保留。管理员账号受保护。</p>")
                .append("<div class='scroll'><table><thead><tr><th>姓名</th><th>账号</th><th>角色</th>")
                .append("<th>状态</th><th>操作</th></tr></thead><tbody>");
        for (Account account : accounts) {
            body.append("<tr><td>").append(escape(account.name())).append("</td><td>")
                    .append(escape(account.username())).append("</td><td>").append(account.role().label)
                    .append("</td><td>").append(account.enabled() ? "正常" : "已停用").append("</td><td>");
            if (account.role() != Role.ADMIN) {
                body.append(form("/account", "inline")).append("<input type='hidden' name='userId' value='")
                        .append(account.id()).append("'>").append(toggle(account.enabled())).append("</form>");
            }
            body.append("</td></tr>");
        }
        return page("账号与分类", body.append("</tbody></table></div>").toString());
    }

    private static String toggle(boolean enabled) {
        return enabled ? "<button class='secondary' name='operation' value='disable'>停用</button>"
                : "<button name='operation' value='enable'>启用</button>";
    }

    String registrations(List<Activity> activities, LocalDateTime now) {
        StringBuilder cards = new StringBuilder();
        StringBuilder history = new StringBuilder();
        for (Activity activity : activities) {
            boolean ended = !now.isBefore(activity.details().eventEnd());
            String status = activity.enrollment() == null ? "" : activity.enrollment().label;
            if (activity.queue() == QueueState.WAITING)
                status = now.isBefore(activity.details().registrationEnd()) ? "候补中" : "候补已截止";
            if (activity.queue() == QueueState.PROMOTED) status = "已报名 · 候补成功";
            if (activity.queue() == QueueState.CONFLICT || activity.queue() == QueueState.DISABLED) status = "未递补";
            (ended ? history : cards).append(card(activity, status, studentActions(activity, now)));
        }
        return page("我的报名", "<h2>近期活动</h2>" + grid(cards, "暂无近期记录。")
                + "<h2>历史活动</h2>" + grid(history, "暂无历史记录。") + "<p>" + link("/", "浏览校园活动") + "</p>");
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
                + stats + "<p class='actions'>" + link("/roster?activityId=" + roster.id(), "刷新到场统计")
                + link("/export?activityId=" + roster.id(), "导出 Excel 名单") + "</p>" + content
                + feedbackSummary(roster.feedback())
                + "<p>" + link("/organizer", "返回组织工作台") + "</p>");
    }

    private static String feedbackSummary(List<Feedback> entries) {
        if (entries.isEmpty()) return "<h2>活动评价</h2><p>暂无评价。</p>";
        double average = entries.stream().mapToInt(Feedback::stars).average().orElseThrow();
        StringBuilder result = new StringBuilder("<h2>活动评价</h2><p>平均 ")
                .append(String.format(Locale.ROOT, "%.1f", average)).append(" / 5 · ").append(entries.size())
                .append(" 人评价</p>");
        for (Feedback entry : entries) {
            result.append("<p class='card'>").append(entry.stars()).append(" 星 · ")
                    .append(escape(entry.comment())).append("</p>");
        }
        return result.toString();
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
            if (activity.checkedInAt() != null) {
                String checked = "<p class='notice'>已签到 · " + PRECISE.format(activity.checkedInAt()) + "</p>";
                if (now.isBefore(activity.details().eventEnd())) return checked + "<p>活动结束后可评价。</p>";
                if (activity.stars() > 0) return checked + "<p>已评价 · " + activity.stars() + " 星</p>";
                return checked + form("/rate", "stack") + activityField(activity.id()) + """
                        <label>评分<select name="stars" required>
                            <option value="">请选择</option><option value="5">★★★★★ · 5 星</option>
                            <option value="4">★★★★ · 4 星</option><option value="3">★★★ · 3 星</option>
                            <option value="2">★★ · 2 星</option><option value="1">★ · 1 星</option>
                        </select></label>
                        <label>活动评价<textarea name="comment" rows="3" maxlength="500" required></textarea></label>
                        <small>仅可提交一次，组织者可查看评分和文字。</small><button>提交评价</button></form>
                        """;
            }
            if (!now.isBefore(activity.details().eventEnd())) return "<p>活动已结束 · 未签到</p>";
            if (!now.isBefore(activity.details().eventStart())) {
                boolean fenced = activity.details().fence() != null;
                String action = fenced ? """
                        <p>点击后获取一次位置，将坐标与精度提交给活动系统，仅用于本次判定，不保存个人坐标。</p>
                        <div class="geo-status" role="status"></div>
                        <noscript>需要启用 JavaScript 才能定位签到。</noscript>
                        <button>定位并签到</button>
                        """ : "<button>确认签到</button>";
                return form("/check-in", fenced ? "stack geo-checkin" : "stack") + activityField(activity.id()) + """
                        <label>现场签到码<input name="code" inputmode="numeric" pattern="[0-9]{6}" maxlength="6"
                            autocomplete="off" placeholder="请输入六位数字" required></label>
                        """ + action + "</form>";
            }
            return after ? "<p>已报名 · 报名已截止</p>" : form("/cancel", "")
                    + activityField(activity.id()) + "<button class='secondary'>取消报名</button></form>";
        }
        if (activity.queue() == QueueState.WAITING) {
            if (after) return "<p>报名已截止，未获得名额。</p>";
            return "<p class='notice'>候补第 " + activity.position() + " 位 · 空位按顺序自动递补</p>"
                    + form("/leave", "") + activityField(activity.id())
                    + "<button class='secondary'>退出候补</button></form>";
        }
        String skipped = activity.queue() == QueueState.CONFLICT ? "<p>递补时与已报名活动时间冲突，已退出候补。</p>"
                : activity.queue() == QueueState.DISABLED ? "<p>递补时账号已停用，已退出候补。</p>" : "";
        if (before) return "<p>报名尚未开始</p>";
        if (after) return skipped + "<p>报名已截止</p>";
        if (user == null) return link("/login", "登录后报名");
        if (user.role() != Role.STUDENT) return "";
        if (activity.registered() >= activity.details().capacity()) {
            return skipped + "<p>报名名额已满。候补不占名额，递补时会再次检查时间冲突。</p>"
                    + form("/join", "") + activityField(activity.id()) + "<button>加入候补</button></form>";
        }
        return skipped + form("/register", "") + activityField(activity.id()) + "<button>报名</button></form>";
    }

    private String card(Activity activity, String status, String actions) {
        return card(activity, status, actions, false);
    }

    private String card(Activity activity, String status, String actions, boolean showCenter) {
        Draft draft = activity.details();
        Geofence fence = draft.fence();
        String rule = fence == null ? "现场签到码" : "签到码 + 定位 · 半径 " + fence.radius() + " 米";
        if (fence != null && showCenter) {
            rule += "（中心 " + fence.latitude() + ", " + fence.longitude() + "）";
        }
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
                        <dt>签到</dt><dd>%s</dd>
                    </dl>
                    %s
                </article>
                """.formatted(activity.id(), escape(draft.category()), state, escape(draft.title()),
                escape(draft.description()), escape(draft.location()), time(draft.eventStart()),
                time(draft.eventEnd()), time(draft.registrationStart()), time(draft.registrationEnd()),
                activity.registered(), draft.capacity(), escape(rule), actions);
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
                    <script defer src="%s/assets/geofence.js"></script>
                </head>
                <body>
                    <nav aria-label="主导航"><div><a class="brand" href="%s/">校园活动</a>
                    <div class="nav-actions">%s%s</div></div></nav>
                    <main class="workspace"><h1>%s</h1>%s%s</main>
                </body></html>
                """.formatted(escape(title), context, context, context, link("/", "活动列表"), account,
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
