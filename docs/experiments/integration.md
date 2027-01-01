# 电子围栏集成与分档并发实测

2026 年 12 月 26 日，基于实验基线 `82366cf` 的本地开发版。环境为 Windows、JDK 17、Tomcat 10.1.61、H2 2.4.240、PowerShell 7。客户端与服务端运行在同一台电脑，使用回环地址。此处采用最后一次完整六档运行的数据，未混入前面探索性测试的轮次。

**结论**　真实签到接口的 11 个固定场景全部符合预期。单场 20 个名额的报名测试，500 名学生并发时三轮都没有超额、错人或超时。若另设“三轮 P95 均不超过 1 秒”的体验目标，400 人是本次达到该目标的最高测试档，500 人没有达到。系统的故障上限尚未测出。

## 一、从边界误判到真实接口复测

[基线实验](baseline.md)发现只看距离时，11 个场景中有 6 个本应重试的场景被直接放行或拒绝。本轮让相同输入经过真实 HTTP 请求、会话验证、Servlet 和 H2。浏览器坐标来自合成测试数据，精度包含[手机实测读数](phone.md)。

- 组织者可在创建活动时选择场地中心和半径。活动和围栏一起保存，未设置围栏的活动沿用原有规则。
- 学生主动定位后提交签到码与位置。服务器核对身份、活动时间、报名状态及有效码，从数据库读取活动围栏。客户端不能通过修改表单中的半径或开关改变服务器规则。
- [Geofence.java](https://github.com/Finorex/campus-activity-system/blob/v0.4.0/src/main/java/edu/campus/activity/Geofence.java) 用 Haversine 公式计算距离 d。设报告精度为 a，半径为 r。若 d + a 小于 r，允许继续签到。若 d − a 大于 r，拒绝签到。其余情况提示重新定位。边界容差为 1 毫米。缺少位置、越界坐标、非有限数或非正精度无法通过。
- [CampusStore.java](https://github.com/Finorex/campus-activity-system/blob/v0.4.0/src/main/java/edu/campus/activity/CampusStore.java) 在活动行锁和签到事务内判定。学生坐标和精度不写入数据库。浏览器位置属于客户端输入，无法单独证明本人在场。

| 正式接口场景 | 数量 | 预期及实测 | 数据库核对 |
| --- | ---: | --- | --- |
| 位于中心或明确在范围内 | 2 | 签到成功，跟随跳转后 HTTP 200 | 各新增 1 条 |
| 精度范围触碰或跨越边界 | 6 | HTTP 409，提示重新定位 | 均为 0 条 |
| 明确在范围外 | 1 | HTTP 403 | 0 条 |
| 未提交位置或精度无效 | 2 | HTTP 400 | 均为 0 条 |

**同一活动重试**　活动 412 的半径为 100 米。模拟距离 60 米、精度 67.3 米时，估算范围可到 127.3 米，系统提示重试。随后提交非有限或超范围的纬度也被拒绝，名单仍是 0/1。保持坐标和签到码不变，只将精度改为 20.3 米，签到成功。再次提交返回 409，名单与数据库均为 1 条。另用固定时钟验证自定义非零中心和 135 米半径，从发布、审核、报名到重试成功均通过。

核对 [11 个输入](integration/geofence.csv)、[HTTP 结果](integration/fence-http.csv)、[权限结果](integration/permissions.csv)、[数据库前后状态](integration/state.csv)与[回归输出](integration/release.txt)。9 个原有权限场景全部通过。独立 Chrome [浏览器测试](../../tests/GeofenceBrowser.html)用模拟位置验证表单取值、拒绝、超时、恢复和防重复提交。本机临时证书测试中，HTTPS 登录页、围栏脚本与健康接口均通过证书校验并返回 200。[手机真实签到](phone-checkin.md)通过回环端口转发完成，组织者端显示 1/1。后续已完成[真机 HTTPS 直连](phone-https.md)，操作见[本地指南](../local-guide.md#演示电子围栏)。

## 二、多少人同时报名时开始变慢

![19 轮测试中 18 轮不同账号并发的 P95 对照](integration/p95.svg)

每档使用已登录的不同学生账号，分别抢报三场独立空活动，每场 20 个名额。每位学生发送一个请求，全部工作线程就绪后统一放行。每轮最后一个线程开始调用客户端的时间距放行不超过 7.564 毫秒。该时间衡量客户端起跑差异，无法反映服务端收到所有请求的精确间隔。

| 并发学生数 | 每轮成功 / 满员 | 第 1 轮 P95 | 第 2 轮 P95 | 第 3 轮 P95 | 三轮均在 1 秒内 |
| ---: | ---: | ---: | ---: | ---: | --- |
| 50 | 20 / 30 | 502.252 | 207.035 | 198.608 | 是 |
| 100 | 20 / 80 | 289.358 | 298.210 | 317.482 | 是 |
| 200 | 20 / 180 | 485.888 | 511.728 | 534.382 | 是 |
| 300 | 20 / 280 | 664.783 | 721.881 | 688.589 | 是 |
| 400 | 20 / 380 | 864.583 | 873.840 | 909.532 | 是 |
| 500 | 20 / 480 | 1085.673 | 1059.365 | 1408.319 | 否 |

P95 单位为毫秒。每轮按请求耗时升序排列，取第 ⌈0.95 × 请求数⌉ 个值。计时从 HTTP 客户端发起报名到收到响应，包含成功及满员等业务结果，排除预登录、跟随跳转及页面渲染。1 秒为本次自选的观察线，脚本把该指标与数据完整性分列。

另外用同一学生并发提交 50 次，成功 1 次、重复 49 次。合计 4,700 个报名请求，成功 361 次，满员 4,290 次，重复 49 次，超时、服务器错误和其他异常均为 0。每轮比对 HTTP 成功账号与数据库有效报名集合，所有名单一致。见[分轮数据](integration/summary.csv)与[数据库名单](integration/seats.csv)。

**适用范围**　这次测量的是单活动瞬时争抢。登录、持续负载、多场活动和公网链路均未覆盖。服务端会串行处理同一活动的名额变更，客户端也会消耗本机资源。仅凭耗时无法把瓶颈归因到某个组件。答辩可说明 400 与 500 两档的差异，无需宣称已找到精确最大容量。

## 三、复跑

在仓库根目录运行。完整测试需按 [README](../../README.md) 准备 JDK、Tomcat、H2 和 PowerShell 7.4 或更新版本。默认只测 50 人，选择更大的档位会依次执行不超过该值的档位。500 人测试会占用较多本机资源。

```powershell
$tomcat = 'D:/tools/apache-tomcat-10.1.x'
pwsh -NoProfile -File scripts/Test-Baseline.ps1 -TomcatHome $tomcat -MaxStudents 500
pwsh -NoProfile -File scripts/Test-Release.ps1 -TomcatHome $tomcat
```

**现场快速复核**　[原始数据包](integration/raw.zip)包含 7 个 CSV。解压后对 4,700 条请求重新统计，无需启动 Tomcat。核对 `pass` 列了解报名结果及数据库是否符合预期，核对 `p95_within_1s` 列了解耗时目标是否达成。

```powershell
$folder = Join-Path 'target' ('replay-' + [guid]::NewGuid())
Expand-Archive docs/experiments/integration/raw.zip -DestinationPath $folder
pwsh -NoProfile -File scripts/Measure-Baseline.ps1 -Results $folder
Import-Csv "$folder/summary.csv" | Format-Table activity,accounts,success,full,p95_ms,p95_within_1s,pass
```

原始 `requests.csv` 的 SHA-256 为 `F90C6BDB1A4D702FB75BD9BCE900FF915D3E3AAA3F7C5BED953F85593DFFCBFD`。
