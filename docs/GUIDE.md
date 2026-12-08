# 1조 팀 프로젝트 협업 가이드

KT cloud TECH UP 백엔드 3기 1조(5명) 기본 프로젝트 주제 4용 가이드입니다. 처음엔 이 문서 위에서부터 순서대로 따라 하면 됩니다.

- 조직: https://github.com/kt-techup-back1
- 레포: https://github.com/kt-techup-back1/my-cheongyak

## 1. 일정

| 단계 | 마감 |
| --- | --- |
| 계획서 제출 | 12/07(일) 18:00 |
| 중간 발표 | 자료 12/15, 발표 12/16 |
| 최종 발표 | 자료 1/06, 발표 1/07 |

발표 전날까지 자료를 마감하고, 그 시점의 `develop`을 `main`에 합칩니다.

## 2. 조직 초대 수락

1. GitHub 가입 이메일로 온 초대 메일의 **Join kt-techup-back1** 버튼을 누릅니다.
2. 메일이 없으면 https://github.com/orgs/kt-techup-back1/invitation 에 들어가서 수락합니다.
3. 수락하면 조직 레포에 바로 push 권한(Write)이 생깁니다.

## 3. 클론과 첫 설정

```bash
git clone https://github.com/kt-techup-back1/my-cheongyak.git
cd my-cheongyak

# 커밋에 찍힐 이름과 이메일 (GitHub 계정과 같은 이메일 권장)
git config user.name "본인 이름"
git config user.email "GitHub에 등록한 이메일"

# 줄바꿈 충돌 방지 (Windows는 true, Mac은 input)
git config core.autocrlf true

git switch develop
```

IntelliJ에서는 `File > Open`으로 레포 폴더를 열고 Gradle 프로젝트로 불러오면 됩니다.

앱 실행에 필요한 도구, DB 준비, IntelliJ 실행 구성, 오류 해결은 [개발 환경 설정과 실행](LOCAL_SETUP.md)을 따릅니다.

## 4. 브랜치 전략

장기 브랜치는 `main`과 `develop` 두 개만 유지합니다. 세부 팀은 브랜치 이름의 **도메인(담당 기능 영역)** 으로 구분합니다.

```
main                               발표·제출용. develop에서 PR로 반영
develop                            전체 개발 통합 브랜치
feature/도메인/이슈번호-기능명        기능 개발
fix/도메인/이슈번호-수정내용           버그 수정
docs/도메인/이슈번호-작업명            문서 작성
chore/도메인/이슈번호-작업명           환경·설정 등 기타 작업
```

### 도메인과 브랜치 이름 예시

| 담당 영역 | 허용 도메인 (한글 / 영어) | 브랜치 예시 |
| --- | --- | --- |
| 청약 공고 수집·검색·일정 | 공고 / notice | `feature/공고/12-공고수집` 또는 `feature/notice/12-collect` |
| 회원·인증·프로필·관심 공고 | 회원 / member | `feature/회원/13-회원가입` 또는 `feature/member/13-signup` |
| 자격·가점·매칭·자금 | 매칭 / matching | `feature/매칭/14-가점계산` 또는 `feature/matching/14-score` |
| 생활환경·주변 시설 | 생활환경 / location | `feature/생활환경/15-시설검색` 또는 `feature/location/15-search` |
| 공통 코드·개발 환경 | 공통 / common | `feature/공통/16-예외처리` 또는 `feature/common/16-exception` |

- 브랜치 유형은 feature, fix, docs, chore, test, refactor 중 하나를 사용합니다. 도메인은 위 표의 한글 또는 영어 이름을 사용합니다.
- 실제 GitHub Issue 번호(1 이상의 정수, 앞에 0을 붙이지 않음)를 사용하고, 작업명은 한글 완성형 음절·영문 대소문자·숫자·하이픈(-)을 허용합니다. 공백, 연속 하이픈, 끝 하이픈은 사용하지 않습니다.
- 한글·영문 혼합도 허용합니다. 예: `feature/회원/13-signup`, `feature/member/13-회원가입`, `feature/회원/13-JWT-로그인`.
- PR의 **브랜치 이름 검사**가 형식을 확인하고 **이슈 연결 검사**가 브랜치의 이슈 번호와 실제 PR에 연결된 이슈를 비교합니다. 예를 들어 `feature/회원/13-회원가입`이면 PR 본문에 `Closes #13`을 한 줄로 적어야 합니다. 같은 저장소의 실제 이슈가 연결되어야 통과합니다. 발표용 `develop → main` 및 공식 Dependabot 자동 보안 업데이트는 예외입니다.
- 버그 수정 예: `fix/회원/17-로그인오류`, 문서 작성 예: `docs/공통/18-개발가이드`. 영어 이름도 동일하게 허용합니다.
- 단독 테스트·리팩터링 작업도 같은 형식으로 `test/도메인/이슈번호-작업명`, `refactor/도메인/이슈번호-작업명`을 사용할 수 있습니다.
- 각 이슈는 최신 `develop`에서 작업 브랜치를 만들고 `develop`으로 직접 PR을 보냅니다. `main`과 `develop`에 직접 push하지 않습니다.
- 하나의 이슈를 작게 나누어 브랜치 하나, PR 하나로 관리합니다. 1~2일 안에 끝낼 단위를 권장합니다.
- 담당 도메인의 멘토를 우선 리뷰어로 지정하고, 다른 도메인에 영향이 있는 변경은 해당 담당자와도 검토합니다. 승인 1개 이상 및 기존 병합 규칙은 그대로 유지합니다.
- PR 본문에 `Closes #이슈번호`를 적습니다. 병합한 작업 브랜치는 삭제합니다.

