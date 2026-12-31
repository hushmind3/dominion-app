# DOMINION v1.0.1 — PC·Android 한 세트 릴리즈 노트

기준일: 2026-12-31

## 버전 대응표

| 제품 | 버전 | 확인 위치 |
|---|---|---|
| PC 본체 (`desktop/`) | **v1.0.1** | `desktop/Cargo.toml`, `desktop/Cargo.lock`, `desktop/src-tauri/Cargo.toml`, `desktop/src-tauri/Cargo.lock`, `desktop/src-tauri/tauri.conf.json`, `desktop/web/package.json`, `desktop/web/package-lock.json` |
| Android (`client/`, `com.dominion.mobile`) | **versionName 1.0.1 / versionCode 2** | `client/build.gradle.kts` |

## 사용자에게 보이는 변경

- **그룹 대화 진입점 복원 (PC)**: 사이드바와 대화·그룹 화면 상단에 대화/그룹 전환을 추가하고 `RoomsPage`를 다시 연결했습니다. 기존 페어링·고급 설정·모델·에이전트 화면은 유지하며, 설정을 닫으면 보던 화면(대화 또는 그룹)으로 돌아갑니다.
- **대화 문서(Notebook, PC)**: 채팅 헤더 `MD` 버튼과 `/md` 명령으로 개인·에이전트·그룹별 Markdown 문서를 관리합니다. 기존 소유자 API 라우터와 SQLite `conversation_notebook`/`conversation_note_revision`을 사용합니다.
  - 한국어 지시로 저장: `기억해 …`, `말투: …`, `목표: …`, `프로젝트 선택 …`, `도미니온 설계: …`, `스킬 저장 …`, `이 대화로 분석 스킬 만들어줘`, `이 답변을 분석 스킬로 저장해줘`
  - 조회·관리: `/md`, `/md search`, `/md read`, `/md restore`, `/md export`, `/md clear`, `/md set`, `/md append`, `/md cache`(공급자가 보고한 실제 캐시 토큰만 집계)
  - 스킬 초안은 모델이 작성한 뒤 **초안 검토 → 전송 시 저장** 단계를 거쳐야 저장되며, 초안 생성 턴에서는 도구 실행·자동 학습을 끕니다.
  - 문서는 문서당 12,000자, 범위당 현재본 128개·512 KiB, 컨텍스트 주입은 합계 4,200자·12개로 제한합니다. 삭제(`clear`)는 과거 버전을 보존하고 `restore`는 새 버전으로 기록합니다. 검색은 문자열 기반입니다.
- **Android PC 우선 추론(선택, 기본 꺼짐)**: 연결된 PC가 있으면 설정에서 `PC 우선 켜기`로 이 계정·이 페어링에 한정된 동의를 암호화 저장합니다. 켜면 AI 대화를 PC 엔진으로 먼저 보내고, **연결 전 네트워크 실패**(연결 거부·DNS·라우팅·연결 타임아웃)로 아무것도 전송되지 않은 경우에만 무료 클라우드 경로로 넘어가 30초 뒤 PC를 다시 시도합니다. 수락·타임아웃 응답·401/429·거부는 재전송하지 않습니다. PC를 다시 페어링하면 동의는 자동 해제됩니다.
- **릴리즈 식별·기존 엔진 보호**: 릴리즈 워크플로 빌드에 커밋·브랜치·clean 상태를 embed합니다. PC 앱은 `127.0.0.1:4317`의 기존 엔진을 빌릴 때 앱 버전과 일치하는 경우에만 빌리고, 버전이 다른 엔진(예: 구 branch1 0.4.8)은 건드리지 않고 자기 번들 엔진을 별도 포트에 시작합니다.

## 검증 상태 (2026-12-31)

| 항목 | 결과 |
|---|---|
| desktop web `tsc --noEmit`, Vite build, 계약 테스트 29개 파일, `test:frontend-fast`, `notebook.test.mjs` 5개 | 통과 |
| `native-ux.browser.mjs` 브라우저 스모크 | 통과 |
| Rust `cargo test --locked --bin dominion` | 1092 통과, 0 실패, 1 ignored |
| Tauri `cargo test --locked` (src-tauri) | 5 통과 (버전 불일치 기존 엔진 미대여 테스트 포함) |
| Android `:client:testDebugUnitTest :client:assembleDebug` | 233 통과, 0 실패, debug APK 생성 |
| `check-release-contract.mjs`, `package-dmg.test.mjs`, `check-runtime-architecture.mjs` | 통과 |
| macOS release DMG `DOMINION_1.0.1_arm64.dmg` 로컬 빌드 | 생성·`hdiutil verify` 통과 (서명 없음) |
| `/Applications/DOMINION.app` 설치·실행 | v1.0.1, 번들 엔진 별도 포트(53952) 기동, 기존 branch1 엔진(4317, 0.4.8) 무변경 확인 |
| 실제 9인 그룹 대화·모델 변경 GUI 수동 확인 | 미실행 |
| Android 실기기 PC 우선 전환·PC 전원 끊김 후 클라우드 폴백 | 미실행 |
| 기기 간 문서 동기화, 외부 개인 키·OAuth 업무 재개 | 미구현 |

## 남은 작업

1. 실제 9인 그룹 대화에서 모델 변경·문서 주입·초안 검토 저장을 GUI로 확인.
2. Android 실기기에서 PC 우선 켜기 → PC 응답 → PC 종료 후 무료 클라우드 폴백 → 30초 재시도 확인.
3. 설치 파일 코드 서명/공증(예산 결정)과 Windows 설치본 실기기 확인.
