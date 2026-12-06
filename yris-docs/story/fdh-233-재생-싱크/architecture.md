# Architecture: 같이보기 재생 싱크

| 항목 | 값 |
|---|---|
| 문서 ID | ARCH-FDH-233 |
| 목적 | 방장 넷플릭스 화면 보고로 방 재생 상태를 맞추는 일을 cowatch 서버와 확장에 어떻게 만들지의 청사진 |
| 작성자 | 김영표 (BE / 확장, JIRA FDH-233) |
| 선행 문서 | PRD-FDH-233 (Approved) |
| 후행 문서 | SPEC-FDH-233-sync-api · SPEC-FDH-233-sync-engine · SPEC-FDH-233-sync-bar |
| 상태 | Approved |
| 최종 수정일 | 2026-10-29 |
| 변경 이력 | 2026-10-29 재생 화면을 떠난 방장은 연결이 끊긴 방장과 같이 넘어감 (FDH-234 SD-34) |

> 참조: `decisions.md D-n`·`constraints.md C-n`은
> `context/` 문서, `SD-n`은 이 스토리 `decision.md`,
> `LD-n`은 이 문서 §6의 로컬 결정. 「계약 n-m」은 같이보기
> 공통 인터페이스 계약(FDH-220,
> `context/cowatch/interface-contract.html`)의 절.
> A·B·C는 계약의 소유 구분(A 방·접속·권한 FDH-252·253,
> B 작품·동기화·확장, C 채팅).
>
> **AI 도메인 해당 없음.** 모델을 부르는 곳이 없음. §3 AI
> 절과 §10은 "해당 없음".

---

## 1. 개요 & 설계 원칙

- cowatch-api에 `sync` 도메인을 둠. 방마다 재생 상태 하나를
  Redis에 두고, 방장 보고를 받은 서버가 덮어쓴 뒤 바로 방
  전원에게 방송함(SD-24).
- 방장 넷플릭스 화면이 방 기준. 방장은 넷플릭스를 직접
  조작하고, 방장 확장이 보고 간격 n초마다, 그리고 바뀌면
  바로 보고함(SD-25·29).
- 참가자 확장은 방송을 넷플릭스 탭에 적용하고, 차이가
  3초를 넘으면 「동기화」를 켬. 앞서면 되돌림(SD-4·13).
- 다음 화는 방장 싱크 바 「다음 화」로만 넘어감. 방장이
  누른 넷플릭스 「다음 화」 버튼도 같은 동작(SD-38). 그
  전에는 모든 탭을 끝 1초 전에 멈춰 둠. 종료 회차는
  끝까지 재생해 방장 보고로 완료함(SD-30·32·33).
- 보고가 끊기면 「방장 신호 없음」, 방장 연결이 끊기면
  위임까지 남은 초를 참가자에게 보임(SD-27·31).

**핵심 원칙**

- **상태는 한 곳, 바꾸는 길은 한 스크립트**: 재생 상태는
  Redis hash 하나. 보고·침묵 마감(보고가 3n 동안 없을 때
  도는 예약)·방장 교체는 Redis Lua(Redis 안에서 끊기지
  않고 한 번에 도는 스크립트) 한 번으로 끝냄(LD-2·SD-12).
- **보고 한 번 = Lua 한 번 = 방송 한 번**: 스윕은 침묵
  마감만 다룸(LD-4·5).
- **참가자만 방송을 따름**: 방장 화면이 기준이라 첫 보고
  전 맞춤 말고는 방송으로 움직이지 않음(LD-14).
- **방송은 매번 전체 상태**: 하나만 받아도 맞춰지고, 빠진
  방송은 다음 보고가 메움(LD-5·6).
- **확장은 PC 시계를 믿지 않음**: 받은 순간을 기준으로
  위치를 셈(LD-6).

## 2. 기술 제약 & 목표

| 항목 | 값 |
|---|---|
| 성능 목표 | 서버가 받은 방장 보고가 참가자 화면 하나에 1초 안에 적용 95% · 「동기화」 뒤 차이 1초 안 95%(SD-9, SC-2·3). 참고 실측: 채팅 전달 p95 약 0.1초(ARCH-FDH-237 부하 측정) |
| 제약 | 방장은 넷플릭스를 직접 조작하고 확장이 보고(SD-25) · 안내는 사이드 패널만(SD-2) · 참가자 뒤 자동 보정 없음, 앞서면 되돌림(SD-4·13) · 다음 화는 방장 싱크 바 「다음 화」와 같은 동작만(방장이 누른 넷플릭스 「다음 화」 버튼 포함, SD-30·38), 그 전엔 끝 1초 전 멈춤(SD-33) · 반영 속도 운영 보고·집계 없음(LD-8) · 방송 길은 A의 브리지(계약 5-1, 과부하 때 버림) · 연결당 수신 초당 [비공개]프레임(계약 1-4) · Redis는 core와 공유하는 단일 노드, 열린 방 키는 TTL 없음(ARCH-FDH-252 D-7·D-11) |
| 규모 | 한 방 최대 500명(FDH-244 목표 부하) · 열린 방 약 300 이하(ARCH-FDH-252 §4.2) · 동시 접속 평상시 2만·피크 10만(ARCH-FDH-237 §2) |
| 처리 모드 | 온라인 실시간. 확장↔서버는 STOMP(계약 1-4). 방장 보고는 n초마다, 그리고 바뀌면 바로 보내고 받은 서버가 바로 방송. 확장은 입장·재연결 스냅샷과 가진 것보다 큰 `syncVersion`의 스냅샷(`sync` 여섯 칸, SD-17)을 받을 때 REST 조회를 한 번 부르고, 재연결 뒤 5초 안에 재연결 스냅샷이 없을 때도 한 번 부름(SD-14). 스냅샷은 FDH-234 `ext-connection`이 받음 |
| 비용 목표 | N/A — AI 호출 없음. 새 저장소 없음(LD-1·LD-8) |

## 3. 시스템 구조 & 컴포넌트

### Frontend — `yris-cowatch-extension` 사이드 패널

싱크 판단·방장 보고·싱크 바는 사이드 패널에 둠(LD-7). 그
밖의 확장 일은 FDH-234가 만듦(FDH-234 SD-15·SD-17·
SD-20~24):
- 골격: 방 화면 틀, 연 방 목록(패널이 자기 탭의 방 하나를
  넣어 첫 줄이 곧 보이는 방)과 입장 스냅샷, 넷플릭스 탭 통로
  `playerChannel`(방마다 그 방 짝 탭 하나)
- `ext-connection`: 패널마다 STOMP 연결 하나, 그 패널이 연
  방 구독(FDH-234 SD-22), 재접속, 방마다 연결 상태 값,
  보내기, 방 알림 전달, 재연결 뒤 방 정보 다시 받기
- `ext-player`: 넷플릭스 탭의 플레이어 어댑터(FDH-232 통합).
  화면 안 회차 바꾸기 막기(FDH-234 SD-21). 막은
  「다음 화」 버튼 누름은 `player/next-pressed`로
  알림(SD-38). 방장 잠금은 켜지 않음(SD-25)
- `ext-room`: 방 상태(방장·내가 방장인지·방장 접속·종료·
  강퇴·시작 회차·연결 상태, FDH-234 SD-23, 방장 접속은
  이 스토리 SD-31), 참여자 목록, 강퇴 안내(패널 전체), 방
  종료 띠

스택은 FDH-234 SD-15(WXT·React·TypeScript·Zustand·
Vitest 등).

| 모듈 | 책임 | 슬라이스 |
|---|---|---|
| SyncStore | 받은 `sync.state` 보관. 큰 `syncVersion` 채택(LD-6) | engine |
| SyncEngine | 기준 위치 계산, 참가자 차이·3초 판정, 앞섬 되돌림, `changeVersion`이 오를 때만 적용 명령, 회차 끝 대기와 「다음 화 대기중」, 종료 회차 90% 판정(SD-35), 참가자 안내 상태, 숨은 패널의 회차 열기 미룸(§5.6, SD-34) | engine |
| HostReporter | 방장 탭 상태를 n초마다·바뀌면 바로 `report`로 보냄, 첫 보고 전 맞춤, 「다음 화」 열기(싱크 바 버튼·탭의 `player/next-pressed`, SD-38)(§5.6, LD-14) | engine |
| PlayerBridge | 골격 탭 통로 `playerChannel`로 어댑터 메시지를 주고받음(§5.5, 정본 ARCH-FDH-234 §5.6). 명령은 그 패널이 연 방(FDH-234 SD-22)에만 | engine |
| SyncBar | 싱크 바 화면(방 회차·방장·내 상태·차이·안내·「다음 화 대기중」·방장 상태 문구와 「다음 화」, 방장 재생 화면의 「내가 방장이에요」 카드 SD-39, 멈춤·마지막 회차 카드 SD-35·36), 접기·펼치기, 연결 상태 화면(불러오는 중·다시 연결하는 중·연결 끊김, FDH-234 SD-23). 강퇴·방 종료 화면은 FDH-234 `ext-room` | bar |

