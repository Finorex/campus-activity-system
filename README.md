# 集趣校园 · 校园活动报名与签到管理系统

**[打开集趣校园](https://43.128.95.64/)**　·　[直接选择学生、组织者或管理员](https://43.128.95.64/campus-activity-system/app/login)　·　[v1.0.0 验收记录](docs/v1.0.0-verification.md)

课程演示站使用模拟数据，免登录、只读。计划展示至 **2027 年 2 月 1 日**。若站点已下线，可按[快速启动](#快速启动)在本机运行同一预览，或使用[本地完整版](docs/local-guide.md)体验真实的报名和签到流程。

学生在活动大厅报名，名额满后可以候补。有人退出时，系统按顺序递补，并再次检查时间冲突。活动开始后，组织者发放限时签到码，还可要求学生在指定范围内完成签到。

**Java 17 · Jakarta Servlet 6 · Tomcat 10.1 · H2 · 服务端 MVC**

[三角色体验](#三角色体验) · [实验验证](#实验验证) · [项目结构](#项目结构) · [快速启动](#快速启动) · [本地完整版](docs/local-guide.md) · [单服务器部署](docs/deployment.md)

![集趣校园首页，按名称搜索活动，查看报名进度及剩余名额](docs/screenshots/home.jpg)

## 三角色体验

在首页绿色预览栏切换角色，无需账号和密码。以下人数来自[启动时生成的模拟数据](src/main/java/edu/campus/activity/repository/PreviewData.java)。预览时间固定在启动时刻，重启会重建快照。

1. **学生**　从[我的报名](docs/screenshots/enrollments.jpg)找到海报工作坊，点[查看当日日程](docs/screenshots/calendar.jpg)。工作坊与已报名的 AI 讲座时间重叠，递补时跳过工作坊。摄影漫步已递补成功，图书馆志愿服务仍排在第 2 位。
2. **组织者**　进入[组织工作台](docs/screenshots/organizer.jpg)，分别查看进行中和最近结束的活动。现场体验课已有 14/18 人签到。昨日建筑导览有 18/20 人到场，3 人评价，平均 4.7 星。
3. **管理员**　从[数据概览](docs/screenshots/dashboard.jpg)进入[电子围栏模拟器](docs/screenshots/fence.jpg)。全校 12 场已发布活动，共 299 报名人次、71 签到人次。到场率仅统计已结束的活动，57/67 约为 85.1%。

| 学生报名记录 | 组织者查看评价 | 管理员模拟围栏 |
| :---: | :---: | :---: |
| ![待签到与递补记录](docs/screenshots/mobile-student.jpg) | ![建筑导览出勤与评价](docs/screenshots/mobile-feedback.jpg) | ![模拟学生位置与围栏边界](docs/screenshots/mobile-fence.jpg) |

上图为 Chrome 手机宽度截图。预览允许切换视角和调整模拟参数，禁止业务写入和导出名单。要亲手完成发布、审核、报名、签到和评价，请按[本地操作指南](docs/local-guide.md)启动完整版。Android 手机实地签到结果见 [HTTPS 直连记录](docs/experiments/phone-https.md)。

## 实验验证

### 距离场地中心 60 米，为什么有时需要重新定位？

围栏半径设为 **100 米**。在模拟器里保持距离 60 米，将定位精度从 20.3 米调到 67.3 米。前一次的估计最远距离为 80.3 米，仍在围栏内。后一次为 127.3 米，范围跨过了边界，系统会提示重新定位。这里只判断围栏条件，真实签到还要核对时间、报名资格和签到码。

![围栏模拟器中的定位范围跨过边界，系统提示重新定位](docs/screenshots/fence.jpg)

| 验证问题 | 实验结果 | 可复核材料 |
| --- | --- | --- |
| 只比较距离会怎样？ | 11 个固定用例中，原规则符合预期 5 个。加入精度范围与边界重试后，11 个都符合预期。 | [用例对照](docs/experiments/v0.7.0/geofence.csv) · [服务端判定](src/main/java/edu/campus/activity/model/Geofence.java) |
| 同时抢最后几个名额会超额吗？ | 50 个会话抢 20 席，三轮均为 20 人成功、30 人满额。单账号并发提交 50 次，仅成功 1 次。数据库人数和学生集合均与响应一致。 | [报名结果](docs/experiments/v0.7.0/summary.csv) |
| 并发响应慢在哪里？ | 500 个会话下，调整连接复用与写入配置后，三轮 P95 的中位数由 1,775.530 ms 降至 203.461 ms。 | [改动说明](docs/v0.5.0-verification.md) · [优化前](docs/experiments/v0.5.0/before.csv) · [优化后](docs/experiments/v0.5.0/after.csv) |
| 越权、过期和重复签到会写入吗？ | 包括正常签到在内的 9 个用例均符合预期，同时核对 HTTP 响应和数据库前后状态。 | [响应](docs/experiments/v0.7.0/permissions.csv) · [数据库状态](docs/experiments/v0.7.0/state.csv) |

并发结果来自本机的分档实验，500 是已测试的最高档位。云服务器容量需另行测量。实验中心读取随 WAR 打包的历史数据，访问页面不会发起压测。[复跑实验](docs/local-guide.md#复跑实验)

## 项目结构

后端入口位于 [src/main/java/edu/campus/activity](src/main/java/edu/campus/activity)。浏览器提交表单，Servlet 检查会话、角色和请求参数，业务服务处理规则，数据访问层管理 SQL 与事务，视图层渲染 HTML。

| 目录 | 职责与阅读入口 |
| --- | --- |
| [controller](src/main/java/edu/campus/activity/controller) | [ActivityServlet](src/main/java/edu/campus/activity/controller/ActivityServlet.java) 分发 GET、POST，处理权限和 CSRF 校验。 |
| [model](src/main/java/edu/campus/activity/model) | 活动、报名、候补与签到状态，围栏算法和统计结果对象。 |
| [service](src/main/java/edu/campus/activity/service) | [CampusService](src/main/java/edu/campus/activity/service/CampusService.java) 协调流程，[EnrollmentService](src/main/java/edu/campus/activity/service/EnrollmentService.java) 处理报名与递补，另有统计和实验查询服务。 |
| [repository](src/main/java/edu/campus/activity/repository) | [CampusStore](src/main/java/edu/campus/activity/repository/CampusStore.java) 管理 H2 连接池与事务，[EnrollmentRepository](src/main/java/edu/campus/activity/repository/EnrollmentRepository.java) 负责行锁、冲突查询与报名写入。 |
| [view](src/main/java/edu/campus/activity/view) | 生成活动页、统计图和实验页面，完整版支持导出 Excel 名单。 |
| [security](src/main/java/edu/campus/activity/security) | 密码散列、随机令牌和登录限频。 |
| [src/main/webapp](src/main/webapp) | [路由配置](src/main/webapp/WEB-INF/web.xml)、CSS、JavaScript、校园照片和海报。[图标许可](src/main/webapp/assets/LUCIDE-LICENSE.txt) |
| [src/main/resources/db](src/main/resources/db) | [建表与约束](src/main/resources/db/schema.sql)、图文活动样例。 |
| [scripts](scripts) · [tests](tests) | 构建、启动、分层检查、HTTP 回归、并发和围栏测试。 |
| [docs](docs) · [deploy](deploy) | 截图、验收记录、实验归档和单机部署模板。 |

**跟读一次报名**　`POST /app/register` 进入 `ActivityServlet.dispatchPost`，再由 `CampusService.changeEnrollment` 开启报名事务。`EnrollmentService.change` 通过数据访问层锁定活动和学生记录，检查名额、重复报名与时段冲突。提交成功后浏览器通过 HTTP 303 转到「我的报名」。[代码阅读路线](docs/v0.7.0-verification.md)

## 快速启动

准备 **JDK 17**、**PowerShell 7.4+** 和已解压的 [Tomcat 10.1](https://tomcat.apache.org/download-10.cgi)。在仓库根目录打开 PowerShell，输入包含 `bin`、`conf`、`lib` 的 Tomcat 目录。首次运行会按下面的命令下载 [H2 2.4.240](https://github.com/h2database/h2database/releases/tag/version-2.4.240)，打包脚本会核对 SHA-256。

```powershell
java -version
javac -version
pwsh -v
$tomcat = Read-Host 'Tomcat 10.1 解压目录'
$driver = 'target/dependencies/h2-2.4.240.jar'
if (!(Test-Path -LiteralPath $driver)) {
    New-Item -ItemType Directory -Force target/dependencies | Out-Null
    Invoke-WebRequest 'https://repo.maven.apache.org/maven2/com/h2database/h2/2.4.240/h2-2.4.240.jar' -OutFile $driver
}
$env:CAMPUS_MODE = 'preview'
try {
    pwsh -NoProfile -File scripts/Start-Local.ps1 -TomcatHome $tomcat
} finally {
    Remove-Item Env:CAMPUS_MODE -ErrorAction SilentlyContinue
}
```

保持终端打开，访问[本机首页](http://127.0.0.1:18081/campus-activity-system/)，看到「只读预览」即可切换角色。按 Ctrl+C 停止。端口被占用时给启动脚本加 `-Port 18082`，同时修改访问地址。

| 运行方式 | 数据与权限 |
| --- | --- |
| `CAMPUS_MODE=preview` | 独立 H2 内存库，启动时生成模拟数据，适合只读展示。 |
| `CAMPUS_MODE=local` 或未设置 | H2 文件库，使用本机设置的密码进行三角色操作。仅用于受控环境，详见[本地指南](docs/local-guide.md)。 |

打包产物为 `target/campus-activity-system.war`。停止本机服务后，在同一终端执行完整回归。脚本会创建隔离测试库，自动启动和关闭测试服务。

```powershell
pwsh -NoProfile -File scripts/Test-Release.ps1 -TomcatHome $tomcat
```

## 版本与交付

[版本路线](docs/project-plan.md) · [单服务器部署与验收](docs/deployment.md) · [实验计划](docs/validation-plan.md)

| 版本 | 主要变化 |
| --- | --- |
| [v0.1.0](docs/v0.1.0-verification.md) → [v0.2.0](docs/v0.2.0-verification.md) → [v0.3.0](docs/v0.3.0-verification.md) | 从应用骨架到活动审核、报名、限时签到。 |
| [实验基线](docs/experiments/baseline.md) → [v0.4.0](docs/v0.4.0-verification.md) → [v0.5.0](docs/v0.5.0-verification.md) | 围栏验证、并发实验、候补递补与时间冲突。 |
| [v0.6.0](docs/v0.6.0-verification.md) → [v0.7.0](docs/v0.7.0-verification.md) | 个人日历、管理统计、MVC 分层与实验验证中心。 |
| [v1.0.0](docs/v1.0.0-verification.md) | 三角色只读预览、独立模拟数据、登录限频、单机 HTTPS 部署与公网验收。 |
