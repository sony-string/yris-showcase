# 케이스 ↔ 테스트 매핑 (SPEC-FDH-9-publish §4, 케이스 1~23)

전 23행에 대응 결정적 테스트가 있고 전부 통과한다(픽스처 기반 — 실 LLM 0·실 admin-api 0·
DynamoDB는 InMemoryDynamoTarget 대역). 실행: `uv run pytest tests/contract/`.

계약 표면(뷰 6종·쓰기 2종)의 실 SQL DDL 정본 = `migrations/0022·0023`. 인메모리 충실 어댑터
(`contracts/store_memory.py`)가 SQL 가드를 파이썬으로 재현해 결정적 검증한다(FDH-88 선례 동형).
라이브 SQL/DynamoDB 적합성은 `-m pg`·`-m dynamodb`(인프라 주입 시 — 이 세션엔 부재라 skip).

| # | 케이스 | 테스트 |
|---|---|---|
| 1 | gate 통과+검역 무플래그 → validated | `test_view_state_machine.py::test_clean_view_transitions_draft_to_validated_when_gates_pass_and_no_quarantine` |
| 2 | 검역 플래그 뷰 → validated 차단 | `test_view_state_machine.py::test_forward_bleed_view_is_blocked_from_validated_and_kept_quarantined_in_draft` |
| 3 | 검역 해제 동시 전이 | `test_view_state_machine.py::test_quarantine_release_transitions_to_validated_and_records_releaser` |
| 4 | 검역 해제 재확인 실패 | `test_view_state_machine.py::test_quarantine_release_is_rejected_when_gate_record_invalid_keeping_draft` |
| 5 | 일괄 승인 전체 원자 성공 | `test_batch_approval.py::test_batch_approval_transitions_all_views_atomically_when_all_validated` |
| 6 | 일괄 승인 원자 롤백 | `test_batch_approval.py::test_batch_approval_rolls_back_entirely_when_one_view_quarantined_meanwhile` |
| 7 | 게시 승격 멱등 | `test_promotion.py::test_promotion_putitem_is_idempotent_with_no_duplicate_item_and_single_published` |
| 8 | 승격 마킹 실패 후 재수행 | `test_promotion.py::test_promotion_resumes_and_marks_published_after_mark_interrupted` |
| 9 | 승인 승계 — 무신호 자동 재게시 | `test_succession.py::test_succession_auto_readvances_approved_when_all_causes_human_and_no_new_signal` |
| 10 | 승인 승계 — 새 신호 승계 거부 | `test_succession.py::test_succession_demotes_to_draft_when_a_new_risk_signal_appears` |
| 11 | 승인 승계 — 전면 재물질화 불가 | `test_succession.py::test_succession_is_refused_for_full_reprocess_requiring_reapproval` |
| 12 | 반려 유형별 라우팅 | `test_reject_routing.py::test_reject_demotes_to_draft_and_enqueues_review_command_in_one_transaction` |
| 13 | 스포일러 반려 즉시 soft-hide | `test_reject_routing.py::test_spoiler_reject_soft_hides_published_view_immediately` |
| 14 | 격리 마커 뷰 게시 배제 | `test_promotion.py::test_isolated_view_is_excluded_from_promotion_queue_regardless_of_reason`(4사유 parametrize) |
| 15 | 게시본 논리 계약 — 진단 필드 부재 | `test_promotion.py::test_promoted_payload_carries_only_spoiler_safe_fields_without_diagnostics` |
| 16 | 글로서리 교정 계약 | `test_reject_routing.py::test_glossary_correction_enqueues_name_term_command_with_display_ko_correction` |
| 17 | job 상태 조회 (잡 사후) | `test_job_status.py::test_job_status_lists_history_with_stage_and_failure_reason_even_after_job_dies` |
| 18 | RunTask 파라미터 필수 누락 거부 | `test_runtask_param_contract.py::test_missing_job_type_with_valid_anime_records_failed_row_visible_as_invalid_sentinel` + `::test_invalid_anime_id_records_no_row_and_alerts_with_nonzero_exit` |
| 19 | RunTask 파라미터 형식 위반 거부 | `test_runtask_param_contract.py::test_format_or_existence_violation_is_rejected_with_failed_row`(역순·비정수·없는 작품 parametrize) |
| 20 | 검수 반영 — command_scope 미지정 | `test_command_digest.py::test_incremental_without_scope_digests_all_unfulfilled_commands` |
| 21 | mapping_correct 선행 소화·멱등 재개 | `test_command_digest.py::test_mapping_correct_prior_digest_resolves_mapping_idempotently` |
| 22 | enrich_reject 소화 | `test_command_digest.py::test_enrich_reject_digest_rejects_candidate_and_harvests_label` |
| 23 | 작품 메타 아이템 갱신 | `test_anime_meta.py::test_anime_meta_item_recomputes_publish_ceiling_from_max_published_boundary` |

