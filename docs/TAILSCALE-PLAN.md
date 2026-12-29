# dominion-app — Tailscale Serve + QR 페어링 설계 명세서 (v1)

- 대상: 공개 저장소 `hushmind3/dominion-app` (기준 커밋 `38ad35a`, 2026-12-29)
- 상태: **설계 문서 1장**. 이 문서 작성 시점의 앱(`.kt`)·서버(`.js`/`.py`) 코드는 변경하지 않는다. 아래 경로·식별자는 실제 저장소에서 확인한 것만 적었다.
- 참고 표준: OpenClaw Android 연결 런북(`https://docs.openclaw.ai/platforms/android.md`) — Tailscale Serve 권장, LAN 평문은 제한, QR/수동 주소, PC에서 승인.

---

## 0. 한 문장 요약

회원가입·Cloudflare 없이, 사용자의 집 PC에서 도는 DOMINION 엔진(`branch1`)을 **Tailscale Serve(`https://*.ts.net` / `wss://*.ts.net`) + 1회성 QR 셋업 코드(PC 승인) + 기기별 Bearer 토큰**으로 연결하는 **"집 PC(로컬 엔진) 모드"**를 공개판 `dominion-app`의 기본 진입 경로로 추가하고, 기존 **`cloud-relay`(Google·소셜 로그인) 모드는 선택 옵션으로 그대로 공존**시킨다.

```
[집 PC · branch1]                      [Tailscale tailnet]                    [Android · dominion-app]
127.0.0.1:4317  ── tailscale serve ──>  https://<machine>.<tailnet>.ts.net  ──>  OkHttp (Bearer deng_…)
127.0.0.1:4318  (관리 전용, Serve 비노출: 페어링 승인/기기 해제)
```

---

## 1. 목표 & 원칙

### 1.1 목표
1. 새 설치에서 **가입 0 · Cloudflare 0 · 포트포워딩 0**으로 집 PC에 연결한다: QR 스캔(또는 수동 주소+코드) → PC에서 승인 → 끝.
2. 연결 뒤 대화·기억·데이터는 원칙적으로 **집 PC(엔진)와 폰 로컬** 사이에서만 오간다. 개발자 서버(`CLOUD_ORIGIN`)를 거치지 않는다.
3. 밖/해외에서도 동작한다: 폰과 PC가 같은 Tailscale tailnet에 있으면 Serve URL이 그대로 통한다(같은 Wi‑Fi에서도 동일 URL 사용 가능).
4. 기존 `cloud-relay` 모드(`CLOUD_ORIGIN` + Google 로그인)는 **기본값·동작·저장 데이터를 바꾸지 않고** 선택지로 유지한다.

### 1.2 원칙 (반드시 지킬 것)
- **모드 혼용 금지**: 로컬 엔진 모드의 요청은 절대 `CLOUD_ORIGIN`으로 fallback 하지 않는다. cloud 토큰(`dapp_…`)과 엔진 토큰(`deng_…`)은 서로 다른 저장소·다른 헤더 경로에서만 쓴다. (기존 원칙: `RemoteBackedRepository.kt`의 “Never hide … behind a fallback” 주석과 동일.)
- **비밀 토큰을 QR에 넣지 않는다**: QR에는 **1회성·단기(300초) 페어링 코드**만 들어간다. 기기별 영구 토큰은 PC 승인 뒤 **딱 한 번** 응답 본문으로 전달되고, 폰은 Keystore 암호화 저장소에 넣는다.
- **소비자 화면에 인프라 용어 금지**(AGENTS.md 원칙): 화면 문구는 “집 PC 연결”, “QR 스캔”, “연결 해제”처럼 쓴다. `Tailscale Serve`, `wss`, 포트 번호 같은 말은 도움말/오류 세부에만 최소한으로.
- **기존 코드·계약 보존**: `CloudAccountRepository`의 cloud 경로(`CLOUD_ORIGIN`, `MobileSessionProtocol`, `dapp_` 토큰, `/v1/auth/mobile/*` 흐름)는 한 글자도 의미가 바뀌면 안 된다. 새 분기는 `cloud 세션 없음 + 엔진 세션 있음`일 때만 탄다.
- **A-4(비공개)와의 관계**: `AGENTS.md`·`docs/HANDOFF.md`의 “A-4에는 PC 페어링/RPC/WebSocket을 재도입하지 않는다” 결정은 비공개 `A-4`에 대한 것이고 그대로 유효하다. 이 문서는 **공개판 `dominion-app`의 소비자 기능**이며, 과거 삭제된 `/v1/mobile/*`·`/v1/apps/*`·engine-settings RPC를 되살리는 것이 아니라 Tailscale 위의 새 계약(`/api/pair/*`)을 추가하는 것이다.
- **없는 것을 완료라고 하지 않는다**: v1에서 지원하지 않는 클라우드 전용 기능(2.8, 3.3)은 “이 연결에서는 사용할 수 없음”을 명시하거나 UI에서 숨긴다. 조용히 다른 서버로 보내지 않는다.

### 1.3 용어
| 용어 | 뜻 |
|---|---|
| **엔진(engine)** | 집 PC에서 도는 `branch1`의 로컬 HTTP/WS 서버. Tailscale Serve로 감싸 폰에 노출된다. |
| **Serve URL** | `https://<machine>.<tailnet>.ts.net` (MagicDNS HTTPS 이름). 예시의 `<…>`는 실제 값이 아니다. |
| **셋업 코드(QR)** | PC가 만든 1회성 페어링 코드가 들어 있는 JSON 문자열(2.3). |
| **페어링 코드** | `pair_` + 43자 base64url. TTL 300초, 1회용. |
| **기기 토큰** | `deng_` + 43자 base64url. PC 승인 시 1회 발급. 기기별 1개. |
| **관리 포트** | PC `127.0.0.1:4318`(예시). 승인/기기 목록/해제 전용. Tailscale Serve에 절대 올리지 않는다. |
| **모드** | `cloud`(기존 cloud-relay) / `local`(집 PC 엔진). 한 번에 하나만 활성. |

---

## 2. 네트워크·보안 계약

### 2.1 전송 등급

| 등급 | 스킴 | 호스트 | v1 정책 |
|---|---|---|---|
| **A. Tailscale Serve** (권장·기본) | `https://` / `wss://` **필수** | `https://<machine>.<tailnet>.ts.net` (소문자, 443만) | QR로 들어온 주소는 **이것만 허용**. 평문 `http://…ts.net`·`ws://…ts.net` 거부 |
| **B. 사설 LAN** (제한, 기본 OFF) | `http://` / `ws://` | RFC1918 IPv4 리터럴만: `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16` + **명시 포트**(예 `:4317`) | 사용자가 설정에서 “로컬(LAN) 평문 연결 허용”을 켰을 때만. 그 외엔 거부 |
| **C. Cloudflare Access** (고급, 문서만) | `https://` / `wss://` | 사용자가 **수동 입력**한 자기 https 도메인 | v1은 주소 입력·저장까지만. Access 로그인(브라우저 세션/서비스 토큰) 흐름은 v2. QR에는 허용하지 않음 |
| **차단(항상)** | `http://` / `ws://` | `100.64.0.0/10`(tailnet CGNAT IP 리터럴, 예 `100.x.y.z`), 공인 IP, 일반 도메인 | **평문 tailnet IP 차단** — 이 호스트들로의 평문 `http`/`ws`는 거부 |
| **차단(항상)** | 무엇이든 | `userinfo@`, `?query`, `#fragment`, 제어문자, 길이 > 200 | 거부 |

