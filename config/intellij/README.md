# IntelliJ TODO 필터 설치

팀원별 TODO를 한 번에 찾을 수 있도록 공통 필터를 추가합니다.
Python 3.9 이상이 필요하며 외부 패키지는 필요하지 않습니다.

## 간편 설치

1. 최신 코드를 Pull합니다.
2. IntelliJ IDEA를 완전히 종료합니다.
3. 프로젝트 루트에서 Windows는 **install-todo-filters.bat**, macOS는 **install-todo-filters.command**를 더블클릭합니다.
4. 설치 성공 메시지를 확인한 후 IntelliJ를 다시 실행합니다.
5. View → Tool Windows → TODO의 Project 탭에서 깔때기 아이콘을 누르고 '마이청약: 본인 이름'을 선택합니다. 처음에는 인덱싱이 끝날 때까지 기다려 주세요.

macOS에서 Finder로 실행할 수 없다면 프로젝트 루트 터미널에서 `bash install-todo-filters.command`를 실행합니다. 설치 파일은 Python을 확인하지만 자동 설치하지는 않습니다.

## 명령어로 설치 (선택)

별도 터미널에서 `python scripts/setup-ide.py`로 미리보기 후 IntelliJ를 종료하고 `python scripts/setup-ide.py --apply`로 적용합니다. macOS에서는 python 대신 python3를 사용합니다.

- 팀원 5명과 미배정 필터를 모두 추가합니다.
- TODO(담당자 실명, #이슈번호): 형식과 TODO: 형식을 구분합니다.
- 기존 개인 패턴과 필터를 삭제하지 않습니다. 충돌하는 동명 필터가 있으면 중단합니다.
- 기존 editor.xml의 백업은 같은 options 폴더에 *.bak으로 저장합니다. 복구할 때는 IDE를 종료하고 백업을 editor.xml로 복사합니다. 백업 이후 IDE 설정 변경도 되돌아갈 수 있으니 주의하세요.
- 기본값은 미리보기이며, --apply를 명시한 경우에만 저장합니다. 설치 파일은 자동으로 --apply를 전달합니다. 재실행 시 중복 추가하지 않습니다.
- 기본적으로 가장 최신 버전의 IntelliJ 설정을 선택합니다. 다른 버전이나 사용자 지정 경로는 `--config-dir "설정 폴더 경로"`로 지정합니다(options 폴더의 상위 경로).
- Windows에서는 실제 IDE와 JetBrains stdio MCP 연결 프로세스를 구분합니다. IDE가 실행 중이면 종료를 안내하고 자동 종료하지 않습니다.
- IntelliJ 전역 설정이므로 다른 프로젝트에서도 필터 목록은 보입니다. Git에는 설치 스크립트만 공유하고 개인 설정은 올리지 않습니다.

검증: `python -B -m unittest discover -s scripts -p "test_setup_ide.py"`
