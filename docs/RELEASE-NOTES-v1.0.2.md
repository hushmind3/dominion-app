# DOMINION v1.0.2 — 로컬 AI 비서 새단장 릴리즈 노트

기준일: 2027-01-02

## 버전 대응표

| 제품 | 버전 | 확인 위치 |
|---|---|---|
| PC 본체 (`desktop/`) | **v1.0.2** | `desktop/Cargo.toml`, `desktop/Cargo.lock`, `desktop/src-tauri/Cargo.toml`, `desktop/src-tauri/Cargo.lock`, `desktop/src-tauri/tauri.conf.json`, `desktop/web/package.json`, `desktop/web/package-lock.json` |
| Android (`client/`, `com.dominion.mobile`) | **versionName 1.0.2 / versionCode 3** | `client/build.gradle.kts` |

## 사용자에게 보이는 변경

- **추론 엔진 메뉴 정면 노출 (PC)**: `연동 > AI 서비스` 맨 위에 `추론 엔진` 패널을 추가했습니다. 이 Mac에서 실제로 돌릴 수 있는 엔진만 보여주며(Apple 칩·macOS 버전 감지), 설치된 엔진은 추천 목록에서 먼저 표시됩니다.
  - Apple Silicon: **oMLX**(M1+, macOS 15+), **Splash**(M3+, macOS 26.4+), **Rapid-MLX**(M1+, macOS 14+), **MLX(mlx-lm)**, llama.cpp, Ollama, LM Studio 등. Mac에서는 Linux/CUDA용 vLLM·SGLang을 숨깁니다.
  - 미설치 엔진은 카드의 `설치` 버튼으로 자동 설치합니다(oMLX는 `brew install --cask omlx`, Splash는 `brew install incoai/tap/splash`, Rapid-MLX는 `brew install rapid-mlx`, MLX는 관리형 python venv). 설치 중 진행률을 폴링하고, 모델 실행에 필요한 엔진이 없으면 한 번 자동 설치를 시작합니다.
  - 기존 Model Explorer 가져오기 화면에 중복으로 있던 실행기 목록은 제거했습니다.
- **Strata · Windows 지원**: 추론 엔진 목록에 **Strata**(Apple Silicon macOS 15+ / Windows 10·11 / Linux x86_64)를 추가했습니다. Windows는 `winget install Niko1221.Strata`, Mac/Linux는 공식 `install.sh`로 설치 버튼이 동작하며, Windows에서는 Ollama도 `winget install Ollama.Ollama`로 자동 설치합니다. Windows 추천 순서는 Strata → Ollama → LM Studio → llama.cpp이고, macOS에서는 Linux/CUDA용 vLLM·SGLang을 계속 숨깁니다.
- **앱 업데이트 확인**: `GET /api/app-update`가 GitHub 공개 릴리즈(`hushmind3/dominion-app`)의 최신 버전과 현재 앱 버전을 비교해 최신 태그·현재 OS용 설치 파일(dmg/exe)·릴리즈 페이지를 돌려줍니다. 설정 첫 화면의 `업데이트` 패널에서 최신 버전 확인과 설치 파일 다운로드가 가능하며, 기존 소스 재빌드 업데이트는 소스 설치에서만 표시됩니다.
- **Apple Silicon에서 MLX 우선**: 모델 탐색 초기 필터가 GGUF로 고정돼 GGUF가 추천되던 문제를 고쳤습니다. Apple Silicon에서는 MLX가 설치 가능하기만 해도 MLX를 우선 추천하고, 런타임 감지 전에는 `전체`로 표시합니다.
- **연동 허브 정리 (PC)**: 사이드바에 `연동`을 기본 노출하고 4탭(**AI 서비스 / 계정·비서 / 도구·플러그인 / 스킬**)으로 축소했습니다. 중복이던 MCP 마켓·설치됨·기본 도구·메신저 채널 탭, SDK 패널, 설정 화면의 중복 `개인 비서 연결` 다이얼로그, 별도 `모델 관리` 사이드바 항목을 제거했습니다(플러그인 상세의 채널 연결 뷰와 채널 API는 유지).
- **macOS PC 화면 조작**: 기존 MIT `enigo` 입력 크레이트와 MIT/Apache-2.0 `core-graphics` 캡처로 `computer` 도구의 macOS 백엔드를 추가했습니다(status·screenshot·click·double_click·move·type·key·scroll). 스크린샷 픽셀 좌표를 Retina 포인트로 변환하고, 손쉬운 사용/화면 기록 권한이 없으면 안내합니다.
- **집 밖 Tailscale 자동 폴백**: 페어링 mDNS TXT에 Tailscale Serve 주소를 함께 광고하고, 폰은 LAN 페어링 시 ts.net 주소를 `fallbackOrigin`으로 암호화 저장합니다. PC에 닿지 않으면 완료·상태 확인·신원 문서·대화 목록/메시지·해제가 다른 주소로 자동 폴백합니다.
- **모바일 첫 화면 3버튼 · 동등한 AI 선택**: `AI 모델 연결 / 내 PC 연결 (Wi-Fi 자동 · QR) / 건너뛰기`. `AI 모델 연결` 안에서 OpenRouter(작은 `간편 로그인` 배지)·Groq·Google Gemini·DeepSeek·직접 입력(OpenAI 호환)을 같은 크기 카드로 제공합니다. 키는 휴대폰에만 암호화 저장되며, PC 연결 시에는 PC 키로 PC 엔진이 대신 호출합니다.
- **같은 Wi-Fi 자동 페어링 · PC 대화 연속성 · 오프라인 큐**: PC가 `_dominion._tcp`로 페어링 코드를 광고하면 폰이 자동 발견해 승인 후 연결합니다. PC 대화는 `PC 대화` 폴더에 모아 폰에서 이어서 쓰고, 연결이 끊긴 동안 보낸 메시지는 PC 전용 실패일 때만 큐에 저장해 재연결 시 자동 재전송합니다. SOUL/USER/MEMORY/SKILLS/DOCS 문서가 폰으로 동기화됩니다.
- **안드로이드 온디바이스 로컬 모델 (오프라인)**: `설정 > 기기 내 로컬 모델`과 첫 화면 `AI 모델 연결`에서 **Gemma 4 E2B/E4B `.litertlm`을 휴대폰에 내려받아 인터넷 없이 실행**합니다. LiteRT-LM으로 CPU·GPU 백엔드를 지원하고, 모델 목록은 **범용(CPU) / GPU 최적화 / NPU 전용** 카테고리로 나뉩니다. NPU 모델은 칩별 전용(Tensor G5/G6, Qualcomm QCS8275)이라 기기 SoC와 맞는 것만 활성화하고, 맞는 NPU 모델이 없으면 이유를 표시합니다(SM8750인 Galaxy S25에서는 범용·GPU 모델 사용). 다운로드는 이어받기·진행률·취소를 지원하고, 선택한 기기 내 모델은 PC·직접 API 키·클라우드보다 먼저 응답하며 SOUL·기억 문서를 그대로 주입합니다. 테스트 기기(Galaxy S25, SM8750)에서 Gemma 4 E2B(2.5GB) 다운로드 후 **비행기 모드에서 실제 답변 생성** 확인.
- **DOMINION Cloud · LiveKit 선택화**: 기본은 PC + 폰 내장 음성이며, Cloud 로그인과 LiveKit 통화는 설정된 경우에만 노출됩니다.

