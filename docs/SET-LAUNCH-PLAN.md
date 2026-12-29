# dominion-app 한 세트 출시 로드맵 (`SET-LAUNCH-PLAN`) — 초안 v1

- 대상 저장소: `hushmind3/dominion-app` (`main`)
- 이 문서는 **딥시크 / 코덱스에 그대로 붙여넣어 이어서 완성시키는 초안**이다. 확인한 사실과 아직 확인하지 않은 것을 구분해 적었다.
- 기준: 2026-12-30. `desktop/`은 `hushmind3/dominion` `branch1` 커밋 `14bad8135bc8b7d2906efb44817805638826708c`(v0.4.8) 추적 파일 643개를 플레이스홀더 정리해 옮긴 스냅샷([desktop/SNAPSHOT.md](../desktop/SNAPSHOT.md)).
- 관련 문서: [TAILSCALE-PLAN.md](TAILSCALE-PLAN.md) (집 PC Tailscale Serve + QR 페어링 `/api/pair/*` 명세 v1)

---

## 1. 한 세트 구조

| 폴더 | 제품 | 현재 내용 (소스에서 확인) | 비고 |
|---|---|---|---|
| `desktop/` | PC (macOS·Windows) | Rust 엔진(`src/`, `crates/`, `src-tauri/`, `tests/`, `benchmark/`) + React 웹 UI(`web/`) + TS SDK(`packages/sdk-typescript/`) + 구 Cloud Worker(`cloud/`) + 보조(`services/`, `personas/`, `assets/`, `scripts/`). 버전 `0.4.8` | 원본 `branch1` 스냅샷. `.github/`는 제외 |
| `client/` | Android (`com.dominion.mobile`) | Kotlin·Jetpack Compose 앱. `versionName "0.1.0-dev"` / `versionCode 1`, minSdk 32 / targetSdk·compileSdk 35 | 모바일 main 소스. 경로 그대로 유지 |
| `cloud-relay/` | 서버 (Cloudflare Worker `dominion-cloud`) | 계정·무료 추론·기기 relay(`/v1/devices/relay`)·푸시·음성. 마이그레이션 `0004`–`0015`, `wrangler.jsonc` | **최신 Worker. 배포는 이것만** |
| `phone-bridge/` | 서버 (Python) | 전화·SIP 브리지 (`gateway.py`, `phone_engine.py`, `worker.py` …) | |
| `voice-agent/` | 서버 (Python, LiveKit Agents) | 실시간 음성 에이전트 (`agent.py`, `voice_protocol.py` …) | |

**주의 — Worker 스냅샷이 둘이다.** `desktop/cloud/`는 `branch1` 시점의 같은 `dominion-cloud` Worker(마이그레이션 `0001`–`0002`, `wrangler.toml`)이고, 루트 `cloud-relay/`가 모바일 쪽 최신(마이그레이션 `0004`–`0015`, `device_relay.js`, `wrangler.jsonc`)이다. 둘을 각각 배포하지 말고 **하나만 고른다.** 이 계획의 서버 기준은 `cloud-relay/`다. `desktop/cloud/`는 `branch1`의 Cloud 연동(Google 로그인·Cloud 링크) 참고용 스냅샷으로 둔다.

---

## 2. 목표

**개인 연구용 저장소(`hushmind3/dominion` `branch1` · 비공개 `A-4`)과 완전히 분리된, 검증·출시용 한 세트를 완성한다.**

- 이 저장소의 `desktop/`·`client/`·`cloud-relay/`·`phone-bridge/`·`voice-agent/`만 수정한다. 원본 저장소(`dominion`, `A-4`)는 읽기만 하고 **커밋·푸시·수정하지 않는다.**
- 인프라 값은 전부 플레이스홀더다(`<D1_DATABASE_ID>`, `<CLOUDFLARE_ACCOUNT_ID>`, `<YOUR_LIVEKIT_SUBDOMAIN>`, `your-worker.your-subdomain.workers.dev`, `your-google-*-client-id.apps.googleusercontent.com`). 실제 비밀값·키를 커밋하지 않는다.
- 구현·빌드·테스트 통과·실기기 검증을 구분해 보고한다. 통과하지 않은 것을 통과라고 쓰지 않는다.
- **제품 범위는 1:1 개인 비서다.** 그룹 대화(여러 AI 모델이 한 방에서 대화하는 멀티 에이전트 룸)는 제품용(`dominion-app`)에 포함하지 않고 1:1 개인 비서 경험에만 집중한다. 그룹 대화는 개인 연구용 `dominion` `branch1`에만 남긴다. (토큰 소모·복잡도 절감, UI 단순화)