## 계약 컬럼 의미 결정 반영(오케스트레이터 확정) · 보조 테스트

- **degenerate 행 job_type 센티넬 'invalid'**(케이스 18 원천, 계약 컬럼 의미 결정): `test_job_status.py::test_job_status_exposes_degenerate_null_job_type_as_invalid_sentinel`.
- **계약 컬럼·enum 집합이 §3 문면과 일치**(병렬 소비자 계약 고정): `test_contract_views.py`(뷰 6종 컬럼 집합·block_type 10·command_type 8·signal 6·status enum) + 각 뷰 필터(llm-generated·pending_human·미해소·approved 비격리).
- **라이브 적합성(skip)**: `test_pg_conformance.py`(`-m pg` — DDL 적용·뷰/함수 존재·promote_views 왕복 + 결함 1~4 라이브 시나리오) · `test_dynamodb_conformance.py`(`-m dynamodb` — DynamoDB Local 무변환·멱등 PutItem).

## 오케스트레이터 확정 결함 4건 ↔ 회귀·음성 테스트 (SQL 계약 표면 ↔ 인메모리 의미 동등)

| 결함 | 내용 | 파이썬(인메모리) | SQL 정적 텍스트 | `-m pg` 라이브 |
|---|---|---|---|---|
| 1 (critical) | 쓰기 함수 `SECURITY DEFINER` 부재 → admin raw 미GRANT 실행 불가 | — | `test_migration_security.py::test_all_write_functions_are_security_definer_with_pinned_search_path` | `test_pg_conformance.py::test_admin_role_executes_write_functions_without_raw_grant` |
| 2 (major) | `enqueue_review_command` SQL 형태 미검증(target_key·correction·enum) | `test_write_contract_hardening.py::test_enqueue_review_command_rejects_malformed_shape`(14 parametrize) + `…accepts_valid_shapes` | `test_migration_security.py::test_enqueue_validates_target_key_and_correction_shapes` | `test_pg_conformance.py::test_enqueue_rejects_malformed_shape_at_sql` |
| 3 (major) | `promote_views` 전이 수 재검 부재 → 중복·경합 부분 승인 | `test_write_contract_hardening.py::test_batch_approval_rejects_duplicate_view_keys_as_total_failure` | `test_migration_security.py::test_promote_views_rechecks_actual_transition_count_for_batch_atomicity` | `test_pg_conformance.py::test_duplicate_view_keys_yield_empty_via_batch_recheck` |
| 4 (major) | `confirm_quarantine_hold`(검역 유지 확인) 부재 | `test_write_contract_hardening.py::test_confirm_quarantine_hold_records_confirmer_without_state_transition` + `…rejects_non_quarantined_view` | `test_migration_security.py::test_confirm_quarantine_hold_function_and_grant_exist` + `…no_status_transition…` | `test_pg_conformance.py::test_confirm_quarantine_hold_records_confirmer_without_transition` |

- **권고(비차단) 반영**: soft-hide 메타 재계산 = 승격 워커(admin-api) 책무로 근거 명기(`contracts/promotion.py::put_anime_meta` docstring — 상태 머신은 NFR-3상 DynamoDB 미접근, 재계산 로직은 published만 세어 hidden 자동 배제). 케이스 23 후반이 soft-hide 후 상한 하락을 단정.

## 재생성 패키지 — 게시 계약 결함 3건 수술 (독립 블록)

