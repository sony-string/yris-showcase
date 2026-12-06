# yris-admin-extension

Yris **어드민 전용 크롬 확장**(MV3)이다. 관리자 크롬이 넷플릭스 공개 페이지와 비로그인 `Videos`, TVING 공개 API(`api.tving.com`·`gw.tving.com`), 쿠팡플레이 공개 API(`www.coupangplay.com`)를 읽어 어드민 화면(`admin.example.com`)에 돌려준다. 화면이 그 결과를 관리자 세션으로 admin-api에 올린다. 확장은 admin-api를 부르지 않고 어드민 자격도 갖지 않는다. TVING apiKey·고정 코드값은 화면이 admin-api `tving-config`에서 받아 메시지에 싣는다(LD-15).

- 정본: `yris-docs/story/fdh-230-같이보기-작품-회차-수집/fdh-288-어드민-수집-확장/spec.md`(SPEC-FDH-230-ext), SD-28·SD-29·LD-8·LD-9
- TVING: `yris-docs/story/fdh-409-같이보기-tving-지원/fdh-411-tving-어드민-수집/spec.md`(SPEC-FDH-409-admin §3.8~§3.10), 규약 4(LD-11, 영화 직접 넣기 SD-40·SD-41)
- 쿠팡플레이: 이슈 yris-cowatch-extension#66 계약서 §5·§14, 규약 6(영화 직접 넣기: `coupang-play-resolve`가 영화 ID면 소속 작품 = 자기 자신). 키가 없어 설정 메시지 없이 고정 쿼리로 부른다
- 화면 ↔ 확장 규약: `src/schemas/netflix-extension.ts`(이 레포가 정본, `yris-admin-web`에 같은 내용의 사본)
- 확장 ID: `nhakhfcmenccbpdephoefnneomcalcam`(매니페스트 `key`로 고정, 운영·개발 빌드 같음)
- 출처: `yris-admin-web` `feat/fdh-288-netflix-extension`의 `extension/`(8628bbe)에서 옮겨 왔다.

## 설치 (관리자)

운영판은 GitHub Releases에 zip으로 올라온다. **운영 어드민(`https://admin.example.com`) 전용**이다.

1. 최신 Release의 Assets에서 `yris-admin-extension-vX.Y.Z.zip`을 받아 압축을 푼다. 받은 파일은 같은 이름의 `.sha256`으로 확인할 수 있다(`shasum -a 256 -c yris-admin-extension-vX.Y.Z.zip.sha256`).
2. 크롬 `chrome://extensions`에서 오른쪽 위 「개발자 모드」를 켠다.
3. 「압축해제된 확장 프로그램을 로드」로 푼 폴더(맨 위에 `manifest.json`이 있는 폴더)를 고른다.
4. 카드의 ID가 위 확장 ID와 같은지 본다. 툴바의 퍼즐 아이콘에서 이 확장을 고정해 두면 켜고 끄기 쉽다.

업데이트는 새 zip을 **같은 폴더에 덮어 풀고** 확장 카드의 새로고침 버튼을 누른다. 카드를 지우고 다시 로드하면 켜짐 여부가 처음 값(켜짐)으로 돌아간다. 규약(`protocol`)이 바뀐 판을 다시 로드하지 않으면 화면이 「업데이트 필요」로 막는다.

## 개발 빌드

| 빌드                                  | 받는 화면 출처                     |
| ------------------------------------- | ---------------------------------- |
| 운영 `npm run build` → `dist`         | `https://admin.example.com`          |
| 개발 `npm run build:dev` → `dist-dev` | 위 + `http://localhost`(모든 포트) |

로컬 어드민 화면(`npm run dev`)에 붙일 때는 `npm ci` → `npm run build:dev` → `dist-dev`를 같은 방법으로 로드한다.

## 릴리스 (운영판 내기)

1. 기능 PR을 `develop`에 머지한다. `package.json` `version`과 `src/manifest.ts` `EXTENSION_VERSION`을 같은 새 버전으로 올려 둔다.
2. `develop` 커밋에 `vX.Y.Z` 태그를 달아 push한다. 태그는 `develop`에 있는 커밋에만 단다.
3. `release.yml`이 테스트 → `npm run package` → GitHub Release에 zip·`.sha256`을 붙인다. Release 본문 첫머리에 설치 방법·확장 ID가 들어가고 그 뒤에 자동 노트가 붙는다.
4. 같은 태그로 파일만 다시 붙일 때는 손으로 올린다. 기본 브랜치 `main`에 `release.yml`이 없어 Actions 수동 실행 버튼이 생기지 않는다. 그 **태그** 커밋에서 아래 순서로 돌린다.

   ```sh
   npm run build
   node scripts/package.ts --tag vX.Y.Z
   gh release upload vX.Y.Z release/yris-admin-extension-vX.Y.Z.zip release/yris-admin-extension-vX.Y.Z.zip.sha256 --clobber
   ```