---

## 3. Phase 1 — `desktop/` CI 빨간불 정리 + 빌드/테스트 초록불

### 3.1 지금 빨간불인 것 (원본 `branch1` `14bad81` CI 실행 결과에서 확인)

| 워크플로 | 잡 | 결과 | 실패 지점 |
|---|---|---|---|
| Development Rust regressions | `chat-and-model-ui-contract` | fail | `web/tests/connections-ui.test.mjs:78` |
| Frontend design contract | `frontend` | fail | 같은 `web/tests/connections-ui.test.mjs:78` |
| Development Rust regressions | `windows-backend-and-frontend` | success | – |
| Development Rust regressions | 나머지 잡(`focused-rust-tests`, `end-to-end-runtime`, …) | cancelled (fail-fast) | – |

**원인은 하나다(테스트가 낡음, 제품 버그 아님).**
`web/tests/connections-ui.test.mjs:78`의 테스트 `opening GitHub device URL does not submit CLI confirmation prematurely`가 `web/src/components/ConnectedAccounts.tsx`에서 `navigator.clipboard.writeText`를 기대한다. 그런데 컴포넌트는 이미 공용 헬퍼 `copyText`(`web/src/utils/clipboard.ts`)를 import해 쓰고 있다(`ConnectedAccounts.tsx:6`, `:93`). 이 스냅샷에서 해당 테스트 파일을 직접 돌린 결과 **12개 중 11개 통과, 1개 실패**(위 테스트).

### 3.2 할 일

- [ ] `desktop/web/tests/connections-ui.test.mjs:78`의 기대를 새 구현에 맞게 고친다. 예: `copyText(` 호출과 `../utils/clipboard` import를 확인하도록 바꾸고, 클립보드 동작 자체는 `web/tests/clipboard.test.mjs`가 이미 검사하므로 중복 검사를 늘리지 않는다. **제품 코드(`ConnectedAccounts.tsx`, `clipboard.ts`)는 바꾸지 않는다.**
- [ ] 아래 3.3 명령을 **전부** 통과시킨다(빌드·타입체크 포함). 실패가 남으면 로그의 원인을 적고 고친다.
- [ ] `desktop/.github/`는 이 저장소에 없다(루트 `.github/workflows/`는 모바일 CI 3종만 실행). 그러므로 위 명령은 로컬/수동으로 돌려 증거를 남긴다. 워크플로를 이 저장소 CI로 옮기는 일은 Phase 3 이후 별도 판단.

### 3.3 검증 명령 (원본 워크플로 `ci.yml`·`frontend-design.yml`에서 그대로)

웹 계약 테스트(루트에서 실행, Node 24 기준이나 22에서도 `--experimental-strip-types`로 동작 확인):

```bash
npm ci --prefix desktop/web --no-audit --no-fund
cd desktop
node --experimental-strip-types --test web/tests/model-free.test.mjs
node --experimental-strip-types --test web/tests/model-hardware.test.mjs
node --experimental-strip-types --test web/tests/cloud-auth-flight.test.mjs
node --test web/tests/chat-stop-contract.test.mjs
node --experimental-strip-types --test web/tests/conversation-preferences.test.mjs
node --experimental-strip-types --test web/tests/connections-ui.test.mjs
node --test web/tests/frontend-standards.test.mjs
node --test web/tests/design-system-contract.test.mjs
node --test web/tests/chat-attachments.test.mjs
node --experimental-strip-types --test web/tests/model-vision.test.mjs
node --test web/tests/runtime-ux-contract.test.mjs
node --experimental-strip-types --test web/tests/team-outcome.test.mjs
node --experimental-strip-types --test web/tests/token-usage.test.mjs
node --experimental-strip-types --test web/tests/clipboard.test.mjs
node --experimental-strip-types --test web/tests/refresh-events.test.mjs
npm run typecheck --prefix web
npm run build --prefix web
npm run test:frontend-fast --prefix web
```

