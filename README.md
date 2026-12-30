# 集趣校园 · 校园活动报名与签到管理系统

Web 应用开发课程项目。学生通过网站查找活动、报名与签到，活动组织者负责发布和现场管理，系统管理员负责审核与统计。应用和数据库按单服务器部署设计。

[v0.7.0 MVC 分层与实验验证中心](docs/v0.7.0-verification.md)提供报名、签到的代码阅读顺序与现场演示步骤。启动后使用管理员账号从左侧「实验验证中心」进入。电子围栏可在线调参，并发和权限页读取随包归档的报告。

[v0.6.0 验收与演示](docs/v0.6.0-verification.md)涵盖三图轮播、活动详情、个人活动日历和管理后台统计。六场图文活动只随新演示库初始化。已有演示库可继续使用，体验新样例请单独指定新的 `-DataDirectory`。

系统支持活动搜索、候补递补、个人时间冲突检查、签到后评价、Excel 名单导出和后台管理。组织者可配置电子围栏，学生到场后主动授权定位。未配置围栏的活动仍使用限时签到码。

答辩演示可从 [v0.5.0 验收记录](docs/v0.5.0-verification.md)进入，查看候补和冲突示例、数据库升级及优化前后的并发实测。围栏边界误判的修复过程见 [v0.4.0 验收记录](docs/v0.4.0-verification.md)。

## 在本地运行