- 화면 상태의 정본은 Figma `💻 FDH-233 같이보기 재생 싱크`
  (PRD §7).
- 서비스 워커는 싱크에 관여하지 않음.

### Backend — `yris-cowatch-api` `sync` 도메인

`backend/backend-module.md` §3 표준(단일 모듈, 도메인
패키지별 3레이어, ArchUnit 룰). 패키지
`com.yris.cowatch.sync`.

- **controller.external**: STOMP 하나(§5.1)
  `@MessageMapping("/rooms/{roomId}/sync")` · REST
  `GET /v1/rooms/{roomId}/sync`(§5.3).
- **service**
  - 보고: 형식 검사 → `RoomAccess.isHost`로 빨리 거름 →
    `sync-op` Lua(§4.3) → 받아들이면 받은 서버가 바로
    방송·사건 발행(§5.4). 주기 보고가 마지막 방송 뒤 n/2
    안이면 저장만(서버 하한). 거절은 오류 없이 버림(LD-5).
  - 침묵 스윕: 1초마다 때가 된 `silence`를 꺼내 같은
    Lua로 실행(LD-4).
  - 보고 간격: 방마다 n을 정함(LD-13).
  - 상태 제공: `SyncStateProvider` 구현(계약 6-2, SD-17·
    19). 상태를 새로 만드는 곳은 `RoomCreated`·REST 조회·
    보고·스윕(LD-1). `stub` 프로파일에서는 A의
    `FixedSyncStateProvider`가 이 자리(SD-18).
  - 수명 사건 소비: `RoomCreated` · `HostChanged` ·
    `RoomEnded`(§5.4).
- **A가 제공하고 B는 쓰기만 하는 것**: STOMP 설정·인터셉터,
  `RoomEventBus` 브리지와 그 게이지, `RoomAccess`, 설정
  `yris.presence.grace-period`(값만, SD-31), 계약 타입
  `common.syncstate`(ARCH-FDH-252 room-core).
- **B 안의 다른 도메인**: `CatalogClient`(FDH-230
  catalog, 회차 순서·`runtimeSec`·넷플릭스 ID).
- 로그: A의 마스킹 필터는 `sync` 로거에 걸리지 않음
  (FDH-253 장부 SD-13). 토큰·IP를 로그에 싣지 않음.

### 인프라 — `yris-infra`

- 새로 만드는 인프라·RDS 표 없음. A가 만든 Redis·브로커를
  그대로 씀(LD-1·LD-8).

### AI · 파이프라인

해당 없음.

### 다이어그램

```mermaid
graph TD
  subgraph EXT[확장]
    TAB[넷플릭스 탭<br/>플레이어 어댑터 FDH-234]
    PANEL[사이드 패널<br/>SyncEngine · HostReporter · SyncBar]
  end
  subgraph API[cowatch-api 서버 N대]
    SYNC[sync 도메인<br/>보고 · 침묵 스윕 · 상태 제공]
    A[A: STOMP · RoomAccess · 브리지]
    CAT[catalog: CatalogClient]
  end
  R[(Redis 공유 노드<br/>B 상태 · silence 예약 · A 방 상태)]
  MQ[[RabbitMQ 브리지 cowatch.rooms]]
  TAB <-->|위치·상태·명령| PANEL
  PANEL -->|SEND /app/rooms/id/sync report| A --> SYNC
  SYNC -->|Lua 한 번| R
  SYNC -->|받자마자 RoomEventBus| MQ -->|/topic/rooms/id/sync| PANEL
  SYNC --> CAT
  SYNC -->|EpisodeChanged · EpisodeCompleted| A
```

## 4. 데이터 모델

RDS 표는 없음. 재생 상태는 Redis에만 둠(LD-1). 키는
계약 3-3 규약(`cowatch:{domain}:room:{roomId}:*`)을 따르고
TTL을 달지 않음(공유 노드의 축출은 TTL 키만 지움, ARCH-FDH-252
§4.2). `RoomEnded`에서 지움.

### 4.1 Redis 키 (B 소유)

| 키 | 모양·내용 | 쓰는 쪽 |
|---|---|---|
| `cowatch:sync:room:{roomId}:state` | hash. 재생 상태(§4.2) | 보고·교체·침묵 Lua, 초기화 |
| `cowatch:sync:timers` | zset. 멤버 `{roomId}:silence`, 점수 = 침묵 마감 시각(ms). 종류는 `silence` 하나 | 초기화·보고·침묵 Lua가 넣거나 미루고, 스윕이 꺼냄 |

### 4.2 재생 상태 칸

| 칸 | 뜻 |
|---|---|
| `cowatchTitleId` · `endCowatchEpisodeId` | 초기화 때 방 스냅샷에서 복사. 방 범위는 바뀌지 않음 |
| `episode` · `runtimeMs` · `netflixVideoId` · `final` | 현재 회차 참조(계약 1-1 `{cowatchEpisodeId, season, episode}`), 저장 러닝타임(`runtimeSec` × 1000, 없으면 빈 값, 종료 회차 완료에만 씀), 넷플릭스 영상 ID, 종료 회차 여부(범위 끝이거나 그 뒤 범위 회차가 모두 링크 없음) |
| `status` | 재생 상태. `PREPARING`(준비중) · `PLAYING`(재생) · `PAUSED`(중지) · `BUFFERING`(방장 버퍼링) · `AD`(방장 광고)(SD-3·22·26) |
| `positionMs` · `referenceAt` | 마지막으로 받아들인 방장 보고 위치와 그 시각(Redis `TIME`). 재생 중이면 지금 위치 = `positionMs` + (지금 − `referenceAt`) |
| `reportHostVersion` · `reportSeq` | 마지막으로 받아들인 보고의 방장 버전·순번(LD-12) |
| `changeVersion` · `lastCause` | 마지막 바뀜(주기 보고가 아닌 변경)을 받아들인 `syncVersion`과 그 원인 |
| `reportIntervalMs` | 서버가 정한 보고 간격 n(LD-13). 새 방장 직후 남은 2초 횟수는 내부 칸(이름은 SPEC) |
| `hostReporting` | 방장 보고가 살아 있는지. 받아들인 보고가 오면 true, 침묵 마감·방장 교체 때 false |
| `lastBroadcastAt` | 마지막 방송 시각. 서버 하한 판정에 씀(LD-5) |
| `completed` | 종료 회차 완료 뒤 true. 이후 보고는 상태를 바꾸지 않음 |
| `syncVersion` | 이 상태를 받아들인 Redis 시각(ms). 이전 값보다 작거나 같으면 이전 값 + 1(LD-10) |

### 4.3 상태 전이

보고·침묵 마감·방장 교체는 모두 `sync-op` Lua 하나로
처리함. Lua는 A의 방 상태 hash에서 현재 방장·방장 버전·
열린 방인지를 함께 읽음(SD-12). A 키를 읽는 스크립트는 이
Lua 하나(SD-20).

