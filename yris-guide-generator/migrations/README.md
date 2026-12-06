# migrations — 스테이징 `yris_guide_gen` DDL (raw SQL)

파이프라인 스테이징 DB(`yris_guide_gen`, PostgreSQL + pgvector — ARCH §6 D-9)의 스키마를
**번호순 raw SQL 파일**로 관리한다. 마이그레이션 도구(Alembic 등)를 두지 않는 이유: 배치
파이프라인이라 런타임 ORM이 없고, DDL 소유가 슬라이스별로 갈려(아래) 파일 단위 소유가 가장 명확하다.

## 규약

- **파일명**: `NNNN_<slice>_<table>.sql` (4자리 순번 · 슬라이스 · 테이블). 순번은 전역 단조 증가.
- **각 슬라이스는 자기 소유 테이블의 마이그레이션만 추가한다.** 타 슬라이스 소유 테이블 DDL을
  이 슬라이스가 넣지 않는다(FDH-88 §1·§6 — 소유물 침범 금지).
- **적용**: `psql "$YRIS_GUIDE_GEN_DSN" -f migrations/NNNN_*.sql`를 순번대로. 멱등을 위해
  `CREATE TABLE IF NOT EXISTS`·`CREATE INDEX IF NOT EXISTS`를 쓴다.
- **기존 파일은 불변 장부다.** 이미 적용된 마이그레이션을 고치지 않고, 컬럼 추가·제약 변경은
  **신규 번호의 `ALTER`**로 얹는다(재적용 멱등은 `ADD COLUMN IF NOT EXISTS` +
  `DROP CONSTRAINT IF EXISTS` → `ADD CONSTRAINT`로 확보. 선례 = 0028).
- **enum류**: PG enum 타입 대신 `TEXT + CHECK` 관행(확장 용이) + **코드 레이어 검증 병행**
  (FDH-94 §3 공통 타입 규약 · FDH-88 §4 전역 확정).

## 소유 매핑

