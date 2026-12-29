# DOMINION v1.0.0 — PC·Android 한 세트 릴리즈 노트

기준일: 2026-12-30

## 버전 대응표

| 제품 | 버전 | 확인 위치 |
|---|---|---|
| PC 본체 (`desktop/`) | **v1.0.0** | `desktop/Cargo.toml`, `desktop/Cargo.lock`, `desktop/src-tauri/Cargo.toml`, `desktop/src-tauri/Cargo.lock`, `desktop/src-tauri/tauri.conf.json`, `desktop/web/package.json`, `desktop/web/package-lock.json` |
| Android (`client/`, `com.dominion.mobile`) | **versionName 1.0.0 / versionCode 1** | `client/build.gradle.kts` |

## 사용자에게 보이는 변경

- **1:1 개인 비서 중심 UI**: 기본 내비게이션과 대화 화면에서 그룹 대화(멀티 에이전트 룸) 진입점을 제거했습니다. 기존 룸 페이지·백엔드 코드는 삭제하지 않았지만 기본 UI에는 노출되지 않으며 `#/rooms`는 대화 화면으로 돌아갑니다.
- **개발자 지표 숨김**: 기본 대화 화면의 세션 사용량/토큰·캐시 지표와 답변별 실행 사용량 패널을 제거했습니다. 홈 화면의 실행 콘솔·네이티브 에이전트 패널은 **설정 → 고급 설정 보기(고급 · 개발자 도구)** 안으로 이동했습니다.
- **집 PC 연결(로컬 엔진 모드, Android)**: 가입 없이 홈 PC의 DOMINION 엔진에 연결합니다.
  - 1회용 QR(`dominion-pair/v1`) 스캔·사진에서 읽기·주소/코드 직접 입력·
  - PC에서 발급한 주소+기기 토큰 수동 입력·
  - `GET /api/health` 베어러 확인, 60초 세션 프로브, 401 `revoked`/`unauthorized` 시 저장 세션 제거, 오프라인에서는 세션 유지.
- **엔진 API(PC)**: 공개 리스너(`127.0.0.1:4317`)에 `/api/health`(베어러 선택 검증) · `POST /api/pair/start` · `GET /api/pair/status` · `POST /api/pair/revoke` · `POST /v1/chat/completions`를 추가했습니다. 별도 관리 리스너(`127.0.0.1:4318`, `DOMINION_ADMIN_PORT`로 변경 가능, Serve 비노출)에 `/api/pair/code` · `/api/engine/devices/token` · `/api/pair/pending` · `/api/pair/approve` · `/api/engine/devices` · `/api/engine/devices/{device_id}/revoke`를 추가했습니다.
- **보안**: 페어링 코드·폴 토큰·기기 토큰은 SHA-256 해시로만 저장하며 평문 기기 토큰은 승인 직후 첫 상태 응답 1회에만 전달됩니다. QR에는 `pair_` 코드만 들어갑니다. 공개 리스너에는 관리 라우트가 등록되지 않아 Serve 경로로 호출하면 404입니다.
- **PC 휴대폰 연결 화면(desktop web)**: 사이드바 `휴대폰 연결`에서 새 연결 코드/QR 생성, 승인 대기 목록 승인·거부, 연결된 기기 목록·연결 해제, 고급용 수동 기기 토큰 1회 발급을 처리합니다(관리 리스너 `127.0.0.1:4318` 호출, QR은 `qrcode` 패키지로 로컬 렌더링).
- **소비자용으로 단순화**: 설정 사이드바 기본 항목을 대화·휴대폰 연결·설정으로 줄이고, 대시보드·모델·에이전트·연결·메모리·실행 기록은 `고급 도구 보기` 접힘 안으로 이동했습니다. 설정 헤더의 브랜치·커밋 배지도 제거했습니다.
- **앱 내 로컬 AI 자동 설치(원클릭)**: 외부 로컬 엔진이 없을 때 첫 대화 화면에서 `로컬 AI 자동 설치 후 시작`을 누르면 엔진이 ① 이 PC에 맞는 추론 엔진(llama.cpp/MLX)이 없으면 앱이 직접 설치하고, ② Hugging Face 카탈로그에서 현재 여유 메모리에 맞는 일반 대화 모델(불필요한 보조 파일·비정상/역할극 변형 제외)을 골라 다운로드하고, ③ 모델을 실행해 `dominion-native` Provider를 자동 등록한 뒤 대화를 시작합니다. 다운로드 진행률·오류·재시도를 표시합니다.
- **로컬 추론 엔진 자동 감지**: 첫 대화 화면(Provider 미설정)에서 `GET /api/local-runtimes`로 이 PC의 OpenAI 호환 로컬 서버(Splash 8000, Strata 8080, Ollama 11434, LM Studio 1234)를 자동 감지해 `/v1/models` 모델 목록과 함께 보여주고, 모델 버튼 한 번으로 로컬 Provider를 등록·선택합니다. 감지 실패 시에도 대화는 막지 않고 다시 찾기/클라우드 설정 안내를 제공합니다.
- **Serve 자동 준비**: `새 연결 코드 만들기` 시 443 포트가 비어 있으면 PC가 `tailscale serve --bg <포트>`를 자동 실행해 `.ts.net` 주소를 준비합니다. 443에 다른 서비스가 이미 연결된 경우 덮어쓰지 않고 안내합니다(기존 Serve/Funnel 설정 보존, Funnel은 사용하지 않음).
- **라이선스**: 저장소 루트에 MIT `LICENSE`를 추가했습니다.

