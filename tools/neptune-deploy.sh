#!/usr/bin/env bash
# neptune-deploy —— 原子发布/回滚助手（由 deploy 用户通过 sudo 调用）
#
# 用法：
#   sudo neptune-deploy <release_id>       # 应用 incoming/<release_id>/ 下的产物
#   sudo neptune-deploy --rollback         # 回滚到上一个可用于运行的 release
#   sudo neptune-deploy --status           # 查看当前 release 与服务状态
#
# 产物目录约定（本地脚本上传到这里）：
#   /opt/neptune/incoming/<release_id>/app.jar        （可选，后端）
#   /opt/neptune/incoming/<release_id>/panel.tar.gz   （可选，前端 dist）
set -euo pipefail

BASE=/opt/neptune
APP_LINK=$BASE/app/current.jar
PANEL_DIR=/var/www/panel
SVC=neptune-auth
HEALTH=http://127.0.0.1:8081/api/v1/client/pubkey   # 引导接口：不需要签名，签名开启后仍返回 200
KEEP=5

log() { echo "[$(date '+%H:%M:%S')] $*"; }

health_ok() {
  local code
  code=$(curl -s -o /dev/null -w '%{http_code}' -m 3 "$HEALTH" 2>/dev/null || true)
  [ "$code" = "200" ]
}

wait_health() {   # $1=秒数
  local i
  for ((i = 1; i <= ${1:-40}; i++)); do
    health_ok && return 0
    sleep 1
  done
  return 1
}

prune() {
  cd "$BASE/releases"
  ls -1dt */ 2>/dev/null | tail -n +$((KEEP + 1)) | xargs -r rm -rf
}

# ── --status ────────────────────────────────────────────────
if [ "${1:-}" = "--status" ]; then
  log "current → $(readlink -f "$APP_LINK" 2>/dev/null || echo '(缺失)')"
  log "service → $(systemctl is-active $SVC)"
  log "health  → $(curl -s -o /dev/null -w '%{http_code}' -m 3 "$HEALTH" || echo 000)"
  log "releases:"
  ls -1dt "$BASE/releases"/*/ 2>/dev/null | head -5 | sed 's#^#  - #'
  exit 0
fi

# ── --rollback ──────────────────────────────────────────────
if [ "${1:-}" = "--rollback" ]; then
  cur=$(readlink -f "$APP_LINK" 2>/dev/null || true)
  prev=$(ls -1dt "$BASE/releases"/*/ 2>/dev/null | while read -r d; do
    p="$d/app.jar"
    [ -f "$p" ] && [ "$(readlink -f "$p")" != "$cur" ] && echo "$p" && break
  done)
  if [ -z "$prev" ]; then log "没有可回滚的 release"; exit 1; fi
  ln -sfn "$prev" "$APP_LINK"
  log "回滚到 $prev"
  systemctl restart $SVC
  wait_health 40 && { log "回滚后健康检查通过"; exit 0; }
  log "回滚后健康检查失败，请人工介入"; exit 1
fi

# ── --from-url：从直链下载产物再发布（配合 Gitee Releases）─────
if [ "${1:-}" = "--from-url" ]; then
  shift
  if [ $# -eq 0 ]; then log "用法: neptune-deploy --from-url <jar_url> [panel_url]"; exit 1; fi
  RID=$(date +%Y%m%d-%H%M%S)
  IN="$BASE/incoming/$RID"
  mkdir -p "$IN"
  for u in "$@"; do
    case "$u" in
      *.jar)       name=app.jar ;;
      *.tar.gz|*.tgz) name=panel.tar.gz ;;
      *) log "无法识别产物类型（只认 .jar / .tar.gz）：$u"; exit 1 ;;
    esac
    log "下载 $name ← $u"
    if ! curl -fL --connect-timeout 15 --retry 2 -o "$IN/$name" "$u"; then
      log "下载失败：$u"
      rm -rf "$IN"
      exit 1
    fi
    log "  已下载 $(du -h "$IN/$name" | cut -f1)"
  done
  exec /usr/local/bin/neptune-deploy "$RID"
fi
# ── 正常发布 ────────────────────────────────────────────────
RID="${1:?用法: neptune-deploy <release_id> | --rollback | --status}"
IN="$BASE/incoming/$RID"
[ -d "$IN" ] || { log "找不到 $IN"; exit 1; }
[ -f "$IN/app.jar" ] || [ -f "$IN/panel.tar.gz" ] || { log "$IN 里没有 app.jar 也没有 panel.tar.gz"; exit 1; }

TS=$(date +%Y%m%d-%H%M%S)
REL="$BASE/releases/$TS"
mkdir -p "$REL"

OLD_APP=$(readlink -f "$APP_LINK" 2>/dev/null || true)
APP_CHANGED=0
PANEL_CHANGED=0

# 后端
if [ -f "$IN/app.jar" ]; then
  cp "$IN/app.jar" "$REL/app.jar"
  ln -sfn "$REL/app.jar" "$APP_LINK"
  chown -R deploy:deploy "$REL"
  APP_CHANGED=1
  log "后端已切换 → $REL/app.jar"
fi

# 前端：先解到 .new，再原子换目录
if [ -f "$IN/panel.tar.gz" ]; then
  rm -rf "$PANEL_DIR.new" && mkdir -p "$PANEL_DIR.new"
  tar -xzf "$IN/panel.tar.gz" -C "$PANEL_DIR.new"
  if [ -f "$PANEL_DIR.new/index.html" ]; then
    rm -rf "$PANEL_DIR.old"
    [ -d "$PANEL_DIR" ] && mv "$PANEL_DIR" "$PANEL_DIR.old"
    mv "$PANEL_DIR.new" "$PANEL_DIR"
    chown -R deploy:deploy "$PANEL_DIR"
    PANEL_CHANGED=1
    log "前端已切换 → $PANEL_DIR"
  else
    log "警告：panel.tar.gz 里没有 index.html，前端未更新"
    rm -rf "$PANEL_DIR.new"
  fi
fi

# 重启 + 健康检查
if [ "$APP_CHANGED" = "1" ] || [ "$PANEL_CHANGED" = "1" ]; then
  log "重启 $SVC …"
  systemctl restart $SVC
fi

if wait_health 60; then
  log "✅ 发布成功 $RID（health 200）"
  rm -rf "$IN"
  prune
  exit 0
fi

# 失败 → 回滚
log "❌ 健康检查失败，开始回滚"
if [ "$APP_CHANGED" = "1" ] && [ -n "$OLD_APP" ]; then
  ln -sfn "$OLD_APP" "$APP_LINK"
fi
if [ "$PANEL_CHANGED" = "1" ] && [ -d "$PANEL_DIR.old" ]; then
  rm -rf "$PANEL_DIR"
  mv "$PANEL_DIR.old" "$PANEL_DIR"
fi
systemctl restart $SVC
if wait_health 40; then log "已回滚到上一个可用版本"; else log "回滚后仍不健康，需人工处理"; fi
exit 1