| 파일 | 테이블 | 소유 |
|---|---|---|
| `0001_orchestration_pipeline_job.sql` | `pipeline_job` | **FDH-88** |
| `0002_orchestration_pipeline_step_state.sql` | `pipeline_step_state` | **FDH-88** |
| `0003_collect_episode_axis.sql` | `episode_axis` · `episode_axis_exclusion` · `episode_source_mapping` | **FDH-89** |
| `0004_collect_filler_list.sql` | `filler_list` · `filler_summary` | **FDH-89** |
| `0005_collect_wiki_profile.sql` | `wiki_profile` | **FDH-89** |
| `0006_collect_source_chunk.sql` | `source_chunk` | **FDH-89** |
| `0007_collect_asset.sql` | `asset_episode_title` · `asset_character_image` | **FDH-89** |
| `0008_extract_entity.sql` | `entity` | **FDH-90** |
| `0009_extract_entity_name.sql` | `entity_name` | **FDH-90** |
| `0010_extract_delta.sql` | `delta_version`·`delta_fact`·`delta_active_pointer` | **FDH-90** |
| `0011_process_embedding.sql` | `embedding` | **FDH-92** |
| `0012_process_glossary_entry.sql` | `glossary_entry` | **FDH-92** |
| `0013_process_name_exposure_policy.sql` | `name_exposure_policy` | **FDH-92** |
| `0014_process_reading_summary.sql` | `reading_summary` | **FDH-92** |
| `0015_process_reading_summary_isolation.sql` | `reading_summary_isolation` | **FDH-92** |
| `0016_materialize_materialized_view.sql` | `materialized_view` | **FDH-93** |
| `0017_subtitle_subtitle_fact.sql` | `subtitle_fact` | **FDH-91** |
| `0018_subtitle_reliability_score.sql` | `reliability_score` | **FDH-91** |
| `0019_subtitle_enrichment_candidate.sql` | `enrichment_candidate` | **FDH-91** |
| `0020_subtitle_subtitle_mapping_issue.sql` | `subtitle_mapping_issue` | **FDH-91** (ARCH §4.1 미열거 — 구현 재량 신규, `v_subtitle_mapping` 검수 대상 갈래 백킹) |
| `0021_subtitle_subtitle_derive_status.sql` | `subtitle_derive_status` | **FDH-91** (ARCH §4.1 미열거 — 구현 재량 신규, 회차별 derive 마커·강등률 모수) |
| `0022_publish_review_command.sql` | `review_command` | **FDH-94**(쓰기 계약 ②가 유일 생산 경로 — 오케스트레이터 확정) |
| `0023_publish_contract_schema.sql` | `contract`.{뷰 6종·함수 2종} | **FDH-94**(계약 표면 — §3. 백킹 raw 테이블은 타 슬라이스 소유, 뷰만 등재) |
| `0024_harness_quality_review.sql` | `quality_review` | **FDH-95** |
| `0025_orchestration_onboarding_config.sql` | `onboarding_config` | **FDH-88**(ARCH §6 D-13 — 읽기·검증 주체와 소유 일치. 쓰기는 계약 ③ 등록 함수) |
| `0026_collect_anime_meta.sql` | `anime_meta` · `anime_meta_episode` | **FDH-89**(ARCH §6 D-16. `roster_resolution` 쓰기만 FDH-92 — 크로스 슬라이스 접점) |
| `0027_process_song_link.sql` | `song_link` | **FDH-92**(ARCH §6 D-17) |
| `0028_process_name_exposure_policy_surfaces.sql` | `name_exposure_policy`(0013 확장 — `surfaces`) | **FDH-92** |
| `0029_collect_anime_meta_corrected_at.sql` | `anime_meta` · `anime_meta_episode`(0026 확장 — 교정 마커 = 마지막 교정 시각, SD-13) | **FDH-89** |
| `0030_process_song_link_verify_due.sql` | `song_link`(0027 확장 — `verify_due_at`·상태 6종·승인 부분 유니크) | **FDH-92**(SD-8·9·10·12) |
| `0031_process_glossary_provenance_manual.sql` | `glossary_entry`(0012 확장 — provenance `manual`·수기 교정 보호) | **FDH-92**(SD-14) |
| `0032_materialize_prose_input_hash.sql` | `materialized_view`(0016 확장 — 입력 해시 2층 `prose_input_hash`) | **FDH-93**(§3 해시 2층·FDH-95 §6 멱등 키) |
| `0033_publish_contract_meta_link_surface.sql` | `contract`.{`v_anime_meta`·`v_song_link_queue`·`correct_anime_meta`} + `review_command` 어휘 10종(0022 확장) + `enqueue_review_command` 재정의 | **FDH-94**(계약 표면 — §3. 백킹 raw는 FDH-89·92 소유, 뷰·함수만 등재) |
| `0034_process_glossary_superseded_display.sql` | `glossary_entry`(0012 확장 — 폐용 KO 표기 목록·gate② 교체 채널) | **FDH-92**(FDH-92 §1 표기 반영 권위) |
| `0035_process_song_search_attempt.sql` | `song_search_attempt` | **FDH-92**(SD-20 — 후보 0 곡 재검색 백오프·정지 축) |
| `0036_process_input_hash.sql` | `process_input_hash` | **FDH-92**(글로서리·요약 완결도 마커 — `process/node.exists()` 재실행 스킵 축) |
| `0037_materialize_translation_cache.sql` | `translation_cache` | **FDH-93**(SD-18 — 잡을 넘는 번역 재사용) |
| `0038_collect_episode_source_mapping_marker.sql` | `episode_source_mapping`(0003 확장 — `provenance_revision`·`marker`) | **FDH-89** |
| `0039_materialize_materialized_view_trace.sql` | `materialized_view`(0016 확장 — 생성 런 `generated_trace_id`) | **FDH-93**(SD-27) |
| `0040_extract_delta_version_trace.sql` | `delta_version`(0010 확장 — 생성 런 `generated_trace_id`) | **FDH-90**(SD-27 — 크로스 슬라이스 경위는 파일 머리 주석) |
| `0041_materialize_materialized_view_masking_stamp.sql` | `materialized_view`(0016 확장 — 마스킹 관측 스탬프 `mask_token_count`·`masked_surfaces`) | **FDH-93**(SD-35 — 위험 신호 ⑤ 재정의와 짝) |
| `0042_collect_episode_axis_episode_title.sql` | `episode_axis`(0003 확장 — 회차 원제, 페이지 제목과 별도 축) | **FDH-89**(SD-40) |
| `0043_publish_source_mapping_queue.sql` | `contract`.{`v_source_mapping_queue`} + `review_command` 어휘 11종(0022·0033 확장) + `enqueue_review_command` 재정의 | **FDH-94**(SD-41 — 계약 표면. 백킹 raw `episode_source_mapping`은 FDH-89 소유, 뷰·함수만 등재) |
| `0044_process_glossary_manual_term.sql` | `glossary_manual_term`(신설 — 비인물 수기 사전) + `glossary_entry`(0012 확장 — match_stage 값 집합 6종) | **FDH-92**(SD-46 — 등록형 유입·쓰기는 계약 ⑤) |
| `0045_publish_contract_manual_term_surface.sql` | `contract`.`register_manual_term`(쓰기 계약 ⑤) | **FDH-94**(계약 표면 — 백킹 raw는 FDH-92 소유 0044, 함수만 등재. 0033 선례) |
| `0046_collect_wiki_profile_music_catalog.sql` | `wiki_profile`(0005 확장 — `music_page`·`music_sections`) | **FDH-89**(SD-45 ① — 작품 음악 카탈로그 프로파일. 사람 등록값·재학습 비파괴) |
| `0047_collect_anime_song.sql` | `anime_song`(신설 — 작품 음악 자산) | **FDH-89**(SD-45 — 곡 목록 원천 2채널의 착지점. 쓰기는 수집 경로 + 계약 ⑥) |
| `0048_process_glossary_term_row.sql` | `glossary_entry`(0012 확장 — 엔티티 비의존 용어 행 키 계열 `{작품ID}:term:{정규화 표면}` 예약·비인물 고정 CHECK) | **FDH-92**(SD-49 — 계약 뷰·인덱스 개정 불요. 실측 근거는 파일 머리 주석) |
| `0049_extract_delta_provenance_collected.sql` | `delta_version`(0010 확장 — provenance `collected` 추가) | **FDH-90**(SD-45 — LLM 비경유 결정론 수집 유래 값) |
| `0050_publish_contract_song_surface.sql` | `contract`.`register_song`(쓰기 계약 ⑥) | **FDH-94**(계약 표면 — 백킹 raw는 FDH-89 소유 0047, 함수만 등재. 0045 선례) |
| `0051_collect_episode_axis_exclusion_special.sql` | `episode_axis_exclusion`(0003 확장 — 사유 `special`·통산 좌표) + 통산 0 이하 오염 행 1회 정리 | **FDH-89**(SD-56 — 특별편 통산 축 제외 라우팅) |
| `0053_materialize_semantic_review.sql` | `semantic_review`(신설 — 의미 누수 자문 기록) | **FDH-93**(SD-57 ④ — 비차단 자문의 착지점. 멱등 축 = 뷰 4튜플·프로즈 해시·프롬프트 버전) |
| `0054_extract_entity_suspicion.sql` | `entity_suspicion`(신설 — 정합 의심 surface 큐 백킹) | **FDH-90**(SD-57 ③ — 행 수명 = 마지막 정합 실행. 해소 명령 없음, 원인 교정 → 재정합) |
| `0060_publish_contract_advisory_surface.sql` | `contract`.{`v_entity_suspicion_queue`·`v_semantic_review_queue`} | **FDH-94**(SD-57 ③④ — 계약 표면. 백킹 raw는 FDH-90·93 소유 0054·0053, 뷰만 등재. 0043 선례) |
| `0061_materialize_materialized_view_repair_stamp.sql` | `materialized_view`(0016 확장 — 재수리 라운드 `harness_repair_rounds`) | **FDH-93**(SD-57 ② — 수리된 뷰의 하네스 승계 차단 축 + 관측) |
| `0062_extract_delta_version_body_hash.sql` | `delta_version`(0010 확장 — 본문 정규화 해시 `body_hash`) | **FDH-90**(SPEC §3 민팅 규약 이행 — 하류 스테일 판별·파생 키 버전 성분) |
| `0169_extract_delta_usage_mark.sql` | `delta_usage_mark`(신설 — 새 사실 없이 이번 회차에 쓰인 기존 항목의 사용 기록, 능력표) | **FDH-90**(사용 보고는 사실이 아니라 표시 — delta 체인 밖 별도 표, (회차×블록) 단위 통째 교체) |
| `0170_subtitle_episode_presence.sql` | `episode_presence`(신설 — 자막 화자 표기·이름 언급을 수집 캐릭터 참조에 이은 회차 등장 근거) | **FDH-91**(원문 비저장 — 표기·줄 번호만, 결정적 산출이라 (회차×트랙) 통째 교체; 소비처는 능력표의 「그 회차 등장 인물」 축) |
| `0171_extract_entity_identity.sql` | `entity`(0008 확장 — 병합 간선 `merge_origin`·`merge_locked`·`merged_at` + 순환 차단 트리거, 이름 분류 `name_class`·`name_class_origin`) | **FDH-90**(병합은 원천을 지우지 않는 간선 — 읽는 쪽이 `registry/identity.py`로 대표 id를 푼다; 되돌리기 = 간선 비우기 + 잠금) |
| `0172_process_glossary_entry_roster_link.sql` | `glossary_entry`(0012 확장 — `roster_display_ko`·`retired_display_ko`) | **FDH-92**(짧게 부른 이름의 표기가 로스터 전체 이름 행과의 연결을 잃지 않게 연결 표기를 따로 싣고, 은퇴한 기계 표기로 굳은 번역 캐시를 가려낼 재료를 남긴다) |
| `0173_publish_glossary_merged_first_appearance.sql` | `contract.v_glossary`(0168 정의 — 첫 등장 회차를 병합 무리 전원의 키로 집계) | **FDH-94**(컬럼 불변 — 산출식 한 줄 교체) |
| `0174_process_name_exposure_policy_masking_basis.sql` | `name_exposure_policy`(0013 확장 — `masks_surfaces`·`reveal_basis`) | **FDH-92**(집단·서술 지칭은 가림 축에서 빠지고, 결정적 연결로 얻은 공개 회차는 매 실행 다시 계산 — 자막 근거만 단조) |
| `0175_materialize_cast_gate_outcome_registry_digest.sql` | `cast_gate_outcome`(0152 확장 — `registry_digest`) | **FDH-93**(병합·이름 분류의 원어 뷰 반영 표식 — 물질화를 끝까지 돈 잡이 적고, 다음 잡이 지문이 다르면 산출된 뷰 전량을 해시 비교 후보로 올린다) |
| `0176_materialize_view_build_recipe.sql` | `materialized_view`(확장 — `build_recipe`·`judge_input_digest`·`repair_memo`) | **FDH-93**(입력 해시에서 제조법을 빼고 판마다 제조 기록을 남긴다 — 재채점은 심판 입력 지문으로, 채택된 수리는 재조립 때 되살린다) |
| `0177_materialize_translation_cache_origin.sql` | `translation_cache`(0037 확장 — `origin`) | **FDH-93**(캐시 네임스페이스가 번역 세대로 바뀌어 같은 세대면 재사용 — 어느 제조법의 번역인지는 행이 기억한다) |
| `0178_subtitle_fact_evidence.sql` | `subtitle_fact`(0017 확장 — 근거 축 `evidence`: `model`·`scan_mention`·`scan_speaker`) + 옛 스캔 행 일괄 표시 | **FDH-91**(모델 파생·대사 스캔·화자 표기 근거가 한 배치에 같은 모양으로 실려 출처가 서술 문구로만 갈리던 자리. 코드가 이 열에 쓰므로 코드보다 먼저 적용) |
| `0179_subtitle_name_fragment.sql` | `subtitle_name_fragment`(신설 — 자막이 읽기 병기·구분자를 넣어 쓴 줄로 확인해 준 이름 조각, 회차별) | **FDH-91**(원문 비저장 — 조각·인물 참조·회차만. 확인이 앞 회차 자막에 있을 수 있어 다음 회차 파생·재처리가 읽는다. 결정적 산출이라 회차 통째 교체. 코드가 이 표에 쓰므로 코드보다 먼저 적용) |
| `0183_collect_episode_axis_season_source.sql` | `episode_axis`(0003 확장 — `season_source`: `fandom`·`anilist`) + 기존 시즌 행 `fandom` 1회 채움 | **FDH-89**(시즌 없는 위키는 등록 AniList 시즌별 회차 수로 시즌을 채우고, 시즌 라벨이 어디서 왔는지 회차마다 남긴다. 코드가 이 열에 쓰므로 코드보다 먼저 적용) |
| `0186_subtitle_derive_status_drop_diagnostics.sql` | `subtitle_derive_status`(0021 확장 — `model_fact_count`·`dropped_fact_count`·`drop_reasons` JSONB, 정상 파생만 채움·그 외 NULL) | **FDH-91**(모델이 낸 사실 수와 적재 전 탈락 수·사유를 남긴다 — 인용 검증 전량 탈락이 「산출량 부족」 신호로만 보이던 자리. 원문 비저장 무저촉. 코드가 이 열에 쓰므로 코드보다 먼저 적용) |
| `0187_orchestration_onboarding_config_use_subtitle.sql` | `onboarding_config`(0025 확장 — `use_subtitle` BOOLEAN NOT NULL DEFAULT false) | **FDH-88**(위키 줄거리가 예고문뿐이거나 비어 있는 작품만 회차별로 자막에서 줄거리를 만들기로 한 작품 단위 스위치. 기본 꺼짐 — 꺼진 작품의 동작은 이 열 이전과 같다. 저장 칸은 NOT NULL이라 「안 켰다」와 「모른다」가 갈린다) |
| `0188_publish_register_use_subtitle.sql` | `contract.register_onboarding_config`(0166 전문 교체 — 맨 뒤 `use_subtitle` 인자 DEFAULT NULL = 저장값 유지, 옛 8인자 시그니처 제거·권한 재부여) + `contract.v_onboarding_registration`(말미 1열) | **FDH-94**(등록 함수가 매 호출 전 항목을 덮어써 이 인자를 모르는 어드민 폼으로 재등록하면 켜 둔 값이 꺼지던 자리 — 생략만 COALESCE로 유지한다. 두 오버로드가 공존하면 위치 인자 8개 호출이 모호성으로 실패하므로 옛 시그니처를 먼저 떨어뜨린다) |
| `0189_collect_episode_plot_basis.sql` | `episode_plot_basis`(신설 — 회차 줄거리 원천 판정 장부: 원천 `wiki`·`subtitle`, 사유, 판정 당시 영어 글자 수·기준·위키 리비전, 판정 잡·시각) | **FDH-89**(자막 사용 작품만 회차마다 한 번 정하고 행이 곧 고정이다 — 없을 때만 INSERT. 재수집이 위키가 채워진 걸 보고 뒤집으면 이미 자막 줄거리에서 나온 delta가 위키 원천 회차로 둔갑한다. 행이 없는 회차는 위키 원천이라 꺼진 작품은 행이 하나도 생기지 않는다. 원문 비저장 — 글자 수만) |
| `0190_collect_character_cast_name_parts.sql` | `character_cast`(0146 확장 — `name_first`·`name_last`, NULL 허용) | **FDH-89**(자막 줄거리 이름표가 대사에서 불린 원어 조각만 허용하고 그 조각을 영문 낱말에 잇는 재료. 라틴 전체 표기를 공백으로 갈라 대신하면 한 덩어리 통칭이 둘로 갈려 앞 낱말이 이름처럼 열린다. 출연 목록 변경 감지는 이 두 칸을 비교하지 않아 처음 채워지는 재수집이 재물질화 스윕을 일으키지 않는다) |
| `0191_subtitle_synopsis.sql` | `subtitle_synopsis`(신설 — 자막 줄거리 판: 상태·격리 사유·입력 해시·시도 수·트랙·다이제스트·꼬리 컷·복습 줄·이름표·모델/문면/규칙 버전·원천 판정 시각) + `subtitle_synopsis_sentence`(신설 — 판 안 문장: 영어 서술·근거 줄 번호·상태·결함 코드·검증 판정/사유) + 활성 부분 유일 색인 | **FDH-91**(자막 원천 회차의 추출 입력이 될 파생 서술. 원문 비저장 — 자막 줄 텍스트·개요 본문 열이 없고 다이제스트·줄 번호·영어 서술·이름 표기만 남는다. 시도마다 새 판(추가 전용)이고 accepted 판 하나가 활성이며 한 번 만든 활성 판은 고정이다 — 그 회차의 delta가 그 판에서 나온다. accepted 문장은 근거 줄과 독립 검증 통과를 표가 강제한다. 코드가 이 표에 쓰므로 코드보다 먼저 적용) |
| `0192_orchestration_job_status_synopsis_stage.sql` | `contract.v_job_status`(0145 전문 교체 — 단계 어휘에 `subtitle_synopsis` 4번 편입, 뒤 단계 순번 하나씩 밀림) | **FDH-88 + FDH-94**(자막 원천 회차의 줄거리 노드가 매핑 검증 뒤·추출 앞에 선다. 뷰가 새 노드를 모르면 그 단계가 어드민 화면에서 안 보인다 — 0145 선례. 순번은 DAG 위상 순서와 같아야 current_stage가 맞다. 컬럼 목록 불변) |
| `0193_collect_episode_plot_basis_forced_reason.sql` | `episode_plot_basis`(사유 CHECK에 `forced_subtitle` 추가, 원천·사유 짝을 「자막 ⇔ 얇은 위키 줄거리·강제 지정」으로) | **FDH-89**(사람이 지정한 회차를 위키 분량과 무관하게 자막 원천으로 정하는 사유 — 같은 회차를 두 방식으로 뽑아 비교하는 파일럿용. 거짓 사유 없이 남아 분량 판정과 섞이지 않는다. 수집은 자막 사용 작품·판정 없음·미추출 회차에만 쓰고, 지정은 실행 환경이 주는 회차 목록이다. 코드가 이 사유를 쓰므로 코드보다 먼저 적용) |
| `0064_publish_contract_hidden_from_demoted.sql` | `contract.promote_views`(0023 함수 전문 교체 — soft-hide from-status 확장) | **FDH-94**(재물질화로 draft 강등된 게시본의 내림 경로 — 0023은 불변 장부라 신규 연번으로 교체) |
| `0070_subtitle_absence_issue.sql` | `subtitle_absence_issue`(신설 — 자막 부재 후보·어드민 부재 확정) | **FDH-91**(SD-60 — 회차 단위. 파일 단위 `subtitle_mapping_issue`와 grain·해소 수단이 다르다) |
| `0071_subtitle_derive_status_recall_signal.sql` | `subtitle_derive_status`(0021 확장 — 산출량 비율 신호 4열 · 강등 잔재 2열 제거 · status 어휘 축소) | **FDH-91**(SD-61 — 강등·차단 전환 폐지, 비차단 참고 신호로 교체) |
| `0072_publish_contract_subtitle_absence_surface.sql` | `contract`.{`v_subtitle_absence_queue`·`v_subtitle_derive_signal`} + `review_command` 어휘 12종(`subtitle_absence_confirm`) | **FDH-94**(SD-60 — 계약 표면. 백킹 raw는 FDH-91 소유 0070·0021, 뷰·어휘만 등재. 0043·0060 선례) |
| `0075_subtitle_source_entry.sql` | `subtitle_source_entry`(신설 — 작품↔소스 엔트리 대응) + `subtitle_absence_issue`(0070 확장 — 회차별 진입 엔트리 `entry`) | **FDH-91**(SD-73 — 엔트리 해소가 잡 실행 중에만 존재하던 휘발의 영속화) |
| `0076_publish_contract_absence_entry_link.sql` | `contract.v_subtitle_absence_queue`(0072 뷰 교체 — 진입 링크 2열 말미 합류) | **FDH-94**(SD-73 — 0072가 「범위 밖」으로 남긴 진입 링크의 편입. 0072는 불변 장부라 신규 연번으로 교체) |
| `0079_publish_view_suppression.sql` | `view_suppression` + `contract`.{`v_view_suppression`·`release_suppression`} | **FDH-94**(SD-71 — 내림의 영속 주체를 게시 계약 표면으로. 정체 축 = 뷰 4튜플) |
| `0080_publish_contract_hidden_suppression.sql` | `contract.promote_views`(0064 전문 교체 — 내림이 억제 장부 기록) + `contract.v_promotion_queue`(0023 개정 — 억제 배제) | **FDH-94**(SD-71 — 0023·0064는 불변 장부라 신규 연번으로 교체) |
| `0081_publish_contract_hide_release_command.sql` | `review_command` 어휘 13종(`soft_hide_release`) + `enqueue_review_command` 재정의 | **FDH-94**(SD-71 해제 어휘 — 0072 정의를 같은 시그니처로 교체. 0043·0072 선례) |
| `0082_publish_contract_song_promotion.sql` | `contract.register_song`(0050 전문 교체 — 원천 자동 승격) | **FDH-94**(SD-72 — 설정 행 `onboarding_config`는 FDH-88 소유, DDL 비침범·함수만 교체) |
| `0085_process_reading_summary_isolation_reason.sql` | `reading_summary_isolation`(0015 확장 — 폐기 갈래 `reason`) | **FDH-92**(길이 위반 격리와 누출 폐기가 같은 모양으로 쌓이던 자리 — 어휘는 코드의 폐기 갈래와 같은 집합) |
| `0087_orchestration_onboarding_config_withdrawal.sql` | `onboarding_config`(0025 확장 — 철회 표시 3열) | **FDH-88**(등록의 역방향. 행 삭제가 아니라 표시 — 재등록이 복원 경로) |
| `0088_publish_contract_withdrawal_surface.sql` | `contract.withdraw_onboarding_config`(신설) + `contract.register_onboarding_config`(0069 전문 교체 — 재등록이 철회를 푼다) + `contract.v_promotion_queue`(0080 교체 — 철회 작품 배제) | **FDH-94**(계약 표면. 백킹 raw는 FDH-88 소유 0025·0067·0087, 함수·뷰만 등재. 0069·0080은 불변 장부라 신규 연번으로 교체) |
| `0089_publish_review_command_cancel.sql` | `review_command`(0022 확장 — 취소 축 3열·미소화 인덱스) + `contract.cancel_review_command` | **FDH-94**(적재 취소는 미소화 한정 — 소화분 회수는 역방향 명령의 몫) |
| `0090_collect_anime_song_issue.sql` | `anime_song_issue`(신설 — 카탈로그 정규화가 떨어뜨린 줄) | **FDH-89**(행 수명 = 마지막 수집. 자산 표와 나누는 이유는 회차 좌표 부재 — 파일 머리 주석) |
| `0091_publish_contract_review_surfaces.sql` | `contract`.{`v_song_review_queue`·`v_summary_isolation`} | **FDH-94**(계약 표면. 백킹 raw는 FDH-89 소유 0047·0090 · FDH-92 소유 0015·0085, 뷰만 등재. 0043·0060 선례) |
| `0092_collect_anime_song_description.sql` | `anime_song`(설명 3열 + 감사 2열) + `contract.describe_song`(신설) + `contract.v_song_review_queue`(0091 전문 교체 — 설명 열 합류) | **FDH-89 + FDH-94**(곡 해설은 사람이 채우는 축 — 컬럼은 collect 소유, 표면은 publish 소유. 연번 1건 배정이라 한 파일에 담았다) |
| `0094_subtitle_fact_name_surface.sql` | `subtitle_fact`(0017 확장 — 이름 표면·언어 태그·예고 플래그) | **FDH-91**(서술과 표면을 컬럼으로 가른다. 이름 정책 키·reveal 하향은 표면만 소비 — 문장형 키가 마스킹을 무력화하던 자리) |
| `0093_publish_contract_subtitle_mapping_surface.sql` | `contract.v_subtitle_mapping`(신설 — 자막 매핑 상태 전체) + `contract.v_source_mapping_queue`(0069 뷰 교체 — 확정 명령 축 1열 말미 합류) | **FDH-94**(계약 표면. 백킹 raw는 FDH-89 소유 0003·0038·0068 · FDH-91 소유 0020·0075, 뷰만 등재. 붙은 매핑을 볼 표면이 없어 자막 화면이 TMDB 큐로 채워지던 자리 — 0069는 불변 장부라 신규 연번으로 교체) |
| `0096_publish_contract_actor_name.sql` | 전 행위자 열 TEXT 전환 + 이름 정정(`actor_id` → `actor_name`) + 쓰기 계약 함수 11종 전문 재정의(옛 시그니처 DROP·GRANT 재부여) | **FDH-94**(행위자 축이 숫자에서 어드민 이름으로. 열은 0016·0022·0044·0047·0067·0079·0087·0089·0092 소유분을 가로지르지만 축을 정한 것이 계약 표면이라 여기서 옮긴다 — 파라미터 **타입**이 바뀌어 전문 교체가 아니라 DROP·재생성이다) |
| `0097_orchestration_pipeline_job_requested_by.sql` | `pipeline_job.requested_by`(신설 TEXT) + `contract.v_job_status`(0023 전문 교체 — 요청자 말미 합류) | **FDH-88 + FDH-94**(잡 실행만 행위자 열이 없어 운영 책임 추적이 잡 축에서 끊기던 자리. 컬럼은 orchestration 소유, 노출은 publish 소유) |
| `0098_publish_review_command_prior.sql` | `review_command.prior`(신설 JSONB) + `contract.enqueue_review_command` 전문 교체(유형별 현재값 포착) | **FDH-94**(장부에 교정 후 값만 남아 활동 기록이 「전→후」의 절반만 말하던 자리. 감사 전용 — 소화는 여전히 `correction`만 읽는다) |
| `0099_publish_review_command_instruction.sql` | `review_command.instruction`(신설 TEXT + 재생성형 한정 CHECK) + `contract.enqueue_review_command` 시그니처 확장(DROP·재생성·GRANT 재부여) | **FDH-94**(재생성형이 개선 신호 없는 재추첨이던 자리. 표면까지가 이 파일이고 프롬프트 주입 소비는 재생성 발동 경로 몫) |
| `0100_publish_contract_admin_surfaces.sql` | `contract.v_review_queue`(재작성 — 마스킹 실측 2열·검역 감사 4열·품질 판정 3열) + `v_glossary_manual_term`·`v_admin_activity`·`v_onboarding_registration`(신설) + `v_song_review_queue`(0092 전문 교체 — 등재자·해설 교정자 합류) | **FDH-94**(저장은 돼 있는데 읽을 표면이 없던 값들의 일괄 노출. 품질 판정 결합 키 = 프로즈 영향 해시(0032) ↔ `quality_review.target_content_id`(0024)) |
| `0101_materialize_view_review_reason.sql` | `view_review_reason`(신설) + `semantic_review`(0053 확장 — 심각도·근거) + `quality_review`(0024 확장 — 사유 문구·fail 사유 필수 제약) | **FDH-93 + FDH-95**(검수 신호가 켜지는데 사유가 데이터에 없던 자리. 연번 1건 배정이라 한 파일에 담았다 — 0092 선례) |
| `0102_publish_contract_review_reason_exposure.sql` | `contract.v_review_queue`(0100 전문 교체 — 신호 사유 3종 노출) | **FDH-94**(사유 표 0101을 계약 표면에 잇는다 — 저장만 있고 도달 경로 없는 공백 봉합) |
| `0103_publish_manual_term_withdraw.sql` | `glossary_manual_term`(0044 확장 — 철회 스탬프 3열) + `contract.withdraw_manual_term`(신설) + `register_manual_term`(0096 전문 교체 — 재등재가 철회 해제) + `v_glossary_manual_term`(0100 전문 교체 — 철회 상태 말미 합류) | **FDH-94**(등재에 역방향이 없어 오등재를 멈추는 수단이 다른 값으로 덮는 것뿐이던 자리. 컬럼은 FDH-92 소유 0044를 가로지르지만 축을 정한 것이 계약 표면이라 여기서 얹는다 — 0096 선례) |
| `0104_publish_contract_queue_context.sql` | `contract.v_glossary_queue`(0023 전문 교체 — 첫 등장 통산 회차 1열) + `contract.v_job_status`(0097 전문 교체 — `stage_states` 원소에 단위 수 2키) | **FDH-94**(둘 다 백킹에는 있고 표면에만 없던 수다. 첫 등장은 활성 delta 체인(0010)의 최소 회차 집계, 단위 수는 `pipeline_step_state` 단위 행 집계 — 컬럼 집합·행 모수 불변) |
| `0106_orchestration_job_cancel_request.sql` | `pipeline_job`(0001 확장 — 취소 요청 3열) + `contract.request_job_cancel`(신설) + `contract.v_job_status`(0097 전문 교체 — 취소 요청 2열 말미 합류) | **FDH-88 + FDH-94**(도는 잡을 멈추는 통로가 프로세스 신호뿐이라 어드민 화면에는 회수 수단이 없던 자리. 컬럼은 orchestration 소유, 요청 함수·노출은 publish 소유 — 0097 선례. 요청은 상태 전이가 아니다: `status`의 주체는 러너 하나고, 요청자가 직접 옮기면 도는 러너가 fencing으로 떨어져 종료 문자가 failed가 된다) |
| `0107_process_song_description_translation.sql` | `anime_song`(0092 확장 — 자동 번역본 3열, 쓰기 주체는 process) + `contract.describe_song`(0096 전문 교체 — 원문 갱신 시 번역본 무효화) + `contract.v_song_review_queue`(0100 전문 교체 — 언어별 해설 2열) | **FDH-92 + FDH-94**(원문 1본의 반대 언어 표면이 빈칸으로 남던 자리. 어드민은 ko로 쓰고 파이프라인이 반대 언어를 옮긴다 — 사람이 그 언어로 직접 쓴 원문은 자동 번역이 덮지 않는다) |
| `0108_publish_drop_mapping_queue.sql` | `contract.v_mapping_queue`(0023 뷰 제거 — 백킹 `subtitle_mapping_issue`는 존치) | **FDH-94**(0093 `v_subtitle_mapping`이 그 모수를 통째로 흡수해 소비처가 0이 된 표면. 같은 사실을 두 표면이 내면 「미처리 건수」가 표면마다 갈린다) |