### 작업 예시 (이슈 #13 회원가입)

```bash
git switch develop
git pull origin develop
git switch -c feature/member/13-signup
# ...작업 및 테스트...
git add .
git commit -m "feat: 회원가입 API 추가"
git push -u origin feature/member/13-signup
```

GitHub에서 base를 `develop`, compare를 `feature/member/13-signup`으로 지정해 PR을 만들고 리뷰를 요청합니다.

## 5. 커밋 메시지 규칙

`타입: 한 줄 요약` 형식으로 씁니다.

| 타입 | 언제 |
| --- | --- |
| feat | 새 기능 |
| fix | 버그 수정 |
| refactor | 동작은 같고 코드만 정리 |
| test | 테스트 추가·수정 |
| docs | 문서 |
| chore | 빌드 설정, 의존성, 기타 |

예: `feat: 회원가입 API 추가`, `fix: 주문 금액 계산 오류 수정`
한 커밋에는 한 가지 변경만 담습니다.

## 6. PR과 코드 리뷰

1. push 후 GitHub에 뜨는 **Compare & pull request**를 누릅니다.
2. **base: develop ← compare: 작업 브랜치(feature/도메인/이슈번호-기능명 등)** 인지 꼭 확인합니다. (main 아님!)
3. PR 제목은 `타입: 작업 내용` 형식(feat, fix, docs, refactor, test, chore, ci)으로 작성합니다. 템플릿에서 연결된 이슈, 무엇을 했는지, 왜 필요한지, 어떻게 확인했는지를 작성하고 제출 전 확인 3개를 체크합니다. 테스트를 생략하면 이유를 적습니다. 리뷰어에게는 선택 사항입니다. 필수 제목과 체크리스트 문구는 유지하세요. 발표용 PR과 공식 Dependabot은 제목·본문 검사에서 제외합니다.
4. 오른쪽 Reviewers에 담당 도메인 멘토를 우선 지정합니다. 다른 도메인에 영향이 있으면 해당 담당자도 검토합니다. (최소 1명)
5. 리뷰어는 24시간 안에 봐 주고, Approve 또는 코멘트를 남깁니다.
6. **브랜치 이름·이슈 연결·PR 제목·PR 본문 검사 통과, 리뷰 대화 해결(Resolve conversation), 승인 1개 이상**을 확인한 뒤 PR 작성자가 직접 **Squash and merge** 합니다.

리뷰 코멘트는 수정하거나 리뷰어와 합의한 뒤 Resolve conversation을 누릅니다. 미해결 대화가 남으면 병합할 수 없습니다. (관리자 우회 권한은 기존 정책 유지)

리뷰 팁: "이렇게 바꾸세요"보다 "이 경우엔 어떻게 되나요?"처럼 묻는 게 좋습니다. 사소한 건 `nit:`을 붙여 선택 사항임을 표시합니다.

### 리뷰 짝 예시 (5명)

돌아가며 리뷰하면 한 사람에게 몰리지 않습니다.

| 작성자 | 1순위 리뷰어 |
| --- | --- |
| A | B |
| B | C |
| C | D |
| D | E |
| E | A |

## 7. main 직접 push 금지

- `main`에는 아무도 직접 push하지 않습니다. 발표 전 `develop → main` PR로만 반영합니다.
- 실수로 `main`에서 작업했다면 push하지 말고 아래처럼 옮깁니다.

```bash
git switch -c feature/member/13-signup   # 예시: 실제 이슈에 맞는 이름으로 변경
git push -u origin feature/member/13-signup
```

## 8. 충돌 해결 기본

PR에 "This branch has conflicts"가 뜨면 내 브랜치에서 develop을 합쳐 해결합니다.

```bash
git switch develop
git pull origin develop
git switch feature/member/13-signup   # 예시: 실제 작업 브랜치
git merge develop
```

충돌난 파일에 이런 표시가 생깁니다.

