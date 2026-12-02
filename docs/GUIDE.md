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

## 4. 브랜치 전략

```
main        발표·제출용. 직접 push 금지, PR로만 합칩니다.
develop     개발 통합 브랜치. 모든 기능은 여기로 PR을 보냅니다.
feature/기능명   각자 작업하는 브랜치. develop에서 만듭니다.
```

- 이름 예시: `feature/login`, `feature/order-api`, `fix/cart-total`
- 기능 하나 = 브랜치 하나 = PR 하나. 크게 만들지 말고 1~2일 안에 끝낼 단위로 자릅니다.
- 다 합친 브랜치는 지웁니다(PR 화면의 Delete branch 버튼).

```bash
git switch develop
git pull origin develop          # 최신으로 맞추고
git switch -c feature/login      # 새 브랜치 만들기
# ...작업...
git add .
git commit -m "feat: 로그인 API 추가"
git push -u origin feature/login
```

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
2. **base: develop ← compare: feature/...** 인지 꼭 확인합니다. (main 아님!)
3. 템플릿을 채웁니다: 무엇을, 왜, 어떻게 테스트했는지.
4. 오른쪽 Reviewers에 팀원 1명 이상 지정합니다.
5. 리뷰어는 24시간 안에 봐 주고, Approve 또는 코멘트를 남깁니다.
6. **승인 1개 이상**이면 PR 작성자가 직접 **Squash and merge** 합니다.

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
git switch -c feature/옮길-이름   # 지금 커밋들을 새 브랜치로 가져감
git push -u origin feature/옮길-이름
```

## 8. 충돌 해결 기본

PR에 "This branch has conflicts"가 뜨면 내 브랜치에서 develop을 합쳐 해결합니다.

```bash
git switch develop
git pull origin develop
git switch feature/내브랜치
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

- 작업 시작 전 `git pull origin develop`
- 커밋은 작게, push는 자주
- 비밀번호·API 키·`.env`는 절대 커밋하지 않기 (`application-local.yml` 등은 .gitignore에 있음)
- 할 일은 GitHub Issues에 올리고, PR 본문에 `Closes #이슈번호`를 적으면 머지 때 자동으로 닫힙니다.
