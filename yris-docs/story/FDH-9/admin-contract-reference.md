# 어드민 계약 참고 — 검수·게시 표면 상세

어드민 서버(`yris-admin-api`)·어드민 웹(`yris-admin-web`)을 개발하는 사람을 위한 참고 사전이다. 가이드 생성 파이프라인의 스테이징 DB(`yris_guide_gen`)가 어드민에게 열어 주는 유일한 표면 — `contract` 스키마의 **읽기 뷰 30종·쓰기 함수 17종·검수 명령 13종** — 을 화면과 업무 흐름의 관점에서 컬럼 하나까지 풀어 쓴다.

> **정본 관계**: 계약의 정본은 SPEC-FDH-9-publish §3(표면 목록·시그니처·의미론)과 `yris-guide-generator/migrations/`(SQL 원문)·`yris-guide-generator/contracts/store.py`(레코드)다. 이 문서는 그 내용을 사람이 읽기 좋게 푼 상세판이며, 어긋나면 정본이 이긴다.

**읽는 법**
- **등급**: 각 뷰에는 신호의 성격이 있다 — **차단**(사람이 처리하기 전 게시나 잡 진행이 멈춘다) · **작업**(어드민 판정·쓰기의 대상 목록, 비차단) · **참고**(처리 대상이 아니라 알아 둘 사실).
- **행위자 축**: 모든 쓰기 함수와 감사 컬럼의 행위자는 어드민 **이름**(TEXT)이다. 계정 표가 없어 숫자 식별자를 이름으로 풀 통로가 없으므로 이름을 그대로 저장하고, 화면은 조인 없이 렌더한다. 행위자가 비면 함수가 거부한다.
- **시각 축**: 기록 시각은 호출자가 넘기지 않는다 — DB 서버 시계가 찍는다.
- **화면 대응은 예상이다**: 「화면에서」 「화면 → 표면 지도」는 현재 목업(yris-admin-web) 실측과 제안을 섞은 **참고 대응**이다. 실제 어드민 화면 설계는 달라질 수 있다 — 확정인 것은 계약(뷰·함수·명령)이고, 어느 화면이 그것을 읽고 부르느냐는 구현 재량이다.
- **예시**: 각 뷰·함수에 붙은 예시는 형태를 보여 주는 표본 값이다. 긴 값은 `…`으로 줄였다.

## 1. 한눈에 보기

```mermaid
flowchart LR
    AW[어드민 웹] --> AA[어드민 서버]
    AA -- "SELECT — 읽기 뷰 30종" --> C[("contract 스키마<br/>(스테이징 yris_guide_gen)")]
    AA -- "EXECUTE — 쓰기 함수 17종" --> C
    P[가이드 생성 파이프라인] --> C
    AA -- "승격 워커: payload 무변환 복사" --> D[("DynamoDB 게시본")]
    AA -- "RunTask(잡 실행)" --> P
```

어드민은 raw 테이블을 보지 못한다 — GRANT는 `contract` 스키마의 뷰·함수에만 있다. 파이프라인의 내부 스키마가 바뀌어도 이 계약 표면이 유지되는 한 어드민은 깨지지 않는다.

### 읽기 뷰 30종 인덱스

| 절 | 뷰 | 등급 | 한 줄 |
|---|---|---|---|
| 3.1 | `v_job_status` | 작업 | 잡 실행 상태·단계 진행·요청/실효 구간·요청자·취소 요청 — 잡 화면의 원천 |
| 3.1 | `v_anime_job_progress` | 참고 | 작품 단위 실행 진행 요약 — 요청 구간 합성·진행 총합·증분 시작 프리필·최신 잡 |
| 3.2 | `v_review_queue` | 작업 (신호 ① 검역만 차단) | 검수 작업대 — 게시 대상 뷰 전체 + 위험 신호·사유·게시본 전문 |
| 3.2 | `v_review_card_target` | 작업 | 카드별 값 교정 지목 — 화면의 카드 하나가 어느 사실인지·무엇을 고칠 수 있는지 |
| 3.2 | `v_promotion_queue` | 작업(기계) | 승격 워커가 집는 게시 대기 목록(approved·승계 재게시) |
| 3.3 | `v_view_versions` | 작업 | 뷰가 지나온 판 전체 + 본문 — 롤백·판 선택의 입구 |
| 3.3 | `v_view_transition` | 참고 | 상태 전이 이력(자동 전이 포함) — 감사·이력 조회 |
| 3.3 | `v_view_suppression` | 작업 | 지금 내려져 있는 뷰 목록(억제 장부의 활성분) |
| 3.3 | `v_admin_activity` | 참고 | 어드민 명령의 생애(적재→소화·취소) — 전 값·후 값·지침 |
| 3.4 | `v_glossary` | 작업 | KO 표기 등재 전체 — 검수 필요 갈래·철회 상태 포함 |
| 3.4 | `v_glossary_manual_term` | 작업 | 비인물 수기 사전 등재 현황 — 재등록(교정)의 선행 조회 |
| 3.4 | `v_canon_review_queue` | 참고 | 현지화 정본 표기·문체 관측(비차단) |
| 3.5 | `v_anime_meta` | 작업 | 작품 타이틀·회차명(en/ko)·유래 — 수기 교정 대상 조회 |
| 3.5 | `v_anime_season_axis` | 참고 | 시즌 구성 — 시즌별 회차 수·번호 구간·본편/필러 내역(처리된 회차 모수) |
| 3.5 | `v_onboarding_registration` | 작업 | 작품 등록 설정 — 재등록 폼 프리필 전 항목 + 철회 상태 |
| 3.6 | `v_source_mapping` | 작업 | 회차 제목 소스 매핑 상태 전체(붙은 것 + 검수 대상) |
| 3.6 | `v_subtitle_mapping` | 차단(미해소분) | 자막 파일↔회차 매핑 상태 전체 — 미해소분은 생성 구간 잡을 막는다 |
| 3.6 | `v_subtitle_absence_queue` | 차단(미확정분) | 자막 부재 의심 회차 — 확정 전 위키-only 생성 불가 |
| 3.6 | `v_subtitle_derive_signal` | 참고 | 무자막 폴백·산출량 참고 신호·격리 회차(비차단) |
| 3.7 | `v_song_review_queue` | 작업 | 곡 목록 + 카탈로그 미해석 줄 — 곡 검수 화면의 원천 |
| 3.7 | `v_song_link` | 작업 | 곡별 외부 링크 전량 + 검증 상태 |
| 3.8 | `v_enrichment_queue` | 작업 | 자동 승격 미통과 보강 후보 — 본문·조건 판정·인용 앵커 |
| 3.8 | `v_summary_isolation` | 참고 | 폐기된 요약의 경계와 갈래(누출/길이/형태) |
| 3.9 | `v_entity_suspicion_queue` | 참고 | 정합 의심 엔티티 — 전용 해소 명령 없음(원인 교정 후 재정합) |
| 3.9 | `v_semantic_review_queue` | 참고 | 의미 누수 자문 신호(비차단) |
| 3.10 | `v_delta_fact` | 작업 | 원천 사실 목록 — 활성 사실 1행(대상·묶음 안 순번·항목 지문·사실 출처·위험 4상태·읽기 전용) |
| 3.10 | `v_delta_fact_view_use` | 참고 | 사실 → 그 사실이 실린 뷰(활성 판) — 카드·압축 표·시즌 제목·출처 미기록 |
| 3.10 | `v_delta_fact_evidence` | 참고 | 사실 근거 — 근거 종류·인용 문장·근거 상태 5종·위키 주소 재료·보강 후보 |
| 3.10 | `v_delta_field_rule` | 작업 | 사실 필드 규칙 — 고치기 폼의 칸·닫힌 값과 이름표·빈 값·배열 하한 |
| 3.10 | `v_view_rebuild_pending` | 참고 | 다음 증분 잡에서 다시 만들어질 뷰 — 「사실만 반영」이 남긴 기록 |

### 쓰기 함수 17종 인덱스

| 절 | 함수 | 한 줄 |
|---|---|---|
| 4.1 | `promote_views` | 상태 전이 — 승인·검역 해제·게시 마킹·내림·반려 강등 |
| 4.1 | `confirm_quarantine_hold` | 검역 유지 확인 — 상태는 그대로, 확인자만 기록 |
| 4.2 | `enqueue_review_command` | 검수 명령 적재 — 반려·교정·확정·재생성(13종) |
| 4.2 | `cancel_review_command` | 미소화 명령 취소 |
| 4.3 | `request_job_cancel` | 실행 중 잡 취소 요청 |
| 4.4 | `rollback_view` | 게시 롤백 — 나갔던 판으로 복귀(즉시 게시) |
| 4.4 | `select_view_version` | 검수 판 선택 — 포인터만 이동(상태 불변) |
| 4.5 | `release_suppression` | 내림 해제 — 명시 명령만이 억제를 푼다 |
| 4.6 | `register_onboarding_config` | 작품 등록·재등록 — 생성 모수·외부 식별자의 유일한 유입구 |
| 4.6 | `withdraw_onboarding_config` | 작품 등록 철회 — 게시본 회수의 시작점 |
| 4.7 | `correct_anime_meta` | 작품·회차 메타 수기 교정(즉시 반영) |
| 4.7 | `register_manual_term` | 비인물 수기 사전 등재·교정 |
| 4.7 | `withdraw_manual_term` | 수기 사전 등재 철회 |
| 4.7 | `withdraw_glossary_entry` | 글로서리 등재 철회 — 잘못된 등재의 유일한 구제 수단 |
| 4.7 | `map_subtitle_file` | 자막 파일 주소를 회차에 직접 매핑(소스 목록 미등재분) |
| 4.8 | `register_song` | 삽입곡 수기 등재·교정 |
| 4.8 | `record_song_link_verification` | 곡 링크 수동 재확인 기록 — 재검증 기한 재설정(즉시 반영) |

### 목업과 계약의 간극 — 정식 구현 시 맞출 것

현재 어드민 목업은 프로토타입이라 계약과 어긋나는 자리가 있다. 정식 어드민 서버·웹을 붙일 때 아래를 계약 쪽으로 맞춘다.

- 행위자 축: 목업은 숫자 `actor_id`를 보내지만 계약은 **어드민 이름 문자열(`actor_name`)**이다 — 전 쓰기 호출의 교체 지점.
- 활동 기록 탭이 계약 표면(`v_admin_activity`)을 읽지 않는다 — 목업 전용 메모리 데이터라 실검수 스냅샷 모드에서 비어 있다.
- 「숨김 해제」가 상태 전이로 흉내 나 있다 — 계약은 `release_suppression`(억제 장부 해제)이고, 내려진 뷰 목록(`v_view_suppression`)을 세울 화면도 필요하다.
- 「검역 유지 확인」도 흉내다 — 계약은 전용 함수 `confirm_quarantine_hold`.

### 화면 → 표면 지도 (예상)

현재 목업의 라우트·탭에서 실측한 대응이다. **확정이 아니다** — 실제 어드민 화면은 다르게 설계될 수 있고, 그때 지켜야 할 것은 화면 배치가 아니라 계약 표면이다.

| 화면(라우트) | 탭·영역 | 읽는 뷰 | 액션(쓰기) |
|---|---|---|---|
| 작품과 파이프라인(작품 대시보드) (`/animes`) | 대시보드 | `v_anime_job_progress` `v_job_status` `v_review_queue` `v_onboarding_registration` `v_anime_meta` | 새 작품 등록(`화면 이동 — /request(등록 폼). 쓰기 없음`) · 작품 행 클릭 / 작품 검색 결과 선택(`화면 이동 — /animes/$animeId/overview. 쓰기 없음`) |
| 작품 워크스페이스 (`/animes/$animeId/$tab`) | 작품 개요 | `v_onboarding_registration` `v_admin_activity` `v_job_status` `v_anime_job_progress` | 반영 실행 (N건)(`미소화 명령을 소화하는 incremental 잡 실행 — RunTask 계약(목업 POST /apply-commands). 명령 소화는 파이프라인 몫이며 계약 쓰기 함수 호출이 아니다`) · 취소(`request_job_cancel — queued·running 잡에만 노출(목업 POST /jobs/:id/cancel)`) · 재시도(`실패 잡 재실행 — RunTask 계약(목업 POST /jobs/:id/retry). 계약 쓰기 함수 아님`) · 트레이스 열기(`Langfuse 외부 링크 — 쓰기 없음`) |
| 작품 워크스페이스 (`/animes/$animeId/$tab`) | 블록 뷰(검수 작업대) | `v_review_queue` `v_view_versions` | 승인(`promote_views(target_status=approved) — validated·검역 없음·격리 없음·미소화 명령 없음일 때만 활성`) · 게이트 통과 시뮬레이션(`promote_views(target_status=validated) — 목업이 파이프라인 게이트 전이를 대신 흉내 내는 버튼`) · N화 · KO 일괄 승인 (N건)(`promote_views(view_keys 다건, target_status=approved) — 같은 경계·언어의 적격 행만 원자 요청`) · 검역 해제(`promote_views(target_status=validated, reason=검역 해제) — 사람-필수 해제 경로`) · 검역 유지 확인(`confirm_quarantine_hold — 목업은 상태 유지 promote_views 호출로 흉내 낸다`) · 숨김 해제(`promote_views(target_status=validated) — 억제 장부 해제(release_suppression)가 아니라 상태 전이로 구현`) · 블록 재생성(`enqueue_review_command(block_regen)`) · 반려·교정 명령 → 명령 적재(`enqueue_review_command(block_regen·delta_correct·retranslate·soft_hide 택1, 사유 필수)`) · 이 판 선택 → 확인 — 이 판을 검수 대상으로(`select_view_version — 활성 판이 published가 아닐 때만 노출`) · 이 판으로 롤백 → 확인 — 즉시 published 복귀(`rollback_view — 게시 이력이 있는 판만 대상`) · 원본 JSON / 프리뷰 보기(`표시 전환 — 쓰기 없음`) |
| 원천 사실 목록 (`/anime/$animeId/facts`) | 「사실 목록」 탭(블록 뷰 다음) | `v_delta_fact` `v_delta_fact_view_use` `v_delta_fact_evidence` `v_delta_field_rule` `v_view_rebuild_pending` `v_admin_activity` `v_glossary` | 고치기(`enqueue_review_command(delta_correct, correction={fold_key, corrected_fields, episode_ordinal, fact_path, item_digest}) — 바꾼 항목마다 1건, 같은 범위의 대기 명령은 cancel_review_command로 먼저 거둔다`) · 지우기(`enqueue_review_command(delta_correct, correction={fold_key, remove:true[, episode_ordinal[, fact_path, item_digest]]}) — 대상 전체·회차 사실·항목 3단위`) · 대기 명령 취소(`cancel_review_command`) · 사실만 반영 (N건)(`fact_apply 잡 발주 — RunTask 계약(job_type=fact_apply, 회차 구간·명령 범위 없음). 계약 쓰기 함수 아님`) · 근거 보기·쓰인 뷰 보기(`조회 — 쓰기 없음`) |
| 작품 워크스페이스 (`/animes/$animeId/$tab`) | 노출 설정 | `v_review_queue` | 편집본 저장(`목업 전용 PUT /animes/:id/exposure — 계약 표면 없음(노출 설정은 아직 파이프라인·계약 밖)`) · 변경사항 게시 → 게시 설정 반영(`목업 전용 POST /animes/:id/exposure/publish — 계약 표면 없음`) |
| 작품 워크스페이스 (`/animes/$animeId/$tab`) | 작품·회차 메타 | `v_anime_meta` | 즉시 교정(`correct_anime_meta(field=title_ko·episode_title_en·episode_title_ko) — 명령 큐를 거치지 않고 즉시 반영되며 유래가 manual로 바뀐다`) |
| 작품 워크스페이스 (`/animes/$animeId/$tab`) | 글로서리 | `v_glossary` | 명령 적재(행별)(`enqueue_review_command(glossary_correct, target_key={entity_id, lang}, correction={display_ko})`) |
| 작품 워크스페이스 (`/animes/$animeId/$tab`) | 삽입곡 링크 | `v_song_link` | 승인(`enqueue_review_command(song_link_confirm, target_key={link_id})`) · 반려(`enqueue_review_command(song_link_reject, target_key={link_id})`) · 명령 적재(수기 링크)(`enqueue_review_command(song_link_confirm, target_key={anime_id, song_key, platform}, correction={url})`) |
| 작품 워크스페이스 (`/animes/$animeId/$tab`) | 매핑 확정 | `v_subtitle_mapping` `v_source_mapping` | 매핑 명령(`enqueue_review_command(mapping_correct, target_key={anime_id, source, entry, file}, correction={ordinal})`) · 회차 확정(`enqueue_review_command(source_mapping_correct, target_key={anime_id, source, source_key}, correction={ordinal})`) |
| 작품 워크스페이스 (`/animes/$animeId/$tab`) | 보강 후보 | `v_enrichment_queue` | 승격(`enqueue_review_command(enrich_promote, target_key={candidate_id})`) · 반려(`enqueue_review_command(enrich_reject, target_key={candidate_id})`) |
| 작품 워크스페이스 (`/animes/$animeId/$tab`) | 활동 기록 | `v_admin_activity` | 명령 종류 필터(`표시 필터 — 쓰기 없음`) |
| 전체 검수 큐 (`/queue`) | 큐 목록 | `v_review_queue` `v_onboarding_registration` | 작품에서 검토(`화면 이동 — /animes/$animeId/views 딥링크(review·boundary·lang·block). 쓰기 없음`) · 필터 초기화(`저장 필터 삭제 — 쓰기 없음`) |
| 작품 등록과 실행 (`/request`) | 작품 설정 | `v_onboarding_registration` | 작품 설정 저장(`register_onboarding_config — 목업 POST /onboarding-config`) · ID 후보 검색·후보 선택(`목업 전용 조회(GET /api/lookup/anilist·tmdb) — 계약 표면 아님`) |
| 작품 등록과 실행 (`/request`) | 잡 실행 | `v_admin_activity` `v_onboarding_registration` `v_anime_job_progress` | Onboarding·Incremental 잡 실행(`RunTask 계약(job_type·episode_range·source_toggles·command_scope) — 목업 POST /trigger-job. 계약 쓰기 함수 아님`) · 작품 설정 보기 / 설정으로 돌아가기(`1단계 이동 — 쓰기 없음`) |
| 메인 큐레이션 (`/curations`) | 큐레이션 편집 | — | 새 큐레이션 → 초안 만들기(`목업 전용 POST /curations — 계약 표면 없음`) · 편집본 저장(`목업 전용 PUT /curations/:id`) · 저장하고 편집본에 포함 / 편집본에서 제외(`목업 전용 POST·DELETE /curations/:id/publish`) · 순서 위/아래 이동(`목업 전용 POST /curations/reorder`) · 변경사항 일괄 게시(`목업 전용 POST /curation-releases(불변 게시 스냅샷 생성)`) · 현재 편집본을 프리셋으로 저장 / 프리셋 삭제(`목업 전용 POST·DELETE /curation-presets`) · 편집본으로 불러오기(`목업 전용 POST /curation-snapshots/:id/apply`) |

> 목업은 이 자리를 메모리 배열로 흉내 내며, v_glossary·v_song_link는 명령 대상 라벨을 사람이 읽게 풀 때만 보조로 읽는다.

## 2. 게시 상태 전이

뷰 하나(작품 × 경계 회차 × 언어 × 블록)는 `draft → validated → approved → published` 를 걸어 올라가고, 내림(`hidden`)과 판(버전) 축이 그 위에 얹힌다.

```mermaid
stateDiagram-v2
    [*] --> draft : 물질화(첫 판·재물질화)
    draft --> validated : 게이트 통과(파이프라인)<br/>또는 검역 해제(어드민)
    validated --> approved : 일괄 승인(어드민·전체 원자)
    draft --> approved : 승인 승계(파이프라인 자동)
    draft --> validated : 승계 불가·재승인 대기(자동)
    approved --> published : 게시 마킹(승격 워커)
    validated --> draft : 반려 강등(어드민)
    approved --> draft : 반려 강등(어드민)
    published --> hidden : 내림(어드민·억제 장부 기록)
    note right of hidden : 게시 이력이 있는 draft·validated·approved도<br/>내림 대상이다(이전 게시본이 계속 나가는 중)
```

### 2.1 상태 5종

#### `draft`

물질화가 막 산출해 놓은 상태이자 재검토가 필요하다고 판정된 상태다. 뷰의 첫 판은 여기서 시작하고, 재물질화가 얹는 새 판도 직전 판이 있으면 상태 값과 무관하게 항상 draft로 앉는다(내용이 바뀐 산출은 다시 봐야 한다는 보수 규칙). 게이트 1·2를 통과하지 못했거나 전방 누출 검역 플래그가 붙어 격리된 뷰, 반려로 강등된 뷰, 승계 판정에서 새 위험 신호가 나와 강등된 뷰도 전부 이 칸에 있다. 게시 시각이 남아 있는 draft는 '재생성 중인데 이전 게시본은 계속 나가는 중'을 뜻한다.

**여기서 어드민이 할 수 있는 일** — ① 전방 누출 검역이 걸린 뷰라면 검역 해제(promote_views에 목표 상태 'validated')를 할 수 있고, 이때 게이트 1·2 통과 기록을 함수가 그 자리에서 다시 확인한 뒤 해제와 전이를 동시에 집행한다. ② 검역을 풀지 않고 유지하기로 판단했다면 confirm_quarantine_hold로 확인자·확인 시각만 남긴다(상태는 그대로). ③ 게시 시각이 남아 있는 뷰라면 내림(목표 상태 'hidden')이 가능하다 — 재생성 구간에도 이전 게시본이 서빙되므로 이 칸에서 내릴 수 있어야 한다. ④ 블록 재생성·delta 교정 같은 명령을 적재해 파이프라인이 다시 만들게 한다. ⑤ 판이 여럿 쌓였으면 select_view_version으로 검수·승인 대상 판을 바꿀 수 있다. 승인은 여기서 곧바로 불가하다 — validated를 거쳐야 한다.

#### `validated`

파이프라인이 게이트 1·2를 통과시키고 전방 누출 검역 플래그도 없다고 판정한 상태, 또는 사람이 검역을 풀어 올려놓은 상태다. 기계가 할 수 있는 일은 끝났고 사람의 승인만 남은 칸이다. 첫 판이 여기 온 것이라면 게시본은 아직 없다. 다만 재물질화로 내려앉았다가 다시 올라온 뷰는 게시 시각을 들고 있고, 그 뷰의 이전 게시본은 이 칸에서도 계속 서빙된다.

**여기서 어드민이 할 수 있는 일** — ① 승인(promote_views 목표 상태 'approved') — 회차 일괄로 부르며 요청한 뷰 전부가 전이되지 않으면 전량 롤백된다. ② 반려 강등(목표 상태 'draft') — 어댑터의 reject_views를 쓰면 강등과 반려 사유 명령 적재가 한 트랜잭션으로 커밋된다. ③ 게시 시각이 남아 있는 뷰라면 내림. ④ 판 선택(select_view_version). 이 칸에서 게시 마킹은 불가하다 — 승격은 approved에서만 출발한다.

#### `approved`

사람이 승인한 상태다. 격리 마커가 없고 승인 시각이 찍혀 있으며 억제 중이 아니고 작품이 철회되지 않았다면, 이 상태의 활성 판이 승격 큐(v_promotion_queue)에 뜬다. 재물질화 뷰가 승계 판정에서 자동 승계를 받으면 사람 손을 거치지 않고도 이 칸에 앉는다(이때는 is_succession이 참이다).

**여기서 어드민이 할 수 있는 일** — ① 승격 워커가 게시본을 실제로 올린 뒤 게시 마킹(목표 상태 'published')을 부른다 — 어드민 화면에서 직접 부를 수도 있다. ② 반려 강등(목표 상태 'draft'). ③ 게시 시각이 남아 있는 뷰라면 내림. ④ 판 선택(select_view_version) — 활성 판이 published가 아니므로 허용된다. 승인된 다른 판을 고르면 승격 큐가 그 판을 집는데, 나가는 것은 사람이 승인한 바로 그 산출이므로 승인 우회가 아니다.

#### `published`

게시본이 실제로 나가 있는 상태다. 게시 마킹이 뷰 축 게시 시각(published_at)과 판 축 게시 시각(version_published_at)을 함께 찍는다. 판 축 시각은 그 판이 처음 나간 순간을 보존하며 재게시가 덮지 않는다.

**여기서 어드민이 할 수 있는 일** — ① 내림(목표 상태 'hidden') — 게시본을 제거하고 억제 장부에 행을 남긴다. ② 되돌리기(rollback_view) — 과거에 게시를 거친 다른 판으로 활성 포인터를 옮기고 그 판을 즉시 게시 상태로 만든다. ③ 판 선택(select_view_version)은 거부된다 — 활성 판이 게시 중이면 포인터를 떼는 순간 사용자에게 열려 있던 회차가 닫히기 때문이다. ④ 반려 강등도 불가하다(published에서 draft로 가는 전이는 없다) — 나가 있는 것을 물리는 판단은 내림이 담당한다.

#### `hidden`

사람이 내린 상태다. 상태 값만 바뀌는 것이 아니라 억제 장부(view_suppression)에 활성 행이 서고, 그 행이 '이 뷰는 지금 나가면 안 된다'의 정본이 된다. 억제 행의 좌표는 판 번호가 없는 뷰 4튜플이라 재물질화가 판을 몇 번 얹어도 억제가 그대로 따라붙는다.

**여기서 어드민이 할 수 있는 일** — ① 억제 해제(release_suppression) — 어드민의 명시 명령만 억제를 푼다. 어댑터를 거치면 해제 집행과 해제 명령 적재가 한 트랜잭션으로 커밋된다. 해제 자체는 뷰 상태를 바꾸지 않으므로 전이 이력에는 남지 않는다(명령 활동 기록에만 남는다). ② 억제 중에는 되돌리기도 판 선택도 게시 마킹도 전부 거부된다 — 먼저 억제를 풀어야 한다. ③ 다시 내보내려면 먼저 억제를 풀어야 하고(억제가 남아 있으면 재물질화·재승인을 몇 바퀴 돌아도 승격 큐가 그 뷰를 내주지 않는다), 그다음 ⓐ 재물질화가 새 판을 얹어 draft부터 승인 흐름을 다시 걸어 올라가거나 ⓑ 되돌리기로 과거에 나갔던 판으로 복귀시킨다. hidden 행 자체가 approved로 돌아가는 전이는 없다.

### 2.2 전이 전량

실재하는 전이 전부다. 「가드」에 걸리면 그 전이는 0행으로 거부된다(예외를 던지는 갈래는 함수 절 참조).

**파이프라인 자동 전이**

- **(신설) → draft** · 원인 `materialize`
  - 경로: 물질화 어댑터(pipeline/materialize/store_pg.py의 write_view)가 materialized_view에 INSERT한다. 판 번호는 표에 붙은 배정 트리거가, 활성 포인터 전진은 전진 트리거가 진다. 그 뷰의 첫 판일 때만 이 갈래다.
  - 가드: 가드 없음 — 산출이 곧 신설이다. 착지 상태는 물질화 레코드가 들고 온 값 그대로다(대개 draft). 표가 판 번호를 배정하므로 어댑터가 번호를 계산하지 않는다.
- **(신설) → draft** · 원인 `rematerialize`
  - 경로: 같은 write_view INSERT인데 그 4튜플에 이미 판이 있는 경우다. 포착 트리거가 '앞선 판이 있는가'를 표에서 직접 확인해 재물질화로 분류한다(신고에 맡기지 않는다).
  - 가드: 직전 활성 판이 있으면 착지 상태를 무조건 draft로 강제한다 — 내용이 바뀐 뷰는 재검토 대상이라는 규칙이다. 승인 시각·게시 시각·승계 표시·검역 해제자·검역 확인자는 직전 활성 판에서 그대로 승계하고, 판 축 게시 시각(version_published_at)만은 승계하지 않는다(승계하면 한 번도 나간 적 없는 새 판이 되돌리기 자격을 얻는다).
- **draft → validated** · 원인 `validate`
  - 경로: 계약 스키마의 함수를 거치지 않는 전이다 — 어드민 표면이 아니라 파이프라인 전담이라 contract 스키마에 함수가 없다(같은 성격의 어댑터 직접 쓰기가 승계 적용과 물질화 INSERT에도 있다). contracts/store_pg.py의 validate_view가 직접 조건부 UPDATE를 날리고, 그 앞에서 세션 변수에 행위자 'pipeline'과 원인 'validate'를 심는다. 가드 정본은 contracts/state_machine.py의 can_validate_clean.
  - 가드: 활성 판이어야 하고, 상태가 draft이며, 게이트 1·2 통과 기록이 있고, 전방 누출 검역 플래그가 없어야 한다. 검역 플래그가 붙은 뷰는 여기서 거부되어 격리가 유지된다(0행 = 거부).
- **draft → approved** · 원인 `succession`
  - 경로: 재물질화가 새 판을 draft로 앉힌 직후, contracts/store_pg.py의 apply_succession이 contracts/succession.py의 판정을 적용한다. 세션 변수에 행위자 'pipeline'과 원인 'succession'을 심고 활성 판을 조건부 UPDATE한다.
  - 가드: 재물질화 직전 상태가 approved 또는 published여야 하고(사람이 이미 승인한 뷰라는 것이 전제), 변경 원인이 전부 사람 해소분이며, 재물질화로 새로 생긴 위험 신호가 0이어야 하며, 프롬프트·모델 교체 같은 전면 재물질화가 아니어야 한다. 성립하면 상태를 approved로 올리고 승계 표시를 켜고 승인 시각을 새로 찍는다(그 값이 승격 큐의 노출 조건이다). 대상 행이 없으면 판정만 돌려주고 아무것도 쓰지 않는다.
- **draft → draft** · 원인 `succession`
  - 경로: 같은 apply_succession인데 판정이 강등(새 위험 신호 1건 이상)이거나 승계 불가에서 착지가 draft인 경우다.
  - 가드: 재물질화 신판은 이미 draft로 앉아 있으므로 이 적용은 상태 델타가 0이다. 포착 트리거는 상태가 실제로 달라진 전이만 적으므로(되돌리기·판 선택만 예외) 이 갈래는 전이 이력에 행을 남기지 않는다. 화면에서 '왜 승인이 안 올라왔나'를 물을 때는 앞선 재물질화 행과 위험 신호를 봐야 한다.
- **draft → validated** · 원인 `succession`
  - 경로: apply_succession의 승계 불가 갈래 중 착지가 validated인 경우다 — 프롬프트·모델 교체 같은 사람 미검토 원인으로 전면 재물질화됐지만 게이트가 깨끗하고 새 위험 신호가 없을 때, 재승인 대기 자리로 올려놓는다.
  - 가드: 재물질화 직전 상태가 approved 또는 published이고, 변경 원인에 사람 미검토분이 섞여 있으며, 게이트가 깨끗하고 새 위험 신호가 0이어야 한다. 승인은 다시 사람이 해야 한다(승계가 아니다).
- **임의 → 임의** · 원인 `unattributed`
  - 경로: 원인을 신고하지 않은 채 materialized_view의 상태를 바꾼 경로 — 마이그레이션의 정리 문장, 검수 픽스처, 아직 귀속을 심지 않은 쓰기가 여기 해당한다. 행위자도 신고가 없으면 'pipeline'으로 기록된다.
  - 가드: 가드 없음. 이력이 비는 대신 원인이 'unattributed'로 남아 배선 공백이 화면에 드러난다.

**어드민 전이**

- **draft → validated** · 원인 `quarantine_release`
  - 경로: contract.promote_views(view_keys, 'validated', actor_name, reason). 함수가 앞머리에서 행위자 이름과 원인 'quarantine_release'를 세션 변수에 심는다(트랜잭션 스코프).
  - 가드: 활성 판이어야 하고, 상태가 draft이며, 전방 누출 검역 플래그가 있고, 게이트 1·2 통과 기록이 살아 있어야 한다. 조건부 UPDATE가 통과 기록을 결정적으로 재확인하면서 해제와 전이를 동시에 집행하므로 파이프라인 재실행이 필요 없다. 행위자 이름이 비면 예외. 부작용으로 검역 플래그를 내리고 해제자·해제 시각을 찍는다.
- **validated → approved** · 원인 `approve`
  - 경로: contract.promote_views(view_keys, 'approved', actor_name, reason). 회차 일괄 호출이다.
  - 가드: 활성 판이어야 하고, 상태가 validated이며, 전방 누출 검역 플래그가 없어야 한다. 여기에 더해 전체 원자다 — 요청한 뷰 개수와 실제 전이 행 수가 다르면 서브트랜잭션을 롤백하고 빈 배열을 돌려준다. 중복 4튜플도 같은 검사에서 거부된다(전이 1행 대 요청 2). 롤백되면 그 트랜잭션에 들어 있던 전이 이력 행도 함께 사라진다. 승인 시각을 찍는다.
- **approved → published** · 원인 `publish`
  - 경로: 승격 워커가 게시본을 올린 뒤 contract.promote_views(view_keys, 'published', actor_name)로 마킹한다. 승격 대상 모수는 contract.v_promotion_queue.
  - 가드: 활성 판이어야 하고, 상태가 approved이며, 그 뷰에 활성 억제(해제되지 않은 억제 행)가 없어야 한다. 억제 대조를 함수 본문에도 두는 이유는 어드민이 큐를 읽은 뒤 내림이 끼어든 창에서 마킹만 통과하는 것을 막기 위해서다. 뷰 축 게시 시각(published_at)은 매번 갱신하고, 판 축 게시 시각(version_published_at)은 비어 있을 때만 찍어 최초 값을 보존한다.
- **published → hidden** · 원인 `hide`
  - 경로: contract.promote_views(view_keys, 'hidden', actor_name, reason). 전이와 억제 장부 INSERT가 한 문장(데이터 변경 CTE) 안에 있어 전이한 행만 장부에 오르고 전이가 롤백되면 기록도 사라진다.
  - 가드: 활성 판이어야 하고 상태가 published여야 한다. 억제 장부 INSERT는 이미 억제 중이면 아무것도 하지 않는다 — 최초로 누가 언제 내렸는지를 재호출이 덮지 않는다.
- **draft|validated|approved (게시 시각 보유) → hidden** · 원인 `hide`
  - 경로: 같은 contract.promote_views(..., 'hidden', ...) 호출이다. 재생성 구간을 걸어 올라가는 중인 뷰를 내리는 갈래.
  - 가드: 활성 판이어야 하고, 상태가 draft·validated·approved 중 하나이면서 뷰 축 게시 시각(published_at)이 비어 있지 않아야 한다. 판정을 주는 값이 상태 이름이 아니라 게시 시각인 이유는 재생성된 게시본이 그 세 칸을 걸어 올라가는 동안에도 계속 서빙되기 때문이다. 한 번도 게시된 적 없는 뷰는 대상이 아니다(내릴 게시본이 없다).
- **validated → draft** · 원인 `demote`
  - 경로: contract.promote_views(view_keys, 'draft', actor_name, reason). 어댑터의 reject_views를 쓰면 이 강등과 반려 사유 명령(review_command) 적재가 한 트랜잭션으로 커밋된다 — 명령 적재가 형태 검증에 걸리면 강등도 함께 롤백된다.
  - 가드: 활성 판이어야 하고 상태가 validated여야 한다. 행위자 이름 필수.
- **approved → draft** · 원인 `demote`
  - 경로: 위와 같은 호출. 승인 뒤에 문제를 발견한 반려다.
  - 가드: 활성 판이어야 하고 상태가 approved여야 한다. published에서 draft로 내려오는 경로는 없다 — 나가 있는 것은 내림이 담당한다. 스포일러 의심처럼 즉시 내려야 하는 반려는 강등 대신 내림 갈래로 간다.
- **그 판의 상태(대개 published) → 같은 상태** · 원인 `rollback`
  - 경로: contract.rollback_view(view_key, target_version, actor_name, reason). 활성 포인터를 대상 판으로 옮기고 그 판을 published로 만들며 되돌림 장부(view_rollback)에 행을 남긴다. 함수가 원인 'rollback'을 세션 변수에 심으므로 상태 델타가 0이어도 포착 트리거가 사건으로 적는다.
  - 가드: 거부 갈래가 사유별로 갈라진다 — 뷰 4튜플 형태·언어·블록 어휘 위반, 판 번호가 1 미만, 산출된 적 없는 뷰, 이미 활성인 판, 억제 중인 뷰, 존재하지 않는 판, 그리고 판 축 게시 시각이 비어 있는 판(게시를 거친 적 없는 판으로는 되돌릴 수 없다 — 되돌리기는 즉시 게시라 승인 절차를 우회하게 된다). 포인터 행을 먼저 잠근 뒤 판정하므로 조회와 이동 사이에 재물질화가 끼어들어도 장부가 실제로 무엇을 물렸는지 어긋나지 않는다. 되돌아간 판의 뷰 축 게시 시각은 건드리지 않고, 밀려난 새 판도 지우지 않는다(다시 앞으로 갈 수 있다).
- **고른 판의 상태 → 같은 상태** · 원인 `select`
  - 경로: contract.select_view_version(view_key, target_version, actor_name, reason). 포인터만 옮기고 어느 판의 상태도 바꾸지 않는다. 이력에 남기려고 대상 판에 상태를 그대로 다시 쓰는 접촉 갱신을 한 번 날리며, 함수가 심은 원인 'select'가 델타 0을 사건으로 만든다. 별도 장부는 두지 않는다 — 전이 이력이 판 번호·행위자·원인·사유를 이미 나른다.
  - 가드: 검사 순서가 뷰 단위 자격 먼저, 대상 판 자격 나중이다: 산출된 적 없는 뷰 → 이미 활성인 판 → 억제 중인 뷰 → 활성 판이 게시 중인 뷰 → 존재하지 않는 판. 게시 중인 뷰를 막는 이유는 게시 상한과 승격 큐가 활성 판만 세기 때문이다(포인터를 떼면 열려 있던 회차가 검수 조작 하나로 닫힌다). 앞·뒤 어느 방향으로도 옮길 수 있다. 고른 판은 자기가 갖고 있던 검수 상태 그대로 활성이 되므로, approved 판이 활성인 상태에서 draft 판을 고르면 그 뷰는 자연히 승인 전으로 돌아간다.

### 2.3 전이 이력의 원인 코드

전이 이력(`v_view_transition`)의 `cause` 열 어휘 전부다.

| 원인 코드 | 뜻 | 언제 찍히나 |
|---|---|---|
| `materialize` | 그 뷰의 첫 판이 앉았다. | materialized_view에 INSERT가 들어왔고 같은 4튜플에 앞선 판이 하나도 없을 때. 포착 트리거가 표를 직접 조회해 판정하므로 신고가 없어도 정확하다. 이 행의 from_status는 항상 비어 있다(그 판의 첫 상태에는 전 상태가 없다). |
| `rematerialize` | 재물질화가 새 판을 얹었다(직전 판이 있는 신설). | materialized_view에 INSERT가 들어왔고 같은 4튜플에 더 낮은 번호의 판이 이미 있을 때. 착지 상태는 draft로 강제되고, 포인터도 이 순간 새 판으로 전진한다. 산출이 활성 판과 같은 재물질화는 INSERT가 없으므로 이 전이도 남지 않는다. |
| `validate` | 파이프라인이 게이트 통과와 검역 무플래그를 확인해 스스로 올린 전이다. | contracts/store_pg.py의 validate_view가 draft→validated 조건부 UPDATE를 성공시켰을 때. 사람의 검역 해제와 착지 상태가 같아서(둘 다 draft→validated) 원인 코드가 없으면 두 사건이 영원히 뭉개진다. |
| `succession` | 재물질화 뷰의 승계 판정이 적용됐다(자동 승계·강등·재승인 요구 전부). | apply_succession이 판정 결과를 활성 판에 적용하고 그 UPDATE가 상태를 실제로 바꿨을 때. 자동 승계(draft→approved)와 재승인 대기 착지(draft→validated)는 남고, 강등 착지(draft→draft)는 델타가 0이라 남지 않는다. |
| `quarantine_release` | 사람이 전방 누출 검역을 풀었다. | promote_views를 목표 상태 'validated'로 불렀을 때. 함수가 목표 상태에서 원인을 갈라 심는다. |
| `approve` | 어드민 일괄 승인. | promote_views를 목표 상태 'approved'로 불러 전이가 성립했을 때. 전체 원자 검사에 걸려 롤백되면 이력 행도 함께 사라진다 — 롤백된 승인은 일어나지 않은 일이다. |
| `publish` | 게시 마킹(승격 워커가 게시본을 올린 뒤 찍는다). | promote_views를 목표 상태 'published'로 불렀을 때. |
| `hide` | 내림. 억제 장부에 활성 행이 서는 것과 같은 순간이다. | promote_views를 목표 상태 'hidden'으로 불렀을 때. published에서 내리는 갈래와 재생성 구간(draft·validated·approved에 게시 시각 보유)에서 내리는 갈래가 같은 코드로 남는다. |
| `demote` | 반려 강등. | promote_views를 목표 상태 'draft'로 불렀을 때. 어댑터의 reject_views 경로에서는 반려 명령 적재와 같은 트랜잭션이다. |
| `rollback` | 되돌리기 — 지금 나가는 판이 이 판으로 바뀌었다(즉시 게시). | rollback_view가 원인을 심고 대상 판을 published로 UPDATE했을 때. 되돌아간 판은 대개 이미 published라 상태 델타가 0인데, 이 원인 코드가 있으면 포착 트리거가 델타 없이도 사건으로 적는다. |
| `select` | 검수자가 이 판을 검수·승인 대상으로 골랐다(게시 상태를 만들지 않는다). | select_view_version이 원인을 심고 대상 판에 접촉 갱신을 날렸을 때. 되돌리기와 코드를 나눠 쓰는 이유는 감사가 '이 판은 나갔던 판인가'를 이력에서 물을 수 있어야 하기 때문이다. |
| `unattributed` | 원인을 신고하지 않은 전이다. 위장이 아니라 드러냄이다 — 신고 없는 전이가 실재한다는 사실 자체가 배선 공백의 신호다. | 세션 변수에 원인을 심지 않은 경로가 materialized_view의 상태를 바꿨을 때. 화면에 이 코드가 쌓이면 그 경로에 귀속을 붙여야 한다는 뜻이다. |

### 2.4 판(버전) 축

물질화는 원래 뷰를 덮어썼다. 재생성이 어드민 명령이 되면서 그 성질이 결함이 됐다 — 블록 재생성은 입력이 그대로여도 새 산출을 내는데, 그 산출이 마음에 들지 않아도 직전 판이 어디에도 남지 않아 되돌릴 수단이 없었다. 그래서 산출을 덮지 않고 쌓는다: materialized_view의 행 하나가 판 하나이고, 기본키에 판 번호(version)가 합류했다. 4튜플(작품·경계 회차·언어·블록)은 이제 '뷰'의 키이고 기본키는 '판'의 키다.

'지금 유효한 판'은 별도 표(materialized_view_active)가 뷰당 한 행으로 가리킨다. 계약 표면 전부 — 검수 큐·승격 큐·근거 노출 큐·쓰기 함수 — 가 이 포인터를 조인으로 통과하므로 어드민이 보는 것과 승격 워커가 집는 것은 언제나 같은 판 하나다. 포인터를 통과하지 않는 표면이 하나라도 남으면 지나간 판이 조용히 다시 게시본이 된다.

판 번호 배정과 포인터 전진은 표에 붙은 트리거가 진다. 뷰 행을 쓰는 경로가 물질화 어댑터·마이그레이션·검수 픽스처로 여럿이라, 쓰는 쪽마다 두면 그중 하나가 빠지는 순간 포인터 없는 판이 생기고 그 판은 계약 뷰에서 통째로 사라진다(적재는 성공했는데 검수 화면은 0행). 번호 열에 기본값을 두지 않는 것도 같은 이유다 — 배정 주체는 하나여야 한다. 포인터 전진은 앞으로만 간다: 새 판 번호가 지금 활성 번호보다 클 때만 움직이므로, 되돌려 둔 뷰에 옛 번호의 판이 끼어들어도 포인터가 끌려가지 않는다. 판이 삭제되면 포인터는 남은 최대 번호로 따라 내려가고, 남은 판이 없으면 포인터 행도 지워진다.

되돌리기(rollback_view)와 검수 판 선택(select_view_version)은 같은 포인터를 움직이지만 자격·효과·거부가 전부 다르다. 되돌리기는 '예전에 나가던 게시본으로 급히 복귀'다 — 대상은 판 축 게시 시각이 찍힌 판, 즉 과거에 실제로 나갔던 판으로만 좁고, 효과는 그 자리에서 published(재승인 없음)이며, 전용 장부(view_rollback)에 누가 언제 어느 판으로 왜 물렸는지가 남는다. 판 선택은 '아직 나가지 않은 판들 사이의 검수 대상 고르기'다 — 게시 이력을 자격으로 걸면 재생성 직후의 새 판은 전부 고를 수 없으므로 자격 조건이 아예 없고, 어느 판의 상태도 바꾸지 않으며, 별도 장부 없이 전이 이력에만 남는다.

거부도 반대 방향이다. 되돌리기는 게시를 거친 적 없는 판을 거부한다(즉시 게시라 승인 절차를 우회하게 된다). 판 선택은 활성 판이 게시 중인 뷰를 거부한다(게시 상한과 승격 큐가 활성 판만 세므로 포인터를 떼면 사용자에게 열려 있던 회차가 닫힌다). 억제 중인 뷰는 둘 다 거부하고, 이미 활성인 판을 다시 지정하는 호출도 둘 다 거부한다(바뀌는 것이 없는 호출을 성공으로 위장하지 않는다). 두 연산을 한 함수의 파라미터 갈래로 합치지 않은 이유가 이것이다 — 파라미터를 잘못 준 호출 하나가 곧 승인 우회가 된다.

게시 시각은 두 축으로 나뉜다. published_at은 뷰 축 사실이다 — '이 뷰의 게시본이 실재한다'를 말하며 재물질화가 새 판으로 승계한다. 내림 가드가 읽는 값이 이쪽이라, 재생성 구간을 걸어 올라가는 draft·validated·approved도 내릴 수 있다. version_published_at은 판 축 사실이다 — '이 판이 게시 상태로 마킹된 최초 시각'이며 승계되지 않고, 재게시가 최초 값을 덮지도 않는다. 되돌리기 대상 자격이 이 값 위에 서는 이유는 승계되는 값으로 판정하면 한 번도 나간 적 없는 새 판까지 자격을 얻기 때문이다.

판 목록 표면은 contract.v_view_versions다. 한 행이 판 하나이고 활성 여부(포인터와의 대조 산출값)·상태·입력 해시·산출 런 좌표·적재 시각·승인 시각·두 축의 게시 시각·이 판으로 되돌린 마지막 기록·판 본문 전문·사람 수정본 여부를 낸다. 입력 해시를 함께 싣는 이유는 같은 해시의 판 둘은 '같은 입력에서 다시 만든 것'(재생성 명령)이고 다른 해시는 '입력이 바뀌어 다시 만든 것'이라, 어드민이 되돌릴·고를 판을 판단하는 갈림이 거기서 생기기 때문이다. 적재 시각과 산출 런 좌표는 판 축이 서기 전의 옛 행에서는 비어 있다(모르는 것을 마이그레이션 시각으로 채우지 않는다). 같은 산출을 다시 만든 재물질화는 새 판을 쌓지 않고 활성 판의 입력 해시·산출 런 좌표를 그 자리에서 갱신하므로, 이 두 값은 '이 산출을 마지막으로 다시 확인한 입력·런'이다(적재 시각은 처음 판이 선 시각 그대로).

### 2.5 내림과 억제 장부

내림을 뷰 행의 상태(hidden)로만 남기면 재물질화 한 번에 무효화된다 — 재물질화는 그 뷰를 새 판 draft로 되돌리고, 재승인·재게시 경로를 한 바퀴 돌면 내렸다는 사실 자체가 어디에도 없어 게시본이 도로 올라간다. 그래서 내림의 영속 주체가 억제 장부(view_suppression)로 옮겨졌다. 이 표가 '이 뷰는 내려져 있다'의 정본이고, 게시 경로가 이 표를 대조해 재게시를 차단한다.

장부의 좌표는 뷰 4튜플이다 — 판 번호가 없다. 재물질화가 판을 몇 개 얹든 장부 행이 계속 그 뷰를 가리키는 성질이 여기서 나온다. 경계 단위가 아니라 블록 단위인 이유는 내림이 블록 단위 판정이기 때문이다(한 블록을 내렸는데 그 회차의 다른 블록까지 사라지면 안 된다).

행은 지우지 않는다. 해제는 삭제가 아니라 해제 스탬프(해제 시각·해제자·해제 사유)이고, 다시 내리면 새 행이 선다. 활성 억제는 부분 유니크 인덱스가 뷰당 최대 하나로 강제하며, 그 인덱스의 술어가 게시 경로의 대조 술어와 같은 식이라 그대로 접근 경로가 된다. 이미 억제 중인 뷰를 다시 내리면 장부는 그대로 둔다 — 최초로 누가 언제 내렸는지를 재호출이 덮으면 감사가 마지막 호출만 남긴다.

재물질화도 재승인도 억제를 풀지 않는다. 해제는 어드민의 명시 명령(contract.release_suppression) 하나뿐이고, 억제 중이 아닌 뷰에 대한 해제 호출은 거짓을 돌려준다(위장 성공 금지). 어댑터를 거치면 해제 집행과 해제 명령(review_command의 soft_hide_release) 적재가 한 트랜잭션으로 커밋된다 — 해제를 명령 소화 시점으로 미루면 어드민이 푼 뒤에도 다음 잡이 돌 때까지 억제가 남아 명시 해제의 의미가 예약으로 바뀐다.

억제는 세 자리에서 집행된다. 승격 큐(v_promotion_queue)가 활성 억제가 있는 뷰를 아예 내주지 않고, 게시 마킹 함수가 큐를 읽은 뒤 내림이 끼어든 창을 막으려 본문에서 한 번 더 대조하며, 되돌리기와 판 선택도 억제 중인 뷰를 거부한다. 되돌리기를 막는 이유는 되돌리기가 즉시 게시 마킹이라 통과시키면 장부는 '내려짐'인데 행은 published가 되기 때문이고, 판 선택을 막는 이유는 억제 아래에서 포인터를 갈아 끼우면 해제 시점에 무엇이 나갈지가 어드민 모르게 달라지기 때문이다.

억제 해제는 뷰 상태를 바꾸지 않으므로 전이 이력에는 남지 않는다. 해제 사건은 억제 장부의 해제 스탬프와 명령 활동 기록에서 읽는다. 활성 억제 목록 표면은 contract.v_view_suppression이고 해제분은 싣지 않는다 — 지금 내려져 있는 것의 목록이지 내림 이력표가 아니다(이력은 장부를 직접 읽는 감사 경로 몫).

### 2.6 승인 승계(재물질화 뷰)

재물질화는 새 판을 무조건 draft로 앉힌다. 그대로 두면 링크 승인이나 회차명 교정 같은 데이터만 바뀐 재생성까지 전건 재승인을 부르므로, 승계 판정이 그 draft를 다시 올릴지 결정한다. 판정 자체는 결정적 파이썬 로직(contracts/succession.py의 judge_succession)이 내리고, 어댑터가 그 결과를 활성 판에 적용한다.

판정 재료는 넷이다. ① 재물질화 직전 상태 — approved 또는 published만 승계 대상이다(사람이 이미 승인한 뷰라는 것이 전제). published를 포함하는 이유는 정상 운영에서 뷰 대다수가 published에 머물기 때문이고, hidden·draft·validated는 대상이 아니다(내려진 뷰나 아직 승인받지 못한 뷰를 승계로 되살리면 사람 판정을 건너뛴 게시가 된다). ② 변경 원인 목록 — 직접 승격한 보강 후보, 승인한 반려 수정, 해제한 검역, 반려 수정 라우팅, 메타 수기 교정, 그리고 소화된 사람 명령(명령 유형이 어휘 안에 있을 때만)이 사람 해소분으로 인정된다. ③ 재물질화로 새로 생긴 위험 신호 집합. ④ 프롬프트·모델 교체 같은 전면 재물질화 여부와 게이트 청결 여부.

결과는 넷이다. 직전 상태가 승계 대상이 아니면 판정 없음(정상 승인 흐름으로 간다). 변경 원인에 사람 미검토분이 섞였거나 전면 재물질화면 승계 불가·재승인 요구 — 게이트가 깨끗하고 새 신호가 없으면 validated(승인 대기)로, 아니면 draft로 착지한다. 사람 해소분만 있는데 새 위험 신호가 1건이라도 있으면 draft 강등(과차단 방향). 전부 사람 해소분이고 새 신호가 0이면 approved 자동 승계 — 승계 표시를 켜고 승인 시각을 새로 찍어 승격 큐에 다시 오른다.

승계 성립분만 승인 시각을 새로 찍는 이유는 그 값이 승격 큐의 노출 조건이라서다. 강등·재승인 대기분이 큐에 들어가면 사람 미검토 산출이 나간다. 대상 행이 없으면 판정만 돌려주고 아무것도 쓰지 않는다(없는 뷰에 승계를 적용했다고 말하지 않는다).

### 2.7 이력의 두 축 — 명령 활동과 상태 전이

contract.v_admin_activity의 모수는 어드민 명령(review_command)이다. 한 행이 '누가·언제·무엇을·무엇에서 무엇으로·왜'를 완결하며, 전 값(prior)·후 값(correction)·재생성형 수리 지침·사유·적재자·소화 여부·취소 여부를 나르고, 화면이 한 값으로 읽도록 취소됨·소화됨·열림의 산출 상태를 함께 낸다. 축은 명령이지 뷰가 아니다 — 대상 뷰가 실제로 어떻게 움직였는지는 말하지 않는다.

contract.v_view_transition의 모수는 materialized_view에 실제로 일어난 상태 전이다. 표에 붙은 포착 트리거가 남기므로 어드민이 어댑터를 거치지 않고 계약 함수를 직접 불러도, 파이프라인이 스스로 옮겨도 빠짐없이 남는다. 한 행이 순서 번호·4튜플·판 번호·전 상태·후 상태·행위자·원인 코드·사유·발생 시각을 나른다. 정렬 축은 시각이 아니라 순서 번호다 — 한 트랜잭션 안의 여러 전이는 시각이 전부 같기 때문이다.

두 축의 모수가 어긋나는 지점이 정확히 두 방향이다. 0행 전이로 끝난 명령(가드에 걸려 아무것도 안 바뀐 승인·내림)은 명령 장부에는 남지만 전이 이력에는 없다. 반대로 명령 없는 자동 전이(게이트 통과 승격, 재물질화 신판, 승계 적용)는 전이 이력에만 남는다. 그래서 두 축을 한 표면으로 합치지 않는다 — 합치면 '명령은 갔는데 아무 일도 안 일어났다'를 화면에서 말할 수 없게 된다.

전이 이력 뷰에는 조인이 없다. 이력 행은 그때의 사실이라 지금의 활성 포인터나 지금의 뷰 상태를 붙이면 같은 이력을 어제와 오늘이 다르게 읽게 된다. '지금 이 판은 왜 여기 있나'는 판 목록 뷰의 질문이고, '이 뷰가 지나온 길'이 전이 이력의 질문이다.

두 표면을 함께 쓸지, 명령 기록만 쓸지는 화면 설계 몫이다. 전이 이력에는 작품별 최근순 인덱스와 뷰·판별 상세 인덱스가 있고, 명령 장부 쪽은 명령 번호로 취소·재적재 흐름이 이어진다. 행위자 열의 'pipeline'은 사람이 아니었다는 뜻이고, 그 외 값은 어드민 이름이라 화면이 조인 없이 그대로 렌더한다. 전이 이력은 추가 전용이라 지난 행을 고치거나 지우려는 시도는 거부되며, 이 표가 서기 전의 전이는 백필하지 않았으므로 이력의 완결은 도입 시점 이후부터다.

## 3. 읽기 뷰 30종 상세

### 3.1 잡 실행

#### `v_job_status` — 잡 실행 상태·단계 진행·요청/실효 구간·요청자·취소 요청

**등급: 작업**

**화면에서 (예상)** —
- /animes (탭 없음) · 지표 카드와 작품 행: 실행 중·실패 잡 수를 세고 작품별 최근 잡 상태 배지와 실행 이력 건수를 보여 준다.
- /animes/$animeId/$tab 작품 개요 · 실행 이력 카드: 잡별 상태·실패 원인·9단계 진행(유닛/격리 계수)·요청 대 실제 구간·트레이스를 시간 역순으로 나열한다.
- /animes/$animeId/$tab (공통 머리) · 작품 히어로: 최근 실행의 잡 유형·상태·트레이스와 총 실행 이력 건수를 머리에 고정 표시한다.

생성 잡 하나의 진행 상황을 한 행으로 보여 주는 표면이다. 어드민 잡 목록·잡 상세 화면이 이 뷰만 읽어 지금 어느 단계에 있는지, 몇 단위가 성공했고 몇 건이 격리됐는지, 실패 사유가 무엇인지를 렌더한다. 취소 요청 접수 여부도 함께 실려 「취소 버튼을 이미 눌렀는가」를 화면이 따로 조회하지 않고 판단한다.

- **행 단위**: 행 1개 = 파이프라인 잡 1건(pipeline_job 1행). 모수는 전체다 — 필터·조인 없이 큐 대기·실행 중·성공·실패·취소된 잡이 전부 실린다(대기분만 추린 큐가 아니다).
- **정렬**: ORDER BY 없음. 정렬은 소비자(어드민 서버)가 정한다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `job_id` | UUID | N | 잡 식별자. 잡 상세·취소 요청·단계 기록 조회가 모두 이 값을 키로 쓴다. |
| `anime_id` | BIGINT | N | 이 잡이 대상으로 삼은 작품 식별자. |
| `job_type` | TEXT | N | 잡 종류: onboarding(최초 전량) \| incremental(증분) \| fact_apply(사실만 반영 — 원천 사실 명령만 소화) \| invalid(종류 누락·무효로 검증 단계에서 실패한 잡). |
| `current_stage` | TEXT | N | 아직 끝나지 않은 첫 단계 이름: collect \| mapping_validate \| subtitle_derive \| extract \| reconcile \| score \| enrich \| process \| materialize, 전 단계가 끝났으면 done. |
| `stage_states` | JSONB | N | 9개 단계 전부의 상태를 담은 사전으로, 단계 이름을 키로 상태·격리 수·단위 수·성공 수를 묶어 준다. |
| `status` | TEXT | N | 잡의 종단 상태: queued \| running \| succeeded \| failed \| canceled. 이 값은 러너만 옮긴다. |
| `failure_reason` | TEXT | Y | 실패·거부로 끝난 이유(원문은 마스킹해 적는다). NULL이면 실패 사유가 기록되지 않은 잡이다. |
| `started_at` | TIMESTAMPTZ | Y | 실행이 시작된 시각. NULL이면 아직 큐에서 시작되지 않았다. |
| `finished_at` | TIMESTAMPTZ | Y | 실행이 끝난 시각. NULL이면 아직 도는 중이다. |
| `requested_by` | TEXT | Y | 잡을 발주한 어드민 이름(감사용). NULL은 발주자를 적지 않고 명령줄로 돌린 잡이다. |
| `cancel_requested_at` | TIMESTAMPTZ | Y | 취소 요청이 접수된 시각. NULL이면 취소 요청이 없다. |
| `cancel_requested_by` | TEXT | Y | 취소를 요청한 어드민 이름(감사용). 요청 시각과 항상 함께 있거나 함께 비어 있다. |
| `requested_start` | INTEGER | Y | 발주 때 요청한 구간의 시작 통산 회차. NULL이면 구간을 지정하지 않은 자동 산출 발주다. |
| `requested_end` | INTEGER | Y | 발주 때 요청한 구간의 끝 통산 회차. |
| `requested_is_empty` | BOOLEAN | N | 신규 회차가 0인 잡(검수 명령 소화 전용)이라는 표식. 참이면 이 잡은 구간을 말하지 않는 잡이라, 구간 NULL(미지정)과 뜻이 다르다. |
| `effective_start` | INTEGER | Y | 이 잡이 실제로 처리한 구간의 시작. 잡이 끝날 때 기록되며 NULL이면 아직 안 끝난 잡이다. |
| `effective_end` | INTEGER | Y | 실제로 처리한 구간의 끝. 증분 시작점 산출의 근거가 되는 값이다. |
| `effective_is_empty` | BOOLEAN | Y | 실제 처리한 신규 회차도 0이었다는 표식. 진행 총합·프리필 계산에서 이 잡을 빼는 근거다. |
| `source_toggles` | JSONB | N | 이번 실행에 적용된 소스 어댑터 on/off(발주 시점 스냅샷). 등록 설정의 현재 토글과 다를 수 있다. |
| `trace_id` | TEXT | Y | 실행 관측(Langfuse) 트레이스 식별자. 화면의 「트레이스 열기」 링크 재료다. |
| `queued_at` | TIMESTAMPTZ | N | 잡이 발주(수립)된 시각. 실행 이력을 시간 역순으로 정렬하는 축이다. |

**JSONB·배열 컬럼에 담기는 것**

`stage_states`:
```
{
  "<단계명>": {                       // 단계 9종 고정 키 — collect · mapping_validate ·
                                      // subtitle_derive · extract · reconcile · score ·
                                      // enrich · process · materialize
    "status": 문자열,                 // pending | running | done | failed
    "isolated_count": 정수,           // 그 단계에서 격리된 단위 수
    "unit_count": 정수,               // 그 단계에 계획된 단위 수(0 = 아직 계획 없음)
    "succeeded_count": 정수           // status=done 단위 수
  },
  ...                                 // 9개 단계가 항상 전부 실린다(미실행 단계도 pending으로)
}
```
실측 예시:
```json
{"score": {"status": "done", "unit_count": 18, "isolated_count": 0, "succeeded_count": 17},
 "enrich": {"status": "done", "unit_count": 8, "isolated_count": 0, "succeeded_count": 8},
 "collect": {"status": "done", "unit_count": 2, "isolated_count": 0, "succeeded_count": 2},
 "extract": {"status": "done", "unit_count": 9, "isolated_count": 1, "succeeded_count": 9},
 "process": {"status": "done", "unit_count": ...}}   ← 절단
```
> 뷰 SQL이 pipeline_step_state를 단계별로 집계해 그 자리에서 만드는 값이다(저장 컬럼이 아니다). 단계 행(unit_key='__stage__')이 있으면 그 status·isolated_count가 우선하고, 없으면 단위 행들을 접어서 낸다 — 하나라도 running이면 running, 하나라도 failed면 failed, 전부 done이면 running(단계 마감 행이 찍히기 전이라는 뜻), 그 밖은 pending. unit_count·succeeded_count는 항상 단위 행 실측이라 단계 행이 있어도 덮이지 않는다. 키가 9개 고정이므로 어드민은 결손 분기 없이 순회할 수 있다.

**읽을 때 주의**
- stage_states 안의 각 단계 값은 status(pending·running·failed·done 계열 판정)·isolated_count(격리 단위 수)·unit_count(단위 실행 기록 수)·succeeded_count(그중 성공분) 네 키를 가진다. 단계 판정 행이 있으면 그 값이 우선이고, 없으면 단위 행들을 집계해 만든다.
- 취소 요청은 상태가 아니다. cancel_requested_at이 찍혀도 status는 여전히 running일 수 있으며, 러너가 단위 경계에서 그 요청을 읽고 스스로 멈춘 뒤에야 canceled로 바뀐다. 화면은 두 값을 함께 읽어야 「요청함/멈춤」을 구분한다.
- current_stage가 done이라고 해서 잡이 성공한 것은 아니다. 이 값은 단계 진행 위치일 뿐이고 성패는 status가 답한다.
- 구간은 값과 표식이 한 쌍이다. requested_is_empty·effective_is_empty가 참인 잡(신규 회차 0 — 명령 소화 전용)은 구간을 말하지 않는 잡이라, 요청 구간 합성이나 진행 총합을 셈할 때 빼야 한다. NULL 구간(미지정 발주·미종료)과 섞으면 안 된다.
- 증분 발주 폼의 시작 회차 프리필을 이 뷰에서 직접 셈하지 않아도 된다 — 작품 단위 집계(진행 총합·다음 증분 시작)는 `v_anime_job_progress`가 담당한다.
- **`fact_apply`(사실만 반영) 잡**은 회차를 수집·추출하지 않고 대기 중인 원천 사실 명령(`delta_correct` 중 correction에 `fold_key`가 있는 것 — 어느 화면에서 걸었든)만 소화한 뒤, 바뀐 사실을 채점(score)·임베딩(process)하고 다음 증분 잡에서 다시 만들어질 뷰를 기록(materialize)한다 — 뷰는 쓰지 않는다. 이 뷰만 고치기·재생성·재번역·글로서리·매핑·보강·곡 명령은 건드리지 않는다.
  - 구간: 요청이 늘 빈 구간이라 `requested_is_empty`가 참이고(구간·명령 범위를 실은 발주는 거절된다) 진행 회차·다음 증분 시작점을 움직이지 않는다. 실효 구간은 다른 잡처럼 성공으로 끝날 때만 기록된다(빈 구간 — `effective_is_empty` 참).
  - 단계: 도는 단계는 score·process·materialize 셋이다. 나머지 여섯은 실행 없이 완료 행만 남아 `stage_states`에서 `done`·`unit_count` 0으로 보인다 — 건너뛰었다는 표지(`{"skipped_by_job_type": "fact_apply"}`)는 단계 기록의 판정 칸에 남지만 이 뷰에는 실리지 않으므로, 화면은 `job_type`으로 「건너뜀」을 가른다(완료로 그리지 않는다). materialize 단계는 뷰를 만드는 단계가 아니라 다시 만들어질 뷰를 기록하는 단위 하나다.
  - 실패: 일부 명령의 소화가 거절되면 나머지를 반영하고 기록까지 마친 뒤 `failed`, `failure_reason` 「원천 사실 명령 소화 실패 n건」으로 끝난다. 거절된 명령은 대기로 남고 그 사유가 `v_admin_activity.last_digest_failure`에 남는다.
  - 발주 거절: 회차 구간·명령 범위가 실려 오면, 성공 이력이 없거나 철회된 작품이면, 실행 중 잡이 있으면, 임베딩을 미루는 실행 프로필이면 잡이 서지 않는다.

**예시**

*완주한 증분 잡*

| 컬럼 | 값 |
|---|---|
| `job_id` | `57f650fd-7852-4495-bd3b-c848cb593e3a` |
| `anime_id` | `21` |
| `job_type` | `incremental` |
| `current_stage` | `done` |
| `stage_states` | `{"score": "<객체: 키 status, unit_count, isolated_count, succeeded_count>", "enrich": "<객체: 키 status, u…` |
| `status` | `succeeded` |
| `failure_reason` | NULL |
| `started_at` | `2026-08-05T11:58:39.767875+09:00` |
| `finished_at` | `2026-08-05T14:02:02.087005+09:00` |
| `requested_by` | `김민우` |
| `cancel_requested_at` | NULL |
| `cancel_requested_by` | NULL |
| `requested_start` | `1` |
| `requested_end` | `3` |
| `requested_is_empty` | `false` |
| `effective_start` | `1` |
| `effective_end` | `3` |
| `effective_is_empty` | `false` |
| `source_toggles` | `{"subs": true, "anilist_image": false}` |
| `trace_id` | `run-750808ee-43b0-5535-844e-e9101cf6cdbe` |
| `queued_at` | `2026-08-05T11:58:39.765562+09:00` |

*사실만 반영 잡(소화 실패 1건)*

| 컬럼 | 값 |
|---|---|
| `job_id` | `0b6f3c2e-5a41-4d1e-9c7b-2f8e6d4a9013` |
| `anime_id` | `21` |
| `job_type` | `fact_apply` |
| `current_stage` | `done` |
| `stage_states` | `{"collect": {"status": "done", "unit_count": 0, …}, "score": {"status": "done", "unit_count": 2, …}, "materialize": {"status": "done", "unit_count": 1, …}…` |
| `status` | `failed` |
| `failure_reason` | `원천 사실 명령 소화 실패 1건` |
| `started_at` | `2026-10-20T15:02:11.418201+09:00` |
| `finished_at` | `2026-10-20T15:09:47.902114+09:00` |
| `requested_by` | `김민우` |
| `cancel_requested_at` | NULL |
| `cancel_requested_by` | NULL |
| `requested_start` | NULL |
| `requested_end` | NULL |
| `requested_is_empty` | `true` |
| `effective_start` | NULL |
| `effective_end` | NULL |
| `effective_is_empty` | NULL |
| `source_toggles` | `{"subs": true, "anilist_image": false}` |
| `trace_id` | `run-3c1d8a77-0e52-5f6b-9a41-7d2b0c5e8f13` |
| `queued_at` | `2026-10-20T15:02:11.415873+09:00` |

*직전 잡*

| 컬럼 | 값 |
|---|---|
| `job_id` | `41d7b9d6-dddc-4d06-aab9-706a6541626e` |
| `anime_id` | `21` |
| `job_type` | `incremental` |
| `current_stage` | `done` |
| `stage_states` | `{"score": "<객체: 키 status, unit_count, isolated_count, succeeded_count>", "enrich": "<객체: 키 status, u…` |
| `status` | `succeeded` |
| `failure_reason` | NULL |
| `started_at` | `2026-08-05T01:34:27.03609+09:00` |
| `finished_at` | `2026-08-05T01:54:45.019205+09:00` |
| `requested_by` | `김민우` |
| `cancel_requested_at` | NULL |
| `cancel_requested_by` | NULL |
| `requested_start` | `1` |
| `requested_end` | `3` |
| `requested_is_empty` | `false` |
| `effective_start` | `1` |
| `effective_end` | `3` |
| `effective_is_empty` | `false` |
| `source_toggles` | `{"subs": true, "anilist_image": false}` |
| `trace_id` | `run-5d7ffc79-f128-5106-af40-13f2c203bdae` |
| `queued_at` | `2026-08-05T01:34:27.03415+09:00` |

#### `v_anime_job_progress` — 작품 단위 실행 진행 요약

**등급: 참고**

**화면에서 (예상)** —
- /animes (탭 없음) · 작품 행: 「요청 회차 범위」와 최근 잡 상태·실행 이력 건수를 잡 목록 없이 이 행 하나로 그린다.
- /animes/$animeId/$tab (공통 머리) · 작품 히어로: 진행 회차 총합(어디까지 처리됐나)을 머리에 고정 표시한다.
- /request 잡 실행 · 회차 범위 직접 지정: 증분 잡의 시작 회차 프리필(`next_incremental_start`)을 이 행에서 읽는다.

작품 하나의 실행 이력 전체를 요약한 한 행이다. 작품 카드·대시보드·발주 폼이 각자 잡 목록을 내려받아 같은 집계(구간 합성·최댓값·최신 잡 고르기)를 화면마다 다시 구현하면, 산식이 하나라도 어긋나는 순간 화면끼리 다른 숫자를 말한다 — 그 집계를 계약 표면 한 곳으로 모은 응답 DTO 성격의 뷰다.

- **행 단위**: 행 1개 = 잡 이력이 있는 작품 1건. 잡을 한 번도 돌리지 않은 작품은 행이 없다(등록만 된 작품 — 표시할 실행 이력이 없다는 사실 자체가 답이다).
- **정렬**: ORDER BY 없음. 정렬은 소비자(어드민 서버)가 정한다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 작품 식별자. |
| `job_count` | INTEGER | N | 이 작품의 실행 이력 건수(전 상태 합). |
| `active_job_count` | INTEGER | N | 지금 큐 대기·실행 중인 잡 수. 0이 아니면 발주 화면이 중복 실행을 경고할 근거다. |
| `requested_start_min` | INTEGER | Y | 요청 구간들의 시작 최솟값. 「요청 회차 범위」 표시의 왼쪽 값이다. NULL이면 구간 있는 요청 이력이 없다. |
| `requested_end_max` | INTEGER | Y | 요청 구간들의 끝 최댓값. 「요청 회차 범위」의 오른쪽 값이다. |
| `progressed_through` | INTEGER | Y | 진행 회차 총합 — 성공한 잡이 실제 처리한 구간 끝의 최댓값. NULL이면 성공까지 간 실효 이력이 없다. |
| `next_incremental_start` | INTEGER | Y | 증분 잡 시작 회차 프리필 = 진행 총합 + 1. NULL이면 온보딩 미완이라 파이프라인이 증분 자동 발주를 거부하는 상태다 — 화면도 값을 지어내지 말고 온보딩을 안내한다. |
| `latest_job_id` | UUID | N | 가장 최근에 발주된 잡의 식별자(발주 시각 최신, 동시각이면 job_id 역순 — 결정적). |
| `latest_job_type` | TEXT | N | 최근 잡의 종류: onboarding \| incremental \| fact_apply(사실만 반영) \| invalid(퇴화 행 센티넬). |
| `latest_status` | TEXT | N | 최근 잡의 상태: queued \| running \| succeeded \| failed \| canceled. 작품 카드의 상태 배지 재료다. |
| `latest_queued_at` | TIMESTAMPTZ | N | 최근 잡의 발주 시각. |

**읽을 때 주의**
- 「요청 회차 범위」는 등록값이 아니라 **요청 이력의 합성**이다(min~max). 회차 구간은 등록 설정이 아니라 잡 파라미터라서 등록 표면(`v_onboarding_registration`)에는 구간 축이 없다 — 이 합성이 화면이 쓸 수 있는 유일한 작품 축 구간이다.
- 신규 회차 0 잡(검수 명령 소화 전용)은 구간 합성·진행 총합 어느 쪽에도 끼지 않는다 — 구간을 말하지 않는 잡이다. `fact_apply`(사실만 반영) 잡도 늘 빈 구간이라 같다 — 건수·최신 잡에는 잡히지만 진행 총합·다음 증분 시작은 그대로다.
- `next_incremental_start`의 산식은 파이프라인의 증분 시작점 자동 산출과 동형이다(성공 잡의 비공집합 실효 끝 최댓값 + 1). 값이 NULL인데 화면이 1 같은 기본값을 채우면, 파이프라인이 거부할 발주의 거짓 프리필이 된다.
- 총 회차 수(작품이 몇 화까지 있는지)는 이 표면에도 없다 — 어느 저장 표면에도 없는 값이라, 끝 회차 프리필은 화면 재량(예: 시작 + 9)이다.

**예시**

*원피스 1~3화 검수 작품(잡 8건 완주)*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `job_count` | `8` |
| `active_job_count` | `0` |
| `requested_start_min` | `1` |
| `requested_end_max` | `3` |
| `progressed_through` | `3` |
| `next_incremental_start` | `4` |
| `latest_job_id` | `57f650fd-7852-4495-bd3b-c848cb593e3a` |
| `latest_job_type` | `incremental` |
| `latest_status` | `succeeded` |
| `latest_queued_at` | `2026-08-05T11:58:39.765562+09:00` |

### 3.2 검수·게시

#### `v_review_queue` — 검수 작업대

**등급: 작업 (신호 ① 검역만 차단)**

**화면에서 (예상)** —
- /queue (탭 없음) · 필터 줄과 큐 표: 작품·경계·블록·언어·신호·상태로 걸러 검수 대상 뷰를 한 목록으로 훑는다.
- /animes/$animeId/$tab 블록 뷰 · 프리뷰·블록 탭·인스펙터 전 영역: 게시본 전문 렌더와 상태·위험 신호·판정 사유·게이트/마스킹·품질 판정을 한 화면에 모아 승인·반려 판정을 내린다.
- /animes/$animeId/$tab 노출 설정 · 블록 목록의 상태 표시와 우측 미리보기: 블록별 최신 경계·언어 뷰의 검수 상태와 신호 수를 붙이고 payload로 사용자 화면 미리보기를 렌더한다.
- /animes (탭 없음) · 지표 카드와 작품 행 우측: 초기 draft 뷰 수와 작품별 신호 보유 뷰 수를 센다.

검수자가 게시 전 뷰 하나하나를 훑는 검수 화면의 주 표면이다. 상태와 위험 신호 6종으로 「봐야 하는가」를, 마스킹 실측·품질 판정·신호 사유 3종으로 「왜 봐야 하는가」를 한 행에서 답한다. 신호가 전부 꺼진 행은 회차 일괄 승인 대상으로 묶이고, 켜진 행은 사유 칸을 펼쳐 개별 판정한다.

- **행 단위**: 행 1개 = 물질화된 뷰 하나의 활성 판 1건(작품·경계 회차·언어·블록 종류 네 값 + 지금 유효한 판). 모수는 활성 판 전체다 — 검수 대기분만 추린 목록이 아니라 draft부터 published·hidden까지 상태 불문으로 실리므로, 대기 목록이 필요하면 status로 걸러야 한다. 지나간 판은 실리지 않는다.
- **정렬**: ORDER BY 없음. 정렬은 소비자(어드민 서버)가 정한다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 이 뷰가 속한 작품 식별자. |
| `boundary_n` | INTEGER | N | 스포일러 경계 회차. 이 회차까지 본 사람에게 안전한 내용만 담긴 누적 뷰라는 뜻이다. |
| `lang` | TEXT | N | 뷰 언어: en \| ko. |
| `block_type` | TEXT | N | 가이드 블록 종류: episode-summary \| character-graph \| season-summary \| clue-board \| timeline \| music-releases \| world-memo \| battle-record \| deduction-board \| ability-table. |
| `status` | TEXT | N | 뷰 상태: draft \| validated \| approved \| published \| hidden. |
| `signal_forward_bleed` | BOOLEAN | N | 경계 이후 내용이 새어 들어왔다는 위험 신호. 참이면 사람이 검역을 풀기 전까지 승인 대상이 아니다. |
| `signal_harness` | BOOLEAN | N | 품질 하네스가 재생성을 걸었거나 라운드 상한에 닿았다는 신호. |
| `signal_enriched_auto` | BOOLEAN | N | 자동 보강으로 채워진 내용이 섞여 있다는 신호. |
| `signal_name_auto` | BOOLEAN | N | 사람이 확인하지 않은 자동 산출 한국어 표기가 쓰였다는 신호. |
| `signal_masking_fallback` | BOOLEAN | N | 정밀 마스킹이 실패해 넓게 가리는 대체 경로로 떨어졌다는 신호. |
| `signal_isolation` | BOOLEAN | N | 이 뷰가 격리 처리됐다는 신호. 격리된 뷰는 게시 승격 대상에서 빠진다. |
| `payload_preview` | JSONB | N | 게시본 본문 그대로의 미리보기. 진단용 필드가 없는 스포일러 안전 형태라 화면에 그대로 렌더해도 된다. |
| `mask_token_count` | INTEGER | N | 게시본에 남은 마스킹 토큰 개수. 과하게 가려졌는지를 재는 실측값이다. |
| `masked_surfaces` | TEXT[] | N | 그 마스킹을 일으킨 표면(이름·용어) 목록. 두 게이트가 가린 것의 합집합이다. |
| `released_by` | TEXT | Y | 검역을 푼 어드민 이름. NULL이면 검역 해제 이력이 없다. |
| `released_at` | TIMESTAMPTZ | Y | 검역이 풀린 시각. NULL이면 해제된 적이 없다. |
| `quarantine_confirmed_by` | TEXT | Y | 검역을 풀지 않고 그대로 두기로 확인한 어드민 이름. 신호가 맞았다는 라벨을 모으는 통로다. |
| `quarantine_confirmed_at` | TIMESTAMPTZ | Y | 검역 유지를 확인한 시각. NULL이면 확인 기록이 없다. |
| `quality_decision` | TEXT | Y | 품질 하네스가 이 뷰 본문에 내린 판정: pass \| fail. NULL은 아직 채점되지 않았다는 뜻이다. |
| `quality_stop_reason` | TEXT | Y | 채점이 멈춘 사유: pass \| k_reached(재생성 라운드 상한) \| no_progress(더 나아지지 않음) \| judge_unavailable(심판 무판정 — 호출·파싱 전부 실패) \| unrepairable(수리 도구 없는 지적). 판정 열(`quality_decision`)의 NULL은 미채점 또는 무판정이다 — 무판정을 품질 불합격으로 읽지 않는다. |
| `quality_findings` | JSONB | Y | 판정 기준별 지적 목록. fail의 근거이며 참고 축이라 상태를 강등하지는 않는다. |
| `harness_reason_code` | TEXT | Y | 하네스 신호가 켜진 사유 코드(예: 재생성으로 고쳐짐, 라운드 상한 도달). NULL이면 이 판에 기록된 사유가 없다. |
| `harness_reason_detail` | JSONB | Y | 그 사유의 근거 — 시도한 라운드 수, 채택 여부, 지적 목록. |
| `forward_bleed_reason_code` | TEXT | Y | 경계 이후 내용 누출 신호가 켜진 사유 코드. NULL이면 이 판에 기록된 사유가 없다. |
| `forward_bleed_reason_detail` | JSONB | Y | 누출 근거 — 문제가 된 사실 조각별 회차·줄 앵커·인용 검증 결과. |
| `isolation_reason_code` | TEXT | Y | 격리 사유 코드(예: 스키마 거부, 용량 초과, 물질화 실패, 검역, 번역 실패). NULL이면 이 판에 기록된 사유가 없다. |
| `isolation_reason_detail` | JSONB | Y | 격리 근거 — 거부된 필드 경로나 초과 수치 같은 실측값. |
| `generated_trace_id` | TEXT | Y | 이 행을 만들어 낸 실행의 관측 좌표. 검수 화면에서 그 실행 기록으로 바로 건너뛴다. NULL은 관측 배선 이전 산출이다. |
| `payload_len` | INTEGER | N | 게시본 본문을 텍스트로 편 문자 수. 조회 시점에 계산하는 값이라 본문과 어긋날 수 없다. |
| `version` | INTEGER | N | 지금 나가고 있는 판 번호. 되돌리기 화면으로 넘어갈 때 이 값이 입구가 된다. |
| `admin_edited` | BOOLEAN | N | 지금 나가는 이 판이 사람이 직접 고친 판인가. 참이면 게시본의 어느 자리를 어드민이 값 교정으로 직접 덮었다는 뜻이고, 거짓이면 파이프라인 산출 그대로다. 위험 신호가 아니라 정체 표시라 검수 큐에서 빼지도, 일괄 승인 대상에서 제외하지도 않는다 — 검수자가 읽는 문장이 산출인지 사람이 쓴 값인지 구별할 축이다. |
| `forward_bleed_evidence_facts` | JSONB | Y | 누출 근거의 (미래 회차·줄)을 그 줄에서 파생된 저장 사실로 번역한 목록. 검수자는 줄 번호가 아니라 「미래의 어떤 사실이 앞질러 실렸나」를 읽는다. NULL이면 이 판에 누출 근거가 없다. |
| `source_quality_decision` | TEXT | Y | 원어(EN) 형제 활성 판의 하네스 판정: pass \| fail. 번역 행 전용이며 원어 행은 NULL — KO 승인이 EN을 동반 승인하는 구조라 원어 전용 지적을 KO 화면에서 함께 본다. |
| `source_quality_stop_reason` | TEXT | Y | 원어 형제 판의 채점 정지 사유. 원어 행은 NULL. |
| `source_quality_findings` | JSONB | Y | 원어 형제 판의 기준별 지적 목록. 원어 행은 NULL. |
| `advisory_score_reason_code` | TEXT | Y | 환각 자문 사유 코드(hallucination). **자문(비차단)** — 게시를 막지 않으므로 짝이 되는 signal_* 열이 의도적으로 없다. 차단 신호와 같은 무게로 읽지 않는다. NULL이면 이 판에 자문 기록이 없다. |
| `advisory_score_reason_detail` | JSONB | Y | 자문 근거 — 환각 판정이 선 delta 식별자 목록과, 심판이 무근거라 지목해 코드 검산을 통과한 delta 발췌 인용(deltas 배열의 delta_id·claims). 인용은 파이프라인 파생문이라 자막 원문이 실리지 않는다. |
| `rebuild_pending` | BOOLEAN | N | 다음 증분 잡에서 다시 만들어질 뷰인가. 「사실만 반영」 잡이 원천 사실을 바꿔 이 뷰의 조립 입력이 달라졌다는 기록(`v_view_rebuild_pending`)이 있으면 참, 없으면 거짓이다(NULL 없음). 신호도 차단도 아니라 승인 판정에 들지 않는다. |
| `rebuild_pending_at` | TIMESTAMPTZ | Y | 그 기록을 남긴 시각. `rebuild_pending`이 거짓이면 NULL이다. |

**JSONB·배열 컬럼에 담기는 것**

`payload_preview`:
```
{
  "view": { ... 블록별 본문 ... },          // 필수 — FE 계약 스키마가 검증하는 그 객체
  "filler_overlay": {                       // 선택 — 필러 배지 레인이 통과했을 때만 붙는다
    "view": { ... 같은 블록 스키마 ... }
  }
}
```
실측 예시:
```json
{"view": {"epNum": 1, "epTitle": "나는 루피! 해적왕이 될 남자다!", "summaryBase": [{"title": "나무통 속
에서의 만남", "description": "몽키 D. 루피는 습격당한 유람선에서 ..."}], "synopsisText": "..."}}   ← 절단
```
> 이름은 preview지만 절단본이 아니라 materialized_view.payload 전문이다(같은 행의 payload_len이 그 글자 수). 봉투·블록별 본문 키는 이 문서 끝의 payload_envelope_ko·payload_blocks 참조. 활성 판 (materialized_view_active)의 payload만 실린다.

`quality_findings`:
```
[
  {
    "criterion": 문자열,        // 채점 기준(층별 닫힌 어휘 — 예: summary_faithfulness)
    "target": 문자열,           // 지적 대상 지점(뷰 섹션·카드 논리 키 — 재생성 라운드 관통 비교 축)
    "reason": 문자열,           // 왜 문제인가(모델 산출 문면, 언어는 그 뷰의 lang을 따른다)
    "evidence_line": 정수|null, // 입력 안 줄 번호 앵커(없으면 null)
    "repair_note": 문자열       // 고치는 법(재생성 프롬프트 입력). 빈 문자열 가능
  }, ...
]
```
실측 예시:
```json
[{"reason": "요약 원문(summaryBase)에는 '고무 몸'이라는 정보만 있을 뿐, '악마의 열매'라는 설정은
언급되어 있지 않습니다.", "target": "악마의 열매", "criterion": "summary_faithfulness",
"repair_note": "'악마의 열매'라는 단어를 삭제하고 원문대로 ...", "evidence_line": 1}]   ← 절단
```
> quality_review.findings를 그대로 노출한다. 조인은 뷰의 프로즈 입력 해시(prose_input_hash)로 걸리며, 해시가 빈 행은 조인이 안 붙어 NULL이 온다 — 빈 배열([])과 NULL은 뜻이 다르다(전자는 채점했는데 지적 없음, 후자는 그 뷰에 붙은 채점 기록 자체가 없음). target이 "[???]"인 행이 실재하는데, 이는 마스킹된 문자열을 채점기가 지적 대상으로 집은 경우다.

`advisory_score_reason_detail`:
```
{
  "hallucination_delta_ids": [문자열],   // 환각 판정이 선 delta 식별자(정렬)
  "hallucination_count": 정수,
  "deltas": [                            // 식별자 + 검산 통과 인용 — 무엇이 무근거라는 것인지
    {"delta_id": 문자열, "claims": [문자열]}   // claims = delta 파생문 발췌(자막 원문 아님).
  ]                                      // 인용 영속 이전 채점분·구형 스냅샷 유래는 빈 배열이다.
}
```

`forward_bleed_evidence_facts`:
```
[
  {
    "future_ordinal": 정수, "line": 정수,  // 앞질러 인용된 미래 자막 사실의 좌표
    "source": "subtitle", "fact_type": 문자열,
    "content": 문자열,                     // 그 줄에서 파생된 저장 사실(자막 원문 아님)
    "delta_claim": 문자열                  // 심판이 무근거라 지목한 delta 발췌(구 행은 빈 문자열)
  }
]
```

`source_quality_findings`: 형태는 `quality_findings`와 같다 — 원어(EN) 형제 활성 판의 지적 목록(번역 행 전용, 원어 행은 NULL).

`harness_reason_detail`:
```
{
  "rounds_attempted": 정수,      // 실제로 돈 재수리 라운드 수(채택 여부와 무관)
  "repair_adopted": 불리언,      // 수리본이 게시본이 됐는가
  "view_stop_reason": 문자열,    // 뷰층 정지 사유(pass | k_reached | no_progress | judge_unavailable | unrepairable, 미실행이면 "")
  "delta_marker": 불리언,        // 신호의 출처가 delta층 하네스 마커인가
  "fragment_advisory": 불리언,   // 회차 요약 조각 수 권고 범위 밖인가
  "findings": [                  // 원문 없이 좌표만
    {"criterion": 문자열, "target": 문자열}, ...
  ]
}
```
실측 예시:
```json
{"findings": [], "delta_marker": false, "repair_adopted": false, "rounds_attempted": 1,
 "view_stop_reason": "no_progress", "fragment_advisory": false}
```
> 같은 행의 harness_reason_code가 이 상세를 한 낱말로 접은 값이다(repaired · k_reached · no_progress · delta_marker · fragment_advisory · inherited · judge_absent). 신호도 수리도 없으면 사유 행 자체가 없어 컬럼이 NULL이다. 사유 행은 뷰의 판 번호(version)로 조인되므로 되돌리기 후에도 지금 활성인 판의 사유만 보인다.

`forward_bleed_reason_detail`:
```
{
  "deltas": [                       // 앞질러 인용한 delta 목록(1건 이상이라야 행이 생긴다)
    {
      "delta_id": 문자열,           // delta 식별자(경계:회차:블록:...:본문해시 꼴)
      "episode_ordinal": 정수,      // 그 delta가 속한 통산 회차
      "evidence": [                 // 근거 앵커(원문 아님). 0건일 수 있다
        {"future_ordinal": 정수, "line": 정수}, ...
      ],
      "evidence_valid": 불리언      // 인용 검증 통과 여부
    }, ...
  ]
}
```
실측 예시:
```json
{"deltas": [{"delta_id": "21:1:world-memo:21:world-memo:one-piece:9c7e09c250618dc6f9a9d43f17c9ef3e9
9ff2cea8b6274bc2f6a9d7be5833dd5", "evidence": [{"line": 22, "future_ordinal": 3}],
"evidence_valid": true, "episode_ordinal": 1}]}
```
> forward_bleed_reason_code가 근거의 상태를 가른다: delta_evidence(인용 있음) · evidence_missing(검역 delta는 있는데 인용 0건) · evidence_unavailable(근거 판독 경로 미배선). 근거가 0건이어도 행은 남긴다 — 「근거 없이 게시가 막혔다」와 「아직 안 봤다」를 구분하기 위해서다.

`isolation_reason_detail`:
```
{
  "marker": 문자열,              // 격리 마커 원값(schema_reject | oversize_400kb | translation_fail)
  "contract_errors": [문자열],   // 게시본 레인의 FE 계약 위반 메시지 목록
  "errors": [문자열],            // 그 밖의 실패 메시지 목록
  "overlay_failed": 불리언       // 필러 배지 레인만 떨어졌는가
}
```
실측 예시:
```json
{"marker": "schema_reject", "contract_errors": ["view.summaryBase: required 누락"],
 "errors": [], "overlay_failed": false}
(로컬 검수 DB에 격리 사유 행 0건 — 코드 형식으로 구성한 예시다. 키·어휘는 실재대로다.)
```
> isolation_reason_code가 갈래를 가른다: schema_reject(게시본 레인이 FE 계약 불통과 — 미게시) · overlay_schema_reject(필러 배지 레인만 불통과, 본문은 유효) · oversize_400kb · translation_fail. 어드민이 할 일이 갈래마다 다르다 — 앞의 둘을 구분하려고 이 컬럼을 둔 것이다.

`masked_surfaces`:
```
TEXT[] — 표면 문자열의 배열
["<가려진 표면 표기>", ...]        // 그 마스킹을 일으킨 표면 목록(이름 게이트 ①·② 합집합)
빈 배열 = 마스킹 없음(NULL은 오지 않는다 — 컬럼이 NOT NULL DEFAULT '{}')
```
실측 예시:
```json
{"Roronoa Zoro"}
(활성 판 60행은 전부 빈 배열이라 원천 표 materialized_view에서 뜬 값이다. 뷰는 같은 컬럼을
그대로 싣는다.)
```
> 같은 행의 mask_token_count(게시본에 남은 [???] 개수)와 짝이다. 표면 표기는 마스킹 시점 언어 그대로라 en 표기가 ko 뷰 행에 실릴 수 있다 — 이름 정책이 원어 표면 기준이기 때문이다. 과차단이면 이 표면을 이름 노출 정책에서 교정하는 것이 정공법이다.

**payload 봉투와 블록별 본문**

```text
검수 큐의 payload_preview · 승격 큐의 payload · 판 목록의 payload는 셋 다
materialized_view.payload 한 컬럼을 무변환으로 내보낸 값이라 형식이 완전히 같다.

{
  "view": { ... 블록별 본문 ... },        // 필수. FE 계약 스키마가 검증하는 그 객체다
  "filler_overlay": {                     // 선택. 필러 배지 레인이 통과했을 때만 붙는다
    "view": { ... 같은 블록 스키마 ... }
  }
}

- 최상위 키는 이 둘뿐이다. 로컬 검수 DB의 303행은 전부 "view" 하나만 갖고 있다.
- 두 레인은 렌더 형태가 같아 같은 스키마로 검증한다(캐논 레인 = view, 필러 레인 = filler_overlay.view).
- 스키마는 선언되지 않은 필드를 거부한다(additionalProperties: false) — 진단·내부 필드가 프론트로
  새는 경로를 형태로 막는다. 그래서 view 안에는 생성 사유·출처 같은 진단 키가 구조적으로 없다.
- 400KB 상한은 레인별이 아니라 봉투 전체(view + filler_overlay 합산)로 잰다. 넘으면 격리된다.
- 배열 순서는 파이프라인이 정한다(항목이 나온 회차 오름차순, 삽입곡만 내림차순). 어드민·프론트는
  받은 순서 그대로 렌더하고 재정렬하지 않는다.
- 항목 수도 파이프라인이 정한다. 상한·압축 임계는 운영 설정이라 계약이 개수를 고정하지 않는다.
```

| 블록 | 본문 최상위 키 |
|---|---|
| `episode-summary` | `epNum` `epTitle` `synopsisText` `summaryBase`— 넷 다 필수. summaryBase는 {title, description} 항목의 배열이고 synopsisText는 한 덩이 문장이다. 회차 요약이라 회차 앵커 키(episodeAbsolute 등)를 따로 두지 않는다 — epNum이 그 자리다. |
| `character-graph` | `animeTitle` `seasonId` `episodeId` `episodeAbsolute` `imageMode` `characters` `relationType` `relationLine`— imageMode만 선택(image \| text, 없으면 텍스트 전용)이고 나머지 7종은 필수. characters 항목은 {name, alias, image, color, x, y, groupTag, description, subDescription, relations}이며 image는 완성 URL이 아니라 S3 객체 키다 — 도메인을 붙이는 주체는 서빙 계층이다. image가 없는 인물은 name 글자와 color로 대체 렌더한다. |
| `season-summary` | `season`— 키가 하나뿐이다. season 항목은 {seasonNum, summaryTitle, startEpNum, endEpNum, summaryDescription} — 시즌 구간을 묶어 설명하는 카드라 회차 앵커가 구간(start~end)으로 들어간다. |
| `clue-board` | `seasonId` `episodeId` `episodeAbsolute` `clue`— clue 항목은 {title, seasonNumber, episodeNumber, description}. 항목이 압축 임계 이상이면 압축 카드가 배열 자체를 대체하는데, 카드도 같은 항목 형태라 어드민·프론트가 구분해 그릴 필드는 없다. |
| `timeline` | `seasonId` `episodeId` `episodeAbsolute` `timeline`— timeline 항목은 {title, seasonNumber, episodeNumber, description}. 배열 순서가 회차 오름차순이며 압축 카드는 그 카드가 덮는 구간의 대표 회차(구간 내 최신 항목 좌표)를 싣는다. |
| `music-releases` | `seasonId` `episodeId` `episodeAbsolute` `music`— music 항목은 {title, type, youtubeLink, spotifyLink}. 이 블록만 배열이 첫 등장 회차 내림차순(최신 먼저)이다. 두 링크는 항상 채워진다 — 승인 링크가 없으면 결정적으로 만든 검색 URL이 들어가므로 링크 유무 분기가 필요 없다. |
| `world-memo` | `seasonId` `episodeId` `episodeAbsolute` `worldMemo`— worldMemo 항목은 {title, description}으로 가장 단순하다. 압축 대상 3블록 중 하나다(나머지는 clue-board·timeline). |
| `battle-record` | `note` `battle`— 둘 다 필수. battle 항목은 {startEp, endEp, title, titleSub, place, cause, sidesLabel, sides, result, aftermath}로 전투를 회차 구간(startEp~endEp)으로 잡는다. note는 블록 전체에 붙는 한 줄이다. |
| `deduction-board` | `scope` `meta` `columns`— columns만 필수. columns·meta 둘 다 {fact, evidence, inference, suspicion} 네 열로 고정이며 columns가 내용, meta가 그 열의 부가 정보다. scope는 이 판이 덮는 범위 문자열이다. |
| `ability-table` | `block` `rangeLabel` `caption` `rows`— rows만 필수. rows 항목은 {user, ability, description} 3열 고정이라 작품별 가변 열이 없다. description은 근거 있는 범위만 채우고 근거가 없으면 빈 문자열로 두되 행은 남긴다 — 비어 있는 것이 정상 상태다. |

**읽을 때 주의**
- 사유 4종(하네스·누출·격리·자문) 칸은 이 행의 판 번호와 같은 판에 기록된 사유만 채운다. 지난 판의 사유가 남아 있어도 NULL로 뜨며, 그 NULL은 「이 판에 대해 기록된 사유가 없다」는 사실이지 「사유가 사라졌다」가 아니다.
- 품질 판정 3칸은 참고 축이다. fail이어도 상태를 강등하지 않으며 게시 여부의 권위는 게이트와 격리 마커에 있다.
- payload_len은 문자 수이고 400KB 격리 판정은 바이트 축이다. 두 값을 같은 잣대로 비교하면 안 된다.
- **`rebuild_pending`은 「지금 본문이 낡을 예정」이라는 안내다.** 「사실만 반영」은 원천 사실·챗봇 데이터만 먼저 바꾸고 뷰는 그대로 둔다 — 이 뷰는 다음 증분 잡(반영 실행·새 회차 발주)에서 다시 만들어진다. 그동안 승인·게시는 막히지 않으며, 다시 만들 때 바뀐 것이 사람의 원천 사실 교정뿐이면 승인이 이어진다(그 사이 다른 변화가 끼면 기존 규칙대로 승인 대기로 돌아간다). 다시 만들어지는 순간 기록이 지워져 거짓으로 돌아온다.

**예시**

*보수 판정으로 draft에 남은 뷰(사유 동반)*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `boundary_n` | `3` |
| `lang` | `en` |
| `block_type` | `world-memo` |
| `status` | `draft` |
| `signal_forward_bleed` | `true` |
| `signal_harness` | `true` |
| `signal_enriched_auto` | `false` |
| `signal_name_auto` | `false` |
| `signal_masking_fallback` | `false` |
| `signal_isolation` | `false` |
| `payload_preview` | `{"view": "<객체: 키 seasonId, episodeId, worldMemo, episodeAbsolute>"}` |
| `mask_token_count` | `0` |
| `masked_surfaces` | `[]` |
| `released_by` | NULL |
| `released_at` | NULL |
| `quarantine_confirmed_by` | NULL |
| `quarantine_confirmed_at` | NULL |
| `quality_decision` | NULL |
| `quality_stop_reason` | NULL |
| `quality_findings` | NULL |
| `harness_reason_code` | `no_progress` |
| `harness_reason_detail` | `{"findings": [], "delta_marker": false, "repair_adopted": false, "rounds_attempted": 1, "view_stop_r…` |
| `forward_bleed_reason_code` | `delta_evidence` |
| `forward_bleed_reason_detail` | `{"deltas": ["<객체: 키 delta_id, evidence, evidence_valid, episode_ordinal>"]}` |
| `isolation_reason_code` | NULL |
| `isolation_reason_detail` | NULL |
| `generated_trace_id` | `run-750808ee-43b0-5535-844e-e9101cf6cdbe` |
| `payload_len` | `852` |
| `version` | `4` |
| `rebuild_pending` | `false` |
| `rebuild_pending_at` | NULL |

*승인 대기(validated) 뷰*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `boundary_n` | `1` |
| `lang` | `en` |
| `block_type` | `ability-table` |
| `status` | `validated` |
| `signal_forward_bleed` | `false` |
| `signal_harness` | `false` |
| `signal_enriched_auto` | `false` |
| `signal_name_auto` | `false` |
| `signal_masking_fallback` | `false` |
| `signal_isolation` | `false` |
| `payload_preview` | `{"view": "<객체: 키 rows>"}` |
| `mask_token_count` | `0` |
| `masked_surfaces` | `[]` |
| `released_by` | NULL |
| `released_at` | NULL |
| `quarantine_confirmed_by` | NULL |
| `quarantine_confirmed_at` | NULL |
| `quality_decision` | NULL |
| `quality_stop_reason` | NULL |
| `quality_findings` | NULL |
| `harness_reason_code` | NULL |
| `harness_reason_detail` | NULL |
| `forward_bleed_reason_code` | NULL |
| `forward_bleed_reason_detail` | NULL |
| `isolation_reason_code` | NULL |
| `isolation_reason_detail` | NULL |
| `generated_trace_id` | `run-750808ee-43b0-5535-844e-e9101cf6cdbe` |
| `payload_len` | `377` |
| `version` | `6` |
| `rebuild_pending` | `true` |
| `rebuild_pending_at` | `2026-10-20T15:09:46.551302+09:00` |

#### `v_promotion_queue` — 승격 워커가 집는 게시 대기 목록(approved·승계 재게시)

**등급: 작업(기계)**

**화면에서 (예상)** — 화면이 아니라 어드민 서버의 **승격 워커**가 폴링으로 소비한다(payload 무변환 복사 → 게시 → 게시 마킹). 화면에 이 목록을 그대로 보여 줄 필요는 없다 — 검수 화면의 approved 행이 곧 이 큐의 후보다.

승인이 끝난 뷰를 사용자 서비스 쪽 저장소로 실어 나르는 승격 워커가 읽는 작업 목록이다. 화면용 표면이 아니라 기계 소비 표면이라, 어드민 개발자 입장에서는 「지금 승인 눌러 둔 것 중 아직 나가지 않은 게 무엇인가」를 확인하는 자리다. 승격을 막는 조건(격리·억제·작품 철회·지나간 판)이 전부 이 뷰의 술어로 들어가 있어 소비자는 추가 판단 없이 행을 그대로 복사하면 된다.

- **행 단위**: 행 1개 = 승격 자격을 갖춘 뷰 하나의 활성 판 1건. 모수는 전체가 아니라 대기분만이다 — 상태가 approved이고, 격리 마커가 없고, 승인 시각이 찍혔고, 활성 판이며, 억제 중이 아니고, 작품이 철회되지 않은 것만 실린다.
- **정렬**: ORDER BY 없음. 소비 순서는 승격 워커가 정한다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 이 뷰가 속한 작품 식별자. |
| `boundary_n` | INTEGER | N | 스포일러 경계 회차. 이 회차까지 본 사람에게 안전한 누적 뷰라는 뜻이다. |
| `lang` | TEXT | N | 뷰 언어: en \| ko. |
| `block_type` | TEXT | N | 가이드 블록 종류: episode-summary \| character-graph \| season-summary \| clue-board \| timeline \| music-releases \| world-memo \| battle-record \| deduction-board \| ability-table. |
| `payload` | JSONB | N | 그대로 복사해 내보낼 게시 본문. 승격 시점에 더 거르거나 고치지 않는다. |
| `input_hash` | TEXT | N | 이 뷰를 만든 입력의 해시. 같은 내용을 두 번 실어도 한 번만 들어가게 하는 멱등 키 재료다. |
| `approved_at` | TIMESTAMPTZ | N | 승인 시각. 술어가 값이 있는 행만 싣기 때문에 이 칸은 늘 채워져 있다. |
| `is_succession` | BOOLEAN | N | 직전 경계 뷰를 이어받아 만든 판인지 여부. 참이면 새로 생성한 것이 아니라 승계로 채운 뷰다. |

**JSONB·배열 컬럼에 담기는 것**

- `payload` — 형식은 `v_review_queue.payload_preview`와 같다(게시 payload 봉투 — 3.2절 참조).

**읽을 때 주의**
- 활성 판만 실린다. 되돌리기로 물러난 판은 상태가 approved나 published로 남아 있어도 이 큐에 서지 않는다 — 그 술어가 빠지면 되돌리기가 다음 승격 한 바퀴로 무효화된다.
- 억제 중인 뷰는 자동으로 빠지고, 다시 들어오려면 어드민이 억제를 명시로 풀어야 한다. 철회된 작품의 뷰도 상태와 무관하게 전부 제외된다.
- payload는 사용자에게 그대로 닿는 바이트다. 이 큐에 선 시점에서 이미 게이팅을 통과했다는 전제이므로 소비 측에서 추가 가공을 넣으면 안 된다.

**예시**

*승인 직후 승격 대기 뷰*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `boundary_n` | `3` |
| `lang` | `ko` |
| `block_type` | `episode-summary` |
| `payload` | `{"view": {"epNum": 3, "epTitle": "모건 대 루피! 수수께끼의 미소녀는 누구?", "synopsisText": "…", "summaryBase": "…"}…` |
| `input_hash` | `9f2c41d7a06be3…` |
| `approved_at` | `2026-08-05T14:02:11+09:00` |
| `is_succession` | `false` |

#### `v_review_card_target` — 카드별 값 교정 지목

**등급: 작업**

**화면에서 (예상)** —
- /animes/$animeId/$tab 블록 뷰 · 프리뷰의 카드 클릭: 클릭한 카드가 값 교정의 대상으로 잡히고, 폼에 그 카드에서 고칠 수 있는 필드가 목록으로 뜬다.

값 교정 명령(`delta_correct`)은 대상 사실을 **접기 키**로 지목한다. 그런데 어드민이 화면에서 읽는 것은 뷰 한 장과 그 안의 카드들이고, 뷰 본문에는 접기 키가 없다 — 있을 수도 없다. 뷰 본문의 필드 어휘는 프론트 렌더 계약이 잠그고 있어서(선언되지 않은 필드가 있으면 그 뷰가 격리된다) 어드민 내부 식별자를 실을 자리가 없고, 실을 수 있다 해도 사용자 게시본까지 딸려 나간다. 그래서 이 표면이 본문 밖에서 그 대응을 낸다.

**화면은 경로를 직접 만들지 않는다.** 이 표면이 준 값을 값 교정 명령에 그대로 실어 되돌려 보낸다 — 근원 사실을 고칠 때는 `sources`에서 고른 원소의 `fold_key`·`fact_path`·`episode_ordinal`을, 카드를 지울 때는 `fold_key`를, 이 판의 게시본만 고칠 때는 `view_path`를 싣는다. 블록마다 카드 구조가 달라서, 화면이 그 구조를 알기 시작하면 블록 계약이 바뀔 때마다 화면을 다시 짜야 한다.

**카드 한 장이 사실 여럿일 수 있다.** 인물 서술·능력 설명·세계관 메모 같은 누적 카드는 같은 접기 키의 여러 회차 사실이 접힌 것이다(도입 회차 문단 + 뒤 회차 문단). `fold_key`·`fact_path`·`episode_ordinal`은 그중 최신 회차 하나만 가리키므로, 4화 문단이 틀린 카드를 이 값으로 고치면 9화 사실이 바뀐다. 그래서 근원 교정은 `sources`(그 카드가 지금 보여 주는 값을 낸 회차 사실 목록)에서 고칠 회차를 골라 그 원소의 값을 싣는다.

`view_path`와 `fact_path`가 **다른 값인 이유**도 여기 있다. 병합이 여러 사실의 배열을 이어 붙이므로 뷰의 세 번째 카드가 어떤 사실의 첫 항목일 수 있다 — 앞의 것은 화면이 렌더한 카드와 이 행을 짝짓는 축이고, 뒤의 것은 그 카드가 사실 payload 안에서 앉은 자리다. 어느 기전을 쓰느냐에 따라 실어 보내는 축이 갈린다.

- **행 단위**: 행 1개 = 검수 화면의 카드 한 장이다. 활성 판만 낸다(어드민이 보는 본문과 같은 판이어야 어긋나지 않는다).
- **정렬**: 뷰 정의에 ORDER BY가 없다. 호출부가 `view_path`로 짝지어 쓰므로 정렬이 필요 없다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 뷰 4튜플 — `v_review_queue`와 같은 키로 조인한다. |
| `boundary_n` | INTEGER | N | 〃 |
| `lang` | TEXT | N | 〃 (`en`·`ko`) |
| `block_type` | TEXT | N | 〃 (블록 10종 어휘) |
| `view_path` | TEXT | N | 게시본 payload의 뷰 본문(`view` 아래) 기준 그 카드의 위치 — 봉투 접두어는 붙지 않고(`battle.0`·`columns.evidence.2`), 빈 문자열이면 본문 최상위다. 화면이 렌더한 카드와 이 행을 짝짓는 축이다. |
| `fold_key` | TEXT | N | 값 교정이 요구하는 대상 사실 식별자. 그대로 명령에 싣는다. |
| `fact_path` | TEXT | N | 그 카드가 사실 안에서 앉은 자리. 그대로 명령에 싣는다. 빈 문자열이면 사실 최상위다. |
| `episode_ordinal` | INTEGER | Y | 그 사실이 사는 회차. **명령에 보내는 값이 아니라 화면 표기용**이다(아래 주의). |
| `editable_fields` | TEXT[] | N | 그 카드에서 실제로 고칠 수 있는 필드 이름. 폼의 선택지가 이 목록이다. |
| `sources` | JSONB | Y | 그 카드를 이룬 회차 사실 목록(회차 오름차순). 원소 = `{fold_key, episode_ordinal, fact_path, fields}` — `fields`는 그 사실의 값 중 **카드에 지금 보이는 필드만**(원어 값, `editable_fields`의 부분집합)이다. 근원 교정은 고른 원소의 `fold_key`·`fact_path`·`episode_ordinal`을 그대로 싣는다. NULL = 출처 미상(아래 주의). |

**읽을 때 주의**
- **`view_path`와 `fact_path`는 다르다.** 뷰는 여러 사실의 배열을 이어 붙인 결과라, 뷰의 세 번째 카드가 어떤 사실의 첫 항목일 수 있다. 앞은 화면과 짝짓는 축이고 뒤는 교정이 실제로 덮을 자리다.
- **회차는 `sources` 원소의 것만 보낸다.** 행 자체의 `episode_ordinal`은 최신 회차 하나라 화면 표기용이다. 원소를 고르면 그 원소의 회차를 보내야 그 회차 사실이 고쳐진다 — 회차 없이 보내면 파이프라인이 경계 이하 최신 회차를 고른다.
- **원소마다 `fold_key`가 따로 있다.** 같은 카드로 접힌 사실들이 저장 키가 다를 수 있다(표기별로 갈린 인물이 대표 하나로 묶인 경우). 행의 `fold_key`가 아니라 고른 원소의 것을 싣는다 — 행의 것을 쓰면 다른 저장 키 체인을 못 찾아 소화가 거부된다. 카드 삭제는 행의 `fold_key` 하나로 충분하다(삭제가 대표로 묶인 저장 키 전부에서 지운다).
- **보이지 않는 사실은 원소가 아니다.** 인물 서술은 도입 문단과 최근 문단만 남기는데, 잘려 나간 문단의 사실을 고쳐도 화면은 그대로라 원소에서 빠진다. 같은 이유로 이름 칸은 도입 회차 값이 이기므로 뒤 회차 원소의 `fields`에는 이름이 없을 수 있다.
- **같은 문장이 여러 원소에 똑같이 있을 수 있다.** 두 회차 사실이 같은 내용을 실어 한 카드가 된 경우다. 한쪽만 고치면 다른 쪽이 옛 문장을 계속 내므로 모두 고쳐야 화면이 바뀐다.
- **`sources`가 NULL이면 근원 교정을 닫는다.** 출처는 파이프라인이 원어 뷰를 새로 만들 때와 입력이 그대로라 건너뛸 때 둘 다 채운다 — 이 열이 생기기 전에 만든 뷰는 그 작품에 반영 잡(전체 구간)이 한 번 돈 뒤에 채워진다. 번역 뷰는 원어 뷰의 출처를 옮겨 받는다(번역 판이 그 원어 판에서 만들어졌거나 같은 원천일 때 — 번역 판은 원어 판의 카드 대응을 그대로 물려받고, 사실은 원어로만 저장된다). 출처는 **판에 묶여** 있어, 그 판이 활성일 때만 붙는다 — 되돌리기로 옛 판이 활성이 되었거나 원어가 다시 만들어지고 번역이 아직 따라오지 않은 동안에는 다음 잡까지 NULL이다. 활성 판의 카드 좌표(`view_path`·`fold_key`·`fact_path`·`episode_ordinal`)와 출처를 계산할 때의 좌표가 하나라도 달라도 붙지 않는다.
- **카드 하나가 사실 하나인 게 보장되는 블록은 인물 관계도와 삽입곡 둘뿐이다.** 나머지는 지금 데이터가 그렇게 보일 뿐 계약이 보장하지 않는다. 화면은 사실 하나가 카드 여럿을 실을 수 있다고 보고 만든다.
- **관계선은 별개 사실이 아니다.** 인물 카드 안에 중첩돼 있어 `fact_path`가 인물보다 한 단계 깊어진다.
- **행이 없는 카드가 있을 수 있다.** 프로즈 블록의 항목이 일정 수를 넘으면 압축 카드가 원문 항목을 대체하는데, 그 카드 한 장은 여러 사실을 요약한 문장이라 지목 대상이 아니다(대상 사실을 고쳐도 다시 압축하기 전까지 화면 글자가 그대로다). 그 블록은 블록 재생성으로 고친다.
- **`editable_fields`가 빈 카드가 있을 수 있다.** 그 카드의 필드가 전부 코드 소유인 경우다. 인물 표시명·능력 표의 사용자 이름·삽입곡 링크는 여기에 실리지 않는다 — 표시명은 글로서리 교정이, 링크는 곡 링크 명령이 맡는다.
- **미게시로 비운 뷰는 행이 0이다.** 번역 실패나 계약 결손으로 본문을 비운 행에는 가리킬 카드가 없다.

### 3.3 판·이력·억제·활동

#### `v_view_versions` — 뷰가 지나온 판 전체 + 본문

**등급: 작업**

**화면에서 (예상)** —
- /animes/$animeId/$tab 블록 뷰 · 인스펙터 「판 이력」과 좌측 과거 판 미리보기: 판 번호·활성 여부·상태·되돌림 이력을 세우고 선택한 판의 본문을 렌더해 판 선택·롤백 판단 재료로 쓴다.

되돌리기 화면의 원천이다. 뷰 하나(작품·경계 회차·언어·블록)가 지나온 판 전량을 판 번호·상태·게시 이력·본문까지 한 행에 실어, 어드민이 어느 판으로 돌아갈지를 번호가 아니라 내용 비교로 고르게 한다. 지금 나가는 판 표시와 되돌리기 자격 스탬프가 같은 행에 있어 화면이 활성 포인터를 따로 조회하지 않는다. 사람이 직접 고친 판도 여기서 갈린다 — 값 교정이 게시본을 덮으면 그 결과가 새 판으로 쌓이므로, 교정 전 산출과 교정본이 같은 목록에 나란히 서고 되돌리기가 곧 교정 철회가 된다.

- **행 단위**: 행 1개 = 뷰 4튜플(작품·경계 회차·언어·블록) 하나의 판 1개. 모수는 활성 포인터가 서 있는 뷰의 판 전량이다 — 대기·미확정만 추린 큐가 아니라 지난 판까지 전부 실린다.
- **정렬**: ORDER BY 없음. 정렬은 소비 쿼리가 지정한다(판 축의 자연 순서는 version 오름차순, 되돌리기 후보 정렬은 version_published_at 내림차순).

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 대상 작품 식별자. |
| `boundary_n` | INTEGER | N | 스포일러 경계 회차 — 이 회차까지 아는 사람에게 보여도 되는 누적 뷰라는 뜻이다. |
| `lang` | TEXT | N | 뷰 언어. 허용값은 en·ko 2종이다. |
| `block_type` | TEXT | N | 블록 종류(허용 10종): episode-summary·character-graph·season-summary·clue-board·timeline·music-releases·world-memo·battle-record·deduction-board·ability-table. |
| `version` | INTEGER | N | 그 뷰 안에서 1부터 오르는 판 번호. 배정 뒤에는 바뀌지 않는다. |
| `is_active` | BOOLEAN | N | 이 판이 지금 나가는 판인가(활성 포인터와 대조한 산출값). |
| `status` | TEXT | N | 이 판의 게시 생애 상태. 허용값은 draft·validated·approved·published·hidden 5종이다. |
| `input_hash` | TEXT | N | 이 판을 만든 입력의 해시. 같은 값의 두 판은 같은 입력에서 다시 만든 것이고 다른 값은 입력이 바뀐 것이다. |
| `generated_trace_id` | TEXT | Y | 이 판을 마지막으로 쓴 실행의 추적 식별자. 비어 있으면 추적 배선 이전에 만들어진 판이다. |
| `created_at` | TIMESTAMPTZ | Y | 이 판이 적재된 시각. 비어 있으면 판 축이 서기 전에 만들어져 시각을 모르는 판이다. |
| `approved_at` | TIMESTAMPTZ | Y | 어드민 승인 시각. 비어 있으면 아직 승인되지 않았다. |
| `published_at` | TIMESTAMPTZ | Y | 뷰 축 게시 이력 — 재생성 때 새 판으로 승계되는 값이다(이 뷰의 게시본이 실재하는가). |
| `version_published_at` | TIMESTAMPTZ | Y | 이 판 자체가 게시로 마킹된 최초 시각. 비어 있으면 한 번도 나간 적 없어 되돌리기 대상이 아니다. |
| `rolled_back_at` | TIMESTAMPTZ | Y | 이 판으로 되돌린 마지막 기록의 시각. 비어 있으면 이 판으로 되돌린 적이 없다. |
| `rolled_back_by` | TEXT | Y | 이 판으로 되돌린 사람의 어드민 이름(마지막 기록 기준). |
| `rollback_reason` | TEXT | Y | 그 되돌리기의 자유 서식 사유. 기계가 소화하지 않는 감사용 값이다. |
| `payload` | JSONB | N | 이 판의 본문 전문(스포일러-세이프 봉투). 되돌리기 판단의 내용 비교 재료다. |
| `admin_edited` | BOOLEAN | N | 이 판이 사람이 직접 고친 판인가. 참인 판은 값 교정이 게시본을 직접 덮어 만든 것이고, 거짓인 판은 파이프라인 산출이다. 판 목록에서 교정 전/후를 가르는 축이라 되돌릴 판을 고를 때 본문을 눈으로 대조하지 않아도 된다. 승계되지 않는 판 축 값이므로, 다음 산출이 얹히면 그 새 판에서는 거짓이다. |

**JSONB·배열 컬럼에 담기는 것**

- `payload` — 형식은 `v_review_queue.payload_preview`와 같다(게시 payload 봉투 — 3.2절 참조).

**읽을 때 주의**
- published_at과 version_published_at은 다른 축이다 — 앞은 재생성 때 새 판으로 승계되는 뷰 축 사실이고, 뒤는 승계되지 않는 판 축 사실이라 되돌리기 자격은 뒤에만 선다.
- 되돌리기 3열은 이 판으로 되돌린 마지막 1건만 싣는다. 되돌리기 전체 이력은 계약 표면 밖이다(파이프라인 쪽 감사 장부 소관 — 어드민 화면 요구가 생기면 계약에 표면을 추가할 일).
- payload가 판마다 본문 전문이라 목록 조회에서 전 판을 한 번에 끌면 응답이 급팽창한다 — 목록과 상세를 나눠 읽는 편이 안전하다.

**예시**

*판 1 — 밀려난 첫 산출*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `boundary_n` | `1` |
| `lang` | `ko` |
| `block_type` | `battle-record` |
| `version` | `1` |
| `is_active` | `false` |
| `status` | `draft` |
| `input_hash` | `950f8524f73c6d74bbc0d823438b0873a8f99c2b21eddb5a653a1553317c24d9` |
| `generated_trace_id` | `run-6da4733d-07e6-5dfe-ab4b-899d2a189089` |
| `created_at` | NULL |
| `approved_at` | NULL |
| `published_at` | NULL |
| `version_published_at` | NULL |
| `rolled_back_at` | NULL |
| `rolled_back_by` | NULL |
| `rollback_reason` | NULL |
| `payload` | `{}` |

*판 3 — 재생성 누적분*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `boundary_n` | `1` |
| `lang` | `ko` |
| `block_type` | `battle-record` |
| `version` | `3` |
| `is_active` | `false` |
| `status` | `draft` |
| `input_hash` | `d8fd67d693197e06dadd5c2c5c451647e52088617679b216bc950a093d66e633` |
| `generated_trace_id` | `run-45c367e9-c754-5b01-add7-d8f036fe749c` |
| `created_at` | `2026-08-05T00:37:41.124591+09:00` |
| `approved_at` | NULL |
| `published_at` | NULL |
| `version_published_at` | NULL |
| `rolled_back_at` | NULL |
| `rolled_back_by` | NULL |
| `rollback_reason` | NULL |
| `payload` | `{}` |

#### `v_view_transition` — 상태 전이 이력(자동 전이 포함)

**등급: 참고**

**화면에서 (예상)** — 활동 기록 탭에 명령 기록과 나란히 얹거나 별도 감사 화면에 두는 것이 적합하다 — 자동 전이(재물질화·승계·게이트 승격)까지 봐야 할 때 읽는 표면이고, 명령 기록만 보여 주는 화면이라면 붙이지 않아도 된다.

그 뷰에 실제로 일어난 상태 전이의 이력이다. 명령 기록(v_admin_activity)과 축이 다르다 — 그쪽은 사람이 적재한 명령의 생애를 내고, 이쪽은 그 명령이 대상 뷰에 실제로 무엇을 했는지와 명령 없는 파이프라인 자동 전이를 낸다. 조인이 하나도 없어 과거 행의 의미가 지금 활성 포인터에 따라 달라지지 않는다.

- **행 단위**: 행 1개 = 판 하나에 일어난 상태 전이 1건. 모수는 기록된 전이 전량이다 — 사람의 판정과 파이프라인 자동 전이가 같은 표면에 섞여 실리고, 대기·미확정만 추리지 않는다.
- **정렬**: ORDER BY 없음. 소비 쿼리가 지정하며, 순서 축은 occurred_at이 아니라 transition_id다(한 트랜잭션 안의 여러 전이는 시각이 전부 같다).

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `transition_id` | BIGINT | N | 전이 일련번호이자 순서 축(자동 증가). 시각이 같은 전이들의 선후를 이 값만이 말한다. |
| `anime_id` | BIGINT | N | 전이가 일어난 뷰의 작품 식별자. |
| `boundary_n` | INTEGER | N | 전이가 일어난 뷰의 스포일러 경계 회차. |
| `lang` | TEXT | N | 전이가 일어난 뷰의 언어. 허용값은 en·ko 2종이다. |
| `block_type` | TEXT | N | 전이가 일어난 뷰의 블록 종류(블록 어휘 10종). |
| `version` | INTEGER | N | 그 전이가 일어난 판 번호. 되돌리기 전후의 전이가 같은 줄에 섞이지 않게 하는 축이다. |
| `from_status` | TEXT | Y | 전 상태(draft·validated·approved·published·hidden). 비어 있으면 그 판의 첫 상태라 전 상태가 없다는 뜻이다. |
| `to_status` | TEXT | N | 도착 상태. 허용값은 draft·validated·approved·published·hidden 5종이다. |
| `actor` | TEXT | N | 전이를 일으킨 주체. pipeline이면 파이프라인 자동 전이이고 그 밖의 값은 어드민 이름이다. |
| `cause` | TEXT | N | 기계 판독 원인 코드(허용 12종): materialize·rematerialize·validate·succession·quarantine_release·approve·publish·hide·demote·rollback·select·unattributed. |
| `reason` | TEXT | Y | 자유 서식 사유. 기계가 소화하지 않는 감사 전용 값이다. |
| `occurred_at` | TIMESTAMPTZ | N | 전이가 일어난 시각. 한 트랜잭션에서 난 전이들은 이 값이 전부 같다. |

**읽을 때 주의**
- occurred_at만으로 정렬하면 한 트랜잭션 안에서 난 전이들의 선후가 뭉개진다 — transition_id를 함께 정렬 키로 써야 한다.
- 도착 상태만으로는 사건이 갈리지 않는다: 파이프라인 통과와 사람의 검역 해제가 같은 상태에 착지하고, 게시 마킹과 되돌리기도 같은 상태에 착지한다. 무슨 일이 있었는지는 cause가 답한다.
- 되돌리기와 판 선택은 어느 행의 상태도 바꾸지 않고도 행이 남는다(지금 나가는 판이 바뀐 사건이라서다). 반대로 원인 코드가 unattributed인 행은 오류가 아니라 원인을 신고하지 않은 경로가 남아 있다는 신호다.

**예시**

*재물질화 전이*

| 컬럼 | 값 |
|---|---|
| `transition_id` | `346` |
| `anime_id` | `21` |
| `boundary_n` | `3` |
| `lang` | `ko` |
| `block_type` | `deduction-board` |
| `version` | `4` |
| `from_status` | NULL |
| `to_status` | `draft` |
| `actor` | `pipeline` |
| `cause` | `rematerialize` |
| `reason` | NULL |
| `occurred_at` | `2026-08-05T13:58:53.455681+09:00` |

*clean 승격 전이*

| 컬럼 | 값 |
|---|---|
| `transition_id` | `347` |
| `anime_id` | `21` |
| `boundary_n` | `3` |
| `lang` | `ko` |
| `block_type` | `deduction-board` |
| `version` | `4` |
| `from_status` | `draft` |
| `to_status` | `validated` |
| `actor` | `pipeline` |
| `cause` | `validate` |
| `reason` | NULL |
| `occurred_at` | `2026-08-05T13:58:53.458182+09:00` |

#### `v_view_suppression` — 지금 내려져 있는 뷰 목록(억제 장부의 활성분)

**등급: 작업**

**화면에서 (예상)** — 검수 작업대(블록 뷰 탭)의 「내려진 뷰」 필터·배지, 또는 작품 개요의 내려짐 카드가 적합하다 — 지금 내려져 있는 목록과 「숨김 해제」 버튼(release_suppression)이 설 자리다.

지금 강제로 내려져 있는 뷰의 목록이다. 어드민 검수 화면이 「이 뷰가 왜 안 나가는가」를 답할 때와, 서빙 쪽 정리 패스가 내려야 할 대상을 셀 때 같은 이 표면을 읽는다. 파이프라인이 보는 억제와 어드민이 보는 억제가 갈리지 않도록 원본 표를 직접 재조합하지 말고 이 뷰를 쓴다.

- **행 단위**: 행 1개 = 지금 억제 중인 뷰 1건(작품·경계 회차·언어·블록 종류 네 값이 뷰당 최대 하나). 모수는 전체가 아니라 미해제분만이다 — 해제된 억제 이력은 실리지 않으므로 이력 조회는 원본 표를 봐야 한다.
- **정렬**: ORDER BY 없음. 정렬은 소비자가 정한다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 억제된 뷰가 속한 작품 식별자. |
| `boundary_n` | INTEGER | N | 억제된 뷰의 스포일러 경계 회차. |
| `lang` | TEXT | N | 억제된 뷰의 언어: en \| ko. |
| `block_type` | TEXT | N | 억제된 뷰의 블록 종류: episode-summary \| character-graph \| season-summary \| clue-board \| timeline \| music-releases \| world-memo \| battle-record \| deduction-board \| ability-table. |
| `suppressed_at` | TIMESTAMPTZ | N | 내림이 기록된 시각. |
| `suppressed_by` | TEXT | N | 내린 어드민 이름(감사용). 빈 값이 들어가지 않는다. |
| `suppress_reason` | TEXT | Y | 내린 이유를 사람이 적은 자유 서식 문장. 기계가 해석하지 않으며 NULL이면 사유를 적지 않았다. |

**읽을 때 주의**
- 이력표가 아니다. 억제를 풀면 그 행은 이 뷰에서 사라지므로 「과거에 내려진 적이 있는가」는 이 표면으로 답할 수 없다.
- 행이 있으면 그 뷰는 승인 상태여도 게시 승격 큐에 서지 않는다. 다시 나가게 하려면 어드민이 해제 명령을 명시로 내려야 한다.
- 억제 여부는 뷰의 상태 값과 별개 축이다. 억제된 뷰가 재물질화·재승인으로 draft·validated·approved까지 걸어 올라가도 억제는 그대로 남는다(다만 게시 마킹과 되돌리기는 억제를 명시로 막으므로, 억제 중인 뷰의 활성 판이 published가 되는 일은 없다).

**예시**

*내려 둔 전투 기록 뷰*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `boundary_n` | `2` |
| `lang` | `ko` |
| `block_type` | `battle-record` |
| `suppressed_at` | `2026-08-05T13:40:22+09:00` |
| `suppressed_by` | `김민우` |
| `suppress_reason` | `원작 미공개 전개 언급 의심 — 대조 확인까지 내림` |

#### `v_admin_activity` — 어드민 명령의 생애(적재→소화·취소)

**등급: 참고**

**화면에서 (예상)** —
- /animes/$animeId/$tab 작품 개요 · 미소화 검수 명령 카드: 아직 소화되지 않은 명령의 종류·대상·적재 시각을 세우고 반영 실행 버튼의 대상 건수를 만든다.
- /request 2단계 잡 실행 · 검수 명령 범위 선택 목록: 미소화 명령을 체크박스 목록으로 세워 이번 증분 잡이 소화할 범위를 고르게 한다.
- /animes/$animeId/$tab 활동 기록 · 명령 타임라인: 명령 기록을 시간 역순 타임라인으로 나열하고 명령 종류로 필터한다.

어드민이 적재한 명령 1건의 전 생애(적재·소화·취소)를 내는 활동 기록이다. 명령 취소 화면이 명령 번호를 얻는 유일한 표면이고, 한 행이 누가·언제·무엇을·무엇에서 무엇으로·왜를 완결한다(전 값은 prior, 후 값은 correction). 파이프라인 자동 전이는 축이 달라 여기 실리지 않는다 — 그쪽은 뷰 전이 이력 표면이 담당한다.

- **행 단위**: 행 1개 = 적재된 어드민 명령 1건. 모수는 명령 전량이다 — 미소화·소화 완료·취소분이 모두 실리므로 대기 큐가 아니다(대기분만 보려면 activity_state로 걸러야 한다).
- **정렬**: ORDER BY 없음. 소비 쿼리가 지정한다(활동 기록 화면의 자연 순서는 created_at 내림차순).

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `command_id` | UUID | N | 명령 식별자. 취소 계약이 대상을 가리킬 때 쓰는 값이다. |
| `anime_id` | BIGINT | N | 대상 작품 식별자(적재 시 대상 키에서 해소해 채운다). |
| `command_type` | TEXT | N | 명령 유형(허용 13종): block_regen·delta_correct·soft_hide·soft_hide_release·retranslate·glossary_correct·enrich_promote·enrich_reject·mapping_correct·song_link_confirm·song_link_reject·source_mapping_correct·subtitle_absence_confirm. |
| `target_key` | JSONB | N | 명령 대상 키. 담기는 키 구성이 명령 유형마다 다르다(뷰 4튜플·항목 식별자·매핑 좌표 등). |
| `correction` | JSONB | Y | 기계가 소화하는 후 값(교정값). 값 교정 유형(표기·매핑·수기 링크·델타 교정)에서만 실리고, 고칠 값이 없는 유형(재생성형 2종·내림·내림 해제·보강 채택/기각·링크 기각·부재 확정·링크 후보 승인)에서는 비어 있다. |
| `prior` | JSONB | Y | 적재 시점의 전 값 스냅샷(감사 전용). 고칠 대상 행이 실재하는 유형(표기 교정·자막/소스 매핑 교정·보강 후보 채택·기각·삽입곡 링크 명령)에서만 채워지고, 재생성형 2종·내림·내림 해제·자막 부재 확정·델타 교정에서는 비어 있다. |
| `instruction` | TEXT | Y | 재생성형 명령에 실은 수리 지침. 비어 있으면 미지정이고, 값이 설 수 있는 유형은 블록 재생성·재번역 2종뿐이다. |
| `reason` | TEXT | Y | 적재 사유(자유 서식). 기계가 소화하지 않는 감사 전용 값이다. |
| `actor_name` | TEXT | N | 이 명령을 적재한 사람의 어드민 이름. 빈 문자열은 스키마가 막는다. |
| `created_at` | TIMESTAMPTZ | N | 명령이 적재된 시각. |
| `fulfilled` | BOOLEAN | N | 파이프라인이 이 명령을 소화했는가. 소화 마킹은 후속 잡이 찍는다. |
| `fulfilled_at` | TIMESTAMPTZ | Y | 소화 마킹 시각. 비어 있으면 아직 소화되지 않았다. |
| `canceled_at` | TIMESTAMPTZ | Y | 취소 시각. 비어 있으면 취소되지 않은 명령이다. |
| `canceled_by` | TEXT | Y | 취소한 사람의 어드민 이름. 취소 시각과 항상 함께 서거나 함께 빈다. |
| `cancel_reason` | TEXT | Y | 취소 사유(자유 서식). 기계가 소화하지 않는 감사 전용 값이다. |
| `activity_state` | TEXT | N | 화면이 갈래를 값 하나로 읽게 접은 산출 상태. 허용값은 open·fulfilled·canceled 3종이며 취소가 우선한다. |
| `last_digest_failure` | TEXT | Y | 잡이 이 명령을 소화하다 거절한 마지막 사유 — 소화기 예외 이름(`CorrectionItemStale`·`CorrectionTargetUnresolved`·`CorrectionTargetAmbiguous`·`ItemRemovalBelowBound`·`FieldNotEditable` 등) 또는 소화기가 거짓을 돌려준 `digest_returned_false`. NULL이면 실패 기록이 없다(성공 소화 때 비운다). |
| `last_digest_failed_at` | TIMESTAMPTZ | Y | 그 거절이 기록된 시각. `last_digest_failure`와 함께 서거나 함께 빈다. |

**JSONB·배열 컬럼에 담기는 것**

`target_key`:
```
명령 유형(command_type)마다 형태가 다르다 — 어드민은 유형으로 갈라 읽는다.

block_regen · delta_correct · retranslate · soft_hide · soft_hide_release
  {"anime_id": 정수, "boundary_n": 정수, "lang": "en"|"ko", "block_type": 블록 10종 중 하나}
glossary_correct
  {"entity_id": 문자열, "lang": "en"|"ko"}                 // 예: "21:term:marines"
enrich_promote · enrich_reject
  {"candidate_id": UUID 문자열}
mapping_correct
  {"anime_id": 정수, "source": 문자열, "entry": 문자열, "file": 문자열}
source_mapping_correct
  {"anime_id": 정수, "source": 문자열, "source_key": 문자열}
subtitle_absence_confirm
  {"anime_id": 정수, "source": 문자열, "episode_ordinal": 정수}
song_link_reject
  {"link_id": UUID 문자열}
song_link_confirm
  {"link_id": UUID 문자열}                                  // 후보 승인
  또는 {"anime_id": 정수, "song_key": 문자열, "platform": "youtube"|"spotify"}   // 수기 신규
```
실측 예시:
```json
{"lang": "ko", "anime_id": 21, "block_type": "battle-record", "boundary_n": 1}
{"lang": "ko", "entity_id": "21:term:marines"}
```
> NOT NULL이다. 형태 검증은 적재 함수(contract.enqueue_review_command)가 유형별로 강제하므로 어드민이 읽을 때 결손을 방어할 필요가 없다 — 유형이 정해지면 키 집합도 정해진다. 명령 유형은 13종(block_regen · delta_correct · soft_hide · soft_hide_release · retranslate · glossary_correct · enrich_promote · enrich_reject · mapping_correct · song_link_confirm · song_link_reject · source_mapping_correct · subtitle_absence_confirm).

`correction`:
```
교정값 — 기계가 소화하는 유일한 칸이다. 유형별로 형태가 정해져 있고, 없는 유형은 NULL이다.

glossary_correct        {"display_ko": 문자열}                   // 필수
mapping_correct         {"ordinal": 정수}                        // 필수(붙일 통산 회차)
source_mapping_correct  {"ordinal": 정수}                        // 필수
song_link_confirm(수기) {"url": 문자열}                          // 필수
delta_correct           {view_path, corrected_fields}           // 이 뷰만 고치기(뷰 직접 교정)
                        {fold_key, corrected_fields,             // 원천 사실 고치기 — episode_ordinal·
                         episode_ordinal?, fact_path?,           //   fact_path·item_digest는 선택
                         item_digest?}                           //   (사실 목록은 셋 다 싣는다)
                        {fold_key, remove: true}                 // 대상 전체 삭제(카드 삭제)
                        {fold_key, remove: true, episode_ordinal}  // 회차 사실 삭제
                        {fold_key, remove: true, episode_ordinal,  // 항목 삭제
                         fact_path, item_digest}
                                                                 // 키 집합·검사는 4.2절 delta_correct
block_regen · soft_hide · soft_hide_release · retranslate ·
enrich_promote · enrich_reject · song_link_reject ·
subtitle_absence_confirm                                         // NULL 고정(값을 가지면 적재 거부)
song_link_confirm(후보 승인, {link_id})                          // NULL 고정
```
실측 예시:
```json
{"display_ko": "해군"}
{"fold_key": "21:character:zoro", "episode_ordinal": 3, "fact_path": "characters.0.relations.1", "item_digest": "9c1e…", "corrected_fields": {"lineTag": "Hostility"}}
NULL          ← block_regen · retranslate 등
```
> NULL과 빈 객체는 뜻이 다르다: NULL은 「이 유형은 교정값을 갖지 않는다」이고, 적재 함수가 유형별로 그 규칙을 강제한다(어긴 값은 INSERT 자체가 거부된다).

`prior`:
```
적재 시점의 현재값 스냅샷 — 감사 전용이다(소화하지 않는다). 유형별로 원천 표가 다르다.

glossary_correct        {"display_ko": 문자열|null, "match_stage": 문자열|null, "provenance": 문자열|null}
mapping_correct         {"episode_ordinal": 정수|null, "provenance": 문자열|null}
                        또는 {"episode_ordinal": null, "is_resolved": 불리언}   // 아직 아무 통산도 안 붙은 검수 대상
source_mapping_correct  {"episode_ordinal": 정수|null, "provenance": 문자열|null}
enrich_promote · enrich_reject
                        {"state": 문자열}                       // 후보 상태(pending_human 등)
song_link_confirm(후보 승인) · song_link_reject · song_link_confirm(수기 신규)
                        {"status": 문자열, "url": 문자열}
그 밖의 유형                                                     // NULL(스냅샷 대상이 없다)
```
실측 예시:
```json
{"display_ko": "해병대", "provenance": "llm-generated", "match_stage": "semantic"}
NULL          ← block_regen · retranslate 등
```
> 대상 행이 없으면 빈 객체가 아니라 NULL로 남긴다 — 「없었다」를 {}로 적으면 조회 실패와 구분되지 않기 때문이다. 어드민 활동 로그에서 「무엇을 무엇으로 바꿨나」를 correction과 나란히 놓고 읽는 자리다.

**읽을 때 주의**
- 소화 여부와 취소 여부는 서로 다른 축이라 열도 따로 서 있고, activity_state는 그 둘을 한 값으로 접은 산출값이다 — 취소가 먼저 판정된다.
- prior는 적재 시점의 사진 한 장이라 감사 전용이다. 소화는 언제나 correction만 읽으므로 화면이 prior를 소화 입력처럼 다루면 안 된다.
- 취소는 미소화 명령에만 걸린다 — 이미 소화된 명령을 물리는 일은 취소가 아니라 역방향 명령 재적재의 몫이다.
- **소화 실패 기록은 대기 상태를 바꾸지 않는다.** 소화가 거절된 명령은 `open`으로 남아 다음 잡에서 다시 시도되고, 원천 사실 명령이면 그 회차 이후 뷰의 승인을 계속 막는다. 같은 이유로 다시 실패할 명령(그사이 사실이 바뀌어 대상을 못 찾음 등)은 사람이 취소하거나 새 명령으로 대신해야 풀린다 — 어드민 사실 목록이 「소화 실패 — 취소 필요」로 드러내는 재료가 이 두 열이다. 다음 소화가 성공하면 두 열이 비워진다.
- **원천 사실 명령의 대기 수**는 `activity_state='open'` ∧ `command_type='delta_correct'` ∧ correction에 `fold_key`가 있는 행이다(소화 실패 기록이 있어도 든다) — 「사실만 반영」 잡이 소화하는 모수와 같다.

**예시**

*표기 교정 명령(전 값 스냅샷 동반)*

| 컬럼 | 값 |
|---|---|
| `command_id` | `abc0a5ed-60ec-48e8-aa94-c95c8dc6ee17` |
| `anime_id` | `21` |
| `command_type` | `glossary_correct` |
| `target_key` | `{"lang": "ko", "entity_id": "21:term:marines"}` |
| `correction` | `{"display_ko": "해군"}` |
| `prior` | `{"display_ko": "해병대", "provenance": "llm-generated", "match_stage": "semantic"}` |
| `instruction` | NULL |
| `reason` | `실검수 판정: 원피스 정본 표기는 해군 — 해병대는 오역` |
| `actor_name` | `김민우` |
| `created_at` | `2026-08-04T22:43:39.397517+09:00` |
| `fulfilled` | `true` |
| `fulfilled_at` | `2026-08-04T23:15:38.331919+09:00` |
| `canceled_at` | NULL |
| `canceled_by` | NULL |
| `cancel_reason` | NULL |
| `activity_state` | `fulfilled` |
| `last_digest_failure` | NULL |
| `last_digest_failed_at` | NULL |

*소화가 거절된 원천 사실 고치기(사실 목록에서 적재)*

| 컬럼 | 값 |
|---|---|
| `command_id` | `7d2f1c90-3b8e-4a61-b5d2-0e9a4c6f8b13` |
| `anime_id` | `21` |
| `command_type` | `delta_correct` |
| `target_key` | `{"lang": "en", "anime_id": 21, "block_type": "character-graph", "boundary_n": 3}` |
| `correction` | `{"fold_key": "21:character:zoro", "episode_ordinal": 3, "fact_path": "characters.0.relations.1", "item_digest": "9c1e…", "corrected_fields": {"lineTag": "Hostility"}}` |
| `prior` | NULL |
| `instruction` | NULL |
| `reason` | `[원천 사실 고치기 · 사실 목록] 3화 · 인물 관계도 · 대상 21:character:zoro(Roronoa Zoro) · 항목 characters.0.relations.1 · lineTag: Affinity → Hostility \| 사유: (없음)` |
| `actor_name` | `김민우` |
| `created_at` | `2026-10-20T14:51:02.118734+09:00` |
| `fulfilled` | `false` |
| `fulfilled_at` | NULL |
| `canceled_at` | NULL |
| `canceled_by` | NULL |
| `cancel_reason` | NULL |
| `activity_state` | `open` |
| `last_digest_failure` | `CorrectionItemStale` |
| `last_digest_failed_at` | `2026-10-20T15:09:41.207553+09:00` |

*수리 지침이 딸린 블록 재생성 명령*

| 컬럼 | 값 |
|---|---|
| `command_id` | `49fc0882-9fe6-4d67-89af-abd6d1a7d015` |
| `anime_id` | `21` |
| `command_type` | `block_regen` |
| `target_key` | `{"lang": "ko", "anime_id": 21, "block_type": "battle-record", "boundary_n": 1}` |
| `correction` | NULL |
| `prior` | NULL |
| `instruction` | `전투 기록 블록은 battle 유형 델타만 산출한다. 1화의 루피 대 알비다 교전을 전투 항목으로 재추출하라.` |
| `reason` | `1화 전투 델타 유형 위반 격리로 무진행 — 알비다전 복원` |
| `actor_name` | `김민우` |
| `created_at` | `2026-08-04T22:43:39.399665+09:00` |
| `fulfilled` | `true` |
| `fulfilled_at` | `2026-08-04T23:15:38.331919+09:00` |
| `canceled_at` | NULL |
| `canceled_by` | NULL |
| `cancel_reason` | NULL |
| `activity_state` | `fulfilled` |
| `last_digest_failure` | NULL |
| `last_digest_failed_at` | NULL |

### 3.4 글로서리·표기

#### `v_glossary` — KO 표기 등재 전체

**등급: 작업**

**화면에서 (예상)** —
- /animes/$animeId/$tab 글로서리 · 필터 줄과 등재 표: 인물·비인물 전 등재를 검색·필터로 좁혀 KO 표기를 확인하고 교정 명령을 적재한다.
- /animes/$animeId/$tab 활동 기록 · 대상 라벨 해석: 기록에 남은 엔티티 식별자를 사람이 읽는 표기로 풀어 주는 보조 자료로만 쓴다.

어드민의 「용어·표기」 화면이 읽는 표면으로, 한 작품의 한국어 표기 등재를 전부 보여 준다. 처리 대기 목록이 아니라 등재 전체이므로 검수가 필요 없는 행이 다수인 것이 정상이고, 사람이 볼 행인지는 needs_review 열이 답한다. 표기를 고치려면 현재 표기를 먼저 봐야 하므로 표기 교정·철회 판단의 출발점이 이 표면이다.

- **행 단위**: 행 1개 = 한 작품 안의 엔티티 하나에 대한 한국어 표기 등재 1건(유일성 축은 작품과 엔티티의 조합). 모수는 등재 전체다 — 인물·비인물, 정확 대조·수기 사전·자동 산출이 모두 실리고, 철회된 등재도 빠지지 않는다.
- **정렬**: 노출 빈도 내림차순(exposure_count DESC) 한 축. 자주 나오는 표기가 위로 오며 그것이 곧 교정 우선순위다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `entity_id` | TEXT | N | 작품 이름공간이 포함된 엔티티 식별자. 표기 교정·철회를 호출할 때 대상을 지목하는 키다. |
| `anime_id` | BIGINT | N | 이 등재가 속한 작품 식별자. |
| `surface_en` | TEXT | N | 원문에서 뽑힌 영어 원 표면. 한국어 표기가 무엇을 옮긴 것인지 대조하는 축이다. |
| `display_ko` | TEXT | Y | 확정된 한국어 표기. 비어 있으면 표기를 확보하지 못해 음차를 그대로 두는 상태이며 임의 값으로 채우지 않는다. |
| `is_person` | BOOLEAN | N | 인물 등재인지 비인물(용어) 등재인지. 이름 노출 정책과 가림 표면 산출이 이 값으로 갈린다. |
| `provenance` | TEXT | N | 표기의 유래(exact-match·llm-generated·manual). manual은 재생성이 덮어쓰지 못하도록 보호하는 표지다. |
| `match_stage` | TEXT | N | 표기를 얻은 단계(exact-key·fuzzy·llm-judge·transliteration·semantic·manual-dict). |
| `exposure_count` | INTEGER | N | 이 표면이 노출된 횟수. 정렬 키이자 교정 우선순위의 근거다. |
| `first_appearance_ordinal` | INTEGER | Y | 이 엔티티가 처음 등장한 통산 회차(활성 판만 계산). 비어 있으면 회차 기록에서 참조된 적이 없다는 뜻이다. |
| `canon_conflict` | TEXT | Y | 이 행의 표기가 다른 정본 표기와 어긋날 때 관측된 수렴본. 비어 있으면 등재끼리의 모순이 없다. |
| `needs_review` | BOOLEAN | N | 사람이 봐야 하는 행인지. 자동 산출 표기이거나 다른 정본과 어긋난 표기면 참이고, 거짓인 행은 참고 사실일 뿐 처리할 일이 아니다. |
| `is_withdrawn` | BOOLEAN | N | 「이 표면은 등재하지 말라」는 어드민 판정이 걸려 있는지. 표기 교정(= 재등재)이 스탬프를 지우면 자동으로 풀린다. |
| `withdrawn_at` | TIMESTAMPTZ | Y | 철회를 처음 찍은 시각. 다시 철회해도 최초 시각이 유지된다. |
| `withdrawn_by` | TEXT | Y | 철회한 어드민 이름. 철회 시각과 짝으로만 존재한다(둘 다 있거나 둘 다 없다). |
| `withdraw_reason` | TEXT | Y | 철회 사유의 자유 서식 메모. 기계가 소화하지 않는 감사 전용 값이다. |
| `superseded_display_ko` | TEXT[] | N | 표기 교정으로 밀려난 옛 표기 목록. 빈 배열이면 교정 이력이 없다. 현 표기는 이 목록에 들어 있지 않다(저장층 제약). |

**읽을 때 주의**
- 이름에 큐가 없는 이유가 그대로 모수의 정의다 — 여기 실린 행 수를 미처리 건수로 세면 안 된다. 처리 대상은 needs_review가 참인 갈래뿐이다.
- 철회된 등재도 이 표면에는 실린다. 파이프라인 소비(강제 주입·표기 교체·가림 표면·자막 연결)는 반대로 철회분을 건너뛰므로, 화면 모수와 소비 모수가 일부러 다르다.
- needs_review는 철회를 보지 않는다. 철회된 행도 유래가 자동 산출이면 참으로 뜨므로, 처리 대기 집계에서는 is_withdrawn을 함께 걸러야 한다.
- superseded_display_ko는 「이 표기가 왜 지금 이 값인가」를 되짚는 이력이다. 교정 명령이 소화될 때마다 직전 표기가 여기 쌓이므로, 표기 행 편집기가 이전 표기 목록을 이 열로 그린다.

**예시**

*철회된 서술구 등재*

| 컬럼 | 값 |
|---|---|
| `entity_id` | `21:character:iso:d9d27f5bd36d` |
| `anime_id` | `21` |
| `surface_en` | `a girl` |
| `display_ko` | `어 걸` |
| `is_person` | `true` |
| `provenance` | `llm-generated` |
| `match_stage` | `transliteration` |
| `exposure_count` | `3` |
| `first_appearance_ordinal` | `3` |
| `canon_conflict` | NULL |
| `needs_review` | `true` |
| `is_withdrawn` | `true` |
| `withdrawn_at` | `2026-08-05T11:58:39.559375+09:00` |
| `withdrawn_by` | `김민우` |
| `withdraw_reason` | `이름이 아닌 무명 지칭 서술구 — 일반 번역으로` |
| `superseded_display_ko` | `{}` |

*확정 인물 등재*

| 컬럼 | 값 |
|---|---|
| `entity_id` | `21:character:luffy` |
| `anime_id` | `21` |
| `surface_en` | `Luffy` |
| `display_ko` | `몽키 D. 루피` |
| `is_person` | `true` |
| `provenance` | `exact-match` |
| `match_stage` | `exact-key` |
| `exposure_count` | `31` |
| `first_appearance_ordinal` | `1` |
| `canon_conflict` | NULL |
| `needs_review` | `false` |
| `is_withdrawn` | `false` |
| `withdrawn_at` | NULL |
| `withdrawn_by` | NULL |
| `withdraw_reason` | NULL |
| `superseded_display_ko` | `{}` |

#### `v_glossary_manual_term` — 비인물 수기 사전 등재 현황

**등급: 작업**

**화면에서 (예상)** — 글로서리 탭의 하위 섹션(수기 사전)이 적합하다 — 현재 등재를 보여 주고 재등록(교정)·철회 버튼을 다는 자리다(교정 = 같은 표면 재등록이라 현재 값 조회가 선행 조건).

비인물 용어를 사람이 직접 등재한 수기 사전의 현황 화면이다. 교정이 곧 같은 표면 재등록이라, 지금 무슨 표기가 올라가 있는지를 이 표면에서 확인하지 않으면 어드민은 무엇을 덮어쓰는지 모른 채 값을 넣게 된다. 철회한 표면을 다시 올릴지 판단하는 자리도 여기다.

- **행 단위**: 행 1개 = 한 작품에 등재된 수기 용어 1건(유일성 축은 작품과 정규화 표면의 조합). 모수는 수기 사전 등재 전체다 — 철회된 등재도 빠지지 않는다.
- **정렬**: ORDER BY 없음. 정렬은 소비 쪽이 정한다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 이 등재가 속한 작품 식별자. |
| `surface_en` | TEXT | N | 등재할 때 입력한 원 표면 그대로의 값. 재등록을 호출할 때 넘기는 인자다. |
| `surface_key` | TEXT | N | 공백·구두점을 지우고 소문자로 맞춘 정규화 표면. 같은 키면 같은 행이라 새 행이 생기지 않는다. |
| `display_ko` | TEXT | N | 사람이 확정한 한국어 표기. 재수집이나 자동 산출이 덮어쓰지 않는다. |
| `actor_name` | TEXT | Y | 등재하거나 교정한 어드민 이름. 최신 등록자 한 명만 남는다. |
| `created_at` | TIMESTAMPTZ | N | 최초 등재 시각. 재등록으로 갱신되지 않는다. |
| `updated_at` | TIMESTAMPTZ | N | 마지막 등재·교정 시각. 같은 표면을 다시 올리면 이 값이 갱신된다. |
| `is_withdrawn` | BOOLEAN | N | 이 등재가 철회 상태인지. 재등재가 스탬프를 지우면 자동으로 풀린다. |
| `withdrawn_at` | TIMESTAMPTZ | Y | 철회를 찍은 시각. 재등재하면 비워진다. |
| `withdrawn_by` | TEXT | Y | 철회한 어드민 이름. 철회 시각과 짝으로만 존재한다. |
| `withdraw_reason` | TEXT | Y | 철회 사유의 자유 서식 메모. 기계가 소화하지 않는 감사 전용 값이다. |

**읽을 때 주의**
- 복원 표면이 따로 없다 — 같은 표면을 다시 등재하는 것이 곧 철회 해제이고, 그때 철회 스탬프 세 열이 함께 비워진다.
- 표기를 바꾸는 수단도 재등록 하나뿐이다. 같은 정규화 표면으로 올리면 새 행이 아니라 기존 행의 표기·등록자·시각이 갱신된다.
- 철회분도 실리므로 이 표면의 행 수는 파이프라인이 실제로 쓰는 유효 등재 수보다 많을 수 있다.

**예시**

*유효한 수기 등재*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `surface_en` | `Grand Line` |
| `surface_key` | `grandline` |
| `display_ko` | `위대한 항로` |
| `actor_name` | `김민우` |
| `created_at` | `2026-08-04T21:10:05+09:00` |
| `updated_at` | `2026-08-05T09:12:40+09:00` |
| `is_withdrawn` | `false` |
| `withdrawn_at` | NULL |
| `withdrawn_by` | NULL |
| `withdraw_reason` | NULL |

#### `v_canon_review_queue` — 현지화 정본 표기·문체 관측(비차단)

**등급: 참고**

**화면에서 (예상)** — 글로서리 탭 또는 검수 작업대의 참고 패널이 적합하다 — 정본 표기·문체 관측을 비차단 배지로 나열한다(게시 판정과 무관).

한국어 정본 표기와 문체에 대한 관측을 어드민에게 보여 주는 참고 화면이다. 치환하지 못한 표기, 정본이 아예 없는 등재, 존댓말 종결, 등재끼리의 모순이 어느 뷰에서 관측됐는지를 뷰 단위로 낸다. 게시를 막는 신호가 아니라 편집 품질 축이므로 게시 판정과는 무관하다.

- **행 단위**: 행 1개 = 정본 관측이 남아 있는 뷰 하나(작품·경계 회차·언어·블록 종류의 조합). 모수는 전체가 아니라 관측이 있는 뷰만이며, 정본대로 나간 뷰는 행 자체가 없다. 활성 판이 아닌 판이나 판 귀속이 불명한 사유도 행이 서지 않는다.
- **정렬**: 작품 → 경계 회차 → 블록 종류 → 언어 순 오름차순(anime_id, boundary_n, block_type, lang).

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 관측이 난 뷰가 속한 작품 식별자. |
| `boundary_n` | INTEGER | N | 그 뷰의 스포일러 경계 회차(그 회차까지 본 사람에게 보여 줄 누적 뷰라는 뜻). |
| `lang` | TEXT | N | 뷰의 언어(en·ko). |
| `block_type` | TEXT | N | 가이드 블록 종류 10종 — episode-summary·character-graph·season-summary·clue-board·timeline·music-releases·world-memo·battle-record·deduction-board·ability-table. |
| `status` | TEXT | N | 그 뷰의 게시 상태(draft·validated·approved·published·hidden). 같은 관측이라도 이미 나간 뷰가 더 급하다. |
| `canon_reason_code` | TEXT | N | 먼저 볼 축을 가리키는 사유 코드. 관측 전량을 대표하지는 않으므로 아래 목록들과 함께 읽어야 한다. |
| `canon_misses` | JSONB | N | 치환되지 못한 (등재 원어, 정본) 짝의 목록. 정본 자리가 비어 있으면 정본 표기 자체를 확보하지 못한 것이다. |
| `canon_ambiguous` | JSONB | N | 음차 골격이 겹쳐 치환 자격을 잃은 정본 표기 목록. |
| `canon_style_endings` | JSONB | N | 관측된 존댓말 종결 어미 조각 목록. 문장 원문이 아니라 어미 조각만 남긴다. |
| `canon_conflicts` | JSONB | N | (정본, 수렴본) 짝의 목록 — 등재끼리 어긋난 표기다. 고칠 자리는 이 화면이 아니라 등재 표면이다. |
| `canon_lines` | JSONB | N | 관측을 기록하던 시점에 만들어 둔 사람이 읽을 문장 목록. 화면마다 다시 조립하지 않도록 문면을 고정한다. |
| `observed_at` | TIMESTAMPTZ | N | 관측이 기록된 시각. 같은 문제가 언제부터 남아 있는지를 보는 축이다. |

**JSONB·배열 컬럼에 담기는 것**

`canon_misses`:
```
[
  {"surface_en": 문자열, "canon": 문자열}, ...
]
surface_en = 등재된 원어 표기, canon = 그 등재의 한국어 정본 표기.
canon이 빈 문자열이면 정본 자체가 없다는 뜻이다(정본 미확보).
```
실측 예시:
```json
[{"surface_en": "Roronoa Zoro", "canon": "롤로노아 조로"},
 {"surface_en": "Alvida", "canon": ""}]
```
> 원천은 사유 표의 detail 한 칸이고, 뷰가 그 안의 키 하나씩을 따로 컬럼으로 펼친다. 키가 없으면 빈 배열([])로 채우므로 이 5개 컬럼에는 NULL이 오지 않는다. 활성 판·정본 종류(canon) 사유 행만 실린다. 전량 비차단이다 — 표기 흔들림·문체는 게시를 막지 않는다. (로컬 검수 DB에 정본 사유 행 0건 — 예시는 코드 형식으로 구성했다. 키·어휘는 실재대로다.)  canon_reason_code가 canon_miss이면 정본이 있는데 번역본이 그 표기로 수렴하지 않은 것이고, canon_unresolved이면 등재는 있는데 정본이 없다.

`canon_ambiguous`:
```
[문자열, ...]   // 음차 골격이 겹쳐 치환 자격을 잃은 정본 표기들(복수 후보)
```
실측 예시:
```json
["조로", "죠로"]
```
> 원천은 사유 표의 detail 한 칸이고, 뷰가 그 안의 키 하나씩을 따로 컬럼으로 펼친다. 키가 없으면 빈 배열([])로 채우므로 이 5개 컬럼에는 NULL이 오지 않는다. 활성 판·정본 종류(canon) 사유 행만 실린다. 전량 비차단이다 — 표기 흔들림·문체는 게시를 막지 않는다. (로컬 검수 DB에 정본 사유 행 0건 — 예시는 코드 형식으로 구성했다. 키·어휘는 실재대로다.)  같은 소리로 읽히는 정본이 둘 이상이면 어느 쪽으로도 자동 치환하지 않는다.

`canon_style_endings`:
```
[문자열, ...]   // 관측된 존댓말 종결 어미 조각(문장 원문이 아니라 어미 조각만)
```
실측 예시:
```json
["습니다", "합니다"]
```
> 원천은 사유 표의 detail 한 칸이고, 뷰가 그 안의 키 하나씩을 따로 컬럼으로 펼친다. 키가 없으면 빈 배열([])로 채우므로 이 5개 컬럼에는 NULL이 오지 않는다. 활성 판·정본 종류(canon) 사유 행만 실린다. 전량 비차단이다 — 표기 흔들림·문체는 게시를 막지 않는다. (로컬 검수 DB에 정본 사유 행 0건 — 예시는 코드 형식으로 구성했다. 키·어휘는 실재대로다.)  사유 표에 프로즈 원문을 옮기지 않는다는 규율 때문에 어미 조각만 남긴다. 코드 선정에서 가장 뒤라, style_polite 코드는 다른 관측이 하나도 없을 때만 붙는다.

`canon_conflicts`:
```
[
  {"canon": 문자열, "converged": 문자열}, ...
]
canon = 정본 표기, converged = 파생 등재가 실제로 품고 있던 비정본 표기.
```
실측 예시:
```json
[{"canon": "해군", "converged": "해병대"}]
```
> 원천은 사유 표의 detail 한 칸이고, 뷰가 그 안의 키 하나씩을 따로 컬럼으로 펼친다. 키가 없으면 빈 배열([])로 채우므로 이 5개 컬럼에는 NULL이 오지 않는다. 활성 판·정본 종류(canon) 사유 행만 실린다. 전량 비차단이다 — 표기 흔들림·문체는 게시를 막지 않는다. (로컬 검수 DB에 정본 사유 행 0건 — 예시는 코드 형식으로 구성했다. 키·어휘는 실재대로다.)  등재 집합만 보고 나오는 값이라 같은 작품의 모든 뷰 행에서 같은 값이 반복된다.

`canon_lines`:
```
[문자열, ...]   // 사람이 읽을 한 줄 요약. 기록 시점에 한 번 만들어 박아 둔다
형식 3종:
  "미수렴 <원어 표기> → <정본>"
  "정본 미확보 <원어 표기>"
  "복수 후보 <정본>"
```
실측 예시:
```json
["미수렴 Roronoa Zoro → 롤로노아 조로", "정본 미확보 Alvida", "복수 후보 조로"]
```
> 원천은 사유 표의 detail 한 칸이고, 뷰가 그 안의 키 하나씩을 따로 컬럼으로 펼친다. 키가 없으면 빈 배열([])로 채우므로 이 5개 컬럼에는 NULL이 오지 않는다. 활성 판·정본 종류(canon) 사유 행만 실린다. 전량 비차단이다 — 표기 흔들림·문체는 게시를 막지 않는다. (로컬 검수 DB에 정본 사유 행 0건 — 예시는 코드 형식으로 구성했다. 키·어휘는 실재대로다.)  misses·ambiguous를 결정적으로 정렬해 만든 값이라 같은 관측은 항상 같은 문면으로 읽힌다. 어드민 화면은 이 줄을 그대로 쓰면 된다 — 화면마다 다시 조립하면 표면마다 문면이 갈린다.

**읽을 때 주의**
- 빈 배열과 행 없음은 다르다 — 목록 다섯 개는 값이 없으면 빈 배열로 채워지므로 절대 비지 않고, 관측이 아예 없는 뷰는 행 자체가 나오지 않는다.
- 사유 코드 하나로 접으면 안 된다. 코드는 먼저 볼 축만 가리키고 나머지 축의 관측은 각 목록에만 있다.
- 판이 어긋난 관측은 칸이 아니라 행이 통째로 빠진다. 지난 판에 적힌 사유가 지금 뷰의 사유인 것처럼 서지 않게 하려는 것이라, 화면이 비었다고 관측 기록이 없는 것은 아니다.

**예시**

*정본 미확보 관측이 남은 뷰*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `boundary_n` | `3` |
| `lang` | `ko` |
| `block_type` | `episode-summary` |
| `status` | `validated` |
| `canon_reason_code` | `canon_unresolved` |
| `canon_misses` | `[{"surface_en": "Shells Town", "canon": ""}]` |
| `canon_ambiguous` | `[]` |
| `canon_style_endings` | `[]` |
| `canon_conflicts` | `[]` |
| `canon_lines` | `["Shells Town — 정본 KO 표기 미확보(음차 유지 중)"]` |
| `observed_at` | `2026-08-05T11:20:31+09:00` |

### 3.5 작품 메타·등록

#### `v_anime_meta` — 작품 타이틀·회차명(en/ko)·유래

**등급: 작업**

**화면에서 (예상)** —
- /animes/$animeId/$tab 작품·회차 메타 · 작품 대표 카드와 회차 메타 표: 타이틀 3종과 KO 제목·회차명 en/ko를 유래와 함께 세우고 즉시 교정 입력을 받는다.
- /animes (탭 없음) · 작품 이름 표기: 실검수 스냅샷 모드에서 대표 행의 KO 제목을 작품 표시명으로 덮어써 목록·워크스페이스 제목에 쓴다.

작품 제목과 회차 제목의 확보 상태를 한 표면에서 보여 주는 어드민 메타 화면의 원천이다. 한국어 제목이 비어 있는 작품·회차를 골라 수기 교정(제목 교정 쓰기 계약)을 걸 대상을 정하는 데 쓰고, 교정 이력이 자동 수집분을 덮어썼는지도 provenance 컬럼으로 함께 판단한다. 한국어 제목 미확보 잔량 지표도 이 표면 위에서 집계한다.

- **행 단위**: 행 1개 = 작품 대표 행(episode_ordinal이 NULL) 또는 회차 행 1개다. 모수는 전체이며 대기·미확보분만 걸러 담지 않는다 — 작품 축과 회차 축의 작품 키 합집합에서 대표 행이 나오고, 회차 축에 적재된 모든 회차가 회차 행으로 나온다.
- **정렬**: 뷰 정의에 ORDER BY가 없다(UNION ALL 두 갈래 그대로). 호출부 접근자가 episode_ordinal NULLS FIRST로 정렬해 대표 행을 먼저 내고 회차는 통산 순으로 낸다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 작품 식별자(사용자 서비스 쪽 작품 기본키를 논리 참조한다). |
| `title_native` | TEXT | Y | 작품 원어 제목(일본어 원제). 로스터 진입점 후보에서는 제외되는 값이다. |
| `title_romaji` | TEXT | Y | 작품 로마자 제목. 로스터 진입점 후보 2순위로 쓰인다. |
| `title_english` | TEXT | Y | 작품 영어 제목. 로스터 진입점 후보 3순위로 쓰인다. |
| `title_ko` | TEXT | Y | 작품 한국어 제목. NULL이면 아직 확보되지 않았다는 뜻이고 로스터 진입점 후보 1순위다. |
| `title_ko_provenance` | TEXT | Y | 작품 한국어 제목의 출처(collected = 자동 수집, manual = 수기 교정). 수기 값은 재수집이 덮어쓰지 않는다. |
| `title_ko_missing` | BOOLEAN | N | 작품 한국어 제목 미확보 여부. 저장된 컬럼이 아니라 title_ko가 NULL인지를 그 자리에서 계산한 값이라 교정 즉시 해소된다. |
| `roster_resolution` | JSONB | Y | 어느 제목 후보로 어느 위키 문서를 찾아냈는지의 해소 기록(진단·재현용). |
| `episode_ordinal` | INTEGER | Y | 통산 회차 번호. NULL이면 회차 행이 아니라 작품 대표 행이라는 표시다. |
| `episode_title_en` | TEXT | Y | 회차의 영어 제목. 작품 대표 행에서는 항상 NULL이다. |
| `episode_title_en_provenance` | TEXT | Y | 회차 영어 제목의 출처(collected = 자동 수집, manual = 수기 교정). |
| `episode_title_ko` | TEXT | Y | 회차의 한국어 제목. NULL이면 미확보이며 수기 입력 대상이다. |
| `episode_title_ko_provenance` | TEXT | Y | 회차 한국어 제목의 출처(collected = 자동 수집, manual = 수기 교정). |

**JSONB·배열 컬럼에 담기는 것**

`roster_resolution`:
```
{
  "resolved": 불리언,             // 로스터 진입점을 찾았는가
  "candidate_field": 문자열|null, // 채택한 후보 축 — title_ko | title_romaji | title_english
  "entrypoint": 문자열|null,      // 채택한 후보 문자열(그 축의 실제 값)
  "document_title": 문자열|null,  // 해소된 한국어 위키 문서명
  "attempted": [문자열]           // 시도한 후보 축 목록(순서 = 시도 순 — KO→romaji→english)
}
NULL = 아직 해소를 시도하지 않았다
```
실측 예시:
```json
{"resolved": true, "attempted": ["title_ko"], "entrypoint": "원피스",
 "document_title": "원피스 (만화)", "candidate_field": "title_ko"}
```
> 진단·재현용 기록이다. resolved=false여도 attempted가 「어디까지 해봤나」를 말해 준다 — 후보가 아예 없었던 경우(attempted 빈 배열)와 세 축을 다 시도하고 실패한 경우가 구분된다. 작품 행에 붙는 값이라 회차 행(episode_ordinal이 있는 행)에도 같은 값이 반복해 실린다.

**읽을 때 주의**
- title_ko_missing은 회차 행에도 실리지만 그 값은 회차 제목이 아니라 작품 제목의 미확보 여부다. 한국어 제목 미확보 잔량을 셀 때 회차 행까지 세면 회차 수만큼 부풀므로 대표 행(episode_ordinal이 NULL)만 남기고 세야 한다.
- 회차 행은 작품 축을 바깥 조인으로 붙여 채우므로, 회차만 수집되고 작품 축이 아직 없는 작품에서는 작품 제목 계열 컬럼이 전부 NULL이면서 title_ko_missing만 참으로 나온다.
- 작품 대표 행은 작품 축과 회차 축의 작품 키 합집합에서 나온다 — 작품 축 행이 아직 없어도 대표 행 자체는 존재한다.

**예시**

*작품 대표 행*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `title_native` | `ONE PIECE` |
| `title_romaji` | `ONE PIECE` |
| `title_english` | `ONE PIECE` |
| `title_ko` | `원피스` |
| `title_ko_provenance` | `collected` |
| `title_ko_missing` | `false` |
| `roster_resolution` | `{"resolved": true, "attempted": ["title_ko"], "entrypoint": "원피스", "document_title": "원피스 (만화)", "ca…` |
| `episode_ordinal` | NULL |
| `episode_title_en` | NULL |
| `episode_title_en_provenance` | NULL |
| `episode_title_ko` | NULL |
| `episode_title_ko_provenance` | NULL |

*회차 행*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `title_native` | `ONE PIECE` |
| `title_romaji` | `ONE PIECE` |
| `title_english` | `ONE PIECE` |
| `title_ko` | `원피스` |
| `title_ko_provenance` | `collected` |
| `title_ko_missing` | `false` |
| `roster_resolution` | `{"resolved": true, "attempted": ["title_ko"], "entrypoint": "원피스", "document_title": "원피스 (만화)", "ca…` |
| `episode_ordinal` | `1` |
| `episode_title_en` | `I'm Luffy! The Man Who Will Become the Pirate King!` |
| `episode_title_en_provenance` | `collected` |
| `episode_title_ko` | `나는 루피! 해적왕이 될 남자다!` |
| `episode_title_ko_provenance` | `collected` |

#### `v_onboarding_registration` — 작품 등록 설정

**등급: 작업**

**화면에서 (예상)** —
- /animes/$animeId/$tab 작품 개요 · 등록 설정 카드: 위키 진입점·외부 식별자·요청 구간·소스 어댑터 상태를 이 작품이 어떻게 수집되는지의 근거로 보여 준다.
- /animes/$animeId/$tab (공통 머리) · 작품 히어로 소스 칩: 켜진 소스 어댑터와 미설정 소스를 칩으로 표시한다.
- /request 1단계 작품 설정 · 등록 폼 전 항목: 재등록 시 채워 넣을 항목(진입점·외부 식별자·회차 구간·소스 토글·블록 선택)의 형태를 그대로 폼으로 세운다.
- /animes (탭 없음) · 작품 행 요청 구간: 작품별 요청 회차 구간을 목록 줄에 붙인다.

작품 등록 설정의 현재 값과 등록자·철회 표시를 내는 표면이다. 등록이 전체 덮어쓰기 재등록이라 어드민 온보딩 폼은 이 표면 없이는 무엇을 프리필할지 모른 채 「이번에 안 넘긴 항목이 유지인가 초기화인가」를 사람 기억에 맡기게 된다. 철회 여부가 산출 컬럼으로 나와 화면이 스탬프를 직접 해석하지 않는다.

- **행 단위**: 행 1개 = 등록된 작품 1개. 모수는 등록 이력이 있는 작품 전량이다 — 철회는 행 삭제가 아니라 표시라서 철회된 작품도 그대로 실린다(유효분만 보려면 is_withdrawn을 걸러야 한다).
- **정렬**: ORDER BY 없음. 소비 쿼리가 지정한다(실제 소비는 anime_id 단건 조회가 기본이다).

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 등록 대상 작품 식별자이자 이 표의 유일 키. |
| `wiki_entrypoint` | TEXT | Y | 위키 진입점 호스트. 비어 있으면 필수 재료 결손이라 생성 잡이 명시 거부한다. |
| `block_selection` | TEXT[] | N | 생성할 블록 선택 집합(블록 어휘 10종의 부분집합). 빈 배열은 필수 재료 결손이다. |
| `source_toggles` | JSONB | Y | 수집 채널 정지 스위치. 키는 subs·anilist_image 2종이고 값은 참·거짓만 허용한다. |
| `anilist_media_ids` | JSONB | Y | 시즌별 외부 작품 식별자 목록. 원소는 시즌 번호와 미디어 식별자를 함께 담은 객체다. |
| `tmdb_series_id` | BIGINT | Y | 한국어 회차 제목 수집용 시리즈 식별자. 비어 있으면 그 제목을 수집하지 않는다. |
| `music_source` | TEXT | N | 삽입곡 목록의 원천 선언. 허용값은 none·wiki_catalog·manual·episode_infobox 4종이며 none이면 삽입곡 블록을 고를 수 없다. episode_infobox는 작품 음악 목록 문서 없이 회차 문서 인포박스에서 곡을 읽는 원천이다(선행 프로파일 설정 불요, 마이그레이션 0132). |
| `actor_name` | TEXT | Y | 이 설정을 마지막으로 쓴 사람의 어드민 이름(등록·재등록자). 비어 있으면 등록자 축이 서기 전의 기존 행이다. |
| `updated_at` | TIMESTAMPTZ | N | 설정이 마지막으로 쓰인 시각. 재등록마다 갱신된다. |
| `is_withdrawn` | BOOLEAN | N | 이 등록이 철회 상태인가(철회 시각 유무에서 나온 산출값). 재등록이 스탬프를 지우면 자동으로 풀린다. |
| `withdrawn_at` | TIMESTAMPTZ | Y | 철회 시각. 비어 있으면 등록이 유효하다는 뜻이다. |
| `withdrawn_by` | TEXT | Y | 철회한 사람의 어드민 이름. 철회 시각과 항상 함께 서거나 함께 빈다. |
| `withdraw_reason` | TEXT | Y | 철회 사유(자유 서식). 기계가 소화하지 않는 감사 전용 값이다. |

**JSONB·배열 컬럼에 담기는 것**

`block_selection`:
```
TEXT[] — 블록 10종 중 고른 것들
["episode-summary", "character-graph", "season-summary", "clue-board", "timeline",
 "music-releases", "world-memo", "battle-record", "deduction-board", "ability-table"]
빈 배열 = 필수 재료 결손(잡이 명시 거부한다)
```
실측 예시:
```json
{episode-summary,character-graph,season-summary,clue-board,timeline,music-releases,world-memo,
battle-record,deduction-board,ability-table}
```
> 생성 모수다 — 안 고른 블록은 delta도 뷰도 만들어지지 않는다(코드 분기가 아니라 집합 크기 차이). 10종 밖 값은 DB 제약이 막는다. 순서는 등록한 그대로 유지된다.

`source_toggles`:
```
{
  "subs": 불리언,         // 자막 수집 켜기/끄기
  "anilist_image": 불리언   // 캐릭터 이미지 수집 켜기/끄기
}
키 어휘는 이 둘로 닫혀 있고 값은 반드시 불리언이다(적재 함수가 어휘·타입을 검증한다).
누락 키 = 그 어댑터 기본값(끔)
```
실측 예시:
```json
{"subs": true, "anilist_image": false}
```
> 「끌 수 있는 것」만 어휘에 둔다. 잡 단위로 덮어쓰는 토글(pipeline_job.source_toggles)이 따로 있고, 이 컬럼은 작품 기본값이다.

`anilist_media_ids`:
```
[
  {"season": 정수, "media_id": 정수}, ...   // 시즌 번호 ↔ AniList 작품 id 대응(한 시즌에 id 여럿 가능 — 파트 분할)
]
NULL 허용(미등록). 배열이면 원소 1개 이상이고 두 키가 다 있어야 한다(DB 제약).
```
실측 예시:
```json
[{"season": 1, "media_id": 21}]
```
> 시즌마다 AniList 작품 id가 갈리는 장기 시리즈를 잇는 값이다. 빈 배열은 제약이 막으므로 「미등록」은 NULL 하나로만 표현된다.

**읽을 때 주의**
- 철회는 행 삭제가 아니라 표시다 — 모수에 철회분이 그대로 남으므로 목록 화면은 is_withdrawn을 명시로 걸러야 한다. 재등록은 등록 함수 재호출 하나로 복원된다.
- 필수 재료 결손이 표현 가능한 상태다: 위키 진입점이 비었거나 블록 선택이 빈 배열이면 저장은 돼 있어도 생성 잡이 거부한다 — 화면은 그 상태를 오류가 아니라 미완성 등록으로 그려야 한다.
- music_source는 소스 토글과 다른 축이다. 토글은 수집 채널을 끄는 스위치이고 이 값은 삽입곡 목록 원천이 실재한다는 등록 선언이다.

**예시**

*등록된 작품 설정*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `wiki_entrypoint` | `onepiece.fandom.com` |
| `block_selection` | `["episode-summary", "character-graph", "season-summary", "…(+7개)"]` |
| `source_toggles` | `{"subs": true, "anilist_image": false}` |
| `anilist_media_ids` | `["<객체: 키 season, media_id>"]` |
| `tmdb_series_id` | `37854` |
| `music_source` | `wiki_catalog` |
| `actor_name` | `김민우` |
| `updated_at` | `2026-08-04T17:12:00.333408+09:00` |
| `is_withdrawn` | `false` |
| `withdrawn_at` | NULL |
| `withdrawn_by` | NULL |
| `withdraw_reason` | NULL |

#### `v_anime_season_axis` — 시즌 구성(시즌별 회차 수·번호 구간)

**등급: 참고**

**화면에서 (예상)** —
- /animes/$animeId/$tab 개요 · 작품 규모 표기: 「몇 시즌까지 있고 각 시즌은 몇 화까지인가」를 한 줄로 세운다.
- /animes/$animeId/$tab 작품·회차 메타 · 회차 표의 시즌 구획: 시즌 경계와 통산 구간을 함께 보여 회차 번호가 시즌 로컬인지 통산인지 헷갈리지 않게 한다.

작품의 시즌 구성을 시즌 하나당 한 행으로 낸다. 회차 축은 회차 하나가 한 행이라 시즌을 세려면 어드민이 전 회차를 받아 스스로 접어야 했고, 그 산식이 화면마다 갈렸다.

**모수는 파이프라인이 실제로 처리한 회차다.** 수집 축에는 위키가 아는 회차가 전부 실린다 — 원피스 실측으로 22시즌 1173행이다. 그대로 내면 어드민이 보는 것은 「이 작품이 어디까지 만들어져 있나」가 아니라 「위키가 아는 전부」가 되고, 3화까지 돌린 작품이 1173화짜리로 보인다.

- **행 단위**: 행 1개 = 그 작품의 시즌 하나다. 처리된 회차가 없는 시즌은 행이 없다.
- **정렬**: 뷰 정의에 ORDER BY가 없다. 호출부가 시즌 오름차순(NULL은 마지막)으로 정렬해 쓴다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 작품 식별자. |
| `season` | INTEGER | Y | 시즌 번호. NULL이면 시즌 좌표를 얻지 못한 회차들의 묶음이다 — 빼지 않고 한 행으로 낸다(빼면 시즌 합이 회차 합과 어긋나는데 그 차이를 볼 자리가 없어진다). |
| `episode_count` | INTEGER | N | 그 시즌에서 처리된 회차 수. |
| `first_in_season_no` | INTEGER | Y | 시즌 내 번호 구간의 시작. 시즌 좌표 미확보 묶음에서는 NULL이다. |
| `last_in_season_no` | INTEGER | Y | 시즌 내 번호 구간의 끝. |
| `first_ordinal` | INTEGER | N | 통산 회차 구간의 시작(파이프라인이 쓰는 축). |
| `last_ordinal` | INTEGER | N | 통산 회차 구간의 끝. |
| `canon_count` | INTEGER | N | 그 시즌 처리분 중 본편 회차 수. |
| `filler_count` | INTEGER | N | 그 시즌 처리분 중 필러 회차 수. |
| `season_fallback_count` | INTEGER | N | 시즌 내 번호를 못 얻은 회차 수. 0이 아니면 그 시즌 표기는 통산 구간으로만 성립한다. |

**읽을 때 주의**
- 이 표면의 회차 수는 **처리량**이지 그 시즌의 실제 화수가 아니다. 3화까지 돌린 작품은 시즌 1이 3화로 보인다 — 작품의 전체 규모를 묻는 자리가 아니라 지금 이 작품이 어디까지 만들어져 있는지를 묻는 자리다.
- 시즌 번호는 위키 축이 준 값이다. 소스가 시즌을 나누지 않는 작품에서는 전부 시즌 1로 나오거나 NULL 묶음으로만 나온다.

**실측 예시** (원피스 1~3화 클린 실행)

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `season` | `1` |
| `episode_count` | `3` |
| `first_in_season_no` / `last_in_season_no` | `1` / `3` |
| `first_ordinal` / `last_ordinal` | `1` / `3` |
| `canon_count` / `filler_count` | `3` / `0` |
| `season_fallback_count` | `0` |

### 3.6 매핑·자막

#### `v_source_mapping` — 회차 제목 소스 매핑 상태 전체(붙은 것 + 검수 대상)

**등급: 작업**

**화면에서 (예상)** —
- /animes/$animeId/$tab 매핑 확정 · 「TMDB 회차 제목 매핑」 축: 소스 제목·방영일·원본 링크를 통산 회차 축과 대조해 미확정 행을 확정 명령으로 넘긴다.

회차 제목 소스(현재 TMDB)의 항목이 우리 회차 축에 제대로 붙었는지를 보여 주는 어드민 매핑 화면의 원천이다. 붙은 매핑과 아직 못 붙은 항목을 한 표면에 함께 실어, 「정상이라 볼 것이 없다」와 「아직 확인하지 않았다」가 화면에서 구분된다. 못 붙은 행에는 소스가 보여 준 제목·방영일 스냅샷이 함께 실려 어드민이 소스 사이트를 따로 열지 않고 회차를 지목할 수 있다.

- **행 단위**: 행 1개 = 자막이 아닌 소스의 (작품, 소스, 소스측 키) 매핑 항목 하나다. 모수는 전체 매핑 상태이며 대기분만 담는 큐가 아니다 — 해소분이 다수인 것이 정상이다. 다만 자막 소스(자막 원천)는 자기 표면이 전량을 싣기 때문에 여기서 제외된다.
- **정렬**: 뷰 정의에 ORDER BY가 없다. 호출부 접근자가 source, source_key 순으로 정렬해 읽는다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 작품 식별자. |
| `source` | TEXT | N | 회차 제목을 가져온 소스 어댑터 이름(현재 tmdb). 자막 소스는 이 표면의 모수에서 빠진다. |
| `source_key` | TEXT | N | 소스측 항목 식별자(TMDB는 시즌·번호를 이어 붙인 한 값). 확정 명령의 대상 키 성분이다. |
| `episode_ordinal` | INTEGER | Y | 이 소스 항목이 결합된 통산 회차. NULL이면 아직 어느 회차에도 붙지 않았다는 뜻이다. |
| `mapping_state` | TEXT | N | 매핑 갈래(auto_mapped = 회차에 붙었다, review_required = 아직 못 붙였다). 처리해야 할 일이라는 의미는 review_required에만 붙는다. |
| `correction_channel` | TEXT | Y | 누가 붙였는지(auto = 파서 자동, manual = 수기 교정). 아직 못 붙은 행은 아무도 붙이지 않았으므로 NULL이다. |
| `marker` | TEXT | Y | 매핑 실패 갈래 코드(해소되면 사라진다): tmdb_mapping_unresolved(후보 없음)·tmdb_mapping_air_date_ambiguous(같은 방영일 다중 후보)·tmdb_mapping_ordinal_taken(그 통산에 이미 결합됨). |
| `source_revision` | TEXT | Y | 이 항목을 가져온 소스 페이지의 리비전. 같은 키가 다시 수집됐는지 판별하는 축이다. |
| `source_title_en` | TEXT | Y | 소스가 보여 준 원어 제목 스냅샷. 회차 제목의 정본이 아니며 소스가 주지 않으면 NULL이다. |
| `source_title_ko` | TEXT | Y | 소스가 보여 준 한국어 제목 스냅샷. 회차 제목의 정본이 아니며 미확보면 NULL이다. |
| `source_air_date` | TEXT | Y | 소스가 보여 준 방영일 표기를 문자열 그대로 실은 값(연도만·빈 값도 그대로 들어온다). |
| `command_type` | TEXT | N | 이 행을 확정할 때 적재해야 하는 명령 유형으로 항상 source_mapping_correct 한 값이다(자막 축과 다른 유형). |

**읽을 때 주의**
- 이름에 큐가 없는 이유가 곧 계약이다 — 여기 실린 행 수를 미처리 건수로 세면 정상 매핑까지 경보가 된다. 미처리는 mapping_state가 review_required인 행만이다.
- 소스측 제목·방영일은 실패 당시 스냅샷이고 해소된 뒤에도 그대로 남는다 — 다만 회차 제목의 정본은 작품 메타 표면이라 이 값을 렌더에 쓰면 수기 교정이 반영되지 않는다.
- 자막 축 제외 조건은 「자막이 아닌 것 전부」로 되어 있어, 키가 한 값인 새 소스가 추가되면 자동으로 이 표면에 실린다.

**예시**

*확정으로 붙은 회차 제목*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `source` | `tmdb` |
| `source_key` | `s1e1` |
| `episode_ordinal` | `1` |
| `mapping_state` | `auto_mapped` |
| `correction_channel` | `manual` |
| `marker` | NULL |
| `source_revision` | `37854:2026-08-01` |
| `source_title_en` | `I'm Luffy! The Man Who's Gonna Be King of the Pirates!` |
| `source_title_ko` | `나는 루피! 해적왕이 될 사나이!` |
| `source_air_date` | `1999-10-20` |
| `command_type` | `source_mapping_correct` |

*아직 못 붙어 확정이 필요한 항목*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `source` | `tmdb` |
| `source_key` | `s1e4` |
| `episode_ordinal` | NULL |
| `mapping_state` | `review_required` |
| `correction_channel` | NULL |
| `marker` | `tmdb_mapping_unresolved` |
| `source_revision` | `37854:2026-08-01` |
| `source_title_en` | `Luffy's Past! Enter Red-Haired Shanks!` |
| `source_title_ko` | NULL |
| `source_air_date` | `1999-11-17` |
| `command_type` | `source_mapping_correct` |

#### `v_subtitle_mapping` — 자막 파일↔회차 매핑 상태 전체

**등급: 차단(미해소분)**

**화면에서 (예상)** —
- /animes/$animeId/$tab 매핑 확정 · 「자막 매핑」 축: 엔트리·파일·파서 후보를 세워 검수 필요 행의 통산 회차를 사람이 확정한다.
- /animes/$animeId/$tab (공통 머리) · 전역 차단 배너: 검수 필요 자막 매핑이 남아 있으면 회차축 차단 경고를 띄우고 매핑 탭으로 보낸다.

자막 파일이 어느 회차에 붙었는지를 보여 주는 어드민 자막 매핑 화면의 원천이다. 자동으로 붙은 매핑과 회차를 확정하지 못한 파일을 한 표면에 함께 실어, 자막이 전부 정상 매핑된 작품에서도 화면이 비지 않는다. 확정하지 못한 행에는 파서 추정 후보와 파일 내려받기 링크가 실려 어드민이 육안으로 확인한 뒤 회차를 지목할 수 있다.

- **행 단위**: 행 1개 = 자막 소스의 파일 하나(작품, 소스, 엔트리, 파일)다. 모수는 자막 매핑 상태 전체 — 붙은 매핑(자막 소스의 결합 완료 행)과 아직 미해소인 확정 대기 파일을 합친 것이며 대기분만 담는 큐가 아니다.
- **정렬**: 뷰 정의에 ORDER BY가 없다(UNION ALL 두 갈래 그대로). 호출부 접근자가 source, entry, file 순으로 정렬해 읽는다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 작품 식별자. |
| `source` | TEXT | N | 자막 소스 어댑터 이름(현재 `subs`). |
| `entry` | TEXT | N | 자막 소스의 엔트리(시즌 항목 단위 폴더 — 파트 분할 시즌은 한 시즌에 여럿). 확정 명령의 대상 키 성분이다. |
| `file` | TEXT | N | 자막 파일명. 엔트리와 함께 확정 명령의 대상 키를 이룬다. |
| `episode_ordinal` | INTEGER | Y | 이 자막 파일이 결합된 통산 회차. NULL이면 아직 회차를 확정하지 못했다는 뜻이다. |
| `mapping_state` | TEXT | N | 매핑 갈래(auto_mapped = 회차에 붙었다, review_required = 아직 못 붙였다). 처리해야 할 일이라는 의미는 review_required에만 붙는다. |
| `correction_channel` | TEXT | Y | 누가 붙였는지(auto = 파서 자동, manual = 수기 교정). 확정 대기 행은 아무도 붙이지 않았으므로 NULL이다. |
| `parser_candidates` | JSONB | Y | 파서가 추정한 회차 후보 목록(어드민 선택 보조). 이미 붙은 행은 추정이 필요 없어 NULL이다. |
| `entry_url` | TEXT | Y | 그 엔트리(시즌 항목 단위 폴더)로 들어가는 링크. 엔트리 대응이 아직 저장되지 않았으면 NULL이다. |
| `file_url` | TEXT | Y | 자막 파일 내려받기 링크(육안 확인용). 이미 붙은 행에는 저장되지 않아 NULL이다. |
| `command_type` | TEXT | N | 이 행을 확정할 때 적재해야 하는 명령 유형으로 항상 mapping_correct 한 값이다(소스 매핑 축과 다른 유형). |

**JSONB·배열 컬럼에 담기는 것**

`parser_candidates`:
```
[정수, ...]   // 파일명 파서가 뽑은 통산 회차 후보 목록(검수자의 선택 보조)
빈 배열 = 파서가 아무 후보도 못 뽑았다
NULL = 이미 붙은 매핑 행(추정할 것이 남지 않았다)
```
실측 예시:
```json
[12, 13]
(로컬 검수 DB에 미해소 매핑 이슈 0건 — 원천 표도 비어 있어 코드 형식으로 구성한 예시다.
컬럼 타입은 JSONB이고 원소는 정수다.)
```
> mapping_state='review_required' 행에만 값이 있다. auto_mapped 행은 뷰가 NULL을 상수로 채워 두 갈래를 같은 컬럼 자리에서 구분한다 — 빈 배열(추정 실패)과 NULL(추정 불요)은 뜻이 다르다. 어드민이 후보 하나를 고르면 mapping_correct 명령의 correction {"ordinal": n}이 된다.

**읽을 때 주의**
- 이 표면에는 소스측 키를 한 값으로 담은 컬럼이 없다. 소비 화면이 두 매핑 표면을 가를 때 그 컬럼의 유무를 판별에 쓰기 때문이고, 자막 축의 식별은 엔트리와 파일 두 값이다.
- 붙은 매핑 갈래의 엔트리·파일은 저장된 한 개 키를 제어문자로 되가른 값이라, 자막 소스에만 적용되는 분해 규칙이다.
- 재확정도 같은 명령 유형을 쓴다 — 이미 붙은 행을 고칠 때 다른 유형을 적재하면 적재만 성공하고 반영은 일어나지 않는다.

**예시**

*자동 매핑된 자막 파일*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `source` | `subs` |
| `entry` | `ONE PIECE` |
| `file` | `ワンピース.S01E001.第1話.ja-jp[sdh].srt` |
| `episode_ordinal` | `1` |
| `mapping_state` | `auto_mapped` |
| `correction_channel` | `auto` |
| `parser_candidates` | NULL |
| `entry_url` | `https://subs.example/entry/1001` |
| `file_url` | NULL |
| `command_type` | `mapping_correct` |

#### `v_subtitle_absence_queue` — 자막 부재 의심 회차

**등급: 차단(미확정분)**

**화면에서 (예상)** — 매핑 확정 탭의 자막 축 하위 섹션이 적합하다 — 회차별 부재 후보와 「부재 확정」 버튼(subtitle_absence_confirm)이 설 자리다.

「이 회차엔 자막이 정말 없다」를 어드민이 확인해 주기를 기다리는 목록이다. 확인이 떨어지기 전까지 그 회차는 자막 없이 위키 산문만으로 생성하는 경로로 넘어가지 못하므로, 잡이 멈춰 있는 이유를 짚는 화면이기도 하다. 확인하러 열어야 할 소스 엔트리와 그 링크를 함께 실어 어드민이 소스를 직접 찾지 않아도 된다.

- **행 단위**: 행 1개 = 자막 부재가 의심되는 (작품, 소스, 회차) 하나다. 모수는 전체가 아니라 미확정분만이다 — 어드민이 부재를 확정한 항목은 이 표면에서 빠진다.
- **정렬**: 뷰 자체가 작품, 소스, 통산 회차 순으로 정렬한다. 호출부 접근자도 같은 축(소스, 통산 회차)으로 다시 정렬해 읽는다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 작품 식별자. |
| `source` | TEXT | N | 자막 소스 어댑터 이름(현재 `subs`). |
| `episode_ordinal` | INTEGER | N | 자막이 없는 것으로 의심되는 통산 회차 번호. |
| `candidate_count` | INTEGER | N | 그 회차를 자기 회차라고 주장하는 미확정 자막 파일 수. 0보다 크면 자막 매핑 표면의 확정 대기 행을 먼저 보라는 신호다. |
| `marker` | TEXT | N | 부재로 판단한 사유 표시(진단용 요약이며 자막 원문은 담지 않는다). 사유가 없으면 빈 문자열이다. |
| `is_confirmed` | BOOLEAN | N | 부재 확정 여부. 이 표면은 미확정분만 담으므로 항상 거짓이며, 다른 큐와 행 형태를 맞추려고 싣는다. |
| `source_entry` | TEXT | N | 그 회차를 확인하려면 열어야 할 소스 엔트리(시즌 항목 단위 폴더). 빈 문자열이면 열 곳을 특정하지 못했다는 뜻이다. |
| `source_entry_url` | TEXT | N | 그 엔트리로 들어가는 링크. 빈 문자열이면 대응이 아직 저장되지 않았거나 엔트리를 특정하지 못했다는 뜻이다. |

**읽을 때 주의**
- 엔트리와 링크가 비어 있는 것은 정상 상태다 — 엉뚱한 엔트리로 보내느니 비운다는 규율이고, 링크가 없어도 확인 대기 행 자체는 목록에서 사라지지 않는다.
- 이 표면은 자막 매핑 표면과 묻는 것이 다르다. 저쪽은 파일 단위로 「이 파일이 몇 화인가」를, 이쪽은 회차 단위로 「이 회차엔 정말 파일이 없는가」를 묻고 확인 결과가 서로 다른 명령으로 간다.
- is_confirmed는 항상 거짓이므로 화면에서 필터 축으로 쓸 값이 아니다.

**예시**

*부재 확정을 기다리는 회차*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `source` | `subs` |
| `episode_ordinal` | `5` |
| `candidate_count` | `0` |
| `marker` | `배정 자막 0건·후보 파일 없음 — 소스 확인 후 부재 확정` |
| `is_confirmed` | `false` |
| `source_entry` | `One Piece (Season 1)` |
| `source_entry_url` | `https://subs.example/entry/1234` |

#### `v_subtitle_derive_signal` — 무자막 폴백·산출량 참고 신호·격리 회차(비차단)

**등급: 참고**

**화면에서 (예상)** — 매핑 확정 탭 또는 작품 개요의 회차 품질 배지가 적합하다 — 무자막 폴백·산출량 참고 신호(비차단)를 회차 옆에 단다.

자막에서 사실을 뽑는 단계의 결과 중 어드민이 눈으로 봐 둘 필요가 있는 회차만 모아 보여 주는 표면이다. 자막 없이 위키 산문만으로 만든 회차인지, 실행이 실패해 격리된 회차인지, 자막 분량에 비해 뽑아낸 사실이 적어 참고 배지가 붙은 회차인지를 한 화면에서 가른다. 게시를 막는 판정이 아니므로 차단 목록이 아니라 모델·프롬프트 교체 후 회귀를 살피는 관측 화면으로 쓴다.

- **행 단위**: 행 1개 = 작품의 회차 1개(작품 번호 + 통산 회차). 모수는 전체 회차가 아니라 무자막 생성·격리·산출량 참고 신호 중 하나 이상이 붙은 회차만이며, 정상 회차와 버퍼 회차는 아예 실리지 않는다.
- **정렬**: 작품 번호 오름차순, 그 안에서 통산 회차 오름차순.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 이 회차가 속한 작품의 식별 번호. |
| `episode_ordinal` | INTEGER | N | 시즌 구분 없이 통으로 센 회차 번호(파이프라인이 찍는 회차 좌표). |
| `status` | TEXT | N | 자막 파생 결과 상태. 허용값은 ok(정상), fallback(무자막 위키 산문 생성), isolated(실행 실패 격리) 세 가지다. |
| `is_fallback` | BOOLEAN | N | 참이면 자막 부재를 확정한 뒤 위키 산문만으로 만든 회차라는 뜻이다. |
| `isolated` | BOOLEAN | N | 참이면 자막 파생이 전부 실패해 격리된 회차이며 재실행 대상이다. |
| `recall_signal` | BOOLEAN | N | 참이면 자막 분량 대비 뽑아낸 사실이 기준보다 적다는 참고 배지가 붙은 회차다(게시에는 영향 없음). |
| `recall_ratio` | DOUBLE PRECISION | Y | 뽑아낸 사실 수를 대사 줄 수로 나눈 실측 비율. 아직 계산되지 않은 회차는 비어 있다. |
| `recall_signal_ratio` | DOUBLE PRECISION | Y | 그 회차를 판정할 때 적용한 기준 비율. 기준을 바꾼 전후를 대조하려고 남기는 감사용 값이다. |
| `dialogue_line_count` | INTEGER | N | 그 회차 자막의 대사 줄 수. 비율의 분모이자 총집편처럼 짧은 회차인지 가리는 재료다. |
| `fact_count` | INTEGER | N | 그 회차 자막에서 확보한 사실의 개수(비율의 분자). |
| `track` | TEXT | Y | 실제로 쓴 자막 트랙 종류. 허용값은 sdh, cc, plain이며 자막 없이 만든 회차는 비어 있다. |
| `marker` | TEXT | N | 이 상태가 왜 붙었는지 남긴 진단 문구(자막 원문은 담기지 않는다). 사유가 없으면 빈 문자열이다. |

**읽을 때 주의**
- 전 회차 상태표가 아니다. 정상 회차는 조회되지 않으므로 이 표면의 행 수를 작품의 회차 수로 읽으면 안 된다.
- 버퍼 회차는 신호가 붙어도 빠진다. 생성 대상이 아니라 검역 증거 공급용이라 자막 확보 실패가 정상 범위이기 때문이다.
- 산출량 신호는 차단 판정이 아니다. 배지가 붙은 회차도 이미 게시 가능한 상태이며, 인용 검증을 통과한 사실은 그대로 쓰인다.

**예시**

*산출량 참고 신호가 붙은 회차*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `episode_ordinal` | `2` |
| `status` | `ok` |
| `is_fallback` | `false` |
| `isolated` | `false` |
| `recall_signal` | `true` |
| `recall_ratio` | `0` |
| `recall_signal_ratio` | `0.02` |
| `dialogue_line_count` | `551` |
| `fact_count` | `0` |
| `track` | `sdh` |
| `marker` | `모델이 이 회차 자막에서 충분한 사실을 못 뽑았을 가능성` |

### 3.7 곡

#### `v_song_review_queue` — 곡 목록 + 카탈로그 미해석 줄

**등급: 작업**

**화면에서 (예상)** — 삽입곡 링크 탭을 「곡 검수」 탭으로 넓히는 것이 적합하다 — 곡 목록·미해석 줄을 한 화면에 싣고 수기 등재(register_song)를 붙인다.

한 작품의 곡 목록과, 수집 카탈로그에서 해석되지 못해 곡으로 앉지 못한 줄을 한 화면에 함께 내는 어드민 검수 표면이다. 검수자는 여기서 '이 작품의 곡 목록이 맞나'를 판단하고, 곡 등재 계약을 다시 불러 곡명·종류·가수·회차 범위를 바로잡는다.

- **행 단위**: 행 1개 = 곡 자산 1건 또는 카탈로그 미해석 줄 1건이다. 모수는 해당 작품의 곡 전량 + **해소되지 않은** 미해석 줄이며, 대기·미확정만 걸러 낸 목록이 아니다. 같은 (작품, 곡명)의 곡 자산이 서 있는 미해석 줄은 물음(「무엇을 고쳐야 곡이 들어오나」)이 해소된 것이라 싣지 않는다(개정 0164) — 진단 표의 행 자체는 남는다.
- **정렬**: 뷰 자체에는 ORDER BY가 없다(곡 자산 집합과 미해석 줄 집합을 UNION ALL로 이어 붙이기만 한다). 정렬은 소비 측이 정한다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `row_key` | TEXT | N | 행 식별자다(개정 0162). 가지 표지와 백킹 PK 전체를 이어 md5로 접은 불투명 값 — 곡 행에도 미해석 줄에도 항상 선다. 소비 측 읽기 전용 매핑의 식별자 축이고, 조인·표시용 값이 아니다. |
| `anime_id` | BIGINT | N | 이 곡 또는 미해석 줄이 속한 작품의 식별자다. |
| `title` | TEXT | N | 곡명이다. 곡 행에서는 이 값이 행의 정체이자 재등재 호출의 키이고, 미해석 줄에서는 소스 원 표기 그대로다. |
| `kind` | TEXT | N | 곡의 종류다(곡 행 허용값: OP, ED, insert). 미해석 줄은 소스 원 표기라 이 어휘 밖 값일 수 있고, 그것이 그 줄이 빠진 사유이기도 하다. |
| `artist` | TEXT | N | 가수다. 미상이면 빈 문자열이며 널이 되지 않는다. |
| `start_ordinal` | INTEGER | Y | 곡이 처음 등장한 통산 회차 번호다. 미해석 줄은 좌표를 얻지 못해 비어 있고, 그것이 자산이 되지 못한 이유다. |
| `end_ordinal` | INTEGER | Y | 곡이 마지막으로 등장한 통산 회차 번호다. 비어 있으면 아직 끝나지 않은 열린 범위(방영 중)이거나 미해석 줄이다. |
| `episode_range` | TEXT | N | 소스에 적힌 회차 범위 원 표기다(예: "1-47, 1000"). 파싱 결과가 맞는지 눈으로 대조하는 축이다. |
| `provenance` | TEXT | N | 곡 정보의 유래다(허용값: collected 수집분, manual 수기 등재분). 미해석 줄은 항상 collected다. |
| `issue` | TEXT | Y | 이 줄이 곡 자산이 되지 못한 사유다(허용값: music_kind_unknown, music_range_unparsed, music_range_off_axis). 비어 있으면 정상 곡 행이다. |
| `actor_name` | TEXT | Y | 이 곡을 수기로 등재하거나 교정한 사람의 이름이다. 수집분과 미해석 줄은 등재자가 없어 비어 있다. |
| `song_key` | TEXT | Y | 링크 뷰(`v_song_link.song_key`)와의 결합 키다(개정 0162). 활성 물질화 delta의 fold 키라 링크 행과 같은 원천이고, 소비 측이 곡명→슬러그를 재파생할 필요가 없다. **물질화 전 곡(수기 등재 직후·재수집 전)과 미해석 줄은 비어 있다** — 그래서 결합 키이지 행 식별자가 아니다. |

**읽을 때 주의**
- 한 표면에 성격이 다른 두 부류가 섞여 실린다 — issue가 비어 있으면 정상 곡 행, 값이 있으면 곡이 되지 못한 카탈로그 줄이다. 곡 개수를 세려면 issue가 빈 행만 세야 한다.
- **곡명 교정 직후에는 곡·링크 결합이 빈다.** 교정(=재등재)은 자산에 즉시 반영되지만 delta의 fold 키와 링크 행의 `song_key`는 다음 증분 잡이 다시 매긴다 — 그 창에서 새 곡명 행의 `song_key`가 비고 기존 링크는 옛 키로 남는다. 의도된 거동이며(0162 주석 명문) 잡이 돌면 다시 이어진다.

**예시**

*엔딩 곡 행*

| 컬럼 | 값 |
|---|---|
| `row_key` | `c1f0…(불투명 md5 32자)` |
| `anime_id` | `21` |
| `title` | `Memories` |
| `kind` | `ED` |
| `artist` | `Maki Otsuki` |
| `start_ordinal` | `1` |
| `end_ordinal` | `30` |
| `episode_range` | `1-30` |
| `provenance` | `collected` |
| `issue` | NULL |
| `actor_name` | NULL |
| `song_key` | `21:music-releases:memories` |

*오프닝 곡 행*

| 컬럼 | 값 |
|---|---|
| `row_key` | `8ad2…(불투명 md5 32자)` |
| `anime_id` | `21` |
| `title` | `We Are!` |
| `kind` | `OP` |
| `artist` | `Hiroshi Kitadani` |
| `start_ordinal` | `1` |
| `end_ordinal` | `1000` |
| `episode_range` | `1-47, 1000` |
| `provenance` | `collected` |
| `issue` | NULL |
| `actor_name` | NULL |
| `song_key` | `21:music-releases:we-are` |

#### `v_song_link` — 곡별 외부 링크 전량 + 검증 상태

**등급: 작업**

**화면에서 (예상)** —
- /animes/$animeId/$tab 삽입곡 링크 · 곡별 후보 그룹과 후보 행: 플랫폼별 후보를 매칭 점수 순으로 세우고 재검증 상태를 붙여 승인·반려 명령을 적재한다.
- /animes/$animeId/$tab 활동 기록 · 대상 라벨 해석: 기록에 남은 링크 식별자를 곡 제목·플랫폼 이름으로 풀어 주는 보조 자료로만 쓴다.

한 작품의 삽입곡 외부 링크(YouTube·Spotify)를 전량 보여 주는 어드민 표면이다. 검수자는 이 표에서 후보 링크를 승인·기각하고, 수기 입력이 필요한 곡과 재검증 기한이 지난 링크를 함께 본다. 링크 보유 기한 준수(주기 재검증 또는 삭제)를 화면에서 확인하는 유일한 창구이기도 하다.

- **행 단위**: 행 1개 = 곡·플랫폼별 링크 1건이며, 모수는 해당 작품의 링크 전량이다(승인·기각·수기·수기 대기·사멸 행이 모두 실린다 — 처리 대기분만 걸러 내는 표면이 아니다).
- **정렬**: 뷰에도 계약 스토어 접근자에도 ORDER BY가 없다 — 정렬은 화면이 지정해야 한다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `link_id` | UUID | N | 링크 행의 고유 식별자다(백킹 표의 기본 키). |
| `anime_id` | BIGINT | N | 이 링크가 속한 작품의 식별자다(코어 서비스 작품 키를 논리 참조한다). |
| `song_key` | TEXT | N | 링크가 가리키는 곡의 논리 키다(삽입곡 변경분이 쓰는 곡 참조 값). |
| `song_title` | TEXT | N | 검수 화면에 표시하는 곡명이다. 자체 수집한 곡 목록에서 온 값이지 검색 응답의 사본이 아니다. |
| `artist` | TEXT | Y | 곡의 아티스트다. 미상이면 비어 있고, 그때 링크 검색은 곡명만으로 돈다. |
| `platform` | TEXT | N | 링크가 걸린 플랫폼이다(허용값: youtube, spotify). |
| `url` | TEXT | Y | 재생 페이지 주소다. 사멸(removed) 행과 수기 대기 행은 주소를 갖지 않아 비어 있다. |
| `match_score` | NUMERIC(5,3) | Y | 곡과 검색 결과의 결정론 매칭 점수다. 사람이 직접 넣은 행과 수기 대기 행은 점수가 없다. |
| `status` | TEXT | N | 링크의 처리 상태다(허용값: candidate, approved, rejected, manual, manual_pending, removed). removed는 원본이 삭제·비공개로 사라진 상태다. |
| `last_verified_at` | TIMESTAMPTZ | N | 이 링크의 존재를 마지막으로 확인한 시각이다. 행이 만들어진 시점 자체가 첫 확인이라 모든 행이 값을 갖는다. |
| `verify_due_at` | TIMESTAMPTZ | N | 다음 재검증 기한이다. 플랫폼별 임계는 이 값에 이미 반영돼 있어 뷰는 기한만 비교한다. |
| `verify_state` | TEXT | N | 재검증 상태 산출값이다(허용값: ok, due, failed). 기한이 지났으면 due, 확인에 실패했으면 failed, 확인 대상이 아니거나 기한 전이면 ok다. |
| `platform_degraded` | BOOLEAN | N | 플랫폼 접근이 막혀 자동 수집을 건너뛰고 수기 모드로 돌고 있는지 여부다. 이후 호출이 성공하면 자동으로 풀린다. |

**읽을 때 주의**
- 이름에 queue가 붙어 있던 시절의 오독을 그대로 물려받기 쉽다 — 이 표면의 행 수는 처리할 일의 개수가 아니라 링크 총수다. 미처리 건수는 status·verify_state로 직접 걸러 세야 한다.
- verify_state는 저장된 컬럼이 아니라 조회 시각 기준 산출값이다. 확인할 주소 자체가 없는 행(수기 대기·사멸·해소 잔여)은 판정 모수에서 빠져 항상 ok로 나온다.
- failed는 기한 안에 확인하지 못했다는 뜻이지 원본이 죽었다는 뜻이 아니다. 삭제·비공개 감지는 status가 removed인 것으로 읽는다.

**예시**

*스포티파이 링크 행*

| 컬럼 | 값 |
|---|---|
| `link_id` | `51ed378f-deda-50e8-81a9-d25eb13a2cd5` |
| `anime_id` | `21` |
| `song_key` | `21:music-releases:memories` |
| `song_title` | `Memories` |
| `artist` | `Maki Otsuki` |
| `platform` | `spotify` |
| `url` | `https://open.spotify.com/track/12MSmLSGPWulxOPvYBy5Ss` |
| `match_score` | `4.5` |
| `status` | `candidate` |
| `last_verified_at` | `2026-08-04T17:35:45.101294+09:00` |
| `verify_due_at` | `2026-09-03T17:35:45.101294+09:00` |
| `verify_state` | `ok` |
| `platform_degraded` | `false` |

*유튜브 링크 행*

| 컬럼 | 값 |
|---|---|
| `link_id` | `1a4aeace-ada6-5f50-bd18-86724e24a0d2` |
| `anime_id` | `21` |
| `song_key` | `21:music-releases:memories` |
| `song_title` | `Memories` |
| `artist` | `Maki Otsuki` |
| `platform` | `youtube` |
| `url` | `https://www.youtube.com/watch?v=4Vk0LItAhwI` |
| `match_score` | `7.5` |
| `status` | `candidate` |
| `last_verified_at` | `2026-08-04T17:35:45.088276+09:00` |
| `verify_due_at` | `2026-08-25T17:35:45.088276+09:00` |
| `verify_state` | `ok` |
| `platform_degraded` | `false` |

### 3.8 보강·요약 격리

#### `v_enrichment_queue` — 자동 승격 미통과 보강 후보

**등급: 작업**

**화면에서 (예상)** —
- /animes/$animeId/$tab 보강 후보 · 후보 카드 격자와 수용 조건 판정 격자: 후보 본문·인용 앵커·신뢰도와 수용 조건 5종 판정을 재료로 승격·반려를 결정한다.

자동 승격 조건을 통과하지 못해 사람 판단으로 넘어온 보강 후보를 승격할지 반려할지 정하는 검수 화면의 표면이다. 수용 조건 다섯 가지의 통과 여부와 함께 후보가 실제로 무슨 말을 하는지(제안 본문·구조 전량), 왜 떨어졌는지(임계값·하네스 지적), 어느 회차 이야기인지(회차 제목)를 한 행에 세운다. 조건 체크만으로는 승격 여부를 판단할 수 없다는 실검수 경험이 이 구성의 근거다.

- **행 단위**: 행 1개 = 보강 후보 하나. 모수는 후보 전체가 아니라 사람 판단 대기 상태(pending_human)인 후보만이며, 자동 승격분·반려분·적재 직후 상태는 실리지 않는다.
- **정렬**: 정렬 없음(뷰에 ORDER BY가 없어 조회하는 쪽이 정렬을 정한다).

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `candidate_id` | UUID | N | 보강 후보의 고유 식별자. 승격·반려 명령이 이 값을 대상으로 지목한다. |
| `anime_id` | BIGINT | N | 이 후보가 속한 작품의 식별 번호. |
| `episode_n` | INTEGER | N | 후보의 근거가 나온 통산 회차 번호(백킹의 회차 컬럼을 계약 노출명으로 바꾼 것). |
| `block_type` | TEXT | N | 승격되면 들어갈 가이드 블록 종류. 허용값은 episode-summary, character-graph, season-summary, clue-board, timeline, music-releases, world-memo, battle-record, deduction-board, ability-table 열 가지다. |
| `confidence_score` | NUMERIC(4,3) | Y | 후보에 매겨진 0~1 사이 신뢰도. 점수를 매기지 못한 후보는 비어 있다. |
| `condition_line_cite` | BOOLEAN | N | 수용 조건 첫째, 자막 줄 인용이 기계적으로 검증됐는지 여부. |
| `condition_confidence` | BOOLEAN | N | 수용 조건 둘째, 신뢰도가 판정 당시 임계값 이상이었는지 여부. |
| `condition_no_forward_bleed` | BOOLEAN | N | 수용 조건 셋째, 경계 이후 내용이 새어 들었다는 표시가 없었는지 여부. |
| `condition_harness` | BOOLEAN | N | 수용 조건 넷째, 자동 검증 하네스의 본문 추가 검사를 통과했는지 여부. |
| `condition_no_new_entity` | BOOLEAN | N | 수용 조건 다섯째, 이 후보가 새로운 인물·용어를 만들어 내지 않았는지 여부. |
| `candidate_content` | TEXT | N | 승격하면 그대로 본문이 되는 제안 문장. 구조가 깨져 본문 키가 없으면 빈 문자열이다. |
| `candidate_payload` | JSONB | N | 후보의 구조 본문 전량(블록·본문·참조 대상). 승격 시 저장되는 값 그대로다. |
| `citation_lines` | INTEGER[] | N | 근거가 된 자막 줄 번호 목록. 자막 원문은 보관하지 않으므로 어드민이 이 번호로 소스를 열어 확인한다. |
| `entity_refs` | JSONB | N | 후보가 참조하는 기존 인물·용어 키 목록. 다섯째 조건이 걸린 자리를 가리키며 값이 없으면 빈 배열이다. |
| `threshold_t` | NUMERIC(4,3) | Y | 판정 당시 적용된 신뢰도 임계값(잡 설정 스냅샷). 후보마다 다를 수 있고, 기록이 없으면 비어 있다. |
| `harness_stop_reason` | TEXT | Y | 하네스가 멈춘 사유. 허용값은 pass, k_reached, rejected_unsafe, no_progress, round0_unsafe이며 하네스를 돌리지 않았으면 비어 있다. |
| `harness_findings` | JSONB | N | 하네스가 남긴 지적 목록. 무엇을 고쳐야 넷째 조건을 통과하는지 알려 주며 지적이 없으면 빈 배열이다. |
| `target_label` | TEXT | Y | 대상 회차의 사람이 읽는 제목(한국어 우선, 없으면 영어). 회차명을 아직 못 구했으면 비어 있다. |

**JSONB·배열 컬럼에 담기는 것**

`candidate_payload`:
```
{
  "block_type": 문자열,     // 블록 10종 중 하나(행의 block_type과 같다)
  "content": 문자열,        // 보강 후보 본문(같은 행의 candidate_content가 이 값을 꺼내 놓은 것)
  "entity_refs": [문자열]   // 등장 엔티티 참조 id 목록
}
```
실측 예시:
```json
{"content": "몽키 D. 루피는 악마의 열매 중 하나인 '고무고무 열매'를 먹고 전신이 고무의 성질을
띠게 된 고무 인간이다. 이 초인적인 신체 능력 덕분에, ...", "block_type": "ability-table",
"entity_refs": ["21:character:luffy"]}   ← 절단
```
> 아직 delta로 승격되지 않은 후보의 몸통이다(inert 적재분). 어드민이 승격하면 이 payload가 delta로 append된다. NOT NULL이다.

`citation_lines`:
```
INTEGER[] — 자막 줄 번호 앵커의 배열
[정수, ...]   // 후보가 근거로 인용한 자막 줄 번호(원문은 저장하지 않는다)
빈 배열 = 인용 0건(수용 조건 ① 실패의 원천)
```
실측 예시:
```json
{363,364,410,412}
```
> NOT NULL DEFAULT '{}'이라 NULL이 오지 않는다. 같은 행의 condition_line_cite가 이 앵커들이 실재 자막 줄인지를 결정적으로 검증한 결과다.

`entity_refs`:
```
[문자열, ...]   // 엔티티 참조 id — "<작품 id>:<종류>:<슬러그>" 꼴
종류는 character · term 등.
```
실측 예시:
```json
["21:character:luffy", "21:character:koby", "21:character:alvida"]
```
> candidate_payload 안의 같은 키를 뷰가 꺼내 놓은 값이다(키가 없으면 빈 배열). 같은 행의 condition_no_new_entity가 「이 참조들이 전부 이미 등재된 엔티티인가」를 판정한 결과다 — 형태가 어긋난 참조가 하나라도 있으면 거짓이 된다.

`harness_findings`:
```
[
  {
    "criterion": 문자열,        // 채점 기준(닫힌 어휘 — 예: specificity)
    "target": 문자열,           // 지적 대상 지점
    "reason": 문자열,           // 왜 문제인가
    "evidence_line": 정수|null  // 입력 안 줄 번호 앵커
  }, ...
]
빈 배열 = 지적 없음
```
실측 예시:
```json
[{"reason": "'쇠금봉'이라는 단어는 '금쇄봉(金碎棒)' 또는 '쇠몽둥이'를 잘못 표기한 비표준어/오기로
보입니다. 세계관 내 정확한 무기 명칭이나 표준어를 사용하여 ...", "target": "쇠금봉",
"criterion": "specificity", "evidence_line": 1}]   ← 절단
```
> 검수 큐의 quality_findings와 키가 거의 같지만 repair_note가 없다 — 후보 층은 재생성 프롬프트로 되먹이지 않기 때문이다. NOT NULL DEFAULT '[]'라 NULL이 오지 않는다. 같은 행의 harness_stop_reason(pass · k_reached · rejected_unsafe · no_progress · round0_unsafe)과 짝이다.

**읽을 때 주의**
- 인용한 자막 원문 발췌는 없다. 자막 원문을 영구 보관하지 않는 체제라 남는 근거는 줄 번호뿐이며, 근거 문장을 화면에서 바로 읽을 수는 없다.
- 반려 사유와 승격된 본문 식별자, 상태 컬럼은 일부러 빼 놓았다. 이 표면의 행은 모두 같은 대기 상태라 그 값들이 언제나 비어 있어 화면에 없는 사실을 만들기 때문이다.
- 뷰에는 ORDER BY가 없다. 계약 스토어 접근자가 후보 식별자 순으로 정렬해 읽으므로, 뷰를 직접 조회하는 화면만 정렬을 따로 지정해야 한다.

**예시**

*조건 미통과로 사람 판단을 기다리는 후보*

| 컬럼 | 값 |
|---|---|
| `candidate_id` | `f433622e-bcec-5b1a-875f-ecdaa567cc20` |
| `anime_id` | `21` |
| `episode_n` | `1` |
| `block_type` | `ability-table` |
| `confidence_score` | `1.0` |
| `condition_line_cite` | `true` |
| `condition_confidence` | `true` |
| `condition_no_forward_bleed` | `true` |
| `condition_harness` | `false` |
| `condition_no_new_entity` | `true` |
| `candidate_content` | `몽키 D. 루피는 악마의 열매 중 하나인 '고무고무 열매'를 먹고 전신이 고무의 성질을 띠게 된 고무 인간이다. 이 초인적인 신체 능력 덕분에, 쇠금봉을 사용한 강한 타격 공격을 …` |
| `candidate_payload` | `{"content": "몽키 D. 루피는 악마의 열매 중 하나인 '고무고무 열매'를 먹고 전신이 고무의 성질을 띠게 된 고무 인간이다. 이 초인적인 신체 능력 덕분에, 쇠금봉을 사…` |
| `citation_lines` | `[363, 364, 410, "…(+1개)"]` |
| `entity_refs` | `["21:character:luffy"]` |
| `threshold_t` | `0.85` |
| `harness_stop_reason` | `round0_unsafe` |
| `harness_findings` | `["<객체: 키 reason, target, criterion, evidence_line>"]` |
| `target_label` | `나는 루피! 해적왕이 될 남자다!` |

#### `v_summary_isolation` — 폐기된 요약의 경계와 갈래(누출/길이/형태)

**등급: 참고**

**화면에서 (예상)** — 검수 작업대의 참고 패널 또는 작품 개요의 품질 카드가 적합하다 — 폐기된 요약의 갈래(누출/길이/형태)와 누출 이름을 나열한다.

요약이 폐기돼 격리된 자리와 그 갈래를 보여 주는 검수 화면이다. 길이 위반 같은 편집 품질 문제와 이름 누출 같은 스포일러 문제가 어드민에게 같은 모양으로 도착하던 것을 사유 열로 갈랐다. 어느 요약 단위의 어느 경계가 비었고 무엇을 고쳐야 하는지가 이 표면에서 읽힌다.

- **행 단위**: 행 1개 = 폐기된 요약 1건(작품·요약 종류·단위·경계 회차의 조합). 모수는 격리된 것만이다 — 정상 산출된 요약은 실리지 않는다. 요약 실행이 매번 그 작품의 격리 집합을 통째로 갈아 끼우므로 이 목록은 마지막 실행 기준 현재 상태다.
- **정렬**: ORDER BY 없음. 정렬은 소비 쪽이 정한다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 격리가 난 작품 식별자. |
| `kind` | TEXT | N | 폐기된 요약의 종류(season-summary·recap·block-summary). |
| `unit_id` | TEXT | N | 요약 단위 식별자 — 종류에 따라 시즌 식별자, 아크나 여러 화 묶음 창의 식별자, 또는 뷰 키가 들어간다. |
| `boundary_n` | INTEGER | N | 폐기된 요약의 경계 회차(통산 번호). |
| `reason` | TEXT | Y | 폐기 갈래(leak·over-length·card-shape). 비어 있으면 사유를 적기 시작하기 전에 기록된 옛 행이다. |
| `leaked_names` | TEXT[] | N | 누출된 이름 목록. 원문이 아니라 이름만 담기며, 무엇을 고쳐야 하는지가 이 값에 있다. |

**JSONB·배열 컬럼에 담기는 것**

`leaked_names`:
```
TEXT[] — 이름 문자열의 배열
["<누출된 이름 표기>", ...]   // 요약에서 앞선 회차 기준으로 아직 밝혀지지 않은 이름이 새어 나온 것
빈 배열 = 누출 아님(길이 상한 초과·압축 카드 형태 위반으로 폐기된 경우)
```
실측 예시:
```json
{Historia}
(로컬 검수 DB에 요약 격리 행 0건 — 원천 표도 비어 있어 코드·테스트 형식으로 구성한 예시다.
컬럼은 TEXT[] NOT NULL DEFAULT '{}'.)
```
> 같은 행의 reason과 짝으로 읽어야 뜻이 선다: reason='leak'이면 이 목록이 누출 이름이고, 'over-length'·'card-shape'이면 이 목록은 비어 있는 것이 정상이다(빈 목록만으로는 「누출 아님」과 「이름 미확보」가 구분되지 않아 사유 컬럼을 따로 둔 것이다). reason이 NULL인 행은 사유 컬럼이 생기기 전에 쌓인 행이다. kind는 season-summary · recap · block-summary 셋이다. 진단 표시용이며 게시본 마스킹과는 무관하다.

**읽을 때 주의**
- 기록 시각 열이 일부러 없다. 요약 실행이 매번 격리 집합을 권위적으로 교체해 모든 행의 시각이 사실상 마지막 실행 하나라, 그 값을 실으면 격리가 발생한 시점으로 오독된다.
- 누출 이름 목록은 사유가 leak이 아닌 행에서도 빈 배열로 존재한다 — 값이 비었다는 것과 열이 없다는 것은 다르다.

**예시**

*이름 누출로 폐기된 시즌 요약*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `kind` | `season-summary` |
| `unit_id` | `s1` |
| `boundary_n` | `3` |
| `reason` | `leak` |
| `leaked_names` | `["조로"]` |

### 3.9 참고 신호

#### `v_entity_suspicion_queue` — 정합 의심 엔티티

**등급: 참고**

**화면에서 (예상)** — 검수 작업대 참고 패널 또는 글로서리 탭이 적합하다 — 정합 의심을 나열하되 전용 해소 버튼은 없다(원인 교정 후 재정합이 행을 지우는 구조라, 안내 문구와 함께 둔다).

등장인물·용어를 하나로 합치고 지칭을 연결하는 정합 단계가 남긴 의심 신호를 어드민 검수 큐로 펼치는 표면이다. 어떤 대상에 어떤 종류의 의심이 걸렸는지, 사람이 알아볼 표시명은 무엇인지를 보여 준다. 여기서 직접 닫는 버튼은 없고, 원인을 교정(용어 교정·본문 교정·이름 정책)한 뒤 정합을 다시 돌리면 큐에서 사라지는 방식으로 쓴다.

- **행 단위**: 행 1개 = (작품, 의심 대상, 사유) 조합 하나. 같은 대상에 사유가 둘이면 두 행이다. 모수는 마지막 정합 실행이 남긴 의심 전량이며, 정합이 다시 돌면 그 작품의 의심 집합이 통째로 교체된다.
- **정렬**: 작품 번호, 사유, 의심 대상 순 오름차순.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 이 의심이 속한 작품의 식별 번호. |
| `subject` | TEXT | N | 의심이 걸린 대상. 확정된 인물·용어의 내부 식별자이거나, 아직 어디에도 붙지 못한 이름 토큰이다(자막 원문이 아니다). |
| `reason` | TEXT | N | 의심 사유. 허용값은 ambiguous_merge(모호한 병합), floating_reference(연결 못 한 지칭), surname_family(성씨 공유 혼동), mask_reveal_blocked(가면 해제 차단), ambiguous_name(모호한 이름), filler_misclassification(외전 회차 오분류). |
| `display_name` | TEXT | Y | 대상이 확정된 인물·용어일 때 화면에 보여 줄 이름. 이름 토큰에서 온 의심은 붙일 이름이 없어 비어 있다. |
| `observed_at` | TIMESTAMPTZ | N | 이 의심이 마지막으로 관측된 정합 실행 시각. 언제부터 남아 있는 의심인지 가늠하는 축이다. |

**읽을 때 주의**
- 표시명은 그 대상의 여러 이름 중 가장 이른 시점에 공개되는 이름을 고른다. 최신 이름이 아니라 어드민이 이미 아는 이름을 보여 주려는 것이며, 미래 이름을 실으면 검수 화면 자체가 스포일러가 되기 때문이다.
- 해소 명령이 없다. 큐에서 항목을 닫는 조작이 존재하지 않고, 원인을 고친 뒤 정합이 다시 돌아야 사라진다.
- 사유 종류는 백킹 테이블의 제약이 여섯 가지를 허용한다. 정의 파일 주석의 '4~6종'이라는 표현보다 제약 목록이 정확하다.

**예시**

*서술구 부유 참조 의심 행*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `subject` | `21:character:iso:95560c8749a4` |
| `reason` | `floating_reference` |
| `display_name` | `Buggy` |
| `observed_at` | `2026-08-05T11:59:34.956386+09:00` |

*병합 모호 의심 행*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `subject` | `21:character:buggy` |
| `reason` | `ambiguous_merge` |
| `display_name` | `버기` |
| `observed_at` | `2026-08-05T10:11:02+09:00` |

#### `v_semantic_review_queue` — 의미 누수 자문 신호(비차단)

**등급: 참고**

**화면에서 (예상)** — 검수 작업대 참고 패널이 적합하다 — 의미 누수 자문(비차단)을 뷰 카드 옆 배지로 단다.

완성된 가이드 블록에 미래 내용이 새어 들어갔는지 언어 모델에게 물어본 자문 결과 중 의심분과 실패분만 보여 주는 표면이다. 어드민이 어떤 회차 경계의 어떤 블록을 육안으로 다시 봐야 하는지 고르는 데 쓴다. 게시를 막는 판정이 아니라 참고 신호이므로, 이 큐가 비어 있다고 안전이 보장되는 것도 아니고 차 있다고 게시가 멈추는 것도 아니다.

- **행 단위**: 행 1개 = (작품, 경계 회차, 언어, 블록 종류, 본문 판, 프롬프트 버전) 조합의 자문 기록 하나 — 같은 블록이라도 본문이나 프롬프트가 바뀌면 행이 따로 쌓인다. 모수는 누수 의심 또는 실행 실패분만이다.
- **정렬**: 작품 번호, 경계 회차, 블록 종류, 언어 순 오름차순.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 이 자문이 속한 작품의 식별 번호. |
| `boundary_n` | INTEGER | N | 자문 대상 가이드가 어디까지 본 사람용인지 나타내는 경계 회차 번호. |
| `lang` | TEXT | N | 자문 대상 본문의 언어. 허용값은 en, ko 두 가지다. |
| `block_type` | TEXT | N | 가이드 블록 종류. 허용값은 episode-summary, character-graph, season-summary, clue-board, timeline, music-releases, world-memo, battle-record, deduction-board, ability-table 열 가지다. |
| `leak_suspected` | BOOLEAN | N | 참이면 경계 이후 내용이 본문에 새어 들었을 가능성이 있다고 자문이 판단한 행이다. |
| `failed` | BOOLEAN | N | 참이면 자문 호출 자체가 실패해 판정을 받지 못한 행이다. 무판정을 통과로 위장하지 않으려고 남긴다. |
| `note` | TEXT | N | 판정 요지 또는 모델 응답 보관분. 기록이 없으면 빈 문자열이며 자막 원문은 담기지 않는다. |
| `prompt_version` | TEXT | N | 이 판정을 낸 자문 프롬프트의 버전. 문면을 고치면 다른 자문으로 취급된다. |
| `created_at` | TIMESTAMPTZ | N | 이 자문 기록이 생성된 시각. |

**읽을 때 주의**
- 통과분은 실리지 않는다. 큐가 비었다는 것은 의심·실패가 없다는 뜻이지 전 블록이 검사됐다는 뜻이 아니다.
- 판정이 있어도 게시 상태는 바뀌지 않는다. 차단 권위는 별도의 결정적 게이트에 있고 이 표면에는 해소 상태 컬럼도 명령도 없다.
- 백킹 테이블에 나중에 추가된 심각도 등급과 근거 위치 정보는 이 뷰에 아직 노출되지 않아, 의심 강도를 화면에서 구분할 수 없다.

**예시**

*누수 의심 자문 행*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `boundary_n` | `1` |
| `lang` | `ko` |
| `block_type` | `battle-record` |
| `leak_suspected` | `false` |
| `failed` | `true` |
| `note` | `semantic 호출 실패` |
| `prompt_version` | `2780ca9cb0203dce` |
| `created_at` | `2026-08-05T00:39:41.465339+09:00` |

### 3.10 원천 사실

블록 뷰는 여러 회차의 원천 사실을 접은 결과다. 이 절의 다섯 표면은 뷰가 아니라 그 뷰를 만든 **원천 사실**(활성 판의 사실 한 건)을 보고 고치게 한다 — 사실 목록·근거·쓰인 뷰·고치기 폼의 규칙·「사실만 반영」 뒤 다시 만들어질 뷰. 고치기·지우기 자체는 새 함수가 아니라 `enqueue_review_command(delta_correct)`(4.2절)이고, 반영은 `fact_apply`(사실만 반영) 잡이나 다음 증분 잡이 한다. 권한은 어드민 계정에만 있다(챗봇 계정은 챗봇 근거 뷰만 읽는다). 다섯 뷰 모두 예외를 던지지 않는다 — 형태가 어긋난 값은 형변환하지 않고 NULL로 낸다.

#### `v_delta_fact` — 원천 사실 목록(활성 사실 1행)

**등급: 작업**

**화면에서 (예상)** —
- /anime/$animeId/facts 사실 목록 · 대상 묶음과 사실 카드: 대상(블록 × 대표 키)별로 회차 순 사실을 이어 그리고, 위험 표시·같은 키 안내·필드 목록·고치기/지우기 가능 여부를 이 행에서 읽는다.

어드민이 「이 카드의 원천이 무엇인가」를 사실 단위로 보는 주 표면이다. 한 행이 사실 한 건의 값(`payload`)과 그 사실을 고칠 때 되돌려 실을 좌표(접기 키·회차·묶음 안 순번·항목 지문)를 함께 준다. 같은 판에 같은 접기 키 사실이 둘 이상일 수 있어(드물다) 순번과 같은 키 수로 가른다 — `delta_fact_id`는 교정·보강마다 새 판이 쌓이며 바뀌므로 식별자로 쓰지 않는다.

- **행 단위**: 행 1개 = 활성 판(포인터가 가리키는 판)의 사실 1건 — (작품, 회차, 블록, 저장 접기 키, 순번)이 식별자다. 지나간 판의 사실은 실리지 않는다. 읽기 전용(수집 곡) 사실도 실리므로 목록에서 숨기려면 `read_only`로 거른다.
- **정렬**: ORDER BY 없음. 대상 묶기·정렬·쪽 나누기는 어드민 서버가 한다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 작품 식별자. |
| `episode_ordinal` | INTEGER | N | 이 사실이 사는 회차(체인). |
| `block` | TEXT | N | 블록 종류(시즌 요약은 사실이 없어 행이 없다). |
| `lane` | TEXT | N | 정사/외전: canon \| filler. |
| `filler_arc_id` | TEXT | Y | 외전 갈래 식별자. 정사면 NULL. |
| `fold_key` | TEXT | N | 저장 접기 키. 고치기·지우기 명령의 `fold_key`로 그대로 싣는다. |
| `canonical_fold_key` | TEXT | N | 대표 키 — 엔티티 키 블록(인물 관계도·능력 표·전투 기록)은 병합 간선을 따라 올라간 끝, 그 밖은 저장 키와 같다. 표기별로 갈린 사실을 한 대상으로 묶는 축이다. |
| `subject_label` | TEXT | N | 대상 이름표 — 엔티티 키 블록은 대표 키의 글로서리 영어 표기(철회분 제외, 없거나 비면 대표 키), 주제형 블록은 주제어 자리의 첫 값(단서·사건·설정·곡은 첫 원소 title, 추리 보드는 scope — 비면 저장 키), 회차 요약은 저장 키. |
| `fact_ordinal` | INTEGER | N | 같은 판·같은 저장 키 안 순번(1부터). 쓰기 명령의 사실 좌표 넷째 값이다. |
| `same_key_count` | INTEGER | N | 같은 판·같은 저장 키 사실 수. 2 이상이면 회차 사실·항목 단위 고치기·지우기를 받지 않는다(어느 쪽인지 소화가 가를 수 없다) — 대상 전체 삭제만 된다. |
| `kind` | TEXT | N | 사실 종류: new(새 정보) \| strengthen(강화) \| dissipate(소멸). |
| `payload` | JSONB | N | 사실 본문(블록 어휘 — 뷰 본문이 아니다). 필드 목록은 `v_delta_field_rule`로 풀어 그린다. |
| `citations` | JSONB | N | 인용 줄 번호 앵커 배열(원문 없음). 근거 문장은 `v_delta_fact_evidence`가 푼다. |
| `item_digests` | JSONB | N | 항목 경로 → `{full, own}` 지문 사전. 루트는 없고, 항목이 없는 사실은 빈 객체다(아래). |
| `fact_origin` | TEXT | N | 사실 출처 — 이 사실이 처음 그 값으로 들어온 판의 출처: extracted(추출) \| corrected(사람 교정) \| enriched-auto(자막 보강 자동) \| enriched-manual(자막 보강 수동) \| collected(곡 목록 수집). |
| `origin_version` | INTEGER | N | 그 출처 판의 번호 — 활성 판 아래로 같은 (접기 키·종류·본문)이 끊김 없이 이어진 가장 이른 판. 되돌린 포인터 위의 판은 보지 않는다. |
| `extracted_at` | TIMESTAMPTZ | Y | 같은 체인에서 활성 판 이하 최신 추출 판의 생성 시각(교정·보강·수집 판의 시각을 쓰지 않는다). 추출 판이 없는 체인이면 NULL. |
| `delta_id` | TEXT | Y | 채점 식별자(`{anime}:{회차}:{블록}:{접기 키}:{묶음 해시}`). 묶음 해시가 빈 판이면 NULL이고 위험 상태가 unknown이다. |
| `risk_state` | TEXT | N | 채점 상태: scored(채점 끝) \| scoring_incomplete(채점 미완 격리) \| not_scored(채점 행 없음 — 채점 전) \| unknown(채점 식별자 없음 — 채점 정보 없음). |
| `forward_bleed` | BOOLEAN | N | 미래 회차 누출 의심 깃발(채점 행이 없으면 거짓). |
| `hallucination` | BOOLEAN | N | 환각 의심 깃발(자문 — 게시를 막지 않는다). |
| `hallucination_claims` | JSONB | N | 심판이 무근거라 지목해 코드 검산을 통과한 발췌 인용 배열. 없으면 빈 배열이다. |
| `scoring_quality_marker` | BOOLEAN | N | 채점의 인용 검증이 실패했다는 표지(플래그는 유지된 채). |
| `read_only` | BOOLEAN | N | 사실 목록에서 고칠 수 없는 사실 — 삽입곡 블록에서 출처가 곡 목록 수집(collected)인 사실만 참이다. 수집 묶음에 섞인 LLM 곡 사실은 기원이 추출이라 거짓이다. 곡은 삽입곡 링크·곡 등재 표면에서 다룬다. |

**JSONB·배열 컬럼에 담기는 것**

`item_digests`:
```
{
  "<항목 경로>": {                    // payload 어느 깊이든 배열 안 객체의 자리 — 점 구분,
                                      // 배열 원소는 번호(characters.0 · characters.0.relations.2)
    "full": 64자 16진,                // 원소 전체의 jsonb::text UTF-8 sha256 — 쓰기 명령의 item_digest
    "own":  64자 16진                 // 객체 배열 값(빈 배열 포함)을 뺀 자기 필드만의 같은 해시
  },
  ...                                 // 부모 원소와 그 안의 자식 원소가 각각 한 키
}
```
실측 예시:
```json
{"characters.0": {"full": "4b1f…", "own": "a90c…"},
 "characters.0.relations.0": {"full": "9c1e…", "own": "9c1e…"},
 "characters.0.relations.1": {"full": "d27a…", "own": "d27a…"}}
```
> `full`은 그 원소 안 어디가 바뀌어도 바뀌고, `own`은 자식 배열을 빼고 본다 — 자식만 바뀐 조상을 다시 찾는 소화의 재료다. 어드민은 `full`만 명령에 싣는다. 해시 계산식은 파이프라인 `pipeline.materialize.fact_item.item_digests`와 같아야 하므로 화면이 다시 계산하지 않는다.

`hallucination_claims`:
```
[ 발췌 인용, ... ]                   // 심판 지목·코드 검산 통과분. 비플래그 행·옛 행은 []
```

**읽을 때 주의**
- **좌표는 넷이다.** 쓰기 명령이 가리키는 사실은 (회차, 블록, 저장 키, 순번)이고, 항목 단위면 경로와 그 경로의 `full` 지문을 더한다. 대표 키는 묶음·표시용이지 명령에 싣는 값이 아니다(대상 전체 삭제도 저장 키 하나를 실으면 대표로 묶인 키 전부를 지운다).
- **고치기·지우기 가능 여부는 이 행으로 정해진다.** `same_key_count` > 1이면 회차·항목 단위가 막히고, 접기 키에 `#`(다시 맞붙은 교전의 접미 키)가 있으면 삭제 전부가 막힌다(적재가 거부한다). `read_only`면 고치기·지우기 모두 대상이 아니다.
- **위험은 넷 + 깃발 둘이다.** 상태(`risk_state`)와 깃발(`forward_bleed`·`hallucination`)은 다른 축이다 — 채점 미완이어도 깃발이 설 수 있고, not_scored·unknown이면 깃발은 늘 거짓이다(채점 행이 없다). not_scored(채점 행 없음)와 unknown(채점 식별자를 만들 수 없음)을 하나로 접지 않는다.
- **`fact_origin`은 「지금 판의 출처」가 아니다.** 같은 값이 이어진 가장 이른 판의 출처라, 교정 뒤 다른 사실만 바뀐 판이 쌓여도 그 사실은 여전히 corrected다. 교정된 사실의 근거는 고치기 전 값의 근거다(`v_delta_fact_evidence.pre_correction`).
- 이 뷰에는 그 사실이 쓰인 뷰 수·대기 명령이 없다 — 쓰인 뷰는 `v_delta_fact_view_use`, 대기 명령은 `v_admin_activity`(미소화 `delta_correct`의 correction 좌표)를 붙여 셈한다.

**예시**

*인물 관계도 강화 사실(관계 셋)*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `episode_ordinal` | `3` |
| `block` | `character-graph` |
| `lane` | `canon` |
| `filler_arc_id` | NULL |
| `fold_key` | `21:character:zoro` |
| `canonical_fold_key` | `21:character:zoro` |
| `subject_label` | `Roronoa Zoro` |
| `fact_ordinal` | `1` |
| `same_key_count` | `1` |
| `kind` | `strengthen` |
| `payload` | `{"characters": [{"alias": "…", "entityId": "21:character:zoro", "relations": ["<객체: 키 characterEntityId, description, typeTag, lineTag>", …]…` |
| `citations` | `[{"line": 14}, {"line": 15}]` |
| `item_digests` | `{"characters.0": {"full": "4b1f…", "own": "a90c…"}, "characters.0.relations.0": {…}, …}` |
| `fact_origin` | `extracted` |
| `origin_version` | `2` |
| `extracted_at` | `2026-08-05T13:41:20.118734+09:00` |
| `delta_id` | `21:3:character-graph:21:character:zoro:7e0b…` |
| `risk_state` | `scored` |
| `forward_bleed` | `false` |
| `hallucination` | `false` |
| `hallucination_claims` | `[]` |
| `scoring_quality_marker` | `false` |
| `read_only` | `false` |

#### `v_delta_fact_view_use` — 사실 → 그 사실이 실린 뷰(활성 판)

**등급: 참고**

**화면에서 (예상)** —
- /anime/$animeId/facts 사실 카드 · 쓰인 뷰: 「뷰 n개 · 첫 경계 k화」 요약과, 펼치면 뷰마다 블록 뷰로 가는 링크를 그린다. 쓰인 뷰가 없으면 「현재 뷰 미노출 — 챗봇은 읽음」.

사실 하나가 어느 뷰(경계·언어·블록)의 어느 카드에 실렸는지를 낸다. 원천 사실을 고치면 다음 증분 잡에서 이 뷰들이 다시 만들어지므로, 고치기 전에 반경을 보는 자리다. 조립이 남긴 카드 출처 곁표와 게시본의 카드 대응을 맞대어 쓰임을 넷으로 가른다.

- **행 단위**: 행 1개 = (사실 좌표 × 활성 판 뷰 × 쓰임). 한 뷰의 카드 둘에 같은 사실이 실리면 행이 둘이다 — 뷰 수는 (경계, 언어)로 세야 한다. 비활성 판의 곁표는 보지 않는다.
- **정렬**: ORDER BY 없음.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 작품 식별자. |
| `block` | TEXT | Y | 그 사실의 블록 — card·compacted·season_title 행은 뷰의 블록과 같고(시즌 제목 행의 사실은 시즌 요약 블록 사실이다), unknown 행은 NULL. |
| `fold_key` | TEXT | Y | 사실 저장 키. unknown 행은 NULL. |
| `episode_ordinal` | INTEGER | Y | 사실 회차. unknown 행은 NULL(형태가 어긋난 값도 NULL). |
| `fact_path` | TEXT | Y | 그 사실 payload 안 자리. unknown 행은 NULL. |
| `view_block_type` | TEXT | N | 뷰 자신의 블록(unknown·시즌 제목 행 포함 늘 채워진다). |
| `boundary_n` | INTEGER | N | 뷰의 경계 회차. |
| `lang` | TEXT | N | 뷰 언어: en \| ko. |
| `view_status` | TEXT | N | 뷰 상태(draft \| validated \| approved \| published \| hidden). |
| `admin_edited` | BOOLEAN | N | 그 뷰의 활성 판이 사람 수정본인가 — 다시 만들어지면 직접 교정이 덮일 수 있다는 표시. |
| `use_kind` | TEXT | N | 쓰임: card(게시본 카드 대응의 좌표와 일치 — 화면에 그 카드로 보인다) \| compacted(곁표에만 있다 — 압축 카드에 접혔거나 떨어진 오버레이) \| season_title(시즌 요약의 제목 사실) \| unknown(카드는 있는데 그 판의 곁표가 하나도 없는 뷰 — 출처 미기록). |

**읽을 때 주의**
- **unknown 행은 사실 좌표가 없다.** 그 뷰가 어떤 사실을 실었는지 기록이 없다는 뜻이라, 어느 사실에 붙일지는 어드민이 정한다(같은 블록에서 경계 ≥ 그 사실 회차인 뷰를 「출처 기록 없는 뷰」로 센다). 이런 뷰가 있으면 「미노출」이라 말하지 않는다 — 실렸는지 모른다.
- **사용처는 (회차, 저장 키) 단위다.** 같은 판에 같은 키 사실이 둘이면 둘이 같은 사용처를 공유한다.
- card와 compacted를 함께 세면 「이 사실을 고치면 다시 만들어질 뷰」의 하한이 된다 — compacted 뷰도 다시 만들어진다.
- 시즌 제목 행의 사실은 시즌 요약 블록 사실(카드의 `summaryTitle`)이라 `block`도 season-summary이고, 다른 쓰임과 같이 (블록·접기 키·회차)로 사실(`v_delta_fact`)에 붙는다. 시즌 요약 카드가 코드 소유로 바뀐 뒤에는 새 시즌 요약 사실이 생기지 않으므로, 이 행은 그 전환 전에 쌓인 옛 시즌 요약 사실이 있을 때만 나온다.
- 카드 좌표 일치는 jsonb 포함으로 본다 — 카드 대응 원소의 회차는 숫자로 저장된다.

**예시**

*카드로 쓰인 행과 출처 미기록 뷰 행*

| 컬럼 | 값(card) | 값(unknown) |
|---|---|---|
| `anime_id` | `21` | `21` |
| `block` | `character-graph` | NULL |
| `fold_key` | `21:character:zoro` | NULL |
| `episode_ordinal` | `3` | NULL |
| `fact_path` | `characters.0` | NULL |
| `view_block_type` | `character-graph` | `character-graph` |
| `boundary_n` | `3` | `2` |
| `lang` | `ko` | `en` |
| `view_status` | `approved` | `validated` |
| `admin_edited` | `false` | `false` |
| `use_kind` | `card` | `unknown` |

#### `v_delta_fact_evidence` — 사실 근거(활성 사실 1행)

**등급: 참고**

**화면에서 (예상)** —
- /anime/$animeId/facts 사실 카드 · 근거 보기: 그 사실을 뽑은 원천 문장(위키 살균 문장·자막 줄거리 문장)이나 자막 파생 사실을 펼쳐 보이고, 원천이 그 뒤 바뀌었으면 그 사실을 알린다.

사실이 어디서 왔는지 사람이 대조하는 표면이다. 추출 때 남긴 원천 판(위키 개정 번호·자막 줄거리 판)과 인용 문장 지문을 지금 원천과 맞대어 「그때 문장이 지금도 같은가」를 상태 하나로 답한다. 자막 원문은 저장하지 않으므로 어디에도 실리지 않는다.

- **행 단위**: 행 1개 = 활성 사실 1건(`v_delta_fact`와 같은 식별 5열).
- **정렬**: ORDER BY 없음.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 사실 식별 — `v_delta_fact`와 같은 다섯 열로 조인한다. |
| `episode_ordinal` | INTEGER | N | 〃 |
| `block` | TEXT | N | 〃 |
| `fold_key` | TEXT | N | 〃 |
| `fact_ordinal` | INTEGER | N | 〃 |
| `evidence_kind` | TEXT | N | 근거 종류(판정 순서대로): collected(수집 곡 — 근거 문장 없음) \| enrichment(보강 판 기원·인용 없음 — 보강 후보가 근거) \| none(인용 없음) \| synopsis_sentences(자막 줄거리 문장) \| wiki_lines(위키 살균 문장). |
| `plot_basis` | TEXT | N | 그 사실의 줄거리 판정: wiki \| subtitle. 추출 때 기록한 값이 먼저이고, 없으면 지금 회차 판정, 그것도 없으면 wiki. |
| `lines` | JSONB | Y | 인용 줄 `[{line, text}]`(줄 번호 오름차순, 범위 안 줄만). 위키·자막 종류에만 있고 그 밖은 NULL. 자막은 기록한 판의 채택 문장(판 기록이 없으면 지금 판)이다. |
| `evidence_state` | TEXT | N | 근거 상태 5종(아래). |
| `pre_correction` | BOOLEAN | N | 참이면 이 사실은 사람이 고친 값이라, 실린 근거는 **고치기 전 값**의 근거다. |
| `wiki_page_title` | TEXT | Y | 위키 문서 제목(회차 축의 제목). wiki_lines일 때만 — 위키 주소를 만드는 재료다. |
| `wiki_revision_recorded` | TEXT | Y | 추출 때 읽은 위키 개정 번호(개정 번호를 못 얻은 수집은 `r0`). wiki_lines일 때만. |
| `wiki_revision_current` | TEXT | Y | 지금 위키 청크의 개정 번호. wiki_lines일 때만. |
| `candidate_content` | TEXT | Y | 보강 사실이면 그 사실을 낸 보강 후보의 내용 문장. 보강이 아니면 NULL. |
| `ref_facts` | JSONB | Y | 보강 후보가 이은 자막 파생 사실 `[{key, fact_type, content, line_anchors}]`(이어지지 않는 키는 버린다). 보강이 아니면 NULL. |

**JSONB·배열 컬럼에 담기는 것**

`lines`:
```
[ {"line": 정수, "text": 문자열}, ... ]   // 위키 살균 본문(줄바꿈 분할) 또는 자막 채택 문장(순번 1부터)
```
`ref_facts`:
```
[ {"key": "회차:판 지문:앵커:본문 지문 12자", "fact_type": 문자열, "content": 문자열, "line_anchors": [정수, ...]}, ... ]
```

**근거 상태 5종(`evidence_state`)**

| 값 | 뜻 | 화면 |
|---|---|---|
| `unchanged` | 추출 때 기록한 원천과 지금 원천이 같다(위키 인용 지문 일치·자막 같은 판). | 문장을 그대로 보인다. |
| `source_changed` | 기록한 판정과 지금 판정이 다르거나(자막인데 지금 판이 없음 포함), 위키 인용 지문이 다르거나 청크가 없거나 인용 줄이 범위 밖이다. | 문장이 어긋났을 수 있다 — 문장 대신 추출 당시 개정본으로 잇는다. |
| `synopsis_replaced` | 자막 근거인데 기록한 줄거리 판이 지금 판이 아니다. `lines`는 기록한(옛) 판의 문장이다. | 「줄거리 판이 바뀜」과 함께 옛 판 문장을 보인다. |
| `unrecorded_trusted` | 판 기록이 없는 옛 사실이지만 지금 원천에서 나왔다고 볼 수 있다(위키는 재추출 대상이 아님, 자막은 지금 판 생성 뒤 추출). | 지금 문장 기준이라고 밝히고 보인다. |
| `unrecorded_untrusted` | 판 기록이 없고 지금 원천과의 관계를 믿을 수 없다(지금 회차 판정보다 먼저 추출됐으면 늘 이것). | 문장 없이 지금 문서로 잇는다. |

**읽을 때 주의**
- **이 뷰는 상태와 무관하게 범위 안 인용 줄을 싣는다.** source_changed·unrecorded_untrusted에서 문장을 감추는 것은 소비자(어드민 서버) 몫이다 — 그 두 상태의 문장은 사실과 어긋났을 수 있다.
- **위키 주소는 이 뷰에 없다.** 제목·개정 번호만 주고, 호스트는 작품 등록 설정의 위키 진입점에서 어드민 서버가 붙인다(개정본 주소는 개정 번호가 양의 정수일 때만 — `r0`은 주소가 없다). 자막 줄거리 근거는 위키 열이 모두 NULL이다.
- 보강 근거(`enrichment`)는 상태보다 먼저 판정된다 — 보강 사실은 인용이 없어 문장 근거가 없고, 후보 내용과 이은 자막 사실이 근거다. 상태가 바뀜 쪽이면 원천 판이 바뀌었을 수 있다는 보조 표시만 붙인다.
- 근거 종류 판정은 기록된 원천 판이 먼저다 — 자막 원천 회차에 남은 위키 예고문을 판 기록 없는 사실의 근거로 쓰지 않으려는 순서다.

**예시**

*위키 근거, 원천이 바뀜*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `episode_ordinal` | `3` |
| `block` | `character-graph` |
| `fold_key` | `21:character:zoro` |
| `fact_ordinal` | `1` |
| `evidence_kind` | `wiki_lines` |
| `plot_basis` | `wiki` |
| `lines` | `[{"line": 14, "text": "…"}, {"line": 15, "text": "…"}]` |
| `evidence_state` | `source_changed` |
| `pre_correction` | `false` |
| `wiki_page_title` | `Romance Dawn` |
| `wiki_revision_recorded` | `1824431` |
| `wiki_revision_current` | `1902210` |
| `candidate_content` | NULL |
| `ref_facts` | NULL |

#### `v_delta_field_rule` — 사실 필드 규칙

**등급: 작업**

**화면에서 (예상)** —
- /anime/$animeId/facts 필드 목록과 고치기 폼: 필드마다 한국어 이름표·값 종류·닫힌 값 목록을 읽어 목록을 그리고 폼의 칸을 정한다(읽기 전용 칸·고를 칸·입력 칸·하위 항목).

사실 payload의 칸마다 「고칠 수 있는가, 무엇으로 고치는가」를 정한 표다. 정본은 파이프라인의 추출 어휘이고 행은 코드가 생성해 적재한다 — 어드민은 사본을 두지 않고 이 뷰를 읽는다(마이그레이션 배포 때만 바뀐다). 사실 목록 쓰기의 검사와 소화 때의 검사가 같은 규칙을 쓴다.

- **행 단위**: 행 1개 = (블록, 항목 경로, 필드). 시즌 요약은 사실이 없어 행이 없다.
- **정렬**: ORDER BY 없음 — 블록 안 표시 순서는 `sort_order`다.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `block_type` | TEXT | N | 블록 종류. |
| `item_path` | TEXT | N | 숫자 마디 없는 항목 경로 — `''`는 payload 루트, `characters.relations`는 관계 원소. 실제 경로(`characters.0.relations.2`)에서 숫자 마디를 빼 맞댄다. |
| `field` | TEXT | N | 그 항목의 필드 이름(저장 어휘). |
| `value_kind` | TEXT | N | 값 종류 8종(아래). |
| `allowed_values` | TEXT[] | N | 닫힌 값의 허용 목록(closed_one·closed_many만 비지 않는다 — 그 밖은 빈 배열). |
| `allowed_labels_ko` | TEXT[] | N | 허용 값과 같은 순서·같은 개수의 한국어 이름표. |
| `allow_empty` | BOOLEAN | N | 빈 값을 받는가(글은 빈 문자열, 글 목록은 빈 배열). |
| `min_items` | INTEGER | Y | 배열 하한(item_array·text_list·closed_many). NULL이면 하한 없음. |
| `max_items` | INTEGER | Y | 배열 상한. NULL이면 상한 없음. |
| `topic` | BOOLEAN | N | 참이면 그 항목의 주제어 칸 — 항목 제목으로 쓰기 좋은 칸이다. |
| `label_ko` | TEXT | Y | 필드 한국어 이름표. NULL이면 화면이 저장 이름을 쓴다(예: 인물 원소의 entityId). |
| `sort_order` | INTEGER | N | 블록 안 표시 순서(1부터). |
| `editable` | BOOLEAN | N | 값으로 고칠 수 있는 종류인가 — `value_kind`가 text·text_list·closed_one·closed_many·flag면 참(뷰가 계산한다). |

**값 종류 8종(`value_kind`)**

| 값 | 뜻 | 폼 |
|---|---|---|
| `text` | 글 하나 | 입력 칸(빈 값은 `allow_empty`일 때만) |
| `text_list` | 글 목록 | 여러 줄 입력(개수는 하한·상한) |
| `closed_one` | 허용 목록 중 하나 | 목록에서 하나 고르기(감정 4종 등) |
| `closed_many` | 허용 목록 중 여럿(중복 없음) | 목록에서 여럿 고르기(관계 종류 8종 등) |
| `flag` | 참/거짓 | 켬/끔(전투의 교전 있음·이 회차에 끝남) |
| `ref` | 엔티티 참조(등록 이름으로 푼다) | 읽기 전용 — 틀리면 그 항목을 지운다 |
| `item_array` | 하위 항목 배열 | 하위 항목 묶음(하한이 있으면 마지막 원소는 항목 삭제로 못 지운다) |
| `code_owned` | 코드가 채우는 값(삽입곡 마지막 회차) | 읽기 전용 |

**읽을 때 주의**
- **규칙에 없는 칸은 고칠 수 없다.** payload에 있는데 규칙 행이 없는 필드를 고치는 명령은 소화가 `FieldNotEditable`로 거절한다. 화면은 그런 칸을 읽기 전용으로만 보인다.
- **하한이 있는 주 항목 배열**은 인물(`characters` — 상한 1)·요약 카드·단서·사건·설정·전투·능력 행·곡(상한 1)이다. 관계·세부 항목·진영·병력 등은 비워도 된다.
- 추출이 이름으로 받는 칸은 저장 어휘에서 참조 칸으로 선다(관계의 `characterEntityId`, 능력 행의 `userEntityId`). 이름 자체를 고치는 일은 글로서리 교정이다.
- 닫힌 값 목록 밖의 옛 값이 사실에 남아 있을 수 있다(어휘 신설 이전 사실). 그 칸을 손대지 않으면 그대로 두고, 손대면 목록 안 값만 받는다.

**예시**

*인물 관계도의 관계 원소 규칙 두 행*

| 컬럼 | 값(관계 종류) | 값(감정) |
|---|---|---|
| `block_type` | `character-graph` | `character-graph` |
| `item_path` | `characters.relations` | `characters.relations` |
| `field` | `typeTag` | `lineTag` |
| `value_kind` | `closed_many` | `closed_one` |
| `allowed_values` | `{family,friend,mentor,colleague,hierarchy,pact,guardian,other}` | `{Affinity,Hostility,Neutral,Mixed}` |
| `allowed_labels_ko` | `{가족,친구,사제,동료,상하,계약,보호,기타}` | `{호감,적대,중립,복합}` |
| `allow_empty` | `false` | `false` |
| `min_items` | `1` | NULL |
| `max_items` | NULL | NULL |
| `topic` | `false` | `false` |
| `label_ko` | `관계 종류` | `감정` |
| `sort_order` | `12` | `13` |
| `editable` | `true` | `true` |

#### `v_view_rebuild_pending` — 다음 증분 잡에서 다시 만들어질 뷰

**등급: 참고**

**화면에서 (예상)** —
- /anime/$animeId/facts 발주 막대 · 다시 만들어질 뷰 안내: 「다음 증분 잡에서 다시 만들어질 뷰 n개 — 승인 a · 게시 중 b · …」와 사람 수정본 수를 센다.
- /anime/$animeId/overviews 미소화 검수 명령 카드 · 반영 실행 옆: 같은 안내를 보인다.

「사실만 반영」 잡은 원천 사실을 고치고 채점·임베딩까지만 하고 뷰는 만들지 않는다. 그 잡 끝에서 조립 입력 지문을 비교해, 다음 증분 잡에서 다시 만들어질 뷰를 뷰별로 기록한다 — 이 표면이 그 기록이다. 기록은 표시용이 아니라 **재생성 대상의 원천**이라, 다음 증분·온보딩 잡이 이 뷰들을 조립 후보에 더한다(새 회차 발주 잡도 앞 회차 뷰를 놓치지 않는다).

- **행 단위**: 행 1개 = 다시 만들어질 뷰 하나(원어 뷰 + 같은 자리 기존 번역 뷰). 「사실만 반영」 잡이 작품 단위로 통째로 다시 쓴다.
- **정렬**: ORDER BY 없음.

| 컬럼 | 타입 | null | 의미 |
|---|---|---|---|
| `anime_id` | BIGINT | N | 뷰 4튜플 — `v_review_queue`와 같은 키. |
| `boundary_n` | INTEGER | N | 〃 |
| `lang` | TEXT | N | 〃 (`en`·`ko`) |
| `block_type` | TEXT | N | 〃 |
| `recorded_at` | TIMESTAMPTZ | N | 기록 시각(「사실만 반영」 잡이 남긴 때). |
| `view_status` | TEXT | Y | 그 뷰 활성 판의 지금 상태. 축 정리로 뷰가 사라진 기록이면 NULL(다음 잡의 후보 구성이 그 행을 지운다). |
| `admin_edited` | BOOLEAN | Y | 그 뷰 활성 판이 사람 수정본인가 — 다시 만들어 내용이 달라지면 직접 교정이 덮인다. 뷰가 사라졌으면 NULL. |

**읽을 때 주의**
- **기록이 지워지는 자리**: 그 뷰를 다시 계산한 지문으로 쓴 조립(새 판·제자리 갱신·격리 포함), 또는 비교 결과 지문이 같을 때. 번역 행은 같은 자리 원어 행이 남아 있으면 지우지 않는다. 이 뷰만 고치기·대표 판 지정·되돌리기는 기록을 지우지 않는다.
- **승인은 막히지 않는다.** 기록이 있는 동안에도 승인·게시는 그대로이고, 다시 만들 때 바뀐 것이 사람의 원천 사실 교정뿐이면(기록 때 계산한 입력 지문과 다시 만든 지문이 같으면) 승인이 이어진다. 그 사이 다른 변화가 끼면 기존 규칙대로 승인 대기로 돌아간다.
- 수를 셀 때는 `view_status`로 승인·게시 중·숨김·그 밖을 가르고 `admin_edited`는 겹쳐 센다(상태 합이 전체다). 검수 큐 행마다의 표시는 `v_review_queue.rebuild_pending`이 같은 기록을 조인해 준다.

**예시**

*사실만 반영 뒤 기록된 원어 뷰*

| 컬럼 | 값 |
|---|---|
| `anime_id` | `21` |
| `boundary_n` | `3` |
| `lang` | `en` |
| `block_type` | `character-graph` |
| `recorded_at` | `2026-10-20T15:09:46.551302+09:00` |
| `view_status` | `approved` |
| `admin_edited` | `false` |

## 4. 쓰기 함수 17종 상세

모든 함수는 행위자 이름이 비면 거부한다. BOOLEAN 반환은 대개 「이 대상은 그 상태다」라는 상태 단언이라 재호출도 최초 기록을 유지한 채 같은 값을 돌려준다(취소·취소 요청·철회류의 멱등). 예외는 실제 해제 여부를 답하는 release_suppression(재호출은 false)과, 이미 활성인 판 지정을 예외로 거부하는 판 이동 2종(rollback_view·select_view_version)이다.

### 4.1 상태 전이·검역

#### `promote_views` — 상태 전이

**화면에서 (예상)** — /animes/$animeId/$tab 블록 뷰 탭 · 인스펙터 주 판정 버튼 영역 「승인」 / /animes/$animeId/$tab 블록 뷰 탭 · 인스펙터 주 판정 버튼 영역(draft 행에만 노출) 「게이트 통과 시뮬레이션」 / /animes/$animeId/$tab 블록 뷰 탭 · 일괄 승인 확인 모달 「N화 · KO 일괄 승인 (N건) → 대상 N건 승인」

**언제 쓰나** — 어드민이 검수 화면에서 뷰 묶음의 상태를 옮길 때 쓰는 단일 통로다. 목표 상태 하나로 다섯 판단이 갈린다 — 검수를 마친 산출을 한꺼번에 승인할 때(approved), 사람이 검역을 풀어 줄 때(validated), 승인분을 실제 게시본으로 마킹할 때(published), 나가 있는 것을 내릴 때(hidden), 승인·검증을 무르고 다시 손보게 할 때(draft).

첫째, 각 갈래의 자격을 SQL의 WHERE 가드로 못박아 불법 전이가 예외가 아니라 0행으로 조용히 걸러지게 한다 — 어드민 서버가 상태 규칙을 자기 코드로 다시 구현하지 않는다. 둘째, 일괄 승인만은 전체 원자로 묶는다: 요청한 뷰 수와 실제로 전이한 행 수가 다르면 전량 롤백해 빈 목록을 돌려준다. 중복 키가 섞인 요청이나 조회와 갱신 사이에 낀 재물질화 강등이 「일부만 승인됨」을 커밋시키는 것을 막기 위해서다. 셋째, 내림은 뷰 행 상태로만 남기지 않고 억제 장부에 함께 적는다 — 상태만 바꾸면 재물질화가 그 행을 새 판 draft로 되돌리는 순간 내렸다는 사실이 사라졌다.

```sql
CREATE OR REPLACE FUNCTION contract.promote_views(
    view_keys JSONB,
    target_status TEXT,
    actor_name TEXT,
    reason TEXT DEFAULT NULL
) RETURNS TABLE(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `view_keys` | JSONB | 대상 뷰 4튜플 객체의 배열. 각 원소는 anime_id·boundary_n·lang·block_type을 갖는다. 일괄 승인에서는 이 배열의 길이가 곧 원자성 판정 기준이다. |
| `target_status` | TEXT | 옮길 목표 상태. approved(일괄 승인) · validated(검역 해제) · published(게시 마킹) · hidden(내림) · draft(반려 강등) 다섯 중 하나이며, 원인 코드도 이 값에서 갈린다. |
| `actor_name` | TEXT | 판정한 어드민 이름(필수). 앞뒤 공백을 걷어 전이 이력의 행위자와 억제 장부의 억제자·검역 해제자 열에 실린다. |
| `reason` | TEXT (DEFAULT NULL) | 자유 서식 사유(감사 전용). 전이 이력의 사유와 내림 시 억제 장부의 억제 사유에 함께 실린다. |

- **무엇이 변하나**: 모든 갈래에 앞서 트랜잭션 스코프 설정값 세 개를 심는다 — 행위자 이름, 원인 코드(approved→approve · validated→quarantine_release · published→publish · hidden→hide · draft→demote · 그 외→unattributed), 사유. 전이 이력 표(view_status_transition)를 채우는 포착 트리거가 이 값을 읽으므로, 심지 않으면 사람의 판단이 파이프라인 자동 전이와 뭉개진다.

승인 갈래(approved): materialized_view의 status를 approved로, approved_at을 현재 시각으로 쓴다. 대상은 활성 포인터가 가리키는 판이면서 status가 validated이고 전방 누출 검역 플래그가 서지 않은 행뿐이다. 이 UPDATE는 서브트랜잭션 안에서 돌고, 전이한 행 수가 요청한 뷰 수와 다르면 batch_atomic_mismatch 예외로 서브트랜잭션을 굴려 UPDATE와 그에 딸린 이력 행까지 함께 없앤다. 번역 키(lang이 en이 아닌 키)에는 원어(EN) 동반 승인이 붙는다 — 요청에 없는 EN 형제 활성 판이 검역 없는 validated면 함께 approved로 올리고(이미 승인·게시된 형제는 무변화), 전이가 끝난 뒤 요청된 번역 키마다 EN 형제가 approved·published 중 하나가 아니면 '동반 승인 불가 — 원어(EN) 형제 뷰가 승인 가능 상태가 아니다: %' 예외로 전량 롤백한다(원어가 미승인인 번역이 게시되는 통로를 닫는다). EN 승인은 KO에 영향이 없고, 동반 전이분은 반환과 원자성 산식에 세지 않는다.

검역 해제 갈래(validated): status를 validated로, 전방 누출 플래그를 false로 내리고 released_by에 행위자, released_at에 현재 시각을 찍는다. 대상은 활성 판이면서 status가 draft이고 검역 플래그가 서 있으며 게이트 ①·② 를 모두 통과한 행이다. 요청 뷰 사유의 delta 집합과 겹치는 사유를 가진 같은 작품의 다른 draft 활성 판도 같은 가드로 함께 해제한다 — 검역의 원인이 뷰가 아니라 delta라서다(실측 delta 1건 → 6뷰). 동반 해제분은 반환에 실리지 않고 전이 이력에만 같은 귀속으로 남는다.

게시 마킹 갈래(published): status를 published로, published_at을 현재 시각으로, 판 축 게시 스탬프(version_published_at)는 비어 있을 때만 현재 시각으로 채운다(이미 있으면 최초 값을 지킨다). 대상은 활성 판이면서 status가 approved이고, 해제되지 않은 억제 행이 없는 뷰다.

내림 갈래(hidden): status를 hidden으로 바꾼다(게시 시각 계열 열은 손대지 않는다). 대상은 활성 판이면서 status가 published이거나, status가 draft·validated·approved인데 published_at이 남아 있는 행이다 — 재생성된 게시본이 상태를 걸어 올라가는 동안에도 계속 서빙되기 때문에 그 세 칸까지 내림 대상이다. 같은 문장에서 view_suppression에 억제 행을 INSERT한다(4튜플 · 억제 시각 · 억제자 · 사유, 충돌 시 아무것도 하지 않음 = 이미 억제 중).

반려 강등 갈래(draft): status를 draft로 바꾼다. 대상은 활성 판이면서 status가 validated 또는 approved인 행이다.

어느 갈래든 실제로 상태가 달라진 행마다 전이 이력에 한 행이 트리거로 쌓인다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐 → '행위자 이름은 필수다(판정자 감사)' 예외. 판정자를 남기지 않는 전이는 감사에서 자동 전이와 구분되지 않는다.
  - target_status가 approved·validated·published·hidden·draft 어디에도 안 들면 → 'unknown target_status: %' 예외.
  - 번역 키 승인에서 원어(EN) 형제가 승인 가능 계열이 아니면(미승인·검역·행 부재·내림) → '동반 승인 불가 — …' 예외. 핸들러 밖이라 삼켜지지 않는다 — 함수 실패로 동반 전이·본 전이가 전부 롤백된다.
  - 일괄 승인에서 전이 행 수가 요청 뷰 수와 다르면(부적격 행이 섞였거나 같은 4튜플이 중복 요청됐거나 경합이 낀 경우) 내부 batch_atomic_mismatch 예외로 그 UPDATE를 통째로 굴린다. 이 예외는 함수 밖으로 새지 않고 빈 반환으로 바뀐다 — 호출자는 「한 건도 승인되지 않았다」를 빈 목록으로 받는다.
  - 그 밖의 부적격은 예외가 아니라 0행 거부다 — 활성 판이 아닌 판을 찍은 요청, 상태 자격이 안 맞는 뷰(예: draft를 approved로), 검역 플래그가 선 뷰의 승인, 게이트 미통과 뷰의 검역 해제, 억제 중인 뷰의 게시 마킹, 게시 이력이 없는 뷰의 내림. 전부 반환 목록에서 빠지는 형태로만 나타난다.
- **반환**: 실제로 상태가 전이한 뷰의 4튜플(작품·경계 회차·언어·블록 종류) 집합이다 — 요청 키 분량만이고, 동반 승인·동반 해제로 함께 바뀐 뷰는 담기지 않는다. 실패분은 담기지 않으므로 어드민은 반환에 없는 요청 건을 검수 큐 재조회로 다시 식별한다. 일괄 승인 갈래만은 전량 성공 아니면 빈 집합 둘 중 하나다.
- **저장 뒤 파급**: 내림은 억제 장부에 남아 승격 큐와 서빙 정리 패스가 그 뷰를 계속 제외한다 — 재생성이 몇 번 돌아도 4튜플에 매인 억제는 살아 있고, 해제는 별도 명령이 있어야 한다. 게시 마킹은 그 작품의 게시 상한을 움직여 사용자에게 열리는 회차를 바꾸고, 이때 처음 찍히는 판 축 게시 스탬프가 나중에 그 판으로 되돌릴 자격을 만든다. 검역 해제는 해제자 기록을 남겨 검역 정탐 라벨 수확 채널에 실린다. 모든 갈래의 전이는 이력 표(v_view_transition)에 쌓인다.

**예시 — 1화 요약 뷰 2언어를 일괄 승인한다**

```sql
SELECT * FROM contract.promote_views(
  '[{"anime_id":21,"boundary_n":1,"lang":"ko","block_type":"episode-summary"},
    {"anime_id":21,"boundary_n":1,"lang":"en","block_type":"episode-summary"}]'::jsonb,
  'approved', '김민우');
```
성공하면 전이된 4튜플 2행이 반환된다. 둘 중 하나라도 validated가 아니면 전체가 롤백되고 빈 결과가 온다 — 실패분은 `v_review_queue`를 다시 읽어 확인한다.

**예시 — 검역 걸린 뷰를 원작 대조 후 해제한다**

```sql
SELECT * FROM contract.promote_views(
  '[{"anime_id":21,"boundary_n":3,"lang":"ko","block_type":"world-memo"}]'::jsonb,
  'validated', '김민우', '원작 대조 완료 — 미래 암시 아님');
```
게이트 통과 기록을 함수가 재확인한 뒤 해제와 동시에 validated로 전이하고 해제자·시각을 남긴다.

#### `confirm_quarantine_hold` — 검역 유지 확인

**화면에서 (예상)** — /animes/$animeId/$tab 블록 뷰 탭 · 인스펙터 「사람-필수 검역 판정」 영역 — 목업은 상태 유지 promote_views 호출로 흉내 낸다 「검역 유지 확인」

**언제 쓰나** — 검역에 걸린 뷰를 어드민이 열어 보고 「기계 판단이 맞다 — 이건 정말 앞선 회차 내용이 샜다」고 확인할 때 쓴다. 검역 해제(promote_views의 validated 갈래)와 정확히 반대 결론이며, 판단은 내리되 뷰는 계속 격리 상태로 둔다.

첫째, 상태를 전혀 옮기지 않고 확인자·확인 시각 스탬프만 남긴다 — 격리 유지가 목적이므로 상태를 바꿀 이유가 없고, 그 대신 「사람이 보고 동의했다」는 사실이 검역 판정의 정탐 라벨로 수확된다. 둘째, 활성 포인터가 가리키는 판에만 스탬프를 찍는다. 지나간 판에 붙으면 라벨이 지금 검수 중인 산출이 아니라 물려 둔 판에 쌓여 수확 채널이 조용히 어긋난다.

```sql
CREATE OR REPLACE FUNCTION contract.confirm_quarantine_hold(
    view_keys JSONB,
    actor_name TEXT
) RETURNS TABLE(anime_id BIGINT, boundary_n INT, lang TEXT, block_type TEXT)
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `view_keys` | JSONB | 확인 대상 뷰 4튜플 객체의 배열(anime_id·boundary_n·lang·block_type). |
| `actor_name` | TEXT | 검역 유지를 확인한 어드민 이름(필수). 기본값이 없는 필수 파라미터로 뷰 행의 확인자 열에 그대로 실린다. |

- **무엇이 변하나**: materialized_view의 quarantine_confirmed_by에 앞뒤 공백을 걷은 행위자 이름을, quarantine_confirmed_at에 현재 시각을 쓴다. 상태 열은 손대지 않으므로 전이도 이력 행도 생기지 않는다(격리 그대로 유지). 대상은 요청한 4튜플 중 활성 포인터가 가리키는 판이면서 전방 누출 검역 플래그가 서 있는 행뿐이다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐 → '행위자 이름은 필수다(확인자 감사)' 예외. 확인 스탬프는 누가 봤는지가 값의 전부라 익명 확인은 의미가 없다.
  - 검역 대상이 아닌 뷰(전방 누출 플래그가 서지 않은 행)는 예외 없이 0행 거부 — 반환 목록에서 빠진다.
  - 활성 판이 아닌 판을 찍은 요청도 0행 거부다.
- **반환**: 실제로 확인 스탬프가 찍힌 뷰의 4튜플 집합. 요청했는데 반환에 없는 건은 이미 검역이 풀렸거나 그 판이 더는 활성이 아닌 경우다.
- **저장 뒤 파급**: 상태가 바뀌지 않으므로 게시·승격 쪽으로는 아무 파급이 없다 — 뷰는 계속 격리되어 사용자에게 나가지 않는다. 파급은 품질 축으로 간다: 확인 스탬프가 검역 판정의 정탐 라벨이 되어, 게이트가 과하게 잡고 있는지 제대로 잡고 있는지를 나중에 되돌아볼 근거가 된다.

**예시 — 검역을 풀지 않기로 판단하고 확인만 남긴다**

```sql
SELECT * FROM contract.confirm_quarantine_hold(
  '[{"anime_id":21,"boundary_n":3,"lang":"ko","block_type":"world-memo"}]'::jsonb, '김민우');
```
상태는 draft 그대로이고 확인자·확인 시각만 찍힌다 — "검역이 맞았다"는 판정의 명시 기록이다.

### 4.2 명령 적재·취소

#### `enqueue_review_command` — 검수 명령 적재

**화면에서 (예상)** — /animes/$animeId/$tab 블록 뷰 탭 · 인스펙터 명령 영역과 명령 적재 모달(block_regen·delta_correct·retranslate·soft_hide) 「블록 재생성 / 반려·교정 명령 → 명령 적재」 / /animes/$animeId/$tab 글로서리 탭 · 등재 표 행 끝 버튼(glossary_correct) 「명령 적재(행별)」 / /animes/$animeId/$tab 삽입곡 링크 탭 · 후보 행 버튼(song_link_confirm·song_link_reject) 「승인 / 반려」

**언제 쓰나** — 어드민이 검수 중 발견한 문제를 파이프라인이 고치도록 명령으로 적재할 때 쓰는 단일 통로다. 블록을 다시 생성하게 하거나, 번역을 다시 시키거나, 추출된 값·용어 표기·회차 매핑을 직접 교정하거나, 보강 후보를 채택·기각하거나, 삽입곡 링크를 승인·기각하거나, 자막 부재를 확정하거나, 소프트 내림·해제를 기록할 때 부른다. 즉시 집행되는 것이 아니라 다음 잡이 읽어 갈 지시를 남기는 일이다.

첫째, 명령 유형마다 대상 키와 교정값의 형태를 이 자리에서 전부 검증한다 — 파이썬 검증(contracts.enums)과 의미가 같은 규칙을 SQL에도 둬서, 어느 경로로 들어오든 형태가 깨진 명령이 표에 앉지 못하게 한다. 둘째, 재생성형 수리 지침(instruction)을 감사 사유(reason)와 분리한다. 지침만 재생성 프롬프트의 지정 슬롯에 실리고 사유는 감사에만 남는다 — 둘을 합치면 감사 축이 그대로 프롬프트 주입 표면이 된다. 셋째, 적재 시점의 현재값을 스냅샷으로 함께 박아 나중에 「무엇을 무엇으로 고쳤나」가 명령 행 하나로 읽히게 한다.

```sql
CREATE OR REPLACE FUNCTION contract.enqueue_review_command(
    command_type TEXT,
    target_key JSONB,
    correction JSONB DEFAULT NULL,
    reason TEXT DEFAULT NULL,
    actor_name TEXT DEFAULT NULL,
    instruction TEXT DEFAULT NULL
) RETURNS UUID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `command_type` | TEXT | 명령 유형(13종). 이 값이 대상 키 형태·교정값 규칙·수리 지침 허용 여부를 전부 가른다. |
| `target_key` | JSONB | 명령이 가리키는 대상. 유형에 따라 뷰 4튜플, {entity_id,lang}, {candidate_id}, {anime_id,source,entry,file}, {anime_id,source,source_key}, {anime_id,source,episode_ordinal}, {link_id} 또는 {anime_id,song_key,platform} 중 하나다. |
| `correction` | JSONB (DEFAULT NULL) | 고칠 값. 유형별로 필수 키가 다르고(display_ko · ordinal · url 등), 교정을 갖지 않는 유형에서는 반드시 비어 있어야 한다. |
| `reason` | TEXT (DEFAULT NULL) | 자유 서식 사유(감사 전용 · 불변). 프롬프트에는 절대 실리지 않는다. |
| `actor_name` | TEXT (DEFAULT NULL) | 명령을 적재한 어드민 이름. 계약상 필수이지만 앞선 파라미터에 기본값이 있어 문법상 기본값을 달고, 본문에서 비어 있음을 거부한다. |
| `instruction` | TEXT (DEFAULT NULL) | 재생성형 전용 수리 지침(블록 재생성·재번역만). 공백은 미지정으로 접히며, 재생성 프롬프트의 지정 슬롯에 실리는 유일한 자유 서식 값이다. |

- **무엇이 변하나**: review_command에 행 하나를 INSERT한다 — 새로 생성한 UUID 명령 번호, 해소된 작품 번호, 명령 유형, 대상 키, 교정값, 사유, 앞뒤 공백을 걷은 행위자 이름, 적재 시점 스냅샷(prior), 수리 지침, 소화 여부 false, 현재 시각.

작품 번호는 대상 키에 anime_id가 있으면 그 값을, 없으면 역산한다 — 용어 교정은 glossary_entry에서, 보강 후보 채택·기각은 enrichment_candidate에서, 삽입곡 링크 명령은 song_link에서 조회한다.

적재 시점 스냅샷은 유형별로 그 명령이 실제로 고칠 열이 사는 표에서 뜬다 — 용어 교정은 한국어 표기·매칭 단계·출처, 자막 매핑 교정은 붙어 있던 통산 회차와 출처(아직 아무 통산도 안 붙었으면 자막 매핑 이슈 표에서 미해결 여부), 소스 매핑 교정은 통산 회차와 출처, 보강 후보는 상태, 삽입곡 링크는 상태와 URL(수기 신규는 그 곡·플랫폼에 서 있던 최신 행). 대상 행이 없으면 스냅샷은 NULL로 남긴다 — 「없었다」를 빈 객체로 위장하면 조회 실패와 구분되지 않는다.

수리 지침은 앞뒤 공백을 걷고 빈 문자열이면 「미지정」(NULL)으로 접는다. 표에도 같은 규칙의 제약이 서 있다(지침이 있으면 공백이 아니어야 하고 재생성형 유형이어야 한다).
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐 → '행위자 이름은 필수다(판정자 감사)' 예외.
  - command_type이 허용 13종(block_regen · delta_correct · soft_hide · soft_hide_release · retranslate · glossary_correct · enrich_promote · enrich_reject · mapping_correct · song_link_confirm · song_link_reject · source_mapping_correct · subtitle_absence_confirm) 밖 → 'command_type 무효: %'.
  - 재생성형(block_regen · retranslate)이 아닌 유형에 수리 지침을 실으면 → '…은 수리 지침을 갖지 않는다(재생성형 전용 — 값 교정은 correction이 담는다)'. 값 교정은 고칠 값을 교정값이 정확히 담고 있어 자유 서식 지시가 낄 자리가 없다.
  - 뷰 대상 유형(block_regen · delta_correct · retranslate · soft_hide · soft_hide_release)의 대상 키에 4튜플이 다 없으면 → '… target_key 4튜플 필수(anime_id,boundary_n,lang,block_type)'.
  - 대상 키의 lang이 en·ko 밖 → '… target_key.lang enum 위반'. (용어 교정도 같은 검사를 받는다.)
  - 대상 키의 block_type이 블록 10종(episode-summary · character-graph · season-summary · clue-board · timeline · music-releases · world-memo · battle-record · deduction-board · ability-table) 밖 → '… target_key.block_type enum 위반'.
  - glossary_correct의 대상 키에 entity_id·lang이 없으면 → 'glossary_correct target_key {entity_id,lang} 필수'.
  - enrich_promote·enrich_reject의 대상 키에 candidate_id가 없으면 → '… target_key {candidate_id} 필수'.
  - mapping_correct의 대상 키에 anime_id·source·entry·file이 없으면 → 'mapping_correct target_key {anime_id,source,entry,file} 필수'.
  - source_mapping_correct의 대상 키에 anime_id·source·source_key가 없으면 → 'source_mapping_correct target_key {anime_id,source,source_key} 필수'(자막 교정과 달리 소스측 식별이 2값이 아니라 1값이다).
  - subtitle_absence_confirm의 대상 키에 anime_id·source·episode_ordinal이 없으면 → 'subtitle_absence_confirm target_key {anime_id,source,episode_ordinal} 필수'(확정 대상이 파일이 아니라 회차다).
  - song_link_reject의 대상 키에 link_id가 없으면 → 'song_link_reject target_key {link_id} 필수'.
  - song_link_confirm의 대상 키가 {link_id}도 {anime_id,song_key,platform}도 아니면 → 'song_link_confirm target_key는 {link_id} 또는 {anime_id,song_key,platform}이다'. 수기 신규 형태에서 platform이 youtube·spotify 밖이면 → 'song_link_confirm target_key.platform enum 위반'.
  - song_link_confirm 중 후보 승인 형태({link_id})에 교정값을 실으면 → 'song_link_confirm(후보 승인)은 correction을 갖지 않는다'.
  - song_link_confirm 중 수기 신규 형태에 교정값의 url이 없으면 → 'song_link_confirm(수기 신규) correction {url} 필수'.
  - 교정값을 갖지 않는 유형(block_regen · soft_hide · retranslate · enrich_promote · enrich_reject · song_link_reject · subtitle_absence_confirm · soft_hide_release)에 교정값을 실으면 → '…은 correction을 갖지 않는다(계약: NULL)'.
  - glossary_correct의 교정값에 display_ko가 없으면 → 'glossary_correct correction {display_ko} 필수'.
  - mapping_correct·source_mapping_correct의 교정값에 ordinal이 없으면 → '… correction {ordinal} 필수'.
  - delta_correct의 교정값이 NULL이면 → 'delta_correct correction 필수'. 교정값이 형태 판정표(아래 명령 13종의 delta_correct 절)에 어긋나면 → 'delta_correct 형태 위반: …' — 이 고정 머리말로 시작하는 거절은 전부 형태 거절이라 어드민 서버가 머리말 하나로 400을 가른다. 그 사실·항목이 지금 있는가(존재·낡음)는 적재가 보지 않는다 — 소화 몫이다.
  - 작품 번호를 역산할 수 없으면(대상 키에도 없고 백킹 조회도 비면) → 'anime_id 해소 불가: % %'.
- **반환**: 새로 적재된 명령의 UUID 번호. 어드민은 이 번호로 그 명령을 추적하고, 소화 전이라면 이 번호로 취소한다.
- **저장 뒤 파급**: 적재된 명령은 후속 증분 잡이 명령 소화 모드로 읽어 처리한다 — 적재 자체가 집행은 아니다. 재생성형 명령은 그 잡에서 블록을 다시 만들게 하고, 수리 지침은 그 재생성 1회에만 실리며 산출의 재사용 해시 축에는 각인되지 않는다(같은 지침을 다시 쓰려면 다시 적재한다). 지침을 실은 산출도 마스킹·전방 누출 게이트를 그대로 다시 통과해야 한다 — 어드민 문장은 게이트를 거치지 않은 원문이라 기존 방벽이 최종 관문으로 남는다. 자막 확정 2종(mapping_correct·subtitle_absence_confirm)만은 잡 유형과 무관하게 매핑 검증 단계 진입 전에 먼저 소화되는 예외다.

**예시 — 세계관 용어 표기를 교정한다(해병대 → 해군)**

```sql
SELECT contract.enqueue_review_command(
  'glossary_correct', '{"entity_id":"21:term:marines","lang":"ko"}'::jsonb,
  '{"display_ko":"해군"}'::jsonb, '세계관 설정상 해군이 맞다', '김민우');
```
명령 id(UUID)가 반환되고, 적재 시점의 현재 표기가 전 값으로 스냅샷된다. 다음 증분 잡이 소화하면 표기가 바뀌고 해당 뷰들이 재물질화된다.

**예시 — 전투 카드가 비었으니 지침을 실어 재생성시킨다**

```sql
SELECT contract.enqueue_review_command(
  'block_regen', '{"anime_id":21,"boundary_n":1,"lang":"ko","block_type":"battle-record"}'::jsonb,
  NULL, '전투 기록이 비어 있음', '김민우',
  '1화의 첫 전투가 카드로 잡히지 않았다 — 전투 축으로 다시 추출할 것');
```
여섯 번째 인자(수리 지침)는 재생성형에만 허용되며 그 재생성 1회의 프롬프트에 실린다. 값 교정 유형에 지침을 실으면 적재가 거부된다.

##### 명령 13종

`command_type`별로 대상 키·교정값의 형태가 고정돼 있고, 형태가 틀리면 적재 시점에 거부된다. `reason`은 감사 전용 자유 서식이라 소화는 읽지 않는다 — 기계가 소화하는 값은 `correction`(교정값)과 `instruction`(재생성 지침)뿐이다.

###### `block_regen` — 블록 재생성

- **언제**: 검수 큐 화면에서 특정 뷰 한 장(작품·경계 회차·언어·블록)의 산출이 못 쓸 수준이라고 판단해 그 판을 다시 뽑게 할 때 쓴다. 반경은 지목한 뷰 하나이며 같은 경계·같은 블록의 다른 언어는 건드리지 않는다. 사실 자체가 틀린 경우(값 교정)나 번역만 나쁜 경우는 각각 delta_correct·retranslate가 맞고, 이 명령은 뷰층 재생성(접기·해소·게이트·번역·조립·심판을 다시 태움)이지 회차 재추출이 아니다.
- **target_key**: 뷰 4튜플 {anime_id, boundary_n, lang, block_type} — anime_id는 작품 식별자(정수), boundary_n은 스포일러 경계 회차(그 판이 몇 화까지 아는가), lang은 en·ko 중 하나, block_type은 블록 10종(episode-summary, character-graph, season-summary, clue-board, timeline, music-releases, world-memo, battle-record, deduction-board, ability-table) 중 하나. 네 키 결손·lang·block_type 어휘 위반은 적재 함수가 거부한다. 소화 시점에도 명령의 anime_id가 그 잡의 작품과 다르면 거부한다.
- **correction**: 없음(NULL 강제) — 값을 고치는 명령이 아니라 다시 뽑으라는 요청이라 교정 페이로드가 성립하지 않는다. NULL이 아니면 적재 함수가 거부한다.
- **instruction**: 허용한다. 어드민이 무엇이 잘못됐는지 적는 자유 서식 수리 지침으로, 그 재생성 1회에만 재생성 프롬프트의 지정 슬롯에 실린다(산출 재사용 해시에 각인되지 않으며, 같은 지침을 다시 쓰려면 다시 적재한다). 감사 사유와는 다른 열이다 — 사유는 감사 전용 불변이고 지침만 프롬프트로 간다. 공백만 적으면 미지정으로 접힌다. 지침을 실은 산출도 마스킹·전방 누출 게이트를 그대로 통과해야 한다.
- **소화**: 소화 주체는 물질화 슬라이스이고, 시점은 증분 잡의 명령 소화(노드 루프 앞)다. 소화는 표식까지다 — 그 뷰의 재생성 예약(저장 입력 해시를 그 뷰에 한해 미상으로 만든다) + 재물질화 후보 진입(전 뷰 훑기 요청) + 승계 불가 선언 셋을 한 자리에서 남기고, 실제 재생성은 같은 잡의 물질화 단계가 한다. 예약된 뷰는 해시 비교에서 재생성으로 갈리고 존재 검증도 통과하지 못해 러너가 실제로 다시 태우며, 예약은 그 뷰가 다시 쓰이는 순간 풀린다. 재생성본은 사람이 보지 않은 기계 산출이라 승인 상태를 물려받지 못하고 승인 대기로 올라간다. 지목한 경계 회차가 이번 잡의 실효 구간 밖이면 그 회차를 잡 실행 대상으로 편입한다. 산출된 적 없는 뷰는 명시 거부라 그 명령만 미소화로 남고 관측 마커가 뜬다. 소화 완료 마킹은 물질화 단계를 통과한 뒤로 미룬다.
- **전 값 스냅샷**: 없음

###### `retranslate` — 번역 재실행

- **언제**: 검수 큐 화면에서 한글 뷰의 번역 자체가 문제일 때(표기·어투·오역) 그 뷰의 번역만 다시 하게 할 때 쓴다. 원어(en) 뷰에는 무효화할 번역이 없어 대상이 아니다.
- **target_key**: 뷰 4튜플 {anime_id, boundary_n, lang, block_type} — block_regen과 같은 형태다. lang이 en이면 적재는 통과하지만 소화에서 「원어 뷰에는 무효화할 번역이 없다」로 명시 거부된다(실효 대상은 ko 뷰).
- **correction**: 없음(NULL 강제) — NULL이 아니면 적재 함수가 거부한다.
- **instruction**: 허용한다. block_regen과 같은 규칙이다 — 자유 서식 수리 지침이 그 재번역 1회에만 프롬프트에 실리고, 감사 사유와 분리되며, 공백은 미지정으로 접히고, 게이트 재검은 그대로 걸린다.
- **소화**: 소화 주체는 물질화 슬라이스, 시점은 증분 잡의 명령 소화(노드 루프 앞)다. 번역 캐시의 키는 원문 문자열이고 무효화 축이 언어·모델·프롬프트 버전이라 뷰 축이 없으므로, 네임스페이스를 통째로 비우지 않고 그 뷰에 실린 문자열에 걸린 항목만 걷어낸다(대상 언어 뷰의 문장과 같은 좌표 원어 뷰의 문장을 양방향으로 대조). 이어서 block_regen과 같은 재생성 예약·후보 진입·승계 불가 선언을 남긴다 — 무효화만으로는 뷰에 닿지 않기 때문이다. 캐시는 공유 자산이라 걷어낸 문자열은 다른 뷰가 다음에 물질화될 때 함께 새로 번역된다. 소화 완료 마킹은 물질화 통과 뒤다.
- **전 값 스냅샷**: 없음

###### `delta_correct` — 값 교정(근원 사실 · 게시본 직접)

- **언제**: 검수 화면의 카드에 실린 값이 틀렸을 때 그 카드를 지목해 고칠 때 쓴다. 다시 뽑는 명령이 아니라 사람이 쓴 값을 넣는 명령이라, 결과가 사람 해소분으로 잡혀 재승인 없이 이어질 수 있다(이미 승인을 거친 뷰였을 때 — 승계 판정의 대상이 그쪽이다). 고치는 대상이 둘로 갈린다 — **사실 자체가 틀렸으면**(인물 관계·연표 항목의 필드 등) 근원 교정을, **이 판의 이 문장만 손보면 되면**(오기·어색한 표현) 뷰 직접 교정을 쓴다. 어느 쪽인지는 교정값의 형태가 말한다.
- **target_key**: 뷰 4튜플 {anime_id, boundary_n, lang, block_type}. 한 뷰는 여러 사실이 접힌 결과라 이 키만으로는 어느 자리인지 정해지지 않는다 — 대상은 correction이 지목한다.
- **correction**: 필수. 형태는 적재 함수가 소화기 판정표 그대로 검사한다(파이썬 거울 `contracts.enums.validate_delta_correction` — 같은 표). 받는 키는 {fold_key, corrected_fields, episode_ordinal, fact_path, view_path, remove, item_digest}이고 이 밖의 키는 거부한다(오타 키가 조용히 무시되면 어드민은 교정이 반영된 줄 안다). 기전은 **fold_key(근원 사실) 대 view_path(뷰 직접 교정)의 키 존재**로 갈리며, 둘이 함께 오거나 둘 다 없으면 거부한다. 갈래는 여섯이다.

  | 갈래 | 키 집합 | 대상 |
  |---|---|---|
  | 이 뷰만 고치기(뷰 직접 교정) | `view_path, corrected_fields` | 지목한 뷰 한 장의 게시본 자리 |
  | 값 교정(블록 뷰 카드) | `fold_key, corrected_fields` + 선택 `episode_ordinal`·`fact_path`·`item_digest` | 그 키 사실의 payload 자리(경로 생략 = 최상위). 회차 생략 = 경계 이하에서 그 키가 사는 최신 회차 |
  | 항목 고치기(사실 목록) | `fold_key, corrected_fields, episode_ordinal, fact_path, item_digest` | 그 회차 사실의 항목 원소 하나 — 지문으로 찾는다 |
  | 대상 전체 삭제(카드 삭제) | `fold_key, remove: true` | 대표로 묶인 저장 키 전부, 대상 키 경계 이하 전 체인 |
  | 회차 사실 삭제 | `fold_key, remove: true, episode_ordinal` | 그 회차 체인의 정확한 저장 키 사실 |
  | 항목 삭제 | `fold_key, remove: true, episode_ordinal, fact_path, item_digest` | 그 회차 사실의 항목 원소 하나 |

  - **갈래별 의미**: corrected_fields는 지정한 필드만 얕게 덮는다(나머지 필드는 그대로). episode_ordinal은 그 회차 체인을 명시로 고른다 — 대상 키 경계를 넘는 회차는 소화가 거부한다. 대상 전체 삭제는 키를 실은 경계 이하 전 체인에 그 키를 뺀 교정판을 쌓는다(물리 삭제 아님·경계 밖 체인은 손대지 않는다). 활성에 없는 키는 이미 지워진 것이라 무변화 성공이고, 어느 판에도 없던 키는 오기라 거부한다. 뷰만 지우는 기전은 없다 — 삭제는 언제나 원천 사실까지다. 이미 그 값이면 새 판을 쌓지 않고 성공으로 닫는다.
  - **형태 검사**(어긋나면 'delta_correct 형태 위반: …'): correction은 비지 않은 객체 · 모르는 키 거절 · fold_key와 view_path 중 정확히 하나 · view_path는 문자열(빈 값 = 본문 최상위)이고 근원 사실 전용 키(episode_ordinal·fact_path·remove·item_digest)와 섞이지 않음 · fold_key는 비지 않은 문자열 · episode_ordinal은 1 이상의 정수(참거짓·실수 거절) · fact_path는 문자열 · item_digest는 64자 소문자 16진이고 비지 않은 fact_path와 함께 · remove는 정확히 true이고 corrected_fields와 섞이지 않음 · 항목 삭제(remove + fact_path)는 episode_ordinal·item_digest가 함께 오고 경로 끝 마디가 배열 번호 · 삭제는 재개전 접미 키(`#`)를 받지 않음 · 삭제가 아니면 corrected_fields는 비지 않은 객체이고 키가 비지 않은 문자열.
  - **항목 지문(`item_digest`)**: 저장 원소의 `jsonb::text`를 UTF-8 sha256 16진으로 낸 값이다 — `v_delta_fact.item_digests`의 그 경로 `full`을 그대로 싣는다(화면이 계산하지 않는다). 경로는 payload 어느 깊이든 배열 안 객체의 자리이고 배열 원소는 번호로 적는다(`characters.0.relations.2`). 소화는 지문으로 원소를 찾는다: 그 경로 원소의 지문이 같으면 그 자리, 아니면 같은 규칙 경로(숫자 마디를 뺀 경로)의 원소 중 지문이 같은 첫 원소, 아니면 과거 판에서 그 지문의 원소를 찾아 자기 필드 지문(`own`)이 같은 지금 원소(자손만 바뀐 조상) — 순서가 바뀌거나 앞 항목이 지워져도 엉뚱한 원소를 고치지 않는다.
  - 두 경로 모두 어드민이 만드는 값이 아니라 표면이 준 값을 되돌려 싣는다 — 블록 뷰 카드는 `v_review_card_target`(view_path·fold_key·fact_path·sources)에서, 사실 목록은 `v_delta_fact`(fold_key·episode_ordinal·item_digests)에서. 블록 검수 화면은 근원 교정·카드 삭제를 두 언어 뷰 모두에서 받되 대상 키는 원어 뷰이고, 접기 키·사실 경로·회차·항목 지문은 어드민 서버가 화면이 지목한 카드(와 고른 회차 사실)로 다시 읽어 채운다(카드 삭제의 대상 경계는 작품 진행 회차). 사실 목록의 대상 전체 삭제는 대상 경계를 진행 회차와 그 대상의 마지막 활성 회차 중 큰 값으로 잡는다.
  - 근원 사실 명령의 `fold_key`는 늘 **저장 키**다(대표 키가 아니다). 대표로 묶인 다른 저장 키까지 지우는 것은 대상 전체 삭제뿐이다.
- **instruction**: 허용하지 않는다 — 고칠 값을 correction이 이미 정확히 담고 있어 자유 서식 지시가 낄 자리가 없다. 값을 실어 보내면 적재 함수가 거부한다(소화는 correction만 읽는다).
- **소화(근원 사실 교정)**: 소화 주체는 물질화 슬라이스, 시점은 증분 잡과 「사실만 반영」(`fact_apply`) 잡의 명령 소화(노드 루프 앞)다 — 「사실만 반영」은 근원 사실 갈래(correction에 fold_key가 있는 명령)만 소화하고 뷰 직접 교정은 건드리지 않는다. 사실 저장은 추가 전용이라 기존 행을 고쳐 쓰지 않고, 활성 버전의 사실 전량을 그대로 실으면서 대상만 고친(지운) 새 버전을 그 체인에 얹는다(출처 표시는 사람 교정). 활성 포인터가 새 버전으로 넘어가 입력 해시 성분이 달라지므로 다음 조립에서 재물질화가 별도 표식 없이 자연히 발화한다(「사실만 반영」은 뷰를 쓰지 않고 다시 만들어질 뷰만 기록한다 — `v_view_rebuild_pending`). 같은 잡 안에서는 같은 사실 묶음의 고치기를 삭제보다 먼저, 얕은 경로부터, 그다음 적재 순으로 소화한다.
  - **재소화 판정**: 원천 사실 명령이 쌓은 판에는 그 명령 번호가 남는다(`delta_version.source_command_id` — 추출·보강·수집·다른 명령의 판은 비어 있고 이어받지 않는다). 소화 때 대상 체인에 이 명령 번호의 판이 이미 있으면 다시 쌓지 않고 무변화 성공으로 닫는다 — 같은 값의 원소가 여럿이거나 부모를 고친 뒤의 자식 고치기라도 이미 반영된 명령을 두 번 적용하지 않는다. 대상 전체 삭제는 번호가 있는 체인은 건너뛰고 남은 체인만 쌓는다. 번호가 없는 옛 판의 재전달만 값으로 가른다(고치기: 과거 판에서 찾은 원소에 필드를 합친 결과가 지금 있으면 무변화 성공, 삭제: 과거에 있던 원소와 같은 정체가 지금 없으면 무변화 성공, 아니면 거절).
  - **배열 하한**: 주 항목 배열(인물 `characters`·요약 카드 `summaryBase`·단서 `clue`·사건 `timeline`·설정 `worldMemo`·전투 `battle`·능력 행 `rows`·곡 `music`)은 1개 아래로 줄지 않는다 — 마지막 원소를 지우는 항목 삭제는 `ItemRemovalBelowBound`로 거절된다(회차 사실 삭제로 지운다). 그 밖의 배열(관계·세부 항목 등)은 비워도 된다. 접기 키는 저장 값이 정본이라 첫 원소를 지워도 다시 짓지 않는다.
  - **값 검사**: 고칠 칸은 필드 규칙(`v_delta_field_rule`)이 고칠 수 있다고 한 칸뿐이고 값이 그 규칙(허용 값·개수·빈 값)에 맞아야 한다 — 어긋나면 `FieldNotEditable`. 사실 목록 쓰기는 어드민 서버가 같은 규칙으로 먼저 거른다.
  - **거절**: 대상 사실 부재(`CorrectionTargetUnresolved`)·지문으로 원소를 못 찾음(`CorrectionItemStale`)·한 버전에 같은 키가 둘인 모호 상태(`CorrectionTargetAmbiguous`)·하한(`ItemRemovalBelowBound`)·규칙 밖(`FieldNotEditable`)은 명시 거부라 그 명령만 미소화로 남는다. 이때 거절 종류와 시각이 명령 행에 남고(`v_admin_activity.last_digest_failure`·`last_digest_failed_at` — 소화기가 거짓을 돌려준 경우는 `digest_returned_false`), 다음 소화가 성공하면 비워진다. 소화 완료 마킹은 물질화 통과 뒤다(「사실만 반영」은 그 잡의 기록 단계 뒤).
- **소화(뷰 직접 교정)**: 같은 주체·같은 시점이되 파급이 그 자리에서 끝난다. 활성 판의 게시본 payload에서 지목한 자리를 교정값으로 얕게 덮고 그 결과를 **새 판**으로 얹으며, 그 판에 사람 수정본 표시를 찍는다(`v_view_versions.admin_edited`·`v_review_queue.admin_edited`). 재물질화가 필요 없으므로 번역·심판이 돌지 않고 값이 소화 그 순간 게시본에 앉는다 — 재생성형 두 유형이 소화 시점에 예약만 남기고 실제 작업을 물질화 단계로 미루는 것과 갈리는 지점이다. 게이트(미공개 이름 마스킹)와 FE 계약 검증은 지나지 않는다(사람이 쓴 값이 그대로 나가는 것이 목적). 산출된 적 없는 뷰, 지목한 자리가 payload에 없는 경우는 명시 거부라 그 명령만 미소화로 남는다. 이미 그 값의 교정본이면 새 판을 쌓지 않고 성공으로 닫는다.
- **뷰 직접 교정의 보존과 되돌리기**: 대표 판이 사람 수정본이면, 명령 없는 재조립(원어 재물질화·번역 재조립)이 다른 산출을 내도 그 산출은 새 판으로만 쌓이고 대표 자리는 교정본에 남는다(`v_view_versions`에서 대표 판보다 번호가 큰 판으로 보인다). 새 판은 승인을 이어받지 않고 승인 대기(새 신호·게이트 실패면 draft)로 들어오며, 같은 산출의 판이 이미 있으면 또 쌓이지 않는다. 산출이 교정의 바탕 판(교정 직전의 마지막 파이프라인 판)과 같으면 새 판 없이 교정본이 그대로 남는다. 새 판을 대표로 올리는 것은 사람 몫이다 — 비게시 뷰는 판 선택으로, 게시 중 뷰는 판 선택이 거부되므로 `block_regen`으로 다시 뽑는다. 어드민이 그 뷰에 직접 건 `block_regen`(같은 좌표의 두 언어)·`retranslate`(대상 번역 뷰)는 교정을 대체한다(대표 자리까지 옮긴다). 번역의 원천은 원어 판의 기계 스냅샷이라 원어 교정은 번역에 실리지 않는다 — 원어·번역을 함께 고쳐야 한다. 되돌리려면 판 축의 기존 통로를 쓴다 — `rollback_view`로 교정 전 판으로 돌아가거나(교정 전 판이 게시된 적이 있을 때만 — 게시 이력 없는 판은 거부), 교정본이 게시 중이 아니면 판 선택으로 교정 전 판을 고르거나, `block_regen`으로 새로 뽑는다(교정을 대체한다).
- **반경 주의**: 뷰 직접 교정은 지목한 뷰 한 장만 고친다. 근원 사실은 그대로라 같은 사실이 실린 다른 경계 회차 뷰·반대 언어 뷰·다음 회차 뷰에는 옛 값이 남는다. 사실이 틀린 경우에 이 기전을 쓰면 같은 교정을 뷰마다 반복해야 하고 다음 회차에 또 나온다 — 그 경우는 근원 교정이 맞다.
- **전 값 스냅샷**: 없음

###### `soft_hide` — 내림(soft-hide)

- **언제**: 이미 나가 있는 게시본을 내려야 한다고 판단할 때 쓴다(검수·게시본 화면의 내림). 상태 이름이 아니라 게시 이력이 판정 기준이라, 재생성으로 상태가 되돌아간 뒤에도 계속 서빙되던 판까지 내림 대상이다.
- **target_key**: 뷰 4튜플 {anime_id, boundary_n, lang, block_type} — 내림은 블록 단위 판정이라 경계 단위로 잡지 않는다. 이 4튜플에는 판(버전) 축이 없어 재물질화가 새 판을 만들어도 억제가 계속 그 뷰를 가리킨다.
- **correction**: 없음(NULL 강제) — 값을 고치는 명령이 아니라 노출을 거두는 판정이다.
- **instruction**: 허용하지 않는다(재생성형 2종 전용). 값을 실어 보내면 적재 함수가 거부한다.
- **소화**: 집행은 소화보다 먼저 끝나 있다 — 어드민 쓰기 계약의 상태 전이 함수가 명령 적재와 같은 트랜잭션에서 뷰 상태를 hidden으로 전이하고 억제 장부에 활성 행(내린 사람·시각·사유)을 넣는다. 억제 장부가 「이 뷰는 내려져 있다」의 정본이라, 이후 게시 마킹 함수는 활성 억제가 있는 뷰를 통과시키지 않고 재생성이 몇 번 돌아도 내림이 유지된다. 파이프라인 소화기는 그 사실을 확인하고 명령을 닫기만 한다(등록이 없으면 실제로는 성공한 판단인데 잡마다 소화 실패 마커가 쌓여 진짜 미소화 명령이 묻힌다). 파급이 없으므로 소화 완료 마킹은 즉시다.
- **전 값 스냅샷**: 없음

###### `soft_hide_release` — 내림 해제 기록

- **언제**: 내려둔 뷰를 다시 내보내기로 판단할 때 쓴다(활성 억제 목록 화면). 해제도 명령으로 남아야 「누가 언제 내렸고 누가 언제 풀었나」가 같은 장부에서 읽힌다.
- **target_key**: 뷰 4튜플 {anime_id, boundary_n, lang, block_type} — 내림과 같은 대상 키다.
- **correction**: 없음(NULL 강제) — 억제를 거두는 명령이라 고칠 값이 없다.
- **instruction**: 허용하지 않는다(재생성형 2종 전용). 값을 실어 보내면 적재 함수가 거부한다.
- **소화**: 집행은 소화보다 먼저 끝나 있다 — 억제 해제 함수가 명령 적재와 같은 트랜잭션에서 그 뷰의 활성 억제 행에 해제 시각·해제자·해제 사유를 찍는다. 행은 지우지 않고 스탬프만 찍으므로 이력이 남고, 다시 내리면 새 행이 선다(활성 억제는 뷰당 최대 하나로 강제). 해제를 소화 시점으로 미루면 어드민이 푼 뒤에도 다음 잡이 돌 때까지 억제가 남아 명시 해제가 예약으로 바뀌므로 그렇게 하지 않는다. 파이프라인 소화기는 확인하고 명령을 닫기만 하며, 소화 완료 마킹은 즉시다.
- **전 값 스냅샷**: 없음

###### `glossary_correct` — 표기 교정

- **언제**: 글로서리 표면에서 한글 표기가 검수 필요로 뜬 등재(기계가 생성한 표기 등)의 표기를 확정 값으로 고칠 때 쓴다.
- **target_key**: {entity_id, lang} — entity_id는 글로서리 등재의 엔티티 식별자, lang은 en·ko 중 하나. 작품 식별자를 싣지 않으므로 적재 함수가 그 등재 행에서 작품을 역산한다(등재가 없으면 적재 자체가 거부된다).
- **correction**: {display_ko} 필수 — 확정할 한글 표기 값이다. 없으면 적재 함수가 거부한다.
- **instruction**: 허용하지 않는다(재생성형 2종 전용). 값을 실어 보내면 적재 함수가 거부한다.
- **소화**: 소화 주체는 처리 슬라이스이고, 시점은 증분 잡의 명령 소화(노드 루프 앞)다. 그 등재의 한글 표기 열을 교정값으로 갱신하고(수기 교정분은 이후 검수 표시를 켜지 않는다), 갱신에 성공한 경우에만 재물질화 장부에 전 뷰 훑기 트리거를 남긴다. 반경이 전 뷰인 이유는 사실 색인이 접기 키만 담아 「이 용어가 어느 뷰의 문장에 등장하는가」를 표현하지 못하기 때문이다 — 좁히면 옛 표기가 남는 뷰가 생긴다. 대상 등재가 없으면 소화 실패로 그 명령만 미소화로 남고 관측 마커가 뜬다. 소화 완료 마킹은 물질화 통과 뒤다.
- **전 값 스냅샷**: 그 등재의 적재 시점 값 {display_ko, match_stage, provenance} — 고치기 전 한글 표기, 그 표기가 어떤 매칭 단계에서 나왔는지, 산출 출처. 대상 행이 없으면 빈 객체로 위장하지 않고 비워 둔다.

###### `enrich_promote` — 보강 후보 승격

- **언제**: 보강 후보 큐에서 사람 판단 대기 중인 후보를 채택할 때 쓴다(자동 통과선을 못 넘었지만 사람이 보기에 맞는 사실).
- **target_key**: {candidate_id} — 보강 후보 식별자(UUID). 작품 식별자를 싣지 않으므로 적재 함수가 후보 행에서 작품을 역산한다(후보가 없으면 적재가 거부된다).
- **correction**: 없음(NULL 강제) — 후보 내용은 이미 후보 행에 있고 명령은 채택 판정만 담는다.
- **instruction**: 허용하지 않는다(재생성형 2종 전용). 값을 실어 보내면 적재 함수가 거부한다.
- **소화**: 소화 주체는 자막 보강 슬라이스이고, 시점은 증분 잡의 명령 소화(노드 루프 앞)다. 후보가 사람 대기 상태일 때만 그 내용을 사람 채택분 출처로 사실 체인에 추가하고(노출 회차는 그 후보의 출처 회차), 후보를 사람 채택 상태로 전이하며 추가된 사실 식별자를 후보 행에 기록한다. 이미 처리됐거나 자동 반려된 후보는 상태 가드에 걸려 아무 것도 하지 않고 성공으로 닫는다(중복 추가 없음). 사실 추가가 이후 임베딩·부분 재물질화·승계 재게시를 부른다. 사실 추가 경로가 명시 실패로 끊는 지점이 있어 표면에서 비차단으로 되돌린다 — 실패한 명령만 미소화로 남는다. 소화 완료 마킹은 물질화 통과 뒤다.
- **전 값 스냅샷**: 그 후보의 적재 시점 상태 {state}

###### `enrich_reject` — 보강 후보 반려

- **언제**: 같은 보강 후보 큐에서 후보를 기각할 때 쓴다. 기각 이력은 신뢰도 축의 부정 라벨로 쌓여 자동 채택 문턱을 단계적으로 여는 근거가 된다.
- **target_key**: {candidate_id} — 보강 후보 식별자(UUID). 작품은 후보 행에서 역산한다.
- **correction**: 없음(NULL 강제)
- **instruction**: 허용하지 않는다(재생성형 2종 전용). 값을 실어 보내면 적재 함수가 거부한다.
- **소화**: 소화 주체는 자막 보강 슬라이스, 시점은 증분 잡의 명령 소화(노드 루프 앞)다. 후보가 사람 대기 상태일 때만 기각 상태로 전이하고 사람 기각이라는 사유를 남긴다. 이미 채택·기각된 후보는 그대로 두고 성공으로 닫는다(채택된 후보를 기각으로 되돌려 이미 들어간 사실과 어긋나게 만들지 않는다). 파급이 후보 표에서 끝나므로 소화 완료 마킹은 즉시다.
- **전 값 스냅샷**: 그 후보의 적재 시점 상태 {state}

###### `mapping_correct` — 자막 매핑 확정

- **언제**: 자막 매핑 표면에서 검수 필요로 뜬 행 — 파서가 이 자막 파일이 몇 화인지 못 붙인 경우 — 에 통산 회차를 사람이 붙일 때 쓴다. 매핑이 안 붙으면 그 회차 파생이 막히므로 잡이 서 있는 상태를 푸는 명령이기도 하다.
- **target_key**: {anime_id, source, entry, file} — anime_id는 작품 식별자, source는 자막 소스 식별자, entry는 소스 안의 엔트리, file은 그 엔트리의 파일 이름이다(소스측 식별이 엔트리·파일 2값이라 아래 source_mapping_correct와 형태가 다르다).
- **correction**: {ordinal} 필수 — 그 파일이 해당하는 통산 회차(정수). 참·거짓 값은 통산 값이 아니라 소화가 거부한다.
- **instruction**: 허용하지 않는다(재생성형 2종 전용). 값을 실어 보내면 적재 함수가 거부한다.
- **소화**: 소화 주체는 자막 슬라이스이고, 시점은 매핑 검증 단계에 들어가기 전 선행 소화다(잡 유형과 무관하게 먼저 읽는다 — 그러지 않으면 매핑 차단으로 멈춘 런을 다시 제출해도 같은 자리에서 다시 선다). 방영 회차 축에 없는 회차이거나 소스에 그 파일이 실재하지 않으면 실패로 돌려 잔존시킨다(오타 하나가 영구 매핑으로 남는 것을 막는다). 성공하면 회차 축에 그 파일의 매핑을 사람 확정 출처로 기록하고, 그 매핑 검수 항목을 해소 처리하며, 같은 회차에 걸려 있던 미확정 자막 부재 후보를 철회한다(자막이 붙었으니 부재가 더 이상 참이 아니다). 기록 영속이 곧 파급 완결이라 소화 완료 마킹은 즉시다.
- **전 값 스냅샷**: 이미 붙어 있던 매핑이 있으면 그 소스 매핑 행의 {episode_ordinal, provenance}(엔트리와 파일을 구분자로 이은 키로 조회). 아직 아무 통산도 안 붙은 검수 대상이면 그 사실 자체가 이전 값이라 자막 매핑 검수 항목에서 {episode_ordinal: null, is_resolved}를 담는다.

###### `source_mapping_correct` — 회차 제목 매핑 확정

- **언제**: 회차 메타 소스 매핑 표면에서 검수 필요로 뜬 행 — 외부 메타 소스의 엔트리가 어느 통산 회차인지 자동으로 못 붙은 경우 — 을 사람이 확정할 때 쓴다. 확정이 없으면 그 회차의 제목이 계속 비어 있다.
- **target_key**: {anime_id, source, source_key} — source는 메타 소스 식별자, source_key는 소스측 식별 1값이다(예: 시즌·번호를 붙인 한 문자열). 자막 교정과 달리 엔트리·파일 2값이 아니다.
- **correction**: {ordinal} 필수 — 그 엔트리가 해당하는 통산 회차(정수). 참·거짓 값은 거부한다.
- **instruction**: 허용하지 않는다(재생성형 2종 전용). 값을 실어 보내면 적재 함수가 거부한다.
- **소화**: 소화 주체는 수집 슬라이스이고, 시점은 증분 잡의 명령 소화(노드 루프 앞)다 — 그래서 확정이 같은 잡의 수집 재산출에 실린다. 그 소스 매핑 행의 통산 회차를 확정하고 출처를 사람 확정으로 기록한다. 확정분은 이후 재수집이 덮지 않고 다음 수집에서 매칭 0순위로 되실려 회차 제목이 그 통산에 결합된다(기록만 남기면 큐만 비고 회차명은 계속 비어 있다). 큐에 없는 키의 확정은 실패로 돌려 잔존시킨다(조용히 새 행을 만들면 오타 키가 영구 매핑이 된다). 형태 위반·부재는 비차단이라 그 명령만 남고 관측 마커가 뜬다.
- **전 값 스냅샷**: 그 소스 매핑 행의 적재 시점 {episode_ordinal, provenance} — 이미 붙어 있던 통산 회차와 누가 붙였는지. 행이 없으면 비워 둔다.

###### `subtitle_absence_confirm` — 자막 부재 확정

- **언제**: 자막 부재 확인 대기 목록에서 「이 회차 자막은 실제로 없다」를 사람이 확정할 때 쓴다. 확정 전에는 잡이 서 있고, 확정해야 그 회차가 자막 없이 위키 산문만으로 진행된다 — 무자막 생성은 사람이 승인한 뒤에만 일어난다.
- **target_key**: {anime_id, source, episode_ordinal} — 확정 대상이 파일이 아니라 회차라, 「이 파일이 몇 화인가」를 붙이는 매핑 교정과 키 형태가 다르다. episode_ordinal은 통산 회차(정수).
- **correction**: 없음(NULL 강제) — 값을 고치는 명령이 아니라 상태를 승인하는 명령이다.
- **instruction**: 허용하지 않는다(재생성형 2종 전용). 값을 실어 보내면 적재 함수가 거부한다.
- **소화**: 소화 주체는 자막 슬라이스이고, 시점은 매핑 교정과 나란히 매핑 검증 진입 전 선행 소화다. 그 회차의 부재 후보를 확정 처리해 이후 단계가 자막 없이 진행되게 한다. 큐에 없는 회차의 확정은 실패로 돌려 잔존시킨다(조용히 새 확정을 만들면 오타 회차가 영구 면제로 남고 어드민은 자기가 본 회차가 확정된 줄 안다). 부재 확정 기록이 곧 파급 완결이라 소화 완료 마킹은 즉시다.
- **전 값 스냅샷**: 없음

###### `song_link_confirm` — 곡 링크 승인·수기 입력

- **언제**: 삽입곡 링크 표면에서 자동 수집된 후보 링크가 맞다고 승인할 때, 또는 후보가 없거나 전부 틀려 사람이 직접 찾은 주소를 넣을 때 쓴다. 게시 자산이 되는 링크는 승인분과 수기 입력분뿐이고 곡·플랫폼당 한 줄이다.
- **target_key**: 형태가 두 갈래다. 후보 승인은 {link_id}(승인할 링크 행 식별자 하나 — 작품은 그 행에서 역산). 수기 신규는 {anime_id, song_key, platform}이고 song_key는 곡 키, platform은 youtube·spotify 중 하나다(그 외 값은 적재가 거부). 두 형태 중 어느 쪽도 못 채우면 적재가 거부한다.
- **correction**: 형태가 규칙을 가른다. 후보 승인은 없음(값을 실으면 적재가 거부 — 상태 전이만이라 교정값이 없다). 수기 신규는 {url} 필수로, 사람이 찾은 링크 주소를 담는다.
- **instruction**: 허용하지 않는다(재생성형 2종 전용). 값을 실어 보내면 적재 함수가 거부한다.
- **소화**: 소화 주체는 처리 슬라이스의 링크 트랙이고, 시점은 증분 잡의 명령 소화(노드 루프 앞)다. 후보 승인은 같은 곡·플랫폼에 서 있던 기존 게시 자격 행을 먼저 기각한 뒤(곡·플랫폼당 승인 한 줄을 강제하는 제약 때문에 순서를 뒤집으면 삽입이 거부된다) 그 행을 승인으로 바꾸고 수기 대기 표시를 정리한다. 수기 신규는 주소에서 최소 식별자만 뽑아(입력 문자열 원형은 저장하지 않는다) 새 행을 만들고, 곡명·아티스트는 활성 삽입곡 사실에서 조달하며, 입력 시각을 첫 확인으로 잡아 재검증 기한까지 초기화한다. 이미 승인된 행은 성공으로 닫고, 식별자가 파기된 사멸 링크나 수기 대기 행을 승인하려 하면 관측 마커만 남기고 닫는다(영원한 재시도를 만들지 않는다). 성공분은 그 곡의 뷰 재물질화 트리거를 남긴다. 소화 완료 마킹은 물질화 통과 뒤다.
- **전 값 스냅샷**: 후보 승인은 그 링크 행의 적재 시점 {status, url}. 수기 신규는 같은 곡·플랫폼에 서 있던 가장 최근 행의 {status, url}이며, 그런 행이 없는 신규 입력이면 이전 값이 없어 비워 둔다.

###### `song_link_reject` — 곡 링크 기각

- **언제**: 삽입곡 링크 표면에서 자동 수집 후보가 다른 곡·다른 영상이라고 판단해 반려할 때 쓴다.
- **target_key**: {link_id} — 반려할 링크 행 식별자 하나. 작품은 그 행에서 역산한다(행이 없으면 적재가 거부).
- **correction**: 없음(NULL 강제) — 상태 전이만이라 교정값이 없다.
- **instruction**: 허용하지 않는다(재생성형 2종 전용). 값을 실어 보내면 적재 함수가 거부한다.
- **소화**: 소화 주체는 처리 슬라이스의 링크 트랙, 시점은 증분 잡의 명령 소화(노드 루프 앞)다. 그 링크 행을 반려 상태로 바꾼다 — 행을 지우지 않고 반려 이력으로 남기므로 다음 수집이 같은 후보를 되살리지 않는다. 이미 반려된 행은 그대로 성공으로 닫고, 식별자가 파기돼 사멸한 행은 반려 의도가 이미 충족된 것으로 보고 상태 변화 없이 닫는다(명령을 영구 재시도로 남기지 않는다). 반려 뒤에는 그 곡의 뷰 재물질화 트리거를 남긴다. 대상 행이 없거나 잡의 작품 범위 밖이면 소화 실패로 잔존한다. 소화 완료 마킹은 물질화 통과 뒤다.
- **전 값 스냅샷**: 그 링크 행의 적재 시점 {status, url}

#### `cancel_review_command` — 미소화 명령 취소

**화면에서 (예상)** — 활동 기록 탭의 미소화(open) 명령 카드에 취소 버튼으로 붙는 것이 적합하다(현재 목업에는 취소 표면이 없다).

**언제 쓰나** — 잘못 적재한 검수 명령을 파이프라인이 집어 가기 전에 거둬들일 때 쓴다. 대상을 잘못 찍었거나 교정값을 잘못 넣은 것을 발견한 직후가 그 자리다 — 이미 소화된 명령에는 쓸 수 없고, 그때는 반대 방향 교정을 새로 적재해야 한다.

첫째, 사전 회수가 사후 역교정보다 싸고 안전하다 — 명령은 소화되는 순간 생성물에 반영되므로 그전에 막는 것이 정확하다. 둘째, 물리 삭제가 아니라 취소 스탬프다: 잘못 적재했다는 판단 자체가 감사 대상이라 행은 남고 취소자·취소 시각·취소 사유만 붙는다. 셋째, 취소와 롤백의 의미를 섞지 않는다 — 이미 소화된 명령을 취소로 되돌리려 하면 「되돌아간 것은 아무것도 없는데 취소가 롤백으로 오독되는」 상태가 생기므로 명시 거부한다.

```sql
CREATE OR REPLACE FUNCTION contract.cancel_review_command(
    command_id UUID,
    reason TEXT DEFAULT NULL,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `command_id` | UUID | 취소할 명령의 번호(적재 함수가 돌려준 값). |
| `reason` | TEXT (DEFAULT NULL) | 취소 사유(감사 전용). 명령 행의 취소 사유 열에 남는다. |
| `actor_name` | TEXT (DEFAULT NULL) | 취소한 어드민 이름. 계약상 필수이며 문법상 기본값만 달고 본문에서 비어 있음을 거부한다. |

- **무엇이 변하나**: 먼저 review_command의 그 행을 잠그고 소화 여부와 기존 취소 시각을 읽는다 — 조회와 갱신 사이에 소화가 끼면 취소가 소화분에 붙기 때문이다. 판정을 통과하면 그 행의 canceled_at에 현재 시각, canceled_by에 앞뒤 공백을 걷은 행위자, cancel_reason에 사유를 쓴다. 갱신 조건에도 「미소화이고 아직 취소되지 않음」을 다시 걸어 잠금 밖 경합을 한 번 더 막는다. 명령 행 자체는 삭제되지 않고 대상 키·교정값·적재자는 그대로 남는다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐 → '행위자 이름은 필수다(취소자 감사)' 예외.
  - 그 번호의 명령이 없으면 → '취소 대상 명령이 없다: %' 예외.
  - 이미 소화된 명령이면 → '이미 소화된 명령은 취소 대상이 아니다(회수는 역방향 명령 적재로 한다): %' 예외. 어드민이 할 다음 행동(반대 교정 적재)이 메시지에 들어 있다.
  - 이미 취소된 명령은 거부가 아니다 — 최초 취소 스탬프를 그대로 두고 참을 돌려준다(멱등).
- **반환**: 언제나 참이다. 의미는 「이 명령은 지금 취소 상태다」이지 「이번 호출이 상태를 바꿨다」가 아니다 — 그래서 재취소도 참이다. 취소되지 못한 경우는 반환이 아니라 예외로 나온다.
- **저장 뒤 파급**: 취소된 명령은 다음 잡의 명령 소화 모수에서 빠진다 — 파이프라인이 그 교정을 집어 가지 않으므로 생성물은 건드려지지 않는다. 명령 행 자체는 남아 어드민 활동 화면에 적재·소화·취소의 생애로 이어져 표시된다. 이미 소화된 뒤라면 이 통로가 닫히므로 회수는 반대 방향 명령을 새로 적재하는 일이 된다.

**예시 — 잘못 적재한 명령을 소화되기 전에 회수한다**

```sql
SELECT contract.cancel_review_command(
  '5b0e5c1a-93bb-4f4e-9a11-2f6d7c8e9a01'::uuid, '대상 회차를 잘못 지정', '김민우');
```
미소화 명령이면 true — 취소 스탬프가 찍히고 소화 대상에서 빠진다. 이미 소화된 명령이면 예외로 거부된다(회수는 역방향 명령의 몫).

### 4.3 잡 제어

#### `request_job_cancel` — 실행 중 잡 취소 요청

**화면에서 (예상)** — /animes/$animeId/$tab 작품 개요 탭 · 실행 이력 카드의 잡 푸터(queued·running 잡에만 노출) 「취소」

**언제 쓰나** — 잘못 발주했거나 더는 필요 없어진 잡을 도는 중에 멈출 때 쓴다. 이 통로가 서기 전에는 잡을 멈추는 방법이 잡이 도는 프로세스에 신호를 넣는 것뿐이라, DB만 보는 어드민 서버에서는 화면에서 회수할 수단이 아예 없었다(발주는 계약으로 하고 회수는 컨테이너 접근으로 하는 비대칭).

첫째, 강제 종료가 아니라 요청이다 — 러너가 단위 경계에서 이 열을 읽어 스스로 신규 제출을 멈추고 제출분을 드레인한 뒤 취소로 종단한다. 신호 경로가 이미 지키던 규율을 그대로 쓰고 발동원만 하나 늘린 것이라, 도는 단위의 산출물과 단계 기록이 어긋나지 않는다. 둘째, 요청과 상태를 가른다: 잡 상태를 옮기는 주체는 러너 하나이며, 계약 함수가 상태를 취소로 직접 쓰면 아직 도는 러너가 자기 잡 행을 잃고 울타리 검사에서 떨어져 종료 문자가 취소가 아니라 실패가 되고 그 순간의 단위 기록도 조건부 쓰기에서 통째로 거부된다.

```sql
CREATE OR REPLACE FUNCTION contract.request_job_cancel(
    job_id UUID,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `job_id` | UUID | 취소를 요청할 잡의 번호. |
| `actor_name` | TEXT (DEFAULT NULL) | 취소를 요청한 어드민 이름. 계약상 필수이며 문법상 기본값만 달고 본문에서 비어 있음을 거부한다. 잡 행의 요청자 열에 실린다. |
| `reason` | TEXT (DEFAULT NULL) | 취소 사유(감사 전용 — 러너가 소비하지 않는다). |

- **무엇이 변하나**: 먼저 pipeline_job의 그 행을 잠그고 현재 상태와 기존 취소 요청 시각을 읽는다 — 조회와 갱신 사이에 러너의 종단 전이가 끼면 끝난 잡에 요청이 붙기 때문이다. 판정을 통과하면 cancel_requested_at에 현재 시각, cancel_requested_by에 앞뒤 공백을 걷은 행위자, cancel_reason에 사유를 쓴다. 갱신 조건에도 「아직 요청 없음 · 비종단」을 다시 건다. 잡 상태 열(status)은 손대지 않는다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐 → '행위자 이름은 필수다(취소 요청자 감사)' 예외.
  - 그 번호의 잡이 없으면 → '취소 요청 대상 잡이 없다: %' 예외.
  - 이미 끝난 잡(성공·실패·취소)이면 → '종단 잡은 취소 대상이 아니다(이미 …로 끝났다): %' 예외. 끝난 잡에 요청을 남기면 아무도 읽지 않는 스탬프가 남고 화면에는 「취소 요청함」이 영영 반영되지 않은 채로 뜬다 — 늦었다는 사실을 그 자리에서 말해 줘야 다음 행동이 안내된다.
  - 이미 취소 요청이 접수된 잡은 거부가 아니다 — 최초 요청 스탬프를 유지하고 참을 돌려준다(멱등).
- **반환**: 언제나 참이다. 의미는 「이 잡은 취소 요청 상태다」이며, 재요청도 참이다(반환을 실패로 돌리면 재수행이 곧 오류가 된다). 요청이 서지 못한 경우는 예외로만 나온다.
- **저장 뒤 파급**: 러너가 다음 단위 경계에서 이 열을 읽고 신규 단위 제출을 멈춘 뒤 이미 제출한 단위를 드레인하고 잡을 취소로 종단한다 — 즉시 멈추지 않고 경계까지는 돈다. 요청 시각·요청자는 잡 상태 계약 뷰(v_job_status)에 함께 실려 어드민 화면이 「내가 누른 취소가 접수됐는지」를 볼 수 있게 하고, 그래서 같은 요청을 반복하지 않는다. 요청 사유는 러너가 읽지 않는다(감사 전용) — 자유 서식 문자열이 제어 흐름에 닿는 자리를 만들지 않으려는 것이고, 러너의 판단은 「요청이 있다/없다」 하나다.

**예시 — 돌고 있는 잡을 멈춰 달라고 요청한다**

```sql
SELECT contract.request_job_cancel(
  '7c1f4b2e-1d29-4c1e-8b3a-6f0d9e5a7b21'::uuid, '김민우', '회차 범위를 잘못 지정 — 재발사 예정');
```
요청 스탬프만 찍힌다. 러너가 단위 경계에서 이를 읽고 제출분을 정리한 뒤 스스로 canceled로 종료한다. 이미 끝난 잡이면 예외.

### 4.4 판 조작

#### `rollback_view` — 게시 롤백

**화면에서 (예상)** — /animes/$animeId/$tab 블록 뷰 탭 · 인스펙터 「판 이력」 행(활성 판이 published이고 대상 판에 게시 이력이 있을 때만) 「이 판으로 롤백 → 확인 — 즉시 published 복귀」

**언제 쓰나** — 지금 나가고 있는 산출에 문제가 있어 예전에 나가던 게시본으로 급히 복귀시킬 때 쓴다. 재물질화는 산출을 덮지 않고 판으로 쌓으므로 지난 판이 그대로 남아 있고, 이 함수는 그중 하나를 다시 가리키게 한다. 새 판을 지우지 않으므로 판단이 바뀌면 다시 앞으로 갈 수 있다.

첫째, 재승인을 요구하지 않는다 — 되돌아간 판은 그 자리에서 게시본이 된다(이미 사람이 승인해 내보냈던 산출이기 때문이다). 그 대신 대상이 좁다: 과거에 게시를 거친 판만 되돌릴 수 있고, 나간 적 없는 판을 이 통로로 내보내면 승인 절차를 우회하는 게시 경로가 열린다. 둘째, 거부 갈래를 사유별로 갈라 던진다 — 하나로 뭉치면 어드민은 「번호를 잘못 적었나, 그 판은 나간 적이 없나」를 화면에서 구분할 수 없다.

```sql
CREATE OR REPLACE FUNCTION contract.rollback_view(
    view_key JSONB,
    target_version INT,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `view_key` | JSONB | 되돌릴 뷰의 4튜플 객체(anime_id·boundary_n·lang·block_type). |
| `target_version` | INT | 되돌아갈 판 번호(1 이상). 그 판은 실재해야 하고 과거에 게시를 거친 적이 있어야 한다. |
| `actor_name` | TEXT (DEFAULT NULL) | 되돌린 어드민 이름. 계약상 필수이며 문법상 기본값만 달고 본문에서 비어 있음을 거부한다. 전이 이력의 행위자와 되돌림 장부에 함께 실린다. |
| `reason` | TEXT (DEFAULT NULL) | 되돌린 사유(감사 전용). 전이 이력과 되돌림 장부에 남는다. |

- **무엇이 변하나**: 먼저 활성 포인터 행(materialized_view_active)을 잠그고 현재 활성 판 번호를 읽는다 — 조회와 이동 사이에 재물질화가 새 판을 얹으면 그 판이 「직전 활성」으로 잘못 기록된다. 이어 대상 판 행(materialized_view)을 잠그고 판 축 게시 스탬프를 읽어 자격을 본다.

판정을 통과하면 전이 이력이 읽는 귀속 세 값을 트랜잭션 스코프로 심는다 — 행위자, 원인 코드 rollback, 사유. 그다음 대상 판의 status를 published로 쓴다(대개 이미 published라 상태 델타가 0인데, 원인 코드가 rollback이면 포착 트리거가 델타 없이도 이력에 적는다 — 지금 나가는 것이 이 판으로 바뀐 사건은 실재하기 때문이다). 마지막으로 활성 포인터를 대상 판으로 옮기고 갱신 시각을 찍은 뒤, 되돌림 장부(view_rollback)에 4튜플·직전 판 번호·대상 판 번호·되돌린 시각·행위자·사유로 행 하나를 남긴다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐 → '행위자 이름은 필수다(되돌린 사람 감사)' 예외.
  - view_key에 4튜플이 다 없으면 → 'rollback_view view_key 4튜플 필수(anime_id,boundary_n,lang,block_type): %' 예외.
  - view_key.lang이 en·ko 밖 → 'rollback_view view_key.lang enum 위반: %' 예외.
  - view_key.block_type이 블록 10종 밖 → 'rollback_view view_key.block_type enum 위반: %' 예외. 어휘 밖 값을 조회로 흘리면 오타 하나가 「그런 뷰가 없다」로 돌아온다.
  - target_version이 NULL이거나 1 미만 → 'rollback_view 대상 판 번호는 1 이상의 정수다: %' 예외.
  - 그 뷰의 활성 포인터 행이 없으면(한 번도 산출된 적 없는 뷰) → '되돌릴 뷰가 없다(산출된 적 없는 뷰): %' 예외.
  - 대상 판이 이미 활성이면 → '이미 활성인 판으로는 되돌릴 수 없다(판 % — 바뀌는 것이 없다)' 예외. 바뀌는 것이 없는 호출을 성공으로 위장하지 않는다.
  - 그 뷰가 억제 중이면(해제되지 않은 억제 행이 있으면) → '억제 중인 뷰는 되돌릴 수 없다(먼저 억제를 해제한다): %' 예외. 되돌리기는 그 즉시 게시 마킹이라 통과시키면 장부는 「내려짐」인데 행은 published가 된다.
  - 그 번호의 판이 없으면 → '그런 판이 없다: % 판 %' 예외.
  - 대상 판의 판 축 게시 스탬프가 비어 있으면(한 번도 나간 적 없는 판) → '게시를 거친 적 없는 판으로는 되돌릴 수 없다(판 % — 되돌리기는 그 즉시 게시본이 되므로 승인 절차를 우회하게 된다)' 예외.
- **반환**: 성공은 참 하나다. 무엇이 어떻게 되돌아갔는지는 반환이 아니라 되돌림 장부가 나른다 — 누가 언제 어느 판에서 어느 판으로 왜 옮겼는지가 그 표에 남는다. 실패는 전부 갈래별 예외다.
- **저장 뒤 파급**: 포인터가 옮겨지는 즉시 사용자에게 나가는 것이 그 판으로 바뀐다 — 계약 표면은 모두 활성 판만 내기 때문이다. 대상 판이 게시본이 되므로 게시 상한과 승격 큐의 계산도 그 판을 기준으로 다시 선다. 전이 이력에는 원인 rollback으로 한 행이 쌓여 어드민 활동 화면에 뜬다. 새 판은 지워지지 않고 그대로 남으므로 나중에 다시 앞으로 갈 수 있다.

**예시 — 재생성 판 품질이 미달이라 직전 게시본으로 복귀한다**

```sql
SELECT contract.rollback_view(
  '{"anime_id":21,"boundary_n":1,"lang":"ko","block_type":"battle-record"}'::jsonb,
  2, '김민우', '재생성 판 품질 미달 — 게시본 급복귀');
```
활성 포인터가 판 2로 옮겨지고 그 판이 즉시 published가 된다(재승인 없음). 판 2가 게시를 거친 적 없는 판이면 갈래별 예외로 거부된다.

#### `select_view_version` — 검수 판 선택

**화면에서 (예상)** — /animes/$animeId/$tab 블록 뷰 탭 · 인스펙터 「판 이력」 행(활성 판이 published가 아닐 때) 「이 판 선택 → 확인 — 이 판을 검수 대상으로」

**언제 쓰나** — 재생성이 판을 쌓아 검수자 앞에 같은 뷰의 산출이 여럿 놓였을 때, 그중 무엇을 검수·승인 대상으로 세울지 고를 때 쓴다. 계약 표면은 전부 활성 판만 내므로 검수 화면에 뜨는 것은 언제나 마지막에 얹힌 판이고, 이 통로가 없으면 「직전 판이 더 낫다」고 판단해도 그 판을 승인 대상으로 삼을 수단이 없다(비교는 되는데 선택이 안 되는 상태). 앞으로도 뒤로도 옮길 수 있어 「직전 판으로 갔다가 다시 새 판으로」가 정상 사용이다.

첫째, 게시 상태를 만들지 않는다 — 어느 판의 상태도 바꾸지 않고 포인터만 옮기므로 고른 판은 자기가 들고 있던 검수 상태 그대로 활성이 된다(승인은 판정한 산출에 붙은 사실이라 판을 따라간다). 이 통로가 만들 수 없는 것은 「승인받지 않은 산출의 게시」 하나뿐이다. 둘째, 되돌리기와 갈라 둔다 — 되돌리기는 즉시 게시가 의미론이라 대상이 「나갔던 판」으로 좁고, 검수 선택은 아직 나가지 않은 판들 사이의 선택이라 그 자격을 걸면 고를 판이 하나도 남지 않는다. 한 함수의 갈래로 합치면 파라미터를 잘못 준 호출 하나가 곧 승인 우회가 된다.

```sql
CREATE OR REPLACE FUNCTION contract.select_view_version(
    view_key JSONB,
    target_version INT,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `view_key` | JSONB | 판을 고를 뷰의 4튜플 객체(anime_id·boundary_n·lang·block_type). |
| `target_version` | INT | 검수·승인 대상으로 세울 판 번호(1 이상). 되돌리기와 달리 게시 이력을 요구하지 않으며 현재 활성 판보다 앞·뒤 어느 쪽이어도 된다. |
| `actor_name` | TEXT (DEFAULT NULL) | 판을 고른 어드민 이름. 계약상 필수이며 문법상 기본값만 달고 본문에서 비어 있음을 거부한다. 전이 이력의 행위자로 실린다. |
| `reason` | TEXT (DEFAULT NULL) | 선택 사유(감사 전용). 전이 이력의 사유 열에 실린다. |

- **무엇이 변하나**: 먼저 활성 포인터 행을 잠그고 현재 활성 판 번호를 읽는다 — 조회와 이동 사이에 재물질화가 새 판을 얹으면 어드민이 화면에서 본 것과 다른 상태 위에서 선택이 집행된다. 이어 억제 여부를 보고, 현재 활성 판의 상태를 잠근 채 읽어 게시 중인지 본다. 마지막으로 대상 판 행을 잠가 실재를 확인한다.

판정을 통과하면 전이 이력이 읽는 귀속 세 값을 트랜잭션 스코프로 심는다 — 행위자, 원인 코드 select, 사유. 그다음 대상 판에 대해 status를 자기 값 그대로 다시 쓰는 접촉 갱신을 한 번 한다. 상태가 바뀌지 않는 것이 계약이고 이 문장은 순전히 이력을 남기기 위한 것이다 — 포착 트리거는 뷰 행에만 걸려 있고 포인터 표에는 없어서, 이 갱신이 없으면 선택이 이력에서 통째로 사라진다(원인 코드 select가 델타 0을 사건으로 만든다). 끝으로 활성 포인터를 대상 판으로 옮기고 갱신 시각을 찍는다.

이 마이그레이션은 함께 전이 원인 어휘에 select를 추가하고(view_status_transition의 원인 제약 교체), 델타 없이도 이력을 적는 예외를 rollback 하나에서 rollback·select 둘로 넓힌다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐 → '행위자 이름은 필수다(판을 고른 사람 감사)' 예외.
  - view_key에 4튜플이 다 없으면 → 'select_view_version view_key 4튜플 필수(anime_id,boundary_n,lang,block_type): %' 예외.
  - view_key.lang이 en·ko 밖 → 'select_view_version view_key.lang enum 위반: %' 예외.
  - view_key.block_type이 블록 10종 밖 → 'select_view_version view_key.block_type enum 위반: %' 예외.
  - target_version이 NULL이거나 1 미만 → 'select_view_version 대상 판 번호는 1 이상의 정수다: %' 예외.
  - 그 뷰의 활성 포인터 행이 없으면 → '판을 고를 뷰가 없다(산출된 적 없는 뷰): %' 예외.
  - 대상 판이 이미 활성이면 → '이미 활성인 판은 고를 수 없다(판 % — 바뀌는 것이 없다)' 예외.
  - 그 뷰가 억제 중이면 → '억제 중인 뷰는 판을 고를 수 없다(먼저 억제를 해제한다): %' 예외. 억제는 「지금 나가면 안 된다」는 명시 판정이고, 그 아래에서 포인터를 옮기면 해제 시점에 무엇이 나갈지가 어드민 모르게 달라진다.
  - 현재 활성 판의 상태가 published면 → '게시 중인 뷰는 판을 고를 수 없다(판 %이 나가는 중 — 되돌리기·내림 경로로 간다): %' 예외. 게시 상한과 승격 큐가 활성 판만 세므로 포인터를 떼는 순간 사용자에게 열려 있던 회차가 검수 조작 하나로 닫힌다.
  - 그 번호의 판이 없으면 → '그런 판이 없다: % 판 %' 예외. 검사 순서상 뷰 단위 자격(뷰 부재 → 이미 활성 → 억제 중 → 게시 중)이 먼저고 대상 판 자격이 뒤다 — 게시 중인 뷰에서는 어느 판을 적었든 이 통로를 쓸 수 없으므로 번호부터 따지면 어드민이 번호를 고쳐 가며 같은 벽에 반복해 부딪친다.
- **반환**: 성공은 참 하나다. 누가 언제 어느 판을 왜 골랐는지는 전이 이력이 원인 select로 나른다 — 되돌리기와 달리 전용 장부를 두지 않는 이유는 그 이력이 이미 판별 사건을 행위자·원인·사유까지 적기 때문이고, 장부를 하나 더 두면 같은 사실이 두 자리에 남는다. 실패는 전부 갈래별 예외다.
- **저장 뒤 파급**: 포인터가 옮겨지면 계약 표면이 내는 산출이 그 판으로 바뀌므로 검수 화면·검수 큐가 고른 판을 대상으로 본다. 고른 판의 상태가 그대로 따라오기 때문에 승인된 판을 고르면 승격 큐가 그 판을 다시 집고, draft 판을 고르면 그 뷰는 자연히 「승인 전」으로 돌아간다 — 어느 쪽도 승인 우회가 아니다(나가는 것은 사람이 승인한 그 산출 자체다). 게시 중인 뷰는 애초에 거부되므로 이 조작이 서빙을 직접 닫는 일은 없다. 전이 이력에는 원인 select로 한 행이 쌓여 어드민 활동 화면에 뜬다.

**예시 — 쌓인 판 중 직전 판을 검수 대상으로 세운다**

```sql
SELECT contract.select_view_version(
  '{"anime_id":21,"boundary_n":1,"lang":"ko","block_type":"battle-record"}'::jsonb,
  3, '김민우', '판 4보다 판 3의 서술이 정확');
```
포인터만 판 3으로 이동하고 어느 판의 상태도 바뀌지 않는다. 활성 판이 게시 중(published)인 뷰라면 거부된다.

### 4.5 게시 억제 해제

#### `release_suppression` — 내림 해제

**화면에서 (예상)** — 검수 작업대의 내려진 뷰 행·내려진 뷰 목록의 「숨김 해제」 버튼이 적합하다 — 현재 목업의 같은 라벨 버튼은 상태 전이(promote_views)로 흉내라 교체 대상이다.

**언제 쓰나** — 내려 두었던 뷰를 다시 나가게 하기로 판단했을 때 쓴다. 내림은 억제 장부에 남아 재생성이 몇 번 돌아도 그 뷰를 승격 큐에서 계속 빼므로, 다시 올리려면 이 명시 해제가 반드시 있어야 한다 — 재승인만으로는 풀리지 않는다.

첫째, 집행을 쓰기 계약이 그 자리에서 한다 — 해제를 명령 소화 쪽으로 미루면 어드민이 푼 뒤에도 다음 잡이 돌기 전까지 억제가 남아 명시 해제가 사실상 예약으로 바뀐다. 둘째, 블록 종류 같은 어휘 밖 값을 그냥 조회로 흘리지 않고 예외로 거른다 — 흘리면 오타 하나가 「억제 중이 아니다」(거짓)로 돌아와 해제가 안 먹은 이유를 어드민이 알 수 없다.

```sql
CREATE OR REPLACE FUNCTION contract.release_suppression(
    view_key JSONB,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `view_key` | JSONB | 해제할 뷰의 4튜플 객체(anime_id·boundary_n·lang·block_type). 억제 장부는 판 축이 없는 4튜플에 매여 있어 판 번호를 받지 않는다. |
| `actor_name` | TEXT (DEFAULT NULL) | 억제를 푼 어드민 이름. 계약상 필수이며 문법상 기본값만 달고 본문에서 비어 있음을 거부한다. |
| `reason` | TEXT (DEFAULT NULL) | 해제 사유(감사 전용). 억제 행의 해제 사유 열에 남는다. |

- **무엇이 변하나**: view_suppression에서 그 4튜플의 아직 해제되지 않은 억제 행을 찾아 released_at에 현재 시각, released_by에 앞뒤 공백을 걷은 행위자, release_reason에 사유를 쓴다. 억제 행 자체는 남으므로 「언제 왜 내렸다가 언제 누가 풀었는지」가 한 행에 모인다. 뷰 행(materialized_view)의 상태는 이 함수가 건드리지 않는다 — 억제가 풀리면 승격 경로가 다시 그 뷰를 볼 수 있게 될 뿐이다. 해당하는 억제 행이 없으면 아무 행도 갱신되지 않는다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐 → '행위자 이름은 필수다(해제자 감사)' 예외.
  - view_key에 4튜플이 다 없으면 → 'release_suppression view_key 4튜플 필수(anime_id,boundary_n,lang,block_type): %' 예외.
  - view_key.lang이 en·ko 밖 → 'release_suppression view_key.lang enum 위반: %' 예외.
  - view_key.block_type이 블록 10종(episode-summary · character-graph · season-summary · clue-board · timeline · music-releases · world-memo · battle-record · deduction-board · ability-table) 밖 → 'release_suppression view_key.block_type enum 위반: %' 예외.
  - 억제 중이 아닌 뷰는 예외가 아니라 거짓 반환이다 — 위장 성공을 만들지 않되, 어휘 오류와는 구분되도록 갈라 둔 것이다.
- **반환**: 실제로 억제를 푼 경우 참, 애초에 억제 중이 아니었으면 거짓. 거짓을 성공으로 위장하지 않는 것이 이 반환의 요점이다.
- **저장 뒤 파급**: 해제된 뷰는 승격 큐와 서빙 정리 패스의 모수에 다시 들어온다 — 억제 목록과 큐가 같은 술어를 공유하기 때문이다. 다만 해제 자체가 게시는 아니어서, 실제로 다시 나가려면 그 뷰가 승인·게시 경로를 통상대로 밟아야 한다. 파이썬 포트 계약(contracts/store.py)에서는 이 해제가 soft_hide_release 명령 적재와 한 트랜잭션으로 묶여 (명령 번호, 해제 여부)를 돌려주도록 규정돼 있다 — 억제 중이 아니어서 해제가 거짓이더라도 명령은 적재한다. 「올리기로 했다」는 판단 자체가 감사 대상이고, 그것을 대상 상태에 따라 버리면 판정 기록에 구멍이 나기 때문이다(반려가 0행 강등에도 명령을 남기는 것과 같은 이유).

**예시 — 대조 확인이 끝나 내림을 푼다**

```sql
SELECT contract.release_suppression(
  '{"anime_id":21,"boundary_n":2,"lang":"ko","block_type":"battle-record"}'::jsonb,
  '김민우', '원작 대조 — 스포일러 아님 확인');
```
억제 장부에 해제 스탬프가 찍히고 해제 명령이 함께 기록된다. 억제 중이 아니었으면 false가 돌아온다(그래도 판단 기록으로 명령은 남는다).

### 4.6 작품 등록·철회

#### `register_onboarding_config` — 작품 등록·재등록

**화면에서 (예상)** — /request 1단계 작품 설정 폼 하단 「작품 설정 저장」

**언제 쓰나** — 어드민이 새 작품을 파이프라인에 올릴 때, 그리고 이미 올린 작품의 설정을 고칠 때 쓴다. 생성 모수(위키 진입점·블록 선택 집합)와 작품 외부 식별자(AniList (시즌, 미디어 id) 쌍 목록·TMDB 시리즈 id)가 이 표면 하나로만 들어온다. 등록과 재등록(교정)이 같은 표면이라 어드민은 대상이 이미 있는지 따지지 않고 현재 폼 내용을 통째로 올리면 된다. 철회했던 작품을 다시 살릴 때도 이 함수를 다시 부르는 것이 곧 복원이다 — 별도 해제 표면이 없다. 작품 제목은 입력 항목이 아니다: 제목은 파이프라인이 수집해 작품 메타에 적고, 어드민 폼의 제목 칸은 외부 id 후보를 찾는 질의어일 뿐이다.

첫째, 「필수 재료가 갖춰진 등록」이라는 판정을 한 자리에 모으기 위해서다. 이 표면이 서기 전에는 등록이 테이블 직접 INSERT와 환경변수 주입으로 나뉘어 있어 결손 설정을 아무도 막지 못했고, 그런 설정으로 돌린 잡은 블록을 하나도 만들지 못하거나 뷰 0행으로 조용히 성공했다. 둘째, 등록을 전체 덮어쓰기 하나로 고정하기 위해서다 — 부분 갱신 표면을 따로 두면 「이번에 안 넘긴 항목이 유지인가 초기화인가」가 호출자마다 갈린다.

```sql
CREATE OR REPLACE FUNCTION contract.register_onboarding_config(
    anime_id BIGINT,
    wiki_entrypoint TEXT,
    block_selection TEXT[],
    anilist_media_ids JSONB,
    tmdb_series_id BIGINT DEFAULT NULL,
    source_toggles JSONB DEFAULT NULL,
    music_source TEXT DEFAULT 'none',
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `anime_id` | BIGINT | 등록 대상 작품 id(설정 행의 기본키 — 이 값으로 삽입·갱신이 갈린다). |
| `wiki_entrypoint` | TEXT | 원작 위키 진입점 호스트. 스킴·경로 없이 호스트 단독으로만 받고, 저장 전 앞뒤 공백류를 턴다. |
| `block_selection` | TEXT[] | 이 작품에서 만들 블록 종류의 집합(생성 모수). 어휘 10종 안, 중복 없음, 최소 1개. |
| `anilist_media_ids` | JSONB | 시즌별 AniList 미디어 id 목록. 형태는 [{"season": 양의 정수, "media_id": 양의 정수}, ...]이고 같은 (시즌, 미디어 id) 쌍은 한 번만 온다 — 한 시즌에 id 여럿(파트 분할 시즌)은 정상이다. 저장 시 두 키만 남기고 (시즌, 미디어 id) 오름차순으로 접는다. |
| `tmdb_series_id` | BIGINT DEFAULT NULL | TMDB 시리즈 id(선택). 없으면 한국어 회차 제목을 수집하지 않는다. |
| `source_toggles` | JSONB DEFAULT NULL | 소스별 사용 여부 객체. 키는 subs · anilist_image 둘뿐이고 값은 불리언이다. NULL이면 빈 객체로 저장한다. |
| `music_source` | TEXT DEFAULT 'none' | 삽입곡 목록의 원천 선언(none · wiki_catalog · manual · episode_infobox). 소스 토글과는 다른 축이다. 빈 문자열은 none으로 접는다. |
| `actor_name` | TEXT DEFAULT NULL | 이 설정을 올린 어드민 이름. 계약상 필수인데 기본값 있는 파라미터 뒤에 필수 파라미터를 둘 수 없어 DEFAULT NULL로 선언하고 본문에서 강제한다. |

- **무엇이 변하나**: onboarding_config 테이블의 그 작품 행 하나를 삽입하거나 통째로 덮는다(기본키 충돌 시 갱신). 덮이는 컬럼은 wiki_entrypoint(앞뒤 공백류를 턴 호스트) · block_selection(입력 배열 그대로) · source_toggles(NULL이면 빈 객체) · anilist_media_ids(원소를 season·media_id 두 키만 남긴 정규형으로 접고 (season, media_id) 오름차순 정렬) · tmdb_series_id · music_source(비면 none) · actor_name(공백 턴 값) · updated_at(호출 시각)이다. 재등록이 곧 철회 해제라, 갱신 분기에서 철회 스탬프 3열(withdrawn_at · withdrawn_by · withdraw_reason)을 전부 NULL로 지운다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐이면 거부한다(등록자 감사가 비면 누가 올렸는지 남지 않는다).
  - 위키 진입점이 비었으면 거부한다(필수 재료 — 이게 없으면 블록을 하나도 만들지 못한다).
  - 위키 진입점에 슬래시나 공백이 섞였으면 거부한다(호스트 단독만 받는다 — 스킴·경로 금지).
  - 블록 선택 집합이 NULL이거나 빈 배열이면 거부한다(생성 모수가 공집합이면 잡이 뷰 0행으로 성공해 버린다).
  - 블록 선택 집합에 어휘 밖 값이 있으면 거부한다(허용 어휘는 episode-summary · character-graph · season-summary · clue-board · timeline · music-releases · world-memo · battle-record · deduction-board · ability-table).
  - 블록 선택 집합에 중복 원소가 있으면 거부한다.
  - AniList 미디어 id 목록이 NULL이거나 배열이 아니거나 빈 배열이면 거부한다(자막·캐릭터 이미지 축이 이 값 없이는 서지 않는다).
  - AniList 목록의 원소 중 하나라도 {"season": 양의 정수, "media_id": 양의 정수} 형태가 아니면 거부한다(키가 통째로 빠진 원소를 통과시키지 않으려고 위반 여부가 아니라 양성 판정 개수를 원소 수와 대조한다).
  - AniList 목록에 같은 (시즌, 미디어 id) 쌍이 두 번 나오면 거부한다(같은 항목을 두 번 뒤지게 된다). 같은 시즌에 다른 id 여럿은 받는다 — 파트 분할 시즌(진격의 거인 3기 Part 1·Part 2)은 AniList 항목이 파트마다 따로다.
  - TMDB 시리즈 id가 주어졌는데 1보다 작으면 거부한다.
  - 소스 토글이 JSON 객체가 아니면 거부한다.
  - 소스 토글에 subs · anilist_image 밖의 키가 있거나 값이 불리언이 아니면 거부한다.
  - 삽입곡 원천 값이 none · wiki_catalog · manual · episode_infobox 밖이면 거부한다(none으로 조용히 접으면 오타 하나가 그 작품의 삽입곡 블록을 영영 못 고르게 만든다).
  - 삽입곡 원천이 none인데 블록 선택 집합에 music-releases가 들어 있으면 거부한다(원천 없는 작품이 이 블록을 고르면 잡은 완주하면서 그 블록만 빈 채로 남는다).
- **반환**: 언제나 true를 돌려준다 — 검증을 전부 통과해 설정이 현재 값으로 저장됐다는 뜻이다. 거부는 값이 아니라 예외로 나간다.
- **저장 뒤 파급**: 저장 자체는 잡을 돌리지 않는다. 여기 적힌 설정은 다음에 그 작품으로 실행되는 잡이 시작 시점에 굳혀 들고 간다 — 블록 선택 집합은 그 잡의 생성 모수가 되고, 외부 식별자는 자막·이미지·회차 제목 수집 축이 된다. 철회했던 작품을 재등록하면 스탬프가 지워지면서 그 작품이 다시 실행·게시 대상으로 돌아온다.

**예시 — 작품을 등록한다(재등록도 같은 호출)**

```sql
SELECT contract.register_onboarding_config(
  21, 'onepiece.fandom.com',
  ARRAY['episode-summary','character-graph','timeline','battle-record','music-releases','world-memo'],
  '[{"season":1,"media_id":21}]'::jsonb, 37854,
  '{"subs":true,"anilist_image":false}'::jsonb, 'wiki_catalog', '김민우');
```
신규 등록이든 전체 교체 재등록이든 검증을 통과하면 true다(삽입·갱신을 반환으로 구분하지 않는다). 철회돼 있던 작품이면 철회가 함께 풀린다. 반영은 다음 잡부터다.

#### `withdraw_onboarding_config` — 작품 등록 철회

**화면에서 (예상)** — 작품 설정 화면(/request 1단계) 또는 작품 개요의 위험 구역에 「작품 내리기(등록 철회)」로 붙는 것이 적합하다.

**언제 쓰나** — 어드민이 「이 작품은 더 이상 서비스하지 않는다」고 판정했을 때 쓴다. 잘못 올린 작품, 권리 문제로 내려야 하는 작품, 운영을 접는 작품이 대상이다. 되돌리려면 등록 함수를 다시 부르면 된다 — 복원 표면이 따로 없다. 돌고 있는 잡이 있으면 이 함수는 거부하므로, 어드민은 먼저 잡 취소를 판단하고 나서 철회를 건다.

첫째, 철회를 삭제가 아니라 표시로 정의하기 위해서다 — 설정 행에는 표시만 붙고(누가 언제 왜 물렀나가 감사로 남고 재등록이 곧 복원이다), 게시본은 전량 제거되며(그 집행은 게시본 자격 증명을 쥔 승격 워커 몫이다), 스테이징 생성물은 재등록 시 재사용을 위해 보존한다. 세 갈래를 한 자리에 못 박아 둔 것이 이 함수다. 둘째, 실행 중 잡을 자동 취소하지 않기 위해서다 — 잡은 시작 시점 설정을 굳혀 들고 돌기 때문에 철회 표시만으로는 멈추지 않고, 돌고 있는 잡이 무엇을 쓰고 있는지 철회 명령이 알 수 없다. 취소는 별도 판단으로 남긴다.

```sql
CREATE OR REPLACE FUNCTION contract.withdraw_onboarding_config(
    anime_id BIGINT,
    reason TEXT DEFAULT NULL,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `anime_id` | BIGINT | 철회할 작품 id. 등록 설정 행이 실재해야 한다. |
| `reason` | TEXT DEFAULT NULL | 자유 서식 철회 사유. 기계가 소화하지 않는 감사 전용 값이라 비워도 된다. |
| `actor_name` | TEXT DEFAULT NULL | 철회한 어드민 이름. 선언상 기본값이 있을 뿐 본문에서 필수로 강제한다. |

- **무엇이 변하나**: onboarding_config의 그 작품 행을 FOR UPDATE로 잠그고 아직 철회 상태가 아니면 withdrawn_at을 호출 시각으로, withdrawn_by를 공백 턴 행위자 이름으로, withdraw_reason을 입력 사유(NULL 허용)로 채운다. 이미 철회 상태면 아무 행도 건드리지 않고 최초 스탬프를 그대로 둔다. 게시본 제거는 이 함수가 하지 않는다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐이면 거부한다(철회자 감사).
  - 등록 설정 행이 아예 없으면 거부한다 — 없는 등록을 물렀다고 성공을 돌려주면 어드민은 오타로 친 작품 id에 대해서도 「철회했다」는 응답을 받는다.
  - 그 작품에 status가 running인 잡이 하나라도 있으면 거부하고 그 잡 id를 예외 메시지에 담는다(잡 취소 후 다시 철회하라는 뜻).
- **반환**: 언제나 true다. 다만 뜻은 「이번 호출이 무언가를 바꿨다」가 아니라 「이 작품은 철회 상태다」다 — 이미 철회된 작품을 다시 물러도 최초 스탬프를 유지한 채 true가 나온다(멱등).
- **저장 뒤 파급**: 철회 표시는 계약 표면이 커밋하고 게시본 제거는 승격 워커가 집행한다(둘의 자격 증명이 다르다). 서빙 정리 패스가 이 표시를 진입 판정으로 읽어 그 작품의 게시본을 걷어낸다. 스테이징 생성물은 남으므로 재등록하면 다시 쓰인다. 완전 퍼지는 이 표면의 일이 아니라 별도 명령 설계 대상이다.

**예시 — 작품을 서비스에서 내리기로 하고 등록을 철회한다**

```sql
SELECT contract.withdraw_onboarding_config(21, '판권 계약 종료', '김민우');
```
설정 행에 철회 표시가 찍히고, 게시본 전량 제거는 승격 워커가 집행한다. 실행 중 잡이 있으면 거부된다(잡 취소는 별도 판단).

### 4.7 메타·표기 교정

#### `correct_anime_meta` — 작품·회차 메타 수기 교정(즉시 반영)

**화면에서 (예상)** — /animes/$animeId/$tab 작품·회차 메타 탭 · 작품 대표 카드의 한국어 제목과 회차 표의 EN·KO 회차명 각 행 「즉시 교정」

**언제 쓰나** — 수집이 가져온 작품 제목·회차 제목이 틀렸거나 아예 한국어 값을 못 구했을 때, 어드민이 그 한 칸을 직접 고쳐 넣는 자리다. 잡을 돌릴 필요가 없다 — 검수 리드타임 안에서 즉시 반영된다. 한국어 제목은 수집 전에도 미리 넣을 수 있다: 한국어 값이 안 잡힌 잔량을 푸는 채널이라 수집 완료를 기다리게 하면 표면 자체가 무용해지기 때문이다. 회차 제목은 반대로 회차 축에 이미 있는 회차만 고칠 수 있다.

첫째, 사람이 고친 값에 manual 유래 표지를 찍어 이후 재수집이 그 값을 덮지 못하게 하려는 것이다. 둘째, 저장과 파급을 분리하려는 것이다 — 이 함수는 값과 교정 시각만 남기고, 그 교정이 무엇을 다시 만들게 할지는 다음 증분 잡이 교정 마커를 보고 판단한다.

```sql
CREATE OR REPLACE FUNCTION contract.correct_anime_meta(
    anime_id BIGINT,
    field TEXT,
    value TEXT,
    episode_ordinal INTEGER DEFAULT NULL,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `anime_id` | BIGINT | 교정 대상 작품 id. |
| `field` | TEXT | 고칠 칸의 이름. title_ko(작품 한국어 제목) · episode_title_ko(회차 한국어 제목) · episode_title_en(회차 영어 제목) 셋 중 하나. |
| `value` | TEXT | 그 칸에 넣을 사람 권위 값. 비거나 공백뿐이면 거부한다. |
| `episode_ordinal` | INTEGER DEFAULT NULL | 회차 제목 교정일 때의 통산 회차 번호. 작품 제목 교정에는 쓰지 않고, 회차 제목 교정에는 필수이며 회차 축에 실재해야 한다. |
| `actor_name` | TEXT DEFAULT NULL | 교정한 어드민 이름. 선언상 기본값이 있을 뿐 본문에서 필수로 강제한다. |

- **무엇이 변하나**: field가 title_ko면 anime_meta의 그 작품 행에 title_ko를 쓰고 title_ko_provenance를 manual로, correction_field를 title_ko로, corrected_at·updated_at을 호출 시각으로 찍는다. 행이 없으면 만든다. field가 episode_title_ko 또는 episode_title_en이면 anime_meta_episode의 (작품, 회차) 행에 해당 제목 열과 그 열의 유래 열(manual), correction_field, corrected_at, updated_at을 같은 식으로 쓰고 역시 행이 없으면 만든다. corrected_at은 파급 판별에 쓰이는 값이라 늘 갱신된다. 충돌 지목은 컬럼 목록이 아니라 제약 이름으로 한다 — 컬럼 목록 형태는 같은 이름의 함수 파라미터와 모호해져 실행 시 거부되기 때문이다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐이면 거부한다(판정자 감사).
  - 교정 값이 NULL이거나 공백뿐이면 거부한다(빈 값으로 제목을 지우는 경로를 열지 않는다).
  - field가 title_ko · episode_title_ko · episode_title_en 밖이면 거부한다.
  - 회차 제목 교정(episode_title_ko · episode_title_en)인데 episode_ordinal이 NULL이면 거부한다.
  - 회차 제목 교정인데 그 회차가 회차 축(episode_axis)에 없으면 거부한다 — 축 밖 회차 교정이 조용히 새 행을 만들지 않게 한다.
- **반환**: 언제나 true다 — 그 칸이 사람 권위 값으로 확정됐다는 뜻이다. 작품 축 교정은 그 자리에서 바로 true를 돌려주고 회차 축 교정은 갱신 후 돌려준다.
- **저장 뒤 파급**: 저장 시점에는 아무 잡도 발화하지 않는다. 남긴 교정 마커와 교정 시각을 다음 증분 잡이 감지해 파급을 수행한다 — 이름 로스터 재유도, 그리고 그 제목을 실은 뷰의 재물질화 해당분이다.

**예시 — 작품 한국어 제목을 확정 입력한다**

```sql
SELECT contract.correct_anime_meta(21, 'title_ko', '원피스', NULL, '김민우');
```
즉시 반영되고 유래가 manual로 찍혀 재수집이 덮지 못한다. 로스터 재유도 등 파급은 다음 증분 잡이 감지한다.

**예시 — 회차 한국어 제목 오역을 고친다**

```sql
SELECT contract.correct_anime_meta(21, 'episode_title_ko', '나는 루피! 해적왕이 될 사나이!', 1, '김민우');
```
episode_* 필드는 회차 번호가 필수다. 축에 없는 회차·빈 값·enum 밖 필드는 예외로 거부된다.

#### `register_manual_term` — 비인물 수기 사전 등재·교정

**화면에서 (예상)** — 글로서리 탭의 수기 사전 섹션(신설)의 등재·교정 폼이 적합하다.

**언제 쓰나** — 인물이 아닌 표면(기술·조직·장소·기물 같은 고유 표현)의 한국어 표기를 어드민이 직접 못 박을 때 쓴다. 기계가 낸 표기가 마음에 들지 않거나 표기가 갈리고 있을 때, 같은 표면으로 다시 부르면 그것이 곧 교정이다 — 등재와 교정을 한 표면으로 묶어 대상 존재 여부로 갈리는 분기를 만들지 않는다. 물러 뒀던 표면을 다시 쓰기로 했을 때도 이 함수 한 번이 곧 철회 해제다.

첫째, 저장 키가 (작품, 정규화 표면)이라 표기 분열이 누적되지 않는다 — 공백·가운뎃점·하이픈·어깨점·마침표를 털고 소문자로 접은 키가 같으면 같은 행이므로 표기 변형이 각각 등재로 쌓이지 않는다. 둘째, 이 사전은 명령이 아니라 입력이다 — 저장 시점에 소화할 파급이 없어서 검수 명령 큐를 경유하지 않고 즉시 반영한다.

```sql
CREATE OR REPLACE FUNCTION contract.register_manual_term(
    anime_id BIGINT,
    surface_en TEXT,
    display_ko TEXT,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `anime_id` | BIGINT | 등재 대상 작품 id(사전은 작품별이다). |
| `surface_en` | TEXT | 등재할 원 표면(영문 표기). 유일성은 이 값을 정규화한 키로 판정한다 — 공백·가운뎃점·하이픈·어깨점·마침표를 털고 소문자로 접은 값이 같으면 같은 행이다. |
| `display_ko` | TEXT | 그 표면에 못 박을 한국어 표기(사람 권위 값). 재등재하면 이 값이 덮인다. |
| `actor_name` | TEXT DEFAULT NULL | 등재·교정한 어드민 이름. 선언상 기본값이 있을 뿐 본문에서 필수로 강제한다. |

- **무엇이 변하나**: glossary_manual_term에 (작품, 정규화 표면) 키로 행을 삽입하거나 갱신한다. 갱신 분기에서는 surface_en(원 표면도 최신 입력으로), display_ko(사람 권위 최신값), actor_name, updated_at을 덮고, 재등재가 곧 철회 해제이므로 철회 스탬프 3열(withdrawn_at · withdrawn_by · withdraw_reason)을 NULL로 지운다. 정규화 표면 키는 생성 열이라 바뀌지 않는다. 표면·표기·행위자 이름은 모두 앞뒤 공백을 털어 저장한다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐이면 거부한다(등재자 감사).
  - 등재 표면이 NULL이거나 공백뿐이면 거부한다.
  - 등재 표기가 NULL이거나 공백뿐이면 거부한다(어느 표면에 대한 거부인지 예외 메시지에 표면을 담는다).
- **반환**: 언제나 true다 — 그 표면의 한국어 표기가 사람 권위 최신값으로 서 있다는 뜻이고, 물려 있었다면 그 표시가 풀렸다는 뜻이기도 하다.
- **저장 뒤 파급**: 파급은 다음 글로서리 실행이다. 이 사전 내용이 글로서리 완결도 해시의 성분이라 등재·교정 자체가 재실행을 발화시키고, 반영된 표기 변경이 재물질화 트리거를 남긴다. 검수 명령 큐를 거치지 않는 이유는 저장 시점에 소화할 파급이 없기 때문이다.

**예시 — 비인물 용어의 공식 표기를 사전에 박는다**

```sql
SELECT contract.register_manual_term(21, 'Grand Line', '위대한 항로', '김민우');
```
정규화 표면 키(grandline) 기준 upsert라 「Grand Line」과 「Grand-Line」이 다른 행이 되지 않는다. 교정도 같은 호출(재등록)이고, 철회돼 있던 표면이면 철회가 풀린다.

#### `withdraw_manual_term` — 수기 사전 등재 철회

**화면에서 (예상)** — 글로서리 탭의 수기 사전 섹션의 행별 철회 버튼이 적합하다.

**언제 쓰나** — 수기 사전에 잘못 올린 표면을 「사전이 아예 다루지 않게」 하고 싶을 때 쓴다. 등재에 역방향이 없던 동안 어드민이 할 수 있는 것은 그 표면을 다른 값으로 덮는 것뿐이었는데, 그 우회는 무엇으로 덮든 그 값이 계층 최우선 채널로 파이프라인에 들어간다 — 표기를 고치는 문제가 아니라 등재 자체가 잘못인 갈래를 이 함수가 담당한다. 다시 쓰기로 마음이 바뀌면 등재 함수를 다시 부르는 것이 곧 해제다.

첫째, 행을 지우지 않고 표시만 붙인다 — 누가 언제 왜 물렀나가 남아야 재등재 판단의 감사가 성립한다. 둘째, 별도 해제 표면을 두지 않는다 — 해제만 하고 표기는 옛것 그대로인 상태가 옳은지는 아무도 판정하지 않기 때문이다(철회의 이유가 그 표기 자체일 수 있다).

```sql
CREATE OR REPLACE FUNCTION contract.withdraw_manual_term(
    anime_id BIGINT,
    surface_en TEXT,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `anime_id` | BIGINT | 철회 대상 작품 id. |
| `surface_en` | TEXT | 물릴 등재의 원 표면. 등재와 같은 정규화를 거쳐 키로 대조하므로 등재 당시와 표기 변형이 달라도 같은 행에 닿는다. |
| `actor_name` | TEXT DEFAULT NULL | 철회한 어드민 이름. 선언상 기본값이 있을 뿐 본문에서 필수로 강제한다. |
| `reason` | TEXT DEFAULT NULL | 자유 서식 철회 사유(감사 전용 — 기계가 소화하지 않는다). |

- **무엇이 변하나**: 입력 표면을 등재와 같은 문자류 규칙으로 정규화해(공백·가운뎃점·하이픈·어깨점·마침표 제거 후 소문자) 그 키의 행을 FOR UPDATE로 잠근다. 아직 철회 상태가 아니면 withdrawn_at을 호출 시각으로, withdrawn_by를 공백 턴 행위자 이름으로, withdraw_reason을 입력 사유로 채우고 updated_at도 같은 시각으로 갱신한다(갱신하지 않으면 어드민 목록의 정렬·최신성이 철회를 모른다). 이미 철회 상태면 아무 열도 건드리지 않는다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐이면 거부한다(철회자 감사).
  - 철회 표면이 NULL이거나 공백뿐이면 거부한다.
  - 표면을 정규화한 결과가 빈 문자열이면 거부한다(구두점·분리자뿐인 표면은 어떤 등재와도 대조되지 않는다).
  - 그 키의 등재 행이 없으면 거부한다 — 없는 등재를 물렀다고 성공을 돌려주면 어드민은 오타로 친 표면에도 「철회했다」는 응답을 받는다.
- **반환**: 언제나 true다. 뜻은 「이번 호출이 무언가를 바꿨다」가 아니라 「이 등재는 철회 상태다」다 — 재철회는 최초 스탬프를 유지한 채 true를 돌려준다(두 번째 호출을 실패로 돌리면 재시도가 오류가 되고, 스탬프를 덮으면 누가 언제 처음 물렀나라는 감사의 값이 사라진다).
- **저장 뒤 파급**: 철회분은 파이프라인 소비 맵에서 빠진다 — 다음 글로서리 실행부터 그 표면은 등재가 없는 자리로 돌아가 하위 계층이 다시 판정한다. 어드민 읽기 표면에는 철회 스탬프와 산출 상태 열을 달고 그대로 남아, 같은 표면을 다시 등재할지 판단할 근거가 된다.

**예시 — 잘못 등재한 사전 표면을 물린다**

```sql
SELECT contract.withdraw_manual_term(21, 'Grand Line', '김민우', '공식 표기 미확정 — 일반 번역으로 환원');
```
행은 남고 철회 표시만 붙는다. 파이프라인 소비에서 빠져 그 표면은 일반 번역으로 돌아간다. 미등재 표면이면 거부.

#### `withdraw_glossary_entry` — 글로서리 등재 철회

**화면에서 (예상)** — 글로서리 탭의 행 액션으로 표기 교정과 **별개의** 「등재 철회」 버튼이 적합하다 — 고쳐 쓸 표기가 없는 잘못된 등재의 구제라 교정 폼과 갈래를 나눠야 한다.

**언제 쓰나** — 글로서리에 오른 등재 자체가 잘못일 때 쓴다. 표기 교정은 「이 표기를 저 표기로 바꿔라」만 말할 수 있어서, 고쳐 쓸 표기가 애초에 없는 행 앞에서는 무력하다 — 원작 문서가 이름 없는 인물을 부르는 서술구가 인물 엔티티로 민팅돼 음차가 등재된 부류가 실측된 그 갈래다. 어드민 글로서리 화면에서 그 행을 지목해 물린다. 다시 쓰기로 하면 표기 수기 교정(= 재등재)이 곧 해제다.

첫째, 행을 지우지 않고 표시만 붙인다 — 감사가 남아야 재등재 판단이 서고, 무엇보다 파이프라인의 완결도 판정이 행 존재를 세기 때문에 지우면 다음 잡이 그 엔티티를 미달로 보고 같은 표기를 다시 산출한다(물린 표기가 매 잡 되살아나는 진동). 둘째, 대상 지목을 엔티티 키로 한다 — 이 표의 유일성 축이자 어드민 화면이 읽는 행 키다. 표면으로 지목하면 같은 표면을 가진 엔티티 행과 용어 행이 한 번에 걸려 지목하지 않은 등재까지 물린다.

```sql
CREATE OR REPLACE FUNCTION contract.withdraw_glossary_entry(
    anime_id BIGINT,
    entity_id TEXT,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `anime_id` | BIGINT | 철회 대상 작품 id. |
| `entity_id` | TEXT | 물릴 등재의 엔티티 키. 이 표의 유일성 축이자 어드민 화면이 읽는 행 키라 표면 대신 이 값으로 지목한다. 앞뒤 공백은 털어 대조한다. |
| `actor_name` | TEXT DEFAULT NULL | 철회한 어드민 이름. 선언상 기본값이 있을 뿐 본문에서 필수로 강제한다. |
| `reason` | TEXT DEFAULT NULL | 자유 서식 철회 사유(감사 전용 — 기계가 소화하지 않는다). |

- **무엇이 변하나**: glossary_entry의 (작품, 엔티티 키) 행을 FOR UPDATE로 잠그고, 아직 철회 상태가 아니면 withdrawn_at을 호출 시각으로, withdrawn_by를 공백 턴 행위자 이름으로, withdraw_reason을 입력 사유로 채우고 updated_at도 같은 시각으로 갱신한다(갱신하지 않으면 재물질화 판별과 검수 정렬이 철회를 모른다). 이미 철회 상태면 아무 열도 건드리지 않는다. 엔티티 키는 앞뒤 공백을 턴 값으로 대조한다. 이 3열은 기계 산출 upsert의 갱신 목록에 없어서 재산출이 스탬프를 지우지 못한다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐이면 거부한다(철회자 감사).
  - 철회 대상 엔티티 키가 NULL이거나 공백뿐이면 거부한다.
  - 그 (작품, 엔티티 키) 등재 행이 없으면 거부한다 — 없는 등재를 물렀다고 성공을 돌려주면 어드민은 오타로 친 키에도 「철회했다」는 응답을 받는다.
- **반환**: 언제나 true다. 뜻은 「이번 호출이 무언가를 바꿨다」가 아니라 「이 등재는 철회 상태다」다 — 재철회는 최초 스탬프를 유지한 채 true다(두 번째 호출을 실패로 돌리면 정합 재수행이 오류가 되고, 스탬프를 덮으면 감사의 값이 사라진다).
- **저장 뒤 파급**: 철회분은 파이프라인 소비에서 통째로 빠진다 — 지역화 단계의 강제 주입, 게이트의 표기 교체, 마스킹 표면, 자막 표면 연결이 전부 그 행을 건너뛰고, 그 표면은 등재가 없는 자리로 돌아가 산문 번역의 일반 경로로 흐른다. 기계 재산출은 철회를 풀지 못하고, 해제는 사람의 새 판정(표기 수기 교정 = 재등재) 하나뿐이다. 어드민 읽기 표면에는 철회분도 그대로 실려 산출 상태 열로 갈린다.

**예시 — 서술구가 인물로 등재된 행을 철회한다**

```sql
SELECT contract.withdraw_glossary_entry(
  21, '21:character:iso:d9d27f5bd36d', '김민우', '무명 지칭 서술구(a girl) — 인물 아님');
```
고쳐 쓸 표기가 없는 잘못된 등재의 구제 수단이다. 철회 후 그 표면은 일반 번역으로 흐르고, 기계 재산출이 철회를 되살리지 못한다.

#### `map_subtitle_file` — 자막 파일 주소를 회차에 직접 매핑

**화면에서** — 자막 매핑 화면에서 「이 회차 자막은 이 파일이다」를 주소로 직접 지정한다. 매핑 확정(`enqueue_review_command(mapping_correct)`)이 **소스가 이미 나열한 파일의 회차 번호만** 고치는 데 반해, 이쪽은 소스 목록에 없는 파일도 붙인다.

**언제 쓰나** — 자막 소스가 그 작품의 엔트리를 못 찾았거나, 파일이 목록에 있어도 파일명이 파서·검색에 안 걸려 후보로 뜨지 않을 때다. 종전에는 사람이 주소를 알고 있어도 붙일 방법이 없어서 그 회차는 무자막 폴백이거나 부재 확정 대상이었다.

**설계 근거** — 목록 조회를 거치지 않는다. 확정 명령은 소화 전에 그 파일이 소스 목록에 실재하는지 확인하는데, 그 확인이 곧 「목록에 없는 파일은 붙일 수 없다」는 제약이다. 이 계약은 주소를 매핑 행에 함께 남겨 파이프라인이 목록을 묻지 않고 그 주소로 바로 가져간다.

즉시 쓰기다(명령 큐 비경유 — 곡 등재·수기 사전과 같은 계열). 소화할 파급이 없고, 다음 잡이 그 회차를 다시 태울 때 자막이 붙어 있으면 된다.

```sql
CREATE FUNCTION contract.map_subtitle_file(
    anime_id BIGINT,
    episode_ordinal INT,
    file_url TEXT,
    source_key TEXT DEFAULT NULL,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
```

| 파라미터 | 필수 | 의미 |
|---|---|---|
| `anime_id` | 필수 | 작품 식별자. |
| `episode_ordinal` | 필수 | 통산 회차. 방영 축에 있어야 한다. |
| `file_url` | 필수 | 자막 파일의 https 절대 주소. 파이프라인이 이 주소로 그대로 가져간다. |
| `source_key` | 선택 | 소스측 식별자. 생략하면 주소 자체가 키가 된다. |
| `actor_name` | 필수 | 매핑한 어드민 이름. |

**무엇이 변하나** — 그 회차의 자막 매핑 행이 수기 유래로 서고 주소가 함께 남는다. 같은 키로 다시 부르면 행을 갈아 끼운다(멱등). 그 회차에 남아 있던 **미확정** 자막 부재 후보는 함께 걷힌다 — 자막이 붙었으니 부재 후보가 더는 참이 아니다. 사람이 이미 「자막 없음」으로 확정한 행은 건드리지 않는다: 그 판정을 뒤집는 것은 이 계약의 몫이 아니고, 남겨 두면 두 판정이 충돌한 사실이 화면에 보인다.

**거부** — ① 행위자 이름 결손 ② 주소 결손 ③ https 절대 주소가 아닌 값 ④ 방영 축에 없는 회차. 조용히 받아 주면 매핑 행은 「붙었다」로 남는데 조회는 계속 실패해서, 어드민은 반영된 줄 알고 그 회차의 격리 원인을 영영 못 찾는다.

**반환** — 성공하면 참.

**우선순위** — 사람이 매단 주소가 소스 목록보다 앞선다. 이 통로의 존재 이유가 목록에 없는 파일을 붙이는 것이라, 목록을 먼저 보면 그 파일은 영영 안 걸린다. 사람 판정이 결정적 매칭보다 앞서는 것은 회차 확정과 같은 규율이다.

```sql
SELECT contract.map_subtitle_file(
    21, 2, 'https://subs.example/entry/1001/files/one-piece-02.ja.srt', NULL, '김민우'
);
```

붙은 결과는 `v_subtitle_mapping`의 그 회차 행에서 확인한다 — 확정 갈래의 `file_url`이 종전에는 항상 비어 있었고, 이제 사람이 매단 주소가 그 자리에 실린다.

### 4.8 곡

#### `register_song` — 삽입곡 수기 등재·교정

**화면에서 (예상)** — 곡 검수 탭(신설)의 수기 곡 등재 폼이 적합하다.

**언제 쓰나** — 위키에 음악 카탈로그 표가 없어 곡 목록을 수집할 수 없는 작품, 그리고 어느 오프닝·엔딩 표에도 없는 극중 삽입곡을 어드민이 직접 채워 넣을 때 쓴다. 이미 올린 곡을 고칠 때도 같은 곡명으로 다시 부르는 것이 교정이다 — 대상 존재 여부로 갈리는 표면 분기를 만들지 않는다.

첫째, 사람이 올린 곡도 수집분과 같은 결정론 경로를 타게 하려는 것이다 — 회차 범위 문자열을 그 자리에서 해석해 시작·끝 통산 회차로 접어 두므로 이후 처리에서 수기분과 수집분이 갈리지 않는다. 둘째, 저장할 때마다 그 행을 manual 유래로 찍어 재수집이 사람 값을 덮지 못하게 한다.

```sql
CREATE OR REPLACE FUNCTION contract.register_song(
    anime_id BIGINT,
    title TEXT,
    artist TEXT,
    kind TEXT,
    episode_range TEXT,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `anime_id` | BIGINT | 등재 대상 작품 id. |
| `title` | TEXT | 곡명. (작품, 곡명)이 행 키라 같은 곡명으로 다시 부르면 교정이 된다. 앞뒤 공백류는 털어 저장한다. |
| `artist` | TEXT | 가수·연주자. 비워도 되며(빈 문자열로 저장) 앞뒤 공백류는 턴다. |
| `kind` | TEXT | 곡 종류 — OP(오프닝) · ED(엔딩) · insert(극중 삽입곡) 셋 중 하나. |
| `episode_range` | TEXT | 그 곡이 쓰인 통산 회차 범위 문자열. 단일 회차 N, 닫힌 구간 N-M, 방영 중을 뜻하는 개방 구간 N-, 그리고 이들을 쉼표로 이은 다구간을 받는다. 원 표기는 그대로 보존되고 해석 결과가 시작·끝 회차로 저장된다. |
| `actor_name` | TEXT DEFAULT NULL | 등재·교정한 어드민 이름. 선언상 기본값이 있을 뿐 본문에서 필수로 강제하며, 자동 승격이 일어나면 등록 설정의 행위자 이름도 이 값으로 덮인다. |

- **무엇이 변하나**: anime_song에 (작품, 곡명) 키로 행을 삽입하거나 갱신한다. 곡명·가수는 파이썬 문자열 절단과 같은 공백 집합(스페이스·탭·개행·비분할 공백·전각 공백)으로 앞뒤를 털고, 회차 범위 문자열은 쉼표 다구간까지 해석해 최소 시작 회차와 최대 끝 회차를 뽑아 start_ordinal·end_ordinal로 접는다(구간 하나라도 개방형 N- 이면 끝은 NULL로 둔다 — 미상을 숫자로 채우지 않는다). 원 표기 문자열도 episode_range에 그대로 남겨 파싱 결과와 대조할 수 있게 한다. 유래는 삽입·갱신 모두 manual로 찍고 행위자 이름과 갱신 시각을 남긴다.
덧붙여 곡 목록 원천 자동 승격이 일어난다: 그 작품의 등록 설정에서 삽입곡 원천이 none인 경우에만, 원천을 manual로 바꾸고 블록 선택 집합에 music-releases가 없으면 그 값을 하나 덧붙이며(이미 있으면 그대로 둔다 — 중복을 만들면 다음 재등록이 중복 거부에 걸려 그 행을 못 고친다), 등록 설정의 행위자 이름과 갱신 시각도 이 호출자·시각으로 덮는다.
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐이면 거부한다(등재자 감사).
  - 곡명이 비었거나 공백류뿐이면 거부한다.
  - 곡 종류가 OP · ED · insert 밖이면 거부한다.
  - 회차 범위 문자열이 비었거나 공백류뿐이면 거부한다.
  - 쉼표로 나눈 구간 중 하나라도 N · N-M · N- 형태가 아니면 거부한다(구간 안 공백은 먼저 털고 검사하므로 공백 때문에 캐스트에서 터지지 않는다).
  - 구간의 숫자가 정수 상한(2147483647)을 넘으면 거부한다.
  - 구간의 시작 회차가 1보다 작으면 거부한다(통산 회차는 1-기반이다).
  - 구간의 끝이 시작보다 앞서면 거부한다.
  - 모든 구간을 훑고도 시작 회차를 하나도 못 얻으면 회차 범위 해석 불가로 거부한다.
- **반환**: 언제나 true다 — 그 곡이 사람 권위 값으로 카탈로그에 서 있고, 필요했다면 그 작품의 삽입곡 원천 선언까지 함께 열렸다는 뜻이다.
- **저장 뒤 파급**: 파급은 다음 수집 잡이다. 등재분은 수집분과 같은 결정론 델타 경로를 타서 시작 회차 좌표에 얹히고, 자동 승격으로 삽입곡 블록이 생성 모수에 들어왔다면 그 다음 실행부터 그 블록이 만들어진다. 곡 자산은 명령이 아니라 입력이라 검수 명령 큐를 경유하지 않는다.

**예시 — 카탈로그에 없는 극중 삽입곡을 수기로 올린다**

```sql
SELECT contract.register_song(21, 'Binks'' Sake', 'Straw Hat Pirates', 'insert', '380', '김민우');
```
등록분은 수집분과 같은 결정론 경로로 곡 delta가 된다. 교정은 같은 곡명 재등록이고, 행이 manual로 고정돼 재수집이 덮지 못한다.

#### `record_song_link_verification` — 곡 링크 수동 재확인 기록

**화면에서** — 삽입곡 링크 탭의 자리 패널, 확인 기한 지남·확인 실패 링크 행의 「재확인 기록」이다(FDH-141 FR-12).

**언제 쓰나** — 사람이 링크 원본(YouTube 영상·Spotify 트랙)이 아직 살아 있음을 눈으로 확인했을 때 그 사실을 남긴다. 재검증은 약관 준수 의무인데(YouTube 미인증 API Data 30일 주기 재검증 또는 삭제) 자동 재검증 잡이 유보돼 당분간 사람이 운영으로 지키므로, 기한 준수를 보는 유일한 창구(`v_song_link`)에 확인 결과를 기록할 수단이 이 함수다.

```sql
CREATE OR REPLACE FUNCTION contract.record_song_link_verification(
    link_id UUID,
    verify_days INTEGER,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
```

| 파라미터 | 타입 | 의미 |
|---|---|---|
| `link_id` | UUID | 재확인한 링크 행의 식별자. |
| `verify_days` | INTEGER | 재검증 기한을 지금부터 며칠 뒤로 재설정할지. **값은 호출자가 정한다** — 플랫폼별 임계의 정본은 파이프라인 잡 설정(youtube 21일·spotify 30일)이고, 계약은 약관 상한(1~30일)만 거부한다. 임계 값을 계약에 내장하면 「임계를 아는 주체는 코드 한 곳」(0030 규율)이 깨진다. |
| `actor_name` | TEXT DEFAULT NULL | 확인한 어드민 이름. 선언상 기본값이 있을 뿐 본문에서 필수로 강제한다. |

- **무엇이 변하나**: 그 링크 행의 `last_verified_at`을 지금으로, `verify_due_at`을 지금 + verify_days로 재설정하고, `verify_failed` 마커를 내리며(사람이 확인을 마친 순간 「기한 내 확인 실패」 신호는 해소된다 — 죽음 감지는 `status='removed'` 몫이라는 축 분리 그대로), 확인자 이름을 `last_verified_by`에 남긴다(NULL = 파이프라인 자동 확인, 값 = 사람 — 이 열도 개정 0163이 얹었다). 상태를 가리지 않는다 — 보유 중인 행이면 재확인은 유효하다(약관은 보유 데이터 전체에 걸린다).
- **거부**:
  - 행위자 이름이 NULL이거나 공백뿐이면 거부한다(확인자 감사).
  - `verify_days`가 NULL이거나 1~30 밖이면 거부한다(약관 상한 30일).
  - 그 `link_id`의 행이 없으면 거부한다.
- **반환**: 언제나 true다.
- **저장 뒤 파급**: 없다 — 즉시 쓰기이고 명령 큐를 거치지 않는다. 재확인은 재물질화 대상이 아니고(링크 URL 불변) 기한 산술만 바뀐다. `v_song_link.verify_state` 산출값이 다음 조회부터 due·failed에서 ok로 돌아온다.

**예시 — 기한이 지난 YouTube 링크의 원본 생존을 확인하고 기록한다**

```sql
SELECT contract.record_song_link_verification('195d0073-1c73-48d5-b524-598133de6ecb', 21, '김민우');
```

## 5. 헷갈리기 쉬운 것

- **`payload_preview`는 발췌가 아니라 전문이다.** 이름의 preview는 "게시 전 검수"라는 뜻이다. 검수 판정은 이 전문 위에서 내린다(스포일러-세이프 필드만 담는 것은 payload 자체의 성질이다).
- **취소와 롤백은 다르다.** 명령 취소(`cancel_review_command`)는 아직 소화되지 않은 명령을 회수하는 것이고, 되돌아가는 것은 아무것도 없다. 이미 소화된 교정을 물리려면 역방향 명령(교정 재적재)을, 게시본을 물리려면 게시 롤백(`rollback_view`)을 쓴다.
- **교정과 철회는 다른 갈래다.** 표기가 틀렸으면 교정(`glossary_correct`·재등록)이고, 등재 자체가 잘못됐으면 — 고쳐 쓸 표기가 애초에 없으면 — 철회(`withdraw_*`)다. 철회는 행을 지우지 않고 표시만 남기며, 해제는 재등재 하나뿐이다.
- **쓰기에는 두 계열이 있다.** 등록·교정류(작품 등록·메타 교정·수기 사전·곡 등재·곡 링크 재확인 기록)는 **즉시 저장되는 입력**이고, 잡은 그 파급(재유도·재번역·재물질화)만 나른다. 반려·확정·재생성류는 **명령**으로 쌓였다가 다음 증분 잡이 소화한다 — 검수 화면에서 판정한 것이 화면에 바로 반영되지 않는 이유다(예외: 자막 확정 2종 `mapping_correct`·`subtitle_absence_confirm`은 잡 안에서 노드 루프보다 앞, 자막 매핑 검증 진입 전에 먼저 소화된다). 원천 사실 명령(correction에 `fold_key`가 있는 `delta_correct`)은 「사실만 반영」(`fact_apply`) 잡으로도 소화된다.
- **「사실만 반영」은 뷰를 고치지 않는다.** `fact_apply` 잡은 원천 사실 명령만 소화해 원천 사실·채점·임베딩(챗봇이 읽는 데이터)을 먼저 바꾸고, 뷰는 그대로 둔 채 다시 만들어질 뷰만 기록한다(`v_view_rebuild_pending`·`v_review_queue.rebuild_pending`). 사용자 가이드가 바뀌는 것은 다음 증분 잡(반영 실행·새 회차 발주)이 그 뷰들을 다시 만들 때다. 이 뷰만 고치기·재생성·재번역·글로서리 명령은 이 잡이 건드리지 않는다.
- **재생성 명령의 복원 범위.** 블록 재생성(`block_regen`) 소화는 대상 회차를 그 잡의 계획에 낱개로 편입한다(증분 시작점은 불변). 그 회차의 근원 사실(델타)이 소실돼 있어도 편입이 그 회차를 계획에 넣어 자동으로 다시 뽑는다 — 델타가 살아 있는 단위는 산출물 존재로 스킵되므로 비용은 소실분 재실행에 수렴하고, 어드민이 회차 범위를 손으로 다시 잡을 필요가 없다. 재번역(`retranslate`)은 반경이 뷰층이라 회차를 다시 태우지 않는다.
- **이름이 "큐"라고 대기 목록이 아니다.** `v_review_queue`(전 상태)·`v_glossary`(전 등재)·`v_song_link`(전 링크)·`v_song_review_queue`(전 곡+미해석 줄)·`v_source_mapping`·`v_subtitle_mapping`(전 매핑)은 **상태 전체**를 싣는다 — 화면은 필터로 좁혀 쓴다. 진짜 대기분만 싣는 표면은 `v_enrichment_queue`·`v_subtitle_absence_queue`·`v_promotion_queue`다.
- **판이 쌓였다는 사실은 `v_view_versions`에서만 본문째 보인다.** 전이 이력(`v_view_transition`)만 판 번호를 실어 그 이력을 함께 내고, 그 둘을 뺀 나머지 계약 뷰는 활성 판 하나만 낸다. "재생성했는데 왜 화면이 안 바뀌나"는 대개 활성 포인터·판 선택의 문제다.