SDK:

```bash
npm install --prefix desktop/packages/sdk-typescript --no-audit --no-fund
npm test --prefix desktop/packages/sdk-typescript
```

Rust (원본 CI는 `macos-latest`에서 실행 — 주석에 "Linux is not a supported test target"이라 적혀 있음):

```bash
cd desktop
cargo test --locked -p dominion-core --lib
cargo test --locked -p dominion-algorithms --lib
cargo test --locked -p dominion-harness --lib
cargo test --locked -p dominion-agent-sdk
cargo test --locked --bin dominion events::tests
cargo test --locked --bin dominion api::jobs::scoped_listing_tests
cargo check --locked --bin dominion-worker
cargo test --locked --test e2e
node scripts/check-runtime-architecture.mjs
node scripts/check-release-contract.mjs
```

브라우저 스모크(원본 `browser-native-ux` 잡):

```bash
cd desktop && cargo build --locked --bin dominion && npm run build --prefix web
npx --prefix web playwright install --with-deps chromium
node web/tests/native-ux.browser.mjs
```

**완료 기준**: 3.1의 빨간불 2개가 원인인 테스트 1건이 수정되고, 위 명령이 모두 통과.

---

## 4. Phase 2 — `desktop/` ↔ `client/` 단일 API 규격 연결 (`/api/pair/*` · `/v1/chat/completions`)

**설계는 [TAILSCALE-PLAN.md](TAILSCALE-PLAN.md)가 정본이다.** 이 장은 그 문서를 이 세트 위치에 맞춰 요약하고, 스냅샷에서 **확인한 현재 상태**만 적는다.

### 4.1 확인한 현재 상태 (스냅샷 소스 기준)

| 항목 | 확인 결과 |
|---|---|
| desktop 엔진 바인드 | `src/bootstrap.rs:21` `TcpListener::bind(("127.0.0.1", config.port))`, `src/config.rs:43` 기본 포트 `4317`(`DOMINION_PORT`) → TAILSCALE-PLAN 예시 `4317`과 일치 |
| desktop `/api/health` | 있음 (`src/api/mod.rs:65` `system::health`) |
| desktop `/v1/*` 모바일 표면 | 있음 (`src/api/mod.rs:147~` `mobile::*`, "Pickle-compatible mobile surface (hushmind3/A-4)") |
| desktop `/api/pair/*` | **없음** (grep 0건) — 새로 구현 |
| desktop 인바운드 `/v1/chat/completions` | **없음** — `/api/chat`은 있음(`src/api/mod.rs:146`). 새로 브리지 필요 |
| client 엔진 모드 | **없음** — `CloudAccountRepository.kt:22` `CLOUD_ORIGIN = "https://your-worker.your-subdomain.workers.dev"`, `dapp_` 세션, `completeForMobile()`만 있음. `data/remote/engine/` 패키지 없음 |
| cloud-relay 기기 중계 | 있음(`cloud-relay/README.md`의 `/v1/devices/relay`, PC outbound long-poll). 로컬 모드와는 별개 경로 |

### 4.2 할 일 (TAILSCALE-PLAN §4.2~4.5, §5 Step 1→2 순서)

