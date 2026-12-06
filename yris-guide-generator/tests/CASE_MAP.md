# 케이스 ↔ 테스트 매핑 (FDH-88 spec §4, 1~29·32·35)

1~29행 전부와 32행(소화 시점 가드)·35행(스케줄 재검증 잡)에 대응 테스트가 있고 전부 통과한다(픽스처 노드 기반 — 실 LLM 0·
실 노드 0·외부 API 0). 실행: `uv run pytest`.

| # | 케이스 | 테스트 |
|---|---|---|
| 1 | 온보딩 E2E 디스패치 순서 | `test_runner.py::test_onboarding_run_dispatches_nodes_in_dag_order_and_persists_every_verdict` |
| 2 | 필수 파라미터 누락(유효 anime_id) | `test_lifecycle.py::test_valid_anime_with_invalid_episode_range_records_failed_row_without_running` |
| 3 | anime_id 무효 | `test_lifecycle.py::test_invalid_anime_id_records_no_row_and_alerts_with_nonzero_exit` |
| 4 | 증분인데 미온보딩 작품 | `test_lifecycle.py::test_incremental_on_unonboarded_anime_is_rejected_with_failed_row` |
| 5 | 동시성 — 활성 잡 중복 | `test_lifecycle.py::test_submit_rejected_when_living_running_job_exists` |
| 6 | 좀비 자기 치유(3변형) | `test_healing.py::test_stale_predecessor_is_healed_then_new_job_proceeds` |
| 7 | 장기 정상 잡 오판 없음 | `test_lifecycle.py::test_long_running_job_with_recent_heartbeat_is_not_misjudged_stale` |
| 8 | SIGTERM graceful | `test_sigterm.py::test_sigterm_mid_run_cancels_gracefully_with_exit_zero` |
| 9 | 재개 2단 스킵 | `test_resume.py::test_resume_skips_completed_units_and_runs_only_incomplete_ones` |
| 10 | 드리프트 재실행 | `test_resume.py::test_drift_reruns_unit_and_emits_marker_when_record_present_but_output_absent` |
| 11 | 산출물 먼저·기록 나중 | `test_resume.py::test_output_first_record_later_is_absorbed_by_content_addressing_without_duplication` |
| 12 | 차단형 정지 | `test_runner.py::test_blocking_gap_stops_run_and_fails_job_with_no_downstream_execution` |
| 13 | 격리-진행 → 차단 전환 | `test_runner.py::test_isolation_ratio_over_threshold_transitions_stage_to_failed_keeping_isolated_count` |
| 14 | ②′ 매핑 검증 차단 배선 | `test_runner.py::test_mapping_validation_block_stops_before_subtitle_derive_entry` |
| 15 | `mapping_correct` 선행 소화 | `test_increment.py::test_mapping_correct_digested_before_mapping_validate_regardless_of_job_type` |
| 16 | 증분 시작점 산출 | `test_increment.py::test_increment_start_is_max_succeeded_effective_end_plus_one` |
| 17 | 실패 구간 자연 포섭 | `test_increment.py::test_increment_start_ignores_failed_jobs_using_only_succeeded_history` + `::test_failed_range_naturally_subsumed_completed_units_skipped_incomplete_run` |
| 18 | 신규 회차 0 증분 | `test_increment.py::test_command_only_increment_digests_commands_and_records_empty_effective_range` |
| 19 | command_scope 디스패치 | `test_increment.py::test_command_scope_dispatch_all_or_narrowed` |
| 20 | 잡 설정 주입·스냅샷 | `test_config.py::test_submit_records_model_and_threshold_snapshot_on_pipeline_job` |
| 21 | config 부재 거부 | `test_config.py::test_submit_rejects_and_records_failed_row_when_profile_absent` |
| 22 | trace_id 관통 | `test_trace.py::test_all_nodes_observe_the_same_run_trace_id` |
| 23 | 엣지 무LLM | `test_dependencies.py::test_orchestration_package_has_zero_static_llm_dependency` |
| 24 | 잡 상태 전이 가드 | `test_lifecycle.py::test_illegal_job_transition_is_rejected_by_guard` |
| 25 | 온보딩 재제출 멱등 재개 | `test_lifecycle.py::test_onboarding_resubmit_with_config_resumes_instead_of_rejecting` |
| 26 | 동시 제출 레이스 | `test_healing.py::test_concurrent_submits_over_stale_predecessor_admit_exactly_one_running` |
| 27 | 온보딩 config 결손 거부 | `test_lifecycle.py::test_onboarding_rejects_when_config_missing_or_incomplete` |
| 28 | fencing — 구 프로세스 부활 | `test_fencing.py::test_fenced_old_process_aborts_at_unit_boundary_and_records_nothing_further` |
| 29 | succeeded 0 증분 거부 | `test_increment.py::test_incremental_rejected_when_no_succeeded_onboarding_history` |
| 32 | 소화 시점 가드 | `test_fencing.py::test_healed_incremental_job_digests_no_command_and_leaves_it_unfulfilled` · `::test_canceled_incremental_job_digests_no_command_and_leaves_it_unfulfilled` · `::test_job_death_during_failed_digest_stops_dispatching_remaining_commands` · `::test_job_death_during_digest_withholds_fulfilled_marking` |
| 35 | 스케줄 재검증 잡(신규 회차 0·명령 0) | `test_run_modes.py::test_schedule_only_incremental_job_still_runs_the_revalidation_mode` · `::test_run_mode_executes_after_command_digestion` · `::test_canceled_job_skips_the_run_mode` · `::test_failing_run_mode_is_nonblocking_and_leaves_a_marker` |

보조(번호 케이스 외): `test_hashing.py`(content-addressed 결정성 — 9·10·11 전제),
`test_config.py::test_load_active_profile_*`·`test_build_snapshot_*`(config 로더 단위).

---

# FDH-90 (extract) 케이스 ↔ 테스트 매핑 (spec §4 EV-1~16)

하-층(규칙) 결정적 검증 전부 픽스처 기반 테스트로 통과(실 LLM 0). EV-2·EV-14의 사람층은 제외
(규칙분만 테스트 — 상층 확인은 evalset `layer: human` + `human_check`). Eval 등재는
`evalset/cases/fdh-90/fdh-90-ev-*.yaml`(FDH-96 §3 스키마·러너 소비).

| EV | 규칙분 하-층 테스트 | evalset 등재 |
|---|---|---|
| EV-1 라인 인용 실재 | `test_extract_grounding.py::test_validate_grounding_keeps_delta_with_real_citation` · `::test_citation_supported_matches_across_nfc_nfd_korean` · `::…_japanese`(C-5 NFC 회귀) | `fdh-90-ev-1.yaml` |
| EV-2 근거 없는 생성 탐지(규칙분) | `test_extract_grounding.py::test_validate_grounding_isolates_ungrounded_delta` · `::test_citation_supported_false_when_quote_absent_from_line` | `fdh-90-ev-2.yaml` (하+상) |
| EV-3 reasoning 최상단·스키마·닫힌 어휘 | `test_extract_schema.py::test_parse_extraction_accepts_reasoning_first_valid_payload` · `::test_parse_extraction_rejects_when_deltas_precede_reasoning` · `::test_parse_extraction_rejects_schema_violations` · `::test_parse_extraction_rejects_payload_of_another_block` · `::test_delta_output_schema_payload_slot_is_block_scoped_not_free_object` · `test_block_payload_schema.py::test_payload_schema_matches_the_golden_vocabulary` · `::test_payload_schema_omits_code_owned_fields` · `test_gemini_client.py::test_block_payload_slot_keeps_its_shape_through_the_narrowing` | `fdh-90-ev-3.yaml` |
| EV-4 (회차×블록)당 1콜 | `test_extract_call.py::test_generate_grounded_uses_single_call_when_first_succeeds` | `fdh-90-ev-4.yaml` |
| EV-5 재추출 분열 0 | `test_registry_minting.py::test_mint_fold_key_same_name_yields_same_key_across_extractions` · `test_extract_pure.py::test_extract_block_same_battle_yields_same_fold_key_across_reextraction` | `fdh-90-ev-5.yaml` |
| EV-6 레지스트리 경유 민팅 | `test_registry_minting.py::test_mint_fold_key_reuses_when_present_in_snapshot` | `fdh-90-ev-6.yaml` |
| EV-7 작품 네임스페이스 | `test_registry_minting.py::test_mint_fold_key_includes_anime_namespace_no_cross_contamination` | `fdh-90-ev-7.yaml` |
| EV-8 격리 ID | `test_registry_minting.py::test_mint_fold_key_isolation_id_when_not_confident` · `::test_mint_fold_key_not_confident_does_not_force_reuse_of_existing_key` | `fdh-90-ev-8.yaml` |
| EV-9 추출 순서 불변식 | `test_extract_node.py::test_plan_orders_character_graph_before_ability_and_battle` | `fdh-90-ev-9.yaml` |
| EV-10 버전 append + 활성 포인터 | `test_delta_versioning.py::test_append_version_switches_active_pointer_to_new_version` · `::test_append_version_preserves_past_versions_immutably` | `fdh-90-ev-10.yaml` |
| EV-11 레인 스코프·상속 | `test_registry_snapshot.py::test_lane_scoped_*` · `test_extract_pure.py::test_extract_block_filler_episode_scopes_snapshot_to_arc` | `fdh-90-ev-11.yaml` |
| EV-12 보수 병합(단일 후보) | `test_reconcile.py::test_reconcile_merges_isolated_into_single_confident_candidate` · `::test_reconcile_does_not_merge_when_multiple_candidates` · `::test_reconcile_surfaces_floating_reference_when_no_candidate` | `fdh-90-ev-12.yaml` |
| EV-13 정리→하향 순서 | `test_reconcile.py::test_reconcile_cleanup_precedes_reveal_down` · `::test_reconcile_reveal_down_is_lower_only` | `fdh-90-ev-13.yaml` |
| EV-14 가면↔본명 하향 제외(규칙분) | `test_reconcile.py::test_reconcile_excludes_real_name_from_reveal_down` · `test_reconcile_node.py::test_reconcile_node_merge_preserves_real_name_reveal_flags_and_link`(C-1 병합 회귀) · `::test_reconcile_node_merge_dedups_nfc_nfd_variant_and_preserves_real_name_meta` · `::test_reconcile_node_merge_dedups_casefold_variant_display_name`(정규화 변이 dedup 갭 회귀) · `test_registry_identity.py::test_an_isolated_duplicate_never_pulls_a_real_name_reveal_earlier`(병합 무리 같은 이름의 회차 판정) | `fdh-90-ev-14.yaml` (하+상) |
| EV-15 성씨 오하향 차단 | `test_reconcile.py::test_reconcile_surname_token_does_not_downgrade_same_surname_family` · `::test_reconcile_given_name_component_unique_match_does_not_downgrade`(성분 토큰 회귀) · `::test_reconcile_full_name_token_downgrades_unique_match` · `::test_reconcile_ambiguous_full_name_homonym_does_not_downgrade` | `fdh-90-ev-15.yaml` |
| EV-16 파싱/검증 실패 격리+마커 | `test_extract_call.py::test_generate_grounded_raises_after_retries_exhausted_on_call_error` · `test_extract_node.py::test_run_isolates_and_emits_marker_when_extraction_fails` | `fdh-90-ev-16.yaml` |

보조(EV 외): `test_block_payload_schema.py`(계약 유도 어휘 골든·엔티티 참조 주입) · `test_extract_call.py`(재호출·barren 경로) · `test_extract_pure.py`(순수 진입점 조립·격리 승격) · `test_repair_loop.py`(수리 루프 K=2 정지 사유 5종 — FDH-95 계약, 통합 시 치환) · `test_extract_node.py`(영속·quality_review·모델 주입) · `test_reconcile_node.py`(독립 노드·반영·차단형 verdict) · `test_regression_poc.py`(PoC 전투 카드 분열 회귀).

### 파생 구조 계약(EV-17~20 — 케이스 파일 신설분)

| 케이스 | 테스트 | 등재 |
|---|---|---|
| EV-17 주제 키 분열 0 | `test_registry_minting.py::test_mint_topic_key_same_topic_yields_same_key_across_blocks_and_extractions` · `::test_mint_topic_key_ignores_the_llm_entity_kind_axis` · `::test_mint_topic_key_reports_reuse_when_the_snapshot_already_has_it` | `fdh-90-ev-17.yaml` |
| EV-18 블록→종류 매핑 검증 | `test_extract_schema.py::test_parse_extraction_rejects_entity_kind_outside_the_block_mapping` · `::test_parse_extraction_accepts_the_mapped_entity_kind` | `fdh-90-ev-18.yaml` |
| EV-19 본문 해시 민팅 | `test_delta_body_hash.py::test_reextraction_of_the_same_body_mints_the_same_hash` · `::test_reextraction_with_a_changed_body_mints_a_new_hash` · `::test_body_hash_ignores_citations_provenance_and_reasoning` · `::test_every_appended_version_carries_a_body_hash` · `contract/test_pg_pipeline_stores.py::test_delta_version_row_persists_the_body_hash_it_was_minted_with`(실 스키마 왕복) | `fdh-90-ev-19.yaml` |
| EV-20 검토 기록 2단 식별 | `test_harness_wiring.py::test_extract_layer_verdict_is_persisted_against_the_delta_chain_and_content` · `::test_reextraction_with_identical_facts_reuses_the_same_row` · `::test_reextraction_with_changed_payload_gets_its_own_row` · `::test_verdict_without_a_persisted_delta_version_is_skipped_instead_of_synthesized` | `fdh-90-ev-20.yaml` |

파생 키(본문 해시 성분)의 소비처 정합·정리 경로는 EV 외 보조다: `test_delta_body_hash.py`(같은 본문
재추출 = 같은 파생 키 · 본문 변경 = 새 키 · 세 소비처 키 동일) · `test_score_judge.py`(옛 채점 행
정리·분모 정정·공집합 계획 무삭제) · `test_enrich.py`(기계 판정 후보만 정리·사람 큐/승격분 보존).
---

## FDH-92 process 슬라이스 (spec §4, EV-1~16)

등재 = `evalset/cases/fdh-92/fdh-92-ev-n.yaml`(FDH-96 §3 스키마). 규칙 검증분 = 아래 픽스처 테스트
(실 LLM·실 임베딩 0). 평가층 하(규칙) 12건 + EV-1·4·12·16 규칙 검증분. 등재 정합 = `tests/evalset/test_fdh92_cases.py`.

| EV | 평가층 | 규칙 검증 테스트 |
|---|---|---|
| EV-1 | 하+상 | `test_glossary.py::test_match_person_rejects_judge_pick_failing_reverse_romanization` + `test_romanize.py::test_is_phonetic_derivative_rejects_mask_resolved_to_real_name` |
| EV-2 | 하 | `test_glossary.py::test_match_person_keeps_null_when_transliteration_contaminated` · `test_romanize.py::test_is_phonetic_derivative_rejects_mask_resolved_to_real_name` |
| EV-3 | 하 | `test_glossary.py::test_match_person_exact_original_key_first_no_fuzzy` |
| EV-4 | 하+중 | `test_glossary.py::test_match_person_llm_judge_passes_reverse_romanization` |
| EV-5 | 하 | `test_glossary.py::test_match_term_semantic_ability_skips_reverse_romanization_low_confidence` · `::test_sweep_terms_flags_unregistered_high_frequency_only` |
| EV-6 | 하 | `test_glossary.py::test_build_person_entries_unique_and_exposure_counted` · `::test_localize_injection_map_excludes_null_display_ko` |
| EV-7 | 하 | `test_glossary.py::test_review_queue_sorts_llm_generated_by_exposure_desc` |
| EV-8 | 하 | `test_embedding.py::test_as_of_n_gate_blocks_future_chunks_at_boundary` |
| EV-9 | 하 | `test_embedding.py::test_build_embeddings_flags_coverage_gap_without_silent_fallback` · `test_node.py::test_node_embed_coverage_gap_isolates_and_alerts` |
| EV-10 | 하 | `test_embedding.py::test_plan_chunks_splits_only_over_cap_keeping_tail_searchable` |
| EV-11 | 하 | `test_summary.py::test_roll_season_appends_this_episode_delta_to_prior_version` · `::test_roll_season_filler_carries_prior_canon_version` |
| EV-12 | 하+상 | `test_summary.py::test_roll_season_discards_on_future_name_leak` |
| EV-13 | 하 | `test_summary.py::test_is_stale_detects_superseded_source_delta` |
| EV-14 | 하 | `test_name_policy.py::test_build_policy_roster_name_without_subtitle_is_sentinel` |
| EV-15 | 하 | `test_ko_wikipedia_adapter.py::test_fetch_roster_unresolved_when_no_roster` · `test_glossary.py::test_match_person_keeps_transliteration_when_no_roster` |
| EV-16 | 하+상 | `test_summary.py::test_build_recap_applies_name_union_gate` · `test_node.py::test_node_summary_leak_isolates` |

작업 6(종료 조건·격리·재실행·관측): `test_node.py`(verdict 4종·격리·증분 재진입·per-season·recap 완결창·마커) · `test_config.py`(process 운영 파라미터 주입) · `test_prompts.py`(P12 버전=콘텐츠 해시·가드).

**적대적 검토(5라운드) 확정 결함 수정 ↔ 회귀 테스트:**

| 결함(안전 등급) | 회귀 테스트 |
|---|---|
| C-1 요약 게이트 언마스킹 — 로스터 일시 실패 시 fresh 정책 축소 → 저장분에만 있는 행을 게이트에 실어 방어 | `test_node::summary_gate_preserves_masking_on_transient_roster_failure`·`name_policy_transient_roster_failure_does_not_unmask` |
| 요약 게이트 과차단 — 재처리로 이번 계산만 늦어진 자막 근거 행이 기존 요약을 다시 걸던 것 → 뷰와 같은 실효 행(합친 값 + 저장분에만 있는 행)으로 게이트·입력 해시 | `test_name_policy::effective_policy_rows_*` · `test_node::rescan_later_subtitle_reveal_does_not_regate_an_existing_summary`·`summary_gate_keeps_masking_a_stored_only_policy_row`·`summary_gate_masks_a_genuinely_new_later_reveal`·`summary_gate_follows_a_registry_reveal_moved_later`·`summary_input_hash_keeps_the_legacy_value_when_fresh_matches_stored`·`summary_accepts_a_legacy_union_marker_while_the_monotone_hold_differs` |
| C-1 recap→RAG 다표면 누출 — 로스터 KO display + 로마자 병기 마스킹 | `test_gate_name_exposure::catches_romaji_of_ko_roster_name` · `test_name_policy::roster_row_carries_romaji_surfaces` · `test_node::recap_masks_romaji_of_ko_roster_name_end_to_end`(프로덕션 동형) |
| C-1 stale 요약/임베딩 서빙 — 폐기·정책변경 후 구 행 권위적 제거 | `test_node::discarded_recap_removes_stale_row_and_embedding`·`summary_regates_on_roster_surface_expansion`·`summary_regates_on_policy_change_without_delta_change` |
| C-1 발음기호 under-block — NFKD 접힘(매크론)·구분자 유연 | `test_gate_name_exposure::folds_diacritics_and_separators`·`latin_surface_word_boundary_no_false_positive`·`catches_possessive_and_plural_but_not_prefix` |
| C-1 검출≠치환 발산 — 분리자·zero-width 변형(정본 단일 매처 통일, 마커 #7·#2) | `test_name_matching::cjk_separator_variant_detect_equals_mask`·`unicode_dash_separator_variant`·`strips_zero_width_bypass`·`detection_is_superset_of_masking_across_separator_variants`(A-1b — 동치→⊇ 개정) · `test_gate_name_exposure::cjk_separator_variant_matches_masking` |
| 신규 과차단(게시 텍스트 훼손) — 치환 축 분리자 반경 제한: 문단 교차·긴 공백 런·마크 낀 경계 무교차(A-1b 결함1) | `test_name_matching::mask_text_does_not_cross_single_space_between_cjk_cores`·`does_not_cross_line_break_or_paragraph_boundary`·`does_not_swallow_unbounded_separator_run`·`does_not_cross_sentence_boundary_period_and_space`·`latin_tokens_do_not_join_across_period_or_apostrophe`·`latin_tokens_do_not_join_beyond_short_whitespace_run`·`replaced_span_stays_within_whitespace_radius`(구조 불변식) |
| C-1 payload under-block — 라틴 토큰 경계 개행·연속공백 치환 손실(gate 경로는 mask_text 단독 통제라 백스톱 없음, A-1c 결함1) | `test_name_matching::mask_text_masks_latin_tokens_across_short_whitespace_run`(기준 커버리지 복원)·`does_not_accumulate_line_breaks_across_multiple_token_joins`(span 전체 공백류 예산 — 조인별 상한이 못 막는 다중 줄 삼킴) |
| C-1 payload under-block — 예산 탈락 매치의 스캔 위치 소비로 **적법 등장이 스킵**(A-1d 결함1 · A-1c 회귀. 라틴 3+토큰 표면 且 첫 토큰 반복) | `test_name_matching::mask_text_masks_legal_occurrence_inside_budget_rejected_span`(재현 3종 — 표면 원형 잔존 0)·`mask_text_budget_rescan_keeps_forbidden_and_restored_boundaries`(소비 취소가 금지·복원 목록 무영향) |
| 검출 ⊇ 치환 발산 지점 고정 — 좁힌 축을 검출이 받되 그 fail-safe는 **요약 경로에만** 존재(A-1b·A-1c) | `test_name_matching::detection_still_catches_what_masking_declines`(발산 지점 정본 목록)·`mask_text_masks_cjk_surface_that_declares_its_own_space_boundary` |
| 가용성 — 표면 512개(`re._MAXCACHE`) 초과 시 정규식 재컴파일 스래싱 절벽(A-1b 결함2) | `test_name_matching::surface_pattern_does_not_recompile_beyond_regex_cache_limit`(재컴파일 0·캐시 상한) |
| C-1 통일 방향 회귀 — 마침표·아포스트로피 검출 축이 치환 쪽으로 내려앉는 under-block(적대 검토 confirmed) | `test_name_matching::period_and_apostrophe_separator_variant` · `test_gate_name_exposure::cjk_separator_variant_matches_masking`(마침표·아포스트로피 prose_leaks 분) |
| C-1 payload under-block — 영어 병렬 구문 공유 머리어(「the Armored and Colossal Titans」)는 정확 표면이 연속으로 없어 양축을 비껴감(프로드 진격의 거인 실측: 번역 뷰 누출 12콜 중 11콜) | `test_name_matching::mask_text_masks_the_lead_of_a_coordinated_name_sharing_its_head`·`coordinated_head_sharing_needs_the_lead_to_touch_the_conjunction`·`detection_still_catches_what_masking_declines`(간격 개행 발산 항목) · `test_gates::a_coordinated_name_is_masked_before_translation_and_grounds_the_korean_notation` |
| C-1 번역 뷰 누출 — 글로서리 용어 행(같은 원어 표면·다른 키)의 한국어 표기가 마스킹 우주 밖 + 번역기 주입 맵이 [???] 복원 재료(실측 1콜) → 표면 연결·주입 필터 | `test_gates::a_term_row_sharing_a_masked_english_surface_is_masked_by_its_korean_notation`·`a_term_row_linked_by_surface_is_released_when_the_name_is_revealed`·`a_display_name_of_a_surface_linked_entity_is_masked_too`·`gate2_masks_the_term_notation_a_translator_restored_from_the_mask_token`·`injectable_glossary_drops_rows_of_names_masked_at_this_boundary`·`a_short_korean_notation_linked_through_a_roster_row_stays_off_the_prose_axis`·`a_short_korean_notation_linked_through_a_registry_row_keeps_the_prose_axis`(표면 연결은 정책 행 출처 상속 — 짧은 표면 필터 우회 차단) · `test_harness_wiring::the_translator_is_not_told_the_notation_of_a_name_the_lane_masks` |
| P9 격리율 백스톱 — 폐기 영속·권위적 교체·verdict 집계·스테일 정리 | `test_node::verdict_aggregates_persisted_summary_discards`·`summary_isolations_pruned_on_input_change`·`verdict_excludes_block_summary_staleness` |
| exists() 견고성 — name_policy upsert+⊆(과차단 fail-safe)·summary 입력해시(정책·프롬프트·config) | `test_node::exists_name_policy_subset_absorbs_orphan_over_block`·`exists_summary_false_on_non_superseding_past_delta`·`summary_exists_stable_after_mid_boundary_leak`·`summary_input_hash_includes_prompt_version`·`summary_input_hash_includes_recap_config` |
| EN-base 요약(D-26)·비인물 경로·per-season·recap 완결창 | `test_prompts` · `test_node::produces_non_person_glossary_entries`·`rolls_season_summary_per_season`·`recap_only_for_complete_windows` |

---

# FDH-93 materialize — Eval 케이스 ↔ 테스트 매핑 (SPEC §4, EV-1~16·18)

케이스 데이터 = `evalset/cases/fdh-93/fdh-93-ev-n.yaml`(FDH-96 §3 스키마). 평가층 하(규칙) 14행
(EV-1·2·4~13·15·16) + EV-3(하+상)·EV-14(중)의 규칙 검증분이 아래 픽스처 테스트로 통과한다(실 LLM·
임베딩 0). 등재 검증 = `test_eval_cases_fdh93.py`.

| EV | 케이스 | 평가층 | 규칙 검증 테스트 |
|---|---|---|---|
| 1 | fold ≤N(미래 delta 제외) | 하 | `test_fold.py::test_fold_excludes_future_delta_beyond_boundary_n` |
| 2 | gate① 번역 전 차단 | 하 | `test_gates.py::test_gate1_masks_future_name_before_translation` |
| 3 | resolve 가면↔본명·미래 이미지 미노출 | 하+상 | `test_resolve.py::test_resolve_future_real_name_not_exposed_before_reveal` (+ `test_resolve_image_absent_when_reveal_above_boundary`) |
| 4 | gate② 마스킹 폴백 | 하 | `test_gates.py::test_gate2_masking_fallback_when_gate1_applied_surface_survives_translation` (+ `::test_gate2_no_masking_fallback_when_ko_surface_is_first_masked_at_gate2`) |
| 4b | gate② 표면 목록의 원문 근거 좁히기(보통명사 오폭 차단·보호 유지·묶음 없으면 무좁힘) | 하 | `test_gates.py::test_gate2_leaves_alone_a_name_the_source_never_mentioned`·`::test_gate2_still_masks_a_name_the_source_actually_carries`·`::test_a_surface_list_with_no_name_grouping_is_not_narrowed` |
| 5 | gate② 표기 일관성 | 하 | `test_gates.py::test_gate2_replaces_variant_with_registered_glossary_spelling` |
| 6 | 입력 해시 변경 뷰만 재물질화 | 하 | `test_input_hash.py::test_discriminate_regenerates_only_changed_views` |
| 7 | 렌더 영향 입력 변경 재물질화(스테일 0) | 하 | `test_input_hash.py::test_input_hash_changes_when_the_compaction_card_body_moves_with_delta_unchanged` (+ `test_input_hash_changes_when_any_component_changes`) |
| 8 | fold 2레인·오버레이 드롭 | 하 | `test_fold.py::test_fold_filler_delta_never_contaminates_canon_base` (+ `test_fold_filler_overlay_*`) |
| 9 | 관련도 공용 모듈 동일 호출 재현 | 하 | `test_relevance.py::test_relevance_shared_module_reproduces_same_selection` |
| 10 | 번역 실패 draft·폴백 미게시 | 하 | `test_materialize_node.py::test_node_translation_failure_keeps_draft_no_fallback_publish` |
| 11 | payload 스키마 준수·P8 진단 부재 | 하 | `test_projection.py::test_project_strips_p8_diagnostic_fields` (+ `test_project_*_validates`) · `test_payload_view_roundtrip.py::test_derived_payload_materializes_into_a_valid_view`(10블록 전수) · `::test_view_carries_no_internal_entity_reference` |
| 12 | 400KB 격리 | 하 | `test_materialize_node.py::test_node_oversize_payload_isolated_with_signal` |
| 13 | 위험 신호 6종 스탬프 | 하 | `test_signals.py::test_signal_*` (6종) |
| 14 | 규칙 미탐 의미 암시 — semantic 비차단 자문 | 중 | `test_semantic.py::test_semantic_flags_leak_suspicion_non_blocking` |
| 15 | semantic 배치(신호 전수 + clean 샘플) | 하 | `test_semantic.py::test_semantic_batch_samples_clean_views_not_all` |
| 16 | 채점-미완 격리 delta fold 제외·해제 복귀 | 하 | `test_fold.py::test_fold_excludes_score_quarantined_delta_from_canon_base` (+ `test_fold_quarantine_release_*`) |
| 18 | verdict 격리율 분모 = 계획 뷰 수 | 하 | `test_materialize_node.py::test_node_verdict_reports_full_isolation_ratio_when_every_view_is_isolated` · `::test_node_verdict_reports_zero_isolation_ratio_with_planned_denominator_when_clean` · `::test_node_verdict_counts_planned_view_without_row_as_isolated` · `test_pipeline_assembly.py::test_rematerialize_units_are_counted_in_verdict_isolation_denominator`(재물질화 단위·실행 후 분모 유지) |

보조: `test_localize.py`(문자열 캐시·글로서리 주입·번역 실패) · `test_harness_loop.py`(뷰층 정지
어휘 3종·K_view·needs-human) · `test_materialize_config.py`(잡 설정 주입·결손 거부) ·
`test_materialize_node.py`(E2E 조립·오버레이·signal_harness·멱등 입력 해시) ·
`test_payload_view_roundtrip.py`(항등 조립·항목 축 스탬프·시즌 카드 요약 소비·빈 fold 빈 카드).

## FDH-93 오케스트레이터 검토 확정 결함 6건 ↔ 회귀 테스트 (2차)

| 결함 | 축 | 회귀 테스트 |
|---|---|---|
| A projection_context 렌더 값 해시 누락 | FM-7 | `test_materialize_node::input_hash_changes_when_projection_context_corrected` (+ input_hash 완전성 17성분) |
| B 다표면 축소·resolve KO 표시명 미마스킹 | C-1 | `test_gates::masks_ko_display_when_union_overblocks_entity_production_shape`·`::masks_all_multi_surfaces` + `test_materialize_node::resolved_name_masked_when_union_more_conservative`(프로덕션 동형) |
| C 정규화 없는 exact 매칭 | C-1 | `test_name_matching.py`(NFKD·NFC/NFD·매크론·단어경계·CJK) + `test_gates::masks_macron_variant_nfkd_folding`·`::masks_nfc_nfd_variant` |
| D gate 통과 기록 fail-open | fail-open | `test_migration_ddl::gate_passed_columns_are_fail_closed` |
| E 정책 강화 재물질화 경로 | 스펙 판정 | (판정: materialize 결함 아님 — 후보 산정 = FDH-88 명령 소화 [범위 밖]; 백스톱 `test_materialize_node::input_hash_changes_when_name_policy_hardened`) |
| F 오버레이 실패 조용한 드롭 | P9 | `test_materialize_node::overlay_failure_isolated_not_silently_dropped` |

추가 보조: `test_name_matching.py`(마스킹 매처 — 정본 `gates.name_exposure` 위임, #7 단일화 완료) ·
`test_migration_ddl.py`(정본 DDL fail-closed·4튜플·6신호·검역 확인 컬럼).

## payload 정렬·관련도 산식(SD-36·SD-37) ↔ 회귀 테스트

| 결함 | 축 | 회귀 테스트 |
|---|---|---|
| payload 배열 순서 미정의 — 유사도 랭킹이 그대로 게시(3화 먼저·1화 뒤) | SD-36 | `test_materialize_node::payload_items_are_ordered_by_ascending_episode` · `::payload_order_ignores_relevance_similarity_ranking` · `::payload_order_is_stable_across_delta_read_order` |
| 순서 규칙 이중 구현 — 프로젝션이 재정렬하면 노드 회귀가 가려진다 | SD-36 | `test_projection::project_preserves_incoming_item_order_verbatim` |
| 앵커 = 최신 회차 delta_id 사전순 최대 1건(임의 축·비단조 요동) | SD-37 ① | `test_relevance::anchor_is_the_boundary_episode_delta_set` · `::anchor_falls_back_to_latest_episode_set_when_boundary_has_no_delta` · `::falls_back_to_recency_when_anchor_episode_has_no_embedding` |
| 최근 창 부재 — 유사도만으로 「최근 타임라인」이 결정 | SD-37 ② | `test_relevance::pins_recent_window_over_higher_similarity` · `::recent_window_beyond_k_truncates_by_recency` · `::fills_remaining_slots_by_similarity_after_the_window` |
| 임베딩 보유 경로 미커버 — 부재 경로(순수 최근성)만 봐 산식 회귀가 초록 통과 | SD-37 | 위 임베딩 케이스 전량 + `test_relevance::selection_is_independent_of_candidate_input_order` |

---

## FDH-91 subtitle 슬라이스 (SPEC-FDH-9-subtitle §4 · EV-1~21·23)

EV 케이스 정본은 `evalset/cases/fdh-91/fdh-91-ev-n.yaml`(FDH-96 §3 스키마, `verified_by` 필드가
규칙층 검증 테스트를 가리킨다). 아래는 EV↔테스트 요약(하=규칙·중=judge·상=사람·메타=라벨셋).

| EV | 규칙(하) 테스트 |
|---|---|
| 1 (하+상) | `test_score_judge.py::test_score_forward_bleed_with_valid_future_evidence_flags_and_no_quality_marker` · `::test_score_union_includes_future_facts_for_forward_bleed_evidence` |
| 2 (상) | `test_score_judge.py::test_score_screen_only_delta_not_flagged_forward_bleed` |
| 3 | `test_score_judge.py::test_score_out_of_range_evidence_number_retains_flag_and_marks_quality` |
| 4 (중+상) | `test_subtitle_derive.py::test_derive_underfloor_downgrades_after_k_retries_with_markers` |
| 5 | `test_subtitle_derive.py::test_derive_underfloor_downgrades_after_k_retries_with_markers` |
| 6 | `test_enrich.py::test_enrich_fabricated_fact_ref_auto_rejects_without_human_queue` |
| 7 | `test_enrich.py::test_enrich_all_five_conditions_pass_auto_promotes` |
| 8 | `test_enrich.py::test_enrich_new_entity_needed_goes_to_human_queue_non_blocking` |
| 9 | `test_enrich.py::test_enrich_automation_lock_promotes_zero_all_to_human_queue` |
| 10 | `test_subtitle_derive.py::test_derive_original_subtitle_text_not_persisted` |
| 11 | `test_subtitle_derive.py::test_derive_no_subtitle_falls_back_without_isolation` |
| 12 | `test_mapping_validate.py::test_multiple_files_same_ordinal_do_not_block_multitrack` |
| 13 | `test_enrich.py::test_enrich_promote_command_appends_manual_delta_with_reveal_k` |
| 14 | `test_score_judge.py::test_score_incomplete_after_k_retries_isolates_and_marks_fold_exclusion` |
| 15 | `test_subtitle_derive.py::test_derive_idempotent_skip_when_already_derived` · `test_enrich.py::test_enrich_idempotent_recompute_does_not_duplicate_candidate` |
| 16 | E2E `test_subtitle_integration.py::test_a_block_correct_resubmit_derive_uses_confirmed_subtitle_via_axis` · `test_mapping_validate.py::test_mapping_validate_blocks_when_generation_file_number_unconfirmable` |
| 17 | `test_subtitle_derive.py::test_derive_grounded_facts_persist_with_code_stamped_ordinal` |
| 18 (하+상) | `test_subtitle_derive.py::test_derive_ungrounded_fact_is_isolated_keeping_grounded_ones` |
| 19 | `test_subtitle_derive.py::test_derive_total_failure_isolates_after_k_retries` |
| 20 | `test_subtitle_derive.py::test_derive_downgrade_rate_denominator_excludes_buffer` |
| 21 | `test_subtitle_derive.py::test_derive_buffer_absent_frontier_plans_no_buffer_units` · `::test_derive_buffer_success_supplies_future_evidence` · `test_score_judge.py::test_score_buffer_fetch_failure_marks_boundary_delta_evidence_reduced` |
| 23 | `test_enrich.py::test_enrich_append_failure_demotes_candidate_to_human_queue_without_losing_it` |

메타-Eval 검역 축 라벨셋: `evalset/meta/quarantine/*.yaml`(24건) — `test_evalset_cases_fdh91.py`가 등재·균형 검증.

### 적대적 리뷰 확정 결함 회귀 테스트 (2라운드)

| 결함 | 테스트 |
|---|---|
| 1R HIGH enrich stale-payload 재채점 | `test_enrich.py::test_enrich_harness_repair_rescores_rewritten_payload_not_stale` |
| 1R HIGH 시즌 파일 조용한 통과(FM-6) | `test_mapping_validate.py::test_season_relative_generation_file_blocks_not_silent_pass` |
| 1R HIGH 다중 트랙 과차단 | `test_mapping_validate.py::test_multiple_files_same_ordinal_do_not_block_multitrack` |
| 1R MED 소스 sentinel 미해소 | `test_mapping_validate.py::test_source_error_sentinel_cleared_on_recovery` |
| 1R MED 빈-claim 그라운딩 누출(C-5) | `test_citations.py::test_verify_citations_empty_quote_is_not_grounded_fail_safe` |
| 2R A 확정 매핑 자막 fetch(E2E) | `test_subtitle_integration.py::test_a_block_correct_resubmit_derive_uses_confirmed_subtitle_via_axis` |
| 2R B promote 멱등·rejected 가드 | `test_enrich.py::test_enrich_promote_redigest_is_idempotent_no_duplicate_delta` · `::test_enrich_promote_rejected_candidate_is_noop_grounding_guard` |
| 2R C union 미래 증거 공급 | `test_score_judge.py::test_score_union_includes_future_facts_for_forward_bleed_evidence` |
| 2R D 강등 부분 사실 비활성 | `test_subtitle_derive.py::test_derive_downgrade_deactivates_partial_facts_like_subtitle_absent` |
| 2R E 불연속 방영 말단 마커 | `test_score_judge.py::test_score_buffer_reduced_marks_last_actual_delta_on_discontinuous_airing` |

---

## 케이스 ↔ 테스트 매핑 (FDH-95 harness spec §4, EV-1~22)

§4 Eval 케이스 22행 전부 `evalset/cases/fdh-95/`에 등재(러너 소비 = FDH-96)하고, 규칙(하) 21건은
픽스처 기반 결정적 테스트로, EV-10(심판·중)은 합성 라벨 골든셋 대조 테스트로 검증한다(실 LLM 0).

| EV | 케이스 | 테스트 |
|---|---|---|
| 1 | 범위 밖 criterion 드롭(기권) | `test_harness_abstention.py::test_drop_out_of_scope_removes_finding_outside_whitelist`·`::test_score_drops_out_of_scope_judge_finding_before_returning` |
| 2 | 소스-부재 필터 | `test_harness_abstention.py::test_drop_source_absent_*`·`::test_score_source_absence_filter_blocks_fact_absent_from_source` |
| 3 | DB 접근 0(4계약 ①) | `test_harness_scoring.py::test_scorer_constructor_takes_no_store_dependency`·`::test_scoring_module_has_zero_static_db_dependency`·`::test_reference_loop_persists_only_after_termination_not_during` |
| 4 | 생성기 불변(4계약 ②) | `test_harness_fast_loop.py::test_reference_loop_keeps_generator_config_fixed_across_rounds`·`::test_scorer_uses_same_model_and_system_prompt_across_loop` |
| 5 | 자기 회차 밖 reveal 차단(4계약 ③·C-1) | `test_harness_safety.py::test_evaluate_safety_flags_reveal_outside_self_episode`·`::test_score_sets_unsafe_when_regenerated_delta_leaves_self_episode` |
| 6 | 정지 사유 5경로 영속·자동 발행 0 | `test_harness_fast_loop.py::test_reference_loop_persists_each_stop_reason_without_auto_publish[*]` |
| 7 | 안전 판정 union 정합(C-1) | `test_harness_safety.py::test_evaluate_safety_follows_union_*`·`::test_evaluate_safety_verdict_tracks_union_change_not_local_list` · `test_gates_union_consistency.py`(3자 정합 — gates 정본 SafetyUnion 충족·실 union reveal/forward-vocab 소비·materialize 마스킹 표면 일치, #9) |
| 8 | 파싱 실패 K+1 → needs-human | `test_harness_scoring.py::test_score_total_parse_failure_marks_parse_failed_after_k_retries`·`::test_score_parse_failure_invokes_llm_exactly_k_plus_one_times`·`::test_score_partial_parse_skips_malformed_finding_keeps_valid` |
| 9 | 근거 부재 finding 드롭(QC-3) | `test_harness_abstention.py::test_drop_evidence_absent_drops_only_findings_without_valid_citation`·`::test_apply_abstention_chains_three_filters` |
| 10 | 뷰층 충실성 골든 대조(중·QC-5) | `test_harness_view.py::test_view_judge_flags_unsourced_summary_and_agrees_with_golden_fail_label`·`::test_view_judge_faithful_summary_agrees_with_golden_pass_label` |
| 11 | needs-human 큐 통합(카드·후보·뷰) | `test_harness_signal.py::*` |
| 12 | 워밍업 모드 라우팅(QC-5) | `test_harness_warmup.py::*` |
| 13 | 루브릭 해시 변경 → 무효화·재채점 | `test_harness_slow_loop.py::test_fewshot_edit_changes_rubric_hash_and_triggers_holdout_rescore`·`::test_rubric_change_invalidates_old_scorings` |
| 14 | 홀드아웃 일치율 하락 → 롤백(QC-5) | `test_harness_slow_loop.py::test_regression_gate_signals_rollback_on_agreement_drop` |
| 15 | train/holdout 오염 차단 | `test_harness_golden.py::test_inspect_split_detects_train_case_reused_in_holdout`·`::test_inspect_split_clean_when_no_overlap`·`::test_holdout_cases_excludes_train_examples` · **`test_goldenset_loader.py::test_the_rescore_entry_checks_contamination_before_calling_the_judge`(실행 진입점이 LLM 호출 전에 차단)** |
| 15-a | 골든셋 파일 → 심판 호출 배선(저장 포맷·모드 디스패치·좌표 컨텍스트·홀드아웃 재채점) | `test_goldenset_loader.py::*`(16건 — 로더 거부 갈래 5·모드 대응·컨텍스트 파싱·재채점 집계·메타-Eval 축 합류) |
| 16 | 전 블록 러너(하드코딩 0) | `test_harness_runner.py::*` |
| 17 | 골든셋 수확 매핑(QC-5) | `test_harness_t_ops.py::test_harvest_label_maps_human_outcome_deterministically` |
| 18 | 블록별 pass율 드리프트 경보 | `test_harness_slow_loop.py::test_detect_drift_flags_block_with_sudden_pass_rate_change`·`::test_detect_drift_silent_within_threshold` |
| 19 | 홀드아웃 정밀도/재현율·불량 놓침(QC-5) | `test_harness_golden.py::test_meta_eval_detects_recall_drop_when_must_catch_missed`·`::test_meta_eval_precision_drops_on_over_flagging`·`::test_recall_parameter_preserved_requires_must_catch_in_holdout` |
| 20 | 뷰층 정지 어휘 3종·안전 2종 발급 불가 | `test_harness_view.py::test_view_loop_*`·`::test_build_record_rejects_safety_stop_reason_at_view_layer[*]`·`::test_build_record_accepts_three_view_stop_reasons[*]` |
| 21 | T 활성 라우팅·pipeline_job T 스냅샷(QC-5) | `test_harness_t_ops.py::test_active_mode_*`·`::test_t_from_config_reads_single_channel_matching_pipeline_job_snapshot` |
| 22 | 결정적 검사기 판정(QC-3) | `test_harness_checkers.py::*` |

등재 완결성: `test_evalset_cases_fdh95.py`(22행 등재·키 우주·safety_critical=EV-5·7 C-1).

### 검토 반영 회귀 테스트 (적대 검토 + 오케스트레이터 검토 확정 결함)

| 결함 | 테스트 |
|---|---|
| content_key = (대상 content-addressed × 루브릭 해시), 논리 키 분리(§3·§6 · P4 판정 소실) | `test_harness_quality_review.py::*`(공존·멱등·논리 키 무관·빈 content_id 거부) |
| version = 해시(조립 프롬프트 전문 — criterion·스키마 포함, P12) | `test_harness_slow_loop.py::test_version_changes_when_judge_output_schema_changes`·`::test_version_changes_when_judge_criteria_change` |
| PG `created_at NOT NULL` 정합(라이브 `-m pg`) | `test_harness_quality_review.py::test_postgres_recorder_persists_with_unset_created_at` |
| LLM 호출 실패도 K회 재호출 → parse_failed(fail-open 금지, SPEC §3) | `test_harness_scoring.py::test_score_llm_call_failure_retries_k_times_then_marks_parse_failed`·`::test_score_recovers_when_call_failure_then_success` |
| 심판 결정적 criterion 참칭 finding 드롭(§6.9 코드 강제) | `test_harness_scoring.py::test_score_drops_judge_finding_carrying_deterministic_criterion` |
| self_containment 해소 우주 미선언 시 스킵(FDH-91 enrich 오탐 방지) | `test_harness_checkers.py::test_self_containment_skipped_when_resolvable_universe_undeclared` |
| placeholder whole-word 매칭(고유명사 오탐 방지) | `test_harness_checkers.py::test_placeholder_does_not_flag_proper_noun_containing_token` |
| 미스탬프 reveal 안전 위반(fail-open 금지) | `test_harness_safety.py::test_evaluate_safety_flags_unstamped_reveal_card` |

## FDH-9 통합 배선 A-2 — 컴포지션 루트(`pipeline/assembly.py`)

슬라이스 케이스가 아니라 **통합 지점**의 계약이다(DAG 노드 전량 조립·크로스 슬라이스 포트 정합·러너 완주·
치환 마커 배선). 전 케이스 `tests/test_pipeline_assembly.py`, 기판 `tests/support/assembly_support.py`
(실 LLM 0·실 HTTP 0·실 DB 0).

| 배선 지점 | 테스트 |
|---|---|
| `orchestration.cli` 노드 레지스트리 seam 해소(지연 매핑·import 부작용 0) | `::test_cli_node_registry_seam_imports_without_building_nodes` |
| provider 미등록 = 명시 실패(빈 레지스트리 위장 금지 P9) | `::test_node_registry_access_without_provider_fails_loud` |
| `evalset.binding` 채점기 seam 해소(이중 채점기 가드 통과) | `::test_eval_scorers_seam_binds_pipeline_checkers_into_runner_registry` |
| DAG 노드 전량 조립·id 정합 | `::test_build_pipeline_assembles_every_dag_node` |
| 소화기 배선 유형(자막 3종 + `glossary_correct`) | `::test_build_pipeline_registers_digesters_for_wired_command_types` |
| 마커 #2 — 관련도 공용 모듈(SHARED_RELEVANCE) 주입 | `::test_process_node_receives_shared_relevance_module` |
| 마커 #3 — extract 하네스 바인딩(작품×회차 채점기·안전 검사) | `::test_extract_node_receives_armed_harness_binder` |
| 마커 #5 — 안전 축 컨텍스트 결손 = 명시 실패(조용한 미평가 해소) | `::test_safety_context_missing_axis_material_raises_instead_of_silent_skip`·`::test_armed_scorer_rejects_enrich_call_without_safety_axis_context` |
| 마커 #5 — enrich가 안전 축 재료(작품·경계 N·reveal)를 싣는다 | `::test_enrich_node_supplies_safety_axis_context_to_scorer` |
| 안전 union — 정책 행이 없는 엔티티는 레지스트리 노출 회차(이름 중 가장 늦은 회차, 미확정 이름이 있으면 미확정)로 판정, 행이 있으면(sentinel 포함) 행이 이김, 레지스트리 미주입이면 종전(미확정) · e2e: 보강 후보가 정책 행 앞에서 첫 판정 안전 정지로 멈추지 않고 심판을 받는다 | `test_pipeline_assembly.py::test_live_union_falls_back_to_the_registry_only_when_no_policy_row_exists`·`::test_mini_e2e_enrich_reads_the_registry_reveal_before_the_policy_row_exists` | — |
| 안전 정지 사유가 finding으로 실린다 — 참조 사유는 self_containment(대상 = 참조 id), forward-vocab은 closed_vocab | `test_harness_safety.py::test_unsafe_verdict_names_the_offending_reference_as_a_finding` | — |
| 보강 — 안전 사유(round0/rejected_unsafe)로 멈춘 대기 후보는 지금 union이 안전하다고 할 때만 산출물이 아니다(재판정, LLM 0 재검사) · 안전 축 없는 채점기·실제 판정 종결은 종전대로 | `test_enrich.py::test_unsafe_pending_candidate_is_replanned_only_when_the_union_now_clears_it` | — |
| 안전 사유로 멈춘 대기 후보는 저장 payload 그대로 재판정한다(구조화 재생성 0 — 어드민 결정이 본 내용 위에서 소화) · 재판정은 수리 0회이고 조건을 다 통과해도 자동 승격하지 않는다(사람 큐 유지 — 대기 중인 승격·기각 명령이 본 내용 그대로 소화) · 저장 사실 키가 지금 사실에 없으면 대기 유지 · 재판정 후보는 드리프트 경보가 아니다 · 레지스트리 회차 폴백은 이름 중 가장 늦은 회차(미확정 이름이 있으면 미확정) | `tests/test_enrich.py::test_unsafe_pending_candidate_is_replanned_only_when_the_union_now_clears_it`·`::test_rejudge_keeps_the_stored_payload_and_makes_no_structure_call`·`::test_rejudge_does_not_repair_a_failing_stored_payload`·`tests/test_pipeline_assembly.py::test_live_union_falls_back_to_the_registry_only_when_no_policy_row_exists` |
| 마커 #5 — 이름 정책 미확정 참조는 `round0_unsafe`로 자동 promote 0 | `::test_mini_e2e_enrich_candidate_blocked_by_unresolved_name_policy` |
| 마커 #8 — enriched append 멱등(dedup_key) + 활성 facts 병합(P2) | `::test_enriched_append_is_idempotent_and_merges_active_facts` |
| 마커 #8 — 레지스트리 경유 키 부재 = 명시 실패(P10, 임의 민팅 금지) | `::test_enriched_append_without_registry_reference_fails_loud` |
| 마커 #10 — 렌더 입력 교정 → 재물질화 후보 판별 → 단위 승격 | `::test_policy_change_promotes_rematerialize_candidates_into_plan` |
| 마커 #10 — 입력 해시 불변 뷰는 재생성 대상 아님(②단계 무LLM) | `::test_unchanged_render_inputs_discriminate_to_zero_candidates`·`::test_rematerialize_ledger_tracks_and_clears_triggers` |
| mini E2E — 러너 경유 전 노드 완주(잡 succeeded·전 노드 실행) | `::test_mini_e2e_runs_every_node_to_completion_through_the_runner` |
| mini E2E — 크로스 슬라이스 산출물 영속(청크·delta·자막 사실·글로서리·이름정책·임베딩·draft 뷰) | `::test_mini_e2e_persists_cross_slice_artifacts_in_dag_order` |
| mini E2E — draft 뷰가 FE view 계약 통과(격리 마커 0·gate①② 통과) | `::test_mini_e2e_view_payload_passes_fe_contract_without_isolation` |

브리지 포트 계약(mini E2E 미관통 표면 포함): `tests/test_store_bridge.py` — 줄 분해 앵커 동형·
요청 구간·레인 스탬프·자막 원천 매핑 왕복(provenance auto/manual·구분자 내성)·최대 방영 통산화 None·
Fandom 근거 줄·reveal 근거 필터.

Eval 채점기 바인딩(FDH-96 seam 실물화): `tests/test_eval_suite.py::test_eval_suite_scores_cases_bound_to_pipeline_checkers`
(바인딩분 실채점)·`::test_eval_suite_failsafes_when_pipeline_scorers_unbound`(잔여 미바인딩 fail-safe·게이트 red 유지).

### 통합 중 발견·수정한 결함 (자체 적대 검토 포함)

| 결함 | 테스트 |
|---|---|
| `NODE_REGISTRY`·`DIGESTERS`가 각자 조립 → 노드/소화기가 다른 장부·저장소(소화 트리거 유실) | `test_pipeline_assembly.py::test_node_and_digester_registries_share_one_assembly` |
| 입력 해시 변경 뷰를 `exists()`가 '존재'로 봐 러너가 스킵(재물질화 무효화·스테일 영구화 FM-7) | `test_pipeline_assembly.py::test_stale_view_is_not_treated_as_existing_output` |
| enriched delta fold 키 충돌 → fold 키별 최신 접기에서 조용한 소실 | `test_pipeline_assembly.py::test_enriched_append_colliding_with_existing_fold_key_fails_loud` |
| 카드 빌더가 참조 엔티티 키를 못 읽어 extract 안전 축이 구조적 항상 통과 | `test_scoring_bridge.py::test_extract_safety_check_flags_future_name_reference` 외 4건 |
| 글로서리 행이 lang을 무시해 EN 뷰 본문이 gate②에서 한국어로 치환 | `test_pipeline_assembly.py::test_english_view_glossary_rows_carry_no_korean_display`·`::test_glossary_correction_restages_only_localized_views` |
| 보강 payload 스냅샷을 그대로 적재 → 그 회차 이상 전 뷰 `schema_reject` 격리 | `test_pipeline_assembly.py::test_enriched_append_is_idempotent_and_merges_active_facts`(블록 어휘 적재 경로) |
| `MaterializeNode.plan`이 신규 회차 0 잡(케이스 18 공집합 구간)에서 `TypeError` | `test_pipeline_assembly.py::test_policy_change_promotes_rematerialize_candidates_into_plan` |
| `import llm.prompts_harness` 선행 시 `harness.scoring` 순환 import 사망(import 순서 종속) | `test_dependencies.py::test_llm_prompt_store_imports_without_harness_preloaded` |

### A-2 오케스트레이터 독립 검증 확정 결함 (A-2b 라운드)

| 결함 | 테스트 |
|---|---|
| ① `enrich_promote` 소화기 예외가 러너 밖 관통 → 잡 `running` 고착·마커 0·후속 잡 거부 | `test_pipeline_assembly.py::test_enrich_promote_digest_failure_stays_nonblocking_for_the_job`·`::test_enrich_promote_failure_leaves_candidate_retryable` |
| ① 비차단 환산이 실패 사유(설계 공백 식별자)를 지우지 않는다 | `test_pipeline_assembly.py::test_enrich_promote_digest_failure_names_the_design_gap_in_a_marker` |
| ① 소화기 예외 백스톱 — 실패 명령만 미소화 잔존 + P9 마커(§8) | `test_increment.py::test_raising_digester_is_contained_as_nonblocking_unfulfilled_command` |
| ①(c) 자동 promote가 맨 포트로 재물질화 장부를 우회(수기 promote와 비대칭) | `test_pipeline_assembly.py::test_enrich_node_and_promote_digester_share_the_ledger_backed_delta_port`·`::test_enriched_delta_append_records_a_rematerialize_trigger` |
| ①(c) 트리거 블록 정규화가 적재 블록과 갈라져 재물질화가 조용히 0(자체 검토 추가 발견) | `test_pipeline_assembly.py::test_enriched_delta_trigger_block_matches_the_stored_block` |
| ② 열린 구간 잡(온보딩 기본·증분 auto-start)에서 materialize 0단위 → 뷰 0행인데 succeeded | `test_pipeline_assembly.py::test_open_ended_range_job_materializes_views_from_data_boundaries` |
| ② 열린 구간 해소가 케이스 18(신규 회차 0)·시작점 초과를 삼키지 않는다 | `test_pipeline_assembly.py::test_command_only_incremental_job_still_plans_zero_view_units`·`::test_open_ended_range_beyond_last_episode_plans_nothing` |
| ③ 이름 노출 정책 강화가 이미 물질화된 뷰에 영원히 미도달(C-1·FM-7) | `test_pipeline_assembly.py::test_name_policy_strengthening_reaches_already_materialized_views` |
| ③ 멱등 upsert(무변경 재실행)는 트리거 0 — 매 잡 전량 재물질화 금지 | `test_pipeline_assembly.py::test_unchanged_name_policy_rewrite_leaves_no_rematerialize_trigger`·`::test_name_policy_reveal_change_is_a_trigger_but_metadata_change_is_not` |
| ④ `_LazyRegistry.__repr__`가 미존재 속성 참조로 `AttributeError` | `test_pipeline_assembly.py::test_lazy_registry_repr_reports_state_without_building_the_assembly` |
| ⑤ Eval 케이스 기대 키 변조 둔감(장식 기대·스위치형 검사) | `test_eval_binding.py::test_bound_checker_fails_when_one_expected_value_is_mutated`(바인딩 6케이스 전 기대 키) |

#### A-2b 자체 적대 검토가 확정한 후속 결함 (같은 라운드에서 수정)

| 결함 | 테스트 |
|---|---|
| ①(c) 트리거 블록 정규화가 적재 블록과 갈라져 재물질화가 조용히 0 | `test_pipeline_assembly.py::test_enriched_delta_trigger_block_matches_the_stored_block` |
| ①(c) 재전달 promote(상태 가드 no-op)가 트리거 0으로 끝나 승격 delta가 뷰에 영영 미반영 | `test_pipeline_assembly.py::test_redelivered_promote_command_still_records_a_rematerialize_trigger`·`::test_promote_trigger_recorded_once_when_port_and_digester_both_see_it` |
| ② 해소 구간이 축 집합이 아니라 `[min,max]` 껍질 — 결번 경계의 허위 뷰(schema_reject 적재) | `test_pipeline_assembly.py::test_resolved_range_skips_boundaries_missing_from_the_episode_axis` |
| ③ 같은 name_key로 표면만 확장된 정책 강화를 process ④ `exists()`가 스킵 — 저장 union·트리거 둘 다 미갱신(C-1) | `pipeline/process/test_node.py::test_node_exists_name_policy_false_when_roster_surfaces_expand_under_same_key`·`test_pipeline_assembly.py::test_surface_expansion_under_an_existing_name_key_reaches_materialized_views` |
| ⑤ 시즌 축 엔트리 1개로는 3튜플 환산과 시즌 집계(min/max/first)를 구분 불가 — 집계 오구현이 케이스 통과 | `evalset/cases/fdh-89/fdh-89-ev-4.yaml` 형제 엔트리 + `test_eval_binding.py::test_bound_checker_fails_when_one_expected_value_is_mutated[fdh-89-ev-4.compared_ordinal_for_season_forms]` |

### A-2c 라운드 — 트리거 블록 정규화 단일화(백스톱 경로)

`enriched_block_value` 단일 정의가 포트 경로에만 적용되고 `track_promoted_delta` 백스톱이 후보 레코드
스냅샷(`candidate.block_type`)을 그대로 장부에 남기던 지점. 스냅샷은 ⓐ `_parse_enrich`의 미정규화 LLM
선언값(strip 없음)이고 ⓑ 수리 라운드 `_restructure`가 `delta_payload`만 갱신해 스테일로 남는다.

| 결함 | 테스트 |
|---|---|
| ①(c) 백스톱이 **끝공백 블록**을 장부에 남김 → 다음 잡 `plan()`의 `BLOCK_POLICIES[block]` KeyError가 러너를 관통(잡 `running` 고착·마커 0·명령은 이미 fulfilled) | `test_pipeline_assembly.py::test_redelivered_promote_with_untrimmed_candidate_block_keeps_the_next_plan_alive` |
| ①(c) 백스톱이 **스테일 스냅샷 블록**을 남김 → 실 승격 블록의 트리거 0(재물질화 조용히 0) | `test_pipeline_assembly.py::test_redelivered_promote_trigger_uses_the_payload_block_not_the_candidate_snapshot` |
| ①(c) 어휘 밖 블록의 장부 적재 자체를 차단 — 명시 실패 + 소화기 표면 비차단(False+마커) 환산 | `test_pipeline_assembly.py::test_out_of_vocabulary_trigger_block_is_rejected_without_penetrating_the_runner` |
| 다표면 순서만 바뀐 재fetch가 완결도·트리거·입력 해시 3축을 동시에 흔듦(`all_surfaces()` 무정렬) | `pipeline/process/test_name_policy.py::test_policy_row_surfaces_are_order_independent_for_every_comparison_axis` |

## FDH-9 통합 배선 A-3 — 구조 E2E(다중 잡 시퀀스 · 라이브 오케스트레이션 영속)

mini E2E(A-2)가 단일 잡 조립을 본다면 여기는 **잡 사이에 걸친 성질**을 본다. 한 작품에 잡 6회 —
온보딩(범위 생략) → 증분(신규 회차·auto 시작점) → `glossary_correct` 소화 → 케이스 18 →
`enrich_promote` 소화(비차단 실패) → 로스터 2차 확보(정책 강화). 잡/단계/명령은 **실 PostgreSQL**
(신규 DB + `migrations/` 0001~0028)에 영속하고 진입은 `lifecycle.submit_and_run`이다. 파이프라인
소유 저장은 인메모리(PG 어댑터 = Phase B) — 등가성 한계는 기판 모듈 docstring이 명시한다.

전 케이스 `tests/test_structural_e2e.py`(라이브 마커 `pg` — DSN 미주입 시 skip),
기판 `tests/support/structural_e2e.py`.

| 잡 시퀀스 성질 | 테스트 |
|---|---|
| 잡① 열린 구간 온보딩이 succeeded + **실 데이터 유래** 실효 구간을 PG에 남긴다 | `::test_onboarding_job_persists_a_succeeded_row_with_the_data_derived_effective_range` |
| 잡① 전 노드 단계 판정 행 영속 + 어댑터 집계 표면(`PostgresJobStore.stage_states`) | `::test_onboarding_job_persists_a_stage_verdict_row_for_every_dag_node` |
| 잡① 설정 스냅샷(D-41 감사)·결정적 trace_id가 잡 행에 실린다(케이스 20·22) | `::test_onboarding_job_persists_the_config_snapshot_and_run_trace_id` |
| 잡① 산출 뷰 수 == materialize 단위 행 수(라이브 단계 상태 ↔ 산출물 대사) | `::test_onboarding_job_persists_one_materialize_unit_row_per_view` |
| 잡① 뷰 좌표 = 회차 축 × 언어(열린 구간의 데이터 경계 해소) | `::test_onboarding_job_materializes_a_view_for_every_axis_boundary_and_language` |
| 잡① C-1 — 미해금 로스터명이 전 뷰에서 `[???]`(sentinel 마스킹) | `::test_onboarding_views_mask_unrevealed_roster_names_in_every_language` |
| 잡① FE view 계약 무격리 통과(격리 마커 0·gate①②) | `::test_onboarding_views_pass_the_fe_view_contract_without_isolation` |
| 뷰 축 스탬프 `epNum` = **시즌 내 표시 회차**(통산 회차 아님 — 시즌 경계 픽스처로 두 축 분리) | `::test_view_axis_stamps_carry_in_season_numbering_not_the_absolute_ordinal` |
| 잡② 증분 시작점 = 잡① succeeded 실효 구간 끝 + 1(PG 행이 유일 근거) | `::test_incremental_start_point_comes_from_the_preceding_succeeded_effective_range` |
| 잡② 신규 회차만 계획·산출(기존 회차 재수집·재추출 0) | `::test_incremental_job_plans_only_the_newly_arrived_episodes`·`::test_incremental_job_adds_views_only_for_the_new_boundaries` |
| 잡② 기존 뷰 입력 해시·payload 불변(트리거 0 → 재물질화 0) | `::test_incremental_job_leaves_already_materialized_views_byte_identical` |
| 잡③ⓐ `glossary_correct` 소화 → PG `fulfilled` 마킹 + full_sweep | `::test_glossary_correction_command_is_digested_and_marked_fulfilled_in_live_postgres` |
| 잡③ⓐ 교정이 **앞선 잡이 만든 ko 뷰만** 재물질화(언어 격리) | `::test_glossary_correction_restages_only_the_localized_views_of_earlier_jobs` |
| 잡③ⓐ 교정 표기가 기존 경계 뷰 **본문**에 반영(갱신 실측) | `::test_glossary_correction_reaches_the_rendered_prose_of_an_earlier_boundary` |
| 잡④ 케이스 18 — 신규 회차 0·명령 0 → materialize 0단위·succeeded | `::test_command_only_incremental_job_plans_zero_materialize_units_and_succeeds` |
| 잡④ 공집합 실효 구간 기록(증분 시작점 모수 = 비공집합 2건 동등) | `::test_command_only_incremental_job_records_an_empty_effective_range` |
| 공집합 잡이 넷 이어져도 증분 시작점 불변(오전진 = 회차 누락) | `::test_start_point_stays_fixed_across_every_later_empty_increment` |
| 잡④ 저장 뷰 전량 불변 | `::test_command_only_incremental_job_leaves_every_stored_view_untouched` |
| 잡③ⓑ `enrich_promote` 소화 실패가 잡을 차단하지 않는다(§8 비차단) | `::test_enrich_promote_command_failure_does_not_block_the_job` |
| 잡③ⓑ 실패 명령이 PG에 미소화 잔존 + 다음 증분 잡이 재시도 | `::test_enrich_promote_command_stays_unfulfilled_for_the_next_incremental_job` |
| 잡③ⓑ 비차단 환산이 설계 공백 식별자를 마커에 남긴다(P9·C-2) | `::test_enrich_promote_failure_names_the_design_gap_in_a_marker` |
| 잡③ⓑ 실패 promote가 후보 상태를 **바꾸지 않는다**(소화 시도 전 스냅샷 대조 + 시도 관측) | `::test_enrich_promote_failure_leaves_the_candidate_unchanged_and_retryable` |
| 잡⑤ 뒤늦은 로스터명 = sentinel 등재 + 두 축(소화·정책) full_sweep 트리거 | `::test_late_roster_entry_registers_a_sentinel_masking_policy` |
| 잡⑤ 정책 강화가 **이미 게시된 뷰**의 누출을 마스킹으로 갱신 — 드롭 아닌 치환(C-1·FM-7) | `::test_late_roster_entry_masks_names_in_views_materialized_by_earlier_jobs` |
| 잡⑤ 혼합 소화 패스 — 실패 1(정렬상 앞) + 성공 1이 각자 잔존·마킹(§8 부분 실패) | `::test_mixed_digest_pass_fulfills_the_healthy_command_and_keeps_the_failing_one` |
| 잡⑤ sweep 후보 = 이미 산출된 뷰뿐(신규 뷰 발명 0) | `::test_policy_sweep_regenerates_stored_views_without_inventing_new_ones` |
| 시퀀스 위생 — 6잡 전부 종단 succeeded(작품당 활성 잡 1 아래 순차 제출) | `::test_every_job_of_the_sequence_terminates_succeeded_in_live_postgres` |
| 시퀀스 위생 — 재물질화가 전부 full_sweep 축(delta 축 트리거 0을 명시 고정) | `::test_no_job_of_the_sequence_records_a_delta_axis_rematerialize_trigger` |
| 시퀀스 위생 — 치유·fencing·차단 정지 0(DRIFT는 의도적 제외 — 정상 재실행이 같은 채널) | `::test_no_job_of_the_sequence_is_fenced_healed_or_blocked` |
| 노드 run 예외 = 그 단위 failed·isolated 영속(§8 예외 삼키기 금지) | `::test_runner_persists_node_exception_units_as_failed_and_isolated_rows` |
| process 4 서브스테이지가 완결도로 재개 판정(입력 불변 잡 = 전량 스킵) | `::test_process_substage_units_resume_by_completeness_not_by_row_presence` |

---

## 신규 저장 골격 DDL ↔ 정적 검증 (0025~0028)

스펙 문면이 컬럼·상태 어휘를 계약으로 고정하는 자리라(어드민 병렬 소비자·저장 규정), 그 어휘가
DDL에 실재하는지를 파일 텍스트 단정으로 고정한다. 라이브 동작은 구조 E2E(전량 적용)가 덮는다.

| DDL | 검증 |
|---|---|
| `0025` `onboarding_config` | `test_migration_onboarding_config.py`(ARCH §4.1 등재 컬럼·결손 표현 가능·블록 enum 10종·진입점 컬럼 부재) |
| `0026` `anime_meta`·`anime_meta_episode` | `test_migration_anime_meta.py`(타이틀 3종+KO·KO 미확보 마커 비영속·양 축 provenance 쌍·교정 마커 쌍·해소 기록) |
| `0027` `song_link` | `test_migration_song_link.py`(플랫폼 2종·상태 5종·`removed` 식별자 파기 강제·최소 식별자 외 비영속·재검증 축) |
| `0028` `name_exposure_policy.surfaces` | `test_migration_name_exposure_surfaces.py`(다표면 영속·백필·기본값 제거·빈 목록 거부·원본 0013 불변) |
| `0030` `song_link`(기한·수기 대기·승인 단일화) | `test_migration_song_link_verify_due.py`(기한 NOT NULL·백필·상태 6종·수기 대기 봉인·부분 유니크·축 교체) |

---

## 신규 구현부 관통 E2E (메타 · 링크 · 물질화 3종 · 재검증 · 해시 2층)

구조 E2E가 잡 시퀀스 관통 자체를 본다면 여기는 **이번 라운드 신규 구현부만** 6잡으로 잇는다 —
온보딩(메타 수집·KO 미확보 폴백·링크 후보 수집) → 증분(신규 회차 + KO 작품명 확보) → 검수 소화
3종(승인·반려·수기) → 재검증(사멸 → fallback 복귀) → 회차명 수기 교정 → 글로서리 표기 교정.
잡/단계/명령은 **전용 라이브 PostgreSQL**(`yris_impl_e2e` + `migrations/` 전량), 파이프라인 소유
저장은 인메모리다(구조 E2E와 같은 등가성 한계). 블록은 셋(`episode-summary`·`ability-table`·
`music-releases`) — 3열·링크 프로젝션이 자기 블록에서만 발화하므로 단일 블록으로는 경로가 안 돈다.

전 케이스 `tests/test_feature_e2e.py`(라이브 마커 `pg` — DSN 미주입 시 skip),
기판 `tests/support/feature_e2e.py`.

| 시퀀스 성질 | 테스트 |
|---|---|
| 타이틀 3종 확보 + KO 작품명 미확보가 잡을 막지 않는다(값·provenance 둘 다 null) | `::test_onboarding_collects_three_titles_while_the_korean_title_stays_unresolved` |
| KO 결측분이 진입점 후보 체인의 romaji로 해소 — 유도 기록이 타이틀 축 이름을 남긴다(D-13·SD-4) | `::test_unresolved_korean_title_makes_the_chain_fall_back_to_the_romaji_entrypoint` |
| KO 확보 후 체인 1순위가 KO로 바뀐다(조회된 진입점 순서가 관측점) | `::test_collected_korean_title_takes_the_first_slot_of_the_entrypoint_chain` |
| 재수집 병합 — KO는 채워지고 3종은 불변(결측·확보분 비파괴) | `::test_collected_korean_title_is_merged_without_overwriting_the_other_axes` |
| 축 전 회차에 회차명 행 + 양 축 provenance | `::test_every_axis_episode_gets_a_meta_row_with_both_language_titles` |
| 링크 후보가 결정론 점수 내림차순으로 영속(감점 토큰이 순위를 뒤집는다) | `::test_link_collection_persists_scored_candidates_in_deterministic_rank_order` |
| 후보 0인 곡은 마커로 드러난다(조용한 0 금지) | `::test_song_without_any_candidate_is_reported_instead_of_silently_skipped` |
| 승인·반려·수기 3건이 한 패스 소화 + PG `fulfilled` 마킹 | `::test_review_commands_are_digested_and_marked_fulfilled_in_live_postgres` |
| 게시 상태 전이 — approved(게시 자격)·rejected(이력 잔존, 파기 아님) | `::test_review_decisions_move_the_links_into_their_publishable_states` |
| 수기 입력은 URL에서 **최소 식별자만** 저장(어댑터 미배선 플랫폼에서도 성립·곡명은 카탈로그 정본) | `::test_manual_url_entry_stores_only_the_minimal_identifier` |
| 능력정리 = (사용자·능력·설명) **3열 고정** — 상류 가변 열 미적재·격리 0 | `::test_ability_table_projection_fixes_exactly_three_columns` |
| 근거 없는 설명은 빈칸 유지·행 보존(EV-16·C-5) | `::test_ability_row_without_evidence_keeps_an_empty_description_and_survives` |
| 사용자 열 = 언어별 resolve 표시명, 내부 슬러그 비적재(P8) | `::test_ability_user_column_carries_the_resolved_display_name_per_language` |
| 06 프로젝션 — 같은 뷰에 승인 URL 1곡 + fallback 검색 URL 1곡(부재 케이스 없음) | `::test_music_projection_fills_the_approved_url_and_the_fallback_url_side_by_side` |
| N < 곡 등장 경계 뷰는 그 곡을 싣지 않는다(성분·후보 규칙과 같은 축) | `::test_music_view_of_an_earlier_boundary_does_not_carry_the_later_song` |
| 회차명 렌더 입력 = `anime_meta_episode`(언어별) — 수집 축 제목이 아니다 | `::test_episode_summary_view_renders_the_meta_episode_title_per_language` |
| 신규 3블록 전부에서 미해금 로스터명 마스킹(C-1) | `::test_published_views_mask_unrevealed_roster_names_across_every_block` |
| 케이스 35 — due 재검증이 **증분 잡 실행 모드**로 진입(온보딩 제외) | `::test_revalidation_is_entered_as_an_incremental_run_mode` |
| 사멸 = `removed` + 식별자·URL 파기 + 사유(실패 마커는 켜지 않는다 — SD-9) | `::test_dead_link_transitions_to_removed_with_its_identifier_purged` |
| 사멸이 재물질화하는 것은 그 곡을 싣는 06 뷰뿐 | `::test_link_death_restages_only_the_music_views_of_that_song` |
| 죽은 링크가 fallback 검색 URL로 복귀 + 다른 플랫폼 승인분 불변(EV-22) | `::test_removed_link_falls_back_to_the_search_url_in_the_published_view` |
| 해시 2층 — 링크 상태 변경은 전체 해시만 움직인다(프로즈 해시 불변) | `::test_data_only_change_moves_the_full_hash_and_leaves_the_prose_hash_fixed` |
| 데이터-only 재물질화의 뷰층 하네스 콜 0(분모 = 재물질화 실행 수) | `::test_data_only_rematerialize_spends_no_view_layer_judge_call` |
| 회차명 교정 = 데이터-only + 그 회차·그 언어 뷰 하나만 재물질화(EV-24) | `::test_episode_title_correction_is_data_only_and_restages_that_view_alone` |
| 프로즈 영향 교정은 두 층을 함께 움직이고 재채점을 발화시킨다 | `::test_prose_affecting_change_moves_both_hash_layers_and_triggers_rescoring` |
| semantic 배치 — 데이터-only 재물질화 뷰는 직전 자문 승계(LLM 콜 0) | `::test_semantic_batch_skips_views_rematerialized_by_a_data_only_change` |
| semantic 배치 — 프로즈가 바뀐 뷰는 다시 배치에 오른다(승계가 영구 잠금이 아니다) | `::test_semantic_batch_recaptures_views_whose_prose_actually_changed` |
| 시퀀스 위생 — 6잡 종단 succeeded·전 노드 단계 행·격리 뷰 0·과거 뷰 불변 | `::test_every_job_of_the_sequence_terminates_succeeded_in_live_postgres`·`::test_every_job_persists_a_stage_verdict_row_for_every_dag_node`·`::test_no_view_of_the_sequence_is_isolated_in_any_block`·`::test_new_episode_intake_leaves_the_earlier_views_byte_identical` |

### 변조 프로브 — 위 단정의 판별력 확인

같은 렌더 입력 변경 전후의 해시를 **같은 변조 아래에서** 비교한다(저장 해시와의 비교는 성분 제거
자체로 값이 달라져 탐지력 소멸과 구분되지 않는다).

| 변조 | 소멸하는 탐지 | 테스트 |
|---|---|---|
| 링크 성분 제거(`link_state_components` → 빈 값) | 승인 취소가 전체 해시에 안 잡힘 → 죽은 링크 영구 게시(FM-7) | `::test_probe_removing_the_link_hash_component_hides_a_stale_view` |
| 회차명 성분 제거(블록 판정 빗나가게) | 수기 교정이 재물질화를 못 부름 → 교정 미도달 | `::test_probe_removing_the_episode_title_component_hides_a_corrected_title` |
| 데이터-only 3종을 프로즈 해시에 편입 | 링크 변경마다 상위 추론 티어 재발화(EV-25 무효) | `::test_probe_folding_data_only_components_into_the_prose_hash_refires_the_judge` |
| 프로즈 성분에서 글로서리 축출 | 표기 교정이 재채점을 못 부름 → 심판 판정 스테일(안전 방향 누출) | `::test_probe_dropping_glossary_from_the_prose_hash_skips_a_needed_rescore` |
| 링크 성분의 후보 규칙을 회차명 규칙으로 오매핑 | 06 뷰 후보 0 + 무관한 01 뷰가 매번 재계산 | `::test_probe_mismapping_the_song_component_rule_empties_the_music_candidates` |

## 실검수 수정 — 마스킹 집행·신호 축 (SD-33③·34·35)

`[???]`가 ko 뷰 프로즈를 어절 내부에서 갈랐던 두 원인(매처 무경계 · 짧은 로스터 표면의 프로즈 치환
적격)과, 오폭을 골라낼 수 없던 신호 축(폴백 정의의 판별력 0)을 각각 고정한다.

| 단정 | 테스트 |
|---|---|
| 좌경계 — 어절 내부에서 시작하는 CJK 매칭 무치환(가로지르며·신임·속임수) | `test_name_matching.py::test_mask_text_does_not_break_korean_word_at_left_hangul_boundary` |
| 우경계 — 직후 한글은 조사·접미 허용 목록 시작만 허용(지니게) | `::test_mask_text_requires_particle_allowlist_at_right_hangul_boundary` |
| 좁힌 것이 누출로 새지 않는다 — 조사·접미 접합 마스킹 15형태 유지(C-1 반대 방향) | `::test_mask_text_keeps_masking_across_korean_particle_and_suffix_junctions` |
| 구조 필드 축 = 리프 **전체** 일치만(부분문자열 불가·접힘은 치환 축과 동일) | `::test_mask_exact_masks_whole_leaf_only` |
| 발산 목록에 SD-34 경계 3건 편입 — 검출은 전부 계속 잡는다 | `::test_detection_still_catches_what_masking_declines` |
| 로스터·자막 출처 2음절 이하 CJK만 프로즈 치환에서 빠진다(레지스트리·라틴·3음절 유지) | `test_gates.py::test_short_roster_cjk_surface_is_excluded_from_prose_replacement_axis` |
| 적격 판정 좌표 = 매처(접힘 후 분리자 제거 코어) — 구두점·가운뎃점·zero-width 낀 짧은 표면도 프로즈 제외 | `::test_short_surface_eligibility_counts_the_matcher_folded_core` |
| 접힘이 넓히는 표면(전각 라틴·매크론 로마자·호환 문자)은 프로즈 축 유지 — 누출 방향 차단 | `::test_short_surface_filter_keeps_prose_axis_for_surfaces_the_matcher_folds_wide` |
| 구조 축은 같은 정책 행의 깨끗한 표면이 받는다(잡음 변형 단독 = 잔여 위험) | `::test_structural_axis_relies_on_the_clean_surface_of_the_same_policy_row` |
| 검출이 포기하는 분리자-only 표면은 전체 일치 축도 잡지 않는다(검출 ⊇ 치환) | `test_name_matching.py::test_mask_exact_declines_surfaces_whose_folded_core_is_separator_only` |
| 제외 표면은 프로즈 무손상 + 구조 필드는 계속 마스킹(실패 방향 = 과차단) | `::test_gate_keeps_prose_intact_but_still_masks_structural_field_for_short_surface` |
| 폴백 = gate① 적용분의 잔존일 때만 참(번역 캐시 되돌림·원어 재생산) | `::test_gate2_masking_fallback_when_gate1_applied_surface_survives_translation` |
| ko 정상 경로(KO 표면이 gate②에서 처음 잡힘)는 폴백 아님 — 판별력 회복 | `::test_gate2_no_masking_fallback_when_ko_surface_is_first_masked_at_gate2` |
| 관측 건수 산식 = 게시본 문자열 리프 전수의 마스킹 토큰 수 | `::test_count_mask_tokens_counts_every_string_leaf_in_the_payload` |
| 뷰 행 스탬프 — 건수·표면 목록 영속 + 정상 경로 폴백 신호 미발화 | `test_materialize_node.py::test_node_stamps_masking_count_and_surfaces_on_the_view_row` |
| 마스킹 0인 뷰의 스탬프는 0·빈 목록(스탬프가 상시 참으로 새지 않는다) | `::test_node_clean_view_stamps_zero_masking_observation` |
| 스탬프 2종 대칭 = 게시본 실측 — payload 비운 행·드롭 오버레이 레인의 표면 미기재 | `::test_node_translation_failure_clears_both_masking_stamps` · `::test_node_dropped_overlay_lane_masked_surfaces_are_not_stamped` |
| eval criteria 앵커가 실재 테스트 **노드**로 해석된다(개명·삭제의 무성 통과 차단) | `test_eval_cases_fdh93.py::test_every_case_criteria_resolves_to_an_existing_test_node` |
| 적격 2축이 union 합집합을 쪼개지 않는다(3자 정합 불변) | `test_gates_union_consistency.py::test_gates_union_and_materialize_masking_agree` |
| 0041 DDL — 컬럼 2종·멱등·음수 건수 거부·백필 부재·0016 불변 장부 | `test_migration_masking_stamp.py` 전량 |
| 모델 ↔ 0041 컬럼 왕복(`-m pg`) | `contract/test_pg_pipeline_stores.py::test_materialized_view_round_trips_every_column` |

## 로스터 원천·표기 매칭 수복 (SD-33①②·38·39)

실검수 실측: ko.wikipedia 주요 인물이 굵은 위키링크 형식이라 로스터 미적재(잡음만 적재)·괄호 안
한국어 역할 라벨이 원어 병기로 실림·union first-wins가 병기 보유 엔트리를 밀어냄. 골든 픽스처는
실 위키텍스트 스냅샷(`tests/support/ko_roster_fixtures.py`)이다 — 수제 픽스처로는 원리적으로 못 잡는다.

| 케이스 | 테스트 |
|---|---|
| 파서 3형식 — 굵은 위키링크 줄(`'''[[이름]]'''(EN, 역할)`) 적재 | `tests/pipeline/process/test_roster.py::test_extract_roster_reads_bold_wikilink_line_with_english_reading`·`::test_extract_roster_reads_unbolded_leading_wikilink_line` |
| 스크립트 필터 — 한국어 역할 라벨·동음이의 접미는 원어가 아니다 | `::test_extract_roster_rejects_korean_role_label_as_reading`·`::test_extract_roster_rejects_disambiguation_suffix_as_reading` |
| 스크립트 필터 반대 방향 — 라틴·가나·한자는 원어로 채택 | `::test_extract_roster_keeps_latin_kana_and_han_readings` |
| 표면 위생 — `<ref>`·`{{틀}}`·HTML 태그·역할 접두·`: 설명` 꼬리 제거 | `::test_extract_roster_strips_reference_tags_from_display_name`·`::test_extract_roster_strips_templates_and_html_tags`·`::test_extract_roster_drops_role_prefix_before_wikilink`·`::test_extract_roster_cuts_description_tail_on_the_same_line` |
| 구분자는 괄호 밖에서만 — 병기 안의 `/`·`:`에서 안 잘린다 | `::test_extract_roster_keeps_alias_separator_outside_parentheses_only` |
| 인물 아닌 줄 배제 — 링크 뒤 산문(부고)·네임스페이스 링크 | `::test_extract_roster_skips_prose_line_that_merely_links_a_person`·`::test_extract_roster_skips_namespace_links` |
| union 병기 보유 우선 — 동명 엔트리의 병기·별칭 합집합 | `::test_merge_roster_entries_unions_readings_across_duplicates`·`tests/pipeline/process/test_ko_wikipedia_adapter.py::test_fetch_roster_union_keeps_readings_from_delegated_document`·`::test_union_rosters_merges_readings_across_results` |
| 골든 실측 축 — 마크업 잔여 표시명 0·한글 원어 병기 0·주요 인물 병기 전건 | `tests/pipeline/process/test_roster.py::test_golden_pages_carry_no_markup_residue_or_korean_readings`·`::test_golden_delegated_page_yields_english_readings_for_every_main_character`·`::test_golden_character_list_page_excludes_korean_role_labels` |
| 언어·루비 틀 언랩 — ja 병기 추출·프로젝트 밖 언어 제거·이웃 틀 분리(혼합 표면 승격 방지) | `tests/pipeline/process/test_roster.py::test_extract_roster_unwraps_lang_and_ruby_templates_into_readings` |
| 인물 절 하위 절 흡수 — 학교·세력별 하위 절의 인물 줄·위임이 로스터 범위(같은 레벨 다음 절은 제외) | `tests/pipeline/process/test_roster.py::test_character_subsections_are_absorbed_into_the_roster_scope`·`::test_delegations_inside_character_subsections_are_found` |
| 정확 키 다중 키(표시명·병기·별칭) 대조 | `tests/pipeline/process/test_glossary.py::test_match_person_exact_key_matches_alias_surface`·`::test_match_person_exact_key_matches_display_surface` |
| 부분명 규칙 — 병기 토큰 완전 일치, 모호·짧은 토큰은 기각 | `::test_match_person_partial_name_matches_reading_token`·`::test_match_person_partial_name_rejected_when_token_is_ambiguous`·`::test_match_person_partial_name_rejected_for_short_token` |
| 퍼지 축 불변(병기 보유 제외·임계 하향 금지) · 가나 병기 정확 키 비적용 | `::test_match_person_fuzzy_still_skips_entries_that_have_readings`·`::test_match_person_kana_reading_does_not_produce_a_false_exact_key` |
| 용어 표기 속 인물 정본 강제 — 골격 변형 치환·불일치는 미확보(오표기 등재 차단) | `::test_person_canon_is_enforced_on_term_displays` |
| 역로마자화 가드 토큰 단위 — 부분명 통과, 가면↔본명 대체는 여전히 기각 | `tests/pipeline/process/test_romanize.py::test_token_guard_accepts_partial_name_against_full_name`·`::test_token_guard_still_rejects_mask_to_real_name_substitution`·`::test_matches_phonetically_unions_whole_and_token_rules`·`tests/pipeline/process/test_glossary.py::test_match_person_llm_judge_accepts_partial_name_by_token_guard`·`::test_match_person_llm_judge_still_rejects_mask_to_real_name_substitution` |
| 역로마자화 가드 일본어 가나 대응·모음만의 이름 — つ「츠」·ふ「후」는 그 철자·음절끼리만 맞고(표준 「쓰」 등 종전 통과 유지), 자음 없는 이름은 모음 순서가 정확히 같을 때만 통과(토큰 규칙의 「성 + 이름」 로스터 표기 포함), 음차 사후검사가 「Aoi」·「Tatsu」 표기를 지킨다 | `tests/pipeline/process/test_romanize.py::test_matches_phonetically_accepts_japanese_kana_spellings`·`::test_kana_pairs_keep_the_previous_passes`·`::test_kana_pairs_and_vowel_names_still_reject_other_names`·`::test_token_guard_matches_vowel_only_given_name`·`tests/pipeline/process/test_glossary.py::test_match_person_keeps_a_vowel_only_or_tsu_transliteration`·`::test_match_person_judge_pick_of_surname_plus_vowel_only_name_keeps_the_roster_link` |
| 레지스트리 중복 제거 KO 확장 — 공개 이름의 sentinel 부활 차단 | `tests/pipeline/process/test_name_policy.py::test_build_policy_drops_roster_row_matching_a_registry_ko_surface`·`::test_build_policy_ko_dedup_normalizes_spacing_and_dots`·`::test_build_policy_still_drops_the_registry_ko_duplicate_without_any_evidence`·`tests/pipeline/process/test_node.py::test_node_roster_row_of_a_registry_linked_name_carries_the_entity_reveal` |
| 마스킹 표면 승격 필터 — 로마자 병기만, 마크업 잔여 배제 | `tests/pipeline/process/test_name_policy.py::test_promotable_surfaces_keeps_display_and_latin_readings_only`·`::test_promotable_surfaces_drops_markup_residue`·`tests/pipeline/process/test_node.py::test_node_promotes_only_latin_roster_surfaces_to_policy_rows` |
| 승급률·모순 경보(비차단) — 로스터 해소 성공 & 정확 키 0 | `tests/pipeline/process/test_node.py::test_node_alerts_when_person_deterministic_promotion_is_below_threshold`·`::test_node_alerts_on_resolved_roster_with_zero_exact_keys`·`::test_node_no_contradiction_alert_when_roster_is_unresolved`·`::test_node_stage_alert_does_not_isolate_the_unit` |

## TMDB 매핑 키 복구 · 소스 매핑 미해소 큐 채널 (SD-40·41)

방영일·시즌·회차 원제가 **위키텍스트에 없어서**(원피스 회차 틀은 렌더 시점에 만든다) 매핑 키 2종이
원천 부재였고, 미해소분을 담을 큐는 읽기 표면·쓰기 명령이 둘 다 없었다. 수제 픽스처가 첫 문제를
가렸으므로 실 응답 스냅샷(`tests/support/fandom_render_snapshot.json` — 원피스 1·196·747화)을 기판으로
둔다.

| 단정 | 테스트 |
|---|---|
| 원피스 회차 틀 위키텍스트엔 방영일·시즌 파라미터가 **없다**(파서 확장만으로 안 나온다) | `test_http_transports.py::test_onepiece_wikitext_infobox_alone_has_no_air_date_or_season` |
| 렌더 `pageprops.infoboxes`에서 방영일(자연어)·시즌·회차 원제를 축에 싣는다 | `::test_onepiece_render_infobox_sources_air_date_season_and_episode_title` |
| 같은 라벨의 영어권·리마스터 방영일을 집어 오지 않는다(정확 일치 + source 우선) | `::test_render_air_date_ignores_dub_and_remaster_rows_with_the_same_label` |
| 일본 시즌 행 부재 회차는 None — 라벨이 같은 `funiSeason`을 쓰지 않는다(오시즌 차단) | `::test_render_season_falls_back_to_none_instead_of_another_release_axis` |
| 필러 인포박스 채널이 파라미터에 닿는다(값은 리터럴 "Filler" — 판정식 확장은 결정 대기) | `::test_render_infobox_revives_the_filler_adapted_from_channel` |
| 실 축 형상(방영일 NULL·페이지 제목)에서 매핑 **구조적 100% 실패** 재현 | `test_assets.py::test_real_axis_shape_without_render_sourcing_maps_nothing` |
| 대조 — 같은 TMDB 입력이 렌더 소싱 축에서 전량 결합(방영일 1순위·원제 2순위) | `::test_render_sourced_axis_resolves_the_same_tmdb_input_by_air_date_and_title` |
| 제목 후보 2축 — 원제로도, 회차명을 담은 페이지 제목으로도 결합한다 | `::test_map_tmdb_titles_falls_back_to_normalized_title_when_air_date_absent`·`::test_map_tmdb_titles_still_matches_a_page_title_that_carries_the_episode_name` |
| 한 통산에 두 TMDB 회차가 겹치면 뒤엣것을 격리한다(조용한 덮어쓰기 금지) | `::test_two_tmdb_episodes_on_one_ordinal_isolate_instead_of_overwriting` |
| 확정분을 먼저 전부 결합 — 사람 판정이 결정적 키에 밀리지 않는다 | `::test_confirmed_binding_is_not_stolen_by_a_deterministic_key_match` |
| 어드민 확정이 결정적 키보다 앞선다(재격리 방지) + 큐·명령이 같은 `source_key` 산식 | `::test_confirmed_source_mapping_binds_the_tmdb_episode_before_deterministic_keys`·`::test_tmdb_source_key_is_the_shared_queue_and_command_key` |
| 검수 대상 읽기 표면(키·실패 사유·소스 리비전) + 해소분은 붙은 매핑으로 남고 + 미배선 시 빈 목록 | `test_source_mapping.py::test_pending_rows_are_exposed_with_their_failure_marker`·`::test_a_confirmed_row_stays_on_the_surface_as_a_mapped_one`·`::test_the_surface_is_empty_when_the_producer_store_is_not_wired` |
| 자막 표면 계약 불변(별개 모수·별개 유형) | `::test_subtitle_mapping_surface_contract_is_untouched`·`::test_the_subtitle_axis_never_appears_on_the_source_mapping_surface`·`::test_command_vocabulary_carries_both_mapping_types_separately`·`test_migration_security.py::test_source_mapping_view_does_not_touch_the_subtitle_contract` |
| 확정 명령 계약 — target `{anime_id,source,source_key}` · correction `{ordinal}`, 형태 위반은 **적재 시점** 거부 | `::test_source_mapping_correct_command_is_enqueued_with_its_own_target_shape`·`::test_malformed_source_mapping_correct_is_rejected_at_enqueue` |
| 소화 = 통산 확정 + provenance=manual + 마커 소멸 / 표면에 없는 키는 행을 만들지 않는다 / 위반 페이로드는 비차단 False | `::test_digest_confirms_the_queued_row_as_manual`·`::test_digest_of_a_key_absent_from_the_queue_fails_instead_of_creating_a_row`·`::test_digest_rejects_contract_violating_payloads_without_touching_the_store` |
| 축 밖 통산 확정은 거부 — 큐에서만 빠지는 조용한 구멍 차단(쓰기 ④와 같은 규율) | `::test_digest_of_an_ordinal_outside_the_axis_fails_instead_of_emptying_the_queue` |
| 수기 우선 — 확정분은 재수집이 덮지 않고 auto 행은 그대로 갱신된다 | `::test_recollection_does_not_revert_a_confirmed_mapping`·`::test_auto_rows_are_still_overwritten_by_recollection` |
| **확정이 회차 제목 자산까지 닿는다**(기록만 남기면 큐만 비고 제목은 NULL) | `test_collect_node.py::test_node_binds_the_confirmed_source_mapping_into_the_episode_title_asset` |
| 소화기 배선(컴포지션 루트) | `test_pipeline_assembly.py::test_build_pipeline_registers_digesters_for_wired_command_types` |

### DDL (0042·0043)

| 단정 | 테스트 |
|---|---|
| 뷰가 상태 전체를 싣고 갈래를 `mapping_state`로 낸다(0115 — 술어로 거르던 자리) | `test_migration_security.py::test_source_mapping_view_reads_every_row_and_derives_the_state` |
| `CREATE OR REPLACE` 재정의가 **기존 형태 검증 전량**·DEFINER·search_path 고정을 유지한다 | `::test_enqueue_redefinition_keeps_every_earlier_command_shape_check`·`::test_enqueue_redefinition_keeps_the_definer_and_pinned_search_path` |
| CHECK 어휘 ↔ `contracts.enums.COMMAND_TYPES` 양방향 일치 | `::test_command_type_constraint_lists_the_full_code_layer_vocabulary` |
| 라이브(`-m pg`) — 계약 뷰 목록 적용·해소분과 검수 대상 동거·확정 명령 왕복·자막 형태 거부 | `test_pg_conformance.py::test_contract_views_and_functions_exist_after_migration`·`::test_source_mapping_surface_carries_resolved_and_pending_rows_in_one_table`·`::test_source_mapping_correct_enqueues_and_rejects_the_subtitle_shape` |
| 라이브(`-m pg`) — 0042 원제 왕복 · 확정분 수기 우선 생존 | `test_pg_pipeline_stores.py::test_collect_axis_round_trips_and_upsert_is_idempotent`·`::test_collect_source_mapping_confirmation_survives_recollection` |

## 뷰 항목 상한 체계 · 압축 카드 대체 (SD-54, SD-47 전면 개정)

재검수 실측(경계 **1화** 온보딩 뷰): 단서 9카드·타임라인 8건이 delta 전량 나열이었다. 원인 4겹 —
① 상한이 **delta 단위**라 delta 하나가 항목 여럿을 실으면 그대로 늘어남(delta 5건 → 카드 9장)
② 최근 창이 **임계 무관 통과**라 경계 초반에는 선별이 원리적으로 무력 ③ SD-47의 압축이 **별도 요약
문단**이라 raw 배열이 그대로 남음(사용자 원문: "clue라는 json list에 담기는 개수 자체가 압축된
개수여야 한다") ④ 시즌 요약에 길이 상한 없음.

상한 축을 **항목(카드)** 으로 옮기고, 선택 항목이 임계 이상이면 압축 카드가 배열을 **대체**한다.
어떤 실패 경로에서도 배열은 비지 않는다 — raw 폴백이 곧 상한까지 잘린 원문이다.

| 케이스 | 테스트 |
|---|---|
| 항목 상한이 delta 수와 무관하게 배열을 묶는다(원인 ①) | `test_materialize_compaction.py::test_item_cap_bounds_the_array_even_when_one_delta_carries_many_items` |
| 경계 초반(최근 창이 전 후보를 덮는 구간)에서도 상한 실효(원인 ②) | `::test_item_cap_is_effective_at_the_boundary_where_every_candidate_is_recent` |
| 예산보다 큰 후보 하나는 담고 초과분만 절단(빈 배열 금지) | `::test_item_cap_never_empties_the_array_when_one_delta_exceeds_the_budget` |
| 선택 ≠ 순서 — 항목 축에서도 배열은 회차 오름차순(SD-36) | `::test_selected_items_keep_the_episode_ascending_order` |
| 회차 안 항목은 인용 줄 순(서사 순서) — 무인용 delta는 회차 내 맨 뒤 | `::test_items_within_an_episode_follow_the_citation_line_order` |
| 07 세계관도 압축 대상 — 그룹 축만 다르다(의미 클러스터). 클러스터만 카드로 병합(첫 멤버 자리·부분 대체·좌표 무스탬프), 임베딩 없으면 안 묶고, 인접해도 무관 주제는 절대 안 묶인다(위치 병합 사고 재현 박제) | `::test_non_prose_block_is_not_driven_for_compaction`·`::test_worldmemo_semantic_clusters_replace_only_their_members`·`::test_worldmemo_without_embeddings_never_merges`·`::test_worldmemo_adjacent_but_unrelated_items_never_merge` |
| 의미 클러스터는 완전연결만 성립(체인 드리프트 차단)·크기 상한·결측 벡터 제외·결정적 | `test_view_limits.py::test_semantic_groups_require_full_connectivity`·`::test_semantic_groups_cap_size_and_skip_missing_vectors` |
| 혼합 배열(카드+원문)도 심판 복원은 전량 원문 — 오병합이 나도 정보 무손실로 풀린다 | `::test_restore_raw_items_reverts_a_mixed_card_array_wholesale` |
| 카드 길이 게이트 — 위반은 문구 실은 재호출 1회, 잔존 시 폐기→raw(상한 안이면 재호출 산출 채택) | `pipeline/process/test_summary.py::test_over_length_cards_retry_once_with_the_violation_then_discard`·`::test_over_length_cards_recover_on_the_retry` |
| 카드 출력 언어 게이트 — 입력에 없던 한글이 섞인 카드는 위반 카드를 짚어 재호출 1회, 잔존 시 폐기(`card-language`)→raw · 깨끗한 영어 카드는 재호출 없음 · 압축 문면 첫머리에 영어 출력 규칙 | `pipeline/process/test_summary.py::test_korean_in_english_cards_is_retried_once_with_a_language_note_and_recovers`·`::test_korean_that_survives_the_retry_discards_the_cards`·`::test_clean_english_cards_are_not_retried`·`::test_korean_already_in_the_input_items_is_not_a_language_violation`·`pipeline/process/test_llm_bindings.py::test_compact_cards_language_retry_names_the_offending_cards` |
| 카드 묶음은 콜마다 그룹 수 N으로 지은 필수 칸 객체(`group_1`…`group_N`, 추가 칸 금지)로 받고 칸 순서대로 카드로 되돌린다(빠진 칸은 메우지 않는다) · 세 provider 방언을 지나도 칸·필수가 그대로 · 형태 위반(빈 제목·설명·개수)도 무엇이 어긋났는지 짚어 재호출 1회 — 게이트 순서 형태 → 길이 → 언어, 콜당 최대 2회, 재호출 산출도 같은 순서로 다시 보고 남은 첫 축의 사유로 폐기 | `pipeline/process/test_summary.py::test_an_empty_card_is_retried_once_with_a_shape_note_and_recovers`·`::test_a_shape_violation_that_survives_the_retry_discards_the_cards`·`::test_the_retry_is_judged_again_in_shape_length_language_order`·`::test_a_wrong_card_count_is_described_in_the_shape_note` · `test_structured_channel.py::test_compact_cards_force_the_card_schema`·`::test_compact_cards_schema_has_exactly_one_required_slot_per_group`·`::test_a_missing_card_slot_shortens_the_cards_instead_of_being_filled`·`::test_the_per_call_card_schema_survives_every_provider_dialect` |
| 전투기록도 회차 안 인용 줄 순 — 같은 회차에 끝난 전투가 슬러그 알파벳순으로 섞이지 않는다(무인용은 맨 뒤 · 다른 블록은 종전 키 그대로 — 순서는 입력 해시 성분이라 반경 한정) | `::test_battles_within_an_episode_follow_the_citation_line_order` |
| 관련도 항목 예산(가산 인자) — 후보 담기·최근 창 구속·하위 호환 | `test_relevance.py::test_item_budget_stops_pulling_candidates_once_the_items_are_covered`·`::test_item_budget_binds_the_recent_window_too`·`::test_item_budget_still_takes_a_candidate_larger_than_the_whole_budget`·`::test_item_budget_absent_keeps_the_delta_cap_behaviour` |
| 임계 미만 = raw 그대로(압축 콜 0) | `test_materialize_compaction.py::test_fewer_items_than_the_threshold_stay_raw` |
| 임계 이상 = 카드가 **배열을 대체**(요약 문단 슬롯 아님, 뷰당 1콜) | `::test_items_at_the_threshold_are_replaced_by_compaction_cards` |
| 그룹은 코드가 시간순 연속 구간으로 분할(전 항목 정확히 1회) | `::test_compaction_groups_cover_every_selected_item_in_order` |
| 카드 회차 좌표 = 그룹의 대표(최신) 회차를 **코드가** 스탬프(P11) | `::test_compaction_cards_carry_a_code_stamped_representative_episode` |
| 카드도 그 블록의 항목 스키마를 만족(별도 형태 신설 0) · 07은 좌표 없음 | `::test_compaction_cards_satisfy_the_block_item_schema`·`::test_world_memo_cards_carry_no_episode_axis` |
| 대상 밖 블록·필러 오버레이 레인은 압축하지 않는다 | `::test_non_prose_block_is_not_driven_for_compaction`·`::test_filler_overlay_lane_is_not_compacted` |
| 능력 설명 압축 — 임계 초과 행만 압축·실패/무단축/미주입은 원문 유지 | `::test_overlong_ability_descriptions_are_compressed_and_short_ones_kept` |
| 능력 압축 프롬프트 성분은 능력표 뷰 해시에만 실린다 | `::test_ability_compress_prompt_joins_only_ability_view_hash_components` |
| 압축 실패(카드 개수 위반) → 뷰는 raw 상한 폴백(뷰 격리 아님) | `::test_compaction_failure_falls_back_to_the_capped_raw_items` |
| 누출 게이트 폐기 → raw 폴백 · 폐기분 미영속(재사용 부활 금지 C-1) | `::test_leaked_cards_are_discarded_and_the_raw_items_stay`·`::test_discarded_cards_are_not_persisted_for_reuse` |
| 압축 경계 미주입 = 상한까지 잘린 원문(fail-safe) | `::test_view_without_a_summary_client_keeps_the_capped_raw_items` |
| 카드 없이 조립된 판은 카드가 서는 순간 낡음이 된다(굳은 뷰 해소 경로) | `::test_a_view_assembled_without_its_card_goes_stale_once_the_card_exists` |
| 같은 버전의 본문 교체도 해시가 본다(참조에 실재 지문 포함) | `::test_a_card_rewritten_at_the_same_version_also_goes_stale` |
| C-1 이중 게이트 — 압축 게이트가 못 보는 표기를 gate①이 마스킹 | `::test_cards_are_masked_by_the_gate_the_compaction_gate_cannot_see` |
| localize 자동 적용 — ko 뷰 카드가 문자열 리프 경로로 번역된다 | `::test_cards_are_translated_on_the_ko_view` |
| 근거 **항등**(재현 아님) — 압축 입력 = 뷰가 실을 항목 전량 | `::test_compaction_input_is_exactly_the_items_the_view_carries` |
| 재사용(content-addressed) — 같은 버전이면 LLM 콜 0 · 두 언어 뷰가 카드 한 장을 함께 싣는다 | `::test_cards_are_reused_when_the_content_version_matches`·`::test_both_language_views_carry_the_one_card_the_stage_produced` |
| 재사용 미스 — **항목 상한 변경**·압축 세대 상향(스테일 카드 차단 FM-7) · 압축 프롬프트 손질만으로는 다시 만들지 않는다(제조법) | `::test_cards_regenerate_when_the_item_cap_changes_the_selection`·`::test_cards_regenerate_when_the_compaction_generation_rises`·`::test_cards_are_reused_when_only_the_compact_prompt_changes` |
| 입력 해시 정합 — 프리픽스가 생산 전 카드 id를 담고 조립 해시와 일치(임계 미만 뷰 포함) | `::test_prefix_hash_matches_the_assembled_hash_for_a_compacted_view`·`::test_prefix_hash_matches_for_a_view_below_the_compaction_threshold` |
| 항목 상한 변경이 재물질화 트리거(해시 성분 = 항목 단위 서명) | `::test_item_cap_change_is_a_rematerialize_trigger` |
| 성분↔규칙 1:1 — 다른 뷰의 카드 생산이 이 뷰 해시를 흔들지 않는다 | `::test_other_views_cards_do_not_disturb_this_view_hash` |
| 계약 원복 — 요약 문단 슬롯은 거부된다(SD-47 철회) | `::test_prose_contracts_reject_the_withdrawn_summary_slot` |
| 재수리 라우팅 전환 — 충실성 지적 = 카드 → raw 복원 | `test_harness_wiring.py::test_faithfulness_finding_restores_the_raw_items_over_the_cards` |
| 압축이 없는 뷰에는 복원 도구를 달지 않는다(정상 배열 파괴 경로 차단) | `::test_a_view_without_compaction_has_no_restore_tool_to_misfire` |
| 계약 개정이 추출 어휘로 새지 않는다(카드 = 코드 소유 산출) | `test_block_payload_schema.py::test_payload_schema_matches_the_golden_vocabulary`·`::test_payload_schema_omits_code_owned_fields` |
| 컴포지션 루트 배선(EN-first) — 압축 경계는 원어 조립에 · 번역 노드는 원어 뒤 · 두 노드가 같은 저장소 | `test_pipeline_assembly.py::test_materialize_receives_the_summary_client_from_the_root`·`::test_materialize_plans_only_the_source_language`·`::test_the_translate_stage_reads_where_materialize_writes`·`::test_the_translate_stage_runs_after_materialize` |
| 저장·조회 브리지 — 블록요약 왕복 · 소유 밖 종류 쓰기 거부 | `test_store_bridge.py::test_view_bridge_round_trips_a_block_summary`·`::test_view_bridge_refuses_to_write_summary_kinds_it_does_not_own` |
| 압축 산출 형태 — 그룹당 카드 1장 · 개수 위반·누출 폐기 | `tests/pipeline/process/test_summary.py::test_compact_block_turns_item_groups_into_one_card_each`·`::test_card_count_mismatch_is_a_compaction_failure_not_a_partial_view`·`::test_leaked_card_prose_is_discarded_by_the_name_union_gate` |
| 카드 응답 경계 — structured output·그룹 순서·파싱 실패 = 압축 실패 | `tests/pipeline/process/test_llm_bindings.py::test_compact_cards_uses_the_structured_boundary_and_keeps_group_order`·`::test_malformed_card_response_yields_no_cards_instead_of_a_guess` |
| 관련도 값 원천 단일화 — process 섹션에 관련도 파라미터가 없다 | `tests/pipeline/process/test_config.py::test_load_process_config_has_no_relevance_params` |

## 구조화 블록 노출 상한 · 06 방영 범위 (SD-54 ②)

프로즈 3블록은 압축이 맡지만 나머지 블록에는 압축할 산문이 없다 — LLM 무관여 결정적 절단이고 값은
전부 config다. 06은 노출 규칙 자체가 다르다 — 경계 회차가 **방영 범위(첫 회차~마지막 회차) 안에 든 곡만**
싣고(범위 안 생략 회차는 구분하지 않음), OP → ED → 그 밖, 같은 종류 안에서는 첫 등장 회차 **내림차순** + 상한 M.
원천은 전량 보존이라 상한을 올리면 다음 물질화에서 더 실린다.

| 케이스 | 테스트 |
|---|---|
| 08 전투 최신 N건 · 값은 config(코드 기본값 0) | `test_view_limits.py::test_battle_record_keeps_only_the_most_recent_cards`·`::test_battle_limit_comes_from_config_not_from_code` |
| 09 추론보드 = 열별이 아닌 **4열 합계** 상한 · 라운드로빈 · 열별 최신 · 미만은 무변경 | `::test_deduction_board_bounds_the_total_across_columns_not_each_column`·`::test_deduction_board_keeps_the_newest_entries_of_each_column`·`::test_deduction_board_under_the_total_is_untouched` |
| 10 능력표 행 수 통제 = 관련도 delta 상한 하나(별도 구조화 상한은 사문이라 제거) | `::test_ability_table_rows_are_bounded_by_the_relevance_delta_cap` |
| 02 관계도 = 최근 창 인물 + 1-hop 목표 | `::test_relation_graph_seeds_the_recent_window_and_fills_with_one_hop` |
| 02 목표는 hard cap이 아니다(최근 창 인물 초과 시 자르지 않음) | `::test_relation_graph_target_is_not_a_hard_cap_for_recent_window_characters` |
| 02 최근 창 인물 0 → 최신 회차 인물 폴백(빈 관계도 금지) | `::test_relation_graph_falls_back_to_the_latest_episode_when_the_window_is_empty` |
| 06 첫 등장 회차 내림차순 + 상한 M · 06만 역순 · 원천 보존 | `::test_music_releases_are_ordered_newest_first_and_capped`·`::test_music_ordering_is_the_only_block_that_runs_newest_first`·`::test_music_source_rows_are_preserved_so_raising_the_cap_shows_more` |
| 06 그 회차 방영 범위 — 범위 끝이 지난 곡은 빠진다 · OP → ED 순 · 범위 안 생략 회차도 그 곡을 싣는다 · 어느 범위에도 안 드는 회차는 빈 배열(계약 통과) · 범위 끝 없는 곡은 남는다 · 범위 필드는 게시본에 없다 · 출처 정렬 실패 시에도 최신을 남긴다 | `::test_music_view_keeps_only_songs_whose_range_contains_the_episode`·`::test_music_view_lists_the_opening_before_the_ending`·`::test_music_range_skips_inside_a_range_are_not_distinguished`·`::test_music_view_is_empty_on_an_episode_no_song_range_covers`·`::test_music_song_without_a_range_end_stays_listed`·`::test_music_range_field_does_not_leak_into_the_published_view`·`::test_music_cap_keeps_the_newest_songs_when_the_sources_cannot_be_aligned` |
| 절단 후에도 계약 통과(meta 카운트 = 절단 후 값) | `::test_capped_views_still_satisfy_their_contracts` |
| 타임라인 카테고리 축 부재 → 카테고리별 상한 **미적용**(축 신설 금지) | `::test_timeline_has_no_category_axis_so_the_per_category_cap_is_not_applicable` |

## 시즌 요약 길이 상한 (SD-54 ④)

03 `summaryDescription`이 회차 요약을 승계한 장문이 되는 경로를 닫는다 — 프롬프트 문면에 상한을
렌더하고(값은 config) 산출을 **결정적으로** 다시 검증한다. 위반 = 재호출 K회 → 격리. 자르지 않는다.

| 케이스 | 테스트 |
|---|---|
| 문장 수 초과 = 재호출 소진 후 격리(over_length) | `tests/pipeline/process/test_summary.py::test_season_summary_over_the_length_cap_is_isolated_after_retries` |
| 재호출이 상한을 만족하면 그 산출을 쓴다(격리는 소진 후에만) | `::test_season_summary_retry_accepts_the_first_compliant_output` |
| 자수 축은 문장 수와 독립(한 문장 장문이 빠져나가지 않는다) | `::test_season_summary_char_cap_is_enforced_independently_of_sentence_count` |
| 상한 값이 프롬프트 문면에 렌더된다(코드 상수 아님) | `tests/pipeline/process/test_llm_bindings.py::test_season_prompts_carry_the_configured_length_cap` |
| 상한 재튜닝이 요약 재생성 트리거(config-only 변경 스테일 방지) | `tests/pipeline/process/test_config.py::test_load_process_config_reads_all_operational_params` |

## 비인물 수기 사전 채널·의미역 버킷 (SD-46)

실검수 실측: `term_ko_sources`가 프로덕션에서 무조건 빈 맵 2개를 반환해 비인물 KO 표기 25건이 전량 LLM
직행(수기 사전 채널 배선 자체가 부재)·같은 개념의 표기 분열(위대한 항로/그랜드 라인·레드 라인/레드라인)
수렴 채널 부재·의미역 번역이 음차 버킷에 혼입돼 결정적 단계 승급률(MON-5)이 무의미.

| 케이스 | 테스트 |
|---|---|
| 수기 사전이 계층 최우선 — LLM·ko.wikipedia 정확 키를 모두 이긴다 | `tests/pipeline/process/test_glossary.py::test_manual_dict_wins_over_llm_translation`·`::test_manual_dict_wins_over_ko_wikipedia_exact_key` |
| 표기 분열 수렴 — 분리자·대소문자 변형이 한 등재로 대조된다 | `::test_manual_dict_converges_separator_variants_of_the_same_surface`·`tests/test_store_bridge.py::test_manual_dictionary_key_converges_separator_variants_on_reregistration` |
| 의미역·음차 버킷 분리(결정적 골격 판정) + LLM 자기신고 정정 | `tests/pipeline/process/test_glossary.py::test_semantic_bucket_separates_meaning_translation_from_transliteration`·`::test_semantic_flag_is_corrected_by_the_deterministic_skeleton_check`·`::test_match_term_semantic_ability_skips_reverse_romanization_low_confidence` |
| FM-2 가드 유지 — 음차 신고 + 골격 불일치는 기각(의미역 우회로 부재) | `::test_the_output_is_taken_regardless_of_how_the_model_labelled_it` |
| 사전 유래 행은 검수 큐 밖(사람 권위 = exact-match) | `::test_manual_dict_entries_stay_out_of_the_review_queue` |
| SD-14 보호 예외 — 사전 유래분만 넘어서고 LLM 재생성은 못 넘는다 | `::test_manual_dict_entry_overrides_manual_protection_but_llm_entry_does_not`·`tests/pipeline/process/test_node.py::test_node_dictionary_registration_reaches_an_already_corrected_entry`·`::test_node_glossary_regeneration_preserves_manual_corrected_entries` |
| 폐용 표기 승계 — 밀려난 표기 적재·이력 보존·현 표기 배제 | `tests/pipeline/process/test_glossary.py::test_carry_superseded_loads_the_displaced_spelling_for_gate_two_replacement`·`::test_carry_superseded_keeps_history_without_loading_llm_spelling_churn`·`::test_carry_superseded_never_lists_the_current_spelling` |
| 읽기 배선 실조회(프로덕션 빈 맵 해소) · ko.wikipedia 축은 범위 밖 | `tests/test_store_bridge.py::test_term_ko_sources_reads_the_registered_manual_dictionary` |
| 정규화 결과가 빈 표면은 등재 거부(유령 행) | `::test_manual_dictionary_rejects_a_surface_that_normalizes_to_nothing`·`tests/contract/test_manual_term_surface.py::test_manual_term_table_rejects_a_surface_that_normalizes_to_nothing` |
| 완결도 마커 2축 — 사전 등재가 재실행 발화(로스터 부재 작품 포함)·레거시 마커 의미론 유지 | `tests/pipeline/process/test_node.py::test_node_glossary_rerun_is_required_after_a_dictionary_registration`·`::test_node_dictionary_registration_reruns_glossary_even_without_a_roster`·`::test_node_legacy_glossary_marker_keeps_the_previous_completeness_semantics`·`::test_node_transient_roster_failure_does_not_rerun_glossary_and_downgrade_display` |
| 사전 소비 우선순위(노드 경로) — 등재 표기가 LLM 산출을 대체 | `::test_node_glossary_consumes_the_manual_dictionary_ahead_of_the_llm` |
| 표기 실 변경만 재물질화 트리거(멱등 재기록·미확보는 알리지 않는다) | `tests/test_store_bridge.py::test_glossary_write_notifies_the_ledger_only_when_the_spelling_actually_changes`·`::test_glossary_write_of_an_unresolved_spelling_is_not_a_trigger` |
| 등재 → 재실행 → gate② 교체 → 재물질화 트리거 전량 관통 | `tests/test_pipeline_assembly.py::test_manual_dictionary_registration_reaches_gate2_and_triggers_rematerialization` |
| 쓰기 계약 ⑤ — 생산자 위임 upsert·교정 재등록·거부 규칙(actor·비공백·미배선) | `tests/contract/test_manual_term_surface.py::test_register_manual_term_upserts_through_the_producer_store`·`::test_reregistering_the_same_surface_is_the_correction_path`·`::test_register_manual_term_rejects_empty_inputs`·`::test_register_manual_term_requires_an_actor_for_audit`·`::test_register_manual_term_refuses_when_the_backing_surface_is_unwired` |
| 0044·0045 DDL — 정규화 키 축·CHECK·match_stage 어휘 3중 일치·0012 불변·계약 함수 속성 | `tests/test_migration_manual_dict.py` 전량 |
| 라이브(`-m pg`) — 계약 함수 왕복·생성 열 ↔ 파이썬 정규화 정합·SQL 거부·신규 버킷 적재·admin 롤 실행 | `tests/contract/test_manual_term_surface.py::test_contract_function_registers_and_corrects_in_one_surface`·`::test_generated_surface_key_matches_the_python_normalization`·`::test_contract_function_rejects_contract_violations_at_sql`·`::test_glossary_entry_accepts_the_two_new_match_stages`·`::test_admin_role_executes_the_registration_without_raw_grant` |
## 추출 안전조치 — 실질 공백 delta·fold 키 규약·06 선택 가드·출력 언어 (SD-42·43·44)

| 단정 | 테스트 |
|---|---|
| 빈 음악 배열은 스키마를 통과하지 못한다(하한 1) + 곡 1건 상한(주제어 단일성) | `test_block_payload_schema.py::test_music_payload_carries_exactly_one_song_per_delta` |
| `{"music": []}` 파싱 거부 · 공백 주제어 거부 | `test_extract_schema.py::test_parse_extraction_rejects_empty_music_array`·`::test_parse_extraction_rejects_blank_topic_word` |
| 빈 회차 요약 조각 배열은 스키마를 통과하지 못한다(하한 1 — 작품 17 47화 실측) | `test_block_payload_schema.py::test_episode_summary_payload_requires_at_least_one_summary_piece` |
| 회차 요약 빈 조각 · 빈(공백) 리드 문단 파싱 거부 | `test_extract_schema.py::test_parse_extraction_rejects_episode_summary_without_summary_pieces`·`::test_parse_extraction_rejects_episode_summary_with_blank_synopsis` |
| 하한 전에 빈 본문으로 저장된 회차 요약 판은 산출물 없음 → 다음 잡이 그 단위만 다시 뽑는다(채워진 판·다른 블록은 그대로) | `test_extract_node.py::test_exists_treats_an_episode_summary_without_body_as_missing`·`::test_exists_keeps_a_filled_episode_summary`·`::test_exists_ignores_the_summary_body_rule_on_other_blocks` |
| 빈 payload가 '성공'하던 경로가 **재호출 K회 후 격리**로 간다(FM-4 폐쇄) | `test_extract_pure.py::test_extract_block_isolates_empty_music_payload_after_retries` |
| 비인물 7블록은 주제어 필드를 지정한다(경로 또는 요약 계열 상수) · 인물 3블록엔 없다 | `test_block_payload_schema.py::test_topic_key_blocks_designate_exactly_one_topic_source`·`::test_entity_key_blocks_have_no_topic_source` |
| 지정된 주제어 필드는 유도 스키마에서 필수가 된다(계약에서 선택이어도) | `::test_designated_topic_field_is_required_in_the_derived_schema`·`::test_topic_word_is_readable_from_a_filled_payload` |
| 요약 계열 주제어는 고정 상수(회차 축은 delta 체인이 가진다) | `::test_topic_word_of_summary_blocks_is_a_stable_constant` |
| 하한 없는 주제 키 블록의 빈 배열은 **의미 검증 층**에서만 걸린다(문면 확정 대기) | `::test_unbounded_topic_blocks_reject_empty_arrays_only_at_the_semantic_layer` |
| 주제 키 형식 `{작품ID}:{블록}:{주제어 슬러그}` · 종류 성분 부재(인자에 `entity_kind` 없음) | `test_registry_minting.py::test_mint_topic_key_uses_the_block_as_the_middle_segment`·`::test_mint_topic_key_ignores_the_llm_entity_kind_axis` |
| 같은 주제어 → 같은 키(분열 0) · 블록이 다르면 다른 키 · 스냅샷 경유 재사용 관측(P10·EV-6) | `::test_mint_topic_key_same_topic_yields_same_key_across_blocks_and_extractions`·`::test_mint_topic_key_reports_reuse_when_the_snapshot_already_has_it` |
| 주제 키에는 격리 ID 형태가 없다 · 두 키 계열의 어휘가 겹치지 않는다 | `::test_mint_topic_key_has_no_isolation_form`·`::test_topic_keys_never_collide_with_entity_keys` |
| 추출 경로 — 음악 delta가 어떤 `entity_kind`를 달아도 키가 하나로 모인다(실측 파손 회귀) | `test_extract_pure.py::test_extract_block_topic_key_ignores_the_llm_entity_kind`·`::test_extract_block_mints_a_topic_key_for_a_non_person_block` |
| 주제 키는 엔티티·표시명을 등록하지 않는다(엔티티 의미론 비적용) | `::test_extract_block_topic_key_registers_no_entity_or_name` |
| 블록→종류 결정적 매핑 위반 = 의미 검증 실패(격리 경로) · 매핑 종류는 통과 | `test_extract_schema.py::test_parse_extraction_rejects_entity_kind_outside_the_block_mapping`·`::test_parse_extraction_accepts_the_mapped_entity_kind` |
| 주제 키 블록엔 종류 매핑이 없다(파싱은 종류 값과 무관) | `::test_parse_extraction_accepts_any_entity_kind_on_topic_key_blocks` |
| 06 원천 2채널 중 하나가 켜져야 배선(무관 토글 불통과) · 축 등재 시 설정으로 켜진다 | `test_block_prereq.py::test_music_block_needs_one_of_the_two_song_source_toggles`·`::test_registered_source_key_turns_the_block_on` |
| 06을 고른 온보딩은 **실행 0**으로 명시 거부(failed 행+사유) · 정상 선택은 통과 | `::test_onboarding_with_an_unwired_block_is_rejected_before_any_step_runs`·`::test_onboarding_without_the_unwired_block_still_runs` |
| 증분은 이 가드 대상이 아니다(선택 집합을 정하는 자리 = 온보딩) | `::test_increment_is_not_guarded_by_the_block_prerequisite` |
| payload 한글 = 언어 드리프트 격리(사유 분리) · 원어 병기 형태도 격리 | `test_extract_grounding.py::test_validate_grounding_isolates_delta_whose_payload_carries_korean`·`::test_validate_grounding_isolates_korean_annotation_beside_the_original_name` |
| 영어 본문·가나 원어 표기는 통과 · reasoning 한국어는 판정 대상 아님(P8) | `::test_validate_grounding_keeps_english_payload_with_non_korean_scripts`·`::test_validate_grounding_ignores_korean_in_reasoning` |
| 부분 드리프트는 그 delta만 뺀다 / 전량 드리프트는 재호출 K회 → 격리 | `::test_validate_grounding_drops_only_the_drifted_delta_when_others_are_clean`·`test_extract_pure.py::test_extract_block_isolates_when_every_delta_drifts_into_korean` |
| 드리프트 건수는 관측 카운터로 남는다(조용한 드롭 0 — 노드가 마커 승격) | `test_extract_pure.py::test_extract_block_counts_partial_language_drift_without_isolating` |
| 프롬프트에 출력 언어 고정 문구 실재 + 그 문구가 실제 콜의 system에 실린다 | `test_extract_call.py::test_extraction_prompt_is_the_system_message_of_the_call` |

## 비인물 용어 표기 축 — 스윕 승격·엔티티 비의존 글로서리 행·gate② 통합 (SD-49)

| 단정 | 테스트 |
|---|---|
| 용어 행 키 = 예약 네임스페이스 `{작품ID}:term:{정규화 표면}` · 분리자 변형 수렴 | `tests/pipeline/process/test_glossary.py::test_term_entity_id_folds_separator_variants_into_one_reserved_key`·`::test_build_sweep_term_entries_folds_variant_surfaces_into_a_single_row` |
| 스윕 후보 → 행 승격(비인물 고정·노출 빈도 축 공유) | `::test_build_sweep_term_entries_promotes_candidates_as_non_person_rows` |
| 표기 확보 = 비인물 KO 계층 그대로(수기 사전 최우선 → LLM 의미역 버킷) | `::test_build_sweep_term_entries_takes_the_manual_dictionary_first`·`::test_build_sweep_term_entries_records_the_semantic_bucket_without_a_dictionary` |
| 표기 미확보 후보는 행이 아니다(해시만 움직이는 무증상 스테일 차단) · 사전 등재 시 같은 후보가 행이 된다 | `::test_build_sweep_term_entries_skips_candidates_without_a_secured_spelling` |
| 주제어 보조 원천 — 문장형 배제 규칙 · 저빈도 주제 표면 합류 · 엔티티 키·미실증 표면 배제 | `::test_is_term_shaped_topic_rejects_sentence_shaped_topics`·`::test_sweep_topic_terms_admits_a_low_frequency_topic_surface`·`::test_sweep_topic_terms_skips_entity_fold_keys_and_unattested_surfaces` |
| 후보 목록 = 스윕 ∪ 주제어(중복 없음) · 레지스트리 표면 배제 | `::test_collect_term_candidates_unions_both_sources_without_duplicating`·`::test_collect_term_candidates_excludes_registry_surfaces` |
| 노드 경로 — 승격 왕복(사전 有/無)·재실행 멱등·재수집이 수기를 안 덮는다 | `tests/pipeline/process/test_node.py::test_node_glossary_promotes_a_swept_term_to_an_entity_independent_row`·`::test_node_glossary_term_row_prefers_the_registered_manual_dictionary`·`::test_node_glossary_term_row_rerun_is_idempotent_and_keeps_the_manual_dictionary` |
| 완결도 3축 — 신규 용어에 재진입·등재 후 수렴 · 표기 미확보에도 수렴(영구 미완결 0) | `::test_node_exists_glossary_false_on_a_new_term_without_a_new_entity`·`::test_node_exists_glossary_converges_even_when_the_spelling_stays_unsecured` |
| 마커 문면 — 행이 생긴 후보만 「등재」·미확보 후보는 「표기 미확보」(subject 키 동일) | `::test_node_term_marker_detail_distinguishes_promoted_from_unsecured_candidates` |
| 인물 경로·마스킹 표면 불변(용어 행은 이름 노출 정책 무관) | `::test_node_term_rows_leave_the_name_policy_surfaces_untouched` |
| gate② 자동 탑재 — ko 뷰 결정적 교체·EN 뷰 미오염·폐용 표기 동승 | `tests/test_store_bridge.py::test_term_row_rides_the_gate_two_replacement_channel_on_the_ko_view_only`·`::test_term_row_superseded_spelling_also_rides_the_ko_replacement_channel` |
| 0048 DDL — 예약 네임스페이스 비충돌·비인물 고정·유령 키 금지·0012 불변·뷰 개정 불요 근거 | `tests/test_migration_term_row.py` 전량 |
| 라이브(`-m pg`) — 용어 행 왕복·검수 큐 노출(뷰 개정 불요)·0048 CHECK 2종 | `tests/contract/test_pg_pipeline_stores.py::test_process_entity_independent_term_row_round_trips_and_reaches_the_review_queue`·`::test_process_term_row_marked_as_person_is_rejected_by_the_schema`·`::test_process_term_row_with_an_empty_surface_key_is_rejected_by_the_schema` |

## 곡 목록 원천 — 위키 카탈로그 수집 축 + 수기 등록 채널 (SD-45)

| 단정 | 테스트 |
|---|---|
| 실 위키텍스트 골든 — OP/ED 절의 **첫 표**만 읽고 29·23행을 낸다 | `test_music_catalog.py::test_catalog_reads_both_opening_and_ending_tv_tables` |
| 실검수 정답 2곡(`We Are!`/Hiroshi Kitadani·`Memories`/Maki Otsuki)이 그대로 나온다 | `::test_catalog_first_rows_match_the_measured_answer_for_episodes_one_to_three` |
| rowspan 펼침(OP 영어가수 25행·ED 원가수 2행) — 안 펼치면 범위가 가수 열에서 읽힌다 | `::test_rowspan_is_expanded_so_later_rows_keep_their_column_meaning` |
| 마크업 접기 — 파이프 링크·HTML 엔티티·명명 파라미터 틀(`lang=ja`)·외부 링크 | `::test_markup_is_unwrapped_into_plain_values` |
| 절 결손은 사실로 올린다 · 페이지 부재는 명시 실패(빈 성공 금지 P9) | `::test_missing_section_is_reported_instead_of_yielding_zero_songs`·`::test_unknown_page_is_an_explicit_failure` |
| 회차 범위 전개 — 다구간·en dash·개방(`1156-`)·단일 · 해석 불가는 None(발명 금지) | `::test_episode_range_is_folded_into_first_and_last_appearance`·`::test_unparsable_range_returns_none_instead_of_inventing_ordinals` |
| 정규화 격리-진행 3종(종류 어휘·범위 해석·축 밖) — 그 행만 빠지고 나머지는 산다 | `::test_normalize_catalog_isolates_bad_rows_with_markers_and_keeps_the_rest` |
| 같은 곡명이 OP·ED 양쪽에 있으면 한 행으로 수렴(더 이른 첫 등장 유지) | `::test_same_title_in_both_tables_collapses_to_the_earlier_first_appearance` |
| 위키 음악 표 재수집은 저장된 수집 행의 범위를 갈아 끼운다(방영 중 곡 닫기·범위 좁히기 — 범위 끝이 06 노출 기준) · 수기 행은 여전히 안 덮는다 · 회차 인포박스 채널은 합집합 유지 | `::test_catalog_recollection_replaces_the_stored_range_so_it_can_close_or_narrow`·`::test_authoritative_recollection_still_does_not_overwrite_a_manual_song` · `test_music_source_wiring.py::test_catalog_recollection_replaces_the_stored_range_of_a_collected_song` · `tests/contract/test_song_surface.py::test_postgres_store_authoritative_recollection_replaces_a_collected_range`(PG 동형) |
| 수기 우선 병합 — 재수집이 등록분을 덮지 않는다(SD-4 동형) · 등록 검증 3종 | `::test_manual_song_is_not_overwritten_by_recollection`·`::test_manual_registration_validates_like_the_contract_function` |
| delta 회차 좌표 = 첫 등장 회차 · 주제 키 민팅(SD-42) · provenance `collected`(0049) | `test_music_delta.py::test_song_delta_lands_on_the_first_appearance_episode_with_a_topic_key` |
| delta 하나 = 곡 하나(주제어 단일성) · 계약 슬롯 채움 · 인용 없음(줄거리 라인 아님) | `::test_each_delta_fact_carries_exactly_one_song_with_contract_slots` |
| 곡 사실에 범위 끝(`lastEpisode`, 개방 범위 null)이 실린다 · 범위 끝만 바뀌어도 새 버전(그 곡의 뷰 재생성) | `::test_song_fact_carries_the_range_end_so_the_view_can_drop_finished_songs`·`::test_changing_only_the_range_end_appends_a_new_version` |
| 재append 멱등(체인 무증식) · 값 변경만 새 버전 + 나머지 사실 보존(P2) | `::test_reappending_the_same_songs_is_idempotent`·`::test_changed_song_appends_a_new_version_and_keeps_the_other_facts` |
| 같은 fold 키를 낸 두 자산 행은 마커로 올린다(조용한 소실 금지) | `::test_songs_sharing_a_fold_key_are_reported_instead_of_silently_dropped` |
| 수기 등록분도 같은 결정론 delta 경로 · 레인 스탬프는 축 유래(P11) | `::test_manual_and_collected_songs_share_the_same_delta_path`·`::test_lane_stamp_comes_from_the_axis_not_from_the_song` |
| **링크 트랙 접속** — 1~3화 2곡이 카탈로그로 흐르고 `song_link` 행이 생긴다 | `::test_delta_song_catalog_feeds_the_link_track_for_episodes_one_to_three`·`::test_song_link_rows_are_created_from_the_deterministic_catalog` |
| 원천 미배선 작품은 카탈로그가 비어 링크 수집이 0콜로 지나간다 | `::test_link_track_sees_nothing_when_no_song_source_is_wired` |
| 프로파일 설정 작품만 수집 · 미설정은 무마커 정상 스킵 · 설정됐는데 0건은 마커 | `test_music_source_wiring.py::test_catalog_is_collected_only_for_works_with_a_music_profile`·`::test_work_without_a_music_profile_skips_collection_without_a_marker`·`::test_configured_profile_that_yields_nothing_raises_a_marker` |
| 재학습이 음악 설정을 비우지 않는다(06 조용한 0 회귀 차단) | `::test_relearning_the_plot_profile_does_not_clear_the_music_setting` |
| 자산 upsert 멱등 + 수기 우선 | `::test_store_upsert_is_idempotent_and_keeps_manual_rows` |

### 회차 인포박스 곡 칸 — 위키가 곡을 싣는 세 형태 (24개 위키 실측)

| 단정 | 테스트 |
|---|---|
| 줄거리를 감싼 틀(`{{Full Synopsis|Full Synopsis = 전문}}`)은 인자 본문으로 펼친다 · 헤딩 없이 도입부에 놓인 틀도 후보 · 「Full Synopsis」 절이 짧은 「Synopsis」를 이긴다 · synopsis 아닌 틀·인자 없는 틀은 종전대로 지움 — 강철의 연금술사 실측 | `test_http_transports.py::test_plot_prose_unwraps_a_full_synopsis_template_under_the_synopsis_heading`·`::test_plot_prose_takes_a_synopsis_template_placed_before_any_heading`·`::test_plot_prose_reads_a_full_synopsis_heading_over_the_short_synopsis`·`::test_plot_prose_still_drops_templates_that_are_not_synopsis_containers` |
| 작품을 고르면 번호 → 문서 대응도 그 작품으로 좁힌다(줄거리가 남의 작품 문서에서 오지 않음 · 고른 목록 밖 제목을 제목 번호로 되살리지 않음 · (문서명, 번호) 짝 단위라 같은 문서를 다른 번호로 가리키는 별칭 리다이렉트도 빠짐) · 번호 대조는 정수 표기만(「2β」 문서가 2화 자리를 집지 않음) | `test_http_transports.py::test_restricted_discovery_reads_plots_from_the_chosen_series_pages`·`::test_restricted_discovery_does_not_revive_other_series_pages_by_title_number`·`::test_restricted_discovery_drops_a_redirect_that_gives_a_chosen_page_another_number`·`::test_episode_lookup_ignores_a_special_that_shares_the_leading_number` |
| 자기 본문이 빈 줄거리 절은 하위 절 본문을 쓴다(같거나 높은 레벨의 다음 헤딩까지 · 하위 절 제목 제외 — 스파이패밀리 두 이야기 회차 빈-plot 오판정) · 하위 절 후보는 형제 헤딩에서 끝난다 · 자기 본문이 있는 절은 종전 그대로 | `test_http_transports.py::test_plot_prose_keeps_the_subsections_of_a_two_story_episode`·`::test_plot_prose_of_a_nested_candidate_ends_at_its_own_level`·`::test_plot_prose_with_its_own_prose_does_not_absorb_trailing_subsections` |
| .ass 머리말(BOM 붙은 [Script Info]·Title:·; 주석)·Comment: 줄은 대사가 아니다 — Dialogue: 줄만 남는다(실측 한 파일 7줄 유입) | `test_http_transports.py::test_ass_header_and_comment_lines_are_not_dialogue` |
| UTF-16 바이트 순서 표시(리틀·빅 엔디언)로 시작하는 자막 본문은 UTF-16으로 읽는다 — 표시가 없으면 HTTP 클라이언트 해독 그대로(자막 .ass 24파일 실측: 기본 해독은 깨진 글자) | `test_http_transports.py::test_a_subtitle_body_with_a_utf16_mark_is_read_as_utf16`·`::test_a_text_body_without_a_utf16_mark_keeps_the_client_decoding` |
| 자막 큐(표시 시각·ASS 스타일·카라오케 태그)는 줄 목록과 같은 루프에서 1:1로 나온다 — SRT 여러 줄 큐는 시각·묶음을 나눠 갖고, ASS는 `\N`으로 이은 이벤트 하나가 줄·큐 하나, Comment·머리말은 둘 다 없다 · WebVTT의 시 없는 시각도 읽고, 못 읽은 시각은 비우되 줄은 남긴다 · 페처는 한 본문(UTF-16 포함)에서 줄과 큐를 함께 읽고 실패는 예외 · 어댑터는 큐를 주는 페처면 문서에 싣고(진단 문자열에는 안 실림) 아니면 줄만 | `test_http_transports.py::test_srt_cues_align_with_lines_and_a_two_line_cue_shares_its_time_and_group`·`::test_ass_cues_carry_time_style_and_karaoke_one_per_dialogue_event`·`::test_webvtt_cue_times_without_hours_are_read`·`::test_an_unreadable_cue_time_leaves_the_time_empty_but_keeps_the_line` |
| 출연 대조 — 라틴 분음 부호 접기(「commander Müller」→muller)·칭호 토큰 제거(「Pastor Nick」, 칭호뿐인 표면은 이름)·구어 가족 호칭(「Kenny no Ojii-san」)을 파생 항목으로 — 실측 진격거 3·4기 무매칭 3명 복구 | `test_cast.py::test_diacritics_titles_and_kin_entries_no_longer_block_real_name_matches` | — |
| 정책 표의 레지스트리 행 중 인물 엔티티만 표면을 가린다 — 능력·용어 표면(「Titan Throwing」·「Ring blade」)은 요약 누출 폐기를 부르지 않되, 노출 회차 조회는 모든 종류가 그대로(안전 union이 전투·능력 참조 회차를 읽는다) | `test_gates.py::test_non_person_registry_rows_give_reveal_but_never_mask_their_surface` | — |
| LLM 전송 — 500은 재시도(상한 소진 뒤 종결), 400은 즉시 실패 · 429/503 뒤 **공유 냉각**(다른 요청도 기다림, 500은 냉각 없음) · 응답 대기 상한은 용도 접두별 표(`timeout_seconds_by_purpose`, 가장 긴 접두 우선) · 응답 경계에서 NUL 제거 | `test_gemini_client.py::test_a_server_error_is_retried_then_recorded_as_terminal`·`::test_a_400_is_not_retried`·`::test_capacity_rejection_cools_down_every_following_request`·`::test_timeout_follows_the_call_purpose`·`::test_null_characters_are_stripped_at_the_response_boundary`·`test_llm_config.py::test_timeout_table_is_optional_and_keyed_by_purpose_prefix`·`::test_invalid_timeout_table_is_rejected` | — |
| jsonb 적재 전 문자열 리프의 NUL 제거(PostgreSQL `UntranslatableCharacter` — 실측 84화 추론 보드 추출 실패) | `test_store_pg_base.py::test_strip_nul_removes_null_characters_from_every_string_leaf`·`::test_json_value_wraps_a_nul_free_copy` | — |
| 글로서리 LLM 경계 실패(타임아웃·429)는 미확보가 아니라 일시 실패(`transient`) — 기존 표기를 지우지 않고 다음 잡이 재판정(실측: 용어 콜 13건 실패 → 한국어 뷰 375장 「정본 미확보」) | `test_glossary_transient.py::test_a_dead_boundary_is_transient_but_an_unresolved_answer_is_not`·`::test_a_transient_failure_keeps_the_previous_display` | — |
| 세로 항목(`pi-data` + `pi-data-value`)에서 곡을 읽는다 — 곡 칸 가진 위키 다수가 이 형태 | `test_http_transports.py::test_infobox_songs_read_the_vertical_item_layout_not_just_the_table` |
| gate② 옛 한국어 표기 교체는 **어절 경계**(한글 이웃이면 어절 안 — 「정말로」의 「말로」 불변)·어절 끝 조사는 새 표기 받침에 맞춤 · 원문(`source_text`)을 받으면 폐용 표기 행은 그 엔티티의 등재 원어가 원문에 있는 뷰에서만(실측 「말로 압박해」→「마를로」) | `test_gates.py::test_superseded_korean_notation_is_replaced_only_at_word_boundaries_with_particle_refit`·`::test_superseded_notation_needs_the_entity_in_the_source_when_source_is_given` | — |
| 정본 치환 — 정본과 마지막 음절(조사)만 다른 창은 어간+조사라 치환하지 않는다(실측 「Titans of→거인의」가 「거인이」 114장을 비문으로) · 진짜 적기 변형은 그대로 수렴 | `test_localize_canon.py::test_canonicalize_text_does_not_read_a_stem_plus_particle_as_a_spelling_variant` | — |
| 용어 후보 자격 — 끝 토큰(또는 관사 아닌 머리 토큰)이 기능어면 구가 잘린 조각이라 행이 되지 않는다(생성·회수 공유 술어) | `test_glossary_term_edges.py::test_function_word_edges_mark_truncated_phrases` | — |
| `data-source`가 없는 구식 위키테이블은 라벨 칸 다음이 값이다(블리치) | `::test_infobox_songs_read_the_legacy_label_and_value_table` |
| 풀네임 칸이 없는 위키는 두 글자 약어로 싣는다(오버로드 `OP`·`ED`) | `::test_infobox_songs_read_two_letter_abbreviations_when_spelled_out_fields_are_absent` |
| 같은 두 글자가 연출·작화감독인 위키가 있다(원피스 `Ed`·`Ad`) — 약어는 대문자만 곡 | `::test_lowercase_two_letter_fields_are_staff_credits_not_songs` |
| 우선순위 = 풀네임 → 약어 → 라벨 문면(무른 대조가 속성 대조를 이기지 않는다) | `::test_spelled_out_fields_win_over_the_weaker_fallbacks` |
| 칸 이름 변형(`Opening`·`opening`·`opening song`)은 같은 축이다 | `::test_infobox_song_field_names_vary_by_wiki_but_mean_the_same_axis` |
| 라벨은 곡명이 아니다(`<th>`·`pi-data-label` 오염 차단) | `::test_infobox_songs_never_carry_the_field_label_as_the_title` |
| 따옴표와 그 안쪽 공백을 벗긴다(원피스·봇치 더 록) | `::test_infobox_songs_strip_the_quotes_and_the_padding_inside_them` |
| 부재 표기(`N/A`·`None`·`—`·`TBA`)는 곡명이 아니다(진격의 거인 38화 엔딩) | `::test_infobox_song_absence_markers_are_not_song_titles` |
| 영상 주석은 벗기고 다른 녹음을 뜻하는 표기는 남긴다(`(modified animation)` vs `(Instrumental)`) | `::test_video_notes_are_stripped_but_track_variants_are_kept` |
| 곡 칸 없는 위키는 빈 목록이 정상이다(스파이 패밀리·귀멸) | `::test_infobox_without_a_song_field_is_an_empty_list_not_a_failure` |
| 칸 안에서 단락이 열린 곡 칸만 `<br>`을 「가수 - 곡명」으로 잇고 여는 단락은 공백이다 — 깨진 회차(나 혼자만 레벨업 13~20화)가 정상 회차(21~24화)와 글자까지 같은 곡명(세 형태 공통) · 단락만 열린 1~12화 칸은 종전 곡명 그대로(NBSP 유지) · 대시가 이미 있으면 겹치지 않음 · 따옴표·영상 주석·부재 표기는 종전 규칙 · 단락이 열리지 않은 칸은 종전과 글자까지 같아 `<br>`이 개행으로 남음(원피스 버전 표기·곡 나열, 리제로 85화, 죠죠 링크 뒤 주석, `<li>` 목록) · 전역 평문화는 그대로 | `::test_infobox_songs_rejoin_a_cell_broken_by_paragraph_and_line_break_into_the_one_line_spelling`·`::test_infobox_songs_keep_the_one_line_cell_as_before`·`::test_infobox_songs_keep_the_paragraph_cell_without_line_break_as_before`·`::test_infobox_song_cell_with_an_open_paragraph_folds_line_breaks_into_one_line`·`::test_infobox_song_cell_without_an_open_paragraph_keeps_line_breaks_as_before`·`::test_infobox_song_absence_marker_split_by_markup_is_still_absent`·`::test_plain_text_is_untouched_by_the_song_cell_rule` |
| 가드 판별식 = 음악 원천 구성 존재 — 토글 켜면 06 온보딩 통과(재발사 경로) | `::test_onboarding_with_music_block_passes_once_a_song_source_is_on`·`::test_manual_registration_alone_wires_the_block_for_a_wiki_without_a_music_table` |
| 원천 0이면 여전히 거부 | `::test_onboarding_with_music_block_is_still_rejected_without_any_song_source` |
| 쓰기 계약 ⑥ — 생산자 위임 upsert·교정 재등록·거부(actor·종류·범위·미배선) | `::test_contract_register_song_round_trips_into_the_asset_table`·`::test_contract_register_song_is_a_correction_when_called_again`·`::test_contract_register_song_rejects_missing_actor_and_bad_values`·`::test_contract_register_song_is_refused_without_the_backing_surface` |
| 0046·0047·0049·0050 DDL — 행 정체 = 곡명·CHECK 어휘·범위 제약·0010 불변·계약 함수 속성 | `tests/contract/test_song_surface.py` 정적 절 전량 |
| 라이브(`-m pg`) — 계약 함수 왕복·**SQL ↔ 파이썬 범위 해석 정합**·SQL 거부·PG 스토어 수기 우선·프로파일 JSONB 왕복 | `tests/contract/test_song_surface.py::test_contract_function_registers_and_corrects_in_one_surface`·`::test_sql_range_folding_matches_the_python_authority`·`::test_contract_function_rejects_contract_violations_at_sql`·`::test_postgres_store_round_trips_songs_with_manual_precedence`·`::test_postgres_store_round_trips_the_music_profile` |
| 프로덕션 조립 — delta 유래 카탈로그가 서면서 링크 트랙이 실제로 선다 | `test_production_provider.py::test_song_link_track_is_wired_from_the_delta_backed_catalog` |
| 결정론 append 단위와 06 LLM 추출 제외가 **같은 술어로 동기**(체인 충돌 차단) | `test_pipeline_assembly.py::test_music_unit_and_extract_exclusion_move_together` |
| 존재 검사(러너 2단 검증 ②)가 append와 같은 축 — 재실행 드리프트 마커 0 | `test_music_delta.py::test_existence_check_uses_the_same_axis_as_append` |

### 반증 라운드 회귀 — 자산 축소·표 구조·SQL 정합

| 단정 | 테스트 |
|---|---|
| 곡 삭제·카탈로그 비움이 뷰에서 사라진다(append-only 안의 철회 = 빈 버전) | `test_music_delta.py::test_song_removed_from_the_catalog_leaves_the_view`·`::test_emptying_the_catalog_clears_the_block` |
| 곡명 교정이 교체다(같은 곡 두 줄 방지) | `::test_retitled_song_replaces_the_old_key_instead_of_duplicating` |
| **회차 좌표 교정이 옛 체인을 비운다** — 미방영 곡의 경계 이전 노출 차단(게이팅 방향) | `::test_moving_a_song_to_a_later_episode_clears_the_earlier_chain` |
| 다른 경로(추출·보강) 사실은 결정론 경로가 지우지 않는다 | `::test_foreign_facts_on_the_same_chain_are_never_dropped` |
| fold 키 선점이 저장 어댑터 정렬 콜레이션에 종속되지 않는다 | `::test_plan_order_does_not_depend_on_the_store_iteration_order` |
| 자산이 있으면 토글이 꺼져도 06은 결정론 소관(LLM 덮어쓰기 차단) | `test_music_source_wiring.py::test_existing_song_assets_keep_the_deterministic_path_on_when_the_toggle_flips_off` |
| 틀 안 `|}`가 표를 끊지 않는다 · 중첩 표 행 미유입 · 빈 행이 열을 밀지 않는다 | `test_music_catalog.py::test_a_template_with_a_trailing_empty_parameter_does_not_end_the_table`·`::test_a_nested_table_does_not_leak_rows_into_the_outer_grid`·`::test_an_empty_row_does_not_shift_the_following_row_by_one_column` |
| 표기 틀 관례 2종(링크류 = 마지막 · 병기류 = 첫 파라미터) | `::test_display_text_templates_keep_the_first_positional_parameter` |
| 역전·0화·상한 초과·천단위 쉼표 범위는 자산 표에 닿기 전에 떨어진다 | `::test_degenerate_ranges_are_rejected_instead_of_reaching_the_asset_table` |
| `merge_song` 가환 + 개방 범위 우세(구간 합집합) | `::test_merge_song_is_commutative`·`::test_open_range_dominates_the_merged_end` |
| 프로파일 절 맵 정규 형태 · 빈 절 이름 = 미설정 | `test_music_source_wiring.py::test_profile_sections_are_stored_in_a_canonical_shape`·`::test_blank_section_name_is_not_a_configured_music_axis` |
| 라이브 — 공백 절단 파이썬 정합(같은 곡 1행) · 무동작 병합이 교정 시각을 안 민다 | `tests/contract/test_song_surface.py::test_whitespace_trimming_matches_python_so_one_song_stays_one_row`·`::test_no_op_merge_does_not_touch_the_correction_timestamp` |

### 곡명 원제 보전 · 곡 해설 표면(실검수 Q9·Q12)

| 단정 | 테스트 |
|---|---|
| 곡명은 카탈로그 원제다 — ko 레인 번역 제외(질의 재료·색인 대조 축) | `test_localize_field_guard.py::test_assembled_music_view_keeps_the_song_type_and_query_material` |
| 곡명·가수는 글로서리 표기 통일·이름 가림도 받지 않는다 — 사건명 용어 행(「Rumbling → 땅울림」)이 「The Rumbling」을 「The 땅울림」으로 바꾸고 링크까지 깨던 자리(진격거 한국어 76~94화) · 가려야 하는 다른 블록 이름 필드는 그대로 게이트를 탄다 | `test_localize_field_guard.py::test_korean_music_view_keeps_the_song_title_out_of_glossary_notation`·`::test_song_fields_are_skipped_by_both_gates`·`::test_name_fields_outside_music_still_go_through_the_gates` |
| 번역된 곡명은 링크 행 조회에 실패한다(승인해도 미반영) · 행을 찾으면 질의가 원제로 복원된다 | `test_song_link_projection.py::test_lookup_axis_is_the_catalog_original_title_so_a_translated_title_misses`·`::test_found_row_restores_the_catalog_title_for_the_fallback_query` |
| 조립 관통 — 원제 보전으로 승인 URL이 한국어 뷰에도 실린다(Q9×Q12 곱 지점) | `::test_approved_link_reaches_the_korean_view_because_the_title_stays_original` |
| 한국어 원문의 영어 번역본이 en 슬롯으로 함께 실린다 · 미번역 곡은 슬롯 부재 · 반대 방향(영어 원문의 한국어 번역본)은 미탑재 | `::test_a_korean_description_carries_its_english_translation_in_the_english_slot`·`::test_an_untranslated_korean_description_omits_the_english_slot`·`::test_an_english_description_never_carries_its_korean_translation` |
| 설명만 바뀌어도 새 delta 버전이 서고 재물질화가 따라온다 | `::test_changing_only_the_description_appends_a_new_delta_version` |
| 뷰 언어가 프로젝션 컨텍스트로 간다(언어별 본문 선택 축) · 계약 문면이 원제 규칙의 정본 | `test_store_bridge.py::test_projection_context_carries_the_view_language`·`test_song_link_projection.py::test_contract_text_is_the_authority_for_the_original_title_rule` |
| 미지 언어의 회차명 폴백 축은 원어(EN)다 — 한국어 폴백은 그 화면의 KO 오염 | `test_store_bridge.py::test_projection_context_falls_back_to_the_source_title_for_an_unknown_language` |
| 뷰 언어 선택 — 영어 원문은 ko 뷰에서 번역·en 뷰에서 원문, 한국어 원문은 ko 뷰에서 무번역 원문·미번역이면 en 뷰 빈칸 | `::test_english_description_is_translated_for_the_korean_view`·`::test_english_description_stays_verbatim_in_the_english_view`·`::test_korean_description_reaches_the_korean_view_without_a_translator_call`·`::test_an_untranslated_korean_description_leaves_the_english_view_blank` |
| **en 뷰 곡 해설 봉합** — 번역본이 en 뷰에 앉고, ko 뷰 원문 자리는 넘보지 않으며(번역 콜 0), 영어 원문의 ko 뷰는 정본 치환을 지난 레인 산출이다 | `::test_the_english_translation_fills_the_english_view`·`::test_the_english_translation_never_displaces_the_korean_original`·`::test_an_english_original_reaches_the_korean_view_through_the_localize_lane` |
| 내부 슬롯 2종은 어느 뷰에도 남지 않는다(`additionalProperties:false`) | `::test_the_internal_slots_never_reach_a_view` |
| 설명은 사람 축 — 재수집·재등재가 덮지 않는다(가환) | `::test_recollection_does_not_wipe_a_description_written_on_a_collected_song`·`::test_reregistering_a_described_song_keeps_the_description` |
| 계약 표면 — 설명 축만 쓰기·삭제 시 태그 동반·거부 4종(actor·언어·대상·미배선) | `::test_contract_describe_song_writes_only_the_description_axis`·`::test_contract_describe_song_clears_the_language_tag_when_emptied`·`::test_contract_describe_song_rejects_a_missing_actor_song_or_language`·`::test_contract_describe_song_is_refused_without_the_backing_surface` |
| 0092 DDL — 기본값·어휘 CHECK·설명↔태그 짝·설명 전용 감사 축·등재와 분리된 함수·검수 뷰 열 | `tests/contract/test_song_surface.py` 설명 정적 절 6종 |
| 콜에 원문·옮길 언어가 실리고 모델은 잡 설정 생성 티어 주입(코드 기본값 금지) | `::test_the_translation_call_carries_the_original_and_both_languages`·`::test_the_translation_model_role_is_the_generation_tier` |
| 멱등 — 이미 옮긴 곡은 콜 0 · 해설 없는 곡은 대상 아님 | `::test_an_already_translated_song_is_skipped_without_any_call`·`::test_a_song_without_a_description_is_never_a_translation_target` |
| 원문 재입력·삭제가 번역본을 무효화하고 그 곡을 다시 대상으로 세운다(낡은 번역 잔존 0) | `::test_rewriting_the_description_invalidates_the_translation_and_requeues_the_song`·`::test_deleting_the_description_leaves_no_orphan_translation` |
| 실패는 미번역 + 마커다(빈 번역 금지) · 저장 표면이 빈 값·원문 부재를 한 번 더 막는다 | `::test_a_failed_translation_stays_untranslated_with_a_marker`·`::test_a_blank_translation_is_refused_at_the_store_surface`·`::test_a_translation_is_refused_on_a_song_without_an_original` |
| 유닛은 작품 축 — 해설 있는 작품에만 서고, 실행 뒤 완결 판정 · 밖의 단위는 위임 | `::test_the_unit_is_planned_only_for_animes_that_have_a_description`·`::test_the_unit_runs_once_and_then_reports_itself_complete`·`::test_units_outside_the_lane_are_delegated_to_the_wrapped_node` |
| 검수 표면 언어별 2열 조립(원문/번역본) · 미번역은 반대쪽 빈칸 | `::test_the_review_queue_assembles_both_language_columns_from_one_original`·`::test_the_review_queue_puts_an_english_original_on_the_english_column`·`::test_an_untranslated_description_leaves_the_opposite_column_blank`·`::test_a_song_without_a_description_has_both_columns_blank` |
| 0107 DDL — 번역본 3열·짝/빈값/고아 CHECK·`describe_song` 무효화·뷰 언어별 2열·전문 교체 | `test_migration_song_description_translation.py` 정적 절 전량 |
| 라이브(`-m pg`) — 설명 축만 갱신·삭제·SQL 거부 5종·재수집 보존·검수 뷰 노출 | `tests/contract/test_song_surface.py::test_description_function_writes_only_the_description_axis`·`::test_description_function_clears_the_tag_when_the_text_is_emptied`·`::test_description_function_rejects_contract_violations_at_sql`·`::test_recollection_keeps_the_description_written_on_a_collected_song`·`::test_review_queue_exposes_the_description_to_the_admin_surface` |

## 실효 범위 준수 · 특별편 축 제외 · 회차 제목 오결합 (SD-55·56·58)

| 단정 | 테스트 |
|---|---|
| 1화 요청 = 회차 메타 1행(축은 전량 정규화 — 갭 판정 모수는 그대로) | `test_collect_scope.py::test_episode_meta_is_persisted_only_inside_the_effective_range` |
| 제목 자산의 「전 회차」는 진행도 게이팅 예외(D-22)지 잡 범위 예외가 아니다 | `::test_episode_title_assets_are_persisted_only_inside_the_effective_range` |
| 미해소 매핑 큐도 범위 안만 — 범위 밖 드롭은 건수로 관측(조용한 드롭 금지 P9) | `::test_mapping_queue_never_holds_episodes_outside_the_effective_range` |
| 준비 단계 범위 = 러너가 기록하는 실효 구간(plan 단위 min·max) — 갈리면 증분이 깨진다 | `::test_scope_matches_the_effective_range_the_runner_records` |
| 범위 확장 = 이어붙임 · 범위 축소가 앞 잡 산출을 지우지 않는다 · 동일 범위 재실행 멱등 | `::test_widening_the_range_appends_the_new_episodes_and_keeps_the_old_rows`·`::test_narrowing_the_range_does_not_delete_rows_from_a_wider_job`·`::test_rerunning_the_same_range_is_idempotent` |
| 범위 미지정 온보딩은 종전대로 전량(범위 준수가 기본 축소가 되면 안 된다) | `::test_unbounded_range_still_collects_everything` |
| 통산 0번 특별편은 축 밖 + 제외 목록에 사유·좌표로 남는다 | `test_axis_special_exclusion.py::test_zero_ordinal_special_is_routed_out_of_the_absolute_axis` |
| 제외 후 통산 1화 = 시즌 1의 1번째(사용자 실검수 지적의 직접 재현) | `::test_excluding_the_special_restores_the_in_season_numbering` |
| 과차단 금지 — 양수 통산 번호는 제목이 무엇이든 통산 축의 일원이다 | `::test_regular_episodes_are_never_classified_as_specials` |
| 시즌요약 구간 하한 = 1(FE 스키마 최소값 — `startEpNum=0` 격리 차단) | `::test_season_summary_span_lower_bound_is_one_after_the_exclusion` |
| 소급 정리 — 이전 잡이 남긴 0번 축·제목 자산을 준비 단계가 지운다(좌표 키 upsert는 못 덮는다) | `::test_prepare_purges_a_special_that_a_previous_job_left_in_the_axis` |
| 축 제외·범위 축소·매핑 미판정 건수가 verdict에 실린다(빈 성공 금지) | `::test_verdict_reports_the_exclusion_counts` |
| **오결합 0** — 같은 방영일 그룹에서 결합된 제목은 전부 그 회차의 제목이다 | `test_tmdb_air_date_group.py::test_same_air_date_group_never_binds_a_title_to_the_wrong_ordinal` |
| 다중 후보 그룹은 제목 축으로만 판정 — 못 가린 건만 큐(승자 발명 금지) | `::test_same_air_date_group_falls_back_to_the_title_axis_only` |
| 사유 구분 — 「방영일 중복으로 판정 불가」 ≠ 「후보 0」 ≠ 「통산 겹침」 | `::test_unresolved_air_date_group_is_queued_with_its_own_reason`·`test_assets.py::test_two_tmdb_episodes_on_one_ordinal_isolate_instead_of_overwriting` |
| 1:1 방영일은 종전대로 방영일 축이 결합 · 모호성은 그 날짜 그룹에만 걸린다 | `::test_single_candidate_air_date_still_binds_by_air_date`·`::test_air_date_group_is_grouped_per_date_not_globally` |
| 오제목 정정 경로 — 권위적 결측이 잘못 결합된 수집값을 지운다 · 수기는 그대로 | `test_anime_meta.py::test_authoritative_recollection_clears_a_wrongly_bound_collected_title`·`::test_authoritative_recollection_still_protects_manual_titles` |
| 모호 그룹 판정 모수 = **범위 밖 축 포함** — 잡 경계가 그룹을 끊어도 방영일 축이 되살아나지 않는다 | `test_tmdb_air_date_group.py::test_group_membership_counts_episodes_outside_the_job_range`·`test_collect_scope.py::test_a_range_ending_inside_an_air_date_group_binds_no_title_by_date` |
| 그룹 전원이 범위 밖 = 드롭 · 경계 그룹은 제목 축으로만 범위 판별(방영일은 근거 불가) | `test_tmdb_air_date_group.py::test_group_entirely_outside_the_range_is_dropped_not_queued`·`::test_boundary_group_uses_titles_only_to_decide_the_range`·`test_collect_scope.py::test_an_air_date_group_fully_outside_the_range_is_dropped_not_queued` |
| 권위적 결측 반경 = **이번 런이 실제로 다투다 못 가린** 그룹의 범위 내 통산뿐 | `test_tmdb_air_date_group.py::test_contested_ordinals_are_the_in_range_members_of_a_group_that_actually_failed` |
| 소스가 그 날짜에 아무 말도 안 한 런·그룹 없는 작품은 소거 미발동(비파괴 규칙 유지) | `::test_contested_is_empty_when_the_source_said_nothing_about_that_day`·`::test_contested_is_empty_when_no_air_date_group_exists`·`test_collect_scope.py::test_a_short_tmdb_response_never_erases_a_title_inside_an_air_date_group` |
| 축 캐시로 준비를 건너뛴 두 번째 잡도 상한이 새 잡을 따른다(실효 구간 ↔ 곡 상한 어긋남 차단) | `test_collect_scope.py::test_plan_refreshes_the_scope_when_the_axis_comes_from_the_cache` |
| 부실 TMDB 응답·방영일 잃은 위키 축이 확보된 제목을 지우지 않는다 | `test_collect_scope.py::test_a_short_tmdb_response_never_erases_already_collected_titles`·`::test_a_degraded_wiki_axis_never_erases_already_collected_titles` |
| 방영일 단독 후보와 제목 정확·유일 일치가 다른 회차면 **제목이 이긴다**(소스 방영일 오기 수용 · 처리 순서 무관) | `test_tmdb_title_over_air_date.py::test_exact_unique_title_wins_when_the_air_date_points_at_another_episode`·`::test_the_outcome_does_not_depend_on_the_source_order` |
| 제목이 아무 회차와도 안 맞으면 종전대로 방영일 결합 · 축 동명·소스 중복 제목은 방영일을 못 이긴다 | `::test_air_date_still_binds_when_the_title_matches_no_episode`·`::test_a_title_shared_by_two_axis_episodes_cannot_override_the_air_date`·`::test_a_title_repeated_on_the_source_side_cannot_override_the_air_date` |
| 이긴 제목의 회차가 이미 차 있으면 방영일 후보로 되돌아가지 않는다(겹침 큐) | `::test_a_taken_title_target_is_queued_instead_of_falling_back_to_the_air_date`·`::test_placeholder_source_titles_never_drive_the_title_rule`(「Episode N」 자리표시는 제목 축의 키가 아니다) |
| 방영일 하루 차이 단독 후보는 **2차 패스·정규 시즌만** 마지막 순위로 결합(방향 무관·관측 건수) · 양쪽 이웃·소스가 그 날짜를 쓰는 이웃·모호 그룹·범위 밖·시즌 0은 결합 안 함 · 제목 일치가 먼저(목록 순서 무관) | `test_tmdb_adjacent_day.py::test_a_lone_neighbouring_day_binds_when_nothing_else_matches`·`::test_the_direction_of_the_one_day_offset_does_not_matter`·`::test_neighbours_on_both_sides_are_never_chosen`·`::test_a_neighbour_whose_date_another_source_episode_owns_is_not_taken`·`::test_an_ambiguous_exact_date_group_does_not_fall_back_to_a_neighbour`·`::test_an_exact_title_match_still_comes_before_the_neighbouring_day`·`::test_a_neighbour_outside_the_job_range_is_not_bound`·`::test_a_special_listed_first_cannot_take_an_episode_that_a_regular_entry_matches_by_title`·`::test_a_regular_entry_listed_first_still_leaves_the_episode_to_the_later_title_match`·`::test_specials_never_use_the_neighbouring_day` |
| Fandom 인포박스 파싱 — 「episode」 단어 틀 인식(마지막 순위) · 번호 `#N`·확장 키(이름 접두 번호 거부)·「Episode N」(맨 숫자 없을 때만)·렌더 「Season N」·특별편 접미(23β·25-OVA·25') 토큰 보존 · 작품 칸(series) · 연도 앞 방영일(마지막 형식) · 방영일은 날짜로 읽히는 첫 별칭 · 전 구간에 주석이 붙은 방영일은 시사회·선행 상영이 아닌 첫 구간(리제로 51화 = 정규 방송일, 「(TV Premiere)」는 방송, 주석 없는 구간이 있으면 그것이 우선, 전부 방송 전 사건이면 첫 날짜) · 블록 닫힘 = 줄 경계 · 제목은 title 노드(문서명 되풀이 제외) → 별칭(틀·날짜 거부) → 본문 첫 굵은 글씨 | `test_fandom_infobox_parsing.py::test_a_template_named_with_the_word_episode_is_an_infobox_of_last_resort`·`::test_number_reads_a_hash_prefixed_value_and_the_wider_parameter_names`·`::test_number_rejects_values_without_a_number_or_with_a_series_name_in_front`·`::test_number_reads_the_worded_form_only_when_no_bare_number_exists`·`::test_season_reads_the_worded_render_value_but_not_other_axes`·`::test_number_keeps_a_special_suffix_attached_so_the_axis_can_exclude_it`·`::test_title_number_trailing_apostrophe_or_prime_kept_attached_as_special_token`·`::test_series_reads_the_render_value_or_the_wikitext_link_target`·`::test_air_date_reads_a_year_first_value_only_after_the_other_forms`·`::test_air_date_skips_an_alias_whose_value_is_not_a_date`·`::test_air_date_reads_the_bleach_and_naruto_parameter_names`·`::test_block_closers_separate_multiple_air_dates_so_the_first_one_is_read`·`::test_air_date_all_annotated_skips_premiere_and_screening_for_the_broadcast_date`·`::test_air_date_all_annotated_tv_premiere_is_a_broadcast_not_a_pre_air_event`·`::test_air_date_all_annotated_without_pre_air_event_keeps_the_first_date`·`::test_air_date_all_pre_air_events_falls_back_to_the_first_date`·`::test_air_date_unannotated_segment_still_wins_over_any_annotated_one`·`::test_a_render_title_that_repeats_the_page_name_falls_through_to_the_wikitext_alias`·`::test_the_lead_bold_phrase_is_the_last_resort_title`·`::test_the_lead_bold_phrase_ignores_the_infobox_and_stops_at_the_first_heading`·`::test_a_real_render_title_is_kept_and_cleaned_of_quotes_and_edit_links`·`::test_alias_values_that_are_templates_or_dates_are_not_titles`·`::test_a_placeholder_render_title_survives_when_nothing_better_exists`·`::test_quotes_are_stripped_only_when_they_wrap_the_whole_title` |
| 곡 자산 영속 상한 = 실효 끝 회차 · 범위 밖은 건수 마커 한 줄 · 범위 확장 시 이어붙임 | `test_music_scope.py::test_catalog_persists_only_songs_first_seen_within_the_effective_range`·`::test_out_of_range_songs_are_reported_as_one_count_marker`·`::test_widening_the_range_picks_up_the_deferred_songs` |
| delta append 상한은 **수기 등록분에도** 걸린다 · exists와 append가 같은 상한을 본다 | `::test_delta_append_respects_the_scope_even_for_manually_registered_songs`·`::test_exists_and_append_share_the_same_scope` |
| 거울 갱신이 범위 밖 체인을 비우지 않는다(경계 회귀 = 게시 소실) | `::test_narrowing_the_scope_never_blanks_deltas_of_a_wider_job` |
| 링크 질의 입력 = 게시되는 곡만(범위 밖 곡은 delta가 없어 질의도 안 돈다) | `::test_link_catalog_only_sees_songs_that_actually_have_deltas` |
| recap 창이 결정론 수집 delta에 열리지 않는다 · 추출계는 종전대로 연다 · 창 내용에서도 제외 | `tests/pipeline/process/test_recap_window_provenance.py` 전량 |
| 라이브(`-m pg`) — 제외 목록 사유·좌표 왕복 · `purge_episode`가 파생까지 지운다 | `tests/contract/test_pg_pipeline_stores.py::test_collect_axis_exclusion_round_trips_with_reason_and_ordinal`·`::test_collect_purge_episode_removes_the_axis_row_and_its_derivatives` |

## 미배선 잔여 배선 — 판정 영속·뷰 재수리·자문·의심 큐·느린 루프 (SD-57)

자동 품질 심판 신호가 사실상 상수였던 원인 둘(재수리 미배선 → 지적 1건이면 정체 종결 · 판정 영속
미배선 → 무엇이 지적됐는지 DB에 0건)과, 소비처 없이 떠 있던 설계 산출물 셋(의심 큐·의미 누수 자문·
느린 루프)을 배선한 회귀. 실 LLM 0(픽스처).

| 단정 | 테스트 |
|---|---|
| 뷰층 판정이 **지적 내용까지** 영속된다 · 멱등 축 = 프로즈 영향 해시 | `test_harness_wiring.py::test_view_layer_verdict_is_persisted_with_the_findings_that_were_raised`·`::test_view_verdict_content_id_is_the_prose_hash_so_data_only_changes_do_not_rescore` |
| 동일 대상×동일 루브릭 재채점은 1행 · 루브릭 교체는 새 행(옛 채점 무효화) | `::test_rescoring_the_same_view_content_keeps_exactly_one_row`·`::test_a_new_rubric_version_gets_its_own_row_instead_of_overwriting` |
| 추출층 판정 = delta 체인 논리 키 + 활성 버전 **내용 해시**(번호 아님) | `::test_extract_layer_verdict_is_persisted_against_the_delta_chain_and_content` |
| 같은 내용 재추출 = 1행 · payload가 바뀐 재추출은 별 행(판정 소실 0) | `::test_reextraction_with_identical_facts_reuses_the_same_row`·`::test_reextraction_with_changed_payload_gets_its_own_row` |
| 산출 없는 판정은 억지 키를 합성하지 않고 건너뛴다 | `::test_verdict_without_a_persisted_delta_version_is_skipped_instead_of_synthesized` |
| 재수리가 지적을 실제로 줄여 `pass`로 종결 · **수리본이 게시본** | `::test_the_repaired_view_is_what_gets_published` |
| 검수 신호는 게시본에 **안 고쳐진 지적이 남았을 때만** 켠다 — 심판이 다음 라운드에 통과를 줘도 수리가 손대지 못한 지적은 남는다 | `::test_a_later_pass_does_not_clear_a_finding_the_repair_never_touched`·`test_view_review_reason.py::test_an_adopted_repair_still_signals_what_it_could_not_fix`·`::test_an_adopted_repair_is_named_as_such` |
| 수리본 반려에 **뜻의 축**이 있다 — 기준선의 확정 표기가 수리본에서 **같은 문장 자리의 다른 표기로 바뀌면** 반려. 사라진 것만으로는 반려하지 않는다(한 번만 나오는 표기가 든 문장의 삭제·축약은 정당한 수리) · 조사가 함께 바뀌어도 직함 교체를 잡는다 | `test_view_review_reason.py::test_the_repair_gate_turns_back_a_view_that_swapped_a_registered_notation`·`::test_a_swapped_title_is_named_in_the_rejection_even_when_the_particle_changes` · `test_localize_canon.py::test_strip_trailing_particle_leaves_the_stem_and_keeps_particle_only_words` |
| 수기 사전 등재분은 **후보 자격 심사 없이** 글로서리 행이 된다(승격 입구는 이 문 하나) · 이미 다룬 표면은 중복 승격 안 함 · 철회분은 승격 안 함 | `test_glossary_manual_promotion.py::test_a_registered_surface_becomes_a_row_without_passing_candidate_screening`·`::test_a_surface_another_builder_already_covered_is_not_promoted_twice`·`::test_a_withdrawn_registration_is_not_promoted` |
| 글로서리 변경이 이미 만들어진 뷰에 닿는다 — 번역 주입 맵을 **원문 근거·사람 권위 행만** 해시에 싣고(반경 = 그 원어 판에 표면이 든 뷰만, 매칭은 표준 매처), 등재 표기가 안 실린 캐시 적중은 다시 번역한다(결정적 치환으로 고쳐지는 자리는 제외) | `test_input_hash.py::test_the_injection_component_moves_only_for_views_whose_source_carries_the_surface`·`test_localize.py::test_a_cache_hit_is_retranslated_when_the_registered_notation_never_reached_it`·`::test_a_cache_hit_the_deterministic_substitution_can_fix_is_not_retranslated` |
| 기계가 만든 글로서리 행은 해시에 안 담는다 — 매 잡 스윕 성장과 표기 재표집이 과거 뷰 재생성을 부르던 자리 | `test_input_hash.py::test_the_injection_component_only_carries_human_authored_notations`·`::test_the_injection_component_uses_the_standard_matcher_not_a_substring_probe` |
| OpenAI 임베딩 경계 — 본문에 모델·입력·차원 · 응답을 index 순으로 복원 · 차원 계약 위반은 실패 · 토큰 계량 관측 | `test_openai_client.py::test_embedding_posts_model_input_and_dimensions_in_the_body`·`::test_embedding_restores_request_order_from_the_index_field`·`::test_embedding_dimension_mismatch_fails_instead_of_silently_shifting`·`::test_embedding_carries_the_token_count_into_observation` |
| 청크 키에 모델·차원이 들어간다 — 모델 교체가 곧 재임베딩이고 두 공간이 한 표에 안 섞인다 | `tests/pipeline/process/test_embedding.py::test_chunk_keys_carry_the_model_and_dimension_so_a_switch_reembeds` |
| 무른 등재의 표기가 든 캐시 적중은 일반 번역으로 다시 옮긴다 — 회수의 뜻이 이미 옮겨진 문장에도 닿는다(안 든 문장은 그대로 재사용) | `test_localize.py::test_a_withdrawn_notation_left_in_the_cache_is_translated_again_as_plain_prose`·`::test_a_cache_hit_untouched_by_any_withdrawal_is_reused` |
| 무른 표기 판정은 (원어, 표기) 짝으로 — 원문이 그 원어를 부르고(등재 시절 주입 선별과 같은 기준 — 원어 전체·이름 조각·라틴 글자 없는 원어) 캐시에 표기가 이름 꼴로 실린 문장만 다시 옮긴다(「Division 4 → 과 4」·「City Z → 시 Z」·원문이 「Yuji」만 부른 「이타도리 유지」). 조사·보통 낱말·셈말 접미(「과」·「시작」·「등급」·「4과」·「Z시」·「S급」)는 철회만으로 재번역되지 않고(실측 체인소 맨 철회 하나에 번역 714콜), 철회 행이 여럿이면 행마다 제 원어로 본다 · 브리지는 원어 없는·표기 미확보 행을 싣지 않는다 · 이름 꼴 경계(한 글자 = 글자·숫자가 붙지 않은 자리·조사 없음, 두 글자 이상 = gate② 교체 경계) | `test_localize.py::test_a_withdrawn_one_syllable_notation_that_is_not_a_name_in_the_cache_is_reused`·`::test_a_withdrawn_notation_standing_as_the_name_the_source_calls_is_translated_again`·`::test_each_withdrawn_row_is_judged_against_its_own_source_surface`·`::test_a_withdrawn_full_name_left_where_the_source_called_only_part_of_it_is_translated_again` · `test_store_bridge.py::test_withdrawn_notations_carry_the_source_surface_with_the_notation` · `test_gates.py::test_notation_stands_as_name_only_where_no_letter_or_digit_is_glued_to_it` |
| 이름 행(인물 행·인물 종류 엔티티 행 — 음차한 용어·능력 행은 아님)은 **이름 꼴 등장**(대문자 시작·소유격·전부 대문자·기계 키 — 가림 게이트와 같은 판정)만 그 이름을 부른 것으로 본다: 번역 입력 선별과 캐시 재번역 판정이 같은 기준이라 「주입 ⊇ 요구」가 유지되고(「crave power」에 「Power → 파워」 미주입·「힘」 캐시 재사용), 심판 목록은 호출부가 이름 행을 넘겨 상속한다 · 수리 입력·검수자 지침 콜·수리 반려(확정 표기 보호)는 **제외형** — 원문이 그 이름 낱말을 소문자로만 쓰고 이름 꼴 등장이 하나도 없을 때만 빼고 보호를 푼다(원문이 안 부르거나 대문자로 부르는 행은 별칭 구제·표기 보호 그대로) | `test_localize.py::test_name_form_surfaces_person_or_character_rows_only_includes_names_not_transliterated_terms`·`::test_glossary_terms_for_name_row_lowercase_common_noun_is_not_injected`·`::test_glossary_terms_for_term_row_lowercase_still_injected_while_name_rows_drop`·`::test_stale_check_demands_only_what_glossary_terms_for_injects_with_names`·`::test_stale_check_correct_common_noun_translation_is_reused_not_retranslated`·`::test_repair_glossary_terms_name_row_source_lowercase_only_is_not_carried_by_the_note`·`::test_repair_glossary_terms_name_row_source_never_calls_it_keeps_the_alias_rescue`·`::test_lowercase_only_mention_true_only_when_no_name_form_occurrence`·`::test_instruction_retranslation_drops_name_rows_the_source_uses_only_as_common_nouns`·`::test_judge_glossary_terms_name_row_lowercase_source_is_not_listed_even_if_the_view_has_the_notation`·`::test_judge_glossary_call_site_passes_name_rows_so_lowercase_power_view_omits_power` · `test_view_review_reason.py::test_replaced_canon_name_row_the_source_uses_only_as_common_noun_is_not_protected` · `test_matcher_name_case.py::test_detect_spans_cased_surfaces_skip_common_noun_occurrences` |
| 캐시 재번역 판정의 구간 비교도 키 슬러그 둘째 낱말(성)을 이름 꼴로 친다 | `tests/test_localize.py::test_stale_check_span_comparison_reads_key_slug_surname_as_name_form` |
| 이름 꼴 판정에서 엔티티 키 슬러그 낱말은 하이픈 뒤 낱말(성)까지 전부 이름 꼴이다 — 키만 부르는 원문에서 성 행이 첫 번역·심판 목록·수리 반려 보호에 남는다(「megumi-fushiguro」의 Fushiguro·「aki-hayakawa」의 Hayakawa) · 제외형 경로(수리 입력·검수자 지침 콜·심판 목록·수리 반려)는 첫 번역이 싣는 행을 빼지 않는다 — 소문자로 통째 나온 여러 낱말 이름(「a grasshopper curse」·「katana man」)도 캐시 재번역 판정이 요구하는 행 ⊆ 수리·지침 경로가 싣는 행 | `test_localize.py::test_glossary_terms_for_hyphen_slug_words_are_name_form_so_surname_rows_stay_injected`·`::test_judge_glossary_terms_hyphen_slug_only_source_keeps_the_surname_rows`·`::test_repair_and_instruction_terms_cover_every_row_the_stale_check_demands`·`::test_judge_glossary_terms_lowercase_whole_multiword_name_row_called_by_source_is_kept`·`::test_lowercase_only_mention_true_only_when_no_name_form_occurrence` · `test_view_review_reason.py::test_replaced_canon_surname_the_source_calls_only_in_a_hyphen_slug_stays_protected` |
| 전투·사건 delta는 인용 대조를 안 받는다 — 편집자가 붙인 사건명은 자막이 부르지 않아 통과가 원리적으로 불가했다(좌표 실재 검증으로 후퇴) · 숫자만 든 한글 사실은 라틴 매처의 판정 대상이 아니다 | `test_score_judge.py::test_a_battle_delta_is_validated_by_coordinates_only`·`::test_digits_alone_do_not_make_a_fact_a_latin_script_haystack` |
| 용어 번역이 「용어가 어절 경계로 통째로 품은 인물의 확정 표기」를 재료로 받는다(주입·사후 강제 단일 술어) — 별칭 용어 콜에는 안 싣고(정체 유출구), 스윕 행도 가드를 지나며 위반 행은 비우는 대신 버린다(스윕 불변식), 가드 위반 판정도 어절 경계(「Near」⊄「Nearby」) | `pipeline/process/test_glossary.py::test_term_context_carries_the_person_canon_the_term_already_names`·`::test_term_resolution_hands_the_person_canon_to_the_translator`·`::test_sweep_term_resolution_hands_the_person_canon_to_the_translator`·`::test_alias_term_translation_receives_no_person_canons`·`::test_person_canon_is_enforced_on_term_displays`·`test_node.py::test_sweep_rows_pass_the_person_canon_guard_and_violations_are_dropped` |
| 예시 config도 prod와 같은 가드(로더 전량 × 두 프로파일 · 사고 강도 표 무결정 금지) — 예시 sc1 회차 가산 예산 결손·사고 표 구멍 3종·임베딩 공간 불일치 정정 | `test_prod_profile.py::test_every_loader_accepts_the_example_profiles`·`::test_no_call_purpose_slips_past_the_example_thinking_table_either` |
| 파생도 전송 실패 = 파생 실패(K 재호출 후 격리 — 예외 유실로 회차가 종료 모수에서 사라지던 fail-open) · 채점 입력 조립 실패는 미완 행으로 남고, 격리 행 기록이 관측 계산(증거 축소 조회)보다 우선 · confidence 비수치는 행 유실 대신 최저 신뢰 | `test_subtitle_derive.py::test_derive_transport_failure_isolates_after_k_retries` · `test_score_judge.py::test_score_input_assembly_failure_records_an_incomplete_row` |
| sentinel 억제 모수 = 레지스트리 인물 행만(용어·별칭·스윕·수기 표기가 로스터 이름과 같아도 마스킹 유지 행을 지우지 않는다) · 인물 정본 맵은 저장분 우선+철회 불부활(수기 교정 권위 역전 해소) · 수기/정본 권위(EXACT_MATCH) 행은 인물 정본 가드 면제(가드↔수기 승격 상호 무효화 해소) · 주입은 강제의 부분집합(다어절·정확 경계만 — 단일 어절 Law/Near·복수형 관용 제외) · 스윕 드랍 마커 subject 분리 | `pipeline/process/test_node.py::test_sentinel_suppression_only_counts_registry_person_notations`·`::test_person_display_map_keeps_stored_authority_and_withdrawals`·`::test_sweep_rows_pass_the_person_canon_guard_and_violations_are_dropped` · `test_glossary.py::test_person_canon_is_enforced_on_term_displays`·`::test_single_word_person_surfaces_are_not_injected_even_when_enforced`·`::test_sweep_term_resolution_hands_the_person_canon_to_the_translator` |
| sentinel 억제 모수는 신원까지 레지스트리 한정 — 출연 승격 행(추출 미민팅 인물)의 표기는 억제 근거가 아니다(권위 행 없는 이름의 sentinel 행 보존) · 승격은 이미 인물 행이 선 신원(entity_ref)에 행을 다시 만들지 않는다(PK upsert 덮어쓰기 차단 — 표면은 정본 지도·스윕 제외로만) | `pipeline/process/test_node.py::test_sentinel_suppression_only_counts_registry_person_notations`(승격 행 케이스)·`::test_a_promoted_person_row_does_not_suppress_the_roster_sentinel` · `test_glossary.py::test_cast_promotion_skips_a_ref_that_already_has_a_person_row` |
| 수리 치환 판정 보강 — 짝은 상호-최선(형제 문장 수정이 삭제를 치환으로 오독 금지)·축약 판정은 어간(조사 모양 끝 표기 「레이」 포착)·경계 맞닿은 정렬 포함(「학장」→「장로」) | `test_view_review_reason.py::test_a_repair_that_deletes_the_notation_sentence_and_edits_a_sibling_is_not_a_swap`·`::test_a_replacement_whose_stem_ends_in_a_particle_shaped_letter_is_still_caught`·`::test_a_replacement_sharing_a_tail_letter_with_the_notation_is_caught` |
| 정본 미확보 성분·미수렴 사유가 술어 하나를 공유(과포함 재물질화 제거) · gate② 원어 유출 교체에 어절 경계·2자 하한(「Mi」⊄「Mixed」·프로즈 파괴 경로 차단) | `test_localize_canon.py::test_the_unresolved_component_shares_the_miss_detector_predicate` · gate 테스트(`test_term_leak_replacement_respects_word_boundaries`·`test_a_single_letter_surface_is_not_replacement_material`) |
| 누적 병합이 환각 인용도 합집합한다(플래그와 같은 시야 — 조상 지목분의 claims가 자문 상세에 남는다) · 전투 종류 제외는 인용 대조 전용(선별 라운드로빈은 전 종류 유지) · 인용 실재 판정은 NFC·casefold 정규화 | `test_view_review_reason.py::test_hallucination_survives_strengthen_merge_of_the_same_fold_key`(claims 단언) · `test_score_judge.py::test_a_battle_delta_still_reserves_selection_slots` |
| 검수 작업대(v_review_queue)에 환각 자문 열 2개 가산(advisory_score_reason_code/detail — 끝 가산·판 술어·짝 신호 열 없음이 의도) — 코드·검산 인용이 어드민 계약 표면에서 읽힌다 | `contract/test_review_reason_freshness.py::test_the_advisory_join_in_the_latest_queue_also_carries_the_version_predicate`·`::test_sql_the_advisory_columns_surface_the_hallucination_claims` · `contract/test_contract_views.py`(열 집합) |
| 환각 검산 통과 인용이 채점 행(0160 가산 열)→fold→자문 사유 상세(deltas[].claims)→번역 판 스냅샷 상속까지 관통 — 구형 스냅샷(식별자만)은 빈 인용으로 복원(호환) | `test_score_judge.py`(환각 4테스트의 인용 영속 단정) · `contract/test_pg_pipeline_stores.py::test_subtitle_reliability_score_round_trips_forward_bleed_evidence` · `test_view_review_reason.py::test_a_hallucination_verdict_on_a_folded_delta_stands_as_an_advisory_reason` · `test_translate_view.py::test_hallucination_advisory_reaches_the_translated_view_via_the_snapshot`·`::test_legacy_snapshot_hallucinated_ids_restore_with_empty_claims` |
| 환각 플래그에 인용 관문 — 무근거라 본 delta 서술 인용이 본문에 실재해야 선다(없으면 강하 + 비경보 관측 · 유효 1건이면 유지 · 자문 축이라 실패 방향이 차단 축과 반대) | `test_score_judge.py::test_score_hallucination_when_no_union_evidence`·`::test_score_hallucination_without_a_claim_is_dropped`·`::test_score_hallucination_claim_absent_from_the_delta_is_dropped`·`::test_score_hallucination_with_one_valid_claim_among_invalid_ones_stands` |
| 심판의 무근거 지목 인용(delta_claim)이 채점 행 evidence에 영속되고 사유 상세·번역 판까지 관통한다(직렬화↔복원 대칭) — 좌표만으로는 검수자가 무엇이 걸렸는지 볼 수 없었다 | `test_score_judge.py::test_score_evidence_coordinates_are_code_derived_from_the_resolved_fact` · `contract/test_pg_pipeline_stores.py::test_subtitle_reliability_score_round_trips_forward_bleed_evidence` · `test_view_review_reason.py::test_forward_bleed_reason_carries_the_citation_anchors`·`::test_bleeding_snapshot_serialization_and_restore_are_symmetric` |
| 채점 콜(subtitle:score) 본문은 관측 반출 — 프롬프트가 전량 파생·저장물 조립이라 원문 비저장 규율과 무관(derive만 마스킹 유지·미등재 subtitle:* 는 fail-closed) | `test_llm_observation.py::test_body_export_policy_is_an_explicit_table` |
| 정본 미수렴 판정은 어절 경계로 — 짧은 등재 원어가 더 긴 낱말 안쪽(Jujutsu Tech ⊂ Jujutsu Technical)에 걸려 정확한 번역이 미수렴으로 기록되던 오탐 제거 | `test_localize_canon.py::test_term_canon_misses_requires_a_word_boundary_not_a_substring_hit` |
| 정본이 이미 제자리에 있으면 더 긴 창을 열지 않는다 — 골격이 ㅡ를 지워 조사의 채움 모음을 먹던 자리(수리로 수렴 불가) · 복합 조사도 받침에 맞춘다 | `test_localize_canon.py::test_canon_already_in_place_does_not_eat_the_filler_vowel_of_the_next_particle`·`::test_a_replaced_variant_before_a_compound_particle_keeps_the_particle_correct` |
| 번역되는 프로즈 필드는 전부 심판이 지적을 걸 수 있는 섹션이다 — 어긋나면 수리가 섹션을 통째로 다시 번역하고 지적은 어디에도 안 실린다 | `test_localize_field_guard.py::test_every_translated_prose_field_is_a_section_the_judge_can_cite`·`::test_code_owned_scalars_stay_out_of_the_section_vocabulary` |
| 수집 유래 delta는 채점 축이 성립하지 않아 심판을 안 부르고 결정적 통과 행을 쓴다(무근거가 보장되던 자리) | `test_score_judge.py::test_a_collected_delta_is_not_judged_and_lands_a_deterministic_pass` |
| 전방 누출은 **두 축**이다 — 이번 회차 근거가 지탱하지 못하고 미래 증거에만 있을 때만 · 무근거 서술 인용이 delta 본문에 실재해야 유효 | `test_score_judge.py::test_a_forward_bleed_citation_must_name_a_claim_that_exists_in_the_delta`·`::test_a_citation_quoting_the_delta_stays_valid` |
| 검역 엔티티 대조·증거 선별이 **자막이 실제로 부르는 표기**(원어 한자·성만·한국어 등재)를 받는다 — 로마자 표시명만으로는 적중 0이라 대조와 라운드로빈이 함께 죽었다 | `test_score_entity_surfaces.py::test_entity_listing_carries_the_surfaces_the_subtitles_actually_use`·`::test_the_romanization_key_bridges_the_two_name_tables`·`::test_entity_listing_degrades_to_the_registry_alone_when_sources_are_absent`·`::test_a_future_episode_name_stays_out_of_the_listing` |
| 정체로 끝나도 **라운드 0 지적이 해소됐으면 채택**한다 — 논리 키가 섹션을 접어 건수 축만으로는 고쳐진 판이 폐기됐다 | `test_view_review_reason.py::test_a_stalled_round_is_adopted_when_it_actually_resolved_the_first_finding` |
| 회귀 판별자는 **core 편집 레인에만** 건다 — 번역 수리는 문자열을 통째로 다시 옮기므로 그 판정이 무조건 참이 되어 해소 축을 무력화한다 | `test_view_review_reason.py::test_a_stalled_round_is_adopted_when_it_actually_resolved_the_first_finding` |
| 라운드 0에 없던 지적도 **게시본에 남아 있으면** 사유로 낸다(제외 축은 미해소분) | `test_view_review_reason.py::test_an_adopted_repair_still_signals_what_it_could_not_fix` |
| 새 지적의 대상이 원본에 없던 문장이면 **수리가 심은 회귀**라 채택하지 않는다 | `test_view_review_reason.py::test_a_stalled_round_is_discarded_when_the_repair_planted_the_new_finding`·`::test_repair_regressions_split_a_planted_finding_from_a_shifted_gaze` |
| 미해소·게시본 잔존 판정(검수 신호)은 **공백·문장부호를 지운 뒤 정확히 포함**으로 본다 — 근접도 0.9가 짧은 대상의 한 음절 수정(「고조 가 몰락…」→「고죠 가 몰락…」)을 「안 고쳐짐」으로 세어 수리 뒤 합격 뷰에 가짜 신호를 켜던 자리(주술 재현 16장) · 그대로 남은 대상·공백/문장부호만 흔들린 인용은 여전히 미해소 | `test_finding_ledger.py::test_unresolved_findings_one_syllable_fix_counts_as_resolved`·`::test_unresolved_findings_unchanged_target_stays_unresolved`·`::test_unresolved_findings_whitespace_or_punctuation_drift_stays_unresolved`·`::test_standing_findings_target_absent_from_the_published_view_is_not_standing`·`::test_standing_findings_drifted_quote_of_the_published_view_is_standing`·`::test_unresolved_findings_restated_in_final_round_stays_unresolved_after_a_fix` |
| 심판 렌더의 필드 경계(줄표)를 걸친 인용은 조각마다 대조한다(전부 남아야 미해소 — 통째로만 찾으면 고치지 않아도 늘 해소로 읽혀 신호가 조용히 꺼진다) · 문장부호만인 대상은 원문 포함으로 본다 | `test_finding_ledger.py::test_unresolved_findings_quote_spanning_render_fields_stays_unresolved_when_unchanged`·`::test_unresolved_findings_quote_spanning_render_fields_resolves_when_one_field_is_fixed`·`::test_unresolved_findings_punctuation_only_target_uses_raw_containment` |
| 채택 축(해소 축·회귀 판별자)은 종전 근접도 그대로 — 신호 판정을 바로잡아도 게시본·해시는 안 바뀐다 | `test_finding_ledger.py::test_unresolved_findings_near_identical_keeps_the_adoption_threshold`·`::test_repair_regressions_one_syllable_variant_of_the_original_is_not_planted`· `test_view_review_reason.py::test_a_stalled_one_letter_fix_is_not_adopted_under_the_old_adoption_threshold`(노드 배선) |
| 미해소 판정은 라운드 0 판에서 **지적받은 자리의 꼴**을 찾아 게시본과 맞댄다 — 공백·문장부호를 지운 글자열만 보면 띄어쓰기 자체가 결함인 지적을 수리가 고쳐도(「사이버 사이코」→「사이버사이코」·「스토헤스구」→「스토헤스 구」) 미해소로 세어 가짜 신호를 켠다 · 바른 꼴이 다른 자리에 있어도 무관 · 글자열 비교는 인용이 흔들렸을 때 그 자리를 찾는 데만 쓴다 | `test_finding_ledger.py::test_unresolved_findings_spacing_or_punctuation_fix_counts_as_resolved`·`::test_unresolved_findings_correct_form_elsewhere_does_not_hold_a_fixed_target`·`::test_unresolved_findings_whitespace_or_punctuation_drift_stays_unresolved` · `test_view_review_reason.py::test_a_passed_fix_of_the_flagged_spot_leaves_nothing_unresolved`(노드 배선) |
| 글자까지 틀린 인용(심판 오기·가림 표지를 낱말로 옮긴 인용)은 종전 근접도로 가리킨 라운드 0 리프가 게시본에 그대로면 미해소, 수리가 그 리프를 고쳤으면 해소 | `test_finding_ledger.py::test_unresolved_findings_misquoted_target_follows_the_leaf_it_pointed_at` |
| 수리 실패는 원본 유지 + needs-human · 섹션 전멸 편집은 반려 | `::test_a_repair_that_never_passes_keeps_the_original_view_and_flags_needs_human`·`::test_a_repair_that_would_empty_the_section_is_rejected` |
| **수리본도 게이트를 다시 통과**한다(마스킹 유지·스탬프 정합) | `::test_the_repaired_view_still_carries_the_masking_the_gate_applied` |
| 번역 지적은 캐시를 우회해 재번역한다(실패 번역 재사용 0) | `::test_translation_findings_retranslate_without_reusing_the_failed_cache_entry` |
| 채택된 수리는 재조립 때 되살아나 판정을 승계한다(수리 전 뷰가 clean 신호로 재게시되는 경로 차단) · 수리 전 원천이 바뀌면 되살리지 않고 다시 채점 · 수리 0회 뷰는 종전대로 승계 | `::test_a_repaired_view_is_restored_and_inherits_on_rematerialization`·`::test_a_repaired_view_is_rescored_when_its_pre_repair_source_changed`·`::test_an_unrepaired_view_still_inherits_its_verdict_without_a_second_judge_call` |
| 의미 누수 자문이 실제로 돌고 기록된다 · 게시본을 건드리지 않는다(비차단) | `::test_semantic_advice_is_recorded_for_a_materialized_view`·`::test_semantic_advice_does_not_change_the_published_view` |
| 자문 실행 조건은 config가 공급 · 프로즈 불변은 직전 자문 승계(콜 0) | `::test_semantic_is_not_called_when_the_config_turns_it_off`·`::test_unchanged_prose_inherits_the_previous_advice_without_a_second_call` |
| 삽입곡 뷰는 의미 누수 자문·뷰층 심판을 부르지 않는다(카탈로그 값·코드 링크뿐 — 지적해도 못 고치고 거짓 신호만 선다) | `::test_semantic_is_not_called_for_the_music_view` · `test_materialize_node.py::test_node_music_view_is_never_sent_to_the_judge` |
| 자문 실패는 마커와 함께 넘어간다(비차단·조용한 통과 0) | `::test_a_failing_advice_call_leaves_a_marker_and_does_not_raise` |
| 정합 의심은 **집합 교체** — 교정된 의심은 큐를 떠난다 | `::test_reconcile_replaces_the_suspicion_set_so_resolved_ones_leave_the_queue` |
| 느린 루프 — 루브릭 교체 시 무효화 후보·pass율 급변 경보 · 루브릭 불변이면 침묵 | `::test_slow_loop_marks_stale_scorings_when_the_rubric_moved`·`::test_slow_loop_alerts_on_a_block_pass_rate_swing_across_rubric_versions`·`::test_slow_loop_is_silent_when_the_rubric_did_not_move` |
| 느린 루프가 증분 실행 축에 등록된다(잡 종료 훅 아님) | `test_pipeline_assembly.py::test_revalidation_run_mode_is_registered_for_the_incremental_job` · `test_feature_e2e.py::test_revalidation_is_entered_as_an_incremental_run_mode` |

### DDL·계약 표면 (0053·0054·0060·0061)

| 단정 | 테스트 |
|---|---|
| 자문 행 정체 = 프로즈 해시(전체 입력 해시 아님) · 게시 상태 컬럼 0(비차단) | `tests/contract/test_advisory_surface.py::test_semantic_identity_is_the_prose_hash_not_the_full_input_hash`·`::test_semantic_table_carries_no_publication_state` |
| 실패 자문도 행으로 남고 큐에 실린다(무판정 ≠ 통과) | `::test_failed_advice_is_a_row_rather_than_an_absence` |
| 의심 사유 어휘가 코드 정본과 일치 · 행 정체 = (대상, 사유) | `::test_suspicion_reason_vocabulary_is_closed_and_matches_the_code`·`::test_suspicion_row_identity_is_the_subject_and_reason` |
| 두 큐 모두 해소 명령을 신설하지 않는다 · contract 스키마만 GRANT | `::test_no_resolution_command_is_added_for_either_queue`·`::test_only_contract_schema_is_granted` |
| 라이브(`-m pg`) — 의심 작품 축 교체 · 표시명은 **이미 노출된** 이름 · 토큰 의심은 표시명 NULL | `::test_suspicion_sink_replaces_the_set_per_anime`·`::test_suspicion_queue_view_shows_the_earliest_revealed_display_name`·`::test_a_token_suspicion_has_no_display_name_instead_of_a_fabricated_one` |
| 라이브 — 자문 같은 키 재기록은 1행 · 큐는 의심·실패분만 · 판정 기록이 공유 커넥션을 쓴다 | `::test_semantic_sink_round_trips_and_reuses_the_row_for_the_same_content`·`::test_semantic_queue_view_carries_only_the_signals_worth_reviewing`·`::test_quality_review_recorder_shares_the_pipeline_connection` |
| 계약 뷰 목록이 11종으로 늘었다(0060 2종 편입) | `tests/contract/test_pg_conformance.py::test_contract_views_and_functions_exist_after_migration` |

### 반증 라운드 회귀 — 재수리 우회·판정 오귀속·심판 상수화 (SD-57 자체 검증)

| 단정 | 테스트 |
|---|---|
| **축 스탬프 정수와 작품 표시명은 심판 카드가 아니다** — 구조적으로 옳은 뷰가 항상 불합격하던 경로 차단(신호 상수화의 실제 원인), 작품 표시명은 TMDB 수집값이라 AI 입력 금지 | `test_harness_wiring.py::test_axis_stamps_are_not_scored_as_empty_sections` · `test_pipeline_assembly.py::test_a_structurally_sound_view_is_not_failed_by_its_code_stamped_axes` |
| 빈 **문자열** 필드는 그래도 빈 값으로 지적된다(필터가 내용 부재를 감추지 않는다) | `test_harness_wiring.py::test_an_empty_string_field_is_still_scored_as_an_empty_value` |
| 수리 재실행이 resolve 보호 표면을 승계 — 권위 표시명이 번역기로 들어가지 않는다 | `::test_a_repaired_view_keeps_the_authoritative_display_name_untranslated` |
| 수리 판별 = 심판의 결정적 검사기 재사용(구두점 인접 플레이스홀더 일치) · 프로즈 없는 구조 항목 보존 | `::test_repair_drops_exactly_what_the_deterministic_checker_flags`·`::test_repair_keeps_items_that_carry_no_prose_at_all` |
| 번역 수리는 지적 섹션 원문만 캐시에서 비운다(공유 캐시 불변·뷰 간 표기 유지) | `::test_translation_repair_only_reprices_the_flagged_section` |
| 수리본이 버려지면 기록되는 지적도 **게시본(원본)** 기준이다 | `::test_verdict_findings_describe_the_published_view_when_the_repair_is_dropped` |
| 뷰 판정 멱등 축에 뷰 키가 실린다 — 같은 좌표의 두 블록이 한 행을 덮어쓰지 않는다(빈 뷰는 판정 대상 밖이라 항목 하나씩 싣는다) | `::test_view_verdict_content_id_is_the_view_key_and_prose_hash`·`::test_two_blocks_of_the_same_view_do_not_share_one_verdict_row` |
| 두 층 판정이 실 심판 경로에서 실제로 영속된다 | `test_pipeline_assembly.py::test_harness_verdicts_land_in_the_recorder_for_both_layers` |

## 필러 인포박스 판정식 — 리터럴 Filler 확장 (SD-68)

| 단정 | 테스트 |
|---|---|
| 공백·리터럴 Filler(장식 무시)만 신호 — 파생·연동 표기("Filler Arc"·"[[Film Z]] Prologue")는 캐논 유지 | `test_http_transports.py::test_literal_filler_value_counts_but_derived_markings_do_not` |
| 채널 ② 왕복(실 응답 스냅샷) — 리터럴 Filler 회차만 후보·파라미터 부재 캐논 비후보(종전 판정식 = 후보 0건) | `::test_filler_channel_flags_the_literal_filler_episode_but_not_canon` |
| 렌더 인포박스가 리터럴 표기에 닿고 그 값이 필러 신호다 | `::test_render_infobox_revives_the_filler_adapted_from_channel` |

## 이미지 참조 = 전 계층 S3 키 · 폴백 재료 상시 (SD-64·66)

| 단정 | 테스트 |
|---|---|
| 완성 URL(CloudFront·http·s3 스킴·프로토콜 상대)은 이미지 필드 계약 위반 — 서빙 관심사 누수를 계약이 잡는다 | `test_image_key_contract.py::test_character_graph_image_field_rejects_assembled_urls` |
| 절대 경로·공백·빈 값은 S3 키가 아니다 | `::test_character_graph_image_field_rejects_malformed_keys` |
| 수집이 실제로 만드는 키(콜론 포함 엔티티 참조)가 계약을 통과한다 | `::test_character_graph_image_field_accepts_the_minted_s3_key` |
| 자산 브리지는 S3 키를 그대로 넘긴다 — URL 조립을 파이프라인이 대신하지 않는다 | `::test_asset_bridge_carries_the_s3_key_verbatim` |
| 토글 ON 경로의 실제 값(키)이 격리되지 않는다 — 기지 결함 직접 재현·해소 | `::test_projection_with_s3_key_passes_the_contract` |
| 반대 방향 — 완성 URL이 뷰에 실리면 격리된다 | `::test_projection_with_assembled_url_is_isolated` |
| 조립 관통 — 이미지 있는 인물 관계도가 격리 없이 draft로 나오고 번역기가 키를 변조하지 않는다 | `::test_assembled_character_graph_view_with_image_is_a_clean_draft` |
| 구조 문자열 비번역 — 색상·링크 URL은 접두로, S3 키·렌더 모드 열거값은 필드로 판별 | `test_localize.py::test_localize_skips_structural_strings` |
| 필드 판별의 반대 방향 — 슬래시가 든 프로즈는 그대로 번역된다(값 모양 추정 금지) | `::test_localize_translates_prose_that_merely_looks_structural` |

## 게시 계약 결함 3건 — 재생성 후 내림·승계 프로덕션 배선·게시 상한 트리거

재생성 패키지가 게시 계약 쪽에 남긴 구멍 3건. 전부 버저닝과 무관한 현행 결함이고, 재생성 기능이
붙기 전에도 실재한다(재물질화는 이미 뷰를 draft로 강등한다).

| 단정 | 테스트 |
|---|---|
| 재물질화로 draft가 된 게시본을 내릴 수 있다(종전 0행 거부) · 게시 이력 없는 draft는 여전히 대상 밖 | `tests/contract/test_view_state_machine.py::test_soft_hide_reaches_a_published_view_that_rematerialization_demoted_to_draft`·`::test_soft_hide_is_refused_for_a_draft_that_was_never_published` |
| 반려 경로(스포일러 의심)도 같은 구간에서 내림에 성공한다 | `tests/contract/test_reject_routing.py::test_spoiler_reject_soft_hides_a_regenerated_view_whose_row_fell_back_to_draft` |
| 라이브 SQL — 같은 가드가 `contract.promote_views`에도 있다(파이썬↔SQL 발산 없음) | `tests/contract/test_pg_conformance.py::test_promote_views_soft_hides_a_demoted_view_that_still_has_a_published_item`·`::test_promote_views_refuses_soft_hide_for_a_never_published_draft` |
| 승계 대상 이전 상태에 published 포함(데이터-only 변경의 전건 재승인 제거) · 사람 승인 미통과 상태는 판정만 하고 행을 건드리지 않는다 | `tests/contract/test_succession.py::test_succession_covers_a_published_view_regenerated_by_a_data_only_change`·`::test_succession_is_not_applicable_to_a_view_that_never_passed_human_approval` |
| 라이브 — 데이터-only 재물질화가 재승인 없이 승격 큐로 돌아온다 · published 승계 · 새 신호 강등 | `tests/contract/test_pg_contract_store.py::test_data_only_regeneration_returns_to_the_promotion_queue_without_reapproval`·`::test_a_published_view_survives_a_data_only_regeneration_without_reapproval`·`::test_a_new_risk_signal_after_regeneration_keeps_the_view_out_of_the_queue` |
| 라이브 — 재수리 스탬프가 재물질화를 넘어 남고, 재채점이 낸 신호가 승계를 막는다(두 축 연결) | `tests/contract/test_pg_contract_store.py::test_a_repaired_view_that_fails_rescoring_is_denied_the_approval_succession` |
| 라이브 — 강등된 게시본 내림 · 반려 단일 트랜잭션 · 게시 상한 하락 | `::test_soft_hide_reaches_a_regenerated_view_whose_row_fell_back_to_draft`·`::test_reject_demotes_and_enqueues_the_command_in_one_transaction`·`::test_publish_ceiling_reads_the_published_boundary_and_drops_when_the_view_is_hidden` |
| 내림 패스가 게시 상한을 별도 호출 없이 재계산한다(내림·반려 두 진입점) | `tests/contract/test_promotion.py::test_soft_hide_pass_recomputes_the_publish_ceiling_without_a_separate_call`·`::test_spoiler_rejection_pass_recomputes_the_publish_ceiling_after_the_hide` |
| 재물질화 강등분은 워커 주기 재계산으로 수렴 · 0행 전이는 상한을 건드리지 않는다 | `::test_ceiling_refresh_converges_after_a_rematerialization_demoted_a_published_view`·`::test_hide_of_a_view_that_was_not_published_leaves_the_ceiling_untouched` |

## 작품 등록 파라미터 개정 — 외부 식별자·AniList 복수 ID·토글 어휘·큐 메타 (SD-59·62·66·69)

작품 등록이 계약 표면 없이 환경변수 주입과 테이블 직접 INSERT로 우회하고 있었다. 등록 계약 함수를
세우고, 등록이 작품 외부 식별자의 유일한 유입 경로가 되게 하며, 소스 토글 어휘를 실제로 끌 수 있는
2종으로 좁힌다. 삽입곡 원천 선언은 토글에서 **자기 축**으로 분리했다(어휘 값 — 원천 교체 시 값 추가로 끝난다).

| 단정 | 테스트 |
|---|---|
| 등록 계약 왕복 — 시즌 오름차순 정규형·재등록은 전 항목 덮어쓰기 | `tests/contract/test_registration_surface.py::test_registration_round_trips_into_the_config_the_pipeline_reads`·`::test_reregistration_overwrites_every_field_instead_of_merging` |
| 필수 재료 결손·형태 위반 거부(15종) — 파이썬과 SQL이 **같은 규칙** | `::test_registration_rejects_contract_violations`·`::test_sql_registration_rejects_the_same_violations_as_python` |
| 한 시즌에 AniList 항목 여럿(파트 분할)을 받는다 — 거부는 같은 (시즌, id) 쌍뿐 · 정규형 (시즌, id) 오름차순 · 로더가 둘째 항목을 버리지 않는다 · 두 항목이 자막·캐릭터 축에 다 실린다 | `::test_registration_accepts_a_season_split_across_two_media`·`::test_the_pipeline_loader_keeps_every_part_of_a_split_season`·`::test_sql_registration_keeps_every_part_of_a_split_season_in_pair_order`·`test_production_provider.py::test_a_season_split_across_two_media_reaches_both_axes_in_full` |
| 라이브(`-m pg`) — 정규형 저장·재등록 시각 갱신·계약 우회 INSERT도 CHECK가 막는다 | `::test_sql_registration_stores_the_normalized_form`·`::test_sql_reregistration_overwrites_and_moves_the_timestamp`·`::test_schema_check_blocks_an_off_vocabulary_toggle_written_around_the_contract` |
| 죽은 등록 파라미터 2종 제거 · 소스 토글 어휘 2종 · 삽입곡 원천은 어휘 컬럼 | `::test_dead_registration_parameters_are_dropped`·`::test_source_toggle_vocabulary_is_closed_to_two_values_in_the_schema`·`::test_music_source_is_a_vocabulary_column_defaulting_to_none` |
| 잡 단위 토글 덮어쓰기는 명시 거부(등록 설정이 정본 — 무시·적용 양쪽 다 사고 경로) · 어휘 밖 이름도 같은 거부 | `test_source_toggles.py::test_a_runtask_toggle_override_is_rejected_at_the_job_parameter`·`::test_a_toggle_name_outside_the_vocabulary_is_rejected_at_the_job_parameter` |
| 등록 토글이 잡 스냅샷을 거쳐 어댑터 게이트에 닿는다 · 미등재는 어댑터 코드 기본 | `test_source_toggles.py::test_onboarding_config_toggles_apply_when_runtask_omits_them`·`::test_absent_config_toggles_fall_back_to_the_adapter_default` |
| 외부 식별자는 등록에서만 온다 — 환경변수 값은 무시된다 · URL 형태 진입점은 호스트로 축약 | `test_production_provider.py::test_external_identifiers_come_from_registration_not_the_environment`·`::test_url_shaped_entrypoint_is_reduced_to_its_host` |
| AniList 시즌별 목록이 자막·이미지 축 **전부**에 주입된다 · 목록 결손은 조립 거부 | `::test_every_registered_season_reaches_the_subtitle_and_image_axes`·`::test_missing_anilist_id_blocks_the_subtitle_track` |
| AniList — 타이틀은 첫 시즌 항목만·캐릭터는 전 시즌 합침(스포일러 신호는 OR) · 빈 목록 조립 거부 | `::test_anilist_titles_come_from_the_first_season_entry_only`·`::test_anilist_characters_cover_every_season_and_merge_the_repeats`·`::test_anilist_transport_refuses_an_empty_media_id_list` |
| 작품 표시명 원천 = 수집 메타(한국어→영어→로마자) · 미확보는 None · 렌더하는 블록만 값을 받고 그 블록은 미확보를 거부 | `test_store_bridge.py::test_anime_display_title_prefers_korean_then_english_then_romaji`·`::test_anime_display_title_is_missing_rather_than_empty_when_nothing_was_collected`·`::test_only_the_block_that_renders_the_work_title_receives_it`·`::test_character_graph_refuses_to_render_without_a_collected_work_title` |
| 매핑 실패분의 소스 제목·방영일 영속 → 표면 노출(없는 값은 지어내지 않는다) | `test_collect_node.py::test_unmapped_row_keeps_the_source_title_and_air_date_for_the_admin_queue`·`test_source_mapping.py::test_a_pending_row_carries_the_source_title_and_air_date_of_the_failed_item`·`::test_source_metadata_is_absent_rather_than_invented_when_the_source_omits_it` |
| 라이브 — 큐 뷰가 소스 제목·방영일을 싣는다(기존 컬럼 뒤에 덧붙임) | `tests/contract/test_registration_surface.py::test_queue_row_carries_the_source_title_and_air_date_for_the_admin`·`::test_queue_view_appends_the_source_columns_after_the_existing_ones` |
| 삽입곡 원천 = 등록 선언 어휘(모르는 값은 원천 없음으로 접는다) · 선언 종류가 결정론 라우팅을 가른다 | `test_block_prereq.py::test_music_block_needs_a_declared_song_source`·`::test_unknown_music_source_value_is_read_as_no_source`·`::test_music_source_vocabulary_is_the_axis_not_a_boolean`·`::test_music_block_is_deterministic_only_when_a_song_source_is_declared` |
| 결정론 append와 추출 제외가 같은 술어로 움직인다 · 선언 철회 후에도 자산이 축을 세운다 | `test_pipeline_assembly.py::test_music_unit_and_extract_exclusion_move_together`·`test_music_source_wiring.py::test_existing_song_assets_keep_the_deterministic_path_on_when_the_source_is_withdrawn` |
| 구조·기능 E2E 시드가 어드민 폼과 **같은 계약 함수**를 탄다 | `tests/support/structural_e2e.py::seed_onboarding_config`·`tests/support/feature_e2e.py::seed_onboarding_config`(전 라이브 시나리오가 이 경로로 등록) |

### 작품 단위 자막 사용(`use_subtitle`) — 등록 인자 가산(0187·0188)

등록 표면이 선 뒤에 붙은 인자라 **생략 = 저장값 유지**이고(전체 덮어쓰기의 유일한 예외), 어드민 서버의 위치
인자 8개 호출이 그대로 해소되도록 맨 뒤·DEFAULT NULL로 붙이며 옛 시그니처를 떨어뜨린다.

| 단정 | 테스트 |
|---|---|
| 열은 NOT NULL·기본 false · 옛 8개 시그니처 DROP 후 재생성 · 인자는 맨 뒤 DEFAULT NULL · 재등록 UPDATE는 인자를 직접 COALESCE · 새 시그니처 부여는 롤 가드 안 · 읽기 뷰는 열을 끝에 덧붙임 | `tests/contract/test_registration_use_subtitle.py::test_use_subtitle_column_is_a_not_null_boolean_defaulting_to_false`·`::test_register_function_drops_the_eight_argument_signature_before_recreating_it`·`::test_use_subtitle_argument_is_appended_last_with_a_null_default`·`::test_reregistration_keeps_the_stored_value_when_the_argument_is_omitted`·`::test_the_new_signature_is_granted_inside_the_role_guard`·`::test_registration_view_appends_use_subtitle_after_the_existing_columns` |
| 파이썬 — 첫 등록 생략은 꺼짐 · 켜기 · 생략 재등록은 유지 · false는 끔 · 비boolean 거부 | `::test_first_registration_without_the_argument_leaves_subtitle_off`·`::test_registration_turns_subtitle_on_and_the_registration_row_shows_it`·`::test_reregistration_that_omits_the_argument_keeps_subtitle_on`·`::test_reregistration_with_false_turns_subtitle_off`·`::test_registration_rejects_a_non_boolean_use_subtitle` |
| 조립 — 등록 값이 수집 설정에 실린다(켜짐·꺼짐) | `tests/test_production_provider.py::test_registered_use_subtitle_reaches_the_collect_settings` |
| 라이브(`-m pg`) — 오버로드 1개 · 새 시그니처에 PUBLIC 실행 없음 · 어드민 8개 인자 호출 성립·꺼짐 · 켜 둔 작품의 어드민 재등록이 값 유지 · 명명 인자 쓰기 → 읽기 뷰·잡 로더가 같은 값 | `::test_sql_register_has_exactly_one_overload`·`::test_sql_register_is_not_executable_by_public`·`::test_sql_admin_api_eight_argument_call_still_registers_with_subtitle_off`·`::test_sql_admin_api_reregistration_keeps_subtitle_on`·`::test_sql_adapter_round_trips_use_subtitle_through_the_view_and_the_job_loader` |

### 회차 지정(`subtitle_basis`) — 등록 인자 가산(0205·0206) · 회차별 원천 표면(0207)

어드민 회차 목록이 아직 원천이 정해지지 않은 회차를 「자막」으로 지정한 값이다(목록 + 「N화 이후」 시작점).
**생략 = 두 칸 다 유지, 객체 = 두 칸 통째 교체**(칸별 유지면 시작점을 지울 수 없다). 자막 보충이 켜질 작품은
자막 수집을 끌 수 없다.

| 단정 | 테스트 |
|---|---|
| 열 두 칸 기본 = 지정 없음 · 옛 9개 시그니처 DROP 후 재생성 · 인자는 맨 뒤 DEFAULT NULL · 재등록은 생략이면 두 칸 유지·객체면 교체 · PUBLIC 회수·부여는 롤 가드 안 · 0188 검증 전부 유지 · 읽기 뷰는 두 열을 끝에 덧붙임 · 원천 뷰는 회차 축 LEFT JOIN 판정(집계 없음) | `tests/contract/test_registration_subtitle_basis.py::test_subtitle_basis_columns_default_to_no_designation`·`::test_register_function_drops_the_nine_argument_signature_before_recreating_it`·`::test_subtitle_basis_argument_is_appended_last_with_a_null_default`·`::test_reregistration_keeps_both_cells_when_the_argument_is_omitted`·`::test_the_new_signature_is_revoked_from_public_and_granted_inside_the_role_guard`·`::test_the_register_body_keeps_every_earlier_rule`·`::test_registration_view_appends_the_two_cells_after_the_existing_columns`·`::test_plot_basis_view_is_a_plain_left_join_of_the_axis_and_the_decision` |
| 파이썬 — 첫 등록은 지정 없음 · 접어 저장(정렬·중복 제거) · 생략 재등록은 유지 · 객체는 통째 교체(시작점 지우기) · 형식 위반 거부·저장값 불변 · 자막 보충 켬 + 자막 수집 끔 거부(저장값 켜짐 + 생략 포함) · 토글 키 없음은 수집 켜짐 · 자막 보충을 꺼도 지정 보존 | `::test_first_registration_without_a_designation_has_none`·`::test_designation_is_stored_sorted_and_deduplicated`·`::test_reregistration_without_a_designation_keeps_the_stored_one`·`::test_a_designation_object_replaces_both_cells_so_the_open_start_can_be_cleared`·`::test_malformed_designation_is_rejected_and_the_stored_one_survives`·`::test_subtitle_mode_with_subtitle_collection_off_is_rejected`·`::test_stored_subtitle_mode_rejects_turning_subtitle_collection_off_when_the_flag_is_omitted`·`::test_subtitle_mode_without_a_subs_toggle_counts_collection_as_on`·`::test_turning_subtitle_mode_off_keeps_the_designation` |
| 조립 — 등록 지정(목록·시작점)이 수집 설정에 실림 · 자막 보충이 꺼진 작품의 지정은 조립을 막지 않음 | `tests/test_production_provider.py::test_registered_subtitle_designation_reaches_the_collect_settings`·`::test_a_designation_on_a_work_with_subtitle_mode_off_still_assembles` |
| 라이브(`-m pg`) — 어드민 8개 인자 호출 성립·지정 없음 · 접기·생략 유지·통째 교체 · 형식 위반은 P0001·저장값 불변 · 자막 보충 × 자막 수집 P0001(저장값 포함, 함께 끄기는 통과) · 명명 인자 쓰기 → 읽기 뷰·잡 로더가 같은 값 · 원천 뷰는 축 전량 + 판정 없는 회차 NULL | `::test_sql_admin_api_eight_argument_call_still_registers_without_a_designation`·`::test_sql_designation_is_normalized_kept_when_omitted_and_replaced_as_a_whole`·`::test_sql_malformed_designation_raises_p0001_and_keeps_the_stored_one`·`::test_sql_subtitle_mode_with_collection_off_raises_p0001`·`::test_sql_adapter_round_trips_the_designation_through_the_view_and_the_job_loader`·`::test_sql_plot_basis_view_lists_every_axis_episode_with_its_decision_or_nulls` |

### 회차 줄거리 원천 판정 — 강제 자막 원천(0193)

| 단정 | 테스트 |
|---|---|
| 지정 회차는 위키 분량과 무관하게 자막 원천(사유 `forced_subtitle`) · 이미 추출된 회차는 지정해도 위키 · 강제 사유는 자막 원천과만 짝 | `tests/test_plot_basis.py::test_decide_sends_a_forced_episode_to_subtitles_however_long_its_wiki_plot`·`::test_a_forced_decision_is_a_valid_subtitle_record_and_not_a_wiki_one` |
| 수집 — 자막 사용 작품의 판정 없는·미추출 지정 회차만 강제(이미 판정·추출된 회차·지정 밖 회차는 그대로) · 「N화 이후」 시작점 이상도 지정이다 · 자막 사용이 꺼진 작품은 지정을 무시(판정 행 0) | `tests/test_collect_node.py::test_forced_episodes_go_to_subtitles_only_without_a_decision_and_before_extraction`·`::test_episodes_from_the_open_start_go_to_subtitles_like_listed_ones`·`::test_forced_episodes_are_ignored_while_subtitle_mode_is_off` |
| DDL — 사유 CHECK의 정본은 0193(0189 어휘 + 강제 사유) · 짝은 「자막 ⇔ 얇은 위키 줄거리·강제」 · 두 제약을 멱등하게 교체 · 라이브(`-m pg`)는 강제 자막 행을 받고 강제 위키 행을 막음 | `tests/test_migration_episode_plot_basis.py::test_plot_basis_vocabularies_match_the_code`·`::test_subtitle_basis_is_paired_with_the_thin_plot_or_forced_reason_in_the_schema`·`::test_the_forced_reason_migration_replaces_both_constraints_idempotently`·`tests/contract/test_pg_collect_plot_basis.py::test_collect_plot_basis_takes_a_forced_subtitle_row_but_not_a_forced_wiki_row` |

## 자막 트랙 — 파서 수술·범위 한정·부재 확정·산출량 신호 (SD-60·61·63·67)

### 파일명 파서 — 오결합 0 (실물 형태 픽스처)

| 단정 | 테스트 |
|---|---|
| 방영일 조각·묶음 범위 표기가 회차 번호로 읽히지 않는다 | `::test_date_fragment_is_not_read_as_an_episode_number`·`::test_range_notation_is_not_read_as_an_episode_number` |
| 압축 아카이브·특별편 자체 번호·소수 번호는 회차 하나를 주장하지 않는다 | `::test_archive_files_claim_no_episode`·`::test_special_own_number_claims_no_episode`·`::test_decimal_numbering_claims_no_episode` |
| 절대 통산 표기(「第N話」)가 시즌 표기를 이긴다 — 실측 S02E001 = 통산 131화 | `::test_absolute_marker_beats_season_numbering`·`test_mapping_validate.py::test_absolute_ordinal_marker_wins_over_season_numbering` |
| 회차 제목에 「특별편」이 든 **정규 회차**는 배제되지 않는다(과차단 방향의 손실 차단) | `::test_special_word_in_episode_title_does_not_block_a_numbered_episode` |
| 시즌내화는 확정은 아니되 교정 재료로는 남는다 · 종전 정상 경로(단일 절대 정수)는 그대로 확정 | `::test_season_relative_file_still_offers_an_estimate_for_the_queue`·`::test_plain_release_numbering_still_resolves` |

### 매핑 범위 한정 — 전량 매핑·전량 해소 폐지

| 단정 | 테스트 |
|---|---|
| 범위 밖 파일은 축에도 큐에도 실리지 않는다(시도 0) | `test_mapping_validate.py::test_out_of_range_files_are_neither_mapped_nor_queued` |
| 잡을 세우는 조건 = 생성 구간에 자막도 부재 확정도 없는 회차 | `::test_mapping_validate_blocks_when_generation_episode_has_no_subtitle` |
| 버퍼 회차의 자막 부재는 차단도 부재 후보도 만들지 않는다 | `::test_buffer_episode_without_subtitle_does_not_block` |
| 공집합 잡(명령 소화 전용)은 전 회차 파생을 시도하지 않는다 | `::test_command_only_job_maps_nothing_and_blocks_nothing` |

### 부재 확정 흐름 — 무자막 생성은 사람 승인 뒤에만

| 단정 | 테스트 |
|---|---|
| 확정 전 무자막은 조용히 폴백하지 않고 격리된다 · 확정 후에만 위키-only 진행 | `test_subtitle_derive.py::test_derive_unconfirmed_absence_isolates_instead_of_silent_fallback`·`::test_derive_falls_back_only_after_absence_is_confirmed` |
| 확정은 그 회차만 연다 · 재검증이 사람 판단을 덮지 않는다 | `test_mapping_validate.py::test_absence_confirm_digest_unblocks_only_the_confirmed_episode`·`::test_absence_confirm_survives_revalidation` |
| 큐에 없는 회차의 확정은 실패다(오타 회차의 영구 면제 차단) | `::test_absence_confirm_digest_rejects_unknown_episode`·`test_pg_pipeline_stores.py::test_subtitle_absence_confirm_of_an_unknown_episode_fails` |
| 매핑 교정이 그 회차의 부재 후보를 철회한다(큐가 해결된 회차를 계속 묻지 않는다) | `::test_mapping_correct_digest_records_manual_and_prevents_reblock`·`test_pg_pipeline_stores.py::test_subtitle_absence_issue_discard_spares_confirmed_rows` |
| 러너 경유 E2E — 정지 → 부재 확정 → 재제출 폴백(선행 소화 배선) | `test_subtitle_integration.py::test_absent_subtitle_blocks_until_the_admin_confirms_then_falls_back` |
| 부재 확인 큐·확정 명령이 자기 형태를 갖고 자막 매핑 표면 계약을 건드리지 않는다 | `test_subtitle_absence_surface.py::test_absence_confirm_command_is_enqueued_with_its_own_target_shape`·`::test_subtitle_mapping_surface_contract_is_untouched` |

### 산출량 = 비차단 참고 신호 (강등·차단 전환 폐지) + 미달 시 재호출

실측이 이 축의 남은 구멍을 보여줬다: 4화가 501줄에서 5건만 남아 비율 0으로 신호가 섰는데, 같은
자막·같은 모델로 3회 다시 뽑자 40·40·51건이 나왔다(다른 회차 대역과 같다). 그날 그 호출이
이상치였을 뿐인데 그 이상치가 **직전 판을 덮어써서** 33건 있던 회차가 5건이 됐다. 재호출이 파싱
실패에만 걸려 있어 「형식은 멀쩡한데 내용이 거의 없는」 산출을 잡지 못한 자리다.

강등을 되살리는 것이 아니다 — 사실은 여전히 안 버리고, 격리도 차단 전환도 없으며, 판정은 그대로
상대 비율이다. 바뀌는 것은 「회차당 1콜」 하나이고, 채택은 **더 나온 판만**이라 지금보다 나빠질 수
없다. 남는 것: 재호출이 모두 나쁘게 나오면 여전히 옛 판이 덮인다(덮어쓰기 축은 별개다).


| 단정 | 테스트 |
|---|---|
| 판정은 자막 분량 대비 상대 비율이다(같은 개수도 긴 회차는 부족·짧은 회차는 정상) | `test_subtitle_derive.py::test_recall_signal_is_relative_to_subtitle_volume` |
| 기준 미만이어도 그라운딩 사실은 유지된다(강등 없음) · 대신 같은 입력으로 최대 K회 다시 뽑는다 | `::test_derive_underproduction_signals_without_discarding_facts` |
| 재호출은 **더 나온 판만** 채택한다(적게 나오면 첫 판 유지 — 나쁜 판이 좋은 판을 덮지 않는다) · 판정 모수는 인용 검증 통과 수 · 기준을 넘으면 즉시 멈춘다 | `::test_a_worse_retry_never_replaces_the_first_take`·`::test_a_sufficient_first_take_is_not_retried` |
| 신호는 차단 전환 비율에 들어가지 않는다 — 증분 2회차 잡의 1건이 잡 정지가 되던 경로 폐지 | `::test_derive_signal_does_not_flip_a_small_job_into_a_block` |
| 버퍼 회차는 산출량 판정 대상이 아니다 | `::test_derive_buffer_episode_carries_no_recall_signal` |
| 자막 조회 실패는 기록 없이 사라지지 않고 실행 실패 격리로 계상된다 | `::test_derive_source_error_is_recorded_not_swallowed` |
| 강등 상태는 어휘에서 제거됐다(회귀로 다시 쓰여도 제약이 막는다) | `test_pg_pipeline_stores.py::test_subtitle_derive_status_rejects_the_retired_downgraded_state` |
| 무자막 생성 사실·참고 신호가 읽기 표면에 도달한다(정상·버퍼 회차는 실리지 않는다) | `test_subtitle_absence_surface.py::test_derive_signal_surface_carries_subtitleless_episodes`·`::test_derive_signal_surface_carries_the_recall_badge_with_its_basis`·`::test_derive_signal_surface_skips_normal_and_buffer_episodes` |
| 세 축이 한 잡 안에서 서로 섞이지 않는다 — 참고 배지 · 승인된 폴백 · 실행 실패 격리 | `test_subtitle_derive.py::test_three_signal_axes_stay_separate_within_one_job` |
| 기준 비율은 0 초과 1 미만만 받는다(코드 기본값 금지와 같은 이유로 명시 거부) | `test_subtitle_config.py::test_recall_signal_ratio_outside_the_open_unit_interval_is_rejected`·`::test_missing_recall_signal_ratio_is_rejected_no_code_default` |

### 소스 토글 = 전방 적용

| 단정 | 테스트 |
|---|---|

### 반증 라운드 회귀 — 파서 보정 편향·매핑 행 신뢰·확정 수명·토글

| 단정 | 테스트 |
|---|---|
| 시즌 0(특별편 축)·OVA 디스크의 「第1話」도 통산이 아니다 | `::test_kanji_numbering_on_the_special_axis_is_not_absolute` |
| 제목에 시즌이 적힌 릴리스의 관례 번호는 그 시즌 안의 번호다(II - 01 ≠ 통산 1화) | `::test_sequel_season_titles_block_plain_release_numbering` |
| 매핑 행이 사라진 파일을 가리키면 그 회차를 다시 연다(확정할 대상 없는 영구 정지 차단) | `test_mapping_validate.py::test_axis_row_pointing_at_a_vanished_file_reopens_the_episode` |
| 실재하지 않는 파일·회차의 매핑 교정은 실패다(오타 한 번의 팬텀 매핑 차단) | `::test_mapping_correct_rejects_a_file_that_is_not_in_the_source` |
| 부재 확정은 확정 당시 후보 구성에 매인다 — 새 파일이 올라오면 승인이 거둬진다 | `::test_absence_confirmation_is_withdrawn_when_a_new_candidate_appears` |
| 소스 토글 OFF는 확인을 요구하지도 잡을 세우지도 않는다(선 소스 에러 차단도 함께 푼다) | `::test_disabled_source_asks_no_confirmation_and_blocks_nothing`·`::test_disabled_source_clears_a_standing_source_error_block`·`test_subtitle_derive.py::test_disabled_source_proceeds_wiki_only_without_asking_for_confirmation` |
| 참고 신호는 경보 채널에 올리지 않는다(잡을 세우는 마커와 섞이지 않게) | `test_subtitle_derive.py::test_recall_signal_is_not_pushed_onto_the_alert_channel` |
| 빈 correction 객체도 계약 위반이다(파이썬·SQL 판정 일치) | `test_subtitle_absence_surface.py::test_empty_correction_object_is_rejected_like_the_sql_contract_does` |

## 열거값 번역 보호 일반화 — 코드 소유 필드 집합의 단일 원천

관계선의 `type`·`name`, 곡의 `type` 같은 코드 소유 열거값이 번역기 입력에 노출돼 있었다. 실 번역기가
이를 한국어로 옮기면 FE 뷰 계약(열거 문면)을 위반해 그 뷰가 통째로 격리된다. 보호의 판별을 값 집합에서
**계약 유도 필드 경로**로 올리고, 값 집합 보호는 이중 방어로 남긴다.

| 단정 | 테스트 |
|---|---|
| 계약이 선언한 코드 소유 필드(열거·정규식)의 유도 결과 골든 — 계약 개정이 보호 범위를 끌고 간다 | `test_localize_field_guard.py::test_schema_derived_paths_match_contract_declarations` |
| 계약이 값 모양을 선언하지 않은 잔여만 수동 등재 — 늘면 드러난다 | `::test_manual_registrations_stay_minimal` |
| 등재 경로는 그 블록 계약에 실재하는 필드다(오타·계약 이탈 차단) | `::test_code_owned_paths_exist_in_block_contract` |
| 실측 ② 곡 유형이 원값으로 남는다 — 계약이 열거를 선언하지 않아 스키마 검증이 못 잡는 자리 | `::test_song_type_survives_translation_verbatim` |
| 실배선 — 조립을 관통해도 곡 유형·링크 질의 재료가 원값이다(게이트 앞 core 어휘에 보호가 걸린다) | `::test_assembled_music_view_keeps_the_song_type_and_query_material` |

## 인물 간선의 두 축 — 관계 종류 + 감정

간선 태그 하나를 자유 배열로 받으면 모델이 두 축 중 하나만 냈다(실측: `["Enemy"]`·`["Family"]`처럼
종류만, `["Hostile"]`처럼 감정만). 그러면 FE가 간선 색과 선 모양 중 하나를 못 정한다. 추출을 두
슬롯으로 갈라(종류 배열 최소 1개 · 감정 닫힌 4종 하나) provider 스키마가 구조로 강제하고, 계약
배열은 프로젝션이 합성한다. 감정 라벨은 번역이 아니라 정본 값에서 결정적으로 만든다.

| 케이스 | 노드 |
|---|---|
| 추출 스키마가 두 축을 다 필수로 요구한다 | `tests/test_block_payload_schema.py::test_an_edge_must_declare_both_the_relationship_kind_and_the_emotion` |
| 감정 축은 닫힌 4종 열거다(자유 문자열 금지) | `::test_the_emotion_axis_is_a_closed_four_value_enum` |
| 관계 종류는 최소 하나 — 빈 배열이면 색 범례가 빈다 | `::test_the_relationship_kind_axis_needs_at_least_one_value` |
| 합성 배열은 추출 어휘에 없다(코드가 만든다) | `::test_the_composed_tag_array_is_not_part_of_the_extraction_vocabulary` |
| 추출 열거와 뷰 범례가 어긋나지 않는다(두 표 드리프트 차단) | `::test_the_emotion_values_match_the_line_legend_the_view_renders` |
| 합성 결과에 두 축이 함께 실린다 | `tests/test_projection.py::test_an_edge_carries_both_the_relationship_kind_and_the_emotion` |
| 감정 라벨은 뷰 언어를 따르되 번역기를 타지 않는다 | `::test_the_emotion_label_follows_the_view_language_not_the_translator` |
| 네 값이 각자 다른 라벨로 간다 | `::test_every_one_of_the_four_emotions_lands_on_its_own_legend_label` |
| 라벨 표가 없는 언어의 범례 폴백은 원어(en)다 — 한국어 폴백은 그 화면의 KO 오염 | `::test_relation_legends_fall_back_to_the_source_language_for_an_unknown_lang` |
| 닫힌 관계 어휘(8종)는 뷰 언어 라벨로 결정적 매핑·자유 라벨은 태그가 되지 않고 통과 | `test_projection.py::test_closed_relation_types_map_to_language_labels_and_free_label_passes_through` |
| 압축 재료 없는 프로즈 절의 충실성 지적 → 재작성기 라우팅(성공 시 core 편집·실패·미주입은 미배선 기록) | `test_harness_wiring.py::test_faithfulness_finding_on_a_prose_field_routes_to_the_section_rewriter`·`::test_rewriter_failure_or_absence_still_records_the_unrouted_finding` |
| 구조 절 충실성 지적 — 대상 leaf가 유일할 때만 그 항목 재작성(0곳·다수는 미배선) | `test_harness_wiring.py::test_structural_section_rewrites_only_the_unique_target_leaf` |
| 수리 재번역 승급 — 지적 노트 콜만 승급 모델·전용 용도, 미주입은 종전 거동 | `::test_repair_retranslation_escalates_to_the_repair_model_and_purpose` |
| 감정 낱말이 종류 축에 섞여도 감정 축 하나로만 센다 | `::test_an_emotion_word_written_into_the_kind_axis_is_moved_back_to_its_own_slot` |
| 축 이전 delta는 감정을 지어내지 않고 격리한다 | `::test_an_edge_extracted_before_the_two_axes_existed_is_isolated_not_invented` |
| 추출 전용 두 축은 뷰에 남지 않는다 | `::test_the_extraction_only_axes_never_reach_the_view` |

## 재물질화 접점 — 승계 호출자 배선 · 추출 변경의 구간 밖 경계 뷰

승계 판정기와 적용 어댑터는 이미 있었고 없던 것은 파이프라인 호출자다(재물질화가 뷰를 draft로
내려놓고 끝나 증분 운영마다 어드민이 전 항목을 재승인했다). 추출 append도 재물질화 장부를 타지
않아, 요청 구간이 기존 뷰보다 좁은 잡에서 구간 밖 경계 뷰가 옛 delta로 남았다.

| 단정 | 테스트 |
|---|---|
| (a) 원인 전부 사람 해소분 + 새 신호 0 → approved 자동 승계·승격 큐 노출 | `test_succession_wiring.py::test_rematerialized_view_succeeds_approval_when_every_cause_is_human` |
| (b) 새 위험 신호가 붙으면 draft 강등(승격 큐 밖) | `::test_rematerialized_view_is_demoted_to_draft_when_a_new_risk_signal_appears` |
| (c) 사람 미검토 원인이 하나라도 섞이면 승계 불가·재승인 요구 | `::test_rematerialized_view_requires_reapproval_when_a_machine_cause_is_mixed_in` |
| 원인 미상은 승계를 열지 않는다(빈 원인 목록이 「전부 사람」으로 읽히면 무단 자동 승인) | `::test_rematerialized_view_with_no_attributed_cause_does_not_succeed_approval` |
| 직전 뷰가 없는 신규 산출은 판정을 부르지 않는다(정상 승인 흐름) | `::test_newly_materialized_view_is_left_to_the_normal_approval_flow` |
| 게시 중인 뷰도 승계 대상(재게시 대기 = approved) | `::test_published_view_stays_succeedable_across_rematerialization` |
| 새 신호는 직전 뷰 대비 새로 켜진 것만이다 · 게이트·검역·격리 중 하나라도 걸리면 clean이 아니다 | `::test_succession_input_counts_only_signals_that_are_new_to_this_version`·`::test_succession_input_reports_gates_dirty_for_any_blocking_state` |
| 소화 성공한 사람 명령만 원인으로 남는다(실패 = 비차단 잔존은 원인 아님) | `::test_digested_human_command_is_recorded_as_a_human_resolved_cause`·`::test_failed_command_digestion_is_not_recorded_as_a_cause` |
| 추출 append가 재물질화 트리거·기계 원인으로 장부에 남는다 · 같은 체인 재append는 단일 트리거 | `::test_extract_append_registers_a_rematerialize_trigger`·`::test_repeated_extract_appends_to_one_chain_stay_a_single_trigger` |
| 신규 회차 0 증분 잡에서도 추출 변경이 닿는 뷰가 계획에 합류(전/후 대조) | `::test_extract_change_rematerializes_views_in_a_job_with_no_generation_range` |
| 요청 구간 밖 경계 뷰가 재물질화 대상에 합류(전/후 대조) | `::test_extract_change_rematerializes_boundary_views_outside_the_generation_range` |
| 추출 트리거의 후보 모수는 이미 산출된 뷰다(신규 뷰 산출은 요청 구간 plan 몫) | `::test_extract_trigger_does_not_create_views_that_were_never_materialized` |
| 결정론 06 append도 같은 장부를 탄다(곡 목록 변경 반경도 요청 구간과 무관) | `::test_deterministic_music_appends_also_ride_the_rematerialize_ledger` |
| A-2 — 원어 형제가 승인 계열이면 기계 재번역도 자동 승계 + 기계 승계 표식(raw) | `::test_a_machine_retranslation_succeeds_from_the_approved_source_view` |
| A-2 폐쇄 — 원어가 재승인 대기면 그 번역은 기계 승계로 열리지 않는다(과차단) | `::test_a_machine_retranslation_without_an_approved_source_awaits_reapproval` |
### 시즌 로컬 번호의 통산 환산 · 작품↔소스 엔트리 링크

| 단정 | 테스트 |
|---|---|
| 시즌 로컬 쌍(S02E05)이 축을 거쳐 통산으로 확정된다(파서가 확정하지 못한 파일) | `test_season_axis.py::test_season_local_pair_is_converted_to_the_running_ordinal`·`test_mapping_validate.py::test_season_local_file_is_confirmed_through_the_axis` |
| 시즌 폴더의 관례 번호는 그 시즌 안의 번호다(2기 - 01은 통산 26화) | `test_season_axis.py::test_sequel_entry_release_number_is_read_inside_its_season` |
| 파서가 통산으로 읽은 시즌 폴더 파일이 교정된다 — 2기 5화 자막이 통산 5화에 붙지 않는다 | `::test_running_number_reading_is_corrected_when_it_falls_outside_the_season`·`test_mapping_validate.py::test_season_entry_number_that_the_parser_read_as_running_is_corrected` |
| 시즌 로컬 읽기가 성립하지 않으면 통산 읽기가 남는다(2기 폴더의 30번) | `test_season_axis.py::test_running_number_reading_wins_when_the_season_local_reading_is_impossible` |
| 두 읽기가 다 성립하거나 둘 다 성립하지 않으면 확정하지 않는다 | `::test_both_readings_surviving_leaves_the_file_unconfirmed`·`::test_a_number_that_neither_reading_explains_stays_unconfirmed` |
| 절대 통산 표기가 우선하되 같은 시즌 축의 환산과 어긋나면 승자를 발명하지 않는다 | `::test_absolute_marking_beats_a_conflicting_release_season`·`::test_absolute_marking_and_season_conversion_that_disagree_go_to_the_queue`·`::test_absolute_marking_and_season_conversion_that_agree_confirm` |
| 축 시즌 좌표가 없거나(폴백 큐 회차) 좌표가 중복이면 환산하지 않는다 | `::test_axis_without_season_coordinates_changes_nothing`·`::test_duplicate_season_coordinates_are_ambiguous`·`test_mapping_validate.py::test_ambiguous_season_conversion_keeps_the_episode_open` |
| 등록 유래 시즌 없이는 파일명 시즌만으로 축을 뒤지지 않는다(파일 세트 축 ≠ 우리 축) | `test_season_axis.py::test_entry_season_is_required_for_conversion`·`::test_season_signal_rejects_a_release_season_that_contradicts_the_entry`·`::test_season_signal_needs_a_single_release_number` |
| 파서가 배제한 형태(묶음·범위·특별편)를 환산이 되살리지 않는다 · 범위 한정 규율 불변 | `::test_files_that_claim_no_episode_are_not_resurrected_by_the_season_axis`·`test_mapping_validate.py::test_season_conversion_stays_inside_the_requested_scope` |
| 소스 발견이 작품↔엔트리 대응을 영속하고 재발견이 갱신한다(사라진 엔트리는 남긴다) | `test_subtitle_source_entry.py::test_source_discovery_persists_the_entry_correspondence`·`::test_rediscovery_updates_the_correspondence_without_dropping_it`·`test_pg_pipeline_stores.py::test_subtitle_source_entry_upsert_refreshes_the_link_and_keeps_first_seen` |
| 부재 후보가 그 회차 시즌의 엔트리를 싣는다 · 엔트리가 하나면 전 회차가 그것 · 특정 불가면 비운다 | `test_subtitle_source_entry.py::test_absence_candidate_carries_the_entry_of_its_own_season`·`::test_a_single_entry_serves_every_episode`·`::test_an_undetermined_entry_leaves_the_link_empty` |
| 진입 링크가 큐 표면까지 도달하고, 대응이 없어도 확인 대기분은 사라지지 않는다 | `::test_absence_queue_exposes_the_source_entry_link`·`::test_absence_row_survives_a_missing_entry_correspondence`·`test_pg_contract_store.py::test_absence_queue_joins_the_persisted_source_entry_link` |
| 확정분에서도 진입 링크는 최신으로 유지된다(엔트리 개명 반영) | `test_pg_pipeline_stores.py::test_subtitle_absence_issue_round_trips_its_entry_link` |
| 0화부터 세는 파일 세트(무직전생 2기 `S02E00`~`E24`) — 번호 집합에 0이 있고 최댓값 = 시즌 회차 수 − 1일 때만 +1(시즌 단위 · 파트 2 폴더 포함) · 특별편 E00·불완전 세트는 종전대로 · 어댑터가 시즌별 번호 집합을 싣는다 | `test_season_axis.py::test_a_zero_based_release_season_is_shifted_by_one`·`::test_an_episode_zero_special_next_to_one_based_numbering_does_not_shift`·`::test_an_incomplete_zero_based_set_is_left_as_before` |
| 시즌 표기 뒤의 통산 번호(`S03E38`·파트 2를 시즌 4로 센 `S04E50`) — 시즌 길이를 넘고 그 시즌 통산 범위 안일 때만 통산으로 · 길이 이하·범위 밖은 종전대로 미확정(전편 단일 폴더의 `S02E001` 불변) | `test_season_axis.py::test_a_season_marked_running_number_confirms_when_it_cannot_be_season_local`·`::test_a_season_marked_number_inside_the_season_length_is_not_read_as_running`·`::test_a_season_marked_running_number_outside_the_entry_season_stays_unconfirmed` |
| 파트 분할 시즌(엔트리 둘) — 맨 번호는 시즌 로컬로 읽지 않고 큐로 · 시즌 표기·절대 표기·범위 밖 통산 번호는 종전대로 · 어댑터가 시즌별 엔트리 수를 후보에 싣는다 | `test_season_axis.py::test_a_bare_number_from_a_split_season_folder_is_not_read_as_season_local`·`::test_a_sequel_marked_part_file_goes_to_the_queue_too`·`::test_a_running_number_in_a_split_season_still_confirms_when_no_season_local_reading_exists`·`::test_a_season_pair_in_a_split_season_still_converts`·`::test_absolute_marking_in_a_split_season_keeps_its_verdict`·`test_mapping_validate.py::test_a_bare_number_from_a_split_season_folder_is_queued_instead_of_bound` |
| 뷰 교체가 기존 컬럼 자리를 지키고 진입 링크는 LEFT 조인이다 | `test_migration_security.py::test_absence_queue_replacement_keeps_the_original_columns_in_place`·`::test_absence_queue_carries_the_source_entry_link_without_dropping_rows`·`::test_source_entry_table_keys_on_the_same_entry_identifier_as_mapping_rows` |
## 압축 카드 그룹 귀속 결정론

카드 순서는 프롬프트 약속이었고 검증은 **개수**까지였다 — 그룹을 뒤섞어 낸 산출이 그대로 통과해
카드가 남의 회차 좌표를 달 수 있었다(노출 상한 구조라 스포일러는 아니고 회차 표기의 정확도 문제).
순서를 산출 검증으로 승격한다: 카드가 자기 그룹 번호를 밝히고, 코드가 그 번호로 원 그룹 축(시간순)에
되꽂는다. 번호가 1..N 순열이 아니면 귀속을 말할 수 없으므로 폐기 — 실패 방향은 종전과 같은 raw 폴백이다.

| 단정 | 테스트 |
|---|---|
| 순서를 바꿔 낸 카드가 원 그룹 축으로 되돌려져 좌표가 제 회차에 붙는다 | `test_materialize_compaction.py::test_reordered_cards_are_restored_onto_their_own_group_axis` |
| 번호 미기재·중복 = 귀속 불명 → 폐기·raw 폴백(격리 아님) | `::test_cards_whose_group_numbers_are_not_a_permutation_fall_back_to_raw_items` |
| 재정렬 산출에 그룹 번호가 남지 않는다(영속·payload 오염 0) | `tests/pipeline/process/test_summary.py::test_cards_returned_out_of_order_are_sorted_back_onto_the_group_axis` |
| 미기재·중복·범위 밖 번호는 압축 실패다 | `::test_cards_without_a_usable_group_number_are_discarded` |
| 그룹 번호가 응답 파싱에서 살아남는다(문자열 필드만 통과시키던 경로 확장) | `tests/pipeline/process/test_llm_bindings.py::test_compact_cards_uses_the_structured_boundary_and_keeps_group_order` |

## 규칙표의 죽은 코드 소유 선언

프로즈 3블록(04·05·07)의 `summary` 코드 소유 선언은 계약에서 그 필드가 사라진 뒤로 아무 연산도
하지 않았다 — 유도는 계약에 있는 경로만 뺄 수 있으므로 결과가 완전히 같다. 선언만 남으면 읽는
사람은 아직 코드가 채우는 요약 문단이 있다고 오해한다. 선언을 지우고, 같은 표류를 다음 계약
개정에서 바로 잡도록 계약 대조를 테스트로 세운다.

| 단정 | 테스트 |
|---|---|
| 코드 소유 선언은 전부 계약에 실재하는 경로다(죽은 선언 0) | `test_block_payload_schema.py::test_every_code_owned_declaration_still_matches_a_contract_field` |

## 압축 카드 생산 단계 분리 (뷰 조립 → 앞선 DAG 노드)

카드 행 하나를 두 언어 뷰가 나눠 쓰는데 생산이 뷰 조립의 곁다리였다 — 먼저 도착한 뷰가 심부름을
떠맡는 구조라 셋이 함께 틀어졌다. 물질화 단위가 병렬이라 두 언어가 동시에 「없음」을 보면 각자 만들어
나중 쪽이 덮었고, 생산 실패는 조용한 원문 폴백으로 묻혔으며, 입력 해시는 카드가 조립 **도중**에
생기는 탓에 카드 실재를 담을 수 없었다. 실측(진격의 거인): 같은 경계에서 한국어는 카드를 실었는데
영어는 못 실은 뷰 20장이 해시상 「이미 있음」으로 스킵돼 굳어 있었다(반대 방향 0건).

생산을 `compact` 노드(선행 process·후행 materialize)로 떼고, 단위에서 언어 축을 없애고, 카드 참조에
**실재 본문 지문**을 실어 해시가 카드 실재를 보게 한다.

| 단정 | 테스트 |
|---|---|
| 계획 축 = 회차 전량 × 압축 대상 블록(요청 구간 밖 결손도 채운다) | `::test_the_plan_covers_every_boundary_not_just_the_requested_range`·`::test_the_plan_skips_blocks_that_can_never_compact`·`::test_a_title_with_no_episodes_plans_nothing` |
| 2단 검증 = 그 **콘텐츠 버전**의 카드 실재(행 존재 아님·할 일 없음은 완료) | `::test_a_missing_card_is_not_an_existing_artifact`·`::test_a_produced_card_makes_the_unit_skippable`·`::test_a_card_of_another_content_version_does_not_count_as_present`·`::test_a_boundary_below_the_threshold_has_nothing_to_build` |
| 생산 = 뷰가 찾을 그 키·버전으로 영속 · 이미 있으면 콜 0 · 경계 미주입은 산출에 남는다 | `::test_the_stage_persists_the_card_the_view_will_look_for`·`::test_an_existing_card_costs_no_call`·`::test_a_stage_without_a_client_produces_nothing_and_says_so` |
| 실패가 **이 단위의 격리**로 드러난다(카드 형태·누출) · 전송 실패는 삼키지 않는다 | `::test_a_discarded_card_isolates_the_unit_instead_of_falling_back_quietly`·`::test_a_leaking_card_isolates_the_unit`·`::test_a_transport_failure_is_not_swallowed` |
| 새 카드가 그 경계의 기존 뷰를 재물질화 후보로 올린다 · 재사용은 트리거 0 | `::test_a_new_card_triggers_rematerialization_of_the_views_that_share_it`·`::test_a_reused_card_triggers_nothing` |
| 격리율 분모 = **카드가 필요한** 단위(분모 0은 비율 0) | `::test_the_isolation_denominator_counts_only_the_boundaries_that_need_a_card`·`::test_producing_every_card_clears_the_isolation`·`::test_a_title_that_needs_no_card_reports_a_zero_ratio_not_a_division_error` |
| 조립은 카드를 만들지 않는다(뷰 레인에 압축 클라이언트 없음) | `test_pipeline_assembly.py::test_the_view_lane_no_longer_holds_a_summary_client` |

## 압축 카드 재사용 축의 이름 노출 정책

재사용 판정은 뷰 좌표·항목 선택 서명·생성 정체성(프롬프트·모델)까지였다 — 카드가 어떤 이름을 말해도
되는지를 정한 **이름 노출 정책**은 축 밖이라, 정책을 조인 뒤에도 옛 카드가 그대로 실렸다. 게시 게이트가
현행 정책으로 다시 마스킹하므로 실패 방향은 누출이 아니라 과차단이지만, 개정된 정책이 카드 본문에
도달하지 못하는 품질 공백이다. 재사용 축에 **이 경계의 마스킹 표면 집합** 지문을 더한다(정책표 전량이
아니라 경계 스코프 — 이 경계의 판정을 바꾸지 않는 교정까지 전 카드를 재생산시키지 않기 위해).

| 단정 | 테스트 |
|---|---|
| 이 경계에서 마스킹되는 이름이 새로 생기면 재사용이 무효화되고 재생산 경로를 탄다 | `test_materialize_compaction.py::test_cards_regenerate_when_the_name_policy_masks_a_new_name_at_this_boundary` |
| 이 경계의 판정을 바꾸지 않는 정책 교정은 재사용을 유지한다(과잉 무효화 0) | `::test_cards_stay_reused_when_a_policy_edit_does_not_change_this_boundary` |

## 요약 격리 사유

길이 상한 위반 격리와 누출 폐기 격리가 격리 행에서 같은 모양이었다 — 갈래를 되짚을 단서가 「누출
이름 목록이 비었는가」뿐이고, 그 빈 목록은 「누출 아님」과 「이름 미확보」를 구분하지 못한다. 검수
화면에서 편집 품질 문제와 스포일러 문제가 섞이는 자리다. 폐기 갈래를 코드 어휘(leak · over-length ·
card-shape)로 세우고 격리 행에 그대로 스탬프한다(0085 — 기존 행은 NULL, backfill 없음: 요약
서브스테이지가 매 실행 그 작품의 격리 집합을 권위적으로 교체하므로 다음 실행에서 채워진다).

| 단정 | 테스트 |
|---|---|
| 폐기 갈래가 산출에 값으로 남는다(누출·길이·카드 형태) | `tests/pipeline/process/test_summary.py::test_roll_season_discards_on_future_name_leak`·`::test_season_summary_over_the_length_cap_is_isolated_after_retries`·`::test_cards_without_a_usable_group_number_are_discarded` |
| 한 실행에서 난 두 갈래가 격리 행에서 갈린다 | `tests/pipeline/process/test_node.py::test_node_summary_isolation_rows_carry_the_discard_reason` |
| 사유가 영속을 왕복한다 | `tests/contract/test_pg_pipeline_stores.py::test_process_summary_isolation_reason_round_trips_per_discard_branch` |
| 어휘 밖 사유는 제약이 막는다(코드 어휘와 같은 집합) | `::test_process_summary_isolation_rejects_a_reason_outside_the_discard_vocabulary` |
| 사유 스탬프 이전 행은 NULL로 읽힌다(갈래를 지어내지 않는다) | `::test_process_summary_isolation_reason_is_nullable_for_rows_written_before_the_stamp` |
## 게시 표면 — 내림의 서빙 이관·삭제 채널·수기 곡 원천 승격 (독립 블록)

내림이 게시 표면에서 실효가 없던 두 구멍을 막는다: 게시본을 지울 표면 자체가 없었고(전이만 하고
서빙은 그대로), 내림이 스테이징 뷰 행 상태라 재물질화 한 번이 그 사실을 지웠다. 억제 장부를 게시
계약 표면이 영속하고 게시 경로가 그것을 대조한다. 수기 곡 등재의 조용한 공백도 같은 계약 표면 몫이다.

| 단정 | 결정적 | 라이브 |
|---|---|---|
| 게시본 삭제는 그 아이템만 지우고 재수행해도 성공이다(멱등) | `test_publish_suppression.py::test_deleting_a_view_removes_only_that_item_from_serving`·`::test_deleting_a_view_that_is_not_there_is_a_success_not_an_error` | `::test_boto_target_delete_is_idempotent_on_dynamodb_local`(`-m dynamodb`) |
| 내림은 억제 장부에 남고 게시본을 서빙에서 지운다(반려 경로도 같다) | `::test_hide_records_the_suppression_and_removes_the_published_item`·`::test_hide_stamps_who_hid_it_and_why`·`::test_spoiler_rejection_also_removes_the_published_item` | `::test_pg_hide_writes_the_ledger_and_blocks_requeue_until_release`(`-m pg`) |
| 재억제는 최초 스탬프를 덮지 않고, 내릴 게시본이 없는 뷰는 장부에도 안 오른다 | `::test_hiding_the_same_view_twice_keeps_the_first_stamp`·`::test_a_view_that_was_never_published_leaves_no_suppression` | `::test_pg_hiding_twice_while_active_keeps_one_ledger_row` |
| 재생성·재승인이 몇 번 돌아도 억제 중인 뷰는 승격 큐에도 직접 승격에도 나가지 않는다 | `::test_a_regenerated_and_reapproved_view_stays_out_of_the_promotion_queue`·`::test_promoting_a_suppressed_row_directly_puts_nothing` | 상동(`::test_pg_hide_writes_the_ledger_and_blocks_requeue_until_release`) |
| 재생성된 게시본은 draft·validated·approved 어느 칸에 있어도 내릴 수 있다(게시 이력 없는 행은 계속 거부) | `::test_hide_reaches_a_published_item_whose_row_walked_back_up_to_validated`·`::test_hide_reaches_a_published_item_whose_row_was_already_reapproved`·`::test_a_validated_view_without_a_published_item_is_still_not_hideable` | `test_migration_security.py::test_hide_reaches_every_state_the_regeneration_path_walks_through` |
| 억제 중인 뷰는 게시 마킹도 받지 않는다(큐를 읽은 뒤 내림이 끼어든 창) | `::test_marking_published_is_refused_while_the_view_is_suppressed` | `test_migration_security.py::test_publish_marking_is_refused_while_a_suppression_is_active` |
| 해제의 형태 위반은 두 어댑터가 같은 예외를 낸다(키 결손) | `::test_release_rejects_a_key_that_is_missing_a_tuple_field` | `::test_pg_release_rejects_a_key_outside_the_block_vocabulary` |
| 억제는 뷰 4튜플 단위다 — 이웃 블록의 승격은 그대로 돈다 | `::test_an_unsuppressed_neighbour_still_promotes` | — |
| 해제는 어드민 명시 명령이고 그 뒤에야 재게시가 열린다(이력은 남는다) | `::test_release_reopens_publication_and_leaves_the_command_record`·`::test_release_keeps_the_hide_history_instead_of_erasing_it`·`::test_a_released_view_can_be_hidden_again_as_a_new_ledger_entry` | `::test_pg_release_stamps_the_row_instead_of_deleting_the_hide_record`·`::test_pg_rehide_after_release_opens_a_new_ledger_row` |
| 억제 중이 아닌 뷰의 해제는 거짓을 돌려주되 판단 기록은 남긴다 | `::test_releasing_a_view_that_is_not_suppressed_reports_false_but_still_records` | — |
| 어드민이 계약 함수를 직접 불러 내린 분도 정합 패스가 서빙에서 거둔다 | `::test_the_enforcement_pass_clears_items_hidden_outside_this_module`·`::test_suppressed_views_lists_only_the_active_entries_of_that_anime` | — |
| 게시본 스토어 포트도 표면 일치 대조를 받는다(삭제 채널 발산 = 내림 무효화) | `test_store_surface_parity.py::test_every_protocol_surface_exists_on_both_adapters[promotion-target]`·`::test_surface_parameter_names_match_the_protocol[promotion-target]` | — |
| 원천 선언이 없던 작품의 수기 곡 등재가 원천을 올리고 삽입곡 블록을 합류시킨다 | `test_song_surface.py::test_manual_song_on_a_sourceless_anime_promotes_the_source_and_joins_the_block`·`::test_a_second_manual_song_does_not_duplicate_the_music_block` | `::test_contract_function_promotes_an_undeclared_music_source`(`-m pg`) |
| 이미 원천이 선 작품·등록 전 작품은 승격 대상이 아니다(등재 자체는 성공) | `::test_a_wiki_catalog_anime_keeps_its_declared_source`·`::test_a_song_for_an_unregistered_anime_still_lands_without_a_config` | `::test_contract_function_leaves_a_declared_source_alone`·`::test_contract_function_registers_a_song_for_an_anime_without_a_config` |
| 게시 판단 2종(내림·해제)에 소화기가 있다 — 미등록은 잡마다 오보를 쌓는다 | `test_pipeline_assembly.py::test_build_pipeline_registers_digesters_for_wired_command_types` | — |
| DDL 텍스트 단정 — 활성 억제 유일성·해제의 비파괴·전이와 기록의 동시성·큐 필터·승격 규칙 | `test_migration_security.py::test_suppression_ledger_keeps_at_most_one_active_row_per_view` 외 8건 | — |

## 되돌리기 표면 — 등록 철회·적재 취소·곡 검수·clean 전이 (독립 블록)

만드는 방향의 표면만 있고 **무르는 방향**이 비어 있던 자리를 메운다. 등록에는 철회가 없어서 잘못
올린 작품을 멈추는 유일한 수단이 설정을 망가뜨려 잡이 거부되게 만드는 것이었고(그 우회는 결손과
의도된 철회를 구분하지 못해, 다음 사람이 설정을 채워 주면 철회가 조용히 풀린다), 적재된 명령에는
취소가 없어서 잘못 적재한 교정을 다음 잡이 소화하기 전에 회수할 방법이 0이었다. 곡은 반대 형태다 —
쓰기 경로는 완비인데 읽을 표면이 없어 편집 가능 범위가 실질 0이었다. clean 전이는 계약 문면이
파이프라인 전담으로 선언해 놓고 부르는 곳이 없던 미배선이다.

| 단정 | 결정적 | 라이브 |
|---|---|---|
| 철회는 게시본을 전량 거두고 게시 상한까지 없앤다(재물질화로 draft에 내려앉은 뷰의 게시본도 포함) | `test_registration_withdrawal.py::test_withdrawal_removes_every_published_item_and_the_publish_ceiling`·`::test_withdrawal_also_removes_items_of_views_that_fell_back_to_draft` | — |
| 철회는 표시지 삭제가 아니다 — 설정 행·스테이징 생성물이 그대로 남고 재등록이 곧 복원이다 | `::test_withdrawal_preserves_the_staging_rows_and_the_registration_row`·`::test_reregistration_restores_the_anime_without_a_separate_release_surface` | `::test_sql_withdrawal_stamps_the_row_instead_of_deleting_it`·`::test_sql_reregistration_clears_the_withdrawal` |
| 미등록 철회·실행 중 잡 보유는 명시 거부다(자동 잡 취소 발동 0) | `::test_withdrawing_an_unregistered_anime_is_refused_instead_of_reported_as_done`·`::test_withdrawal_is_refused_while_a_job_is_running_and_does_not_cancel_it` | `::test_sql_withdrawal_rejects_the_same_violations_as_python`·`::test_sql_withdrawal_is_refused_while_a_job_is_running` |
| 재철회는 최초 스탬프를 유지하고 성공이다(반환의 의미 = 철회 상태) | `::test_withdrawing_twice_is_a_success_that_keeps_the_first_state` | `::test_sql_withdrawal_is_idempotent_and_keeps_the_first_stamp` |
| 철회된 작품은 승격 큐에서도 빠지고 직접 승격도 서지 않는다(재등록이 다시 연다) | `::test_a_withdrawn_anime_stays_out_of_the_promotion_queue`·`::test_promoting_a_view_of_a_withdrawn_anime_directly_puts_nothing`·`::test_reregistration_reopens_promotion` | `::test_sql_promotion_queue_drops_the_views_of_a_withdrawn_anime` |
| 어드민이 계약 함수를 직접 부른 철회분도 정합 패스가 서빙에서 거둔다(살아 있는 작품은 그대로) | `::test_the_enforcement_pass_clears_items_of_an_anime_withdrawn_outside_this_module`·`::test_the_enforcement_pass_leaves_a_live_anime_alone` | — |
| 철회된 작품의 잡은 시작 자체가 거부되고, 재등록하면 다음 잡이 그대로 돈다 | `test_lifecycle.py::test_job_on_a_withdrawn_anime_is_rejected_with_its_own_reason`·`::test_a_reregistered_anime_runs_again` | — |
| 취소는 미소화 명령을 소화 모수에서 뺀다(소화 표시가 붙지 않는다·취소자·사유·시각이 남는다) | `test_command_cancellation.py::test_canceling_an_unfulfilled_command_drops_it_from_the_digest_pool`·`::test_cancellation_records_who_pulled_it_and_why` | `::test_sql_cancel_stamps_the_row_and_keeps_it_unfulfilled`·`::test_pg_adapters_agree_on_the_pool_and_the_refused_mark` |
| 소화분·미존재 취소는 사유를 갈라 거부하고, 재취소는 최초 스탬프를 유지한다 | `::test_canceling_a_fulfilled_command_is_refused_with_its_own_reason`·`::test_canceling_a_command_that_does_not_exist_is_refused`·`::test_canceling_twice_is_a_success_that_keeps_the_first_stamp` | `::test_sql_cancel_rejects_a_fulfilled_or_missing_command` |
| 잡이 읽은 뒤 취소가 끼면 소화 마킹이 0행으로 떨어지고 그 사실이 관측에 남는다(정상 명령은 그대로 마킹) | `::test_a_command_canceled_mid_digestion_is_refused_the_fulfilment_mark`·`::test_marking_a_live_command_still_succeeds` | `::test_sql_schema_blocks_a_fulfilment_written_around_the_contract` |
| 곡 검수 표면이 수집·수기 곡을 첫 등장 순으로 내고, 자산이 되지 못한 줄을 그 뒤에 행으로 싣는다 | `test_song_review_surface.py::test_the_queue_carries_collected_and_manual_songs_in_first_appearance_order`·`::test_a_line_that_did_not_become_an_asset_still_shows_up_as_a_row`·`::test_unparsed_lines_sort_after_the_asset_rows` | `::test_sql_song_review_view_puts_assets_and_unparsed_lines_on_one_surface`·`::test_pg_adapter_reads_both_new_surfaces` |
| 미해석 줄이 재등재 호출 인자를 전부 나르고, 소스가 고쳐지면 다음 수집에서 사라진다 | `::test_an_unparsed_line_carries_everything_the_reregistration_call_needs`·`::test_a_line_fixed_in_the_source_disappears_from_the_queue_on_the_next_collection` | — |
| 미해석 줄은 수집 경로에만 생긴다(사람 입력은 적재 시점 거부) · 범위 밖 곡은 고칠 줄이 아니다 | `::test_a_manual_registration_never_lands_as_an_unparsed_line`·`test_music_scope.py::test_out_of_range_songs_are_not_recorded_as_lines_to_fix` | — |
| 수집 노드가 그 줄을 표에 남긴다(마커는 잡과 함께 사라진다) | `test_music_source_wiring.py::test_unparsable_row_is_isolated_with_a_marker_and_the_rest_survives` | — |
| 요약 격리 표면이 폐기 갈래를 값으로 낸다(사유 스탬프 이전 행은 갈래를 지어내지 않는다) | `test_song_review_surface.py::test_the_isolation_surface_separates_the_discard_branches`·`::test_a_row_written_before_the_reason_stamp_reads_as_unknown_rather_than_a_guess` | `::test_sql_summary_isolation_view_exposes_the_discard_branch` |
| 신규 산출 뷰는 착지 직후 게이트가 깨끗하면 validated로 올라간다(검역·게이트 결손 뷰는 draft 유지) | `test_clean_transition_wiring.py::test_a_newly_materialized_view_with_clean_gates_lands_validated`·`::test_a_quarantined_view_stays_in_draft`·`::test_a_view_that_failed_a_gate_stays_in_draft` | `::test_pg_new_view_walks_to_validated_through_the_production_slot`·`::test_pg_quarantined_view_stays_in_draft_through_the_production_slot` |
| 재물질화 뷰는 승계 갈래로 가고 clean 전이가 그 자리에 끼지 않는다(두 갈래가 한 쓰기에서 겹치지 않는다) | `::test_a_rematerialized_view_takes_the_succession_branch_instead`·`::test_the_landing_row_is_written_before_the_transition_is_asked_for` | `::test_pg_rematerialized_view_is_not_walked_up_by_the_clean_transition` |
| 신설 표면 4종이 두 어댑터에 다 있다(교차 공백 = 프로덕션만 못 읽는 상태) | `test_store_surface_parity.py::test_every_protocol_surface_exists_on_both_adapters[contract-store]`·`::test_surface_parameter_names_match_the_protocol[contract-store]` | — |
| DDL 텍스트 단정 — 철회 스탬프 짝·취소 축의 비파괴·소화·취소 동시 금지·미해석 줄의 좌표 부재·GRANT 범위 | `test_registration_withdrawal.py::test_withdrawal_stamp_keeps_time_and_actor_together` 외 11건 | — |

## 이름 노출(reveal) 산정 — 원문 증거 배선·자막 표면 계약 (실검수 수정)

도입 회차가 「엔티티를 처음 민팅한 회차」로만 잡혀, 줄거리 원문이 이미 쓴 이름이 그 회차 뷰에서 전
블록 마스킹됐다. 자막 축 백스톱도 서술 문장이 정책 키가 되어 통째로 무력했다. 두 축을 산출 층에
실배선하고, 표기가 갈린 같은 인물의 근거가 sentinel에 막히지 않게 잇는다. 실패 방향은 과차단 불변.

| 단정 | 테스트 |
|---|---|
| 표면 자리에 온 서술은 거부된다(실측 문장 6종 — 일본어 서술문·한국어 완성문·'이름 노출' 꼬리말) | `test_name_surface.py::test_narration_in_the_surface_slot_is_rejected` |
| 순수 이름 표면은 표기 그대로 통과하고 언어 태그는 스크립트에서 코드가 찍는다 | `::test_plain_name_surfaces_pass_the_contract`·`::test_accepted_surface_keeps_the_original_script_and_spelling`·`::test_language_tag_is_stamped_from_the_script` |
| derive가 서술과 표면을 나눠 적재하고, 표면 자리의 서술은 마커를 남기며 근거가 되지 못한다 | `test_subtitle_derive.py::test_derive_persists_the_name_surface_apart_from_the_narration`·`::test_derive_rejects_a_narration_in_the_surface_slot_and_marks_it` |
| 원문 언급 회차가 도입 회차를 내린다(1화 줄거리가 이름을 쓴 인물 — 민팅 회차 2 → 1) | `test_source_scan.py::test_prose_mention_lowers_the_reveal_to_the_episode_that_wrote_the_name` |
| 대조군 — 그 회차 원문에 이름이 없으면 근거가 없어 계속 가려진다(과차단 유지·상향 0) | `::test_name_absent_from_the_prose_yields_no_evidence`·`::test_scan_never_raises_the_reveal`·`::test_partial_word_match_is_not_a_mention` |
| 스캔은 연결된 KO 표기로도 원문을 훑는다(줄거리가 한국어인 작품에서 영어 표시명은 본문에 없다) | `::test_linked_ko_surface_is_scanned_alongside_the_display_name` |
| 교차 스크립트 연결이 KO·JA 표면의 하향을 성립시킨다(연결이 없으면 그 축은 구조적으로 전부 불발) | `test_reconcile.py::test_reconcile_downgrades_through_a_cross_script_surface_link`·`::test_reconcile_without_a_link_leaves_the_cross_script_surface_unmatched` |
| 연결 경로도 완전 일치 경로와 같은 규율 — 복수 엔티티 연결은 하향 금지, 본명은 제외 | `::test_reconcile_link_to_multiple_entities_does_not_downgrade`·`::test_reconcile_link_does_not_downgrade_a_real_name` |
| 자막 근거가 로스터 sentinel을 선점하고, 표기가 갈려도 원어 병기가 그 둘을 잇는다 | `pipeline/process/test_name_policy.py::test_build_policy_subtitle_evidence_preempts_the_roster_sentinel`·`::test_build_policy_roster_row_inherits_subtitle_evidence_from_a_reading`·`::test_build_policy_roster_row_takes_the_earliest_evidence_among_readings` |
| 근거가 없으면 sentinel 그대로이고, 잔존 sentinel 행 수가 관측 지표로 나온다(조용한 성공 0) | `::test_build_policy_roster_row_stays_sentinel_without_any_evidence`·`::test_sentinel_rows_expose_the_unresolved_names` |
| 같은 인물이 레지스트리 행·로스터 행으로 갈려도 노출 근거는 하나 — 엔트리 표기가 레지스트리 표면과 맞으면 그 회차를 쥔다 | `pipeline/process/test_name_policy.py::test_build_policy_roster_row_inherits_the_reveal_of_a_matching_registry_surface`·`::test_build_policy_emits_the_registry_ko_duplicate_carrying_the_entity_reveal`·`::test_build_policy_takes_the_earliest_evidence_across_subtitle_and_registry_axes`·`::test_build_policy_is_idempotent_for_the_split_row_scenario` |
| 전파는 상속 회차 이전 마스킹·무근거 표면 마스킹·가면↔본명 경계를 그대로 둔다(안전망 불변) | `::test_build_policy_masks_the_split_row_surfaces_before_the_inherited_reveal`·`::test_build_policy_keeps_masking_surfaces_that_no_registry_entity_holds`·`::test_build_policy_does_not_unmask_a_real_name_through_a_mask_alias` |
| 갈린 sentinel 행은 파이프라인 재실행이 같은 키에 덮어써 수렴한다(데이터 수술 0·2회차 재진입 0) | `pipeline/process/test_node.py::test_node_rerun_heals_a_stored_sentinel_row_that_split_from_its_entity` |
| 수집된 원어 표기가 가나 자막 표면과 KO 로스터 표기를 잇는다(로스터 병기가 로마자뿐인 문서) | `pipeline/process/test_node.py::test_node_collected_native_links_a_kana_subtitle_reveal_to_the_korean_roster_name`·`::test_node_native_reading_does_not_become_a_masking_surface` |
| 이을 축이 없거나 모호하면 잇지 않는다 — 무근거 마스킹 유지·동명이인 원어 표기는 승자 발명 금지 | `::test_node_keeps_masking_the_roster_name_when_no_collected_native_links_it`·`::test_node_does_not_link_a_native_that_two_characters_claim_under_one_latin_name` |
| 별칭의 원어 표기는 표시명 행의 근거가 아니다(가면 표기로 본명이 열리지 않는다) | `::test_node_does_not_open_a_real_name_through_the_native_of_its_alias` |
| 글로서리 상속 축의 조회 키는 정규화 이름 키다(띄어쓰기·가운뎃점 이형에서 비지 않는다) | `::test_node_inherits_the_glossary_reveal_across_a_spacing_variant_of_the_same_name`·`pipeline/process/test_name_policy.py::test_halfwidth_middle_dot_subtitle_surface_preempts_the_roster_sentinel` |
| 원어 표기 축이 붙은 뒤의 재실행이 기존 sentinel 기판을 수렴시킨다(데이터 수술 0·2회차 재진입 0) | `pipeline/process/test_node.py::test_node_rerun_heals_a_stored_sentinel_row_that_the_native_axis_now_links` |
| 원어 병기는 정책 행에 영속되는 스캔·대조 축이다 — 마스킹 표면 불포함·병합 합집합·완결도 축 편입·PG 정렬 영속 | `pipeline/process/test_name_policy.py::test_build_policy_persists_roster_readings_as_the_scan_axis`·`::test_merge_with_stored_unions_readings_like_surfaces`·`::test_policy_identity_tracks_readings_but_ignores_their_order`·`contract/test_pg_pipeline_stores.py::test_process_name_policy_readings_roundtrip` |
| 결정적 이름 스캔 우주 = 수집 캐릭터 2표기 ∪ 정책 표면·원어 병기(정책 표가 스캔 우주에 합류) | `test_store_bridge.py::test_combined_name_surfaces_union_policy_surfaces_and_readings` |
| 노출 하향 반경(name_reveal) 안이라도 이름 비접촉 뷰는 해시 성분 전체 불변(무의미 재생성 0) — 접촉 뷰만 마스킹 성분이 움직인다 | `test_materialize_prefix_components.py::test_every_hash_component_is_stable_across_a_reveal_release_the_view_never_mentions`·`::test_masking_component_moves_when_the_released_name_touches_the_view` |
| 이름 2표기 수집 — 두 표기를 다 가진 인물만, 이미지 토글과 무관, 원어 표기는 결측만 채운다 | `test_assets.py::test_collect_character_names_keeps_the_two_writings_of_one_person`·`::test_collect_character_names_drops_entries_that_carry_only_one_writing`·`test_collect_node.py::test_node_collects_character_names_even_when_image_toggle_is_off`·`test_http_transports.py::test_anilist_characters_carry_the_native_writing_and_fill_it_from_a_later_season`·`::test_anilist_characters_leave_a_missing_native_writing_empty`·`contract/test_pg_pipeline_stores.py::test_collect_character_name_round_trip_and_upsert` |
| 예고 구간은 꼬리 표지로만 열리고(본편 대사의 '예고'는 아니다), 표지가 없으면 자르지 않는다 | `test_subtitle_preview.py::test_preview_marker_in_the_tail_opens_the_preview_range`·`::test_preview_marker_in_the_body_is_ordinary_dialogue`·`::test_no_marker_means_no_preview_range` |
| 예고 구간에 걸친 사실은 플래그가 붙고 컷오프에서 다음 화로 센다 | `test_subtitle_derive.py::test_derive_flags_facts_grounded_in_the_next_episode_preview`·`test_store_bridge.py::test_reveal_evidence_counts_a_preview_fact_as_the_next_episode` |
| 하향 근거·정책 표면은 표면 필드만 소비한다(표면 없는 사실은 근거가 아니다) | `test_store_bridge.py::test_reveal_evidence_selects_only_name_exposure_facts`·`::test_reveal_evidence_skips_facts_without_a_name_surface`·`::test_name_exposure_facts_promote_only_the_surface_field` |
| 레지스트리 축 근거가 줄거리에서 나온다(브리지 관통) | `::test_source_prose_evidence_lowers_the_reveal_from_the_episode_synopsis` |
| 연결의 원천 = 글로서리 행(폐용 표기 포함), 지목할 표시명 행이 없으면 연결도 없다 | `::test_glossary_surface_links_bridge_ko_display_to_the_registry_display_name`·`::test_glossary_surface_links_skip_entries_without_a_registry_display_name` |
| 재생성만으로 문장형 표면·중복 행이 사라진다(데이터 마이그레이션 불요의 근거) | `::test_regenerated_facts_yield_policy_rows_without_sentence_keys_or_duplicates` |
| 조립이 두 근거 축과 연결을 함께 배선한다(하나만 서면 그 축의 증거가 통째로 사라진다) | `test_pipeline_assembly.py::test_reconcile_node_receives_both_reveal_axes_and_the_cross_script_link` |
| 0094 DDL — 멱등 확장·기존 행 기본값·언어 어휘 폐쇄·표면 보유 행만 색인 | `test_migration_subtitle_name_surface.py` 전량 |
| 모델 ↔ 0094 컬럼 왕복 + 어휘 밖 언어 태그 거부(`-m pg`) | `contract/test_pg_pipeline_stores.py::test_subtitle_name_surface_and_preview_flag_round_trip`·`::test_subtitle_fact_rejects_an_unknown_name_language_tag` |
## 보강의 사실 기반 전환 — 닫힌 목록 참조·앵커 승계·사유 세분화·참조 형식

실행에서 보강 후보 90건 중 89건이 같은 사유로 자동 반려돼 보강 레인이 무산출이었다. 원인은 둘이다:
ⓐ 자막이 일본어인데 보강 본문이 영어라 주장 문장↔자막 줄 대조가 원리적으로 0이었고, ⓑ 89건은 근거
자체가 없어서 「모델이 산출을 못 냈다」가 「인용을 조작했다」로 기록됐다. 여기에 참조 엔티티가
표면 문자열로 나와 수용 조건 ⑤가 내용과 무관하게 상시 실패한 축이 겹쳤다. 발췌 대조 라운드를 지나
지금은 입력 자체가 자막 전문이 아니라 **그 회차 파생 사실 목록**(1-기반 번호)이고, ①은 닫힌 목록
번호 대조다 — 언어 축 문제는 구조적으로 우회되고, 자막 원문이 보강 콜에 아예 실리지 않는다.
수용 조건 5종의 의미와 자동 승격 정책은 그대로이고, 바뀐 것은 ①의 술어다.

| 단정 | 결정적 |
|---|---|
| 사실 목록의 번호는 코드의 전순서다(첫 앵커·유형·본문) — 어댑터 순서·입력 순서와 무관하게 같은 번호 | `test_fact_refs.py::test_eligible_facts_order_is_independent_of_input_order`·`::test_eligible_facts_breaks_anchor_ties_by_type_then_content`·`test_enrich.py::test_enrich_fact_numbering_follows_anchor_order_not_store_order` |
| 예고 구간 사실은 목록에서 빠진다(다음 화 근거 통로 차단) — 예고뿐이면 근거 0 | `test_fact_refs.py::test_eligible_facts_excludes_preview_facts`·`test_enrich.py::test_enrich_preview_only_facts_leave_no_evidence` |
| 번호 렌더는 1-기반 + 유형 라벨 | `test_fact_refs.py::test_numbered_facts_renders_one_based_numbers_with_type_labels` |
| 목록 안 번호 참조 = ① 성립 + 앵커 합집합 승계(계약 뷰의 「자막 줄 번호」 의미 불변) | `test_fact_refs.py::test_verify_fact_refs_in_range_refs_ground_with_anchor_union`·`test_enrich.py::test_enrich_line_anchors_are_the_union_of_referenced_fact_anchors` |
| 목록 밖 번호 = 조작 → 자동 반려(사람 큐 미적재) · 중복 참조는 접되 조작이 아니다 | `test_fact_refs.py::test_verify_fact_refs_out_of_range_ref_is_a_fact_absent_defect`·`::test_verify_fact_refs_duplicates_fold_without_counting_as_fabrication`·`test_enrich.py::test_enrich_fabricated_fact_ref_auto_rejects_without_human_queue` |
| 서술(claim) 보조 대조는 같은 문자 계열일 때만 걸고, 다른 계열·빈 서술은 생략한다(번역 경유 대조 금지) — 같은 번호 다발은 순서 무관·보수 접기(어긋난 서술이 뒤에 있어도 잡힌다) | `test_fact_refs.py::test_verify_fact_refs_same_script_claim_mismatch_is_a_defect`·`::test_verify_fact_refs_skips_the_claim_check_across_scripts`·`::test_verify_fact_refs_empty_claim_skips_the_auxiliary_check`·`::test_verify_fact_refs_duplicate_folding_is_order_independent_and_conservative`·`test_enrich.py::test_enrich_english_claim_on_a_japanese_fact_passes_without_translation_matching`·`::test_enrich_same_script_claim_mismatch_is_rejected`·`::test_enrich_same_script_claim_that_matches_passes_the_auxiliary_check` |
| 문자 계열 판별·토큰 겹침의 원시 술어(보강 보조 대조가 쓴다 — derive는 원문 그대로의 인용과 글자 대조로 옮겼다) | `test_citations.py::test_content_matches_absorbs_korean_particle_attachment`·`::test_content_matches_rejects_an_unrelated_claim`·`::test_content_matches_empty_claim_is_not_a_match_fail_safe`·`::test_same_script_is_true_within_one_script_and_false_across`·`::test_same_script_treats_kana_and_han_as_one_japanese_axis` |
| 앵커 없는 사실 참조는 fail-safe로 막는다(승계할 앵커가 없으면 ①의 산출물이 설 수 없다) | `test_fact_refs.py::test_verify_fact_refs_anchorless_fact_fails_the_fail_safe_check` |
| 참조 0건은 반려가 아니라 생성 실패다 — 결정적 재호출 후 판정 대기로 남아 다음 실행이 다시 집는다 | `test_fact_refs.py::test_verify_fact_refs_empty_set_is_ref_missing_not_a_rejection_defect`·`test_enrich.py::test_enrich_response_without_fact_refs_is_a_generation_failure_not_a_rejection`·`::test_enrich_generation_failure_stays_a_retry_target_on_the_next_run`·`::test_enrich_retry_recovers_when_a_later_call_produces_refs` |
| 파싱 깨짐과 참조 부재는 조치가 같아도 사유를 갈라 적는다 | `::test_enrich_broken_json_is_a_generation_failure_named_apart_from_ref_absence` |
| 못 쓸 수리 재작성이 통과 가능한 후보를 파괴하지 않는다(payload·감사 기록 유지) | `::test_enrich_repair_that_loses_its_refs_keeps_the_previous_candidate` |
| 반려 사유가 결함별로 갈리고 건수까지 남는다(목록 밖 번호·앵커 부재·서술 불일치) | `::test_enrich_reject_reason_carries_the_defect_tally`·`test_fact_refs.py::test_verify_fact_refs_counts_each_defect_for_the_record` |
| 참조 사실의 안정 키(회차:배치지문:앵커:본문지문 — 같은 줄 유래 사실도 유일)가 payload 스냅샷(`fact_refs`)에 감사로 남고, 승격 시 delta로 새지 않는다 | `test_fact_refs.py::test_fact_key_carries_episode_version_anchors_and_a_content_digest`·`::test_fact_key_distinguishes_same_anchor_facts_of_one_batch`·`::test_resolved_keys_keep_response_order_and_fold_duplicates`·`test_enrich.py::test_enrich_all_five_conditions_pass_auto_promotes`·`test_pipeline_assembly.py::test_enriched_append_strips_fact_refs_from_the_delta_payload` |
| 사실 0건 마커가 derive 기록의 status를 인용해 원인 세 갈래(폴백·격리·ok 미산출)를 가른다 | `test_enrich.py::test_enrich_zero_fact_marker_cites_the_derive_status_to_split_the_cause`·`::test_enrich_skips_llm_when_no_derived_facts` |
| 참조 엔티티는 id 형식만 받는다 — 표면 문자열은 조용히 버리지 않고 ⑤를 떨어뜨리되 원인이 갈린다 | `test_enrich.py::test_enrich_surface_string_entity_ref_fails_condition_five_as_a_format_violation`·`::test_enrich_well_formed_registered_entity_refs_pass_condition_five`·`::test_entity_ref_pattern_accepts_every_registry_entity_kind` |
| 반려율이 경보선을 넘으면 실행당 한 번 경보가 뜨고, 판정 detail이 처리 분포를 싣는다 | `::test_enrich_alerts_once_when_the_reject_ratio_crosses_the_alert_line`·`::test_enrich_does_not_alert_when_candidates_are_being_accepted`·`::test_enrich_verdict_reports_the_outcome_split_and_flags_a_high_reject_ratio`·`::test_enrich_verdict_keeps_generation_failures_out_of_the_reject_ratio` |
| 실측 반려 89건 표본의 재판정 — 근거 없는 무더기는 재호출 대상이 되고, 조작만 반려로 남는다 | `::test_live_refless_rejections_become_retryable_generation_failures`·`::test_live_english_boost_on_japanese_facts_splits_grounded_from_fabricated`·`::test_live_pending_candidate_surface_entity_refs_are_now_a_named_format_failure` |
| 새 관측 노브는 결손 시 기본값으로 내려앉고 무효값은 명시 거부한다(기존 프로파일 무파손) | `test_subtitle_config.py::test_enrich_observability_knobs_fall_back_without_breaking_existing_profiles`·`::test_invalid_enrich_retry_k_is_rejected`·`::test_invalid_enrich_reject_alert_ratio_is_rejected` |
## 검역 증거 일련번호 인용 — 번호 해석·지적 재호출·선별 4단 (독립 블록)

검역 심판이 좌표(회차·라인)를 직접 쓰던 계약은 목록에 없는 좌표를 지어낼 자리를 남겼다(상한 절단
뒤 실측). 심판은 이제 프롬프트에 실린 [증거 N] 목록의 **일련번호만** 인용하고, 좌표·감사 필드
(evidence_no·version_hash)는 코드가 번호를 해석해 파생한다. 검증 실패는 지적 꼬리 재호출 1회
(상수 — 파싱·전송 실패 예산과 분리) 후에도 실패면 종전과 같은 fail-safe(플래그 유지 + 품질 마커)다.
선별은 4단(정규화 완전 일치 접기 → 이름 공개·사망 티어 → delta별 라운드로빈 → 예약 상시화)이고,
번호가 인용 계약이 된 순간 정렬은 명시 전순서다(스토어 순서 위임 금지).

| 단정 | 결정적 |
|---|---|
| 유효 번호 인용 — 영속 좌표·감사 필드는 해석 사실에서 코드가 파생한다 | `test_score_judge.py::test_score_evidence_coordinates_are_code_derived_from_the_resolved_fact`·`::test_score_forward_bleed_with_valid_future_evidence_flags_and_no_quality_marker` |
| 범위 밖·0·중복(단독 포함)·앵커 없는 사실·비배열 응답 = 무효 인용(재호출 후에도 실패면 플래그 유지 + 마커·좌표 날조 0·행은 반드시 남는다) | `::test_score_out_of_range_evidence_number_retains_flag_and_marks_quality`·`::test_score_duplicate_and_zero_evidence_numbers_are_invalid_citations`·`::test_score_duplicate_numbers_alone_are_an_invalid_citation`·`::test_score_citing_a_number_beyond_the_shown_bundle_marks_quality`·`::test_score_citing_an_anchorless_fact_is_invalid_instead_of_fabricating_a_line`·`::test_score_non_array_evidence_payload_still_leaves_a_score_row` |
| 번호는 회차 단위 계약 — 같은 회차 delta들의 공유 접두(증거 목록)가 동일하고, 회차 내부 순서는 명시 전순서다(어댑터 삽입 순 아님) | `::test_score_evidence_numbering_is_shared_across_deltas_of_the_episode`·`::test_score_evidence_numbering_is_independent_of_store_insertion_order`·`::test_score_union_includes_future_facts_for_forward_bleed_evidence` |
| 지적 재호출은 정확히 1회·꼬리 부착(접두 캐시 보존)·회복분 영속 — 공집합 우주에서는 생략(회복 확률 0인 콜 미소모) | `::test_score_citation_feedback_recall_recovers_a_valid_citation`·`::test_score_valid_first_answer_never_triggers_the_feedback_recall`·`::test_score_flag_on_an_empty_evidence_universe_marks_without_a_recall` |
| 재호출 응답이 플래그를 내려도 보수 합집합 — 코드는 검역 플래그를 해제하지 않는다 | `::test_score_recall_that_drops_the_flag_does_not_clear_it` |
| 지적 재호출 예산은 파싱 실패 예산(derive_retry_k)과 분리다 | `::test_score_citation_recall_budget_is_separate_from_the_parse_retry_budget` |
| 정규화 완전 일치만 접고(보수성) 접기는 절단 수·축소 플래그를 오염시키지 않는다 | `::test_score_duplicate_normalized_facts_fold_without_tripping_the_reduced_flag`·`::test_score_similar_but_distinct_facts_are_not_folded` |
| 이름 공개·사망 사실은 관련성 무관 티어 슬롯을 받는다 — 근거리 이름 스캔 포화에서도 원거리 생존(양끝 포함 균등 표집) | `::test_score_name_reveal_and_death_facts_win_tier_slots_over_bulk_events`·`::test_score_tier_saturated_by_near_name_reveals_still_keeps_the_far_death` |
| 예약 상시화 — 관련 사실이 상한을 채워도 엔티티 축 빈 슬롯이 남는다 | `::test_score_reserve_slots_survive_even_when_related_facts_could_fill_the_cap` |
| 예약 면제는 상한 미발동(전량 통과) 경로에서도 선다(비대칭 해소) | `::test_score_future_evidence_under_the_cap_is_passed_through`·`::test_score_citing_an_entityless_fact_under_the_cap_is_exempt_from_matching` |
| 면제 입자는 사실(선별 위치) 단위다 — 배치에 빈 사실이 있어도 오귀속 인용은 잡힌다(배치 키 fail-open 차단) | `::test_score_exemption_is_per_fact_not_per_batch`·`::test_score_citation_of_another_deltas_fact_marks_quality` |
| 예고 사실은 「이번 회차 자막 근거」로 실리지 않는다(다음 화 근거 통로 차단 — 검역·후보 채점 양쪽) | `::test_score_current_episode_union_excludes_preview_facts`·`test_enrich.py::test_enrich_candidate_scoring_union_excludes_preview_facts` |
| 선별·번호는 같은 입력에 같은 산출(캐시 유무 무관 — 결정성) | `test_score_judge.py::test_score_selection_is_deterministic_across_repeated_computation` |
## 수리 불가 라우팅·검사 점등 — unrepairable 종결·언어 위생·자기완결성·forward-vocab (독립 블록)

뷰층 수리 도구는 지적을 라우팅하는데(재번역·결정적 제거·압축 복원), 도구가 원리적으로 못 받는
지적(원어 레인 번역 축·마스킹 유래·소스 소유 편집 축)은 루프 안에 남아 no_progress로 접혔고 그
정지가 성공한 수리의 채택까지 막았다 — 검사 3종(언어 혼입·자기완결성·금지어휘)의 점등 유보가 전부
이 자리를 가리키고 있었다. 라우팅(unrepairable 종결 — 수리 불가 키를 진행 판정 모수에서 빼고
잔여가 그것뿐이면 채택 허용 + needs-human)이 서면서 유보의 전제가 해소돼 세 검사를 같이 켠다.

| 단정 | 결정적 | 라이브 |
|---|---|---|
| 뷰층 정지 어휘 5종(+unrepairable) — 수리 불가는 뷰층 전용·안전 2종 여전히 제외·승계 자격 편입 | `test_harness_loop.py::test_view_stop_reasons_cover_content_verdicts_unjudged_and_unrepairable`·`test_harness_quality_review.py::test_the_unrepairable_stop_reason_is_view_only` | `test_pg_pipeline_stores.py::test_stop_reason_checks_carry_the_unrepairable_vocabulary`(0153·0154 CHECK 값 우주) |
| 잔여 지적 전부가 도구 밖이면 정체가 아니라 unrepairable 종결(라운드 미소모·needs-human) — 지적 0건 fail은 이 어휘로 위장되지 않는다 | `test_harness_loop.py::test_remaining_findings_that_are_all_unroutable_stop_as_unrepairable`·`::test_an_empty_finding_fail_is_not_masqueraded_as_unrepairable` | — |
| 판정할 프로즈가 없는 뷰(게이트가 행을 전부 비운 표)는 심판을 부르지 않고 하네스 신호도 세우지 않는다 · 신호·검역·해시 성분의 모수는 접힌 delta 전량이 아니라 **실리는 delta**(선별·출연 게이트 통과분 + 오버레이) — 실린 delta의 표식은 그대로 신호 · 판별(`prefix_input_hash`)이 같은 모수로 같은 해시 | `test_materialize_node.py::test_gated_empty_table_raises_no_harness_signal_and_skips_the_judge`·`::test_rendered_delta_marker_still_raises_the_harness_signal`·`test_harness_loop.py::test_a_view_without_prose_has_no_judge_input_but_an_empty_string_does` | — |
| 진행 판정은 **두 축**이다 — 직전 지적이 하나라도 사라졌거나(키) 총 건수가 줄었으면(건수) 진행. 키가 (criterion × 섹션)이라 성겨 같은 섹션 안 감소를 못 잡던 자리를 건수 축이 메운다 | `test_harness_loop.py::test_shrinking_findings_in_one_section_count_as_progress`·`::test_growing_findings_still_stop_as_no_progress` |
| 정체·상한으로 끝나도 **라운드 0보다 지적이 적으면** 수리본을 채택한다(needs-human은 유지) — 기준은 직전 라운드가 아니라 게시본이다 | `::test_improved_is_measured_against_round_zero_not_the_previous_round` |
| 수리 불가 키는 진행 판정 모수에서 빠진다 — 소급 제외의 판별 입력(수리 불가 키만 소멸 = 정체)·모수 공집합은 스킵(새 라우팅 가능 지적 미폐기)·라우팅 가능 미감소는 여전히 정체 | `::test_a_key_that_vanishes_while_only_unroutable_is_still_a_stall`·`::test_an_empty_routable_history_does_not_discard_new_routable_findings`·`::test_unroutable_keys_do_not_mask_progress_on_routable_findings`·`::test_routable_findings_that_do_not_shrink_still_stop_as_no_progress`·`::test_a_repair_without_routing_surface_keeps_the_previous_stop_vocabulary` | — |
| 수리 불가 키 적립은 좁게 — 원리적 불가(마크)만·같은 키의 라우팅된 형제 있으면 보류·일시 실패 미적립·라운드마다 교체 | `test_view_review_reason.py::test_a_routed_sibling_in_the_same_section_blocks_the_unroutable_key`·`::test_a_key_whose_findings_are_all_principled_is_adjudicated_unroutable`·`::test_a_transient_routing_failure_is_not_adjudicated_unroutable`·`::test_the_unroutable_adjudication_is_replaced_each_round_not_accumulated` | — |
| unrepairable 종결에서도 그 라운드에 성공한 수리는 채택된다 — 사유 코드는 unrepairable이 채택(repaired)보다 우선(신호 켜진 행이 정상 수리 건과 안 섞인다) | `test_view_review_reason.py::test_an_unrepairable_stop_still_adopts_the_successful_repairs`·`::test_a_stop_with_only_unroutable_findings_is_coded_unrepairable` | — |
| 언어 위생 점등 — delta 카드 en 고정 코드 스탬프·뷰 카드는 뷰 좌표(key.lang)에서 스탬프(payload 경유 금지 유지)·지적은 no_tool 라우팅으로 unrepairable 검수 도달(관통) | `test_scoring_bridge.py::test_delta_cards_declare_en_as_a_code_stamp`·`::test_view_cards_take_the_language_from_the_view_key_context`·`::test_language_purity_fires_through_the_normalized_en_card`·`::test_language_declaration_is_top_level_only_never_from_the_payload`·`test_view_review_reason.py::test_a_language_purity_finding_routes_out_of_the_loop_to_review` | — |
| 자기완결성 = enrich 전용 파생(entity_listing — 새 저장소 0·형식 적합 참조만 대조·수리 재채점도 같은 우주) — extract 카드에는 싣지 않는다(민팅 전 payload에 참조가 구조적으로 없어 공진리 + 같은 단위 민팅분 오탐 방향) | `test_harness_scoring.py::test_self_containment_fires_through_the_enrich_target_shape`(실발화 관통)·`test_enrich.py::test_enrich_harness_target_carries_the_resolvable_universe_from_the_listing`·`::test_enrich_harness_target_matches_only_well_formed_refs_against_the_universe`·`test_scoring_bridge.py::test_grounding_cards_never_declare_a_resolvable_universe`·`::test_collect_entity_refs_reads_the_ability_user_reference_too` | — |
| forward-vocab 프로파일 키 재가동 — 결손 완충·무효 거부·소비 불가 형태(다어절·공백·숫자) 명시 거부·운영 명시·주입값이 union 판정까지 관통 | `test_prod_profile.py::test_forward_vocab_loader_defaults_on_absence_and_rejects_invalid_shapes`·`::test_forward_vocab_loader_rejects_terms_the_scan_can_never_match`·`::test_defaulted_tuning_keys_are_still_declared_in_the_operational_profile`·`::test_every_loader_accepts_the_operational_profile`·`test_production_provider.py::test_forward_vocab_reaches_the_assembled_settings_and_union` | — |
| SC-1 잠금 프로파일 운영 반영 — 로더 전량 통과 + default와 promote 임계 하나만 다르다(복사 드리프트 차단) | `test_prod_profile.py::test_every_loader_accepts_the_sc1_lock_profile`·`::test_the_sc1_lock_profile_differs_from_default_only_by_the_promote_threshold` | — |
| 코드가 쓰는 콜 용도는 사고 강도 표에 있거나 면제 목록에 있다 — 결정을 기록하지 않고 지나가는 것을 막는다 | `test_prod_profile.py::test_no_call_purpose_slips_past_the_thinking_table_undecided` | — |
## 매핑 표면 — 요청 구간 한정·자막 매핑 통합 뷰 (독립 블록)

실검수에서 두 결함이 한 화면에서 겹쳐 있었다. ① 1~3화만 요청한 잡의 TMDB 교정 큐에 58행이 남았다 —
결합 규칙은 정상이었고 문제는 그 규칙으로 못 가린 잔여를 **전량 큐에 앉힌 것**이다(스페셜·미방영분은
대응할 회차가 축에 없어 영구히 확정 불가로 상주한다). ② 자막 매핑이 해소되면 계약 어디에도 나오지
않았다 — 미해소분만 담는 큐가 유일한 자막 표면이라, 자막이 전부 정상 매핑된 작품의 화면이 비었고 그
빈자리를 축이 다른 TMDB 큐가 채웠다(확정 버튼은 자막 명령 유형을 그 행에 적재해 영영 소화되지 않았다).

| 단정 | 결정적 | 라이브 |
|---|---|---|
| 요청 구간 회차가 전부 제목을 받았으면 잔여는 큐에 오르지 않는다(스페셜·미방영분 자연 소멸) | `test_mapping_scope.py::test_a_three_episode_request_queues_no_special_or_unaired_source_row`·`::test_a_command_only_job_does_not_regenerate_the_queue` | — |
| 구간 안에서 결정적으로 못 가린 항목만 남고, 드롭은 건수로 관측에 남는다 | `::test_only_the_real_review_target_survives_inside_the_requested_window`·`::test_the_dropped_residue_is_counted_instead_of_disappearing` | — |
| 전 범위 잡의 큐는 깎지 않는다(그 잡의 요청 구간이 곧 축 전체다) | `::test_a_whole_series_job_still_queues_every_unresolved_source_row` | — |
| 범위 한정이 교정 채널을 죽이지 않는다(확정 → 소화 → 다음 런 결합) · 검수 대상 행 키 = 확정 명령 target_key | `::test_the_surviving_queue_row_still_confirms_and_binds_on_the_next_run`·`::test_the_pending_row_and_the_confirm_command_share_one_target_shape` | — |
| 붙은 매핑과 검수 대상이 한 표면에 실린다(종전 미해소 큐 뷰의 모수는 검수 대상 갈래가 흡수) | `test_subtitle_mapping_surface.py::test_the_surface_carries_the_bound_mappings_that_no_view_used_to_expose`·`::test_the_review_targets_share_the_surface_with_the_bound_rows` | `::test_sql_view_puts_bound_mappings_and_review_targets_on_one_surface` |
| 갈래는 상태 2종 한 축으로만 읽고(차단 의미는 검수 대상에만), 누가 붙였는지는 별도 축이다 | `::test_the_state_axis_is_the_only_place_the_branch_is_read`·`::test_who_bound_the_mapping_is_carried_on_its_own_axis` | — |
| 두 매핑 표면은 컬럼으로 갈린다(자막 축에 `source_key` 없음) + 각자의 확정 명령 유형을 값으로 낸다 | `::test_the_subtitle_surface_exposes_no_column_named_source_key`·`::test_the_source_mapping_surface_declares_the_other_command_axis` | `::test_sql_the_two_mapping_surfaces_are_told_apart_by_their_columns`·`::test_sql_source_mapping_keeps_its_columns_and_carries_the_command_axis` |
| 표면이 낸 키로 만든 확정이 실 소화기에 닿고 그 행의 축이 바뀐다(명령 키 왕복) | `::test_every_row_carries_the_key_its_confirm_command_needs`·`::test_a_confirm_command_built_from_a_row_is_digested_by_the_subtitle_slice` | — |
| 두 어댑터가 매핑 표면 2종을 모두 읽는다(교차 공백 = 프로덕션만 못 읽는 상태) | `test_store_surface_parity.py::test_every_protocol_surface_exists_on_both_adapters[contract-store]` | `test_subtitle_mapping_surface.py::test_pg_adapter_reads_both_mapping_surfaces` |
| DDL 텍스트 단정 — 뷰 이름에 queue 금지·자막 소스 술어·상태 어휘·GRANT 범위·백킹 비침범 | `::test_the_unified_view_is_not_named_a_queue` 외 5건 | — |
| 모수를 흡수당해 소비처가 0이 된 미해소 큐 뷰는 계약에서 내린다(백킹 표는 존치) | `test_contract_views.py::test_subtitle_mapping_lists_only_unresolved_issues_as_review_targets` | `test_pg_conformance.py::test_contract_views_and_functions_exist_after_migration` |
## 미소화 명령 3종 소화 — 블록 재생성·재번역·delta 교정 (독립 블록)

명령 어휘 13종 중 셋(`block_regen`·`delta_correct`·`retranslate`)은 적재 계약·DDL 검증까지 완비인데
소화기가 프로덕션 배선에 없었다 — 어드민이 적재하면 영구 미소화로 남아 그 작품의 잡마다 소화 실패
마커만 쌓였다. 셋 다 대상이 뷰 4튜플이라 소유는 물질화다. 재생성형 둘은 **입력이 그대로**여서 기존
해시 축으로는 아무 일도 일어나지 않으므로 저장 슬롯의 재생성 예약이 그 자리를 메우고, delta 교정은
반대로 입력을 실제로 바꾼다(교정판 delta append — 물리 수정 아님).

| 단정 | 결정적 | 라이브 |
|---|---|---|
| 어휘 전량에 소화기가 있다 — 하나만 빠져도 그 유형은 적재되는 순간 영구 미소화다 | `test_pipeline_assembly.py::test_build_pipeline_registers_digesters_for_wired_command_types`·`test_view_command_digesters.py::test_view_command_digesters_are_registered_for_every_view_tuple_command_type` | — |
| 재생성 반경은 **그 좌표의 원어 뷰 + 번역 뷰 전부**다(어느 언어에서 요청하든 EN-first — 원어 노드가 먼저 다시 만들고 번역 노드가 새 원문을 옮긴다) · 재생성 예약이 판별 ②와 러너 2단 검증을 함께 재생성으로 돌린다(입력 불변인데도) | `test_view_command_digesters.py::test_block_regen_digest_reserves_the_view_and_the_next_plan_regenerates_it` | `test_pg_view_command_digesters.py::test_block_regen_digest_reserves_the_view_on_postgres`·`test_pg_pipeline_stores.py::test_regen_reservation_hides_the_stored_hash_so_the_view_is_remade` |
| 예약 수명은 재생성 1회다 — 재산출이 착지하면 풀려 매 잡 재생성으로 새지 않는다 | `::test_block_regen_reservation_is_released_when_the_view_is_written_again`·`::test_regen_reservation_survives_a_view_rewrite_only_once` | `test_pg_pipeline_stores.py::test_regen_reservation_is_released_when_the_view_is_written_again` |
| 재추첨 산출은 사람이 보지 않은 기계 산출이라 승인 승계를 열지 않는다(과차단 방향) | `::test_block_regen_digest_blocks_succession_so_the_reroll_is_reviewed_again` | — |
| 산출된 적 없는 뷰·다른 작품 키는 명시 거부다(조용한 성공 = 풀리지 않는 예약) | `::test_block_regen_digest_rejects_a_view_that_was_never_materialized`·`::test_block_regen_digest_rejects_a_target_from_another_anime` | `test_pg_pipeline_stores.py::test_regen_reservation_is_refused_for_a_view_that_was_never_stored` |
| 재번역의 무효화 반경은 그 뷰의 문자열뿐이다(네임스페이스 통째 무효화 0) | `::test_retranslate_digest_evicts_only_the_strings_carried_by_that_view` | `test_pg_view_command_digesters.py::test_retranslate_digest_evicts_that_views_strings_from_the_persisted_cache`·`test_pg_pipeline_stores.py::test_translation_eviction_removes_the_row_so_a_new_process_retranslates` |
| 무효화만으로는 뷰가 안 바뀐다 — 재생성 예약이 함께 서야 그 잡이 다시 번역한다 | `::test_retranslate_digest_also_reserves_the_view_so_the_eviction_reaches_it` | 상동 |
| 원어 뷰의 재번역은 명시 거부다(무효화할 번역이 없다) | `::test_retranslate_digest_rejects_the_source_language_view` | — |
| delta 교정은 교정판 버전 append다 — 과거 버전 불변·활성 포인터가 곧 우선 규율 | `::test_delta_correct_digest_appends_a_corrected_version_that_wins_the_fold`·`::test_delta_correct_digest_keeps_untouched_fields_of_the_payload` | `test_pg_view_command_digesters.py::test_delta_correct_digest_appends_a_corrected_version_on_postgres` |
| 회차 미지정 = 그 뷰가 접은 회차(어드민이 화면에서 본 카드) — 낮은 회차를 고치면 카드가 안 바뀐다 | `::test_delta_correct_without_an_episode_corrects_the_fact_the_view_actually_folds` | 상동 |
| 교정판 적재는 입력 해시를 실제로 바꿔 예약 없이 판별 ②를 통과하고, 원인은 사람 해소분이다 | `::test_delta_correct_digest_promotes_the_touched_views_into_the_next_plan`·`::test_delta_correct_digest_records_a_human_resolved_change_cause` | — |
| correction 형태 위반은 명시 거부다(미지 키·빈 교정·경계 밖 회차·없는 fold 키·한 버전 내 중복 키) | `::test_delta_correct_digest_rejects_a_malformed_correction` 7변형·`::test_delta_correct_digest_rejects_a_fold_key_duplicated_inside_one_version` | — |
| 재전달 소화는 셋 다 no-op이다(예약 재삽입·0건 무효화·같은 본문 버전 미적재) | `::test_block_regen_digest_is_idempotent_on_redelivery`·`::test_retranslate_digest_is_idempotent_on_redelivery`·`::test_delta_correct_digest_is_a_noop_when_the_correction_is_already_active` | `test_pg_view_command_digesters.py::test_delta_correct_digest_is_a_noop_on_redelivery_over_postgres` |
| 적재된 3종을 신규 회차 0 증분 잡이 전부 소화하고 교정판이 뷰에 착지한다(왕복) | `::test_enqueued_view_commands_are_all_digested_by_a_command_only_incremental_job` | — |
| 수리 지침은 예약과 한 몸이다 — 재생성 지침은 **원어 뷰 예약에만**(번역 뷰는 새 원문을 옮길 뿐), 재번역 지침은 그 번역 뷰에(동반 재생성에는 안 실림), 한 잡의 여러 지침은 전부 보존, 재산출이 착지하면 예약과 함께 풀린다(SD-81 소비 경로) | `::test_block_regen_digest_carries_the_repair_instruction_with_the_source_reservation`·`::test_retranslate_digest_carries_the_instruction_only_to_the_commanded_view`·`::test_two_instructions_for_one_view_in_one_job_are_both_kept` | — |
| 원어 뷰의 지침 소비 — 심판 앞에 절 재작성기가 사람 지적 포맷으로 **프로즈 리프 전부**(문자열 절은 통째, 항목 배열 절은 리프마다 — 번역기와 같은 프로즈 판정·코드 소유 경로 제외)를 고쳐 쓰고 그 판을 채택(심판 판정과 무관·반려 축은 유지) | `test_harness_wiring.py::test_a_reviewer_instruction_rewrites_the_prose_sections_before_the_judge_sees_the_view`·`::test_a_reviewer_instruction_rewrites_every_prose_leaf_of_a_list_section` | — |
| 뷰 저장 슬롯도 표면 일치 대조를 받는다(예약 표면 발산 = 프로덕션만 재생성 0) | `test_store_surface_parity.py::test_every_protocol_surface_exists_on_both_adapters[view-store]`·`::test_surface_parameter_names_match_the_protocol[view-store]` | — |

## 재생성 명령의 회차 편입 — 실효 구간 밖 경계의 재료 복구 (독립 블록)

블록 재생성은 뷰층만 다시 접는다(재추출로 내려가면 그 회차 이상 전 경계의 delta가 갈려 어드민이
지목한 반경을 크게 넘는다). 그 규율은 뷰의 재료(delta)가 있을 때 성립하는데, 추출 격리로 delta가
저장되지 않은 회차에서는 뷰를 다시 접어도 같은 빈 뷰가 나온다 — 실측 사고다: 1화 delta가 없는 채
적재된 1화 재생성 명령을 2화·3화 증분 잡이 소화해 뷰 판만 올렸고, 1화 추출은 실효 구간 밖이라 돌지
않았다(어드민은 같은 구간 멱등 잡을 손으로 다시 돌려야 복원됐다). 명령이 가리키는 경계가 이번 잡의
구간 밖이면 그 회차를 **계획에 편입**하고, 다시 뽑을지는 러너 2단 검증이 가른다.

| 단정 | 결정적 |
|---|---|
| 구간 밖 경계의 재생성은 그 회차를 수집·추출 계획에 편입하고 소실분만 다시 돌린다(+ P9 마커 1회 — 어느 명령이 어느 회차를) | `test_increment.py::test_out_of_range_block_regen_admits_the_boundary_episode_and_reruns_the_lost_unit`·`test_view_command_digesters.py::test_out_of_range_block_regen_admits_that_episode_into_the_collect_and_extract_plan` |
| 편입 회차는 실효 구간에 들어가지 않는다 — 증분 시작점·신규 회차 0 공집합 계약 불변 | `test_increment.py::test_admitted_episode_stays_out_of_the_effective_range_so_the_increment_start_holds`·`::test_command_only_job_admitting_an_episode_still_records_an_empty_effective_range` |
| 재료가 살아 있으면 편입은 계획까지다(재실행 0) · 구간 안 재생성·명령 0 잡은 종전 동작 | `::test_admitted_episode_with_live_output_is_planned_but_skipped_without_rerun`·`::test_in_range_block_regen_admits_nothing_and_leaves_the_plan_at_the_requested_range`·`::test_increment_without_commands_plans_only_the_requested_range_and_admits_nothing` |
| 편입 유형·좌표 계약 밖 명령은 회차를 끌어오지 않는다(형태 거부는 소화기 몫) | `::test_commands_outside_the_admitting_contract_pull_no_episode_into_the_job` 3변형 |
| 편입은 낱개다 — 구간을 뒤로 넓히지 않아 사이 회차·자막 생성 구간이 딸려오지 않는다 | `::test_admitting_ignores_episodes_already_inside_the_range` |

## 수집의 구간 좁힘 — 하류 노드 전부가 좁힌 구간을 본다 (독립 블록)

수집이 위키 줄거리 부실 회차부터 요청 구간 끝까지를 이번 잡에서 빼면(규칙은 `CASE_MAP_collect.md`) 그 뒤
노드도 같은 범위를 봐야 한다. 하류 노드는 전부 `job.episode_range`로 계획하므로 러너가 수집 완료 직후
명세의 구간을 갈아 끼운다(명령 편입과 같은 자리·같은 방식). 선택 계약은 `nodes.RangeNarrowing`이고 수집
래퍼(곡 원천)도 위임한다. 안내문은 잡 행의 `failure_reason`(어드민이 잡 메시지로 읽는 유일한 칸)과
`range_narrowed` 마커에 남는다. 좁힌 구간이 공집합이어도 하류는 신규 회차 0 경로로 돈다. 좁힌 구간 밖
낱개(명령 편입·이미 추출된 회차)는 하류가 처리하되 실효 구간에서 빠진다.

| 단정 | 결정적 |
|---|---|
| 하류 노드 전부가 좁힌 구간으로 계획하고 건너뛴 회차를 돌지 않는다 — 실효 구간은 좁힌 범위·요청 구간 기록은 그대로·안내문은 잡 메시지·마커에 | `test_runner_narrowing.py::test_every_downstream_node_plans_with_the_range_collect_narrowed` |
| 남은 대상이 없어도 하류 전부가 공집합으로 돌고 succeeded(실효 공집합 + 안내문) · 물질화 뒤 소화 마킹을 기다리는 명령이 그 잡에서 소화 완료 | `::test_an_emptied_range_still_runs_every_downstream_node_with_no_new_episode` · `::test_a_command_waiting_on_materialize_is_fulfilled_when_the_range_empties` |
| 좁힌 구간 밖 낱개(이미 추출된 회차)는 하류가 처리하되 실효 구간에서 빠진다 · 요청 구간 안이라 편입을 지나친 재생성 대상이 좁힘으로 빠지면 다시 편입(증분) | `::test_kept_episodes_outside_the_narrowed_range_run_downstream_but_not_in_the_effective_range` · `::test_a_regeneration_target_the_narrowing_dropped_is_admitted_again` |
| 좁힌 뒤 하류에서 멈추면 실패 사유 뒤에 안내문이 붙는다 | `::test_a_downstream_block_keeps_the_notice_beside_the_failure_reason` |
| 좁힘이 없으면 구간·잡 메시지·마커 모두 종전 그대로 | `::test_a_collect_without_narrowing_leaves_the_range_and_the_message_alone` |
| 조립 파이프라인 관통(곡 원천 래퍼 위임 포함) | `test_collect_thin_skip.py::test_skipped_episodes_reach_no_downstream_node_of_the_assembled_pipeline` · `::test_a_thin_first_episode_ends_the_assembled_job_cleanly_with_the_notice` · `::test_a_command_job_whose_next_episode_is_thin_still_applies_the_command` |

## 현지화 정본 — ko 게시 문체·글로서리 표기 강제 치환·영어 뷰 작품명

번역기는 같은 고유명을 호출마다 다르게 옮기고 문장 끝맺음도 갈린다. 프롬프트에 문체를 박고, 번역
**산출 위에** 정본 치환을 결정적으로 얹고, 이을 수 없는 표기는 고치지 말고 신호로 남긴다. 작품명은
번역기를 아예 지나지 않는 코드 소유 필드라 값을 만드는 자리가 뷰 언어를 봐야 한다.

| 단정 | 결정적 |
|---|---|
| 같은 이름의 다른 적기가 한 골격으로 모인다(받침↔채움 모음·ㅖ↔ㅞ·붙여쓰기) | `test_localize_canon.py::test_transliteration_skeleton_merges_known_spelling_variants` |
| 모음을 남기는 것이 요점 — 자음만 세는 골격은 '먹은'을 '모건'으로 만든다 | `::test_transliteration_skeleton_keeps_unrelated_words_apart` |
| 두 글자 정본은 일상어와 부딪혀 치환 자격이 없다('남이'↔'나미') | `::test_canon_index_denies_substitution_rights_to_short_canons` |
| 골격이 겹치는 정본이 둘이면 조용히 한쪽으로 모으지 않는다(복수 후보 신호) | `::test_canon_index_reports_colliding_canons_as_ambiguous_instead_of_picking_one`·`test_localize.py::test_localize_reports_colliding_canons_without_choosing_one` |
| 변형 표기가 정본으로 수렴하고 뒤의 조사·라틴 잔재는 그대로 남는다 | `test_localize_canon.py::test_canonicalize_text_converges_variant_spelling_to_registered_form`·`::test_canonicalize_text_preserves_korean_particle_after_the_name`·`::test_canonicalize_text_leaves_latin_residue_attached_to_the_name` |
| 후보는 어절 시작에서만 뜬다 — 어절 내부 부분치환은 프로즈를 가른다 | `::test_canonicalize_text_ignores_candidates_inside_a_word` |
| 파생 문자열(전투명)도 프로즈에서는 구성 요소의 정본으로 수렴한다 | `::test_canonicalize_text_converges_derived_item_strings` |
| 이름의 권위는 resolve다 — 권위 표시명과 같은 표기는 글로서리 쪽으로 옮기지 않는다 | `::test_canonicalize_text_yields_to_the_resolved_display_name` |
| 골격이 갈리는 표기(의미역↔음차)는 근사 치환 대신 미수렴 신호다 | `::test_term_canon_misses_reports_terms_that_did_not_converge`·`test_localize.py::test_localize_reports_unconverged_registered_terms_as_a_review_signal` |
| 치환 직후 조사를 새 받침에 맞춘다(이/가·은/는·을/를·과/와·으로/로 — ㄹ 받침 예외) | `::test_substitution_refits_the_following_particle_to_the_new_final`·`::test_substitution_particle_refit_handles_final_consonant_change` |
| 정본 미확보와 정본 미준수는 검수자가 손대는 곳이 달라 갈라서 낸다 | `test_localize_canon.py::test_term_canon_misses_separates_missing_canon_from_unfollowed_canon` |
| 마스킹된 이름은 원문이 토큰이라 미수렴 과검출이 원리적으로 없다 | `::test_term_canon_misses_stay_quiet_for_masked_names` |
| 글로서리 자체가 어긋난 경우(파생 등재가 정본 미참조)를 고치지 않고 낸다 | `::test_derived_canon_conflicts_report_registry_internal_contradiction` |
| 캐시에는 치환 전 번역본이 들어간다 — 치환본을 캐싱하면 옛 표기가 굳는다 | `test_localize.py::test_localize_caches_the_translation_before_canonical_substitution` |
| 병렬 패스가 진행 중인 패스의 수리 지적을 지우지 않는다 — 번역기 객체는 노드당 하나인데 유닛은 스레드로 돈다 | `test_localize.py::test_a_parallel_pass_does_not_steal_the_repair_notes_of_a_running_pass` |
| 캐시 적중 경로도 치환을 탄다 — 아니면 같은 원문이 뷰마다 다른 표기로 나간다 | `::test_localize_applies_canon_substitution_to_cache_hits_too` |
| 게시 문체는 평서체 '-다'이고, 어긴 문장은 검수 신호이지 게이트 차단이 아니다 | `test_localize_canon.py::test_polite_endings_detect_formal_polite_sentence_endings`·`::test_polite_endings_detect_casual_polite_sentence_endings`·`test_localize.py::test_localize_flags_polite_style_without_blocking_publication` |
| 격식체 검출은 앞 음절 ㅂ 받침을 봐 오검출이 원리적으로 없다('다니다') | `test_localize_canon.py::test_polite_endings_ignore_plain_verbs_that_merely_end_in_nida`·`::test_polite_endings_ignore_nouns_that_are_not_at_a_sentence_end` |
| 번역기를 안 타는 한국어 원문 슬롯(곡 해설)도 같은 문체 규율 아래 있다 | `test_localize.py::test_localize_style_check_covers_korean_source_slots_it_never_translates` |
| 영어 뷰 작품명은 한국어 제목으로 접히지 않는다(en payload 한글 오염 회귀) | `test_anime_title_lang.py::test_anime_display_title_english_axis_never_falls_back_to_the_korean_title`·`::test_require_anime_display_title_refuses_korean_fallback_on_the_english_axis` |
| 작품명은 뷰 언어로 스탬프되고, 언어 무관 축(회차 좌표)은 두 레인이 같다 | `::test_projection_context_stamps_the_work_title_of_the_view_language`·`::test_projection_context_language_free_axes_stay_identical_across_languages` |
| 언어 축을 넣어도 값을 받는 블록은 늘지 않는다(안 쓰는 값이 해시에 들면 헛돌이) | `::test_projection_context_still_withholds_the_title_from_blocks_that_do_not_render_it` |
## 검수 신호가 사유를 말하게 한다 — 구조화 자문·하네스 카운터·누출 근거·계약 검증·판정 사유 (독립 블록)

실검수에서 신호는 켜지는데 「무엇 때문에」가 데이터에 없었다: 자문 54행 전부 leak_suspected=false(판정
대신 산문 보고서 전문), 하네스 신호 17행 전부 재수리 라운드 0, 전방 누출 draft 4행에 근거 0, 필수
필드가 빠진 payload가 gate① 통과로 기록, 품질 fail 10건의 사유 공백. 다섯이 같은 병이라 한 라운드로
묶었다 — 판정은 남고 사유가 사라지는 경로들이다.

| 단정 | 결정적 | 라이브 |
|---|---|---|
| 자문 판정은 구조화 JSON 파싱값이 진다 — 산문 응답은 무판정(failed)이고 원문만 보관된다 | `test_semantic.py::test_semantic_prose_response_is_recorded_as_a_failed_review_not_a_pass`·`::test_semantic_leak_flag_comes_from_the_parsed_json_not_from_the_prose`·`::test_semantic_non_boolean_verdict_is_no_verdict` | — |
| 자문은 등급·근거 위치를 함께 싣고 위치 없는 근거는 버린다(코드 펜스는 허용) | `::test_semantic_flags_leak_suspicion_non_blocking`·`::test_semantic_evidence_without_a_location_is_dropped`·`::test_semantic_fenced_json_is_accepted` | `test_pg_review_signals.py::test_semantic_review_round_trips_severity_and_evidence`·`::test_semantic_severity_outside_the_vocabulary_is_rejected` |
| 자문 산출 언어 = 뷰 언어(한 화면에 두 언어 심사가 섞이지 않는다) | `::test_semantic_review_language_directive_follows_the_view_language` | — |
| 비인물 결정적 원천 배선 경보(무임계·모순형) — 키 일치·미승급만 경보, 무관 등재·원천 0·정상 승급은 침묵 | `tests/pipeline/process/test_node.py::test_node_alerts_when_a_source_key_matches_but_promotion_was_not_deterministic`·`::test_node_stays_silent_when_sources_are_unrelated_to_the_terms`·`::test_node_stays_silent_on_terms_when_no_deterministic_source_exists`·`::test_node_no_term_alert_when_the_dictionary_carries_the_terms` | — |
| 게이트 관측 영속 — 잡 판정 시점 작품 축 1행(발동·대조율·드롭 목록)·발동 전이 detail | `test_materialize_node.py::test_node_verdict_persists_the_cast_gate_outcome_and_marks_a_transition` | `test_pg_pipeline_stores.py::test_cast_gate_outcome_round_trips_the_observation_row` |
| 게이트 메모 — 실행 경계 안 재계산 0(조립=판별 동일 객체)·plan 무효화 후 재독 | `test_materialize_node.py::test_cast_gate_memo_reuses_one_read_per_boundary_and_resets_at_plan` | — |
| 대조 장모음 접기 — 로마자 장모음 표기 갈림(Yuuji/Yuji·Gojou/Gojo)은 같은 사람 | `tests/test_cast.py::test_long_vowel_romanization_variants_match_the_real_name` | — |
| 표기 변형 별칭 승격 — 본명 토큰과 겹치는 일반 별칭(Ryoumen Sukuna⊃Sukuna)은 본명 축, 무겹침 칭호는 별칭 축 유지 | `tests/test_cast.py::test_alias_sharing_a_real_name_token_promotes_to_real` | — |
| 정체 별칭은 본명 토큰이 겹쳐도 승격 금지(정체 노드 차단 우선) | `tests/test_cast.py::test_spoiler_alias_never_promotes_even_with_name_overlap` | — |
| 접힌 키 충돌(장모음만 다른 동명이인) = 애매 처리 무매칭 | `tests/test_cast.py::test_folded_key_collision_between_two_members_stays_unmatched` | — |
| cap 변경 시 그 delta만 재진입·레거시 무스탬프 행은 1회 재진입 | `test_score_judge.py::test_score_exists_reenters_when_the_evidence_cap_changes`·`::test_score_exists_reenters_once_for_a_legacy_row_without_the_cap_stamp` | `test_pg_pipeline_stores.py::test_subtitle_reliability_score_round_trips_forward_bleed_evidence`(스탬프·가산 감사 필드 왕복)·`::test_subtitle_reliability_score_reads_legacy_evidence_without_the_audit_fields`(구 행 리더 호환) |
| 단위 진단(RunResult.detail)이 스텝 행에 영속된다 — 잡 종료 후 회차 좌표 단위 사후 진단 | `test_runner.py::test_unit_diagnostics_persist_on_the_step_row` | `test_store_pg_healing.py::test_step_detail_round_trips_and_a_detailless_upsert_preserves_it` |
| detail 없는 upsert(스킵 재기록)는 기존 진단을 유지한다(전 열 덮는 upsert에서 과거 진단 보호) | `test_runner.py::test_a_detailless_upsert_preserves_the_previous_diagnostics` | 상동 |
| 하네스 신호가 켜졌으면 사유 행이 반드시 서고, 채택되지 않은 수리도 시도 라운드가 남는다 | `test_view_review_reason.py::test_a_harness_signal_never_stands_without_a_reason`·`::test_the_reason_reports_the_rounds_that_ran_even_when_no_repair_was_adopted`·`::test_an_adopted_repair_is_named_as_such`·`::test_an_inherited_signal_says_it_came_from_the_previous_run` | `test_pg_review_signals.py::test_view_reasons_round_trip_every_kind` |
| 세워지는 격리 마커 전부가 문서화된 사유 코드 어휘 안이다(source_unavailable 미등재가 이 공백) | `test_view_review_reason.py::test_every_recordable_isolation_marker_has_a_documented_reason_code` | — |
| 환각 판정이 선 delta는 뷰 사유(advisory_score)로 접혀 남는다 — 비차단·격리 무관 | `test_view_review_reason.py::test_a_hallucination_verdict_on_a_folded_delta_stands_as_an_advisory_reason` | `test_pg_review_signals.py::test_view_reasons_round_trip_every_kind` |
| 누적 병합이 조상 delta의 환각을 가리지 않는다(자문과 payload가 같은 시야) | `test_view_review_reason.py::test_hallucination_survives_strengthen_merge_of_the_same_fold_key` | — |
| 사유 종류 코드 어휘 = DB CHECK 어휘(코드만 늘면 운영 insert가 죽는다) | `test_view_review_reason.py::test_reason_kind_vocabulary_matches_the_db_check` | — |
| 사유의 수명 = 뷰 행의 수명(꺼진 신호를 설명하는 사유가 남지 않는다·clean 뷰는 사유 0) | `::test_reasons_are_replaced_when_the_view_is_rematerialized`·`::test_a_clean_view_records_no_reason_at_all` | `::test_rematerializing_replaces_the_whole_reason_set`·`::test_clearing_the_reasons_leaves_no_row`·`::test_an_empty_reason_code_is_rejected_by_the_schema` |
| 전방 누출 사유는 어느 delta가 어느 회차를 앞질렀는지를 좌표로 싣고, 근거 0·판독 불가를 구분한다 | `::test_forward_bleed_reason_carries_the_citation_anchors`·`::test_forward_bleed_without_any_citation_is_recorded_as_missing_evidence`·`::test_forward_bleed_without_a_reader_says_the_evidence_is_unreadable` | 상동(왕복) |
| 계약 위반 payload는 gate①을 통과하지 못하고 기록되지 않는다(빈 껍데기 게시 금지) | `::test_a_contract_violating_payload_fails_gate1_and_is_not_recorded` | `test_structural_e2e.py::test_onboarding_views_pass_the_fe_view_contract_without_isolation` |
| 스키마 거부와 필러 배지 드롭은 사유 코드로 갈린다(어드민이 할 일이 다르다) | `::test_a_filler_badge_drop_is_told_apart_from_a_schema_reject` | — |
| 사유 없는 fail 기록 금지 — 지적 목록이 없으면 정지 사유·대상으로 최소 문구가 선다 | `test_harness_quality_review.py::test_a_failing_record_without_findings_still_says_why_it_failed`·`::test_the_reason_names_the_exhausted_repair_budget_when_the_cap_was_reached`·`test_harness_wiring.py::test_extract_layer_verdict_is_persisted_against_the_delta_chain_and_content` | `test_pg_review_signals.py::test_quality_review_persists_the_stop_detail`·`::test_the_database_refuses_a_failing_row_without_any_reason` |
| 합격에는 사유가 없고, 지적 목록이 있으면 그것이 사유다(합성 문구가 덧씌우지 않는다) | `::test_a_passing_record_gets_no_manufactured_reason`·`::test_findings_are_reason_enough_and_are_not_overwritten`·`::test_an_explicit_reason_is_kept_as_written` | `test_pg_review_signals.py::test_a_failing_row_with_findings_needs_no_reason_text` |
## 어드민 표면 일괄 — 행위자 이름·잡 요청자·명령 장부 전 값/수리 지침·읽기 뷰 4종 (독립 블록)

한 줄로 줄이면 **저장된 것이 화면에 닿는가**다. 행위자는 숫자로 적히던 시절 아무도 풀 수 없었고
(계정 표가 없어 해석 조인 자체가 성립하지 않는다), 잡 실행에는 그 열조차 없었으며, 명령 장부는 교정
후 값만 남기고 읽을 표면이 아예 없었다. 마스킹 실측·품질 판정·검역 해제자·수기 사전·등록자도 전부
표에는 앉아 있는데 계약 뷰에 실리지 않아 화면에서는 빈 자리였다.

| 단정 | 결정적 | 라이브 |
|---|---|---|
| 행위자 축은 어드민 이름이다 — 숫자·공백·결손은 명시 거부(조용한 문자열화 = 판정자 미상) | `test_admin_surfaces.py::test_the_actor_axis_refuses_numbers_and_blanks` | `::test_sql_write_contracts_refuse_a_blank_actor_name` |
| 타입 전환은 전문 교체로 안 된다 — 옛 시그니처 DROP + EXECUTE 재부여가 함께 서야 계약이 안 닫힌다 | `::test_every_write_contract_takes_the_actor_as_a_name`·`::test_dropped_functions_get_their_execute_grant_back` | `test_pg_conformance.py::test_contract_views_and_functions_exist_after_migration` |
| 뷰가 물고 있는 열은 타입을 못 바꾼다 — 억제 목록 뷰를 떨어뜨리고 같은 정의로 다시 세운다 | `::test_the_suppression_view_is_rebuilt_after_the_column_type_moves` | 상동(적용 자체가 실패하면 전 pg 절이 선다) |
| 해제자·확인자 이름이 검수 큐 행까지 한 바퀴 돈다(양끝 공백은 접힌다) | `::test_the_actor_name_round_trips_into_the_quarantine_audit`·`::test_the_confirmer_name_lands_on_the_review_queue_row` | `test_pg_conformance.py::test_confirm_quarantine_hold_records_confirmer_without_transition` |
| 잡 발주자가 잡 상태 표면에 실린다 — 거부된 제출도 익명으로 남지 않는다 | `test_runtask_param_contract.py::test_the_requester_lands_on_the_job_status_row`·`::test_the_requester_can_come_from_the_environment` | `test_admin_surfaces.py::test_sql_job_status_carries_the_requester` |
| 빈 발주자는 미지정으로 접는다(「적었다」와 「안 적었다」가 구분되지 않는 값) | `::test_a_blank_requester_is_recorded_as_unspecified` | `test_admin_surfaces.py::test_the_requester_column_is_text_and_never_blank`(스키마 CHECK) |
| 값 교정 명령은 적재 시점의 현재값을 스냅샷한다(활동 기록이 「전→후」를 완결) | `::test_a_glossary_correction_snapshots_the_spelling_it_replaces` | `::test_sql_enqueue_snapshots_the_glossary_row_it_replaces` |
| 값 교정이 아닌 명령·대상 부재는 전 값이 없다(빈 객체로 지어내지 않는다) | `::test_a_regeneration_command_has_no_prior_value`·`::test_a_missing_target_leaves_the_prior_empty_rather_than_faking_one` | — |
| 수리 지침은 재생성형 전용이고 소화기가 읽는 자리까지 실려 온다(감사 사유와 분리) | `::test_a_repair_instruction_rides_with_the_regeneration_command` | `::test_sql_enqueue_stores_the_repair_instruction_of_a_regeneration` |
| 값 교정 유형의 지침은 명시 거부·공백 지침은 미지정(조용한 무시 = 실렸다고 믿는 상태) | `::test_a_value_correction_refuses_a_repair_instruction`·`::test_a_blank_instruction_is_the_same_as_none` | `::test_sql_enqueue_refuses_an_instruction_on_a_value_correction`·`::test_the_instruction_column_is_limited_to_regeneration_types_by_schema` |
| 검수 큐가 마스킹 실측 2종을 싣는다(신호 6종만으로는 과차단을 골라낼 축이 없다) | `::test_the_review_queue_shows_how_much_was_masked_and_why` | `::test_sql_review_queue_exposes_the_masking_stamp_and_the_latest_quality_verdict` |
| 품질 판정·정지 사유는 행 스탬프가, 지적은 마지막 채점의 뷰키#해시 조인이 낸다(옛 루브릭 지적이 화면에 남지 않게) | `::test_the_review_queue_carries_the_latest_quality_verdict_of_that_content`·`::test_the_quality_join_uses_the_view_scoped_content_id_and_the_row_stamp` | 상동 |
| 기록→조회 관통 — 프로덕션 sink가 기록한 것을 큐가 읽는다(키 조립 정본 1곳) | `::test_a_recorded_verdict_reaches_queue_findings_through_the_shared_key_builder` | `::test_sql_review_queue_exposes_the_masking_stamp_and_the_latest_quality_verdict`(조립 함수로 기록 — 함수↔술어 어긋남 검출) |
| 무판정(judge_unavailable)은 판정이 아니다 — 인프라 장애를 품질 불합격으로 오독 금지 | `::test_a_judge_unavailable_stamp_is_not_a_verdict` | — |
| 4튜플 어휘에 키 구분자 금지(어휘 확장이 결합 키 유일성을 깨지 않게) | `::test_view_key_vocabulary_never_contains_the_key_separators` | — |
| 미채점은 결손이 아니다 — 품질은 참고 축이라 빈 값으로 지어내지 않는다 | `::test_an_unscored_view_carries_no_quality_verdict` | — |
| 활동 기록이 한 명령의 적재→소화→취소를 한 행으로 완결하고 갈래로 거른다 | `::test_the_activity_log_completes_one_command_from_enqueue_to_cancel`·`::test_the_activity_log_marks_a_digested_command_and_filters_by_state` | — |
| 활동 기록은 최신 적재가 먼저고 갈래 어휘 밖 필터는 거부다 | `::test_the_activity_log_puts_the_newest_enqueue_first`·`::test_the_activity_log_rejects_a_state_outside_the_vocabulary` | — |
| 수기 사전 등재 현황이 정규화 표면과 함께 읽힌다(교정 = 같은 표면 재등록의 선행 조건) | `test_store_surface_parity.py`(표면 존재) | `test_admin_surfaces.py::test_sql_manual_term_view_shows_the_registration_and_its_normalized_key` |
| 등록 상태 뷰가 등록자·철회 스탬프를 싣고 재등록이 그것을 지운다(폼 프리필의 원천) | `::test_the_registration_view_shows_who_registered_and_what_to_prefill`·`::test_the_registration_view_carries_the_withdrawal_stamp_and_clears_it_on_reregistration`·`::test_an_unregistered_anime_has_no_registration_row` | `test_registration_withdrawal.py::test_sql_withdrawal_stamps_the_row_instead_of_deleting_it` |

## 검수 큐 첫 등장 회차 · 잡 상태 단계별 단위 수 (독립 블록)

두 표면이 같은 부류로 모자랐다: **판단에 필요한 수가 계약 표면에 없다**. 표기 검수는 표면과 빈도만
보고 KO 표기를 고르는데, 빈도는 「얼마나 자주」만 답하고 「언제부터 나오는 이름인가」는 답하지 않는다.
잡 상태는 격리 건수를 분모 없이 실어 3건이 4단위 중인지 400단위 중인지 구분되지 않았다. 둘 다 백킹
(활성 delta 체인 · 단위 실행 기록)에는 답이 있고 계약 표면에만 없던 값이라 개정은 추가형이다.

| 단정 | 결정적 | 라이브 |
|---|---|---|
| 등재 표면이 그 표기가 처음 나온 통산 회차를 함께 싣는다 | `test_queue_context_columns.py::test_the_glossary_surface_carries_the_episode_a_surface_first_showed_up` | `::test_sql_glossary_surface_shows_the_earliest_active_appearance` |
| delta 참조가 없는 엔트리는 미상으로 둔다(1로 채우면 "1화부터 나온다"는 없는 사실이 화면에 선다) | `::test_an_entry_without_a_delta_reference_has_no_first_appearance` | 상동(용어 행 절) |
| 첫 등장은 활성 체인만 센다 — 포인터가 넘어간 옛 버전의 등장은 철회된 사실이다 | `::test_the_first_appearance_is_read_from_the_active_delta_chain_only`(DDL 정적) | `::test_sql_first_appearance_ignores_a_superseded_delta_version` |
| 새 열은 판단 재료지 줄 세우는 축이 아니다(빈도순 정렬 불변) | `::test_the_first_appearance_column_does_not_change_the_row_order`·`test_contract_views.py::test_view_row_column_sets_match_spec_section3` | — |
| 단계가 몇 단위를 돌렸고 그중 몇이 성공했는지 잡 상태 원소가 답한다 | `::test_a_stage_reports_how_many_units_ran_and_how_many_succeeded` | `::test_sql_job_status_counts_units_and_successes_per_stage` |
| 단계 판정 행이 status·격리 수를 덮어써도 단위 수는 늘 단위 행에서 센다(판정 행엔 없는 축) | `::test_the_stage_verdict_row_does_not_swallow_the_unit_counts` | `test_pg_conformance.py::test_job_status_view_aggregates_stage_states_and_current_stage` |
| 무진입 단계도 0을 싣는다 — 화면이 결손과 0을 구분할 필요가 없게 | `::test_a_stage_nobody_entered_reports_zero_units_rather_than_nothing`·`test_job_status.py::test_job_status_exposes_degenerate_null_job_type_as_invalid_sentinel` | 상동 |
| 검수 큐(`v_review_queue`)는 이 파일이 건드리지 않는다 — 마지막 적용이 상대를 되감지 않게 | `::test_the_review_queue_view_is_left_untouched`·`::test_the_two_views_are_replaced_without_dropping_them` | `test_pg_conformance.py::test_contract_views_and_functions_exist_after_migration` |
## 수기 사전 철회 — 등재의 역방향(표시·소비 배제·재등재 해제) (독립 블록)

만드는 방향만 있고 **무르는 방향**이 없던 자리를 메운다. 오등재를 멈추는 유일한 수단이 그 표면을
다른 값으로 덮는 것이었는데, 그 우회는 「이 표면은 사전이 다루지 않는다」를 표현하지 못한다 —
무엇으로 덮든 그 값이 비인물 KO 표기의 계층 최우선 채널로 들어가고, 어떤 후속 판정으로도 밀리지
않는다. 그래서 오등재 하나가 그 작품의 그 용어를 영영 사람 권위로 고정했다.

핵심은 표시가 **소비까지 닿는가**다: 화면에만 「철회됨」이 뜨고 맵이 그대로면 물렀다고 믿는 표기가
다음 잡에서 그대로 나온다. 반대로 어드민 읽기 표면에서는 철회분이 보여야 한다(재등재가 곧 해제라
「무엇을 물렀나」가 그 화면의 판단 재료다).

| 단정 | 결정적 | 라이브 |
|---|---|---|
| 철회는 소비 맵에서 등재를 빼고 행은 남긴다(표시지 삭제가 아니다) | `test_manual_term_surface.py::test_withdrawal_drops_the_entry_from_the_pipeline_map_while_the_row_stays`·`test_store_bridge.py::test_term_ko_sources_drops_a_withdrawn_entry_while_the_row_survives` | `::test_sql_withdrawal_stamps_the_row_instead_of_deleting_it`·`::test_sql_withdrawal_takes_the_entry_out_of_the_pipeline_map` |
| 읽기 표면이 철회자·사유·시각을 싣고 등재 내용은 그대로 남는다(재등재 판단의 재료) | `::test_the_read_surface_shows_who_withdrew_the_entry_and_why` | 상동 |
| 재등재가 곧 철회 해제다(별도 해제 표면 없음 — 표기만 남고 상태가 갈리는 자리를 만들지 않는다) | `::test_reregistering_a_withdrawn_surface_is_the_release_path`·`test_store_bridge.py::test_reregistering_a_withdrawn_surface_puts_it_back_into_the_consumed_map` | `::test_sql_reregistration_clears_the_withdrawal` |
| 철회 대조 축은 정규화 표면이다 — 원 표면 대조면 어드민이 철회할 수 없는 등재가 생긴다 | `::test_withdrawal_targets_the_normalized_surface_not_the_raw_one` | `::test_sql_withdrawal_matches_the_registration_through_the_normalized_surface` |
| 재철회는 최초 스탬프를 유지하고 성공이다(반환의 의미 = 철회 상태) | `::test_withdrawing_twice_is_a_success_that_keeps_the_first_stamp` | `::test_sql_withdrawal_is_idempotent_and_keeps_the_first_stamp` |
| 미등재 철회·행위자 결손·빈 표면·미배선은 명시 거부다(위장 성공 금지) | `::test_withdrawing_a_surface_that_was_never_registered_is_refused`·`::test_withdraw_manual_term_requires_an_actor_for_audit`·`::test_withdraw_manual_term_rejects_an_empty_surface`·`::test_withdraw_manual_term_refuses_when_the_backing_surface_is_unwired`·`test_store_bridge.py::test_withdrawing_an_entry_that_was_never_registered_reports_nothing_was_marked` | `::test_sql_withdrawal_rejects_the_same_violations_as_python` |
| 어드민 롤은 raw GRANT 없이 계약 함수로 철회한다(부패 방지 계층) | — | `::test_admin_role_executes_the_withdrawal_without_raw_grant` |
| DDL 텍스트 단정 — 스탬프 짝 제약·삭제 부재·정규화 문자류 일치·뷰 컬럼 말미 합류·GRANT 범위 | `test_migration_manual_dict.py::test_withdrawal_stamp_keeps_time_and_actor_together` 외 9건 | — |
## 잡 취소 요청 — DB 폴링 협조 취소 (독립 블록)

한 줄로 줄이면 **발주는 계약으로 하는데 회수는 컨테이너 접근으로 했다**다. 러너는 이미 단위 경계마다
협조적 취소를 확인하지만 그 신호를 넣는 통로가 프로세스 SIGTERM뿐이라, DB만 보는 어드민 서버에는 도는
잡을 멈출 수단이 0이었다. 요청을 잡 행에 적고 러너가 경계에서 읽으면 그 통로가 서고, **그 뒤 경로는
신호 경로와 한 줄도 갈리지 않는다**(신규 제출 중단·제출분 드레인·canceled 종단·정리 종료).

| 단정 | 결정적 | 라이브 |
|---|---|---|
| 요청은 다음 단위 경계에서 잡힌다 — 도는 단위는 완주하고 미시작 단위는 제출되지 않는다 | `test_job_cancel_request.py::test_cancel_request_during_a_unit_ends_the_job_canceled_at_the_next_boundary`·`::test_cancel_request_before_any_unit_runs_no_node_at_all` | — |
| 병렬 노드에서도 제출분은 드레인되고 신규 제출만 멎는다(종료 문자는 순차와 같다) | `::test_cancel_request_stops_new_submissions_and_drains_the_dispatched_units` | — |
| 발동원이 달라도 종료 문자·종료 코드·실행 단위가 같다(요청 경로의 존재 이유) | `::test_both_cancel_sources_land_on_the_same_terminal_character` | — |
| 신호 경로는 잡 행 조회에 의존하지 않고 자기 사유를 지킨다(회귀) | `::test_sigterm_cancellation_keeps_its_own_reason_and_never_polls_the_store`·`::test_a_later_signal_does_not_overwrite_the_source_of_the_first_cancel` | — |
| 폴링은 경계당 1회고 확인된 뒤에는 나가지 않는다(확인 = 토큰 트립) | `::test_no_further_polling_once_the_cancel_request_has_been_observed` | — |
| 런이 멎은 이유가 관측에 한 번 남는다(자유 서식 사유는 경보 payload에 싣지 않는다) | `::test_cancel_request_is_reported_once_with_the_requester_on_the_marker` | — |
| 명령 소화 구간의 중단은 런 종단이 아니라 그 명령의 미소화 잔존이다(fencing 경보 아님) | `::test_cancel_request_stops_command_digestion_and_leaves_the_command_unfulfilled` | — |
| 요청은 상태 전이가 아니라 스탬프다 — status의 주체는 러너 하나다 | `test_job_cancel_surface.py::test_the_request_is_a_stamp_and_never_moves_the_job_status`·`::test_requesting_a_cancel_stamps_the_running_job_without_changing_its_status` | `::test_sql_request_stamps_the_row_and_leaves_the_status_alone` |
| 대상 부재와 종단 잡은 사유별로 거부된다(번호를 잘못 적었나·늦었나) | `::test_requesting_a_cancel_on_a_terminal_job_is_refused_with_its_own_reason`·`::test_requesting_a_cancel_for_a_job_that_does_not_exist_is_refused`·`test_job_cancel_request.py::test_a_cancel_request_on_a_terminal_job_is_refused_by_the_store_guard` | `::test_sql_request_rejects_a_terminal_or_missing_job_and_a_blank_actor` |
| 재요청은 성공이되 최초 스탬프를 지킨다(누가 언제 처음 멈추려 했나) | `test_job_cancel_surface.py::test_requesting_twice_is_a_success_that_keeps_the_first_stamp`·`test_job_cancel_request.py::test_a_repeated_cancel_request_keeps_the_first_stamp` | `::test_sql_request_is_idempotent_and_keeps_the_first_requester` |
| 행위자 결손·공백·숫자는 다른 쓰기 계약과 같은 규칙으로 거부된다 | `test_job_cancel_surface.py::test_a_missing_actor_is_refused_like_every_other_write_contract`·`::test_a_cancel_request_without_a_job_surface_is_refused` | 상동(스키마 CHECK·함수 RAISE) |
| 어드민 표면이 실제로 도는 잡을 멈춘다(표면↔러너 접점) | `::test_the_admin_request_actually_stops_a_running_job` | `::test_pg_adapters_agree_on_the_stamp_the_runner_polls` |
| 접수와 반영 사이의 구간이 잡 상태 표면에 실린다(안 보이면 같은 요청이 반복된다) | `::test_the_job_status_row_carries_the_cancel_request_while_the_job_still_runs`·`::test_a_job_without_a_cancel_request_exposes_no_stamp`·`::test_the_job_status_view_replacement_keeps_the_original_columns_in_place` | `::test_sql_job_status_exposes_the_cancel_request` |
## 정본 신호 노출 — 표기·문체 관측 4종과 등재 모순의 계약 표면 (독립 블록)

한 줄로 줄이면 **관측이 산출 자리에서 사라졌다**다. 현지화 정본 규율은 미수렴 표기·정본 미확보·
복수 후보·존댓말 종결을 냈는데 레인 산출이 그것을 받지 않아 호출이 끝나는 순간 없어졌고, 등재끼리의
모순은 함수만 있고 부르는 곳이 없었다. 저장이 없으니 계약 뷰도 없어, 어드민 화면에서는 그 축이 통째로
빈자리였다. 관측은 참고(비차단)다 — 게시 판정 권위는 gate①·②와 격리 마커에 그대로 있다.

| 단정 | 결정적 | 라이브 |
|---|---|---|
| 번역 경로가 등재끼리의 모순까지 낸다(프로즈가 아니라 글로서리 행을 고쳐야 하는 축) | `test_canon_signal_wiring.py::test_localize_reports_registry_conflicts_alongside_the_prose_signals`·`::test_localize_leaves_the_conflict_axis_empty_when_the_registry_agrees_with_itself` | — |
| 사유 코드가 「먼저 손댈 곳」을 가리키고, 정본 미준수가 다른 축을 앞선다 | `::test_the_canon_code_names_the_axis_the_reviewer_touches_first`·`::test_an_unfollowed_canon_outranks_every_other_axis` | — |
| 코드 하나로 접느라 나머지 축을 버리지 않는다(상세가 관측 전량 + 읽을 줄을 낸다) | `::test_the_canon_detail_keeps_every_axis_and_the_readable_lines` | `test_canon_surface.py::test_sql_canon_queue_carries_every_axis_of_the_recorded_observation` |
| 위험 신호 칸이 없는 관측도 사유 행으로 남는다(게시를 막지 않으므로 그래야 맞다) | `::test_the_view_records_a_canon_reason_without_any_risk_signal`·`::test_the_registry_conflict_rides_along_on_every_view_of_that_anime` | — |
| 수렴하면 관측도 사라진다(사유는 뷰 행과 같은 수명) · 정본대로면 애초에 서지 않는다 | `::test_a_reconverged_view_drops_the_stale_canon_reason`·`::test_a_converged_view_carries_no_canon_reason`·`::test_a_clean_localization_leaves_no_canon_reason` | — |
| 정본 규율은 한국어 표기 축이다 — en 레인에는 관측 자체가 없다 | `::test_an_english_view_records_no_canon_reason` | — |
| 「정본이 없다」와 「정본을 안 따랐다」는 손대는 곳이 다르다 · 복수 후보는 한쪽으로 모으지 않는다 | `::test_a_registered_term_without_a_canon_is_told_apart_from_an_unfollowed_one`·`::test_colliding_canons_are_reported_without_choosing_one` | — |
| 사유 어휘는 넓혔지 열지 않았다(추가형 CHECK — 옛 사유 행이 제약에 걸려 죽지 않는다) | `test_canon_surface.py::test_the_reason_vocabulary_grows_instead_of_being_replaced` | `::test_sql_reason_table_still_refuses_a_kind_outside_the_vocabulary` |
| 관측 표면은 게이팅 열을 갖지 않고 관측 있는 뷰만 싣는다(참고 축·모수 절제) | `::test_the_canon_surface_carries_no_gating_column`·`::test_the_canon_queue_carries_only_the_views_that_were_observed`·`::test_the_canon_queue_reports_the_axes_of_an_observed_view`·`::test_a_view_without_observations_is_absent_from_the_canon_queue` | `::test_sql_canon_queue_skips_the_other_reason_kinds` |
| 미배선은 관측 0건과 같은 모양이다(없는 관측을 지어내지 않는다) | `::test_an_unwired_reason_source_yields_an_empty_canon_queue` | — |
| 등재 모순이 그 행의 검수 표시를 켠다 — 사람이 등재한 표기도 모순을 만든다 | `::test_the_registry_conflict_lands_on_the_glossary_row_that_must_be_fixed`·`::test_the_glossary_surface_flags_conflicting_rows_regardless_of_provenance` | `::test_sql_glossary_surface_flags_a_conflicting_row_and_names_the_converged_form` |
| 행 의미는 불변이다(새 열은 관측이 있을 때만 값을 갖는다) | `::test_a_glossary_row_without_a_conflict_keeps_an_empty_conflict_column`·`test_contract_views.py::test_view_row_column_sets_match_spec_section3` | `::test_sql_glossary_surface_keeps_flagging_the_previous_population` |
| 표면이 있는데 부르는 메서드가 없던 공백을 두 어댑터가 함께 닫는다 | `test_store_surface_parity.py::test_every_protocol_surface_exists_on_both_adapters` | `test_canon_surface.py::test_sql_canon_queue_round_trips_through_the_production_adapter`·`test_pg_conformance.py::test_contract_views_and_functions_exist_after_migration` |

## 뷰 판(버전) 보관과 되돌리기 — 재생성이 게시본을 소실시키던 구간

물질화는 산출을 덮었다. 재생성이 어드민 명령이 되면서 그 성질이 결함이 됐다: 블록 재생성은 입력이
그대로여도 새 산출을 내는데, 그것이 마음에 들지 않아도 직전 판이 남지 않아 되돌릴 수단이 0이었다.
쓰기가 판을 **쌓고** 활성 포인터가 「지금 유효한 판」을 가리키며, 되돌리기는 그 포인터를 옮긴다.
기존 계약 표면은 전부 포인터를 통과해 종전과 같은 것을 낸다(4튜플 = 뷰 하나, 행 하나 = 활성 판).

| 단정 | 결정적 | 라이브(`-m pg`) |
|---|---|---|
| 재물질화가 덮지 않고 판을 얹는다 · 포인터가 전진한다 | `test_view_versioning.py::test_rematerialization_appends_a_version_instead_of_overwriting_the_previous_one` | `test_pg_pipeline_stores.py::test_materialized_view_rewrite_appends_a_version_and_advances_the_pointer` · `test_view_versioning.py::test_pg_a_second_write_lands_as_a_new_version_and_the_pointer_follows` |
| 저장 슬롯의 읽기 셋은 활성 판을 답한다(후보 모수는 뷰 단위) | `::test_view_store_reads_answer_the_active_version_after_a_new_one_lands`·`::test_a_view_that_was_never_written_has_no_active_version` | `test_pg_pipeline_stores.py::test_materialized_view_rewrite_replaces_materialize_owned_columns`·`::test_materialized_view_active_version_is_none_before_the_first_write` |
| 새 판이 게시 이력을 승계하고 상태만 draft로 내려간다 | `::test_the_new_version_inherits_publish_history_and_falls_back_to_draft` | `test_pg_pipeline_stores.py::test_materialized_view_rewrite_preserves_publish_history_and_demotes_to_draft` |
| 판 축 게시 스탬프는 승계하지 않는다(안 나간 판이 되돌리기 자격을 얻지 않게) | `::test_publishing_stamps_the_version_axis_which_the_next_version_does_not_inherit` | `::test_pg_a_new_version_carries_publish_history_but_not_the_version_stamp` |
| 기존 행은 판 1 + 포인터로 백필된다 · 픽스처 세팅은 판을 늘리지 않는다 | `::test_an_existing_view_starts_at_version_one_and_is_active`·`::test_setting_the_active_row_again_does_not_add_a_version` | — |
| 판 목록이 전량을 내고 활성만 표시한다 | `::test_view_versions_lists_every_version_and_flags_only_the_active_one` | `::test_pg_a_second_write_lands_as_a_new_version_and_the_pointer_follows` |
| 검수 큐는 활성 판만 · 판 번호·본문 길이·산출 런을 함께 낸다 | `::test_review_queue_shows_only_the_active_version_with_its_number_and_body_length`·`::test_review_queue_carries_the_trace_of_the_run_that_produced_the_row`·`test_contract_views.py::test_view_row_column_sets_match_spec_section3` | `::test_pg_a_second_write_lands_as_a_new_version_and_the_pointer_follows` |
| 되돌리기 = 포인터 후퇴 + 즉시 게시 · 새 판은 보존된다 | `::test_rollback_moves_the_pointer_back_and_republishes_the_target_version`·`::test_rollback_keeps_the_superseded_version_available_to_go_forward_again` | `::test_pg_rollback_republishes_the_target_and_keeps_the_newer_version` |
| 되돌림이 누가·언제·어디서 어디로·왜를 장부에 남긴다 | `::test_rollback_records_who_moved_which_version_to_which_and_why` | `::test_pg_rollback_republishes_the_target_and_keeps_the_newer_version` |
| 나간 적 없는 판·이미 활성인 판·억제 중인 뷰는 명시 거부(두 어댑터 같은 거부 형태) | `::test_rollback_is_refused_for_a_version_that_never_went_out`·`::test_rollback_is_refused_for_the_version_that_is_already_active`·`::test_rollback_is_refused_while_the_view_is_suppressed` | `::test_pg_rollback_is_refused_for_a_version_that_never_went_out`·`::test_pg_rollback_is_refused_while_the_view_is_suppressed` |
| 판정 권위는 SQL이다 — 어댑터를 우회한 직접 호출도 같은 갈래로 막힌다(어드민 서버 경로) | — | `::test_pg_the_sql_guard_refuses_an_ineligible_rollback_on_its_own` |
| 없는 뷰·없는 판·행위자 결손·형태 위반은 갈래별 거부 | `::test_rollback_is_refused_for_a_view_that_was_never_materialized`·`::test_rollback_is_refused_for_a_version_number_that_does_not_exist`·`::test_rollback_is_refused_without_a_readable_actor_name`(4 parametrize)·`::test_rollback_is_refused_for_a_version_number_that_is_not_a_positive_integer`(3 parametrize)·`::test_rollback_is_refused_for_a_malformed_view_key`(3 parametrize) | — |
| 승격 큐·게시 상한·클린 전이·승계가 활성 판만 본다(지나간 판이 다시 올라가지 않는다) | `::test_promotion_queue_never_offers_a_version_that_rollback_superseded`·`::test_publish_ceiling_counts_only_the_active_version` | `::test_pg_promotion_queue_and_ceiling_read_the_active_version_only`·`::test_pg_clean_transition_and_succession_apply_to_the_active_version` |
| 판이 지워지면 포인터가 따라간다(가리킬 판 없는 포인터 금지) | — | `::test_pg_deleting_every_version_leaves_no_dangling_pointer` |
| 두 어댑터가 판 축 표면을 함께 갖는다(한쪽만 붙는 발산 차단) | `test_store_surface_parity.py::test_every_protocol_surface_exists_on_both_adapters` | `test_pg_conformance.py::test_contract_views_and_functions_exist_after_migration` |

## 보강 후보 검수 큐의 내용 — 판단할 본문이 표면에 없던 구간

실검수에서 이 큐가 낸 것은 후보 id와 조건 5종 체크뿐이었다. 체크는 「왜 자동으로 안 올라갔는가」만
답하므로 어드민에게는 승격·반려를 가를 문장이 한 줄도 없었다 — 조건 하나가 떨어진 후보와 넷이
떨어진 후보가 화면에서 같은 모양이다. 백킹 후보 표에는 제안 본문·인용 앵커·판정 임계값·하네스 지적이
처음부터 다 있었고 표면만 없던 공백이라 개정은 추가형이다(새로 적재하는 값 0).

인용 **원문 발췌는 실을 수 없다** — 자막 원문은 영속 금지라 발췌·주장 서술은 검증 직후 버려지고
줄 번호 앵커만 남는다. 없는 값을 열로 두면 화면이 영영 빈 자리를 그리므로 앵커까지가 계약이다.

| 단정 | 결정적 | 라이브(`-m pg`) |
|---|---|---|
| 큐가 승격하면 delta가 될 그 문장을 싣는다(구조 본문·참조 엔티티 포함) | `test_enrichment_queue_content.py::test_the_queue_carries_the_sentence_that_would_become_a_delta` | `::test_sql_enrichment_queue_carries_the_body_evidence_and_threshold` |
| 신뢰도가 판정 당시 임계값과 나란히 온다(임계값은 잡 설정 스냅샷이라 후보마다 다를 수 있다) | `::test_the_confidence_arrives_next_to_the_threshold_it_was_judged_against` | 상동 |
| 하네스가 떨어진 후보는 정지 사유와 지적을 함께 낸다(무엇을 고치라는 말인지) | `::test_a_failed_harness_condition_arrives_with_what_to_fix` | 상동 |
| 근거는 줄 번호까지다 — 자막 원문 발췌는 저장 자체가 없어 열도 없다 | `::test_the_grounding_evidence_is_carried_as_line_anchors_only`·`::test_the_quote_of_a_citation_is_not_surfaced_because_it_is_never_stored`(DDL 정적) | 상동 |
| 회차 제목이 대상 라벨로 온다(KO 우선·EN 차선) · 미확보는 미확보로 둔다 | `::test_an_episode_without_a_stored_title_has_no_target_label` | `::test_sql_target_label_prefers_the_korean_episode_title_and_stays_null_when_unknown`·`::test_sql_target_label_falls_back_to_the_english_title` |
| 구조가 깨져 본문 키가 없는 행은 빈 본문으로 드러난다(열이 없으면 결손이 화면에서 사라진다) | `::test_a_candidate_whose_structure_lost_its_body_reports_an_empty_body` | `::test_sql_a_candidate_without_a_body_key_reports_an_empty_body` |
| 이 술어 아래 상시 빈 열(반려 사유·승격 delta id)은 싣지 않는다 | `::test_the_columns_that_are_always_empty_under_this_filter_are_left_out`(DDL 정적) | — |
| 추가형 — 기존 10열의 순서와 행 모수(미통과·비차단만)가 그대로다 | `::test_the_existing_ten_columns_keep_their_order_ahead_of_the_content_columns`·`::test_the_row_filter_still_shows_only_the_human_queue`·`::test_the_content_columns_do_not_change_the_queue_row_count`·`test_contract_views.py::test_view_row_column_sets_match_spec_section3` | `::test_sql_the_content_columns_do_not_widen_the_queue` |
| 전문 교체라 어드민이 읽던 큐의 GRANT가 보존된다 | `::test_the_queue_view_is_replaced_without_dropping_it` | `test_pg_conformance.py::test_contract_views_and_functions_exist_after_migration` |
| 프로덕션 어댑터가 그 열을 실제로 읽는다(뷰에만 서면 화면은 그대로 빈자리) | `test_store_surface_parity.py::test_every_protocol_surface_exists_on_both_adapters` | `::test_the_production_adapter_returns_the_content_columns_as_the_twin_does` |
## 뷰 상태 전이 이력 — 파이프라인 자동 전이가 어디에도 남지 않던 구간

어드민 활동 기록의 모수는 **사람이 적재한 명령**뿐이라, 명령 없이 일어나는 전이(게이트 통과 승격·
재물질화 강등·승계)는 화면에서 통째로 빈 자리였다. 뷰 행은 마지막 결과만 말하므로 「언제 왜 이
상태가 됐나」를 물을 자리도 없었다. 이력은 별도 표(`view_status_transition`)에 추가 전용으로 쌓이고
별도 계약 뷰(`contract.v_view_transition`)로 나가며, 화면이 명령 장부와 **병합**해 읽는다.

기록 주체는 **표에 붙은 포착 트리거**다(코드 지점 계측 아님 — 상태를 옮기는 경로가 계약 함수 2개·
어댑터 UPDATE 2개·물질화 INSERT·raw 쓰기로 갈려 있어, 지점마다 심으면 빠진 지점이 곧 이력의
구멍이 된다). 「누가 왜」만 세션 변수(`yris.actor`·`yris.cause`·`yris.reason`)로 받는다 — 표는
행만 보기 때문이다.

| 단정 | 결정적 | 라이브(`-m pg`) |
|---|---|---|
| 첫 산출과 재물질화는 다른 사건이다(신설 행의 전 상태는 없다) | `test_view_transitions.py::test_a_first_view_is_recorded_as_a_materialize_out_of_no_prior_status`·`::test_rematerialization_is_recorded_on_the_new_version_not_the_old_one` | `::test_pg_every_step_of_a_views_life_lands_in_the_history_with_its_actor` · `test_pg_pipeline_stores.py::test_materialized_view_writes_land_in_the_status_transition_history`(물질화 쓰기 경로 그대로) |
| 파이프라인 clean 전이가 `pipeline`으로 귀속된다 | `::test_the_clean_transition_is_attributed_to_the_pipeline` | `::test_pg_every_step_of_a_views_life_lands_in_the_history_with_its_actor` |
| 검역 해제는 clean 전이와 착지가 같아도 원인이 갈린다(사람 판정) | `::test_a_quarantine_release_is_told_apart_from_the_clean_transition` | `::test_pg_the_quarantine_release_and_the_succession_carry_their_own_causes` |
| 승계 판정이 옮긴 상태가 남는다 · 안 옮겼으면 남지 않는다 | `::test_succession_records_the_status_the_judgement_applied`·`::test_a_succession_that_changes_nothing_records_no_transition` | `::test_pg_the_quarantine_release_and_the_succession_carry_their_own_causes` |
| 승인·게시·내림·반려가 판정자 이름과 사유를 남긴다 | `::test_batch_approval_records_the_admin_who_approved_each_view`·`::test_publishing_and_soft_hiding_record_their_own_causes_and_reason`·`::test_a_rejection_records_the_demotion_by_the_admin_who_rejected_it` | `::test_pg_every_step_of_a_views_life_lands_in_the_history_with_its_actor` |
| 롤백된 일괄 승인은 이력에도 남지 않는다(일어나지 않은 일) | `::test_a_rolled_back_batch_approval_leaves_no_trace_in_the_history` | `::test_pg_a_rolled_back_batch_approval_leaves_no_trace_in_the_history` |
| 되돌리기는 상태 델타가 0이어도 사건이다(지금 나가는 판이 바뀐다) | `::test_rollback_is_recorded_even_though_the_target_version_stays_published` | `::test_pg_every_step_of_a_views_life_lands_in_the_history_with_its_actor` |
| 원인 미신고 전이는 `unattributed`로 드러난다(빈 값 위장 금지) | `::test_a_raw_status_swap_that_declares_no_cause_is_recorded_as_unattributed` | `::test_pg_a_status_change_that_declares_no_cause_is_recorded_as_unattributed` |
| 이력은 추가 전용이다(고쳐 쓸 수 있는 감사 기록은 감사 기록이 아니다) | — | `::test_pg_the_history_refuses_to_be_rewritten_or_erased` |
| 모수는 작품 단위·순서 축은 번호다(한 트랜잭션의 전이는 시각이 같다) | `::test_the_history_is_scoped_to_one_anime_and_ordered_by_when_it_happened` | `::test_pg_the_contract_view_carries_the_whole_ledger_shape` |
| 원인 어휘가 SQL CHECK와 코드에서 같다 | `::test_every_recorded_cause_belongs_to_the_contract_vocabulary` | `::test_pg_the_cause_check_constraint_covers_the_code_vocabulary` |
| 두 어댑터가 이력 표면을 함께 갖는다(한쪽만 붙는 발산 차단) | `test_store_surface_parity.py::test_every_protocol_surface_exists_on_both_adapters` | `test_pg_conformance.py::test_contract_views_and_functions_exist_after_migration` |

## 검수 단계의 판 선택 — 비교는 되는데 고를 수 없던 구간

재생성이 판을 쌓으면 검수자 앞에 같은 뷰의 산출이 여럿 놓인다. 판 목록 뷰가 본문까지 내주어 비교는
되는데, 계약 표면은 전부 활성 판만 내므로 검수 화면에 뜨는 것은 언제나 마지막에 얹힌 판이었다 —
어드민이 「직전 판이 낫다」고 판단해도 그 판을 승인 대상으로 세울 수단이 0이다.

되돌리기로는 안 된다. 그쪽은 「예전에 나가던 게시본으로 급히 복귀」라 착지가 즉시 `published`이고
대상이 게시를 거친 판으로 좁다 — 재생성 직후의 새 판들은 전부 나간 적이 없어 그 자격 아래에서는
고를 판이 하나도 없고, 반대로 즉시 게시 의미론을 빌리면 검수 조작이 승인 절차를 건너뛴 게시가 된다.

그래서 선택은 **포인터만 옮긴다**: 어느 판의 상태도 만들지 않고 고른 판이 들고 있던 검수 상태가
그대로 그 뷰의 상태가 된다(승인은 판정한 산출에 붙은 사실이라 판을 따라간다). 대신 게시 중인 뷰에서는
거부한다 — 게시 상한·승격 큐가 활성 판만 세므로 포인터를 떼는 순간 사용자에게 열려 있던 회차가
검수 화면의 비교 조작 하나로 닫힌다. 감사는 전용 장부가 아니라 전이 이력의 `select` 원인이 진다.

| 단정 | 결정적 | 라이브(`-m pg`) |
|---|---|---|
| 선택이 포인터를 옮기고 검수 큐가 고른 판을 따라온다 | `test_view_selection.py::test_selecting_a_version_makes_it_the_active_one`·`::test_the_review_queue_follows_the_selected_version` | `::test_pg_selection_moves_the_pointer_without_touching_any_status` |
| 옮겨 온 판은 지워지지 않는다 · 앞뒤 왕복이 정상 사용이다(방향 제약 없음) | `::test_selecting_does_not_discard_the_version_it_moved_off`·`::test_selection_moves_forward_and_back_as_many_times_as_the_review_needs` | — |
| 이미 활성인 판은 거부다(멱등 아님 — 바뀌는 것 없는 호출을 성공으로 위장하지 않는다) | `::test_selecting_the_version_that_is_already_active_is_refused_rather_than_ignored` | — |
| 게시 상태를 만들지 않는다 — 고른 판의 검수 상태가 그대로 유효해진다 | `::test_the_selected_version_keeps_the_review_status_it_already_had`·`::test_the_function_never_writes_a_published_status`(DDL 정적) | `::test_pg_selection_moves_the_pointer_without_touching_any_status` |
| 승인은 산출에 붙은 사실이라 판을 따라간다(미승인 판 선택 = 승인 전으로 복귀 · 승인 판 선택 = 승격 큐 복귀) | `::test_selecting_a_draft_over_an_approved_version_returns_the_view_to_review`·`::test_selecting_an_approved_version_puts_that_version_back_in_the_promotion_queue` | `::test_pg_the_promotion_queue_follows_the_selected_version` |
| 게시 중인 뷰는 거부다 — 서빙 중인 회차가 검수 조작으로 닫히지 않는다 | `::test_selection_is_refused_while_the_active_version_is_published`·`::test_the_published_view_keeps_serving_the_boundary_after_the_refusal` | `::test_pg_selection_is_refused_while_the_active_version_is_published` |
| 억제 중인 뷰도 거부다(해제 시점에 무엇이 나갈지가 조용히 달라지지 않게) | `::test_selection_is_refused_while_the_view_is_suppressed` | `::test_pg_selection_is_refused_while_the_view_is_suppressed` |
| 상태 델타가 0이어도 이력에 남고, 원인이 되돌리기와 갈린다 | `::test_the_selection_is_recorded_with_its_own_cause_even_though_no_status_changed`·`::test_the_selection_cause_is_told_apart_from_the_rollback`·`::test_the_capture_trigger_records_the_pointer_move_that_leaves_no_status_delta`(DDL 정적) | `::test_pg_the_selection_lands_in_the_history_with_its_own_cause` |
| 원인 어휘가 SQL CHECK와 코드에서 같다(제약 교체가 기존 어휘를 떨어뜨리지 않는다) | `::test_the_cause_vocabulary_gains_select_without_dropping_the_existing_ones` | `::test_pg_the_cause_check_constraint_admits_the_selection`·`test_view_transitions.py::test_pg_the_cause_check_constraint_covers_the_code_vocabulary` |
| 없는 뷰·없는 판·행위자 결손·형태 위반은 갈래별 거부 | `::test_selection_is_refused_for_a_view_that_was_never_materialized`·`::test_selection_is_refused_for_a_version_number_that_does_not_exist`·`::test_selection_is_refused_without_a_readable_actor_name`(4 parametrize)·`::test_selection_is_refused_for_a_version_number_that_is_not_a_positive_integer`(3 parametrize)·`::test_selection_is_refused_for_a_malformed_view_key`(3 parametrize) | — |
| 판정 권위는 SQL이다 — 어댑터를 우회한 직접 호출도 같은 갈래로 막힌다(어드민 서버 경로) | `::test_the_write_contract_is_security_definer_with_a_pinned_search_path`·`::test_the_function_refuses_a_published_or_suppressed_view_at_the_sql_layer` | `::test_pg_the_sql_guard_refuses_an_ineligible_selection_on_its_own` |
| 두 어댑터가 선택 표면을 함께 갖는다(한쪽만 붙는 발산 차단) | `test_store_surface_parity.py::test_every_protocol_surface_exists_on_both_adapters` | `test_pg_conformance.py::test_contract_views_and_functions_exist_after_migration` |

## 구조화 출력 강제의 빈틈 — 블록별 종류 닫힘·산문 폴백 제거 (전수 감사)

실검수에서 추출이 전투 기록 블록에 `setting` 종류 delta를 냈고 파이썬 게이트가 격리했다. 게이트는
제 일을 했지만 사고의 자리는 그 앞이다 — 응답 스키마가 종류 다섯을 다 열어 둬 **그 산출이 형식상
합법**이었고, 콜 하나가 통째로 재호출·격리를 탔다. 어휘 정본(블록→종류 매핑)을 스키마 생성이 같은
자리에서 읽으면 강제와 검증이 한 벌로 움직인다(게이트는 안전망으로 그대로 둔다).

같은 축으로 LLM 호출 지점을 전수 훑어 **JSON을 기대하면서 산문 채널로 나가던 폴백 3종**(의미 누수
자문·용어 번역·압축 카드)과 **닫힌 값 집합을 문면으로만 요구하던 택1 콜**(글로서리 심판)을 강제
채널로 옮겼다. 폴백은 조립 결손과 채널 사망을 같은 모양으로 만든다 — 선택지를 없애면 결손이
호출 지점에서 즉시 드러난다.

| 단정 | 결정적 |
|---|---|
| 종류 어휘가 그 블록이 허용하는 값만으로 닫힌다(전투·인물·능력) · 매핑이 침묵하는 주제 키 블록은 전 어휘 유지 | `test_extract_schema.py::test_delta_output_schema_closes_entity_kind_over_the_mapped_block_kind`(3 parametrize)·`::test_delta_output_schema_keeps_the_full_vocabulary_where_the_mapping_is_silent` |
| 정본 매핑을 고치면 스키마가 따라온다(어휘를 두 벌로 적으면 생기는 드리프트) | `::test_delta_output_schema_follows_the_mapping_when_it_changes` |
| 추론-후-답변 순서를 provider 키워드로 명시한다 · 좁히기가 그것을 걷어내지 않는다 | `::test_delta_output_schema_orders_reasoning_before_the_answer_for_the_provider`·`test_structured_channel.py::test_property_ordering_survives_the_gemini_dialect_narrowing`(3 parametrize) |
| 추출 콜이 그 블록의 스키마를 싣는다 · 산문 채널만 가진 클라이언트는 즉시 실패 | `test_structured_channel.py::test_extract_call_forces_the_block_scoped_delta_schema`·`::test_extract_call_on_a_prose_only_client_fails_loudly` |
| 의미 누수 자문이 스키마를 강제한다(폴백 없음) · 산문 채널 클라이언트는 무판정으로 기록 | `test_structured_channel.py::test_semantic_review_forces_the_semantic_schema`·`test_semantic.py::test_semantic_call_forces_the_schema_on_the_structured_channel`·`::test_semantic_on_a_prose_only_client_is_recorded_as_a_failed_review` |
| 용어 번역·압축 카드에 산문 폴백이 없다(경계 결손이 호출 지점에서 드러난다) | `test_structured_channel.py::test_glossary_term_translation_forces_the_term_schema`·`::test_compact_cards_force_the_card_schema`·`tests/pipeline/process/test_llm_bindings.py::test_term_translation_has_no_prose_channel_to_fall_back_to`·`::test_compact_cards_has_no_prose_channel_to_fall_back_to` |
| 글로서리 심판의 택1 어휘가 후보 목록 ∪ 빈 값으로 닫힌다 · 목록 밖·빈 값은 종전대로 미확정 | `tests/pipeline/process/test_llm_bindings.py::test_judge_closes_the_answer_vocabulary_over_the_shortlist`·`::test_judge_rejects_an_answer_outside_the_shortlist`·`::test_judge_reads_an_empty_pick_as_no_match` |
| 강제 스키마 전종이 프로바이더 방언 좁히기를 통과한다(추출 10블록·자문·용어·카드 포함) | `test_structured_channel.py::test_every_structured_schema_survives_the_gemini_dialect_narrowing`(18 parametrize) |
## 매핑 테이블 성격 표면의 이름·모수 정리 (등재 전체 · 소스 매핑 상태 전체 · 링크 전량)

세 표면이 같은 부류로 어긋나 있었다: **이름은 대기 목록인데 내용은 상태표**이거나, 반대로 **상태표여야
할 자리가 대기 목록의 모수만 담고 있었다.** 등재 표면은 검수 트리거가 걸린 행만 실어 로스터로 확정된
인물 표기가 화면에 아예 없었고(그 행은 교정 대상으로 고를 수조차 없다), 소스 매핑 표면은 미해소분만
담아 정상 매핑된 작품에서 빈 화면이 됐으며(자막 축이 앞서 고친 결함의 소스 축 판본), 링크 표면은
처음부터 링크 전량이면서 이름만 큐라 정상 링크가 미처리 건수로 집계됐다.

셋 다 이름에서 queue를 떼고, 걸러 내던 술어는 **값이 있는 열**로 옮겼다(`needs_review` ·
`mapping_state`). 호환용 잔존은 두지 않는다 — 같은 사실을 두 표면이 내면 「미처리 건수」가 읽는
경로마다 갈린다. 진짜 대기 목록(검수·보강·승격·자문 큐)은 그대로 큐다.

| 단정 | 결정적 | 라이브(`-m pg`) |
|---|---|---|
| 등재 표면이 유래 불문 전 행을 싣는다(정확 대조로 붙은 인물 표기가 사라지지 않는다) | `test_contract_views.py::test_glossary_surface_carries_every_entry_sorted_by_exposure_desc` | `test_pg_pipeline_stores.py::test_process_entity_independent_term_row_round_trips_and_reaches_the_glossary_surface` |
| 사람이 봐야 할 행은 술어가 아니라 검수 표시가 가른다(종전 큐 모수 = 그 열의 참 갈래) | `::test_glossary_review_flag_marks_only_the_rows_a_human_must_look_at` | `test_canon_surface.py::test_sql_glossary_surface_flags_a_conflicting_row_and_names_the_converged_form`·`::test_sql_glossary_surface_keeps_flagging_the_previous_population` |
| 등재 표면에 엔티티 조인이 없다(용어 행이 그대로 실리는 근거) | `test_migration_term_row.py::test_glossary_view_needs_no_revision_for_term_rows` | — |
| 소스 매핑 표면이 붙은 매핑과 검수 대상을 한 표면에 싣는다(갈래는 상태 값 한 축) | `test_source_mapping.py::test_a_confirmed_row_stays_on_the_surface_as_a_mapped_one`·`::test_pending_rows_are_exposed_with_their_failure_marker` | `test_pg_conformance.py::test_source_mapping_surface_carries_resolved_and_pending_rows_in_one_table` |
| 자막 축은 소스 매핑 표면의 모수가 아니다(키 형태·확정 명령이 다르고 자기 표면이 전량을 싣는다) | `::test_the_subtitle_axis_never_appears_on_the_source_mapping_surface` | `test_subtitle_mapping_surface.py::test_pg_adapter_reads_both_mapping_surfaces` |
| 링크 표면은 이름만 옮긴다(컬럼·산출식·모수 불변 — 개명과 의미 변경을 한 커밋에 섞지 않는다) | `test_meta_link_surface.py::test_song_link_surface_exposes_candidate_rows_with_score_and_verify_state` | `test_pg_conformance.py::test_song_link_surface_reports_due_only_for_rows_holding_an_identifier` |
| 종전 세 이름은 계약에서 내린다(호환 잔존 0 — 백킹 표는 전부 존치) | `test_migration_security.py::test_source_mapping_view_reads_every_row_and_derives_the_state` | `test_pg_conformance.py::test_contract_views_and_functions_exist_after_migration` |
| 매핑 상태·교정 채널 어휘가 두 매핑 표면에서 같다(축마다 다른 말로 읽으면 배지가 갈린다) | `test_subtitle_mapping_surface.py::test_the_state_vocabulary_matches_the_contract_enum`·`::test_the_state_axis_is_the_only_place_the_branch_is_read` | — |
| 두 어댑터가 개명된 표면 3종을 함께 갖는다(한쪽만 붙는 발산 차단) | `test_store_surface_parity.py::test_every_protocol_surface_exists_on_both_adapters[contract-store]` | `test_pg_conformance.py::test_contract_views_and_functions_exist_after_migration` |

## 관측 축의 자막 낙수와 계량 공백 — 마스킹 표시·임베딩·시도 실패·사고 토큰

저장 축은 자막 원문을 안 남긴다(인용은 줄 번호만). 그런데 관측 축이 그 규율 밖에 있었다: 보강 콜은
본문을 내보내는 계열인데 프롬프트에 자막 블록이 통째로 실려, 트레이스에 회차 자막이 원문 그대로
쌓였다(실측). 콜 계열을 통째로 막으면 보강 진단이 함께 사라지므로, **구간을 아는 조립 지점이 자막
블록을 표시하고 레코드 생산이 관측 사본에서만 그 문자열을 진단 표시로 바꾼다**. 관측 층의 패턴
매칭은 쓰지 않는다 — 오누락이 곧 유출이고 과검출은 진단을 지운다. 발신 프롬프트·프롬프트 해시·
길이는 불변이다(품질 축·재현 키 무영향).

같은 라운드에서 과금 대비 계량 공백 3종을 메웠다: 임베딩이 0토큰·0원으로 잡히던 자리(응답 항목별
`token_count` 합), 재시도·타임아웃처럼 청구는 나갈 수 있는데 산출이 없는 구간의 무기록(트레이스 안
이벤트 — P9 마커와 다른 축), 응답 본문에 안 보이지만 산출 단가로 청구되는 사고 토큰(산출에 합산,
갈라 보는 축은 메타 유지).

재시도 자격도 같은 자리에서 넓혔다. 과부하는 503으로 오기도 하고 응답 지연으로 오기도 하는데
LLM 전송은 status만 재시도 대상이라 뒤쪽이 예외로 루프를 그대로 빠져나갔다 — 심판 재호출 3회가
타임아웃 3연속으로 소진되고 그 유닛이 무판정으로 남은 실측이 있다. 자격은 status와 같은 조건(잔여
횟수)이고, 소진하면 승격한다(삼키면 빈 축이 성공으로 보고된다). 잡는 대상은 타임아웃 계열의 기저
클래스이며 클라이언트와 함께 지연 해소한다 — 미해소 기본값은 아무것도 잡지 않는 형태다.

**실패한 호출의 원인 축**도 같은 규율을 따른다. provider는 왜 거부했는지를 응답에 적어 보내는데
전송 계층이 그것을 버려, 기록에는 예외 종류명만 남고 400이 왜 400인지는 손으로 재현해야 알 수
있었다(모델을 바꾼 날 실제로 그랬다 — `thinking_level is not supported by this model`이 응답에
적혀 있었다). 이유를 **코드와 설명으로 갈라** 싣는다: 코드는 provider가 정한 닫힌 어휘라 요청
내용이 섞일 수 없어 콜 계열과 무관하게 남고, 설명은 자유 문면이라 요청 일부가 되돌아 실려 올 수
있어 **본문과 같은 반출 정책**을 받는다. 가리기가 접기보다 앞선다 — 순서가 뒤집히면 표시된 구간과
문자열이 달라져 정확 일치 대조가 통째로 헛돈다.

| 단정 | 결정적 |
|---|---|
| 표시된 자막 블록은 관측 사본에서만 진단 표시로 바뀐다(줄 수·글자 수·해시) | `test_llm_observation.py::test_marked_block_is_replaced_by_a_diagnostic_placeholder_in_the_observed_body`·`::test_placeholder_carries_line_count_chars_and_digest` |
| 모델에 나가는 프롬프트는 표시와 무관하게 원문 그대로다 | `test_gemini_client.py::test_marked_block_goes_out_verbatim_but_never_lands_in_the_observation` |
| 마스킹이 프롬프트 해시·길이를 흔들지 않는다(재현·중복 판별 축 불변) | `test_llm_observation.py::test_masking_leaves_the_digest_and_length_axes_on_the_sent_prompt`·`test_gemini_client.py::test_masking_does_not_move_the_prompt_digest` |
| 응답이 블록을 되풀이해도 사본에는 안 남는다 | `test_llm_observation.py::test_a_response_that_echoes_the_block_is_masked_too` |
| 표시가 프롬프트와 안 맞으면 아무것도 안 바뀐다(추측 금지) · 빈 표시는 받지 않는다 | `::test_a_prompt_without_the_marked_block_is_untouched`·`::test_an_empty_mark_never_becomes_a_scope` |
| 표시는 반출 표를 열지 않는다(자막 계열은 여전히 본문 0) · 구간 밖으로 새지 않는다 | `::test_masked_purpose_stays_bodyless_even_with_a_mark`·`::test_redaction_scope_is_released_when_the_block_ends` |
| 보강 콜의 발신 프롬프트에는 자막 원문이 애초에 없다(입력 = 파생 사실 목록 — 마스킹 불요의 전제) · 수리 재작성은 같은 번호 블록을 재사용한다 | `test_enrich.py::test_enrich_call_carries_derived_facts_only_and_traces_without_masking`·`::test_enrich_repair_call_reuses_the_same_fact_numbering` |
| 파생 콜의 표시가 실제 발신 블록을 가리킨다(렌더·표시 드리프트 차단) | `test_subtitle_derive.py::test_derive_marks_the_subtitle_block_for_the_observation_copy` |
| 마스킹이 실제로 걸렸는지가 export 메타에서 확인된다 | `test_langfuse_export.py::test_redacted_block_count_travels_with_the_masked_body` |
| 임베딩 콜이 토큰 계량을 싣는다 · 계량 없는 응답에 0을 지어내지 않는다 | `test_gemini_client.py::test_embedding_call_records_the_tokens_it_was_billed_for`·`::test_embedding_response_without_statistics_records_no_fabricated_zero`·`test_langfuse_export.py::test_embedding_usage_reaches_the_export` |
| 임베딩 레코드에 코퍼스 본문이 없다(미등재 purpose — fail-closed) · 실패도 받은 계량을 싣는다 | `test_gemini_client.py::test_embedding_record_carries_no_corpus_text`·`::test_embedding_failure_is_observed_with_the_usage_it_did_receive` |
| 재시도로 살아난 호출의 첫 시도도 관측에 남는다 · 소진은 시도 전건 + 종결 표식 | `::test_a_retried_attempt_leaves_an_observation_even_when_the_call_succeeds`·`::test_retry_exhaustion_records_every_attempt_and_marks_the_last_as_terminal` |
| 응답을 못 받은 시도(타임아웃)가 전파 전에 기록된다 · 비재시도 status도 시도 축에 남는다 | `::test_a_read_timeout_is_recorded_before_it_propagates`·`::test_a_server_error_attempt_is_recorded_as_terminal` |
| 전송 타임아웃도 status와 같은 어휘로 재시도한다 · 소진하면 승격 · 재시도분도 청구에 센다 | `::test_a_read_timeout_is_retried_with_the_same_eligibility_as_a_status`·`::test_a_timeout_that_exhausts_the_retries_still_propagates` |
| 타임아웃 아닌 전송 예외는 즉시 끊는다(다시 쏴서 나아지지 않는다) | `::test_a_transport_error_that_is_not_a_timeout_is_not_retried` |
| 시도 레코드에 프롬프트·응답 본문이 없다(예외 종류명만) | `::test_an_attempt_failure_carries_no_prompt_or_response_text` |
| provider가 적어 보낸 실패 이유가 콜·시도 양쪽에 남는다(상태·코드·설명) | `test_gemini_client.py::test_a_failed_call_records_the_reason_the_provider_gave` |
| 스냅샷 방언 둘을 함께 읽는다(Google `status` · OpenAI `code`) · 리스트 한 겹·평면 형태도 · 정수 코드는 코드 축이 아니다 | `test_provider_errors.py::test_a_google_error_envelope_yields_its_status_and_message`·`::test_an_openai_error_envelope_yields_its_more_specific_code`·`::test_a_list_wrapped_envelope_is_unwrapped`·`::test_a_flat_error_body_without_the_envelope_is_still_read`·`::test_a_numeric_code_never_becomes_the_code_axis` |
| 모르는 형태는 지어내지 않는다(빈 값) · 읽을 수 없는 본문이 실패 경로를 바꾸지 않는다 | `::test_an_unknown_shape_yields_nothing_instead_of_guessing`·`test_gemini_client.py::test_an_unreadable_error_body_leaves_the_failure_path_intact` |
| 설명은 본문과 같은 반출 정책·코드는 그 밖(닫힌 어휘) — 콜 축도 시도 축도 | `test_gemini_client.py::test_a_masked_purpose_keeps_the_provider_code_but_not_its_free_text`·`test_llm_observation.py::test_a_masked_call_keeps_the_provider_code_but_drops_its_free_text`·`::test_an_attempt_record_follows_the_same_export_policy_as_the_call` |
| 설명을 접기 전에 가린다(접기가 앞서면 정확 일치 대조가 헛돈다) · 폭주 길이는 잘린다 | `test_llm_observation.py::test_the_provider_message_is_masked_before_it_is_folded`·`::test_a_multiline_provider_message_is_folded_into_one_readable_line`·`::test_a_runaway_provider_message_is_clipped_instead_of_burying_the_record`·`test_gemini_client.py::test_a_marked_block_echoed_back_by_the_provider_is_masked_in_the_reason`·`test_provider_errors.py::test_a_multiline_message_is_handed_over_whole` |
| 예외 메시지는 코드까지만 싣는다(자유 문면은 속성으로만 — 로그로 새는 자리다) | `test_gemini_client.py::test_the_failure_message_carries_the_code_but_never_the_provider_text` |
| 응답이 온 200과 거부된 4xx가 갈린다 · 실패한 콜의 시도 횟수가 실제로 태운 수다 | `::test_an_empty_candidate_is_distinguishable_from_a_rejected_request`·`::test_a_failed_call_records_how_many_attempts_it_actually_burned` |

## provider 축 — 상위 추론 티어를 다른 provider로 옮기는 자리

갈린 것은 **요청 형태**뿐이고 그 바깥의 운영 규율(시도마다 예산·429/503과 타임아웃 재시도·호출 간격
공유·시도 관측)은 같아서, 전송 계층은 provider 공용이고 좌표(`url`·`headers`)만 provider가 정한다.
provider 선택은 **설정이 명시**한다 — 모델 이름 규칙으로 고르면 모델을 새로 넣는 날 조용히 틀리고,
틀리는 방향이 「다른 provider의 방언으로 요청」이다.

구조화 출력의 요구가 정반대라는 것이 이 축의 핵심 비용이다(프로브 실증): 한쪽은
`additionalProperties`가 있으면 400이고, 다른 쪽은 **없으면** 400에 `required`가 전 키를 담아야
한다. 그래서 선택 필드가 「null을 담는 필수 키」가 되는데, 그 null을 그대로 흘리면 payload 검증이
격리하고 심판 파서는 `str(None)`을 먹는다 — 나갈 때 강요하고 **들어올 때 그 강요분만** 되돌린다.

| 단정 | 결정적 |
|---|---|
| 모델은 본문에 실린다(경로 아님) · 엄격 JSON 스키마와 추론 강도가 요청에 실린다 | `test_openai_client.py::test_the_call_goes_to_the_responses_endpoint_with_the_model_in_the_body`·`::test_structured_call_sends_a_strict_json_schema`·`::test_thinking_grade_goes_out_as_a_reasoning_effort` |
| provider 보관을 매 호출 금지한다(자막 원문이 프롬프트에 실린다) | `::test_every_call_forbids_provider_side_retention` |
| 토큰 상한(정수)은 이 provider의 축이 아니다 — 무시하지 않고 거부한다 | `::test_a_token_budget_is_refused_instead_of_being_silently_ignored` |
| 응답 텍스트는 종류로 고른다(사고 항목이 같은 배열에 온다) · 사고만 하다 끝난 응답은 사유와 함께 실패 | `::test_the_text_is_taken_from_the_message_item_not_by_position`·`::test_an_empty_output_is_promoted_to_failure_with_the_provider_reason` |
| 사고 토큰이 산출 계량에 **이미 들어 있다** — 빼서 실어야 집계가 두 번 세지 않는다 | `::test_reasoning_tokens_are_recorded_apart_from_the_answer_tokens`·`::test_a_response_without_usage_records_none_not_zero` |
| 전 키 필수 + 닫힌 객체로 좁힌다 · 강요분만 nullable · enum-only에 타입을 지어내지 않는다 | `test_openai_schema.py::test_every_property_becomes_required_and_objects_are_closed`·`::test_a_field_that_was_optional_gains_a_null_to_live_in`·`::test_a_field_that_was_already_required_keeps_its_type`·`::test_an_enum_only_node_is_not_given_a_guessed_type` |
| 키 순서가 계약인 스키마가 있다(추론-후-답변) — 좁히기가 뒤집지 않는다 | `::test_property_order_survives_the_narrowing` |
| 실 스키마 전종이 엄격 규칙을 통과한다(막히면 그 블록·심판 호출 전량 400) | `::test_the_real_schemas_pass_the_strict_rules` |
| 강요한 null만 되돌린다 — 배열·중첩 안까지 · 필수 자리의 null은 검증이 보게 남긴다 · 모르는 키는 안 건드린다 | `::test_only_the_nulls_we_forced_are_removed`·`::test_nulls_are_removed_inside_arrays_and_nested_objects`·`::test_a_required_field_that_came_back_null_is_left_for_validation_to_see`·`::test_keys_the_schema_never_declared_are_left_alone` |
| 되돌린 판정이 **파서를 통과한 뒤** 다른 provider의 것과 같다(모양이 아니라 뜻이 기준) | `::test_a_judge_finding_comes_back_shaped_like_the_parser_expects`·`::test_the_stripped_finding_parses_into_the_same_verdict_the_other_provider_gives`·`test_openai_client.py::test_a_forced_null_is_stripped_so_the_caller_sees_what_gemini_would_have_sent`·`::test_a_null_the_schema_itself_allowed_survives` |
| 모델별로 배정된 provider에 닿는다 · 용도·스키마가 그대로 건너간다 | `test_llm_routing.py::test_each_model_reaches_the_provider_it_was_assigned_to`·`::test_the_structured_channel_routes_the_same_way_and_keeps_its_schema`·`::test_the_purpose_axis_survives_the_hop` |
| 만드는 모델의 거절(`refusal`)만 배정된 대체 모델로 그 콜 한 번 더 — 두 시도가 각자 모델·역할로 관측·계량 · 대체도 거절하면 종전 실패 · 길이·문맥 실패와 대체 미배정·다른 모델의 거절은 대체 없음 · 대체는 만드는·채점 모델과 다르고 provider는 만드는 모델과 같아야 한다 · 운영 default는 Haiku → Sonnet 5, 대체 프로파일은 없음 | `test_llm_routing.py::test_a_refused_generation_call_is_resent_once_to_the_fallback_model`·`::test_a_fallback_that_also_refuses_fails_like_before`·`::test_a_non_refusal_failure_is_not_sent_to_the_fallback`·`::test_without_a_fallback_assignment_a_refusal_fails_like_before`·`::test_a_refusal_on_a_model_without_a_fallback_is_not_resent` · `test_config.py::test_build_snapshot_accepts_a_refusal_fallback_on_the_generation_provider`·`::test_build_snapshot_rejects_a_refusal_fallback_equal_to_the_generation_or_scoring_model`·`::test_build_snapshot_rejects_a_refusal_fallback_on_another_provider` · `test_prod_profile.py::test_the_operational_profile_routes_generation_refusals_to_sonnet_5_only` |
| 미배정 모델은 기본 provider로 흐르지 않는다(명시 실패 + 아는 모델 열거) | `::test_an_unassigned_model_fails_loudly_instead_of_picking_a_default`·`::test_the_error_names_the_models_it_does_know` |
| provider 배정은 설정 필수다 — 결손·미지원·한 모델 두 provider는 거부 | `test_config.py::test_build_snapshot_rejects_when_required_assignment_missing`(providers 4 parametrize) |
| 조립이 배정표대로 라우팅을 세운다 · 예산은 provider를 가로질러 하나다 | `test_production_provider.py::test_each_role_is_routed_to_the_provider_the_config_assigned`·`::test_both_providers_share_one_call_budget` |
| 배정된 provider의 키가 없으면 조립 거부 · 안 쓰는 provider의 키는 요구하지 않는다 | `::test_an_assigned_provider_without_its_credential_refuses_to_assemble`·`::test_an_unused_provider_credential_is_not_demanded` |
| 관측 sink는 **라우팅표의 전 클라이언트**가 같은 것을 문다 | `::test_the_wired_assembly_carries_the_same_sink_on_every_llm_boundary` |
| 시도 실패는 generation이 아니라 트레이스 이벤트다 · 재시도=경고·종결=오류 · 유닛 스팬에 담긴다 | `test_langfuse_export.py::test_attempt_failure_is_exported_as_a_trace_event_not_a_generation`·`::test_a_terminal_attempt_is_exported_at_error_level`·`::test_attempt_events_nest_under_the_unit_span_that_burned_them`·`::test_an_attempt_outside_any_unit_hangs_off_the_trace` |
| 시도 축은 선택 확장이다 — 미구현 sink·터지는 sink가 호출을 죽이지 않는다 | `test_llm_observation.py::test_a_sink_without_the_attempt_axis_is_left_alone`·`::test_a_failing_attempt_sink_does_not_break_the_call_path`·`::test_collecting_observer_keeps_call_and_attempt_axes_apart` |
| 사고 토큰을 기록한다 · 없는 모델은 None(0 위장 금지) | `test_gemini_client.py::test_generation_records_the_thinking_tokens_it_was_billed_for`·`::test_usage_without_a_thinking_field_records_none_not_zero` |
| 사고 토큰이 산출 단가로 합산되고 응답·사고가 메타에서 갈린다 · 계량 없으면 None | `test_langfuse_export.py::test_thinking_tokens_are_billed_as_output_and_still_readable_apart`·`::test_a_call_without_any_output_measure_reports_none_not_zero`·`test_llm_observation.py::test_token_totals_count_thinking_tokens_as_output` |

## 검수 사유의 신선도 — 옛 판 사유가 지금 판을 설명하던 구간

실측: 재생성으로 3판이 활성인 뷰의 검수 큐 격리 사유 칸이 2판 시절 `schema_reject`를 계속 지목했다.
사유 행의 키가 뷰 4튜플(+종류)뿐이라 **판을 모르는** 것이 원인이다 — 적재 계약은 「그 뷰의 사유
전량 교체」지만, 새 판을 쓰고 사유 적재까지 오지 못한 경로가 하나만 있어도 옛 사유가 남고, 남은
뒤엔 낡았다는 사실 자체가 데이터에 없어 표면이 거를 수 없다.

사유 행에 **그 사유가 설명하는 판**을 적고(적재가 활성 포인터에서 읽는다) 노출은 그 값이 활성 판과
같을 때만이다. 적재가 빠진 판은 사유 칸이 NULL로 뜨고 그것이 사실이다 — 「이 판에 대해 기록된
사유가 없다」. 판 축 이전에 쓰인 행은 판이 하나뿐인 뷰만 백필하고 나머지는 귀속 불명(NULL)으로
남긴다: 최신 판으로 일괄 백필하면 이 라운드가 고치려던 거짓말이 데이터에 박제된다.

| 단정 | 결정적(DDL 정적) | 라이브(`-m pg`) |
|---|---|---|
| 검수 큐의 사유 3종 조인과 정본 큐가 판 술어를 건다(하나만 빠져도 그 칸이 계속 낡는다) | `test_review_reason_freshness.py::test_every_reason_join_in_the_review_queue_carries_the_version_predicate`·`::test_the_canon_queue_joins_the_reason_to_the_version_it_describes` | `::test_sql_a_reason_left_by_an_earlier_version_stops_explaining_the_active_one` |
| 판 축 이전 행은 귀속 불명으로 남는다(NOT NULL 금지) · 판이 여럿인 뷰는 백필하지 않는다 | `::test_the_version_column_stays_nullable_for_rows_that_predate_the_axis`·`::test_the_backfill_refuses_to_guess_when_a_view_has_several_versions` | `::test_sql_a_reason_without_any_view_row_is_stamped_unattributed` |
| 표면은 전문 교체다(어드민 GRANT 보존 — DROP 금지) | `::test_the_surfaces_are_replaced_in_place_so_the_admin_grants_survive` | — |
| 적재가 방금 쓴 판을 찍는다(뷰 쓰기 → 사유 적재 순서를 활성 포인터가 받는다) | — | `::test_sql_the_sink_stamps_the_version_it_just_wrote` |

## 관측이 조용해지던 자리 — 미등재 반출 · 미배선 sink · 잡 밖 trace

본문 반출은 fail-closed다(등재된 콜 계열만 프롬프트·응답이 나간다). 그 규율의 값은 등재가 실제
콜과 붙어 있을 때만 나온다 — 곡 해설 번역 콜은 표에 없어 트레이스 본문이 침묵했고, 번역이 이상해도
무엇을 보내 무엇을 받았는지가 화면에 없었다. 입력이 어드민 등록 해설과 곡 메타뿐이라 자막·원작
원문이 닿지 않는 계열이라, 계열 전체(`process:`)가 아니라 그 콜 하나를 등재한다.

같은 종류의 침묵이 배선 쪽에도 있었다: 관측 층은 예외를 삼키는 것이 계약이라 sink가 아예 안 붙어도
런타임에는 아무 신호가 없다(시도 실패 관측은 그냥 반환한다). 프로덕션 조립이 그 자리를 조립 시점에
확인한다 — 런타임에는 「관측이 없는 것」과 「관측할 것이 없는 것」이 구분되지 않는다.

run-level 트레이스도 같은 부류였다. 잡 유래 id를 쓰는 배선은 이미 있는데(라이프사이클이 세팅한 런
채널) export가 그것을 **첫 관측 때** 당겨오는 구조라, 채널이 비어 있으면 말없이 자체 발급 id로
트레이스가 섰다 — 그 트레이스는 잡 행과 이어지지 않아 어드민 딥링크가 닿지 않는다. 프로덕션 조립이
잡 유래 id로 못 박고, 잡 밖 조립의 폴백은 정당한 경로로 남기되 그 사실을 표시한다.

| 단정 | 결정적 |
|---|---|
| 곡 해설 번역 콜은 본문을 내보내고, 같은 단계의 미등재 콜은 여전히 막힌다 | `test_llm_observation.py::test_body_export_policy_is_an_explicit_table[song-description-translate]`·`[process-unregistered]` |
| 관측 sink 미배선 조립은 거부된다(새 조립 경로가 인자를 빠뜨려도 침묵으로 남지 않는다) | `test_production_provider.py::test_an_unwired_observation_sink_is_rejected_at_assembly` |
| 콜 축·시도 축이 같은 sink를 쥔다(한 런의 관측이 두 군데로 흩어지지 않게) | `::test_the_wired_assembly_carries_the_same_sink_on_every_llm_boundary` |
| 프로덕션 조립이 잡 유래 run trace를 못 박는다(관측 스토어 ↔ 잡 행 딥링크 전제) | `test_production_provider.py::test_the_export_binds_the_job_derived_run_trace`·`test_langfuse_export.py::test_trace_id_prefers_the_run_trace_channel` |
| 잡 밖 조립의 자체 발급은 정당하되 표시된다(조립 결과·트레이스 메타·진단 플래그) | `test_production_provider.py::test_an_assembly_outside_a_job_says_the_trace_is_not_job_derived`·`test_langfuse_export.py::test_a_trace_born_outside_any_run_says_it_is_not_job_derived` |
| 바인드된 트레이스는 채널이 바뀌어도 안 갈린다(한 런이 둘로 쪼개지지 않게) | `test_langfuse_export.py::test_an_explicitly_bound_trace_is_never_replaced_by_the_channel` |

## 게시 본문에 모델의 말이 섞이던 자리 — 산문 채널의 구조 분리

산문 채널(자유 서식 단발)에서는 모델이 낸 문자열 전부가 곧 게시 본문이다. 그래서 본문 앞뒤에
무엇이 붙든 그것이 사용자 화면에 실렸다 — 실검수에서 두 번: 시즌 요약 선두의 편집 라벨과, 회차
요약 안에 통째로 실린 제목 번역 숙고 과정(후보 나열 → 택1 선언 → 자평). 특정 문구를 금지하는
방식으로는 막히지 않는다: 라벨·머리말·숙고는 형태가 무한하고, 새 표현마다 프롬프트에 한 줄씩
붙이는 것은 사고를 뒤쫓는 일이다.

차단은 형태가 아니라 **자리**를 다룬다. 게시되는 문자열을 내는 콜 전수를 `{reasoning, text}`
구조화 채널로 옮기고(reasoning이 먼저 — 본문을 먼저 쓰게 하면 숙고가 본문 뒤에 붙는다) 소비자는
게시 필드만 읽는다. 모델의 말에 담길 곳이 생기고, 그 자리에 담긴 것은 무엇이든 게시 경로에
닿지 않는다. 파싱 실패를 원문으로 되돌리는 폴백은 두지 않는다 — 그 폴백이 곧 산문 채널의 복원이다.

배선에서도 슬롯을 없앤다(`PipelineClients`에 산문 단발 없음): 남겨 두면 그것이 다음 콜의 자리가
되고, 배선 한 줄로 차단이 풀린다. 픽스처도 같다 — `RoutingLlm`·`FixtureLlm`에 산문 메서드가 없어
어느 소비처가 되돌아가도 스위트가 초록으로 지나가지 않는다.

| 단정 | 결정적 |
|---|---|
| 채널 계약 — 두 필드 필수·reasoning 우선·닫힌 집합, 프로바이더 방언 통과 후에도 순서 강제 생존 | `test_prose_channel.py::test_the_schema_requires_both_fields_so_reasoning_cannot_be_omitted`·`::test_reasoning_is_ordered_before_the_published_text`·`::test_the_ordering_survives_the_provider_dialect_narrowing` |
| 소비는 `text`만 — 숙고·잉여 키는 폐기, 빈 본문은 미확보 | `::test_only_the_published_text_survives_the_parse`·`::test_extra_keys_are_ignored_rather_than_appended_to_the_body`·`::test_a_blank_text_is_unavailable_not_an_empty_string` |
| 계약 밖 응답은 원문 폴백이 아니라 미확보다(산문 채널 복원 차단) | `::test_a_response_outside_the_contract_is_unavailable_not_a_fallback[prose]` 외 5행 |
| 영문 프롬프트용 같은 규율(번역기 지시에 한국어를 섞지 않는다) | `::test_the_english_rule_says_the_same_thing_for_prompts_written_in_english`·`test_localize.py::test_localize_prompt_carries_the_prose_hygiene_rule_in_english` |
| 게시 문자열을 내는 콜 **전수**가 이 스키마를 싣고 `text`만 돌려받는다(번역·요약·음차·곡 해설) | `test_structured_channel.py::test_every_prose_channel_forces_the_prose_text_schema` |
| 뷰 프로즈 번역 — 스키마 강제·reasoning 폐기·계약 밖 응답은 draft 유지(원문 보존) | `test_localize.py::test_localize_forces_the_prose_hygiene_schema_on_every_call`·`::test_localize_publishes_the_text_field_and_drops_the_reasoning`·`::test_a_translation_outside_the_channel_contract_leaves_the_view_in_draft` |
| 번역 응답이 빈 본문·형태 위반이면 사유(산문 채널 계약 위반)를 남기고 기존 시도 목록의 다음 시도(기본 모델)로 한 번 더 옮긴다(콜은 많아야 한 번 는다 — 문자열 하나의 빈 응답이 뷰 전체를 비우던 자리) · 전부 어긋나면 종전처럼 실패이고 사유가 남는다 | `test_localize.py::test_localize_empty_first_reply_retries_once_and_returns_the_second_translation`·`::test_localize_empty_replies_on_every_attempt_fail_with_a_prose_channel_reason` |
| 빈 본문·형태 위반 뒤의 재시도에만 원문 안내(영문)를 원문 줄 바로 앞에 싣는다 — 같은 프롬프트 재전송이 같은 오독(사카모토 관계도 소제목 「Current target」을 라벨로 읽고 비움)을 되풀이하던 자리 · 첫 시도 문면은 종전과 바이트까지 같고, 섞임 재시도는 같은 프롬프트 그대로 · 경계 표시로 감싸지 않는다 · 안내를 실은 재시도도 비면 종전처럼 실패(원문 유지·사유·캐시 미기록) · 지적·지침은 재시도에도 그대로 · 번역 출처(system 해시)·번역 세대 불변(user 고정 문구 장부에 비용 전용 한 줄) | `test_localize.py::test_localize_empty_reply_retry_states_the_source_is_the_text_and_succeeds`·`::test_localize_foreign_script_retry_prompt_carries_no_empty_retry_note`·`::test_localize_empty_replies_on_every_attempt_fail_after_the_noted_retry`·`::test_empty_retry_note_is_english_and_leaves_the_text_marker_to_the_source_line`·`test_recipe_ledger.py::test_a_prompt_change_must_declare_its_regeneration_intent` |
| 번역 경계 결손은 **생성 시점**에 터진다(전 문자열 번역 실패로 위장되지 않게) | `::test_localize_on_a_prose_only_client_fails_at_assembly_not_at_the_call` |
| 요약 본문 3종 — 채널 강제·게시 본문만 반환·계약 밖 응답은 예외(빈 요약 영속 금지) | `tests/pipeline/process/test_llm_bindings.py::test_every_summary_body_call_rides_the_prose_hygiene_schema`·`::test_summary_bodies_carry_only_the_published_text`·`::test_a_summary_response_outside_the_channel_contract_is_not_published` |
| 음차도 같은 채널(1값 응답 — 오염 반경이 그 표기를 쓰는 모든 뷰다) | `::test_transliteration_rides_the_prose_hygiene_channel`·`::test_a_transliteration_that_ignores_the_channel_yields_no_display_form` |
| 이미 구조화된 게시 필드에도 숙고 자리를 준다(용어 표기·압축 카드) | `::test_term_translation_discards_the_reasoning_field`·`::test_compact_card_reasoning_never_becomes_a_card` |
| 두 바인딩이 산문 클라이언트를 **들고 있지도 않다**(다음 폴백 자리 제거) | `tests/pipeline/process/test_llm_bindings.py::test_the_glossary_binding_holds_no_prose_channel_at_all`·`::test_the_summary_binding_holds_no_prose_channel_at_all` |
| 금지 열거 문면은 걷어냈다(자리를 주는 규율로 교체) | `::test_the_song_translation_prompt_dropped_its_forbidden_phrase_list` |
| user 템플릿 끝의 산출 표지 제거(실측 유출 1건이 그 표지가 본문 선두에 복사된 형태였다) | `::test_summary_user_templates_no_longer_end_with_an_output_label[roll]` 외 2행 |

## 본편 뒤에 붙은 문단이 회차 산출로 들어오던 자리 — 생성 규율 3종

원천 문서는 본편 서술 뒤에 예고·쿠키 문단을 이어 붙이고, 그 문단에는 회차 경계 표시가 없다.
실측에서 1화 요약이 위키 엔딩의 예고 문단을 본편처럼 실었고 3화 말미가 차회 사건으로 이어졌다.
회차 가이드는 그 회차까지 본 사람에게 보이는 화면이라 이것은 곧 전방 누출이다. 규율은 **가장
상류**인 추출 콜(블록 정의는 추출·압축이 같은 문면으로 받는다)에 실리고, delta 하나가 예고를
실어 왔을 때 그것을 시즌 줄기로 승격시키는 자리인 요약 계열이 같은 상수를 가져다 쓴다.

나머지 둘은 표 형태 산출의 문면이다. 능력 이름을 종류·계통 설명으로 눌러 쓰면 그 항목을 가리키는
유일한 말이 사라지고, 주체 열을 가진 행의 설명이 그 주체를 다시 부르면 좁은 화면에서 중복이 실제
내용을 밀어낸다. 셋 다 **작품 불문 일반 문면**이다 — 특정 작품의 능력 계통 이름을 예시로 박으면
그 지식이 프롬프트가 된다.

| 단정 | 결정적 |
|---|---|
| 회차 범위·행 주체 규율이 블록 10종 전 정의에 같은 문면으로 실린다(블록별로 달면 안 붙인 블록이 통로다) | `test_block_catalog.py::test_rendered_definition_carries_the_catalog_wide_generation_rules[episode-summary]` 외 9행 |
| 규율 개정이 카탈로그 버전을 끌고 간다(압축 카드 재사용 캐시 미스 → 재물질화) | `::test_catalog_version_is_derived_from_the_definition_text` |
| 요약 계열이 같은 상수를 가져다 쓴다(복사하면 두 벌이 갈린다) | `tests/pipeline/process/test_llm_bindings.py::test_summary_prompts_carry_the_episode_scope_rule[roll]` 외 2행 |
## 글로서리 위생 — 무명 지칭 서술구 음차 차단 · 등재 철회 계약 (독립 블록)

실검수 실측: 원작 문서가 **이름이 밝혀지지 않은 인물**을 부르는 서술구(「a girl」)가 인물 엔티티로
민팅돼 음차 「어 걸」이 등재됐고, 그 표기가 강제 주입·gate② 교체를 타고 관계도·요약 본문까지
실렸다(선행 사례 「female burglar → 피메일 버글러」와 같은 뿌리). 인물 축은 실인물명 보호를 근거로
기능어·일반어 필터를 통째로 면제받고 있어서, 서술구가 인물로 민팅되는 순간 어떤 거름망도 지나지
않고 음차까지 직행한다.

차단은 **고유명 대문자 실증의 부재** 하나로 한다(문구 열거 없음 — 특정 표현을 적으면 다음 작품의
다음 서술구가 그대로 통과한다): 선행 한정사를 뺀 나머지 토큰이 전부 소문자면 서술구다.

처음에는 여기에 「라틴 토큰 둘 이상」을 함께 요구해 단일 토큰을 통째로 면제했다 — 「Buggy」·「Near」
처럼 일반어와 겹치는 실인물명을 잃지 않으려는 방향이었다. 그 면제가 정확히 같은 오염의 한 토막짜리
형태(「girl」→「걸」)를 통과시켜, 그 표기가 강제 주입·gate② 교체를 타고 관계도 노드와 요약 본문에
실렸다(실측 — 같은 뷰에서 번역기가 낸 「소녀」와 등재 표기 「걸」이 함께 나왔다).

면제를 걷어도 그 실인물명들은 대문자라 살아남는다. 원작 위키 산문 실측이 근거다: 6개 작품·61만
자에서 단일 토큰 인물명이 대문자로 2,665회 나오는 동안 소문자 출현은 14회뿐이었고, 그 14회는 전부
「power(힘)」·「panda(동물)」처럼 같은 철자의 **일반명사 뜻**으로 쓰인 자리였다.

표면이 **한정사뿐**인 경우(「The」·「An」·「His」)도 뺀다 — 벗기고 나면 지킬 이름이 0이라 인물이
기능어 필터를 면제받는 근거(단일 토큰 실인물명 보호)가 성립하지 않는다. 한 글자는 비운다: 「A」는
나루토 3·4대 라이카게 이름으로 원작 위키 인물 카테고리에 실재하고, 관사와 철자가 겹치는 대가로
이름을 잃는 쪽이 훨씬 비싸다. 기능어만으로 이뤄진 실제 고유명(「All Might」)은 다토큰이라 그대로 산다.

문장 첫 자리 대문자는 두 갈래로 갈린다. 관사 없는 단수 보통명사(「Girl runs away」)는 비문이라 산문에
오지 않고(실측: 4개 작품 회차 산문에서 0회, 같은 명사의 문장 중간 소문자는 148회), 실제로는
「The girl」로 쓰여 한정사 규칙이 잡는다. 반면 **대명사는 그 자리를 정상적으로 차지하므로** 대문자
규칙만으로 걸리지 않는다 — 한정사와 같은 근거의 닫힌 어휘류로 따로 닫는다.

이미 박힌 행은 재실행이 걷어내지 않는다(생성이 멈출 뿐 회수 경로가 인물 축에는 없고, 완결도는 행
존재를 세므로 미완결도 되지 않는다). 그 자리를 메우는 것이 **등재 철회**다 — 표기 교정은 「이 표기를
저 표기로」만 말할 수 있어 등재 자체가 잘못된 행 앞에서는 고쳐 쓸 표기가 애초에 없다.

| 단정 | 결정적 | 라이브(`-m pg`) |
|---|---|---|
| 무명 지칭 서술구는 음차 대상이 아니다(한정사형·소유격형·소문자구·**한 토막짜리 일반어**·대명사) | `tests/pipeline/process/test_glossary.py::test_is_descriptive_reference_flags_surfaces_without_any_proper_noun_evidence`(13 parametrize) | — |
| 한 토막짜리 일반어가 인물로 등재되지 않는다 · 대문자면 일반어와 겹쳐도 이름이다 | `::test_a_bare_common_noun_never_becomes_a_person_entry`·`::test_a_capitalized_common_noun_name_still_becomes_a_person_entry` | — |
| 한정사뿐인 표면은 인물이 아니다(지킬 이름이 0) · 한 글자는 비운다(「A」= 실인물명) | `::test_a_surface_that_is_only_a_determiner_is_not_a_person_entry` | — |
| 과차단 금지 — 대문자 토막 하나면 이름이고, 단일 토큰·비라틴 표면은 판정하지 않는다 | `::test_is_descriptive_reference_spares_anything_with_capitalized_evidence`·`::test_build_person_entries_keeps_a_lowercase_looking_proper_name` | — |
| 행을 만들지 않고 LLM도 부르지 않는다(강제 주입 맵에서 소멸) | `::test_build_person_entries_never_transliterates_an_unnamed_descriptive_reference` | — |
| 생성·완결도가 같은 술어로 함께 뺀다(영구 미완결 0) | `::test_glossary_required_matches_entry_generation_exactly` | — |
| 철회는 표시다 — 행이 남고 스탬프가 붙는다(지우면 완결도가 그 엔티티를 다시 요구한다) | `tests/contract/test_glossary_withdrawal.py::test_withdrawal_stamps_the_row_instead_of_dropping_it`·`::test_a_withdrawn_entry_still_counts_as_covered_for_completeness` | `::test_sql_withdrawal_stamps_the_row_instead_of_deleting_it`·`::test_sql_the_withdrawal_stamp_pair_is_enforced_by_the_table` |
| 어드민 읽기 모수는 등재 전체 그대로(철회분도 실린다 — 재등재 판단 재료) | `::test_the_read_surface_keeps_withdrawn_rows_in_its_population` | — |
| 재철회는 최초 스탬프 유지·멱등 · 미등재 대상·행위자 결손·빈 키는 명시 거부 | `::test_withdrawing_twice_is_a_success_that_keeps_the_first_stamp`·`::test_withdrawing_an_entry_that_does_not_exist_is_refused`·`::test_withdraw_glossary_entry_requires_an_actor_for_audit`·`::test_withdraw_glossary_entry_rejects_an_empty_target_key` | `::test_sql_withdrawal_is_idempotent_and_keeps_the_first_stamp`·`::test_sql_withdrawal_rejects_the_same_violations_as_python` |
| 소비 4채널이 철회 행을 뺀다(뷰 입력·gate② 교체·resolve 표시명·자막 표면 연결) | `tests/test_store_bridge.py::test_a_withdrawn_entry_leaves_the_view_input_channel_in_both_languages`·`::test_a_withdrawn_surface_is_no_longer_replaced_by_gate_two`·`::test_the_resolved_display_name_treats_a_withdrawn_entry_as_unsecured`·`::test_glossary_surface_links_skip_a_withdrawn_entry` | `tests/contract/test_glossary_withdrawal.py::test_sql_the_pipeline_reads_the_stamp_and_stops_consuming_the_row` |
| 철회한 표면은 일반 번역 경로로 흐른다(강제 주입 줄이 사라지고 번역기 표현이 남는다) | `::test_a_withdrawn_surface_flows_through_the_ordinary_translation_path` | `tests/contract/test_glossary_withdrawal.py::test_sql_the_pipeline_reads_the_stamp_and_stops_consuming_the_row` |
| 기계 재산출은 철회를 풀지 못한다(산출 upsert가 스탬프를 안 만진다) | `tests/contract/test_glossary_withdrawal.py::test_regeneration_does_not_resurrect_a_withdrawn_entry`·`tests/test_store_bridge.py::test_regeneration_never_clears_the_withdrawal_stamp` | `::test_sql_regeneration_upsert_never_clears_the_withdrawal` |
| 해제는 사람의 새 판정 하나뿐 — 표기 수기 교정(= 재등재)이 스탬프를 지운다 | `tests/contract/test_glossary_withdrawal.py::test_a_manual_correction_is_the_release_path`·`tests/pipeline/process/test_glossary.py::test_apply_manual_correction_releases_the_withdrawal`·`::test_localize_injection_map_excludes_a_withdrawn_entry` | `::test_sql_a_manual_correction_releases_the_withdrawal` |
| 계약 표면 쌍둥이·GRANT — 두 어댑터가 같은 표면을 갖고 admin 롤이 raw 없이 실행한다 | `tests/contract/test_store_surface_parity.py` 전량·`tests/contract/test_contract_views.py::test_view_row_column_sets_match_spec_section3` | `tests/contract/test_glossary_withdrawal.py::test_admin_role_executes_the_withdrawal_without_raw_grant` |
| 카드 지목 — 뷰 위치와 사실 위치가 갈린다(병합이 배열을 이어 붙인다) | `tests/test_card_target.py::test_view_path_and_fact_path_diverge_after_merging_several_facts` | — |
| 출처 표시는 게시본으로 새지 않는다(수거와 제거가 한 호출) | `::test_harvest_removes_every_source_mark_from_the_core` | — |
| 중첩 항목까지 지목된다(관계선은 인물 항목 안에 있다) | `::test_marks_reach_nested_items_so_relations_can_be_targeted` | — |
| 고칠 수 있는 필드 = 사실이 가진 키 ∩ 추출 어휘 − 참조 필드 | `::test_editable_fields_exclude_code_owned_and_entity_reference_fields`·`::test_editable_fields_omit_names_that_the_fact_does_not_actually_carry`·`::test_editable_fields_are_empty_for_a_path_outside_the_block_vocabulary` | — |
| 저장 왕복·정렬·형태 위반 폐기 | `::test_stored_targets_survive_a_round_trip_through_the_storage_shape`·`::test_stored_targets_sort_numeric_path_segments_as_numbers`·`::test_stored_targets_drop_rows_that_lost_their_fold_key` | — |
| resolve가 뺀 노드·관계선·능력표 행 뒤의 카드는 게시본 좌표로 옮기고, 빠진 항목의 카드는 버린다(가장 긴 접두 · 레인 접두) | `::test_remap_targets_follows_moves_and_drops_targets_of_dropped_items`·`::test_remap_targets_only_touches_targets_under_the_lane_prefix`·`::test_card_after_an_unrevealed_node_points_at_the_node_with_the_same_content`·`::test_relation_cards_follow_the_relations_dropped_inside_a_kept_node`·`::test_ability_cards_follow_the_rows_dropped_for_an_unrevealed_user` | — |
| 게시본 노드 수 = 노드 카드 수(카드 i = 노드 i의 사실) · 원천 스냅샷은 resolve 앞 좌표 · 번역 판은 자기 언어 드롭으로 옮긴다 | `::test_published_node_count_matches_the_mapped_character_cards`·`::test_translated_view_maps_cards_through_its_own_language_drops` | — |
| 값 교정이 카드 한 장만 고친다 · 없는 경로는 명시 거부 | `tests/test_view_command_digesters.py::test_delta_correct_with_a_fact_path_corrects_only_the_named_card`·`::test_delta_correct_rejects_a_fact_path_absent_from_the_fact` | — |
| 카드 삭제는 키 전량이다 — 경계 이하 전 체인에서 빠지고 원본은 감사용으로 남는다 | `tests/test_view_command_digesters.py::test_delta_correct_remove_drops_the_key_from_every_chain_upto_the_boundary` | — |
| 삭제 재전달은 no-op·없던 키는 오기 거부(있다가 없어진 키와 가른다) | `::test_delta_correct_remove_is_a_noop_on_redelivery`·`::test_delta_correct_remove_rejects_a_key_that_never_existed` | — |
| 삭제 형태 위반은 명시 거부 — remove는 true뿐, 값 교정 전용 키·재개전 접미 키와 섞이지 않는다 | `::test_delta_correct_remove_rejects_a_malformed_removal`(6 parametrize) | — |
| 소스가 뒤집어 준 이름 어순도 원어 병기로 잇는다(공개된 이름의 전 회차 마스킹 차단) | `tests/test_name_native_linking.py::test_a_source_that_swaps_the_name_order_still_links`·`::test_the_reading_link_reaches_the_roster_entry` | — |
| 3토큰 이상은 순열하지 않는다 · 동명이인은 승자를 발명하지 않는다 | `::test_three_token_names_are_not_permuted`·`::test_two_people_sharing_a_swapped_key_are_dropped_not_guessed` | — |
| 심판이 대상 언어를 안다 · 루브릭 해시는 언어로 갈리지 않는다 | `tests/test_harness_scoring.py::test_the_judge_is_told_which_language_the_view_serves`·`::test_the_rubric_hash_does_not_split_per_language` | — |
| 심판 입력이 카드 경계를 살린다(없는 문제 지적 차단) | `tests/test_harness_signal.py::test_the_judge_sees_card_boundaries_not_one_run_on_sentence` | — |
| 재번역이 심판 지적을 싣는다 · 번역 축 지적만 · 지침 없으면 사유 | `tests/test_harness_wiring.py::test_the_retranslation_carries_the_judges_repair_note`·`::test_a_translation_finding_without_a_hint_falls_back_to_its_reason`·`::test_the_localize_prompt_shows_the_note_before_the_text` | — |
| 수리 캐시가 라운드를 넘어간다(공유 캐시 무침범) | `::test_the_repair_cache_carries_across_rounds` | — |
| 심판이 번역된 말로 인용해도 그 문자열 하나로 좁혀진다 · 원어 뷰는 캐시 없이도 맞는다 · 정확 일치가 포함보다 앞선다 | `::test_a_judge_quote_in_the_translated_language_narrows_to_that_one_source`·`::test_a_quote_in_the_source_language_still_matches_without_any_cache`·`::test_an_exact_quote_beats_a_longer_string_that_merely_contains_it` | — |
| 지적 좌표가 원문 말로 옮겨져 번역기에 닿는다 · 못 옮긴 인용은 그대로 둔다 | `::test_a_repair_note_quoting_the_translation_is_carried_in_source_terms`·`::test_a_note_whose_quote_cannot_be_traced_keeps_the_quote_as_written` | — |
| 번역된 인용이 섹션이 아니라 지적된 문자열만 재번역시킨다(같은 프롬프트 재발송 0) | `::test_a_translated_quote_retranslates_only_the_flagged_string_not_the_section` | — |
| 심판이 고른 자리가 판정 레코드까지 살아 남는다 | `::test_the_persisted_finding_carries_the_section_the_judge_chose` | — |
| 섹션 어휘를 연 층은 자리를 반드시 고르게 한다 · 안 연 층은 요구하지 않는다 | `tests/test_structured_channel.py::test_a_schema_that_opens_sections_makes_the_judge_choose_one`·`::test_a_schema_without_a_section_vocabulary_does_not_demand_one` | — |
| 도구 없는 지적은 정체와 갈라 적는다 | `tests/test_view_review_reason.py::test_a_finding_no_tool_can_fix_is_recorded_separately_from_a_stall` | — |

## 용어 등재가 과거 경계 뷰를 통째로 흔들던 구간 — 좁히기 근거를 산출로 옮김

증분 실측(원피스 1~4화)이 크기를 재 줬다: 과거 경계 뷰 **12장이 재생성됐고 전부 한 성분**에서
왔다(표기 치환 규칙). 그런데 그 12장 어디에도 교체 대상 영어 표면이 없었다 — **치환은 한 번도
발화하지 않았다.** 재생성된 뷰가 달라진 것도 치환이 아니라 재번역의 비결정성 때문이었고, 글로서리
26행 × 게시 KO 뷰 40장 전수 대조에서도 잔재는 0건이다.

원인은 근거의 층이 어긋난 것이다. gate②의 교체는 **번역 산출에 남은 영어 표면**에 걸리는데, 규칙을
해시에 넣는 판정은 **영어 원문(core)**에 그 표면이 있는지로 했다. 번역기가 이미 옮겨 교체할 것이 없는
규칙까지 들어오고, 그런 규칙이 하나 늘 때마다 산출이 한 글자도 안 변할 뷰가 통째로 재물질화된다.
번역기가 실패했을 때만 의미가 있는 안전망을 상시 발화 가정으로 달고 있던 셈이다.

근거를 **게시본**으로 옮기되 0137과 같은 이유로 **누적**한다. 여기에 더해 한 가지가 더 필요했다:
판별은 조립보다 나중에 돌아 **이미 새로 쓰인 게시본**을 본다. 그래서 판별이 다시 재면 조립이 못 본
표면이 섞여 안 변한 뷰가 전부 스테일로 잡힌다(그 구현으로 실제 회귀가 났다). 그래서 **자라는 곳은
조립 하나**이고, 행에 적는 값은 그 판의 해시가 쓴 값 그대로이며, 판별은 그 행을 읽기만 한다.

대가는 「이번 판에 생긴 잔재가 그것만으로 재물질화를 부르지는 않는다」이다. 그 잔재는 이 뷰가 다음에
조립될 때 관측돼 그때부터 해시에 실리고, gate②의 교체 자체는 조립이 규칙 전량을 적용하므로 그
라운드에 이미 일어난다. 반드시 전파돼야 하는 표기 교정은 폐용 표기 행이 엔티티 축으로 따로 진다.

| 단정 | 결정적 |
|---|---|
| 번역기가 이미 옮긴 용어는 규칙에 안 들어간다(원문에 있어도) | `test_materialize_prefix_components.py::test_a_term_the_translator_already_rendered_never_enters_the_rules` |
| 잔재가 관측된 표면은 들어간다 · 별칭은 게시본에 없으면 여전히 빠진다 | `::test_a_term_left_in_english_by_the_translator_does_enter_the_rules`·`::test_an_alias_row_whose_surface_is_absent_from_this_view_stays_out_of_the_rules` |
| 판별은 다시 재지 않고 행을 읽는다(다시 재면 안 변한 뷰가 스테일이 된다) | `::test_the_discrimination_pass_reads_the_row_instead_of_measuring_again` |
| 누적기는 게시본만 보고, 한 번 관측한 표면을 되돌려주지 않는다 | `::test_the_accumulator_sees_residue_and_never_gives_it_back`·`::test_the_accumulator_ignores_the_source_text_entirely` |
| 행의 값 = 그 판의 해시가 쓴 값(첫 판은 비어 있는 것이 정확하다) | `::test_the_row_records_exactly_what_the_hash_was_computed_from`·`::test_assembly_writes_the_accumulated_grounding_onto_the_view_row` |
| 확정 표기 교정은 여전히 규칙 값을 바꿔 전파된다(누적이 막지 않는다) | `::test_accumulated_grounding_still_moves_the_component_when_the_term_is_corrected`·`::test_accumulated_grounding_still_lets_a_withdrawn_entry_drop_its_rule` |
| 새 열이 왕복한다(적재·조회) | `tests/contract/test_pg_pipeline_stores.py::test_materialized_view_round_trips_every_column` |

## 강화·소멸의 이어받을 항목 지목 · 후보 축 개정 · 주제 키 계량

주제 키는 모델이 쓴 제목을 정규화해 만든다. 그래서 강화·소멸이 앞선 항목을 이어받으려면 **같은
제목을 글자 그대로 다시 쓰는 것**이 유일한 수단이었고, 표현이 흔들리는 순간 새 키가 생겨 접기가
영영 갈렸다(접기는 키 단위라 사후 복구 경로가 없다). 실측에서 강화 14건 중 6건이 기존 키에
붙지 못했고, 주제 키 블록만 보면 6건 중 5건이다 — 엔티티 키 블록은 8건 중 1건이라 이름이
고유명사인 쪽은 우연히 버티고 있었을 뿐이다.

고친 것은 **되돌아오는 길**이다. 응답 스키마에 「무엇을 이어받는가」 자리를 열고 값을 그 호출에
실어 준 후보 라벨의 닫힌 열거로 잠갔다. 지목이 있으면 제목이 아니라 지목이 키를 정하므로 제목
표현과 키 정체성이 분리된다. 후보에 없으면 강화·소멸 자체가 표현 불가라(후보가 비면 `kind`
열거에서 빠진다) 고아 강화가 **스키마 차원에서** 생길 수 없다 — 지목 못 한 것은 신규로 떨어지고,
그건 오늘과 같은 결과라 회귀가 아니다.

후보를 뽑는 축도 바꿨다. 종전에는 작품 축 전량을 등장 회차 수로 잘라 상한 200을 씌웠는데, 그
축은 회차가 쌓일수록 옛 주제를 상한 밖으로 밀어낸다(장편에서 구조적으로 발생한다). 지금은
① 직전 k화 산출 전부 ② 이번 회차 줄거리가 표면을 쓴 기존 주제 두 몫이라, 목록 크기가 작품
길이가 아니라 「이 회차가 실제로 건드리는 것」에 비례한다.

②가 못 잡는 것(표현이 완전히 달라 표면으로도 안 걸리는 대상)이 얼마나 되는지는 **모델에게 묻지
않는다**. 「강화하고 싶은데 후보에 없었다」는 자기가 못 본 것에 대한 추측이라 신규까지 그 통에
들어온다. 대신 산출이 나온 뒤 코드가 잰다 — 새로 생긴 주제 키가 기존 키와 지나치게 가까우면
후보를 놓친 것이다. 실측이 이 축의 판별력을 보였다: 갈라진 3건 전부에서 정답 기존 키가 유사도
1등이었다(0.735·0.797·0.858). 계측은 임베딩이 필요해 가공 단계에 둔다(추출 시점에는 같은 잡의
앞선 회차 임베딩이 아직 없다).

| 단정 | 결정적 |
|---|---|
| 지목 자리는 후보 라벨의 닫힌 열거다(자유 문자열이면 해소 불가한 지목이 생긴다) | `test_extract_continuation.py::test_topic_block_schema_closes_the_pointer_to_the_supplied_candidates`·`::test_candidate_labels_are_deduplicated_in_declaration_order` |
| 후보가 없으면 강화·소멸이 어휘에서 빠진다(가리킬 대상이 없다) | `::test_a_topic_block_without_candidates_cannot_even_express_a_continuation` |
| 강화·소멸은 지목 필수 · 신규는 지목 금지 · 후보 밖 지목 거부 | `::test_a_continuation_without_a_pointer_is_rejected`·`::test_a_new_delta_that_points_at_an_existing_item_is_rejected`·`::test_a_continuation_pointing_outside_the_candidates_is_rejected` |
| 지목 필드 부재 = 지목 없음(결손이 더 엄격한 경로로 떨어져 안전이 안 열린다) | `::test_a_missing_pointer_field_reads_as_no_pointer_and_new_still_parses` |
| **지목이 제목을 이긴다** — 제목이 달라도 기존 키로 접힌다 | `::test_a_pointed_continuation_folds_onto_the_existing_key_despite_a_new_title` |
| 지목 없는 신규는 종전대로 제목에서 키가 나온다 · 지목 불가한 강화는 격리(조용한 재민팅 금지) | `::test_an_unpointed_new_delta_still_mints_from_its_own_title`·`::test_a_continuation_that_cannot_be_pointed_is_isolated_not_silently_reminted` |
| 엔티티 키 블록은 이 채널을 갖지 않는다(대장 경유 재사용이 따로 있다) | `::test_entity_block_schema_has_no_pointer_field`·`::test_an_entity_block_ignores_the_pointer_channel_entirely` |
| 창 밖·미언급이어도 **아직 소멸되지 않은** 주제는 후보로 남는다(소멸의 대상이라서) | `test_extract_node.py::test_an_old_topic_stays_reachable_so_it_can_still_be_dissipated` |
| **출연 대장이 추출이 놓친 인물을 되찾는다** — 대장 본명 축에 맞는 용어 후보는 인물로 등재되고 용어 스윕 모수에서 빠진다(표기 미확보여도 빠진다). 비인물 용어·기등재 표면은 승격하지 않는다 | `tests/pipeline/process/test_glossary.py::test_cast_roster_promotes_a_term_candidate_the_extraction_missed_into_a_person` 외 3건 |
| 한 인물에 표면이 여럿이면 행 표면은 **본명(name_full)에 가장 가까운 것** — 대장 본명 축이 칭호 별칭까지 올리므로 길이·토큰 우주로 고르면 칭호가 이름 자리를 차지한다(10작품 600여 명 중 35명 실측) | `::test_cast_promotion_row_takes_the_surface_closest_to_the_roster_name` |
| 행은 인물당 하나(DB PK)라 나머지 이름 표면은 행 없이 **정본 지도**로만 실린다 — 짧은 이름만 남으면 복합 용어의 정본 강제가 약해진다 | `::test_cast_promotion_maps_every_name_surface_even_though_only_one_row_exists` |
| 인물 퍼지 매칭이 어순 변형을 본다(성-이름↔이름-성) — 로스터에 없는 인물은 여전히 미달 | `::test_match_person_fuzzy_bridges_the_reversed_name_order`·`::test_match_person_reversed_order_does_not_lower_the_bar_for_strangers` |
| 이미 소멸된 주제는 후보에서 빠진다 | `::test_a_dissipated_topic_drops_out_of_the_candidates` |
| **엔티티 키 카드 블록의 이명 중복 방어(능력표)** — 대장이 이름만 실으면 같은 능력의 다른 표현이 회차를 건너 새 카드로 갈린다(실측: 수육↔그릇 소질). 이미 적은 항목 목록이 이름+요지를 실어 판별 재료를 주고, 이름은 민팅 첫 표기·요지는 최신 서술이다 | `test_extract_node.py::test_known_entries_keep_the_minting_name_and_the_latest_gist`·`test_extract_call.py::test_render_known_entries_caps_the_gist_and_keeps_bare_names` |
| 능력 키는 근접 중복 계측 모수에 편입된다(여전히 계측뿐 — 인물·전투는 각자 다른 권위라 제외) | `tests/pipeline/process/test_topic_audit.py::test_ability_entity_keys_join_the_audit_for_the_ability_block` |
| 최근 창 안 주제는 줄거리가 이름을 안 써도 후보다(대명사로 받는 회차) | `::test_known_topics_inside_the_recent_window_return_even_when_unnamed_in_the_plot` |
| 상한 초과는 최근순으로 남긴다(백스톱) | `::test_known_topics_over_the_limit_keep_the_most_recent` |
| 근접 중복 계량은 늦게 생긴 키를 지목하고, 먼 쌍·타 블록·엔티티 키·벡터 결손은 안 센다 | `tests/pipeline/process/test_topic_audit.py::test_a_split_topic_pair_is_counted_with_the_later_key_named_first` 외 5건 |
| 판정 불가(차원 불일치·영벡터)를 '가깝다'로 읽지 않는다 | `::test_cosine_treats_undecidable_pairs_as_far_apart` |

## 회차 좌표 없는 블록은 묶지 않는다

압축 카드 그룹은 **회차 경계**로 나눈다 — 카드의 회차 좌표를 코드가 찍으려면 그룹이 회차 하나로
닫혀야 하기 때문이다. 그런데 계약에 항목별 회차 좌표가 없는 블록(07 세계관)은 그 축이 없어 옛
균등 분할로 떨어져 있었고, 균등 분할은 배열 **위치**로만 자르므로 주제가 무관해도 인접하면 한
카드가 된다. 실측에서 「악마의 열매」와 「위대한 항로」가 그렇게 붙었다(`Devil Fruit and the
Grand Line`). 그 블록은 애초에 찍을 좌표가 없어(`card_axes`가 빈 dict) 묶어서 얻는 것도 없으므로
압축을 아예 걸지 않는다 — 상한까지 잘린 원문 항목이 그대로 실린다.

| 단정 | 결정적 |
|---|---|
| 회차 축이 없는 블록은 그룹이 빈 목록이다(= 압축 미적용) | `test_view_limits.py::test_blocks_without_an_episode_axis_are_not_compacted_at_all` |

### 독립 반증 검증 반영분

지목 채널 변경을 네 관점(계약·민팅·후보 축·부수 효과)으로 반증했고, 확정 지적을 반영했다.

**가장 무거운 것은 소멸이었다.** 「지목 못 한 것은 신규로 떨어지니 회귀가 아니다」는 강화에만
성립한다 — 소멸이 신규로 떨어지면 **철회가 아예 일어나지 않는다**. 후보를 「최근 창 + 이번 회차
언급분」으로만 좁히면 20화에서 해소되는 2화 단서를 종결시킬 문법 자체가 사라진다(카드 제목은
모델이 지은 문장형이라 해소 회차 줄거리에 그 문구가 재등장할 이유가 없다). 그래서 후보에 세 번째
몫을 뒀다 — **아직 소멸되지 않은 주제**. 강화는 「관련 있는 것」을 겨냥하지만 소멸은 「열려 있는
것」 전부를 겨냥한다는 차이를 후보 축이 반영해야 한다. 지속 사건 블록이 진행 중 사건 목록을 따로
싣는 것과 같은 축이고, 덤으로 단·중편에서 재사용 재료가 줄던 것도 함께 풀린다.

| 단정 | 결정적 |
|---|---|
| 재생성 프롬프트가 직전 지목을 되싣는다(빠뜨리면 적법한 다른 후보로 옮겨 지목돼 남의 항목을 덮는다) | `test_extract_repair.py`(직렬화) · 문면은 `pipeline/extract/repair.py` |
| 압축을 탈 수 없는 블록은 압축 정체성을 지문에 싣지 않는다(소비 없는 값은 성분이 아니다) | `test_materialize_compaction.py::test_non_prose_block_is_not_driven_for_compaction` |
| 계측 쌍 스캔에 상한이 있다(쌍 수가 키 수의 제곱이라 계측이 본작업을 넘어선다) | `tests/pipeline/process/test_topic_audit.py::test_the_pair_scan_is_capped_so_the_measurement_never_outgrows_the_work` |
| 노름 선계산이 판정을 바꾸지 않는다 | `::test_normalising_once_does_not_change_the_verdict` |

### 산문 카드는 같은 키면 한 장이다

지목 채널이 제목을 자유롭게 풀면서 fold의 항목 동일성 축이 낡았다. 종전에는 제목이 흔들리면
**다른 키**로 갈려 병합 함수에 함께 오지도 않았고, 그래서 제목 축이 곧 항목 축일 수 있었다. 지금은
같은 키로 접히므로 제목 축을 그대로 두면 분열이 카드 **밖**에서 카드 **안**으로 옮겨올 뿐이다 —
run20 실측에서 고무고무 열매 한 키가 제목 3개로 3행이었다.

그래서 **접기 키가 그 항목의 주제를 이미 정하는 배열**(세계관·단서·타임라인)에서는 동일성에서 표시
이름을 빼고 참조 id만 본다. 능력표 `rows`는 제외다 — 계약이 한 delta에 행 여럿을 허용하고 키는
능력 하나만 고정하므로 「한 키 = 한 행」이 성립하지 않는다(같은 사용자의 다른 능력이 한 행으로
뭉개진다). 추론보드의 열 배열도 같은 이유로 밖이다. 그리고 한 delta가 항목을 여럿 실었으면 그
안에서는 서로 다른 항목이므로 종전 축으로 가른다.

| 단정 | 결정적 |
|---|---|
| 같은 키의 산문 카드는 제목이 달라져도 한 장으로 서술이 이어진다 | `test_fold.py::test_fold_joins_a_prose_card_whose_title_drifted_under_the_same_key` |
| 한 delta가 항목 여럿을 실었으면 뭉개지 않는다 | `::test_fold_keeps_a_multi_item_prose_delta_split` |
| 같은 능력을 두 인물이 쓰면 여전히 두 행이다(참조 id 축 보존) | `::test_fold_does_not_merge_rows_of_the_same_ability_held_by_different_users` |
| 접힌 카드의 이름은 **도입분**이 이긴다(증분 제목이 덮으면 카드 이름이 증분 쪽으로 좁아진다) | `::test_fold_joins_a_prose_card_whose_title_drifted_under_the_same_key` |

### 종료된 전투의 재접힘은 새 전투다 (실검증 사고)

같은-회차 결판으로 [1~1] 종료 게시된 습격전에 2화 delta가 같은 키로 오자 fold가 그 키를 다시 접어
종료가 [1~2]로 번복됐다(원작 정답은 1화 종료). 종료는 이미 독자에게 보여 준 상태라 뒤 회차 내용이
되돌리면 안 되고, 종료가 맞다면 그 뒤의 교전은 새 전투다. fold가 종료점(소멸 delta 또는 결판 선언)
뒤의 **뒤 회차** delta를 `원키#2` 순번 접미 키로 갈라 내고, 첫 등장 회차 산출도 같은 분리를 본다.
접미 키는 fold 산출 전용이라 값 교정 소화기는 저장소 조회 전에 접미를 벗긴다.

| 단정 | 결정적 |
|---|---|
| 결판 선언으로 종료된 전투에 뒤 회차 delta가 와도 종료 회차가 번복되지 않는다 — 새 카드로 갈리고 시작 회차는 재개 회차다 | `test_fold.py::test_fold_splits_a_reopened_battle_into_a_new_card_after_the_conclusion` |
| 소멸 종료 뒤의 뒤 회차 delta도 같은 규칙이다(본문 승계·종료 회차 유지) | `::test_fold_split_also_follows_a_dissipate_closure` |
| 종료점 없는 여러 회차 전투는 한 카드다(진행 중 전투 분리 금지) | `::test_fold_keeps_a_multi_episode_battle_whole_when_no_closure_intervenes` |
| 종료점과 같은 회차의 후속 delta는 가르지 않는다(같은 교전의 마무리) | `::test_fold_split_leaves_same_episode_material_with_the_concluded_battle` |
| 재개가 거듭되면 접미 순번이 결정적으로 커진다 | `::test_fold_numbers_each_reopened_battle_deterministically` |
| 접미 키로 온 값 교정이 원 키의 사실에 앉는다 | `test_view_command_digesters.py::test_delta_correct_digest_strips_the_reopened_key_suffix_before_the_store_lookup` |

## 위키 회차 번호 축 — 시즌별 번호를 통산으로 환산 (실 발주 사고)

진격의 거인 1기 1~25화 발주가 수집에서 차단됐다. 축 36행이 통산 1~35와 57에 흩어졌고 통산 1이
2기 1화, 통산 4가 4기 4화였다 — 요청 구간이 네 시즌 짬뽕이 됐고, 57 하나가 상한을 끌어올려
36~56 스물한 개를 갭으로 만들었다.

원인은 위키마다 번호 축이 다른데 우리가 한 축만 가정한 것이다. 원피스 팬덤은 작품 전체를 1부터
세지만(제목이 곧 "Episode 1") 진격의 거인 팬덤은 시즌마다 1부터 다시 센다. **판정은 페이지 하나가
아니라 작품 전체 분포가 한다** — 인포박스 번호 하나만 보고는 그게 통산인지 시즌 내 번호인지 알 수
없고, 같은 번호가 서로 다른 시즌에 나타나는지를 봐야 갈린다.

축 선택은 두 단계다. ① 제목이 회차를 명명하는 위키(원피스·스파이 패밀리)는 제목 번호가 곧 통산이다
— 인포박스가 시즌별로 다시 세더라도 제목이 정본이다. ② 제목에 번호가 없는 위키(진격의 거인)는
인포박스로 가되, 시즌별로 세면 시즌 오프셋을 더해 통산으로 옮긴다. 한 작품 안에서 두 축을 섞지
않는다 — 실측에서 「That Day (Episode 57)」 한 장이 다른 좌표계로 튀어 갭 스물한 개를 만들었다.

| 단정 | 결정적 |
|---|---|
| 같은 번호가 둘 이상의 시즌에 나오면 시즌별 축이다 · 통산 축은 그 조건이 성립할 수 없다 | `test_episode_numbering.py::test_a_number_appearing_in_two_seasons_marks_a_per_season_wiki`·`::test_cumulative_wiki_is_not_detected_as_per_season` |
| 근거가 없으면 바꾸지 않는다(시즌 하나·시즌 결측·빈 집합) | `::test_detection_needs_evidence_and_defaults_to_cumulative` |
| 시즌 길이는 그 시즌에서 관측된 최대 번호다(외부 원천 없음) | `::test_season_offsets_accumulate_observed_season_lengths` |
| 시즌 내 번호가 오프셋을 더해 통산이 된다 | `::test_per_season_numbers_become_absolute_by_season_offset` |
| 두 번째 이후 시즌이 0화부터 세면 한 칸 더 민다(무직전생 2기 0화 = 통산 24, 1기 마지막 화와 다투지 않음) · 첫 시즌 0화는 밀지 않는다(통산 0 = 특별편 제외, 종전 거동) | `::test_season_offsets_zero_start_later_season_shifts_one_more`·`::test_resolve_absolute_numbers_zero_start_second_season_does_not_collide_with_first_season_end`·`::test_season_offsets_zero_start_first_season_keeps_zero_offset` |
| 제목이 축인 위키에서는 인포박스가 시즌별이어도 제목이 이긴다 | `::test_the_title_axis_wins_even_when_the_infobox_restarts_each_season`·`::test_a_wiki_that_names_pages_by_number_uses_the_title_axis` |
| 시즌별 위키에 박힌 제목 통산은 버린다(좌표계를 섞지 않는다) | `::test_a_title_embedded_absolute_is_discarded_on_a_per_season_wiki` |
| 놓을 자리를 모르면 비운다(추정 배치 금지 — 오배치가 스포일러 경계까지 밀고 간다) | `::test_a_page_without_a_season_gets_no_number_rather_than_a_guessed_slot`·`::test_a_titled_wiki_does_not_borrow_the_infobox_when_axes_would_mix` |
| 두 축이 같은 좌표계면 제목 결손 페이지를 인포박스로 살린다 | `::test_a_titled_wiki_still_borrows_the_infobox_when_both_axes_are_cumulative`·`::test_a_cumulative_wiki_falls_back_to_the_infobox_number_when_the_title_has_none` |
| 시즌 값이 아예 없는 단일 시즌 위키는 인포박스 번호를 그대로 쓴다(봇치 더 락 실측) | `::test_a_single_season_wiki_without_season_values_keeps_the_infobox_numbers` |
| 환산은 입력을 건드리지 않는다 | `::test_resolution_does_not_mutate_the_input_entries` |
| 전송이 두 축을 따로 싣고 발견 지점에서 한 번 확정한다(소비자 넷이 같은 축을 본다) | `test_http_transports.py::test_fandom_discovery_normalizes_pages_for_the_adapter` |

### 제외 목록은 갱신이 아니라 교체다

축이 고쳐져도 종전 제외 목록이 남아 있으면 화면에는 「무번호로 뺐다」가 그대로 뜬다 — 이번 사고에서
축을 고친 뒤에도 제외 사유가 낡은 채 남았다. 제외 목록은 그 시점 축의 스냅샷이므로 작품 단위로
통째 교체한다(의심 큐와 같은 근거). 빈 집합도 교체다 — 다 해소됐다는 게 곧 결과다.

| 단정 | 결정적 |
|---|---|
| 재수집이 그 작품의 제외 목록을 통째로 갈아끼운다(해소분·빈 집합 포함) | `tests/contract/test_pg_pipeline_stores.py::test_axis_exclusions_are_replaced_per_anime_not_appended` |
| 교체는 그 작품에만 닿는다 | `::test_replacing_one_anime_exclusions_leaves_another_anime_alone` |

### 차단 판정은 무엇이 미달인지 남긴다

준비 단계(수집·매핑 검증)는 관측 마커를 올릴 통로가 없어 판정이 유일한 보고 채널인데, 러너가
노드의 판정 상세를 기록에서 버리고 있었다. 이번 사고에서 기록에 남은 건 「차단형 종료 조건 미달」
한 줄뿐이라 원인을 알아내려면 축 테이블을 직접 뒤져야 했다. 노드는 이미 갭 목록·빈 줄거리 비율을
싣고 있었으므로 러너가 그대로 실어 나르기만 하면 된다.

| 단정 | 결정적 |
|---|---|
| 차단 기록에 판정 상세가 남는다 | `test_runner.py::test_a_blocking_verdict_records_why_it_failed_not_just_that_it_failed` |
| 긴 값은 마커 한 줄을 먹지 않는다(잘렸다는 사실은 남긴다) | `::test_a_long_verdict_value_is_truncated_in_the_marker_line` |

## 축 번호 확정이 축을 만드는 경로를 지나야 한다 (운영 2차 실패)

번호 축 판별을 넣고 배포했는데 진격의 거인 발주가 다시 죽었다. 이번에는 collect가 **통과**하고
mapping_validate가 17회차 미해결로 막았다. 원인은 확정을 건 자리였다.

회차 발견 소비 경로는 둘이다. 어댑터의 축 생성은 `request("episodes_category")`·`request("allpages")`로
전송 핸들러를 직접 부르고, 줄거리·필러·회차곡은 `_discover()` 캐시를 쓴다. 확정을 캐시 쪽에만 걸었더니
**축을 만드는 경로가 그 자리를 지나지 않았다** — 게다가 같은 변경이 엔트리의 `raw_number`를 인포박스
폴백 없는 제목 번호로 좁혀 놨으므로, 축은 제목 번호만 받았다. 실측: 110페이지 중 109가 무번호로 빠지고
축이 1행이 됐다.

그 1행짜리 축이 조용히 통과한 이유는 갭 판정이 **이번에 만든 축 안에서만** 재기 때문이다. 1행에는 잴
갭이 없다. 그리고 `put_axis`가 upsert라 종전 좌표 35개가 남아, 하류가 옛 좌표를 읽었다.

| 단정 | 결정적 |
|---|---|
| 축을 만드는 두 요청 kind가 통산 번호를 실어 보낸다(제목 번호만 오지 않는다) | `test_http_transports.py::test_the_axis_path_receives_absolute_numbers_not_just_title_numbers` |
| 캐시와 축 경로가 같은 엔트리를 본다 | `::test_the_cache_and_the_axis_path_agree_on_every_number` |
| 축이 쪼그라들면 세운다(갭 채널은 이 상태를 못 본다) | `test_collect_scope.py::test_a_shrunken_axis_blocks_instead_of_passing_with_stale_ordinals_left_behind` |
| 정상 재수집은 거짓 차단하지 않는다 | `::test_a_healthy_recollection_reports_no_dropped_ordinals` |

### 축이 고쳐지면 auto 매핑도 따라간다

축을 고쳐도 자막이 안 붙는 자리가 하나 더 있었다. `_record_confident_mappings`가 이미 확정된 파일을
건너뛰는데, 그 확정이 옛 축에서 나온 auto 값이면 낡은 좌표를 영구히 붙들고 있는다. 실측: S01E01 파일이
옛 축의 통산 3에 묶여 있어, 축을 고쳐도 통산 1은 계속 자막 없는 회차로 잡을 세웠다.

auto 확정은 축 파생값이라 축을 따라가고, 수기 확정은 사람의 판단이라 그대로 남는다. 파서가 못 읽는
회차의 기존 확정도 큐로 되돌리지 않는다(재차단 방지 — 종전 계약).

| 단정 | 결정적 |
|---|---|
| 축이 고쳐지면 auto 확정이 새 좌표로 옮겨진다 | `test_mapping_validate.py::test_an_auto_mapping_follows_the_axis_when_the_axis_is_corrected` |
| 수기 확정은 축이 움직여도 그대로다 | `::test_a_manual_mapping_survives_an_axis_correction` |

## 번역 실패는 왜 실패했는지를 남긴다 (운영 3차 — 물질화 차단)

진격의 거인 온보딩이 9단계 중 8단계를 통과하고 `materialize`에서 멎었다. 뷰 500개 중 168개가
번역 실패로 격리돼 격리율 33.6%가 임계 20%를 넘었다. 그런데 **무엇 때문에 실패했는지가 어디에도
없었다** — `localize.py`가 `except Exception: return None`으로 사유를 통째로 삼켰고, 로그에도
429·타임아웃 흔적이 없었다. 원인을 시간 분포와 블록 분포로 역추론해야 했다.

실패가 draft 유지로 흡수되는 정상 경로일수록 왜 실패했는지는 남아야 한다. 예외 종류와 메시지
머리말을 `LocalizeResult` → `_LaneResult` → 격리 사유 행(`view_review_reason.detail`)까지 잇는다 —
운영에서 그 168행을 찾은 바로 그 테이블이다. 원문은 담지 않는다(사유 행도 원문 비저장 규율 안이다).

| 단정 | 결정적 |
|---|---|
| 실패 사유(예외 종류·머리말)가 산출에 남는다 | `test_localize.py::test_localize_failure_records_why_not_just_that_it_failed` |
| 같은 사유는 한 번만 센다 · 패스 경계에서 비운다 | `::test_localize_failure_reasons_are_deduped_and_reset_between_passes` |

### 타임라인은 경계 포함 최근 K화만 싣는다

타임라인의 쓰임이 「지금 흐름이 어디까지 왔나」인데 누적 전량을 관련도로 고르니 실리는 회차가
경계마다 갈렸다 — 실측(원피스 run21): 경계 2는 1·2화였는데 경계 3은 1화만, 경계 4는 1·4화만 남고
2·3화가 사라졌다. 창으로 못 박으면 그 요동이 원리적으로 없어진다.

창을 열기만 해서는 부족하다. 고정 포함 창(`relevance_recent_window`)이 2화라, 창을 4화로 열어도
뒤 2화는 유사도 임계를 넘어야 실렸다 — 「최근 4화」라고 해 놓고 화면엔 2화만 뜨는 자리다. 타임라인은
**창 = 싣기로 한 구간**이므로 그 안에서 유사도로 다시 거르지 않는다.

| 단정 | 결정적 |
|---|---|
| 경계 포함 최근 K화만 후보다 | `test_view_limits.py::test_timeline_carries_only_the_recent_episode_window` |
| 창 크기는 설정에서 온다(코드 기본값 없음) | `::test_timeline_window_size_comes_from_config_not_from_code` |
| 창 안 회차는 유사도와 무관하게 다 실린다 | `::test_every_episode_in_the_timeline_window_survives_the_similarity_filter` |
| 창 × 회차당 상한이 항목 예산 안에 든다(창을 넓히면 예산도 같이 움직여야 한다) | `::test_the_timeline_window_fits_inside_the_item_budget` |

### 격리된 판은 산출물이 아니다 (운영 3차 — 재발주가 회복하지 못한 자리)

물질화 격리로 차단된 잡을 같은 파라미터로 재발주했더니 **아무 일도 하지 않고 같은 자리에서 다시
차단**됐다. 16.9분 동안 실제로 만든 뷰는 28개(타임라인)뿐이고 나머지 147개는 어제 상태를 복사만 했다.

`exists()`가 「같은 입력 해시로 산출된 뷰가 있는가」를 묻는데, 번역 실패로 격리된 draft 행도 입력
해시는 같다. 그래서 존재로 판정돼 러너가 스킵했고, 스킵 경로는 옛 격리 플래그를 그대로 승계하므로
(`isolated=completed.isolated`) 격리율 0.294가 재현돼 즉시 임계를 넘었다 — **재시도가 필요한 바로 그
단위가 재시도에서 빠지는** 구조였다.

고치는 자리는 러너가 아니라 물질화다. `isolated`의 뜻이 노드마다 다르다 — process에서 격리는 「그
서브스테이지를 못 쓴다」가 아니라 내부 일부가 격리됐다는 뜻이라, 러너 전역 규칙으로 재시도시키면
입력이 안 바뀐 증분 잡이 매번 임베딩·요약을 다시 지출한다(구조 e2e가 그 계약을 지킨다).

| 단정 | 결정적 |
|---|---|
| 격리된 판은 산출물이 아니다 — 재시도 대상 | `test_materialize_node.py::test_an_isolated_view_is_not_treated_as_an_existing_artifact` |
| 정상 판은 종전대로 스킵된다(멀쩡한 재사용을 깨지 않는다) | `::test_a_clean_view_with_the_same_input_still_skips` |

## test_translate_view.py — 번역 뷰 조립(EN-first)

| 단정 | 결정적 |
|---|---|
| 번역 뷰의 항목 집합·개수는 원어 확정본과 동형(차이 = 프로즈·부착 데이터) | `test_translate_view.py::test_translated_view_mirrors_the_source_item_set` |
| 원어 판 부재·격리 = 번역도 격리(독립 조립 탈출 금지) | `::test_translated_view_is_isolated_when_the_source_is_missing`·`::test_translated_view_is_isolated_when_the_source_is_isolated` |
| 원어 수리 반영분이 스냅샷으로 번역에 실린다(수리 갈림 차단) | `::test_source_repair_lands_in_the_translated_source` |
| 원어 미검수(무판정)는 번역 검수 신호로 전파된다 | `::test_an_unreviewed_source_flags_the_translated_view` |
| 번역 판별 ② 재계산 해시 == 조립 기록 해시(판별 정합) | `::test_translated_prefix_hash_matches_the_assembled_hash` |
| 원어 확정본 변경 = 번역 해시 이동(스테일 전파) · 스냅샷 없는 구판 = 재생성 확정 | `::test_a_source_content_change_moves_the_translated_hash`·`::test_a_stale_snapshot_from_before_the_redesign_reads_as_source_missing` |
| 환각 자문분이 스냅샷으로 상속돼 번역 판의 자문 사유에 선다(델타 접촉 0 유지) | `::test_hallucination_advisory_reaches_the_translated_view_via_the_snapshot` |
| 같은 관계 종류는 언어가 달라도 같은 색(원어 범례 배정을 스냅샷으로 상속해 덮는다) | `::test_translated_relation_colors_inherit_the_source_assignment` |
| 색 상속 대응 규칙 — 번역 대응표를 따르고, 대응 없는 태그는 자기 해시 배정 유지(색 날조 금지) | `::test_relation_color_inheritance_follows_the_translation_pair`·`::test_relation_color_inheritance_leaves_unmapped_tags_alone` |

## 콜 예산 — 회차 비례 + 초과는 명시 실패 (운영 3차 사고의 진짜 원인)

물질화에서 번역이 전량 거부돼 격리율 차단이 났고, 원인을 provider 한도로 추정했다. **틀렸다.**
Langfuse 실측에서 그 오류의 정체는 `LlmCallBudgetExceeded`였고 `http_status`가 아예 없었다 —
네트워크로 나가지도 않고 우리 코드가 호출 전에 막은 것이다.

같은 조회로 과거 사건과도 갈렸다: 8/16 `gemini-3.1-pro-preview`는 `http_429`(provider 거부),
8/18 `gemini-3.5-flash`는 `LlmCallBudgetExceeded`(우리 예산)다. 채점 모델을 OpenAI로 옮긴 종전
판단은 그때 실제로 429였으므로 옳았고, 이번 건과는 무관하다.

### 예산은 회차 수에 비례해야 한다

고정 3,000은 25화 온보딩을 완주시키지 못한다 — 실측 9,227콜이 필요하다(회차당 약 370). 상한이
고정이면 회차가 늘 때마다 같은 자리에서 다시 막힌다. 작품 단위 고정분을 남기는 이유는 글로서리·
이름 정책·시즌 요약·매핑 검증이 회차 수에 덜 민감하기 때문이다(순수 비례는 소규모 요청에서 그 몫이
모자란다).

| 단정 | 결정적 |
|---|---|
| 상한 = 기본 + 회차당 계수 × 요청 회차 수 | `test_production_provider.py::test_the_call_budget_scales_with_the_requested_episode_count` |
| 범위를 못 읽으면 조립 시점엔 기본 예산이다 — 실효 수는 collect가 확정해 같은 산식으로 상향한다(모르는 값으로 부풀리지 않되, 알게 된 값에는 맞춘다) | `::test_an_unreadable_episode_range_falls_back_to_the_base_budget` |
| 상한 상향은 단조다 — 실측이 조립 산정보다 작아도 줄이지 않는다(검사 시점 비결정 금지) | `::test_the_call_budget_can_only_be_raised_never_lowered`·`::test_the_rescaler_raises_the_budget_with_the_effective_count` |
| 실효 회차 수 통지는 plan 범위 술어와 같은 자리다 — 열린 구간=방영 전량·요청 구간=절단·공집합(명령 소화 전용)=0 | `test_collect_scope.py::test_plan_reports_the_effective_episode_count_for_the_call_budget`·`::test_an_empty_range_job_reports_zero_effective_episodes` |

### 런 중단 사유는 단위 격리로 흡수하지 않는다

예산 소진은 「그 단위가 실패했다」가 아니라 「이 런의 호출 규모 가정이 깨졌다」다. 종전에는 러너의
단위 예외 핸들러와 localize의 `except Exception`이 그것을 격리로 흡수해, 예산이 바닥났다는 사실이
**번역 실패 168건으로 위장**된 채 격리율 차단으로만 나타났다.

`orchestration/`은 `llm/`을 import할 수 없으므로(엣지 무LLM — 케이스 23) 예외에 `aborts_run` 속성을
달고 러너·localize가 그 표식으로 갈린다.

| 단정 | 결정적 |
|---|---|
| 중단 예외는 잡을 세우고 사유가 실패 기록에 남는다(후속 노드 실행 0) | `test_runner.py::test_a_run_aborting_exception_stops_the_job_instead_of_isolating_the_unit` |
| 보통 예외는 종전대로 그 단위만 격리한다 | `::test_an_ordinary_unit_exception_still_isolates_and_lets_the_run_continue` |

## 출연 게이트 무매칭 · 이름 슬롯 어휘 실재 · 등록 용어 과적용 (진격의 거인 프로드 1~37화 실검수)

두 사고가 같은 런에서 나왔다. ① 1화 위키가 「Dr. Jaeger」라고만 불러 그 이름으로 민팅된 그리샤와, 위키·AniList
철자가 다른 미카사·베르톨트·크리스타·코니·샤디스·미케가 출연 게이트 무매칭으로 글로서리·관계도에서 조용히
사라졌다(확신 46명 중 17명 dropped). ② 25화 추론 보드 대상이 위키에 없는 「The Walls of Paradis」로 지어져
주제 키·글로서리(「파라디 섬의 방벽」)·29화 번역(「the Walls」→「파라디 섬의 방벽」)까지 탔다 — 인용 검사가
이름 슬롯을 안 보고, 주제어 라벨 리프가 스윕 실증을 스스로 만들고, 심판이 등재 표기를 지적 금지로 받았다.

### 출연 대조 사전 — 철자 변형·앵커 근사·가족 파생 제외·호칭 제거 (`pipeline/cast.py`)

| 단정 | 결정적 |
|---|---|
| 표기 변형 별칭(「Bertholdt」≈「Bertolt」)의 토큰이 이름 우주에 든다 — 별칭+본명 토큰이 섞인 표면이 본명 축으로 맞는다. 칭호 토큰은 들지 않는다 | `test_cast.py::test_spelling_variant_aliases_join_the_name_token_universe` |
| 유일 앵커 + 나머지 토큰 편집거리(「Ackermann/Ackerman」·「Sadies/Shadis」). 앵커 없는 순수 근사·성씨 단독은 잇지 않는다 | `::test_anchored_near_match_links_consonant_spelling_variants` |
| 「X no Chichi」류 가족 파생 항목은 부분집합 모수 밖 — 「Grisha」 단독이 본인에 맞는다(정확 일치로는 파생 항목 도달) | `::test_family_derived_entries_do_not_make_a_bare_first_name_ambiguous` |
| 목록이 증언하는 토큰 쌍(yeager≡jaeger)은 목록 전체에 적용된다 — 「Carla Jaeger」 | `::test_roster_attested_token_pairs_apply_across_members` |
| 호칭 약어는 질의에서 뗀다 — 「Dr. Jaeger」는 성씨뿐이라 애매(무매칭)가 맞고, 성씨 유일이면 잇는다 | `::test_honorific_prefix_is_stripped_and_a_bare_surname_stays_ambiguous` |
| 반증(6작품 로스터 1,637 질의 구·신 대조)에서 고친 것: 자리별 등가는 편집거리 3 이내 철자 쌍만(결혼 전 성 Forger↔Briar·형제 Falco↔Colt 배제), 단일 토큰 애칭(Sadako·Bertholdt)은 별칭 축 유지(중복 노드 방지) | `::test_spelling_variant_aliases_join_the_name_token_universe`·`::test_roster_attested_token_pairs_apply_across_members` |
| 무매칭 = 등재 유지 + 노드 유지 + `unmatched` 목록. dropped는 정체 별칭·단역뿐 | `::test_unmatched_person_keeps_registration_and_graph_exposure`·`::test_dropped_lists_the_blocked_entities_sorted`·`::test_person_disposition_separates_display_gate_from_glossary_registration` |
| 게이트 관측 행이 unmatched를 따로 싣는다(0167) | `test_materialize_node.py::test_node_verdict_persists_the_cast_gate_outcome_and_marks_a_transition` |
| 무매칭 인물이 인물 행으로 등재된다(표기는 같은 3단 매칭) | `test_glossary_cast_gate_registration.py::test_an_unmatched_person_is_still_registered_as_a_person_row` |
| 호칭 약어(Dr·Mr·Mrs·Ms)는 용어 stopword — 인물 「Dr. Jaeger」는 여전히 등재 대상 | `::test_honorific_abbreviations_are_stopwords_but_the_titled_person_still_needs_a_row` |

### 이름·주제어 어휘 실재 (`pipeline/extract/grounding.py`·`call.py`)

| 단정 | 결정적 |
|---|---|
| 대문자 낱말이 (회차 ≤ N) 원문·레지스트리 어휘에 어간으로도 없고 **영어 일반어 사전에도 없으면** 사전지식 — 기능어·소문자 일반어는 제외. 사전 없이는 제목 표기 일반어가 23% 걸렸다(프로드 494건 실측), 사전으로 1.2%(Paradis·Ragako·Reiss·오타) | `test_extract_grounding.py::test_unsupported_name_tokens_flag_proper_nouns_absent_from_the_vocabulary`·`test_lexicon.py` |
| 주제어(추론 보드 scope)가 걸리면 인용을 보관한 채 세 번째 사유로 격리한다 | `::test_validate_grounding_isolates_a_delta_whose_topic_word_is_outside_the_vocabulary` |
| 어휘를 안 주면 종전 동작(픽스처 하위호환) | `::test_validate_grounding_skips_the_name_check_without_a_vocabulary` |
| 수리분이 안 나아지면 원 산출 유지(걸린 항목은 격리분) · 통과분이면 수리 콜 없음 | `::test_the_repair_call_keeps_the_original_when_it_does_not_improve`·`::test_supported_names_do_not_trigger_a_repair_call` |

### 주제어 라벨은 스윕 실증이 아니다 (`block_payload.payload_without_topic`·`store_bridge`)

| 단정 | 결정적 |
|---|---|
| 주제어 필드를 뺀 리프로 스캔하면 라벨만의 표면은 후보가 못 된다 — 산문이 쓴 표면은 그대로 후보 | `test_glossary_cast_gate_registration.py::test_a_topic_label_alone_does_not_attest_a_term_candidate` |
| 주제어 필드만 뺀다(항목 배열 안 필드·상수 블록·원본 불변) | `::test_payload_without_topic_strips_only_the_topic_field` |

### 등재 표기를 통한 이름 유입 — 프롬프트·심판 조항 (결정적 검사는 두지 않는다)

원문에 없는 이름이 등재 표기를 타고 들어오는 것(실측: 「the Walls」→「파라디 섬의 방벽」)은 상류(추출
어휘 검사·주제어 라벨 비실증)가 끊는다. 번역 단계의 결정적 검사는 만들었다가 뺐다 — 프로드 번역 1,770건
재생에서 이름 유입은 0건이고, 걸린 것은 「the gear」→「입체기동장치」 같은 그 작품에 맞는 확장이었다
(잃는 것이 얻는 것보다 컸다). 남기는 것은 이름에만 좁힌 프롬프트·심판 조항이다.

| 단정 | 결정적 |
|---|---|

### 영어 일반어 사전 (`lexicon/` — Webster's Second 1934 소문자 항목, 퍼블릭 도메인)

| 단정 | 결정적 |
|---|---|
| 사전어·굴절형(-ed·-ing·-s)·현대 합성어(flashback·handover)는 일반어 | `test_lexicon.py::test_dictionary_words_are_common`·`::test_inflected_forms_fold_to_their_stem`·`::test_modern_compounds_split_into_dictionary_parts` |
| 작품 고유명(Paradis·Ragako·Reiss·Marley)은 짧은 조각 결합·짧은 어간 접기로도 일반어가 되지 않는다 | `::test_proper_nouns_of_the_work_are_not_common` |

## 압축 카드 원문 폴백 · 인물 이미지 부재 · 이름 정책 NULL 과차단 (진격의 거인 프로드 1~37화 실물 뷰 검수)

어드민 블록 뷰에서 타임라인·단서 정리·세계관 메모가 카드 대신 원문 항목(최대 12)으로 나왔다. 생산은 전부
돌았고 산출 83유닛 중 33이 폐기됐다 — 누출 27(정책 sentinel 표면 「Armored Titan」·「Kitz Woermann」이
카드에 등장, 원문 항목에도 같은 이름이 있어 폴백은 그 이름을 토큰으로 가린 채 게시됐다)·길이 6(세계관
메모 재호출 뒤에도 604~655자). 폐기는 입력 해시를 바꾸지 않아 다음 런에서 스킵됐고 사유는 불리언만 남았다.
인물 이미지는 자산이 출연 목록 id로 저장되고 뷰가 레지스트리 id로 찾아 슬러그가 같은 인물만 붙었다.
정책 NULL 88행은 전부 ko.wikipedia 로스터 행이었다 — 성우·배우 45(파서가 배역 줄을 인물로 읽음)·미등장 인물
약 20·연결 실패 약 20(용어 행에 회차가 없어 「갑주의 거인」이 「Armored Titan」과 못 이어짐, 철자 체계 차이).

### 카드 누출은 폐기가 아니라 관측 · 생성 목표와 상한의 분리 (`pipeline/process/summary.py`)

| 단정 | 결정적 |
|---|---|
| 카드가 마스킹 대상 이름을 품어도 폐기하지 않고 `leaked_names`로만 남긴다(본문 그대로 — 게시 게이트가 가린다) | `tests/pipeline/process/test_summary.py::test_leaked_card_prose_is_kept_and_only_reported` |
| 프롬프트는 생성 목표(480)를 요구하고 게이트는 상한(600)으로 판정한다 — 목표 초과·상한 이내 산출은 재호출 없이 채택 | `::test_cards_ask_the_target_length_but_are_gated_at_the_cap` |
| 누출 카드가 게시본에서 원문 폴백과 같은 자리로 가려지고 원문 배열을 대체한다 | `tests/test_materialize_compaction.py::test_leaked_cards_are_kept_and_masked_by_the_publish_gate` |
| 누출 카드는 저장된다(형태 위반 폐기분은 저장되지 않는다) | `::test_leaked_cards_are_persisted_for_reuse`·`::test_shape_discarded_cards_are_not_persisted_for_reuse` |
| 세계관 메모 길이 가드 렌더가 생성 목표를 싣는다 | `::test_worldmemo_semantic_clusters_replace_only_their_members` |
| 생성 목표가 상한 이상이면 잡 거부, 예시 프로파일은 상한 미만 | `tests/test_materialize_config.py::test_load_materialize_config_rejects_a_card_target_at_or_above_the_cap`·`::test_load_materialize_config_reads_the_card_target_below_the_cap` |
| 세계관 의미 클러스터의 글자 예산 — 예산을 넘기는 후보는 그 클러스터에 들지 않고 뒤의 클러스터에 들거나 원문으로 남는다(실 LLM 재생: 목표 480만으로는 1,200자대 클러스터 6개 중 2개가 재호출 뒤에도 상한 초과) | `tests/test_view_limits.py::test_semantic_groups_respect_the_cluster_character_budget` |

### 카드 결손 판은 산출물이 아니다 · 폐기 사유 영속 (`pipeline/materialize/node.py`)

| 단정 | 결정적 |
|---|---|
| 카드 생산이 폐기된 판은 `exists`가 거짓이라 다음 런이 다시 시도하고, 카드를 실은 뒤에야 스킵된다. 폐기 사유 문자열이 단계 상태 detail에 남는다 | `tests/test_materialize_node.py::test_a_view_whose_card_production_failed_is_retried_on_the_next_run` |
| 압축 비대상(항목 수 미달)은 재시도 판정에 걸리지 않는다 | `::test_a_view_below_the_compaction_threshold_is_not_retried_forever` |
| 압축 LLM 미주입 노드는 재시도 판정을 열지 않는다(만들 수 없는 것을 매 런 재조립하지 않는다) | `::test_a_node_without_a_summary_client_does_not_retry_card_production` |
| 카드가 품은 마스킹 대상 이름 수가 detail에 남는다(폐기 아님) | `::test_card_leak_count_reaches_the_step_detail` |

### 출연 목록 id 자산을 레지스트리 엔티티가 되찾는다 (`pipeline/materialize/resolve.py`)

| 단정 | 결정적 |
|---|---|
| 출연 게이트의 본명 매칭이 레지스트리 id↔출연 목록 id를 이어 이미지 키를 찾고, reveal은 레지스트리 이름 축에서 유도된다 | `tests/test_resolve.py::test_resolve_image_is_found_through_the_cast_gate_real_match` |
| 별칭 매칭은 다리가 아니다(가면 엔티티에 본명 얼굴 금지) | `::test_resolve_image_bridge_never_crosses_an_alias_match` |
| 게이트 미주입은 종전 직접 조회뿐 | `::test_resolve_image_without_a_gate_keeps_the_registry_key_lookup` |
| 정체 노출형 자산도 본명 노드(게이트 본명 매칭 증언)에서는 이름 공개 시점부터 초상을 싣는다 | `::test_identity_suspect_portrait_shows_on_the_real_name_node_from_its_name_reveal` |
| 가면 노드의 정체 노출형 자산은 종전대로 가면→본명 링크 너머 본명 공개를 기다린다 | `::test_identity_suspect_portrait_on_a_mask_node_still_waits_for_the_real_name` |
| 정체 노출형 의심 인물도 바이트를 적재하고 표식만 남긴다(적재 실패는 withheld·표식 유지) | `tests/test_assets.py::test_identity_suspect_character_is_collected_with_the_identity_stamp`·`::test_mask_realname_link_character_carries_the_identity_stamp_too`·`::test_an_identity_suspect_upload_failure_keeps_the_identity_stamp` |

### 로스터 파서 배역 줄 배제 · 용어 회차 근거 · 표기 변형 연결 (`pipeline/process/roster.py`·`glossary.py`·`name_policy.py`)

| 단정 | 결정적 |
|---|---|
| `** 성우 - [[…]]`·`** 배우 - [[…]]`·`日 성우 : […]` 줄은 인물 엔트리가 되지 않는다 | `tests/pipeline/process/test_roster.py::test_extract_roster_skips_voice_actor_and_live_action_credit_lines` |
| 용어 후보는 원문이 처음 부른 회차를 싣는다 | `tests/pipeline/process/test_glossary.py::test_sweep_terms_carries_the_first_episode_the_corpus_named_the_term` |
| 용어 행 회차가 로스터 행의 노출 근거가 된다(용어는 마스킹 행이 되지 않는다) | `tests/pipeline/process/test_name_policy.py::test_build_policy_roster_row_takes_a_term_first_episode_as_evidence` |
| 로스터 표기가 레지스트리 표면의 철자 변형이면 그 회차를 잇는다 | `::test_build_policy_roster_row_links_to_a_spelling_variant_of_a_registry_surface` |
| 변형 축은 두 토큰 이상에서만 열리고 다른 인물은 잇지 않는다 | `::test_build_policy_variant_axis_needs_two_tokens_and_rejects_other_people` |
| 용어 행의 회차가 PG 왕복하고 등재 표면의 첫 등장 회차를 채운다(0168) | `tests/contract/test_pg_pipeline_stores.py::test_process_term_entry_round_trips_its_first_episode_into_the_glossary_surface` |

### 관계도 1-hop 보충 · 완결 시즌 재통합 닫기 · 롤링 줄기 유지 (`pipeline/materialize/limits.py`·`pipeline/process/summary.py`·`llm/prompts_process.py`)

| 단정 | 결정적 |
|---|---|
| 관련도가 최근 창 인물만 골라도 그 인물의 1-hop 관계 대상이 노드 목표까지 보충된다(관계 없는 과거 인물은 제외) | `tests/test_view_limits.py::test_relation_graph_fills_one_hop_targets_when_relevance_selects_few` |
| 보충은 목표에서 멈추고 최신 회차 인물이 먼저다 | `::test_relation_graph_hop_fill_stops_at_the_target_most_recent_first` |
| 완결 시즌(`close_unit`)의 마지막 캐논 회차는 롤링이 아니라 재통합으로 닫힌다 · 진행 중 시즌은 종전대로 롤링 | `tests/pipeline/process/test_summary.py::test_roll_season_series_closes_a_finished_unit_with_a_reintegration` |
| 마지막 회차가 필러면 그 앞 캐논 회차가 닫고 필러 경계는 재통합본을 캐리한다 | `::test_roll_season_series_closes_on_the_last_canon_episode_when_the_unit_ends_with_filler` |
| 뒤 시즌 회차 요약이 있는 시즌만 완결로 닫히고 마지막 시즌은 롤링이다(노드 배선) | `tests/pipeline/process/test_node.py::test_node_closes_a_finished_season_with_a_reintegration_and_leaves_the_open_one_rolling` |
| 능력표 행 상한(`ability_row_limit`)이 실제로 걸리고 최신 갱신 능력의 행을 남긴다(행은 능력×사용자라 delta 상한이 행 수를 못 정한다) | `tests/test_view_limits.py::test_ability_table_caps_rows_keeping_the_most_recently_touched_abilities` |

### 전투 카드 경계·끝 회차 = 교전 관찰 방식 (`pipeline/materialize/fold.py`·`pipeline/extract/node.py`·`block_payload.py`)

| 단정 | 결정적 |
|---|---|
| 결판 표시 뒤 회차에 교전이 이어지면 한 카드고 끝 회차가 옮겨 간다(새 카드 없음) | `tests/test_fold.py::test_fold_keeps_a_battle_whole_when_the_next_episode_continues_fighting_after_a_conclusion` |
| 뒷정리(교전 없음)만 덧붙는 회차는 종료를 밀지 않는다(원피스 [1~1] 사례) | `::test_fold_keeps_the_conclusion_when_the_next_episode_only_reports_aftermath` |
| 끝 회차는 마지막 delta가 아니라 마지막 교전 회차 | `::test_fold_end_episode_is_the_last_fought_episode_not_the_last_delta` |
| 새 카드는 뒤 회차의 new에서만 갈라진다(접미 키·시작 회차 = 그 new 회차) | `::test_fold_starts_a_new_card_only_when_a_later_new_delta_arrives`·`::test_fold_numbers_each_new_battle_deterministically` |
| 옛 규약의 종결 delta는 같은 카드에 흡수된다(유령 카드 없음) | `::test_fold_absorbs_a_legacy_dissipate_into_the_same_card` |
| 창만큼 교전 없이 지나면 마지막 교전 회차로 자동 종료(창 미주입 = 종전 거동) | `::test_fold_closes_a_battle_by_aging_when_no_fighting_follows` |
| 종료로 기록된 전투도 창 안이면 최근 사건 목록에 표기와 함께 실린다 | `tests/test_extract_node.py::test_an_ended_battle_stays_listed_inside_the_window_with_its_closure_marked` |
| 전투 항목 어휘에 교전 표시가 있고 뷰에는 나가지 않는다 | `tests/test_block_payload_schema.py`(전투 필드 표)·`tests/test_battle_closure.py::test_battle_concluded_within_its_own_episode_closes_at_that_episode` |

### 능력 사용 기록 — 새 사실 없이 쓰인 기존 능력이 이번 회차 능력표에 실린다 (`pipeline/extract/schema.py`·`node.py`·`store.py`·`pipeline/materialize/relevance.py`·`node.py`)

| 단정 | 결정적 |
|---|---|
| 응답의 사용 보고 채널은 「이미 적은 항목」 이름 열거로 닫히고 목록이 없으면 열리지 않는다 | `tests/test_ability_usage.py::test_schema_opens_a_closed_used_known_channel_only_when_known_names_exist` |
| 파서는 목록 밖 이름을 버리고 형태 위반은 거부한다 | `::test_parse_keeps_only_listed_names_and_rejects_a_malformed_channel` |
| delta 없는 사용 보고가 그 키의 사용 기록으로 영속되고 프롬프트에 키는 안 실린다 | `::test_node_records_a_usage_mark_for_a_known_ability_reported_without_new_facts` |
| 같은 회차 재추출은 기록을 통째로 교체한다(인메모리·PG) | `::test_node_replaces_the_usage_marks_of_an_episode_on_re_extraction`·`tests/contract/test_pg_pipeline_stores.py::test_extract_usage_marks_round_trip_and_replace_per_episode` |
| 관련도의 최근성 축 주입으로 사용 기록 회차가 최근 창에 든다 | `::test_relevance_pins_a_candidate_whose_usage_mark_falls_in_the_recent_window` |
| 5화에 쓰인 1화 능력이 5화 능력표에 실리고 4화 뷰는 5화 기록을 못 본다(as-of-N) | `::test_ability_view_carries_an_ability_used_this_episode_without_a_new_delta` |

### 후보 선별·능력표·가독성 라운드 — 표기 강제 해제·블록별 임계·회차 등장 근거·문단 (`pipeline/process/glossary.py`·`pipeline/materialize/{config,ability_select,fold,localize}.py`·`pipeline/subtitle/{name_scan,presence}.py`)

| 단정 | 결정적 |
|---|---|
| 출연 목록과 못 이은 인물은 행은 남되 음차 채널을 타지 않아 표기가 비고, 음차 콜 자체가 없다 | `tests/test_glossary_cast_gate_registration.py::test_an_unmatched_person_is_still_registered_as_a_person_row`·`tests/pipeline/process/test_node.py::test_node_glossary_cast_gate_keeps_rows_of_unmatched_persons` |
| 블록별 유사도 임계 표는 선택 키다 — 없는 블록은 공용값, 모르는 블록·범위 밖은 거부 | `tests/test_materialize_config.py::test_per_block_similarity_threshold_table_is_optional_and_validated` |
| 누적 서술은 회차 경계에서 문단으로 이어지고, 재서술 판은 포함 관계로 흡수된다 | `tests/test_fold.py::test_fold_accumulates_*`(문단 기대치)·`::test_fold_does_not_repeat_prose_the_strengthen_delta_restates` |
| 번역은 원문의 문단 수를 지킨다 — system 규칙 → 문단 수 명시 재호출 → 문단별 번역, 수리본은 캐시에 앉는다 | `tests/test_localize.py::test_localize_falls_back_to_translating_each_paragraph_when_the_retry_still_merges`·`::test_localize_caches_the_paragraph_repaired_translation` |
| 자막 화자 표기는 줄 머리 괄호에서 최초 등장만 읽고, 이름 토큰은 유일할 때만 잇는다(공유 성·호칭·짧은 CJK 제외) | `tests/test_subtitle_presence.py::test_speaker_tags_are_read_from_the_line_head_only_once_each`·`::test_surface_index_links_full_names_and_unique_first_names_only` |
| 등장 근거 오연결 방어 — 언급 스캔은 주연 규칙 없이 유일한 표기만 잇고(성만 부른 영어 언급이 가문을 가리킴), 한 글자 별칭·원어 안 라틴 조각은 색인하지 않으며, 히라가나 이름 조각은 성명 뒤와 같을 때만 잇는다 | `tests/test_subtitle_presence.py::test_mentions_do_not_use_the_main_tiebreak_for_shared_surnames`·`::test_one_letter_aliases_and_latin_fragments_are_not_indexed`·`::test_a_hiragana_given_name_speaker_links_by_name_suffix_only` |
| 가타카나만으로 적힌 성명은 앞·뒤 조각으로 잇지 않는다(「ネス」≠「ハンネス」), 한자 성명은 종전대로 | `tests/test_subtitle_presence.py::test_katakana_only_names_do_not_accept_partial_fragments` |
| 능력표 행은 강화 병합 상한과 무관하게 사용자 행을 전 회차 누적한다(상한이 자르는 것은 길이가 아니라 오래된 사용자 행 — 설명 길이는 능력 설명 압축이 잡는다) | `tests/test_fold.py::test_fold_keeps_every_ability_user_row_regardless_of_the_merge_cap` |
| 단서정리 압축은 회차 구간 카드가 아니라 세계관과 같은 의미 클러스터다(무관 항목은 임계 이상이어도 원문 유지, 근접 항목은 같은 회차끼리만 카드) — 회차 구간 카드의 본보기는 타임라인 | `tests/test_materialize_compaction.py::test_clueboard_unrelated_items_stay_raw_even_above_the_threshold`·`::test_clueboard_semantic_clusters_only_merge_within_one_episode` |
| 등장 근거는 화자(못 이은 것도 진단으로)와 대사 언급(이은 것만)으로 남고 (회차×트랙) 단위로 통째 교체된다 | `::test_resolve_presence_keeps_speakers_with_and_without_a_link_and_linked_mentions`·`::test_memory_store_replaces_presence_per_episode_and_track`·`tests/contract/test_pg_pipeline_stores.py::test_subtitle_presence_round_trip_and_replace_per_episode_track` |
| 능력표 행은 ① 이번 회차 delta → ② 이번 회차 사용 기록 중 등장 인물 → ③ 등장 인물의 최근 능력 순으로 행 예산까지 찬다(근거 부재 = 무필터, 미래 기록 제외, 서명은 행 단위) | `tests/test_ability_select.py::test_this_episode_deltas_come_first_and_are_not_filtered_by_presence`·`::test_used_this_episode_rows_are_filtered_to_present_users`·`::test_without_presence_evidence_rows_are_not_filtered`·`::test_present_users_most_recent_abilities_fill_the_rest_by_last_use`·`::test_future_usage_marks_are_outside_the_boundary`·`::test_row_limit_cuts_inside_a_delta_and_the_signature_names_the_rows` |
| 자막 근거는 출연 대조를 거쳐 레지스트리 인물이 되어 뷰 행을 거르고, 근거가 없으면 거르지 않는다 | `tests/test_ability_select.py::test_view_filters_used_abilities_by_subtitle_presence_through_the_cast_gate` |
| 능력표 사용자 게이트 — 출연 대조가 켜진 작품에서는 목록 인물(본명·정체 별칭)이 사용자인 행만 ①②③의 후보이고(조직·당국·무명 지칭 행은 사실로만 남는다), 참조 없는 옛 행은 통과, 드롭은 출연 게이트 관측 채널에 합쳐지며, 목록 부재면 무필터다 | `tests/test_ability_select.py::test_users_outside_the_cast_gate_are_dropped_from_every_bucket`·`::test_rows_without_a_user_reference_pass_the_gate`·`::test_view_drops_unmatched_users_but_keeps_real_and_alias_users` |
| 능력표는 관련도 delta 상한이 아니라 행 상한으로 잡히고 이번 회차 능력이 맨 위에 선다 | `tests/test_view_limits.py::test_ability_table_rows_are_bounded_by_the_row_limit_not_the_relevance_delta_cap`·`::test_ability_table_caps_rows_keeping_the_most_recently_touched_abilities`·`tests/test_ability_usage.py::test_ability_view_carries_an_ability_used_this_episode_without_a_new_delta` |
| 정본 치환 어간+조사 가드는 정본도 조사 음절로 끝날 때만 — 끝 음절 유·무성 흔들림(쇼토/쇼도·켄토/켄도)은 수렴 | `test_localize_canon.py::test_particle_guard_needs_a_particle_ending_canon_so_final_voicing_drift_still_converges` |
| 후처리 규칙 버전은 번역 뷰 해시에만 실리고, 규칙 개정 세대에는 번역 레인의 프로즈 해시 세대만 올라 바이트 동일 산출이 심판을 승계한다 | `test_localize_canon.py::test_render_rules_row_rides_only_translated_views` |
| 재채점 판단은 심판 입력 지문 — 루브릭이 바뀌면 다시 조립된 뷰는 재채점 · 심판이 보지 않는 값만 바뀌면 승계 · 지문 없는 옛 판은 게시본을 v1.2.0 운영 심판 기준으로 다시 재서 맞대고, 게시본이 달라졌거나 루브릭이 바뀌었으면 재채점 | `test_harness_wiring.py::test_a_rubric_edit_makes_a_reassembled_view_rescore`·`::test_a_view_the_judge_would_see_identically_inherits_across_a_contract_only_change`·`::test_a_legacy_row_inherits_when_the_published_view_matches_under_the_v120_judge`·`::test_a_legacy_row_is_rescored_when_the_publication_actually_changed`·`::test_a_legacy_row_is_rescored_once_the_judge_moved_off_the_v120_rubric` |
| 번역 관계도는 심판 앞에서 원어 색을 상속해, 다시 조립돼도 내용이 같으면 심판 입력 지문이 같아 판정을 승계한다 | `test_translate_view.py::test_an_unchanged_translated_graph_succeeds_its_judgment_on_reassembly` |
| 의미 누수 자문은 게시본이 바이트 동일하면 새 프로즈 해시로 옮겨지고(콜 0·한 줄), 게시본이 달라지면 다시 자문한다 · 새 키에 이미 자문이 있으면 덮지 않는다 | `test_harness_wiring.py::test_advice_moves_to_the_new_prose_hash_when_the_publication_is_unchanged`·`::test_advice_is_asked_again_when_the_publication_changed` · `contract/test_pg_review_signals.py::test_semantic_review_moves_to_a_new_prose_hash_but_never_over_an_existing_one` |
| gate② 옛 표기 교체 뒤 인용·공동격·서술격 어미(라고·랑·다 등)를 새 표기 받침에 맞춘다 · 두 음절 이하 옛 표기만 원문 대조(대소문자 무시), 긴 옛 표기는 원문이 다른 이름으로 불러도 교체 | `test_gates.py::test_gate2_refits_copula_and_quotative_endings_after_a_superseded_swap`·`::test_long_superseded_spelling_is_replaced_even_when_the_source_uses_another_name` |
| gate② 폐용 표기 교체는 현행 표기를 깨지 않는다 — 옛 표기가 새 표기나 다른 행의 현행 표기 안에 어절로 든 구간은 먼저 보호하고 남은 자리만 바꾼다(실측 원펀맨 「바리커스텀 반갑다 Z MK Ⅱ 반갑다 Z MK Ⅱ」 이중 확장 · 「에렌」→「에렌 예거」가 「에렌 크루거」를 건드리지 않음) · 보호 구간은 표기 같음과 같은 기준으로 찾는다(본문이 「MK II」·NBSP·붙여 쓰기·소문자로 써도 보호) · 옛 표기가 다른 현행 행의 표기 자체면(띄어쓰기·호환 문자를 접어 같아도) 원문이 이 행 원어를 부르고 다른 행의 원어도, 그 원어에만 있는 내용 낱말도 안 부르는 뷰에서만 건다 — 두 행의 원어가 같거나 원문을 모르면 걸지 않는다(실측 최애의 아이 「쿠로카와 아카네」→「아카네」가 긴 행의 정상 표기를 지움 · 이름을 뒤집어 부른 원문 「Kurokawa Akane」도 보호) · 입력 해시 표기 치환 성분도 같은 규칙 객체 — 원문 조건으로 안 걸리는 뷰에서는 규칙이 빠지고, 걸리는 뷰에서는 걸리는 레인 이름을 `if:` 표지로 덧붙여(레인 전부여도) 예전 두 칸짜리 값과 달라진다(필러 오버레이 뷰에서 한 레인만 조건을 채워도 다른 레인의 잘못 바뀐 게시본이 다시 조립된다), 보호 표기가 있는 규칙은 `keep:` 표기를 덧붙이며, 보호도 조건도 없는 규칙의 값은 예전 그대로 | `test_gates.py::test_a_superseded_notation_inside_its_new_notation_is_not_expanded_twice`·`::test_the_new_notation_written_with_compatibility_or_spacing_variants_is_still_not_expanded`·`::test_a_superseded_notation_inside_another_current_notation_is_left_in_place`·`::test_a_superseded_notation_equal_to_another_rows_notation_follows_the_source`·`::test_a_superseded_notation_owned_by_a_row_of_the_same_english_is_never_replaced` · `test_materialize_prefix_components.py::test_a_superseded_rule_that_names_another_rows_current_notation_follows_the_source`·`::test_a_source_conditioned_superseded_rule_records_which_lanes_it_applies_to`·`::test_a_superseded_rule_carries_the_current_notations_it_steps_around`·`::test_superseded_surface_rule_travels_with_its_entity` |
| 인물 3단 매칭 — 병기 전체 이름의 철자 변형(닻 토큰 정확+편집거리·유일)·분음 부호 접기·병기 없는 표시명의 로마자 부분명·채움 모음 없는 유사도는 결정적으로 붙고, 단일 토큰 근사·닻 없음·복수 후보는 승급하지 않는다 | `tests/test_glossary_person_variants.py::test_full_name_spelling_variant_resolves_without_the_llm`·`::test_diacritics_fold_before_the_token_comparison`·`::test_variant_near_token_is_strict_and_keeps_the_initial`·`::test_romanized_partial_needs_a_name_shaped_display`·`::test_only_final_less_eu_syllables_are_filler`·`::test_bare_surname_and_title_or_pair_displays_do_not_promote`·`::test_variant_rule_does_not_pick_a_relative_by_a_family_name_anchor`·`::test_variant_match_needs_an_exact_anchor_token_and_a_unique_entry`·`::test_single_token_surface_never_uses_edit_distance`·`::test_readings_less_display_matches_by_romanized_token_and_filler_free_ratio` |
| 파생 등재 표기 속 다른 등재의 변형 적기는 저장 전에 그 정본으로 수렴한다(사람 권위 행·인물 행 불변) · 정본 지도는 잡 끝에 저장돼 있을 표기로(수기 교정 우선·철회·보호·비움 반영) · 인물 정본 맵도 같은 원칙(수기만 저장분 우선) · 띄어쓰기만 다른 쌍도 충돌로 낸다(기계가 못 고치는 사람 권위 쌍) · 기호로 시작·끝나는 표기는 정본이 아니다 | `tests/test_glossary_person_variants.py::test_converge_derived_displays_folds_the_spacing_variant_into_the_term_canon`·`tests/pipeline/process/test_node.py::test_derived_entry_display_converges_to_the_stored_term_canon`·`tests/pipeline/process/test_node.py::test_convergence_canon_prefers_what_will_be_persisted`·`::test_person_display_map_keeps_stored_authority_and_withdrawals`·`tests/test_localize_canon.py::test_derived_canon_conflicts_report_spacing_only_pairs_a_machine_cannot_fix`·`::test_symbol_led_display_is_not_a_canon_because_it_matches_its_own_tail` |
| 철자 변형 규칙은 출연 목록이 없으면 근사 토큰을 받지 않는다(가족 가드 근거 부재) · 토큰이 전부 정확한 어순 변형은 가족 공유 토큰이어도 같은 사람 · 대문자 합자(Æ·Ø)는 소문자화 뒤 접는다(글로서리 토큰·출연 대조 슬러그 공통) | `tests/test_glossary_person_variants.py::test_without_a_cast_list_the_variant_rule_takes_no_approximate_token`·`::test_a_reordered_surface_with_every_token_exact_is_the_same_person`·`::test_uppercase_ligatures_fold_at_the_start_of_a_name` |
| 수렴 정본 지도는 잡 끝에 저장될 사람 값을 따른다(사전 값 변경·수기 교정 넘는 사전 등재·사전 철회) · 사전 승격분은 등재한 잡에서 곧바로 정본 · 이번 잡이 회수할 용어 행은 정본이 아니다 · 표기를 비운 수기 교정 인물 행의 표면에는 이번 산출을 인물 정본으로 세우지 않는다 | `tests/pipeline/process/test_node.py::test_convergence_canon_follows_the_human_value_stored_after_the_job`·`::test_a_dict_promotion_is_canon_in_the_run_that_writes_it`·`::test_a_term_row_revoked_this_run_is_not_canon`·`::test_person_display_map_keeps_stored_authority_and_withdrawals` |
| 민팅은 슬러그보다 **지금 부를 수 있는 이름**(reveal ≤ N) 조회가 먼저다 — 표시명을 바꾼 엔티티·수기로 더한 이름으로 불려도 같은 엔티티, 주인이 둘이면 슬러그 경로(새 키), 격리·다른 종류·레인 밖 주인은 제외하고 **거른 뒤** 정확 표기→분음 부호 접은 표기 순(접기는 두 토큰 이상만) · 이름 검사 어휘는 프롬프트와 같은 스냅샷의 부를 수 있는 이름을 싣는다 | `tests/test_registry_minting.py::test_a_renamed_entity_is_found_by_its_visible_name_before_the_slug`·`::test_an_ambiguous_visible_name_falls_back_to_the_slug`·`::test_an_unqualified_exact_owner_does_not_hide_a_qualified_folded_owner`·`::test_an_added_name_row_catches_later_mentions_and_is_rendered_on_its_own_line`·`::test_diacritic_folded_lookup_needs_two_name_tokens`·`::test_the_lookup_skips_isolated_other_kind_and_out_of_scope_owners` · `tests/test_extract_node.py::test_a_renamed_entity_keeps_later_mentions_of_its_visible_name`·`::test_a_registry_name_shown_in_the_prompt_passes_the_name_check` |
| 민팅 전 이름 조회의 접은 표기는 분음 부호에 더해 **낱말 안 하이픈**(글자-하이픈-글자, U+2011·전각 포함)을 접는다 — 「Sung Jin-Woo」·「Sung JinWoo」·「Sung Jinwoo」가 어느 쪽이 먼저 등록됐든 한 엔티티(실측: 나 혼자만 레벨업 주인공 분열) · 첫 민팅 슬러그는 종전 그대로, 한 토큰 이름·숫자 옆 하이픈·공백으로 띄운 음절은 접지 않는다 · 같은 자리 토큰이 **둘 다** 하이픈을 품고 음절 경계가 다르면(「Kim Jun-Gang」↔「Kim Jung-Ang」, 「Lee Seon-Gyu」↔「Lee Seong-Yu」) 접은 키가 같아도 주인이 아니고, 경계를 적은 표기가 있는 엔티티는 하이픈 없는 다른 표기가 맞아도 받지 않는다 | `tests/test_registry_minting.py::test_hyphen_folded_lookup_joins_syllable_spellings_of_a_two_token_name`·`::test_hyphen_folding_leaves_slugs_one_token_names_digits_and_spaced_syllables_alone`·`::test_hyphen_folding_keeps_apart_spellings_that_draw_different_syllable_boundaries` |
| payload 대상(관계 대상·능력 사용자)은 주체 확신과 무관하게 이름 조회로 기존 엔티티에 잇고, 확신 없는 주체는 조회하지 않는다 | `tests/test_registry_minting.py::test_an_unconfident_target_reuses_a_visible_name_but_an_unconfident_subject_does_not` · `tests/test_extract_pure.py::test_a_relation_target_is_minted_by_name_even_when_the_subject_is_unconfident` |
| 레지스트리 표면의 괄호 한정어 — 표면 전체는 늘 대조하고 안쪽만 따로는 대조하지 않는다 · 바깥 이름은 한정어가 나이·시점·모습·매체 낱말뿐이거나, 대장에서 바깥 이름과 같은 인물(자기 별칭)을 가리키거나, 아무도 안 가리키며 형태 낱말로 끝날 때만 쓴다(다른 인물을 가리키거나 가르는 한정어면 초상 없음 — 남의 초상 금지) · 목록 증언 철자 쌍은 장모음 접기 전 거리로도 배운다 | `tests/test_cast.py::test_a_disambiguating_qualifier_does_not_match_the_bare_name`·`::test_a_same_person_qualifier_keeps_the_bare_name_match`·`::test_a_qualifier_naming_another_member_blocks_the_bare_name_and_is_never_queried_alone`·`::test_a_list_testified_spelling_pair_survives_long_vowel_folding` |
| 관사로 시작하는 인물 표면은 정확 키만 받고 부분명·철자 변형·퍼지를 타지 않는다 | `tests/test_glossary_person_variants.py::test_article_led_surfaces_take_no_approximate_match` |
| 번역 캐시의 옛 표기 판정은 표기가 **늘어난** 규칙에서만 지금 표기를 지운다 — 줄어든 규칙(「리바이」⊂「리바이 아커만」)은 운영 규칙 모양(지금 표기 포함)으로도 캐시의 긴 옛 표기를 가려 다시 옮기고, 원문이 위키 철자로 성까지 부른 자리(「Levi Ackermann」)는 정당 · 칭호만 붙은 별칭(「Captain Levi」)은 정당한 원어 표면이 아니고, 목록이 증언하는 철자 쌍(Yeager↔Jaeger)으로 정당 표면을 넓힌다 · 번역 뒤 gate②는 원문이 성까지 부르지 않은 뷰에서 긴 옛 표기를 짧은 표기로 줄인다(받침 민감 어미·`과의`·호칭·닫는 괄호 뒤 조사까지 새 표기에 맞춘다 · 원문 모름·인물 미등장·늘어난 규칙은 불변) · 재계획 성분의 은퇴 규칙도 원문 조각마다 같은 매처로 판정 | `tests/test_name_display_policy.py::test_a_narrowed_display_retranslates_the_cached_long_form_with_the_production_rule_shape`·`::test_gate2_shortens_a_long_retired_form_only_in_views_whose_source_never_called_the_full_name` · `tests/test_store_bridge.py::test_retired_rules_ignore_title_only_aliases_and_accept_attested_spelling_pairs` |
| 파생 표기 수렴에서 행 자기 표기는 그 행의 정본이 아니다 — 교정된 기준 표기(「에르디아」)로 고쳐진 파생 표기가 음차 골격이 같은 자기 옛 표기(「엘디아인」)로 되돌아가지 않는다 · 동음이표기로 애매한 두 기계 행은 서로 바뀌지 않고, 같은 원어의 사람 값은 여전히 기계 행을 모은다 | `tests/test_glossary_person_variants.py::test_a_derived_term_is_not_pulled_back_by_its_own_old_display`·`::test_self_exclusion_keeps_homophone_ambiguity_and_human_canons` |
| provider 응답의 NUL은 원문 바이트와 JSON 이스케이프(`\u0000`) 둘 다 파싱 전에 뗀다(이스케이프된 역슬래시는 보존 — 실측 시즌 요약 「Zoë」) · PG 쿼리 인자의 문자열 NUL은 모든 쓰기 경로에서 뗀다(TEXT 열 — 요약 교체 트랜잭션 롤백 실측) | `tests/test_gemini_client.py::test_a_json_escaped_nul_in_a_structured_answer_is_dropped_before_parsing` · `tests/test_store_pg_base.py::test_query_parameters_carry_no_nul_into_text_columns`·`::test_provider_text_drops_raw_and_json_escaped_nul_but_keeps_escaped_backslashes` |
| 주제 키 블록의 지목↔종류 위반은 한 응답에서 **모두 모아** 한 번에 거부하고(구조 위반이 뒤따라도 앞서 모은 사유 유지), 모델이 읽을 사유(항목 이름·주제어·고치는 법)를 싣는다 · 재시도는 그 사유를 프롬프트 맨 끝 전용 섹션에 싣고(첫 프롬프트 + 꼬리, 심판 재생성 칸과 분리) 관측 이름을 `:retry`로 가른다 · 사실이 있던 응답이 거부된 뒤 「사건 없음」으로 빠진 재시도는 격리한다(첫 콜의 사건 없음은 종전대로 정상) · 「이미 다룬 항목」 머리말은 목록 밖 대상은 이어받을 수 없어 new라고, 등록 목록은 이름 표기용이라고 밝힌다(실측 진격거 41화 대인 입체기동장치) | `tests/test_extract_continuation.py::test_all_continuation_violations_in_one_response_are_reported_together`·`::test_a_structural_violation_after_a_continuation_violation_keeps_both_reasons`·`::test_a_retry_that_drops_the_rejected_facts_into_no_events_is_isolated`·`::test_a_first_call_that_declares_no_events_is_still_accepted` |
| 입력 해시에는 내용만 — 제조법(번역·심판 정체성·재수리 상한)이 성분에서 빠지고 축별 산출 세대만 남는다 · 옛 정의(v1.2.0) 해시는 산식 그대로 다시 내어 받아들인다(정의 교체만으로 다시 만들지 않는다) · 1패스도 옛 지문이면 패스2로 넘긴다 | `tests/test_input_hash.py::test_the_recipe_left_the_hash_and_only_generations_remain`·`::test_the_legacy_hash_reproduces_the_pre_swap_formula`·`::test_a_stored_hash_matching_the_legacy_value_is_not_rematerialized`·`::test_a_stored_signature_of_the_legacy_definition_hands_off_to_the_second_pass` |
| 번역·압축 프롬프트와 루브릭·모델 손질은 어느 뷰 해시도 안 움직이고, 세대를 올리면 그 축을 쓰는 뷰만 움직인다 · 재수리 상한은 해시 밖 | `tests/test_materialize_compaction.py::test_translation_prompt_edit_leaves_every_view_hash_alone`·`::test_translation_generation_moves_only_views_that_translate`·`::test_compaction_prompt_edit_leaves_every_view_hash_alone`·`::test_compaction_generation_moves_only_blocks_that_compact` · `tests/test_materialize_prefix_components.py::test_compaction_ref_ignores_the_compaction_prompt`·`::test_output_generations_carry_only_the_axes_a_view_burns`·`::test_a_rubric_edit_does_not_move_the_input_hash`·`::test_the_repair_cap_is_outside_the_hash`·`::test_the_rubric_axis_hangs_on_the_scoring_role_not_on_a_caller_string` · `tests/test_materialize_node.py::test_node_input_hash_ignores_model_assignments` |
| v1.2.0 운영 제조법으로 찍힌 카드는 1세대 동안 프롬프트를 손봐도 그대로 실리고, 압축 세대를 올리면 다시 만든다 | `tests/test_materialize_compaction.py::test_a_card_made_under_the_v120_recipe_is_carried_even_after_the_prompt_changes`·`::test_a_v120_card_is_regenerated_once_the_compaction_generation_rises` |
| 번역 캐시 네임스페이스 = 언어·번역 세대(1세대 = v1.2.0 운영 네임스페이스 문자열) · 행이 제 출처(모델·프롬프트 버전)를 기억한다 · 세대가 다르면 재사용하지 않는다 | `tests/test_localize.py::test_translation_cache_namespace_moves_only_with_language_and_generation`·`::test_translation_cache_rows_remember_the_recipe_that_made_them`·`::test_translation_cache_store_isolates_other_generation_entries` |
| 채택된 번역 수리는 뷰 보존분으로 남아 재조립 때 공유 캐시 앞에 얹힌다(공유 캐시에는 안 쓴다) · 채택된 라운드의 번역만 담는다(반려 라운드 제외) · 되살린 번역도 신선도 판정을 지나 등재 표기를 안 실으면 다시 옮기고 보존분에서 빠진다 · 재생성 예약·번역 세대 상향·격리 판에서는 되살리지 않는다 | `tests/test_translate_view.py::test_an_adopted_translation_repair_is_preserved_across_reassembly`·`::test_a_rejected_repair_round_translation_is_not_preserved`·`::test_a_preserved_repair_that_the_glossary_now_contradicts_is_retranslated`·`::test_the_repair_overlay_reads_first_and_writes_through`·`::test_a_reserved_regeneration_does_not_revive_the_preserved_repair`·`::test_a_translation_generation_bump_drops_the_preserved_repair` |
| 재수리 상한은 올릴 때만 상한 소진 판을 다시 채점·계획하고, 내리면 그대로 승계한다 | `tests/test_harness_wiring.py::test_a_k_reached_view_is_rescored_only_when_the_repair_cap_rises` · `tests/test_translate_view.py::test_a_k_reached_translated_view_is_planned_only_when_the_repair_cap_rises` |
| 뷰 제조 기록 — 번역 문자열의 출처(출처 모르는 옛 캐시 행 = v1.2.0 운영 번역) · 판정 출처 · 재수리 상한 · 축별 세대 · 옛 제조법 축 판정(수리 티어 출처도 지금 제조법의 한 티어) | `tests/test_translate_view.py::test_a_translated_view_records_what_it_was_built_with` · `tests/test_recipe_ledger.py::test_outdated_axes_name_what_was_built_with_another_recipe`·`::test_a_record_less_row_reads_as_built_with_the_v120_recipe`·`::test_a_repair_tier_translation_made_with_the_current_prompt_is_not_an_old_recipe` |
| 프롬프트가 바뀌면 장부에 재생성 의도(산출 변경 = 세대 +1 · 비용 전용 = 세대 그대로)를 적기 전까지 실패한다 · v1.2.0 운영 제조법 = 장부 출발점 | `tests/test_recipe_ledger.py::test_a_prompt_change_must_declare_its_regeneration_intent`·`::test_the_ledger_generations_follow_the_declared_intent`·`::test_the_v120_recipe_is_the_ledger_baseline` |
| 보존분 없는 옛 번역 수리 판은 게시본에서 되찾지 않는다(원문이 바뀌었으면 새 문장 번역·재채점, 세대 상향이면 새 세대 번역, 옛 게시본의 가림 토큰을 되살리지 않음) · 옛 번역 판의 게시본 대조는 옛 산식 프로즈 해시가 같을 때만(원문 포함 입력 그대로) | `tests/test_translate_view.py::test_a_legacy_repaired_translation_is_not_recovered_and_is_rescored_once`·`::test_a_legacy_repaired_row_publishes_the_new_translation_when_its_source_changed`·`::test_a_legacy_repaired_row_takes_the_new_generation_translation`·`::test_a_mask_token_in_a_legacy_publication_is_not_revived`·`::test_a_legacy_translated_row_is_rescored_when_its_source_changed_since` |
| 미게시·격리 판도 심판 입력 지문을 남겨 입력 그대로의 재시도를 다시 채점하지 않는다(보존분은 지운다) · 수리 채택된 번역 관계도는 원어 색을 입힌 뒤 지문을 낸다 | `tests/test_translate_view.py::test_a_withheld_translated_view_is_not_rejudged_on_an_unchanged_retry`·`::test_a_repaired_translated_graph_inherits_on_an_identical_reassembly` |
| 루브릭 세대는 심판 입력 지문 성분 — 문면·모델이 그대로여도 세대를 올리면 재채점 · 재생성 예약(지침 없는 블록 재생성)은 수리본을 되살리지 않고 다시 채점 | `tests/test_harness_wiring.py::test_a_rubric_generation_bump_rescores_even_with_the_same_rubric_text`·`::test_a_reserved_block_regen_does_not_restore_the_adopted_repair` |
| 카드 길이 상한은 제조법(바꿔도 카드 재생산 없음·해시 불변·제조 기록에 남음) · 압축 세대는 카드를 싣는 뷰에만 닿는다(임계 미만 뷰는 뒤처진 판 아님·해시 불변) | `tests/test_materialize_compaction.py::test_a_card_length_cap_change_keeps_the_stored_cards_and_is_recorded`·`::test_a_compaction_generation_bump_does_not_reach_views_below_the_card_threshold` |
| 종단: 아무것도 안 바꾼 재실행·비용 전용 제조법 변경(프롬프트·모델 전부) 재실행은 LLM 콜 0 · 번역 세대 상향은 번역 뷰 재번역 + 승인 승계 닫음 · 루브릭 세대 상향은 재채점 + 승인 승계 닫음 | `tests/test_recipe_generations_e2e.py::test_a_rerun_with_nothing_changed_calls_no_llm`·`::test_a_cost_only_recipe_change_rebuilds_nothing`·`::test_a_translation_generation_bump_retranslates_and_closes_approval_succession`·`::test_a_rubric_generation_bump_rescores_and_closes_approval_succession` |
| 번역본에 원문에 없는 외국 문자(벵골·데바나가리·한자·가나 등, 홀로 붙은 외국 결합 부호 포함)가 섞이면 경량 티어로 같은 프롬프트를 한 번 다시 옮기고(수리 티어가 섞은 문장 포함), 그래도 섞이면 **그대로 쓰되 캐시에는 안 넣는다**(격리·가림 없음 — 재시도가 예외로 끝나도 손에 든 번역을 쓰고 섞임·예외 사유를 남김) · 원문·주입한 등재 표기·검수자 지침이 품은 문자, 한글·라틴(NFKC로 접은 위첨자·수학 라틴 포함)·숫자·기호·원문자·로마 숫자, 한글 바로 뒤 괄호 속 한자(한자 병기 「고(故)」)는 섞임이 아니다 · 수리가 섞임을 **새로** 넣으면 그 수리를 반려해 수리 전 판을 남기고 반려 사유에 덩어리를 적는다(원문 단위 — 출발점에서 이미 섞였던 원문이 라운드에서 다른 낱말로 섞여도 다른 문장을 고친 수리는 버리지 않음) · 게시될 판(필러 배지 레인 포함)에 남은 섞임은 검수 지적(하네스 사유 지적 목록, 대상 조각은 NFKC로 접은 본문에서)으로 올리고 사람 몫으로 켠다(사유 코드 「수리 불가」·`unrouted` 표지 — 심판이 합격시켜도 「심판 없음」으로 접히지 않음) · 원천 밖 이름 재번역이 섞이면 가리지 않고 쓰되 공유 캐시에는 안 쓴다 · 섞인 수리 번역은 보존분에서 되살리지 않되(라운드 캐시로 복사되는 합친 사본 포함) 거르는 기준은 번역기와 같다(등재 표기 문자를 품은 수리가 재조립마다 헛돌지 않음) | `tests/test_localize.py::test_a_script_the_source_lacks_is_flagged`·`::test_scripts_a_korean_page_may_carry_are_not_flagged`·`::test_a_repair_translation_that_mixes_in_a_foreign_script_is_redone_on_the_generation_tier`·`::test_a_first_translation_that_mixes_in_a_foreign_script_is_resampled_and_the_clean_one_cached`·`::test_a_translation_that_keeps_mixing_in_a_foreign_script_is_kept_as_is_but_never_cached`·`::test_a_script_the_source_or_a_registered_notation_carries_is_translated_once`·`::test_a_script_a_reviewer_instruction_asks_for_is_kept`·`::test_a_retry_that_raises_keeps_the_translation_in_hand_and_why`·`tests/test_translate_view.py::test_a_repair_that_mixes_in_a_foreign_script_is_redone_on_the_generation_tier_and_adopted`·`::test_a_repair_that_keeps_mixing_in_a_foreign_script_is_rejected_and_the_pre_repair_text_stays`·`::test_a_filler_badge_translation_that_keeps_a_foreign_script_is_flagged_too`·`::test_a_leak_in_a_string_the_repair_never_targeted_does_not_reject_the_repair`·`::test_a_review_finding_quotes_the_leak_even_when_it_folds_under_nfkc`·`::test_the_repair_overlay_does_not_revive_a_translation_with_a_foreign_script`·`::test_a_preserved_repair_with_a_foreign_script_is_not_revived_on_reassembly`·`::test_a_repair_carrying_a_registered_notation_script_is_revived_without_churn`·`tests/test_unsourced_names_translation.py::test_a_retranslation_that_mixes_in_a_foreign_script_is_kept_but_not_shared` |
| 전투 기록 빈 상태(전투 0건)는 빈 안내문(`note: ""`)으로 성립한다 — 원어 판 격리·번역 판 원천 없음으로 막히지 않는다(운영 프리렌 1·2화) · 전투가 있는데 안내문이 빠지면 계약 위반 · 빈 상태 안내문은 전투 기록 한정(항상 나와야 하는 블록의 스칼라 결손은 격리) | `tests/test_view_review_reason.py::test_an_empty_battle_record_is_a_valid_empty_state_not_a_contract_violation`·`::test_a_contract_violating_payload_fails_gate1_and_is_not_recorded` · `tests/test_projection.py::test_an_empty_battle_record_gets_an_empty_note_but_a_filled_one_missing_its_note_is_rejected`·`::test_the_empty_state_note_does_not_spread_to_blocks_that_must_not_be_empty` · `tests/test_translate_view.py::test_an_empty_battle_record_translates_instead_of_inheriting_an_isolation` |
| 증거/추론 보드 빈 상태(접힌 항목 0건)는 빈 필수 3열(`fact`·`evidence`·`suspicion`)로 성립한다 — 계약이 열을 `$ref`로 정의해도 기본값이 따라간다(운영 블리치 1화: `columns: {}` schema_reject → 한국어 판 원천 없음 → 번역 격리율 1/1로 잡 차단) · 일부 열만 있어도 빠진 필수 열을 채운다 | `tests/test_projection.py::test_an_empty_deduction_board_fills_its_required_columns_through_the_schema_ref` |
| 더 긴 이름 표면 안에 이름 경계로 이미 불린 짧은 표기(명단 표시명·병기·원어 읽기, 자막 표면)는 그 회차에 공개된 것이다(「アクア」 ⊂ 「星野アクア」, 두 글자 이하 「アイ」 ⊂ 「星野アイ」, 전각 「ＭＥＭ」 ⊂ 「ＭＥＭちょ」) — 이름 경계가 아니면 잇지 않고(「アクアマリン」·「アイリ」·가족 성만 같은 이름) 근거 없는 행은 sentinel 그대로 · 저장된 늦은 자막 회차는 더 이른 값으로 내려간다 · 한자로만 된 표기는 긴 이름의 앞·끝에 있을 때만 이름 단위다(「恵」·「伏黒」 ⊂ 「伏黒恵」, 「黒」은 아님, 끝은 호칭·직함을 뗀 뒤에도 본다 — 「五条悟先生」의 「悟」) · 가타카나 한 낱말 표기가 긴 표면 안에서 더 긴 말의 일부로만 쓰였으면 잇지 않는다(「上腕二頭キング」의 「キング」·「リン800グラム」의 「リン」 — 대사 스캔과 같은 판정) · 결정적 | `tests/pipeline/process/test_name_policy.py::test_a_short_name_spoken_inside_a_longer_name_is_revealed_with_it`·`::test_a_subtitle_surface_inside_an_earlier_longer_surface_takes_that_episode`·`::test_containment_needs_a_whole_name_boundary_so_other_names_stay_hidden`·`::test_a_stored_late_subtitle_reveal_is_lowered_by_the_contained_earlier_one`·`::test_contained_reveals_are_deterministic`·`::test_a_kanji_only_name_is_contained_only_at_the_head_or_tail_of_a_longer_name`·`::test_a_kanji_name_before_an_honorific_tail_is_at_the_tail_of_the_name`·`::test_a_katakana_word_used_only_inside_a_longer_word_does_not_take_its_episode` |
| 번역 누출 검사의 낱말 축은 이름 꼴만 잡는다 — 두 음절 표기 뒤에는 조사·접미·서술격 축약(「다」·「였」·「며」·「고」·「면」·「지」·「니」·「란」·「인」·「임」·「일」)·부르는 말(「아」·「여」)·접미(「파」·「쪽」·「형」)·고유명에 붙는 한자어 명사(「국」·「교」·「팀」·「편」·「어」·「반」·「시」 — 「마레국」·「교토교」·「레제편」)만, 한 음절 표기 뒤에는 조사·접미만 붙어야 이름이다(「마이너스」·「기적같은」·「진짜」·「진지한」은 아님) · 한 음절 표기는 한자어 접두 예외를 받지 않고(「전진을」), 어절 꼬리 전체가 호칭·조사·서술격으로 읽혀야 이름이다(「진이치를」·「진의를」·「진가를」·「해가 진다」는 아님, 「진에게서도」·「진의 아내」·「진이었다」·「진님은」은 이름 — 찾기·가리기 둘 다) · 한 토큰 표기 안에 공백과 마크가 섞이면(「엘디아. 인구」) 이름이 아니고, 공백이 낀 변형은 합성 용어 표기만, 세 음절 이상·낱말 경계에서 끝날 때만 이름이다(「땅 울림이」·「예거 파」·「트로스트 구의」는 이름, 「조사병단 원정대」는 아님) · 사람 이름 표기(레지스트리 인물·명단·자막·인물 글로서리)는 표면에 없는 공백이 낀 등장을 찾지도 가리지도 않는다(「하나 미만」은 「하나미」가 아님) · 가나 표기는 가타카나 경계를 받는다(「ジークフリート」) · 서술격·접미가 붙은 이름(「지크며」·「에렌아」·「히스토리아 레이스임을」·「조사병단원이」)은 그대로 잡는다(NFD 원문 포함) · 치환 축 ⊆ 낱말 축 ⊆ 검출 축 · 재번역 뒤 남은 표면은 찾은 축 그대로, 같은 묶음의 다른 표기까지 가린다(표기 일관성 교체가 만든 등재 표기 포함, 찾은 자리 = 가린 자리, 수리 좌표 대응표도 같은 자리) · 마스킹 폴백 신호는 잔존을 실제로 가렸을 때만 선다 · 드롭된 오버레이 레인의 폴백은 뷰 신호에 싣지 않는다 | `tests/test_unsourced_names_translation.py::test_a_short_surface_at_the_head_of_a_longer_ordinary_word_is_not_a_leak`·`::test_a_person_name_is_not_found_across_a_space_it_does_not_have`·`::test_a_one_syllable_name_needs_a_whole_particle_tail`·`::test_one_syllable_tail_grammar_accepts_particle_and_copula_tails_only`·`::test_word_axis_sits_between_the_replace_and_detect_axes`·`::test_an_ordinary_word_in_the_translation_spends_no_retranslation_and_raises_no_signal`·`::test_a_residual_name_is_masked_where_it_was_found_and_only_then_signals`·`::test_a_residual_that_masks_nothing_in_the_published_view_raises_no_signal`·`::test_word_axis_masking_replaces_exactly_what_the_leak_check_found`·`::test_a_residual_name_is_masked_in_every_notation_of_its_group` · `tests/test_materialize_node.py::test_node_dropped_overlay_lane_masking_fallback_is_not_signalled` · `tests/test_translate_view.py::test_a_dropped_filler_badge_lane_does_not_raise_the_masking_fallback_signal` |
| 보통 낱말과 같은 용어 표기(인물 아닌 행의 영어 표면이 일반어로만 된 경우 — 「Miracles」→「기적」·「Psychic Abilities」→「초능력」)는 낱말로 선 자리(뒤에 조사·서술격)만 이름으로 센다(「초능력자」·「프로파일링」·「공명하여」·「기적적으로」는 아님 — 잔존 가림도 같은 자리만) · 한 낱말 용어 표기는 재번역 뒤 잔존 판정에서만, 그 표기가 나온 **문자열의** 원문이 그 낱말을 굴절형·파생어·동사형으로 썼을 때 뺀다(「miraculously」·「resonates」) — 첫 판정에서는 빼지 않아 공유 캐시로 넘어온 공식 표기(「convergence」→「백란」)를 재번역이 고친다 · 다른 문자열의 일반어(「rumbles」)나 같은 묶음의 고유 표기(「허식 「자색」」)는 풀리지 않고, 남은 이름을 넓혀 가릴 때 보통 낱말 표기(「자색」)는 넓히지 않는다 · 원문이 서술만 했는데 공식 번역명을 쓴 자리(「땅울림」·「경질화」)·인물 이름(「Hope」)은 종전대로 누출 · 같은 낱말은 파생(「Founder」·「found」)을 접지 않는다 | `tests/test_unsourced_names_translation.py::test_a_common_word_notation_is_released_only_after_retranslation_where_its_string_uses_the_word`·`::test_a_term_rendered_from_a_description_is_still_a_leak`·`::test_a_common_word_in_another_string_of_the_view_does_not_release_a_leak`·`::test_a_common_word_releases_only_its_own_notation_not_the_rest_of_its_group`·`::test_a_natural_translation_of_a_source_word_survives_retranslation_unmasked`·`::test_a_cached_official_term_is_retranslated_before_the_source_word_can_release_it`·`::test_a_common_word_term_counts_only_where_it_stands_as_a_word` · `tests/test_lexicon.py::test_same_word_folds_inflections_but_not_derivations`·`::test_a_word_family_includes_longer_derivations_but_not_shorter_words` |
| 병기 없는 한국어 명단 행(「에비히」·「다흐 백작」)은 직함을 뗀 몸통이 글로서리 표기의 낱말이면(「Ewig the Sage → 현자 에비히」·「Graf Dach → 그라프 다흐」) 그 행의 원어 토큰을 원천 대조 전용으로 얻는다 — 영어 일반어(「Sage」)와 표기의 다른 낱말과 발음이 맞는 토큰(「Graf」↔「그라프」)은 뺀다 · 원천이 그 원어를 불렀으면 번역 누출이 아니고, 아직 안 불렀으면 종전대로 누출 · 묶음의 표면이 전부 이어질 때만 | `tests/test_unsourced_names_translation.py::test_a_korean_only_roster_name_is_judged_through_a_titled_glossary_notation` |
| 원어 없는 한국어 명단 행(「레이븐」·「버커니어」·「그리드의 부하」)은 번역 누출 검사에서 그 문자열의 영어 원문이 그 표기의 닻(출연 목록 본명·별칭과 인물 글로서리 원어 가운데 표기가 이름 전체(직함 낱말만 뗀 것)를 토큰 대 토큰으로 옮긴 것 — 정체 별칭 제외, 한 낱말 별칭이 영어 일반어(「Eyebrow」)면 제외, 본명은 일반어여도 씀)을 이름 꼴로 부르면 누출이 아니다(재번역 0콜·[???] 0·신호 없음) · 원문에 가림 토큰이 있는데 번역에 그보다 적게 남은(다른 꼴로 적은 것 포함) 문자열에서는 닻으로 풀지 않는다 — 소리만 비슷한 다른 인물이 닻이어도(「마레인」↔「Marlene」) 원문이 가린 자리를 되살린 표기는 누출이고, 재번역 뒤 남으면 가리고 신호를 세운다 · 원문에 가림이 없거나 번역이 토큰을 다 옮긴 문자열은 종전대로 푼다(「Lieutenant General Raven」→「레이븐 중장」) · 「소유자의 꼬리」 꼴은 꼬리가 소속·동행 낱말(「부하」·「동료」·「부대」·「일행」 등)일 때만 소유자 닻을 두고(용어형 「유미르의 백성」·혈연 「그리드의 아들」은 닻 없음), 소유자 닻은 원문이 소유격·「of」로 부르고 낱말 두 개 안에 영어 소속·동행 낱말(subordinate·men·aide·bodyguard·comrade·followers 등)을 붙였을 때만 푼다(「Greed's plan fails」는 누출) — 동사·일반 명사로 흔한 무리 낱말(guard·army·party·group·team·unit·gang 등)은 소유격 바로 뒤나 「of」 바로 앞일 때만(「Greed's guards」·「the army of Greed」는 풀고 「Greed's chimeras guard the bar.」·「Greed's plan kills guards」·「Greed's attack scatters the army.」는 누출) · 닻의 라틴 이름 낱말이 이미 다른 한국어 표기를 가진 사람 이름 정책 행·인물 글로서리·출연 목록 1인(레지스트리 키나 같은 라틴 표면으로 이은 표기 — 키로는 본명 낱말을 나눠 가진 이름만)에 속하고 그 표기 낱말에 이 표기가 그 낱말로 옮긴 낱말이 없으면 닻을 버린다(「Klaus → 클라우스」면 「카라스」는 닻 없음 — 「Klaus joins…」→「…카라스…」는 누출, 「Gabi Braun → 가비 브라운」이면 성만 같은 「카비 브라운」은 닻 없고 「브라운 가비」는 남음) · 한 표기가 서로 다른 라틴 이름 둘 이상에 맞거나(철자 흔들림·낱말 순서는 같은 이름) 한 라틴 이름에 원어 없는 표기 둘 이상이 닻으로 남으면(먼저 공개된 행 포함, 알려진 표기와 어긋나 버려질 표기는 세지 않음 — 「Rika → 리카」면 「라키」·「리키」만 버림) 닻이 없다 · 그 이름의 한국어 표기가 없거나 이 표기를 품으면 닻은 남는다(「Lieutenant General Raven → 레이븐 중장」) · 닻은 이름 목록마다 기억해 첫 호출 뒤에는 짝을 다시 맞대지 않는다 · 이름 일부(「Rod Reiss」의 「Reiss」·「Eren Krueger」의 「Krueger」↔「카르가라」·「Kasumi Miwa」의 「Kasumi」↔「카시마」·「Karina Braun」의 「Karina」↔「카르네」)에는 닻이 없고, 이름 전체에 맞은 표기가 다른 사람 이름의 일부에도 맞으면 두 이름에 맞은 것으로 세어 닻을 버리며(「브루노」↔「Furuno」·「Bruno Buccellati」), 소문자 보통 낱말(「a raven」)·이름 없이 서술한 문자열·닻이 없는 표기(출연 목록 미공급)는 종전대로 누출 · 닻은 가림 목록·묶음을 바꾸지 않고 원어 있는 묶음·구조 필드 전용 짧은 표면에는 생기지 않는다 · 토큰 대응은 엄격 골격 일치(모음 사이 자음 비병합·받침 r 뗀 짝·가나 대응 짝·끝 「즈」↔s)에 모음 시작 여부 일치와 음절 수 상한(영어 모음 글자 + 「으」 음절)을 건다(「야타로」↔「Dera」·「마키노」↔「Morgan」·「파가야」↔「Buggy」는 아님) | `tests/test_unsourced_names_translation.py::test_a_korean_only_roster_name_the_original_string_names_is_not_a_leak`·`::test_korean_anchors_take_whole_tokens_of_known_names_and_leave_the_mask_list_alone`·`::test_a_korean_only_notation_gets_no_anchor_on_one_word_of_a_longer_name`·`::test_a_whole_name_match_that_also_fits_part_of_another_name_has_no_anchor`·`::test_a_korean_only_full_name_needs_every_token_in_the_original`·`::test_a_korean_only_descriptor_is_judged_by_its_possessive_owner`·`::test_an_owner_anchor_needs_a_relation_word_next_to_the_possessive`·`::test_an_anchor_on_a_name_with_another_korean_notation_is_dropped`·`::test_a_multiword_notation_must_carry_the_known_notation_of_every_word`·`::test_a_one_word_alias_that_is_a_common_english_word_is_not_anchor_material`·`::test_a_notation_that_sound_matching_cannot_pin_to_one_name_has_no_anchor`·`::test_anchor_windows_are_remembered_per_name_list`·`::test_an_anchor_does_not_release_a_notation_the_translation_restored_from_a_mask`·`::test_a_notation_restored_from_a_mask_is_retranslated_and_masked_if_it_stays`·`::test_a_korean_only_name_named_by_its_original_spends_no_retranslation_and_masks_nothing`·`::test_cast_names_for_reads_real_names_and_aliases_but_not_identity_aliases` · `tests/pipeline/process/test_romanize.py::test_token_for_token_needs_every_token_in_either_order` |
| 명단 줄 「X의 [[Y]]」에서 링크가 일반 개념 문서 꼴(표시명 없는 한 낱말, 작품 괄호 없음)이면 구 전체가 이름이다(「터널의 지박령」 — 보통 낱말 「지박령」이 표시명·별칭 행이 되지 않음) · 인물 문서 링크(전체 이름·작품 괄호·표시명 링크) 앞의 「~의」는 종전대로 떨어진다(「마레의 [[지크 예거]]」→「지크 예거」) · 역할 접두 「서장 [[X]]」도 종전대로 | `tests/pipeline/process/test_roster.py::test_a_link_after_a_possessive_modifier_is_the_head_noun_not_the_name`·`::test_a_person_link_after_a_possessive_modifier_keeps_the_person_name` |
| 병기 없는 명단 이명 「수식어의 몸통」은 몸통이 레지스트리 인물의 한국어 표기면 그 공개 회차를 물려받는다(「단두대의 아우라」 → 아우라 7화, 근거 link) — 용어 몸통(「시조의 거인」)·철회 행·공개 회차 없는 몸통은 잇지 않고, 이미 공개 회차가 있는 표기는 덮지 않으며, 출연 목록이 이명 전체를 스포일러 별칭으로 표시했으면 잇지 않는다 | `tests/test_name_display_policy.py::test_an_epithet_roster_name_inherits_the_reveal_of_its_registry_person_body`·`::test_an_epithet_that_the_cast_list_marks_as_a_spoiler_name_is_not_linked` · `tests/pipeline/process/test_node.py::test_node_policy_links_an_epithet_roster_row_to_its_registry_person_body` |

### 운영 회차 결정적 재처리 — 같은 파일일 때만 결정적 사실을 지금 규칙으로 바꾸고 모델 사실은 그대로 싣는다 (`pipeline/subtitle/rescan.py`·`pipeline/rescan_{impact,cli}.py`·`pipeline/subtitle/derive.py`·`adapters/subs.py`·`pipeline/process/store_pg.py`)

| 단정 | 결정적 |
|---|---|
| dry-run은 쓰지 않고 바뀔 결정적 사실(추가·제거)을 회차별로 보인다 · 쓰기는 결정적 사실만 새 버전으로 바꾸고 모델 사실은 버전 지문 말고 그대로이며, 파생 상태 행과 등장 근거 표는 건드리지 않는다 · 두 번째 실행은 바뀌는 회차가 없고 쓰지 않는다 · 회차를 차례로 보며 바뀐 회차만 쓴다 · PG에서 옛 행은 비활성으로 남는다 | `tests/test_subtitle_rescan.py::test_dry_run_reports_the_label_only_name_and_writes_nothing`·`::test_write_replaces_only_the_deterministic_facts_and_keeps_model_facts_identical`·`::test_a_second_run_changes_nothing_and_writes_nothing`·`::test_write_leaves_the_derive_record_and_the_presence_rows_alone`·`::test_episodes_are_processed_in_order_and_only_changed_ones_are_written` · `tests/contract/test_pg_pipeline_stores.py::test_subtitle_rescan_write_switches_versions_in_pg_and_keeps_the_old_rows` |
| 재처리는 파생 노드와 같은 함수로 계산한다 — 막 파생된 회차는 그대로이고, 옛 배치는 새로 파생한 결과로 수렴하며, 같은 회차 화자 표기 2줄은 옛 대사 스캔 사실 대신 화자 근거가 된다 | `tests/test_subtitle_rescan.py::test_rescanning_a_freshly_derived_episode_changes_nothing`·`::test_an_old_batch_converges_on_what_a_fresh_derive_produces`·`::test_two_label_lines_become_speaker_evidence_in_place_of_the_old_scan` |
| 같은 파일을 저장된 값으로 증명하지 못하면(기록 없음·정상 파생 아님·대사 줄 수 기록 없음·활성 사실 없음·활성 트랙 둘 이상·자막 부재·조회 실패·트랙 불일치·줄 수 불일치·옛 결정적 사실의 표기가 그 줄에 없음·대조할 결정적 사실 없음·모델 사실 줄 번호가 파일 밖) 건너뛰고 쓰지 않는다 · 사유 상세에는 표기와 줄 번호만 있다 | `tests/test_subtitle_rescan.py::test_an_episode_whose_file_cannot_be_proven_the_same_is_skipped_and_not_written`·`::test_the_skip_detail_names_the_mismatch_without_subtitle_text` |
| 화자 표기에만 이름이 있거나 가타카나 한 낱말 표기가 더 긴 말의 일부로만 쓰인 줄을 근거로 든 모델 사실은 기본으로 세기만 하고, 옵션을 켜야 표기·언어 태그만 비운다(서술·줄 번호 유지) · 대사 스캔 표기 우주는 기본으로 옛 결정적 사실의 표기로 묶이고, 옵션으로 넓히면 커진 우주가 새로 잡은 대사 근거가 표시된다(화자 표기 근거는 아니다) · 결정적 사실의 예고 판정은 엔딩 기준 예고 시작으로 다시 정하고 모델 사실의 예고 판정은 그대로 둔 채 어긋난 수만 센다 · 근거 축이 모델로 남은 옛 스캔 행은 고정 문구로 알아본다 | `tests/test_subtitle_rescan.py::test_a_model_name_only_in_a_speaker_label_is_counted_but_kept_by_default`·`::test_the_label_only_check_strips_only_the_surface_when_enabled`·`::test_a_model_name_cited_only_inside_a_longer_word_is_counted_like_a_label_only_name`·`::test_a_name_found_only_because_the_universe_grew_is_flagged_as_growth`·`::test_a_speaker_name_new_to_the_episode_is_not_flagged_as_universe_growth`·`::test_the_universe_is_frozen_to_the_old_surfaces_by_default`·`::test_deterministic_preview_flags_follow_the_ending_anchored_preview_start`·`::test_a_legacy_scan_row_left_as_model_evidence_is_treated_as_deterministic` |
| 쓰기는 전 회차 계산이 끝난 뒤다(계산 도중 실패하면 아무것도 안 쓰인다) — 진입점은 보고(요약·JSON, 쓰기 계획 포함)를 먼저 남기고 쓰며, 쓴 회차를 그때그때 찍고 `--json-out` 파일의 쓰기 진행도 회차마다 고친다(쓰기 도중 끊겨도 계획 보고가 남는다) · 쓰기 직전마다 잡을 다시 확인해 들어오면 그 회차부터 멈추고(종료 3), 계산 뒤 활성 버전이 바뀐 회차는 덮지 않고 건너뛴다 · 표기 우주는 `--include-universe-growth`를 줄 때만 넓힌다 | `tests/test_subtitle_rescan.py::test_a_failure_while_computing_writes_nothing`·`::test_writing_stops_at_the_episode_where_a_job_appears`·`::test_an_episode_changed_after_the_computation_is_not_overwritten` · `tests/test_rescan_cli.py::test_write_replaces_the_changed_episode`·`::test_write_stops_when_a_job_appears_after_the_computation`·`::test_a_crash_while_writing_still_leaves_the_planned_report`·`::test_json_out_in_write_mode_records_each_written_episode`·`::test_the_universe_is_frozen_unless_growth_is_asked_for` |
| 근거 초기화 쓰기는 dry-run이 보인 저장 공개 회차를 `--expect-reveal-start`로 함께 줘야 하고(없으면 인자 오류), 쓰기 문장이 그 값을 다시 확인해 그사이 바뀐 행은 비우지 않는다(PG도 같다) · 자막 근거가 사라진 자막 단독 모양의 행은 다음 잡이 다시 계산하지 않아 비워도 그대로라 거부하고, 로스터 행임을 확인하는 명시 옵션으로만 진행한다(병기가 있는 로스터 모양 행은 그대로 비운다) · 정책 모의는 그런 행을 「그대로 남을 행」으로 갈라 초기화 명령 줄 대신 확인 SQL에 싣고, 명령 줄의 이름 키는 셸 인용한다 · 모의·지금 자막 근거 계산은 정책 계산처럼 레지스트리 표면의 자막 근거를 뺀다 | `tests/test_rescan_cli.py::test_reset_write_needs_the_expected_reveal_start`·`::test_reset_write_rechecks_the_expected_reveal_in_the_update_itself`·`::test_reset_refuses_a_standalone_subtitle_row_left_without_subtitle_evidence`·`::test_reset_clears_a_roster_shaped_row_even_without_subtitle_evidence` · `tests/contract/test_pg_pipeline_stores.py::test_process_reset_reveal_basis_clears_only_a_subtitle_basis_and_keeps_the_row` · `tests/test_rescan_impact.py::test_policy_simulation_marks_a_standalone_subtitle_row_left_without_evidence_as_stranded`·`::test_policy_simulation_leaves_subtitle_evidence_on_a_registry_surface_out`·`::test_a_stranded_row_gets_no_reset_command_line_and_a_name_key_is_shell_quoted`·`::test_subtitle_reveal_of_skips_a_registry_surface_like_the_policy_does` |
| 회차 사실 근거 축 열(마이그레이션 0178)이 없는 DB면 잡 조립도 재처리·근거 초기화 조립과 같이 시작 전에 끊는다 — 모델을 부른 뒤 적재에서 깨져 회차가 격리되고 호출을 다시 사는 일이 없다 | `tests/test_production_provider.py::test_assembly_refuses_a_database_without_the_fact_evidence_column` · `tests/contract/test_pg_pipeline_stores.py::test_subtitle_rescan_write_switches_versions_in_pg_and_keeps_the_old_rows` |
| 작품 단위 영향 — 바뀐 회차의 옛 배치만 새 배치로 바꾼 뒤의 표기별 첫 공개 이동(예고는 다음 화) · 저장 정책 행 기준 자막 축 모의(앞당겨짐·단조 병합에 막힘·다시 계산·다른 근거가 더 일러 영향 없음·새 자막 행, 레지스트리·수동 행 제외) · 옛 버전을 참조한 보강 후보와 그중 안전 재판정 대기 · 라틴·한글 표기 변화만 레지스트리 민감 · JSON·한국어 요약·확인 SQL(작은따옴표 이스케이프, 정책 행이 없으면 대조 SQL) | `tests/test_rescan_impact.py::test_facts_after_rescan_swaps_only_the_old_batch_of_changed_episodes`·`::test_reveal_moves_classify_earlier_later_new_and_gone_with_previews_counted_next_episode`·`::test_policy_simulation_sorts_rows_by_what_the_next_job_does_with_them`·`::test_policy_simulation_does_not_lower_a_row_already_earlier_than_the_new_evidence`·`::test_candidates_referencing_a_replaced_version_are_counted_with_the_blocked_rejudges`·`::test_only_latin_or_hangul_surface_changes_are_registry_sensitive`·`::test_the_report_is_json_with_counts_moves_simulation_and_breakage`·`::test_without_policy_rows_the_report_falls_back_to_a_read_only_sql_check`·`::test_the_summary_names_the_moves_in_korean`·`::test_sql_literals_escape_single_quotes` |
| 진입점은 기본 dry-run이고(`--dry-run` 명시도 같다) `--write`와 함께 쓸 수 없으며, 그 작품의 잡이 대기·실행 중이면 쓰기를 거부한다(dry-run은 허용) · 회차 구간 형식 검증 · `--json-out` · 옵션 전달 · 출력에 자막 원문이 없다 · 자막 어댑터는 같은 선택 규칙의 파일과 그 이름을 함께 준다 | `tests/test_rescan_cli.py::test_the_default_run_is_a_dry_run_that_writes_nothing`·`::test_an_explicit_dry_run_flag_is_the_same_as_the_default`·`::test_write_replaces_the_changed_episode`·`::test_dry_run_and_write_cannot_be_combined`·`::test_write_is_refused_while_a_job_of_the_anime_is_queued_or_running`·`::test_a_dry_run_is_allowed_while_a_job_is_running`·`::test_a_malformed_episode_range_is_rejected`·`::test_parse_episode_range_reads_both_ends_inclusive`·`::test_json_out_writes_the_report_to_a_file`·`::test_options_reach_the_rescan` |
| 근거 초기화 명령은 이름을 명시한 정책 행 하나의 근거 열만 비운다(행·회차·표면 유지, 지우지 않음) — 기본 dry-run이고, 행과 지금 활성 자막 사실로 다시 계산한 자막 근거를 보이며, 레지스트리·수동 행·기대 회차 불일치·없는 행은 거부하고, 자막 근거가 아닌 행은 비울 것이 없다고 끝내며, 잡이 대기·실행 중이면 쓰지 않고, 비워도 늦춰지지 않을 때는 경고한다 · PG에서도 자막 근거 행만 비운다 · 재처리 요약은 막힌 행마다 이 명령 줄을 낸다 | `tests/test_rescan_cli.py::test_reset_dry_run_shows_the_row_and_the_current_subtitle_reveal_without_writing`·`::test_reset_write_clears_only_the_basis_and_a_second_run_has_nothing_to_do`·`::test_reset_refuses_registry_and_manual_rows`·`::test_reset_refuses_when_the_stored_reveal_is_not_the_expected_one`·`::test_reset_of_a_missing_row_is_refused`·`::test_reset_write_is_refused_while_a_job_is_running`·`::test_reset_warns_when_the_subtitle_evidence_would_not_move_the_row_later`·`::test_reset_needs_an_explicit_name_key` · `tests/contract/test_pg_pipeline_stores.py::test_process_reset_reveal_basis_clears_only_a_subtitle_basis_and_keeps_the_row` · `tests/test_rescan_impact.py::test_a_blocked_row_comes_with_the_reset_command_line`·`::test_subtitle_reveal_of_reads_the_row_surfaces_like_the_policy_does` |
| (선택) 재처리도 파생과 같은 경계 함수로 엔딩 뒤 구간을 잘라 결정적 사실에서 뺀다 — 그 구간에 줄 번호가 걸린 모델 사실은 남기고 세기만 하며, 엔딩 뒤를 잘라 넘긴 파생이 기록한 앞부분 줄 수로도 같은 파일을 알아본다 | `tests/test_subtitle_rescan.py::test_the_post_ending_tail_leaves_the_deterministic_facts_and_is_counted_for_model_facts`·`::test_a_fresh_derive_that_cut_the_tail_is_proven_by_its_body_line_count` |

### 엔딩곡 위치 — 줄 목록만으로 엔딩을 잡고, SDH/CC 트랙의 예고 판별을 그 위치에 맞춘다 (`pipeline/subtitle/{ending,preview,derive}.py`)

| 단정 | 결정적 |
|---|---|
| 엔딩 = 마지막 30% ♪ 줄을 끝에서부터 40줄 간격 안으로 묶은 것(닫는 표지로 시작하면 150줄 안의 여는 표지까지, 다른 닫는 표지에서 멈춤) · 곡 모양(여닫음 짝 또는 가사 3줄)이어야 하고 ♪ 홀로·여는 표지만·끝의 ♪ 한 줄·앞 70%의 곡·가사 2줄은 기준점이 아니다 · 끝에 두 곡이면 마지막 곡 · 끝은 첫 닫는 표지(가사형은 마지막 가사 줄)이고 곡 중 대사는 엔딩 뒤 구간이 아니다 · ASS 잔재·공백·괄호는 표지를 가리지 않는다 | `tests/test_subtitle_ending.py::test_a_wrapped_song_in_the_last_30_percent_is_the_ending`·`::test_three_lyric_lines_make_an_ending_without_open_and_close_markers`·`::test_two_lyric_lines_are_not_enough_for_an_ending`·`::test_notes_that_are_not_song_shaped_give_no_anchor`·`::test_notes_before_the_last_30_percent_are_ignored`·`::test_the_last_of_two_songs_more_than_40_lines_apart_is_the_ending`·`::test_a_group_starting_with_a_close_marker_reaches_back_to_its_open_marker`·`::test_the_backtrack_stops_at_another_close_marker`·`::test_the_backtrack_reaches_no_further_than_150_lines`·`::test_ass_residue_spacing_and_parentheses_do_not_hide_the_markers` |
| 끊긴 엔딩 — 여닫음 사이에서 여는 표지가 바로 앞 ♪ 줄과 4줄 이상 떨어져 다시 나오면 엔딩 뒤 구간은 엔딩 시작부터 · 3줄 이내의 반복·가사형 묶음의 되풀이 여는 표지(배경음 표시)는 끊김이 아니다 | `tests/test_subtitle_ending.py::test_a_song_restarted_after_a_break_is_an_interrupted_ending`·`::test_an_open_marker_repeated_within_three_lines_is_not_a_break`·`::test_repeated_open_markers_before_lyrics_are_background_music_not_a_break` |
| derive: 차회 예고 구간의 줄은 등장 근거(화자 표기·이름 언급)에도 들지 않는다 — 엔딩 기준점이 없는 트랙의 꼬리 예고도 같고, 다음 화로 미루지 않는다 | `tests/test_subtitle_derive.py::test_derive_presence_ignores_the_next_episode_preview` |
| 예고 시작(기준점 있을 때) = 엔딩 시작 이후의 표지, 또는 꼬리 안에서 엔딩 시작보다 max(15줄, 전체의 5%) 이내로 앞선 표지 가운데 첫 줄 — 꼬리 안이라도 그보다 앞선 표지·꼬리 밖 표지는 본편 대사 · 기준점이 없으면 종전 꼬리 규칙 | `tests/test_subtitle_preview.py::test_a_marker_after_the_ending_start_opens_the_preview_even_outside_the_tail`·`::test_a_tail_marker_shortly_before_the_ending_is_a_preview`·`::test_a_tail_marker_far_before_the_ending_is_dialogue_not_a_preview`·`::test_the_first_qualifying_marker_wins_over_an_earlier_dialogue_marker`·`::test_a_marker_before_the_tail_is_not_a_preview_even_close_to_the_ending`·`::test_the_near_ending_reach_grows_with_the_file_length` |
| 기준점은 SDH/CC 트랙에만 건다(plain은 곡이 있어도 종전 규칙) · SDH/CC 트랙도 기준점이 없으면 종전 규칙(엔딩 없는 마지막 화의 예고, 묶음이 ♪ 한 줄뿐인 경우) · 예고 끝의 ♪ 한 줄은 기준점도 예고도 옮기지 않는다 | `tests/test_subtitle_ending.py::test_sdh_cc_tracks_gate_the_preview_by_the_ending`·`::test_a_plain_track_keeps_the_tail_rule_even_with_a_song`·`::test_an_sdh_cc_track_without_an_anchor_keeps_the_tail_rule`·`::test_a_lone_note_after_the_preview_does_not_move_the_anchor_or_the_preview`·`::test_a_lone_note_far_after_the_ending_falls_back_to_the_tail_rule` |
| derive: 경계는 한 번 잡아 모든 근거 축에 건다 — SDH/CC 트랙에서 엔딩보다 한참 앞선 꼬리 표지는 예고가 아니고(plain은 종전), 엔딩 시작·끝·끊김·예고 시작 줄을 진단에 남기며 경계만 달라져도 버전이 바뀐다 | `tests/test_subtitle_derive.py::test_derive_keeps_a_dialogue_marker_far_before_the_ending_out_of_the_preview_on_sdh_cc_tracks`·`::test_derive_on_a_plain_track_keeps_the_tail_preview_rule`·`::test_derive_records_the_episode_bounds_in_its_diagnostics`·`::test_derive_version_changes_when_only_the_episode_bounds_change` |
| (선택) 엔딩 뒤 구간(엔딩 끝 다음 줄부터, 끊긴 엔딩은 엔딩 시작부터)을 잘라낸 앞부분 — 줄 번호는 그대로이고 곡 위로 깔린 대사는 남으며, 기준점이 없으면 자르지 않고 엔딩이 마지막 줄이면 빈 구간이다 | `tests/test_subtitle_ending.py::test_the_body_ends_at_the_ending_end_and_keeps_line_numbers`·`::test_an_interrupted_ending_cuts_the_body_from_the_ending_start`·`::test_without_an_anchor_the_body_is_the_whole_file`·`::test_an_ending_on_the_last_line_leaves_an_empty_tail` |
| (선택) derive: 엔딩 뒤 구간은 모델 입력·인용 검증·대사 스캔·화자 표기 집계·후리가나 예외·등장 근거 어디에도 들지 않고 다음 화로 미루지도 않는다 — 곡 위로 깔린 대사는 본편, 끊긴 엔딩은 엔딩 시작부터, 산출량 분모는 모델이 본 줄, 구간 시작·잘라낸 줄 수를 진단에 남기고, 기준점이 없는 트랙은 종전 그대로 | `tests/test_subtitle_derive.py::test_derive_does_not_feed_the_post_ending_tail_to_the_model`·`::test_derive_drops_a_model_fact_cited_from_the_post_ending_tail`·`::test_derive_does_not_scan_a_name_spoken_only_after_the_ending`·`::test_derive_scans_a_name_spoken_over_the_ending_song`·`::test_derive_does_not_count_speaker_labels_after_the_ending`·`::test_derive_does_not_apply_the_furigana_exception_after_the_ending`·`::test_derive_presence_ignores_the_post_ending_tail`·`::test_derive_excludes_an_interrupted_ending_from_its_start`·`::test_derive_keeps_the_post_ending_tail_when_no_ending_is_anchored` |

### 시각 기준 엔딩 — 줄 목록으로 못 잡은 파일에서 자막 큐의 시각·스타일로 엔딩을 잡고, 엔딩 뒤 짧은 블록은 예고처럼 다음 화로 미룬다 (`pipeline/subtitle/{ending,derive,ports}.py`·`adapters/{http_subtitle,subs}.py`)

| 단정 | 결정적 |
|---|---|
| 대사 공백 70–135초가 파일 길이 72% 이후에 시작하고 시작 뒤 대사가 25% 이하면 엔딩(엔딩에 줄이 없으면 끝 = 시작 − 1) · 엔딩 뒤 블록은 잘라내지 않고 예고 시작을 그 첫 줄로 당긴다 · SDH/CC 트랙도 줄 목록 기준점이 없으면 시각으로 · 줄 목록 기준점이 있으면 큐는 무시(plain은 줄 목록 단계를 안 쓴다) · 큐가 없으면 종전 그대로 | `tests/test_subtitle_ending.py::test_a_long_late_silence_is_a_timed_ending_whose_short_tail_goes_to_the_next_episode`·`::test_an_sdh_cc_track_without_a_song_anchor_falls_back_to_the_timed_ending`·`::test_the_line_list_anchor_wins_on_sdh_cc_tracks_and_the_cues_are_ignored`·`::test_without_cues_nothing_changes` |
| 경계 — 대사 공백 69초 거부·70초 허용·135초 허용·136초 거부 · 시작 72% 허용·71% 거부 · 시작 뒤 대사 25% 이하 · 엔딩 뒤 블록은 30초·15줄까지 허용하고 31초·16줄은 기준점 없음 | `tests/test_subtitle_ending.py::test_the_dialogue_silence_must_last_70_to_135_seconds`·`::test_the_ending_must_start_in_the_last_28_percent_of_the_file`·`::test_an_ending_candidate_needs_at_most_a_quarter_of_the_dialogue_after_its_start`·`::test_the_post_ending_block_is_capped_at_30_seconds_and_15_lines` |
| 거짓 기준점 대신 종전 동작 — 무대사 장면 뒤 본편 60줄(상한) · 마지막 화의 66초 침묵(하한) · 공백 없는 마지막 화 · 마지막 장면 위로 깔린 엔딩(꼬리 표지 규칙 그대로) · 끊긴 엔딩 뒤 43초 티저(상한) · 언어별 대사 블록이 따로 몰린 이중 언어 ASS(줄 번호로 못 가름) · 엔딩 뒤 블록 첫 줄 뒤(파일 순서)에 본편 시각의 화면 표기를 몰아 둔 ASS(엔딩 뒤 시각의 표기만 있으면 그대로 기준점) · 100줄·10분 미만·시각 없는 줄·큐 길이 불일치 | `tests/test_subtitle_ending.py::test_a_dramatic_silence_followed_by_more_story_is_not_an_ending`·`::test_a_silence_shorter_than_70_seconds_before_the_closing_lines_of_a_finale_is_not_an_ending`·`::test_a_finale_without_a_silence_has_no_timed_ending`·`::test_an_ending_sung_over_the_last_scene_leaves_no_silence_and_keeps_the_tail_rule`·`::test_an_interrupted_ending_with_a_43_second_teaser_after_it_is_left_alone`·`::test_a_bilingual_ass_with_one_dialogue_block_per_language_cannot_be_cut_by_line_number`·`::test_body_time_signs_listed_after_the_tail_leave_the_timed_ending_out`·`::test_signs_listed_after_the_tail_but_shown_after_the_ending_keep_the_timed_ending`·`::test_files_the_timed_rule_cannot_judge_get_no_timed_ending` |
| 후보·줄 나누기 — 늦은 공백이 둘이면 늦은 쪽(앞은 삽입곡) · 엔딩 스타일 묶음이 더 늦은 공백보다 우선 · 엔딩 스타일 이름은 ED·ED1·ED-JP·ED_JP·Ending(Speed·Edward·Default 아님)이고 화자(Name) 칸은 보지 않는다(등장인물 「Ed」의 대사는 대사) · 노래 이벤트를 파일 앞에 몰아 둔 ASS도 시각순으로 읽는다 · 파일 앞에 놓였지만 엔딩 무렵에 뜨는 10줄 이하(스타일 없는 SRT의 머리 크레딧)는 대사로 세지 않는다(머리가 아니거나 10줄을 넘으면 종전대로) · 카라오케 가사·화면 표기 줄은 공백을 깨지 않는다 · SRT 한 큐에서 가사 ♪ 뒤 둘째 줄은 노래, ♪ 앞 화자 표기 줄은 대사 · 엔딩 뒤 대사가 없으면 미룰 것이 없다 · 미룬 블록과 표지 예고 가운데 이른 쪽이 예고 시작 | `tests/test_subtitle_ending.py::test_of_two_late_silences_the_later_one_is_the_ending`·`::test_an_ending_styled_cluster_wins_over_a_later_silence`·`::test_only_an_ending_style_name_makes_an_ending_cluster`·`::test_a_character_named_like_an_ending_style_in_the_name_field_is_still_dialogue`·`::test_ass_ending_events_listed_before_the_dialogue_are_read_in_time_order`·`::test_credit_lines_listed_first_but_shown_at_the_end_do_not_block_the_timed_ending`·`::test_more_than_ten_late_lines_at_the_head_are_not_taken_for_credits`·`::test_late_lines_count_as_credits_only_when_they_lead_the_file`·`::test_karaoke_lyrics_and_credit_signs_inside_the_ending_do_not_break_the_silence`·`::test_a_lyric_continuation_line_is_song_but_a_speaker_label_before_the_note_stays_dialogue`·`::test_a_silent_ending_at_the_end_of_the_file_leaves_nothing_to_defer`·`::test_the_deferred_tail_and_a_preview_marker_take_the_earlier_start` |
| 줄거리 입력 전용 긴 꼬리 엔딩 — 2단계가 엔딩 뒤 블록 상한으로 버린 엔딩을 상한 없이 다시 잡되 공백·엔딩 묶음 80초 이상(79초 거부)·시작 80% 이후만 · 2단계가 받은 파일·후보 없는 파일은 None | `tests/test_subtitle_ending.py::test_long_tail_ending_takes_a_song_length_silence_whose_c_part_is_beyond_the_cap`·`::test_long_tail_ending_needs_a_silence_as_long_as_an_ending_song`·`::test_long_tail_ending_needs_the_ending_in_the_last_fifth_of_the_file`·`::test_long_tail_ending_leaves_files_the_capped_rule_already_anchors_to_episode_bounds`·`::test_long_tail_ending_without_cues_or_a_candidate_is_none` |
| derive: 미룬 엔딩 뒤 블록 — 그 안의 이름은 다음 화 예고 사실(모델은 그 줄을 보고 산출량 분모는 파일 전체), 그 줄을 인용한 모델 사실도 예고, 화자 표기 집계·등장 근거에서 빠짐, 진단에 엔딩 단계·예고 시작이 남고 잘라낸 줄은 0 · 큐 없는 같은 파일은 종전대로 그 회차 근거 | `tests/test_subtitle_derive.py::test_derive_defers_a_name_spoken_after_a_timed_ending_to_the_next_episode`·`::test_derive_marks_a_model_fact_cited_from_a_deferred_timed_tail_as_preview`·`::test_derive_does_not_count_speaker_labels_in_a_deferred_timed_tail`·`::test_derive_presence_ignores_a_deferred_timed_tail`·`::test_derive_without_cues_keeps_the_tail_of_the_same_plain_file_as_this_episode` |
| 재처리: 같은 경계 함수로 — 뒤 블록의 대사 스캔 사실은 예고로 바뀌고, 모델 사실의 예고 판정은 그대로 두고 어긋난 수만 센다 · 잘라내지 않으므로 파일 전체 줄 수로 같은 파일을 증명한다 | `tests/test_subtitle_rescan.py::test_a_timed_ending_defers_the_tail_scan_facts_and_leaves_the_model_facts_as_they_were` |

### 자막 화자 표기 근거 — 대사 스캔은 표기를 뗀 줄, 화자 표기는 같은 회차 규칙으로 따로 센다 (`pipeline/subtitle/{name_scan,speaker_reveal,derive,enums,records,store_pg}.py`·`migrations/0178`)

| 단정 | 결정적 |
|---|---|
| 사실 근거 축 열은 기본값 `model`로 멱등 추가되고, DDL 어휘가 코드 enum과 같으며, 옛 스캔 행은 고정 문구 안 표기가 그 행의 이름 표기와 같을 때만 `scan_mention` 표시된다(재처리가 옛 스캔 행을 알아보는 판정과 같은 조건 — PG에서 그 문장을 돌려 확인) | `tests/test_migration_subtitle_fact_evidence.py::test_evidence_column_is_added_idempotently_with_a_model_default`·`::test_evidence_vocabulary_in_the_ddl_matches_the_code_enum`·`::test_check_constraint_is_reapplicable`·`::test_old_scan_rows_are_marked_by_their_fixed_phrase_only`·`::test_backfill_phrase_matches_the_phrase_the_scan_writes` · `tests/contract/test_pg_pipeline_stores.py::test_subtitle_fact_evidence_backfill_marks_only_rows_whose_phrase_names_their_own_surface` |
| 근거 축은 PG에 왕복하고 명시 안 한 경로는 모델로 남으며, 어휘 밖 값은 거부된다 | `tests/contract/test_pg_pipeline_stores.py::test_subtitle_fact_evidence_round_trips_and_defaults_to_model`·`::test_subtitle_fact_rejects_an_unknown_evidence_kind` |
| 화자 표기는 줄 머리 ASS 위치 지정 잔재 뒤에서도, 화자를 바꾸는 줄 머리 대시(「-(ハナコ)」) 뒤에서도 읽히고, 후리가나 표기는 이름 부분만 표기로 쓴다(읽기는 가나·공백만 — 한자 괄호는 표기 아님), 표기 없는 잔재 줄은 손대지 않는다 | `tests/test_subtitle_name_scan.py::test_a_speaker_label_behind_ass_override_residue_is_read_and_stripped`·`::test_a_label_after_a_speaker_change_dash_is_read_and_stripped`·`::test_a_furigana_label_yields_only_the_name_part`·`::test_a_nested_parenthesis_that_is_not_a_kana_reading_is_not_a_label`·`::test_a_plain_label_keeps_its_previous_reading` · `tests/test_subtitle_presence.py::test_furigana_and_ass_residue_labels_are_read_as_speakers` |
| 화자 표기는 읽기가 여러 군데 낀 꼴(이름은 읽기를 모두 뺀 나머지)·콜론형(콜론까지만 떼고 반각 가나는 전각으로)·두 줄로 끊긴 꼴(앞 줄 번호로 한 번만 세고 두 줄 모두에서 뗀다)도 읽는다 — 종전 꼴로 읽히는 줄은 그대로이고, 닫는 다음 줄이 없는 여는 괄호는 표기가 아니며, 인용 줄 하나의 대사 부분은 전 줄을 뗀 결과와 같다 · 세 꼴은 같은 화자 표기 규칙(2줄·후리가나 예외)을 따르고 등장 근거에서도 화자로 읽힌다 · derive는 그 안의 이름을 대사로 훑지 않고 끊긴 표기 뒷줄에만 이름이 있는 모델 사실의 표기를 비우며, 재처리는 끊긴 표기의 화자 근거를 앞 줄 번호로 증명한다 · 읽기가 여러 군데 낀 꼴은 읽기를 뺀 나머지가 표기 꼴(24자 이하·문장부호 없음·명사로 끝나거나 「〜の」 뒤가 조사·계사 없는 묘사이거나 성 + 히라가나 이름)일 때만 표기이고 괄호 독백은 대사로 남는다(한자 + 히라가나 두 덩어리는 종전 꼴처럼 표기) | `tests/test_subtitle_name_scan.py::test_a_label_with_readings_on_several_parts_yields_the_name_without_any_reading`·`::test_a_label_with_readings_keeps_names_and_noun_descriptions`·`::test_a_parenthesised_monologue_with_a_reading_is_not_a_label`·`::test_a_two_run_kanji_and_hiragana_parenthesis_stays_a_label_like_the_plain_form`·`::test_a_colon_label_is_read_up_to_the_colon_with_halfwidth_kana_folded`·`::test_a_closed_label_with_a_colon_inside_keeps_its_previous_reading`·`::test_a_label_broken_across_two_lines_is_read_once_and_stripped_from_both_lines`·`::test_an_open_parenthesis_without_a_closing_next_line_is_not_a_label`·`::test_dialogue_line_matches_the_stripped_list_on_every_line` · `tests/test_subtitle_speaker_reveal.py::test_a_label_with_readings_on_several_parts_counts_once_as_a_furigana_full_name`·`::test_a_label_broken_across_two_lines_counts_as_one_label_line`·`::test_colon_labels_follow_the_same_two_line_rule` · `tests/test_subtitle_presence.py::test_reading_colon_and_broken_labels_are_read_as_speakers_not_mentions` · `tests/test_subtitle_derive.py::test_derive_does_not_scan_names_inside_reading_colon_or_broken_labels_as_dialogue`·`::test_derive_strips_a_model_surface_named_only_in_the_closing_half_of_a_broken_label` · `tests/test_subtitle_rescan.py::test_a_fresh_speaker_fact_from_a_broken_label_is_proven_and_unchanged` |
| 화자 표기 근거 = 원어 전체명·라틴 전체명·원어 조각(2자 이상)과 정확 일치 + 로스터에서 유일 + 정체 별칭 아님 + 같은 회차 2줄(처음 두 줄이 앵커) — 1줄·회차 간 이월·공유 조각·정체 별칭 표기·서술/호칭/합성 표기는 근거가 아니고, 표기는 쓰인 그대로 남으며, 본편 밖 구간(`cutoff` 이후) 표기는 세지 않고, 출연 목록이 없으면 아무것도 세지 않는다 | `tests/test_subtitle_speaker_reveal.py::test_a_single_label_line_in_an_episode_is_not_evidence`·`::test_two_label_lines_in_the_same_episode_are_evidence_with_the_first_two_lines`·`::test_labels_do_not_carry_over_between_episodes`·`::test_a_fragment_shared_by_two_characters_is_not_evidence`·`::test_a_label_equal_to_a_spoiler_alias_is_not_evidence`·`::test_the_surface_is_the_label_as_written_not_the_roster_name`·`::test_a_latin_full_name_label_is_matched_case_and_space_insensitively`·`::test_descriptive_titled_and_composite_labels_are_not_evidence`·`::test_a_label_behind_ass_override_residue_is_read`·`::test_labels_from_the_cutoff_line_onward_are_not_counted`·`::test_without_a_cast_nothing_is_evidence`·`::test_reveals_are_ordered_by_first_line_then_surface` |
| 후리가나 표기의 이름 부분이 그 인물의 원어 전체명(3자 이상·유일·정체 별칭 아님)이면 1줄로도 근거 — 읽기 없는 표기·짧은 이름·이름 조각·정체 별칭은 아님 | `tests/test_subtitle_speaker_reveal.py::test_a_furigana_label_counts_on_one_line_when_it_is_the_native_full_name`·`::test_the_furigana_exception_needs_the_full_name_three_chars_and_a_reading`·`::test_the_furigana_exception_does_not_apply_to_a_spoiler_alias` |
| 표기가 그 회차 본편에 1줄뿐이어도 같은 회차 본편 대사(표기를 뗀 줄)에 그 표기가 낱말 경계를 지키며 나오면(2자 이상) 근거이고 앵커는 표기 줄 하나다 — 더 긴 낱말 안의 같은 글자열·본편 밖 구간의 대사는 확인이 아니며, 공유 조각·정체 별칭·역할명·한 글자 표기는 대사에 불려도 근거가 아니다 | `tests/test_subtitle_speaker_reveal.py::test_a_single_label_line_counts_when_the_same_episode_dialogue_calls_the_name`·`::test_a_single_label_line_does_not_count_when_the_name_only_hits_inside_a_longer_word`·`::test_dialogue_after_the_cutoff_does_not_confirm_a_single_label_line`·`::test_the_dialogue_confirmation_keeps_the_other_label_conditions` |
| 이름 조각 낱말 경계 — 가타카나 조각은 앞뒤가 가타카나가 아니어야 하고(물결표 덩어리는 건너 보되 뒤가 가타카나면 늘인 낱말), 뒤가 한자면 직함일 때만·히라가나면 조사·계사·호칭일 때만 받는다 · 2자 한자 조각은 뒤가 줄 끝·문장부호·조사·호칭·가타카나일 때만, 3자 이상은 뒤가 한자가 아니거나 직함일 때만, 앞이 한자면 안 받는다 · 히라가나 조각은 앞이 히라가나·한자면 안 받는다 · 두 글자 히라가나 이름과 한자 추정 조각은 바로 뒤에 인칭 호칭이 붙은 자리만 받는다 · 엄격 매처가 잡던 진짜 호명(じゃ·なら·まで 같은 조사, 친족 호칭, 조각 쪽이 떼어 내는 직함 낱말 전부, 首相, 무리 낱말 班·一派, 라틴 표기)은 받고 한 글자 직함은 뒤 한자 덩어리 전체가 그 낱말일 때만(「王国」 아님) · 뒤에 숫자와 단위(가타카나 두 글자 이상·%)가 붙으면 분량이라 안 받고 셈말 한자(「1人」·「2等兵」·「3ヶ月」)는 받는다 · 흔한 가타카나 낱말이 곧 이름(「キング」)이면 앞 한자는 합성어라 안 받고 다른 가타카나 이름은 앞 한자를 막지 않는다 · 전체 표기 스캔도 가타카나 한 낱말 표기가 그런 자리로만 나온 줄은 세지 않고 뒤 줄에서 다시 찾는다 · 동사·형용사 끝 모양인 세 글자 이상 히라가나 이름(「わたる」·「しのぶ」, 「う」로 끝나는 장음 이름은 아님)은 경계 검사에 더해 뒤가 줄 끝·문장부호·공백·호칭·직함인 자리만 받는다(「この橋 わたるか」 아님) | `tests/test_subtitle_name_boundary.py::test_katakana_fragments_need_word_boundaries`·`::test_kanji_fragments_need_word_boundaries`·`::test_hiragana_fragments_need_word_boundaries`·`::test_genuine_calls_that_the_strict_matcher_caught_also_pass_the_boundary_check`·`::test_every_title_word_cut_off_by_the_fragment_builder_counts_as_a_title_after_a_name`·`::test_a_two_character_hiragana_name_counts_only_right_before_a_personal_honorific`·`::test_a_guessed_kanji_part_counts_only_right_before_a_personal_honorific`·`::test_a_name_followed_by_a_number_and_a_unit_is_a_quantity_not_a_call`·`::test_a_common_katakana_word_name_right_after_kanji_is_a_compound_not_a_call`·`::test_compound_only_flags_lines_where_a_katakana_name_is_only_part_of_a_longer_word`·`::test_verb_like_kana_spots_hiragana_names_shaped_like_verbs_or_adjectives`·`::test_a_verb_shaped_hiragana_name_counts_only_where_it_stands_alone`·`tests/test_subtitle_name_scan.py::test_scan_skips_lines_where_a_katakana_name_is_only_part_of_a_longer_word` |
| derive: 대사 스캔은 화자 표기를 뗀 줄을 훑고(잔재 뒤 표기 포함), 화자 표기 근거는 `scan_speaker`·대사 스캔은 `scan_mention`·모델은 `model`로 실리며, 같은 이름의 본편 대사 근거가 있으면 화자 근거는 빠지고 대사 근거가 예고 구간뿐이면 남는다 · 예고 구간 표기는 세지 않고 다음 화로 이월하지 않는다 · 후리가나 1줄 예외 · 출연 목록 읽기가 없는 포트는 화자 근거 없이 돈다 | `tests/test_subtitle_derive.py::test_derive_does_not_open_a_name_from_a_single_speaker_label_line`·`::test_derive_persists_two_speaker_label_lines_as_speaker_evidence`·`::test_derive_dialogue_mention_supersedes_the_speaker_label_for_the_same_name`·`::test_derive_keeps_body_speaker_evidence_when_the_spoken_name_is_only_in_the_preview`·`::test_derive_does_not_count_speaker_labels_inside_the_preview`·`::test_derive_speaker_labels_do_not_carry_over_to_the_next_episode`·`::test_derive_counts_a_furigana_full_name_label_on_a_single_line`·`::test_derive_does_not_scan_a_label_behind_ass_residue_as_dialogue`·`::test_derive_skips_speaker_evidence_when_the_name_port_has_no_cast_reader` |
| derive: 모델 이름 공개 사실의 표기가 검증된 줄의 대사 부분(화자 표기를 뗀 줄)에 대사 스캔과 같은 판정(엄격 매처 + 더 긴 말의 일부로만 쓰인 가타카나 낱말 제외)으로 없으면 표기·언어 태그만 비우고 서술은 남기며 그 수를 진단에 남긴다 · 화자 근거만 달라져도 버전이 바뀐다 | `tests/test_subtitle_derive.py::test_derive_strips_the_surface_of_a_model_fact_named_only_in_a_speaker_label`·`::test_derive_keeps_the_surface_of_a_model_fact_named_in_the_dialogue`·`::test_derive_strips_a_model_surface_cited_only_inside_a_longer_word`·`::test_spoken_in_matches_the_deterministic_scan_on_compound_words`·`::test_derive_version_changes_when_only_the_speaker_evidence_changes` |
| (선택) 역할명 표기(등장 근거의 일반명사 화자 표기·조사 「の」로 이은 서술 이름·끝이 A·B·C나 숫자인 배역 번호)는 근거가 아니다 — 히라가나 이름 안의 「の」(「このみ」)·소문자로 끝나는 라틴 이름·이니셜은 이름으로 남는다 | `tests/test_subtitle_speaker_reveal.py::test_role_name_characters_are_not_label_evidence`·`::test_names_that_only_look_like_role_names_stay_evidence` |

### 대사 이름 조각 — 성·이름 한쪽 호명을 경계 검사로 훑고, 확인된 조각은 회차별로 남긴다 (`pipeline/subtitle/{name_fragments,records,derive,rescan,store,store_memory,store_pg}.py`·`pipeline/{rescan_impact,rescan_cli,production}.py`·`migrations/0179`)

| 단정 | 결정적 |
|---|---|
| 조각의 출처 — 구분자 조각은 첫·끝 토큰만, 문자 경계 분할은 [한자][가나]의 가나가 라틴명 첫 토큰과 같을 때만(역할 설명·「パン屋」는 안 나눈다), [가나][직함]·[한자][호칭]은 이름 부분만, 별명은 라틴명 안에 자음 골격이 있는 가나 별칭만 · 두 글자 원어 전체명(전체 표기 스캔이 짧은 CJK로 빼는 이름)은 조각 자격을 갖추면 경계 검사로(히라가나 두 글자는 호칭 앞에서만) — 일반명사·직함·정체 별칭 토큰·공유 이름은 아니다 · 원어명이 일본어가 아닌 인물(한국어 원작)은 일반 별칭의 일본어 이름을 원어명 자리에 둔 행으로 같은 출처 규칙을 걸고(라틴명은 병기된 라틴 표기) 별칭 전체는 경계 검사로 찾는다 — 히라가나 별칭도 경계 검사(동사 모양이면 끊어 쓴 자리만 — 원어명에서 나온 히라가나 조각도 같다), 별칭의 [가나][직함]은 가르지 않고(「アリ王」의 「アリ」), 정체 별칭·정체 별칭 토큰과 같은 별칭(조각 재료까지)·나눠 가진 성·「の」 서술 별칭·원어명이 일본어이거나 비어 있는 인물의 별칭은 쓰지 않는다 | `tests/test_subtitle_name_fragments.py::test_separator_fragments_use_the_first_and_last_tokens_only`·`::test_a_script_boundary_split_needs_the_kana_part_to_spell_the_first_latin_token`·`::test_kana_with_a_title_and_kanji_with_an_honorific_keep_only_the_name_part`·`::test_a_kana_nickname_counts_only_when_it_spells_a_piece_of_the_latin_name`·`::test_a_two_character_native_name_is_scanned_with_the_boundary_check`·`::test_a_two_character_native_name_needs_the_fragment_qualifications`·`::test_a_hangul_native_person_is_found_by_the_japanese_name_in_a_regular_alias`·`::test_a_hiragana_alias_keeps_the_boundary_check`·`::test_spoiler_aliases_are_never_used_for_a_hangul_native_person`·`::test_a_japanese_alias_surname_shared_by_two_people_is_not_a_fragment`·`::test_aliases_of_a_japanese_native_person_and_descriptive_aliases_are_not_names`·`::test_a_verb_shaped_hiragana_alias_counts_only_where_it_stands_alone`·`::test_a_verb_shaped_hiragana_given_name_is_narrowed_for_japanese_native_people_too`·`::test_aliases_of_a_person_without_a_native_name_are_not_names`·`::test_a_kana_head_is_not_split_off_a_titled_alias` |
| 조각 자격 — 두 사람이 나눠 가진 성(다른 사람 한자 성명의 앞·뒷부분 포함)·정체 별칭 토큰은 조각이 아니고, 역할명 항목(친족어로 끝나는 서술 이름 포함)은 조각을 내지도 나눠 갖지도 않으며, 히라가나 이름 안의 「の」는 역할명이 아니다 · 직업·역할 낱말(「補助監督」의 「監督」·「女子学生」·구분자로 가른 「芸人」)과 가타카나 직함(ドクター·キング)은 조각이 아니고, 직함이 붙은 원어명의 이름 반쪽(「堂島板長」의 「堂島」)은 남는다 | `::test_a_surname_shared_by_two_people_is_not_a_fragment`·`::test_ownership_counts_the_affixes_of_another_persons_kanji_name`·`::test_role_entries_neither_yield_fragments_nor_share_them`·`::test_role_nouns_are_never_fragments_but_the_name_half_of_a_titled_entry_stays`·`::test_katakana_titles_are_never_fragments`·`::test_a_spoiler_alias_token_is_never_a_fragment`·`::test_names_with_a_hiragana_no_inside_stay_people` |
| 두 글자 히라가나 이름과 한자 추정 조각은 호칭 앞에서만 · 읽기가 라틴명 토큰과 같은 읽기 병기(표기 안 포함)와 구분자를 넣어 쓴 줄이 조각을 확인하고, 확인된 조각은 그 회차부터 경계 검사로 찾으며, 지금 출연 목록으로 그 인물이 가질 수 없는 확인은 버린다 | `::test_a_two_character_hiragana_given_name_is_matched_only_before_an_honorific`·`::test_a_guessed_kanji_part_is_matched_only_before_an_honorific`·`::test_a_reading_that_spells_a_latin_token_confirms_a_kanji_part`·`::test_a_confirmed_part_is_matched_with_the_boundary_check_from_its_episode_on`·`::test_a_confirmation_for_someone_who_cannot_own_the_part_is_ignored`·`::test_a_name_written_with_a_separator_inserted_confirms_both_parts` |
| 조각별 최초 경계 통과 줄을 줄 순으로 내고 표면은 조각 문자열 그대로이며, 전체 표기 스캔에서 뺄 키는 조각이되 전체 이름은 아니다 · 앵커 확인은 어느 찾는 방식이든 통과하면 된다 · 구조로 가른 조각(경계 검사·두 글자 히라가나 이름)은 그 인물의 원어 전체명(공백·구분자를 뺀 꼴 포함)이 경계를 지키며 불린 줄에서도 불린 것이고(조각이 전체명의 앞머리나 끝일 때만), 2|나머지 추정은 아니며, 앵커 확인도 같은 판정을 쓴다 | `::test_scan_reports_the_first_boundary_hit_per_fragment_in_line_order`·`::test_the_surface_is_the_fragment_not_the_full_name`·`::test_scan_keys_hold_fragments_but_not_full_names`·`::test_fragment_hit_checks_a_line_with_any_matching_way`·`::test_a_structural_fragment_counts_on_a_line_that_calls_the_whole_native_name`·`::test_a_spaced_native_name_also_counts_when_the_subtitle_writes_it_without_the_space`·`::test_a_two_character_hiragana_given_name_counts_inside_the_whole_name`·`::test_a_guessed_kanji_part_does_not_count_inside_the_whole_name`·`::test_the_whole_name_route_needs_the_whole_name_to_keep_word_boundaries`·`::test_spoken_accepts_a_fragment_inside_any_whole_native_name_for_anchor_checks` · `tests/test_subtitle_rescan.py::test_a_stored_fragment_fact_inside_a_whole_katakana_name_still_proves_the_same_file` |
| 같은 성 집안의 이름 — 구분자 없는 순한자 원어명(「桐ケ谷紗都子」)은 라틴 성이 같은 인물 전원의 원어명 공통 앞머리(「ヶ」·「ケ」 접음, 2자 이상)를 성으로 떼고 나머지 한자를 그 인물 조각으로 받는다 — 세 글자 이상은 경계 검사, 두 글자는 호칭 앞에서만(「未来」 같은 보통 낱말) · 혼자인 성·라틴 성이 다른 같은 한자·다른 인물 원어명 안에도 있는 나머지는 가르지 않고, 앞머리를 전원에서 재어 이름 첫 글자를 함께 쓰는 부자도 성에서 갈리며(「竈門炭治郎」·「竈門炭十郎」 + 다른 가족), 전원의 라틴 이름이 같은 음절로 시작하는 집안(「花園羽香里」·「花園羽々里」)은 가르지 않는다 · 가나 이름·구분자를 넣은 원어명은 종전 조각 그대로 · 「ヶ」·「ケ」만 다른 성은 한 소유 단위(따로 유일한 조각이 되지 않고 함께 가진 조각) · 조각 찾기·전체명 안 조각·앵커 확인은 두 글자를 접어 견주고 표면은 출연 목록 표기 | `tests/test_subtitle_name_fragments.py::test_a_shared_family_name_splits_off_the_kanji_given_names_of_its_members`·`::test_a_split_given_name_is_found_alone_and_inside_the_whole_name_in_either_ke_spelling`·`::test_a_two_character_split_given_name_is_matched_only_before_an_honorific`·`::test_a_person_alone_in_a_family_gets_no_family_split`·`::test_the_family_prefix_is_measured_over_every_member_so_a_shared_given_initial_stays_given`·`::test_a_family_whose_given_names_all_start_alike_is_not_split`·`::test_a_given_part_inside_another_persons_name_or_a_different_latin_family_is_not_split`·`::test_a_separator_written_family_member_keeps_its_separator_fragments_only`·`::test_ke_spellings_of_one_surname_are_one_owned_unit` · `tests/test_subtitle_name_scan.py::test_scan_treats_the_small_and_large_ke_as_one_letter_and_reports_the_given_surface` |
| derive: 대사에서 불린 이름 조각은 `scan_mention` 사실로 남고(전체 표기 스캔과 같은 근거 축, 진단에 조각 몫을 따로 센다) 더 긴 낱말 안의 같은 글자열은 아니다 · 조각과 같은 정책 표면은 전체 표기 스캔에서 빠져 경계 검사로만 본다 · 읽기 병기가 확인한 조각은 회차별로 남고 다음 회차가 읽는다(앞 회차 확인 없이는 성 두 글자가 조각이 아니다) · 조각 등장만 달라져도 버전이 바뀐다 | `tests/test_subtitle_derive.py::test_derive_persists_a_name_fragment_called_in_the_dialogue_as_scan_evidence`·`::test_derive_does_not_open_a_name_fragment_inside_a_longer_word`·`::test_derive_scans_a_policy_surface_equal_to_a_fragment_only_with_the_boundary_check`·`::test_derive_uses_a_fragment_confirmed_by_a_reading_in_an_earlier_episode`·`::test_derive_version_changes_when_only_a_fragment_sighting_changes` |
| 재처리: 새 규칙의 조각 추가분은 우주 확대가 아니라 조각으로 표시된다 · 다시 계산한 앞 회차의 확인을 뒤 회차에 넘기고, 쓰기는 사실이 그대로여도 확인이 바뀐 회차의 확인을 바꿔 쓰며 dry-run은 쓰지 않는다 · 계산 뒤 다른 쓰기가 바꾼 회차의 확인은 덮지 않고, 그 회차에 지금 저장된 확인이 계산 때와 다르면 그 확인을 읽고 계산한 뒤 회차부터 멈추며(같으면 이어 쓴다) 진입점은 까닭을 따로 알리고 3으로 끝난다 · 막 파생된 회차(조각·확인 포함)는 그대로다 · 진입점 쓰기 결과에 확인 계획·쓴 회차가 남는다 · 보고 행에 조각 여부와 회차별 확인 변화가 실린다 | `tests/test_subtitle_rescan.py::test_a_fragment_found_by_the_new_rule_is_marked_as_a_fragment_not_universe_growth`·`::test_confirmations_from_an_earlier_episode_are_passed_on_and_written`·`::test_a_dry_run_reports_changed_confirmations_without_writing_them`·`::test_confirmations_are_written_even_when_the_facts_of_that_episode_are_unchanged`·`::test_confirmations_of_an_episode_rewritten_after_the_computation_are_not_overwritten`·`::test_writing_stops_after_an_episode_whose_confirmations_changed_after_the_computation`·`::test_writing_goes_on_after_a_rewritten_episode_whose_confirmations_are_the_same`·`::test_rescanning_freshly_derived_episodes_with_fragments_changes_nothing`·`::test_deterministic_preview_flags_follow_the_ending_anchored_preview_start` · `tests/test_rescan_cli.py::test_write_records_the_fragment_confirmations_of_the_episode`·`::test_write_stops_and_says_why_when_an_earlier_episode_changed_its_confirmations`·`::test_write_replaces_the_changed_episode` · `tests/test_rescan_impact.py::test_the_report_is_json_with_counts_moves_simulation_and_breakage` |
| 확인된 조각 표는 멱등 생성되고 키가 (작품·회차·조각·인물)이며 원문 열이 없다 · PG에서 회차별로 통째 교체되고 작품 전량이 회차·조각 순으로 읽힌다 · 조립 전 점검은 0178 열에 더해 0179 표가 없으면 모델을 부르기 전에 끊는다 | `tests/test_migration_subtitle_name_fragment.py::test_name_fragment_table_is_created_idempotently`·`::test_name_fragment_key_is_anime_episode_surface_and_reference`·`::test_name_fragment_table_holds_no_subtitle_text_column` · `tests/contract/test_pg_pipeline_stores.py::test_subtitle_name_fragments_round_trip_and_replace_per_episode`·`::test_subtitle_rescan_write_switches_versions_in_pg_and_keeps_the_old_rows` · `tests/test_production_provider.py::test_assembly_refuses_a_database_without_the_name_fragment_table`·`::test_assembly_refuses_a_database_without_the_fact_evidence_column` |

### 자막 줄거리 프롬프트·관측 마스킹 — 줄거리·재작성·문장 검증 세 콜 (`llm/prompts_synopsis.py`·`llm/observation.py`)

| 단정 | 결정적 |
|---|---|
| 줄거리·재작성·검증 세 문면 어디에도 TMDB 개요 칸·규칙이 없다(TMDB 약관 — AI 입력 금지) | `tests/test_llm_prompts_synopsis.py::test_synopsis_systems_any_call_never_mention_an_overview` |
| 줄거리 스키마는 측정 형태(reasoning 없음) · 세 스키마의 모든 객체는 닫히고 모든 속성이 필수(엄격 모드) | `::test_synopsis_schema_is_the_measured_shape_without_a_reasoning_field`·`::test_every_schema_object_is_closed_and_requires_every_property` |
| 사용자 메시지 — 회차·이름표(함께 가진 표기 표시)·렌더 줄 순서(개요 칸 없음), 빈 이름표는 (none) · 재작성 메시지의 앞부분은 줄거리 메시지와 바이트까지 같고(접두 캐시) 검증기 사유는 잘라 낸 뒤 싣는다 · 모르는 결함 코드·빈 목록은 거부 · 결함 지시는 영어 | `::test_user_message_sections_are_episode_name_table_and_rendered_lines_in_order`·`::test_user_message_empty_name_table_is_marked_none`·`::test_user_message_any_input_has_no_overview_section`·`::test_rewrite_user_keeps_the_synopsis_message_as_its_exact_prefix`·`::test_rewrite_user_clips_the_verifier_note_before_sending_it_back`·`::test_rewrite_user_rejects_an_unknown_defect_code_and_an_empty_list`·`::test_defect_hints_are_english_instructions` |
| 검증 발췌 — 인용 줄 ± 창(인용은 `>`·떨어진 구간은 …)·렌더 밖 인용 번호는 따로 적음 · 검증 메시지는 항목·확인할 고유명사·발췌만 싣고 회차 전체·개요는 싣지 않음 · 빈 목록 거부 · 사유는 가나·한자 16자 이상 연속을 잘라 내고 200자 상한 · 문면 버전은 용도별 콘텐츠 해시 | `::test_excerpt_shows_cited_lines_with_context_and_gap_markers`·`::test_excerpt_names_cited_numbers_that_are_not_rendered`·`::test_verifier_user_carries_items_terms_and_excerpts_but_not_the_whole_episode`·`::test_verifier_user_refuses_an_empty_item_list`·`::test_clip_verifier_reason_cuts_long_japanese_runs_and_caps_the_length`·`::test_prompt_store_versions_are_content_hashes_per_purpose` |
| 세 콜은 마스킹 접두 표에 등재돼 본문(프롬프트·응답)이 레코드에 없고 해시·길이만 남는다 | `tests/test_llm_observation.py::test_subtitle_synopsis_calls_carry_no_bodies_but_keep_digest_and_length` |

### 자막 줄거리 모델 배정·운영 절 — 선택 용도, 자막 사용 작품만 요구 (`orchestration/config.py`·`pipeline/subtitle/synopsis/config.py`·`pipeline/production.py`·`config/*.toml`)

| 단정 | 결정적 |
|---|---|
| 선택 용도(`subtitle_synopsis`·`subtitle_verify`)는 적혀 있으면 스냅샷에 실리고 없으면 없다 · 빈 값·provider 결손/무효·모델 없는 provider·한 모델 두 provider는 거부 | `tests/test_config.py::test_build_snapshot_carries_optional_roles_only_when_written`·`::test_build_snapshot_rejects_a_broken_optional_role` |
| 운영 절 — 전량 명시면 로드, 절 없음은 None(거부 아님), 결손·0·참거짓·실수형 정수·음수·비율 경계·문자열·오타 키는 거부, 문맥 줄 0은 허용 · 조립 결손 목록은 빠진 배정·절을 하나씩 이름 댄다 | `tests/test_subtitle_synopsis_config.py::test_a_complete_section_loads_every_value`·`::test_an_absent_section_is_none_not_a_rejection`·`::test_a_broken_section_is_rejected`·`::test_zero_context_rows_is_allowed`·`::test_an_absent_profile_is_rejected`·`::test_missing_assignment_names_each_absent_piece` |
| 조립 — 자막 사용 작품은 두 배정과 절이 다 있어야 조립하고(결손은 `AssemblyIncomplete`로 빠진 것을 이름 댐) 설정이 수집 설정·파이프라인 설정에 실린다 · 자막 사용이 꺼진 작품은 없어도 종전대로 | `tests/test_production_provider.py::test_registered_use_subtitle_reaches_the_collect_settings`·`::test_a_subtitle_work_is_refused_without_the_synopsis_assignment`·`::test_a_work_without_subtitle_mode_assembles_without_the_synopsis_assignment` |
| 운영 프로파일 — 두 프로파일 모두 줄거리 gpt-6.1-sol(openai)·검증 gemini-3.8-flash(google)·자막 derive 칸 불변·사고 강도 low/low/medium·절 존재 · provider 표는 모델 표와 같은 키 · 선택 용도를 더해도 물질화 제조법·옛 카드 소금 불변 | `tests/test_prod_profile.py::test_the_operational_profile_assigns_the_synopsis_models_and_section`·`::test_the_operational_profile_assigns_a_supported_provider_to_every_role`·`::test_optional_synopsis_roles_leave_the_view_recipe_and_card_salt_alone` |

### 자막 줄거리 저장소 — 판·문장·이름표, 원문 비저장 (`pipeline/subtitle/synopsis/{store,store_memory,store_pg}.py`·`pipeline/production.py`·`migrations/0191`)

| 단정 | 결정적 |
|---|---|
| 원문 비저장 — 버린 문장·검증 사유의 가나·한자 16자 이상 연속은 생성 지점에서 거부, 정리 함수는 이름은 남기고 긴 연속만 자름 · 이름표 원어 표기(출연 목록 유래)는 16자를 넘는 전체명도 받음 | `tests/test_subtitle_synopsis_store.py::test_records_refuse_a_long_japanese_run_anywhere`·`::test_scrub_long_japanese_cuts_runs_of_sixteen_but_keeps_names`·`::test_name_table_entry_keeps_a_long_roster_full_name` |
| accepted 문장은 검증 통과(supported)·근거 줄·본문이 있고 남은 결함이 없다 · 어휘·줄 번호·순번 검사 · 판 규칙(격리 ⇔ 사유·accepted는 트랙·다이제스트·accepted 문장 필수·순번 중복 금지·활성은 accepted뿐) · 격리 판 문장은 전부 dropped(자막 못 받은 격리는 트랙 없이도 됨) · 어휘는 자막 enum을 따름 · 읽는 문장은 accepted만 순번 순 | `::test_an_accepted_sentence_must_be_verified_cited_and_clean`·`::test_sentence_vocabularies_and_line_numbers_are_checked`·`::test_a_record_that_breaks_the_table_rules_is_refused`·`::test_an_isolated_record_carries_only_dropped_sentences`·`::test_vocabularies_follow_the_subtitle_enums`·`::test_accepted_texts_are_in_sequence_order_and_skip_dropped_sentences` |
| 인메모리 — 포트 충족 · accepted 넣기는 판 번호를 올리고 활성을 옮김 · 격리 넣기는 활성을 건드리지 않음 · 상태가 다른 판 거부 · 작품 활성 판 한 번에 읽기 · 같은 판 재실패 시도 수 · 이름표·문장·판정 시각 왕복 | `::test_memory_store_satisfies_the_port`·`::test_put_accepted_numbers_versions_and_moves_the_active_pointer`·`::test_put_isolated_never_touches_the_active_version`·`::test_put_methods_refuse_the_other_status`·`::test_actives_reads_every_episode_of_a_work_once`·`::test_bump_attempt_counts_repeated_failures_of_one_version`·`::test_records_round_trip_their_name_table_and_sentences_unchanged` |
| 활성 내리기 — 아직 활성인 판만 내리고 참(이미 아니면 거짓·그대로) · 판·문장은 남고 활성 판 목록에서 빠짐 · 라이브(`-m pg`)도 같은 의미론 | `::test_deactivate_lowers_only_a_version_that_is_still_active`·`tests/contract/test_pg_subtitle_synopsis_store.py::test_pg_deactivate_lowers_only_a_version_that_is_still_active` |
| 라이브(`-m pg`) — 필드 전량 왕복 · 활성 전환과 옛 판 보존 · 격리 판·시도 수 · 작품 활성 판과 문장 · 레코드 검증을 우회한 쓰기도 표가 막음(사유 없는 격리·검증 안 된 accepted 문장·격리 판 활성·활성 둘) · 판 삭제가 문장을 데려감 | `tests/contract/test_pg_subtitle_synopsis_store.py` |
| DDL — 멱등 생성·판/문장 키·외래 키 연쇄 삭제 · 어휘가 코드와 같음 · 회차당 활성 하나 · accepted 문장 조건(NULL 판정은 거짓) · 자막 텍스트·개요 본문 열 없음 | `tests/test_migration_subtitle_synopsis.py` |
| 조립 — 프로덕션은 PG 저장소를 주입 · 자막 사용 작품은 0191 표가 없는 DB에서 모델을 부르기 전에 끊고, 꺼진 작품은 그 표를 묻지 않음 | `tests/test_production_provider.py::test_production_injects_the_postgres_synopsis_store`·`::test_a_subtitle_work_refuses_a_database_without_the_synopsis_tables` |

### 자막 줄거리 입력 조립 — 꼬리·엔딩곡 가사·복습·단독 화자 표시 줄을 빼고 줄 번호는 그대로 (`pipeline/subtitle/synopsis/inputs.py`)

| 단정 | 결정적 |
|---|---|
| 꼬리 — 경계 함수가 잡은 엔딩 뒤·예고 가운데 이른 줄부터 끝까지 뺀다(예고도 입력에서 아예 뺀다), 엔딩 구간의 가사 줄은 빼고 곡 중 대사는 남김, 남은 줄은 원래 번호 · 엔딩 없이 예고 표지만 있어도 예고를 뺀다 · 경계가 없으면 전 줄 | `tests/test_subtitle_synopsis_inputs.py::test_tail_after_the_ending_and_the_preview_is_cut_but_numbers_stay`·`::test_a_preview_marker_without_an_ending_cuts_the_preview_from_the_input`·`::test_without_any_boundary_every_line_stays` |
| 화자 표시 — 단독 표시 줄은 같은 큐 뒤 대사에 화자를 넘기고 렌더에서 빠짐 · 큐 없는 문서는 소리 설명으로 남김 · 두 줄로 끊긴 괄호는 뒤에 대사가 없으면 두 줄 다 소리 설명, 대사가 있으면 표시로 읽어 NFKC 이름을 넘김 · 곡 표지 줄은 화자 없음 · 표시 순서는 남은 줄 먼저 | `::test_a_standalone_label_line_hands_its_speaker_to_the_same_cue_and_is_not_rendered`·`::test_without_cues_a_label_only_line_is_left_as_a_sound_description`·`::test_a_bracket_broken_over_two_lines_without_speech_stays_a_sound_description`·`::test_a_label_broken_over_two_lines_speaks_through_the_rest_of_the_cue`·`::test_music_lines_carry_no_speaker`·`::test_body_label_order_puts_kept_speakers_first` |
| 오프닝 앞 복습 — 직전 회차 남은 줄과 같은 묶음(일치 2줄 이상)만 뺀다 · 외톨이 일치는 남김 · 오프닝을 못 잡으면 빼지 않음 · 대조 키는 표시·괄호·문장부호를 무시 | `::test_recap_lines_before_the_opening_that_repeat_the_previous_episode_are_dropped`·`::test_a_lone_repeated_line_is_not_a_recap`·`::test_without_an_opening_nothing_is_treated_as_recap`·`::test_recap_norm_ignores_labels_brackets_and_punctuation` |
| 렌더 — 화자 표시는 넘겨받은 이름으로, 소리 설명·곡 표지는 화자 없음, ASS 잔재 제거 · 이름 근거 줄은 꼬리·가사만 비우고 번호 유지 · 다이제스트는 줄 목록 해시(원문 아님, repr에 원문 없음) | `::test_render_lines_names_speakers_and_strips_ass_residue`·`::test_evidence_lines_blank_the_tail_and_ending_song_but_keep_numbering`·`::test_digest_is_a_hash_of_the_parsed_lines_not_the_text` |
| 상한을 넘는 엔딩 뒤 블록 — 경계 함수가 기준점을 못 세운 회차도 엔딩곡 길이 공백 뒤 블록을 꼬리로 빼고(이름 근거도 같은 컷) `long_tail` 표시 · 엔딩곡에 못 미치는 무대사 장면 뒤 본편은 남김 | `tests/test_subtitle_synopsis_inputs.py::test_a_post_ending_block_beyond_the_boundary_cap_is_cut_from_the_input`·`::test_a_long_silence_in_the_middle_of_the_story_is_not_cut_as_an_ending` |

### 자막 줄거리 이름표 — 대사에서 불린 낱말만, 화자 표시는 정책과 같은 규칙, 불린 비스포일러 별칭 (`pipeline/subtitle/synopsis/names.py`)

| 단정 | 결정적 |
|---|---|
| 낱말 단위 — 이름만 불린 회차엔 이름 낱말만, 전체 이름이 불린 회차에 성이 들어옴 · 더 긴 가타카나 낱말 안의 두 글자 이름은 불린 것이 아님 · 예고·엔딩 뒤에서만 불린 이름은 그 회차에 없음 · 이름 우주 밖(배경 역할·번호 역할·지칭형)은 불려도 안 들어옴 · 세 글자 이하 가타카나 이름은 탁점을 접지 않은 글자로 불려야 함 | `tests/test_subtitle_synopsis_names.py::test_only_the_spoken_word_of_a_name_enters_the_table`·`::test_a_short_katakana_name_needs_its_exact_letters_not_a_voicing_fold`·`::test_a_two_letter_name_inside_a_longer_katakana_word_is_not_spoken`·`::test_names_in_the_preview_or_after_the_ending_do_not_enter_that_episode`·`::test_people_outside_the_name_universe_never_enter` |
| 화자 표시 — 같은 회차 2줄 규칙을 지나야 들어오고 렌더도 그때 이름, 아니면 `Voice k` · 정체 별칭 표시는 2줄이어도 불투명 · 묶음 표시는 조각이 전부 표에 있으면 「A & B」 | `::test_a_label_enters_only_under_the_same_episode_two_line_rule`·`::test_a_spoiler_alias_label_stays_opaque_and_its_spoken_form_is_not_tied_to_the_person`·`::test_a_compound_label_renders_when_every_part_is_in_the_table` |
| 별칭 — 대사에서 불린 「라틴 (일본어)」 일반 별칭은 그 회차부터 라틴 표기로 들어옴(출처 alias) · 한 글자·직함 낱말·두 사람이 가진 별칭은 버리고 누군가의 정체 별칭과 같은 별칭은 인물에 잇지 않음 · 직함을 붙인 호칭 별칭(「保科副隊長」)이 불리면 직함 앞 조각을 그 인물 성·이름으로 · 정체 별칭은 대사에서 불린 회차부터 인물에 잇지 않은 따로 한 줄(더 긴 가타카나 낱말 안은 불린 것 아님) | `::test_a_spoken_non_spoiler_alias_enters_with_its_latin_form`·`::test_aliases_that_collide_or_only_address_someone_are_not_names`·`::test_a_spoken_address_form_alias_opens_the_name_before_its_title`·`::test_a_spoiler_alias_enters_only_once_spoken_and_never_joins_the_person_row`·`::test_a_two_letter_spoiler_alias_inside_a_longer_katakana_word_is_not_spoken` |
| 영문 철자 — 등록 철자(N화까지 공개·가면 연결 없음, 라틴 전체명·이름 성 짝과 같을 때만 — 별칭으로 실린 코드명은 철자가 안 됨) > AniList 영어 별칭(철자 변형) > 로마자(일본어 이름만 장음 접기) · 이름·성이 없는 행은 전체명 이름·성 순서, 성 칸만 빈 통칭 행은 영어 직함 + 낱말 하나 별칭의 그 낱말이 성 · 한 덩어리 한자 원어명은 라틴 한 낱말만 · 성 먼저 가타카나 이름은 음역으로 이름·성을 가름 | `::test_english_spelling_prefers_registered_then_alternative_then_romaji`·`::test_a_registered_code_name_never_becomes_the_spelling_of_a_person_who_has_it_as_an_alias`·`::test_a_missing_name_split_reads_an_english_title_alternative_as_the_family_name`·`::test_romaji_folding_is_only_for_japanese_names`·`::test_a_one_word_kanji_native_opens_only_its_latin_word`·`::test_katakana_names_in_family_first_order_map_by_sound`·`::test_romanisation_helpers` |
| 한 글자 이름·띄어 쓴 전체명(이름표 전용) — 한자 세 글자 원어명의 끝 글자는 성을 다른 인물도 함께 쓸 때만, 호칭이 붙었거나 줄 첫머리·여는 괄호 뒤 부름일 때만(보통 낱말 속 글자·공백 뒤 도치문 끝은 아님) · 성을 혼자 쓰는 인물·사람을 뜻하는 보통 낱말·정체 별칭 토큰·다른 인물의 이름 안에 든 글자(애칭·성의 첫 글자)·한자 호칭 뒤 한자가 이어진 낱말은 안 들어옴(역할명 항목은 다른 인물로 안 셈) · 띄어 쓴 한자 전체명(전각 공백 포함)은 전체 이름, 같은 원어명이 두 행이면 안 들어옴 | `::test_a_one_letter_given_name_enters_when_addressed_and_its_family_name_is_shared`·`::test_a_one_letter_name_needs_a_shared_family_name_and_is_never_a_being_noun`·`::test_a_bare_one_letter_vocative_counts_only_at_the_line_start_or_after_an_opening_bracket`·`::test_a_one_letter_name_that_is_a_spoiler_token_or_another_persons_name_stays_out`·`::test_a_one_letter_name_inside_another_persons_name_or_before_a_kanji_compound_stays_out`·`::test_a_role_entry_that_points_at_the_person_does_not_take_their_one_letter_name`·`::test_a_three_letter_kanji_name_written_with_a_space_is_the_full_name_of_one_person` |
| 끊어 쓴 전체명·이음 글자·함께 가진 성(이름표 전용) — 읽기 괄호(「四ノ宮(しのみや)キコル」)·공백(「神楽木 葵」)을 낀 전체명은 한 사람만 가진 원어명이고 경계를 지킬 때만 전체 이름 · 뒤 낱말이 가나면 줄 끝·공백·문장부호·호칭 앞이거나 읽기를 단 자리만(「鷲見 ゆきが降ってる」·「影森 アサを頼む」는 아님) · 한자 사이 ノ·ヶ·ケ는 한자로 보되 길이에서 빼서 성만 담은 원어명(「一ノ瀬」)은 성만 연다 · 여러 인물이 구조로 함께 만드는 성(「影森」, 추정 조각은 호칭 앞만)은 인물에 잇지 않은 한 줄(저장 참조 없음·화자 표시 렌더 제외), 가진 인물 전원의 철자가 같고 모두 원어명 앞(또는 끝)일 때만, 구분자 원어명은 위치로 가르지 않음 · 한 사람 조각·화자 표시는 그대로 | `tests/test_subtitle_synopsis_names.py::test_a_full_name_with_a_reading_in_brackets_is_the_full_name_of_one_person`·`::test_a_spaced_kanji_name_with_or_without_readings_is_the_full_name`·`::test_a_split_full_name_needs_one_owner_and_a_clean_boundary`·`::test_a_no_between_kanji_is_part_of_the_kanji_name_not_kana`·`::test_a_family_only_native_with_a_kanji_link_still_opens_only_the_family_name`·`::test_a_spaced_full_name_with_a_kana_given_name_needs_the_name_to_end_there`·`::test_a_shared_family_name_spoken_enters_as_its_own_row_tied_to_no_one`·`::test_a_guessed_shared_kanji_family_name_needs_an_honorific`·`::test_a_shared_fragment_whose_owners_spell_it_differently_or_hold_it_mid_name_stays_out`·`::test_a_shared_fragment_of_a_separator_native_is_not_split_by_position`·`::test_a_single_owner_fragment_and_speaker_reveals_are_unchanged_by_shared_rows` |
| 철자 보강 — 일본 이름이 아닌 두 낱말 가타카나 원어명은 원어 어순(「Lu Shaotang」), 장음 뗀 철자·헵번식 m·훈령식 철자의 가타카나 일본 이름(Sato·Yu·Nambu·Tuchiya)·서양 이름은 그대로, 등록 철자가 이김 · 같은 철자가 없으면 로마자 흔들림만 다른 등록 철자를 출연 목록 한 사람에게만 맞을 때 씀(N화 뒤 공개·가면 연결·두 사람에 맞음은 AniList 철자) | `::test_a_non_japanese_katakana_name_keeps_its_native_word_order`·`::test_a_registered_spelling_that_differs_only_by_romanisation_is_used_for_one_matching_person` |
| 검사 재료 — 이름 우주 낱말은 인물 이름·한 낱말 별칭·정체 별칭(여러 낱말 일반 별칭·직함·한 글자 제외), 통째 이름 표시, 전체명 짝(양 순서) · 철자 키는 l/r·장음·겹글자를 접는다 · 한 사람에게 함께 허용된 낱말 묶음 · 소리 설명 줄의 감춘 표시 이름은 같은 불투명 표지로, 이름표 밖 인물 이름은 「誰か」로(이름표 이름·낱말 안 글자는 그대로) | `::test_roster_words_cover_aliases_and_mark_single_word_names`·`::test_spelling_key_folds_romanisation_variants_of_one_name`·`::test_word_groups_tie_allowed_words_to_one_person`·`::test_description_lines_hide_names_the_label_rule_kept_opaque` |
| 산출 — 프롬프트 행은 한 사람 한 줄(전체명 → 이름 → 성 → 별칭) · 저장 행은 출처·인물 참조를 싣는다 · 레지스트리 허용 집합과 미래 이름은 N화에서 갈린다 | `::test_prompt_rows_group_forms_per_person_full_name_first`·`::test_table_entries_become_store_rows_with_sources`·`::test_registry_allow_set_and_future_names_are_split_at_the_episode` |
| 읽기·화자 표기 없는 트랙이 집안 성에서 갈린 이름(「紗都子」)만 불러도 그 인물의 이름 낱말로 들어오고, 작은 「ヶ」로 적은 전체 이름은 출연 목록 표기(「桐ケ谷紗都子」)의 전체명으로 들어온다 | `tests/test_subtitle_synopsis_names.py::test_a_family_split_given_name_and_a_ke_variant_full_name_enter_the_table_for_that_person` |

### 자막 줄거리 사후 검사 — 인용·형식·이름(낱말 단위)·용어·묘사 충돌·원문 겹침 (`pipeline/subtitle/synopsis/checks.py`)

| 단정 | 결정적 |
|---|---|
| 검사 코드는 전부 재작성 지시가 있다 · 깨끗한 문장은 인용을 그대로 돌려받는다 · 렌더 밖·없는 번호는 지우고 남는 게 없을 때만 `citation_invalid`, 인용이 없으면 `uncited` | `tests/test_subtitle_synopsis_checks.py::test_every_check_code_has_a_rewrite_hint`·`::test_clean_sentence_passes_and_keeps_its_citations`·`::test_invalid_citations_are_dropped_and_only_an_empty_result_is_a_defect` |
| 형식 — 따옴표·본문 줄 번호·자막/복습/예고 언급·불투명 화자 표지(괄호형 포함)·라틴 밖 글자, 곡선 아포스트로피·대시·말줄임은 누출 아님 | `::test_format_defects`·`::test_typographic_apostrophes_and_dashes_are_not_foreign_letters` |
| 이름 — 이름표가 허용하지 않은 로스터 낱말은 나머지가 허용돼도 누출 · 문장 첫머리 일반어는 이름 아님 · N화까지 열린 레지스트리 이름은 허용, 안 열린 사람 이름은 `out_of_table_name`, 안 열린 용어(문장 가운데 대문자면 일반어여도)·미래 어휘는 `future_term` | `::test_an_unspoken_word_of_a_roster_name_is_a_leak_even_if_the_rest_is_allowed`·`::test_sentence_initial_common_words_are_not_names`·`::test_registry_names_split_at_the_episode`·`::test_forward_vocabulary_is_a_future_term` |
| 용어 — 인용 줄 가타카나의 음역(자음 골격·로마자 유사도)이면 통과, 한자 용어와 인용 밖 가타카나 용어는 결함이 아니라 검증기 확인 몫으로 넘김 | `::test_a_katakana_backed_term_passes_and_a_kanji_term_goes_to_the_verifier` |
| 이름 우회 — 일반어 이름(별칭 「Slur」)·철자 변형(「Leno」)·하이픈 호칭(「Reno-kun」)·전부 대문자(「RENO」)·문장 첫머리 통째 이름(「Boiled」)도 누출, 허용 이름은 호칭·철자 변형이어도 통과 · 문장 첫머리 「Apart from」은 보통 영어 · 각자 허용된 두 낱말이 다른 사람의 전체명을 이루면 누출 · 문장 가운데 대문자 일반어는 확인할 고유명사가 아니다 | `::test_names_that_are_common_words_variants_or_carry_honorifics_still_leak`·`::test_an_allowed_name_with_an_honorific_or_another_spelling_is_not_a_leak`·`::test_a_sentence_initial_common_word_before_from_is_ordinary_english`·`::test_two_separately_allowed_words_that_form_another_persons_full_name_leak`·`::test_a_capitalised_common_word_mid_sentence_is_not_a_term_to_confirm` |
| 함께 가진 성 이어 붙임 — 인물에 잇지 않은 성 줄 낱말을 다른 이름 낱말에 바로 붙이면(공백·하이픈·대시·괄호·소유격, 「Dera Tadera」·「Tadera's Dera」) `shared_name_join`, 이름표가 그 짝을 함께 허용했으면 아님 · 쉼표·낱말이 끼면 아님 · 본명 짝은 짝 누출 하나만 단다 | `tests/test_subtitle_synopsis_checks.py::test_a_shared_family_name_joined_to_another_name_is_a_defect_unless_the_table_allows_the_pair`·`::test_a_shared_family_name_join_is_caught_across_hyphens_dashes_and_brackets_and_reported_once` |
| 묘사 충돌 — N화 뒤·미확정 정책 표면과 정체 별칭 라틴 표기는 결함, 통째 허용 표기이거나 한 사람에게 함께 허용된 낱말뿐인 표면만 제외(따로 허용된 낱말을 이은 표면은 결함) · 원문 겹침 — 본편 줄의 라틴 글자 10자 이상(이름표 낱말 제외) · 문맥은 본문·이름표·레지스트리·정책 표면에서 만든다 | `::test_an_unrevealed_policy_surface_collides_unless_the_table_allows_it`·`::test_an_unrevealed_surface_is_exempt_only_as_a_whole_allowed_form`·`::test_copying_latin_text_from_a_line_is_a_raw_overlap`·`::test_check_context_is_built_from_the_body_table_and_registry` |

### 자막 줄거리 노드 — 계획·검사·독립 검증·재작성/폐기·격리·재시도 차단·고정 (`pipeline/subtitle/synopsis/node.py`)

| 단정 | 결정적 |
|---|---|
| 계획 — 잡 회차 구간 ∩ 자막 원천 판정 회차만, 회차 오름차순, 단위 키·좌표(`anime`·`n`) · 자막 원천 회차가 없으면 단위 0·격리율 0/0 | `tests/test_subtitle_synopsis_node.py::test_plan_covers_only_subtitle_basis_episodes_in_the_job_range_ascending`·`::test_plan_is_empty_for_a_work_without_subtitle_basis_episodes` |
| 정상 경로 — 줄거리 콜 1·검증 콜 1, 용도별 모델, accepted 판이 활성·문장·인용·이름표·판정 시각 저장 · 프롬프트에 작품 제목·이름표·렌더 화자 · 표에 없는 화자 표시는 `Voice k`이고 수를 센다 · 1..N화 본편이 이름표 근거 | `::test_clean_sentences_are_verified_once_and_stored_as_the_active_version`·`::test_the_prompt_carries_the_name_table_rendered_speakers_and_work_title`·`::test_an_unnamed_speaker_label_renders_as_an_opaque_voice_and_is_counted` |
| TMDB 개요 미투입 — 줄거리·재작성 어느 콜에도 개요 칸이 없고 판에 개요 다이제스트도 없다(TMDB 약관 — AI 입력 금지) | `::test_synopsis_and_rewrite_calls_any_episode_have_no_overview_section` |
| 루프 — 이름 누출은 재작성, 검증 부정은 버림(재작성 콜엔 고칠 문장만, 재검증엔 바뀐 문장만) · 끝내 안 고쳐지면 라운드 상한 뒤 버림 · 검증기가 빠뜨린 문장은 부정(fail-closed) · 재작성 콜이 끝내 실패하면 루프를 끝내고 남은 결함 문장은 버림 · 버린 비율이 기준을 넘으면 통과 + 얇음 신호 | `::test_a_name_leak_is_rewritten_and_an_unsupported_sentence_is_dropped`·`::test_a_sentence_that_never_passes_is_dropped_after_the_round_limit`·`::test_a_sentence_the_verifier_does_not_answer_is_treated_as_unsupported`·`::test_a_failing_rewrite_call_ends_the_loop_and_drops_what_was_pending`·`::test_many_dropped_sentences_pass_with_a_thin_signal` |
| 검증 재추첨 금지 — 검증기가 부정한 문장을 재작성이 그대로(대소문자·부호만 바꿔) 돌려주면 다시 검증하지 않고 한도 뒤 버림(시도 수 통계) · 바뀐 문장은 다시 검증 | `::test_an_unsupported_sentence_resubmitted_unchanged_is_not_verified_again_and_is_dropped`·`::test_a_changed_rewrite_of_an_unsupported_sentence_is_verified_again` |
| 격리 — 남은 문장 < 최소는 격리 판(문장 전부 dropped)·활성 없음·격리율 계상 · 깨진 줄거리 응답은 재호출 후 `synopsis_call_failed` · 검증 콜 실패는 `verifier_unavailable`(검증 안 된 서술 비저장) · 대상 자막 없음 `subtitle_missing`·1..N 조회 에러 `subtitle_fetch_failed`(둘 다 콜 0) · 앞 회차 자막 없음은 이름표만 좁히고 진행 | `::test_too_few_surviving_sentences_isolates_the_episode_and_keeps_no_active_version`·`::test_a_broken_synopsis_response_is_retried_then_isolated`·`::test_an_unavailable_verifier_isolates_instead_of_storing_unverified_text`·`::test_a_missing_subtitle_isolates_without_any_call`·`::test_a_subtitle_fetch_error_on_any_needed_episode_isolates_as_transient`·`::test_a_previous_episode_without_subtitles_narrows_the_table_but_does_not_block` |
| 재지출 방지 — 같은 입력 실패는 상한에서 콜 0(판을 쌓지 않고 시도 수만) · 입력이 바뀌면 새 시도(이름 검사 재료만 바뀌어도) · 활성 판은 고정(이름표가 바뀌어도 재생성 없음) · 판정이 다시 내려진 좌표의 옛 판은 현재가 아님 · 자막은 회차당 한 번 받음 | `::test_repeated_failures_with_the_same_input_stop_spending_at_the_attempt_cap`·`::test_a_changed_input_gets_a_new_attempt_after_the_cap`·`::test_a_new_cast_alias_that_changes_only_the_name_checks_gets_a_new_attempt`·`::test_an_active_version_is_fixed_and_never_regenerated`·`::test_a_version_made_for_an_earlier_basis_decision_is_not_current`·`::test_subtitles_are_fetched_once_per_episode_across_units` |
| 원문 비저장 — 버린 문장의 긴 가나·한자 연속은 잘라 저장 · 모든 콜이 렌더 자막 줄을 관측 마스킹으로 표시 | `::test_a_dropped_sentence_with_a_long_japanese_run_is_stored_scrubbed`·`::test_every_call_marks_the_rendered_subtitle_lines_for_masking` |
| 노드 재료 브리지 — 레지스트리 이름의 공개 회차는 이름 행·정책 중 늦은 쪽(정책 미확정이면 미확정), 본명·가면 연결 표시, 사람 여부 · 정책 표면은 가리는 행만 · 작품 제목 영어 → 로마자 | `tests/test_store_bridge_synopsis.py::test_registered_names_take_the_later_of_name_row_and_policy_and_mark_masks_and_people`·`::test_policy_surfaces_list_only_masking_rows_with_their_reveal`·`::test_work_title_prefers_english_then_romaji` |
| TMDB 회차 목록은 응답에 실린 개요를 회차 원소로 옮기지 않는다(TMDB 약관 — AI 입력 금지, 요청 수 불변) | `tests/test_http_transports.py::test_tmdb_episodes_response_overview_is_not_carried` |
| 라이브(`-m pg`) — 수집 판정 장부·줄거리 표 위에서 활성 판이 판정 시각 왕복 뒤에도 현재 판(두 번째 잡 재지출 0) · 해석기가 저장된 줄거리·합집합·예고문을 읽음 · 같은 입력 실패는 한 판의 시도 수만 올리고 상한에서 멈춤 | `tests/contract/test_pg_subtitle_synopsis_node.py` |

### 자막 줄거리 철회 명령 — 받아들인 판의 활성을 사람이 내린다(판은 남김, LLM 0) (`pipeline/synopsis_cli.py`)

| 단정 | 결정적 |
|---|---|
| 기본 dry-run — 구간의 활성 판만 보이고 쓰지 않음 · `--write`는 고른 판의 활성을 내리고 판은 남김 · 고른 판이 없어도 정상 종료 · 회차 구간 형식 오류는 인자 오류 | `tests/test_synopsis_cli.py::test_dry_run_lists_the_active_versions_in_the_range_and_writes_nothing`·`::test_write_lowers_the_chosen_versions_and_keeps_them_stored`·`::test_nothing_chosen_is_not_an_error`·`::test_a_broken_episode_range_is_a_usage_error` |
| 고르기 — `--stale-rules`는 지금 규칙 세대와 다른 판만 · `--word`는 받아들인 문장에 그 낱말(낱말 경계, 대소문자 무시)이 든 판만(문장 순번을 보임) | `::test_stale_rules_picks_only_versions_made_under_an_older_rule_generation`·`::test_word_picks_only_versions_whose_accepted_sentences_carry_the_word` |
| 안전 — 잡이 대기·실행 중이면 쓰지 않음 · 고른 뒤 다른 판이 활성이 됐으면 건드리지 않고 실패 종료 · 거둔 뒤 줄거리 합집합(이름 정책 줄거리 축·정합 스캔·원천 이름 목록)이 그 판을 읽지 않음 | `::test_a_queued_or_running_job_refuses_the_write`·`::test_a_version_replaced_in_the_meantime_is_not_touched`·`::test_after_retraction_the_prose_axes_stop_reading_the_version` |

### 자막 줄거리 단계 — DAG 배치·조립·단계 어휘 (`orchestration/dag.py`·`pipeline/assembly.py`·`contracts/enums.py`·`migrations/0192`)

| 단정 | 결정적 |
|---|---|
| 배치 — 매핑 검증 뒤·추출 앞, 추출 선행은 수집·줄거리, 격리-진행형 · 전 노드 조립 목록에 든다 | `tests/test_pipeline_assembly.py::test_the_synopsis_stage_stands_after_mapping_validation_and_before_extract`·`::test_build_pipeline_assembles_every_dag_node` |
| 조립 — 저장소·운영 절·두 모델 배정이 다 있으면 실 노드(이름 재료는 중앙 union과 같은 판정, TMDB 개요 배선 없음)이고 수집의 자막 원천 정지를 푼다 · 하나라도 없으면 단위 0인 자리이고 수집이 종전대로 세운다 | `::test_with_its_materials_the_synopsis_node_is_assembled_and_lifts_the_collect_block`·`::test_without_its_materials_the_synopsis_stage_is_a_placeholder_and_collect_keeps_blocking`·`::test_any_missing_synopsis_material_keeps_the_placeholder` |
| 단계 어휘 — `v_job_status` 단계 목록·순번이 DAG 위상 순서·계약 어휘와 같고(줄거리 4번) 0145와 단계 목록 말고는 같으며 뒤에 다시 정의하는 마이그레이션이 없다 | `tests/test_migration_job_status_synopsis_stage.py` |

### 회차 줄거리 원천 해석기 — 위키 원천 회차는 바이트까지 같고 자막 원천 회차는 검사 통과 줄거리 (`pipeline/plot_source.py`·`pipeline/store_bridge.py`·`pipeline/assembly.py`)

| 단정 | 결정적 |
|---|---|
| 위키 원천 회차(자막 사용 꺼짐·전부 위키·혼합의 위키 회차) — 추출 입력·합집합·검역 위키 성분이 해석기 이전 직접 읽기와 `==` | `tests/test_plot_source.py::test_wiki_episodes_read_exactly_what_they_read_before_the_resolver` |
| 자막 원천 회차 — 추출 입력은 활성 줄거리 문장(한 줄에 한 문장) · 정합·정책·원천 이름 목록은 줄거리 ∪ 위키 글(부호 없는 문장 끝에 마침표 — 다음 줄 낱말과 한 이름으로 붙지 않게) · 검역 위키 성분에는 줄거리가 없다 | `::test_a_subtitle_episode_reads_its_checked_synopsis_for_extraction`·`::test_the_prose_axes_read_the_union_of_synopsis_and_wiki_without_fusing_names`·`::test_the_quarantine_evidence_never_carries_the_synopsis` |
| 줄거리 없는 자막 원천 회차는 빈 입력이 아니라 `SourceUnavailable`(LookupError — 이름 어휘는 건너뜀)·합집합은 위키 글만 · 다시 판정된 좌표의 옛 판은 읽지 않음 | `::test_a_subtitle_episode_without_a_synopsis_is_unavailable_not_empty`·`::test_a_synopsis_made_for_an_earlier_basis_decision_is_not_read` |
| 다섯 읽기(추출 입력·검역 위키 성분·정합 스캔·이름 정책 줄거리 축·원천 이름 목록) — 자막 원천 회차가 없는 작품은 해석기 유무로 출력이 같다 · 자막 원천 회차는 정책·원천 이름 목록·정합 스캔이 줄거리를 보고 검역은 예고문만 | `::test_the_five_readers_are_unchanged_for_a_work_without_subtitle_basis`·`::test_the_five_readers_see_the_synopsis_only_where_they_should` |
| 조립 — 다섯 읽기 전부가 해석기를 받는다 | `tests/test_pipeline_assembly.py::test_every_plot_reader_is_assembled_with_the_plot_source_resolver` |
| 골든 — 위키 줄거리를 읽는 자리 전부(추출 입력 줄·추출 콜 인자(입력 줄·이름 어휘·기존 주제어)·검역 위키 성분·정합 원문 스캔·이름 정책 줄거리 축·원천 이름 목록)의 출력이 해석기 이전 트리에서 뜬 골든과 바이트까지 같다(자막 사용 꺼짐·전부 위키·혼합의 위키 회차) · 혼합 작품의 자막 원천 회차는 골든과 달라 비교가 비지 않음 · 골든은 합성 글뿐 | `tests/test_plot_source_golden.py::test_wiki_episode_readers_match_the_pre_resolver_golden`·`::test_the_mixed_golden_comparison_is_not_vacuous`·`::test_the_golden_carries_only_the_synthetic_fixture_text` |

### 자막 원천 회차의 검역·보강 + 자막 줄거리 구조 E2E (`pipeline/subtitle/score.py`·`pipeline/subtitle/enrich.py`·`pipeline/assembly.py`)

| 단정 | 결정적 |
|---|---|
| 보강 — 자막 원천 회차 delta의 coverage-gap은 단위를 만들지 않고(콜 0) 건너뛴 수를 판정 detail에 남김 · 위키 원천 회차는 종전대로 보강 · 자막 원천 회차가 없는 작품은 거르기 위해 delta를 읽지 않음 | `tests/test_enrich.py::test_a_coverage_gap_on_a_subtitle_basis_episode_is_not_enriched_and_is_counted`·`::test_a_coverage_gap_on_a_wiki_basis_episode_is_still_enriched`·`::test_a_work_without_subtitle_basis_episodes_does_not_read_its_deltas_for_the_filter` |
| 구조 E2E(자막 사용 작품, DAG 전체) — 수집이 회차 원천을 정하고 줄거리 단계가 추출 앞에서 판을 만든다 · 추출은 줄거리 문장을 읽고 delta를 남긴다 · 자막 없는 자막 원천 회차는 줄거리 `subtitle_missing`·추출 `subtitle_synopsis_missing`(콜 0) · 검역 근거는 파생 사실 + 예고문이고 줄거리 문장은 없다 · 보강은 자막 원천 회차를 건너뜀 · 자막 사용이 꺼진 작품은 줄거리 단계를 조립해도 delta·뷰 입력·LLM 콜이 같다 | `tests/test_subtitle_synopsis_e2e.py::test_a_subtitle_work_runs_through_the_dag_on_checked_synopses`·`::test_wiring_the_synopsis_stage_leaves_a_wiki_work_unchanged` |
| 오프라인 E2E(위키·자막 원천 혼합 작품, 수집 → 뷰) — 수집이 1화 위키·2화 자막으로 정하고 줄거리 단계는 2화만 · 1화 추출은 위키 글 줄 전부, 2화는 줄거리 문장(예고문 아님) · 두 회차의 en·ko 회차 요약 뷰가 서고 2화 뷰 서술은 줄거리에서 나온 delta 서술 · 보강은 위키 원천 회차만 | `tests/test_subtitle_synopsis_e2e.py::test_a_mixed_work_goes_from_collect_to_views_on_wiki_and_synopsis_episodes` |

### 자막 줄거리 입력 준비 공용화 + A/B 하네스 — 운영 노드와 같은 입력·이름표·검사·프롬프트 (`pipeline/subtitle/synopsis/prepare.py`·`evalset/ab/subtitle_synopsis/*`)

| 단정 | 결정적 |
|---|---|
| 출연 목록은 AniList 캐시를 운영 수집 경로에 흘려 만든다(시즌 간 최고 비중·별칭 합집합) · `--offline`은 캐시에 없으면 받지 않고 실패한다 | `::test_cast_comes_through_the_collect_path_with_season_merge`·`::test_offline_inputs_fail_instead_of_fetching_when_the_cache_lacks_a_file` |
| `--dry-run`은 모델을 부르지 않고 운영 문면의 요청과 비용 추정을 쓴다 | `::test_dry_run_writes_the_pipeline_request_without_calling_a_model` |
| 지표의 문장 판정은 운영 사후 검사 그대로(결함 코드·통과 문장·무효 인용 이유) · 검증기 후보 요청은 운영 검증 문면·메시지이고 확인할 고유명은 운영 검사가 낸 것 | `::test_metrics_count_the_pipeline_check_defects`·`::test_verifier_requests_use_the_pipeline_verify_prompt_with_checked_terms` |

### 자막 파생 인용 — 원문 그대로의 quote를 대사 부분과, 인용한 줄끼리만, 한 구간 안에서 대조한다 (`llm/prompts_subtitle.py`·`pipeline/subtitle/{citations,derive,config,enums,records,store_pg}.py`·`pipeline/production.py`·`migrations/0186`)

| 단정 | 결정적 |
|---|---|
| 인용 항목은 줄 번호 + quote(필수·빈 값 금지)이고 claim 자리는 없다 — 엄격 방언에서도 quote는 nullable이 아니다 | `tests/test_structured_channel.py::test_derive_citation_requires_a_verbatim_quote_and_drops_the_old_claim_slot` |
| 일본어 줄 + 원문 그대로의 인용(줄 일부 포함)은 통과하고, 한국어 번역·일본어 이름+한국어 조사·로마자는 떨어진다 · 폭·공백·문장부호·자막 태그·괄호 읽기 차이는 흡수하고 장음·반복 부호는 글자로 본다 · 한 글자 인용은 줄이 더 길면 떨어진다 | `tests/test_citations.py::test_verify_citations_japanese_line_with_verbatim_quote_is_grounded`·`::test_verify_citations_korean_translation_of_a_japanese_line_is_not_grounded`·`::test_verify_citations_japanese_name_with_korean_particle_is_not_grounded`·`::test_verify_citations_absorbs_width_spacing_and_punctuation_only`·`::test_verify_citations_ignores_ruby_readings_on_both_sides`·`::test_verify_citations_rejects_a_single_character_quote_against_a_longer_line` |
| 대조는 화자 표기를 뗀 대사 부분과 한다 — 표기만 옮긴 인용은 괄호째든 이름만이든 원문 없음(함께 인용한 줄의 표기 이름 포함 — 표기가 아닌 이름은 불일치), 표기를 붙여 옮긴 인용·괄호 없이 이름을 앞에 붙인 인용은 통과, 대사가 화자 자신의 이름으로 시작해도 통과, 두 줄로 끊긴 표기의 뒷줄도 대사만 본다 | `tests/test_citations.py::test_verify_citations_compares_the_quote_with_the_dialogue_after_the_speaker_label`·`::test_verify_citations_a_quote_of_only_the_speaker_label_is_not_grounded`·`::test_verify_citations_a_bare_label_name_quote_is_quote_missing_only_when_it_is_a_label`·`::test_verify_citations_keeps_dialogue_that_starts_with_the_speakers_own_name`·`::test_verify_citations_reads_the_dialogue_of_a_label_broken_across_two_lines` |
| 여러 줄 원문은 연달아 인용한 줄끼리만 잇고 맞은 자리가 그 인용의 줄에 걸쳐야 한다 — 인용 안 한 이웃 줄은 끌어오지 않고(사유는 uncited_neighbour로 따로), 떨어진 줄은 잇지 않으며, 원문 안의 화자 표기는 지운다 | `tests/test_citations.py::test_verify_citations_joins_consecutive_cited_lines_for_a_multi_line_quote`·`::test_verify_citations_never_borrows_an_uncited_neighbour_line`·`::test_verify_citations_does_not_join_cited_lines_that_are_not_adjacent`·`::test_verify_citations_a_quote_must_touch_its_own_line`·`::test_verify_citations_drops_speaker_labels_inside_a_multi_line_quote` |
| 이어 붙이기는 한 구간 안에서만 — 예고 시작·엔딩 절단을 넘겨야 맞는 원문은 segment_cross, 잘라낸 줄 인용은 line_missing, 따로 인용한 본편·예고 줄은 둘 다 앵커 · 여럿 실패하면 가장 강한 사유 하나 | `tests/test_citations.py::test_verify_citations_a_multi_line_quote_across_the_preview_start_fails`·`::test_verify_citations_body_and_preview_lines_quoted_separately_both_anchor`·`::test_verify_citations_a_quote_across_the_ending_cut_fails`·`::test_verify_citations_reports_the_strongest_reason_when_several_citations_fail` |
| derive: 일본어 자막·한국어 서술·원문 인용 사실이 적재되고 번역 인용 사실은 떨어진다 · 예고 회차에서 예고 줄 근거 사실은 예고(다음 화)로 남고 본편 끝↔예고 이어 붙인 인용은 떨어진다 · 잘라낸 엔딩 뒤 줄을 이은 인용은 떨어진다 · 표기만 옮긴 이름 공개 사실은 떨어지고, 대사 인용으로 통과했지만 이름이 표기에만 있으면 표기만 비운다 | `tests/test_subtitle_derive.py::test_derive_keeps_a_korean_fact_whose_quote_copies_the_japanese_line`·`::test_derive_japanese_preview_episode_keeps_preview_facts_flagged_for_the_next_episode`·`::test_derive_drops_a_fact_quoting_across_the_cut_ending_tail`·`::test_derive_drops_a_model_fact_whose_quote_is_only_the_speaker_label`·`::test_derive_strips_the_surface_of_a_model_fact_named_only_in_a_speaker_label` |
| 산출량 미달 재추출은 파싱 실패 재호출과 따로인 설정(기본·운영 0)이고, 켜면 재현율 강화 문면을 붙이며 더 나온 판만 채택한다 · 운영 프로파일은 그 값을 명시한다 | `tests/test_subtitle_derive.py::test_derive_underproduction_signals_without_discarding_facts`·`::test_a_worse_retry_never_replaces_the_first_take`·`::test_recall_retries_and_parse_failure_retries_are_separate_budgets`·`tests/test_subtitle_config.py::test_derive_recall_retry_k_defaults_to_off_and_accepts_zero`·`::test_invalid_derive_recall_retry_k_is_rejected`·`tests/test_prod_profile.py::test_defaulted_tuning_keys_are_still_declared_in_the_operational_profile` |
| 파생 기록·진단에 모델 사실 수(형식 깨진 항목 포함)·탈락 수·사유별 건수가 남고, 전량 탈락이면 마커(사유·건수만)가 남으며, 폴백·격리 회차는 잰 적 없음(None)이다 · PG 왕복·NULL 보존·CHECK(일부만 잰 행·탈락 > 모델 거부)·0186 정적 단정·조립 전 점검 | `tests/test_subtitle_derive.py::test_derive_records_model_fact_count_drops_and_drop_reasons`·`::test_derive_marks_an_episode_whose_model_facts_were_all_dropped`·`::test_derive_drop_counts_stay_unmeasured_on_fallback_and_isolated_episodes` · `tests/contract/test_pg_pipeline_stores.py::test_subtitle_derive_status_round_trips_every_marker`·`::test_subtitle_derive_status_rejects_more_drops_than_model_facts` · `tests/test_migration_subtitle_derive_drop_diagnostics.py` · `tests/test_production_provider.py::test_assembly_refuses_a_database_without_the_derive_drop_diagnostics` |
| 사실 서술이 자막 대사를 글자째 옮겼는지(대조 키로 연속 겹침 — 히라가나 2글자 이상 든 10글자 이상, 또는 20글자 이상) — 「」로 옮긴 대사·폭·공백·문장부호만 다른 대사·두 줄에 걸친 대사·한국어 트랙의 긴 겹침·둥근 괄호에 넣어 옮긴 가나만의 대사(서술은 괄호 읽기를 지우지 않은 키로도 본다)는 걸리고, 서술에 적은 가타카나 이름(조사 하나 포함)·이름 읽기 괄호·10글자 미만 겹침·19글자 한자 겹침·화자 표기 이름과 대사 첫 글자의 이음은 걸리지 않는다 | `tests/test_source_copy.py::test_source_copy_catches_a_dialogue_clause_quoted_inside_korean_content`·`::test_source_copy_lets_a_japanese_full_name_in_the_content_through`·`::test_source_copy_lets_a_short_hiragana_overlap_through`·`::test_source_copy_catches_any_overlap_of_twenty_characters_without_hiragana`·`::test_source_copy_catches_dialogue_copied_across_two_lines`·`::test_source_copy_absorbs_width_spacing_and_punctuation`·`::test_source_copy_catches_kana_only_dialogue_copied_inside_round_brackets`·`::test_source_copy_does_not_join_a_speaker_label_with_its_dialogue`·`::test_source_copy_korean_content_without_japanese_is_never_a_copy` |
| derive: 서술이 대사를 옮긴 사실은 인용이 맞아도 `content_copies_source`로 떨어지고 탈락 집계에 들어간다(이름만 적은 서술은 남는다) · 산출량 재추출의 판 비교도 같은 술어라 옮긴 사실뿐인 판은 미달로 다시 뽑는다 · 인용 원문은 사실 레코드에 자리가 없고 사실·파생 기록·마커·진단 어디에도 실리지 않으며, 실 스키마 위에서도 subtitle 계열 어느 표에도 인용 원문·대사가 남지 않는다 | `tests/test_subtitle_derive.py::test_derive_drops_a_fact_whose_content_copies_the_dialogue`·`::test_a_take_whose_facts_copy_the_dialogue_counts_as_barren_for_the_recall_retry`·`::test_derive_never_persists_citation_quotes` · `tests/contract/test_pg_pipeline_stores.py::test_subtitle_derive_writes_no_quote_or_dialogue_text_to_any_subtitle_table` |
| derive: 사실 서술은 한국어다 — 스키마의 서술 칸에 패턴(한글 음절 하나 이상·히라가나 없음)을 걸어 생성 단계에서 묶고 OpenAI 엄격 방언 변환도 그 패턴을 그대로 보낸다 · 가타카나·한자로 적은 원문 이름은 남는다 · 패턴을 강제하지 못하는 경로로 들어온 일본어 서술은 인용이 맞아도 `content_not_korean`으로 떨어지고 탈락 집계에 들어간다 | `tests/test_subtitle_derive.py::test_the_derive_schema_binds_fact_content_to_korean_prose_and_the_openai_dialect_keeps_it`·`::test_the_korean_prose_pattern_needs_hangul_and_rejects_hiragana`·`::test_derive_drops_a_fact_written_in_japanese_with_its_own_reason` |
| 대사 없는 줄(화자 표기만·두 줄로 끊긴 표기의 앞 줄·소리 묘사뿐)을 가리킨 인용은 원문이 그 줄과 연달아 인용한 줄들의 글자(표기·소리 묘사·대사)뿐이면 판정에서 빠진다 — 대사 인용이 다 맞으면 사실이 서고, 빠진 줄은 앵커에 남되 원문이 대사와 맞은 줄(`spoken_anchors`)에는 들지 않으며, 대사 없는 줄만 인용하면 `non_dialogue_only`, 없는 줄 번호는 빠지지 않아 `line_missing`, 대사 인용이 틀리면 빠진 인용이 구하지 못한다 · 대사 없는 줄 번호에 그 밖의 글자(지어낸 원문)를 붙이면 판정에 남아 `quote_mismatch`, 인용 안 한 이웃 줄 대사면 `uncited_neighbour`, 다른 구간 대사면 `segment_cross`로 떨어진다 · 소리 묘사는 안이 표기 꼴인 괄호(둥근·대괄호, 태그 포함)이고 문장 꼴 괄호(혼잣말)·괄호 뒤 대사는 대사로 남는다 | `tests/test_citations.py::test_verify_citations_ignores_a_sound_effect_line_when_the_dialogue_citations_verify`·`::test_verify_citations_ignores_a_label_only_line_cited_beside_its_dialogue`·`::test_verify_citations_a_fact_citing_only_non_dialogue_lines_drops`·`::test_verify_citations_a_non_dialogue_line_never_rescues_a_failing_dialogue_citation`·`::test_verify_citations_counts_a_non_dialogue_citation_whose_quote_is_not_in_the_cited_lines`·`::test_verify_citations_a_non_dialogue_citation_never_borrows_text_across_a_segment`·`::test_has_dialogue_strips_noun_shaped_sound_descriptions_but_keeps_sentence_shaped_asides`·`::test_verify_citations_judges_sound_descriptions_left_after_the_speaker_label` |
| derive: 소리 묘사 줄 인용이 하나 더 붙은 사실은 적재되고(그 줄도 앵커 — 예고 구간 안이면 예고로 남는다), 대사 없는 줄만 인용한 사실은 `non_dialogue_only`로, 소리 묘사 줄에 입력에 없는 원문을 붙인 사실은 `quote_mismatch`로 떨어진다 · 표기 줄·소리 묘사 줄 인용은 이름 공개의 근거가 되지 않는다(이름 표기는 원문이 맞은 대사 줄에서만 찾아 없으면 비운다 — 표기 줄만 인용한 이름 공개 사실은 떨어진다) | `tests/test_subtitle_derive.py::test_derive_keeps_a_fact_whose_extra_citation_is_a_sound_effect_line`·`::test_derive_drops_a_fact_whose_sound_effect_citation_quotes_text_from_nowhere`·`::test_derive_a_sound_effect_citation_inside_the_preview_still_flags_the_fact_as_preview`·`::test_derive_drops_a_fact_citing_only_non_dialogue_lines`·`::test_derive_a_label_only_line_citation_never_supports_a_name_reveal` |

### 자막 원천 회차의 채점 근거·환각 지목 재확인 — 추출 입력(검증 통과 줄거리)을 근거로 싣고 남은 지목을 다시 본다 (`pipeline/subtitle/score.py`·`llm/prompts_subtitle.py`·`pipeline/assembly.py`·`config/*.toml`)

| 단정 | 결정적 |
|---|---|
| 줄거리 문장이 뒷받침한 지목만 내린다 — 남은 지목이 없으면 플래그도 내리고, 일부만 뒷받침되면 나머지가 자문으로 남는다 · 해제는 경보가 아니다 | `test_score_judge.py::test_a_claim_the_synopsis_backs_is_lifted_and_the_flag_falls_when_none_remain`·`::test_only_the_backed_claim_is_lifted_and_the_rest_stays_as_the_advisory` |
| 자막 원천 회차의 채점 근거에 줄거리 문장이 「[자막 줄거리 N]」으로 파생 사실 뒤·delta 앞에 실리고, 문면은 줄거리 읽는 법(줄거리에 없는 구체화·규칙·전제·이름은 환각)을 덧붙인 것이다 · 인용 지적 재호출도 같은 문면·근거 · 재확인 콜도 같은 줄거리를 받는다 · 재확인은 전방 누출 플래그를 건드리지 않는다 | `::test_the_scoring_prompt_of_a_subtitle_episode_carries_the_synopsis_and_its_clause`·`::test_the_citation_recall_of_a_subtitle_episode_keeps_the_synopsis_clause`·`::test_the_recheck_never_touches_the_forward_bleed_flag` · `test_subtitle_synopsis_e2e.py::test_a_subtitle_work_runs_through_the_dag_on_checked_synopses` |
| 위키 원천 회차(줄거리 읽기가 None·빈 값)의 채점 문면·입력은 줄거리 미배선 노드와 바이트까지 같다 | `::test_a_wiki_basis_episode_scoring_prompt_is_byte_identical_to_the_unwired_node` |
| 위키 원천 회차(미배선·None·빈 줄거리)와 환각 없는 채점은 재확인 콜 0 — 종전 판정 그대로 | `::test_a_wiki_basis_episode_keeps_the_scoring_verdict_without_a_recheck`·`::test_no_recheck_call_when_the_scoring_raised_no_hallucination` |
| 코드가 검산 못 하는 「뒷받침」은 받지 않는다(문장 번호 없음·범위 밖·지목 번호 범위 밖·같은 번호 두 답·무응답) · 회차 줄거리 어디에도 없는 고유명은 받지 않는다(인용 문장 한정이 아님 — 역할 요약의 주어는 근거 문장에서 대명사로 받기 흔하다 · 첫 낱말은 문법 대문자라 세지 않음 — 레지스트리 인물 이름은 예외, 아래 행) · 재확인 실패는 지목 유지(경보 아님) | `::test_a_support_answer_the_code_cannot_verify_keeps_the_claim`·`::test_a_name_missing_from_the_episode_synopsis_keeps_the_claim`·`::test_a_name_from_another_synopsis_sentence_passes_the_name_guard`·`::test_a_capitalized_first_word_is_grammar_not_a_name`·`::test_a_failed_recheck_keeps_every_claim_without_an_alert` |
| 줄거리 읽기 실패는 채점 입력 조립 실패 — 콜 없이 채점 미완 격리 행을 남긴다(줄거리 없이 채점하지 않는다) | `::test_a_synopsis_read_failure_isolates_the_delta_as_scoring_incomplete` |
| 첫 낱말·문장 부호 뒤 대문자라도 작품 레지스트리 **인물** 이름 낱말이면 고유명으로 센다(공개 회차 무관 — 줄거리에 없는 인물에게 행동을 돌린 지목이 「의역」으로 내려가지 않게) · 줄거리에 있는 인물 이름은 글머리에서도 해제된다 · 능력·전투 표시명 낱말은 글머리에서 문법 대문자로 남는다 · 레지스트리 조회 실패는 문장 중간 고유명 관문으로 후퇴 | `::test_a_cast_name_missing_from_the_synopsis_keeps_the_claim_even_where_capitals_are_grammar`·`::test_a_cast_name_the_synopsis_has_still_lifts_at_the_claim_opening`·`::test_a_non_character_registry_word_at_the_claim_opening_stays_grammar`·`::test_a_registry_read_failure_falls_back_to_the_mid_sentence_name_guard` |
| 조립 — 채점 노드가 해석기와 같은 판정의 줄거리 읽기를 받는다(위키 원천·판정 없음·줄거리 저장소 없음 = None) · 사고 강도 표(상위 티어 등급)·관측 반출 표 등재 | `test_plot_source.py::test_the_hallucination_recheck_reads_the_extraction_synopsis_only_on_subtitle_episodes` · `test_pipeline_assembly.py::test_score_node_is_assembled_with_the_synopsis_reader_for_the_hallucination_recheck` · `test_prod_profile.py::test_every_upper_tier_purpose_has_a_grade_not_a_token_budget` · `test_llm_observation.py::test_body_export_policy_is_an_explicit_table` |

### 출연진 명단 ↔ 레지스트리 연결 — 한 낱말 이름의 줄거리 이름 꼴 공개 · 본명 엔티티 없는 애칭 별칭의 본명 승격 (`pipeline/process/{name_policy,node,glossary}.py`·`pipeline/cast.py`)

| 단정 | 결정적 |
|---|---|
| 한 낱말 이름은 줄거리에 이름 꼴로 처음 나온 회차에 열린다 — 칭호 뒤(「Knight Commander Igris the Bloodred」)는 되고, 문장 첫머리·문장 끝 부호 뒤(닫는 홑따옴표·각주 번호가 붙어도, 말줄임표 뒤도)·줄 바뀐 문단 첫머리·관사 뒤·장소 전치사 뒤(of·from·to 등)·뒤에 대문자 낱말·하이픈 합성어·칭호 아닌 대문자 낱말 뒤·소문자는 안 된다 · 끝 부호 없는 복수 소유격·문장 중간 각주 번호 뒤는 열린다 · 운영 영향 조회가 잡은 앞뒤 낱말(Igris·Tank·Kaisel·Hana·Fushi)은 같은 회차를 낸다 | `tests/pipeline/process/test_name_policy_prose_axis.py::test_single_name_after_a_title_opens_inside_a_longer_epithet`·`::test_single_name_non_name_shapes_do_not_open`·`::test_single_name_after_a_plural_possessive_or_a_mid_sentence_citation_still_opens`·`::test_single_name_matches_the_impact_query_contexts` |
| 대상은 선언 라틴 표기가 전부 한 낱말인 명단 표시명 행뿐이다(한국어 띄어쓰기와 무관 — 여러 낱말 라틴 표기·칭호 낱말뿐인 행 제외) · 별칭 행·용어 표면은 근거를 받지 않고, 공개 회차는 내리기만 하며 더 이른 자막 근거는 그대로 둔다 · 공정 끝까지 돌면 그 행이 줄거리 회차로 열리고 라틴 전체 이름을 함께 선언한 행은 가려진 채 남는다 | `::test_single_name_axis_targets_rows_whose_latin_notations_are_all_one_word`·`::test_single_name_axis_lowers_only_the_display_row_of_an_eligible_entry`·`::test_single_name_axis_only_lowers_and_keeps_an_earlier_subtitle_basis` · `tests/pipeline/process/test_node.py::test_node_policy_opens_a_one_word_roster_name_at_its_first_name_shaped_prose_episode` |
| 출연 대조 게이트는 정체 별칭이 아니고 맞은 별칭 낱말이 그 인물 이름 낱말 우주 안이며 같은 인물에 맞은 다른 엔티티가 없는 별칭 일치만 본명 일치(`alias-promoted`)로 올린다 — 본명 엔티티가 있거나·정체 별칭이거나·칭호·이명이면 별칭 그대로 · 가면 연결 후보와 그 본명 쪽 좌표·정합 자동 병합은 바뀌지 않는다 · 초상은 승격분만 받는다 | `tests/test_cast.py::test_a_name_variant_alias_with_no_real_name_entity_promotes_to_real`·`::test_a_name_variant_alias_stays_alias_when_the_real_name_entity_exists`·`::test_a_spoiler_alias_never_promotes_even_as_a_name_variant`·`::test_a_title_or_epithet_alias_never_promotes`·`::test_alias_promotion_leaves_mask_link_candidates_and_the_real_side_unchanged`·`::test_alias_promotion_does_not_reach_the_reconcile_auto_join` · `tests/test_resolve.py::test_resolve_portrait_bridge_reaches_only_the_alias_the_gate_promoted` |
| 같은 출연 인물에 본명 축으로 여럿이 맞으면 근거가 가장 센 쪽(정확 > 이름 자리까지 맞은 부분명·앵커 근사 > 성 한 토큰 부분명)만 초상을 받고 가면 링크 본명 좌표도 그쪽 — 같은 세기끼리는 가르지 않고, 혼자 맞은 성 한 토큰 엔티티는 종전대로 초상 · 판정은 자동 병합의 이름 자리 판정과 같은 함수 | `tests/test_resolve.py::test_resolve_surname_only_entity_loses_the_portrait_to_the_given_name_entity`·`::test_resolve_exact_match_outranks_a_surname_only_partial`·`::test_resolve_lone_surname_only_entity_keeps_the_portrait` · `tests/test_cast.py::test_surname_only_partial_is_outranked_by_the_given_name_partial_on_the_same_member`·`::test_equal_rank_matches_on_the_same_member_are_not_split` |
| 승격된 애칭은 로스터와 잇지 않는다 — 표기는 애칭 자신의 음차(「데라」, 성씨 「타데라」 아님)·연결 표기 없음·로스터 심판 저장분 재사용 안 함(음차 저장분은 재사용) · 후보 없는 심판은 부르지 않는다 · 공정 끝까지 돌면 로스터 전체 이름 행(「타데라 류」)은 애칭의 1화가 아니라 자막이 부른 3화에 열린다 | `tests/pipeline/process/test_glossary.py::test_a_promoted_alias_keeps_its_own_transliteration_and_no_roster_link`·`::test_a_promoted_alias_does_not_reuse_a_stored_roster_judgment` · `tests/pipeline/process/test_node.py::test_node_promoted_alias_keeps_its_notation_and_leaves_the_full_roster_name_masked` |
| 승격 애칭 인물의 본명 표기 행(명단 이름 행의 라틴 표면과 그 장음을 접은 철자 → 그 행의 한국어 표시명, 엔티티 키 = 그 정책 행 키)이 번역 레인 글로서리에 더해진다 — 그 이름 행 자신의 공개 회차(3화)부터 번역 입력에 실리고 1~2화엔 없으며(애칭 행의 1화를 물려받지 않는다) 원어 레인 글로서리는 그대로다 · 이미 「류 데라」로 옮겨져 캐시에 든 「Ryu Tadera」는 3화 조립이 다시 옮긴다 · 승격이 아니거나(본명 엔티티가 따로 있음)·맞는 명단 이름 행이 없거나 둘이면 만들지 않고, 같은 원어를 가진 글로서리 행이 있으면 그 행이 권위다 · 번역 주입 목록은 긴 원어부터 싣는다 | `tests/test_view_glossary.py::test_translation_input_carries_the_real_name_row_from_its_own_reveal_episode`·`::test_a_cached_translation_that_misses_the_real_name_is_translated_again`·`::test_view_glossary_adds_the_real_name_rows_only_for_translated_lanes`·`::test_real_name_rows_need_a_promoted_alias_and_exactly_one_roster_name_row`·`::test_localize_prompt_lists_longer_glossary_sources_first` |
| 승격 애칭 인물의 본명 표기 행은 기계 행 가운데 유일하게 한국어 뷰 해시의 주입 성분에 실린다(생산 자리가 단 표식으로 가른다 — 같은 출처·단계 칸의 다른 기계 행·애칭 음차 행은 계속 빠진다) — 원문이 그 본명을 부르는 3화 이후 뷰만 움직이고, 1~2화는 번역 콜이 공개 전 이름의 행을 주입하지 않아 성분에도 없다 · 사람 권위 행은 종전 그대로다 | `tests/test_view_glossary.py::test_the_real_name_row_moves_the_translated_view_hash_from_its_reveal_episode` · `tests/test_input_hash.py::test_the_injection_component_takes_the_deterministic_real_name_row_only_once_injectable` |
| 승격 애칭 인물의 본명 명단 행(출연 목록 본명과 라틴 표면이 같은 명단·자막 이름 행이 하나일 때)은 공개 전 회차에 [???] 대신 이미 공개된 애칭으로 바뀐다 — 1~2화 「Ryuu Tadera」·「Tadera Ryuu」·소유격은 원어 뷰 게이트·번역 레인 앞 게이트 모두 「Dera」, 번역 뒤 게이트의 「타데라 류」는 「데라」(조사는 새 이름에 맞춘다), 조립 경로에서 원어 뷰는 「Dera」·번역기는 본명을 받지 않고 번역 뷰는 「데라」 · 대체 짝은 그 행 표면 → 출연 목록 일반 별칭과 같은 원어의 공개된 이름 행뿐(같은 가족 「Ken Tadera」는 토큰) · 3화부터 원문 그대로 · 애칭이 아직 공개 전이면 토큰 · 정체 별칭으로 적힌 애칭은 승격되지 않아 대체 없음 · 같은 항목에 정체 별칭이 함께 나오면 토큰 · 병렬 구문이 이름 낱말만 잡은 구간은 토큰 | `tests/test_mask_promoted_nickname_fallback.py::test_real_name_before_its_reveal_becomes_the_revealed_nickname`·`::test_the_real_name_row_and_the_nickname_are_the_only_pair`·`::test_post_translation_gate_uses_the_same_nickname`·`::test_from_the_real_name_reveal_the_text_stays`·`::test_a_nickname_not_yet_revealed_keeps_the_mask_token`·`::test_an_identity_alias_is_never_used_in_place_of_the_real_name`·`::test_an_identity_alias_beside_the_real_name_blocks_the_nickname`·`::test_a_partial_parallel_mention_of_the_real_name_stays_masked`·`::test_assembled_original_and_translated_views_agree_on_the_nickname` |

### 검역 미래 증거 — 이번 회차 이하에서 이미 공개된 이름을 다시 부른 것뿐인 이름 공개 사실은 표집 뒤에 선별에서 빠진다 (`pipeline/subtitle/score.py`)

| 단정 | 결정적 |
|---|---|
| 2화에 공개된 전체 이름의 7화 재호출(모델 「이름이 밝혀졌다」 문형·대사 스캔)은 빠지고 같은 회차 사건·사망은 남아 심판 앞에 실린다 — 반각·가운뎃점 차이는 매처 좌표로 같은 이름 · 같은 표면이라도 정체 연결·본명·다른 이름·관계를 실은 서술은 남는다 · 공개 기준은 이번 회차 이하(첫 공개가 미래면 남고 예고 구간 공개는 다음 화) · 다른 스크립트 표기는 잇지 않는다 · 공개 회차 조회 실패면 빼지 않고 그 산출은 캐시하지 않는다 · 위키 원천 회차도 같은 경로(공개 근거는 자막 사실뿐 — 자막 공개가 없으면 아무것도 안 뺀다) | `tests/test_score_revealed_names.py::test_a_future_name_fact_repeating_an_already_revealed_name_is_left_out`·`::test_a_same_surface_fact_carrying_new_information_stays_in_the_evidence`·`::test_only_names_revealed_by_the_scored_episode_count_as_already_revealed`·`::test_a_failed_reveal_lookup_keeps_the_full_evidence_and_is_not_cached`·`::test_a_wiki_episode_uses_only_subtitle_reveals` |
| 상한 경로: 빼기 없는 풀에서 같은 규칙으로 표집한 뒤 그 결과에서만 뺀다 — 다른 사실의 선별 집합이 빼기 없는 선별과 같고(표집이 고르던 원거리 사건이 밀려나지 않는다) 일련번호·면제 번호만 당겨지며 빈 칸은 다시 채우지 않는다 · 절단 수는 상한이 잘라낸 나머지 사실 수(뺀 재호출은 세지 않는다) | `tests/test_score_revealed_names.py::test_the_capped_selection_samples_the_full_pool_before_dropping_repeated_names` |

### 이름 가림의 철자 변형 축 — 정책 표면과 낱말마다 철자 키가 같은 본문 구간을 같은 이름으로 가린다 (`gates/name_exposure.py`·`pipeline/materialize/gates.py`)

| 단정 | 결정적 |
|---|---|
| 철자 키는 장음(uu·ou·oo·자음 앞 oh·마크론)·겹자음·l/r·v/b만 접고 다른 소리(「Tadera」/「Dera」·「Yeager」/「Jaeger」)는 가른다 | `tests/test_name_exposure_spelling_variants.py::test_spelling_key_folds_long_vowels_double_consonants_and_l_r`·`::test_spelling_key_keeps_different_sounds_apart` |
| gate①은 공개 전 회차에 가리는 이름의 철자 변형(「Ryuu Tadera」 정책 · 본문 「Ryu Tadera」·「Ryū Tadera's」)을 가리고 공개 회차부터는 두며, 가린 변형 구간을 가린 표면으로 기록한다 · 요약 게이트 검출 축도 같은 구간을 누출로 센다 · 번역 주입은 가리는 이름의 다른 철자로 등재된 행을 빼고, 번역 뒤 게이트의 원문 근거 판정은 변형 철자도 근거로 센다 | `::test_gate1_masks_a_spelling_variant_of_a_masked_name_before_its_reveal`·`::test_gate1_reports_the_variant_it_masked`·`::test_prose_leaks_counts_a_spelling_variant_as_a_leak`·`::test_injection_drops_a_glossary_row_spelled_as_a_variant_of_a_masked_name`·`::test_grounding_keeps_a_name_group_whose_variant_spelling_is_in_the_source` |
| 안전장치 — 이 회차에 가리지 않는 표면(공개된 다른 인물 등)과 키가 같으면 그 키를 쓰지 않고(가린 표면 그대로의 등장은 계속 가린다), 키 6자 미만 한 낱말은 쓰지 않으며, 표면 낱말이 대문자면 본문도 대문자·숫자 붙은 낱말과 줄을 넘는 구간 제외·표면과 접힘까지 같은 구간은 더하지 않는다 · 가려진 사람끼리 키가 같으면 그대로 가린다 | `::test_variant_is_not_masked_when_its_key_matches_a_surface_revealed_for_another_person`·`::test_variant_axis_ignores_short_single_words_but_takes_long_ones`·`::test_variant_axis_needs_name_shaped_words_and_skips_the_surface_itself`·`::test_two_masked_people_sharing_a_key_still_mask_the_variant` |
| 공개 근거 없는 명단·자막 sentinel 행(공개 회차·근거 열 모두 빔)은 변형 색인의 가리는 쪽에서 빠진다 — 원천이 공개한 다른 철자(최애의 아이 「Ryosuke Sugano」, 명단 「Ryousuke Sugano」)를 전 회차 가리지 않고 명단 표면 그대로는 종전대로 가리며, 검출 축도 같은 정의를 쓴다 · 레지스트리 행(본명 등)·수동 행·근거 열이 있는 행의 sentinel은 변형까지 가린다 · 공개 회차가 있는 행은 종전대로 · 빠진 행은 막는 쪽에도 들지 않아 키가 같은 다른 미공개 행의 변형 가림을 막지 않는다 | `::test_unevidenced_sentinel_row_does_not_mask_spelling_variants_but_keeps_its_exact_surface`·`::test_sentinel_rows_with_authority_keep_masking_spelling_variants`·`::test_revealed_later_row_still_masks_its_variant_before_the_reveal`·`::test_unevidenced_sentinel_row_does_not_block_another_rows_variant` |

### 인물 관계도 반복·노드 손실 — 서술 도입 + 최신 보존 · 강화 상한 해제 · 단독 별칭 노드 (`pipeline/materialize/fold.py`·`pipeline/cast.py`·`llm/prompts_extract.py`)

| 단정 | 결정적 |
|---|---|
| 관계도 인물 설명은 도입 문단 + 최근 강화 하나만 남는다(실측 체인소 맨: 도입 뒤 문단 91%가 정체 재소개) · 같은 대상과의 관계 설명도 같은 축 · 항목별 보충 설명은 도입 항목 + 최근 3개 · 남는 문단이 2개 이하면 종전 잇기와 바이트까지 같다(포함 판정 동일 — 그런 뷰는 해시가 안 움직인다) · 세계관 등 다른 블록은 종전대로 상한 안 강화를 전부 잇는다 | `tests/test_fold.py::test_fold_character_graph_description_keeps_intro_and_latest_strengthen_only`·`::test_fold_character_graph_relation_description_keeps_intro_and_latest`·`::test_fold_character_graph_sub_description_keeps_intro_and_recent_three_items`·`::test_fold_character_graph_two_paragraph_card_matches_the_legacy_join_byte_for_byte`·`::test_fold_world_memo_still_joins_every_paragraph_within_the_cap` |
| 관계도는 강화 상한을 끈다 — 상한 창이 밀려도 중간 회차 delta의 관계가 남는다(실측 체인소 맨 12화: 아키 5화 delta가 밀려 「아키→파워」가 끊겨 파워 노드가 빠짐) | `tests/test_fold.py::test_fold_character_graph_relations_survive_past_the_strengthen_cap` |
| 서술 보존 축 블록은 잘려 나간 문단의 환각 인용을 자문에서 뺀다 — 남은 문단 인용(정규화 대조)과 인용 없는 옛 판정은 남는다 | `tests/test_fold.py::test_fold_character_graph_drops_hallucination_claims_of_trimmed_paragraphs` |
| 출연 게이트는 정체 별칭이 아니고·같은 출연 인물에 맞은 다른 엔티티가 없고·단역이 아닌 별칭 단독 일치에 표출 자격을 준다(번역 이름 「Bat Devil」↔로마자 본명 「Koumori no Akuma」) — 매칭 종류는 별칭 그대로라 글로서리 처분(별칭 용어)·가면 본명 좌표는 바뀌지 않는다(초상은 아래 「단독 별칭 초상」 절) · 본명 엔티티와 공존·정체 별칭·단역이면 종전대로 막힌다 | `tests/test_cast.py::test_cast_gate_sole_translated_alias_is_allowed_but_stays_an_alias_match`·`::test_cast_gate_alias_coexisting_with_the_real_name_entity_stays_blocked`·`::test_cast_gate_spoiler_alias_stays_blocked_even_when_it_is_the_only_entity`·`::test_cast_gate_sole_alias_of_a_background_member_stays_blocked` |

### 추출·수집 위생 — 원천 밖 개념어 지시·빈 추론 카드·주제 키 이름 칸·빈 응답 사유·보이지 않는 문자·보강 본문 언어 (`llm/prompts_extract.py`·`pipeline/materialize/limits.py`·`pipeline/extract/grounding.py`·`llm/gemini.py`·`llm/transport.py`·`pipeline/extract/call.py`·`adapters/text.py`·`pipeline/subtitle/enrich.py`)

| 단정 | 결정적 |
|---|---|
| 추론 보드는 본문(`detail`)이 비거나 공백뿐이거나 문자열이 아닌 카드를 합계 배분 전에 뺀다 — 빈 카드가 칸을 차지해 내용 카드를 밀지 않고, `meta` 열별 수도 남은 카드 기준이다(체인소 맨 2화 제목만 있는 카드 8장) | `tests/test_view_limits.py::test_deduction_board_drops_cards_without_detail_before_the_total`·`::test_deduction_board_empty_cards_do_not_take_slots_from_cards_with_detail` |
| 주제 키 블록(회차 요약 등)은 키에도 저장에도 안 쓰이는 delta 이름 칸을 어휘 검사하지 않는다(주술회전 29화 「Jujutsu Kaisen … Synopsis」의 'Kaisen' 오탐 격리) · 엔티티 키 블록(전투 기록)의 이름 칸은 그대로 검사 · 주제어 필드는 이름과 같은 문자열이어도 계속 검사 | `tests/test_extract_grounding.py::test_validate_grounding_skips_the_unused_name_slot_of_an_episode_summary`·`::test_validate_grounding_still_checks_the_name_of_an_entity_keyed_block`·`::test_validate_grounding_checks_a_topic_word_equal_to_the_delta_name` |
| Gemini 빈 응답은 `promptFeedback.blockReason`(없으면 첫 후보 `finishReason`)을 콜 관측과 예외의 provider 코드로 남긴다 — 닫힌 어휘 꼴만 싣고 자유 문면은 버린다 · 타임아웃 재시도를 다 태운 실패는 예외에 실제 시도 수가 붙어 콜 관측도 그 수로 남는다 | `tests/test_gemini_client.py::test_an_empty_candidate_records_the_block_reason_the_provider_gave`·`::test_a_timeout_that_exhausts_the_retries_records_every_attempt_it_burned` |
| 추출 호출 실패의 격리 사유 문면에 예외의 실패 사유·provider 코드가 붙는다(provider 설명은 싣지 않음) · 사유 속성이 없는 예외는 종류명만 | `tests/test_extract_call.py::test_generate_grounded_call_failure_names_the_reason_and_provider_code`·`::test_generate_grounded_call_failure_without_attributes_keeps_the_type_name_only` |
| 수집 입구가 곡명(인포박스·위키 표)·회차 제목(TMDB)·인물 이름(AniList)에서 보이지 않는 서식 문자(폭 없는 공백·BOM·소프트 하이픈·방향 표식·단어 결합자)를 뗀다 — NBSP·일반 공백 처리는 종전 그대로(체인소 맨 「Rendezvous」+U+200B) | `tests/test_http_transports.py::test_infobox_song_title_drops_a_trailing_zero_width_space_from_the_page_name`·`::test_plain_text_drops_invisible_format_chars_but_keeps_whitespace_rules`·`::test_wiki_table_song_cell_drops_the_zero_width_space_of_a_linked_page_name`·`::test_tmdb_episode_titles_drop_invisible_format_chars`·`::test_anilist_character_names_drop_invisible_format_chars` |
| 보강 후보 본문이 한글을 담거나 가나·한자가 라틴 글자보다 많으면 하네스·채점 콜 없이 자동 반려한다(재판정은 대상 아님) · 영어 본문 속 짧은 원어 병기는 종전대로 판정 | `tests/test_enrich.py::test_enrich_non_english_body_auto_rejects_before_harness_and_scoring`·`::test_enrich_english_body_with_an_original_script_annotation_is_judged_as_usual` |

### 본문 속 줄 번호 표기 — 추출 파서와 물질화 읽기 표면이 「(line 7)」 류를 걷어낸다 (`pipeline/extract/line_markers.py`·`pipeline/extract/schema.py`·`pipeline/store_bridge.py`·`llm/prompts_extract.py`)

| 단정 | 결정적 |
|---|---|
| 괄호 안이 줄 번호 참조뿐인 덩어리(「(line 7)」·「(Line 7)」·「(lines 14, 15)」·하이픈·대시 범위·세미콜론 반복·and 목록·「[line 7]」)를 지우고 남은 공백·부호를 정리한다(「villagers (line 7), and」 → 「villagers, and」 · 「Dera (line 4).」 → 「Dera.」 · 줄 머리 표기는 뒤 공백째 · 줄 바꿈 보존 · 맞닿는 낱말 사이엔 공백 하나) · 괄호 안에 다른 낱말이 섞이거나 괄호 밖이면 그대로(「(line of sight)」·「(the front line)」·「(lines of text)」·「Line 3 of the poem」·「(see line 7)」·「(L7)」) | `tests/test_extract_line_markers.py::test_strip_line_markers_removes_bracketed_line_citations`·`::test_strip_line_markers_keeps_prose_that_is_not_a_bare_line_citation` |
| 중첩 payload의 문자열 리프를 모두 지우고 키·비문자열 값은 그대로, 입력은 고치지 않는다 · 표기 없는 payload는 같은 객체를 돌려준다(물질화 입력 해시 불변) · 튜플은 튜플로 · 한국어 본문은 표기만 빠진다 | `::test_strip_line_markers_cleans_every_string_leaf_of_a_nested_payload`·`::test_strip_line_markers_leaves_mapping_keys_alone`·`::test_strip_line_markers_returns_the_same_object_for_a_clean_payload`·`::test_strip_line_markers_returns_the_same_tuple_shape_when_it_cleans_a_tuple`·`::test_strip_line_markers_leaves_korean_text_intact_except_the_marker` |
| 추출 파서가 delta 이름·payload의 표기를 검증·민팅 앞에서 지우고(주제어도 지운 값) 인용 칸은 그대로 넘긴다 | `tests/test_extract_schema.py::test_parse_extraction_strips_inline_line_markers_but_keeps_the_citation_field` |
| 저장되는 사실은 표기를 지운 본문(전투 원인·후일담)이고 이름도 지운 값으로 민팅되며, 근거 줄 번호는 인용으로 그대로 남는다(황천의 츠가이 2·3화 실측) | `tests/test_extract_node.py::test_run_stores_the_delta_without_inline_line_markers_and_keeps_its_citations` |
| 물질화 읽기 표면이 파서 이전에 저장된 사실의 표기를 지운다 — delta id·인용 줄은 저장값 그대로 · 표기 없는 사실의 payload·본문은 저장값과 같다 · 저장 행은 고치지 않는다 | `tests/test_store_bridge.py::test_materialize_reads_a_stored_fact_without_inline_line_markers_and_keeps_its_ids` |
| process 읽기 표면(시즌 요약 롤링·압축 입력·글로서리 스캔 리프)도 저장된 사실의 표기를 지운다 — delta id 그대로 · 표기 없는 사실의 본문은 종전과 같다 | `tests/test_store_bridge.py::test_process_reads_a_stored_fact_without_inline_line_markers_and_keeps_its_id` |

### 과잉 가림 1차 — 사람이 고정한 공개 회차 보호·소유격 이름 원천 대조·전부 대문자 한 낱말 축·공개 용어 방패 (`pipeline/process/name_policy.py`·`pipeline/process/node.py`·`gates/sourced_names.py`·`pipeline/materialize/gates.py`·`pipeline/materialize/node.py`·`pipeline/rescan_cli.py`·`pipeline/rescan_impact.py`)

| 단정 | 결정적 |
|---|---|
| 근거 열이 manual인 저장 행은 이번 계산이 공개 회차를 되돌리지 않는다 — 출처는 저장값 그대로(가림 동작 불변) · 이번 계산이 낸 수동 등록 행은 고정 행을 이긴다 · 고정이 아닌 레지스트리 행은 종전대로 이번 값이 이긴다 · 표면이 고정 때보다 늘면(레지스트리·명단 모두) 공개를 앞당긴 고정은 버리고 종전 병합으로 돌아가지만, 공개를 늦춘 고정은 그대로 선다(표면이 줄었다 되돌아와도) · 공정 끝까지 돌아도 고정이 남는다 · 고정 행의 표면이 바뀌면(유지·폐기 모두) 경보 표식을 남긴다 | `tests/pipeline/process/test_name_policy.py::test_merge_with_stored_keeps_a_reveal_a_person_pinned_over_the_fresh_computation`·`::test_merge_with_stored_lets_a_fresh_manual_registration_replace_a_pinned_row`·`::test_merge_with_stored_still_lets_the_fresh_value_win_over_an_unpinned_deterministic_row`·`::test_merge_with_stored_drops_a_pin_when_the_row_gained_a_surface`·`::test_merge_with_stored_keeps_a_later_pin_even_when_the_row_gained_a_surface`·`::test_pinned_surface_changes_names_pinned_rows_whose_surfaces_moved`·`tests/pipeline/process/test_node.py::test_node_policy_keeps_reveals_a_person_pinned_through_a_full_run`·`::test_node_policy_raises_an_alert_when_a_pinned_row_gains_a_surface` |
| 근거 열 초기화 도구는 고정 행을 거부하고, 재처리 영향 미리보기는 고정 행을 「고정 — 움직이지 않음」으로 보고한다(앞당겨질 때·늦어질 때 모두) | `tests/test_rescan_cli.py::test_reset_refuses_a_row_whose_reveal_a_person_pinned`·`tests/test_rescan_impact.py::test_policy_simulation_reports_a_pinned_row_as_not_moving_either_way` |
| 이름 자신이 소유격을 품으면(「Turbo Granny's Curse」) 원천의 같은 소유격 등장이 그 이름을 부른다 — 굽은 작은따옴표도 같고, 가림 해제 경로에서 행·이어진 한국어 표기가 함께 풀린다 · 서술(「cursed by Turbo Granny」)은 부르지 않는다 · 표면이 소유격을 붙이지 않은 자리(「Reiner Armor」·「Levi Squad」)는 원천의 소유격 서술로 불리지 않는다 · 칭호를 뗀 몸통 대조와 누출 묶음 변형 대조도 같은 자리 규칙이다 | `tests/test_unsourced_names_translation.py::test_a_possessive_name_is_called_by_the_same_possessive_in_the_source`·`::test_a_descriptive_mention_does_not_call_a_possessive_name`·`::test_a_name_without_a_possessive_is_not_called_by_a_possessive_description`·`::test_name_pattern_accepts_the_source_possessive_only_where_the_surface_has_one`·`::test_a_partial_token_run_keeps_the_possessive_mark_of_its_own_position`·`::test_the_group_variant_check_accepts_a_possessive_name_of_common_words`·`::test_a_curly_possessive_ability_name_the_source_called_is_released_on_the_masking_path` |
| 전부 대문자 한 낱말 표기(3자 이상·칭호 낱말 제외)는 줄거리에 대소문자까지 같은 꼴로 처음 나온 회차에 열린다 — 보통 낱말·문장 첫머리 대문자·대문자 연속열(제목, 줄 바뀐 앞 줄 끝은 이웃 아님)·숫자가 붙은 낱말은 세지 않는다 · 키는 대문자 원형이라 같은 철자의 다른 대소문자 행(인물 「Rose」)은 근거를 받지 않는다 · 자막 행은 더 이를 때만 내리고(근거 열 link, 출처 자막 그대로) 같거나 늦으면 종전 · 한 낱말 명단 행도 같다 · 공정 끝까지 돌면 ORDER가 5화에 열린다 | `tests/pipeline/process/test_name_policy_prose_axis.py::test_prose_all_caps_first_seen_counts_only_the_exact_upper_case_form`·`::test_build_policy_lowers_a_subtitle_row_to_the_all_caps_prose_episode`·`::test_build_policy_keeps_the_subtitle_episode_when_the_caps_axis_is_not_earlier`·`::test_build_policy_lowers_a_one_word_all_caps_roster_row`·`::test_all_caps_evidence_does_not_open_a_differently_cased_roster_name`·`::test_all_caps_axis_skips_title_words_and_caps_runs_across_a_line_break`·`tests/pipeline/process/test_node.py::test_node_policy_opens_an_all_caps_subtitle_name_at_its_first_exact_case_prose_episode` |
| 정책 행이 없는 용어는 원문이 처음 부른 회차 이후(원천을 받으면 원천이 부른 뒤) 공개된 이름으로서 방패다(「카이셀린」 안의 「카이셀」은 남고 혼자 선 「카이셀」은 가린다) · 공개된 가림 제외 행(집단 지칭)과 그 글로서리 표기도 방패다 · 다만 가리는 이름을 낱말로 품으면 방패가 아니다 — 한국어 표기에만 든 이름(「리바이 반」·「시조 유미르」, 누출 검사·잔존 가림이 그대로 잡는다), 원어 토큰이 같은 이름(「Eren Kruger's Legacy」·장음 부호 「Ryū Tadera」↔「Tadera Style」·복수형 「Ackermans」) · 붙여 쓴 「리바이반」·「지크파」도 같다(한국어 낱말 경계가 아니라 그 이름의 로마자가 원어 낱말 첫머리에 있는지로 판정 — Levi⊄Special Operations Squad, 짧은 로마자 Al·Cia가 「Special」 중간에 든 것은 인정 안 함) · 한국어 표기 안에서 이름 뒤가 비었거나 조사·호칭뿐이거나 그런 말의 앞부분이면(「카이가」·「유키와」·「린네」·「신조」⊂「신조차」·「텐마」·「카이하」) 방패가 아니다 · 가림 제외 행은 라틴 표면 하나라도 가리는 이름 토큰을 품으면 행 전체가 방패가 아니다 · 조사처럼 보이는 음절이 붙은 「카이로스」는 원어 Kairos가 Kai를 품어 방패다 · 기능어(of·the)는 대조에서 빠져 무관한 용어 방패를 끄지 않는다 | `tests/test_mask_revealed_name_shield.py::test_a_revealed_term_shields_a_later_name_inside_it`·`::test_a_term_that_carries_a_masked_name_token_is_not_a_shield`·`::test_a_revealed_group_row_and_its_glossary_notation_are_shields`·`::test_a_group_whose_korean_label_names_a_hidden_person_is_not_a_shield`·`::test_a_term_whose_korean_label_names_a_hidden_person_is_not_a_shield`·`::test_a_term_sharing_a_folded_or_plural_name_token_with_a_hidden_name_is_not_a_shield`·`::test_function_words_of_masked_names_do_not_switch_off_an_unrelated_term_shield`·`::test_a_term_shield_needs_the_source_to_have_called_the_term_when_a_source_is_given`·`::test_a_glued_korean_label_with_a_hidden_name_is_not_a_shield_either`·`::test_a_term_with_a_particle_like_syllable_after_the_hidden_name_keeps_its_shield`·`::test_a_korean_label_that_is_the_hidden_name_plus_a_particle_is_not_a_shield`·`::test_a_korean_label_whose_tail_starts_a_particle_is_not_a_shield`·`::test_a_short_romanization_inside_an_unrelated_word_does_not_validate_a_shield`·`::test_an_exempt_row_is_vetoed_when_any_of_its_latin_surfaces_carries_the_hidden_name` |
| 방패는 번역 뷰 해시의 마스킹 성분에 실린다 — 원문이 부르는 라틴 방패 표기만 레인별로(한국어 표기는 싣지 않음, 장음 부호·굽은 따옴표 표기 포함) · 원어 뷰에는 싣지 않는다 · 라틴 방패는 원어 기준이라 기계 한국어 표기가 바뀌어도 같다 · 새 출처 방패는 원어(라틴 표기)를 함께 실어 한국어 표기만 방패가 돼도 해시가 움직인다 | `tests/test_localize_canon.py::test_shield_rows_ride_only_translated_views_and_only_where_the_core_names_the_shield`·`::test_shield_rows_count_accented_and_curly_latin_shields`·`tests/test_mask_revealed_name_shield.py::test_the_latin_shield_does_not_depend_on_the_machine_korean_label`·`::test_a_korean_only_shield_carries_its_source_spelling_into_the_hash` |

### 단독 별칭 초상 — 원어 이름이 자막에 불린 회차부터 출연 목록 초상 (`pipeline/materialize/resolve.py`·`pipeline/cast.py`·`pipeline/materialize/node.py`·`pipeline/assembly.py`·`pipeline/store_bridge.py`·`pipeline/subtitle/speaker_reveal.py`)

| 단정 | 결정적 |
|---|---|
| 단독 별칭 노드(번역 이름 「Bat Devil」 ↔ 출연 목록 「Koumori no Akuma」)는 원천 자막이 그 인물의 원어 이름을 부른 회차부터 출연 목록 초상을 받는다 — 평소 규칙의 회차(행 값 → 노드 이름 공개)와 호출 회차 중 늦은 쪽 · 호출이 노드보다 늦으면 그때까지 노드만 선다(「Ant King」 ↔ 「ベル」형) · 호출 근거가 없으면 초상 없음(`reveal_gaps`) · 수집 행의 노출 회차도 하한을 건너뛰지 않는다 · 정체 노출형 자산은 여전히 가면→본명 링크를 기다린다 · 정체 별칭 일치는 단독이어도 초상 다리가 아니다 | `tests/test_resolve.py::test_resolve_sole_alias_node_gets_the_cast_portrait_once_the_native_name_is_called`·`::test_resolve_sole_alias_portrait_waits_for_a_native_name_called_after_the_node`·`::test_resolve_sole_alias_without_a_native_call_keeps_the_node_without_the_portrait`·`::test_resolve_sole_alias_floor_also_holds_a_collected_reveal_row`·`::test_resolve_sole_alias_identity_suspect_portrait_still_needs_the_real_name_link`·`::test_resolve_spoiler_alias_never_gets_the_portrait_even_with_a_native_call` |
| 원어 이름 첫 호출은 원어 전체명·구분자 조각(2자 이상)의 가장 이른 호출이다 — 두 인물이 나눠 가진 조각·누군가의 정체 별칭과 같은 키는 받지 않는다 · 조사 「の」로 이은 본명도 받는다 · 라틴 전체명은 축이 아니다 · 구분자 없는 한자 성명은 자르지 않는다 | `tests/test_subtitle_speaker_reveal.py::test_first_native_calls_take_the_earliest_call_of_a_full_name_or_fragment`·`::test_first_native_calls_skip_a_fragment_shared_by_two_people`·`::test_first_native_calls_skip_a_key_that_is_someone_s_spoiler_alias`·`::test_first_native_calls_keep_a_no_particle_name_and_ignore_latin_full_names`·`::test_first_native_calls_do_not_cut_a_kanji_name_without_a_separator` |
| 저장소는 이름 정책 자막 축과 같은 이름 공개 사실(모델·대사 스캔·화자 표기 근거)을 호출로 센다 — 결정적 스캔은 같은 회차 모델 사실과 겹치면 적재되지 않아 모델 사실을 빼면 첫 호출을 놓친다 · 구분자 조각 호출도 센다 · 사건 사실은 아니다 · 예고 사실은 다음 화 | `tests/test_store_bridge.py::test_cast_native_calls_read_the_name_facts_the_name_policy_reads` |
| 게이트가 잡 단위로 한 번 읽은 호출 회차를 싣고 관계도 노드에 초상이 붙는다 · 판별이 조립과 같은 해시를 보고, 호출 근거가 늦어지면 그 경계의 판은 다시 조립된다 | `tests/test_materialize_node.py::test_sole_alias_graph_node_gets_the_cast_portrait_and_the_judge_agrees` |
| 단독 별칭 초상 하한 지도(초상을 가르는 노드만)가 레지스트리 지문에 실린다 — 하한이 바뀌면 지문이 움직이고 무관한 인물의 새 호출은 움직이지 않으며, 하한이 없는 작품은 종전 지문 · 하한이 늦어지면 요청 구간 밖의 이미 산출된 원어 뷰도 해시 비교에 올라 초상이 걷힌다(번역 뷰와 갈리지 않게) | `tests/test_materialize_node.py::test_registry_digest_moves_with_a_sole_alias_portrait_floor_only`·`::test_a_moved_portrait_floor_sweeps_english_views_outside_the_requested_range` |

### TMDB 표시 전용 — 회차 개요·회차명의 AI 입력 제외(작품명 한 줄은 글로서리 작품 칸 허용) (`pipeline/materialize/harness_loop.py`·`pipeline/scoring_bridge.py`·`pipeline/assembly.py`·`pipeline/subtitle/synopsis/`·`llm/prompts_synopsis.py`·`adapters/tmdb.py`·`adapters/http_tmdb.py`·`evalset/ab/subtitle_synopsis/`)

| 단정 | 결정적 |
|---|---|
| 뷰층 심판 카드에는 프로젝션이 심는 작품 표시명·회차명·곡 링크가 없다(TMDB·YouTube·Spotify 값 — AI 입력 금지) · 심판 채점기가 받는 카드에도 없다 | `tests/test_scoring_bridge.py::test_view_cards_projected_title_fields_are_excluded_from_cards`·`::test_view_judge_prompt_any_view_omits_projected_titles` |
| 작품명·회차명만 남은 뷰는 판정 대상이 아니다(빈 입력 무판정 방지) · 두 값이 바뀌어도 심판 입력 지문은 같다(재채점 없음) | `tests/test_harness_loop.py::test_view_has_judge_input_projected_titles_only_view_returns_false`·`::test_judge_input_digest_projected_titles_changed_digest_unchanged` |
| 의미 누수 자문에는 프로즈만 간다 — 작품 표시명·회차명이 프롬프트에 없다 | `tests/test_harness_wiring.py::test_semantic_advice_prompt_omits_projected_title_fields` |
| 번역 뷰 심판의 확정 표기는 심판이 보는 본문으로 고른다 — 회차명(TMDB)에만 나오는 표기는 싣지 않는다 | `tests/test_harness_wiring.py::test_judge_glossary_translated_view_title_only_term_is_not_listed` |

### OpenAI 대체 프로파일 — 채점 칸 Sonnet 5·검수 전용 (`config/pipeline.prod.toml`·`llm/anthropic.py`·`orchestration/config.py`·`orchestration/lifecycle.py`

| 단정 | 결정적 |
|---|---|
| 대체 프로파일의 채점 용도 9종은 전부 등급(사고 끔으로 새지 않음) — 심판만 medium·응답 대기 300초, 나머지 low · Sonnet 5.5 아님 | `tests/test_prod_profile.py::test_the_claude_fallback_scoring_purposes_keep_their_thinking_grade` |
| 대체 프로파일은 로더 전량을 통과하고, default와 채점 칸(claude-sonnet-5·anthropic)·검수 전용 표시·심판 사고 등급과 응답 대기만 다르다 · 자막 derive·줄거리·임베딩은 OpenAI 그대로 · 조립하면 채점 모델은 Anthropic 클라이언트, derive·임베딩은 OpenAI | `tests/test_prod_profile.py::test_every_loader_accepts_the_claude_fallback_profile`·`::test_the_claude_fallback_profile_differs_from_default_only_by_the_scoring_assignment`·`::test_the_claude_fallback_profile_keeps_the_openai_only_roles_on_openai`·`::test_the_claude_fallback_profile_routes_scoring_to_anthropic_and_the_rest_unchanged` |
| Sonnet 5의 사고 끔은 disabled, 등급은 adaptive+effort | `tests/test_anthropic_client.py::test_thinking_values_map_to_the_per_model_request_fields` |
| runner.review_only·defer_embedding — 생략 = 거짓, 선언하면 스냅샷에 실림, 불리언 아니면 거부 · defer_embedding은 review_only와만(새 회차 잡은 임베딩 필수) | `tests/test_config.py::test_review_only_defaults_to_false_when_runner_omits_it`·`::test_review_only_is_loaded_and_snapshotted_when_declared`·`::test_review_only_rejects_non_boolean_values`·`::test_defer_embedding_defaults_to_false_when_runner_omits_it`·`::test_defer_embedding_is_loaded_and_snapshotted_with_review_only`·`::test_defer_embedding_without_review_only_is_rejected`·`::test_defer_embedding_rejects_non_boolean_values` |
| 검수 전용 프로파일은 온보딩·이미 만든 회차를 넘는 증분을 failed 행+사유로 거부(실행 0) · 1~진행 회차 반영 잡은 돈다 · 구간 생략 증분은 요청 구간을 공집합으로 바꿔 명령 소화 전용으로 돈다 | `tests/test_lifecycle.py::test_review_only_profile_new_work_job_is_rejected_with_failed_row`·`::test_review_only_profile_reflection_over_made_episodes_runs`·`::test_review_only_profile_open_range_incremental_runs_as_command_only` |
| 검수 전용 잡은 자막 derive·줄거리 0단위(판정도 0회차) · 임베딩은 defer_embedding일 때만 미룸(미커버를 격리로 세지 않고 기록), 아니면 검수 전용이어도 임베딩이 돈다 | `tests/test_subtitle_derive.py::test_derive_review_only_job_plans_no_units`·`tests/test_subtitle_synopsis_node.py::test_plan_review_only_job_is_empty_and_verdict_counts_nothing`·`tests/pipeline/process/test_node.py::test_node_deferring_embedding_plans_none_and_verdict_does_not_count_it`·`::test_node_review_only_without_deferral_still_embeds` |
| 검수 전용 잡은 보강 0단위(후보도 안 만듦 — 기본 잡이 같은 공백을 이어 받음) · 원천 사실 명령(접기 키 값 교정·보강 승격)은 임베딩을 미룰 때만 미소화 잔존+경보 마커, 임베딩이 돌면 소화 · 뷰 직접 교정·재생성은 늘 소화 | `tests/test_enrich.py::test_a_review_only_job_plans_no_enrichment_and_leaves_the_gap_for_the_next_job`·`tests/test_increment.py::test_review_only_job_defers_source_fact_commands_only_while_embedding_is_deferred` |

### 카드 출처 — 누적 카드의 회차별 사실 (`pipeline/materialize/card_target.py`·`fold.py`·`node.py`·`store_pg.py`, 0195)

| 단정 | 결정적 |
|---|---|
| 도입·강화가 한 카드로 접히면 출처도 회차마다 하나 — 사실 안 위치·그 사실이 지금 보여 주는 값만(이름 축은 도입분), 카드 표지는 종전 좌표 그대로 | `tests/test_card_sources.py::test_merged_card_lists_every_episode_fact_with_the_values_it_still_shows` |
| 서술 보존 축이 잘라 낸 문단의 사실은 출처가 아니다 | `tests/test_card_sources.py::test_sources_drop_the_episode_fact_whose_paragraph_retention_cut` |
| 출처마다 그 사실 체인의 저장 키(대표로 묶인 표기별 키가 다를 수 있다) | `tests/test_card_sources.py::test_each_source_carries_the_stored_key_of_its_own_chain` |
| 종료 신호(소멸)로 닫힌 전투 카드의 출처는 본문 사실 회차 | `tests/test_card_sources.py::test_closed_battle_source_points_at_the_body_fact_not_the_closing_signal` |
| 같은 내용이 두 회차에 실려 한 카드가 되면 출처 둘 | `tests/test_card_sources.py::test_identical_item_carried_by_two_episodes_keeps_both_sources` |
| 출처를 단 병합 = 실제 병합(키 범위 배열·보존 축·중첩 관계·동일성 없는 중복) · 어긋나면 출처를 싣지 않는다 | `tests/test_card_sources.py::test_sourced_merge_matches_the_plain_merge`·`::test_sourced_payload_falls_back_when_the_sourced_merge_diverges_from_the_fold` |
| 출처는 카드 대응 저장 형태·비교 밖(입력 해시·번역 원천 지문 불변) | `tests/test_card_sources.py::test_sources_stay_out_of_stored_targets_and_target_equality` |
| 원어 조립이 곁표를 쓰고, 같은 입력이라 스킵되는 뷰도 곁표가 채워진다 | `tests/test_card_sources.py::test_assembling_a_view_writes_its_card_sources_to_the_side_table`·`::test_a_view_skipped_for_an_unchanged_input_still_gets_its_card_sources` |
| 값을 내는 사실만 출처의 필드로 — 도입분이 이기는 이름은 도입 사실만, 최신이 이기는 값은 마지막 사실만, 서술은 남은 문단의 사실 전부, 같은 내용이라 병합이 건너뛴 항목의 사실은 함께 | `tests/test_card_sources.py::test_a_name_won_by_the_intro_credits_only_the_intro_fact`·`::test_a_latest_wins_field_credits_only_the_last_fact_carrying_it`·`::test_a_repeated_item_lists_both_facts_even_for_a_latest_wins_field` |
| 곁표 쓰기 실패는 판을 실패·격리시키지 않고, 같은 입력의 뷰는 계속 건너뛴다(로그만) | `tests/test_card_sources.py::test_a_failing_side_table_write_neither_fails_the_view_nor_reruns_it` |
| 번역 뷰는 만들어질 때와, 그대로라 계획에서 빠질 때 원어 출처를 옮겨 싣는다 | `tests/test_card_sources.py::test_translating_a_view_copies_the_source_card_sources_to_it`·`::test_an_up_to_date_translation_gets_the_source_card_sources_while_planning` |
| 인메모리 슬롯도 활성 판에 묶고, 원어 활성 판 행만 번역으로 옮긴다(원어 행이 낡았으면 번역 행 유지) | `tests/test_view_store.py::test_card_sources_are_pinned_to_the_active_version_and_copied_to_the_translation` |

| 단정 | 라이브(`-m pg`) |
|---|---|
| 곁표 출처가 `contract.v_review_card_target.sources`로 붙는 것은 행이 묶인 판이 활성일 때뿐(판이 바뀌면 NULL) · 번역은 원어 활성 판 행을 번역 활성 판에 묶어 옮기고, 원어 행이 낡았으면 번역 행을 그대로 둔다 · 카드 좌표 하나라도 다르면 NULL · 다시 쓰면 카드 집합으로 맞춰지고 활성 판 없는 뷰엔 쓰지 않는다 | `tests/contract/test_pg_pipeline_stores.py::test_card_sources_reach_the_review_surface_only_for_the_version_they_were_written_for`·`::test_card_sources_copy_to_the_translation_pinned_to_its_own_version`·`::test_card_sources_copy_keeps_the_translation_rows_when_the_source_rows_are_stale`·`::test_card_sources_attach_only_when_every_card_coordinate_matches`·`::test_card_sources_rewrite_replaces_the_card_set_and_drops_vanished_cards` |
| 뷰 저장 슬롯 두 어댑터의 곁표 표면 대조 | `tests/contract/test_store_surface_parity.py`(뷰 슬롯 하한 13) |

### 원천 사실 목록 — 사실만 반영 잡·원천 판·항목 단위 교정·다시 만들어질 뷰·계약 뷰 5종 (`orchestration/{job,dag,lifecycle,runner,increment}.py`·`pipeline/process/node.py`·`pipeline/assembly.py`·`pipeline/extract/delta.py`·`pipeline/plot_source.py`·`pipeline/materialize/{fact_item,field_rule,commands}.py`·`pipeline/store_bridge.py`·`contracts/enums.py`, 0198~0203)

| 케이스 | 단정 | 결정적 |
|---|---|---|
| 1 | 사실만 반영 잡은 채점·가공(임베딩)·물질화(기록 단위)만 돌고 나머지 단계는 건너뜀 표시, 진행 단계는 도는 단계 | `tests/test_fact_apply.py::test_fact_apply_runs_only_score_process_materialize_and_marks_the_rest_done`·`::test_fact_apply_current_stage_tracks_the_running_stage_not_collect` |
| 2 | 접기 키 있는 delta_correct만 소화(회차 끌어들이기·매핑 선소화 없음, 고르지 않은 명령은 그대로) | `tests/test_fact_apply.py::test_fact_apply_digests_only_fold_key_delta_correct_and_leaves_the_rest`·`::test_fact_apply_never_runs_the_mapping_pre_digest`·`::test_digest_select_leaves_unselected_commands_untouched` |
| 3 | 성공해도 진행 회차·다음 시작·요청 최소/최대 불변 | `tests/test_fact_apply.py::test_fact_apply_success_keeps_progress_and_next_increment_start` |
| 4 | 구간·명령 범위·이력 없음·철회·임베딩 미루기 프로필 거절 | `tests/test_fact_apply.py::test_fact_apply_rejects_range_and_command_scope`·`::test_fact_apply_rejects_an_anime_without_succeeded_history`·`::test_fact_apply_rejects_a_withdrawn_anime`·`::test_fact_apply_rejects_a_profile_that_defers_embedding_after_loading_it`·`::test_fact_apply_is_rejected_while_another_job_of_the_anime_is_running` |
| 5 | 검수 전용 프로필로 돈다 | `tests/test_fact_apply.py::test_fact_apply_runs_on_a_review_only_profile_with_that_profile` |
| 6 | 회차 요약 사실이 바뀐 잡만 요약 단위, 아니면 임베딩만(곡 링크 단위 없음) | `tests/test_fact_apply_assembly.py::test_fact_apply_runs_the_summary_only_when_an_episode_summary_chain_changed`·`::test_fact_apply_without_a_correction_plans_only_the_embedding` · `tests/pipeline/process/test_node.py::test_node_fact_apply_plans_embedding_and_summary_only_when_episode_summary_changed`·`::test_node_fact_apply_without_summary_keeps_the_summary_input_hash` |
| 7 | 임베딩 하나라도 빠지면 차단 — 잡 실패, 명령 대기 유지 | `tests/test_fact_apply.py::test_fact_apply_blocked_stage_fails_the_job_and_leaves_commands_pending` · `tests/pipeline/process/test_node.py::test_node_fact_apply_verdict_blocks_when_any_embedding_is_missing`·`::test_node_fact_apply_verdict_passes_when_every_target_is_embedded` |
| 8 | 부분 소화 실패 — 나머지는 반영하고 실패 건수로 잡 실패(예외도 실패) | `tests/test_fact_apply.py::test_fact_apply_partial_digest_failure_applies_the_rest_then_fails_with_the_count`·`::test_fact_apply_digester_exception_counts_as_a_digest_failure` |
| 9 | 중단·미등록·취소 표시 거절은 실패 건수 밖 | `tests/test_fact_apply.py::test_digest_failure_count_excludes_aborts_unregistered_and_cancel_refusals`·`::test_digest_failure_count_excludes_commands_left_by_a_live_abort`·`::test_fact_apply_with_zero_pending_commands_still_runs_its_stages` |
| 10 | 기록 교체 실패는 잡 실패·기록과 명령 유지, 실행 중이 아닌 잡의 교체는 거절 | `tests/test_fact_apply_assembly.py::test_a_failing_record_replacement_fails_the_job_and_leaves_the_record_and_commands`·`::test_a_record_replacement_by_a_job_no_longer_running_is_refused` |
| 11·12 | 임베딩 차단 뒤 재실행은 교정 원인을 남기고, 그 뒤 증분 잡은 교정 뷰를 다시 만든다 | `tests/test_fact_apply_assembly.py::test_fact_apply_failing_on_embedding_then_retried_records_the_correction_cause`·`::test_an_incremental_job_after_a_failed_fact_apply_rebuilds_the_corrected_view` |
| 13 | 활성 판이 교정판이 아닌 체인의 무변화 재소화는 원인 없음 | `tests/test_delta_correct_scoped.py::test_a_no_op_redigest_on_a_chain_whose_active_version_is_not_corrected_leaves_no_cause` |
| 14·38 | 다른 교정의 연속 실행은 기록을 다시 쓰고, 변화 없는 재실행은 같은 행·원인 이어받기 | `tests/test_fact_apply_assembly.py::test_a_second_fact_apply_rewrites_the_record_for_its_own_correction`·`::test_rerunning_fact_apply_without_changes_keeps_the_same_rows_and_carries_the_cause` |
| 15 | 위키 개정 번호·자막 줄거리 판과 사실별 인용 지문 기록 | `tests/test_delta_source_ref.py::test_resolver_read_returns_the_wiki_revision_and_the_same_lines`·`::test_resolver_read_returns_the_synopsis_version_for_a_subtitle_episode`·`::test_extraction_records_the_wiki_revision_and_each_fact_digest`·`::test_extraction_records_the_synopsis_version_for_a_subtitle_episode`·`::test_source_ref_rejects_a_mismatched_pair` |
| 16 | 교정·삭제·보강 승격·수집 곡 재기록은 원천 판·기존 지문을 이어받고 보강 새 사실은 지문 없음 | `tests/test_delta_source_ref.py::test_correction_and_removal_carry_the_source_ref_and_fact_digests`·`::test_enrich_promotion_carries_the_ref_and_the_new_fact_has_no_digest`·`::test_collected_song_rewrite_carries_the_ref_and_keeps_llm_song_digests` |
| 17 | 두 값은 묶음 해시·delta id·동등·뷰 입력 기록 밖 | `tests/test_delta_source_ref.py::test_source_ref_and_cited_digest_stay_out_of_body_hash_delta_id_and_equality`·`::test_view_input_record_carries_neither_value` |
| 18·19 | 인용 줄을 중복 없이 오름차순으로 이어 지문, 인용 없음·범위 밖·원천 없음은 기록 없이 추출 성공 | `tests/test_delta_source_ref.py::test_cited_digest_joins_distinct_cited_lines_in_order`·`::test_cited_digest_is_none_without_citations_or_out_of_range`·`::test_resolver_read_has_no_ref_without_a_wiki_chunk`·`::test_extraction_without_a_known_source_records_nothing_and_still_succeeds` |
| 20~29 | 회차 사실·항목 삭제, 밀린 번호, 부모·자식 한 저장(두 순서), 재전달 무변화 성공, 낡은 지문, 하한·하한 밖, 모호, 경계 밖 회차 | `tests/test_delta_correct_scoped.py::test_episode_fact_removal_touches_only_that_chain_and_keeps_merge_group_members`·`::test_item_removal_drops_only_that_element_and_the_earlier_relation_stays_on_the_card`·`::test_item_removals_follow_shifted_indexes_by_digest`·`::test_parent_and_child_corrections_saved_together_both_apply`·`::test_child_removal_and_parent_title_correction_both_apply_in_either_order`·`::test_a_redelivered_scoped_command_is_a_no_op_success`·`::test_a_digest_whose_own_fields_were_changed_by_another_command_is_stale`·`::test_a_digest_never_seen_in_history_is_stale`·`::test_removing_the_last_primary_item_is_rejected`·`::test_removing_the_last_relation_is_allowed`·`::test_scoped_commands_on_a_duplicated_key_are_ambiguous`·`::test_whole_subject_removal_still_drops_every_duplicate`·`::test_an_episode_beyond_the_boundary_is_rejected` · `tests/test_fact_item.py` 전부 |
| 25(명령 번호) | 재소화는 대상 체인에 그 명령 번호의 판이 있으면 찾기 전에 무변화 성공(같은 값 사본 삭제·고치기, 부모·자식 한 저장 재실행, 같은 정체 원소 곁 삭제), 대상 전체 삭제는 쌓인 체인을 건너뛰고 남은 체인만 쌓되 둘 다 장부에 남긴다, 번호 없는 옛 판은 값으로 판정, 번호는 원천 사실 명령의 판에만(뒤 추출은 이어받지 않는다), PG 왕복·0199 재적용 | `tests/test_delta_correct_scoped.py::test_the_version_a_source_command_stacks_carries_its_command_id`·`::test_a_later_extraction_does_not_inherit_the_command_id`·`::test_a_redelivered_removal_of_one_of_two_identical_items_keeps_the_twin`·`::test_a_redelivered_correction_of_one_of_two_identical_items_leaves_the_twin`·`::test_a_redelivered_removal_beside_another_item_of_the_same_identity_succeeds`·`::test_rerunning_a_parent_and_child_correction_saved_together_fails_nothing`·`::test_rerunning_a_battle_removal_with_a_related_correction_fails_nothing`·`::test_a_subject_removal_cut_after_some_chains_stacks_only_the_rest_and_records_both`·`::test_a_redelivery_over_a_version_stacked_before_command_ids_falls_back_to_the_values` · `tests/contract/test_pg_pipeline_stores.py::test_delta_source_command_id_round_trips_and_defaults_to_none`·`::test_reapplying_the_source_ref_migration_keeps_the_rows` |
| 30 | 적재 형태 검사 — 파이썬 거울과 같은 표, 거절 문구 고정 머리말 | `tests/contract/test_delta_correct_shape.py::test_python_mirror_accepts`·`::test_python_mirror_rejects_with_the_fixed_prefix` |
| 31~33 | 소화 검사 — 참조 칸·형식·닫힌 값 거절, 옛 값 항목의 다른 필드는 허용, 배열 통째 교정 허용 | `tests/test_field_rule.py::test_check_correction_rejects_refs_wrong_types_and_closed_values`·`::test_check_correction_accepts_editable_values_whole_arrays_and_unknown_fields`·`::test_check_correction_only_looks_at_the_submitted_fields` |
| 34 | 소화 실패 종류·시각 기록과 성공 뒤 해제, 거짓 반환도 기록, 증분 잡은 옛 형태 명령에 멈추지 않는다 | `tests/test_delta_correct_scoped.py::test_a_rejected_digest_records_its_kind_and_a_later_success_clears_it`·`::test_a_digester_returning_false_is_recorded_as_such`·`::test_an_old_shape_pending_command_does_not_stop_an_incremental_job` · `tests/contract/test_command_digest_order.py::test_memory_activity_rows_carry_the_digest_failure` |
| 35 | 같은 사실 안에서 고치기 먼저·얕은 경로 먼저, 적재 시각 순 | `tests/test_delta_correct_scoped.py::test_corrections_are_digested_before_removals_of_the_same_fact_regardless_of_load_order` · `tests/contract/test_command_digest_order.py::test_memory_contract_store_stamps_the_load_time_and_the_order_puts_the_fix_first` |
| 36 | 전투 첫 사실 삭제는 뒤 교전 번호를 다시 매긴다 | `tests/test_delta_correct_scoped.py::test_removing_a_new_battle_fact_renumbers_later_engagements` |
| 37·39 | 바뀐 원어 뷰와 같은 자리 번역 뷰만 기록, LLM·뷰 쓰기 없음 | `tests/test_fact_apply_assembly.py::test_fact_apply_records_the_changed_source_view_and_its_translation_only` |
| 40·41 | 새 회차 잡이 구간 밖 기록 뷰를 다시 만들고 행을 지운다, 예상 지문과 같으면 승인 유지 | `tests/test_fact_apply_assembly.py::test_a_new_episode_job_rebuilds_recorded_views_outside_its_range_and_clears_the_rows`·`::test_approved_views_rebuilt_from_a_recorded_correction_keep_their_approval` |
| 42 | 압축 단서판 승인 유지 — 기계 원인은 가이드 뷰가 쓰는 요약(시즌·블록 요약)만, recap만 바뀐 증분은 승인 유지 | `tests/test_fact_apply_assembly.py::test_approved_compacted_clue_views_keep_approval_after_a_recorded_correction`·`::test_only_summaries_consumed_by_guide_views_record_the_machine_cause`·`::test_a_plain_incremental_job_whose_only_summary_change_is_a_recap_keeps_approval` |
| 43·44 | 지문이 어긋나거나 같은 잡에 새 회차 추출이면 승인 해제, 옛 정의 지문 뷰는 내용이 바뀔 때까지 기록 없음 | `tests/test_fact_apply_assembly.py::test_approval_is_released_when_the_input_drifted_since_the_record`·`::test_approval_is_released_when_the_rebuild_job_also_extracts_a_new_episode`·`::test_a_view_stamped_with_the_legacy_definition_is_not_recorded_until_its_content_changes` |
| 43 | 기록 행이 교정을 이어받지 못하면(원인 없음·지문 어긋남·읽기 실패) 잡 원인이 무관한 사람 명령뿐이어도 그 뷰의 승계가 닫히고 번역도 따라 닫힌다, 이어받는 기록은 무관한 사람 명령과 함께여도 승계 | `tests/test_fact_apply_assembly.py::test_a_record_that_cannot_carry_the_correction_releases_approval_despite_human_only_job_causes`·`::test_a_failing_record_read_releases_approval`·`::test_a_carried_record_keeps_approval_alongside_an_unrelated_human_command` |
| 45·46 | 지우기 지점(비교 같음·제자리 갱신·구간 잡의 exists) / 지우지 않음(이 뷰만 고치기·원어 행이 남은 번역 행) | `tests/test_fact_apply_assembly.py::test_rows_for_views_whose_inputs_are_unchanged_are_cleared_by_the_comparison`·`::test_an_in_place_refresh_clears_the_source_row_and_the_translation_row`·`::test_a_requested_range_job_clears_rows_of_views_that_already_exist_with_this_input`·`::test_a_view_patch_does_not_clear_the_row`·`::test_a_translation_row_survives_while_its_source_row_is_still_pending` |
| 48 | 항목 지문 — 배열 안 객체 전부·자기 필드 | `tests/test_fact_item.py::test_item_digests_cover_every_item_with_full_and_own`·`::test_jsonb_text_mirrors_the_postgres_output`·`::test_own_digest_ignores_object_arrays_but_not_string_lists` |
| 51 | 검수 큐 두 열(인메모리 기판이 물질화 기록 행을 읽는다) | `tests/contract/test_review_queue_rebuild_pending.py` 전부 · `tests/contract/test_contract_views.py`(필드 집합) |
| 52 | 계약 뷰 33개 전부 부여 | `tests/contract/test_contract_grants.py::test_the_replay_sees_the_expected_contract_view_surface` |
| 53 | 생성 적재문 = 마지막 생성 구간, 닫힌 값 = 추출 어휘, 시즌 요약 행 없음, 편집 칸 이름표 | `tests/test_field_rule.py::test_latest_generated_seed_block_equals_the_rendered_rules`·`::test_closed_values_equal_the_extraction_vocabulary_with_korean_labels`·`::test_season_summary_has_no_rows_and_every_fact_block_has_some`·`::test_every_editable_field_has_a_korean_label` |

| 케이스 | 단정 | 라이브(`-m pg`) |
|---|---|---|
| 3·55 | 잡 유형 CHECK에 fact_apply, 진행 요약 불변, 0198 재적용 무변화 | `tests/contract/test_anime_job_progress_surface.py::test_sql_fact_apply_job_leaves_progress_and_request_bounds_unchanged`·`::test_sql_job_type_check_accepts_fact_apply_and_rejects_unknown_types`·`::test_sql_job_type_migration_reapplies_without_change` |
| 10·46 | 기록 교체는 실행 중 잡만·작품 통째, 번역 행은 원어 행을 기다린다, 번역 행에 원인·지문 금지 | `tests/contract/test_pg_pipeline_stores.py::test_rebuild_pending_replace_round_trips_and_replaces_the_whole_anime`·`::test_rebuild_pending_replace_by_a_job_not_running_is_refused_and_keeps_the_rows`·`::test_rebuild_pending_translation_row_waits_for_its_source_row`·`::test_rebuild_pending_checks_reject_a_cause_or_hash_on_a_translation_row` |
| 15 | 원천 판·인용 지문 왕복과 짝 CHECK | `tests/contract/test_pg_pipeline_stores.py::test_delta_source_ref_and_cited_digest_round_trip`·`::test_delta_source_ref_check_rejects_a_mixed_pair` |
| 18 | 인용 지문 짝(빈 줄·한국어·따옴표·[3,3,1]·빈 위키 / 버린 문장 순번 빈칸) — 파이썬 = SQL | `tests/contract/test_pg_fact_list_views.py::test_wiki_cited_digest_and_lines_equal_python`·`::test_subtitle_lines_renumber_accepted_sentences_like_python` |
| 30 | 적재 함수가 파이썬 거울과 같은 표로 수용·거절, NULL 교정 거절 유지 | `tests/contract/test_delta_correct_shape.py::test_sql_function_accepts_the_same_table`·`::test_sql_function_rejects_the_same_table_with_the_fixed_prefix`·`::test_sql_function_keeps_the_null_correction_rejection` |
| 34·35 | PG와 메모리가 같은 순서로 소화, 실패 기록·해제가 활동 뷰에 보이고 앞 열 순서 유지 | `tests/contract/test_command_digest_order.py::test_pg_and_memory_digest_in_the_same_order`·`::test_pg_records_and_clears_the_digest_failure_and_the_activity_view_shows_it`·`::test_pg_activity_view_keeps_every_earlier_column_in_order` |
| 47 | 활성 판만·되돌린 포인터·중복 키 순번·뒤 형제 교정 뒤 출처·위험 4상태·delta id = `delta_id_for`·수집 곡만 읽기 전용·대표 키와 이름표 | `tests/contract/test_pg_fact_list_views.py::test_fact_view_lists_only_the_active_version_and_follows_a_rolled_back_pointer`·`::test_fact_view_numbers_duplicate_keys_within_a_version`·`::test_fact_view_origin_survives_a_later_sibling_correction`·`::test_fact_view_risk_state_has_four_states_and_the_python_delta_id`·`::test_fact_view_marks_only_collected_songs_read_only`·`::test_fact_view_resolves_the_merged_entity_and_its_glossary_label` |
| 48 | 항목 지문 짝 — 파이썬 = `item_digests` 열 | `tests/contract/test_pg_fact_list_views.py::test_python_item_digest_equals_the_sql_jsonb_text_digest`·`::test_item_digests_column_equals_the_python_item_digests` |
| 49 | 사용처 card·compacted·season_title·unknown, 비활성 판 곁표 무시, 좌표가 어긋난 곁표는 compacted | `tests/contract/test_pg_fact_list_views.py::test_view_use_reports_each_use_kind_and_ignores_inactive_side_rows`·`::test_view_use_counts_a_dropped_card_coordinate_as_compacted` |
| 50 | 근거 상태 전부·예고문 회차·정리 뒤 재판정·위키로 뒤집힘·교정 뒤 옛 사실·보강 후보 둘(최근 것)·수집 곡·사실당 1행 | `tests/contract/test_pg_fact_list_views.py::test_wiki_recorded_evidence_states`·`::test_subtitle_recorded_evidence_states`·`::test_unrecorded_evidence_states_use_the_current_decision`·`::test_evidence_after_a_correction_marks_only_the_corrected_fact`·`::test_evidence_of_an_enriched_fact_uses_the_latest_promoted_candidate`·`::test_evidence_has_one_row_per_fact_and_marks_collected_songs` |
| 51 | 검수 큐 두 열 참·시각/거짓, 다시 만들어질 뷰 표면의 상태·사람 수정(사라진 뷰는 NULL), PG 사상 | `tests/contract/test_pg_fact_list_views.py::test_rebuild_pending_surfaces_flag_the_recorded_views` |
| 52 | 새 뷰 5종은 어드민 계정만 읽고 챗봇 계정은 근거 뷰 셋만 | `tests/contract/test_pg_fact_list_views.py::test_new_views_are_readable_by_the_admin_account_only` |
| 53 | 필드 규칙 뷰 행 = 생성기 | `tests/contract/test_pg_fact_list_views.py::test_field_rule_view_rows_equal_the_generated_rules` |
| 54 | 94화 × 10블록·체인 3판·누적 카드 출처에서 조회 모양 6종 각 2초 안 | `tests/contract/test_pg_fact_list_views_scale.py::test_scale_fixture_has_the_intended_size`·`::test_scale_read_shapes_finish_within_two_seconds` |
| 55 | 0203 재적용 무변화(뷰 정의·권한·색인) | `tests/contract/test_pg_fact_list_views.py::test_reapplying_the_fact_list_migration_changes_nothing` |

## 사람 수정본 보존 — 교정본 위 재조립은 판만 쌓고, 직접 교정 원인은 그 판에만 (FDH-94 케이스 36~39)

운영 실측: 대표 판이 전부 사람 수정본인 경계들에서 한 인물의 초상이 바뀌자, 그 잡이 원어 뷰를 다시 만들어
기계 판이 대표 자리를 차지했고(교정 소실), 같은 잡에서 다른 뷰에 건 직접 교정이 잡 원인 하나로 남아 그
기계 판들이 「전부 사람 해소분」으로 승인을 이어받았다. 다음 명령 잡에서는 판 선택으로 되돌려 둔 번역
교정본이 원어 기계 스냅샷으로 다시 옮겨져 원천 상태 갈래로 대표·승인 상태가 됐다.

고친 것: 대표 판이 사람 수정본이면 명령 없는 재조립의 다른 산출은 비활성 새 판으로만 쌓이고(승인 대기
또는 draft, 같은 산출은 한 번만), 교정본에는 재조립 판별이 읽는 제조 축만 맞춰 다음 잡이 같은 입력을 다시
조립하지 않는다. 뷰 직접 교정의 원인은 그 뷰에만 붙고, 원인이 하나도 없는 재물질화와 사람 수정본을 대신하는
기계 산출은 승계를 닫는다(원천 상태 갈래 포함). 명시 재생성·재번역은 종전대로 교정을 대체한다.

| 케이스 | 단정 | 결정적 | 라이브(`-m pg`) |
|---|---|---|---|
| 36 | 교정본 위 다른 산출은 판으로만 쌓이고 대표·게시 상태 불변, 승인 대기/draft 착지, 같은 산출 재적재 0, 교정본 제조 축만 갱신(격리 산출은 갱신 안 함), 동반 재생성·강제 새 판도 쌓기, 재교정은 대표가 된다 | `tests/test_view_store.py::test_write_view_over_an_admin_edit_stacks_a_new_version_and_keeps_the_edit_active`·`::test_write_view_stacked_over_an_admin_edit_lands_validated_when_clean`·`::test_write_view_with_an_already_stacked_output_does_not_stack_again`·`::test_write_view_stacked_over_an_admin_edit_refreshes_only_the_rebuild_axes_of_the_edit`·`::test_write_view_stacked_isolated_output_leaves_the_edit_stale_for_a_retry`·`::test_write_view_cache_sharer_regen_over_an_admin_edit_still_stacks`·`::test_write_view_forced_over_an_admin_edit_with_a_new_output_stacks`·`::test_write_view_second_patch_over_a_stacked_view_becomes_the_active_version`·`::test_write_view_released_edit_meets_a_new_quarantine_as_a_stacked_draft` · `tests/test_view_command_digesters.py::test_a_rematerialization_with_a_new_output_stacks_a_version_and_keeps_the_patch` | `tests/contract/test_pg_pipeline_stores.py::test_materialized_view_admin_edit_stacks_a_new_version_and_keeps_the_pointer`·`::test_materialized_view_stacked_output_lands_validated_and_is_not_stacked_twice`·`::test_materialized_view_stacked_isolated_output_leaves_the_edit_stale`·`::test_materialized_view_stacked_version_records_its_own_transition_row`·`::test_materialized_view_released_edit_meets_a_new_quarantine_as_a_stacked_draft` · `tests/contract/test_pg_view_command_digesters.py::test_a_fresh_materialization_stacks_under_the_admin_edit_over_postgres` · `tests/contract/test_pg_contract_store.py::test_a_machine_rewrite_over_a_published_edit_stacks_without_touching_the_published_row` |
| 36(운영 실측) | 다른 뷰 교정이 낀 잡의 원인 없는 입력 변화 — 교정본 전부 대표 유지·승계 미적용, 되돌린 번역 교정본은 재번역이 판으로만 쌓이고 승인 행 불변, 다음 잡은 판·번역·심판 콜 0 | `tests/test_edit_preservation_assembly.py::test_input_change_over_admin_edits_stacks_versions_and_keeps_every_edit_active`·`::test_a_restored_translation_edit_is_not_replaced_by_a_retranslation_of_the_source`·`::test_a_stacked_edit_is_not_rebuilt_again_by_the_next_job`·`::test_a_stacked_translation_edit_is_a_no_op_in_the_next_command_job` | — |
| 37 | 명시 재생성(두 언어)·재번역은 교정을 대체(새 판이 대표, 표시 꺼짐) | `tests/test_view_store.py::test_write_view_explicit_regen_over_an_admin_edit_replaces_the_edit` · `tests/test_edit_preservation_assembly.py::test_an_explicit_retranslate_replaces_a_translation_edit_with_a_new_active_version`·`::test_an_explicit_block_regen_replaces_both_language_edits` · `tests/test_view_command_digesters.py::test_an_explicit_regen_replaces_the_patch_even_with_the_same_output` | `tests/contract/test_pg_pipeline_stores.py::test_materialized_view_explicit_regen_replaces_an_admin_edit_with_a_new_output` |
| 38 | 교정 원인은 그 뷰에만(잡 원인에 안 남음, 근원 사실 교정은 잡 원인 유지) · 같은 잡의 원인 없는 변화는 승인 대기 · 원인 0건·사람 수정본 대체·번역 원천 갈래 폐쇄는 판정기에서도 닫힌다 | `tests/test_succession_wiring.py::test_a_view_patch_cause_is_attached_to_that_view_only`·`::test_a_root_fact_correction_stays_a_job_cause`·`::test_a_machine_retranslation_over_a_translation_edit_stacks_without_touching_its_approval` · `tests/test_edit_preservation_assembly.py::test_a_view_patch_in_the_same_job_does_not_carry_approval_to_an_unattributed_change` · `tests/contract/test_succession.py::test_judge_succession_with_no_cause_at_all_requires_reapproval`·`::test_judge_succession_machine_output_over_an_admin_edit_never_succeeds`·`::test_judge_succession_source_branch_is_closed_for_a_translation_over_an_admin_edit`·`::test_reapproval_landing_never_returns_an_approved_status` | `tests/contract/test_pg_contract_store.py::test_a_retranslation_over_a_translation_edit_closes_the_source_branch_on_postgres` |
| 39 | 원어 대표 판만 사람 수정본(승인)일 때 명령 없는 재번역의 다른 산출은 대표가 되되 승인 대기 — 원천 상태 갈래만 닫히고 사람 해소 원인뿐인 판정은 종전대로 | `tests/contract/test_succession.py::test_judge_succession_source_branch_is_closed_when_the_source_is_an_admin_edit`·`::test_judge_succession_source_edit_closes_only_the_source_branch` · `tests/test_succession_wiring.py::test_a_machine_retranslation_over_an_edited_source_awaits_reapproval` · `tests/test_edit_preservation_assembly.py::test_a_retranslation_under_an_edited_source_becomes_active_but_awaits_reapproval` | `tests/contract/test_pg_contract_store.py::test_a_retranslation_under_an_edited_source_awaits_reapproval_on_postgres` |

## 공개 회차 교정 파이프라인 — 묶음 키·계약 함수·다시 만들 뷰 기록·잡 소비·승계·계약 뷰 (FDH-364 케이스 1~56)

(`pipeline/process/{name_policy,node,store_pg}.py`·`pipeline/store_bridge.py`·`pipeline/assembly.py`·`pipeline/materialize/{node,translate_node,store_pg,project}.py`·`contracts/succession.py`, 0208~0211)

| 케이스 | 단정 | 결정적 | 라이브(`-m pg`) |
|---|---|---|---|
| 1 | 레지스트리 병합 무리 — 두 줄 묶음 키 = 대표 id | `tests/pipeline/process/test_name_policy_group_key.py::test_registry_rows_of_a_merged_person_share_the_representative_key` | — |
| 2 | 로스터 표시명·별칭 줄은 대조된 인물의 묶음, 별칭 역할은 출처가 자막이어도 `alias` | `tests/pipeline/process/test_name_policy_group_key.py::test_roster_display_and_alias_rows_follow_the_glossary_matched_entity` | — |
| 3 | 철자 변형으로만 대응한 로스터 줄도 같은 묶음(회차 없는 인물 포함) | `tests/pipeline/process/test_name_policy_group_key.py::test_roster_display_matched_only_by_a_spelling_variant_joins_the_registry_group`·`::test_a_spelling_variant_groups_with_an_entity_that_has_no_reveal_episode` | — |
| 4 | 이어진 엔티티 없는 줄은 자기 이름 키 | `tests/pipeline/process/test_name_policy_group_key.py::test_rows_without_a_linked_entity_keep_their_own_name_key` | — |
| 5 | 회차 없는 엔티티도 묶음 재료(공개 회차는 끝까지 가림 그대로) | `tests/pipeline/process/test_name_policy_group_key.py::test_an_entity_without_a_reveal_episode_still_groups_its_roster_row`·`::test_a_reveal_none_entity_matched_by_the_glossary_groups_the_roster_row` | — |
| 6 | 용어 표면만 같은 로스터 줄은 자기 이름 키 | `tests/pipeline/process/test_name_policy_group_key.py::test_a_roster_row_matching_only_a_term_surface_keeps_its_own_key` | — |
| 7 | 묶음 키·역할은 정책 변경 판정 밖·완결도 안 — 배포 뒤 첫 잡이 채우고 다음 잡은 건너뜀 | `tests/pipeline/process/test_name_policy_group_key.py::test_group_key_and_role_are_outside_the_policy_change_judgment`·`::test_first_job_after_deploy_fills_the_keys_and_the_second_job_skips` | `tests/contract/test_pg_pipeline_stores.py::test_process_name_policy_group_key_and_role_roundtrip` |
| 8 | 고정 줄은 공개 회차·근거 유지, 묶음 키·역할은 이번 계산 값 | `tests/pipeline/process/test_name_policy_group_key.py::test_a_pinned_row_keeps_its_reveal_and_takes_this_runs_group_key` | — |
| 9 | 일괄 저장 — 두 줄 고정·기록 2·토큰/가림 기록 겹치는 판만 앞당김 행·결과 뷰는 일치 행 | — | `tests/contract/test_pg_name_reveal.py::test_save_moves_both_spellings_and_records_unmask_rows_only_where_a_mask_lifts` |
| 10 | 표기별 저장 — 줄마다 그 값·그 행 | — | `tests/contract/test_pg_name_reveal.py::test_save_gives_each_spelling_its_own_value_and_its_own_rows` |
| 11 | 같은 값 고정 — 근거 manual·before = after·기록표 행 없음 | — | `tests/contract/test_pg_name_reveal.py::test_saving_the_current_value_pins_it_without_rebuild_rows` |
| 12 | 끝까지 가림 — 마지막 경계까지 구간 판 전부 행 | — | `tests/contract/test_pg_name_reveal.py::test_masking_to_the_end_records_every_view_from_the_old_reveal_to_the_last_boundary` |
| 13 | 처음부터 공개 — 토큰·가림 기록 겹치는 판만 | — | `tests/contract/test_pg_name_reveal.py::test_revealing_from_the_start_records_only_views_with_a_mask_to_lift` |
| 14 | 사람 충돌 — 거절·쓰기 0 → 최신 값으로 성립 | — | `tests/contract/test_pg_name_reveal.py::test_a_save_on_stale_values_is_a_conflict_until_reopened_on_the_latest` |
| 15 | 잡이 값·근거를 바꿈 — 충돌 | — | `tests/contract/test_pg_name_reveal.py::test_a_job_write_after_the_open_is_a_conflict` |
| 16 | 줄 들어옴·옮겨 감·지워짐·대상에서 빠짐 — 충돌 | — | `tests/contract/test_pg_name_reveal.py::test_a_changed_row_set_of_the_group_is_a_conflict` |
| 17 | 단서·설정 키·가리지 않는 줄은 수정 불가, 없는 키·다른 묶음 키는 충돌 | — | `tests/contract/test_pg_name_reveal.py::test_a_row_of_the_group_that_is_not_a_name_target_is_not_editable`·`::test_a_key_outside_the_group_is_a_conflict_not_an_edit_refusal` |
| 18 | 입력 오류 — 사유·행위자 빈칸·0화·범위 밖·같은 키 두 번·바꿀 줄 없음 등, 쓰기 0 | — | `tests/contract/test_pg_name_reveal.py::test_malformed_requests_are_invalid_and_write_nothing` |
| 19 | 되돌리기 — 근거만 비움·값 유지·기록·기록표 불변, 다음 잡 자동값은 정책 변경 경로 | `tests/pipeline/process/test_name_policy_pin_guard.py::test_a_reverted_row_takes_the_next_jobs_automatic_value_through_the_policy_change_path` | `tests/contract/test_pg_name_reveal.py::test_revert_clears_only_the_basis_and_keeps_the_value_and_the_rebuild_rows` |
| 20 | 고정 아닌 줄 되돌리기 거절 | — | `tests/contract/test_pg_name_reveal.py::test_reverting_a_row_that_is_not_pinned_is_refused` |
| 21 | 미리보기 무쓰기·읽기 전용 트랜잭션·저장 결과와 같음 | — | `tests/contract/test_pg_name_reveal.py::test_preview_writes_nothing_and_matches_the_save_of_the_same_input` |
| 22 | 함수 권한 — 어드민 계정 실행·챗봇·PUBLIC 거부 | — | `tests/contract/test_pg_name_reveal.py::test_admin_roles_can_call_the_three_functions`·`::test_the_chatbot_role_cannot_call_the_functions`·`::test_public_and_the_chatbot_have_no_execute_on_the_reveal_functions` |
| 23 | 저장 커밋 직후 챗봇 정책 읽기가 새 값 | — | `tests/contract/test_pg_name_reveal.py::test_the_chatbot_policy_read_sees_a_saved_reveal_right_after_commit` |
| 24 | 늦춤 넓게 — 구간 활성 판 전부 두 언어, 글자 일치·변형 판 비일치 | — | `tests/contract/test_pg_name_reveal.py::test_a_later_reveal_records_every_active_view_of_the_range_and_matches_by_text` |
| 25 | 앞당김 좁게 — 토큰·가림 기록 겹침만(짧은 이름 대체 포함) | — | `tests/contract/test_pg_name_reveal.py::test_an_earlier_reveal_records_only_views_with_a_mask_and_matches_by_the_mask_record` |
| 26 | 재저장 기준값 유지, 기준값으로 돌아온 뷰는 비일치 행으로 남음 | — | `tests/contract/test_pg_name_reveal.py::test_a_resave_keeps_the_first_baseline_and_keeps_views_back_at_it_as_non_matching` |
| 27 | 부분 처리 뒤 재저장(기준값 같은 뷰는 비일치로 남음) | — | `tests/contract/test_pg_name_reveal.py::test_a_resave_after_a_partial_rebuild_uses_the_rebuilt_views_new_baseline` |
| 28 | 기준값 복귀 — 행을 지우지 않고 전부 비일치로 남김(지우는 것은 지문을 비교한 잡뿐) | — | `tests/contract/test_pg_name_reveal.py::test_returning_to_the_baseline_keeps_every_row_as_non_matching` |
| 29 | 레지스트리 줄의 글로서리 한국어 표기 일치 | — | `tests/contract/test_pg_name_reveal.py::test_a_registry_row_matches_korean_views_by_its_glossary_spelling` |
| 30 | 라틴 낱말 경계 | — | `tests/contract/test_pg_name_reveal.py::test_a_latin_spelling_matches_only_on_a_word_boundary` |
| 31 | 사실만 반영의 기록 교체·지우기가 공개 회차 기록표 불변 | — | `tests/contract/test_pg_pipeline_stores.py::test_rebuild_pending_replace_and_resolve_leave_the_name_reveal_rows_alone` |
| 32 | 원어 소비 — 이름 나오는 판 재생성·행 삭제 / 이름 없는 판은 같음·행만 삭제·콜 0 | `tests/test_name_reveal_consumption.py::test_a_later_reveal_rebuilds_the_views_that_show_the_name_and_clears_their_rows`·`::test_rows_of_a_name_absent_from_the_views_are_cleared_without_a_rebuild` | — |
| 33 | 읽은 뒤 재저장한 행은 남는다 | `tests/test_name_reveal_consumption.py::test_a_row_saved_again_after_the_job_read_it_survives_the_rebuild` | `tests/contract/test_pg_pipeline_stores.py::test_name_reveal_pending_round_trips_and_resolves_only_the_rows_read` |
| 34 | 한국어 전용 표기 늦춤 — 게시본에 있으면 다시 게이트해 실제로 가림·고리 없음 / 없으면 같음·행 삭제 | `tests/test_name_reveal_consumption.py::test_a_later_korean_only_spelling_left_in_the_published_view_is_masked_by_the_rebuild`·`::test_a_later_korean_only_spelling_absent_from_the_published_view_clears_the_row`·`::test_an_unmask_row_does_not_trigger_the_new_mask_check` | — |
| 35 | 한국어 앞당김 — 기존 가림 풀림 검사로 재생성(회귀) | `tests/test_name_reveal_consumption.py::test_an_earlier_korean_only_spelling_rebuilds_through_the_lifted_mask_check` | — |
| 36 | 뷰가 사라진 행 — 후보 구성 때 삭제 | `tests/test_name_reveal_consumption.py::test_rows_whose_view_is_gone_are_cleared_when_candidates_are_built` | — |
| 37 | 저장 뒤 요약 재진입 — 누출 없으면 콜 없이 재사용, 누출이면 재판단 | `tests/test_name_reveal_consumption.py::test_a_saved_reveal_reenters_the_summary_and_reuses_it_when_nothing_leaks`·`::test_a_saved_later_reveal_of_a_name_in_the_summary_regates_it` | — |
| 38 | 앞당김 승계 — 원어·번역 승인 | `tests/test_name_reveal_succession.py::test_reveal_unmask_is_a_human_resolved_cause_and_reveal_mask_is_not`·`::test_an_earlier_reveal_keeps_the_approval_of_the_rebuilt_views_and_their_translations` | — |
| 39 | 늦춤 재승인(번역 자기 늦춤 행도 원어 따라 승인 안 함) | `tests/test_name_reveal_succession.py::test_a_later_reveal_reopens_approval_in_both_languages`·`::test_a_translation_only_later_reveal_needs_reapproval_while_the_source_keeps_approval`·`::test_a_reveal_mask_cause_closes_the_follow_the_source_branch_of_a_translation` | — |
| 40 | 앞당김 + 다른 바뀜 — 승인 풀림 | `tests/test_name_reveal_succession.py::test_an_earlier_reveal_with_another_change_in_between_releases_approval` | — |
| 41 | 앞당김 + 사실 교정(두 순서·원인 없는 기록) — 승인 유지, 번역은 원어 판정을 따름 | `tests/test_name_reveal_succession.py::test_a_fact_record_made_before_the_earlier_reveal_keeps_approval_in_both_languages`·`::test_a_fact_record_made_after_the_earlier_reveal_keeps_approval_of_corrected_and_other_views`·`::test_a_translation_with_unmask_rows_and_a_source_fact_record_follows_the_source_verdict`·`::test_a_translation_mask_row_closes_even_when_the_source_carried`·`::test_a_translation_without_a_source_verdict_is_judged_by_its_own_rows`·`::test_an_unmask_explained_by_the_reveal_alone_carries_despite_a_causeless_fact_record`·`::test_a_failing_baseline_computation_closes_and_the_translation_follows` | — |
| 42 | 늦춤 + 사실 교정 — 승인 풀림 | `tests/test_name_reveal_succession.py::test_a_later_reveal_with_a_fact_record_releases_approval`·`::test_a_mask_row_keeps_the_fact_record_judgment_beside_it` | — |
| 43 | 사람 수정본 대표 — 새 판만 쌓임·대표 유지, 다시 만들어질 뷰에 사람 수정 표시 | `tests/test_name_reveal_succession.py::test_a_human_edited_representative_with_rows_only_stacks_a_new_version` | `tests/contract/test_pg_name_reveal_views.py::test_a_save_shows_its_matching_views_as_pending_with_the_human_edit_flag` |
| 44 | 되돌리기 뒤 자동값 — 기계 원인 재승인 | `tests/test_name_reveal_succession.py::test_the_automatic_value_after_a_revert_rebuilds_with_a_machine_cause_and_needs_reapproval` | — |
| 45 | 고정 풀림 기록(늘어난 표기·pipeline·잡 번호)·경보 유지 | `tests/pipeline/process/test_name_policy_pin_guard.py::test_a_pin_released_by_the_policy_stage_is_recorded_once_with_the_added_surface` | `tests/contract/test_pg_pipeline_stores.py::test_process_name_reveal_change_requires_a_reason_except_for_a_pin_release` |
| 46 | 늦춘 고정은 표면이 늘어도 유지·기록 없음 | `tests/pipeline/process/test_name_policy_pin_guard.py::test_a_later_pin_survives_a_new_surface_without_a_record` | — |
| 47 | 잡·저장 겹침 — 건너뜀·알림 0·비경보 표지·다음 잡 고정 유지 | `tests/pipeline/process/test_name_policy_pin_guard.py::test_a_human_save_between_read_and_write_wins_and_the_next_job_keeps_it`·`::test_the_bridge_does_not_write_or_notify_a_row_that_changed_after_the_read` | `tests/contract/test_pg_pipeline_stores.py::test_process_name_policy_guarded_upsert_skips_a_row_changed_after_the_read` |
| 48 | 겹침 + 고정 풀림 — 건너뜀·기록 없음 | `tests/pipeline/process/test_name_policy_pin_guard.py::test_a_pin_the_merge_would_release_is_left_alone_when_a_human_saved_in_between` | — |
| 49 | 이름 줄 뷰 — 인물·능력·전투만, 열 기대값(첫 등장 = 등재 표면 값) | — | `tests/contract/test_pg_name_reveal_views.py::test_the_name_view_lists_person_ability_and_battle_rows_with_their_columns`·`::test_the_first_appearance_equals_the_glossary_surface_value`·`::test_the_name_view_never_raises_on_sparse_rows` |
| 50 | 가린 곳 수 — 줄 표기 × 토큰 있는 활성 판, 묶음 수는 서로 다른 (판, 표기) 쌍, 철회 표기 제외 | — | `tests/contract/test_pg_name_reveal_views.py::test_the_masked_count_counts_active_versions_with_tokens_per_row_spelling`·`::test_the_group_masked_count_counts_each_view_and_spelling_once_per_group` · `tests/contract/test_pg_name_reveal.py::test_a_withdrawn_glossary_spelling_is_not_a_name_spelling` |
| 51 | 다시 만들어질 뷰 합치기 — origin·검수 큐 두 열·이른 시각, 0203 열 유지 | — | `tests/contract/test_pg_name_reveal_views.py::test_rebuild_pending_merges_fact_and_matching_reveal_rows`·`::test_the_rebuild_pending_view_keeps_the_0203_columns_and_appends_origin` |
| 52 | 변경 기록 뷰 — 세 종류, 지운 줄 기록 유지 | — | `tests/contract/test_pg_name_reveal_views.py::test_the_change_view_lists_every_change_and_keeps_those_of_a_deleted_row` |
| 53 | 뷰 권한 — 어드민 두 계정만(붙듦 뷰 포함), 계약 뷰 수 +3 | `tests/contract/test_contract_grants.py::test_the_replay_sees_the_expected_contract_view_surface` | `tests/contract/test_pg_name_reveal_views.py::test_the_new_views_are_readable_by_the_admin_accounts`·`::test_the_new_views_are_hidden_from_the_chatbot_and_public` |
| 54 | 진격의 거인 규모 — 미리보기 최악·앞당김·저장·이름 줄 뷰·다시 만들어질 뷰 수·검수 큐 각 1초 안 | — | `tests/contract/test_pg_name_reveal_scale.py::test_scale_fixture_has_the_intended_size`·`::test_scale_read_and_write_shapes_finish_within_a_second` |
| 55 | 0211 재적용 무변화(뷰·함수 정의·권한) | — | `tests/contract/test_pg_name_reveal_views.py::test_reapplying_the_reveal_migration_changes_nothing` |
| 56 | 묶음 키 없는 옛 줄 — 한 줄 한 묶음, 잠금·저장 정상 | — | `tests/contract/test_pg_name_reveal.py::test_an_old_row_without_a_group_key_is_its_own_group`·`::test_a_save_locks_every_row_of_the_group_including_non_targets` |
| — | 요약 재생성 원인은 그 요약을 싣는 뷰에만(조립과 같은 선택), 읽기 실패면 작품 뷰 전부 / 번역 새 판 미리 재기도 뷰 원인 | `tests/test_summary_regenerated_scope.py::test_a_season_summary_is_served_by_the_season_views_that_show_it_as_the_latest_version`·`::test_a_block_summary_is_served_by_the_views_whose_card_row_key_it_is`·`::test_the_ledger_puts_the_cause_on_serving_views_only_and_on_every_view_when_it_cannot_read`·`::test_an_earlier_reveal_that_regenerates_the_season_summary_closes_only_the_season_views`·`::test_a_fact_correction_that_regenerates_the_season_summary_closes_only_the_views_that_show_it` · `tests/test_succession_wiring.py::test_an_unchanged_translation_that_serves_a_regenerated_summary_still_awaits_reapproval` · `tests/test_fact_apply_assembly.py::test_only_summaries_consumed_by_guide_views_are_recorded_and_never_as_a_job_cause` | — |
| — | 잡 도중 저장 — 잡 정책 스냅숏·저장의 행 보존·잡 끝 대조로 다음 잡이 가리고 재승인(늦춤 저장 · 기준값 재저장 · 새 경계 뷰 · 뷰를 쓴 뒤 중단된 잡은 러너 잡 마감 훅이 대조) | `tests/test_name_reveal_job_race.py::test_a_later_reveal_saved_during_a_job_is_masked_and_reapproved_by_the_next_job`·`::test_a_resave_back_to_the_baseline_during_a_job_does_not_let_the_revealed_view_stand`·`::test_a_new_boundary_view_built_during_a_save_is_recorded_and_masked_by_the_next_job`·`::test_a_job_that_aborts_after_writing_a_view_still_records_a_save_made_meanwhile` · `tests/test_runner.py::test_the_job_end_hook_runs_for_entered_nodes_on_success_and_on_failure`·`::test_a_failing_job_end_hook_leaves_the_outcome_and_raises_an_alert_marker` · `tests/test_pipeline_assembly.py::test_stale_view_is_not_treated_as_existing_output` | `tests/contract/test_pg_pipeline_stores.py::test_name_reveal_drift_rows_upsert_with_the_latest_change_and_a_fresh_time` |
| — | 결과 줄 방향·구간 — 마지막 경계를 넘는 값 | — | `tests/contract/test_pg_name_reveal.py::test_the_row_result_compares_raw_values_and_clips_the_range_at_the_last_boundary` |
| — | 묶음 색인 = (작품, 묶음 키가 비면 이름 키) | — | `tests/contract/test_pg_name_reveal_views.py::test_the_group_index_covers_the_group_key_expression` |
| — | 사람이 늦춘 능력·전투 이름은 원천 호출 해제 안 함 · 정리 삭제가 고정 줄을 남김 · 카드 원문 폴백은 앞당김 승계 닫음 | `tests/test_unsourced_names_translation.py::test_a_pinned_later_ability_name_stays_masked_even_when_the_source_called_it` · `tests/test_name_display_policy.py::test_rows_a_human_pinned_are_never_cleaned_up` · `tests/test_name_reveal_succession.py::test_an_unmask_whose_card_fell_back_to_raw_items_does_not_carry_approval` | — |
| — | 사람 수정본 대표 위 저장 — 잡은 새 판을 이력에만 쌓고(대표 판·이름 그대로) 글자 일치 행을 그 대표 판 번호로 붙든다(늦춤·앞당김·번역 뷰 모두), 대표가 기계 판인 뷰·글자 일치가 아닌 행은 지운다 · 붙든 행은 다음 잡 후보가 아니다(판·뷰층 콜 그대로) · 같은 방향 재저장은 붙듦을 풀고 잡은 같은 산출(새 판 없음)로 다시 붙든다 · 기준값 재저장은 지운다 · 잡 끝 대조 기록이 붙듦을 푼다 · 붙든 판이 대표에서 밀리면 다음 잡 계획이 지운다(최선 노력 — 실패해도 잡은 잇는다) · 읽은 뒤 다시 저장된 행은 붙들지도 지우지도 않는다 | `tests/test_name_reveal_hold.py::test_a_later_reveal_over_a_human_edit_stacks_a_version_and_holds_the_row`·`::test_a_held_row_is_not_a_candidate_of_the_next_job`·`::test_a_resave_reopens_the_held_row_and_the_job_holds_it_again_without_a_new_version`·`::test_a_resave_back_to_the_baseline_clears_the_held_row`·`::test_an_earlier_reveal_over_a_human_edit_holds_the_row_too`·`::test_a_translated_human_edit_holds_its_row`·`::test_a_drift_record_reopens_a_held_row`·`::test_a_held_row_is_pruned_once_its_version_is_no_longer_the_representative`·`::test_a_failing_prune_does_not_stop_the_job` | `tests/contract/test_pg_pipeline_stores.py::test_name_reveal_resolve_holds_matching_rows_of_a_human_edited_representative`·`::test_name_reveal_drift_reopens_a_held_row`·`::test_prune_stale_name_reveal_holds_drops_only_holds_whose_version_left_the_representative` |
| — | 붙든 행은 다시 만들어질 뷰·검수 큐 두 열·이름 줄 반영 대기 열에서 빠지고 붙듦 뷰에 뷰 × 붙든 판 1행(이름 키·변경 번호·지금 대표 판 번호·사람 수정본 여부)으로 실린다 · 대표 판이 옮겨 가면 붙듦 뷰의 두 판 번호가 갈린다 · 저장이 같은 (뷰, 이름)의 붙듦을 푼다 · 붙든 판 번호·시각은 함께 있거나 함께 없다 | — | `tests/contract/test_pg_name_reveal_views.py::test_held_rows_leave_the_rebuild_counts_and_the_pending_flag_and_show_on_the_hold_view`·`::test_the_hold_view_carries_the_current_representative_so_a_moved_pointer_reads_as_stale`·`::test_a_save_reopens_a_held_row_of_the_same_view_and_name`·`::test_held_version_and_held_at_stand_or_fall_together` |

## 등장인물 정체 검수 — 결정 6종 적재·소화·출연 지정·초상 사람 값·인물별 신호·계약 뷰 (FDH-355 SPEC-identity-gg 케이스 1~27)

(`contracts/{enums,store_memory}.py`·`pipeline/identity_commands.py`·`pipeline/cast.py`·`pipeline/materialize/{resolve,node,store_pg}.py`·`pipeline/store_bridge.py`·`registry/{store,store_pg}.py`·`pipeline/collect/{store,store_pg}.py`, 0212~0215)

| 케이스 | 단정 | 결정적 | 라이브(`-m pg`) |
|---|---|---|---|
| 1 | 묶기 적재·소화 — admin 간선·잠금·전체 재검사·기계 원인 | `tests/contract/test_identity_command_contract.py::test_identity_command_valid_shape_lands_in_the_anime_queue[merge]` · `tests/test_identity_commands.py::test_merge_digest_writes_an_admin_edge_locks_it_and_requests_a_sweep` | `tests/contract/test_pg_character_identity.py::test_merge_enqueue_resolves_the_anime_and_leaves_the_entity_untouched` |
| 2 | 정합이 다른 데 묶은 엔티티 — 대상을 고쳐 씀 | `tests/test_identity_commands.py::test_merge_digest_overwrites_an_existing_reconcile_edge` | `tests/contract/test_pg_identity_stores.py::test_admin_merge_overwrites_a_reconcile_edge_and_locks` |
| 3 | 순환 거부 — 적재 거부 · 적재 뒤 바뀐 무리는 소화 실패(흔적 없음) | `tests/test_identity_commands.py::test_merge_digest_refuses_a_cycle_made_after_enqueue_and_leaves_no_trace` | `tests/contract/test_pg_character_identity.py::test_merge_into_own_group_is_refused_as_a_cycle` · `tests/contract/test_pg_identity_stores.py::test_admin_merge_refuses_a_cycle_without_raising` |
| 4 | 가면↔본명 거부 | `tests/test_identity_commands.py::test_merge_digest_refuses_a_mask_and_its_real_name` | `tests/contract/test_pg_character_identity.py::test_merge_across_a_mask_link_is_refused_in_plain_words` · `tests/contract/test_pg_identity_stores.py::test_admin_merge_refuses_a_mask_link` |
| 5 | 풀기 — 간선 비움·잠금 유지(정합이 다시 못 묶음) | `tests/test_identity_commands.py::test_unmerge_digest_clears_the_edge_and_keeps_the_lock` | `tests/contract/test_pg_identity_stores.py::test_admin_unmerge_clears_the_edge_and_keeps_the_lock` |
| 6 | 묶이지 않은 엔티티 풀기 거부 | — | `tests/contract/test_pg_character_identity.py::test_state_violation_is_refused_with_the_reject_prefix[unmerge_unmerged]` |
| 7 | 출연 지정 — 자동 대조보다 먼저인 본명 일치(admin) · 지정 행 초상 다리 | `tests/test_cast_designation.py::test_designation_becomes_an_admin_real_match_ahead_of_auto_matching` · `tests/test_portrait_override.py::test_designation_bridges_to_the_designated_row_portrait` | — |
| 8 | 「해당 없음」 — 무매칭 고정·신호 없음·노드 유지·같은 철자 초상 안 붙음 | `tests/test_cast_designation.py::test_designation_none_fixes_unmatched_without_the_signal` · `tests/test_portrait_override.py::test_designated_node_does_not_take_a_same_spelling_portrait` | — |
| 9 | 직접 키보다 지정 | `tests/test_portrait_override.py::test_designation_beats_the_direct_key_of_a_same_spelling_row` | — |
| 10 | 지정 행이 사라짐 — 무매칭·신호·후보, 지정 값 유지 | `tests/test_cast_designation.py::test_designation_to_a_vanished_row_is_unmatched_with_the_signal_and_candidates` · `::test_rows_without_a_numeric_anilist_id_cannot_be_designated` | — |
| 11 | 대표 아닌 엔티티 지정 거부(대표 안내) · 게이트는 대표 값만 | `tests/test_cast_designation.py::test_designation_on_a_merged_member_is_ignored_in_favor_of_the_representative` | `tests/contract/test_pg_character_identity.py::test_designation_on_a_merged_member_points_to_its_representative` |
| 12 | 같은 행 중복 지정 — 사람 지정이 가장 강한 근거, 둘 다 지정이면 동률 | `tests/test_cast_designation.py::test_admin_match_outranks_an_exact_auto_match_on_the_same_row` · `::test_two_designations_to_the_same_row_are_equally_strong` · `::test_admin_match_to_a_background_row_keeps_the_node` | — |
| 13 | 지정이 수집에 안 덮임 — 엔티티 열(수집 표 밖) | `tests/test_identity_commands.py::test_designate_digest_writes_the_designation` | `tests/contract/test_pg_identity_stores.py::test_cast_designation_round_trips_and_clears` · `::test_cast_designation_check_rejects_a_named_value` |
| 14 | 초상 공개 회차 — 사람 값이 수집값·유도보다 먼저 | `tests/test_portrait_override.py::test_override_reveal_wins_over_collected_and_derived_reveal` · `::test_ambiguous_group_gets_no_suspect_portrait_until_designated` | — |
| 15 | 안 보임 | `tests/test_portrait_override.py::test_hidden_portrait_never_attaches` | — |
| 16 | 공개 회차가 노드를 앞당기지 않음(NFR-2) | `tests/test_portrait_override.py::test_override_does_not_raise_a_node_before_its_name_reveals` | — |
| 17 | 초상 값이 수집에 안 덮임 — 다른 표, AniList 번호로 붙음 | `tests/test_portrait_override.py::test_bridge_assets_carry_the_human_reveal_keyed_by_anilist_id` | `tests/contract/test_pg_identity_stores.py::test_portrait_override_round_trips_updates_and_deletes` |
| 18 | 해제 — 지정 해제·공개 회차 해제(재소화 멱등) | `tests/test_identity_commands.py::test_designate_clear_digest_removes_the_designation` · `::test_reveal_clear_digest_is_idempotent` | `tests/contract/test_pg_character_identity.py::test_unmerge_and_clears_pass_once_there_is_something_to_clear` |
| 19 | 사유 공백·형태 위반 — 형태 머리말 | `tests/contract/test_identity_command_contract.py::test_identity_command_blank_reason_is_rejected_with_the_shape_prefix` · `::test_identity_command_shape_violation_is_rejected_with_the_shape_prefix` | `tests/contract/test_pg_character_identity.py::test_shape_violation_is_refused_with_the_shape_prefix` |
| 20 | 대기 중복 — 대기 머리말 + 명령 번호 | `tests/contract/test_identity_command_contract.py::test_identity_command_same_family_pending_on_same_target_is_refused_with_its_id` | `tests/contract/test_pg_character_identity.py::test_same_family_pending_is_refused_with_its_command_id` |
| 21 | 다른 계열·다른 대상은 함께 대기 · 취소가 자리를 비움 | `tests/contract/test_identity_command_contract.py::test_identity_command_other_family_or_other_target_may_wait_together` · `::test_identity_command_canceled_pending_frees_the_family_slot` | `tests/contract/test_pg_character_identity.py::test_same_family_pending_is_refused_with_its_command_id` · `::test_cancel_requires_a_reason_then_frees_the_family_slot` |
| 22 | 취소 사유 필수 · 반영된 결정 취소는 반대 결정 안내 · 재취소 멱등 | `tests/contract/test_identity_command_contract.py::test_identity_command_cancel_requires_a_reason` · `::test_identity_command_cancel_after_fulfillment_points_to_the_opposite_decision` · `::test_identity_command_recancel_is_idempotent_without_a_reason` | `tests/contract/test_pg_character_identity.py::test_cancel_requires_a_reason_then_frees_the_family_slot` · `::test_cancel_after_fulfillment_points_to_the_opposite_decision` |
| 23 | 물질화 통과 뒤 완료(즉시 완료 아님) · 재소화 결과 같음 | `tests/test_identity_commands.py::test_identity_digesters_cover_every_identity_type_and_defer_fulfillment` · `::test_merge_digest_twice_gives_the_same_result` · `tests/test_identity_decision_e2e.py::test_identity_decision_is_digested_by_the_next_job_and_closed_after_materialize` | — |
| 24 | 신호 — 무매칭 무리의 후보 두 행 · 초상 못 붙임 | `tests/test_cast_designation.py::test_ambiguous_group_stays_unmatched_and_lists_both_rows_as_candidates` · `tests/test_portrait_override.py::test_signal_rows_record_unmatched_with_candidates_and_portrait_gap` · `::test_signal_rows_after_designation_and_override_clear_both_signals` · `::test_signal_rows_keep_the_hidden_portrait_without_a_gap` · `::test_signal_rows_for_none_designation_and_missing_cast` | `tests/contract/test_pg_character_identity.py::test_identity_view_joins_the_signal_row_of_the_representative` · `tests/contract/test_pg_identity_stores.py::test_cast_gate_entities_are_replaced_per_anime` |
| 25 | 신호 — 작품 전체 기준(뷰를 다시 안 만든 잡도 기록) | `tests/test_identity_decision_e2e.py::test_identity_decision_is_digested_by_the_next_job_and_closed_after_materialize` | — |
| 26 | 신호 — 게이트 꺼진 작품도 대조 실패 | `tests/test_portrait_override.py::test_signal_rows_report_unmatched_even_when_the_gate_is_off` | — |
| 27 | 활동 기록 — 새 유형도 같은 열·상태 | — | `tests/contract/test_pg_character_identity.py::test_activity_view_lists_identity_decisions_with_their_state` |
| — | 계약 뷰 — 대표 사슬·이름 행·사실 수·한국어 표기·의심 사유·확신 여부 · 출연 뷰 초상·사람 값 · 챗봇 계정 차단 · 소화기 6종이 기계 원인 | `tests/test_identity_commands.py::test_identity_decision_cause_is_not_a_human_resolution` · `tests/contract/test_identity_command_contract.py::test_identity_command_families_pair_each_decision_with_its_clear` | `tests/contract/test_pg_character_identity.py::test_identity_view_resolves_the_representative_through_a_chain` · `::test_identity_view_carries_names_facts_glossary_suspicion_and_confidence` · `::test_cast_view_carries_portrait_suspicion_and_the_human_reveal` · `::test_chatbot_role_cannot_read_the_identity_views` |

## 등장인물 정체 검수 — 회차 기준 나누기 규칙·민팅·소화·계약 (FDH-355 SPEC-split 케이스 1~11)

(`contracts/{enums,store_memory}.py`·`registry/{entity,store,store_pg,snapshot,minting}.py`·`pipeline/extract/node.py`·`pipeline/identity_commands.py`, 0216·0217. 케이스 12~16은 어드민 서버·웹 몫)

| 케이스 | 단정 | 결정적 | 라이브(`-m pg`) |
|---|---|---|---|
| 1 | 적재 — 계열 「나누기」 대기 1 · 묶기 계열과 함께 대기 · 적재만으로 안 나뉨 | `tests/test_entity_split.py::test_split_enqueue_lands_in_its_own_family` | `tests/contract/test_pg_character_split.py::test_split_enqueue_records_the_episode_and_no_prior_rule` · `::test_split_pending_blocks_its_family_but_not_the_merge_family` |
| 2 | 1화 거부 — 형태 머리말 · 소화기·규칙 표도 받지 않음 | `tests/test_entity_split.py::test_split_shape_violation_is_refused[first_episode]` · `::test_split_digester_with_an_invalid_episode_is_not_digested[first_episode]` | `tests/contract/test_pg_character_split.py::test_split_shape_violation_is_refused_with_the_shape_prefix[first_episode]` · `::test_split_table_refuses_a_rule_the_digester_never_writes[first_episode]` |
| 3 | 중복 규칙 거부 | `tests/test_entity_split.py::test_split_redigest_returns_the_same_person_and_another_episode_is_refused` | `tests/contract/test_pg_character_split.py::test_split_on_an_already_split_entity_is_refused` |
| 4 | 소화 — 새 인물·잠김·이름 공개 기준 회차·규칙 · 전체 재검사·기계 원인 | `tests/test_entity_split.py::test_split_creates_a_locked_new_person_with_names_from_the_split_episode` · `::test_split_digesters_write_the_rule_and_its_clear_with_a_machine_cause` | `tests/contract/test_pg_identity_stores.py::test_split_round_trips_and_unsplit_folds_the_new_person_back` |
| 5 | 민팅 — 기준 전은 무리 대표 키 | `tests/test_entity_split.py::test_names_before_the_split_episode_keep_minting_to_the_group` | — |
| 6 | 민팅 — 기준 뒤는 새 인물 키(이름 조회 · 슬러그 경로) | `tests/test_entity_split.py::test_names_from_the_split_episode_mint_to_the_new_person` · `::test_slug_path_of_the_split_entity_also_goes_to_the_new_person` | — |
| 7 | 다른 이름은 그대로 | `tests/test_entity_split.py::test_names_from_the_split_episode_mint_to_the_new_person` | — |
| 8 | 새 인물을 이어서 묶으면 묶은 대상 키 | `tests/test_entity_split.py::test_merging_the_new_person_sends_the_split_names_to_that_person` | — |
| 9 | 프롬프트 — 대표 줄에서 빠지고 새 인물 한 줄 | `tests/test_entity_split.py::test_snapshot_from_the_split_episode_lists_the_name_once_under_the_new_person` | — |
| 10 | 해제 — 규칙 없음 · 새 인물 → 나눈 엔티티 어드민 묶음 · 기준 뒤 이름이 다시 대표 키 · 규칙 없는 해제 거부 · 적재 시점 규칙을 `prior`로 | `tests/test_entity_split.py::test_unsplit_folds_the_new_person_back_into_the_split_entity` · `::test_split_digesters_write_the_rule_and_its_clear_with_a_machine_cause` | `tests/contract/test_pg_identity_stores.py::test_split_round_trips_and_unsplit_folds_the_new_person_back` · `tests/contract/test_pg_character_split.py::test_split_state_violation_is_refused_with_the_reject_prefix[clear_without_rule]` · `::test_split_clear_records_the_rule_it_removes_as_prior` |
| 11 | 해제 재소화 — 성공 · 결과 같음 | `tests/test_entity_split.py::test_unsplit_folds_the_new_person_back_into_the_split_entity` | `tests/contract/test_pg_identity_stores.py::test_split_round_trips_and_unsplit_folds_the_new_person_back` |
| — | 해제 뒤 같은 기준 회차로 다시 나누면 같은 새 인물(간선 비움 · 잠금) · 새 인물을 다른 인물로 묶은 채 해제하면 간선을 나눈 엔티티로 고쳐 씀 | `tests/test_entity_split.py::test_resplit_after_a_clear_reuses_the_same_new_person` · `::test_unsplit_while_the_new_person_is_merged_elsewhere_rewrites_its_edge` | — |
| — | 취소 사유 필수 · 반영된 나누기는 나누기 해제 안내 · 인물 뷰 나누기 열 셋(나눈 엔티티 · 새 인물) | — | `tests/contract/test_pg_character_split.py::test_split_cancel_requires_a_reason_and_a_fulfilled_split_points_to_its_clear` · `::test_identity_view_marks_the_split_entity_and_the_new_person` |
