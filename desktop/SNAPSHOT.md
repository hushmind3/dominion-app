# desktop/ v0.4.8 기준 메모

- 버전 `0.4.8` (2026-12-29), PC 본체(`desktop/`) 추적 파일 643개.
- 실행·빌드는 [README.ko.md](README.ko.md), [docs/GETTING-STARTED.md](docs/GETTING-STARTED.md), [docs/DESKTOP.md](docs/DESKTOP.md).
- 인프라 값은 플레이스홀더다: `cloud/wrangler.toml`, `cloud/README.md`, `web/.env`, `packages/sdk-typescript/src/cloud.ts`, `src/api/cloud_auth.rs`, `src/api/cloud_link.rs`, `src/engine/chat/provider.rs`.
- `cloud/`는 구 `dominion-cloud` Worker(마이그레이션 `0001`–`0002`)다. 저장소 루트의 `cloud-relay/`(마이그레이션 `0004`–`0015`, `/v1/devices/relay` 포함)가 최신 Worker이므로 **둘을 각각 배포하지 말고 하나만 고른다** — [../docs/SET-LAUNCH-PLAN.md](../docs/SET-LAUNCH-PLAN.md) 1장 참조.