| 사건 | 조건 | 결과 |
|---|---|---|
| 초기화(`RoomCreated`, 또는 상태 없는 LIVE 방에 REST 조회·보고·스윕이 닿음) | 열린 방(`RoomCreated` 스냅샷 또는 `RoomAccess.find`로 확인, SD-20) | 시작 회차 0:00 `PREPARING`, `hostReporting` false, n 30초, `silence` 예약(SD-5) |
| 보고 공통 | 보고자가 A의 현재 방장이고 `hostVersion` 같음 · (방장 버전, 순번)이 앞으로 감(`newhost`는 순번 무관, LD-12) · `cowatchEpisodeId`가 방 회차 · 끝나지 않은 방 | 위치·재생 상태 덮어씀, `referenceAt` = Redis `TIME`, `hostReporting` true, n 다시 계산, `silence` = 지금 + 3n(n을 막 바꿨으면 max(옛 n, 새 n) × 3). 조건이 하나라도 어긋나면 버림 |
| 보고 `tick` | n이 그대로이고, 마지막 방송 뒤 n/2 안이고, `hostReporting`이 이미 true | 저장만. 버전은 올리고 방송하지 않음(LD-5). 아니면 방송 |
| 보고 `play`·`pause`·`seek`·`buffer`·`ad`·`newhost` | — | `changeVersion` = 새 `syncVersion`, 방송. `newhost`면 n 2초 세 번 |
| 보고, 방이 `PREPARING` | `status`가 `PLAYING`이 아님 | 위치만 덮어쓰고 `PREPARING` 유지(SD-5) |
| 보고 `episode` | `netflixVideoId`가 범위 안 다음 회차 영상(`CatalogClient`, 링크 없는 회차 건너뜀) | 다음 회차로 바꾸고 위치·재생 상태는 보고 값. `EpisodeCompleted`(옛 회차, 건너뛴 링크 없는 회차마다) 뒤 `EpisodeChanged`. 아니면 버림(SD-30) |
| 보고, 종료 회차 | `final`이고 보고 위치 ≥ `runtimeMs`, 또는 `status` `ENDED` | `completed`, `PAUSED`. `EpisodeCompleted`(범위 끝까지 건너뛴 회차 포함). 범위 끝 회차 완료가 빠지면 마지막에 하나 더(SD-32) |
| 보고 `status` `ENDED`, 종료 회차 아님 | — | `PAUSED`로 저장 |
| `silence` 마감 | 점수가 같음 | `hostReporting` true면 false로 바꾸고 방송(`cause` `silence`). 예약을 다시 잡음(간격은 SPEC). A 방이 없거나 끝났으면 B 키 삭제 |
| n 변경 | 받아들인 보고·교체가 n을 바꿈(부하 단계 전환은 다음 보고·교체 때 반영) | 바뀜 보고·교체는 그 방송에 새 n을 실음. n을 바꾼 `tick`은 하한과 관계없이 그 방송의 `cause`를 `interval`로 함. n만 알리는 방송을 따로 내지 않음(LD-13) |
| `HostChanged` | 사건 `hostVersion` > `reportHostVersion` | `hostReporting` false, `reportHostVersion` = 새 버전, 순번 비움, n 2초 세 번, 방송(`host-changed`). 아니면 그대로(멱등) |
| `RoomEnded` | — | 상태·예약 삭제(여러 번 받아도 같음) |

- 다음 회차 = `CatalogClient` 응답의 시즌 → 화 순서에서 현재
  다음. 링크 없는 회차(`urlStatus` `MISSING`)는 건너뜀.
  종료 회차는 방 범위 끝, 또는 그 뒤 범위 회차가 모두 링크
  없는 회차(`final`).
- 초기화 스크립트는 A 키를 보지 않음. 그 사이 끝난 방에
  상태가 생기면 다음 `silence` 마감의 Lua가 A 키 없음을 보고
  지움(§5.4).
- 배포 때 옛 예약 멤버(`:resend`·`:autoplay`·`:runtime`)를
  한 번 지움(LD-15).

**불변식**

- 방마다 상태 hash 하나. Lua 밖에서 쓰지 않음.
- `syncVersion`은 줄지 않음(다시 만든 상태 포함, LD-10).
- A의 현재 방장이 아니거나 (방장 버전, 순번)이 뒤로 간
  보고는 상태를 바꾸지 않음(SD-12, LD-12).
- 방 회차를 바꾸는 길은 `episode` 보고 하나(SD-30).
- 예약 목록에는 방마다 `silence` 항목이 최대 하나.
- `completed` 뒤에는 상태가 바뀌지 않음.

```mermaid
erDiagram
  SYNC_STATE ||--o| SYNC_TIMER : "방마다 silence 최대 하나"
```

## 5. 인터페이스 & 계약

계약 6-2·6-3(B 소유)은 §5.2~§5.4 모양을 따름.
`SyncState`·`SyncStateProvider` 인터페이스 문장은 그대로
(SD-17). 계약 A 절에 남은 어긋남은 §7 역반영.

### 5.1 확장 → 서버: `SEND /app/rooms/{roomId}/sync`

본문 `{ "type": "report", … }` 하나. 보내는 쪽은 방장 확장.

| 칸 | 뜻 |
|---|---|
| `seq` | 방장 버전마다 늘어나는 순번(LD-12) |
| `hostVersion` | 보고자가 아는 A 방장 버전 |
| `cowatchEpisodeId` | 보고자가 아는 지금 방 회차 |
| `netflixVideoId` | 방장 탭 영상 ID. `episode`면 새로 연 다음 회차 영상 |
| `positionMs` | 방장 탭 위치 |
| `status` | `PLAYING` · `PAUSED` · `BUFFERING` · `AD` · `ENDED` |
| `cause` | `tick`(n초 주기) · `play` · `pause` · `seek` · `buffer` · `ad` · `episode` · `newhost`(첫 보고) |
| `skip` | 선택. `seek`일 때만 `intro`(넷플릭스 오프닝 건너뛰기) · `recap`(요약 건너뛰기). 그 밖이면 이 칸만 버림(SPEC-FDH-376) |

- 답은 없음. 방장은 방송에서 `reportIntervalMs`만 읽음.
- 방장 아님·순번 역행·다른 회차·끝난 방은 오류 큐 없이
  버림(LD-5). 헤더 `x-request-id`는 필수가 아님.
- 바뀜 보고는 최소 간격으로 묶어 연결당 수신 상한(초당
  [비공개], 계약 1-4) 밑으로 보냄. 간격은 SPEC.

### 5.2 서버 → 확장: `/topic/rooms/{roomId}/sync`

봉투는 계약 4-4. type은 `sync.state` 하나(계약 6-3).
payload는 B 본문(SD-17). 보고·침묵·교체·n 변경이 모두
같은 모양.

```json
{
  "episode": { "cowatchEpisodeId": 525, "season": 1, "episode": 5 },
  "status": "PLAYING",
  "playing": true,
  "positionMs": 750400,
  "referenceAt": "2026-10-07T12:05:05.214Z",
  "syncVersion": 1791374705214,
  "changeVersion": 1791374690021,
  "reportSeq": 412,
  "reportIntervalMs": 5000,
  "hostReporting": true,
  "hostGraceMs": 60000,
  "completed": false,
  "finalEpisode": false,
  "ott": { "provider": "NETFLIX", "videoId": "81234567", "url": "https://www.netflix.com/watch/81234567", "urlStatus": "OK" },
  "cause": "tick",
  "skip": null,
  "autoPlayInMs": null,
  "autoPlayArmed": false,
  "runtimeMs": null,
  "requestId": null
}
```

| 칸 | 뜻 |
|---|---|
| `positionMs` · `referenceAt` | 마지막 보고 위치와 받아들인 Redis 시각을 보내는 순간 기준으로 다시 계산 |
| `playing` | 공유 타입 `SyncState`와 같은 칸(`status == PLAYING`) |
| `changeVersion` | 마지막 바뀜을 받아들인 `syncVersion`. 모든 방송에 실림(LD-6) |
| `reportSeq` | 마지막으로 받아들인 방장 순번 |
| `reportIntervalMs` | 서버가 정한 n. 방장만 씀(LD-13) |
| `hostReporting` | false면 참가자 안내(§5.6): `host-changed` 뒤 「새 방장 연결 중」, `silence` 뒤 「방장 신호 없음」. 새 방 첫 보고 전(방장 영상 없음)은 안내 없이 「준비중」 그대로 |
| `hostGraceMs` | 방장 유예 길이. 설정 `yris.presence.grace-period` 값(SD-31) |
| `finalEpisode` | §4.2 `final`. 방장 「다음 화」를 숨김 |
| `cause` | 보고 `cause` 그대로(n을 바꾼 `tick`은 `interval`), 또는 서버 방송 `host-changed` · `silence` |
| `skip` | 이 방송을 낳은 `seek` 보고의 `skip`. 그 밖의 방송과 REST는 null, 저장 안 함. 채팅 화면의 방장 재생 조작 알림 줄이 씀(SPEC-FDH-376) |
| `autoPlayInMs` · `autoPlayArmed` · `runtimeMs` · `requestId` | 한 릴리스 동안만 중립값(null·false)으로 실음(LD-15) |

### 5.3 REST `GET /v1/rooms/{roomId}/sync`

- 계약 4-2의 B 소유 조회. `@AuthenticatedUser` +
  `requireMember`. 응답 `SyncStateResponse`는 §5.2
  payload(응답 순간 기준). B 상태만 읽음(SD-20).
