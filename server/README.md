# 自动记账服务器（已退役 · 归档）

> ⚠️ **v2.0 起服务端整体退役，本仓库仅作归档保留。**
>
> 退役原因：
> - 排行榜功能已从客户端移除
> - 服务器 AI 转发 → 改为 App 内直连用户自选的 OpenAI 兼容服务
> - 识别规则下发 → 改为 GitHub raw 链接在线更新
>
> 客户端 v2.0 不再依赖任何服务端功能，全部能力本地化 + 用户自选第三方服务。
> 若未来需要云同步 / 多设备 / 多人排行榜，再评估重启。

---

以下为 v1.x 时期的原文档，仅作归档参考：

---

提供三项服务：好友排行榜、AI 点评、识别规则下发。零依赖，Node 18 或更新版本即可。
不收账单明细，只收昵称、邀请码、汇总金额；用户令牌只存哈希。

## 部署到你的 VPS

以下以 Ubuntu / Debian 为例，路径用 `/opt/autoledger`。

```bash
# 1. 装 Node 18+（已有就跳过）
curl -fsSL https://deb.nodesource.com/setup_20.x | sudo bash - && sudo apt install -y nodejs

# 2. 上传并解压本目录到 /opt/autoledger，然后
cd /opt/autoledger
node test.js            # 应显示：全部 17 项通过
cp .env.example .env    # 按需修改，见下文

# 3. 用专门的低权限用户运行
mkdir -p /opt/autoledger/data
sudo useradd -r -s /usr/sbin/nologin autoledger
sudo chown -R autoledger /opt/autoledger
```

systemd 服务，保存为 `/etc/systemd/system/autoledger.service`：

```ini
[Unit]
Description=AutoLedger server
After=network.target

[Service]
User=autoledger
WorkingDirectory=/opt/autoledger
EnvironmentFile=/opt/autoledger/.env
ExecStart=/usr/bin/node server.js
Restart=always
NoNewPrivileges=true
ProtectSystem=strict
ReadWritePaths=/opt/autoledger/data

[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl daemon-reload && sudo systemctl enable --now autoledger
curl http://127.0.0.1:8787/health      # 返回 {"ok":true,...} 即成功
```

## 开启 HTTPS（强烈建议）

有域名的话，用 Caddy 自动申请证书，`/etc/caddy/Caddyfile`：

```
你的域名.com {
    reverse_proxy 127.0.0.1:8787
}
```

此时 `.env` 里保持 `HOST=127.0.0.1`、`TRUST_PROXY=1`。App 里填 `https://你的域名.com`。
国内服务器的域名需要备案；仅内测可以先用下面的临时办法。

没有域名时：直接运行 `sudo bash install.sh`，脚本会自动生成自签名证书并开启 HTTPS，最后打印出「证书指纹」。
App 的「我的」页里填 `https://公网IP:公网端口`，再把指纹粘贴到下面的输入框，App 就只信任这一张证书，中间人无法冒充。
证书 10 年有效，位于 `/opt/autoledger/cert/`；重装或升级不会换证书，指纹保持不变。若删除 cert 目录重新生成，指纹会变，App 里要重新填。

## AI 点评

在 `.env` 里填 `AI_BASE_URL`、`AI_API_KEY`、`AI_MODEL`，支持任何兼容 OpenAI 接口的服务（DeepSeek、通义千问等，示例在 `.env.example`）。
密钥只在服务器上，不会进 App。不填则 App 自动用本机规则分析。每个用户每天默认最多 20 次。

## 在线更新识别规则

微信或支付宝改了通知文案时，编辑 `config/parser.json`，把 `version` 加 1，保存即可（无需重启）。
App 每次启动会拉取新规则，用户不用更新安装包。注意：`skip` 里不要写单独的"红包"，否则支付宝带"领红包"促销语的支出通知会被误忽略。

## 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/health` | 健康检查 |
| GET | `/config/parser` | 识别规则 |
| POST | `/rank/join` | 加入或更新：`{code,nick,monthTotal,weekSpend,hide}`，头 `X-Token` |
| GET | `/rank/{code}?by=total\|spend&order=desc\|asc` | 榜单，头 `X-Token` |
| POST | `/ai/analyze` | 只接收数字汇总，返回 `{text}` |

## 备份

数据在 `data/db.json`，复制这个文件即可备份。
