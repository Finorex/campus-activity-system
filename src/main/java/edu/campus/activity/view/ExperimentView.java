package edu.campus.activity.view;

import edu.campus.activity.model.ExperimentReport;
import edu.campus.activity.model.Geofence.Decision;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import static edu.campus.activity.model.ExperimentReport.*;
import static edu.campus.activity.view.Pages.escape;

final class ExperimentView {
    static String render(ExperimentReport report, String tab, String context) {
        String body = switch (tab) {
            case "load" -> load(report);
            case "access" -> access(report);
            default -> fence(report.fences(), context);
        };
        return "<div class='lab'><div class='tabs'>"
                + tab("fence", "电子围栏", tab) + tab("load", "并发报名", tab)
                + tab("access", "签到权限", tab) + "</div>" + body + "</div>";
    }

    private static String tab(String key, String label, String active) {
        return "<a href='?tab=" + key + "'" + (key.equals(active) ? " aria-current='page'" : "") + ">" + label + "</a>";
    }

    private static String fence(List<FenceCase> samples, String context) {
        String simulator = """
                <section class="panel box" id="simulator" data-api="%s/app/api/geofence">
                    <div class="inline"><h3>电子围栏模拟器</h3>
                        <div class="presets right">
                            <button class="btn" data-preset="100,60,20.3">围栏内</button>
                            <button class="btn" data-preset="100,60,67.3">边界重叠</button>
                            <button class="btn" data-preset="100,180,16.4">围栏外</button>
                        </div>
                    </div>
                    <div class="sim-grid">
                        <div><div id="mapbox" role="img" aria-label="电子围栏和定位精度范围示意图"></div>
                            <div class="legend">
                                <span><b class="dot-green"></b>电子围栏</span><span><b class="dot-gold"></b>精度范围</span>
                                <span><b class="blue-dot"></b>学生位置</span><small class="right">模拟场地</small>
                            </div>
                        </div>
                        <div class="sliders">
                            <div class="inline"><b>模拟参数</b><button class="right btn pale" data-preset="100,60,67.3">重置</button></div>
                            <label>围栏半径<output>100 米</output><input type="range" name="radius" min="30" max="200" value="100"></label>
                            <label>距场地中心<output>60 米</output><input type="range" name="distance" min="0" max="240" value="60"></label>
                            <label>定位精度<output>67.3 米</output><input type="range" name="accuracy" min="1" max="100" step="0.1" value="67.3"></label>
                            <div id="simulation" role="status">请启用 JavaScript 体验交互模拟。</div>
                        </div>
                    </div>
                    <small>仅使用模拟参数，不申请定位权限，不写入签到记录。实际签到还须通过报名、时段和签到码校验。</small>
                </section>
                """.formatted(context);
        int old = 0, current = 0;
        var rows = new StringBuilder();
        for (var s : samples) {
            if (s.simple() == s.expected()) old++;
            if (s.current() == s.expected()) current++;
            rows.append("<tr><td>").append(scenario(s.name())).append("</td><td>").append(meters(s.distance()))
                    .append("</td><td>").append(meters(s.accuracy())).append("</td><td>").append(decision(s.expected()))
                    .append("</td><td>").append(mark(s.simple() == s.expected(), decision(s.simple())))
                    .append("</td><td>").append(mark(s.current() == s.expected(), decision(s.current()))).append("</td></tr>");
        }
        return simulator + "<section class='panel box'><h3>围栏算法优化对比</h3>"
                + bar("仅判断距离", old, samples.size()) + bar("结合定位精度", current, samples.size())
                + "<details><summary>查看固定用例 · 围栏半径 100 米</summary>"
                + table(List.of("场景", "距离", "精度", "预期", "仅距离", "当前算法"), rows)
                + "</details><small>用同一批归档坐标复算。距离加精度仍在围栏内才放行，范围与边界相交或相切时提示重新定位。</small></section>";
    }

    private static String meters(double value) {
        return Double.isFinite(value) ? value + " 米" : "—";
    }

    private static String decision(Decision result) {
        return switch (result) {
            case ALLOW -> "允许签到";
            case OUTSIDE -> "围栏外";
            case NO_FIX -> "定位无效";
            case RETRY -> "重新定位";
        };
    }

    private static String bar(String title, long n, int total) {
        return "<div class='labbar'><b>" + title + "</b><progress value='" + n + "' max='" + total
                + "'></progress><span>" + n + " / " + total + "</span><strong>"
                + String.format(Locale.ROOT, "%.2f%%", 100.0 * n / total) + "</strong></div>";
    }

    private static String table(List<String> titles, StringBuilder rows) {
        return "<div class='scroll'><table><thead><tr><th>" + String.join("</th><th>", titles)
                + "</th></tr></thead><tbody>" + rows + "</tbody></table></div>";
    }

    private static String mark(boolean ok, String text) {
        return "<span class='chip " + (ok ? "green" : "amber") + "'>" + text + "</span>";
    }

