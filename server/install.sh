#!/usr/bin/env bash
# 一键安装 / 升级：sudo bash install.sh [域名]
# 不带域名：自动生成自签名证书，提供 HTTPS，App 里填证书指纹即可加密连接。
# 带域名：只监听本机，由 Caddy 提供正式 HTTPS 证书。
# 升级时会保留 .env、data/、cert/ 和 config/parser.json。
set -euo pipefail

[ "$(id -u)" = 0 ] || { echo "请用 root 运行：sudo bash install.sh"; exit 1; }
DIR=/opt/autoledger
SRC="$(cd "$(dirname "$0")" && pwd)"
DOMAIN="${1:-}"
TLS=""

# 1. Node 18+
need_node=1
if command -v node >/dev/null 2>&1; then
  [ "$(node -p 'process.versions.node.split(".")[0]')" -ge 18 ] && need_node=0
fi
if [ "$need_node" = 1 ]; then
  if command -v apt-get >/dev/null 2>&1; then
    curl -fsSL https://deb.nodesource.com/setup_20.x | bash -
    apt-get install -y nodejs
  else
    echo "未找到 Node 18+，且不是 apt 系统，请先手动安装 Node 18 或更高版本。"; exit 1
  fi
fi

# 2. 复制文件（保留已有的配置和数据）
mkdir -p "$DIR/data" "$DIR/config"
if [ "$SRC" != "$DIR" ]; then
  cp "$SRC"/server.js "$SRC"/test.js "$SRC"/package.json "$SRC"/README.md "$SRC"/.env.example "$DIR"/
  [ -f "$DIR/config/parser.json" ] || cp "$SRC/config/parser.json" "$DIR/config/parser.json"
fi
cd "$DIR"

# 3. 先自测，失败就不继续
node test.js | tail -1
[ "${PIPESTATUS[0]}" = 0 ] || { echo "自测失败，已停止安装。"; exit 1; }

# 4. 首次安装生成配置
if [ ! -f .env ]; then
  cp .env.example .env
  if [ -z "$DOMAIN" ]; then
    sed -i 's/^HOST=.*/HOST=0.0.0.0/; s/^TRUST_PROXY=.*/TRUST_PROXY=0/' .env
  fi
fi

# 5. 无域名：生成自签名证书（10 年有效），并写入配置
if [ -z "$DOMAIN" ]; then
  if ! command -v openssl >/dev/null 2>&1; then
    command -v apt-get >/dev/null 2>&1 && apt-get install -y openssl
  fi
  if command -v openssl >/dev/null 2>&1; then
    mkdir -p "$DIR/cert"
    [ -f "$DIR/cert/key.pem" ] || openssl req -x509 -newkey rsa:2048 -nodes -days 3650 \
      -subj "/CN=autoledger" -keyout "$DIR/cert/key.pem" -out "$DIR/cert/cert.pem" >/dev/null 2>&1
    chmod 600 "$DIR/cert/key.pem"
    grep -q '^HTTPS_KEY=' .env || printf '\nHTTPS_KEY=%s/cert/key.pem\nHTTPS_CERT=%s/cert/cert.pem\n' "$DIR" "$DIR" >> .env
    TLS=1
  else
    echo "没有 openssl，将以明文 http 运行，仅适合测试。"
  fi
fi

# 6. 低权限用户 + systemd
id autoledger >/dev/null 2>&1 || useradd -r -s /usr/sbin/nologin autoledger
chown -R autoledger "$DIR"
cat > /etc/systemd/system/autoledger.service <<UNIT
[Unit]
Description=AutoLedger server
After=network.target

[Service]
User=autoledger
WorkingDirectory=$DIR
EnvironmentFile=$DIR/.env
ExecStart=$(command -v node) server.js
Restart=always
NoNewPrivileges=true
ProtectSystem=strict
ReadWritePaths=$DIR/data

[Install]
WantedBy=multi-user.target
UNIT
systemctl daemon-reload
systemctl enable autoledger >/dev/null 2>&1
systemctl restart autoledger
sleep 1

PORT=$(grep -E '^PORT=' .env | cut -d= -f2); PORT=${PORT:-8787}
SCHEME=http; [ -n "$TLS" ] && SCHEME=https
if curl -fsSk "$SCHEME://127.0.0.1:$PORT/health"; then
  echo; echo "服务已启动（内部端口 $PORT，$SCHEME）。"
else
  echo "服务没有起来，查看日志：journalctl -u autoledger -n 50"; exit 1
fi

# 7. 下一步提示
echo
if [ -n "$DOMAIN" ]; then
  echo "下一步（HTTPS）：把域名 $DOMAIN 解析到本机，安装 Caddy 后在 /etc/caddy/Caddyfile 写入："
  echo "  $DOMAIN {"
  echo "      reverse_proxy 127.0.0.1:$PORT"
  echo "  }"
  echo "然后 systemctl reload caddy。App 里填 https://$DOMAIN，指纹留空。"
elif [ -n "$TLS" ]; then
  FP=$(openssl x509 -in "$DIR/cert/cert.pem" -noout -fingerprint -sha256 | cut -d= -f2)
  echo "================ App 里要填的两项 ================"
  echo "服务器地址：https://你的公网IP:对应的公网端口"
  echo "证书指纹  ：$FP"
  echo "=================================================="
  echo "注意：服务器地址里的端口是公网映射端口，不是上面的内部端口 $PORT。"
else
  echo "App 里填 http://你的公网IP:公网端口（明文，仅测试）"
fi
echo "AI 点评：编辑 $DIR/.env 填入 AI_BASE_URL / AI_API_KEY / AI_MODEL 后执行 systemctl restart autoledger"