- 상태가 없는 LIVE 방이면 만들어서 돌려줌(LD-1). 끝난 방·
  없는 방은 계약 3-4 슬러그.
- 하한에 걸려 저장만 한 보고도 Redis에 있으므로 조회는
  늘 마지막 보고 기준(LD-5).
- 방 스냅샷의 `sync`(계약 4-1)는 공유 타입 `SyncState`
  여섯 칸(회차·재생 여부·위치·기준 시각·버전·OTT)뿐임
  (SD-17). `current()`가 읽기만 하므로 상태가 없으면 null.
- 확장은 입장·재연결 스냅샷과, 가진 것보다 큰
  `syncVersion`의 스냅샷을 받을 때 이 조회를 한 번 부름.
  새 칸(`hostReporting`·`hostGraceMs` 등)은 이 응답으로
  받음(SD-17).
- 재연결 뒤 5초 안에 재연결 스냅샷이 없으면 이 조회를 한
  번 부르고, 먼저 받은 상태로 맞춤(SD-14).

### 5.4 서버 안

- **제공**: `SyncStateProvider.current(roomId)`
  (계약 6-2). `SyncState` 여섯 칸 그대로(SD-17). B 상태만
  보고 없으면 empty, 끝난 방을 null로 두는 것은 A(SD-19).
  A의 `find()`·복구가 이것을 부르므로 여기서 초기화하지
  않음.
- **발행**(Lua 성공 뒤, 계약 6-3 모양 그대로)
  - `EpisodeCompleted`: `episode` 보고로 회차가 넘어갈 때,
    건너뛴 링크 없는 회차마다, 종료 회차 완료 때(SD-32).
    A는 범위 끝 회차인지만 봄(ARCH-FDH-253 D-11).
  - `EpisodeChanged`: 다음 회차로 넘어갈 때(A 로비).
- **소비**: `RoomCreated`(초기 상태) · `HostChanged`
  (§4.3) · `RoomEnded`(삭제, 멱등). A가 RDS로 복구한 방은
  사건이 없으므로 조회·보고·스윕 때 초기화(LD-1).
- **호출**(SD-20)
  - `RoomAccess.find`: 초기화 때 열린 방·범위·작품
  - `RoomAccess.isHost`: 보고 전 빠른 거름
  - `RoomAccess.requireMember`: REST 조회 권한
  - `CatalogClient.findSupportedTitle`: 초기화,
    `episode` 보고, 종료 회차 완료 뒤 건너뛴 회차
    목록(SD-32)
  - `RoomEventBus.publish`(도메인 `sync`, type
    `sync.state`)
  - 게이지 `yris.bridge.publish.queue` 읽기(LD-13)
- **설정**: `hostGraceMs`는 `yris.sync` 설정이
  `${yris.presence.grace-period}` 자리표시자로 받음.
  `PresenceProperties`를 가져오지 않음(ArchUnit 룰 5).
- **A 키 읽기(SD-12·20)**: `sync-op` Lua만 A의 방 상태
  hash `cowatch:room:room:{roomId}:info`에서
  `hostId`·`hostVersion`·`status`를 읽음(계약 3-1). 그
  키가 없으면(복구 전) Lua가 「복구 필요」를 돌려주고,
  서버가 `RoomAccess.find`로 복구한 뒤 한 번 다시 실행함.

### 5.5 확장 안: 패널 ↔ 넷플릭스 탭 어댑터 (FDH-234 구현)

- 메시지 정본은 ARCH-FDH-234 §5.6(`player/*`). 나눠
  맡음은 FDH-234 SD-22·SD-24, ARCH-FDH-234 §5.3·§5.6.
  - 통로: FDH-234 골격 `playerChannel`. 연 방마다 그 방 짝
    탭 하나와 이음. 통로가 끊기면 골격이 `player/lost`를 넣음
  - 탭 쪽 읽기·명령·화면 안 회차 바꾸기 막기: FDH-234
    `ext-player`. 싱크는 `player/lock`을 켜지 않음(SD-25)
  - 떼기(`player/detach`): 방이 닫히면 FDH-234
    `ext-room`이 보냄. 싱크는 그 방 명령과 보고를 멈춤
  - 회차 열기: `playerChannel.openTab`(백그라운드
    `room/open-tab`, ARCH-FDH-234 LD-11). 방장 「다음
    화」도 이 길
  - 방장 접속: `ext-room` 방 상태의 칸을 읽기 함수로 읽음.
    갱신은 FDH-234 `apply.ts`(SD-31)
  - 싱크(sync-engine): 못 찾음 판정, 명령은 보이는 방(그
    패널이 연 방, FDH-234 SD-22)의 탭에만
- 싱크 요청을 받아 FDH-234가 정한 것
  - 방에 있는 동안 넷플릭스 화면 안에서 회차가 바뀌지 않음
    (자동 다음 화 포함, 방장·참가자, FDH-234 SD-21·LD-13).
    주소창 이동 등으로 바뀐 영상은 되돌리지 않고 싱크가
    다른 회차·영상 없음으로 안내함
  - 패널 통로가 모두 끊기면 탭이 회차 바꾸기 막기를 끔
  - 막은 넷플릭스 「다음 화」 버튼 누름은 방장 잠금과
    관계없이 모든 통로에 `player/next-pressed`로 알림
    (FDH-234 SD-21 보강, SD-38)
  - 플레이어 상태(`buffering`·`adPlaying` 포함)는 0.25초마다와
    바뀔 때 바로(FDH-234 SD-24)

### 5.6 확장 판단 규칙 (요지, 수치·세부는 SPEC)

- **기준 위치**: 받은 `positionMs` + (지금 − 받은 순간).
  경과는 패널의 단조 시계로 셈. `PLAYING`일 때만 흐름.
- **순서**: 큰 `syncVersion`을 따르고, 위치가 뒤로 가도
  받음(LD-6).
- **적용**(참가자만): 넷플릭스 명령은 `changeVersion`이 오를
  때만(아래 표). 회차가 다르면 `openTab`으로 방 회차를 엶.
  패널이 숨은 동안은 돌아올 때까지 미룸(SD-34).

| `cause` | 참가자 적용 |
|---|---|
| `tick` · `interval` · `host-changed` · `silence` | 기준만 고침, 명령 없음. 단 `changeVersion`이 올랐으면 놓친 바뀜이라 재생 상태·위치까지 맞춤 |
| `play` | 재생 |
| `pause` · `buffer` · `ad` | 멈춘 위치보다 뒤면 그 위치까지 재생한 뒤 멈춤, 앞이면 그 위치로 가서 멈춤(SD-13·26) |
| `seek` · `episode` · `newhost` | 위치까지 맞춤 |

- **차이**(참가자만): 3초를 넘으면 「동기화」(SD-4).
  회차 끝 대기 중에는 판정하지 않음.
- **회차 끝 대기**(방장·참가자, SD-33): 내 탭이 내 영상
  길이 − 1초에 닿으면 `player/pause`. 그 뒤 재생하면
  다시 멈추고 뒤로 가기는 막지 않음. 참가자는 「다음 화
  대기중」. 방장 멈춤은 평소처럼 `pause` 보고라 방 전체가
  기다리고 「다음 화」는 남음.
  - 하지 않음: 종료 회차·길이 모름·광고 중. 참가자가 5초
    넘게 앞섰으면 되돌림이 먼저
  - 종료 회차 참가자는 내 영상이 끝나고 기준이 그 길이
    이상이면 「다음 화 대기중」
- **재연결**: 재연결 스냅샷(없으면 §5.3 조회 응답)을 받기
  전에는 판정·적용·보고를 멈추고, 받은 상태로 한 번
  맞춤(SD-14).
- **앞섬 되돌림**(참가자만): 기준보다 5초 넘게 앞서면 기준
  위치로 `seek`(SD-13).
- **참가자 안내**: 아래 표가 위에서부터 이김.

| 안내 | 조건 |
|---|---|
| 방장 연결 끊김 | 방 상태의 방장 접속이 끊김. 남은 초 = `hostGraceMs` − (지금 − 끊긴 시각). 끊긴 시각을 모르면 숫자 없이 「곧」(SD-31) |
| 새 방장 연결 중 | `host-changed` 뒤 첫 보고 전 |
| 방장 신호 없음 | `silence` 뒤 다음 보고 전 |
| 광고 · 버퍼링 | 방 `status` `AD` · `BUFFERING`(SD-26) |