```
<<<<<<< HEAD
내 코드
=======
develop 쪽 코드
>>>>>>> develop
```

1. 둘 중 맞는 코드(또는 둘을 합친 코드)만 남기고 `<<<<<<<`, `=======`, `>>>>>>>` 줄을 지웁니다.
2. 빌드와 테스트가 통과하는지 확인합니다.
3. `git add .` → `git commit` → `git push` 하면 PR이 갱신됩니다.

헷갈리면 혼자 고치지 말고 그 코드를 쓴 팀원과 같이 봅니다. `git push --force`는 쓰지 않습니다.

## 9. 매일 지키면 좋은 것

- 작업 시작 전 `develop`으로 이동해 `git pull origin develop`
- 커밋은 작게, push는 자주
- 비밀번호·API 키·`.env`는 절대 커밋하지 않기 (`application-local.yml` 등은 .gitignore에 있음)
- 할 일은 GitHub Issues에 올리고, PR 본문에 `Closes #이슈번호`를 적으면 머지 때 자동으로 닫힙니다.
- 팀 공식 산출물·설계 문서는 `산출물/`·`docs/`에 두고, 개인 AI 코드 리뷰·기술 감사 보고서(`.local/reviews/`), 개인 기술 조사·실험 결과(`.local/research/`), 임시 작업 파일(`.local/scratch/`)은 `.local/`에 보관합니다. `.local/`은 `.gitignore`로 제외되며(Git worktree 사용 시 유실 방지를 위해 장기 보관 자료는 메인 클론 루트의 `.local/`에 저장), 개인 AI 보고서 원문을 그대로 공식 산출물에 넣지 않고 팀에 공유할 결정과 근거만 공식 문서나 GitHub Issue·PR에 남깁니다.

## 10. 주석과 문서 작성 규칙

팀원 대부분이 실무 프로젝트 경험이 적다는 전제로, **코드만 읽고도 이유를 알 수 있게** 주석을 씁니다. 학습용 설명은 [학습 가이드](LEARNING_GUIDE.md)에 모으고, 코드 주석에는 그 파일에서 꼭 알아야 할 것만 적습니다.

