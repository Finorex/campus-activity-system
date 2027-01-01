# 单服务器部署 · 集趣校园只读预览

[返回项目首页](../README.md) · [本地完整版](local-guide.md) · [配置文件](../deploy)

这套示例面向一台独立的 Linux 主机和一个稳定的公网 IPv4 地址。浏览器访问 HTTPS，Nginx 把应用请求转给同机 Tomcat。应用以 `CAMPUS_MODE=preview` 启动，使用独立的 H2 内存库。只需上传 WAR 和部署模板。

**验证范围**　课程站已在 Ubuntu 24.04 上验证 systemd、Nginx、IP 证书签发、模拟续期及三角色访问。见 [v1.0.0 验收记录](v1.0.0-verification.md)。以下为通用部署步骤。实际站点的 Certbot 在独立 Python 环境中，由 `jiqu-renew.timer` 每 6 小时检查一次，另为六张校园照片配置了 WebP 副本和一天缓存。默认模板直接使用 WAR 里的原图。

```text
浏览器 ── HTTPS 443 ── Nginx ── HTTP 127.0.0.1:18081 ── Tomcat 10.1 ── H2 内存库
证书验证 ── HTTP 80 ── Nginx ── /var/www/jiqu-acme/.well-known/acme-challenge/
```

## 1. 准备文件