**Android 평문(cleartext) 처리 — 확인된 현재 상태**
- `client/build.gradle.kts`: `minSdk = 32`, `targetSdk = 35`, `compileSdk = 35`.
- `client/src/main/AndroidManifest.xml`: `android:usesCleartextTraffic`도 `android:networkSecurityConfig`도 없다 → targetSdk 35 기본값으로 **평문 HTTP는 플랫폼이 차단**한다.
- `NetworkSecurityConfig`의 `<domain>`은 정적 호스트 목록만 지원해 “사용자가 나중에 고르는 임의 사설 IP”를 런타임에 허용할 수 없다.

**그래서 v1 구현 규칙**
1. `AndroidManifest.xml`의 `<application>`에 `android:usesCleartextTraffic="true"`를 추가한다(LAN 등급 B를 허용하기 위한 최소 변경).
2. 대신 앱 코드의 **단일 관문** `EngineUrlPolicy`(3.2)가 모든 엔진 요청 URL을 검사한다:
   - `http`/`ws`는 **등급 B(사설 IPv4 리터럴 + 명시 포트)이면서 사용자 토글이 ON**일 때만 통과. 그 외 `http`는 요청을 만들기 전에 거부.
   - `https`/`wss`는 등급 A(QR 출처: `*.ts.net`) 또는 등급 C(수동 입력 호스트)만.
   - 리디렉트 추적 금지(`followRedirects(false)`), 프록시는 시스템 설정만 사용.
3. 엔진 요청은 **전부** `EnginePairingClient`의 OkHttp 인스턴스(위 정책을 아는 유일한 클라이언트)로만 보낸다. 기존 클라이언트들(`CloudMessengerRepository`, `CloudStreamingDictation`, `MobileVisionProvider`, `PhoneTransportModules`)은 그대로 둔다(이미 각자 https/`CLOUD_ORIGIN` 고정).
4. TLS는 시스템 신뢰 저장소만 사용한다(별도 인증서 고정 없음). `.ts.net` 인증서는 Tailscale이 자동 발급·갱신한다.
5. 2.1의 “차단” 규칙은 토글 상태와 무관하게 유닛 테스트로 고정한다(5장 Step 1).

> Play 제출 전 참고: `usesCleartextTraffic=true`는 앱 전체에 적용된다. Step 3에서 “등급 B(LAN 평문) 유지” vs “https 전용으로 출시”를 명시적으로 결정하고, 유지 시 Data safety/전송 보안 설명에 “사용자 소유 사설 LAN 서버에만 평문 허용”을 적는다.

### 2.2 URL 정규화 규칙 (`EngineUrlPolicy.normalize`)

- 입력은 `scheme://host[:port]`만. 경로는 비어 있거나 `/`만 허용(끝 슬래시 제거). 쿼리·프래그먼트·userinfo 금지.
- 호스트는 소문자 ASCII로만(퓨니코드/IDN 거부). IP 리터럴은 정규 표기로 정규화.
- 등급 A: `scheme=="https"`, `host`가 `^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*\.ts\.net$`, 포트는 없거나 443.
- 등급 B: `scheme=="http"`, 호스트가 IPv4 리터럴이고 RFC1918 범위, 포트 1..65535 **명시 필수**, `lanEnabled==true`.
- 등급 C: `scheme=="https"`, 수동 입력에서만, 호스트가 `localhost`/IP 리터럴/`.ts.net`이 아닌 일반 도메인(정규식 `^[a-z0-9.-]{4,253}$`, 점으로 시작/끝 금지).
- 반환값은 항상 정규화된 `origin` 문자열(`"https://host"` 또는 `"http://ip:port"`). WS URL은 여기서 `http→ws`, `https→wss`로만 파생한다.

### 2.3 셋업 코드(QR) 포맷 v1 — `dominion-pair/v1`

QR에는 **JSON 텍스트 1개**만 담는다(ZXing `QRCodeReader.decode(...).text`가 그대로 돌려주는 문자열).

```json
{"v":1,"url":"https://house-pc.tailxxxx.ts.net","code":"pair_<43자 base64url>","exp":1767227400,"name":"집 PC"}
```

| 필드 | 규칙 |
|---|---|
| `v` | 정수 `1` 고정. 다르면 “PC 앱을 업데이트하세요” |
| `url` | 2.2의 등급 A(`https://*.ts.net`, 포트 없음/443). QR에는 LAN·임의 도메인을 넣지 않는다 |
| `code` | `^pair_[A-Za-z0-9_-]{43}$` — PC가 만든 32바이트 난수. **TTL 300초, 1회용** |
| `exp` | PC 시계 기준 unix 초. 폰은 UX용(“코드가 만료되었습니다”)으로만 쓰고, 최종 판정은 PC가 한다 |
| `name` | PC 표시 이름, 1..40자, 제어문자 금지 |

- **정확히 이 5개 키만 허용**한다(추가 키가 있으면 거부 — 나중에 민감 필드가 섞여도 조용히 통과하지 않게).
- UTF‑8 인코딩 길이 ≤ 512바이트. 생성은 기존 `ContactQr.matrix/bitmap`(ZXing `QRCodeWriter`, 512×512) 패턴을 재사용한다.
- 이 QR에는 **기기 토큰·비밀번호·PC 계정 정보가 절대 들어가지 않는다**.

### 2.4 페어링 흐름 (1회성 코드 → PC 승인 → 기기 토큰)

```
PC(관리 화면/CLI)                         엔진 공개 리스너(4317→Serve)                 폰(dominion-app)
  │ ① 페어링 코드 생성(pair_…, TTL 300s) → 해시만 저장, QR 표시
  │                                                          │ ← ② QR 스캔(또는 수동 URL+코드 입력)
  │                                                          │    EngineUrlPolicy/PairPayload 검증
  │                                   ③ POST /api/pair/start ─┤ {"v":1,"code":…,"device_id":<uuid>,"device_name":…}
  │                                      ← 200 {"request_id","poll_token","expires_in":300}
  │ ④ 승인 대기 목록에 device_name 표시                       │ ⑤ 2초 간격 GET /api/pair/status?request_id=…
  │    (관리 포트 4318에서만)             ← 200 {"status":"pending"}
  │ ⑥ 사용자가 [승인] → POST /api/pair/approve (127.0.0.1:4318 전용)
  │    엔진: 기기 토큰(deng_…) 생성 → SHA-256 해시만 저장     │
  │                        ⑦ 다음 폴링 응답(딱 1회) ─────────→│ 200 {"status":"approved","device_token":"deng_…"}
  │                                                          │    EncryptedRecordStore에 저장 → 상태 Connected
  │                                                          │ ⑧ 이후 모든 요청 Authorization: Bearer deng_…
```

