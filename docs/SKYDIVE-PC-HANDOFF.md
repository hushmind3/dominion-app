# DOMINION PC 작업 인계 (2026-12-31 UTC)

## 현재 상태
- 대상: `~/dominion-app`, 브랜치 `skydive/astra-pc-fix`. 코드 체크포인트 `157daca` (WIP, 22파일). 릴리즈 준비 완료가 아니다.
- 기준은 Astra 앱 `main` v1.0.1 (`1764b31`). 설치 앱 `/Applications/DOMINION.app`은 이번 변경으로 갱신하지 않았다. 푸시·배포·스토어 제출 안 함.
- `~/dominion-branch1`은 기능·디자인 참고용이다. 원본이나 사용자 DB를 덮어쓰지 말고 재개 시 각 repo 상태부터 확인한다. `~/Documents/Skydive/dominion-pc`는 초기 참고 worktree이지 릴리즈 대상이 아니다.
- 사용자는 PC 우선 완성을 원한다: branch1의 9인 그룹 디자인/기능을 Astra에 보존·통합하되 대화 본문을 입력창처럼 중앙 정렬. 실제 저장·작동과 프론트/백엔드 일치를 검증하고 미완을 성공으로 표현하지 말 것.

## 이번 체크포인트
- 그룹 대화 중앙 폭/여백 조정. 수동 학습 job 실패·재시도 상태 및 이력 표시, 실패 재시도 연결, 오래된 모델/에이전트 참조가 무관한 설정 저장을 막지 않도록 변경.
- 모델 다운로드 정체/중단 대기, pause 후 진행률 및 Range 재개 경합을 개선. Hub 전체 탐색과 실제 GGUF/MLX 다운로드 옵션을 구분하고 MLX 메타데이터 가드를 추가.
- 채팅 응답 아이콘을 화자 라벨로 정리. 연결 화면에서 GitHub·이메일·웹사이트 로그인 및 직접 MCP 설정 진입을 정돈. 이메일은 IMAP/SMTP 앱 비밀번호 방식이지 전체 Google OAuth가 아니다.
- 사이트 로그인 코드에 username 경로, 동일 CDP 평가의 HTTPS/호스트 검사 및 password 입력 타입 가드를 추가했다. TOTP 관찰 노출 우려로 자동 입력은 일시 차단했다.

## 가장 먼저 해결할 미완
- `desktop/src/api/site_logins.rs`는 username을 받지만 `desktop/src/engine/tools.rs` 도구 스키마는 여전히 password/totp만 안내한다. 계약을 일치시키고 TOTP 차단 상태를 UI/도구에도 정확히 반영할 것.
- `browser::tests` 최신 실행은 컴파일 269/271에서 요청에 따라 중단됐다. 재실행 후 HTTPS 정상·비HTTPS/다른 호스트 차단·password 타입·페이지 이동 경쟁, 금고→승인→입력 및 관찰/로그 노출을 가짜 자격증명으로 검증할 것. 실제 안전성은 아직 입증되지 않았다.
- MCP 저장→발견→승인→호출과 웹사이트 로그인 전체 흐름, 실제 계정 연결·메일 발송은 미검증. 실계정 권한·자격증명·발송은 별도 사용자 승인 없이 하지 말 것.
- 그룹 설정의 자동 학습·성공/취소 경로, 실제 9인 대화, 도구·추론 설정, branch1 기능 이식 전체는 미검증. UI가 실패를 숨기지 않는지 서버 결과와 함께 확인.
- 음성 입력/대화, 자연스러운 TTS, 설정 적용, PC↔모바일 동기화 및 서버, 12종+확장 MD·능동 학습/스킬·자율 작업은 별도 구현 상태와 E2E 확인 필요. Monday 음성 엔진은 발견되지 않았다.
- 토큰·캐시 적중률과 성능은 실측 전이다. 호출 수, 실제 입력/출력/캐시 토큰·비용과 품질을 비교해 최적화하고 추정치를 보장으로 표현하지 말 것.