기존 케이스 9~11·13·23의 **재생성 구간 변형**이다(재물질화가 뷰를 draft로 강등한 뒤 같은 판정이
들어오는 구간). 케이스 표는 그대로 두고 여기에만 적는다 — SPEC 케이스 번호가 늘어난 것이 아니다.

| 결함 | 내용 | 결정적 | 라이브(`-m pg`) |
|---|---|---|---|
| 1 | 재물질화로 draft가 된 게시본을 내릴 수 없다(soft-hide from-status가 published 한정 → 0행) | `test_view_state_machine.py::test_soft_hide_reaches_a_published_view_that_rematerialization_demoted_to_draft` + `::test_soft_hide_is_refused_for_a_draft_that_was_never_published` + `test_reject_routing.py::test_spoiler_reject_soft_hides_a_regenerated_view_whose_row_fell_back_to_draft` | `test_pg_conformance.py::test_promote_views_soft_hides_a_demoted_view_that_still_has_a_published_item` + `::test_promote_views_refuses_soft_hide_for_a_never_published_draft` |
| 2 | 승계 판정기가 프로덕션 경로에 없다(`contracts/store_pg.py` 부재 → 데이터-only 변경도 전건 재승인) | `test_succession.py::test_succession_covers_a_published_view_regenerated_by_a_data_only_change` + `::test_succession_is_not_applicable_to_a_view_that_never_passed_human_approval` | `test_pg_contract_store.py`(왕복 7건 — 승계 복귀·published 승계·새 신호 강등·재수리 스탬프 연결·강등분 내림·반려 단일 txn·상한 하락) |
| 3 | 게시 상한 재계산 트리거가 승격 패스에만 있다(내림·강등 후 옛 값 잔존) | `test_promotion.py::test_soft_hide_pass_recomputes_the_publish_ceiling_without_a_separate_call` + `::test_spoiler_rejection_pass_recomputes_the_publish_ceiling_after_the_hide` + `::test_ceiling_refresh_converges_after_a_rematerialization_demoted_a_published_view` + `::test_hide_of_a_view_that_was_not_published_leaves_the_ceiling_untouched` | — |

## 작품 등록 쓰기 계약 · 소스 매핑 큐 메타 (SD-59·62·66·69)

쓰기 계약 중 유일하게 구현이 없던 표면(`register_onboarding_config`)이 섰다. 등록이 작품 외부
식별자의 유일한 유입 경로이고, 결손·형태 위반은 등록 시점에서 거부한다 — 파이썬 검증과 SQL 함수가
같은 규칙을 갖는지, 등록한 값이 파이프라인이 읽는 형태로 돌아오는지를 `test_registration_surface.py`가
본다(결정적 + `-m pg` 라이브 왕복). 소스 매핑 큐는 실패분의 소스 제목·방영일을 함께 싣는다.


## EN-first 확정분 — KO 승인 동반 전이(0156) · A-2 원천 상태 승계(0155)

사람 승인은 KO 한 곳이다(어드민 전원 한국인). 내용은 원어(EN)가 확정하고 KO는 그 번역이라,
KO 승인이 원어 형제를 함께 끌어올리고(동반 전이), 원어가 승인 계열인 번역의 기계 재번역은
자동 승계된다(A-2 — 기계 승계 표식 raw 영속). 기존 케이스 표는 그대로다.

