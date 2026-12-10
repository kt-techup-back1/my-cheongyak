#!/usr/bin/env python3
"""Inspect or remove only the named local development volume."""
import argparse
import json
import os
import subprocess
import sys

VOLUME = 'my-cheongyak_local-db'


def docker(*args):
    result = subprocess.run(['docker', *args], capture_output=True, text=True,
                            encoding='utf-8', errors='replace', timeout=20)
    if result.returncode:
        raise ValueError('Docker 명령 실패. Docker Desktop과 현재 context를 확인하세요.')
    return result.stdout.strip()


def is_local_endpoint(endpoint):
    return endpoint.startswith(('npipe:////./pipe/', 'unix:///'))


def valid_volume(volume):
    labels = volume.get('Labels') or {}
    return (volume.get('Name') == VOLUME
            and labels.get('com.docker.compose.project') == 'my-cheongyak'
            and labels.get('com.docker.compose.volume') == 'local-db'
            and volume.get('Driver') == 'local')


def check_unused(context):
    if docker('--context', context, 'ps', '-a', '--filter', f'volume={VOLUME}', '-q'):
        raise ValueError('볼륨을 사용하는 컨테이너가 있습니다. 앱을 종료하고 docker compose down을 실행하세요.')


def inspect():
    if os.environ.get('DOCKER_HOST') or os.environ.get('DOCKER_CONTEXT'):
        raise ValueError('DOCKER_HOST 또는 DOCKER_CONTEXT가 설정되어 있습니다. 해제 후 Docker context를 확인하세요.')
    context = docker('context', 'show')
    details = json.loads(docker('context', 'inspect', context))[0]
    endpoint = details['Endpoints']['docker']['Host']
    if not is_local_endpoint(endpoint):
        raise ValueError('로컬 소켓이 아닌 Docker context입니다. 중단합니다.')
    volume = json.loads(docker('--context', context, 'volume', 'inspect', VOLUME))[0]
    if not valid_volume(volume):
        raise ValueError('볼륨 이름, 드라이버 또는 Compose 라벨이 예상과 다릅니다.')
    return context, endpoint


def main():
    parser = argparse.ArgumentParser(description='로컬 개발 DB 볼륨을 확인하거나 초기화합니다.')
    parser.add_argument('action', choices=('inspect', 'reset'))
    args = parser.parse_args()
    try:
        context, endpoint = inspect()
        print(f'Docker context: {context} ({endpoint})\n대상 볼륨: {VOLUME}')
        print('모든 클론과 worktree가 이 볼륨을 공유할 수 있습니다. 삭제하면 데이터는 복구되지 않습니다.')
        if args.action == 'reset':
            check_unused(context)
            if not sys.stdin.isatty():
                raise ValueError('대화형 터미널에서만 초기화할 수 있습니다.')
            if input(f'삭제하려면 {VOLUME} 을 정확히 입력하세요: ') != VOLUME:
                print('취소했습니다.')
                return 1
            if inspect() != (context, endpoint):
                raise ValueError('Docker context가 변경되어 중단합니다.')
            check_unused(context)
            docker('--context', context, 'volume', 'rm', VOLUME)
            print('로컬 볼륨을 삭제했습니다. docker compose up -d --wait db로 다시 만드세요.')
        return 0
    except (ValueError, OSError, subprocess.TimeoutExpired, KeyError, IndexError, json.JSONDecodeError) as exc:
        print(f'중단: {exc}', file=sys.stderr)
        return 1
    except (KeyboardInterrupt, EOFError):
        print('\n취소했습니다.')
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
