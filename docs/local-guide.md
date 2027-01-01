# 本地完整版与实验复现

[项目首页](../README.md) · [启动只读预览](../README.md#快速启动) · [单服务器部署](deployment.md)

要实际提交活动、抢名额或签到，请使用本地完整版。预览模式只展示这些操作的结果。以下命令在仓库根目录的 PowerShell 7.4+ 终端执行，先按 [快速启动](../README.md#快速启动) 准备 JDK 17、Tomcat 10.1 和 H2 驱动。若预览占用 18081，先按 Ctrl+C 停止。

## 初始化本地账号

```powershell
$tomcat = Read-Host 'Tomcat 10.1 解压目录'
$env:CAMPUS_MODE = 'local'
$env:CAMPUS_DEMO_PASSWORD = Read-Host '设置本地演示密码（12 至 128 个字符）' -MaskInput
try {
    pwsh -NoProfile -File scripts/Start-Local.ps1 -TomcatHome $tomcat
} finally {
    Remove-Item Env:CAMPUS_DEMO_PASSWORD, Env:CAMPUS_MODE -ErrorAction SilentlyContinue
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
3. 另建一组同样时段的新活动做对照，先取消上一组报名。学生一报满新甲场，学生二候补新甲场后先报名乙场，学生一再取消甲场。这次学生二保留乙场，甲场提示递补时冲突。相邻的两场活动允许报名，报名窗口重叠也不影响结果。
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

先通过[安卓回环转发](experiments/phone-checkin.md)完成定位签到，随后用 [手机 Chrome 直连完整 HTTPS 应用](experiments/phone-https.md)验证了同一业务流程，名单和数据库均为 1/1。两次手机实测对应围栏版 `v0.4.0`。

独立的[手机定位试验](v0.3.0-verification.md#手机实测步骤)仅检查定位能力。真实签到需打开运行这份 WAR 的应用。电脑本机可先用回环地址演示。手机直接通过局域网访问时需使用可达的 HTTPS 服务，例如在同一可信局域网按下列方式启动。请提前准备手机信任且与所用地址匹配的 PEM 证书和私钥，文件保存在仓库和 Web 目录之外。此方式会向该网络开放完整应用，请用独立演示数据，演示后按 Ctrl+C 停止。

```powershell
$env:CAMPUS_MODE = 'local'
$address = Read-Host '电脑的局域网 IPv4 地址'
$cert = Read-Host '证书文件路径'
$key = Read-Host '私钥文件路径'
$env:CAMPUS_DEMO_PASSWORD = Read-Host '设置演示密码' -MaskInput
try {
    pwsh -NoProfile -File scripts/Start-Local.ps1 -TomcatHome $tomcat `
        -DataDirectory "target/phone-$([guid]::NewGuid())" -BindAddress $address -Port 18443 -CertificateFile $cert -CertificateKeyFile $key
} finally {
    Remove-Item Env:CAMPUS_DEMO_PASSWORD, Env:CAMPUS_MODE -ErrorAction SilentlyContinue
}
```

手机和电脑访问同一应用地址。若证书签发给域名，使用指向该电脑的对应域名。出现证书警告时请先检查地址和信任链。不要把登录信息或学生位置提交到公共测试站点。

## 构建与测试

以下命令共用上文的 `$tomcat` 路径。新开终端时先执行 `$tomcat = Read-Host 'Tomcat 10.1 解压目录'`。完整回归包含只读预览检查。也可以单独执行 `pwsh -NoProfile -File tests/Test-Preview.ps1 -TomcatHome $tomcat`。该脚本启动独立测试实例，验证三种视角、会话隔离、禁止写入和导出、围栏模拟及数据目录保持为空。

本地完整版按账号和来源地址分别限制登录，60 秒内最多允许 5 次和 30 次失败或尚未完成的验证。成功验证会返还本次额度，超限返回 HTTP 429。计数仅保存在当前服务器进程。

服务运行后，在另一个终端从仓库根目录执行冒烟测试。

```powershell
pwsh -NoProfile -File scripts/Test-Smoke.ps1
```

如果使用了自定义端口，用 `-BaseUrl 'http://127.0.0.1:18082/campus-activity-system/'` 指定应用地址。只打包时运行 `pwsh -NoProfile -File scripts/Build.ps1 -TomcatHome $tomcat`，产物为 `target/campus-activity-system.war`。

也可以用独立测试库自动执行本轮验收。请确保 `java` 和 `javac` 都可用。脚本会启动并关闭测试服务，测试三角色流程、重启持久化、签到边界和并发重复提交，无需先启动演示实例。

```powershell
pwsh -NoProfile -File scripts/Test-Release.ps1 -TomcatHome $tomcat
```

## 复跑实验

以下命令会自动启动本机临时 Tomcat，使用独立 H2 数据和随机演示密码。按需选择一条命令。请串行运行，避免两个构建任务同时写入同一个 WAR。

```powershell
# 默认 50 个独立会话，含权限、电子围栏和数据库核对
pwsh -NoProfile -File scripts/Test-Baseline.ps1 -TomcatHome $tomcat

# 逐档增加到 500 个会话，耗时与资源占用更高
pwsh -NoProfile -File scripts/Test-Baseline.ps1 -TomcatHome $tomcat -MaxStudents 500
```

在控制台的 `Output` 目录中查看 `summary.csv`。核对成功人数、数据库计数和学生集合，再比较响应时间。P95 表示约 95% 的请求在该时长内完成。新版脚本复测当前代码，历史优化前后的原始数据见 [v0.5.0 记录](v0.5.0-verification.md)。更多用例见 [实验计划](validation-plan.md)、[初版基线](experiments/baseline.md) 与 [分档复测](experiments/integration.md)。

## 常见问题

| 现象 | 排查步骤 |
| --- | --- |
| 浏览器提示无法访问文件 | 保持运行窗口打开，从 HTTP 首页进入。直接双击静态 HTML 无法调用 Servlet。 |
| H2 驱动缺失或校验不符 | 按 [依赖准备](../README.md#快速启动) 重新获取指定版本，保留脚本中的校验。 |
| 登录失败或仍然显示只读预览 | 检查模式和端口，确认使用首次初始化该目录时设置的密码。若需重来，选新目录并保留旧库。 |
| 体验课已经结束 | 用新的 `-DataDirectory` 启动，或者自行发布活动。时间按北京时间计算。 |
| 健康检查通过，活动页却打不开 | 查看 Tomcat 日志和 `CAMPUS_MODE`。健康接口独立于业务 Servlet，需另查活动页。 |