| 단정 | 결정적 | 라이브(`-m pg`) |
|---|---|---|
| KO 승인이 원어 형제를 함께 승인(반환은 요청 키만·이력은 같은 판정자) | `test_companion_approval.py::test_approving_the_translation_carries_its_source_view_along` | `::test_pg_the_sql_function_approves_the_source_alongside_the_translation` |
| 이미 승인·게시된 원어 = no-op(이력 재기록 없음) | `::test_an_already_approved_source_is_a_no_op_not_an_error` | — |
| 원어 전이 불가(검역·행 부재)면 KO 승인 전량 거부 + 사유·전량 롤백 | `::test_a_quarantined_source_blocks_the_translation_approval_with_a_reason`·`::test_a_missing_source_row_also_blocks_the_translation_approval` | `::test_pg_a_blocked_source_rejects_the_whole_call_and_rolls_everything_back`·`::test_pg_a_missing_source_row_blocks_the_translation_approval` |
| KO→EN 단방향(EN 승인은 KO 무영향) | `::test_approving_the_source_view_alone_leaves_the_translation_untouched` | — |
| 요청에 직접 든 원어 키는 본 전이가 처리(이중 전이 없음) · 형제 중복 접기 | `::test_a_batch_with_both_languages_transitions_each_exactly_once`·`::test_two_translations_of_one_source_fold_the_companion_into_one_transition` | — |
| 전체 원자 실패 시 동반 전이까지 롤백 · 중복 재검 유지 | `::test_a_failed_batch_rolls_the_companion_transition_back_too` | `::test_pg_the_duplicate_key_recheck_still_yields_empty_without_companion_leftovers` |
| A-2 — 원어 승인 계열 + 새 신호 0 → 기계 원인도 승계·표식 raw | `test_succession.py::test_a_translated_view_succeeds_from_an_approved_source_without_human_causes`·`::test_a_published_source_also_opens_the_translated_succession_branch` | `test_pg_contract_store.py::test_a_machine_retranslation_marks_the_source_derived_succession_on_the_row` |
| A-2 폐쇄 — 원어 미승인·새 신호·전면 재물질화·게이트 불결(번역 실패)은 갈래를 닫는다 | `::test_an_unapproved_source_leaves_the_translated_view_to_its_own_judgement`·`::test_a_new_signal_demotes_a_translated_view_despite_an_approved_source`·`::test_a_full_reprocess_is_refused_even_with_an_approved_source`·`::test_a_translation_failure_closes_the_source_branch_despite_a_clean_signal_set` | — |
| 사람 해소분 승계는 from_source가 아니다(감사 축 분리) · 표식은 is_succession과 짝으로 판 승계 | `::test_a_human_resolved_succession_is_not_marked_as_source_derived` | `test_pg_contract_store.py::test_a_machine_retranslation_marks_the_source_derived_succession_on_the_row`(승계·덮어쓰기 포함) |
| 거부 롤백이 승계 승인 스탬프를 복원한다(SQL 롤백 동형) · 동반 승인된 원어는 승격 큐 합류 | `test_companion_approval.py::test_a_blocked_approval_restores_the_inherited_approval_stamp`·`::test_approving_the_translation_carries_its_source_view_along` | `::test_pg_the_sql_function_approves_the_source_alongside_the_translation` |
| 동반 가드 선잠금 — 가드와 커밋 사이 형제 강등·포인터 전진 창 폐쇄(DDL 정적) | `::test_the_companion_guard_locks_the_source_rows_before_checking` | — |

## 챗봇 근거 뷰(0184) — SPEC-FDH-112-read-view §4 케이스 1~33·21b (FDH-254)

정적(1~4·33)은 PR CI(`uv run pytest -m "not eval"`), 실 PG(5~32·21b)는 로컬 `-m pg`(`YRIS_TEST_PG_DSN`,
pgvector 이미지)에서 돈다. 권한 시험은 운영과 같은 이름의 role(`chatbot_api`·`admin_api`)을 적재 전에
만들고, 조회만 `SET ROLE chatbot_api`로 돈다(`tests/support/recall_views.py`). 표의 `pg::`는
`test_pg_recall_views.py::`, `scale::`는 `test_pg_recall_views_scale.py::`, `static::`는
`tests/test_migration_recall_views.py::`, `grants::`는 `test_contract_grants.py::`.

