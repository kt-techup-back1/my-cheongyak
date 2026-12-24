#!/usr/bin/env bash
# 배포 파일을 맥미니의 설정 폴더로 복사하고 자동 배포용 launchd 설정 파일을 만듭니다. launchd 등록은 하지 않습니다.
#   deploy/install.sh        설명: docs/DEPLOYMENT.md
# 저장소의 파일을 바로 실행하지 않는 이유: 브랜치를 바꾸면 실행 중인 배포의 스크립트와 compose도 바뀝니다.
set -euo pipefail
umask 077
source_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)"
home="${MC_DEPLOY_HOME:-$HOME/.config/mc-deploy}"
label=kr.co.mycheongyak.deploy
files=(compose.yaml deploy.sh app-defaults.env)

fail() { echo "설치 실패: $1" >&2; exit 1; }
[ -d "$home" ] || fail "설정 폴더가 없습니다: $home"
home="$(cd "$home" && pwd -P)"
[[ "$home" =~ ^[A-Za-z0-9._/@+-]+$ ]] || fail "설정 폴더 경로에 공백이나 특수문자가 있습니다."
[ ! -d "$home/state/lock" ] || fail "배포가 진행 중입니다. 끝난 뒤 다시 실행하세요."
if ! git -C "$source_dir" diff --quiet HEAD -- "${files[@]}"; then
    echo "주의: 커밋하지 않은 변경이 있는 배포 파일을 설치합니다." >&2
fi

mkdir -p "$home/bin" "$home/state"
# 처음 설치하면 자동 배포를 멈춰 둡니다. 첫 배포를 확인한 사람이 resume으로 켭니다.
if [ ! -f "$home/bin/deploy.sh" ] && [ ! -f "$home/state/paused" ]; then
    printf '%s %s\n' "$(date +%Y-%m-%dT%H:%M:%S%z)" "처음 설치: 첫 배포를 확인한 뒤 resume으로 켜세요" > "$home/state/paused"
fi
for file in "${files[@]}"; do
    cp "$source_dir/$file" "$home/bin/$file.new"
    mv "$home/bin/$file.new" "$home/bin/$file"
done
chmod 700 "$home/bin/deploy.sh"
# 파일이 달라 기다리던 이미지를 다시 확인하게 합니다.
if [ -f "$home/state/skipped" ]; then
    awk -F'\t' '$2 != "files-changed"' "$home/state/skipped" > "$home/state/skipped.tmp"
    mv "$home/state/skipped.tmp" "$home/state/skipped"
    rm -f "$home/state/attempts"
fi

# launchd는 셸 설정을 읽지 않으므로 지금 쓰는 Docker 주소와 명령 위치를 적어 둡니다.
docker_host="${DOCKER_HOST:-$(docker context inspect --format '{{.Endpoints.docker.Host}}')}"
path=/usr/bin:/bin:/usr/sbin:/sbin
for tool in docker gh; do
    location="$(command -v "$tool")" || fail "$tool 명령이 없습니다."
    case ":$path:" in *":$(dirname "$location"):"*) ;; *) path="$(dirname "$location"):$path" ;; esac
done
cat > "$home/$label.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key><string>$label</string>
    <key>ProgramArguments</key>
    <array><string>/bin/bash</string><string>$home/bin/deploy.sh</string><string>auto</string></array>
    <key>EnvironmentVariables</key>
    <dict>
        <key>PATH</key><string>$path</string>
        <key>DOCKER_HOST</key><string>$docker_host</string>
        <key>MC_DEPLOY_HOME</key><string>$home</string>
    </dict>
    <!-- 5분마다 확인합니다. 앞의 실행이 끝나지 않으면 launchd가 새로 시작하지 않습니다. -->
    <key>StartInterval</key><integer>300</integer>
    <key>RunAtLoad</key><true/>
    <!-- 종료 신호 뒤 이전 이미지로 되돌릴 시간을 줍니다(초). -->
    <key>ExitTimeOut</key><integer>300</integer>
    <!-- 077: 로그를 소유자만 읽습니다. -->
    <key>Umask</key><integer>63</integer>
    <key>StandardOutPath</key><string>$home/state/auto.log</string>
    <key>StandardErrorPath</key><string>$home/state/auto.log</string>
</dict>
</plist>
PLIST
echo "설치했습니다: $home/bin ($(git -C "$source_dir" rev-parse --short HEAD))"
if [ -f "$home/state/paused" ]; then echo "자동 배포는 멈춘 상태입니다."; fi
echo "launchd 설정 파일: $home/$label.plist (등록은 docs/DEPLOYMENT.md의 '자동 배포 켜기')"
