# 校园活动报名与签到管理系统

Web 应用开发课程项目。学生通过网站查找活动、报名与签到，活动组织者负责发布和现场管理，系统管理员负责审核与统计。应用和数据库按单服务器部署设计。

`v0.3.0` 在发布、审核和报名流程上增加了限时签到码、学生签到、到场统计和独立的[手机定位试验](docs/v0.3.0-verification.md#手机实测步骤)。本版按报名资格、活动时间和签到码判断，电子围栏安排见[项目范围与版本路线](docs/project-plan.md)。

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

打开 [项目首页](http://127.0.0.1:18081/campus-activity-system/)、[活动列表](http://127.0.0.1:18081/campus-activity-system/app/)或[健康检查](http://127.0.0.1:18081/campus-activity-system/health)。脚本会先构建 WAR，然后启动仅在本机监听的 Tomcat 实例，按 `Ctrl+C` 停止。端口被占用时加 `-Port 18082`。已有驱动可以通过 `-H2Jar` 指定文件。

| 角色 | 本地演示账号 | 操作入口 |
| --- | --- | --- |
| 活动组织者 | `demo-organizer`、`demo-organizer2` | 组织工作台，提交活动、生成签到码和查看本人的活动名单 |
| 系统管理员 | `demo-admin` | 审核工作台，通过或驳回活动 |
| 学生 | `demo-student`、`demo-student2` | 活动列表和我的报名，活动期间可输入签到码 |

五个演示账号创建时使用本地环境变量中的密码。升级旧库时自动增加两张签到表，设置演示密码后还会补充缺少的演示账号和签到样例，已有账号的密码保持不变。默认数据库文件位于 `target/tomcat-18081/data/`，端口变化时使用对应目录。如需固定存放位置或另建演示库，在启动脚本上加 `-DataDirectory <目录>`。

## 现场演示签到

1. 在普通窗口用 `demo-organizer` 登录，在隐私窗口用 `demo-student` 登录，两个窗口分别保留会话。
2. 组织者打开“现场签到体验课 → 签到与报名名单”。确认人数为 0/1，点击“生成签到码”。六位数字最长有效 5 分钟，换码后旧码立即失效。
3. 学生在“我的报名”中输入签到码。如需演示拒绝情形，可先让组织者换码，提交旧码后再用新码重试。
4. 组织者点击“刷新到场统计”，确认已签到 1/1、到场率 100.0% 和签到时间。第二名学生未预报名，第二位组织者不能查看此名单。

体验课在首次创建第二位组织者时生成，约 3 小时后结束。重启会保留原始活动和签到记录。要重新演练，可在启动命令末尾加 `-DataDirectory "target/demo-$([guid]::NewGuid())"` 创建独立演示库。

演示时可以先用组织者提交一个活动，报名开始填当前时间之前，截止填当前时间之后且早于活动开始。然后用管理员通过，最后用学生报名和取消。把名额设为 1 并使用第二个学生账号，可演示满员和取消后释放名额。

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
- [实验与验收计划](docs/validation-plan.md)列出电子围栏、报名并发与权限检查的用例，以及修复前后的取证要求。
- [v0.1.0 验证记录](docs/v0.1.0-verification.md)保留项目骨架的运行结果。
- [v0.2.0 验证记录](docs/v0.2.0-verification.md)记录三角色流程、报名限制和重启持久化的实测结果。
- [v0.3.0 验证记录](docs/v0.3.0-verification.md)记录签到权限、时间边界、并发提交、HTTPS 测试以及手机实测方法。
