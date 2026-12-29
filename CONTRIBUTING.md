# 기여 가이드

BOAZ 공식 홈페이지의 사용자·관리자 API 서버입니다(Java 21, Spring Boot, Gradle).

## 규칙

브랜치, 커밋, 이슈, PR, 리뷰 규칙은 [engineering-playbook](https://github.com/BOAZ-website/engineering-playbook)을 따릅니다. 이 문서와 playbook이 다르면 playbook이 우선합니다.

- 이슈는 playbook의 `tools/new-issue.sh`로 만듭니다.
- 기능 PR은 `dev`로 올립니다. `main` 대상 PR은 릴리스(`dev` → `main`)와 `hotfix/*`만 허용합니다.
- 커밋 메시지는 `type: 설명 (#이슈번호)` 형식입니다(type 11종: feat fix docs style refactor test chore ci build perf revert).
- PR 제목은 `[Type] 내용`, 본문은 PR 템플릿을 쓰고 `Closes #번호` 1개로 이슈를 연결합니다.

## 라이선스

이 저장소에 올리는 기여물은 저장소의 라이선스([Apache-2.0](./LICENSE))로 제공됩니다. BOAZ 이름과 로고는 라이선스에 포함되지 않습니다.

## 개발 환경과 PR 전 확인

- Java 21이 필요합니다. 로컬 실행(`./gradlew bootRun`)에는 MySQL과 환경 변수가 필요하며, 항목은 [README](README.md)의 Configuration을 봅니다. 시크릿 값은 커밋하지 않습니다.
- 클론한 뒤 커밋 메시지 훅을 한 번 켭니다.

  ```bash
  git config core.hooksPath .githooks
  ```

- PR 전에 `./gradlew test`를 실행합니다. Repository·통합 테스트는 Testcontainers(MySQL)를 쓰므로 Docker가 실행 중이어야 합니다.
- 엔티티를 바꿨다면 `src/main/resources/db/migration/`에 마이그레이션 파일을 추가합니다.
