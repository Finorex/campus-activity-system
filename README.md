# 校园活动报名与签到管理系统

Web 应用开发课程项目。学生通过网站查找活动、报名与签到，活动组织者负责发布和现场管理，系统管理员负责审核与统计。应用和数据库按单服务器部署设计。

`v0.1.0` 提供可运行的项目骨架、中文首页、健康检查及验收计划。业务功能的交付时间见[项目范围与版本路线](docs/project-plan.md)。

## 在本地运行

准备 JDK 17（`java -version`）、PowerShell 7（`pwsh -v`）和已解压的 Apache Tomcat 10.1。在仓库根目录运行以下命令，将 Tomcat 路径替换为实际目录。

```powershell
pwsh -NoProfile -File scripts/Start-Local.ps1 -TomcatHome 'D:/tools/apache-tomcat-10.1.x'
```

打开 [项目首页](http://127.0.0.1:18081/campus-activity-system/) 或 [健康检查](http://127.0.0.1:18081/campus-activity-system/health)。脚本会先构建 WAR，然后启动仅在本机监听的 Tomcat 实例，按 `Ctrl+C` 停止。端口被占用时可以加 `-Port 18082`。

服务运行后，在另一个终端从仓库根目录执行：

```powershell
pwsh -NoProfile -File scripts/Test-Smoke.ps1
```

如果使用了自定义端口，用 `-BaseUrl 'http://127.0.0.1:18082/campus-activity-system/'` 指定应用地址。只打包时运行 `pwsh -NoProfile -File scripts/Build.ps1 -TomcatHome 'D:/tools/apache-tomcat-10.1.x'`，产物为 `target/campus-activity-system.war`。

## 开发与验收

- [项目范围与版本路线](docs/project-plan.md)列出三个角色、版本里程碑和功能调整流程。
- [实验与验收计划](docs/validation-plan.md)列出电子围栏、报名并发与权限检查的用例，以及修复前后的取证要求。
- [v0.1.0 验证记录](docs/v0.1.0-verification.md)记录本轮实际验证结果。
