# docs — SDD 산출물 저장소

Yris의 PRD, 아키텍처 문서, 스펙을 관리하는 레포. 워크스페이스 공통 규칙은 루트의 `CLAUDE.md`를 따른다.

## 디렉토리 구조

- `context/` — **프로젝트 전체 문맥. 작업 전 먼저 읽는다.** 진입점은 [`context/README.md`](context/README.md). 제품·도메인·아키텍처·AI 파이프라인·컨벤션·로드맵·의사결정·제약을 담는다(PRD/스펙보다 상위).
- `templates/` — 문서 빈 템플릿(PRD·ARCH·SPEC, 결정론/AI 분리). 새 PRD/스펙은 여기서 복사해 채운다. 진입점은 [`templates/README.md`](templates/README.md).
- `story/<base>/` — 스토리(기능) 단위 SDD 산출물. `base` = 연결 티켓 키(없으면 주제 슬러그), 폴더명은 키만. PRD `prd.md` · ARCH `architecture.md` · SPEC `<task-key>/spec.md` · 결정 스테이징 장부 `decision.md`(SD-n — 전역 `context/decisions.md` 반영 전 임시 장부, `/merge-decisions`가 반영 후 삭제). 인덱스 `story/README.md`(기계 유지). 키 규칙 정본은 `.claude/skills/_shared/ticket-context.md`.

> **핵심 전제 2가지** (자세한 건 `context/` 참고): ① **회차 게이팅** — 사용자 진행도 이후 정보는 절대 노출 금지(스포일러=치명적). ② 기획서 합본은 초기 스냅샷이며, 라프텔 거절→1차는 넷플릭스 대상·가이드 우선 등 이후 회의 결정이 최신이다.

## 작성 규약

- 코드 근거를 인용할 때는 워크스페이스 루트 기준 상대 경로를 쓴다 (예: `backend/yris/src/main/java/com/yris/YrisApplication.java:10`).
- 형제 서비스 레포(`../yris-core-api`·`../yris-core-web`·`../yris-guide-generator` 등 — 전체 지도는 워크스페이스 루트 `CLAUDE.md`)의 코드를 읽고 문서를 작성한다. 코드베이스 파악은 각 레포의 `CLAUDE.md` 요약을 먼저 읽고, 필요한 부분만 코드로 파고든다.
- SDD 산출물은 스토리 폴더 `story/<base>/`에 둔다(`prd.md`·`architecture.md`·`<task-key>/spec.md`). 폴더명은 base 키만.
- 스펙이 구현과 어긋나면 스펙을 먼저 고치고 구현이 따라가게 한다.