## Android 전송 보안 결정 (TAILSCALE-PLAN Step 3)

- `AndroidManifest.xml`의 `android:usesCleartextTraffic="true"`를 **유지**합니다.
- 대신 앱의 단일 관문 `EngineUrlPolicy`가 모든 엔진 요청 URL을 검사합니다.
  - `http://`는 RFC1918 사설 IPv4 + 명시 포트 + 사용자가 고급 설정에서 LAN 허용을 켠 경우에만 허용합니다.
  - tailnet CGNAT(`100.64.0.0/10`)·공인 IP·일반 도메인의 평문 `http`, `ws://`/`wss://` 입력, userinfo·쿼리·프래그먼트·제어문자·200자 초과는 항상 거부합니다.
  - `https://*.ts.net`(포트 없음/443)만 QR 기본 등급이며, 사용자 지정 HTTPS 도메인은 수동 입력 경로에서만 허용합니다.
  - 이 규칙은 `EngineContractTest`로 고정했습니다.

## 출시 전 보안·UX 체크리스트 반영 (2026-12-30)

- **Windows 엔진 원클릭 설치**: `llama_release_suffix()`에 `windows/x86_64`·`windows/aarch64` CPU 자산 추가, 최근 llama.cpp 릴리스 중 자산이 있는 릴리스를 선택하고 NVIDIA GPU 감지(`nvidia-smi`) 시 CUDA 12.4 x64 + 일치하는 cudart 런타임을 함께 받아 `tar`/PowerShell `Expand-Archive`로 풀어 DLL·EXE를 `bin/`에 배치한 뒤 `llama-server --version/--help`로 실행 확인. 자산 선택 단위 테스트 3개 통과. (실제 Windows 머신 실행 검증은 미실행)
- **LiveKit 기본 시크릿 제거**: 하드코딩 기본값 삭제. `DOMINION_LIVEKIT_SECRET` 환경값이 없으면 최초 사용 시 CSPRNG 32바이트를 생성해 vault(`livekit:secret`, 봉인 저장)에 보관·재사용. 테스트로 서명 토큰이 저장된 랜덤 시크릿과 일치함을 확인.
- **모바일 `/v1` 로컬 store 연동**: `tasks`(goal), `schedules`(automation), `memories`(memory, `character_id` 필터·활성 항목), `connections`(provider·channel, connect/disconnect로 enabled 토글), `vault`(vault), `transactions`(transaction), `notifications`(notification + pending approval)를 실제 SQLite 레코드 조회/변경으로 연결. `/v1/*`는 기존 호스트 가드 유지로 로컬 호스트 외 전달 시 403(공개 노출 없음) 확인.
- **PC 금고 키 OS 보안 저장소**: macOS Keychain(`security` CLI, 서비스 `kr.dominion.desktop.vault`, 계정 `master-key`) / Windows Credential Manager(`CredWriteW`·`CredReadW`, `windows-sys` 타깃 의존성)에 마스터 키 저장. 기존 `secret.key`는 최초 이관 시 OS 저장소로 가져오고 평문 파일 삭제, OS 저장소 실패 시에만 파일 폴백. 금고 회전 시 OS 저장소 동기화. 새 설치에서 `secret.key` 미생성·재시작 후 시크릿 복호화·파일 마이그레이션을 실제 엔진 바이너리로 검증(임시 전용 키체인 서비스 사용 후 삭제). Keychain/Windows API 모듈 컴파일 확인, 단위 테스트 통과.

## 사이트 로그인 금고 · 이메일(IMAP/SMTP) 추가 (2026-12-30)