- ③에서 `code`는 **첫 요청에 바인딩**(1회 소비)된다. 두 번째 폰이 같은 QR을 쓰면 `409 code_in_use` → PC에서 새 QR을 만든다.
- ⑤ `poll_token`은 ③ 응답에서 폰에게만 주는 43자 난수. `GET /api/pair/status`는 헤더 `X-Pair-Token: <poll_token>`이 없거나 다르면 403.
- ⑦ `device_token`은 **승인 직후 첫 status 응답 본문에만** 실린다. 그 뒤 같은 request_id로 다시 물으면 `410`. 응답을 놓쳤으면 PC에서 새 QR로 다시 페어링한다(토큰 재전송 없음).
- ⑥ 승인/거부는 **폰이 호출할 수 없다**: 관리 포트(loopback, Serve 미노출)에만 라우트가 있다(4.1).
- 거부(deny) → status `403 {"error":"denied"}`. 만료/소비됨 → `410`.
- 실패 횟수: IP당 분당 10회, 같은 코드 5회 실패 시 코드 폐기(429/410). 응답은 상수 시간 비교.

### 2.5 인증 헤더와 토큰

- 모든 보호된 엔진 요청(HTTP·WS 핸드셰이크 모두): `Authorization: Bearer deng_<43자 base64url>`.
  - 기존 `CloudStreamingDictation.kt`가 WS 핸드셰이크에 `Request.Builder().header("Authorization","Bearer dict_"+…)`를 붙이는 방식과 동일하다. **토큰을 URL 쿼리·로그·에러 문자열에 넣지 않는다.**
- 토큰 모양은 기존 `MobileSessionProtocol`(`dapp_` + 32바이트 base64url, 정규식 `[A-Za-z0-9_-]{43}`)과 같은 형식에 접두사만 `deng_`로 다르다. 새 검증기 `EngineSession.validToken(token)`을 둔다.
- PC 저장: `token_hash = SHA-256(token)`만 저장. 평문 토큰은 승인 직후 1회 응답에만 존재.
- 응답 코드 규약: `401 {"error":"unauthorized"}`(토큰 없음/불일치), `401 {"error":"revoked"}`(해제된 기기), `404 {"error":"pairing_disabled"}`, `429 {"error":"rate_limited"}`.
- 폰의 처리: `401 revoked`/`unauthorized` → 저장된 엔진 세션을 지우고 연결 화면으로(“집 PC에서 연결이 해제되었습니다. 다시 페어링하세요.”). 그 외 네트워크 오류는 **로그아웃시키지 않는다**(기존 `maintainSession()`의 “offline does not log out” 원칙과 동일).

### 2.6 저장 (Android)

- 기존 **`EncryptedRecordStore`**(`client/src/main/java/com/dominion/mobile/data/local/EncryptedRecordStore.kt`, AndroidKeyStore AES‑256‑GCM, 저장 이름별 alias `$name.aes.v1`)를 **그대로 재사용**한다. `androidx.security:security-crypto`(EncryptedSharedPreferences)는 현재 의존성에 없으므로 **새 의존성을 추가하지 않는다**.
- 새 저장 이름: `"dominion_engine_session"`, 값 타입 `EngineSession`:
  ```kotlin
  data class EngineSession(
      val origin: String,       // 정규화된 EngineUrlPolicy 통과 값
      val name: String,         // PC 표시 이름
      val token: String,        // "deng_…"  ← toString/로그 금지(redact)
      val deviceId: String,     // 폰이 최초 1회 만든 UUIDv4 (하드웨어 ID 아님)
      val tier: String,         // "tailscale" | "lan" | "https"
      val pairedAt: Long
  )
  ```
- `toString()`은 `MobileVisionConfig`처럼 토큰을 `[redacted]`로 가린다.
- 로컬 신원 문자열: `"local:<deviceId>"`. `CloudAccountRepository.savedAccountId()`가 이 값을 돌려주면 `AppContainer.mobileScope()`가 그대로 SHA‑256 해시해 `mobile-account-<24hex>` DB 스코프를 만든다(기존 로직 재사용, cloud 계정 스코프와 충돌 없음).
- `deviceId`는 하드웨어 식별자가 아니다(ANDROID_ID/일련번호/IMEI 사용 금지).

### 2.7 해제 · 재페어링 · 폐기

| 상황 | 폰 | PC |
|---|---|---|
| 폰에서 “연결 해제” | `POST /api/pair/revoke`(Bearer) 시도 후 **로컬 저장 즉시 clear**, 상태 Unpaired. 네트워크 불가면 clear만 하고, PC 쪽 토큰은 PC 화면의 기기 해제로 정리 | 해당 기기 `revoked_at` 기록 → 그 토큰의 모든 요청 401 `revoked` |
| PC에서 기기 해제 | 다음 요청이 401 `revoked` → 폰이 자동 clear + 연결 화면 | 관리 포트에서 기기 목록 → 해제 |
| 재페어링 | 새 QR 스캔 → 기존 세션은 **새 페어링 성공 뒤에** 교체. 실패 시 기존 세션 유지 | 새 `request_id`·새 토큰 |
| PC 재설치/초기화 | 401 → 연결 화면 | 코드·기기 목록 초기화 |
| 페어링 코드 재사용/만료 | 409/410 → “새 QR 코드를 만들어 주세요” | 코드는 1회용, TTL 300초 |
| v1 다중 PC | **1대만**(단일 프로필). 다른 PC로 바꾸면 새 페어링으로 교체 | — |

### 2.8 위협 모델 · 금지사항 (테스트로 고정)

1. **QR 유출**: QR을 본 제3자가 먼저 `/api/pair/start`를 호출해도, PC 승인 전엔 아무 권한이 없고 PC 화면에 낯선 기기 이름이 뜬다. 승인은 PC 사용자만 한다. 코드 TTL 300초·1회용. → **QR에 영구 토큰 금지**.
2. **평문 도청**: tailnet IP(`100.x`)에 평문 `http://`로 붙지 못하게 한다(2.1). 등급 A는 TLS. 등급 B는 “같은 LAN + 사용자 명시 동의”로만.
3. **공개 인터넷 노출**: `tailscale funnel` 금지(Tailscale Serve만). 엔진은 `127.0.0.1`에만 바인드.
4. **관리 API 노출**: `/api/pair/approve`·기기 목록/해제는 Serve 경로에 없다. 폰에서 그 경로를 호출하면 404여야 한다(테스트).
5. **토큰 유출**: 로그·크래시 문자열·StateFlow·QR·딥링크·내보내기(`LocalDataExport`)·알림에 토큰 금지. `toString` redact.
6. **모드 혼용**: local 모드의 어떤 요청도 `CLOUD_ORIGIN`으로 가지 않는다. `withSessionToken {}`(cloud 토큰 전용)은 local 모드에서 즉시 실패해야 한다.
7. **리디렉트/SSL 다운그레이드**: `followRedirects(false)`, `followSslRedirects(false)`, `retryOnConnectionFailure(false)` (기존 클라이언트와 동일).

