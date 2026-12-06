"""`-m pg` 적합성 테스트용 정본 스키마 적용 목록(통합 완료 — 로컬 백킹 픽스처 제거, 마커 #6).

계약 뷰 6종·쓰기 함수 3종은 타 슬라이스 소유 **정본** 테이블을 소스로 한다:
  materialized_view = (0016) · glossary_entry = (0012) ·
  enrichment_candidate·subtitle_mapping_issue = (0019·0020) · review_command = (0022).
병렬 개발 중에는 이 파일이 로컬 `BACKING_DDL`(뷰 컬럼 역산 스키마)로 대체했으나, develop 통합에서
그 백킹을 제거하고 계약 뷰를 **정본 마이그레이션 위에** 얹었다(0023의 v_enrichment_queue 등은 정본
컬럼명 episode_ordinal/state로 재배선됨). fail-closed 게이트도 정본 0016의 gate1/2_passed DEFAULT
false가 그대로 적용된다(로컬 픽스처의 DEFAULT true fail-open 제거).

이 목록은 **계약 뷰가 원천으로 삼는 테이블**만 담는다 — 전량 적용은 구조 E2E(`structural_e2e`)
몫이다. `anime_meta`(0026·0029)·`song_link`(0027·0030)는 0033이 `v_anime_meta`·링크 표면을
등재하면서 원천이 됐고, `episode_axis`(0003)는 쓰기 계약 ④의 **축 내 회차 실재** 검증이 읽는다.
"""

from __future__ import annotations

