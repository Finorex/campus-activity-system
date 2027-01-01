# 校园活动系统实验基线报告

2026 年 12 月 26 日 · 应用 [v0.3.0](https://github.com/Finorex/campus-activity-system/tree/v0.3.0)（`78bdf82`）· 实验代码 [664b4ab](https://github.com/Finorex/campus-activity-system/tree/664b4ab3666e23f2a9c0aeecdb2dfd48b38f746e)

**结论**　3 轮 50 人抢 20 个名额均未出现超额或错人，另一次同账号并发只写入 1 条报名。9 项签到权限及数据检查全部通过。围栏独立实验暴露了边界判定问题，加入定位精度后，不符合预期的用例由 6 个降为 0 个。正式签到接口尚未接入围栏，真机测试范围是定位和授权。

## 一、只用距离判断签到是否可靠

[手机实测记录](phone.md)给出安卓 Chrome 的 3 个室内读数和 10 个室外读数。室外报告精度在 20.3 至 67.3 米之间。实测没有收集位置坐标，也没有已知真实位置可用于计算偏差。实验将这些精度值与合成坐标配对。

**验收规则**　围栏半径取 100 米。定位范围接触或跨越边界时要求重新定位。缺少坐标或精度无效时不允许签到。以 (0°, 0°) 为模拟中心，用 Haversine 公式算球面距离 d，地球半径取 6,371,000 米。合成坐标保留十位小数，距离比较容差为 0.001 米。

| 模拟距离 | 精度 a | 只比较距离 | 加入精度后 | 解释 |
| ---: | ---: | --- | --- | --- |
| 60 米 | 20.3 米 | 放行 | 放行 | 最远估计 80.3 米，在围栏内 |
| 60 米 | 67.3 米 | 放行 | 重试 | 最远估计 127.3 米，可能越界 |
| 105 米 | 16.4 米 | 拒绝 | 重试 | 最近估计 88.6 米，可能在围栏内 |
| 180 米 | 67.3 米 | 拒绝 | 拒绝 | 最近估计 112.7 米，在围栏外 |

[逐例结果](results/geofence.csv)中，距离规则对 6 个应重试的场景给出 4 次放行和 2 次拒绝。改进方案在 d + a 严格小于半径时放行，d − a 严格大于半径时拒绝，其余重试。两种规则共用同一组输入和预期。结果从 5/11 提升到 11/11，仅表示符合这组规则，不能据此估计真实误判率或证明用户在现场。

[实验代码](../../tests/GeofenceExperiment.java)只运行在测试目录。下一步按 [Issue #4](https://github.com/Finorex/campus-activity-system/issues/4) 验证后台真实接口，重点检查重试期间数据库没有新增签到，重新定位成功后只写入一次。

## 二、50 个请求同时到达会不会超额

使用同一台 Windows 电脑的回环地址。50 个合成学生分别通过登录表单取得独立会话和表单令牌。每轮在一场独立、已审核、报名为零且容量为 20 的活动上测试。每个工作线程先准备请求，50 个全部就绪后统一放行。前三轮每人一次，第四轮使用同一个已登录学生的同一会话提交 50 次。

| 活动 | 账号数 | 成功 | 满员 | 重复 | 数据库有效报名 | P50 / P95（毫秒） | 最慢（毫秒） |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 201 | 50 | 20 | 30 | 0 | 20 | 388.379 / 409.564 | 446.922 |
| 202 | 50 | 20 | 30 | 0 | 20 | 147.891 / 161.754 | 204.721 |
| 203 | 50 | 20 | 30 | 0 | 20 | 136.551 / 148.382 | 184.645 |
| 204 | 1 | 1 | 0 | 49 | 1 | 128.791 / 138.926 | 179.692 |

200 次请求中超时、HTTP 5xx 和其他异常均为 0。每轮最后一个客户端线程在统一放行后 3 毫秒内开始调用 HTTP 客户端。服务器实际接收时刻可能不同。首轮耗时较高，未单独验证原因。此结果只覆盖本机给定负载。

- [请求明细](results/requests.csv)记录从调用 HTTP 客户端到收到报名响应的耗时，不含预登录、跟随重定向和浏览器渲染。每轮按耗时排序，用第 25 和第 48 个值计算 P50 和 P95。
- 成功须返回 HTTP 303 并指向个人报名页。HTTP 409 按页面提示区分满员与重复。停止测试服务后，通过 JDBC 查询[数据库名单](results/seats.csv)，按每个活动逐个核对成功学号。四轮名单完全匹配，重复记录均为 0。见[汇总](results/summary.csv)。
- 原应用的 [changeEnrollment](https://github.com/Finorex/campus-activity-system/blob/v0.3.0/src/main/java/edu/campus/activity/CampusStore.java#L214) 在事务内先锁活动行，随后检查名额并写入。数据库[联合主键](https://github.com/Finorex/campus-activity-system/blob/v0.3.0/src/main/resources/db/schema.sql#L32)约束同一活动的学生编号。本轮保留了已有保护措施，未复现超额问题。

## 三、拒绝请求后数据库是否改变

[HTTP 明细](results/permissions.csv)和[数据库前后对照](results/state.csv)按活动编号关联。每个用例使用独立活动。测试启动前保存报名、开码、签到三张表的快照，关闭服务后双向比较对应记录，包含原签到时间。过期用例预置已经失效的码，重复用例预置一条签到记录。

| 活动 | 请求 | 实测 HTTP | 签到行数变化 |
| --- | --- | ---: | --- |
| 301 | 访客带有效表单令牌签到 | 401 | 0 → 0 |
| 302 | 未报名学生签到 | 403 | 0 → 0 |
| 303 | 其他组织者为本活动开码 | 404 | 0 → 0 |
| 304 | 已报名学生使用过期码 | 409 | 0 → 0 |
| 305 | 重复签到 | 409 | 1 → 1，原记录不变 |
| 306 | 学生开码 | 403 | 0 → 0 |
| 307 | 管理员代替学生签到 | 403 | 0 → 0 |
| 308 | 缺少表单令牌 | 403 | 0 → 0 |
| 309 | 已报名学生持有效码签到 | 200，跟随跳转后 | 0 → 1，学号 101 |

以上请求的报名与开码记录均未改动。8 个预期拒绝用例全部返回对应提示。成功对照只有目标学生新增一条签到。相关代码见 [Servlet 身份与表单校验](https://github.com/Finorex/campus-activity-system/blob/v0.3.0/src/main/java/edu/campus/activity/ActivityServlet.java#L100)及[签到事务](https://github.com/Finorex/campus-activity-system/blob/v0.3.0/src/main/java/edu/campus/activity/CampusStore.java#L305)。

## 四、复跑与现场演示

实测环境为 JDK 17.0.19、PowerShell 7.7.0、Tomcat 10.1.61、H2 2.4.240。先按 [README](../../README.md) 准备依赖。下面的命令都从仓库根目录执行。

**现场快速复核**　读取随仓库保存的原始结果，无需启动 Tomcat。用临时副本生成汇总，避免改写原始证据。

```powershell
$check = New-Item -ItemType Directory -Force -Path "target/replay-$([guid]::NewGuid())"
Copy-Item docs/experiments/results/*.csv $check.FullName
pwsh -NoProfile -File scripts/Measure-Baseline.ps1 -Results $check.FullName
Import-Csv "$check/geofence.csv" | Where-Object { $_.expected -ne $_.distance_only } |
    Format-Table sample, distance_m, accuracy_m, expected, distance_only, with_accuracy
```

**完整重跑**　替换为本机 Tomcat 目录。两条命令依次运行，分别验证实验和已有功能。

```powershell
$tomcat = 'D:/tools/apache-tomcat-10.1.x'
pwsh -NoProfile -File scripts/Test-Baseline.ps1 -TomcatHome $tomcat
pwsh -NoProfile -File scripts/Test-Release.ps1 -TomcatHome $tomcat
```

首条命令在 `target/baseline/<随机目录>/results` 输出六份 CSV。只归档结果目录，不提交数据库、密码、签到码、令牌或服务日志。每次报名成功的学生和耗时可能变化。距离规则作为固定对照会输出 6 个差异，改进规则不匹配、权限核对失败或名额不符都会让脚本报错。第二条命令的[回归输出](results/release.txt)另含固定时钟下的到期和并发签到检查。

## 五、实验过程与局限

1. 首次回归在 40 秒就绪期限内未检测到可用页面。Tomcat 日志显示 WAR 部署耗时 29,712 毫秒，期限还包含构建和账号初始化。将就绪等待上限调为 120 秒，探测直接访问本机，再次回归通过。报名请求仍以 15 秒为限。
2. [首次完整实验脚本](https://github.com/Finorex/campus-activity-system/commit/5450926226e6341931e3397cf25529e23bab93ef)在读取表单令牌时终止。最小复现中两行七列用例被 PowerShell 展开为 14 项。[修复提交](https://github.com/Finorex/campus-activity-system/commit/664b4ab3666e23f2a9c0aeecdb2dfd48b38f746e)明确分隔行并检查列数，新建测试库重跑后通过。这两项属于测试环境与脚本问题。
3. 额外检查验收脚本时，分别在临时副本中将活动 204 的数据库学号由 101 换为 102，以及将活动 305 的签到一致性标记改为失败。两次均能阻止验收通过，未修改归档数据。

下一轮沿用本报告的输入、并发数和验收口径。正式围栏、移动端真实签到与不同部署环境下的性能仍需分别验证。