    private static String access(ExperimentReport report) {
        var rows = new StringBuilder();
        long passed = report.access().stream().filter(AccessCase::passed).count();
        for (var entry : report.access()) {
            rows.append("<tr><td>").append(scenario(entry.scenario())).append("</td><td>").append(entry.expected())
                    .append("</td><td>").append(entry.actual()).append("</td><td>").append(escape(entry.message()))
                    .append("</td><td>").append(entry.before()).append(" → ").append(entry.after())
                    .append("</td><td>").append(mark(entry.passed(), entry.passed() ? "通过" : "异常")).append("</td></tr>");
        }
        return "<section class='panel box'><h3>签到权限与数据完整性</h3>"
                + bar("验证通过", passed, report.access().size())
                + "<p>拦截越权请求也属于测试通过。每次请求都核对响应码、提示、报名记录、签到码状态和签到记录。</p>"
                + table(List.of("验证场景", "预期 HTTP", "实际 HTTP", "响应关键词", "签到行数", "结论"), rows)
                + "<small>归档来源 · integration/permissions.csv 与 state.csv，按活动编号关联。</small></section>";
    }

    private static String scenario(String name) {
        return switch (name) {
            case "guest" -> "未登录签到";
            case "not_registered" -> "未报名签到";
            case "other_organizer" -> "跨组织开启签到";
            case "expired" -> "签到码过期";
            case "repeat" -> "重复签到";
            case "student_opens" -> "学生开启签到";
            case "admin_checks_in" -> "管理员签到";
            case "missing_csrf" -> "缺少 CSRF 令牌";
            case "valid" -> "正常签到";
            case "center" -> "场地中心";
            case "inside" -> "围栏内";
            case "same-point-poor-fix" -> "同位置精度降低";
            case "inside-near-edge" -> "内侧靠近边界";
            case "on-edge" -> "边界上";
            case "outside-near-edge" -> "外侧靠近边界";
            case "outside" -> "围栏外";
            case "touch-from-inside" -> "内侧相切";
            case "touch-from-outside" -> "外侧相切";
            case "missing-fix" -> "未获取位置";
            case "invalid-accuracy" -> "无效精度";
            default -> escape(name);
        };
    }

    private static String load(ExperimentReport report) {
        var rows = new StringBuilder();
        var graph = new StringBuilder("<div class='load-graph'>");
        double peak = report.levels().stream().mapToDouble(l -> Math.max(l.median(false), l.median(true))).max().orElseThrow();
        for (var level : report.levels()) {
            graph.append("<div><b>").append(level.accounts()).append(" 人</b><div>");
            for (boolean optimized : List.of(false, true)) {
                List<Run> batch = optimized ? level.after() : level.before();
                double median = level.median(optimized);
                String label = optimized ? "优化后" : "优化前";
                graph.append("<div class='inline'><progress aria-label='").append(label).append("' max='")
                        .append(peak).append("' value='").append(median).append("'></progress><strong>")
                        .append(String.format(Locale.ROOT, "%.1f", median)).append("</strong></div>");
                boolean ok = batch.stream().allMatch(r -> r.consistent() && r.stored() == 20 && r.full() == r.accounts() - 20);
                boolean fast = batch.stream().allMatch(r -> r.p95() <= 1000);
                rows.append("<tr><td>").append(level.accounts()).append(" 人</td><td>").append(label)
                        .append("</td><td>").append(batch.stream().map(r -> Double.toString(r.p95()))
                                .collect(Collectors.joining(" / ")))
                        .append("</td><td>").append(mark(ok, ok ? "三轮均 20 席" : "需复核"))
                        .append("</td><td>").append(mark(fast, fast ? "均达标" : "超过 1 秒")).append("</td></tr>");
            }
            graph.append("</div></div>");
        }
        var original = report.repeatBefore();
        var repeat = report.repeatAfter();
        return "<section class='panel box'><div class='inline'><h3>并发报名 · 每场 20 席</h3>"
                + "<span class='chip done right'>v0.5.0 历史实测</span></div>"
                + "<p>每档 3 轮，图中取三轮 P95 的中位数，单位为毫秒。P95 表示约 95% 的请求在该时间内完成。</p>"
                + "<div class='legend'><span><b class='dot-gold'></b>优化前</span><span><b class='dot-green'></b>优化后</span></div>"
                + graph + "</div><p>原配置在 300 人档出现 P95 超过 1 秒。改用最多 24 个连接的 H2 连接池，同时设置 WRITE_DELAY=0。"
                + "两项改动一起验证，无法单独归因。500 人是最高测试档，系统上限仍需另测。</p></section>"
                + "<section class='panel box'><h3>三轮原始数据与名额核对</h3>"
                + table(List.of("人数", "版本", "三轮 P95（毫秒）", "报名与落库", "1 秒观察线"), rows)
                + "<p>同账号 50 次并发 · 优化前成功 " + original.success() + " 次，落库 " + original.stored()
                + " 条。优化后成功 " + repeat.success() + " 次，重复 " + repeat.duplicate()
                + " 次，落库 " + repeat.stored() + " 条。</p>"
                + "<small>归档来源 · v0.5.0/before.csv 与 after.csv。计时包含业务拒绝，排除预登录和页面渲染。</small></section>";
    }
}