- **방장**: 판정·적용 명령·「동기화」 없음.
  - n초마다 `tick`, 바뀌면 바로 보고. 버퍼링은 1초 넘게
    이어질 때만, 광고는 `adPlaying` 켜짐·꺼짐(SD-26)
  - 첫 보고 전 맞춤과 방장이 바뀌는 경우는 LD-14
  - 「다음 화」: 내 영상 90%부터, 종료 회차엔 없음. 작품
    조회(`GET /v1/cowatch/titles/{id}`, 계약 6-1 「확장
    회차 이동」)로 다음 회차 주소를 얻어 방장 탭에 열고,
    영상이 바뀌면 `episode` 보고(SD-30)
  - 연 회차는 0:00부터. 넷플릭스가 이어보기 위치로 열면
    0으로 옮긴 뒤 보고(SD-40)
  - 탭의 `player/next-pressed`(방장이 누른 넷플릭스
    「다음 화」 버튼)는 「다음 화」를 누를 수 있을 때만
    같은 동작. 아니면 무시하고 안내 없음. 참가자도
    무시(SD-38)
  - 보고하지 않을 때: 방 회차 영상 없음, 방장 아님(SD-27).
    실패·거절은 화면에 띄우지 않음

## 6. 주요 기술 결정 & 근거

전역감 결정은 장부 `decision.md` SD-n에 있고 본문은 키로
참조함. 아래는 이 문서 고유 결정.

### LD-1: 재생 상태는 Redis에만 둠 (→FR-1, FR-6)

- 결정: RDS에 쓰지 않음. 상태가 없는 LIVE 방(Redis 유실·
  초기화 실패)은 REST 조회·보고·스윕 때 시작 회차 0:00
  준비중으로 다시 만듦. A 스냅샷의 `current()`는 읽기만.
- 대안: 회차 바뀔 때만 RDS · 바뀔 때마다 RDS · RDS만 씀
  (Redis 없음) · 기각.
- 이유: 보고마다 DB 쓰기가 없고 A와 같은 저장소 하나로
  끝남. 대가는 Redis를 잃으면 보던 회차를 잃는 것(§7).

### LD-2: 방마다 Lua 한 번, 시각은 Redis (→FR-4, NFR-1)

- 결정: 방장 확인(SD-12)·순번 검사·쓰기·버전 갱신·예약
  갱신을 한 스크립트에서 함. 기준 시각은 앱 서버 시계가
  아니라 Redis `TIME` 하나.
- 대안: 서버 메모리 잠금 · 분산 락 · 기각(서버가 여러 대이고
  A도 Lua 한 번, ARCH-FDH-252 D-4).
- 이유: 어느 서버로 들어와도 방마다 순서가 하나. 서버 사이
  시계 차이가 기준 위치에 섞이지 않음.

### LD-3: 방장 화면은 `report` 하나로 (→FR-3·4·10)

- 결정: 방장 확장이 영상 ID·위치·재생 상태·`cause`를 한
  메시지로 보냄. 영상이 없으면 보고하지 않고, 끊김 판단은
  침묵 마감이 함(LD-4, SD-27).
- 대안: 방장 조작 요청 여섯 종 + 영상 ID 보고(`host-video`)
  · 영상 없음을 따로 알리는 메시지 · 기각.
- 이유: 길이 하나라 방장 확인·순서가 한 곳. 방장 조작이
  넷플릭스에서 일어나므로(SD-25) 요청을 받을 일이 없음.

### LD-4: 예약은 `silence` 하나와 1초 스윕 (→FR-10)

- 결정: 보고마다 같은 Lua에서 `{roomId}:silence`를 지금 +
  3n으로 미룸. 모든 서버가 1초마다 때가 된 것을 꺼내 Lua로
  실행. 한 항목은 한 서버만 실행. 끝난 방의 B 키 정리도 이
  예약이 맡음.
- 대안: 자동 재생·러닝타임·재방송 예약 · 서버 메모리
  타이머 · 기각(SD-24·30).
- 이유: 평소엔 마감이 계속 밀려 꺼낼 일이 없음. 방송이
  스윕 한도(한 번 100개)를 기다리지 않음. 대가는 침묵
  감지가 3n + 최대 1초.

### LD-5: 받은 서버가 바로 방송, 재방송 없음 (→FR-4, SC-2)

- 결정: 받아들인 서버가 그 자리에서 전체 상태를 방송함.
  `tick`이 마지막 방송 뒤 n/2 안이면 저장만 하고 버전은
  올림. 바뀜 보고는 늘 방송. 거절은 오류 큐 없이 버림.
- 대안: 방장 보고를 Redis에 두고 스윕이 m초마다 방송(방안
  1) · 지금처럼 방마다 주기 재방송 · 기각(SD-24 사유 1~5).
- 이유: n ≥ m이면 스윕은 같은 데이터를 다시 보내고, n < m
  이면 묵은 데이터를 보냄. 대가는 방장이 조용해지면 방송도
  멈추는 것. 참가자가 마지막 보고에서 이어 셈.

### LD-6: 큰 버전 채택, 명령은 바뀜 때만 (→FR-4·5, SC-3)

- 결정: 확장은 PC 시계를 쓰지 않고 받은 순간 + 경과로 셈.
  큰 `syncVersion`을 따르고 위치가 뒤로 가도 받음.
  넷플릭스 명령은 `changeVersion`이 오를 때만 냄.
- 대안: 같은 버전은 가장 앞선 추정 유지 · 방송마다 위치까지
  맞춤 · 시각 요청으로 서버 시계 차이를 잼 · 기각.
- 이유: 방장 버퍼링이면 방이 뒤로 가야 함. 주기 보고마다
  명령하면 n초마다 화면이 튐. 놓친 바뀜은 다음 방송의
  `changeVersion`으로 알아챔. 대가는 전달 지연이 오차가 됨
  (평소 약 0.1초, §7).

### LD-7: 판단·보고는 패널, 탭은 어댑터 (→FR-3·5·11)

- 결정: 패널이 연결(계약 4-3, FDH-234 `ext-connection`)과
  판단·방장 보고를 함께 가짐. 넷플릭스 탭 스크립트는 읽기·
  명령·화면 안 회차 바꾸기 막기를 하는 FDH-234
  `ext-player` 어댑터이고 판단은 하지 않음(§5.5).
- 대안: 탭 스크립트에서 판단·보고 · 서비스 워커에서 판단 ·
  기각.
- 이유: 연결과 판단이 한 곳이라 상태를 옮겨 나르지 않음.
  패널은 다른 탭을 봐도 살아 있어 판단·보고가 이어짐
  (FDH-234 SD-22, SD-34). 패널이나 그 넷플릭스 탭을 닫으면
  연결도 끊겨 방에서 빠진 것과 같음(계약 3-2).

### LD-8: 반영 속도 운영 집계는 뺌 (→FR-12 후속, SD-10)

- 결정: 확장은 방송 적용·「동기화」 결과를 서버에 보고하지
  않고, 서버도 반영 시간을 모으거나 저장하지 않음. SC-2·3은
  부하 테스트(FDH-244)로만 잼. FR-12는 후속(§11).
- 대안: 전원 보고 + DynamoDB 원자료·지표 · 일부만 보고 ·
  저장 없이 지표만 · 기각.
- 이유: 바뀜 방송 한 번에 방 인원만큼(500명이면 500건)
  보고가 0.3초 안에 몰려 방 단위 저장 칸의 한도(초당 약
  1,000건)를 넘길 수 있음.

### LD-9: 슬라이스는 서버 · 확장 판단 · 확장 화면 셋 (→§11)

- 결정: sync-api · sync-engine · sync-bar. 실시간 연결·탭
  어댑터·강퇴/종료 화면은 FDH-234(SD-15·SD-17·SD-20).
- 대안: 서버·확장 둘 · 서버·확장·집계 셋 · 이 스토리에 연결
  슬라이스를 둠(FDH-234 `ext-connection`과 같은 일) · 기각.
- 이유: 판단 로직을 화면 없이 먼저 시험할 수 있음. 연결은
  채팅도 함께 쓰므로 확장 공통 쪽(FDH-234)이 만듦.

### LD-10: 버전은 받아들인 시각 (→FR-9, SC-5, NFR-1)

- 결정: `syncVersion` = 변경을 받아들인 Redis 시각(ms). 그
  값이 이전 버전보다 작거나 같으면 이전 버전 + 1. 저장만
  한 보고도 올림.