- **사이트 로그인 금고 + `fill_secret`**: `site_login` 레코드에 `site`(호스트 정규화), `username`, `password`(Vault ChaCha20-Poly1305 봉인), `totp_secret`(선택·봉인), `updated_at` 저장. `GET/POST /api/site-logins`, `DELETE /api/site-logins/:id`는 비밀번호·TOTP를 절대 반환하지 않고 `hasPassword`/`hasTotp`만 노출. 설정 화면(`SiteLoginsPanel`)에서 추가·수정·삭제(비밀번호 마스킹 입력, 평문 조회 없음).
  - `fill_secret(site, field, selector)` 도구: 현재 페이지 호스트가 저장된 `site`와 정확히 일치할 때만 `password` 또는 현재 6자리 `totp`(RFC 6238 HMAC-SHA1)를 지정 입력창에 주입하고 제출은 하지 않음. 호스트 불일치 시 복호화·주입 거부, 도구 결과/로그/모델 컨텍스트에 비밀값 미포함, 승인 필요(Payment 위험 등급).
- **이메일 IMAP/SMTP**: Gmail·네이버 메일·Outlook 프리셋(IMAP 993 TLS, SMTP 465 TLS/587 STARTTLS). 앱 비밀번호는 Vault에 봉인 저장(`mail_account`), `POST /api/mail/account` 저장 전 실제 IMAP 로그인+SMTP 인증 테스트, `POST /api/mail/test` 연결 테스트(저장된 비밀번호 재사용 가능), `DELETE /api/mail/account` 해제. 실패 사유는 쉬운 한국어로 반환. 설정 화면(`MailPanel`)에 연결·테스트·해제 UI와 앱 비밀번호 안내.
  - 도구 `mail_search`/`mail_read`(읽기 전용), `mail_draft`(로컬 초안 저장, 발송 안 함), `mail_send`(SMTP 실제 발송, 승인 필요·명시 요청/확인 시에만). 메일 제목/본문 인코딩과 RFC2047 헤더·MIME 텍스트 디코딩 처리.
- **확인한 것**: 사이트 로그인 API 생성·수정·삭제 및 저장소에 평문 비밀번호/TOTP 미존재 확인, TOTP RFC 벡터 단위 테스트, web 계약 테스트·typecheck·build·native-ux 통과, Gmail IMAP TLS 실제 접속에서 잘못된 앱 비밀번호가 한국어 인증 오류로 매핑되고 비밀번호가 응답에 없음 확인.
- **미확인(명시)**: 실제 유효한 앱 비밀번호로 메일 검색·읽기·초안·발송 전체 왕복은 자격증명이 없어 미실행. 실제 Chrome 페이지에서 `fill_secret` 주입·TOTP 자동 입력은 브라우저 자동화로 미실행(단위/경로 검증만). 사용자 요청에 따라 3번 검증 항목 전체는 생략.

## Google Play 제출 체크리스트

- **버전**: `versionName "1.0.0"`, `versionCode 1`. 업로드 키·Play 앱 서명은 저장소 밖(Play Console/CI 비밀)에서 별도 설정합니다.
- **Data safety**: 로컬(집 PC 직결/Tailscale Serve) 모드에서는 개발자 서버로 데이터를 전송하지 않습니다. DOMINION Cloud 옵션을 사용할 때만 Google 로그인과 Cloudflare(`cloud-relay`)로 요청이 전송됩니다.
- **권한·백업**: 새 dangerous 권한을 추가하지 않았습니다(기존 INTERNET·CAMERA 사용). `allowBackup="false"` 유지.
- **문의·개인정보**: Play 등록 연락처 예: `support@dominionai.kr`, 개인정보처리방침 `https://dominionai.kr/privacy.html` (2026-12-30 HTTP 200 확인). 전화번호·실명 등 개인 연락처는 스토어에 노출하지 않습니다.
- **무료·오픈소스**: 앱·저장소는 MIT. 서버 무료 추론은 공급자 무료 한도 내에서만 제공하며 유료 자동 결제를 사용하지 않습니다. 스토어 문구에 "무료"를 보장처럼 쓰지 않습니다.
- **실기기 확인 필요**: Android 12(minSdk 32) 1대 + 최신 1대에서 Step 1·2 수용 기준(수동 URL+토큰 연결, QR 페어링, PC 승인, 해제 후 401)을 실기기로 재확인해야 합니다.

## 검증 상태 (2026-12-30)