## 확인된 범위와 한계
- 변경 전후 여러 단계에서 web typecheck, frontend-fast, Vite build가 통과했다. 최종 커밋 전체 E2E/설치판 검증을 뜻하지 않는다.
- 다운로드 Rust 테스트 5/5 및 부분 파일 Range fixture, 재개 경합 테스트 통과. 격리 GUI에서 Qwen2.5 0.5B GGUF 다운로드·pause/resume·실행 후 두 턴 텍스트 응답 확인. 품질/성능 일반화 불가.
- 그룹 수동 학습의 실제 실패와 재시도 이력 및 stale 참조 저장은 격리 DB/UI에서 확인했다. 성공·자동 학습은 확인하지 않았다.
- MCP 모듈 테스트 10/10, 이전 browser 테스트 14/14 및 비HTTPS 차단 fixture 통과. 이후 password 가드 변경은 재검증 필요.
- 격리 서버 `127.0.0.1:55123`과 별도 llama-server가 남아 있을 수 있다. 데이터는 `/tmp/dominion-hub.qVX9OT`이며 사용자 데이터가 아니다. 재개 시 프로세스와 경로 확인.
- 설치 앱의 기존 DFlash GGUF 실행은 tokenizer 메타데이터 오류로 실패했으며 앱 안내는 엔진 문제로 오진했다. 원인과 자동 선택·진단을 다시 검증할 것.
- 실제 계정 연결, 자격증명 입력, 메일 발송, 결제, 배포는 하지 않았다. 브라우저 TTS만 제한적으로 들었으며 음성 대화 전체 검증이 아니다.

## 2027-01-02 재개 진행 (같은 세션)
- **fill_secret 계약 정합 완료**: `desktop/src/engine/tools.rs`의 `fill_secret` 스키마 enum을 `["username","password"]`로 바꾸고 설명에서 TOTP 자동 입력이 보호 검증 전까지 중지됨을 명시(기존에는 password/totp만 안내). `fill_secret_tool`은 계속 `totp`를 명시적 오류로 차단. 테스트 `fill_secret_schema_matches_username_password_contract_and_hides_disabled_totp` 추가.
- **사이트 로그인 UI 반영**: `SiteLoginsPanel.tsx` 안내문·목록 배지·TOTP 입력 라벨에 "자동 입력 중지(보호 검증 전)" 표시, TOTP 비밀키는 금고에 암호화 저장됨을 명시.
- **검증**: `browser::tests` **14/14 통과**, `site_logins` 테스트 2/2, MCP 테스트 18/18, desktop web typecheck/build + frontend-fast 42 통과. (실계정 로그인·메일 발송은 하지 않음 — 승인 필요한 범위)
- **남은 미완**: MCP 저장→발견→승인→호출과 사이트 로그인 금고→승인→입력의 실제 E2E(가짜 자격증명/격리 환경), 그룹 자동 학습·9인 대화, PC↔모바일 동기화는 이번 세션에서 문서·기억·API키·릴레이 실기기 검증 완료(별도 HANDOFF.md 및 desktop/docs/HANDOFF.md 기록).

## 2027-01-02 사용자 정정 — 연동 범위·에이전트·세션·그룹방과 다음 계획
- **기준 설계**: `origin/design/portable-harness-v2`의 `docs/PORTABLE-HARNESS-V2.md`(+ `portable-harness-v2.cases.json`)를 확인했다. 우선순위는 설계의 Phase 0(PC가 제대로 굴러간 뒤 모바일 연동 확장): 모델 로더 draft 단독 선택 차단, PC 전용(localOnly) 요청의 외부 제공자 재중계 차단, 기존 대화·그룹·로그인·음성·도구 승인 회귀 시험.
- **사용자 정정 사항**
  1. 연동은 채팅만이 아니라 **에이전트(비서) 단위**로: 페르소나(SOUL/지침), 모델·스킬 설정, 사이드 대화 세션까지 PC↔폰이 같은 것으로 이어져야 한다.
  2. 기존 9개 에이전트(`desktop/personas`: ainz, albedo, aura, cocytus, demiurge, mare, pandora-actor, sebas, shalltear)는 별도 "에이전트 모드"가 아니라 **각자 페르소나를 가진 비서로 대체**한다.
  3. 대화 세션은 메인 1개가 아니라 **비서별 사이드 대화 세션** 구조. 사이드에서 대화할 때마다 새 세션을 추가하지 말고 **그 비서와의 기존 스레드를 계속 이어간다**(메시지/작업마다 세션 추가 금지).
  4. **그룹방은 카톡 단톡방처럼 초대해서 구성**한다.
