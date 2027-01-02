# DOMINION

[![첫선 Verified Debut](https://cheotseon.com/expo/verified/entry-my82u2cf-023e0.svg)](https://cheotseon.com/expo/cert/CS-R1-E1408)

<p align="center"><img src="docs/images/dominion-architecture.png" alt="DOMINION Architecture — Your AI. Your Choice." width="760" /></p>

> **DOMINION은 사용자가 평생 소유하고 성장시키는 개인 AI 비서 플랫폼입니다.**
>
> *DOMINION is a personal AI assistant platform you own and grow for life.*
>
> - **Identity** — 비서의 인격과 사용자와의 관계가 유지됩니다.
> - **Memory** — 대화, 결정, 프로젝트, 경험이 축적되고 정제됩니다.
> - **Skills** — 실제 업무 경험을 통해 능력이 발전하며 공유·설치할 수 있습니다.
> - **Harness** — 대화, 협업, 자율 실행, 예약, 작업 복구를 책임집니다.
> - **Freedom** — 기기, 저장소, 추론 엔진, 모델을 자유롭게 교체할 수 있습니다.
>
> *"맥북을 끄고 폰을 켜도, 모델을 바꿔도, 다른 서버로 이전해도 내 AI는 그대로여야 합니다."*

DOMINION의 **출시·검증용 한 세트 저장소**다. PC 본체(`desktop/`, Rust + Tauri, v0.4.8)와 Android 앱(`client/`, Kotlin·Jetpack Compose)이 기본 제품이며, 같은 Wi‑Fi에서 자동 발견(mDNS/NSD)·QR로 직접 연결하고 PC↔PC·폰↔PC 대화·SOUL·기억·스킬·문서를 동기화한다. 집 밖 접속은 사용자가 본인 Tailscale을 선택적으로 사용한다.

> **비용·가입 원칙**: 기본 앱은 클라우드 가입, LiveKit, 유료 음성 서버 없이 동작한다. 기본 음성 입력/읽기는 휴대폰·OS 기본 음성 기능을 쓴다. 루트의 `cloud-relay/`·`phone-bridge/`와 `optional/livekit-voice-agent/`는 **선택 사항**이며, 쓰는 사람이 본인 계정·키·비용으로 직접 배포한다. 저장소 소유자나 프로젝트가 대신 가입·호스팅·비용을 제공하지 않는다.
>
> **처음 모델 연결(선택)**: PC `Models → AI 연결` 상단에서 ① Google 계정으로 OpenRouter 무료 모델 시작(OAuth PKCE 승인 → 사용자 본인 OpenRouter 계정의 API 키가 이 PC에 자동 저장) 또는 ② Google AI Studio 무료 Gemini 키 발급을 고를 수 있다. 둘 다 선택 사항이며, 휴대폰을 QR·같은 Wi‑Fi로 연결해 PC 모델을 쓰는 경우에는 필요 없다.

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
| `cloud-relay/` (선택) | 서버 (Cloudflare Worker `dominion-cloud`) | 본인 Cloudflare 계정으로 직접 배포하는 경우에만 쓰는 선택 중계(계정·추론 중계·기기 relay·푸시·음성 API) | [cloud-relay/README.md](cloud-relay/README.md) |
| `phone-bridge/` (선택) | 서버 (Python) | 전화·SIP 브리지가 필요한 경우에만 직접 배포 | [phone-bridge/README.md](phone-bridge/README.md) |
| `optional/` (선택) | 예제·확장 | `livekit-voice-agent/`: LiveKit 실시간 음성 에이전트(본인 LiveKit 계정·키·비용으로만 선택 사용, 기본 앱은 미사용) | [optional/README.md](optional/README.md) · [LiveKit 에이전트](optional/livekit-voice-agent/README.md) |

`desktop/cloud/`는 구 Cloud Worker(마이그레이션 0001–0002)다. 루트 `cloud-relay/`(마이그레이션 0004–0015)가 최신이며, 둘 다 쓰지 않는 것이 기본이다(쓰는 경우에만 **하나만 골라 본인 계정으로 배포**).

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
- (선택 모듈) 서버 계약 테스트: `npm --prefix cloud-relay test`, `python -m unittest discover -s phone-bridge -v`, `python -m compileall -q phone-bridge optional/livekit-voice-agent`
- PC (`desktop/`): `web`는 `npm ci --prefix web && npm run typecheck --prefix web && npm run build --prefix web`, Rust는 macOS에서 `cargo test --locked -p dominion-core --lib` 등 — 전체 명령은 [docs/SET-LAUNCH-PLAN.md](docs/SET-LAUNCH-PLAN.md) Phase 1.

운영 명세(모두 선택): [Cloud Worker](cloud-relay/README.md), [전화 브리지](phone-bridge/README.md), [LiveKit 음성 에이전트](optional/livekit-voice-agent/README.md).

라이선스: DOMINION 본체는 루트 [LICENSE](LICENSE)(MIT)와 [desktop/LICENSE](desktop/LICENSE)(MIT)다. 서드파티 부품의 원문 라이선스는 해당 부품 코드 옆에 둔다: LiveKit Agents → `optional/livekit-voice-agent/LICENSE.livekit-agents`(Apache-2.0), Kai 일부 이식 → `licenses/Kai-Apache-2.0.txt`(Apache-2.0, 모바일 인라인 도구 파서에 한정).

구현·빌드·실제 실행·배포·실기기 검증을 구별한다. 최신 결과는 HANDOFF.md에서 확인한다. 모든 기능의 상용 동작이 검증된 상태라는 뜻은 아니다.

과거 문서는 Git 고정 버전에서 확인할 수 있다. 원래 요구를 삭제하지 않고 현재 유효한 기술 구조만 유지한다.

---

<sub>관련 프로젝트(초대코드 포털 · dominionai.kr):</sub><br/>
[![선봄 출품작 · Exhibited on SEONBOM](https://seonbom.com/badge/personal-ai-assistant-invite-c-br3hy.svg)](https://seonbom.com/b/personal-ai-assistant-invite-c-br3hy?f=badge)