`npm run package`는 로컬에서도 돈다. 운영 빌드를 검사해 하나라도 어긋나면 zip을 만들지 않고 실패한다.

- 매니페스트 `version` = `package.json` `version`(태그로 돌면 태그 `vX.Y.Z`와도 같아야 함)
- 운영 매니페스트 `externally_connectable`에 `localhost`가 없음
- `key`로 계산한 ID = `nhakhfcmenccbpdephoefnneomcalcam`

통과하면 `release/`에 `yris-admin-extension-vX.Y.Z.zip`(압축을 풀면 맨 위에 `manifest.json`)·`.zip.sha256`·`notes.md`가 생긴다. 태그를 흉내 내려면 `node scripts/package.ts --tag vX.Y.Z`(먼저 `npm run build`).

## 켜기·끄기

툴바의 확장 아이콘을 누르면 팝업이 뜬다(SD-29).

- 스위치로 켜고 끈다. 처음 설치하면 켜져 있다. 켜짐 여부 하나만 `chrome.storage.local`에 둔다.
- 꺼져 있으면 넷플릭스·TVING·쿠팡플레이를 부르지 않고, 툴바 아이콘에 「OFF」 배지가 붙는다. 어드민 화면은 「확장이 꺼져 있어요. 툴바 아이콘에서 켜 주세요」를 보인다.
- 수집 중에 끄면 그 자리에서 멈추고 아무것도 저장되지 않는다.
- 다시 켜면 어드민 화면에서 「다시 확인」을 누른다.

## 구조

- `src/background.ts` — 서비스 워커 입구. 포트 처리기·저장소 변경·배지를 붙인다.
- `src/connection.ts` — 포트 처리(출처·포트 이름·메시지 검사, 포트별 작업, 120초 상한, 20초 수명 유지, 끊김, 꺼짐). 넷플릭스·TVING·쿠팡플레이 작업이 같은 바닥을 쓴다.
- `src/http.ts` — OTT 공용 요청 바닥(`send`: 늘 `credentials: 'omit'`, 요청 상한, 작업 중단).
- `src/netflix/` — [비공개, 공개 저장소에서 제외] 페이지 해석·잘린 시즌 탐색(`collect`), 제목 조회(`lookupVideos`), 소속 확인(`resolveOwner`). `chrome` 없이 node에서 돈다.
- `src/tving/` — [비공개, 공개 저장소에서 제외] 검색(`search`)·묶음(`bundle`)·회차 수집(`collect`)·소속 확인(`resolve`). 출처 둘은 `origins.ts`, TVING 응답의 칸 자리·쪽 크기 같은 작업 0 값은 `shape.ts` 한 곳에 있다.
- `src/coupang-play/` — [비공개, 공개 저장소에서 제외] 회차 수집(`collect`)·소속 확인(`resolve`). 출처 하나는 `origins.ts`, 고정 쿼리·응답 칸 자리·쪽 크기는 `shape.ts` 한 곳에 있다.
- `src/enabled.ts` — 켜짐 여부 읽기·쓰기·구독과 배지.
- `src/popup/` + `popup.html` — 툴바 팝업.
- `src/manifest.ts` — 모드별 매니페스트·버전·key. 빌드 설정은 `vite.config.ts`.
- `scripts/package.ts`·`scripts/release.ts` — 릴리스 검사·zip·노트. 워크플로는 `.github/workflows/release.yml`.
- `public/icons/` — Yris 로고에 어드민 표시를 더한 아이콘. 원본 `assets/yris-logo.png`, 다시 만들기는 `npm run icons`(Python Pillow).

## 확인

- `npm test` — node 환경(넷플릭스·TVING·쿠팡플레이는 MSW 가짜, 팝업만 jsdom). 실제 OTT는 부르지 않는다. `src/manifest.test.ts`는 두 모드를 실제로 빌드해 본다.
- 서비스 워커 콘솔(확장 카드 「서비스 워커」 링크)에 수집마다 `requestCountry`가 한 줄 찍힌다. KR이 아니면 넷플릭스가 관리자 PC의 IP를 해외(또는 해외 VPN)로 본 것이다.

## 규약을 바꿀 때

`src/schemas/netflix-extension.ts`는 `yris-admin-web`에 같은 내용의 사본이 있다. 두 레포의 `netflix-extension.copy.test.ts`가 파일 SHA-256을 같은 값으로 고정한다.

1. 두 레포의 파일을 같은 내용으로 고친다. 메시지 모양이 바뀌면 `NETFLIX_EXTENSION_PROTOCOL`을 올린다.
2. 두 레포 테스트의 `CONTRACT_SHA256`을 새 값으로 바꾼다.
3. 두 PR을 함께 머지하고, admin-web 배포와 확장 다시 로드를 맞춘다.