| `0109_materialize_view_version_pointer.sql` | `materialized_view`(0016 확장 — 판 번호·적재 시각·판 축 게시 스탬프, 기본키에 판 번호 합류) + `materialized_view_active`(신설 — 활성 포인터) + 번호 배정·포인터 전진·삭제 추종 트리거 | **FDH-93**(재생성이 어드민 명령이 되면서 산출을 덮는 성질이 결함이 된 자리. delta 2레인(0010)의 버전 표 + 활성 포인터 관례를 뷰 축에 적용한다 — 판을 복사하지 않으므로 같은 사실이 두 자리에 있을 수 없다. delta와 달리 추가 전용 트리거는 걸지 않는다: 뷰 행은 산출 뒤에도 게시 생애가 그 행 위에서 돈다) |
| `0110_publish_contract_view_rollback.sql` | `view_rollback`(신설 — 되돌림 장부) + `contract.rollback_view`(신설) + `contract.v_view_versions`(신설) + `contract.v_review_queue`(0102 전문 교체 — 활성 판 술어 + 산출 런·본문 길이·판 번호 3열) + `contract.v_promotion_queue`(0088)·`contract.v_canon_review_queue`(0105)·`contract.promote_views`·`contract.confirm_quarantine_hold`(0096) 전문 교체 — 전부 활성 판 기준 | **FDH-94**(되돌리기 표면과, 판 축이 생기면서 기존 표면이 지나간 판까지 보게 되는 정합. 승격 큐가 그 자리면 되돌린 판이 워커 한 바퀴에 다시 올라간다. 되돌린 직후 상태는 즉시 게시이고 대상은 과거에 게시를 거친 판으로만 좁다 — 안 나간 판을 그 통로로 내보내면 승인 절차 우회 경로가 열린다) |
| `0111_materialize_view_status_transition.sql` | `view_status_transition`(신설 — 상태 전이 이력, 추가 전용) + `materialized_view` 포착 트리거(행 신설·상태 변경) | **FDH-93**(어드민 활동 기록의 모수가 어드민 명령뿐이라 파이프라인 자동 전이가 어디에도 남지 않던 자리. 기록을 코드 지점마다 심지 않고 표에 붙이는 이유는 상태를 옮기는 경로가 계약 함수·어댑터 UPDATE·물질화 INSERT·raw 쓰기로 갈려 있어, 지점 하나가 빠지면 그 전이만 이력에서 사라지기 때문이다 — 0109가 판 번호 배정을 표에 붙인 것과 같은 규율. 「누가 왜」만 세션 변수로 받는다: 표는 행만 본다) |
| `0112_publish_contract_view_transition.sql` | `contract.v_view_transition`(신설 — 이력 읽기 표면) + `contract.promote_views`·`contract.rollback_view`(0110 전문 교체 — 행위자·원인 귀속 세 줄) | **FDH-94**(이력이 있어도 「누가 왜」가 없으면 전부 `pipeline`·`unattributed`가 된다. 같은 착지 상태가 서로 다른 사건에서 오므로 원인 코드가 필요하다 — clean 전이 ↔ 검역 해제, 게시 마킹 ↔ 되돌리기. 활동 화면은 이 표면을 명령 장부와 병합해 읽는다: 0행 전이로 끝난 명령은 명령 장부에만, 명령 없는 자동 전이는 이력에만 남는다) |
| `0113_publish_enrichment_candidate_content.sql` | `contract.v_enrichment_queue`(0023 전문 교체 — 후보 내용 8열 말미 합류) | **FDH-94**(승격·반려를 판단할 본문이 표면에 없어 어드민이 후보 id와 조건 체크 5종만 보고 고르던 자리. 백킹 raw는 FDH-91 소유 0019 · 회차 제목은 FDH-89 소유 0026, 뷰만 교체하고 새로 적재하는 값은 없다. 인용 원문 발췌는 영속 금지라 줄 번호 앵커까지가 실을 수 있는 전부다) |
| `0114_publish_contract_glossary_surface.sql` | `contract.v_glossary`(신설 — 등재 전체 + `needs_review` 산출 열) + `contract.v_glossary_queue`(0105 뷰 제거) | **FDH-94**(검수 트리거가 걸린 행만 실어 로스터로 확정된 인물 표기가 화면에 아예 없던 자리. 유래는 「검수가 필요한가」의 재료지 「등재인가」의 판별이 아니다 — 술어를 열로 옮기면 종전 모수가 그 열의 참 갈래로 흡수되고 화면은 필터 하나로 같은 목록을 얻는다. 백킹 raw는 FDH-92 소유 0012) |
| `0115_publish_contract_source_mapping.sql` | `contract.v_source_mapping`(신설 — 매핑 상태 전체 + `mapping_state`·`correction_channel`·통산) + `contract.v_source_mapping_queue`(0093 뷰 제거) | **FDH-94**(미해소분만 담아 정상 매핑된 작품에서 빈 화면이 되던 자리 — 자막 축이 0093에서 이미 고친 결함의 소스 축 판본. 자막 축만 모수에서 뺀다: 키가 2값이라 형태가 다르고 자기 표면이 전량을 싣는다. 백킹 raw는 FDH-89 소유 0003·0038·0068) |
| `0116_publish_contract_song_link.sql` | `contract.v_song_link`(신설 — 0033 정의 그대로) + `contract.v_song_link_queue`(0033 뷰 제거) | **FDH-94**(정의는 처음부터 링크 전량 + 검증 상태였는데 이름만 대기 목록이라 정상 링크가 미처리 건수로 집계되던 자리. 산출식을 손대지 않는다 — 개명과 의미 변경이 한 커밋에 섞이면 회귀의 출처를 가릴 수 없다. 백킹 raw는 FDH-92 소유 0027·0030) |
| `0117_collect_character_name.sql` | `character_name` | **FDH-89**(캐릭터 이름 2표기 — 라틴 표기 + 원어 표기. 이미지 자산(0007)과 다른 표다: 저작권 격리 축은 이미지 바이트라 토글 off 작품엔 그 표의 행이 없고, 이름을 거기 얹으면 로마자 병기↔가나 자막을 잇는 축이 토글 하나로 사라진다. 소비는 FDH-92 이름 노출 정책) |