## 검증 상태 (2027-01-02)

| 항목 | 결과 |
|---|---|
| branch1 Rust `cargo test --locked --bin dominion` | 1144 통과, 0 실패, 1 ignored |
| desktop Rust `cargo test --locked --bin dominion` | 1123 통과, 0 실패, 1 ignored |
| branch1 web `tsc --noEmit`, Vite build, connections-ui + frontend-standards 19개, `test:frontend-fast` 42개 | 통과 |
| desktop web `tsc --noEmit`, Vite build, connections-ui + frontend-standards 17개, `test:frontend-fast` 42개 | 통과 |
| live 4317에서 추론 엔진 패널 확인 | Apple M5 · macOS 27.3 감지, Splash 1.9.3 설치됨 추천, oMLX·Rapid-MLX·MLX 설치 버튼 표시 |
| Android `:client:testDebugUnitTest :client:assembleDebug` (versionName 1.0.2 / versionCode 3) | 통과, debug APK sha256 `6edb21f9d9350796b0124dfaf06b3ab4573a85d9b1424d678484b3d26df7a113` |
| Galaxy S25(SM8750) 실기기: Gemma 4 E2B 2.48GB 다운로드·선택, 비행기 모드에서 LiteRT-LM 0.21.0으로 실제 응답 생성 | 통과(기본 SOUL 주입 확인) |
| NPU 카테고리 | SM8750용 공개 NPU 모델 없음 안내·타 기기(Tensor G5/G6, QCS8275) 전용 모델 비활성 표시 확인 |
| `check-release-contract.mjs`, `check-runtime-architecture.mjs`, `package-dmg.test.mjs` | 통과 |
| 실제 macOS 화면 클릭·타이핑 | 미실행(권한 확인·캡처 PNG·로컬 Chrome 제어 테스트만 통과) |
| 실제 외부 사이트 로그인 전체 흐름 | 미검증(로컬 브라우저 제어·사이트 금고 단위 테스트 통과) |
| oMLX/Rapid-MLX/Strata 실제 설치 자동화 | Splash는 기설치 감지, 나머지는 설치 버튼·API만 구현(실제 설치 실행은 미검증) |
| GitHub 연동 | 기존 GitHub CLI 로그인을 DOMINION 계정으로 가져와 `hushmind3` 연결 확인(`/api/oauth/connections`) |
| Google(Gemini·Gmail) 연동 | Gemini CLI/인증 없음, Gmail 계정 없음(앱 비밀번호 입력 필요) — 미연결 |

## 남은 작업

1. oMLX·Rapid-MLX 자동 설치를 실제로 실행해 설치 후 감지·실행 연결 확인.
2. oMLX/Splash/Rapid-MLX/Strata로 받은 모델을 DOMINION 채팅에 바로 연결하는 런처 통합(현재는 엔진 감지·설치 + OpenAI 호환 직접 연결).
- 안드로이드: 실제 기기 NPU(SM8750 등)용 LiteRT-LM NPU 모델이 공개되면 카탈로그에 추가하고 NPU 백엔드 실기기 검증 필요.
3. Windows·Linux 실기기에서 winget/install.sh 자동 설치와 앱 업데이트 확인 검증.
4. 설치 파일 코드 서명/공증과 Windows 설치본 실기기 확인.