---

## 3. 변경 대상 파일 지도

### 3.1 기존 파일 (실제 경로 · 확인된 역할 → 할 일)

| 파일 | 확인된 현재 역할 | 변경 내용 |
|---|---|---|
| `client/src/main/AndroidManifest.xml` | `INTERNET`·`CAMERA` 이미 선언. `usesCleartextTraffic`/`networkSecurityConfig` 없음. `dominion://` VIEW intent 필터 있음 | `<application android:usesCleartextTraffic="true" …>`만 추가(2.1). 새 권한 없음(카메라·인터넷은 이미 있음) |
| `client/build.gradle.kts` | zxing core `3.5.4` 이미 포함(QR 생성/해독), ML Kit은 text-recognition만, CameraX 없음 | **v1 의존성 추가 없음**. `versionCode/versionName`만 올림. (실시간 카메라 프리뷰 스캐너는 v2에서 CameraX+ML Kit barcode 여부 결정) |
| `client/src/main/java/com/dominion/mobile/AppContainer.kt` | `cloudAccount`, `cloudMessenger`, `mobileScope(id)`, `activeScope`, `switchCloudAccount(accountId)` | `val engineConnection by lazy { EngineConnectionRepository(app, cloudAccount) }` 추가. `cloudAccount` 생성 시 엔진 저장소를 넘김. `switchCloudAccount` 로직은 그대로 재사용(로컬 신원 문자열로 호출) |
| `client/src/main/java/com/dominion/mobile/data/remote/CloudAccountRepository.kt` | `CLOUD_ORIGIN`(placeholder), `MobileSessionProtocol(dapp_)`, `Retrofit` api, `savedAccountId()`, `maintainSession()`, `refresh()/refreshIdentity()`, `completeForMobile()`, `withSessionToken{}`, `disconnect()` | **모드 분기만 추가**: (a) `savedAccountId()` — cloud 세션 없고 엔진 세션 있으면 `"local:<deviceId>"`; (b) `maintainSession()` — local이면 엔진 `/api/health`(Bearer) 프로브, 401 `revoked`면 clear 후 `"revoked"`, 네트워크 오류면 `"approved"` 유지; (c) `completeForMobile()` — local이면 `EnginePairingClient.complete()`로 위임(요청/응답 검증은 기존 `CloudCompletionRequest.validated()`·`CloudCompletionResponse.verified()` 그대로); (d) `refresh()/refreshIdentity()` — local이면 `CloudAccountSnapshot(status="approved", accountId="local:<id>")`; (e) `withSessionToken{}`·`disconnect()` — local 분기(`disconnect()`는 엔진 revoke+저장 clear); (f) cloud 경로 코드는 손대지 않음 |
| `client/src/main/java/com/dominion/mobile/ui/DominionAppRoot.kt` | 첫 진입 게이트: `signedInAccount == null \|\| (needsSignIn && state.call==null)` → `CloudAccountScreen(entrySignIn=true)`; 60초마다 `cloud.maintainSession()`; `NavHost`에 `composable(Routes.CLOUD_ACCOUNT)` 등 | 미연결 시 새 `EngineConnectScreen`을 먼저 보여 주고, 그 안의 “DOMINION Cloud 계정으로 계속하기”가 기존 `CloudAccountScreen(entrySignIn=true, onSignedIn=…)`을 그대로 띄우게 분기. `composable(Routes.ENGINE_CONNECT)` 등록 |
| `client/src/main/java/com/dominion/mobile/ui/nav/Routes.kt` | 라우트 상수 모음 | `const val ENGINE_CONNECT = "engine-connect"` 추가 |
| `client/src/main/java/com/dominion/mobile/ui/screens/settings/SettingsScreens.kt` | “계정 및 이용” 그룹의 `계정` 행 → `Routes.CLOUD_ACCOUNT` | 같은 그룹에 `집 PC 연결` 행 추가(subtitle: 연결됨 `name`/호스트 · 미연결 “연결 안 됨”). local 모드면 `계정` 행도 `Routes.ENGINE_CONNECT`로 |
| `client/src/main/java/com/dominion/mobile/ui/screens/settings/CloudAccountScreen.kt` | entry 로그인 화면 + 로그인 후 계정/요금/로그아웃 | 문구 수정 금지. 새 화면이 이 화면을 감싸는 방식으로만 재사용 |
| `client/src/main/java/com/dominion/mobile/platform/ContactQr.kt` | `QRCodeWriter`/`QRCodeReader`, `decode(bitmap)`, `readImage(context, uri)` | 수정 없이 재사용(새 `PairQrCodec`가 이 메서드들을 호출) |
| `client/src/main/java/com/dominion/mobile/ui/screens/friends/ContactImportScreen.kt` | 사진 선택(`GetContent`)→`ContactQr.readImage`, `TakePicturePreview`→`ContactQr.decode`의 실제 선례 | 코드 수정 없음. 새 화면이 같은 패턴을 따른다(선명도 때문에 v1은 **풀해상도 촬영** 권장: `ChatRoomScreen.kt`의 `TakePicture`+`CameraCapture.create/read/discard` 패턴) |
| `client/src/main/java/com/dominion/mobile/platform/attachments/CameraCapture.kt` | `create/read/discard`, FileProvider `${applicationId}.camera` | 수정 없이 재사용 |
| `client/src/main/java/com/dominion/mobile/data/local/EncryptedRecordStore.kt` | AndroidKeyStore AES‑GCM `EncryptedRecordStore<T>(context, name, type)` | **수정 없음**. 새 이름 `"dominion_engine_session"`으로 인스턴스만 추가 |
| `client/src/main/java/com/dominion/mobile/platform/security/DeviceAuthentication.kt` | `rememberDeviceAuthentication(...)` | (선택) 연결 해제·토큰 교체 전 기기 인증 1회 |
| `client/src/main/java/com/dominion/mobile/MainActivity.kt` | `recreateForCloudAccount()`, `dominion://auth/complete` 무시 | 수정 거의 없음. 페어링 후 스코프 전환 시 `CloudAccountScreen.showAccount()`처럼 `container.switchCloudAccount(id)` → `recreateForCloudAccount()` 호출 |