- **순서**: 왜 필요한가 → 기존 방식의 문제 → 해결 방법 → 실제 동작 원리. 가능하면 이 프로젝트의 실제 값으로 입력·출력 예시를 듭니다(예: 공고 1024, 예치금 3,000,000원).
- **클래스 상단 Javadoc**: 역할, 책임, 누가 부르고 무엇을 부르는지, 요청 흐름에서의 위치, 하면 안 되는 일, 주의점.
- **공개 메서드**: 목적, 입력·출력, 처리 순서, 정상·실패 결과. 외부에서 쓰는 메서드는 `@param`·`@return`·`@throws`를 씁니다.
- **도메인 규칙**은 승인 문서(ERD, 06 청약 규칙, 03 보안 요구사항, OpenAPI)에 있는 것만 적고 출처를 남깁니다. 문서에 없는 규칙을 만들지 않고, 정해지지 않은 것은 "담당자와 합의 필요"라고 씁니다.
- **TODO**: 형식과 관리 절차는 아래 [TODO 작성과 관리](#todo-작성과-관리)를 따릅니다.
- **테스트**: 테스트 클래스·메서드에 무엇을 왜 확인하는지, Given/When/Then, 어떤 결함을 잡는지, 실패하면 무엇을 볼지 적습니다.
- **금지**: 비밀값·개인정보·실제 사용자 데이터, 코드와 다른 설명, 코드를 주석 처리해 남기기(Sonar 경고), 세미콜론·중괄호가 들어간 코드 형태의 의사 코드(한국어 단계와 화살표로 씁니다).
- **형식상 주의**: Java 주석 안에 `*` 두 개 다음 `/`가 붙은 글자열과 역슬래시 u 조합(유니코드 이스케이프로 해석됨)을 쓰지 않습니다. 이미 적용된 Flyway SQL(`V1`, `V2`)에는 주석도 추가하지 않습니다(체크섬 변경).
- 코드를 바꾸면 주석도 같은 커밋에서 고칩니다. 리뷰어는 주석이 코드와 맞는지도 확인합니다.

### TODO 작성과 관리

| 상태 | 형식 |
| --- | --- |
| 미배정 | `// TODO: [도메인 번호] 작업 내용` |
| 배정 완료 | `// TODO(깃허브ID, #이슈번호): [도메인 번호] 작업 내용` |

- **위치**: 실제로 코드를 작성할 메서드 안에 둡니다. Javadoc·`package-info.java`에는 역할·설계 의도·주의사항만 남깁니다. 구현할 클래스나 메서드가 아직 없으면 시그니처와 501(`ApiException.notImplemented()`) 뼈대를 먼저 만듭니다. 선언하면 앱이 시작되지 않는 Repository 쿼리처럼 예외인 경우에만 선언부 위에 둡니다.
- **내용**: 구현 순서, 입력·기대 결과, 작성할 테스트, 완료 기준을 적습니다. 여러 줄은 `//` 뒤에 공백 세 칸 이상을 들여 이어 써야 IntelliJ가 한 항목으로 묶습니다. 미구현 기능은 구현된 것처럼 쓰지 않으며, 정답 코드를 주석에 넣지 않습니다.
- **도메인 번호**: `[공고 n]`, `[수집 n]`, `[임시 n]`, `[자격 n]`은 담당이 정해진 뒤에도 유지합니다.
- **이슈 생성·배정**: 구현 이슈를 만들거나 담당자를 바꾸는 사람이 아래 [이슈를 TODO에 연결하기](#이슈를-todo에-연결하기)를 실행합니다. 이슈 번호와 GitHub ID는 실제 이슈의 값만 씁니다. 담당자 이름으로 ID를 추측하지 않습니다.
- **구현 완료**: 같은 PR에서 TODO를 제거하고, 해당 메서드의 "현재 미구현" 설명, 뼈대 확인 테스트(`*ScaffoldingTest`)의 해당 줄, 테스트 클래스의 `@Disabled`도 함께 정리합니다. 일부만 구현했으면 남은 작업만 남깁니다. 리뷰어는 이 정리까지 확인합니다.

#### 이슈를 TODO에 연결하기

GitHub에서 이슈를 만드는 것만으로는 코드가 바뀌지 않습니다. 직접 실행하거나 에이전트에게 "12번 이슈 TODO 연결해줘"라고 요청합니다. Python과 로그인된 GitHub CLI(`gh`)가 필요합니다.

1. 이슈 제목에 태그를 넣고 담당자를 지정합니다. `[공고 1]`은 해당 번호만, `[임시]`처럼 번호가 없으면 그 도메인 전체입니다. 통합 테스트의 TODO는 클래스마다 번호 하나를 쓰므로 한 사람이 도메인 전체를 맡으면 번호 없는 태그를 씁니다.
2. `python scripts/assign_todos.py 12`로 바뀔 줄을 확인합니다. 파일은 바뀌지 않습니다.
3. `python scripts/assign_todos.py 12 --apply`로 적용합니다. 담당자가 여러 명이면 `--assignee 깃허브ID`로 한 명을 고릅니다.
4. 스크립트는 **내 로컬 파일만** 바꿉니다. TODO만 담은 작은 PR로 `develop`에 병합해야 팀원에게 보입니다. 구현 PR에 섞으면 병합 전까지 다른 팀원에게 미배정으로 보입니다.

닫힌 이슈, 담당자 없는 이슈, 일치하는 TODO가 없는 태그, 이미 다른 이슈에 연결된 TODO가 있으면 아무것도 바꾸지 않고 중단합니다. 다른 이슈로 옮길 때는 기존 표시를 `TODO:`로 되돌린 뒤 다시 실행합니다. 스크립트를 고치면 `python -B -m unittest discover -s scripts`를 실행합니다(CI에는 연결되어 있지 않습니다).

#### IntelliJ에서 내 TODO 보기

- **담당 영역별(저장소 공유)**: **TODO** 도구 창의 **Scope Based** 탭에서 `TODO 공고 조회`, `TODO 공고 수집`, `TODO 임시 입력`, `TODO 자격 분석` 중 하나를 고릅니다. 정의는 `.idea/scopes/`에 있고, 파일을 새로 만들었는데 목록에 없으면 이 정의에 추가합니다. 경로는 `file:*java/kr/co/mycheongyak/…` 형식으로 씁니다. IntelliJ의 `file:` 경로는 저장소 루트가 아니라 모듈 콘텐츠 루트(`src/main` 등) 기준이라 `file:src/main/java/…`는 아무 파일과도 맞지 않습니다.
- **GitHub ID별(개인 설정)**: TODO 패턴과 필터는 IDE 전역 설정이라 저장소로 공유할 수 없습니다. **Settings → Editor → TODO**의 Patterns에 `\bTODO\(내깃허브ID,.*`를 추가하고, Filters에 그 패턴만 선택한 필터를 만든 뒤 TODO 도구 창의 필터 아이콘에서 고릅니다. 이슈에 배정되기 전의 TODO는 이 필터에 나오지 않습니다.

새 API·DB 변경 전에는 학습 가이드의 [새 API 체크리스트](LEARNING_GUIDE.md#8-새-api-체크리스트와-404-문제-해결)와 [DB 스키마 변경 절차](LEARNING_GUIDE.md#9-db-스키마-변경과-flyway)를 확인합니다.