# 계약 뷰·함수가 소스로 하는 정본 소유 테이블 + base(0001·0002) + 계약 스키마(0023).
# 순번 오름차순 적용(전역 단조). 0023 뷰/함수가 위 6테이블을 모두 원천으로 하므로 정본 전부 선적용.
MIGRATION_FILES = (
    "0001_orchestration_pipeline_job.sql",
    "0002_orchestration_pipeline_step_state.sql",
    "0003_collect_episode_axis.sql",
    # 0005는 0046이 확장하는 `wiki_profile`의 선행 DDL이다(번호 오름차순 자리 유지).
    "0005_collect_wiki_profile.sql",
    # 0006 = `source_chunk` — 사실 근거 뷰(0203)가 위키 살균 본문 줄과 지금 개정 번호를 읽는다.
    "0006_collect_source_chunk.sql",
    # 0008·0009 = `entity`·`entity_name` — 0060 `v_entity_suspicion_queue`가 표시명을 여기서 뽑는다.
    "0008_extract_entity.sql",
    "0009_extract_entity_name.sql",
    # 0010 = delta 3표 — 0104가 검수 큐의 첫 등장 회차를 활성 delta 체인에서 집계하면서 원천이 됐다.
    "0010_extract_delta.sql",
    # 0011 = `embedding`(pgvector) — 챗봇 근거 뷰 `v_recall_chunk`(0184)의 청크 원천이다.
    "0011_process_embedding.sql",
    "0012_process_glossary_entry.sql",
    # 0013 = `name_exposure_policy` — 공개 회차 교정 계약(0211)이 잠그고 쓰는 정책 줄. 0028·0165·0174·0208이
    # 열을 얹는다.
    "0013_process_name_exposure_policy.sql",
    "0016_materialize_materialized_view.sql",
    # 자막 파생 사실 — 검수 큐의 누출 근거 사실 번역(0158)이 조인하는 원천.
    "0017_subtitle_subtitle_fact.sql",
    # 0018 = `reliability_score` — 사실 목록 뷰(0203)의 위험 상태 원천. 0151·0160이 열을 얹는다.
    "0018_subtitle_reliability_score.sql",
    "0019_subtitle_enrichment_candidate.sql",
    "0020_subtitle_subtitle_mapping_issue.sql",
    "0022_publish_review_command.sql",
    "0023_publish_contract_schema.sql",
    # 0025 = `onboarding_config` — 0067이 확장하고 0069 등록 계약 함수가 그 위에 선다.
    "0025_orchestration_onboarding_config.sql",
    "0026_collect_anime_meta.sql",
    "0027_process_song_link.sql",
    "0028_process_name_exposure_policy_surfaces.sql",
    "0029_collect_anime_meta_corrected_at.sql",
    "0030_process_song_link_verify_due.sql",
    "0031_process_glossary_provenance_manual.sql",
    "0033_publish_contract_meta_link_surface.sql",
    "0034_process_glossary_superseded_display.sql",
    # 0038 = `episode_source_mapping` 확장(marker·provenance_revision) — 0043 뷰가 그 두 컬럼을 읽는다.
    "0038_collect_episode_source_mapping_marker.sql",
    "0043_publish_source_mapping_queue.sql",
    # 수기 사전 — 테이블·match_stage 개정(0044) 위에 쓰기 계약 ⑤(0045)를 얹는다.
    "0044_process_glossary_manual_term.sql",
    "0045_publish_contract_manual_term_surface.sql",
    # 곡 목록 원천 — 프로파일 확장(0046)·자산 테이블(0047) 위에 쓰기 계약 ⑥(0050)을
    # 얹는다.
    "0046_collect_wiki_profile_music_catalog.sql",
    "0047_collect_anime_song.sql",
    # 용어 행 — `glossary_entry` 확장이라 계약 뷰 `v_glossary`가 이 제약 위에서 돈다.
    "0048_process_glossary_term_row.sql",
    # 0049 = delta 묶음 출처에 수집 — 사실 목록 뷰(0203)의 사실 출처·읽기 전용 판정이 그 값을 읽는다.
    "0049_extract_delta_provenance_collected.sql",
    "0050_publish_contract_song_surface.sql",
    # 자문·의심 표면 — 백킹 2종(0053·0054) 위에 계약 뷰(0060)를 얹는다.
    "0053_materialize_semantic_review.sql",
    "0054_extract_entity_suspicion.sql",
    "0060_publish_contract_advisory_surface.sql",
    # 0062 = delta 판 본문 해시 — `v_recall_chunk`(0184)가 delta id(`delta_id_for`)의 끝 성분으로 읽는다.
    "0062_extract_delta_version_body_hash.sql",
    # soft-hide from-status 확장(0023 promote_views 전문 교체) — 재물질화로 draft 강등된 게시본을
    # 내릴 수 있게 한다. 0023 뒤에 와야 교체가 유효하다(번호 오름차순이 그것을 보장).
    "0064_publish_contract_hidden_from_demoted.sql",
    # 작품 등록 표면 — 등록 컬럼(0067, orchestration) 위에 계약 함수(0069, publish)를 얹는다.
    # 매핑 큐 소스 메타(0068, collect)는 개정된 큐 뷰가 읽는 컬럼이다.
    "0067_orchestration_onboarding_config_identifiers.sql",
    "0068_collect_episode_source_mapping_source_meta.sql",
    "0069_publish_contract_registration_surface.sql",
    # 자막 부재 확인 표면 — 백킹 2종(0070 신규 · 0021+0071 파생 상태) 위에 계약 뷰(0072)를 얹는다.
    "0021_subtitle_subtitle_derive_status.sql",
    "0070_subtitle_absence_issue.sql",
    "0071_subtitle_derive_status_recall_signal.sql",
    "0072_publish_contract_subtitle_absence_surface.sql",
    # 소스 진입 링크 — 엔트리 대응(0075) 위에 개정 큐 뷰(0076)를 얹는다.
    "0075_subtitle_source_entry.sql",
    "0076_publish_contract_absence_entry_link.sql",
    # 게시 억제 장부 — 표(0079) 위에 내림 전이 기록·승격 큐 필터(0080)·해제 어휘(0081)가 선다.
    # 0080은 0064를, 0081은 0072를 각각 전문 교체하므로 그 뒤에 와야 한다(번호 오름차순이 보장).
    "0079_publish_view_suppression.sql",
    "0080_publish_contract_hidden_suppression.sql",
    "0081_publish_contract_hide_release_command.sql",
    # 수기 곡 등재의 원천 자동 승격 — 0050 함수 전문 교체(등록 컬럼 0067·설정 표 0025 위에 선다).
    "0082_publish_contract_song_promotion.sql",
    # 등록 철회 — 표시 컬럼(0087, orchestration) 위에 철회 함수와 등록 함수 교체(0088, publish)를
    # 얹는다. 0088은 0069를 전문 교체하므로 그 뒤에 와야 한다.
    "0087_orchestration_onboarding_config_withdrawal.sql",
    "0088_publish_contract_withdrawal_surface.sql",
    # 적재 취소 — `review_command` 확장이라 0022 뒤. 미소화 조회 술어가 이 컬럼을 읽는다.
    "0089_publish_review_command_cancel.sql",
    # 곡 검수 표면 — 자산 표(0047)와 미해석 줄(0090) 위에 계약 뷰(0091)를 얹는다.
    "0090_collect_anime_song_issue.sql",
    # 요약 격리 — 0091의 `v_summary_isolation`이 원천으로 삼으면서 이 목록에 합류했다(0085는 그
    # 전까지 계약 뷰의 원천이 아니라 빠져 있었다 — 이 목록은 계약 뷰 원천 테이블만 담는다).
    "0015_process_reading_summary_isolation.sql",
    "0085_process_reading_summary_isolation_reason.sql",
    "0091_publish_contract_review_surfaces.sql",
    # 곡 해설 — 자산 표(0047) 확장 + 설명 갱신 함수 + 검수 뷰 교체(0091 전문 교체라 그 뒤).
    "0092_collect_anime_song_description.sql",
    # 자막 매핑 통합 표면 — 붙은 매핑(0003 `episode_source_mapping`)·검수 대상(0020)·진입 링크(0075)
    # 셋을 원천으로 삼고, 0069의 소스 매핑 큐를 명령 축 1열 합류로 교체한다(그 뒤에 와야 유효하다).
    "0093_publish_contract_subtitle_mapping_surface.sql",
    # 마스킹 관측 스탬프(0041)·프로즈 영향 해시(0032)·하네스 판정(0024)은 검수 큐 재작성(0100)이
    # 원천으로 삼으면서 이 목록에 합류했다 — 그 전까지는 계약 뷰가 읽지 않던 컬럼·표다.
    "0024_harness_quality_review.sql",
    "0032_materialize_prose_input_hash.sql",
    # 생성 런 trace 스탬프(0039)는 검수 큐·판 목록 뷰(0110)가 읽으면서 원천이 됐다 — 그 전까지는
    # 저장만 있고 계약 뷰가 읽지 않던 컬럼이다.
    "0039_materialize_materialized_view_trace.sql",
    "0041_materialize_materialized_view_masking_stamp.sql",
    # 행위자 이름 전환 — 열 타입·이름과 쓰기 계약 11종을 함께 옮기므로 그 함수들의 직전 정본
    # (0080·0081·0082·0088·0089·0092)보다 뒤여야 한다(번호 오름차순이 보장).
    "0096_publish_contract_actor_name.sql",
    "0097_orchestration_pipeline_job_requested_by.sql",
    "0098_publish_review_command_prior.sql",
    "0099_publish_review_command_instruction.sql",
    "0100_publish_contract_admin_surfaces.sql",
    # 검수 신호 기록부 — 판정 표(0024)·자문 표(0053) 위에 사유 표와 두 표의 확장(0101)이 선다.
    # 두 원천은 위에서 이미 적용됐다(0024는 0100의 원천으로, 0053은 자문 표면 블록에서).
    "0101_materialize_view_review_reason.sql",
    # 검수 큐에 신호 사유 노출 — 사유 표(0101)를 원천으로 검수 큐(0100)를 다시 얹는다.
    "0102_publish_contract_review_reason_exposure.sql",
    # 수기 사전 철회 — 표(0044)에 스탬프 3열을 얹고 등재 함수(0096)·읽기 뷰(0100)를 전문 교체한다.
    # 두 전문 교체가 유효하려면 그 직전 정본보다 뒤여야 한다(번호 오름차순이 보장).
    "0103_publish_manual_term_withdraw.sql",
    # 검수 큐 첫 등장 회차(delta 3표 0010 원천) + 잡 상태 단계별 단위 수. 0023의 글로서리 큐와
    # 0097의 잡 상태를 각각 전문 교체하므로 그 뒤에 와야 한다(번호 오름차순이 보장).
    "0104_publish_contract_queue_context.sql",
    # 정본 관측 노출 — 사유 표(0101)의 종류를 늘리고 그 위에 정본 큐를 세운다. 등재 큐(0023)도
    # 같은 원천을 읽으므로 여기서 다시 얹는다(전문 교체라 0023보다 뒤여야 유효하다).
    "0105_publish_canon_signal_exposure.sql",
    # 잡 취소 요청 — `pipeline_job` 확장(0001)이라 그 뒤고, 계약 뷰는 0097 정의를 전문
    # 교체하므로 0097보다도 뒤여야 한다(번호 오름차순이 보장).
    "0106_orchestration_job_cancel_request.sql",
    # 소비처 없는 자막 매핑 큐 뷰 제거 — 0093이 그 모수를 흡수했다. 0023 뒤여야 지울 대상이 있다
    # (번호 오름차순이 보장).
    # 곡 해설 자동 번역 — anime_song 3열(원문 불변)·describe_song(0096)·곡 검수 뷰(0100) 전문 교체.
    "0107_process_song_description_translation.sql",
    "0108_publish_drop_mapping_queue.sql",
    # 뷰 판(버전) 축 — `materialized_view`(0016) 확장 + 활성 포인터 표. 되돌리기 계약(0110)이 그
    # 위에 서고, 기존 계약 뷰·쓰기 함수도 0110에서 활성 판 기준으로 재정합된다(0100·0102·0105·0096
    # 정의를 전문 교체하므로 그 뒤여야 유효하다 — 번호 오름차순이 보장).
    "0109_materialize_view_version_pointer.sql",
    "0110_publish_contract_view_rollback.sql",
    # 뷰 상태 전이 이력 — 이력 표·포착 트리거(0111)가 `materialized_view`(0016·0109) 위에 서고,
    # 그 위에 계약 뷰와 쓰기 계약 2종의 귀속(0112)이 얹힌다. 0112는 0110의 promote_views·
    # rollback_view를 전문 교체하므로 그 뒤여야 유효하다(번호 오름차순이 보장).
    "0111_materialize_view_status_transition.sql",
    "0112_publish_contract_view_transition.sql",
    # 보강 후보 큐에 후보의 내용 — 백킹은 후보 표(0019)와 회차 메타(0026)뿐이고 둘 다 위에서 이미
    # 적용됐다. 0023의 큐 뷰를 전문 교체하므로 그 뒤에 와야 유효하다(번호 오름차순이 보장).
    "0113_publish_enrichment_candidate_content.sql",
    # 등재 표면을 전체 매핑 테이블로 — 0105의 등재 큐를 내리고 같은 원천(0012 + 0010 + 0101) 위에
    # 검수 표시를 열로 든 뷰를 세운다. 그 셋은 위에서 이미 적용됐다.
    "0114_publish_contract_glossary_surface.sql",
    # 소스 매핑 표면을 매핑 상태 전체로 — 0093의 큐 뷰를 내리고 같은 백킹(0003·0038·0068) 위에
    # 상태 축을 든 뷰를 세운다.
    "0115_publish_contract_source_mapping.sql",
    # 링크 표면 개명 — 0033의 큐 뷰를 내리고 같은 정의를 성격에 맞는 이름으로 다시 세운다.
    "0116_publish_contract_song_link.sql",
    # 캐릭터 이름 2표기 — 신설 표라 선행 의존이 없다(이미지 자산 0007과 별개 표).
    "0117_collect_character_name.sql",
    # 사유의 판 축 — 사유 표(0101)에 판 번호를 얹고 검수·정본 큐(0110 정의)를 그 술어와 함께 다시
    # 세운다. 두 뷰의 전문 교체라 0110보다 뒤여야 유효하다(번호 오름차순이 보장).
    "0119_materialize_view_review_reason_version.sql",
    # 판 목록 뷰 본문 합류 — 0110 정의 말미 1열(되돌리기 판단 재료).
    "0120_publish_view_versions_payload.sql",
    # 등재 철회 — `glossary_entry`(0012)에 스탬프 3열을 얹고 등재 표면(0114)을 전문 교체한다.
    # 전문 교체가 유효하려면 그 직전 정본보다 뒤여야 한다(번호 오름차순이 보장).
    "0121_publish_glossary_entry_withdraw.sql",
    # 검수 단계의 판 선택 — 전이 원인 어휘(0111 CHECK)와 포착 트리거를 넓히고 그 위에 계약 함수를
    # 세운다. 0111 뒤여야 고칠 대상이 있고, 억제 장부(0079)·판 목록 뷰(0110·0120)를 읽으므로
    # 그 셋보다도 뒤여야 한다(번호 오름차순이 보장).
    "0122_publish_contract_view_selection.sql",
    # 잡 상태 무판정 스칼라 노출 — 잡 상태 뷰(0106 정의)의 전문 교체(말미 열 추가)라 그 뒤여야 한다.
    "0123_orchestration_job_status_scalar_exposure.sql",
    # 등재 이전 표기 이력 노출 — 등재 표면(0121 정의)의 전문 교체(말미 1열)라 그 뒤여야 한다.
    "0124_publish_glossary_superseded_exposure.sql",
    # 작품 단위 실행 진행 요약 — 신설 뷰(pipeline_job 0001 집계)라 선행 의존은 0001뿐.
    "0125_orchestration_anime_job_progress.sql",
    # 곡 해설 축 폐기 — describe_song DROP·곡 검수 뷰 재창조(해설 열 제거)·저장 열 드롭.
    # 해설 열을 만든 0092·0107보다 뒤여야 드롭 대상이 실재한다(번호 오름차순이 보장).
    "0126_publish_song_description_retire.sql",
    # 0125가 세운 작품 진행 요약 뷰에 부여를 더한다(신설 객체는 일괄 부여가 소급되지 않는다).
    "0127_orchestration_anime_job_progress_grant.sql",
    # 등록의 위키 진입점 정규화 — 붙여 넣은 주소에서 호스트를 벗겨 낸다(전문 교체).
    "0128_publish_register_wiki_entrypoint_normalize.sql",
    # 작품의 시즌 구성 표면(처리된 회차 모수) — 어드민이 raw 축을 훑지 않게.
    "0129_collect_anime_season_axis.sql",
    # 자막 파일 주소 직접 매핑 — 소스 목록에 없는 파일을 사람이 회차에 매단다.
    "0130_subtitle_manual_file_url.sql",
    # 카드 ↔ 사실 대응 — 어드민 값 교정이 화면의 카드 하나를 지목하는 읽기 축.
    "0131_materialize_view_card_target.sql",
    # 곡 원천 어휘에 회차 인포박스 — 사람이 음악 페이지를 먼저 등록하지 않아도 되게.
    "0132_collect_music_source_episode_infobox.sql",
    # 등록 계약도 그 어휘를 받는다(표만 넓히면 어드민이 새 원천을 고를 수 없다).
    "0133_publish_register_music_source_episode_infobox.sql",
    # 「사람이 직접 고친 판」 표시 — 판 축에 열 하나(0134)와 그 노출(0135).
    "0134_materialize_view_admin_edited.sql",
    "0135_publish_view_admin_edited_exposure.sql",
    # 어드민 실제 계정(`admin_api`) 부여 + 기본 권한 — 0184 권한 시험이 「어드민 유지」(케이스 26·27)를
    # 이 부여 위에서 본다(role이 없으면 NOTICE만 내고 건너뛴다).
    "0136_publish_contract_grant_admin_api.sql",
    # 표기 치환 좁히기의 누적 근거 — 판 축에 열 하나(0137). 선행 의존은 0016·0109뿐이다.
    "0137_materialize_view_prefix_grounding.sql",
    # 프로즈 해시 정의 세대 — 성분 교체 릴리스의 전면 재채점 차단(0138). 선행 의존은 0016뿐이다.
    "0138_materialize_view_prose_hash_epoch.sql",
    # 압축 카드 본문 지문 — 재사용 행 소실·본문 교체 트리거의 대조 축(0139). 선행 의존은 0016뿐이다.
    "0139_materialize_view_compaction_body.sql",
    # 판별 ② 1패스 지문 — core 조립 앞에서 「달라졌다」를 끝내는 축(0140). 선행 의존은 0016뿐이다.
    "0140_materialize_view_prefix_pass1.sql",
    # 판정 기록에 심판 무판정을 별도 정지 사유로 세운다(0141) — 0024 CHECK 두 개를 교체하므로
    # 그 뒤여야 유효하다(번호 오름차순이 보장).
    "0141_harness_quality_review_judge_unavailable.sql",
    # 하네스 정지 사유의 행 스탬프 — 판 축(0016)에 열 하나 + 기록부(0024) 역채움이라 그 뒤여야 한다.
    "0143_materialize_view_harness_stop_reason.sql",
    # v_job_status 단계 어휘에 translate 편입(EN-first 노드 분리) — 0123 전문 교체라 그 뒤여야 한다.
    "0145_orchestration_job_status_translate_stage.sql",
    # 검수 큐의 하네스 판정 결합 수선 — 판정·정지 사유는 행 스탬프(0143)에서, 지적은 기록 형태와
    # 같은 복합 키 조인에서. 0135 전문 교체 + 0143 컬럼 참조라 둘 다보다 뒤여야 한다.
    "0148_publish_review_queue_quality_join.sql",
    # 사유 종류에 채점 자문(advisory_score) 편입 — 0105가 세운 CHECK의 교체라 그 뒤여야 한다.
    "0149_materialize_view_review_reason_advisory.sql",
    # 단위 실행 진단 열 — 스텝 표(0002)에 JSONB 한 칸이라 그 뒤여야 한다.
    "0150_orchestration_step_state_detail.sql",
    # 채점 상한 스탬프 — 0018 확장이라 그 뒤면 된다(0160과 함께 채점 표를 정본 모양으로 맞춘다).
    "0151_subtitle_reliability_score_cap_stamp.sql",
    # 출연 게이트 관측 행 — 0167이 이 표에 열을 얹으므로 그 앞이어야 한다.
    "0152_materialize_cast_gate_outcome.sql",
    # 판정 기록에 수리 불가 종결(unrepairable) 편입 — 0141이 세운 CHECK의 교체라 그 뒤여야 한다.
    "0153_harness_quality_review_unrepairable.sql",
    # 뷰 행 스탬프 CHECK에 unrepairable 가산 — 0143이 세운 CHECK의 교체라 그 뒤여야 한다.
    "0154_materialize_view_stop_reason_unrepairable.sql",
    # 기계 승계 표식(raw 전용) — 판 축(0016)에 열 하나라 그 뒤여야 한다.
    "0155_materialize_view_succession_from_source.sql",
    # promote_views 동반 승인(KO 승인 → EN 형제 자동 전이) — 0112 전문 교체라 그 뒤여야 한다.
    "0156_publish_promote_views_companion_approval.sql",
    # promote_views 검역 해제의 delta 축 동반 해제 — 0156 전문 교체라 그 뒤여야 한다.
    "0157_publish_promote_views_delta_release.sql",
    # 검수 큐 누출 근거의 사실 번역 열 가산 — 0148 전문 교체라 그 뒤여야 한다.
    "0158_publish_review_queue_bleed_evidence_facts.sql",
    # 번역 행에 원어 형제 판정·지적 가산 — 0158 전문 교체라 그 뒤여야 한다.
    "0159_publish_review_queue_source_findings.sql",
    # 환각 지목 인용 — 0018 확장. 사실 목록 뷰(0203)가 `hallucination_claims`로 싣는다.
    "0160_subtitle_reliability_hallucination_claims.sql",
    # 검수 작업대에 환각 자문 열 가산 — 0159 전문 교체라 그 뒤여야 한다. 인용의 원천 열(0160,
    # reliability_score 가산)은 이 선별 목록에 없는 표라 여기 안 싣는다 — 자문 열은 사유 표
    # (view_review_reason.detail)만 조인하므로 뷰 성립에 그 표가 필요 없다.
    "0161_publish_review_queue_advisory_columns.sql",
    # 곡 검수 뷰 개정 3연 — 0126 전문 재창조 뒤여야 한다. 0162가 결합 키(song_key — 활성 delta
    # 조인)·행 키(row_key)를 동봉하고, 0163이 재확인 함수(+ song_link 확인자 열), 0164가 해소된
    # 미해석 줄 낙하 술어를 얹는다(FDH-141 SD-8·SD-10).
    "0162_publish_contract_song_review_queue_keys.sql",
    "0163_publish_contract_song_link_verification.sql",
    "0164_publish_contract_song_review_queue_resolved_issues.sql",
    "0165_process_name_exposure_policy_readings.sql",
    # 등록 함수 전문 교체(한 시즌에 AniList 항목 여럿) — 0133 정의 뒤여야 한다.
    "0166_publish_register_multi_media_per_season.sql",
    "0167_materialize_cast_gate_outcome_unmatched.sql",
    # 용어 행 등장 회차 — 등재 표면(0124 정의)의 첫 등장 산출식을 COALESCE로 보강하므로 그 뒤여야 한다.
    "0168_process_glossary_entry_first_episode.sql",
    "0169_extract_delta_usage_mark.sql",
    # 병합 간선·이름 분류 — 0008 entity 확장이라 그 뒤면 된다.
    "0171_extract_entity_identity.sql",
    # 글로서리 인물 행의 로스터 연결·은퇴 표기 열 — 산출 upsert가 쓴다.
    "0172_process_glossary_entry_roster_link.sql",
    # 등재 표면 첫 등장의 병합 무리 집계 — 0168 정의 뒤, 0171 간선 열 뒤여야 한다.
    "0173_publish_glossary_merged_first_appearance.sql",
    "0174_process_name_exposure_policy_masking_basis.sql",
    # 병합·이름 분류 반영 표식 — 0152 표 확장.
    "0175_materialize_cast_gate_outcome_registry_digest.sql",
    # 뷰 제조 기록·심판 입력 지문·수리 보존 — 뷰 표 확장.
    "0176_materialize_view_build_recipe.sql",
    # 챗봇 근거 뷰 3종 + `chatbot_api` 부여 + 계약 함수 PUBLIC 실행 회수(FDH-254). 원천 0003·0010·
    # 0011·0012·0026·0062·0121과 회수 대상 계약 함수 전부보다 뒤여야 한다(번호 오름차순이 보장).
    "0184_publish_contract_recall_views.sql",
    # 0184 부여 블록 재실행(FDH-254) — 운영에서 0184가 계정 생성 전에 적용돼 건너뛴 `chatbot_api`
    # 부여. 0184 뒤여야 한다(번호 오름차순이 보장). 계정이 먼저 있으면 바꾸는 것이 없다.
    "0185_publish_contract_recall_views_grant.sql",
    # 작품 단위 자막 사용 — 등록 열(0187, orchestration) 위에 등록 함수 시그니처 교체·읽기 뷰 열 가산
    # (0188, publish). 0188은 0166 정의를 떨어뜨리고 다시 세우므로 그 뒤여야 한다.
    "0187_orchestration_onboarding_config_use_subtitle.sql",
    "0188_publish_register_use_subtitle.sql",
    # 회차 줄거리 원천 판정 장부(0189)와 사유 어휘 확장(0193) — 시즌 구성 표면(0196)이 자막 원천 판정을
    # 모수 조건으로 읽는다.
    "0189_collect_episode_plot_basis.sql",
    # 자막 줄거리 판·문장 — 사실 근거 뷰(0203)가 자막 원천 사실의 인용 문장을 읽는다.
    "0191_subtitle_synopsis.sql",
    # 단계 어휘에 자막 줄거리 편입 — 0145 정의 전문 교체라 그 뒤여야 한다.
    "0192_orchestration_job_status_synopsis_stage.sql",
    "0193_collect_episode_plot_basis_forced_reason.sql",
    # `chatbot_api`에 `public` USAGE(FDH-254, yris-chatbot-api#10) — 운영은 PUBLIC USAGE가 없어 pgvector
    # 타입 이름을 못 찾았다. 기본 PG는 PUBLIC USAGE가 있어 적용해도 보이는 동작이 같다.
    "0194_publish_recall_public_schema_usage.sql",
    # 카드 출처 곁표 + 카드 지목 뷰 말미 `sources` 1열 — 0131 정의 전문 교체라 그 뒤여야 한다.
    "0195_materialize_view_card_source.sql",
    # 시즌 구성 표면 모수에 자막 원천 회차 가산 — 0129 전문 교체에 0189 표 참조라 둘 다보다 뒤여야 한다.
    "0196_collect_anime_season_axis_subtitle_basis.sql",
    # 잡 유형에 사실만 반영 — 0001의 인라인 CHECK를 정의로 찾아 바꾸므로 0001 뒤면 된다.
    "0198_orchestration_pipeline_job_fact_apply.sql",
    # delta 원천 판·인용 문장 지문 — 0010 확장이라 그 뒤. 근거 뷰(0203)가 이 열을 읽는다.
    "0199_extract_delta_source_ref.sql",
    # 다시 만들어질 뷰 기록 — 신설 표. 다시 만들어질 뷰 계약 뷰·검수 큐 두 열(0203)이 원천으로 삼는다.
    "0200_materialize_view_rebuild_pending.sql",
    # 사실 필드 규칙 표 + 계약 뷰 — 선행 의존 없음(신설 표).
    "0201_materialize_delta_field_rule.sql",
    # delta_correct 적재 형태 검사 + 소화 실패 열 — 0099 적재 함수의 같은 시그니처 교체와 0100 활동 기록
    # 뷰의 말미 두 열이라 둘보다 뒤여야 한다(번호 오름차순이 보장).
    "0202_publish_review_command_delta_shape.sql",
    # 사실 목록 계약 뷰 4종 + 검수 큐 두 열 — 원천 0006·0018·0049·0151·0160·0191·0199·0200과 0161 정의
    # 전문 교체라 그 전부보다 뒤여야 한다(번호 오름차순이 보장).
    "0203_publish_contract_fact_list_views.sql",
    # 회차 지정 — 등록 열 두 칸(0205, orchestration) 위에 등록 함수 시그니처 교체·읽기 뷰 열 가산(0206,
    # publish)과 회차별 원천 표면(0207 — 0189 표 참조). 0206은 0188 정의를 떨어뜨리고 다시 세우므로 그 뒤다.
    "0205_orchestration_onboarding_config_subtitle_basis.sql",
    "0206_publish_register_subtitle_basis.sql",
    "0207_collect_episode_plot_basis_view.sql",
    # 공개 회차 교정 — 정책 줄 묶음 키(0208)·변경 기록(0209)·다시 만들 뷰 기록(0210) 위에 계약 함수·뷰
    # (0211). 0211은 0203의 다시 만들어질 뷰·검수 큐 정의를 전문 교체하므로 그 뒤다.
    "0208_process_name_exposure_policy_group_key.sql",
    "0209_process_name_reveal_change.sql",
    "0210_materialize_name_reveal_rebuild_pending.sql",
    "0211_publish_contract_name_reveal.sql",
    # 등장인물 정체 검수(FDH-355) — 계약 뷰(0215)가 출연 목록(0146)·초상 행(0007)·출연 지정(0212)·사람이 정한
    # 초상 공개 회차(0213)·인물별 대조 결과(0214)를 읽는다. 0215는 적재·취소 함수를 0202 위로 전문 교체한다.
    "0007_collect_asset.sql",
    "0146_collect_character_cast.sql",
    "0212_extract_entity_cast_designation.sql",
    "0213_collect_portrait_reveal_override.sql",
    "0214_materialize_cast_gate_entity.sql",
    "0215_publish_contract_character_identity.sql",
    # 회차 기준 나누기(FDH-355) — 규칙 표(0216)와 적재·취소 함수·인물 뷰 재정의(0217).
    "0216_extract_entity_split.sql",
    "0217_publish_contract_character_split.sql",
    # 공백 집합의 수직 탭(0218) — 설치된 함수의 `\f\v`를 `\f\x0b`로 다시 만들고 곡 제목 제약을 고친다. 모든
    # 함수 정의 뒤에 둔다(지금 설치된 정의를 고친다).
    "0218_publish_vertical_tab_whitespace.sql",
)

