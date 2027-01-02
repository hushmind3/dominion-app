# 선택(Optional) 모듈

여기 있는 것들은 **기본 DOMINION 앱/기본 사용에 필요하지 않습니다.** 사용자가 원할 때 본인 계정·키·비용으로 직접 붙이는 확장입니다.

| 폴더 | 용도 | 비용·가입 |
|---|---|---|
| `livekit-voice-agent/` | LiveKit 기반 양방향 실시간 음성 에이전트 | 사용자가 본인 LiveKit(Cloud 또는 자체 서버)·STT/TTS를 직접 가입·설정. 기본 앱은 휴대폰/OS 기본 음성 기능을 무료로 사용 |
| `LICENSE.livekit-agents` (위 폴더 내) | 사용한 LiveKit Agents 부품의 Apache-2.0 원문 | 본체는 루트 MIT |

같은 원칙으로 루트의 `cloud-relay/`(DOMINION Cloud Worker)와 `phone-bridge/`(전화 브리지)도 **선택 사항**이다. 기본 PC↔폰 연결은 같은 Wi‑Fi 자동 발견(mDNS/NSD)과 QR, 집 밖은 사용자가 본인 Tailscale을 쓰는 방식이며, 클라우드 가입 없이 동작한다.
