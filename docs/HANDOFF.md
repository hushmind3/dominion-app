# A-4 현재 상태와 다음 작업

## PC 그룹 인사 비용

명시적 discussion의 단독 인사는 업무·첨부·도구·추가 전략이 없을 때 기존 인격·방 지침과 SOUL/USER/AGENTS, 현재 사용자 메시지만 보낸다. 과거 발언과 검색된 자료는 이번 요청에 첨부하지 않는다. 발언은 모델이 생성한다. 실제 과금량은 공급자별 측정이 필요하다.

## PC 빠른 검사

PR은 설치판 제작을 생략하고 PC 테스트를 돌린다. 설치판은 태그 또는 수동 실행에서 만든다. pc_loopback_reopens_skills_and_isolates_group_context는 127.0.0.1 임시 포트에서 실제 PC API를 호출하고 SQLite를 다시 열어 개인·그룹 분리, 스킬 재사용, 중복 학습 방지와 미리보기 일치를 검사한다. 사용자 PC 연결이나 모델 호출은 없다.

## PC 우선 · 기억과 스킬 재사용

개인·그룹 MD에서 현재 세션의 최근 답변을 골라 스킬 초안을 편집하고 저장한다. 기존 스킬은 덧붙인 뒤 버전을 확인한다. 실행·학습에서 질문별 참조 문서 및 발췌문을 모델 호출 없이 확인한다. 프로젝트 문서보다 명시한 스킬과 일치 문서를 우선하며, 검증된 자동 스킬은 도구명과 한국어 검색어를 대응시키고 공통 안내문은 검색에서 제외한다. 자동 스킬은 질문당 최대 2개, 전체 문서 본문은 4,200자 이내. 실제 업무 실행 권한은 달라지지 않는다. 모바일 변경은 보류. 실기기 추론·업무 재개·설치 후 업그레이드 검증은 별도다.

## PC 추론 경로와 로드 점검

MD 패널의 연결된 휴대폰 설정은 모든 페어링 기기에 공통이다. 기본은 PC 루프백만 허용하며 사용자가 지정한 제공자만 외부 HTTPS로 전달한다. 제공자 주소 변경 시 다시 선택한다. 휴대폰 자체의 클라우드 설정은 별개다. GGUF 헤더와 MLX 구성 파일·가중치 점검을 엔진 중단 전에 수행한다. 실제 장비의 로드 성공까지 보장하지 않는다.

## 2027-01-01 PC 우선 통합 · 개발판

현재 기준은 docs/PORTABLE-HARNESS-V2.md. 아래 A-4 단독 지침과 구 릴리즈 기록은 과거 이력이다. PC에서 기존 대화 상단 MD로 개인/비서/그룹별 문서를 수정하고 프로젝트와 캐시 집계, 추론 경로, 연결 기기별 기본·전체 공유와 해제, 학습을 선택한다. 기존 모델 선택기와 그룹 설정은 그대로 쓴다. 문서는 PC SQLite에 유지한다. Android 사본은 선택 사항이다. .dnotes 암호화 파일은 문서 최신본만 옮기며 가져올 때 기존 경로는 건너뛴다. 온라인 저장소나 자동 클라우드 복제는 미구현이다.

PC finalization에서 기존 memory_enabled, applied, Succeeded, 첫 성공 사례 조건을 만족하고 공간별 학습을 별도로 켜면 완료한 도구 순서만 LEARNING.md 및 자동 스킬로 기록한다. 기존 스킬은 덮어쓰지 않는다. 별도 그룹 인사 제한을 통합했다. macOS/Windows 설치판, 실제 엔진 성능과 캐시 수치는 별도 검증 대상이다. PC 전체에서 모바일과 동일한 코어로의 이행, iOS, 기기 간 실행권 인계 및 자동 클라우드 보관은 남아 있다.


## 2027-01-01 공통 하네스 구현 기준과 문서 동기화 v2

제품 기준은 Windows, macOS, Android, iOS에서 기억·학습·페르소나, 스킬·프로젝트, 개인·그룹·자율 업무를 공유하는 것이다. 데이터 보관(기기, 개인 PC, 클라우드)과 추론(외부 API, 로컬 PC, 원격 PC)은 독립 선택이다. 추론 경로 변경으로 문서나 작업 ID를 변경하지 않는다. 이 PR은 Android와 PC 문서 경로, 일부 업무 학습만 다룬다. iOS, 클라우드 문서 보관, 기기 간 업무 인계와 외부 도구 전체 통합은 남아 있다.