- 대안: 바뀔 때마다 +1 하는 번호(시작값만 시각) · 받아들인
  시각 그대로(보호 없음) · 기각.
- 이유: 값만 봐도 언제 바뀐 상태인지 알고, Redis를 잃고
  다시 만들어도 줄지 않음. +1 보호로 같은 ms의 두 변경과
  Redis 시계 역행에도 순서가 유지됨.

### LD-12: 보고 순서는 (방장 버전, 순번) (→FR-4, SC-5, NFR-1)

- 결정: Lua가 (`hostVersion`, `seq`)로 역행을 버림. 순번은
  방장 버전마다 늘어남. `newhost` 보고는 순번과 관계없이
  받고 `reportSeq`를 그 값으로 다시 잡음. 참가자는 방장
  순번이 아니라 `syncVersion`으로 순서를 봄.
- 대안: 순번만 비교 · 보고 연결 하나만 받기(세션 칸 추가) ·
  기각.
- 이유: 순번만 보면 새 방장의 1번이 옛 방장의 412번보다
  작아 버려짐. 새로고침·패널 다시 열기에도 `newhost`로
  다시 시작됨. 대가는 브라우저 둘에 연 같은 방장의 패널
  둘을 가리지 못하는 것(§7).

### LD-13: 보고 간격 n은 서버가 방마다 계산 (→FR-4, SD-29)

- 결정: 보고·교체 Lua가 재생 상태·교체 직후 횟수·부하
  단계로 n을 계산해 `reportIntervalMs`에 둠. 부하 단계는
  서버마다 A 브리지 게이지 `yris.bridge.publish.queue`를
  읽어 Lua 인자로 넘김(A 코드 무수정). 바뀐 n은 그
  보고·교체의 방송에 싣고, n을 바꾼 `tick`은 `cause`
  `interval`로 방송함. 단계 전환 때 따로 방송하지 않음.
- 대안: 방장 전용 목적지로 n 전달 · 방 스냅샷에만 실음 ·
  기각.
- 이유: 새 길이 없고 새 방장도 첫 조회로 받음. 전환을
  한꺼번에 방송하면 쌓인 대기열에 더 몰림. 대가는 A 지표
  이름이 바뀌면 같이 고쳐야 하는 것(§7).

### LD-14: 방장 첫 보고 전 맞춤과 방장이 바뀌는 경우 (→FR-15, SC-7)

- 결정: 모든 첫 보고(방 만든 방장·새 방장·돌아온 방장·
  영상을 다시 잡은 방장)는 ① 방 회차 열기 ② 방 위치·재생
  상태 맞춤 ③ `newhost` ④ 그 뒤 n초마다(SD-28). 패널이
  숨은 동안 회차 열기는 돌아올 때까지 미룸(SD-34). 서버는
  `HostChanged`의 방장 버전이 오를 때만 상태를 바꾸고 한
  번 방송(§4.3). 끝 1초 전에 멈춘 탭(SD-33)은 방 기준도
  그 지점을 지났으면 멈춘 채로 맞춘 것으로 봄.
- 대안: 회차가 다른 첫 보고를 서버가 버리고 안내 · 기각.
- 이유: 방장 탭의 이어보기 위치·다른 회차로 방이 옮겨지지
  않음.

| 경우 | 서버가 아는 때 | 참가자 화면 | 방 기준 |
|---|---|---|---|
| 넷플릭스 탭·창을 닫음 | 바로(닫힘 신호) | 끊김 카운트다운 60초 → 「새 방장 연결 중」 | FDH-253 SD-3 규칙(다른 열린 방의 방장은 맨 뒤)으로 정해진 새 방장의 패널이 맞춘 뒤 `newhost`. 그 탭이 뒤에 있어도 같음(SD-34) |
| 와이파이 끊김 | 30~40초 뒤(하트비트) | 3n 뒤 「방장 신호 없음」 → 감지 뒤 카운트다운 → 「새 방장 연결 중」 | 위와 같음 |
| 영상을 보던 탭이 재생 화면을 떠남(홈·다른 사이트) | 바로(패널이 닫혀 연결이 끊김, FDH-234 SD-34) | 첫 줄과 같음 | 첫 줄과 같음 |
| 재생 화면에서 영상을 잃음(넷플릭스 오류 화면 등) | 모름(연결 살아 있음) | 3n 뒤 「방장 신호 없음」 | 넘기지 않음(SD-27). 영상이 다시 잡히면 맞춘 뒤 `newhost` |
| 유예 안에 돌아옴 | 바로 | 카운트다운이 사라짐 | 같은 방장이 「재연결 뒤 내가 방장」으로 맞춘 뒤 `newhost`. `HostChanged` 없음 |
| 넘긴 뒤 돌아옴 | 바로 | 변화 없음 | 옛 방장은 참가자. 늦은 보고는 Lua가 버림 |
| 후보 없음(보류) | 바로 | 0초 뒤 숫자 없이 「곧 새 방장이 정해져요」 | 처음 다시 접속한 사람(FDH-253 SD-3 규칙대로 다른 열린 방의 방장은 뒤)에게 1초 안 위임, 같은 맞춤 |

### LD-15: 호환과 배포 순서 (→FR-4)

- 결정: `sync.state`에서 빠지는 칸(`autoPlayInMs`·
  `autoPlayArmed`·`runtimeMs`·`requestId`)은 한 릴리스
  동안 중립값으로 계속 실음. 확장 스키마는 `BUFFERING`·
  `AD`와 새 칸을 받음. 확장과 서버를 함께 배포함. 옛 예약
  멤버는 배포 때 한 번 지움.
- 대안: 서버 먼저 · 확장 먼저 · 기각.
- 이유: 지금 확장은 모르는 `status`나 빠진 필수 칸이 있으면
  메시지를 통째로 버림(화면만 빔). 옛 확장 방장은 보고를
  보내지 않음.

### 선행 PRD가 넘긴 결정 의제의 처리

| 의제 | 처리 |
|---|---|
| 보고 저장·전파·순서 | LD-1 · LD-5 · LD-12 · §4 · §5.2 |
| 보고 간격 | LD-13 · SD-29 |
| 끊김 판단 | LD-4 · SD-27 · SD-31 |
| 집계 저장 위치 | 두지 않음. 운영 집계는 후속(LD-8) |
| 회차 바뀜 검증 | SD-30(방장·범위 안 다음 회차만) · §4.3 |
| 집계 사용자 식별(SD-10 하위) | SD-10(식별 없음, 처리방침 추가 없음). 집계 자체가 후속(LD-8) |
| 차이 측정 주기·버퍼링 1초 경계·오류 코드 | SPEC(PRD §7 `[범위 밖 — SPEC]`) |

## 7. 리스크 & 트레이드오프

- [Redis 유실] → 방이 시작 회차 0:00으로 돌아감(LD-1). 방장
  보고는 회차가 달라 버려지므로 방장도 「방 회차로 이동」
  뒤 「다음 화」를 되풀이해야 함. 공유 노드 재시작 때만
  생겨 수용.
- [브로커 과부하] → 방송이 버려짐. 다음 보고(n초)가 메우고,
  대기열이 쌓이면 n이 10초로 늘어 방송이 줆(LD-13). 지표
  `yris.bridge.dropped`(계약 5-1)로 봄.
- [전달 지연이 곧 오차] → 늦게 온 방송은 기준을 뒤로 잡음
  (LD-6). 지연이 허용 폭보다 크면 멀쩡한 참가자에게
  「동기화」가 켜지거나 뒤로 당겨짐(SD-13, 폭은 SPEC).
- [방장 화면 정확도가 곧 방 기준] → 방장 탭 읽기 오차가
  그대로 기준이 됨. PRD §8 가정(FDH-234 실측).
- [방장 버퍼링·광고가 방 전체를 늦춤] → 수용(SD-26).
- [광고 감지] → `adPlaying` 이름표는 FDH-280 실측 전 픽스처
  값. 광고를 못 잡으면 참가자가 방장 화면과 벌어질 수
  있음(추정). FDH-280 실측 뒤 확인.
- [크레딧 시작 카운트다운] → 크레딧 시작 때(끝보다 앞)
  뜨는 다음 화 카운트다운은 FDH-234 「크레딧 보기」
  누르기가 맡음. 그 이름표가 실측(FDH-280 후속) 전이라
  그때까지 `tab/revert` 되돌림에 기댐(SD-33).
