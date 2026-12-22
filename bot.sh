#!/usr/bin/env bash
set -euo pipefail

DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$DIR"

BOT_JAR="build/libs/musicbot.jar"
BOT_PIDFILE=".musicbot.pid"
LAVALINK_PIDFILE=".lavalink.pid"
LAVALINK_PASSFILE=".lavalink-password"
BOT_LOG="musicbot.log"
LAVALINK_LOG="lavalink.log"
LAVALINK_DIR="$DIR/lavalink"
LAVALINK_JAR="$LAVALINK_DIR/Lavalink.jar"
YT_CIPHER_CONTAINER="musicbot-yt-cipher"
YT_CIPHER_IMAGE="ghcr.io/kikkia/yt-cipher:master"

need_env() {
  if [ ! -f "$DIR/.env" ]; then
    echo "[ERR] .env 파일이 없습니다. .env.example을 복사해 DISCORD_TOKEN을 설정하세요."
    exit 1
  fi
}

need_java() {
  if ! command -v java >/dev/null 2>&1; then
    echo "[ERR] Java 17 이상이 필요합니다. Java를 설치한 뒤 다시 실행하세요."
    exit 1
  fi
}

is_running_file() {
  local pidfile="$1"
  if [ -f "$pidfile" ]; then
    local pid
    pid="$(cat "$pidfile" || true)"
    if [ -n "${pid:-}" ] && kill -0 "$pid" 2>/dev/null; then
      return 0
    fi
  fi
  return 1
}

download_lavalink() {
  mkdir -p "$LAVALINK_DIR"
  if [ -f "$LAVALINK_JAR" ]; then
    return
  fi
  echo "[SETUP] Lavalink 다운로드"
  local tmp="$LAVALINK_JAR.tmp"
  if command -v curl >/dev/null 2>&1; then
    curl -fL --retry 3 -o "$tmp" "https://github.com/lavalink-devs/Lavalink/releases/download/4.2.2/Lavalink.jar"
  elif command -v wget >/dev/null 2>&1; then
    wget -O "$tmp" "https://github.com/lavalink-devs/Lavalink/releases/download/4.2.2/Lavalink.jar"
  else
    echo "[ERR] Lavalink 다운로드에 curl 또는 wget이 필요합니다."
    exit 1
  fi
  mv "$tmp" "$LAVALINK_JAR"
}

start_cipher() {
  if ! command -v docker >/dev/null 2>&1; then
    echo "[ERR] yt-cipher requires Docker. Install Docker Engine and retry."
    exit 1
  fi
  if ! docker image inspect "$YT_CIPHER_IMAGE" >/dev/null 2>&1; then
    echo "[SETUP] yt-cipher image download"
    docker pull "$YT_CIPHER_IMAGE"
  fi
  if docker container inspect "$YT_CIPHER_CONTAINER" >/dev/null 2>&1; then
    docker start "$YT_CIPHER_CONTAINER" >/dev/null
  else
    docker run -d --name "$YT_CIPHER_CONTAINER" \
      -p 127.0.0.1:8001:8001 \
      -e OVERRIDE_PLAYER_VARIANT=IAS \
      "$YT_CIPHER_IMAGE" >/dev/null
  fi
}

prepare() {
  need_java
  need_env
  download_lavalink
  if [ ! -f "$LAVALINK_DIR/application.yml" ]; then
    cp "$LAVALINK_DIR/application.example.yml" "$LAVALINK_DIR/application.yml"
    echo "[SETUP] Lavalink 설정 생성: lavalink/application.yml"
  fi
  if [ ! -f "$BOT_JAR" ]; then
    echo "[SETUP] 봇 빌드 (Gradle Wrapper가 Gradle과 라이브러리를 준비합니다)"
    bash "$DIR/gradlew" shadowJar
  fi
}

build() {
  need_java
  bash "$DIR/gradlew" clean shadowJar
}

start_one() {
  local name="$1"
  local pidfile="$2"
  local logfile="$3"
  shift 3
  if is_running_file "$pidfile"; then
    echo "[RUN] $name already running (pid=$(cat "$pidfile"))"
    return
  fi
  echo "[RUN] start $name; log=$logfile"
  nohup "$@" > "$logfile" 2>&1 &
  echo $! > "$pidfile"
}