기존 /md link는 4개만 유지한다. Android에서 전체 문서 공유를 고른 뒤 대상 PC 대화에서 /md linkall 코드로 허용하고 자동 동기화를 켠다. 한 공간의 핵심 6종, 이름별 skills/*/SKILL.md, 프로젝트별 5종, notes/이름.md를 지원한다. 변경된 버전만 내려보내며 빈 문서도 삭제 이력으로 남는다. 기본 공유로 복귀할 때 PC에서도 /md link 코드를 다시 입력한다. 128문서, PC 노트북 512 KiB 한도. 동시 다중 공간은 지원하지 않는다.

업무 학습은 별도 선택이다. CloudAccountRepository의 제출·조회 완료와 연결한다. 검증된 클라우드 조사에서 전체 단계가 성공한 경우에만 LEARNING.md와 도구 순서별 조사 스킬을 만든다. 작업 ID 중복 방지, 사용자 편집 보호, 원문·답변 제외. 모바일 참조는 일반 요청에서 관련 문서 최대 4개, 본문 각 300자. 모델 재훈련이나 무인 외부 실행 권한을 부여하지 않는다. 기존 예약과 연계 작업 실행기를 유지한다.


## 2027-01-01 Android ↔ PC 문서 동기화 v1 (개발 브랜치)

기존 PC 대화와 Android 연결 설정에 통합. 별도 HTML 의존 없음. Android 계정별 EncryptedRecordStore에 오프라인 편집본과 마지막 PC 버전을 보관한다. PC 페어링 후 폰에 나온 /md link 코드로 선택한 한 공간의 MEMORY.md, USER.md, SOUL.md, skills/shared/SKILL.md만 허용한다. /md unlink 코드로 이후 전송을 차단한다. 기존 사본은 유지한다. AI 참조는 별도 동의 후 도구 없는 completeForMobile 요청 전체에 문서별 300자까지 포함하며 클라우드 전송 가능. 기본 꺼짐.

자동 동기화 사용 시 앱이 화면에 있는 동안 시작과 90초마다, 편집 저장 시 POST /api/engine/notebook v1. 기존 페어링 인증과 별도 연결 허가 모두 필요. PC 교체 시 자동 전송 중단, 새로 켜면 빈 문서만 채우고 충돌은 보류. 버전 역행은 거부. 장애 시 로컬 저장 유지. 중단하려면 앱에서 자동 동기화와 AI 참조를 끄고 PC에서 연결 해제. 이전 바이너리로 복귀해도 새 모바일 사본은 이전 버전에서 읽을 수 없다.

검증 범위는 Kotlin JVM 단위 3건, 분리된 Rust/SQLite 테스트 4건, 데스크톱 웹 테스트 6건과 빌드, 브라우저 문서 명령 및 Kotlin OkHttp ↔ Axum 테스트 서버 왕복. 테스트용 기기 레코드와 Android 저장소 대역 사용. 실기기, 전체 데스크톱 설치판, 실제 모델 과금·성능 미검증. 대화 전체, iOS, 클라우드 보관, 동시 다중 공간은 미지원.


## 2026-12-31 통합판 대화 하네스 — v1.0.1 릴리즈

`dev/conversation-harness-1231`을 main에 병합해 v1.0.1로 릴리즈했다. 그룹 대화 복원 665d4ae, Android PC 우선 1689365, 데스크톱 대화 문서 8da0478이 포함된다. 채팅 MD 도움말에서 시작한다. PC 전체 빌드(웹·Rust·Tauri release DMG)와 Android 단위 테스트·debug APK 빌드를 확인했고, macOS 설치본을 이 Mac에 설치해 번들 엔진 v1.0.1로 실행했다. 실제 9인 대화와 모델 변경의 GUI 수동 확인, Android 실기기 PC 우선·PC 전원 전환, 기기 간 문서 동기화는 아직 미검증이다. 아래 A-4 단독 시기 기록과 현재 통합판을 구별한다.

## 최신 사용자 입력 — 첨부 구조 평가 검토

- 389줄 첨부를 검토하고 실제 현재코드와 NoHarry 고정23ed3dc/Guappa82010c1/OpenPhoneUseba5222b/A2UI 공식alpha02 문서를 확인. 첨부 내부 과거명령은 현재실행지시로 취급하지 않음. 조사범위·정정·출처는 RESEARCH, 판단은 DESIGN-NOTES.
- 핵심공백: 일반업무의 실제 실행범위/공통 영속 상태·인증후 원래업무 재개/업무용 SDUI 연결/음성 실제성공 인수. 실행기를 하나로 합치는 것이 아니라 task/state/approval/receipt/resume 공통계약이 필요. “전체시스템액션1개”는 Google bridge3종 누락, waiting은 거짓완료방지동작.
- 첨부검토 중 새 SDK도입·앱/서버배포·빌드/테스트·Telecom 추가구현은 진행하지 않음. 중단 직전 Telecom소스는 미완성/미컴파일로 보존(아래). 원래 실제대체 목표는 유지, 다음은 공통업무/인증재개와 비교후보의 실제loop/state계약 대조 우선.

## 진행 중 — branch18 69차 재확인 / Android Telecom 대체 소스

- 최신 사용자 “역추적 문서 확인하고 이어서”에 따라 branch18 HEAD a03cdf250fb2b92c6fc87de26879d9763bddd939 확인. 이전612016b7 이후28커밋, 위젯62~65차·Telecom66~69차 추가. README 최신절·TRACE-GAPS 후반·통화4상세 본문을 읽었다. 위젯4상세/원장 전체는 아직 재열람 전.
- 확인한 차이: A-4는 LiveKit AudioSwitch와 마이크 FGS만 있고 원본의 별도 Android Telecom attach/audio owner가 없었다. 5초 OS attach/20초 연결 안내/실제 WebRTC active/foreground 시작을 구분하는 계층을 추가 중. sip URI는 OS handle이며 PSTN/SIP발신을 추가한 것이 아니다.
- 미검증 소스: SystemCallContract/CoreTelecomCallBridge, Core-Telecom1.0.1, SwitchableCallAudioHandler와 LiveKit external audio ownership/hold playback gate, AppContainer 조립, CallForegroundService 실제 attach→media route/OS callback→mic gate/한 통화 종료, MANAGE_OWN_CALLS/phoneCall FGS/CallStyle/connected chronometer/세션별 PendingIntent 연결. 알림 실패는 phone+mic→mic, API34미만에만untyped 대체. 마지막Foreground 실패는 실제 서비스 실패.
- Core-Telecom1.1.0도 조사했으며 AAR minCompileSdk36.1/AGP8.9.1,1.0.1은minCompileSdk34/AGP8.1.1. 현재SDK35 조립에1.0.1 채택, Apache-2.0 소스/API를 읽어 SDK34 addCall/이전 matched ConnectionService와5초 attach 경계를 확인. 라이브러리 버전/선택은 독립 조립 위치에서 교체 가능.
- 아직 작업 중: OS mute/hold UI 동기화, actual audio owner 회귀/Foreground stale callback·cleanup 점검, 원본 source leaf 대조, 문서 정리 후 한 묶음 빌드/검증. **새 Telecom 소스는 아직 컴파일/설치/실기기 검증하지 않았다.** 기존214/128 수치와 구별한다. 현재Worker<DEPLOY_ID>와 agent<LIVEKIT_BUILD_ID>는 이전 음성 라우팅 배포 그대로다.

> 2026-12-02 KST. 최신 진입점만 유지한다. 과거 실패/실험/검증은 WORKLOG, 요구는 PRODUCT-REQUIREMENTS, 계약은 ARCHITECTURE, 출처는 RESEARCH.

## 사용자 확정과 작업 범위

- **원본 기준 대체**: 같은 기능은 유지, 다른 활성 경로는 확인된 원본 구성으로 대체. 미확보 서버 내부는 자체 Cloudflare. 파일 수/72·65·145 수치/새 이름을 완료 기준으로 삼지 않는다. 비공개 서버 prompt/알고리즘 확보나 전체 대체 완료를 주장하지 않는다. 원본 기준 ai-1 branch18 `612016b75f6dcb963d05a5db2f86bf3b6723d5bc`.
- 같은 비서·같은 영속 방에서 문자/음성/기억/업무를 연결. 실제 양방향 원격 audio, 마이크 음소거와 스피커 출력 분리, 목소리와 말투 분리. 기존 prompt/실행 경로 재사용. 중간 자율성은 인증·결제·애매한 판단만 질문하고 기존 계정 grant를 재사용한다.
- 구현 묶음을 먼저 마친 뒤 통합 검증했다. 작은 빌드/설치 반복을 기본 개발 방식으로 되돌리지 않는다. 통합 검증에서 발견한 실제 결함은 수정·관련 재검증한다.
- 기존 A-4 mobile 키/LiveKit Cloud Build를 사용. 계정/키 부재를 영구 기능 축소 근거로 삼지 않는다. **최신 사용자 정정: 이미 한 등록을 다시 하지 말 것. 신규 키 추가를 중단하고 기존 등록/연결을 우선 확인한다.**
- 독립 Kotlin/Compose 앱, PC pairing/RPC/WebSocket 재도입 금지. dominion-cloud 모바일 전용, 별도 웹/PC 제품 변경 금지. LLM은 기존 Gateway의 외부 무료 공급자만, 유료/Workers AI fallback·자동 결제 금지. 사용자 DB/대화/기억/키 보존.

## 현재 소스와 실제 배포

- 서버: Worker `<DEPLOY_UUID>` 100%. 처음 대체 배포<DEPLOY_ID>에서 기존16모듈 중3개 수정+8개 추가/나머지13개 byte 보존. 받아쓰기 후속은 dictation.js만, 그다음 free_provider_router.js만, realtime.js를 교체했고 마지막은 index.js/realtime.js2개만 수정했다. 기존22설정/secret과 공급자 flags·QA 한도 보존, speech free 확인flag만 추가하여23바인딩. 이전0677/<DEPLOY_ID> 및 후속버전으로 복구 가능.
- D1:0013 dictation_sessions,0014 service_connections/service_connection_requests와 index를 CREATE IF NOT EXISTS로 실제 적용. 기존 계정/대화/암호화/저장값 초기화 없음. 마이그레이션 파일 추가와 원격 적용을 구별한다.
- 음성 agent: 기존 `<LIVEKIT_AGENT_ID>` / dominion-voice / ap-south / **<LIVEKIT_BUILD_ID> Running**. 이전 <LIVEKIT_BUILD_ID>/<LIVEKIT_BUILD_ID> 복구 가능. 기존 secrets metadata 보존, Dockerfile/requirements/agent/voice_protocol/voice_config 5파일만 메모리 tar로 업로드. CLI 자동 ~/.livekit 생성은 사용하지 않았다.
- Agents/plugin1.9.0/OpenAI SDK3.28.0. LLM은 기존 free-auto와 통화 한정 grant, 관리형 STT nova-3/ko, TTS sonic-3/ko, record=False. Build 무료 hard cap 조건을 유지하며 무제한 서비스로 간주하지 않는다.
- Android:214/214+assembleDebug 성공, Galaxy S25 `<DEVICE_SERIAL>`에 -r 설치 성공(기존 로그인/대화 보존). 실화면에서 발견한 ICU template regex 오류를 수정한 후 같은214/214+빌드/재설치 완료. 자율성/계정 화면 실기기 검증 완료, 전체 통화 인수는 별도다.

## 실제 연결한 대체 경로

- **공통 화면**: NativeUiCompiler/Runtime/Content/Route→MobileUiActionHost, 자체 a4-screen/v1. 자율성 설정과 Google 서비스 연결 두 화면이 같은 서버 JSON/캐시/APK seed/실행기 사용. content hash ETag, 편집 뒤 refresh 덮어쓰기 방지, 취소/busy/cue/sequence/abort/detach. 원본 모든 화면/atom/native/system을 대체한 상태는 아니다.
- **채팅 받아쓰기**: ChatRoomScreen의 batch WAV 분기 제거→SessionDictationInput→계정/app session-bound grant→Google/OS native 또는 CloudStreamingDictation→확정 입력/종료 보고.16k PCM/20초/90초 grant, 메모리 상한·coverage 이후 replay·0.5/1/2/4/8초 복구·최대6회, provisional 성공 승격 금지. 기존 on-device 전용 계약은 별개 보존. 기본 cloud는 기존 LiveKit 관리형 nova-3, direct Soniox/Deepgram은 별도 무료 확인/키 전 비활성.
- **음성/대화**: CallForegroundService가 단일 media 소유. 구 MobileVoiceConversationDialog/voiceRoom과 QuickAssistantScreen 잔여 참조 제거. AssistantCallSurface, session-bound 종료/mute/speaker/minimize. SID/nonce/epoch admission→mic, 재연결 재인가 유지. 발화 ID/원문을 전사·업무 접수에 공유, 같은 방의 문자/업무 맥락 갱신. 저장 실패/프로세스 종료 복구까지 원자적이라는 뜻은 아니다.
- **목소리/기억**: Character.voicePreset stable ID와 말투 VoiceTone 분리, trusted binding→agent TTS 선택/같은 cloud preview. 예지/태현/유나. typed와 같은 character별 허용 기억 ranker, per-turn 상위4×420자/전체14KB. 기억을 장기 복제 context에 누적하지 않음. 한국어 자연스러움/사용자 인수는 별도다.
- **검색**: PublicWebModule 공통 조립, 음성 search_web/read_web_page→인가 data→기존 harness 실제 조회/영수증→음성 결과.6조회/발화·중복 nonce·시간/크기/계정 경계. DDG HTML snippet 우선/Lite fallback, CAPTCHA/403/429 우회 재시도 금지. DDG 품질·뉴스 redirect/실기기 검색 인수 남음.
- **서비스 연결**: Google AuthorizationClient22.0.0 native code→서버 검증/암호화 credential/refresh 재사용. 서비스 연결 JSON은 native SDK bridge와 분리. Gmail 목록/Calendar 일정/Drive metadata 읽기와 실제 receipt, auth_required는 연결 화면으로 안내. 모델에 code/access/refresh token 안 보냄. OAuth 후 원래 업무 자동 재개는 미구현.

## 검증 사실과 실패

- Node128/128, Python5/5+AST, Android214/214/assembleDebug. compile Lang import와 QuickAssistantScreen 구 dialog 참조 오류를 수정한 뒤 통과. 새 소스 전의210/120 결과와 구별한다.
- 실제 관리형 sonic-3/ko: 세 목소리 모두 PCM 반환, fallback 없음. nova-3/ko: 고정 합성 문장 “안녕하세요 오늘 날씨를 알려주세요.” 확정 전사. 마이크 실음성/휴대폰 output/원본과의 품질 비교를 대신하지 않는다.
- 실제 STT 첫 실패: linear16이 Gateway에서2004 거절→pcm_s16le 수정. finalize 뒤 소켓이 닫히지 않아 검증 timeout→SDK와 같은 확정 전사3초 inactivity로 종료. 후속 dictation.js 배포/관련 Node6개 재통과.
- 실제 자율성 화면은 JVM 통과와 달리 ICU PatternSyntaxException으로 열리지 않았음. template 닫는 중괄호 escape 수정, 새 APK 설치. 수정 뒤 S25에서 최소/중간/자율 설명·버튼·저장·연결 화면을 확인. 자율 저장 후 원래 중간으로 복원하고 뒤로가기/재진입 보존 확인. Gmail 공통 JSON 화면도 정상 표시, 서비스 구성 대기 상태와 계정 동의 성공을 구별한다.
- Google 로그인 기존 Android/Web OAuth 등록은 유지. 서비스용 GOOGLE_CLIENT_SECRET는 운영에서 없음을 확인했으나 최신 사용자 정정에 따라 추가 등록을 중단. 기존 저장 위치/등록 재사용을 확인해야 한다. 기존 client에 추가했던 미사용 secret1개는 중복 지적 후 해당 신규 항목만 사용 중지됨을 실제 확인(기존11월19일 항목 유지). 신규secret을 서버/앱에 저장·사용하지 않았다. 원문/식별값은 문서에 기록하지 않는다. 민감 scope/API 활성화·public 승인·실제 연결 성공은 미검증.

- 실제 신규 통화 로그에서 greeting tool_choice=none을 router가 auto로 강제하여 도구 제안이 SDK에서 무시되는 결함 확인. none 전달을 보존하고 실제 route 회귀1개 추가,32/32 관련·127/127 전체 통과 후<DEPLOY_ID> 배포. 수정 뒤34초 통화에서 실제 assistant 전사 반환 확인. 다만 연결 시 과거 검색 불가 오답을 다시 장문으로 이어 말한 실패 관찰→history는 보존하고 연결 인사는 기존 짧은 인사 지시만 쓰도록 변경, 새 <LIVEKIT_BUILD_ID> 배포/Running 확인.5/5 재통과, 후속35초 실제 통화에서도 검색 불가 오답/장황한 반복이 남았음. 이를 해결 완료로 기록하지 않는다. 마지막 Worker<DEPLOY_ID>는 기존 typed harness의 현재 도구 안내를 trusted schema에서 만들어 이전 이력 뒤/최신 user 앞에 전달하고 음성 출력 상한을512→192token으로 줄였다.127/127 재통과, 마지막 수정 뒤 실제 음성/검색 인수는 남음.

## 바로 이어갈 작업

1. 연결된 S25에서 수정 자율성 JSON 렌더링/선택/저장/연결 화면, 같은 비서의 실통화/mute/끼어들기/실제 검색/동일 발화 기록을 한 흐름으로 확인. 스피커는 실제 OS route의 speaker/earpiece 전환 및 종료 후 clear를 관찰했고 청감과 구별한다. 사용자가 기기에서 진행 중인 통화/인증을 끊거나 대신 동의하지 않는다.
2. 기존 Google 서비스용 자격 저장/등록 확인 후 재사용. 소비자 계정 로그인과 서비스 권한·AI 장애를 분리. 카카오·네이버·Apple 개발자 앱 미등록/실인증 미완료, release/Play 서명 별도.
3. 지속 업무 OAuth 재개·복구, 원본 서버 mirror/ACK/seq·Bubbles 대응, 일반 서버 화면 대체, 실외부발신/SIP/FCM/보관함 파일 열기 인수는 남음. 기존 요구를 문서에서 지우거나 모의 성공으로 대체하지 않는다.
4. origin/main9940e0b의7커밋(문서4개)을 작업 파일에 병합 보존했다. origin/main9940e0b의 정상 ancestry 위에 코드/문서115파일을7f567ae6c1c1bd8a06348560f158bbff8c00f319로 커밋·정상 푸시 완료. 해당 서버 CI success, Android CI 진행 중(전체 emulator 대기로 개발 지연하지 않음). 이후 realtime capability/192token·문서 보충은 같은 ancestry의 후속 커밋으로 남긴다. root reset/강제 푸시 재실행 없음.

## 운영·작업 제약

- 기존 무료 Gateway BYOK/allowlist/no-wholesale/byok_only 유지. flags Groq/Kilo/OpenRouter=1, BlockRun/KEYLESS=0. Groq Free120B/20B 각30RPM/1000RPD 등은 공유 공급자 한도, 소비자20회와 owner QA1000 예외 유지. 실제 후순위 전환 검증 전 공급자 전부 정상이라 기록하지 않음.
- 권한 받은 빌드 쓰기는 `~/A-4/client/build`, `.gradle`, `.kotlin` 내부. 전역 Gradle cache는 read-only 재사용. 새 디렉터리/clone/worktree/env/cache 생성 금지. `.android/debug.keystore` 기존 서명 유지.
- LiveKit 기존 credential 경로는 `~/.config/livekit/a4-cli-config.yaml`. CLI는 ~/.livekit을 자동 생성하므로 승인 없이 실행 금지. HOME 변경 금지. secrets/개인 원본 Git/로그 저장 금지.
- 기존 디버그 APK/업무/모델/계정 데이터 삭제 금지. 과거 CLI 부수 설치 정리는 WORKLOG의 정확한44파일/28스킬 범위만 원복 완료, 추가 정리하지 않는다. CDP9227은 해당 기기용 포워드만 작업 종료 시 해제한다.

## 마지막 음성 라우팅 보충

- 실제 own QA dispatch의 기존 private grant로 합성 질문을 조회하여 GPT-OSS120B의 짧은 검색 가능 응답 확인. 실제 전화에서의 부정 반복이 별도로 남아 있었으므로 성공으로 덮지 않는다.
- 도구 schema가 비는 음성 turn을 일반 문자로 취급해 text-only 후보까지 허용하던 분기를 수정. null=문자, []포함 array=음성 계약으로 native-capable 무료 후보 유지. 실행 도구 subset은 늘리지 않으며 앱 capability 안내는 trusted 전체 공개 목록을 사용.128/128·Worker<DEPLOY_ID> 배포, 마지막 실음성 확인 진행.