**건드리지 않는 것(중요)**: `cloud-relay/`(Worker), `phone-bridge/`, `voice-agent/`, `RemoteBackedRepository.kt`·`MobileHarness.kt`·`MobileRuntimeModules.kt`(이미 `CloudAccountRepository`를 받도록 되어 있어 인터페이스 대수술 불필요), `CloudMessengerRepository.kt`, `DictationSession.kt`(WS 호스트를 `CLOUD_ORIGIN` 호스트로 고정 검증), `PhoneTransportModules.kt`, `CloudStreamingDictation.kt`, `MobileVisionProvider.kt`, `NativeScreenRepository.kt`, `MobileExecutionModules.kt` — v1 local 모드는 이들의 경로를 쓰지 않는다(3.3).

### 3.2 새 최소 모듈 (패키지 `com.dominion.mobile.data.remote.engine` + UI 1화면)

1. `client/src/main/java/com/dominion/mobile/data/remote/engine/EngineContract.kt`
   - `PairPayload`(v/url/code/exp/name) + `parse(text): Result<PairPayload>`(정확히 5키, 2.3 규칙)
   - `EngineUrlPolicy`(`normalize`, `isPrivateIpv4`, `tierOf`) — 순수 Kotlin, 2.2 규칙
   - `EngineSession`(2.6, `validToken`, redacted `toString`)
   - `EngineHealth(status, apiVersion, name)`, `PairStartResponse(requestId, pollToken, expiresIn)`, `PairStatusResponse`
2. `client/src/main/java/com/dominion/mobile/data/remote/engine/EngineConnectionStore.kt`
   - `EncryptedRecordStore(appContext, "dominion_engine_session", EngineSession::class.java)` 래퍼 + `deviceId()`(최초 1회 UUIDv4 저장)
3. `client/src/main/java/com/dominion/mobile/data/remote/engine/EnginePairingClient.kt`
   - 유일한 엔진용 OkHttp(connect 8s/read 15s/call 20s — 추론 호출은 read 120s/call 130s 별도 인스턴스), `followRedirects(false)`, 응답 크기 상한(JSON 16KB)
   - `health(origin)`, `startPair(origin, payload, deviceId, deviceName, appVersion)`, `pollStatus(origin, requestId, pollToken)`, `revoke(session)`, `complete(session, CloudCompletionRequest): CloudCompletionResponse`
   - 모든 URL은 `EngineUrlPolicy`를 통과한 origin에서만 만든다. 응답 JSON 필드 타입·길이 검증(기존 코드 스타일).
4. `client/src/main/java/com/dominion/mobile/data/remote/engine/EngineConnectionRepository.kt`
   - `StateFlow<EngineUiState>`: `Unpaired` / `Checking` / `Pending(requestId, name)` / `Connected(EngineSession)` / `Error(code, message)`
   - `suspend fun connectManual(url: String, token: String, lanEnabled: Boolean, allowCustomHttps: Boolean)` → 정책 검증(토큰은 `deng_…`) → `/api/health`(Bearer) 확인 → 저장
   - `suspend fun pair(payload: PairPayload, deviceName: String)` → start → 2초 폴링(exp까지) → approved면 저장
   - `suspend fun disconnect()` → revoke 시도 + 저장 clear
   - `suspend fun probe(): ProbeResult` (maintainSession용), `fun current(): EngineSession?`
   - `Mutex` 직렬화(기존 `CloudAccountRepository` 패턴)
5. `client/src/main/java/com/dominion/mobile/data/remote/engine/PairQrCodec.kt` (또는 `platform/PairQr.kt`)
   - `encode(payload): String`, `decode(text): PairPayload?` (JSON 파싱은 `EngineContract.parse`, QR 해독은 `ContactQr.decode`/`readImage` 재사용)
6. `client/src/main/java/com/dominion/mobile/ui/screens/settings/EngineConnectScreen.kt` (Compose, `tr(lang, ko, en)`)
   - 상태 카드(미연결/대기 중 “집 PC에서 승인하세요”/연결됨 `name`·호스트/오류)
   - 버튼: `QR 스캔`(카메라 권한 → 풀해상도 `TakePicture`+`CameraCapture.read`→`PairQrCodec`), `사진에서 QR 읽기`(`GetContent`+`ContactQr.readImage`), `주소 직접 입력`(URL+코드, 접힌 “고급”에 URL+토큰·LAN 허용 토글)
   - 연결됨이면 `연결 해제`, 하단에 `DOMINION Cloud 계정으로 계속하기`
7. 테스트(3개)
   - `client/src/test/java/com/dominion/mobile/data/remote/EngineContractTest.kt`
   - `client/src/test/java/com/dominion/mobile/data/remote/EnginePairingFlowTest.kt`(가짜 전송으로 상태 전이: pending→approved→저장 / 410·403 / revoke / 재페어링 시 기존 세션 유지)
   - `client/src/test/java/com/dominion/mobile/data/remote/EngineModeContractTest.kt`(`CloudAccountRepository` local 분기 규칙 — 순수 함수 수준에서 검증 가능한 부분)

### 3.3 v1에서 하지 않는 것 (명시 · 조용한 대체 금지)

- local 모드에서 **cloud 전용 기능은 “이 연결에서는 사용할 수 없습니다”로 끝난다**(또는 UI에서 숨김): `/v1/billing`, `/v1/models` 카탈로그, `serviceConnections`, `CloudMessengerRepository`, `submitCloudTask`/`cloudTask`/에이전트 잡, `transcribeForMobile`/`speakForMobile`/`voicePresets`/`previewVoice`, 딕테이션 WS(`DictationSession`), `realtimeCall`(LiveKit), `pushConfig`/`registerPush`(FCM), `nativeScreen`(SDUI), 보호 브라우저, `MobileVisionProvider`.
- `withSessionToken{}`은 local 모드에서 `IllegalStateException("로컬 연결에서는 지원되지 않습니다")`로 즉시 실패해야 한다.
- v2 후보(이 문서 범위 밖): 스트리밍(`stream:true`) WS 추론, 로컬 STT/TTS, 실시간 통화, Cloudflare Access 로그인 흐름, 다중 PC 프로필, 실시간 카메라 프리뷰 QR 스캐너.

---

## 4. PC(`branch1`) 측 최소 연동 요구사항 (계약)

`branch1`의 내부 파일명·라우트 구조는 이 문서에서 단정하지 않는다. 아래는 **앱이 기대하는 HTTP 계약**이고, `branch1` 쪽에서는 기존 로컬 HTTP 서버에 얇은 핸들러를 추가하면 된다. 포트 번호·이름은 예시(`4317` 공개, `4318` 관리)다.

### 4.1 리스너 분리 (핵심)

| 리스너 | 바인드 | Serve로 노출? | 라우트 |
|---|---|---|---|
| **공개 엔진** | `127.0.0.1:4317` | **예** (`tailscale serve --bg 4317`) | `/api/health`, `/api/pair/start`, `/api/pair/status`, `/api/pair/revoke`, `/v1/chat/completions`(+ 기존 엔진 API) |
| **관리** | `127.0.0.1:4318` | **절대 아님** | `GET /api/pair/pending`, `POST /api/pair/approve`, `GET /api/engine/devices`, `POST /api/engine/devices/{device_id}/revoke`, `POST /api/pair/code`(새 QR/코드 발급) |