准备 JDK 17（`java -version`）、PowerShell 7.4 或更新版本（`pwsh -v`）和已解压的 Apache Tomcat 10.1。数据库使用 H2 文件模式，由应用启动时初始化。先在仓库根目录下载一次 [H2 2.4.240 JDBC 驱动](https://github.com/h2database/h2database/releases/tag/version-2.4.240)。打包脚本会检查文件的 SHA-256。

```powershell
New-Item -ItemType Directory -Force target/dependencies | Out-Null
Invoke-WebRequest https://repo.maven.apache.org/maven2/com/h2database/h2/2.4.240/h2-2.4.240.jar -OutFile target/dependencies/h2-2.4.240.jar
```

如需一套演示账号，在启动前设置 `CAMPUS_DEMO_PASSWORD`（12–128 个字符，第一次初始化时生效），再将 Tomcat 路径替换为实际位置。

```powershell
$env:CAMPUS_DEMO_PASSWORD = Read-Host '设置本地演示密码' -MaskInput
try {
    pwsh -NoProfile -File scripts/Start-Local.ps1 -TomcatHome 'D:/tools/apache-tomcat-10.1.x'
} finally {
    Remove-Item Env:CAMPUS_DEMO_PASSWORD -ErrorAction SilentlyContinue
}
```

打开 [项目首页](http://127.0.0.1:18081/campus-activity-system/)、[活动大厅](http://127.0.0.1:18081/campus-activity-system/app/)或[健康检查](http://127.0.0.1:18081/campus-activity-system/health)。脚本会先构建 WAR，然后启动仅在本机监听的 Tomcat 实例，按 `Ctrl+C` 停止。端口被占用时加 `-Port 18082`。已有驱动可以通过 `-H2Jar` 指定文件。

| 角色 | 本地演示账号 | 操作入口 |
| --- | --- | --- |
| 活动组织者 | `demo-organizer`、`demo-organizer2` | 组织工作台，提交活动、生成签到码和查看本人的活动名单 |
| 系统管理员 | `demo-admin` | 审核工作台，通过或驳回活动 |
| 学生 | `demo-student`、`demo-student2` | 活动列表和我的报名，活动期间可输入签到码 |

五个演示账号创建时使用本地环境变量中的密码。升级旧库时自动补齐签到表和围栏表，设置演示密码后还会补充缺少的演示账号和签到样例，已有账号的密码保持不变。默认数据库文件位于 `target/tomcat-18081/data/`，端口变化时使用对应目录。如需固定存放位置或另建演示库，在启动脚本上加 `-DataDirectory <目录>`。

## 演示候补、冲突和评价

1. 用组织者提交两场明天的活动，报名均从今天开始。甲场 14:00–16:00，限 1 人。乙场 15:30–17:00，限 2 人。管理员通过审核后，学生可在活动列表按名称和分类筛选。选明天可以避开演示库里正在举办的体验课。
2. 学生一报名甲场，再报名乙场会收到时间冲突提示。学生二对甲场点“加入候补”，在“我的报名”查看排位。学生一取消甲场后，学生二刷新可看到“已报名 · 候补成功”。
3. 另做一次对照。学生二候补甲场后先报名乙场，学生一再取消甲场。这次学生二保留乙场，甲场提示递补时冲突。相邻的两场活动允许报名，报名窗口重叠也不影响结果。
4. 参加活动并签到后，等活动结束，在“我的报名 → 历史活动”选择 1–5 星并填写评价。组织者从“签到与报名名单”查看平均分、反馈和到场统计，导出有效报名名单及签到时间。
5. 管理员从“审核工作台”进入“全部活动”修改未开始且未驳回的活动标题和介绍，或进入“账号与分类”停用、启用账号及管理分类。停用分类不改变旧活动。报名记录在账号停用后保留。

## 现场演示签到

1. 在普通窗口用 `demo-organizer` 登录，在隐私窗口用 `demo-student` 登录，两个窗口分别保留会话。
2. 组织者打开“现场签到体验课 → 签到与报名名单”。确认人数为 0/1，点击“生成签到码”。六位数字最长有效 5 分钟，换码后旧码立即失效。
3. 学生在“我的报名”中输入签到码。如需演示拒绝情形，可先让组织者换码，提交旧码后再用新码重试。
4. 组织者点击“刷新到场统计”，确认已签到 1/1、到场率 100.0% 和签到时间。第二名学生未预报名，第二位组织者不能查看此名单。

体验课在首次创建第二位组织者时生成，约 3 小时后结束。重启会保留原始活动和签到记录。要重新演练，可在启动命令末尾加 `-DataDirectory "target/demo-$([guid]::NewGuid())"` 创建独立演示库。

演示时可以先用组织者提交一个活动，报名开始填当前时间之前，截止填当前时间之后且早于活动开始。然后用管理员通过，最后用学生报名和取消。把名额设为 1 并使用第二个学生账号，可演示满员和取消后释放名额。

## 演示电子围栏

“现场签到体验课”保留为普通签到示例。演示围栏需要新建活动。

1. 组织者在活动现场点击“用当前位置填入中心”，或输入浏览器坐标。纬度、经度、半径三项必须同时填写，半径取 1 至 2000 的整数，单位为米。自动填入时默认 100 米。若中心定位不准，先重新采样。清空三项可关闭围栏。
2. 将报名开始设为当前时间之前，报名截止和活动开始设为约 5 分钟后，结束设为 1 小时后。请在截止前完成管理员审核和学生报名。
3. 活动开始后，组织者到“签到与报名名单”生成签到码。学生刷新“我的报名”，输入六位码，点击“定位并签到”。拒绝授权或超时可再次尝试。提示边界重叠时，进入场地内重新定位。若签到码已过期，请组织者换码。
4. 刷新组织者名单核对到场人数。服务端仅保存场地围栏与签到记录，不向数据库写入学生的经纬度和精度。浏览器报告的位置可被人为修改，定位只作为辅助条件。

### 手机连接应用

先通过[安卓回环转发](docs/experiments/phone-checkin.md)完成定位签到，随后用 [手机 Chrome 直连完整 HTTPS 应用](docs/experiments/phone-https.md)验证了同一业务流程，名单和数据库均为 1/1。两次手机实测对应围栏版 `v0.4.0`。

独立的[手机定位试验](docs/v0.3.0-verification.md#手机实测步骤)仅检查定位能力。真实签到需打开运行这份 WAR 的应用。电脑本机可先用回环地址演示。手机直接通过局域网访问时需使用可达的 HTTPS 服务，例如在同一可信局域网按下列方式启动。请提前准备手机信任且与所用地址匹配的 PEM 证书和私钥，文件保存在仓库和 Web 目录之外。此方式会向该网络开放完整应用，请用独立演示数据，演示后按 Ctrl+C 停止。

```powershell
$address = Read-Host '电脑的局域网 IPv4 地址'
$cert = Read-Host '证书文件路径'
$key = Read-Host '私钥文件路径'
$env:CAMPUS_DEMO_PASSWORD = Read-Host '设置演示密码' -MaskInput
try {
    pwsh -NoProfile -File scripts/Start-Local.ps1 -TomcatHome 'D:/tools/apache-tomcat-10.1.x' `
        -BindAddress $address -Port 18443 -CertificateFile $cert -CertificateKeyFile $key
} finally {
    Remove-Item Env:CAMPUS_DEMO_PASSWORD -ErrorAction SilentlyContinue
}
```

手机和电脑访问同一应用地址。若证书签发给域名，使用指向该电脑的对应域名。出现证书警告时请先检查地址和信任链。不要把登录信息或学生位置提交到公共测试站点。

## 构建与测试

服务运行后，在另一个终端从仓库根目录执行冒烟测试。

```powershell
pwsh -NoProfile -File scripts/Test-Smoke.ps1
```

如果使用了自定义端口，用 `-BaseUrl 'http://127.0.0.1:18082/campus-activity-system/'` 指定应用地址。只打包时运行 `pwsh -NoProfile -File scripts/Build.ps1 -TomcatHome 'D:/tools/apache-tomcat-10.1.x'`，产物为 `target/campus-activity-system.war`。

也可以用独立测试库自动执行本轮验收。请确保 `java` 和 `javac` 都可用。脚本会启动并关闭测试服务，测试三角色流程、重启持久化、签到边界和并发重复提交，无需先启动演示实例。

```powershell
pwsh -NoProfile -File scripts/Test-Release.ps1 -TomcatHome 'D:/tools/apache-tomcat-10.1.x'
```

## 开发与验收

从 [实验基线报告](docs/experiments/baseline.md) 查看手机定位读数、围栏判定对照、并发报名和权限核对结果。在仓库根目录执行以下命令可生成一份新的实验数据。测试只在本机启动独立 Tomcat 和 H2，使用临时账号，不需要手机参与。

```powershell
pwsh -NoProfile -File scripts/Test-Baseline.ps1 -TomcatHome 'D:/tools/apache-tomcat-10.1.x'
```

- [项目范围与版本路线](docs/project-plan.md)列出三个角色、版本里程碑和功能调整流程。
- [围栏集成和分档并发报告](docs/experiments/integration.md)记录正式接口与数据库的实测结果。上述基线命令默认 50 人，可追加 `-MaxStudents 100`、`200`、`300`、`400` 或 `500` 逐档运行，每档三轮。
- [实验与验收计划](docs/validation-plan.md)列出电子围栏、报名并发与权限检查的用例，以及修复前后的取证要求。
- [v0.1.0 验证记录](docs/v0.1.0-verification.md)保留项目骨架的运行结果。
- [v0.2.0 验证记录](docs/v0.2.0-verification.md)记录三角色流程、报名限制和重启持久化的实测结果。
- [v0.3.0 验证记录](docs/v0.3.0-verification.md)记录签到权限、时间边界、并发提交、HTTPS 测试以及手机实测方法。