start_bg() {
  prepare
  start_cipher
  local lavalink_running=false
  local bot_running=false
  is_running_file "$LAVALINK_PIDFILE" && lavalink_running=true
  is_running_file "$BOT_PIDFILE" && bot_running=true

  if [ "$lavalink_running" = true ] || [ "$bot_running" = true ]; then
    if [ ! -s "$LAVALINK_PASSFILE" ]; then
      echo "[ERR] Existing process has no saved Lavalink password. Run ./bot.sh stop, then start again."
      exit 1
    fi
    export LAVALINK_PASSWORD="$(cat "$LAVALINK_PASSFILE")"
  else
    if command -v openssl >/dev/null 2>&1; then
      LAVALINK_PASSWORD="$(openssl rand -hex 32)"
    else
      LAVALINK_PASSWORD="$(od -An -N32 -tx1 /dev/urandom | tr -d ' \n')"
    fi
    if [ "${#LAVALINK_PASSWORD}" -ne 64 ]; then
      echo "[ERR] Could not generate a Lavalink password."
      exit 1
    fi
    (umask 077 && printf '%s' "$LAVALINK_PASSWORD" > "$LAVALINK_PASSFILE")
    export LAVALINK_PASSWORD
  fi

  start_one lavalink "$LAVALINK_PIDFILE" "$LAVALINK_LOG" \
    bash -c 'cd "$1" && exec java -jar "$2"' _ "$LAVALINK_DIR" "$LAVALINK_JAR"
  echo "[RUN] waiting for Lavalink startup..."
  local ready=false
  for _ in {1..60}; do
    if ! is_running_file "$LAVALINK_PIDFILE"; then
      echo "[ERR] Lavalink did not start. See $LAVALINK_LOG"
      exit 1
    fi
    if command -v curl >/dev/null 2>&1 && curl -fsS -H "Authorization: $LAVALINK_PASSWORD" http://127.0.0.1:2333/version >/dev/null 2>&1; then
      ready=true
      break
    elif ! command -v curl >/dev/null 2>&1 && wget -q --header="Authorization: $LAVALINK_PASSWORD" -O /dev/null http://127.0.0.1:2333/version; then
      ready=true
      break
    fi
    sleep 1
  done
  if [ "$ready" != true ]; then
    echo "[ERR] Lavalink did not become ready in 60 seconds. See $LAVALINK_LOG"
    exit 1
  fi
  start_one musicbot "$BOT_PIDFILE" "$BOT_LOG" java -jar "$BOT_JAR"
}

run_fg() {
  start_bg
  logs
}

stop_one() {
  local name="$1"
  local pidfile="$2"
  if is_running_file "$pidfile"; then
    local pid
    pid="$(cat "$pidfile")"
    echo "[STOP] $name (pid=$pid)"
    kill "$pid" || true
    for _ in {1..10}; do
      kill -0 "$pid" 2>/dev/null || break
      sleep 1
    done
    if kill -0 "$pid" 2>/dev/null; then kill -9 "$pid" || true; fi
  fi
  rm -f "$pidfile"
}

stop() {
  stop_one musicbot "$BOT_PIDFILE"
  stop_one lavalink "$LAVALINK_PIDFILE"
  if command -v docker >/dev/null 2>&1 && docker container inspect "$YT_CIPHER_CONTAINER" >/dev/null 2>&1; then
    docker stop "$YT_CIPHER_CONTAINER" >/dev/null
  fi
  rm -f "$LAVALINK_PASSFILE"
}

status() {
  for pair in "musicbot:$BOT_PIDFILE" "lavalink:$LAVALINK_PIDFILE"; do
    name="${pair%%:*}"
    pidfile="${pair#*:}"
    if is_running_file "$pidfile"; then
      echo "[RUN] $name (pid=$(cat "$pidfile"))"
    else
      echo "[STOP] $name"
    fi
  done
}

logs() {
  touch "$BOT_LOG" "$LAVALINK_LOG"
  tail -n 100 -f "$LAVALINK_LOG" "$BOT_LOG"
}

case "${1:-}" in
  build) build ;;
  run) run_fg ;;
  start) start_bg ;;
  stop) stop ;;
  restart) stop; start_bg ;;
  status) status ;;
  logs) logs ;;
  *)
    echo "Usage: $0 {build|run|start|stop|restart|status|logs}"
    exit 1
    ;;
esac
