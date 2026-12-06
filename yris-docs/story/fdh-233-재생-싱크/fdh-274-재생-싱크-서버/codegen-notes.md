# SPEC-FDH-233-sync-api 구현 메모 — 설정 키·지표·로그

> 정본은 [spec.md](spec.md), 이 파일은 CodeGen 참고.
> 간격·임계·묶음 크기의 정본은 spec.md §2·§5, 스레드는
> §3.6. 케이스가 확인하는 로그·지표 이름은 spec.md §4
> 행에 그대로 있음.

## 설정 (`yris.sync.*`, `SyncProperties`)

| 키 | 기본값 |
|---|---|
| `interval.playing` · `interval.idle` · `interval.fast` · `interval.load` | 5초 · 30초 · 2초 · 10초(spec.md §5.7) |
| `interval.fast-count` | 3(교체 직후 2초 보고 횟수) |
| `silence.recheck` | 60초(침묵 처리·초기화·교체 뒤 예약을 다시 잡는 간격. `sync-due`도 받아 옛 멤버를 지운 방에 침묵 예약이 없을 때 씀, spec.md §5.5) |
| `load.enter` · `load.exit` | 1,000 · 100(게이지 `yris.bridge.publish.queue` 값, spec.md §5.7) |
| `host-grace` | `${yris.presence.grace-period}`(60초). `PresenceProperties`는 가져오지 않음 |
| `sweep.interval` · `sweep.batch` · `retry-delay` | 1초 · 100 · 5초 |
| `host-changed.queue` | 1,000(`sync-host-changed` 실행기 대기열, `HostChanged`·`RoomEnded` 함께) |
| `scheduling.enabled` | true(테스트는 끄고 `sweepOnce()`를 직접 부름) |

- 침묵 마감 배수 3은 상수(SD-24)
- 빌려 쓰는 제한값: Redis 명령 500ms · DB 연결 대기
  3초 · 쿼리 2초(room-core §3.6)

## 로그

로거는 `@Slf4j(topic = "com.yris.cowatch.sync")`
하나. 토큰·IP·본문 원문을 넣지 않음(spec.md §3.6).

| 로그 | 칸 |
|---|---|
| INFO `sync.change` | 방송한 변경마다(`tick`·`interval` 원인 제외) `roomId`·`cause`·`syncVersion`·`changeVersion`·`status`·`cowatchEpisodeId`·`hostVersion`·`seq`·`userId`. 보고는 보고 값, 침묵·교체는 바꾼 뒤 저장 상태의 `reportHostVersion`·`reportSeq`(교체 뒤 `seq` null)이고 `userId` null |
| INFO `sync.rejected` | 버린 보고마다 `roomId`·`reason`·`cause`(형식이 맞을 때만, 아니면 null)·`userId` |
| INFO `sync.init` | `roomId`·`trigger`·`result` |
| INFO `sync.load` | 부하 단계가 바뀔 때 `stage`·`queue`(게이지 값) |
| INFO `sync.timer.legacy-removed` | 옛 예약 멤버를 지운 틱마다 `count` |
| WARN `sync.unavailable` · `sync.timer.postponed` · `sync.script-timeout-applied` · `sync.host-changed.rejected` · `sync.room-ended.rejected` | `roomId`·`op`·`error`(예외 클래스. 실행기에서 버린 것은 `stopped`·`queue-full`, 한 번 더 해도 안 된 것은 `retry-exhausted`) |
| ERROR `sync.error` | 예상 못 한 예외, `roomId`·`op`·`error`(예외 클래스) |

- 생성 사건 초기화 실패: WARN `sync.unavailable`
  (`op` room-created) +
  `yris.sync.init{room-created, failed}`
- 방송 실패: WARN `sync.unavailable`(`op` broadcast)
- 작품 조회 예외(`episode` 보고·완료 사건): WARN
  `sync.unavailable`(`op` catalog). `episode` 보고는
  `yris.sync.op{episode, unavailable}`만 세고
  `yris.sync.rejected`는 세지 않음. 조회 empty는
  FINAL이라 `not-next-episode`로 버림
- 침묵 처리 중 예상 못 한 예외: ERROR `sync.error`
  (`op` silence) +
  `yris.sync.timer{silence, error}`. 미루면 WARN
  `sync.timer.postponed` +
  `yris.sync.timer{silence, postponed}`
- 모호한 결과가 들어간 것으로 판정(spec.md §8): WARN
  `sync.script-timeout-applied`(`op` = `sync-op`
  종류 report·silence·host-changed). 침묵은
  `yris.sync.timer{silence, ok}`도 +1
- 형식 위반(JSON 아닌 본문 포함): INFO `sync.rejected`
  (`reason` invalid-request) +
  `yris.sync.op{unknown, dropped}` +
  `yris.sync.rejected{invalid-request}`

## 지표

| 지표 | 태그 |
|---|---|
| `yris.sync.op` | `type` = 보고 `cause` 여덟·unknown(형식 위반), `result` = accepted·stored·dropped·unavailable·error |
| `yris.sync.rejected` | `reason` = invalid-request·not-host·stale·episode-mismatch·not-next-episode·completed·room-ended·room-not-found |
| `yris.sync.timer` | `type` = silence·legacy, `result` = ok·skipped·gone·no-state·postponed·cleaned·error(legacy는 cleaned만) |
| `yris.sync.init` | `trigger` = room-created·rest·report·sweep, `result` = created·exists·room-ended(없는 방 포함)·failed |
| `yris.sync.event` | `type` = host-changed·room-ended, `result` = ok·unchanged·rejected(실행기에서 버림)·error |
| `yris.sync.load` | (없음) 게이지, 부하 단계 0·1 |
| `yris.sync.sweep.duration` | (없음) 틱 소요 시간 |
