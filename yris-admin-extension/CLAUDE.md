# yris-admin-extension

Yris **어드민 전용 크롬 확장**(넷플릭스·TVING·쿠팡플레이 수집). 워크스페이스 `Yris/`의 하위 레포 하나다.

이 파일은 요약본이다. 어긋나면 `yris-docs`가 이긴다 — 코딩 규칙은
`yris-docs/context/frontend/conventions.md`, 확장 설계는
`yris-docs/story/fdh-230-같이보기-작품-회차-수집/architecture.md`와
`fdh-288-어드민-수집-확장/spec.md`(SPEC-FDH-230-ext), TVING은 `story/fdh-409-같이보기-tving-지원/`
`fdh-411-tving-어드민-수집/spec.md`(SPEC-FDH-409-admin), 쿠팡플레이는 이슈 yris-cowatch-extension#66의
계약서(§5). 기능 작업은 SPEC을 먼저 읽고 시작한다.

## 브랜치

- 통합은 `develop`, `main`은 릴리스 기준. 기능 PR은 `develop`으로 보낸다(`decisions.md` D-13).

## 검사

CI(PR) 필수 게이트 = **lint → format:check → typecheck → test → build → build:dev**. 로컬도 **Node 24**로 돌린다
(`.nvmrc`). Node 25는 jsdom Storage를 가려 팝업 테스트가 흔들릴 수 있다.

| 명령                   | 설명                                                     |
| ---------------------- | -------------------------------------------------------- |
| `npm run lint`         | ESLint. 경고 수 = 미상환 `STUB(...)` 부채 카운터         |
| `npm run format:check` | Prettier                                                 |
| `npm run typecheck`    | `tsc` (src + 설정 파일)                                  |
| `npm test`             | Vitest. 매니페스트·아이콘은 두 모드를 실제로 빌드해 본다 |
| `npm run build`        | typecheck → 운영 빌드 `dist`                             |
| `npm run build:dev`    | 개발 빌드 `dist-dev`(localhost 화면도 받음)              |
| `npm run package`      | 운영 빌드 검사 → 릴리스 zip·sha256(`release/`)           |

## 지켜야 할 것

- 경로 별칭 `@/` = `src/`.
- `chrome` 전역은 `src/background.ts`와 `src/popup/popup.ts`만 쓴다. 나머지는 주입받아 node에서 시험한다.
- 입구는 `./zod-jitless`를 맨 먼저 import한다(MV3 CSP가 Zod eval 확인을 위반으로 남긴다).
- 권한·host 권한·`externally_connectable`을 바꾸면 `src/manifest.ts`와 `src/manifest.test.ts`(케이스 1)를 함께 고친다.
- 매니페스트 `key`를 바꾸지 않는다 — 확장 ID가 바뀌면 화면(`NETFLIX_EXTENSION_ID`)이 확장을 못 찾는다.
- `src/schemas/netflix-extension.ts`는 `yris-admin-web`에 사본이 있다. 고칠 때는 README 「규약을 바꿀 때」대로 두 레포를 함께.
- 넷플릭스·TVING·쿠팡플레이에서 받은 값(제목 등)은 저장·로그하지 않는다(NFR-2·NFR-3). 저장소에는 켜짐 여부만 둔다(SD-29).
- TVING 주소는 `src/tving/origins.ts` 두 출처뿐, apiKey·고정 코드값은 코드에 두지 않는다(메시지 `config`, LD-15). TVING 응답 칸 자리는 `src/tving/shape.ts`에만 둔다.
- 쿠팡플레이 주소는 `src/coupang-play/origins.ts` 한 출처뿐, 키가 필요 없어 고정 쿼리는 `src/coupang-play/shape.ts` 상수다(설정 메시지 없음). 응답 칸 자리도 `shape.ts`에만 둔다.
- 운영판은 `develop` 커밋의 `vX.Y.Z` 태그로만 낸다(`release.yml`이 Release에 zip을 붙인다). 버전을 올릴 때 `package.json`과 `src/manifest.ts` `EXTENSION_VERSION`을 함께 올린다.