| # | 케이스 | 테스트 |
|---|---|---|
| 1 | 뷰 정의 | `static::test_migration_defines_the_three_recall_views_with_create_or_replace`·`::test_views_read_sources_with_owner_rights` |
| 2 | 승인 필터 없음 | `static::test_migration_has_no_approval_filter_and_no_progress_bound`·`::test_chunk_view_rebuilds_the_delta_id_rule_and_joins_only_active_versions`·`::test_glossary_view_drops_only_withdrawn_rows` |
| 3 | 권한 문장 | `static::test_migration_revokes_public_execute_on_every_contract_function`·`::test_migration_sets_no_default_privileges`·`::test_chatbot_role_gets_only_usage_and_the_three_views` |
| 4 | 조건부 부여 | `static::test_chatbot_grant_is_conditional_on_the_role_with_a_notice_branch` |
| 5 | 활성 판만 | `pg::test_chunk_view_emits_only_the_active_version` |
| 6 | 포인터 되돌림 | `pg::test_chunk_view_follows_a_pointer_rolled_back_to_version_one` |
| 7 | 같은 fold_key 사실 둘 | `pg::test_two_facts_with_the_same_fold_key_yield_one_chunk_row` |
| 8 | 분할 청크 | `pg::test_a_split_fact_yields_one_row_per_chunk_ordinal` |
| 9 | 모델 두 벌 | `pg::test_two_embedding_models_yield_two_rows_and_the_model_filter_one` |
| 10 | 원천 종류 | `pg::test_a_compacted_memory_row_is_never_a_recall_chunk` |
| 11 | 본문 해시 없음 | `pg::test_an_active_version_without_body_hash_emits_no_chunk[hash_null·hash_empty]` |
| 12 | 검수 전 회차(PRD EV-6) | `pg::test_unreviewed_episodes_still_supply_chunks[no_view_row·draft·isolation_marker]` |
| 13 | 진행도·lane·블록 | `pg::test_no_progress_lane_or_block_bound_applies` |
| 14 | 시즌 빈 회차 | `pg::test_an_episode_without_a_season_tuple_emits_no_chunk[season_null·in_season_no_null·axis_row_missing]` |
| 15 | 재추출 직후 | `pg::test_a_reextracted_block_is_empty_until_the_new_version_is_embedded` |
| 16 | 값 그대로 | `pg::test_chunk_values_come_straight_from_their_sources` |
| 17 | 작품 격리(PRD EV-5) | `pg::test_the_anime_filter_isolates_one_work` |
| 18 | 열 계약 | `pg::test_view_columns_match_the_contract_and_never_null_columns_hold` |
| 19 | 글로서리 | `pg::test_glossary_view_drops_only_withdrawn_entries` |
| 20 | 작품 뷰 | `pg::test_anime_view_keeps_a_work_with_empty_titles` |
| 21 | 챗봇 읽기(§3.4 다섯 모양) | `pg::test_chatbot_role_runs_every_read_shape` |
| 21b | 지문 정렬(`COLLATE "C"` 바이트 순) | `pg::test_fingerprint_orders_chunk_keys_by_bytes` |
| 22 | 원천 거부 | `pg::test_chatbot_role_cannot_read_source_tables[embedding·delta_version·glossary_entry·anime_meta]` |
| 23 | 다른 계약 뷰 거부 | `pg::test_chatbot_role_cannot_read_other_contract_views` |
| 24 | 쓰기 함수 거부 | `pg::test_chatbot_role_cannot_execute_any_contract_function` |
| 25 | 뷰 쓰기 거부 | `pg::test_chatbot_role_cannot_write_through_a_recall_view` |
| 26 | 어드민 유지 | `pg::test_admin_role_keeps_every_function_and_reads_the_new_views` |
| 27 | 이후 함수 | `pg::test_a_later_contract_function_with_its_own_revoke_stays_closed` |
| 28 | role 없음 | `pg::test_applying_without_the_chatbot_role_skips_only_the_grant_with_a_notice` |
| 29 | 재적용 | `pg::test_reapplying_the_migration_is_a_no_op` |
| 30 | 트리거 | 회수가 적용된 픽스처 위의 `-m pg` 스위트 전체 그린 + `pg::test_append_only_and_view_pointer_triggers_still_fire_after_the_revoke` |
| 31 | 규모 행 수 | `scale::test_scale_chunk_view_row_count_and_unique_chunk_keys` |
| 32 | 규모 시간(각 2초) | `scale::test_scale_read_shapes_finish_within_two_seconds` |
| 33 | PUBLIC 회수 누락 | `grants::test_every_living_contract_function_has_public_execute_revoked`·`::test_a_contract_function_added_without_a_revoke_fails_by_name` (+ 판별력 `::test_a_contract_function_added_with_its_own_revoke_passes`·`::test_a_revoke_before_the_function_is_created_does_not_cover_it`·`::test_the_public_execute_replay_bites_without_the_blanket_revoke`) |