- 관리 라우트가 공개 리스너(=Serve 경로)에 존재하면 안 된다. 폰에서 `https://<serve>/api/pair/approve`는 **404**여야 한다.
- 엔진은 `0.0.0.0`이 아니라 `127.0.0.1`에만 바인드한다. Tailscale Serve가 loopback으로 프록시한다.
- 관리 포트는 PC 화면(로컬 브라우저/앱 내부 호출/CLI)만 호출한다. Serve 프록시가 모든 요청을 127.0.0.1에서 보내므로 **IP만으로 공개/관리를 구분할 수 없다 → 리스너 분리가 유일한 경계**다.

### 4.2 엔드포인트 계약 (공개 리스너)

**① `GET /api/health`** — 헤더가 없으면 최소 정보만, `Authorization` 헤더가 있으면 토큰을 검증한다
```
(헤더 없음)                        200 {"status":"ok","api_version":1,"name":"집 PC"}
(유효한 Bearer deng_…)            200 {"status":"ok","api_version":1,"name":"집 PC","authenticated":true}
(틀린/폐기된 Bearer)              401 {"error":"unauthorized"} | {"error":"revoked"}
```
`api_version != 1`이면 앱은 “PC 앱을 업데이트하세요”로 중단. 토큰·계정·내부 경로·버전 해시를 응답에 넣지 않는다. Step 1(수동 URL+토큰)의 연결 확인도 이 엔드포인트로 한다(이미 폰에 저장된 토큰으로 60초 프로브).

**② `POST /api/pair/start`** — 인증 없음(셋업 코드가 증명)
```
요청 {"v":1,"code":"pair_<43>","device_id":"<uuidv4>","device_name":"<1..60자>","app":"dominion-app","app_version":"x.y.z"}
200  {"request_id":"<uuidv4>","poll_token":"<43자 base64url>","expires_in":300}
401  {"error":"invalid_code"}
410  {"error":"code_expired"}
409  {"error":"code_in_use"}      // 이미 다른 기기가 이 코드를 소비
429  {"error":"rate_limited"}
404  {"error":"pairing_disabled"} // PC에서 페어링 꺼 둔 경우
```
- PC는 셋업 코드를 **해시로만** 보관하고, 이 엔드포인트가 첫 유효 요청일 때 `request_id`에 바인드(1회 소비)한다.
- `expires_in` ≤ 300. `device_name`·`device_id`는 제어문자 제거 후 PC 승인 화면에 표시(HTML 삽입 금지, 텍스트로만).

**③ `GET /api/pair/status?request_id=<uuid>`** — 헤더 `X-Pair-Token: <poll_token>`
```
200 {"status":"pending"}
200 {"status":"approved","device_token":"deng_<43>"}   // 이 응답 1회에만 토큰 포함
403 {"error":"denied"} | {"error":"bad_poll_token"}
410 {"error":"expired_or_consumed"}
```
- `approved`+토큰은 최초 1회만. 그 다음 요청은 410(토큰 재전송 없음). 폴링 권장 간격 2초, 최대 `expires_in`.

**④ `POST /api/pair/revoke`** — `Authorization: Bearer deng_<43>`
```
요청 {}   → 200 {"status":"revoked"}   // 해당 기기 토큰 즉시 무효
```

**⑤ `POST /v1/chat/completions`** — `Authorization: Bearer deng_<43>` (v1 유일 추론 경로)
```
요청  = cloud-relay의 CloudCompletionRequest와 동일 JSON
       {"model":"dominion/free-auto","messages":[{"role":"user","content":"…"}],"max_tokens":512,"stream":false}
응답  = CloudCompletionResponse와 동일 JSON
       {"id":"<문자열>","model":"<실제 모델 id>","choices":[{"message":{"role":"assistant","content":"…"}}]}
```
- 앱은 기존 `CloudCompletionRequest.validated()`(messages 1..12, 총 UTF‑8 ≤ 24,000B, `stream=false`, max_tokens 1..1024)와 `CloudCompletionResponse.verified("dominion/free-auto")`(choices 1개, assistant, 내용 ≤ 16,000자, model 정규식 `[A-Za-z0-9@._:/-]{1,160}`)를 **그대로** 적용한다. 응답 `model`은 엔진이 실제로 쓴 모델 id를 돌려주면 된다.
- 타임아웃: 앱 connect 8초 / read 120초 / call 130초. 5xx·시간 초과는 오류로 표시(자동 cloud 우회 없음).
- 엔진 내부에서 모델 공급자 키는 PC에만 둔다. 폰은 키를 모른다.

**권장 헤더**: 응답 `Content-Type: application/json; charset=utf-8`, `Cache-Control: no-store`. 요청 본문 상한 64KB.

### 4.3 관리 리스너 계약 (127.0.0.1:4318, Serve 비노출)

| 메서드/경로 | 요청 | 응답 |
|---|---|---|
| `POST /api/pair/code` | `{}` | `200 {"code":"pair_…","exp":<unix>,"payload":{"v":1,"url":"https://<machine>.<tailnet>.ts.net","code":"pair_…","exp":…,"name":"…"}}` — PC 화면이 이 JSON을 QR로 그린다 |
| `POST /api/engine/devices/token` | `{"device_name":"<1..60자>"}` | `200 {"device_id":"<uuid>","device_token":"deng_<43>"}` — Step 1 수동 URL+토큰용. 평문 토큰은 이 응답 1회에만 표시 |
| `GET /api/pair/pending` | – | `200 {"pending":[{"request_id","device_id","device_name","requested_at"}]}` |
| `POST /api/pair/approve` | `{"request_id":"<uuid>","decision":"approve"\|"deny"}` | `200 {"status":"approved"\|"denied","device_id":"…"}` |
| `GET /api/engine/devices` | – | `200 {"devices":[{"device_id","device_name","created_at","last_seen_at","revoked_at"}]}` |
| `POST /api/engine/devices/{device_id}/revoke` | `{}` | `200 {"status":"revoked"}` |

- 새 코드 발급 시 이전 미사용 코드는 폐기(동시에 유효한 코드 1개).
- PC는 기기별 `token_hash`, `device_id`, `device_name`, `created_at`, `last_seen_at`, `revoked_at`을 자기 저장소(SQLite 등)에 보관한다.

### 4.4 Tailscale Serve 실행 예시

```bash
# 1) PC·폰 모두 같은 tailnet 계정으로 Tailscale 로그인 (tailnet HTTPS 인증서 사용)
# 2) branch1 엔진이 127.0.0.1:4317 에만 listen 중인 상태에서:
tailscale serve --bg 4317
tailscale serve status
#   https://<machine>.<tailnet>.ts.net  →  proxy http://127.0.0.1:4317

# 끄기: tailscale serve reset
```
- `tailscale funnel`(공개 인터넷 노출)은 **쓰지 않는다**.
- Serve는 요청이 tailnet에서 오면 `Tailscale-User-Login` 같은 신원 헤더를 붙인다(태그드 기기에는 없음). **선택적 강화**로만 참고하고, 인증의 근거는 항상 기기 Bearer 토큰이다.
- QR에 넣을 `url`은 `tailscale serve status`가 보여 주는 `https://<machine>.<tailnet>.ts.net`이다.