# 테스트 간 자기 격리를 위해 픽스처가 떨어뜨리는 테이블(위 목록이 만드는 것 전부 — 잔존 행이
# 다음 테스트의 pkey 충돌이 된다). 0003은 `episode_axis_exclusion`·`episode_source_mapping`도 만든다.
DROP_TABLES = (
    "delta_field_rule",
    # 공개 회차 교정 — 정책 줄·변경 기록(번호 열)·다시 만들 뷰 기록이 남으면 다음 테스트의 묶음·번호가 섞인다.
    "name_exposure_policy",
    "name_reveal_change",
    "name_reveal_rebuild_pending",
    # 자막 줄거리 문장은 판 행을 외래 키로 물어 자식부터 떨어뜨린다(0191).
    "subtitle_synopsis_sentence",
    "subtitle_synopsis",
    "reliability_score",
    "source_chunk",
    "view_rebuild_pending",
    "subtitle_fact",
    # 카드 출처 곁표(0195) — 남으면 다음 테스트의 카드 자리가 pkey 충돌한다.
    "materialized_view_card_source",
    # 챗봇 근거 뷰의 청크 원천(0011) — 남으면 다음 테스트의 청크 키가 pkey 충돌한다.
    "embedding",
    "delta_fact",
    "delta_version",
    "delta_active_pointer",
    "quality_review",
    "review_command",
    "view_suppression",
    # 되돌림 장부·활성 포인터 — 뷰 행과 같은 4튜플을 쓰므로 남으면 다음 테스트의 판 축이 섞인다
    # (포인터가 남은 채 뷰가 지워지면 그 뷰의 계약 표면이 통째로 0행이 된다).
    "view_rollback",
    # 전이 이력이 남으면 다음 테스트가 지난 테스트의 사건까지 센다(추가 전용이라 DELETE로는
    # 비울 수 없다 — 표를 떨어뜨리는 것이 유일한 초기화다).
    "view_status_transition",
    "materialized_view_active",
    "cast_gate_outcome",
    # 등장인물 정체 검수 — 인물별 대조 결과·사람 값·출연 목록·초상 행이 남으면 다음 테스트의 짝·신호가 섞인다.
    "cast_gate_entity",
    "portrait_reveal_override",
    "character_cast",
    "asset_character_image",
    "asset_episode_title",
    "view_review_reason",
    "semantic_review",
    "entity_suspicion",
    "entity_split",
    "entity_name",
    "entity",
    "glossary_manual_term",
    "character_name",
    "anime_song",
    "anime_song_issue",
    "reading_summary_isolation",
    "wiki_profile",
    "materialized_view",
    "glossary_entry",
    "enrichment_candidate",
    "subtitle_mapping_issue",
    "subtitle_absence_issue",
    "subtitle_source_entry",
    "subtitle_derive_status",
    "anime_meta_episode",
    "anime_meta",
    "song_link",
    "episode_axis",
    "episode_axis_exclusion",
    # 줄거리 원천 판정(0189) — 회차 축과 같은 좌표라 남으면 다음 테스트의 시즌 구성 모수가 섞인다.
    "episode_plot_basis",
    "episode_source_mapping",
    "onboarding_config",
    "pipeline_step_state",
    "pipeline_job",
)