| 항목 | 결과 |
|---|---|
| desktop web 계약 테스트 15종, typecheck, build, `test:frontend-fast` | 통과 |
| desktop SDK 테스트 21개 | 통과 |
| desktop Rust 테스트(core/algorithms/harness/agent-sdk/events/jobs/worker check/e2e) + 아키텍처·릴리즈 계약 검사 | 통과 |
| 새 엔진 페어링·채팅 브리지 Rust 단위 테스트 12개 | 통과 |
| `native-ux.browser.mjs` 브라우저 스모크 | 통과 |
| 실제 엔진 바이너리 + 관리/공개 포트 수동 HTTP 검증(토큰 발급→health 인증→QR 시작/승인/1회 토큰→재사용 409→재조회 410→공개 포트 관리 라우트 404→revoke 후 401 revoked) | 통과 |
| Android `:client:assembleDebug :client:testDebugUnitTest` (JVM 233개, 새 엔진 테스트 18개 포함) | 통과 (debug APK 생성) |
| `check-release-contract.mjs` (v1.0.0) | 통과 |
| Android emulator instrumentation (`scripts/android-emulator-check.sh`, AVD Android 15 arm64) | 통과 (11 tests, `.app` 진입 화면 `EngineConnectScreen` 캡처 확인) |
| 실제 Tailscale Serve(`https://gim-yeonsuui-macbookpro-2.tail931e92.ts.net`) 경유 E2E: health 최소/베어러, 공개 `/api/pair/approve` 404, QR start→pending→approve→토큰 1회→410, Bearer 채팅 200(mock provider), revoke→401 revoked | 통과 (테스트 후 Serve 443 설정 원복, 기존 11434/9119 유지) |
| PC 휴대폰 연결 화면 브라우저 E2E(코드 생성·QR 표시·승인·연결 해제·수동 토큰 발급) | 통과 |
| 로컬 추론 엔진 자동 감지 Rust 테스트 2개 + 실제 엔진 HTTP 검증(모의 Splash 8000 `/v1/models`) + 브라우저 원클릭 연결 검증 | 통과 |
| **앱 내 원클릭 설치 E2E** (실제 16GB M5 Mac, 브라우저): 첫 실행 → `로컬 AI 자동 설치 후 시작` → Hugging Face에서 GGUF 모델(4.2GB) 다운로드(약 2분) → llama-server 자동 실행 → `dominion-native` Provider 생성 → 실제 메시지 전송 → *"안녕하세요! 😊"* 응답 세션 저장 | 통과 |
| **실제 Splash 1.9.3 로컬 추론 E2E** (Homebrew 설치, Qwen3.6-35B-A3B-GGUF:UD-Q2_K_XL + DFlash2, 16GB M5): `/api/local-runtimes` 실제 감지 → 브라우저 원클릭 연결 → 실제 한국어 응답 생성·세션 저장(usage 1,271), 실제 Tailscale Serve HTTPS 경유 폰 API `/v1/chat/completions` 200·모델 id 일치·실제 응답 | 통과 |
| Serve 자동 준비 실기기 검증(빈 443 + 엔진 4319, `DOMINION_SERVE_URL` 없이 `/api/pair/code` 호출) | 통과: 443→4319 자동 등록·실제 HTTPS health 200, 기존 11434/9119 유지, 테스트 후 443 원복 |
| 소비자 UI 브라우저 검증(고급 도구 기본 숨김·토글 공개·휴대폰 연결 화면 이동) | 통과 |
| macOS 설치 파일 로컬 빌드 | 통과: `desktop/src-tauri/target/release/bundle/dmg/DOMINION_1.0.0_arm64.dmg` (서명 없음, arm64) |
| GitHub Actions Android CI (`android.yml` build + emulator 잡, commit `0f3f6b9` run 52562114261) | 두 잡 모두 성공 (7m29s) |
| Windows 설치 파일 (Desktop release 워크플로 run 52561798714) | 성공: `DOMINION_1.0.0_x64-setup.exe`, `DOMINION_1.0.0_x64_ko-KR.msi`/`en-US.msi` (서명 없음) |
| GitHub Actions macOS 릴리즈 잡 | GitHub 러너가 시작 전 취소(3회 시도) — 로컬 macOS DMG 빌드·검증으로 대체 |
| 실제 실기기(Android 12·최신) 2대 + Tailscale 설치 검증 | 미실행 (실기기 없음) |
| Play 업로드 키·서명/Data safety 제출 | 미실행 (키·계정 필요) |

## 남은 출시 전 작업

1. 실제 tailnet에서 `tailscale serve --bg 4317` 구성 후 실기기 2대로 Step 1·2 수용 기준 확인(서버 쪽 Serve 경유 E2E는 완료).
2. Play 업로드 키·서명 구성 및 Data safety 폼 입력.
3. PC 설치 파일 서명/공증(예산 결정). macOS CI 러너는 시작 전 취소되어 로컬 빌드 DMG만 확인됨(Windows CI는 성공).
4. GitHub의 `docs/SET-LAUNCH-PLAN.md` 체크박스는 실제 배포·실기기 검증 후 갱신.