- [ ] **Step 1 (client, 수동 URL+토큰)**: TAILSCALE-PLAN §3.2의 `EngineContract`·`EngineConnectionStore`·`EnginePairingClient`(health)·`EngineConnectionRepository`와 `CloudAccountRepository` local 분기, `EngineConnectScreen`, Manifest `usesCleartextTraffic="true"`. §5 Step 1 체크리스트 그대로.
- [ ] **PC 공개 리스너(`127.0.0.1:4317`, Serve 노출)**: `GET /api/health`(Bearer 있으면 검증·없으면 최소 정보), `POST /api/pair/start`, `GET /api/pair/status`, `POST /api/pair/revoke`, `POST /v1/chat/completions`(Bearer `deng_`, 요청/응답 JSON은 `cloud-relay`의 `CloudCompletionRequest`/`CloudCompletionResponse`와 동일). 계약은 TAILSCALE-PLAN §4.2.
- [ ] **PC 관리 리스너(`127.0.0.1:4318`, Serve 비노출, 별도 리스너)**: `POST /api/pair/code`, `POST /api/engine/devices/token`, `GET /api/pair/pending`, `POST /api/pair/approve`, `GET /api/engine/devices`, `POST /api/engine/devices/{device_id}/revoke`. 계약은 §4.3. **공개 리스너에 관리 라우트가 있으면 안 된다** — Serve 경로로 `/api/pair/approve` 호출 시 404여야 한다.
- [ ] **실행 환경**: `tailscale serve --bg 4317` (`tailscale funnel` 금지). QR의 `url`은 `tailscale serve status`의 `https://<machine>.<tailnet>.ts.net`.
- [ ] **Step 2 (client, QR + `/api/pair/*`)**: `PairQrCodec`(기존 `ContactQr` 재사용), `EngineConnectScreen`의 QR 스캔·사진에서 읽기, 2초 폴링, `409/410/403/429` 처리.
- [ ] **보안 원칙**: 페어링 코드(`pair_`, TTL 300초, 1회용)와 기기 토큰(`deng_`, 43자)은 해시로만 저장, 평문은 승인 1회 응답에만. 로컬↔cloud 자동 fallback 금지. 토큰을 로그·QR·`StateFlow`·`toString`에 남기지 않는다.
- [ ] **검증**: `./gradlew :client:assembleDebug :client:testDebugUnitTest --no-daemon` + TAILSCALE-PLAN §5 Step 1·2의 수용 기준(실기기+PC). desktop은 Phase 1 Rust 테스트 + 새 핸들러 단위 테스트.

---

## 5. Phase 3 — Google Play(`dominion-app`) + PC 릴리즈(`v1.0.0`) 마무리 체크리스트

### PC 릴리즈 `v1.0.0`

