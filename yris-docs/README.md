# Yris docs

Yris 프로젝트의 SDD 산출물 저장소.

- **[`context/`](./context/README.md)** — **여기부터 읽는다.** AI·신규 합류자가 작업 전 갖춰야 할 프로젝트 전체 문맥(제품·도메인·아키텍처·AI 파이프라인·컨벤션·로드맵·의사결정·제약). PRD/스펙보다 상위.
- [`templates/`](./templates/README.md) — 문서 빈 템플릿. 새 문서는 여기서 복사해 채운다 (PRD·ARCH·SPEC, 결정론/AI 분리).
- `prd/` — 제품 요구사항 문서(주제 단위)
- `architecture/` — 시스템 아키텍처 상세(주제 단위)
- `specs/` — 기능별 상세 스펙 (`YYYY-MM-DD-<주제>.md`)

작업 흐름은 SDD: `context/` → `prd/` → `specs/` → 구현. 스펙과 구현이 어긋나면 문서를 먼저 고친다. 자세한 규약은 [`CLAUDE.md`](./CLAUDE.md)·[`context/conventions.md`](./context/conventions.md).