### 근거 뷰 부여 재실행(0185, FDH-254)

운영에서 0184가 `chatbot_api` 생성 전에 적용돼 role 조건부 부여를 건너뛰었다. 0185는 그 부여 블록만
다시 낸다. 「계정 없음」·「늦은 계정 생성」은 role 이름을 잠시 바꿔 재현한다(`chatbot_role_hidden`).
`static0185::`는 `tests/test_migration_recall_views_grant.py::`, `pg0185::`는
`test_pg_recall_views_grant.py::`.

| 케이스 | 테스트 |
|---|---|
| 부여 갈래 = 0184 부여 갈래, 파일은 가드 블록 하나 | `static0185::test_regrant_branch_is_the_0184_grant_branch_verbatim`·`::test_regrant_is_only_the_guarded_block` |
| 부여 4개(USAGE·뷰 3개 SELECT)만, 전부 `chatbot_api` | `static0185::test_regrant_gives_the_chatbot_role_only_usage_and_the_three_views` |
| 계정 없음 갈래 NOTICE | `static0185::test_regrant_skips_with_its_own_notice_when_the_role_is_missing` |
| (a) 계정 없음 — 오류 없이 끝남·0184·0185 NOTICE·권한 0 | `pg0185::test_regrant_without_the_chatbot_role_finishes_with_a_notice` |
| (b) 0184 적용 → 계정 생성 → 0185: USAGE·뷰 3개 SELECT만, 실제 조회 통과 | `pg0185::test_regrant_after_a_late_role_gives_exactly_the_recall_privileges` |
| (c) 재적용 — 계약 표면 ACL 불변 | `pg0185::test_reapplying_the_regrant_changes_no_privilege` |

### 챗봇 계정 `public` USAGE(0194, FDH-254 · yris-chatbot-api#10)

운영 `public`은 RDS 마스터 소유에 PUBLIC USAGE가 없어 챗봇의 `::vector`가 42704로 실패했다. 기본 PG는
PUBLIC USAGE가 있어 재현되지 않으므로, 실 PG 시험은 트랜잭션 안에서 운영 ACL을 흉내 내고 끝에 되돌린다
(PUBLIC·`chatbot_api` USAGE 회수, 적용 계정은 grant option 없는 UC). `static0194::`는
`tests/test_migration_recall_public_schema_usage.py::`, `pg0194::`는 `test_pg_recall_public_schema_usage.py::`.

| 케이스 | 테스트 |
|---|---|
| 파일은 가드 블록 하나, 부여는 `public` USAGE → `chatbot_api` 하나뿐 | `static0194::test_public_usage_is_only_the_guarded_block`·`::test_public_usage_grants_only_schema_usage_to_the_chatbot_role` |
| 부여 뒤 권한 재확인 → 없으면 WARNING(예외 없음) · 계정 없음 NOTICE · 소유 표 등재 | `static0194::test_public_usage_rechecks_the_privilege_and_warns_without_raising`·`::test_public_usage_skips_with_its_own_notice_when_the_role_is_missing`·`::test_public_usage_migration_is_registered_in_the_ownership_table` |
| 운영 재현 — 42704 → 마스터 단계 없이 적용(01007·0194 WARNING, 권한 0) → 마스터 단계 뒤 적용: `::vector`·근거 조회 통과, 원천 테이블 42501 | `pg0194::test_prod_public_acl_hides_vector_until_the_master_step_and_the_grant` |
| 재적용 — 마스터 수동 부여 뒤 두 번 적용: 두 번째 ACL 불변, 권한은 USAGE 하나 | `pg0194::test_reapplying_after_the_master_step_changes_nothing` |
| 계정 없음 — 오류 없이 끝남·0194 NOTICE·WARNING 없음 | `pg0194::test_public_usage_without_the_chatbot_role_finishes_with_a_notice` |
