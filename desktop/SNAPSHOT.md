# desktop/ 스냅샷 메모

- 원본: 공개 저장소 `hushmind3/dominion`의 `branch1` 커밋 `14bad8135bc8b7d2906efb44817805638826708c` (2026-12-29), 버전 `0.4.8`.
- 이 폴더는 그 시점의 **추적 파일 전체(643개)**를 옮긴 PC 본체 스냅샷이다. 실행·빌드는 [README.ko.md](README.ko.md), [docs/GETTING-STARTED.md](docs/GETTING-STARTED.md), [docs/DESKTOP.md](docs/DESKTOP.md).
- 원본의 `.github/`(워크플로 5개)는 이 저장소 루트 `.github/`와 섞이지 않도록 **제외**했다. 원본 워크플로 이름과 실행 명령은 [../docs/SET-LAUNCH-PLAN.md](../docs/SET-LAUNCH-PLAN.md) Phase 1에 옮겨 적었다.
- 공개 전 정리(플레이스홀더 치환): Worker 주소, D1·KV·VPC ID, Cloudflare account ID, LiveKit 서브도메인, Google OAuth client ID 2개, 테스트 계정 ID. 대상은 `cloud/wrangler.toml`, `cloud/README.md`, `web/.env`, `packages/sdk-typescript/src/cloud.ts`, `src/api/cloud_auth.rs`, `src/api/cloud_link.rs`, `src/engine/chat/provider.rs` 7개 파일이다.
- `cloud/`는 `branch1` 시점의 `dominion-cloud` Worker 스냅샷(마이그레이션 `0001`–`0002`)이다. 저장소 루트의 `cloud-relay/`(마이그레이션 `0004`–`0015`, `/v1/devices/relay` 포함)가 모바일 쪽 최신 Worker이므로 **둘을 각각 배포하지 말고 하나만 고른다** — [../docs/SET-LAUNCH-PLAN.md](../docs/SET-LAUNCH-PLAN.md) 1장 참조.
- `README.md`·`README.ko.md`의 GitHub 링크와 clone 주소는 원본 저장소(`hushmind3/dominion`) 기준 그대로다.