- [ ] 버전 패리티: `desktop/Cargo.toml`, `desktop/src-tauri/Cargo.toml`, `desktop/src-tauri/tauri.conf.json`, `desktop/web/package.json`(+ lock 2개)을 `0.4.8` → `1.0.0`으로 올리고 `node scripts/check-release-contract.mjs` 통과.
- [ ] 설치 파일: 원본 `release.yml` 기준 macOS `aarch64-apple-darwin` `.app`/`.dmg`, Windows `x86_64-pc-windows-msvc` NSIS `.exe`. 현재 서명 없음(README에 OS 경고 안내 있음) — 서명/공증은 예산 결정 사항.
- [ ] 라이선스: `desktop/LICENSE` MIT 유지. **이 저장소 루트에는 라이선스 파일이 없다**(`LICENSE.livekit-agents`, `licenses/Kai-Apache-2.0.txt`만 있음) → 루트 `LICENSE`(MIT) 추가 검토. 서드파티 고지는 그대로 둔다.
- [ ] README/문서의 링크·clone 주소가 이 저장소(`hushmind3/dominion-app`, `desktop/`) 기준인지 확인.
- [ ] 개인정보: `desktop/PRIVACY.md`·[dominionai.kr/privacy.html](https://dominionai.kr/privacy.html) 링크 유효 확인.

### Google Play (`client/`, `com.dominion.mobile`)

- [ ] 버전: `client/build.gradle.kts` `versionName "0.1.0-dev"`/`versionCode 1` → 출시 값. Play 업로드 키·서명은 별도(현재 `android.yml`은 `A4_DEBUG_KEYSTORE_B64` 디버그 키로 Google 로그인 재현용).
- [ ] Data safety: 로컬(Tailscale/직결) 모드는 개발자 서버로 전송 없음, cloud 옵션을 쓸 때만 Google 로그인·Cloudflare 전송이라고 적는다(TAILSCALE-PLAN §5 Step 3과 동일).
- [ ] 권한·백업: 새 dangerous 권한 없음(INTERNET·CAMERA 기존), `allowBackup=false` 유지.
- [ ] 개인정보·CS 최소화: Play 등록 연락처 1개(예: `support@dominionai.kr`), 개인정보처리방침 URL 1개, 앱 내 문의 창구는 최소. 전화번호·실명 등 개인 연락처를 스토어에 노출하지 않는다.
- [ ] 무료 오픈소스: 앱·저장소는 MIT, 서버 무료 추론은 공급자 무료 한도 내에서만(유료 자동 결제 금지). 스토어 문구에 "무료"를 보장처럼 쓰지 않는다.
- [ ] `android.yml` 두 잡(`assembleDebug`+`testDebugUnitTest`, API 35 emulator) 통과, 실기기 최소 2대(Android 12 = minSdk 32, 최신 1대)에서 Step 1·2 수용 기준 재확인.
- [ ] PC·앱 한 세트로 릴리즈 노트 1개(버전 대응표: PC `v1.0.0` ↔ 앱 `versionName`).
- [ ] 제품 진입점에서 그룹 대화(멀티 에이전트 룸) 제외 확인 — `desktop/web/src/pages/Rooms.tsx`·`desktop/src/api/rooms/`·`desktop/web/src/App.tsx`의 `rooms` 모드 전환, `client/`의 룸 경로가 기본 UI에 노출되지 않게 한다(연구용 `dominion` `branch1`에만 유지).

---

## 6. 제품 원칙 (필수)

- **기본 화면에는 개발자용 지표를 노출하지 않는다.** `freshTokens`/`cachedPromptTokens` 같은 토큰 수, 컨텍스트/예산 숫자, `tok/s`, 내부 회차·디버그 정보는 일반 사용자 기본 화면에 두지 않는다. 필요하면 **설정 → 고급/개발자 옵션 안으로만** 숨기고, 기본 화면은 단순·직관적인 AI 비서 UI로 유지한다.
- **그룹 대화(멀티 에이전트 룸)는 제품에 넣지 않는다.** 여러 AI 모델이 한 방에서 대화하는 멀티 에이전트 룸 기능은 제품용(`dominion-app`)에서 제외하고 **1:1 개인 비서 경험에만 집중**한다. 토큰 소모·복잡도를 크게 줄이고 UI를 극단적으로 단순화하기 위해서다. 그룹 대화는 개인 연구용 `dominion` `branch1`에만 남긴다.

---

## 7. 딥시크 / 코덱스 복붙용 실행 프롬프트 (5줄)

```
desktop/은 hushmind3/dominion branch1(14bad81, v0.4.8) 스냅샷이다. docs/SET-LAUNCH-PLAN.md와 docs/TAILSCALE-PLAN.md를 읽고, 원본 저장소(hushmind3/dominion·A-4)는 건드리지 말고 이 저장소의 desktop/·client/만 수정해라.
Phase 1: desktop/web/tests/connections-ui.test.mjs:78의 낡은 `navigator.clipboard.writeText` 기대를 공용 copyText(web/src/utils/clipboard.ts) 기준으로 고쳐 chat-and-model-ui-contract·Frontend design contract를 초록으로 만들고(제품 코드는 그대로), SET-LAUNCH-PLAN 3.3의 web·sdk·rust 검증 명령을 모두 통과시켜라.
Phase 2: TAILSCALE-PLAN §4.2~4.3 계약대로 desktop 엔진(127.0.0.1:4317)에 /api/health 인증 옵션·/api/pair/{start,status,revoke}·인바운드 /v1/chat/completions와 관리 리스너(127.0.0.1:4318: /api/pair/code·pending·approve, /api/engine/devices)를 추가하고, TAILSCALE-PLAN §5 Step 1~2대로 client/에 집 PC 연결(수동 URL+토큰 → QR 페어링)을 붙여라.
규칙: 로컬↔cloud fallback 금지, pair_/deng_ 토큰은 해시로만 저장하고 로그·QR·toString에 원문 금지, 관리 포트는 Tailscale Serve 비노출, tailscale funnel 금지.
제품 원칙: 기본 화면에 토큰 수(freshTokens/cachedPromptTokens)·컨텍스트/예산 숫자·tok/s·내부 회차 같은 개발자용 지표를 노출하지 말 것(필요하면 설정→고급/개발자 옵션 안으로만), 그리고 그룹 대화(멀티 에이전트 룸) 기능은 제품에서 제외하고 1:1 개인 비서에만 집중해라(그룹 대화는 연구용 dominion branch1에만 남김). 실행한 명령과 통과/실패만 보고해라.
```