### 4.5 PC 저장·운영 원칙

- 페어링 코드: SHA‑256 해시 + 만료 시각(≤300초)만 저장, 1회 소비.
- 기기 토큰: `deng_`+43자 난수(32바이트, CSPRNG). 해시(SHA‑256)만 저장. 평문은 승인 1회 응답에만.
- 비교는 상수 시간. 실패 카운터(코드당 5회)로 무효화.
- 로그에 토큰·코드 원문 금지.

---

## 5. 단계별 구현 체크리스트 & 테스트 기준

> 각 Step은 **빌드 가능한 상태**로 끝내고, 기존 cloud 경로 회귀가 없어야 다음 Step으로 간다. 명령: `./gradlew :client:assembleDebug :client:testDebugUnitTest --no-daemon` (`.github/workflows/android.yml`과 동일).

### Step 1 — 수동 URL + 토큰 (기반 공사)
- [ ] `engine/EngineContract.kt` — `EngineUrlPolicy`·`EngineSession.validToken`·`PairPayload.parse` 구현
- [ ] `engine/EngineConnectionStore.kt` — `EncryptedRecordStore(appContext, "dominion_engine_session", EngineSession::class.java)`
- [ ] `engine/EnginePairingClient.kt` — `health()`만 먼저(+ 공통 요청/검증 함수), `complete()`는 Step 1 끝에서
- [ ] `engine/EngineConnectionRepository.kt` — `connectManual(url, token, lanEnabled, allowCustomHttps)` → `/api/health` 확인 → 저장 → `Connected`
- [ ] `CloudAccountRepository.kt` — local 분기 (a)~(f) (2.6·3.1 표)
- [ ] `AppContainer.kt` — `engineConnection` 추가, `CloudAccountRepository(app, engineStore)`로 전달
- [ ] `DominionAppRoot.kt` — 미연결 시 `EngineConnectScreen` → “DOMINION Cloud 계정으로 계속하기”로 기존 `CloudAccountScreen(entrySignIn=true)` 표시. `Routes.ENGINE_CONNECT` 등록
- [ ] `SettingsScreens.kt` — `집 PC 연결` 행
- [ ] `EngineConnectScreen.kt` — “주소 직접 입력”(URL+토큰), 연결됨 카드, `연결 해제`, 상태 표시(KO/EN)
- [ ] `AndroidManifest.xml` — `android:usesCleartextTraffic="true"` (2.1)
- [ ] `EngineContractTest.kt`:
  - [ ] `https://house-pc.tailxxxx.ts.net` 통과 / `http://house-pc.tailxxxx.ts.net` **거부** / `ws://house-pc.tailxxxx.ts.net` 거부
  - [ ] `http://100.64.1.2:4317` **거부**(평문 tailnet IP) / `http://8.8.8.8:4317` 거부 / `http://example.com` 거부
  - [ ] `http://192.168.0.10:4317` 은 `lanEnabled=false`면 거부, `true`면 통과 / 포트 없는 `http://192.168.0.10` 거부
  - [ ] `https://user@host`·`?q=`·`#f`·제어문자·>200자 거부
  - [ ] 토큰: `deng_`+43자만 통과, `dapp_…`·`deng_short` 거부, `toString()`에 토큰 없음
  - [ ] `PairPayload`: 정확히 5키만, `v!=1` 거부, 여분 키 거부, `code` 정규식, `exp` 검증
- [ ] **수용 기준(실기기/PC 수동)**: PC 관리 포트에서 기기 토큰 발급 → `curl -H "Authorization: Bearer $TOKEN" https://<machine>.<tailnet>.ts.net/api/health` → 200 `authenticated:true`, 잘못된 토큰이면 401. 폰에서 같은 URL+토큰 입력 → `Connected`. 앱 강제 종료 후 재실행 → 로그인 화면 없이 바로 메인 + 연결 유지. 비행기 모드에서도 세션 유지(네트워크 오류로 로그아웃 안 됨). PC에서 토큰 폐기 후 재시도 → 401 → 연결 화면.
- [ ] **회귀**: cloud 세션이 있는 기존 상태에서 앱 실행 → 예전처럼 cloud 모드(게이트·`CLOUD_ORIGIN` 요청 변화 없음). 기존 유닛 테스트 전부 통과.

### Step 2 — QR 스캔 + 페어링
- [ ] `EnginePairingClient` — `startPair`, `pollStatus`, `revoke`, `complete` 추가(2.4·4.2 계약 그대로)
- [ ] `EngineConnectionRepository.pair(payload, deviceName)` — 2초 폴링, 상태 전이(`Pending`/`Connected`/`Error`), 409/410/403/429 처리
- [ ] `PairQrCodec` — QR 해독은 `ContactQr.decode`/`ContactQr.readImage` 재사용, 생성은 `ContactQr.matrix` 패턴
- [ ] `EngineConnectScreen` — `QR 스캔`(권한 → `CameraCapture.create`+`ActivityResultContracts.TakePicture`, `CameraCapture.read`→Bitmap→`ContactQr.decode`), `사진에서 QR 읽기`(`GetContent`→`ContactQr.readImage`), 대기 중 문구 “집 PC 화면에서 승인하세요”
- [ ] 페어링 성공 시 `container.switchCloudAccount("local:<deviceId>")` → 필요하면 `MainActivity.recreateForCloudAccount()` (기존 `CloudAccountScreen.showAccount()` 패턴)
- [ ] `EnginePairingFlowTest.kt`(가짜 전송): `pending→approved`에서 토큰 저장/`410`에서 오류·미저장/`deny 403`/`revoke` 후 clear/새 페어링 실패 시 기존 세션 유지
- [ ] **수용 기준(실기기+PC)**: PC에서 QR 표시 → 폰 스캔 → PC 승인 목록에 `device_name` 표시 → 승인 → 폰 5초 내 `Connected`. 같은 QR 두 번째 폰 → `409` 안내. 만료 코드 → “새 QR 코드를 만들어 주세요”. 폰에서 `연결 해제` → PC 기기 목록 `revoked_at` 기록, 같은 토큰 요청 401. 폰에서 `https://<serve>/api/pair/approve` 호출 → **404**. 로그/크래시 문자열/`StateFlow` 어디에도 `deng_` 토큰 원문 없음.
- [ ] **회귀**: cloud 로그인·해제, `MobileHarness` 기본 추론 경로 변화 없음.