- [넷플릭스 「다음 화」 버튼 누름] → 90% 전·참가자는
  막기만 하고 안내가 없어 버튼이 동작하지 않는 것처럼
  보일 수 있음(추정). 수용(SD-38). 버튼 이름표가
  바뀌면 막기와 알림이 함께 빠져 넷플릭스가 넘기고
  `tab/revert`가 되돌림. 방장은 싱크 바 「다음 화」를 씀
- [브라우저 둘에 연 같은 방장의 패널] → 순번이 큰 쪽
  보고가 이기고, 한쪽의 `newhost`는 순번을 다시 잡아
  잠깐 반영됨. 두 화면 위치가 다르면 방이 오갈 수
  있음(LD-12). 수용.
- [A 키 모양에 의존] → A가 방 상태 hash를 바꾸면 보고가 전부
  버려짐(SD-12). 읽는 곳은 `sync-op` Lua 하나(SD-20)이고,
  A의 실제 스크립트로 이 Lua를 도는 통합 테스트를 둠.
  Redis 클러스터로 옮기면 A·B 키가 같은 슬롯에 있어야 하고
  전역 키 `cowatch:sync:timers`는 나눠야 함.
- [다음 회차가 링크 없음] → 서버·확장 모두 건너뛰고 건너뛴
  회차도 완료 사건을 냄(§4.3). 그 뒤 범위 회차가 모두 링크
  없으면 지금 회차가 종료 회차.
- [시작 회차가 링크 없음] → 방장 영상이 생길 수 없어 방이
  준비중에 머묾. 방을 다시 만들어야 함(수용).
- [보던 중 작품이 비공개·삭제] → 다음 회차를 확인할 수 없어
  `episode` 보고를 버림. 모두 나가면 빈 방 규칙으로 닫힘
  (수용).
- [숨은 패널] → 전체화면·다른 탭(SD-34)에서 크롬이 패널
  타이머를 늦추면 보고가 늦어 거짓 「방장 신호 없음」이
  뜨거나 연결이 끊길 수 있음(추정, 사람 실측). 못 버티면
  연결 위치(LD-7)를 다시 봄.
- [회차 열기 미룸] → 숨음 신호(패널 `visibilityState`)는
  실측 전(추정, SD-34). 탭을 옮겨도 숨음이 아니면 지금처럼
  바로 엶. 전체화면·창 내림이 숨음이면 참가자는 옛 회차
  끝에서 안내 없이 기다림. 회차가 다른 숨은 새 방장은
  돌아올 때까지 「새 방장 연결 중」이 이어짐.
- [넷플릭스 동시 재생 수] → 두 방 탭이 함께 재생되면
  요금제에 따라 한쪽이 막힐 수 있음(추정). 그 방은 영상
  없음, 방장이면 「방장 신호 없음」. 수용.
- [운영 중 반영 속도를 모름] → 출시 뒤 실제 망의 반영
  속도를 서버가 모름(LD-8).
- [방장 조용한 끊김] → 하트비트로 30~40초 뒤에 앎(계약
  3-5). 그 전에 보고 침묵(3n)이 「방장 신호 없음」을 먼저
  띄움. 위임 시점은 FDH-253 그대로.
- [끊김 안내 오차] → 카운트다운은 발행 0~2초 늦고, 서버가
  죽으면 실제와 25~30초 어긋남. 수용(SD-31).
- [부하 판단이 A 지표 이름에 의존] → 게이지 이름이 바뀌면 부하
  단계가 늘 0으로 보임(LD-13). FDH-267 지표 표가 정본.
- [배포 겹침] → 롤링 배포가 겹치는 동안(최대 약 3분) 옛
  확장은 `BUFFERING`·`AD` 방송을 버리고, 옛 확장 방장은
  보고하지 않음(LD-15).
- [옛 예약 멤버] → 남기면 과거 점수라 스윕 한도(100개)를
  늘 앞에서 차지해 `silence`가 꺼내지지 않음. 배포 때 한
  번 지움(LD-15).

**상류·형제 역반영 필요** (타 스토리 문서는 고치지 않음)

| # | 대상 | 어긋난 것 | 알릴 사람 |
|---|---|---|---|
| 1 | 계약 §0 그림 ④(A 절) | 완료 보고 SEND 없음. 회차 끝은 방장 `report`(`episode`, 종료 회차 위치·`ENDED`, SD-30·32). 다음 회차는 `sync.state`(§5.2) | 민우 |
| 2 | `ARCH-FDH-253` D-11 · `SPEC-FDH-253-room-close` §1 | 완료 신호 출처에서 「방장 끝내기」·「서버 러닝타임」 제거, 「방장 보고(종료 회차 위치·`ENDED`)」 추가(SD-21·32) | 민우 |
| 3 | `PRD-FDH-252` 비목표 · `ARCH-FDH-253` D-11 | 비목표 「방장의 직접 종료」와 253 문서의 「방장 끝내기」가 맞지 않던 것이 SD-21로 풀림 | 민우 |
| 4 | 계약 1-3·3-4(A 절) | 3-4 B 예시 `sync-version-stale`은 B가 쓰지 않음(B 슬러그는 6-3). 1-3 STOMP 예시 `requestId` `c9f2`는 B 형식(8~36자)에 맞지 않고, B 보고에는 요청 ID가 필수가 아님 | 민우 |
| 5 | FDH-253 통합 테스트 `RealtimeProbes` | 탐침을 가져온 컨텍스트에서만 `syncStompController` 빈 정의를 걷음(SD-23) | 민우 |
| 6 | `PRD-FDH-253` 비목표(prd.md:36) · 장부 SD-3 · 계약 3-5(637·641줄) | 「유예 시작·복귀는 방 안에 알리지 않는다」 ↔ 참가자 끊김 카운트다운(SD-31). 새 사건 없이 `room.viewer-count` `left[]`만 읽음 | 민우 |
| 7 | `ARCH-FDH-253` 94줄 | 「B는 방장 부재를 `PresenceQuery`로 안다」 → B는 `PresenceQuery`를 쓰지 않음(SD-20·30) | 민우 |
| 8 | 계약 1-4(A 절) | 연결당 수신 상한에 방장 보고(n 2초·바뀜 보고)가 더해짐. 최소 간격으로 묶어 상한 밑(정보) | 민우 |
| 9 | 계약 3-1·3-3(A 절) · 11 확인 요청 모음 | 3-1과 11 [영표·B-03] 항목의 「B의 재생 조작 Lua」 → 보고 Lua(`sync-op`). 3-3 초기 상태의 「자동 재생 없음」은 자동 재생 자체가 없어짐(문구) | 민우 |
| 10 | 계약 4-2·4-4(A 절) | 4-2 `GET …/sync` 「여섯 칸에 여덟 칸을 더한 모양」의 칸 수가 바뀜. 4-4 `room.viewer-count`·`room.host-changed`는 FDH-234 `ext-room`이 읽기만 함(정보) | 민우 |
| 11 | 계약 5-1·5-2(A 절) | 부하 단계 판단이 브리지 게이지 `yris.bridge.publish.queue`를 읽음(LD-13) | 민우 |
| 12 | `PRD-FDH-234` US-10 AC3 · FR-15 · 장부 SD-19 · ARCH-FDH-234 LD-9 | 방장 잠금(옛 FDH-233 SD-1)을 켜지 않음(SD-25). SD-19 근거 「새는 조작은 서버에 가지 않고」가 지금 설계와 반대 | 영표 |
| 13 | `ARCH-FDH-234` 822~824줄 | 233이 어댑터에 요청한 것에서 방장 잠금이 빠짐 | 영표 |
| 14 | `SPEC-FDH-281` `RoomState` 표·읽기 함수 절 | 방장 접속 칸 추가(SD-31). 이 스토리 브랜치에서 고침 | 영표 |
| 15 | `ARCH-FDH-234` §5.8 방 상태 행(806줄) | 방장 접속 칸 `hostOnline`·`hostAwaySince`가 없음(SD-31). SPEC-281 표는 #14대로 이 브랜치에서 고침 | 영표 |
| 16 | FDH-230 장부(79·85줄) | 「FDH-233 SD-6은 서버 러닝타임이 지날 때 다음 화로」 → 러닝타임은 종료 회차 완료에만 씀(SD-30·32) | 영표 |
| 17 | Figma FDH-233 | 방장 조작부(HostControls)·요청 화면·자동 재생 변형·`FDH233/EndConfirm` 삭제, 안내(끊김·새 방장·신호 없음·버퍼링·광고)와 방장 「다음 화」 추가(SD-25~31) | 영표 |
| 18 | FDH-244 | 싱크 반영 속도 부하 항목(PRD §5)에 보고 간격·부하 단계 항목 추가 | 의현 |
| 19 | FDH-234 장부 SD-21 검토한 대안 ⑶ | 기각한 「끝나기 직전에 멈춤」을 233이 회차 끝 대기로 더함(SD-33). 234 회차 막기는 그대로이고, 못 보는 것은 크레딧 마지막 1초 | 영표 |
| 20 | FDH-234 장부 SD-21 · `ARCH-FDH-234` LD-13 · `ext-player`·`ext-room`(떼기) | 종료 회차는 끝까지 재생하고 넷플릭스 끝 화면의 자동 재생만 막음(SD-37). 방이 끝나면 `ext-room`이 `player/detach`를 보내 회차 바꾸기 막기가 꺼짐. 막는 방법·이름표는 끝 화면 실측(FDH-280 후속) 뒤 정하고, 떼기 쪽 변경이 필요할 수 있음 | 영표 |