| `0119_materialize_view_review_reason_version.sql` | `view_review_reason`(0101 확장 — 사유가 설명하는 판 `view_version`) + `contract.v_review_queue`·`contract.v_canon_review_queue`(0110 전문 교체 — 사유 조인의 판 술어) | **FDH-93**(사유 행이 뷰 4튜플만 알아 재생성 뒤에도 옛 판 시절 사유가 검수 큐에 그대로 뜨던 자리. 적재 계약이 전량 교체여도 새 판을 쓰고 적재까지 오지 못한 경로가 하나면 낡은 행이 남고, 남은 뒤엔 낡았다는 사실 자체가 데이터에 없어 표면이 거를 수 없다. 판 축 이전 행은 판이 하나뿐인 뷰만 백필한다 — 최신 판으로 일괄 백필하면 고치려던 거짓말이 그대로 박제된다. 계약 뷰는 소유가 FDH-94지만 이 라운드는 조인 술어만 얹는 정합이라 같은 파일에 둔다) |
| `0120_publish_view_versions_payload.sql` | `contract.v_view_versions`(0110 전문 교체 — 말미 payload 1열) | **FDH-94**(되돌리기·판 선택 판단은 내용 비교로 내린다 — 본문 없는 판 목록은 맹목 조작을 만든다) |
| `0121_publish_glossary_entry_withdraw.sql` | `glossary_entry`(0012 확장 — 철회 스탬프 3열) + `contract.withdraw_glossary_entry`(신설) + `contract.v_glossary`(0114 전문 교체 — 철회 상태 말미 합류) | **FDH-94**(등재에 역방향이 없어 오등재를 멈추는 수단이 다른 값으로 덮는 것뿐이던 자리 — 이름이 아닌 표면에 붙은 등재는 고쳐 쓸 표기 자체가 없어 교정 채널로는 원리적으로 멈출 수 없다. 컬럼은 FDH-92 소유 0012를 가로지르지만 축을 정한 것이 계약 표면이라 여기서 얹는다 — 0096·0103 선례. 지우지 않는 근거가 감사 하나가 아니다: 완결도 판정이 행 존재를 세므로 지우면 같은 표기가 다음 잡에 되살아난다) |
| `0122_publish_contract_view_selection.sql` | `contract.select_view_version`(신설 — 검수 대상 판 선택) + `view_status_transition` 원인 어휘(0111 CHECK 교체 — `select` 편입) + `materialized_view_record_transition`(0111 전문 교체 — 델타 0인 포인터 이동 포착) | **FDH-94**(재생성이 판을 쌓아도 어느 판을 승인 대상으로 삼을지 고를 통로가 없어 「비교는 되는데 선택이 안 되는」 자리. 되돌리기(0110)로는 안 된다 — 그쪽은 즉시 게시가 의미론이라 대상이 게시를 거친 판으로 좁고, 재생성 직후의 새 판은 전부 나간 적이 없어 고를 판이 하나도 없다. 선택은 포인터만 옮기고 어느 판의 상태도 만들지 않으며, 게시 중인 뷰에서는 거부한다 — 게시 상한·승격 큐가 활성 판만 세므로 포인터를 떼면 사용자에게 열려 있던 회차가 검수 조작 하나로 닫힌다. 이력 표·트리거는 소유가 FDH-93이지만 원인을 만드는 주체가 이 쓰기 계약이라 같은 파일에 둔다 — 0112가 같은 표의 귀속을 얹은 것과 같은 자리) |
| `0184_publish_contract_recall_views.sql` | `contract`.{`v_recall_chunk`·`v_recall_glossary`·`v_recall_anime`}(신설 — 챗봇 전용 근거 뷰) + `chatbot_api` 부여(USAGE·세 뷰 SELECT, role 조건부) + 계약 함수 전부 PUBLIC 실행 회수 | **FDH-254**(FDH-112 회차 추론 챗봇 read-view. 소비자 `yris-chatbot-api`. 백킹 raw는 FDH-92 소유 0011·0012 · FDH-90 소유 0010·0062 · FDH-89 소유 0003·0026 · FDH-94 소유 0121(`glossary_entry.withdrawn_at`)·계약 표면, 뷰·부여만 등재. ⚠️ `v_recall_chunk`·`v_delta_fact`(0203)는 delta id 규칙(`pipeline/store_bridge.py` `delta_id_for`)을 SQL로 다시 만든다 — PG가 막지 못하는 의존이라 규칙을 바꾸는 PR이 두 뷰도 함께 바꾼다. 이 뒤로 계약 함수를 만드는 파일은 그 함수에 `REVOKE EXECUTE ON FUNCTION contract.<함수>(<인자 타입>) FROM PUBLIC;`을 둔다 — 빠지면 `tests/contract/test_contract_grants.py`가 실패) |
| `0185_publish_contract_recall_views_grant.sql` | `chatbot_api` 부여(0184 부여 블록 그대로 — USAGE·`v_recall_chunk`·`v_recall_glossary`·`v_recall_anime` SELECT, role 조건부) | **FDH-254**(0184가 운영에서 계정 생성 전에 적용돼 role 조건부 부여를 건너뛰었다. 0184는 불변 장부라 같은 부여만 신규 연번으로 다시 낸다 — 0127·0136 선례. 뷰·회수·다른 계정 권한은 건드리지 않는다) |
| `0194_publish_recall_public_schema_usage.sql` | `chatbot_api` 부여(`public` 스키마 USAGE, role 조건부 + 부여 뒤 권한 재확인 WARNING) | **FDH-254**(yris-chatbot-api#10 — 운영 `public`은 RDS 마스터 소유에 PUBLIC USAGE가 없어 챗봇의 `::vector`가 42704로 실패했다. pgvector 타입 이름 찾기만 연다 — 테이블 SELECT·기본 권한·다른 계정 무변경(SD-22). ⚠️ 선행: 마스터가 적용 계정(guide_gen)에 `public` USAGE WITH GRANT OPTION을 줘야 한다 — 없으면 GRANT가 WARNING만 내고 적용으로 기록된다. 운영은 2026-10-07 수동 부여 완료) |
| `0195_materialize_view_card_source.sql` | `materialized_view_card_source`(신설 — 카드별 회차 사실 출처 곁표, 행은 뷰 판(언어·판 번호)에 묶임) + `contract.v_review_card_target`(0131 전문 교체 — 말미 `sources` 1열, 같은 판·카드 좌표 4축 일치 조인) | **FDH-93 + FDH-94**(누적 카드는 여러 회차 사실이 접힌 것인데 카드 대응은 최신 회차 하나만 가리켜, 원천 교정이 틀린 회차 사실을 고쳤다. 출처는 읽기 보조라 뷰 행·입력 해시·번역 원천 지문 밖 곁표에 둔다 — 행 안에 실으면 첫 배포가 전 뷰를 다시 만들거나 기존 뷰에 영영 출처가 없다. 원어 행은 물질화가 뷰를 쓸 때와 같은 입력으로 건너뛸 때, 번역 행은 번역 판이 그 원어 판에서 만들어졌거나 같은 입력일 때 원어 행을 옮겨 싣는다. 판에 묶는 이유는 좌표가 같아도 다른 판의 카드는 내용이 다를 수 있어서다(되돌리기·번역이 따라오기 전). 코드가 이 표에 쓰므로 코드보다 먼저 적용) |
| `0196_collect_anime_season_axis_subtitle_basis.sql` | `contract.v_anime_season_axis`(0129 전문 교체 — 모수에 `empty_plot` ∧ 줄거리 원천 판정 `subtitle` 회차 가산, 컬럼 불변) | **FDH-142 + FDH-146**(위키 줄거리가 완전히 빈 회차는 수집이 `empty_plot`으로 남기지만 자막 사용 작품은 그 회차를 자막으로 끝까지 처리한다. 「처리한 회차」를 `success`로만 읽으면 그 회차가 시즌 구성에서 빠져 어드민 메타 게시의 시즌 정합 검사가 작품 전체를 거부한다(운영 괴수 8호 2기 13~23화). 판정 행이 없는 작품의 빈 줄거리 회차는 지금처럼 빠진다) |
| `0197_harness_quality_review_target_index.sql` | `quality_review`(0024 확장 — 색인 `(anime_id, layer, target_content_id)`) | **FDH-95**(`contract.v_review_queue`가 뷰 행마다 최신 판정을 `target_content_id`로 찾는데 색인이 없어, 탐색마다 그 작품의 view 층 판정 전량을 읽고 버렸다 — 이 뷰를 읽는 어드민 조회가 작품 하나에 수백 ms~수 초씩 걸린 자리. `created_at`은 넣지 않는다: 재판정 upsert가 그 열을 갱신해 HOT 갱신이 막힌다) |
| `0198_orchestration_pipeline_job_fact_apply.sql` | `pipeline_job`(0001 CHECK 교체 — `job_type`에 `fact_apply`) | **FDH-88**(사실만 반영 잡 유형. 0001 CHECK는 이름 없는 인라인이라 PG가 지은 이름을 짐작하지 않고 정의에 `job_type`이 든 CHECK를 전부 지운 뒤 남으면 적용을 멈춘다 — 짐작이 틀리면 옛 두 값 CHECK가 남아 잡 행 INSERT가 실행 때 실패한다. 진행 요약(0125)·잡 상태(0192) 뷰는 유형을 문자열로 싣고 이 잡은 빈 구간이라 그대로다) |
| `0199_extract_delta_source_ref.sql` | `delta_version`(0010 확장 — 원천 판 `source_basis`·`source_revision`·`source_synopsis_version` + 짝 CHECK, 그 판을 쌓은 원천 사실 명령 `source_command_id`) · `delta_fact`(0010 확장 — 인용 문장 지문 `cited_digest`) | **FDH-90**(요구는 FDH-316 — 어드민 사실 목록의 근거 문장 표시. 추출이 읽은 원천 판과 인용 줄 원문의 지문을 남기고 교정·삭제·보강·수집이 새 버전을 쌓을 때 이어받는다. 두 값은 묶음 해시(0062)·채점 식별자·뷰 입력 지문에 넣지 않는다 — 넣으면 본문이 같은 재추출이 재채점·재생성을 부른다. 지문은 정규화 없이 줄바꿈으로 이어 UTF-8 sha256 — 근거 뷰가 SQL로 같은 값을 다시 계산한다. 기존 행은 NULL(0010 트리거가 UPDATE를 막아 백필 불가). `source_command_id`는 materialize 명령 소화기가 쓰고 그 명령의 재소화가 «이미 반영됨»을 판정하는 재료다 — 다른 쓰기는 NULL이고 이어받지 않는다) |
| `0200_materialize_view_rebuild_pending.sql` | `view_rebuild_pending`(신설 — 다음 증분 잡에서 다시 만들어질 뷰, 행 = 뷰 4튜플, 원어만 원인·예상 입력 지문) | **FDH-93**(사실만 반영 잡이 조립의 LLM 없는 입력 지문 비교로 바뀐 원어 뷰와 같은 자리 번역 뷰를 작품 단위로 원자 교체한다(실행 중 가드). 표시용이 아니라 재생성 대상 원천이다 — 잡 메모리 장부는 잡과 함께 버려져, 이 기록 없이는 앞 회차를 보지 않는 새 회차 잡이 그 뷰를 영영 다시 만들지 않는다. 모든 증분·온보딩 잡이 원어 행을 조립 후보에 더하고, 다시 계산한 지문으로 쓰거나 비교가 같으면 지운다(번역 행은 같은 자리 원어 행이 남으면 그대로). 이 뷰만 고치기·대표 판 지정·되돌리기는 지우지 않는다. 사람 교정 원인은 다시 만드는 잡의 조립 전 지문이 예상 지문과 같을 때만 그 뷰의 승계 원인에 더한다. 코드가 이 표에 쓰므로 코드보다 먼저 적용) |
| `0201_materialize_delta_field_rule.sql` | `delta_field_rule`(신설 — 블록 × 항목 경로 × 필드의 값 종류·허용 값·한국어 이름표·빈 값 허용·배열 하한) + `contract.v_delta_field_rule`(신설 — `editable` 산출 열) + `admin_api` 부여 | **FDH-93 + FDH-94**(어드민 사실 목록이 고치기 폼을 이 표로 그리고 파이프라인 소화가 같은 표로 거른다 — 정본은 추출 어휘이고 어드민은 사본을 두지 않는다. 행은 `pipeline.materialize.field_rule.render_seed_sql`이 만든 생성 구간(`-- BEGIN generated …`~`-- END generated`)으로만 채우고, 규칙이 바뀌면 그 구간만 든 새 마이그레이션을 더한다 — 정적 테스트가 마지막 생성 구간과 코드 출력을 맞댄다. 챗봇 계정에는 주지 않는다) |
| `0202_publish_review_command_delta_shape.sql` | `review_command`(0022 확장 — 마지막 소화 실패 `last_digest_failure`·`last_digest_failed_at`) + `contract.enqueue_review_command`(0099 같은 시그니처 교체 — delta_correct 형태 검사, PUBLIC 실행 회수 재선언) + `contract.v_admin_activity`(0100 전문 교체 — 말미 두 열) | **FDH-94**(delta_correct는 적재 때 존재만 봐서 형태 오류가 소화 때에야 드러나 대기로 쌓였다 — 소화기 판정표 그대로 적재 때 거절한다. 회차 사실·항목 삭제(`episode_ordinal`·`fact_path`+`item_digest`)와 항목 지문 형태가 여기서 열린다. 새 거절 문구는 고정 머리말 「delta_correct 형태 위반:」으로 시작한다. 파이썬 거울 = `contracts.enums.validate_delta_correction`. 소화가 거절된 명령은 대기로 남아 승인을 막으므로 실패 종류·시각을 남겨 어드민이 「소화 실패 — 취소 필요」로 드러낸다) |
| `0203_publish_contract_fact_list_views.sql` | `contract`.{`v_delta_fact`·`v_delta_fact_view_use`·`v_delta_fact_evidence`·`v_view_rebuild_pending`}(신설 — 어드민 사실 목록) + `contract.v_review_queue`(0161 전문 교체 — 말미 `rebuild_pending`·`rebuild_pending_at`) + `materialized_view_card_source (anime_id, block_type, lang)` 색인 + 어드민 계정 부여 | **FDH-94**(어드민이 블록 뷰를 만든 원천 사실을 보고 고치는 표면. 백킹 raw는 읽기만 — FDH-90 소유 0008·0010·0049·0062·0171·0199 · FDH-92 소유 0012 · FDH-91 소유 0017·0018·0019·0151·0160·0191 · FDH-89 소유 0003·0006·0189 · FDH-93 소유 0016·0109·0131·0134·0195·0200. 항목 지문은 `pipeline.materialize.fact_item.item_digests`, 인용 문장 지문은 `pipeline.extract.delta.cited_digest_for`와 같은 값을 SQL로 다시 계산한다 — 파이썬 쪽 산식을 바꾸는 PR이 이 뷰도 함께 바꾼다(`-m pg` 짝 시험이 지킨다). 무거운 열은 하위 조회로 목록에 두어 뷰가 평탄화된다 — 창 함수·DISTINCT를 넣으면 작품·회차·블록 조건이 원천 색인까지 내려가지 않고 조회가 쓰지 않는 열도 계산된다. 사용처 뷰는 쓰임 종류마다 갈래를 나눠 종류를 상수로 둔다. 챗봇 계정에는 주지 않는다. 다음 `v_review_queue` 재정의는 이 두 열까지 다시 적는다) |
| `0204_collect_episode_axis_axis_rule.sql` | `episode_axis`(0003 확장 — `axis_rule`: `enumerated`·`airing`, 기존 행 NULL) | **FDH-89**(한 위키에 여러 부가 사는 작품은 등록 AniList 항목 순서로 회차를 1부터 다시 세고, 방영 중 작품은 방영됐지만 위키 문서가 없는 회차를 방영 일정으로 축에 세운다. 두 번째 잡부터는 처음 온보딩 판정이 서지 않으므로 어느 규칙으로 섰는지 행에 남겨 같은 규칙을 탄다. 코드가 이 열에 쓰므로 코드보다 먼저 적용) |
| `0205_orchestration_onboarding_config_subtitle_basis.sql` | `onboarding_config`(0025 확장 — `subtitle_basis_ordinals` INTEGER[] NOT NULL DEFAULT '{}' · `subtitle_basis_from` INTEGER) | **FDH-88**(FDH-135 — 사람이 어드민 회차 목록에서 아직 원천이 정해지지 않은 회차를 자막으로 지정한 값: 회차 목록과 「N화 이후」 시작점. 수집이 판정 없는 회차를 처음 판정할 때만 반영되고 판정은 그대로 고정이다. 자막 보충을 꺼도 지우지 않는다. 기존 행은 지정 없음이라 판정이 이 열 이전과 같다. 코드가 이 열을 읽으므로 코드보다 먼저 적용) |
| `0206_publish_register_subtitle_basis.sql` | `contract.register_onboarding_config`(0188 전문 교체 — 맨 뒤 `subtitle_basis` JSONB 인자 DEFAULT NULL = 두 칸 유지·객체 = 통째 교체, 자막 보충 × 자막 수집 거부, 옛 9인자 시그니처 제거·권한 재부여) + `contract.v_onboarding_registration`(말미 2열) | **FDH-94**(FDH-135 — 칸마다 인자를 두면 NULL이 「유지」라 「N화 이후」를 지울 수 없어 객체 하나로 받는다. 자막 보충이 켜질 작품이 자막 수집을 끄면 자막으로 줄거리를 만들 회차가 빈 채로 남아 등록에서 막는다. 두 오버로드가 공존하면 위치 인자 호출이 모호성으로 실패하므로 옛 시그니처를 먼저 떨어뜨린다) |
| `0207_collect_episode_plot_basis_view.sql` | `contract.v_episode_plot_basis`(신설 — 회차 축 LEFT JOIN 줄거리 원천 판정, 판정 없는 회차는 원천 열 NULL) | **FDH-89**(FDH-135 — 어드민 회차 목록·개요·잡 실행 화면이 회차별 원천을 읽는 표면. 판정 규칙은 어드민이 다시 계산하지 않는다. 집계 없는 단순 조인이라 `anime_id` 조건이 두 표의 키 색인으로 내려간다 — 운영 덤프 + 작품 10만 × 24화 실측 0.15ms) |
| `0208_process_name_exposure_policy_group_key.sql` | `name_exposure_policy`(0013 확장 — `group_key`·`name_role`, 둘 다 NULL 허용·백필 없음 + 표현식 색인 `(anime_id, COALESCE(group_key, name_key))` — 묶음 조건이 전부 그 식이다) | **FDH-92**(어드민 공개 회차 탭이 같은 인물의 여러 줄을 한 묶음으로 보이고 함께 잠그는 키와 수정 칸 이름표의 줄 역할. 정책 변경 판정·입력 지문 밖이라 배포 뒤 작품별 첫 잡이 채우되 그것만으로 뷰를 다시 만들지 않는다. 코드가 이 열에 쓰므로 코드보다 먼저 적용) |
| `0209_process_name_reveal_change.sql` | `name_reveal_change`(신설 — 공개 회차 변경 기록: `save`·`revert`·`pin_released`, 색인 `(anime_id, created_at DESC)`·`(anime_id, name_key, change_id DESC)`) | **FDH-92**(어드민 저장·자동값 되돌리기·정책 단계의 고정 풀림을 줄마다 남긴다. 사람의 변경은 사유 필수, 고정 풀림은 행위자 `pipeline`·잡 번호·늘어난 표기. 외래 키 없이 지우지 않는다 — 정책 줄이 지워져도 기록은 남는다. 코드가 이 표에 쓰므로 코드보다 먼저 적용) |
| `0210_materialize_name_reveal_rebuild_pending.sql` | `name_reveal_rebuild_pending`(신설 — 공개 회차 저장이 다시 만들게 한 뷰 × 이름: 방향 `mask`·`unmask`·기준 공개 회차·글자 일치·변경 번호·붙든 대표 판 번호·붙든 시각, 키 `(anime_id, boundary_n, lang, block_type, name_key)`·색인 `(anime_id, name_key)`) | **FDH-93**(어드민 저장이 계약 함수로 행을 쓰고 지우지 않는다 — 가림 상태가 기준값과 같아졌거나 풀 것이 없는 뷰도 글자 일치 거짓으로 남긴다. 정리하는 것은 그 뷰의 지문을 비교한 잡뿐이고 그 잡이 읽은 행(이름 키·기록 시각)만이다(이름 키 바이트 순으로 잠근 뒤). 정리는 지우기가 기본이고, 대표 판이 사람 수정본인 뷰의 글자 일치 행은 지우지 않고 그 대표 판 번호로 붙든다(사람 확인 대기 — 잡은 새 판을 이력에만 쌓을 뿐 대표 판의 이름은 그대로다). 붙든 행은 반영 대기가 아니라 다음 잡의 후보가 아니고, 같은 (뷰, 이름)의 새 저장·잡 끝 대조 기록이 붙듦을 풀며, 붙든 판이 더 이상 대표가 아니면 다음 잡의 계획이 지운다. 붙든 판 번호와 붙든 시각은 함께 있거나 함께 없다. 잡 도중 저장으로 공개 회차가 옮겨진 이름은 잡 끝 대조가 그 잡이 쓴 뷰를 기준값 = 그 잡의 정책 스냅숏 값으로 적는다. 사실 기록 `view_rebuild_pending`(0200)과 다른 표라 사실만 반영 잡의 기록 교체가 이 표를 건드리지 않는다. 기준 공개 회차 NULL = 끝까지 가림) |
| `0211_publish_contract_name_reveal.sql` | 내부 함수 `name_reveal_plan`·`name_reveal_rows`·`name_reveal_row_result`·`name_reveal_views`(PUBLIC 실행 회수) + `contract`.{`preview_name_reveal`·`save_name_reveal`·`revert_name_reveal`}(신설 — SECURITY DEFINER, 어드민 계정만 실행) + `contract`.{`v_name_reveal`·`v_name_reveal_change`·`v_name_reveal_hold`}(신설 — 이름 줄(줄별·묶음 가린 곳 수 포함)·변경 기록·사람 확인 대기로 붙든 기록(뷰 × 붙든 대표 판 1행, 지금 대표 판 번호 동행)) + `contract.v_view_rebuild_pending`(0203 재정의 — 사실 교정 ∪ 공개 회차 일치 반영 대기 행(붙든 행 제외), 끝에 `origin`) + `contract.v_review_queue`(0203 전문 교체 — 두 열 원천만 두 기록으로) + 어드민 계정 부여 | **FDH-94**(어드민 공개 회차 탭의 미리보기·저장·자동값 되돌리기. 저장은 묶음 줄 전부를 이름 키 바이트 순으로 잠그고 열 때 본 값과 비교한 뒤 정책 줄·변경 기록(0209)·다시 만들 뷰 기록(0210)을 한 트랜잭션에 쓴다. 미리보기는 같은 검사·계산을 쓰지 않고 돌려 읽기 전용 트랜잭션에서도 불린다 — 그래서 임시 표를 쓰지 않는다. 거절 머리말 `reveal-invalid`·`reveal-not-editable`·`reveal-conflict`·`reveal-not-pinned`. 백킹 raw는 FDH-92 소유 0012·0013·0028·0174·0208·0209(`glossary_entry` 철회 열은 FDH-94 소유 0121 — 표기 집합은 철회 안 된 표기만) · FDH-90 소유 0008·0010·0171(`entity`·`delta_version`·`delta_fact`·`delta_active_pointer` — 첫 등장) · FDH-93 소유 0016·0041·0109·0200·0210 · 검수 큐는 0203 원천 그대로. 라틴 표기의 낱말 경계 정규식은 가림 판정기(`pipeline/materialize/gates.py`)와 같은 모양이다 — 판정기 경계를 바꾸는 PR이 이 함수도 함께 바꾼다. 이름 줄 뷰의 첫 등장은 `v_glossary`(0173)와 같은 병합 무리 산식, 가린 곳 수는 토큰 있는 판의 가림 기록을 (작품, 표기)별로 세어 줄 표기와 잇는다 — 작품 조건이 집계까지 내려간다. 검수 큐는 공개 회차 기록을 행마다 키 색인으로 찾는다. 다시 만들어질 뷰·검수 큐 두 열·이름 줄의 반영 대기 열은 붙든 행을 세지 않는다. 저장의 기록 upsert는 붙듦을 푼다. 0211이 `v_view_rebuild_pending`에 열을 더해 고쳐 쓰므로 그 뒤에 0203을 다시 적용할 수 없다(PG가 뷰 열을 빼지 못한다 — `v_review_queue`는 열 불변). 다음 `v_review_queue`·`v_view_rebuild_pending` 재정의는 이 정의를 전문으로 다시 적는다. 챗봇 계정에는 주지 않는다) |
| `0212_extract_entity_cast_designation.sql` | `entity`(0008 확장 — `cast_designation`: 사람이 정한 출연 목록 짝, AniList 캐릭터 번호 · `none` · NULL, 인물 엔티티만) | **FDH-90**(등장인물 탭의 출연 목록 지정 — 출연 게이트가 자동 대조보다 먼저 쓰고 대표 엔티티의 값만 본다. 수집 표가 아니라서 출연 목록 재수집이 덮지 않는다. 쓰는 것은 소화기뿐이다(FDH-355)) |
| `0213_collect_portrait_reveal_override.sql` | `portrait_reveal_override`(신설 — 사람이 정한 초상 공개 회차 `(anime_id, cast_id)` 1행: `reveal_from`(1 이상) 또는 `hidden`) | **FDH-89**(초상 행 `asset_character_image`는 수집이 잡마다 덮어써서 사람 값을 다른 표에 둔다. 키는 AniList 캐릭터 번호(초상 행 `provenance_revision`) — 행 키는 이름 슬러그라 표기가 바뀌면 바뀐다. 물질화가 수집값·이름 유도보다 먼저 읽는다(FDH-355)) |
| `0214_materialize_cast_gate_entity.sql` | `cast_gate_entity`(신설 — 대표 인물 엔티티별 출연 짝·근거 `real`·`alias`·`admin`·후보·출연 대조 실패·게이트 탈락·초상 번호·초상 공개 회차·초상 못 붙임·기록 시각) | **FDH-93**(물질화가 끝날 때 작품 단위로 지우고 다시 넣는다 — 다시 만든 뷰가 아니라 작품 전체 기준 산출이다. 어드민 등장인물 탭의 신호 원천(FDH-355)) |
| `0215_publish_contract_character_identity.sql` | `review_command_command_type_ck` 교체(19종 — 등장인물 결정 6종 `entity_merge`·`entity_unmerge`·`cast_designate`·`cast_designate_clear`·`portrait_reveal`·`portrait_reveal_clear`) + `contract.enqueue_review_command`·`cancel_review_command`(0202·0096 전문 교체 — PUBLIC 실행 회수) + `contract`.{`v_character_identity`·`v_character_cast`}(신설) + 어드민 계정 부여 | **FDH-94**(어드민 등장인물 탭의 결정 적재·취소. 6종은 사유 필수 · 거절 머리말 셋 「등장인물 결정 형태 위반: 」·「등장인물 결정 대기 중: 」+명령 번호·「등장인물 결정 거부: 」 · 한 대상에 같은 계열 대기 결정 하나(대상 단위 advisory lock) · 묶기의 순환·사슬·가면↔본명은 간선을 실제로 적어 보고 되돌려 0171 트리거와 같은 판정을 쓴다 · 반영된 6종의 취소는 거부하고 반대 결정을 안내한다. 인물 뷰는 엔티티 1행에 대표·이름 행 전부·묶음 출처와 잠금·출연 지정·한국어 표기·활성 사실 수·대표 행의 신호(0214)·정합 의심을 싣고, 출연 뷰는 출연 목록 1행에 초상 키·정체 노출 의심·사람 값(0213)을 싣는다. 백킹 raw는 FDH-90 0008·0009·0010·0054·0171·0212 · FDH-89 0007·0146·0213 · FDH-92 0012 · FDH-93 0214. 챗봇 계정에는 주지 않는다(FDH-355)) |
| `0216_extract_entity_split.sql` | `entity_split`(신설 — 회차 기준 나누기 규칙 엔티티 1행: 기준 회차 `from_episode`(2 이상) · 새 인물 `split_entity_id`(`<나눌 엔티티>~<기준 회차>`, 유일)) | **FDH-90**(한 이름을 두 사람이 쓸 때 기준 회차부터 나눌 엔티티의 이름·슬러그로 민팅되는 사실을 새 인물로 보낸다. 묶기 간선은 그대로 두고 추출의 민팅 한 곳만 읽는다. 쓰는 것은 소화기뿐이다(FDH-355)) |
| `0217_publish_contract_character_split.sql` | `review_command_command_type_ck` 교체(21종 — 나누기 2종 `entity_split`·`entity_split_clear`) + `contract.enqueue_review_command`·`cancel_review_command`(0215 전문 교체) + `contract.v_character_identity` 끝에 열 셋(`split_from_episode`·`split_into`·`split_source`) | **FDH-94**(계열 「나누기」 — 기준 회차는 2화 이상 정수 · 규칙이 있는 엔티티의 나누기와 규칙 없는 해제는 거부 · 적재 시점 규칙을 `prior`로 남긴다 · 반영된 나누기의 취소는 나누기 해제를 안내한다. 백킹 raw는 0215와 같고 FDH-90 0216을 더 읽는다(FDH-355)) |
| `0218_publish_vertical_tab_whitespace.sql` | 함수 본문 · `anime_song_title_ck`(0047) 수정 — 표 신설 없음 | **FDH-94**(PostgreSQL 16은 E-문자열의 `\v`를 글자 v로 읽는다(17부터 수직 탭). 공백 집합 `E' \t\n\r\f\v…'`로 값을 다듬던 `register_song` · `register_onboarding_config` · `map_subtitle_file`이 운영(16)에서 값 앞뒤의 소문자 v를 잘랐다. 설치된 함수 정의에서 `\f\v`를 `\f\x0b`로 바꿔 다시 만들고(어느 마이그레이션이 마지막으로 정의했든 그 본문 그대로 — 적용 순서와 무관) 곡 제목 제약을 다시 만든다. 새 마이그레이션은 `\x0b`로 적는다) |

> ⚠️ 순번은 develop 스캐폴드(0001·0002) 뒤로 **통합 시 스파인 순서로 재정합 완료**(0001~0024 확정 —
> 소유 매핑은 위 표). 3튜플 core 속성 분담(`episode_axis` ↔ `yris_core.episode`)은 `[미정 — data-model.md 합동]`.

> **작품·회차 메타 노트**: `anime_meta`(작품 축 1행/작품) + `anime_meta_episode`(회차 축 1행/회차)
> 2분해다 — 계약 뷰 `v_anime_meta`의 "회차 행 + 작품 대표 행(`episode_ordinal` null)"이 이 둘의
> UNION이다(ARCH §4.1은 엔티티 1개로 등재, 물리 스키마 상세는 구현 재량 ai-pipeline §6.13).
> **`asset_episode_title`(0007)과 회차명이 겹친다** — ARCH §6 D-16이 회차 제목 영속의 정본 위치를
> `anime_meta`로 확정했으므로 0007 쪽은 수집 단계 잔존물이다. **이중 쓰기 금지**: 두 표의 provenance
> 축이 다르다(0007 = `provenance_source('tmdb'|'fandom')` 수집 출처 · 0026 = `collected|manual` 수기
> 우선). 양쪽에 쓰면 계약 ④ 수기 교정이 `anime_meta_episode`에만 반영돼 조용한 드리프트가 쌓인다.
> 통합 정리(정본 일원화 + 0007 회차 제목 컬럼 폐기 — 폐기 시 `exposure`가 담던 D-22 전 회차 노출
> 예외의 근거 위치 재지정 포함)는 `[미정 — 소비처(FDH-93 resolve) 전환과 함께 확정]`.

> **FDH-90(extract) 소유 테이블 노트**: `delta`는 append-only 버전 체인(`delta_version`)·사실
> (`delta_fact`)·활성 포인터(`delta_active_pointer`) 3분해다(ARCH §4.3-1 P2 — 포인터 전환이 과거
> 버전 UPDATE로 오인되지 않게 분리). `entity`/`entity_name`은 작품 네임스페이스 id·boundary-versioned
> 이름(§6.13·§6.14). **registry 스냅샷**(P10 직전 추출 상태)은 별도 테이블이 아니라 `entity` 상태의
> as-of 읽기로 산출한다(runtime 파생 — `registry/snapshot.py`).

> ⚠️ **번호 정합(재조정 완료)**: 병렬 슬라이스(FDH-90·91·92·94 등)가 각 worktree에서 독립 사용하던
> `0003+` 대역을 develop 머지 시 스파인 순서로 재정합했다(0001~0024 확정). FDH-93의 `materialized_view`는
> FDH-94가 `-m pg` 로컬 백킹 픽스처로 선행 사용 중 — 통합 시 그 픽스처를 제거하고 이 테이블에 계약 뷰를 얹는다.

> ⚠️ **번호 재정렬 완료**: FDH-90(extract)·기타 슬라이스가 develop `0002` 이후 독립 사용하던 번호를
> 통합 게이트에서 스파인 순서로 확정했다(0001~0024). subtitle 소유 테이블 상세
> = ai-pipeline §6.13 "테이블 스키마는 구현 재량".

### 이 슬라이스가 **읽기만** 하는 타 슬라이스 소유 테이블 (DDL 비침범)

- `delta`·`entity`/`entity_name`(extract FDH-90) · `embedding`·`glossary_entry`·
  `name_exposure_policy`·`reading_summary`(process FDH-92) · `asset`·`episode_axis`(collect FDH-89) ·
  `reliability_score`(subtitle FDH-91 score 신호) — 픽스처 주입, DDL 비침범.

> `v_job_status` 등 **계약 뷰 6종은 FDH-94(contract 스키마) 소유**다 — 이 슬라이스는
> `pipeline_step_state`를 `{stage: {status, isolated_count}}`로 **집계 산출 가능하게** 설계할
> 생산측 의무만 진다(FDH-88 §3). 뷰 DDL 자체는 여기에 없다.