在开发机仓库根目录执行。首次操作先按 [快速启动](../README.md#快速启动) 准备 H2 驱动。使用独立的完整回归确认发布候选包。

```powershell
$tomcat = Read-Host 'Tomcat 10.1 解压目录'
pwsh -NoProfile -File scripts/Test-Release.ps1 -TomcatHome $tomcat
if ($LASTEXITCODE -ne 0) { throw '回归未通过' }
pwsh -NoProfile -File scripts/Build.ps1 -TomcatHome $tomcat
if ($LASTEXITCODE -ne 0) { throw '打包未通过' }
Get-FileHash -Algorithm SHA256 target/campus-activity-system.war
```

在服务器用户的主目录建立 `jiqu-release` 文件夹。使用已验证主机身份的 SFTP 连接上传以下两项，保持原名称和目录层级。无需上传 Git 历史、本地数据库、密码、私钥或整个 target 目录。

```text
~/jiqu-release/
├── campus-activity-system.war
└── deploy/
    ├── server.xml
    ├── jiqu.service
    ├── nginx-http.conf.template
    └── nginx-https.conf.template
```

## 2. 检查主机

下文使用 Bash、systemd 和 Debian/Ubuntu 风格的路径。适用于新建的专用实例。若主机上已有站点或同名服务，先核对端口、配置和目录归属，不要覆盖已有服务。

- 购买前向厂商核实所选地域的公网访问条件、80/443 端口和 IP 地址直接建站的限制。确认 IP 在展示期间保持固定。云安全组和主机防火墙只向访客开放 TCP 80、443，SSH 仅允许管理来源。保持 18081 仅在回环地址可用。
- 准备 Java 17、[Tomcat 10.1 官方发行包](https://tomcat.apache.org/download-10.cgi)、Nginx 1.19.3+、curl、envsubst 和 [Certbot](https://certbot.eff.org/) 5.4+。选用有安全更新的版本。核对 Tomcat 下载页校验值后，将发行包解压到 `/opt/tomcat`，确保目录下直接包含 `bin`、`conf` 和 `lib`。
- Nginx 的 `http` 块需要包含 `/etc/nginx/conf.d/*.conf`。示例假设公网直接到达此 Nginx，前面没有其他代理。确认没有相同的 `server_name` 或冲突的监听配置。

以下命令在服务器执行，后续步骤都在同一个 Bash 终端进行。核对 WAR 哈希与开发机一致，再继续。

```bash
cd "$HOME/jiqu-release"
sha256sum campus-activity-system.war
java -version
test -x /opt/tomcat/bin/catalina.sh && /opt/tomcat/bin/version.sh
nginx -v
certbot --version
command -v envsubst curl
sudo ss -lnt
read -rp '本机公网 IPv4 地址：' PUBLIC_IP
export PUBLIC_IP
```

## 3. 运行独立的 Tomcat 实例

首次部署创建无登录权限的服务用户。按 [Tomcat 运行权限建议](https://tomcat.apache.org/tomcat-10.1-doc/security-howto.html) 将应用包与配置设为只读，仅让服务写入日志、临时目录和工作目录。示例使用独立的 `CATALINA_BASE`，不会部署发行包自带的管理应用。

```bash
sudo useradd --system --user-group --home-dir /srv/jiqu --shell /usr/sbin/nologin jiqu
sudo install -d -o root -g jiqu -m 0750 /srv/jiqu /srv/jiqu/{conf,webapps}
sudo install -d -o jiqu -g jiqu -m 0750 /srv/jiqu/{logs,temp,work}
sudo cp -R /opt/tomcat/conf/. /srv/jiqu/conf/
sudo install -d -m 0750 /srv/jiqu/conf/Catalina/localhost
sudo install -m 0640 deploy/server.xml /srv/jiqu/conf/server.xml
sudo chown -R root:jiqu /srv/jiqu/conf
sudo chmod -R u=rwX,g=rX,o= /srv/jiqu/conf
sudo install -o root -g jiqu -m 0640 campus-activity-system.war /srv/jiqu/webapps/
sudo install -m 0644 deploy/jiqu.service /etc/systemd/system/jiqu.service
sudo systemd-analyze verify /etc/systemd/system/jiqu.service
sudo systemctl daemon-reload
sudo systemctl enable --now jiqu.service
sudo systemctl status jiqu.service --no-pager
```

[服务配置](../deploy/jiqu.service)显式选择预览模式并排除本地演示密码。缺失该模式时，应用默认走本地完整版。先检查页面，再配置外网入口。等待启动完成后执行以下命令。

```bash
app=http://127.0.0.1:18081/campus-activity-system
sudo ss -lnt | grep ':18081'
curl -fsS "$app/health"
curl -fsS "$app/" | grep -o '只读预览'
curl -fsS "$app/app/login" | grep -o '选择一个视角'
curl -sS -o /dev/null -w '%{http_code}\n' -X POST "$app/app/register"
```

应看到监听地址 `127.0.0.1:18081`（Linux 也可能显示 `[::ffff:127.0.0.1]:18081`）、健康状态 `ok`、两段页面标记和状态码 `403`。若监听所有地址或应用显示密码登录，立即停止发布，检查服务环境和 WAR。只检查 `/health` 无法发现业务 Servlet 初始化失败。

[HTTP 连接器](https://tomcat.apache.org/tomcat-10.1-doc/config/http.html)设置了 `scheme="https"`、`secure="true"`、`proxyPort="443"`，仅适合由同机 Nginx 终止 TLS 的场景。访客应从 HTTPS 入口操作。

## 4. 先验证 IP，再启用 HTTPS

先部署 [HTTP 模板](../deploy/nginx-http.conf.template)。只替换 `PUBLIC_IP`，保留 Nginx 自己的变量。80 端口为证书验证提供固定目录，其他请求会跳转到 HTTPS。此时 443 尚未配置。

```bash
sudo install -d -m 0755 /var/www/jiqu-acme/.well-known/acme-challenge
envsubst '${PUBLIC_IP}' < deploy/nginx-http.conf.template | sudo tee /etc/nginx/conf.d/jiqu-http.conf >/dev/null
sudo nginx -t && sudo systemctl enable --now nginx && sudo systemctl reload nginx
```

[Let’s Encrypt 的 IP 证书说明](https://letsencrypt.org/2026/03/11/shorter-certs-certbot/)要求使用短期证书配置。Certbot 的 IP 地址 webroot 验证需要 5.4 或更新版本。先试签，成功后再申请正式证书。首次运行按提示完成账户设置。

```bash
cert_args=(--webroot --webroot-path /var/www/jiqu-acme --preferred-profile shortlived
           --ip-address "$PUBLIC_IP" --cert-name jiqu-preview)
sudo certbot certonly --dry-run "${cert_args[@]}" && sudo certbot certonly "${cert_args[@]}"
sudo certbot certificates --cert-name jiqu-preview
```

核对证书包含当前公网 IP，证书链与私钥位于 `/etc/letsencrypt/live/jiqu-preview/`。然后启用 [HTTPS 模板](../deploy/nginx-https.conf.template)。模板保留应用路径，设置[代理 Cookie 属性](https://nginx.org/en/docs/http/ngx_http_proxy_module.html#proxy_cookie_flags)，并以[每地址限频](https://nginx.org/en/docs/http/ngx_http_limit_req_module.html)控制请求。多人共用出口地址时需要据实调整。入口只转发角色切换与退出两类 POST，应用内部仍自行验证会话、CSRF 和只读限制。

```bash
envsubst '${PUBLIC_IP}' < deploy/nginx-https.conf.template | sudo tee /etc/nginx/conf.d/jiqu-https.conf >/dev/null
sudo nginx -t && sudo systemctl reload nginx
```

### 验证续期

IP 证书有效期约六天。即使服务器只租一个月也需要自动续期。保留 HTTP 验证目录和 80 端口。确认安装方式提供有效的定时任务，并按 [Certbot 续期说明](https://eff-certbot.readthedocs.io/en/stable/using.html#renewing-certificates)设置成功续期后重载 Nginx 的钩子。

```bash
sudo install -d -m 0755 /etc/letsencrypt/renewal-hooks/deploy
printf '%s\n' '#!/bin/sh' 'nginx -t && systemctl reload nginx' | sudo tee /etc/letsencrypt/renewal-hooks/deploy/jiqu-reload >/dev/null
sudo chmod 0755 /etc/letsencrypt/renewal-hooks/deploy/jiqu-reload
systemctl list-timers --all | grep -Ei 'certbot|jiqu-renew'
sudo certbot renew --cert-name jiqu-preview --dry-run --run-deploy-hooks
```

若没有 timer，检查是否使用 cron 或其他调度方式。没有自动任务时先按安装方式配置并确认定时执行。试跑成功只能验证续期流程，首次实际续期后还应从外网核对浏览器显示的新到期时间。

## 5. 外网验收与交付

在能直连该公网地址的外部网络验证。重新打开终端时，先设置 `PUBLIC_IP`。不要跳过 TLS 校验。

```bash
site="https://$PUBLIC_IP"
curl -fsSL "$site/" | grep -o '只读预览'
curl -fsS "$site/campus-activity-system/app/login" | grep -o '选择一个视角'
curl -sS -o /dev/null -w '%{http_code}\n' -X POST "$site/campus-activity-system/app/register"
curl -sS -o /dev/null -w '%{http_code}\n' "$site/campus-activity-system/app/export"
```

- [ ] 用手机移动数据打开 `https://公网IPv4/`，证书受信任，首页和照片正常加载。两条受限请求都应返回 403。
- [ ] 按 [三角色体验](../README.md#三角色体验)逐项核对。切换角色后不会回到密码登录页，模拟器能返回结果。
- [ ] 另开无痕窗口，确认未继承角色。退出后不能直接打开管理员实验页。
- [ ] 核对安全组、服务开机启动和证书续期计划。检查服务与证书到期日是否覆盖整个查阅期。
- [ ] 确认站点可用后，将实际 HTTPS 链接写入 README。仓库公开前另行检查提交历史、作者信息和图片使用权限。用未登录窗口确认仓库与网站均可读。

## 更新、回滚与排查

更新前把当前已验收的 WAR 和配置备份到 Web 目录以外，记录 SHA-256。上传新包后核对哈希，执行以下步骤。禁止自动部署的实例要重启才会加载新包，预览快照会重新生成。

```bash
sudo install -o root -g jiqu -m 0640 campus-activity-system.war /srv/jiqu/webapps/campus-activity-system.war.next
sudo mv /srv/jiqu/webapps/campus-activity-system.war.next /srv/jiqu/webapps/campus-activity-system.war
sudo systemctl restart jiqu.service
```

复验第 3、5 节。若失败，恢复上一份通过验收且支持只读预览的 WAR 和对应配置，再重启。早期未提供只读模式的版本不宜直接对外开放。

| 现象 | 优先检查 |
| --- | --- |
| 502 或启动失败 | `sudo journalctl -u jiqu.service -n 60 --no-pager`，确认 Java、目录权限、WAR 名称和监听端口。 |
| 首页正常，切换角色失败 | 检查浏览器是否使用 HTTPS、Cookie 是否保留、代理是否保留应用路径，确认业务页面为预览模式。 |
| 签发失败或出现证书警告 | 检查 IP、80 端口、ACME 路径、证书链及到期时间。停止对外分享，修复后复验。 |
| Nginx 配置测试失败 | 检查模板替换结果、证书路径和 `http` 上下文。保留上一份能通过 `nginx -t` 的配置。 |
| 访问返回 429 | 等待流量回落，核对是否多人共用同一出口 IP。不要把并发实验指向公开站点。 |

展示结束后，确认课程查阅期已结束再下线。检查云主机、独立公网地址、流量和自动续费设置，撤下失效的预览链接。
