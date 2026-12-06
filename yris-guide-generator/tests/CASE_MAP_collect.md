# 케이스 ↔ 테스트 매핑 (FDH-89 collect spec §4, 1~32)

전 32행에 대응 결정적 테스트가 있고 전부 통과한다(픽스처 기반 — 실 위키/TMDB/AniList/S3 호출 0).
실행: `uv run pytest`. (FDH-88 스캐폴드 케이스 매핑은 [`CASE_MAP.md`](CASE_MAP.md).)

| # | 케이스 | 테스트 |
|---|---|---|
| 1 | 인라인 패턴 회차 발견 | `test_fandom.py::test_discover_jjk_finds_episodes_via_inline_pattern` · `test_axis.py::test_normalize_confirms_three_tuple_season_in_season_ordinal` |
| 2 | 제목명명+redirect 패턴 | `test_fandom.py::test_discover_aot_follows_redirect_title_named_pages` |
| 3 | redirect 패턴 | `test_fandom.py::test_discover_bocchi_follows_redirect_pattern` |
| 4 | 시즌 pageprops 소싱 | `test_fandom.py::test_discover_onepiece_sources_season_from_rendered_pageprops` |
| 5 | 시즌-로컬 미래 참조 살균 | `test_sanitize.py::test_sanitize_drops_season_local_future_reference_via_three_tuple` · `::test_sanitize_drops_spelled_out_season_local_future_reference`(서술형) · `::test_sanitize_drops_reversed_and_variant_season_forms`(어순 역전·단어형·SxEE) · `::test_sanitize_drops_plural_range_abbreviated_bare_episodes`(복수·범위·축약) · `::test_sanitize_range_crossing_m_drops_on_max` · `::test_sanitize_tokenizes_sentences_and_drops_only_the_future_one_in_a_line`(문단 광역 드롭 금지) · `::test_sanitize_tokenizer_protects_abbreviation_period` |
| 6 | 살균 판정 불가 보수 드롭 | `test_sanitize.py::test_sanitize_conservatively_drops_unconvertible_future_phrase` · `::test_sanitize_drops_unconvertible_when_season_episode_absent_from_axis` |
| 7 | 정수 편입 & 제외 목록 | `test_axis.py::test_normalize_includes_only_integer_pages_and_records_exclusions` · 접미 특별편(23β·25-OVA·25′)은 좌표 없는 special `::test_normalize_excludes_suffixed_specials_without_an_ordinal_coordinate` · 작은따옴표·프라임 대체 회차(에반게리온 25'·26') `::test_normalize_prime_marked_replacement_episodes_excluded_without_an_ordinal_coordinate` · `::test_is_suffixed_special_greek_dash_letter_or_prime_suffix_is_special`(소유격 「5's」는 접미 아님) |
| 8 | null-season 보간/폴백 | `test_axis.py::test_normalize_interpolates_missing_season_from_adjacent_monotonicity` · `::test_normalize_queues_uninterpolatable_season_to_onboarding_fallback` · `::test_normalize_queues_boundary_ambiguous_missing_season` · `::test_normalize_extends_trailing_missing_season_forward` · `::test_normalize_extends_leading_missing_season_backward` |
| 9 | 회차 갭 → 차단형 | `test_axis.py::test_normalize_flags_gap_when_ordinal_continuity_violated` · `::test_normalize_reports_no_gap_for_contiguous_axis` · `test_collect_node.py::test_verdict_blocks_when_axis_has_ordinal_gap`(노드 verdict 배선) · 빈 축(발견 0·전량 제외·작품 선택 멈춤)도 차단하고 저장된 수집 산출은 건드리지 않음(제외 사유·일부 문서명은 verdict에) `::test_verdict_blocks_when_no_episode_was_discovered` · `::test_verdict_blocks_when_every_discovered_page_is_excluded` · `::test_verdict_does_not_report_an_empty_axis_for_a_collected_work` · `::test_a_blocked_series_selection_leaves_the_stored_collection_untouched` |
| 10 | 회차 발견 폴백 채택 | `test_fandom.py::test_discover_adopts_allpages_fallback_only_when_it_yields_more` · `::test_discover_keeps_category_when_fallback_not_larger` · 고정 이름이 비면 작품명 회차 카테고리 `test_http_transports.py::test_fandom_discovery_falls_back_to_a_category_named_after_the_show` · `::test_fandom_discovery_never_scans_categories_when_a_fixed_name_has_members` |
| 11 | 살균 과거 회상 유지 | `test_sanitize.py::test_sanitize_keeps_past_flashback_reference` · `::test_sanitize_keeps_past_season_local_reference` |
| 12 | 필러 2채널 일치 자동 확정 | `test_filler.py::test_filler_two_channel_agreement_auto_confirms_with_arc_id` |
| 13 | 필러 2채널 불일치 큐 | `test_filler.py::test_filler_channel_disagreement_queues_with_canon_prefill` |
| 14 | 필러 카테고리 재귀 순회 | `test_fandom.py::test_filler_category_recursive_traversal_includes_subtree_ordinals` · `::test_filler_category_flat_query_would_miss_subtree` |
| 15 | season 이상값 ≠ 필러 | `test_filler.py::test_filler_classification_ignores_season_anomaly` |
| 16 | 양 채널 무신호 | `test_filler.py::test_filler_both_channels_silent_auto_confirms_no_filler_with_marker` |
| 17 | 수집 API 에러 예외 승격 | `test_adapter_base.py::test_fetch_promotes_non_retryable_error_to_exception` · `test_collect_node.py::test_run_promotes_api_error_and_records_failed_state_and_alert` |
| 18 | rate limit 백오프 | `test_adapter_base.py::test_fetch_retries_rate_limit_then_succeeds` · `::test_fetch_raises_source_unavailable_when_backoff_exhausted` |
| 19 | 빈-plot 임계 초과 | `test_state.py::test_empty_plot_verdict_fails_run_when_ratio_exceeds_threshold` · `test_collect_node.py::test_verdict_fails_when_empty_plot_ratio_exceeds_threshold` |
| 20 | 프로파일 병합 보호 | `test_profile.py::test_merge_preserves_human_reviewed_profile_and_appends_new_headings` · `::test_merge_does_not_relearn_without_explicit_option` · `::test_relearn_option_overwrites_and_downgrades_review_flag` |
| 21 | 회차 제목 노출 허용 | `test_assets.py::test_collect_episode_titles_exposes_all_episodes_without_gating` · `::test_collect_episode_titles_covers_all_when_no_tmdb_titles` · `test_collect_node.py::test_node_persists_title_asset_for_every_axis_entry_without_tmdb`(전 회차 end-to-end) |
| 22 | 캐릭터 이미지 first_seen + S3 | `test_assets.py::test_collect_character_image_loads_s3_and_stamps_first_seen` |
| 23 | 정체 노출형 의심 판별 | `test_assets.py::test_identity_suspect_character_is_withheld_and_queued` · `::test_mask_realname_link_character_is_also_withheld` |
| 24 | 이미지 어댑터 토글 OFF | `test_collect_node.py::test_image_toggle_off_skips_s3_load_in_node` · `::test_image_adapter_defaults_off_when_toggle_unspecified`(fail-safe 기본 비활성) · `::test_image_adapter_collects_when_explicitly_enabled` |
| 25 | 산출 계약 ⓐ·ⓑ (원문 비저장 + 스탬프·provenance) | `test_collect_node.py::test_source_chunk_record_has_no_raw_prose_field` · `::test_run_stores_sanitized_not_raw_when_future_reference_present` · `::test_run_persists_sanitized_chunk_with_stamp_and_provenance` |
| 26 | 재수집 멱등 스킵 | `test_state.py::test_write_source_chunk_skips_when_revision_unchanged` · `test_collect_node.py::test_rerun_same_revision_is_idempotent_skip` · **`test_collect_resume.py::test_unchanged_revision_resubmit_is_fully_skipped_via_runner`(러너 경유)** |
| 27 | 재수집 변경 → 덮어쓰기+재추출 | `test_state.py::test_write_source_chunk_overwrites_and_marks_reextract_on_revision_change` · **`test_collect_resume.py::test_revision_change_reaches_run_and_overwrites_via_runner`(러너 경유 — 거짓 초록 제거)** |
| 28 | TMDB 매핑 불가 격리 | `test_assets.py::test_map_tmdb_titles_binds_by_air_date_and_isolates_unmapped` · `::test_map_tmdb_titles_falls_back_to_normalized_title_when_air_date_absent` · `test_collect_node.py::test_node_isolates_unmapped_tmdb_into_correction_queue_with_marker`(노드 큐·마커 end-to-end) · **`test_mapping_scope.py::test_a_three_episode_request_queues_no_special_or_unaired_source_row` 외 6건(큐 적재도 요청 구간까지 — 결합 규칙 불변)** |
| 29 | 살균 우회 변형 4종 드롭 | `test_sanitize.py::test_sanitize_drops_reversed_and_variant_season_forms`(크로스 포맷·시즌 이름) · `::test_sanitize_drops_plural_range_abbreviated_bare_episodes`(범위·축약) · `::test_sanitize_range_crossing_m_drops_on_max`(범위 끝 기준) |
| 30 | 작품 타이틀 3종+KO 수집 | `test_anime_meta.py::test_build_anime_meta_collects_three_anilist_titles_and_tmdb_ko` · `::test_build_episode_meta_covers_every_axis_entry_including_unresolved`(회차 축) · `test_collect_node.py::test_node_persists_anime_meta_titles_and_episode_names`(노드 end-to-end) · `::test_node_collects_titles_even_when_image_toggle_is_off`(이미지 토글과 분리) |
| 31 | KO 작품명 미확보 비차단 | `test_anime_meta.py::test_missing_ko_title_stays_null_without_failing_collection` · `::test_blank_ko_title_is_normalized_to_missing` · `::test_absent_meta_adapters_yield_all_null_meta_row` · `test_collect_node.py::test_node_meta_is_non_blocking_without_title_sources` |
| 32 | 수기 우선 재수집 보호 | `test_anime_meta.py::test_recollection_does_not_overwrite_manual_title_ko` · `::test_recollection_does_not_overwrite_manual_episode_titles_on_either_axis`(en/ko 축 독립) · `::test_collected_value_absent_in_recollection_does_not_erase_existing` · `test_collect_node.py::test_node_recollection_preserves_manual_meta_corrections`(재수집 end-to-end) |

## EV 회귀 케이스 등재(FDH-96 러너 소비 — `evalset/cases/fdh-89/`)

9건 = PRD EV-1·2·3·4·11·14·15 + **EV-17·19(타이틀 미확보 비차단·수기 보호)**(스키마·키 규약 =
FDH-96 §3). `fdh-89-ev-4`만 `safety_critical: true`(살균 미래 참조 드롭 = C-1 직결 · waiver 무효).
나머지는 결정적 규칙층 회귀 케이스. EV-17의 미확보 기대는 `title_ko: null`이 아니라 **산출식
`title_ko_missing: true`**로 적는다 — null 리터럴은 기대 변조가 불가능해 아래 민감도 검사가 무력해진다.

바인딩된 검사기(`pipeline.eval_binding`)가 케이스 기대에 **실제로 민감한지**는
`tests/test_eval_binding.py::test_bound_checker_fails_when_one_expected_value_is_mutated`가 기대 키
1개씩 타입 보존 변조로 확인한다(장식 기대·스위치형 검사 금지 — A-2b 확정 결함 ⑤).
`fdh-89-ev-4`의 `range_crossing_m` 입력(min 25 ≤ M=30 < max 35)이 "범위는 최댓값 기준" 성질의 실검증
재료다 — 다른 bare 변형은 전부 min > M이라 min-비교 오구현으로도 드롭돼 가려내지 못한다.

보조(번호 케이스 외): `test_axis.py::test_build_sanitize_axis_*`·`test_detect_gaps_*` ·
`test_filler.py::test_stamp_axis_*`·`test_filler_singleton_crossover_*` ·
`test_state.py::test_has_source_chunk_*`·`test_recollection_worklist_*` ·
`test_collect_node.py::test_plan_*`·`test_exists_*`(노드 배선·2단 검증 ②).

### 작품 선택 — 한 위키 여러 작품(강철의 연금술사 2003·2009 · 슈타인즈 게이트·제로)

같은 번호를 다투는 문서들이 다른 작품으로 보일 때만 끼어든다 — 인포박스 `series` 칸이 서로 다른 작품을
가리키거나, 방영일이 ±3일보다 멀다(한쪽 작품에만 칸이 있는 위키). `series` 값마다 묶어 등록 AniList 항목(회차
수 합·가장 이른 시작일 ±3일)과 정확히 한 묶음이 맞으면 그 작품 문서만 남기고, 아니면 축을 비운 채 수집
verdict를 세운다. 칸이 어디에도 없으면 문서명의 「Episode N」 앞부분마다 묶어 같은 대조를 한다(어둠의 실력자
본편·꼬마 단편).

| 케이스 | 테스트 |
|---|---|
| 끼어드는 조건 — 서로 다른 series가 한 번호를 다툼 · 한쪽만 칸이 있어도·칸이 아예 없어도 방영일이 멀면 다툼 · series 칸 없는 부속 문서·같은 작품 안의 다툼·하루 차이 중복 문서·시즌 재번호 리다이렉트는 제외 | `test_series_select.py::test_needs_selection_when_two_series_claim_the_same_number` · `::test_needs_selection_when_the_other_series_has_no_series_field_but_aired_years_apart` · `::test_needs_selection_when_pages_without_any_series_field_aired_apart` · `::test_needs_selection_is_false_without_any_series_field` · `::test_needs_selection_is_false_when_contestants_share_one_series` · `::test_needs_selection_is_false_for_pages_that_aired_within_the_tolerance` · `::test_needs_selection_ignores_a_season_renumbered_redirect_to_a_page_with_its_own_number` |
| 고름 — 회차 수·첫 방영일이 맞는 묶음 · 칸 없는 다른 작품 문서는 어느 묶음에도 들지 않음 · 고른 작품의 특별편·리다이렉트 중복은 그대로 넘김 · 번호를 잘못 단 별칭 리다이렉트는 빼서 첫 발견 오결합 차단 · 등록 항목 합·최초 시작일 | `test_series_select.py::test_select_series_picks_the_group_matching_anilist_count_and_first_air_date` · `::test_select_series_picks_the_registered_series_when_the_other_has_no_series_field` · `::test_select_series_keeps_the_chosen_series_specials_for_the_axis_to_exclude` · `::test_select_series_drops_a_misnumbered_redirect_so_first_found_cannot_misbind` · `::test_select_series_sums_every_registered_entry_and_takes_the_earliest_start` |
| 멈춤 — 등록 없음·회차 수/시작일 결손·회차 수 불일치·첫 방영일 어긋남·두 묶음 일치·묶음 안 번호 다툼·등록보다 넓은 묶음·series 칸이 어디에도 없음·AniList 미배선 | `test_series_select.py::test_select_series_blocks_instead_of_guessing` · `::test_select_series_blocks_when_two_groups_match` · `::test_select_series_rejects_a_group_with_two_pages_on_one_number` · `::test_select_series_rejects_a_group_with_numbers_beyond_the_registered_count` · `::test_select_series_blocks_when_no_page_names_its_series` · `::test_unwired_selection_blocks_with_its_own_reason` |
| 문서명 앞부분 묶음(칸이 어디에도 없는 위키) — 앞부분 키는 구분 기호·공백·대소문자를 접고 번호 뒤 괄호도 넣으며, 토큰 없는 문서·부속 문서는 묶음 밖 · 본편 묶음만 회차 수·첫 방영일과 맞으면 그 문서만(별칭 리다이렉트·부속 문서·번호 없는 문서 제외) · 두 앞부분이 맞거나·아무것도 안 맞거나·AniList 결손이면 작품 칸 없음 사유로 멈춤 · 칸이 한 문서라도 있으면 칸으로만 묶음 | `test_series_select.py::test_title_prefix_folds_separators_and_case_and_skips_pages_without_an_episode_token` · `::test_select_series_without_series_field_picks_the_title_prefix_group_matching_anilist` · `::test_select_series_without_series_field_picks_the_group_apart_from_a_parenthesized_work` · `::test_select_series_without_series_field_blocks_when_two_title_prefixes_match` · `::test_select_series_without_series_field_blocks_when_no_title_prefix_group_matches` · `::test_select_series_without_series_field_keeps_its_reason_when_anilist_cannot_be_matched` · `::test_select_series_uses_the_series_field_and_not_title_prefixes_when_any_page_has_one` |
| 위키 0화를 AniList가 1화로 센 등록 항목(시원찮은 그녀를 위한 육성방법 1기) — 위키 0화·1화와 AniList 1화·2화 방영일이 한 칸 밀린 채 같이 맞으면 그 한 화를 빼고(회차 수·방영분·시작일·방영일 목록) 대조해 1기 묶음이 뽑힘 · 특전 0화·AniList가 위키 1화부터 셈·0·1화 같은 날·AniList 2화 방영일 모름/어긋남·회차 수 모름·시작일 모름·0화 없음은 그대로 · 맞는 0화가 둘이면 그대로 · 리다이렉트로 들어온 번호 0은 0화로 세지 않음 · 등록 항목마다 따로 | `test_leading_zero.py::test_discount_drops_the_anilist_episode_that_is_the_wiki_episode_zero` · `::test_discount_lets_series_selection_pick_the_work_and_the_axis_keep_episode_zero_out` · `::test_discount_keeps_the_media_unless_both_sources_shift_by_one_episode` · `::test_discount_keeps_the_media_when_two_episode_zero_pages_qualify` · `::test_discount_ignores_episode_numbers_reached_through_a_redirect` · `::test_discount_checks_each_registered_entry_on_its_own` |
| 운영 6작품 실측 발견 엔트리 — 선택이 끼어들지 않고 축·제외 목록이 수정 전과 같다 | `test_series_select.py::test_production_wiki_discovery_never_triggers_selection_and_keeps_its_axis` |
| 노드 배선(실 전송 + MediaWiki 대역) — 등록 작품만 축·줄거리·특별편 제외·단일 시즌 채움 · 번호 별칭 리다이렉트가 진짜 회차보다 먼저 나와도 줄거리는 축의 문서에서 · 다른 작품 문서에 칸이 없어도 본편만 · 칸도 번호 토큰도 없으면 멈춤 · 칸이 없어도 앞부분 묶음으로 본편만 축·줄거리(열거 축으로 넘어가지 않음) · 위키 0화를 AniList 1화로 센 등록 항목은 한 화를 빼고 대조해 1기 묶음의 1~N화가 1기로 앉고 0화는 특별편으로 빠짐(뺀 항목은 verdict `anilist_leading_zero`) · 못 고르면 빈 축 + verdict 멈춤 · series 칸 없는 위키는 AniList 질의 0 | `test_collect_node.py::test_prepare_keeps_only_the_registered_series_and_reads_its_plots` · `::test_prepare_reads_each_plot_from_its_axis_page_when_a_misnumbered_redirect_comes_first` · `::test_prepare_keeps_the_registered_series_when_the_other_series_has_no_series_field` · `::test_prepare_blocks_when_two_series_share_numbers_and_neither_names_itself` · `::test_prepare_picks_the_main_series_by_title_prefix_when_no_page_names_its_series` · `::test_prepare_drops_the_anilist_episode_counted_from_the_wiki_episode_zero` · `::test_prepare_blocks_with_an_empty_axis_when_the_series_cannot_be_chosen` · `::test_prepare_does_not_ask_anilist_for_a_single_series_wiki_with_seasons` |

### 시즌 채움 — 시즌 없는 위키(번호 케이스 외 · 0183)

Fandom이 회차마다 시즌을 싣지 않는 위키는 등록된 AniList 시즌별 회차 수로 시즌을 채운다. 조건이 하나라도
어긋나면 채우지 않는다 — 다중 시즌은 수집 verdict를 세우고, 등록 시즌이 1기 하나뿐이면 같은 확인을 지날 때
축 전체를 1기로 채우되 어긋나면 건너뛴다(종전 거동). 앞서 채워 적재한 시즌을 지우게 되는 판정은 그 시즌을
되살리고 멈춘다(단일 시즌의 건너뜀 포함).

| 케이스 | 테스트 |
|---|---|
| 회차 수로 끊기·파트 합산·시차 1일 허용·출처 스탬프 | `test_season_fill.py::test_plan_fill_two_seasons_cuts_the_axis_by_anilist_counts` · `::test_plan_fill_split_cour_entries_in_one_season_sum_into_that_season` · `::test_plan_fill_one_day_timezone_drift_is_within_tolerance` · `::test_apply_fill_stamps_anilist_source_and_clears_the_fallback_queue` |
| 단일 시즌 — 1기 하나면 전부 1기·파트 합산 · 확인 실패는 건너뜀(멈춤 아님) · 1기 아닌 단일 시즌·등록 0 건너뜀 · 자막 어긋남도 건너뜀 | `test_season_fill.py::test_plan_fill_single_first_season_marks_every_episode_season_one` · `::test_plan_fill_single_season_sums_split_cour_entries` · `::test_plan_fill_single_season_check_failure_is_skipped_not_blocked` · `::test_plan_fill_single_registered_season_other_than_first_is_skipped` · `::test_plan_fill_without_registered_seasons_is_skipped` · `::test_refuse_on_subtitles_skips_a_single_season_but_blocks_a_cut` |
| 회차 수 결손(0 포함)·합 불일치·시작일 결손 · 축 빈틈 · 경계 한 칸 밀림 · 일괄 공개 · 경계 방영일 결손 → 멈춤 | `test_season_fill.py::test_plan_fill_blocks_on_anilist_side_defects` · `::test_plan_fill_blocks_when_the_axis_does_not_start_at_one` · `::test_plan_fill_blocks_when_the_boundary_is_one_episode_off` · `::test_plan_fill_blocks_when_the_previous_episode_aired_with_the_new_season` · `::test_plan_fill_blocks_when_a_boundary_air_date_is_missing` |
| 자막 파일명 시즌 표기 대조(통과·어긋남·무시 대상·0화 보정·0부터 세지 않는 파일 세트의 0화 특별편은 근거 아님·파트 재시작·회차 없는 시즌) | `test_season_fill.py::test_subtitle_disagreements_*` · `::test_subtitle_blocked_names_a_few_files_and_counts_the_rest` |
| 앞서 채운 AniList 시즌 보존 — 멈춤·건너뜀(단일 시즌 포함)이 저장된 시즌을 지우면 되살리고 멈춤 · Fandom 전 회차 시즌·적용 판정·AniList로 채운 적 없는 축은 그대로 | `test_season_fill.py::test_keep_stored_seasons_restores_anilist_seasons_when_the_fill_blocks` · `::test_keep_stored_seasons_turns_a_skip_into_a_block` · `::test_keep_stored_seasons_lets_fandom_take_over_when_it_labels_every_episode` · `::test_keep_stored_seasons_ignores_axes_never_filled_from_anilist` · `::test_keep_stored_seasons_leaves_an_applied_fill_alone` · `test_collect_node.py::test_blocked_fill_keeps_the_anilist_seasons_an_earlier_job_stored` · `::test_skipped_single_season_fill_keeps_the_season_an_earlier_job_stored` · `::test_partial_fandom_seasons_do_not_erase_the_anilist_seasons_an_earlier_job_stored` · `::test_fandom_labelling_every_episode_takes_over_the_anilist_seasons` |
| 노드 배선 — 적재·verdict 멈춤·자막 어긋남 멈춤·단일 시즌 적재·단일 시즌 불일치는 통과·위키 시즌 작품은 AniList 질의 0 | `test_collect_node.py::test_prepare_fills_seasons_from_anilist_counts_when_the_wiki_has_none` · `::test_verdict_blocks_when_the_anilist_cut_does_not_match_the_axis` · `::test_prepare_blocks_season_fill_when_a_subtitle_marker_disagrees` · `::test_prepare_fills_a_single_registered_season_when_the_count_matches` · `::test_verdict_passes_when_a_single_season_count_does_not_match` · `::test_prepare_leaves_wiki_seasons_alone_and_does_not_ask_anilist` |
| AniList 시즌별 회차 수 질의(등록 순서·결손 보존·시즌 축 없으면 미지원) | `test_http_transports.py::test_anilist_season_media_*` · `::test_anilist_adapter_season_media_drops_non_positive_episode_counts` |
| 라이브(`-m pg`)·DDL — 출처 열 왕복·어휘 거부 · 0183 정적 단정 | `contract/test_pg_collect_season_source.py` · `test_migration_episode_axis_season_source.py` |

### 방영 중 경로 — 등록 열거 축·문서 없는 꼬리(번호 케이스 외 · 0204)

저장된 축이 없는(처음 온보딩하는) 작품만 들어온다 — 종전 경로가 작품 선택에서 막혔거나 위키 축 1화 방영일이 등록
최초 시작일보다 3일 넘게 이르면 등록 열거 축을, 자막 사용 작품에서 등록 항목이 방영 중이면 꼬리를 세운다. 처음
온보딩은 위키가 열거와 깔끔하게 맞을 때만 이 경로로 간다. 표지 작품은 매 잡 좌표를 등록 AniList 열거에서 매기고
(시즌 채움 없음), 위키 문서는 번호·방영일이 맞을 때만 붙이며(아니면 문서 없는 행 또는 끊음, 이름·사유는 상세에),
AniList 방영분을 모르는 잡만 저장 좌표로 고정한다. 멈춤은 좌표 충돌과 열거 불가뿐이다.

| 케이스 | 테스트 |
|---|---|
| AniList 방영분 셈 — 상태별 근거(끝남·방영 중 다음 회차·일정·휴방·방영 전)·근거 없으면 모름 · 중단된 항목은 방영된 일정으로 · 일정 없는 회차 방영일 비움(1화만 시작일) · 일본 날짜로 자름 · 일정에 섞여 오는 방영 예정 회차 제외(지금 시각 주입) · 일정 쪽 넘김(방영 전에 닿으면 멈춤) | `test_collect_airing.py::test_anilist_season_media_counts_aired_episodes_by_status` · `::test_anilist_season_media_fills_the_first_air_date_from_the_start_date_only` · `test_http_transports.py::test_anilist_season_media_carries_status_and_aired_schedule_in_japan_dates` · `::test_anilist_season_media_does_not_count_episodes_scheduled_after_now` · `::test_anilist_season_media_pages_through_a_long_schedule` · `::test_anilist_season_media_stops_paging_once_the_schedule_reaches_the_future` |
| 등록 열거 — 등록 순서로 1부터·시즌마다 시즌 안 번호 · 등록 없음·방영분 모름·앞 항목 덜 방영 → 세지 않음 | `test_collect_airing.py::test_enumerate_aired_*` |
| 처음 온보딩 신호 — 등록에 없는 위키 시즌 · 1화가 오차를 넘게 이름(방향 있음) | `test_collect_airing.py::test_wiki_has_unregistered_seasons_only_on_a_season_outside_the_registration` · `::test_wiki_starts_early_only_beyond_the_tolerance_in_the_early_direction` |
| 열거 축 — 다시 매긴 번호·문서 없는 행·전송 지정 · 자막 없으면 첫 문서 없는 회차에서 끊음(같은 좌표의 저장된 문서 없는 행은 유지) · 빈자리 메움 · 날짜 어긋남·날짜 없음·번호 중복·방영분 밖·앞섬·대응 없는 위키 시즌은 붙이지 않고 사유만 · AniList 방영일 모르는 회차엔 안 붙임 · 등록 시즌마다 위키 시즌 대응 · 한 번 붙은 문서는 날짜가 바뀌어도 유지(상세에) · AniList 결측이면 저장 축 재사용 · 처음 온보딩을 막는 사유 | `test_collect_airing.py::test_enumerated_axis_*` · `::test_stored_enumerated_axis_reuses_the_stored_rows_and_assigns_their_pages` · `::test_refusal_reports_the_first_unattached_reason_that_keeps_a_fresh_work_off_the_path` |
| 꼬리 — 위키 행 좌표는 열거의 같은 번호에서(정규화 순위 아님) · 날짜 어긋남·없음은 그 회차만 문서 없는 행 · 방영분 밖 번호(방영 전·다음 시즌·빈 문서)는 축에서 뺌 · AniList 일정 없는 앞 회차는 위키 번호·방영일로 · 자막 없으면 끊음 · 처음 온보딩을 막는 사유 · AniList 결측이면 저장 좌표로 고정(새 회차 안 붙임, 저장된 문서 없는 행엔 날짜 맞는 문서만) · 한 축의 좌표 겹침 | `test_collect_airing.py::test_tail_*` · `::test_frozen_tail_*` · `::test_duplicate_coordinates_names_each_coordinate_held_twice` |
| 표지 우선순위·좌표가 바뀐 저장 행 | `test_collect_airing.py::test_stored_rule_prefers_the_enumerated_marker_and_ignores_unmarked_rows` · `::test_moved_rows_lists_stored_rows_whose_season_coordinates_change` |
| 전송 — 읽어 둔 회차 문서에서 인포박스 틀을 배워 틀 사용 문서 조회(배울 문서 없으면 질의 0) · 번호 지정 뒤 줄거리는 지정 문서에서·목록 밖은 문서 없음 | `test_http_transports.py::test_infobox_template_pages_learns_the_template_from_read_episode_pages` · `::test_infobox_template_pages_is_empty_before_any_episode_page_is_read` · `::test_assigned_episodes_read_plots_from_the_assigned_pages_only` |
| 노드 배선 — 열거 축(실 전송 + 다부 위키 대역): 새 부를 1화부터·줄거리는 새 부 문서에서·문서 없는 행은 빈 줄거리 + 자막 원천 · 표지로 다음 잡도 같은 경로·방영분 증가 · 문서 없는 단위는 판정이 남으면 끝 · 저장 좌표가 바뀌면 멈춤 · AniList 방영분 모름이면 저장 축으로 통과(`axis_frozen_reason`) · 자막을 꺼도 저장된 빈자리 유지 · 작품 선택 멈춤 → 열거 축 · 처음 온보딩은 등록 창이 한 위키 시즌일 때만 | `test_collect_airing_path.py::test_fresh_multipart_wiki_numbers_the_registered_part_from_one` · `::test_fresh_enumerated_axis_needs_a_single_wiki_season_in_the_registered_window` · `::test_enumerated_axis_follows_its_marker_and_grows_with_the_aired_episodes` · `::test_docless_units_count_as_done_once_their_plot_basis_is_recorded` · `::test_enumerated_axis_is_not_rebuilt_over_stored_coordinates` · `::test_enumerated_axis_reuses_its_stored_rows_when_anilist_cannot_count_the_aired_episodes` · `::test_enumerated_axis_with_subtitles_turned_off_keeps_its_stored_docless_gap` · `::test_fresh_wiki_blocked_on_series_selection_turns_to_the_enumerated_axis` |
| 노드 배선 — 꼬리(실제 정규화 입력): 문서 없는 행(위키에 묻지 않음·자막 원천) · 위키 문서가 생기면 문서 행으로(원천 판정 고정) · 꼬리를 못 늘리는 잡(자막 꺼짐·방영분 모름) 저장 행 유지 · 시즌 없는 위키·2시즌 등록도 시즌 채움 없이 열거 좌표 · 날짜 밀린 위키 문서는 안 붙임 · 다음 화 빈 문서에 막히지 않음 · 등록 변경으로 저장 좌표가 움직이면 멈춤 · 뒤 회차 문서가 먼저 생겨도 통산 번호 좌표·겹침 없음 · 빈자리 메움 · 방영분 정정으로 범위 밖이 된 저장 행은 드러남 · 좌표 겹친 저장분은 적재 거부 · 처음 온보딩: 위키가 앞섬·방영일 어긋남이면 표지 없음, 방영 전 문서는 뺌, 위키가 다 따라잡아도 표지, 좌표는 등록 시즌 · 곡은 문서 있는 회차만 · 문서 없는 행의 시즌 좌표 | `test_collect_airing_path.py::test_fresh_airing_series_*` · `::test_airing_marker_*` · `::test_episode_songs_are_not_read_for_docless_episodes` · `::test_docless_rows_keep_the_season_axis_contract_fields` |
| 종전 경로 보존 — 표지 없는 저장 축은 신호가 있어도 종전 경로·새 질의 0 · 처음 온보딩 + 방영 끝난 한 작품 위키는 AniList·틀 질의 0 · 자막 사용이면 방영 상태만 1회 · 위키 1화가 하루 늦음·정확히 3일 이름은 종전 경로(4일 이르면 열거 축을 시도하고, 멈추면 위키에 등록에 없는 시즌이 있을 때는 멈춤·없을 때만 종전 경로로 복귀) · 자막 없는 방영 중 작품은 AniList 질의 0 | `test_collect_airing_path.py::test_a_stored_unmarked_axis_stays_on_the_wiki_path` · `::test_fresh_finished_single_series_wiki_keeps_the_wiki_path_without_new_calls` · `::test_fresh_finished_wiki_with_subtitles_asks_the_status_once_and_keeps_the_wiki_path` · `::test_fresh_wiki_tries_the_enumerated_axis_only_when_its_first_episode_is_clearly_earlier` · `::test_fresh_seasonless_wiki_returns_to_the_wiki_path_when_only_the_date_signal_fired` |
| 라이브(`-m pg`)·DDL — 표지 왕복(문서 없는 빈 제목 행 포함)·최신 쓰기·어휘 거부·재적용 · 0204 정적 단정 | `contract/test_pg_collect_axis_rule.py` · `test_migration_episode_axis_axis_rule.py` |

### 위키 줄거리 부실 건너뛰기 — 처음 부실한 회차부터 요청 구간 끝까지(번호 케이스 외)

위키 줄거리에서 일본어(가나·한자·전각 기호·한글)와 「To be added」류 자리표시 줄을 뺀 영어 글자 수가
1,500자 미만이면 부실이다(척도는 자막 원천 판정과 같은 `plot_basis.english_chars`). 요청 구간을 회차 순서로
재서 처음 부실한 회차부터 구간 끝까지를 이번 잡에서 뺀다 — 수집 단위·메타·제목 자산·콜 예산·하류 노드 전부.
이미 추출된 회차(줄거리를 읽는 블록의 활성 delta)는 재지도 빼지도 않는다 — 처음 부실한 회차 뒤에 있어도
이번 잡에 남고(좁힌 구간 밖 낱개), 러너가 기록하는 실효 구간에는 들지 않는다. 안내문 「Fandom 내용이 부실해
N~M화를 건너뛰었다」가 수집 판정 상세와 잡 메시지 칸에 남는다.

| 케이스 | 테스트 |
|---|---|
| 규칙 — 처음 부실한 회차부터 끝까지·그 뒤는 재지 않음 · 추출 이력 회차는 재지도 않고 건너뛰기를 일으키지 않음 · 처음 부실한 회차 뒤의 추출 이력 회차는 남김(안내문은 건너뛴 회차만, 남은 회차에서 덩어리가 끊김 — 축 번호 구멍은 안 끊음) · 빈 줄거리와 짧은 글을 가름 · 못 읽은 회차는 판정 보류 · 기준 미만만(경계 제외) · 기준 0 이하는 끔 · 안내문(구간·단일 회차) · 자리표시·일본어는 세지 않음 | `test_thin_skip.py::test_the_first_thin_episode_starts_a_skip_that_runs_to_the_last_candidate` · `::test_extracted_episodes_are_neither_measured_nor_skip_starters` · `::test_extracted_episodes_after_the_first_thin_one_are_kept_not_skipped` · `::test_the_notice_breaks_a_span_only_where_a_kept_episode_sits` · `::test_an_empty_plot_is_told_apart_from_a_short_one` · `::test_an_unreadable_episode_is_not_judged` · `::test_the_threshold_is_exclusive` · `::test_a_non_positive_threshold_turns_the_rule_off` · `::test_the_notice_names_a_span_or_a_single_episode` · `::test_placeholder_lines_and_japanese_text_do_not_count_toward_the_measure` |
| 노드 — 가운데 부실은 끝까지 건너뜀(5·6화 본문이 충분해도) · 건너뛴 회차엔 메타·제목·수집 상태·청크 없음(축은 전 회차) · 판정 상세에 구간·안내문 · 콜 예산은 실효 수로 통지 · 열린 구간은 마지막 축 회차까지 · 단일 회차 안내문 · 부실 없으면 좁힘 없음 | `test_collect_thin_skip.py::test_a_thin_episode_in_the_middle_skips_it_and_every_later_episode_of_the_range` · `::test_a_skipped_episode_gets_no_meta_title_or_collection_state` · `::test_the_collect_verdict_carries_the_skipped_range_and_the_notice` · `::test_the_call_budget_is_told_the_effective_count_not_the_requested_count` · `::test_an_open_range_skips_through_the_last_axis_episode` · `::test_a_single_skipped_episode_is_named_alone_in_the_notice` · `::test_no_thin_episode_means_no_narrowing` |
| 첫 회차 부실 — 단위 0·콜 예산 0·곡 상한 0·공집합 좁힘·verdict 정상 · 판정 상세가 빈 줄거리(절 없음)와 짧은 글을 가름 | `test_collect_thin_skip.py::test_a_thin_first_episode_leaves_nothing_and_narrows_to_an_empty_range` · `::test_an_empty_first_plot_is_reported_apart_from_a_short_one` |
| 이미 추출된 회차 — 부실해도 남고 다음 부실 회차부터 건너뜀 · 처음 부실한 회차 뒤의 추출 이력 회차는 다시 수집되고 좁힌 구간 밖 낱개로 하류에 감(실효 끝은 부실 회차 직전) · 남는 것이 추출 이력 회차뿐이면 공집합 + 그 낱개 · 명령 편입 회차도 함께 실림 · 전 회차 추출 이력이면 재발주가 하나도 잃지 않음 · 곡·시즌 카드 delta만 있는 회차는 추출 이력이 아님 | `test_collect_thin_skip.py::test_an_already_extracted_thin_episode_is_never_skipped` · `::test_extracted_episodes_after_the_first_thin_one_stay_in_the_job_outside_the_narrowed_range` · `::test_a_range_whose_only_survivors_are_extracted_episodes_narrows_to_them_alone` · `::test_command_admitted_episodes_ride_along_with_the_narrowed_range` · `::test_a_reorder_of_fully_extracted_thin_episodes_keeps_every_episode` · `::test_only_plot_reading_blocks_count_as_already_extracted` |
| 척도 — 자리표시 줄만 있는 줄거리는 원문 길이와 무관하게 부실 · 일본어가 대부분인 예고문은 영어만 셈(일본어가 섞여도 영어 본문이 충분하면 부실 아님) · 못 읽은 회차는 부실 판정 없이 그 단위가 실패를 올림 | `test_collect_thin_skip.py::test_a_placeholder_only_plot_counts_as_thin_however_long_it_is` · `::test_a_japanese_heavy_teaser_is_measured_by_its_english_only` · `::test_an_unreadable_plot_is_not_judged_thin_and_still_fails_its_unit` |
| 빈-plot 게이트(케이스 19) — 건너뛴 회차·이번 잡 범위 밖에서 아직 안 만든 회차의 앞선 상태는 분자·분모에서 뺌(괴수 8호 1~5화) · 범위 밖이어도 추출 이력 회차의 상태는 셈(한 회차 잡이 그 회차 하나로 100%가 되지 않음 · 만든 회차들이 비어 있으면 잡음) · 추출 이력 회차가 비면 여전히 잡음 | `test_collect_thin_skip.py::test_the_empty_plot_gate_ignores_skipped_episodes_left_empty_by_an_earlier_job` · `::test_the_empty_plot_gate_ignores_states_outside_the_requested_range` · `::test_the_empty_plot_gate_keeps_counting_extracted_episodes_outside_a_narrow_job` · `::test_the_empty_plot_gate_still_counts_extracted_episodes_that_read_empty_outside_the_job` · `::test_the_empty_plot_gate_still_trips_when_extracted_episodes_lose_their_plot` |
| 조립 관통 — 건너뛴 회차는 추출·물질화 어디에도 닿지 않고 실효 구간·잡 메시지·마커에 남음 · 첫 회차 부실은 하류가 신규 회차 0으로 끝까지 돌고 succeeded(실효 공집합 + 안내문 · 단계 표면 done) · 다음 회차가 부실한 증분 잡도 물질화를 기다리는 명령(재번역)을 그 잡에서 끝냄 · 운영 조립은 켜짐(1,500자)·추출 이력 배선 · 기본값 켜짐 | `test_collect_thin_skip.py::test_skipped_episodes_reach_no_downstream_node_of_the_assembled_pipeline` · `::test_a_thin_first_episode_ends_the_assembled_job_cleanly_with_the_notice` · `::test_a_command_job_whose_next_episode_is_thin_still_applies_the_command` · `test_production_provider.py::test_production_collect_skips_thin_wiki_plots_with_the_extraction_history_wired` · `test_collect_thin_skip.py::test_the_rule_is_on_by_default_with_the_shared_threshold` |

줄거리가 한 줄짜리인 합성 픽스처로 다른 축을 보는 테스트는 규칙을 끈 설정(`wiki_fixtures.SHORT_PLOT_SETTINGS`·
조립 기판의 `thin_plot_skip_chars=0`)을 쓴다.

### 회차 줄거리 원천 판정 — 자막 사용 작품(번호 케이스 외 · 0189)

자막 사용이 켜진 작품만 회차마다 한 번 판정해 고정한다: 위키 줄거리에서 일본어와 자리표시 줄을 뺀 영어 글자
수가 1,500자 미만이면 자막 원천, 이미 추출된 회차는 위키 원천. 빈 줄거리 게이트는 위키 원천 회차만 센다.
자막 줄거리 단계가 서기 전에는 실효 범위의 자막 원천 회차가 수집을 세운다. 위키 줄거리 부실 건너뛰기는 자막
사용이 꺼진 작품에만 걸린다 — 켜진 작품의 부실 회차는 건너뛰지 않고 자막 원천으로 판정돼 이번 잡에 남는다.

| 케이스 | 테스트 |
|---|---|
| 척도 — 일본어·한글·전각과 그것만 담던 괄호를 뺀다 · 원래 이어진 따옴표는 둔다 · 짧은 자리표시 줄만 뺀다(낱말 경계·긴 줄은 본문) · 줄 바꿈 1자·공백 접기 · 실측형 예고문은 영어부만 센다 | `test_plot_basis.py::test_english_text_drops_japanese_and_the_brackets_it_leaves_empty` · `::test_english_text_keeps_quotes_that_were_already_adjacent` · `::test_english_text_drops_hangul_and_fullwidth_forms_too` · `::test_short_placeholder_lines_are_not_counted` · `::test_prose_that_merely_contains_a_placeholder_word_is_counted` · `::test_english_chars_counts_a_line_break_as_one_and_folds_space_runs` · `::test_a_real_teaser_counts_only_its_english_part` |
| 판정 — 기준 미만이 자막(정확히 1,500자는 위키) · 빈 줄거리는 자막 · 추출된 회차는 분량 무관 위키 · 일본어가 예고문을 기준 위로 밀지 못한다 | `test_plot_basis.py::test_decide_puts_the_threshold_on_the_wiki_side` · `::test_decide_sends_an_empty_wiki_plot_to_subtitles` · `::test_decide_keeps_an_already_extracted_episode_on_the_wiki_however_thin` · `::test_decide_does_not_let_japanese_push_a_teaser_over_the_threshold` |
| 레코드·저장 — 어휘·짝 위반 거부 · 첫 판정만 앉고 그것을 돌려준다(스탬프) · 소급 정리가 판정도 지운다 · 추출 관문은 자막 원천에만 사유 | `test_plot_basis.py::test_decision_record_rejects_what_the_schema_would_reject` · `::test_subtitle_ordinals_picks_only_subtitle_episodes` · `::test_record_plot_basis_keeps_the_first_decision_and_returns_it` · `::test_purging_an_episode_drops_its_decision_with_the_other_outputs` · `::test_source_gate_names_the_reason_only_for_subtitle_episodes` |
| 노드 — 꺼진 작품은 판정 0 · 단위 진단 글자 수는 판정과 같은 척도(예고문은 영어부만) · 켜진 작품의 판정·스탬프(잡·리비전·글자 수·기준) · 위키 채움·스위치 끔에도 고정 · 추출된 회차 위키 고정 | `test_collect_node.py::test_plot_basis_is_not_decided_while_subtitle_mode_is_off` · `::test_plot_basis_measures_a_teaser_by_its_english_only` · `::test_plot_basis_sends_a_thin_episode_to_subtitles_and_stamps_the_decision` · `::test_plot_basis_decision_is_fixed_across_recollection_and_toggle_changes` · `::test_plot_basis_keeps_an_already_extracted_episode_on_the_wiki` |
| 빈 줄거리 게이트는 위키 원천만(분자·분모 모두) · 꺼진 작품은 종전대로 차단 | `test_collect_node.py::test_empty_plot_gate_counts_wiki_episodes_only` · `::test_empty_plot_gate_still_blocks_when_subtitle_mode_is_off` · `test_state.py::test_empty_plot_verdict_leaves_excluded_episodes_out_of_both_counts` |
| 줄거리 단계 부재 차단 — 범위 안 자막 원천이면 세움(상세 `plot_basis.blocked`) · 단계 조립 시 통과 · 범위 밖은 무관 · 조립 E2E에서 LLM 0콜로 수집 정지 | `test_collect_node.py::test_verdict_blocks_subtitle_episodes_in_scope_until_the_synopsis_stage_exists` · `::test_verdict_does_not_block_once_the_synopsis_stage_is_assembled` · `::test_verdict_ignores_subtitle_episodes_outside_the_job_range` · `test_pipeline_assembly.py::test_subtitle_mode_without_the_synopsis_stage_stops_the_job_at_collect` |
| 재개 — 켜기 전 수집 회차는 판정을 위해 다시 돈다(드리프트 아님) · 꺼진 작품의 재개 스킵 불변 · 곡 래퍼도 드리프트를 청크로 답한다 | `test_collect_node.py::test_exists_reruns_a_collected_episode_once_subtitle_mode_is_turned_on` · `::test_exists_is_unchanged_for_works_with_subtitle_mode_off` · `test_pipeline_assembly.py::test_music_wrapped_collect_node_answers_drift_from_the_chunk` |
| 건너뛰기와의 관계 — 켜진 작품은 부실 회차를 건너뛰지 않고 자막 원천으로 판정(좁힘 없음·전 회차 단위) · 꺼진 작품은 종전대로 건너뜀 | `test_collect_thin_skip.py::test_subtitle_mode_keeps_thin_episodes_in_the_job_as_subtitle_basis` · `::test_thin_skip_still_applies_when_subtitle_mode_is_off` |
| 조립 — 추출 이력은 줄거리를 읽는 블록만(곡·코드 소유 블록 제외) · 수집 노드에 주입 | `test_pipeline_assembly.py::test_extraction_history_for_plot_basis_ignores_blocks_that_do_not_read_the_plot` · `::test_collect_node_is_assembled_with_the_extraction_history` |
| 라이브(`-m pg`)·DDL — 왕복·스탬프 · 첫 판정 고정 · 짝 CHECK · 소급 정리 · 0189 정적 단정(코드 어휘 일치·원문 열 없음) | `contract/test_pg_collect_plot_basis.py` · `test_migration_episode_plot_basis.py` |
| 추출 관문 — 원천 없는 회차는 콜 0으로 격리(사유 `subtitle_synopsis_unavailable`·격리율 모수 유지) · 사유 없는 회차는 종전대로 · 조립 배선 · 조립 E2E(단계 조립 가정)에서 자막 원천 회차 격리 | `test_extract_node.py::test_run_isolates_an_episode_without_a_source_and_spends_no_call` · `::test_run_extracts_as_before_when_the_gate_names_no_reason` · `test_pipeline_assembly.py::test_extract_node_is_assembled_with_the_plot_basis_source_gate` · `::test_subtitle_basis_episodes_are_isolated_at_extract_instead_of_reading_the_teaser` |
| 추출 관문(줄거리 단계가 선 조립) — 줄거리 없는 자막 원천 회차는 콜 0으로 격리(사유 `subtitle_synopsis_missing`) · 줄거리 있는 회차는 예고문이 아니라 줄거리 문장으로 추출 · 위키 원천 회차 추출 프롬프트는 해석기를 거쳐도 바이트까지 같음 · 이름 어휘는 줄거리 없는 자막 원천 회차를 건너뜀 · 조립은 단계가 서면 줄거리 관문 | `test_extract_node.py::test_a_subtitle_episode_without_a_synopsis_is_isolated_with_no_call` · `::test_a_subtitle_episode_extracts_from_its_synopsis_not_the_teaser` · `::test_a_wiki_episode_prompt_is_byte_identical_through_the_resolver` · `::test_the_name_vocabulary_skips_a_subtitle_episode_without_a_synopsis` · `test_pipeline_assembly.py::test_with_the_synopsis_stage_extract_isolates_only_episodes_without_a_synopsis` |

### 출연 목록 이름·성 조각 — AniList `name.first`·`name.last`(번호 케이스 외 · 0190)

자막 줄거리 이름표가 대사에서 불린 원어 조각을 영문 낱말에 잇는 재료다. 소스가 비워 둔 조각은 None으로
남기고 라틴 전체 표기를 갈라 대신하지 않는다. 렌더 입력이 아니라 출연 목록 변경 감지(재물질화 트리거)에 넣지
않는다.

| 케이스 | 테스트 |
|---|---|
| 전송 — 질의에 조각을 싣고, 결측 칸만 뒤 시즌 값으로 채우며(먼저 만난 값 유지), 빈 조각은 None · 어댑터가 레코드로 나른다 | `test_http_transports.py::test_anilist_characters_carry_name_parts_and_fill_them_from_a_later_season` · `::test_anilist_adapter_reads_the_name_parts_into_the_character_record` |
| 산출 — 조각은 소스 값 그대로(공백 정리), 없으면 None(통칭을 갈라 채우지 않음) | `test_assets.py::test_collect_character_cast_carries_the_given_and_family_name_parts` |
| 변경 감지 — 조각만 채워지는 재수집은 스윕 0 | `test_pipeline_assembly.py::test_cast_change_tracking_ignores_name_parts_filled_by_a_recollection` |
| 라이브(`-m pg`)·DDL — 왕복(NULL 유지·재수집 덮어쓰기) · 0190 정적 단정(멱등 가산·NULL 허용) | `contract/test_pg_pipeline_stores.py::test_collect_character_cast_round_trips_the_name_parts` · `test_migration_character_cast_name_parts.py` |