- **현재 코드와의 차이(확인함)**
  - `desktop/src/addons/integrations/tool_delegation.rs`: 위임마다 `session_id = uuid::Uuid::new_v4()`로 새 세션 생성.
  - `desktop/src/addons/operations/team_orchestrator.rs`: 팀 워커마다 `team:...:session:{i}` 새 세션 생성.
  - `desktop/web/src/components/TeamWorkflowPanel.tsx`: "사이드 채팅" 링크가 `job.input.sessionId`(그 작업 전용 새 세션)를 엶.
  - 모바일: `AssistantCatalog` 프리셋 5개(몽글·모모·루나·테오·하루)만 있고 PC의 9개 에이전트/페르소나/스킬/사이드 세션은 동기화되지 않음.
  - 이번 세션의 PC↔폰 연동은 문서 5종(SOUL/USER/MEMORY/SKILLS/DOCS)·구조화 기억·API키(양방향 암호화)·E2E 릴레이까지이며 에이전트/페르소나/사이드 세션은 미포함.
- **다음 작업 계획(순서)**
  1. **사이드 대화 지속 세션**: 위임/팀 작업의 사이드 세션을 `(상위 대화, 비서)` 단위의 안정 세션으로 재사용하고 `TeamWorkflowPanel` 링크가 그 세션을 열도록 변경. 작업별 새 세션 생성 금지(작업 메타·워크트리는 작업 단위 유지). `side_chat`/위임/팀 회귀 시험.
  2. **에이전트=비서 모델**: 9개 에이전트를 페르소나 가진 비서로 대체하고, 이름·페르소나(SOUL)·모델 설정·스킬·사이드 세션을 동기화 계약에 포함해 폰 캐릭터/비서로 매핑(프리셋 대체).
  3. **그룹방 초대 모델**: 방 생성 후 비서/사람을 초대하는 카톡 단톡방 방식으로 정리.
  4. **설계 Phase 0 선행**: 모델 로더 draft 단독 선택 차단 + PC 전용 요청 외부 제공자 차단(`resolve_route` localOnly)과 회귀 시험.
- **이미 완료·커밋**: `fill_secret` 계약/TOTP 안내(`0836c42`, main `56cc59500`), 폰→PC API 키 업로드·문서 27개 이관(app main `0531041a3`·`56cc59500`), PC↔폰 identity 5종·구조화 기억·API키 양방향·E2E 릴레이 실기기 검증(branch1 `591de89ec`).

## 2027-01-02 구현 상태 구분 (같은 기준으로 정리)
아래는 "구현·검증됨 / 부분 구현(요구와 어긋남) / 미구현"을 같은 형식으로 구분한 현재 기준선이다. 검증 안 된 것은 구현으로 표기하지 않는다.

### 구현·검증됨
- PC↔폰 identity 문서 5종(`SOUL/USER/MEMORY/SKILLS/DOCS`) 양방향 LWW op-log 동기화 — Galaxy S25 실기기 왕복, 테스트 통과.
- 폰 구조화 기억(`MemoryItem`) ↔ PC MEMORY 양방향 동기화(추가·수정·삭제·tombstone) — 실기기 검증, 테스트 5개.
- API 키 종단간 암호화 동기화: PC→폰 pull(복구 키 Crockford 56자+체크섬), 폰→PC 업로드(push, PC provider 신규/갱신), 키 회전·불일치 감지 — 폰 UI 업로드·ledger `phone:*` 생성 실기기 확인, provider import 단위 테스트.
- 자체 호스팅 릴레이(`dominion relay`) + E2E 봉투(기기 토큰 해시 파생 키, ChaCha20-Poly1305, AAD reqId, 신선도·재전송 캐시, 화이트리스트 전달) — 엔진 loopback 바인드 상태에서 실기기 양방향 검증.
- `fill_secret` 계약 정합(스키마 `username/password`, TOTP 자동 입력 중지 명시) + 사이트 로그인 UI 안내 — 테스트·브라우저 테스트 14/14·MCP 18/18.
- branch1 문서 md 27개 `desktop/docs` 이관, PC 위임/팀 작업의 상위 대화 문맥 공유(`side_chat.rs`, 1,800자 발췌).

