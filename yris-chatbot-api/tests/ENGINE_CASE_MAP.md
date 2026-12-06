# SPEC-FDH-112-engine §4.3 케이스 ↔ 시험

`@pytest.mark.engine_case(n)`에서 뽑은 표다. 손으로 고치지 않는다:
`uv run python -m tests.support.case_map`.

| # | 시험 |
|---|---|
| 1 | `test_engine_run.py::test_run_selection_rule_supported_first_then_partial` |
| 2 | `test_engine_run.py::test_run_candidates_follow_episode_score_not_llm_response_order` |
| 3 | `test_engine_run.py::test_run_drops_unknown_labels_and_verdicts` |
| 4 | `test_engine_run.py::test_run_missing_verdicts_are_insufficient` |
| 5 | `test_engine_run.py::test_run_verify_request_has_labels_from_c1_and_no_numbers_titles_or_keys` |
| 6 | `test_engine_run.py::test_run_candidates_are_view_season_and_in_season_numbers` |
| 7 | `test_engine_run.py::test_run_off_topic_stops_after_topic` |
| 8 | `test_engine_run.py::test_run_previous_utterances_oldest_first_then_current` |
| 9 | `test_engine_run.py::test_run_broken_verify_json_retries_once_then_raises_not_zero_candidates`<br>`test_engine_run.py::test_run_format_violation_then_valid_reply_succeeds`<br>`test_engine_run.py::test_run_related_with_empty_query_retries_once_then_raises` |
| 10 | `test_engine_run.py::test_run_refusal_is_treated_as_format_violation` |
| 11 | `test_engine_openai.py::test_connection_error_or_timeout_is_retried`<br>`test_engine_openai.py::test_no_retry_when_remaining_deadline_is_below_wait_plus_cap`<br>`test_engine_openai.py::test_retryable_status_then_200_succeeds`<br>`test_engine_openai.py::test_whole_call_cap_timeout_is_retried` |
| 12 | `test_engine_openai.py::test_retry_after_header_is_waited_before_retry` |
| 13 | `test_engine_openai.py::test_embedding_dimension_mismatch_raises_without_retry` |
| 14 | `test_engine_pg.py::test_rows_only_for_other_model_is_unsupported_without_ai_calls`<br>`test_engine_run.py::test_run_rows_only_for_other_model_is_corpus_unavailable_without_ai_calls` |
| 15 | `test_engine_api.py::test_unsupported_anime_fails_as_recall_unsupported_without_charge`<br>`test_engine_pg.py::test_anime_without_rows_is_unsupported_without_ai_calls`<br>`test_engine_run.py::test_run_anime_without_rows_is_corpus_unavailable_without_ai_calls` |
| 16 | `test_engine_search.py::test_bm25_query_duplicates_count_separately_and_top_k_cuts`<br>`test_engine_search.py::test_bm25_scores_match_hand_computation`<br>`test_engine_search.py::test_bm25_ties_break_by_chunk_key`<br>`test_engine_search.py::test_group_episodes_sums_fused_scores_ties_by_ordinal_and_limits`<br>`test_engine_search.py::test_rrf_scores_and_order_match_hand_computation` |
| 17 | `test_engine_cache.py::test_same_fingerprint_does_not_reload_different_does`<br>`test_engine_pg.py::test_axis_update_changes_fingerprint_reloads_and_converts_new_value`<br>`test_engine_run.py::test_run_same_fingerprint_reuses_cache_without_reload` |
| 18 | `test_engine_cache.py::test_over_cap_evicts_least_recently_used_other_anime` |
| 19 | `test_engine_glossary.py::test_hints_match_particle_ascii_and_previous_utterance_only`<br>`test_engine_glossary.py::test_surface_in_rules`<br>`test_engine_run.py::test_run_topic_input_carries_matched_glossary_hints_only` |
| 20 | `test_engine_run.py::test_run_outcome_shape_on_every_path` |
| 21 | `test_engine_run.py::test_run_prompt_hash_follows_prompt_body` |
| 22 | `test_engine_openai.py::test_cancel_during_call_propagates_and_closes_the_http_connection` |
| 23 | `test_engine_api.py::test_real_engine_answers_through_api_and_exports_five_observations`<br>`test_engine_run.py::test_run_trace_uses_only_the_five_names_and_verify_input_has_labels_and_episodes` |
| 24 | `test_eval_replay.py::test_replay_with_changed_prompt_fails_as_stale_recording`<br>`test_eval_replay.py::test_rule_layer_replay_passes_safety_cases_and_has_no_regression` |
| 25 | `test_engine_openai.py::test_retry_after_longer_than_remaining_deadline_raises_without_waiting` |
| 26 | `test_engine_pg.py::test_axis_update_changes_fingerprint_reloads_and_converts_new_value`<br>`test_engine_run.py::test_run_axis_change_with_same_keys_reloads_and_converts_with_new_value` |
| 27 | `test_engine_run.py::test_run_duplicate_label_resolves_only_when_verdicts_agree` |
| 28 | `test_engine_glossary.py::test_row_with_empty_display_ko_matches_surface_en_only`<br>`test_engine_pg.py::test_chunk_without_vector_is_in_bm25_corpus_but_not_vector_path`<br>`test_engine_pg.py::test_full_turn_with_korean_title_only_passes_null_anime`<br>`test_engine_run.py::test_run_chunk_without_vector_is_bm25_only`<br>`test_engine_run.py::test_run_display_ko_empty_row_matches_surface_en_only`<br>`test_engine_run.py::test_run_empty_title_passes_null_anime` |
| 29 | `test_engine_cache.py::test_run_with_oversize_corpus_fails_without_verify`<br>`test_engine_cache.py::test_single_anime_over_cap_is_not_cached_and_raises_with_metric` |
| 30 | `test_engine_search.py::test_thousand_episode_corpus_fits_under_cache_cap` |
| 31 | `test_engine_pg.py::test_request_waits_pool_timeout_when_all_connections_are_busy` |
| 32 | `test_engine_config.py::test_create_engine_succeeds_without_db_and_run_raises`<br>`test_shutdown.py::test_starts_without_redis_or_engine_db_health_ok_quota_503` |
| 33 | `test_engine_search.py::test_corpus_build_and_bm25_run_off_the_event_loop_thread` |
| 34 | `test_engine_pg.py::test_chatbot_role_cannot_read_source_tables`<br>`test_engine_pg.py::test_every_read_shape_succeeds_as_chatbot_api`<br>`test_engine_pg.py::test_view_columns_names_order_and_types_match_read_view_contract` |
| 35 | `test_engine_pg.py::test_fingerprint_orders_chunk_keys_by_bytes_not_db_collation`<br>`test_eval_replay.py::test_runner_fails_before_running_when_corpus_differs_from_lock` |