### Step 3 — Google Play 출시 전 점검
- [ ] **전송 보안 결정**: `usesCleartextTraffic=true` 유지(LAN 평문 고급 토글) 또는 https 전용으로 제거 — 결정 내용을 이 문서와 커밋 메시지에 남긴다. 유지 시 `EngineUrlPolicy` 게이트 테스트가 `http` 전면 차단(사설 IPv4+토글 ON 예외)을 보장
- [ ] 권한: 새 dangerous 권한 없음(INTERNET·CAMERA 기존). `allowBackup=false` 유지. `deviceId`가 하드웨어 식별자 아님
- [ ] 문구: KO/EN `tr(lang, …)` 일관, 소비자 화면에 “Tailscale/wss/포트” 노출 최소화, “가입 없이 집 PC에 바로 연결” 안내
- [ ] 상태 복원: 회전·프로세스 종료·페어링 도중 백그라운드 → 상태 유지/재개(폴링 재시작), 취소 시 저장 없음
- [ ] 실패 화면: HTTPS 인증서 오류, DNS 실패, PC 꺼짐, 401 revoked — 각각 다른 짧은 안내 + 재시도
- [ ] Data safety: 로컬 모드는 개발자 서버로 전송 없음(사용자 PC 직결) 명시. cloud 옵션을 쓰는 경우만 Google 로그인·Cloudflare 전송
- [ ] `.github/workflows/android.yml` 두 잡(assembleDebug+testDebugUnitTest, emulator instrumentation) 통과. 새 유닛 테스트 포함 전 수 통과
- [ ] 실기기 최소 2대(Android 12=`minSdk 32` 1대, 최신 1대)에서 Step 1·2 수용 기준 재확인
- [ ] README/AGENTS/docs 7종은 이 문서 범위에서 수정하지 않는다(필요하면 별도 커밋)

---

## 6. DeepSeek용 바로 실행 프롬프트 (5줄)

```
docs/TAILSCALE-PLAN.md를 읽고 Step 1만 구현해: 새 패키지 client/src/main/java/com/dominion/mobile/data/remote/engine/에 EngineContract·EngineConnectionStore·EnginePairingClient·EngineConnectionRepository를 만들고, AndroidManifest에 usesCleartextTraffic="true", SettingsScreens에 "집 PC 연결" 행, DominionAppRoot 게이트에 EngineConnectScreen(수동 URL+토큰)을 붙여라.
CloudAccountRepository는 cloud 경로를 그대로 두고 "cloud 세션 없음+엔진 세션 있음"일 때만 savedAccountId→"local:<deviceId>", maintainSession→/api/health, completeForMobile→엔진 /v1/chat/completions(기존 validated()/verified() 재사용), disconnect→revoke+clear로 분기해라.
토큰은 EncryptedRecordStore("dominion_engine_session")에만 저장하고 로그·toString·QR에 절대 넣지 마라. EngineUrlPolicy 규칙(http ts.net 거부, 평문 100.x 거부, 사설 IPv4+명시포트+토글만 http 허용)과 PairPayload 5키 규칙을 EngineContractTest로 고정해라.
마지막에 ./gradlew :client:assembleDebug :client:testDebugUnitTest --no-daemon 를 돌리고, 기존 cloud-relay 경로·기존 테스트가 변하지 않았음을 확인한 뒤 Step 1 체크리스트 결과만 보고해라. Step 2(QR·/api/pair/*)·Step 3은 아직 하지 마라.
```

---

## 부록 A. 앱 상태 전이 (`EngineConnectionRepository`)

```
Unpaired ──(QR/수동 입력)──> Checking ──(health 200)──> Connected(session)   [수동 토큰 경로]
Unpaired ──(pair start 200)──> Pending(requestId) ──(status approved + token)──> Connected
Pending ──(deny 403 | expired 410 | 취소)──> Error(code) ──> Unpaired
Connected ──(disconnect)──> Unpaired
Connected ──(probe 401 revoked/unauthorized)──> Unpaired(사유 표시)
Connected ──(probe 네트워크 오류)──> Connected 유지(오프라인 세션 보존)
```

`AppContainer`의 `activeScope`는 `CloudAccountRepository.savedAccountId()`에서 파생된다(기존 코드). 페어링/해제 직후 스코프가 바뀌면 기존 `switchCloudAccount(id)` → `MainActivity.recreateForCloudAccount()` 흐름으로 repository를 새로 만든다.

## 부록 B. 이 명세가 근거로 삼은 확인된 코드 사실

- `CloudAccountRepository.kt`: `CLOUD_ORIGIN`(플레이스홀더), `MobileSessionProtocol`(`dapp_`+`[A-Za-z0-9_-]{43}`, SHA‑256 해시), Retrofit `CloudApi`, `savedAccountId()`, `maintainSession()`, `refresh()`, `withSessionToken{}`, `completeForMobile()`(요청 모델 `dominion/free-auto`), `disconnect()`, `EncryptedRecordStore(appContext,"dominion_cloud_session",MobileSession::class.java)`.
- `CloudInference.kt`: `CloudCompletionRequest.validated()`, `CloudCompletionResponse.verified(requested)`.
- `AppContainer.kt`: `cloudAccount`, `mobileScope(id)` = `"mobile-account-"+SHA‑256(id).take(24)`, `activeScope`, `switchCloudAccount(accountId)`.
- `DominionAppRoot.kt`: 진입 게이트 `signedInAccount == null || (needsSignIn && state.call==null)` → `CloudAccountScreen(entrySignIn=true)`; 60초 `maintainSession()`.
- `MainActivity.kt`: `recreateForCloudAccount()`, `dominion://auth/complete` 무시.
- `SettingsScreens.kt`: “계정 및 이용” 그룹 → `Routes.CLOUD_ACCOUNT`.
- `EncryptedRecordStore.kt`: AndroidKeyStore `AES/GCM/NoPadding` 256, alias `dominion.cloud.session.aes.v1`(이 이름만 특례) 또는 `$name.aes.v1`.
- `ContactQr.kt`: `matrix/bitmap/decode(bitmap)/readImage(context, uri)` (ZXing core).
- `ContactImportScreen.kt`: `GetContent`+`ContactQr.readImage`, `TakePicturePreview`+`ContactQr.decode`.
- `CameraCapture.kt`: `create/read/discard`, FileProvider `.camera`.
- `CloudStreamingDictation.kt`: WS 핸드셰이크에 `Authorization: Bearer dict_…` 헤더.
- `DictationGrant.checked()`(`DictationSession.kt`): WS URL 호스트를 `CLOUD_ORIGIN` 호스트로 고정 검증 — local v1에서 이 경로를 쓰지 않는 이유.
- `AndroidManifest.xml` / `client/build.gradle.kts`: `minSdk 32`, `targetSdk/compileSdk 35`, `allowBackup=false`, `INTERNET`·`CAMERA` 선언, `usesCleartextTraffic`/`networkSecurityConfig` 없음, 의존성 `com.google.zxing:core:3.5.4`.
- `.github/workflows/android.yml`: `./gradlew :client:assembleDebug :client:testDebugUnitTest --no-daemon` + emulator(API 35) `scripts/android-emulator-check.sh`.