### 부분 구현 (요구와 어긋남)
- **에이전트/비서**: PC에 9개 페르소나 에이전트(ainz~shalltear, `desktop/personas`)와 AGENT 레코드는 있으나 별도 에이전트 모드로 남아 있고, "페르소나 가진 비서로 대체"되지 않음. 폰에는 프리셋 5개(몽글·모모·루나·테오·하루)만 있고 페르소나·모델·스킬 설정은 동기화되지 않음.
- **사이드 대화**: 상위 대화 문맥 공유는 있으나 `tool_delegation.rs`는 위임마다 UUID 세션, `team_orchestrator.rs`는 작업마다 `team:...:session:i`를 새로 생성 → 비서별 지속 세션 요구와 어긋남. `TeamWorkflowPanel` 사이드 링크도 작업 전용 세션을 엶.
- **장기기억 MD**: PC `notebook.rs`에 12종+ 문서(SOUL/USER/AGENTS·MEMORY/GOALS/LEARNING·프로젝트 5종·skills/*/SKILL.md)와 리비전·복원은 구현됨. 폰은 5종 요약 문서 + 구조화 기억만 동기화되고 나머지 문서·스킬 본문·리비전은 미동기화.
- **그룹방**: PC 방 기능은 있으나 "카톡 단톡방처럼 초대" 모델로 정리되지 않음.

### 미구현
- 에이전트(비서) 정의·페르소나(SOUL)·모델/스킬 설정·사이드 세션의 PC↔폰 동기화 및 폰 프리셋 대체.
- 비서별 지속 사이드 대화 세션(작업/메시지마다 새 세션 금지) 구현과 기존 세션 마이그레이션.
- 카톡 단톡방식 그룹방 초대 모델(PC·폰).
- 설계 Phase 0: 모델 로더 draft 단독 선택 차단(현재 desktop 모델 로더에 draft 개념 없음), PC 전용(localOnly) 요청의 외부 제공자 재중계 차단(`resolve_route`가 `dominion/free-auto`에서 외부 provider 선택 가능).
- 설계 `shared/turn-policy` 공통 판단 코어(PC/JNI/WASM), 엔진 어댑터/호환성 목록·서명 업데이트, `/v2/changes` 변경 로그 동기화.
- MCP 저장→발견→승인→호출·사이트 로그인 금고→승인→입력의 가짜 자격증명 E2E, 그룹 자동 학습·9인 실제 대화, 토큰·캐시 적중률 실측.

## 2027-01-02 패러다임 전환 — 이 문서의 지위
- 이 문서와 `skydive/astra-pc-fix` 브랜치는 **구 패러다임(스카이다이브/Astra PC 이식) 기록**이다. 더 이상 이 브랜치를 기준으로 작업하거나 체리픽하지 않는다.
- 현행 기준은 `main` + `origin/design/portable-harness-v2`의 `docs/PORTABLE-HARNESS-V2.md`이며, 제품 구조는 **비서(에이전트=페르소나) 중심**이다: 비서별 사이드 대화는 지속 세션 1개, 그룹방은 초대 방식, 연동은 채팅이 아니라 비서(페르소나·모델·스킬·세션) 단위.
- 이후 구현·커밋은 `dominion-app`은 `main`에, `dominion-branch1`은 `origin/branch1`에 직접 한다. 이 문서의 앞선 체크포인트·미완 목록은 역사 기록으로만 보존한다.
- 2027-01-02 구현 1단계(비서 체계): 위임·팀 작업에 `(상위 대화, 비서)` 키의 지속 사이드 세션(`side_chat::session_id/ensure_session`)을 만들어 job.input `sideSessionId`로 전달, `TeamWorkflowPanel` 사이드 채팅 링크가 이 세션을 열도록 변경(실행 세션은 예산·워크트리 격리 유지). branch1·desktop 동일 적용, side_chat/tool_delegation/team_orchestrator 테스트·web typecheck/build 통과. 비서 정의/페르소나/세션 동기화와 초대형 그룹방은 다음 단계.

## 2027-01-02 사용자 정정 — 폰 비서=내 로컬 비서 전체, 유료/상품 요소 제거
- 폰 기본 프리셋(몽글·모모·루나·테오·하루 같은 자체 캐릭터)은 쓰지 않는다. PC 로컬에 있는 비서/페르소나(Overlord 9인: ainz, albedo, aura, cocytus, demiurge, mare, pandora-actor, sebas, shalltear 포함)를 전부 폰으로 불러와 비서로 쓴다(동기화 시 전원 반영).
- 무료 앱이므로 젤리·티켓·플랜·크레딧·상점/구매처럼 유료·상품성 요소는 걷어낸다. 기존의 불필요한 기능·화면도 정리한다.
- 지향점: 글로벌 기준, OpenClaw처럼 많이 내려받는 앱. 비서/페르소나·스킬을 공유·설치할 수 있는 개방형 구조로 확산.
- 다음 구현 순서: ① PC 에이전트/페르소나 정의를 폰으로 동기화해 폰 비서 목록을 PC 비서 전체로 대체(프리셋 제거) ② 젤리/플랜/크레딧/티켓 등 유료·상품 UI·로직 제거 ③ 비서/스킬 공유·설치(OpenClaw식) 기반 마련.
- 2027-01-02 진행(비서 체계 1/3): PC `/v1/pc/sync` 응답에 `agents`(활성 비서/페르소나: id·name·description·color·avatarUrl·aliases·role·model·persona) 추가 — branch1·desktop 반영·테스트 8/8. 폰이 이 목록으로 프리셋을 대체하는 클라이언트 작업, 젤리/유료 요소 제거(2), 비서/스킬 공유·설치(3)는 다음 작업.
- 2027-01-02: 웹 i18n의 `agents.create`/`agents.new` 메뉴명을 "AI 비서 추가"(Add AI assistant)로 변경. **미완**: 폰이 PC `agents` 목록(persona·avatarUrl·color)을 받아 프리셋을 대체하고 PC 아바타 아이콘을 그대로 표시하는 클라이언트 구현, 젤리/유료 요소 제거(2), 공유·설치(3).
- **세션 생성 금지 규칙**: 채팅창 종료·비서 전환·재접속 시 새 세션을 만들지 않는다. 사이드 대화는 `(상위 대화, 비서)`당 지속 세션(`side-<hash>`)을 열고 닫아도 같은 세션을 다시 연다. 새 세션은 사용자가 명시적으로 새 대화를 요청할 때만. 폰 클라이언트의 비서/사이드 대화 구현도 이 규칙을 따른다.
- **지속성 요구**: 세션 종료·전환·재시작·비서 변경에도 대화·진행 작업·결정이 반드시 이어진다. 장기기억 압축 요약과 자동 메모리 저장(notebook MEMORY/GOALS/LEARNING/PROJECT/DECISIONS/TASKS + memory)을 통해 다음 세션/비서가 맥락을 이어받도록 PC부터 구현한다(수동 저장 의존 금지).
- 2027-01-02: 위임 작업 완료 결과를 비서 지속 사이드 세션에 1회 기록(`side_chat::append_outcome`)하도록 연결 — 사이드 채팅을 닫았다 열어도 작업 내용이 남고 같은 비서와 계속 대화. branch1·desktop side_chat 테스트 5/5.
- 2027-01-02: 팀 워커 결과도 `side_chat::append_outcome`으로 각 비서 지속 사이드 세션에 1회 기록(중복 방지) — branch1·desktop.
- 2027-01-02: `/v1/chat/completions` `localOnly:true` 지원 — `resolve_route` 후보를 `local:true` provider로 제한, free-auto 하네스 경로에 로컬 providerId/model 고정, 로컬 없으면 외부 API 대체 없이 오류(engine_chat 10/10). branch1·desktop.
- **모델 자유도 원칙**: 비서·대화·턴별로 다른 모델/같은 모델/번갈아 쓰기 모두 허용. 전역 단일 모델 강제·과도한 제한 금지. draft 단독 차단은 보조 draft 파일에만 한정, localOnly는 PC 전용 요청 범위 제한일 뿐 PC 사용자 모델 선택을 제한하지 않음.

## 2027-01-02 PC 지속성 이식
- branch1 5cb0d3242 기반. 명시적 목표·후속 작업·결정을 메시지와 원자적으로 예약하고 턴 종료, 세션/비서 전환, 창 종료, 보관, 서버 시작에 재처리. desktop의 conversation_notebook GOALS/MEMORY와 기존 리비전을 사용한다. 압축 요약도 해당 비서 범위에 저장. 사이드 대화는 동일 비서와 기존 모델 선택 유지.
- 두 PC 소스의 tsc --noEmit 및 rustc typed HIR 검사 통과. 폴더 생성 금지로 실행 파일 재빌드·Rust 테스트·신규 4317 경로 검증 보류. 폰 미변경.
- 2027-01-02 branch1 6c0530671 이식. 기존 비서 대화 재개, 그룹 초대, 이름·지침 JSON 검토 후 설치(스킬 초안), PC 결제 제거, 명명된 목표·결정 정정. desktop tsc·웹 빌드·Node 55건·Rust 테스트 포함 MIR 검사 통과. 4317은 branch1 웹만 갱신, Rust 실행과 기기 간 작업 재개 미검증.
