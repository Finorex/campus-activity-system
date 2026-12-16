# 校园活动报名与签到管理系统

Web 应用开发课程项目。学生通过网站查找活动、报名与签到，活动组织者负责发布和现场管理，系统管理员负责审核与统计。应用和数据库按单服务器部署设计。

`v0.2.0` 支持组织者提交活动、管理员审核、学生浏览与报名、报名取消与名单查看。签到和电子围栏的交付安排见[项目范围与版本路线](docs/project-plan.md)。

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
| 活动组织者 | `demo-organizer` | 组织工作台，提交活动、查看审核状态和报名名单 |
| 系统管理员 | `demo-admin` | 审核工作台，通过或驳回活动 |
| 学生 | `demo-student`、`demo-student2` | 活动列表和我的报名 |

四个演示账号的初始密码取自同一个本地环境变量。再次启动会保留原账号和活动。默认数据库文件位于 `target/tomcat-18081/data/`，端口变化时使用对应目录。如需固定存放位置或另建演示库，在启动脚本上加 `-DataDirectory <目录>`。

演示时可以先用组织者提交一个活动，报名开始填当前时间之前，截止填当前时间之后且早于活动开始。然后用管理员通过，最后用学生报名和取消。把名额设为 1 并使用第二个学生账号，可演示满员和取消后释放名额。

服务运行后，在另一个终端从仓库根目录执行：

```powershell
pwsh -NoProfile -File scripts/Test-Smoke.ps1
```

如果使用了自定义端口，用 `-BaseUrl 'http://127.0.0.1:18082/campus-activity-system/'` 指定应用地址。只打包时运行 `pwsh -NoProfile -File scripts/Build.ps1 -TomcatHome 'D:/tools/apache-tomcat-10.1.x'`，产物为 `target/campus-activity-system.war`。

也可以用独立测试库自动执行本轮验收，脚本会启动并关闭测试服务，可直接运行，无需先启动演示实例。

```powershell
pwsh -NoProfile -File scripts/Test-Release.ps1 -TomcatHome 'D:/tools/apache-tomcat-10.1.x'
```

## 开发与验收

- [项目范围与版本路线](docs/project-plan.md)列出三个角色、版本里程碑和功能调整流程。
- [实验与验收计划](docs/validation-plan.md)列出电子围栏、报名并发与权限检查的用例，以及修复前后的取证要求。
- [v0.1.0 验证记录](docs/v0.1.0-verification.md)保留项目骨架的运行结果。
- [v0.2.0 验证记录](docs/v0.2.0-verification.md)记录三角色流程、报名限制和重启持久化的实测结果。
