#!/usr/bin/env python3
"""Read-only checks for the local development prerequisites."""
import re
import shutil
import socket
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def run(command):
    try:
        result = subprocess.run(command, cwd=ROOT, capture_output=True, text=True,
                                timeout=15, errors='replace')
        return (result.stdout + result.stderr).strip() if result.returncode == 0 else None
    except (OSError, subprocess.TimeoutExpired):
        return None


def is_java_21(output):
    return bool(re.search(r'version "21(?:[.\-+"]|$)', output or ''))


def is_healthy(output):
    return output == 'healthy'


def listening(port):
    with socket.socket() as sock:
        sock.settimeout(1)
        return sock.connect_ex(('127.0.0.1', port)) == 0


def main():
    failures = 0
    def report(ok, message, advice):
        nonlocal failures
        print(f"[{'확인' if ok else '주의'}] {message}" + ('' if ok else f' → {advice}'))
        failures += not ok

    report(shutil.which('git') is not None, 'Git 설치', 'Git을 설치하고 터미널을 다시 여세요.')
    report(is_java_21(run(['java', '-version'])), 'Java 21', 'JDK 21과 JAVA_HOME을 확인하세요.')
    report(run(['docker', 'compose', 'version']) is not None, 'Docker Compose', 'Docker Desktop 설치를 확인하세요.')
    docker_ready = run(['docker', 'info', '--format', '{{.ServerVersion}}']) is not None
    report(docker_ready, 'Docker 엔진', 'Docker Desktop을 켜고 Linux 컨테이너 모드를 확인하세요.')
    if docker_ready:
        container = run(['docker', 'compose', '-f', str(ROOT / 'compose.yaml'), 'ps', '-q', 'db'])
        if container:
            health = run(['docker', 'inspect', '--format', '{{.State.Health.Status}}', container])
            report(is_healthy(health), '로컬 DB 준비 상태', 'docker compose ps를 확인하고 준비 중이면 기다리세요.')
        else:
            print('[안내] 로컬 DB가 실행 중이 아닙니다 → docker compose up -d --wait db')
    for port in (15432, 8080):
        if listening(port):
            print(f'[안내] {port} 포트 사용 중 → 기존 DB 또는 앱일 수 있습니다. 충돌하면 사용 프로세스를 확인하세요.')
        else:
            print(f'[확인] {port} 포트에 수신 중인 프로세스가 없습니다.')
    print('진단은 읽기 전용이며 앱 실행이나 DB 접속 성공을 보장하지 않습니다.')
    return 1 if failures else 0


if __name__ == '__main__':
    raise SystemExit(main())
