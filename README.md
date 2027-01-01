# DOMINION App — PC(`desktop/`) + 모바일(`client/`) 한 세트

[![첫선 Verified Debut](https://cheotseon.com/expo/verified/entry-my82u2cf-023e0.svg)](https://cheotseon.com/expo/cert/CS-R1-E1408) [![선봄 출품작 · Exhibited on SEONBOM](https://seonbom.com/badge/personal-ai-assistant-invite-c-br3hy.svg)](https://seonbom.com/b/personal-ai-assistant-invite-c-br3hy?f=badge)

<p align="center"><img src="docs/images/dominion-architecture.png" alt="DOMINION Architecture — Your AI. Your Choice." width="760" /></p>

DOMINION의 **출시·검증용 한 세트 저장소**다. PC 본체(`desktop/`, Rust + Tauri, v0.4.8)와 Android 앱(`client/`, Kotlin·Jetpack Compose), 그리고 둘을 잇는 서버 구성요소(`cloud-relay/`, `phone-bridge/`, `voice-agent/`)를 한 곳에 둔다.

> 인프라 ID는 플레이스홀더로 치환됨 — 직접 배포 시 본인 Cloudflare/LiveKit 값 입력.

## 실제 앱 화면 — Android 베타

<p align="center">
  <img src="docs/images/mobile-menu.jpg" alt="DOMINION Android 앱 사이드 메뉴 — 채팅 · 연락처 · 탐색 · 보관함 · 나의 비서 · 설정" width="280" />
  &nbsp;&nbsp;
  <img src="docs/images/mobile-chat.jpg" alt="DOMINION Android 앱 채팅 + 이미지 인식" width="280" />
</p>
<p align="center"><sub>Android 앱(<code>client/</code>) 실제 화면 — 왼쪽: 사이드 메뉴 · 오른쪽: 채팅 + 이미지 인식</sub></p>

DOMINION은 **로컬 LLM**과 **내 API 키(BYOK)** 를 골라 쓰는 개인 AI 비서다. PC(`desktop/`)에서 로컬 모델이나 클라우드 API 키를 연결해 도구를 쓰는 에이전트를 돌리고, Android 앱(`client/`)은 내 DOMINION PC에 연결해 채팅·이미지 인식·음성 통화를 한 손에 쓴다.

- **PC 릴리스**: [hushmind3/dominion — releases/latest](https://github.com/hushmind3/dominion/releases/latest) (Windows `.exe` · macOS Apple Silicon `.dmg`)
- **모바일 베타 (Android)**: [hushmind3/dominion-app — releases](https://github.com/hushmind3/dominion-app/releases)

## 폴더 구조

| 폴더 | 제품 | 내용 | 시작 문서 |
|---|---|---|---|
| `desktop/` | PC (macOS·Windows) | Rust 엔진 + Tauri 데스크톱 + React 웹 UI. v0.4.8 (643개 파일) | [desktop/README.ko.md](desktop/README.ko.md) · [v0.4.8 기준 메모](desktop/SNAPSHOT.md) · [desktop/docs/DESKTOP.md](desktop/docs/DESKTOP.md) |
| `client/` | Android (`com.dominion.mobile`) | Kotlin·Jetpack Compose 개인 비서·메신저 앱 (minSdk 32 / targetSdk 35) | [AGENTS.md](AGENTS.md) · [docs/HANDOFF.md](docs/HANDOFF.md) |
| `cloud-relay/` | 서버 (Cloudflare Worker `dominion-cloud`) | 계정·추론 중계·기기 relay·푸시·음성 API (마이그레이션 0004–0015) | [cloud-relay/README.md](cloud-relay/README.md) |
| `phone-bridge/` | 서버 (Python) | 전화·SIP 브리지 | [phone-bridge/README.md](phone-bridge/README.md) |
| `voice-agent/` | 서버 (Python, LiveKit Agents) | 실시간 음성 에이전트 | [voice-agent/README.md](voice-agent/README.md) |

`desktop/cloud/`는 구 Cloud Worker(마이그레이션 0001–0002)다. 루트 `cloud-relay/`(마이그레이션 0004–0015)가 최신이므로 **하나만 골라 배포**한다.

## 출시 계획 문서

- [**docs/SET-LAUNCH-PLAN.md**](docs/SET-LAUNCH-PLAN.md) — 한 세트 출시 로드맵 초안 (Phase 1~3, 딥시크/코덱스 복붙용 실행 프롬프트)
- [**docs/TAILSCALE-PLAN.md**](docs/TAILSCALE-PLAN.md) — 집 PC(Tailscale Serve) + QR 페어링(`/api/pair/*`) 설계 명세서

## 개발 문서 (모바일)

[AGENTS.md](AGENTS.md)와 [현재 인수인계](docs/HANDOFF.md)에서 시작한다.

- [제품 요구사항과 원래 기능](docs/PRODUCT-REQUIREMENTS.md)
- [현재 상태와 다음 작업](docs/HANDOFF.md)
- [작업 이력](docs/WORKLOG.md)
- [연구 및 검색 자료](docs/RESEARCH.md)
- [개발자 설계 의견](docs/DESIGN-NOTES.md)
- [기술 구조](docs/ARCHITECTURE.md)
- [과거 문서 색인](docs/ARCHIVE-INDEX.md)

## 실행 및 검증

- Android (JDK 17 / SDK 35): `./gradlew :client:assembleDebug :client:testDebugUnitTest --no-daemon`
- 서버 계약 테스트: `npm --prefix cloud-relay test`, `python -m unittest discover -s phone-bridge -v`, `python -m compileall -q phone-bridge voice-agent`
- PC (`desktop/`): `web`는 `npm ci --prefix web && npm run typecheck --prefix web && npm run build --prefix web`, Rust는 macOS에서 `cargo test --locked -p dominion-core --lib` 등 — 전체 명령은 [docs/SET-LAUNCH-PLAN.md](docs/SET-LAUNCH-PLAN.md) Phase 1.

운영 명세: [Cloud Worker](cloud-relay/README.md), [전화 브리지](phone-bridge/README.md), [음성 에이전트](voice-agent/README.md).

구현·빌드·실제 실행·배포·실기기 검증을 구별한다. 최신 결과는 HANDOFF.md에서 확인한다. 모든 기능의 상용 동작이 검증된 상태라는 뜻은 아니다.

과거 문서는 Git 고정 버전에서 확인할 수 있다. 원래 요구를 삭제하지 않고 현재 유효한 기술 구조만 유지한다.