## 8. 비기능 대응 방안

- (→NFR-1) 순서·옛 방장: 방마다 Lua 한 번(LD-2). 방장
  확인이 같은 스크립트 안이고 (방장 버전, 순번)으로 역행을
  버림(SD-12, LD-12). 보고 전 `isHost`로 먼저 거름(SD-20).
- (→NFR-2) 회차 바뀜: 방장·범위 안 다음 회차만(SD-30).
- 늘어나는 Redis 호출(SD-17·20)
  - 보고마다 `isHost` 한 번 + Lua 한 번. 방 300·n 5초면
    초당 약 60쌍(추정, 바뀜 보고 제외)
  - 작품 조회 한 번: `episode` 보고마다, 종료 회차
    완료 뒤(건너뛴 회차 목록, SD-32)
  - 입장·재연결과 큰 버전 스냅샷마다 조회 REST 한 번
- (→NFR-3) 집계가 없어 담을 것이 없음(LD-8).
- (→SC-1) 참가자는 방송을 받은 뒤에만 바뀜(§1).
- (→SC-2·3) 부하 테스트(FDH-244)로만 잼(LD-8).
- (→SC-5) 회차 일치·순번 검사(§4.3, LD-12).
- (→SC-6) 상태를 바꾸는 길이 보고뿐이라 보고가 없으면
  재생 상태·회차가 그대로(LD-3).
- (→SC-7) 첫 보고 전 맞춤(LD-14).

## 9. 시퀀스 다이어그램

### ① 방장 넷플릭스 멈춤: 보고를 받은 서버가 바로 방송

```mermaid
sequenceDiagram
  autonumber
  participant HT as 방장 탭 어댑터
  participant HP as 방장 패널
  participant S1 as 서버1 sync
  participant R as Redis
  participant MQ as 브리지
  participant S2 as 서버2
  participant PP as 참가자 패널
  participant PT as 참가자 탭 어댑터
  HT->>HP: player/state (paused, 12:04)
  HP->>S1: SEND sync {type:report, seq 413, PAUSED, cause pause}
  S1->>R: 방장 먼저 확인 (RoomAccess.isHost)
  S1->>R: sync-op Lua (A 방장 확인 · (hv, seq) · 덮어쓰기 · silence 미룸 · 버전 · changeVersion)
  R-->>S1: 받아들임
  S1->>MQ: sync.state (cause pause, reportSeq 413)
  MQ-->>S1: 되받기
  MQ-->>S2: 전달
  S1-->>HP: sync.state → n만 읽음
  S2-->>PP: sync.state
  PP->>PT: 뒤면 멈춘 위치까지 재생 뒤 pause, 앞이면 seek(멈춘 위치) · pause
```

### ② 방장 교체: 새 방장이 맞춘 뒤 `newhost`

```mermaid
sequenceDiagram
  autonumber
  participant A as A 위임
  participant SW as 서버 sync
  participant R as Redis
  participant P as 참가자 패널
  participant NH as 새 방장 패널
  participant NT as 새 방장 탭 어댑터
  A-)SW: HostChanged(준호, hostVersion 4)
  SW->>R: sync-op Lua (hostReporting false · reportHostVersion 4 · n 2초 세 번)
  SW->>P: sync.state (cause host-changed) → 「새 방장 연결 중」, 마지막 보고에서 이어 셈
  A-)NH: room.host-changed → 내가 방장
  NH->>NT: 방 회차가 아니면 room/open-tab, 방 위치로 seek
  NT-->>NH: player/state (도착)
  NH->>SW: SEND sync {type:report, hostVersion 4, seq 1, cause newhost}
  SW->>R: sync-op Lua (newhost는 순번 무관, hostReporting true)
  SW->>P: sync.state (cause newhost) → 위치까지 맞춤
  NH->>SW: 2초마다 세 번, 이어서 n초마다 tick
```

## 10. AI 품질·평가·비용 인프라

해당 없음.

## 11. 슬라이스 분해 & 후행 SPEC 매핑

**후행 SPEC 목록**: `SPEC-FDH-233-sync-api` ·
`SPEC-FDH-233-sync-engine` ·
`SPEC-FDH-233-sync-bar`

**슬라이스 × FR 커버리지**

| 슬라이스 (SPEC 키) | 도메인 | 커버하는 FR | 유형 | 태스크 키 |
|---|---|---|---|---|
| SPEC-FDH-233-sync-api | BE (cowatch-api) | FR-1(상태·조회·초기화) · FR-2(재생 상태 다섯) · FR-3·4(보고 저장·순서·방장 확인·바로 방송·하한·n) · FR-6(0:00 준비중) · FR-7(`episode` 보고·종료 회차 완료) · FR-9(완료·변경 사건, 회차 일치) · FR-10(침묵 마감) · FR-14(`hostGraceMs`) · FR-15(`HostChanged`·`newhost` 순번) | 결정론 | FDH-274 |
| SPEC-FDH-233-sync-engine | FE (확장 패널 판단) | FR-1(입장·재연결 맞춤) · FR-2(방송 적용) · FR-3·4(방장 보고기) · FR-5(차이·3초·「동기화」 적용) · FR-7(90%·다음 화 열기(넷플릭스 「다음 화」 버튼 누름 포함, SD-38)·회차 끝 대기·「다음 화 대기중」) · FR-10·14(안내 상태 판정, `ext-room` 방장 접속 칸 읽기) · FR-11(다른 회차·영상 못 찾음 판정) · FR-13(앞섬 되돌림) · FR-15(첫 보고 전 맞춤) | 결정론 | FDH-276 |
| SPEC-FDH-233-sync-bar | FE (확장 패널 화면) | FR-2(버퍼링·광고 안내) · FR-5(「동기화」 버튼·차이) · FR-6(준비중) · FR-7(방장 「다음 화」·대기중) · FR-10(방장 신호 없음) · FR-11(「방 회차로 이동」·「다시 찾기」) · FR-14(끊김 카운트다운) · FR-15(새 방장 연결 중) | 결정론 | FDH-277 |
| **미커버 FR** | — | FR-12 — 후속: 바뀜 방송 한 번에 방 인원만큼 보고가 한꺼번에 몰려 저장 칸 한도를 넘길 수 있어 이번 범위에서 뺌(LD-8) | — | — |

- 선행: sync-api는 cowatch-api develop의 방 기반
  (FDH-252)·실시간 접속(FDH-253) 위에 만듦. A의 가짜
  `FixedSyncStateProvider`는 `stub` 전용, B Redis 구현은
  `stub` 밖(SD-18). 작품 조회 실구현(FDH-264) 머지 전 기본
  빈은 `FixedCatalogClient`.
- sync-engine은 FDH-234 골격·`ext-connection`
  (FDH-278)·`ext-player`(FDH-280)·회차 열기(FDH-271)·
  방 상태(`ext-room` FDH-281, 방장 접속 칸 포함)를 씀.
  그 전에는 가짜 연결·어댑터로 시험함. sync-bar는
  sync-engine 상태 모델 위에 그림.
- 배포: sync-api와 확장(sync-engine·sync-bar·`ext-room`
  칸)은 함께 나감(LD-15).
- NFR 배정: NFR-1·NFR-2 → sync-api, NFR-3 → 해당 없음
  (집계 후속, LD-8).
- SC 측정: SC-2·3은 FDH-244 부하 항목으로만. SC-1·4·5·6·7은
  각 SPEC의 테스트 케이스.
