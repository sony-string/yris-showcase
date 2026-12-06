"""계약 enum 어휘 + 코드 레이어 검증 — 이 슬라이스가 정본 소유(전역 확정).

enum류는 `TEXT + CHECK`(PG enum 타입 대신 — 확장 용이) + **코드 레이어 검증 병행**(공통 타입
규약 · 전역 확정). CHECK에만 맡기지 않고 여기서도 허용값을 강제한다 — 계약 표면의
소비자(admin-api DTO)가 이 값 집합을 기준으로 삼는다.

명명 규율: `signal_*`/`condition_*`는 **풀네임**(약어 금지 — 이 슬라이스 계약 컬럼이 정본).
`boundary_n` = 스포일러 경계(as-of-N — `episode_n` 금지).
"""

from __future__ import annotations

import re
from typing import Final, NamedTuple, NoReturn

# ── 뷰 상태(v_review_queue.status · 전이 정본) ─────────────
VIEW_STATUSES: Final = ("draft", "validated", "approved", "published", "hidden")

# ── 뷰 상태 전이 원인 어휘(view_status_transition.cause — CHECK 병행) ────
# 상태 이름은 「어디에 도착했나」만 말한다. 같은 착지가 서로 다른 사건에서 오므로 원인이 따로
# 필요하다: `draft → validated`는 파이프라인 clean 전이(`validate`)일 수도 사람의 검역 해제
# (`quarantine_release`)일 수도 있고, `→ published`는 승격 마킹(`publish`)일 수도 되돌리기
# (`rollback`)일 수도 있다.
VIEW_TRANSITION_CAUSES: Final = (
    "materialize",  # 그 뷰의 첫 판이 앉았다
    "rematerialize",  # 재물질화가 새 판을 얹었다(직전 판이 있는 신설)
    "validate",  # 파이프라인 clean 전이(게이트 통과 + 검역 무플래그)
    "succession",  # 재물질화 뷰의 승계 판정 적용
    "quarantine_release",  # 사람이 검역을 풀었다
    "approve",  # 어드민 일괄 승인
    "publish",  # 게시 마킹(승격 워커)
    "hide",  # 내림(억제 장부와 같은 순간)
    "demote",  # 반려 강등
    "rollback",  # 되돌리기 — 지금 나가는 판이 이 판으로 바뀌었다
    # 검수 단계의 판 선택 — 지금 나가는 판이 이 판으로 바뀌었다는 점은 되돌리기와 같지만 게시
    # 상태를 만들지 않는다(고른 판의 검수 상태 그대로). 두 사건을 한 코드로 뭉개면 감사가
    # 「이 판은 나갔던 판인가」를 이력에서 물을 수 없다.
    "select",
    "unattributed",  # 원인 미신고(아래 주석)
)

# 파이프라인 자동 전이의 행위자 이름. 사람 이름 축과 같은 열에 앉으므로 화면이 조인 없이 그대로
# 렌더한다 — 「사람이 아니었다」가 빈 값이 아니라 이름 하나로 읽힌다.
PIPELINE_ACTOR: Final = "pipeline"

# 원인 미신고 센티넬. 위장이 아니라 **드러냄**이다: 신고 없는 전이가 실재한다는 사실 자체가 배선
# 공백의 신호이고, 빈 값으로 두면 그 공백이 화면에서 「원인 없음」과 구분되지 않는다
# (v_job_status의 `invalid` 센티넬과 같은 규율).
TRANSITION_CAUSE_UNATTRIBUTED: Final = "unattributed"

# 어드민 상태 전이 계약(promote_views)의 target_status → 원인 코드. SQL 함수의 CASE와 같은 표다
# (두 벌이 갈리면 같은 명령이 어댑터마다 다른 원인으로 이력에 남는다).
PROMOTE_TRANSITION_CAUSES: Final[dict[str, str]] = {
    "approved": "approve",
    "validated": "quarantine_release",
    "published": "publish",
    "hidden": "hide",
    "draft": "demote",
}

# ── 지원 언어(en+ko) ────────────────────────────
LANGS: Final = ("en", "ko")

# ── 블록 enum 10종(문면 그대로 · 정본) ─
# 순서·값은 line 75 verbatim. 작품은 이 중 선택 집합만 사용(onboarding_config).
BLOCK_TYPES: Final = (
    "episode-summary",
    "character-graph",
    "season-summary",
    "clue-board",
    "timeline",
    "music-releases",
    "world-memo",
    "battle-record",
    "deduction-board",
    "ability-table",
)

# ── 소스 토글 어휘 2종(작품 등록 파라미터 · RunTask 잡 단위 덮어쓰기 공통) ─
# 끌 수 있는 것만 어휘에 둔다: 자막 수집(subs)과 캐릭터 이미지 수집(anilist_image) 둘이다.
# 음악 검색 채널(Spotify)은 링크 후보를 찾는 검색 경로라 콘텐츠 축이 아니고, 위키 음악 카탈로그는
# 표가 없는 위키에서 어차피 공집합이라 끌 대상이 아니다 — 어휘에 두면 어드민 화면에 아무것도
# 끄지 못하는 스위치가 생긴다.
SOURCE_TOGGLES: Final = ("subs", "anilist_image")

# ── 삽입곡 원천 선언 어휘(등록 파라미터 — 소스 토글과 다른 축) ────────────
# 토글은 「이 수집 채널을 끌 수 있다」는 정지 스위치고, 이 값은 「이 작품에 곡 목록 원천이
# 실재한다」는 등록 선언이다. 삽입곡 블록은 이 값이 `none`이 아닌 작품에서만 고를 수 있다.
# 참·거짓이 아니라 어휘인 이유는 원천이 갈아 끼워지기 때문이다 — 전용 API로 바뀌면 값을 하나
# 더하는 것으로 끝난다. 어휘 정본은 `orchestration.block_prereq`이고 여기서 다시 선언하지 않는다.

# ── 잡 상태·타입(v_job_status · job.py와 정합) ────────────────
JOB_STATUSES: Final = ("queued", "running", "succeeded", "failed", "canceled")

# 끝난 잡의 상태 3종. 취소 요청처럼 「도는 잡에만 서는 판정」이 늦었는지를 이 집합으로 가른다 —
# 종단 어휘가 호출부마다 다시 적히면 상태가 늘 때 한 곳만 고쳐지고 나머지는 조용히 낡는다.
TERMINAL_JOB_STATUSES: Final = ("succeeded", "failed", "canceled")

# job_type: onboarding|incremental|fact_apply가 write 계약(RunTask 파라미터·pipeline_job).
JOB_TYPES: Final = ("onboarding", "incremental", "fact_apply")

# v_job_status.job_type read-side 센티넬(오케스트레이터 확정): job_type=NULL인 검증실패 종단 행
# (케이스 18 — job_type 누락/무효 + 유효 anime_id)을 COALESCE로 노출할 값. **read 전용** —
# write 경로(RunTask·pipeline_job)엔 절대 나타나지 않는다. "타입 무효 제출"의 자기서술.
JOB_TYPE_INVALID_SENTINEL: Final = "invalid"
# admin-api 읽기 DTO가 관용해야 하는 v_job_status.job_type 값 집합(4값).
JOB_TYPES_READ: Final = (*JOB_TYPES, JOB_TYPE_INVALID_SENTINEL)

# ── current_stage(dag.py "collect..materialize|done" 어휘) ──
# 러너는 materialize 후 done 직행 — publish 단계값 없음.
STAGES: Final = (
    "collect",
    "mapping_validate",
    "subtitle_derive",
    "subtitle_synopsis",
    "extract",
    "reconcile",
    "score",
    "enrich",
    "process",
    "materialize",
    "translate",
)
STAGE_DONE: Final = "done"
CURRENT_STAGES: Final = (*STAGES, STAGE_DONE)

# stage_states 원소 status(pending|running|done|failed, 격리는 상태 아님).
STAGE_STATE_STATUSES: Final = ("pending", "running", "done", "failed")

# ── 위험 신호 6종(v_review_queue · 스탬프 정본) ─
# 풀네임 계약(약어 금지). false 6개 전부 = clean(회차 일괄 승인 대상).
RISK_SIGNALS: Final = (
    "signal_forward_bleed",  # ① forward-bleed 검역(유일한 사람-필수 해제 — 승인 가드)
    "signal_harness",  # ② 하네스 needs-human/fail
    "signal_enriched_auto",  # ③ enriched-auto delta 포함(자동 promote 사후 확인)
    "signal_name_auto",  # ④ 이름 자동 활성/글로서리 LLM-표기
    "signal_masking_fallback",  # ⑤ 마스킹 폴백 발생
    "signal_isolation",  # ⑥ 격리 이력(과거 게시 제외+큐 적재 이력)
)

# ── 글로서리(v_glossary) ──────────────────
# 자동 산출 축은 2종이다 — `manual`(수기 교정분)은 검수 표시(`needs_review`)를 켜지 않고 백킹
# 테이블(0031 CHECK)에만 존재하던 값이었다. 표면이 등재 전체를 싣게 된 뒤로는 그 행도 뷰에 그대로
# 뜨므로, 계약 소비자 DTO가 관용해야 하는 값은 GLOSSARY_PROVENANCES_READ다.
GLOSSARY_PROVENANCES: Final = ("exact-match", "llm-generated")
GLOSSARY_PROVENANCE_MANUAL: Final = "manual"
GLOSSARY_PROVENANCES_READ: Final = (*GLOSSARY_PROVENANCES, GLOSSARY_PROVENANCE_MANUAL)
# match_stage 6종(0044 CHECK·`pipeline.process.models.MatchStage`와 같은 어휘 — 3곳 일치가 계약).
# 비인물 2종 신설: `semantic` = LLM 의미역(음차 버킷 오염 제거 — MON-5 승급률 축) ·
# `manual-dict` = 수기 사전 등재 표기(결정적 — provenance는 `exact-match`).
GLOSSARY_MATCH_STAGES: Final = (
    "exact-key",
    "fuzzy",
    "llm-judge",
    "transliteration",
    "semantic",
    "manual-dict",
)

# ── 작품·회차 메타(v_anime_meta · 쓰기 계약 ④) ────────
# provenance 2종 — 수기 우선(재수집 비덮어쓰기)의 판별 축.
META_PROVENANCES: Final = ("collected", "manual")
# 쓰기 계약 ④ field enum 3종. `episode_*`는 episode_ordinal 필수(검증).
META_CORRECTION_FIELDS: Final = ("title_ko", "episode_title_ko", "episode_title_en")
META_EPISODE_CORRECTION_FIELDS: Final = ("episode_title_ko", "episode_title_en")

# ── 삽입곡 링크(v_song_link) ────────────────────
LINK_PLATFORMS: Final = ("youtube", "spotify")
# 상태 6종(0027 + 0030 확장 — manual_pending ·/7 removed).
LINK_STATUSES: Final = (
    "candidate",
    "approved",
    "rejected",
    "manual",
    "manual_pending",
    "removed",
)
# 게시 자산화 자격 = 승인·수기("승인·수기 링크만 게시 자산"). 곡·플랫폼당 ≤ 1행.
LINK_PUBLISHABLE_STATUSES: Final = frozenset({"approved", "manual"})
# verify_state 3종(판정식 정본은, 뷰는 같은 식을 소비.).
LINK_VERIFY_STATES: Final = ("ok", "due", "failed")

# ── 매핑 상태 2종(v_subtitle_mapping·v_source_mapping의 mapping_state) ──────────────
# 두 매핑 표면은 대기 목록이 아니라 매핑 상태 전체라, 갈래를 값으로 읽는다. 값은 「붙었나 / 아직 못
# 붙였나」 두 가지뿐이고, **차단 의미는 `review_required`에만** 붙는다(붙은 행은 보여 줄 사실이지
# 처리할 일이 아니다). 누가 붙였는지(파서/어드민)는 같은 질문이 아니라 별도 축이라 별도 컬럼이다 —
# 한 enum에 섞으면 소비자가 갈래를 셋으로 다뤄야 하고 「미처리 건수」 집계가 그만큼 갈린다.
# 어휘를 축마다 따로 두지 않는다: 두 표면을 나란히 소비하는 화면이 같은 갈래를 다른 말로 읽으면
# 상태 배지가 축마다 갈린다.
MAPPING_STATES: Final = ("auto_mapped", "review_required")
# 붙은 매핑을 누가 붙였나(백킹 `episode_source_mapping.provenance`와 같은 어휘). 검수 대상 행은
# 아직 아무도 안 붙였으므로 값이 없다(NULL). 재검수 판단이 여기서 갈린다 — 어드민 확정분은 다시
# 물을 대상이 아니고, 파서 결과는 소스 파일 이름이 바뀌면 다시 볼 값이다.
MAPPING_CHANNELS: Final = ("auto", "manual")

# ── review_command 유형 enum 11종(문면 + 확정분) ─
# 링크 2종(`song_link_confirm|reject`)은 확정분 — 소화는.
# `source_mapping_correct`는 확정분 — 소스 매핑(TMDB 등) 미해소분의 통산화 확정, 소화는 collect.
# ⚠️ `mapping_correct`(자막)와 **별개 유형**이다: target_key 형태·소화 슬라이스·백킹 테이블이 다르다.
# `soft_hide_release`는 내림의 반대 방향이다 — 게시 억제를 거두는 어드민 명시 명령(같은 4튜플이
# 대상이고 교정할 값이 없다). 내림과 해제가 한 어휘에 나란히 있어야 게시 판단의 양방향이 같은
# 장부에서 읽힌다.
COMMAND_TYPES: Final = (
    "block_regen",
    "delta_correct",
    "soft_hide",
    "soft_hide_release",
    "retranslate",
    "glossary_correct",
    "enrich_promote",
    "enrich_reject",
    "mapping_correct",
    "song_link_confirm",
    "song_link_reject",
    "source_mapping_correct",
    "subtitle_absence_confirm",
    # 등장인물 결정 6종(FDH-355) — 어드민 등장인물 탭이 적재한다. 계열(`IDENTITY_COMMAND_FAMILIES`)마다
    # 결정과 그 해제가 짝이다.
    "entity_merge",
    "entity_unmerge",
    "cast_designate",
    "cast_designate_clear",
    "portrait_reveal",
    "portrait_reveal_clear",
    # 회차 기준 나누기(FDH-355 SPEC-split) — 기준 회차부터 그 엔티티 이름의 사실을 새 인물로 보낸다.
    "entity_split",
    "entity_split_clear",
)

# ── 등장인물 결정 6종(FDH-355 — 결정을 검수 명령으로 넘긴다, PRD SD-10) ─────────
# 계열 = 한 대상에 반영 대기 결정이 하나만 설 수 있는 묶음(PRD SD-9). 묶음·나누기 계열은 엔티티, 출연 지정
# 계열은 대표 엔티티, 초상 계열은 (작품, AniList 캐릭터 번호)가 대상이다.
IDENTITY_COMMAND_FAMILIES: Final[dict[str, tuple[str, str]]] = {
    "entity_merge": ("entity_merge", "entity_unmerge"),
    "entity_unmerge": ("entity_merge", "entity_unmerge"),
    "cast_designate": ("cast_designate", "cast_designate_clear"),
    "cast_designate_clear": ("cast_designate", "cast_designate_clear"),
    "portrait_reveal": ("portrait_reveal", "portrait_reveal_clear"),
    "portrait_reveal_clear": ("portrait_reveal", "portrait_reveal_clear"),
    "entity_split": ("entity_split", "entity_split_clear"),
    "entity_split_clear": ("entity_split", "entity_split_clear"),
}
IDENTITY_COMMAND_TYPES: Final = tuple(IDENTITY_COMMAND_FAMILIES)
# 거절 문구 머리말 3종(SQL 적재 함수 0215와 같은 문자열) — 어드민이 머리말 하나로 응답 코드를 고른다.
IDENTITY_SHAPE_PREFIX: Final = "등장인물 결정 형태 위반:"
IDENTITY_PENDING_PREFIX: Final = "등장인물 결정 대기 중:"
IDENTITY_REJECT_PREFIX: Final = "등장인물 결정 거부:"
# 출연 목록 지정의 「해당 없음」 — 무매칭으로 고정한다(초상 없이 노드 유지, PRD SD-5).
CAST_DESIGNATION_NONE: Final = "none"
_CHARACTER_ID_PATTERN: Final = re.compile(r"[0-9]+:character:.+")
_CAST_ID_PATTERN: Final = re.compile(r"[0-9]+")
_INT4_MAX_VALUE: Final = 2_147_483_647
# 해제 4종 — 고칠 값이 없어 correction을 갖지 않는다.
_IDENTITY_CLEARS: Final = (
    "entity_unmerge",
    "cast_designate_clear",
    "portrait_reveal_clear",
    "entity_split_clear",
)

# command_type별 target_key 필수 키(문면 그대로 — 호출 형식 계약 고정).
# 값은 **허용 형태의 목록**이다: `song_link_confirm`만 두 형태(후보 승인 / 수기 신규)를 갖고,
# 나머지는 형태가 하나다(1원소 목록). 목록 중 **정확히 하나**를 만족해야 통과한다.
_VIEW_TUPLE_KEYS: Final = ("anime_id", "boundary_n", "lang", "block_type")
_LINK_ID_KEYS: Final = ("link_id",)
_LINK_MANUAL_KEYS: Final = ("anime_id", "song_key", "platform")
COMMAND_TARGET_KEY_FIELDS: Final[dict[str, tuple[tuple[str, ...], ...]]] = {
    "block_regen": (_VIEW_TUPLE_KEYS,),
    "delta_correct": (_VIEW_TUPLE_KEYS,),
    "retranslate": (_VIEW_TUPLE_KEYS,),
    "soft_hide": (_VIEW_TUPLE_KEYS,),
    "soft_hide_release": (_VIEW_TUPLE_KEYS,),
    "glossary_correct": (("entity_id", "lang"),),
    "enrich_promote": (("candidate_id",),),
    "enrich_reject": (("candidate_id",),),
    "mapping_correct": (("anime_id", "source", "entry", "file"),),
    # 소스측 식별이 (엔트리,파일) 2값이 아니라 `source_key` 1값이다(TMDB는 `s{시즌}e{번호}`).
    "source_mapping_correct": (("anime_id", "source", "source_key"),),
    # 자막 부재 확정은 파일이 아니라 **회차**를 가리킨다 — 확정 대상이 「이 파일이 몇 화인가」가
    # 아니라 「이 회차엔 파일이 없다」라서 매핑 교정과 키 형태가 다르다.
    "subtitle_absence_confirm": (("anime_id", "source", "episode_ordinal"),),
    # 후보 승인 `{link_id}` 또는 수기 신규 `{anime_id, song_key, platform}`(링크 2종).
    "song_link_confirm": (_LINK_ID_KEYS, _LINK_MANUAL_KEYS),
    "song_link_reject": (_LINK_ID_KEYS,),
    # 등장인물 결정 — 엔티티 대상 4종은 엔티티 id 하나(작품 번호는 id 앞자리), 초상 2종은 작품 + AniList
    # 캐릭터 번호다(초상 행 키는 이름 슬러그라 표기가 바뀌면 바뀐다).
    "entity_merge": (("entity_id",),),
    "entity_unmerge": (("entity_id",),),
    "cast_designate": (("entity_id",),),
    "cast_designate_clear": (("entity_id",),),
    "portrait_reveal": (("anime_id", "cast_id"),),
    "portrait_reveal_clear": (("anime_id", "cast_id"),),
    "entity_split": (("entity_id",),),
    "entity_split_clear": (("entity_id",),),
}

# correction JSONB 필수 키(기계 소화용 값 교정 페이로드). 그 외 유형은 NULL(correction 없음).
COMMAND_CORRECTION_FIELDS: Final[dict[str, tuple[str, ...]]] = {
    "glossary_correct": ("display_ko",),  # 수기 사전 교정값(FR-8)
    "mapping_correct": ("ordinal",),  # 통산화 교정값
    "source_mapping_correct": ("ordinal",),  # 통산화 확정값(같은 형태, 다른 대상)
}
# delta_correct correction은 적재 때 `validate_delta_correction`이 소화기 판정표 그대로 검사한다(SQL 적재
# 함수와 같은 표). delta_correct 형태 위반 거절 문구의 고정 머리말 — 어드민이 이 머리말로 400을 가린다.
DELTA_CORRECTION_SHAPE_PREFIX: Final = "delta_correct 형태 위반:"
DELTA_CORRECTION_KEYS: Final = frozenset(
    {"fold_key", "corrected_fields", "episode_ordinal", "fact_path", "view_path", "remove", "item_digest"}
)
# 뷰 직접 교정에 섞이면 안 되는 키 — 근원 사실 교정 전용이다.
DELTA_CORRECTION_FACT_ONLY_KEYS: Final = frozenset(
    {"fold_key", "episode_ordinal", "fact_path", "remove", "item_digest"}
)
ITEM_DIGEST_PATTERN: Final = re.compile(r"[0-9a-f]{64}")
ARRAY_INDEX_PATTERN: Final = re.compile(r"[0-9]+")
# correction이 없어야 하는(있으면 계약 위반) 유형: block_regen·soft_hide·retranslate·
# enrich_promote·enrich_reject·song_link_reject.
COMMAND_CORRECTION_FORBIDDEN: Final = frozenset(
    {
        "block_regen", "soft_hide", "retranslate", "enrich_promote", "enrich_reject",
        "song_link_reject",
        # 부재 확정은 값을 고치는 명령이 아니라 상태를 승인하는 명령이라 교정 페이로드가 없다.
        "subtitle_absence_confirm",
        # 억제 해제도 같은 계보다 — 거두는 명령이라 고칠 값이 없다.
        "soft_hide_release",
    }
)
# `song_link_confirm`은 **target_key 형태가 correction 규칙을 가른다**: 후보 승인(`{link_id}`)은
# correction 없음 · 수기 신규(`{anime_id,song_key,platform}`)는 `{url}` 필수. 유형 단독으로는 판정할
# 수 없어 위 3표(고정·존재만·금지)의 어디에도 넣지 않고 형태별 규칙으로 따로 집행한다.
COMMAND_CORRECTION_BY_TARGET_SHAPE: Final = frozenset({"song_link_confirm"})
LINK_MANUAL_CORRECTION_FIELDS: Final = ("url",)

# 수리 지침(`instruction`)을 가질 수 있는 유형 = **재생성형 2종**. 값 교정 유형은 고칠 값을
# `correction`이 정확히 담고 있어 자유 서식 지시가 낄 자리가 없다 — 허용하면 「지침에 적었는데 왜
# 안 고쳐졌나」가 생긴다(소화는 correction만 읽는다). 소화·프롬프트 주입은 재생성 발동 경로의 몫이고
# 계약 표면은 그 값이 실려 오는 자리까지다.
COMMAND_INSTRUCTION_TYPES: Final = frozenset({"block_regen", "retranslate"})

# ── 활동 기록 갈래(v_admin_activity.activity_state — 산출값) ────────────
# 소화 여부와 취소 여부는 **다른 축**이지만 화면은 갈래 하나로 읽는다. 취소가 먼저다: 취소분은
# 소화된 적이 없고(스키마 CHECK가 공존을 막는다) 「취소됨」이 그 행에 대해 말할 전부다.
ACTIVITY_OPEN: Final = "open"
ACTIVITY_FULFILLED: Final = "fulfilled"
ACTIVITY_CANCELED: Final = "canceled"
ACTIVITY_STATES: Final = (ACTIVITY_OPEN, ACTIVITY_FULFILLED, ACTIVITY_CANCELED)

# ── delta provenance 5종(승인 승계 판정 입력 — 생산) ──
# 사람 해소분 = enriched-manual·corrected. 자동/기계 = extracted·enriched-auto·collected.
# DB CHECK(0049)와 같은 집합이어야 한다 — 어휘가 뒤처진 채 나중에 배선되면 수집 유래 delta가
# 코드 레이어에서 전부 거부된다(점검 발견 — 표류 동조).
DELTA_PROVENANCES: Final = (
    "extracted", "enriched-auto", "enriched-manual", "corrected", "collected"
)
HUMAN_RESOLVED_PROVENANCES: Final = frozenset({"enriched-manual", "corrected"})


class ContractEnumError(ValueError):
    """계약 enum/형태 위반 — 코드 레이어 검증 실패(CHECK 병행)."""


def require(value: object, allowed: tuple[str, ...], label: str) -> str:
    """`value`가 `allowed` enum에 속하는지 코드 레이어 검증(CHECK 병행). 위반 = ContractEnumError."""
    if value not in allowed:
        msg = f"{label} 무효: {value!r} (허용: {allowed})"
        raise ContractEnumError(msg)
    return str(value)


def require_actor_name(value: object, label: str = "행위자 이름") -> str:
    """행위자 = **어드민 이름 문자열**. 결손·공백은 거부하고 절단한 이름을 돌려준다.

    쓰기 계약이 전부 이 한 규칙을 쓴다(SQL 함수의 `btrim` 거부와 같은 식). 결손과 공백을 함께 거르는
    이유는 이름 축에서 둘이 같은 결손이기 때문이다 — 공백 이름이 통과하면 감사 열은 채워졌는데
    아무도 읽을 수 없는 행이 남고, 그 행은 「기록이 없다」와 화면에서 구분되지 않는다.

    숫자를 넘기면 거부한다. 행위자 축은 이름으로 옮겨졌고(계정 표가 없어 숫자를 풀 통로가 없다),
    옛 호출부가 정수를 그대로 넘기면 조용히 `'123'`으로 저장돼 아무도 그 판정자를 모르게 된다.
    """
    if not isinstance(value, str):
        msg = f"{label}은 어드민 이름 문자열이다(숫자 식별자 아님): {value!r}"
        raise ContractEnumError(msg)
    text = value.strip(_REGISTRATION_WHITESPACE)
    if not text:
        msg = f"{label}은 필수다(감사 축 — 빈 이름은 기록 없음과 구분되지 않는다)"
        raise ContractEnumError(msg)
    return text


def target_key_shape(command_type: str, target_key: dict[str, object]) -> tuple[str, ...]:
    """target_key가 만족하는 허용 형태를 고른다. 어느 형태도 못 채우면 ContractEnumError.

    반환값은 correction 규칙 분기의 입력이다 — `song_link_confirm`은 형태가 규칙을 가른다.
    """
    require(command_type, COMMAND_TYPES, "command_type")
    shapes = COMMAND_TARGET_KEY_FIELDS[command_type]
    for shape in shapes:
        if all(f in target_key for f in shape):
            return shape
    msg = f"{command_type} target_key 형태 불일치: {sorted(target_key)} (허용 형태: {shapes})"
    raise ContractEnumError(msg)


def validate_target_key(command_type: str, target_key: dict[str, object]) -> None:
    """command_type별 target_key 필수 키 존재 검증(계약 고정 — 호출 형식)."""
    if command_type in IDENTITY_COMMAND_FAMILIES:
        _validate_identity_target(command_type, target_key)
        return
    fields = target_key_shape(command_type, target_key)
    # 형태 안의 enum도 검증(lang·block_type·platform).
    if "lang" in fields:
        require(target_key["lang"], LANGS, f"{command_type}.target_key.lang")
    if "block_type" in fields:
        require(target_key["block_type"], BLOCK_TYPES, f"{command_type}.target_key.block_type")
    if "platform" in fields:
        require(target_key["platform"], LINK_PLATFORMS, f"{command_type}.target_key.platform")


def validate_view_key(view_key: dict[str, object], label: str) -> None:
    """뷰 4튜플 형태·어휘 검증 — 명령 어휘를 끼고 있지 않은 쓰기 계약이 쓴다.

    되돌리기처럼 대상이 뷰인데 **명령 유형이 없는** 표면이 있다. 그런 자리에서 남의 명령 유형을
    빌려 검증하면(`soft_hide_release` 등) 거부 문구가 엉뚱한 명령을 가리켜, 어드민은 자기가 부르지도
    않은 명령의 오류를 읽는다. 검사 내용은 4튜플 유형과 같다.
    """
    missing = [f for f in _VIEW_TUPLE_KEYS if f not in view_key]
    if missing:
        msg = f"{label} view_key 4튜플 필수{_VIEW_TUPLE_KEYS} — 빠진 키: {missing}"
        raise ContractEnumError(msg)
    require(view_key["lang"], LANGS, f"{label}.view_key.lang")
    require(view_key["block_type"], BLOCK_TYPES, f"{label}.view_key.block_type")


def validate_correction(
    command_type: str,
    correction: dict[str, object] | None,
    target_key: dict[str, object] | None = None,
) -> None:
    """command_type별 correction 페이로드 정합 검증(기계 소화 가능 형태).

    `target_key`는 형태가 규칙을 가르는 유형(`song_link_confirm`)에만 필요하다 — 생략하면 그 유형은
    검증을 건너뛰지 않고 **거부**한다(형태 미상으로 통과시키면 url 없는 수기 신규가 새어 나간다).
    """
    if command_type in COMMAND_CORRECTION_BY_TARGET_SHAPE:
        if target_key is None:
            msg = f"{command_type} correction 검증은 명령 유형별 target_key 형태가 먼저 정해져야 한다"
            raise ContractEnumError(msg)
        shape = target_key_shape(command_type, target_key)
        if shape == _LINK_ID_KEYS:  # 후보 승인 — 상태 전이만이라 교정값이 없다.
            if correction:
                msg = f"{command_type}(후보 승인)은 correction을 갖지 않는다: {correction!r}"
                raise ContractEnumError(msg)
            return
        missing = [f for f in LINK_MANUAL_CORRECTION_FIELDS if f not in (correction or {})]
        if missing:
            msg = f"{command_type}(수기 신규) correction 필수 키 결손: {missing}"
            raise ContractEnumError(msg)
        return
    if command_type in IDENTITY_COMMAND_FAMILIES:
        validate_identity_correction(command_type, correction)
        return
    if command_type in COMMAND_CORRECTION_FORBIDDEN:
        # 빈 객체도 위반이다 — SQL 쪽 계약은 NULL 여부로 보므로, 파이썬만 참/거짓으로 보면
        # `{}`가 코드 검증을 통과했다가 실 함수에서 거부된다(인메모리 테스트는 초록인 채).
        if correction is not None:
            msg = f"{command_type}은 correction을 갖지 않는다(계약: NULL) — 받은 값: {correction!r}"
            raise ContractEnumError(msg)
        return
    if command_type == "delta_correct":
        if correction is None:
            msg = "delta_correct correction 필수"
            raise ContractEnumError(msg)
        validate_delta_correction(correction)
        return
    if correction is None:
        msg = f"{command_type}은 correction이 필수다(필요 키: {COMMAND_CORRECTION_FIELDS[command_type]})"
        raise ContractEnumError(msg)
    fields = COMMAND_CORRECTION_FIELDS[command_type]
    missing = [f for f in fields if f not in correction]
    if missing:
        msg = f"{command_type} correction 필수 키 결손: {missing} (필요: {fields})"
        raise ContractEnumError(msg)


def validate_delta_correction(correction: object) -> None:
    """delta_correct correction 형태 검증 — 소화기 판정표 그대로(SQL 적재 함수 0202와 **같은 표**).

    존재·낡음(그 사실·그 항목이 지금 있는가)은 보지 않는다 — 그 판정은 소화 때 저장소를 읽어야 한다.
    """
    if not isinstance(correction, dict) or not correction:
        _shape_fail("correction은 비지 않은 객체다")
    unknown = sorted(set(correction) - DELTA_CORRECTION_KEYS)
    if unknown:
        _shape_fail(f"모르는 키 {unknown}")
    on_view, on_fact = "view_path" in correction, "fold_key" in correction
    if on_view == on_fact:
        _shape_fail("fold_key(근원 사실)와 view_path(뷰 직접 교정) 중 정확히 하나가 있어야 한다")
    if on_view:
        if not isinstance(correction["view_path"], str):
            _shape_fail("view_path는 문자열이다")
        mixed = sorted(DELTA_CORRECTION_FACT_ONLY_KEYS.intersection(correction))
        if mixed:
            _shape_fail(f"뷰 직접 교정에 근원 사실 교정 전용 키 {mixed}")
        _delta_fields(correction)
        return
    fold_key = correction["fold_key"]
    if not isinstance(fold_key, str) or not fold_key.strip():
        _shape_fail("fold_key는 비지 않은 문자열이다")
    if "episode_ordinal" in correction:
        episode = correction["episode_ordinal"]
        if isinstance(episode, bool) or not isinstance(episode, int) or episode < 1:
            _shape_fail("episode_ordinal은 1 이상의 정수다")
    fact_path = correction.get("fact_path", "")
    if not isinstance(fact_path, str):
        _shape_fail("fact_path는 문자열이다")
    if "item_digest" in correction:
        digest = correction["item_digest"]
        if not isinstance(digest, str) or ITEM_DIGEST_PATTERN.fullmatch(digest) is None:
            _shape_fail("item_digest는 64자 소문자 16진이다")
        if not fact_path.strip():
            _shape_fail("item_digest에는 비지 않은 fact_path가 함께 와야 한다")
    if "remove" not in correction:
        _delta_fields(correction)
        return
    if correction["remove"] is not True:
        _shape_fail("remove는 true뿐이다")
    if "corrected_fields" in correction:
        _shape_fail("삭제에 corrected_fields가 섞였다")
    if "fact_path" in correction:
        if "episode_ordinal" not in correction or "item_digest" not in correction:
            _shape_fail("항목 삭제(fact_path)에는 episode_ordinal과 item_digest가 함께 와야 한다")
        if ARRAY_INDEX_PATTERN.fullmatch(fact_path.rpartition(".")[2]) is None:
            _shape_fail("항목 삭제 fact_path의 끝 마디는 배열 번호다")
    if "#" in fold_key:
        _shape_fail("삭제는 재개전 접미 키(#)를 받지 않는다")


def _shape_fail(why: str) -> NoReturn:
    raise ContractEnumError(f"{DELTA_CORRECTION_SHAPE_PREFIX} {why}")


def _delta_fields(correction: dict) -> None:
    fields = correction.get("corrected_fields")
    if not isinstance(fields, dict) or not fields:
        _shape_fail("corrected_fields는 비지 않은 객체다")
    if any(not isinstance(name, str) or not name for name in fields):
        _shape_fail("corrected_fields 키는 비지 않은 문자열이다")


def validate_identity_reason(reason: object) -> str:
    """등장인물 결정의 사유 — 결정·해제·취소 모두 필수다(PRD SD-8). 절단한 사유를 돌려준다."""
    text = reason.strip(_REGISTRATION_WHITESPACE) if isinstance(reason, str) else ""
    if not text:
        _identity_shape_fail("사유가 비었다 — 결정과 해제에는 사유가 필요하다")
    return text


def identity_target(command_type: str, target_key: dict[str, object]) -> str:
    """등장인물 결정의 대상 — 엔티티 대상은 엔티티 id, 초상 대상은 AniList 캐릭터 번호(대기 중복 판정 키)."""
    key = "cast_id" if command_type in ("portrait_reveal", "portrait_reveal_clear") else "entity_id"
    return str(target_key[key])


def _validate_identity_target(command_type: str, target_key: dict[str, object]) -> None:
    """SQL 적재 함수(0215)와 같은 형태 규칙 — 엔티티 id 모양 · 작품 번호 · AniList 캐릭터 번호."""
    if command_type in ("portrait_reveal", "portrait_reveal_clear"):
        anime_id, cast_id = target_key.get("anime_id"), target_key.get("cast_id")
        ok = (
            isinstance(anime_id, int)
            and not isinstance(anime_id, bool)
            and anime_id >= 0
            and isinstance(cast_id, str)
            and _CAST_ID_PATTERN.fullmatch(cast_id) is not None
        )
        if not ok:
            _identity_shape_fail(
                "target_key {anime_id, cast_id}는 작품 번호와 AniList 캐릭터 번호(숫자 문자열)다: "
                f"{target_key!r}"
            )
        return
    entity_id = target_key.get("entity_id")
    if not isinstance(entity_id, str) or _CHARACTER_ID_PATTERN.fullmatch(entity_id) is None:
        _identity_shape_fail(f"target_key {{entity_id}}는 「<작품>:character:<이름>」 형태다: {target_key!r}")


def validate_identity_correction(command_type: str, correction: object) -> None:
    """등장인물 결정의 correction — SQL 적재 함수(0215·0217)와 같은 표. 해제 4종은 correction이 없다."""
    if command_type in _IDENTITY_CLEARS:
        if correction is not None:
            _identity_shape_fail(
                f"{command_type}은 correction을 갖지 않는다(해제는 고칠 값이 없다): {correction!r}"
            )
        return
    if not isinstance(correction, dict):
        _identity_shape_fail(f"{command_type} correction이 필요하다: {correction!r}")
    if command_type == "entity_merge":
        into = correction.get("into")
        if (
            set(correction) != {"into"}
            or not isinstance(into, str)
            or not _CHARACTER_ID_PATTERN.fullmatch(into)
        ):
            _identity_shape_fail(
                f"묶기 correction은 {{into: \"<작품>:character:<이름>\"}} 하나다: {correction!r}"
            )
        return
    if command_type == "cast_designate":
        cast_id = correction.get("cast_id")
        valid = isinstance(cast_id, str) and (
            cast_id == CAST_DESIGNATION_NONE or _CAST_ID_PATTERN.fullmatch(cast_id) is not None
        )
        if set(correction) != {"cast_id"} or not valid:
            _identity_shape_fail(
                "출연 목록 지정 correction은 {cast_id: \"<AniList 캐릭터 번호>\" 또는 \"none\"} 하나다: "
                f"{correction!r}"
            )
        return
    if command_type == "entity_split":
        from_episode = correction.get("from_episode")
        if set(correction) != {"from_episode"} or not _is_int(from_episode):
            _identity_shape_fail(
                f"나누기 correction은 {{from_episode: <2 이상 정수>}} 하나다: {correction!r}"
            )
        if not 2 <= from_episode <= _INT4_MAX_VALUE:
            _identity_shape_fail(
                f"기준 회차는 2화 이상이다 — 1화 기준이면 앞에 남는 회차가 없다: {correction!r}"
            )
        return
    # portrait_reveal — reveal_from(1 이상 정수)과 hidden(true) 중 정확히 하나.
    if len(correction) != 1:
        _identity_shape_fail(f"reveal_from(1 이상 정수)과 hidden(true) 중 정확히 하나만 온다: {correction!r}")
    if "hidden" in correction:
        if correction["hidden"] is not True:
            _identity_shape_fail("hidden은 true뿐이다(보이게 하려면 해제한다)")
        return
    reveal_from = correction.get("reveal_from")
    if (
        isinstance(reveal_from, bool)
        or not isinstance(reveal_from, int)
        or not 1 <= reveal_from <= _INT4_MAX_VALUE
    ):
        _identity_shape_fail(f"reveal_from은 1 이상의 정수다: {correction!r}")


def _is_int(value: object) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _identity_shape_fail(why: str) -> NoReturn:
    raise ContractEnumError(f"{IDENTITY_SHAPE_PREFIX} {why}")


def validate_instruction(command_type: str, instruction: object) -> str | None:
    """재생성형 수리 지침 검증 — 절단한 값(없으면 None)을 돌려준다(SQL 함수와 **의미 동등**).

    공백만 있는 지침은 미지정으로 접는다: 「적었다」와 「안 적었다」를 구분하지 못하는 값이 저장되면
    재생성 경로는 빈 슬롯을 프롬프트에 싣고 화면은 지침이 있다고 그린다.

    어휘 밖 유형에 지침이 오면 **거부**한다(조용한 무시 금지 — 무시하면 어드민은 자기 지적이 실렸다고
    믿은 채 같은 결과를 받는다).
    """
    if instruction is None:
        return None
    if not isinstance(instruction, str):
        msg = f"수리 지침은 문자열이다: {instruction!r}"
        raise ContractEnumError(msg)
    text = instruction.strip(_REGISTRATION_WHITESPACE)
    if not text:
        return None
    if command_type not in COMMAND_INSTRUCTION_TYPES:
        msg = (
            f"{command_type}은 수리 지침을 갖지 않는다"
            f"(재생성형 전용 {sorted(COMMAND_INSTRUCTION_TYPES)} — 값 교정은 correction이 담는다)"
        )
        raise ContractEnumError(msg)
    return text


# ── 작품 등록 파라미터 검증(쓰기 계약 register_onboarding_config) ────────
# SQL 계약 함수와 **같은 규칙**이다. 두 벌이 갈리면 어드민 폼이 받아 준 설정이 파이프라인에서
# 조립 거부로 죽거나, 반대로 파이썬 경로로 들어온 설정이 SQL 제약에 걸려 적재 자체가 실패한다.
# 절단 집합은 SQL 쪽 `btrim` 인자와 같은 집합이다(스페이스·탭·개행·비분할 공백·전각 공백).
_REGISTRATION_WHITESPACE: Final = " \t\n\r\f\v 　"


# 호스트 모양 — 점으로 갈린 라벨(영숫자·하이픈, 끝은 영숫자). 점이 없는 값은 위키 이름만 붙여
# 넣은 오입력이라 거부한다: 통과시키면 등록은 성공하고 수집만 조용히 0건이 된다.
_HOST_PATTERN: Final = re.compile(r"^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")


def validate_wiki_entrypoint(value: object) -> str:
    """위키 진입점 — 붙여 넣은 주소에서 **호스트를 벗겨 낸다**(저장 형태는 호스트 단독).

    어드민이 손에 쥐는 것은 주소창에서 복사한 전체 주소다(`https://onepiece.fandom.com/wiki/`).
    거부하면 무엇을 지우라는 것인지 사람에게 말해 주지 못하고, 저장되는 값은 어차피 호스트
    하나뿐이라 받아서 벗겨 내는 편이 맞다 — 파이프라인이 스킴과 API 경로를 스스로 붙인다.

    한 작품의 위키 주소가 어떤 행은 호스트, 어떤 행은 전체 URL이면 소스 어댑터가 만드는 API 주소가
    작품마다 달라진다 — 형태를 등록 표면에서 하나로 좁혀 그 갈래를 없앤다.

    SQL 계약 함수와 **같은 규칙**이다(스킴은 슬래시 둘을 요구한다 — `호스트:포트`를 스킴으로
    오인하면 포트 번호만 남는다).
    """
    text = str(value or "").strip(_REGISTRATION_WHITESPACE).lower()
    if not text:
        msg = "위키 진입점이 비었다(필수 재료 — 결손 설정으로는 블록을 하나도 만들지 못한다)"
        raise ContractEnumError(msg)
    host = re.sub(r"^[a-z][a-z0-9+.-]*://", "", text)
    host = re.sub(r"^[^@/]*@", "", host)
    for cut in ("/", "?", "#", ":"):
        host = host.split(cut, 1)[0]
    if not _HOST_PATTERN.match(host):
        msg = f"위키 진입점에서 호스트를 얻지 못했다(예: onepiece.fandom.com): {value!r}"
        raise ContractEnumError(msg)
    return host


def validate_block_selection(values: object) -> tuple[str, ...]:
    """블록 선택 집합 = 어휘 10종의 비공집합 부분집합(중복 금지 — 집합이지 목록이 아니다)."""
    items = tuple(values) if isinstance(values, (list, tuple)) else ()
    if not items:
        msg = "블록 선택 집합이 비었다(필수 재료 — 생성 모수가 공집합이면 잡은 뷰 0행으로 성공한다)"
        raise ContractEnumError(msg)
    for item in items:
        require(item, BLOCK_TYPES, "block_selection")
    if len(set(items)) != len(items):
        msg = f"블록 선택 집합에 중복이 있다: {items}"
        raise ContractEnumError(msg)
    return tuple(str(item) for item in items)


def validate_source_toggles(value: object) -> dict[str, bool]:
    """소스 토글 = 어휘 2종 · boolean 값. 미지정(None)은 빈 기본이다.

    값을 `bool`로 강제하지 않는다 — 문자열 `"off"`가 참으로 읽혀 저작권 토글이 뒤집힌다. 형태
    위반은 조용한 활성이 아니라 거부다.
    """
    if value is None:
        return {}
    if not isinstance(value, dict):
        msg = f"소스 토글은 객체다: {value!r}"
        raise ContractEnumError(msg)
    out: dict[str, bool] = {}
    for key, state in value.items():
        require(key, SOURCE_TOGGLES, "source_toggles")
        if not isinstance(state, bool):
            msg = f"소스 토글 값은 boolean이다: {key}={state!r}"
            raise ContractEnumError(msg)
        out[str(key)] = state
    return out


def validate_anilist_media_ids(value: object) -> tuple[tuple[int, int], ...]:
    """AniList 시즌별 미디어 id 목록 → `(시즌, 미디어 id)` 오름차순 튜플.

    비어 있을 수 없다: 없는 채로 등록을 받으면 그 작품은 잡을 돌릴 때마다 조립 거부로 죽는다.
    한 시즌에 항목 여럿은 정상이다 — 방영 시즌 하나가 AniList에서는 파트마다 별개 항목인 작품이
    있고(진격의 거인 3기 = Part 1·Part 2), 페처는 등록된 항목을 전부 순회한다. 거부하는 것은 같은
    (시즌, id) 쌍의 중복뿐이다(같은 엔트리를 두 번 뒤져 파일 목록이 두 벌이 된다).
    """
    items = list(value) if isinstance(value, (list, tuple)) else []
    if not items:
        msg = (
            "AniList 미디어 id 목록이 비었다(형태 = [{'season': n, 'media_id': n}, ...] — "
            "자막·캐릭터 이미지 축이 이 값 없이는 서지 않는다)"
        )
        raise ContractEnumError(msg)
    out: list[tuple[int, int]] = []
    pairs: set[tuple[int, int]] = set()
    for item in items:
        season = item.get("season") if isinstance(item, dict) else None
        media_id = item.get("media_id") if isinstance(item, dict) else None
        ok = all(isinstance(v, int) and not isinstance(v, bool) and v >= 1 for v in (season, media_id))
        if not ok:
            msg = (
                "AniList 목록 원소 형태 위반"
                f"(각 원소 = {{'season': 양의 정수, 'media_id': 양의 정수}}): {item!r}"
            )
            raise ContractEnumError(msg)
        pair = (int(season), int(media_id))  # type: ignore[arg-type]
        if pair in pairs:
            msg = f"AniList 목록에 같은 (시즌, 미디어 id) 쌍이 두 번 있다: {pair}"
            raise ContractEnumError(msg)
        pairs.add(pair)
        out.append(pair)
    return tuple(sorted(out))


def validate_music_source(value: object) -> str:
    """삽입곡 원천 선언 — 어휘 밖 값은 거부한다.

    `none`으로 조용히 접지 않는다: 오타 하나가 그 작품의 삽입곡 블록을 영영 못 고르게 만들고 아무도
    이유를 모른다(읽기 쪽 정규화가 fail-safe로 접는 것과 방향이 다르다 — 쓰기는 거부가 맞다).
    """
    from orchestration.block_prereq import MUSIC_SOURCE_NONE, MUSIC_SOURCES

    if value is None:
        return MUSIC_SOURCE_NONE
    return require(value, MUSIC_SOURCES, "music_source")


def validate_use_subtitle(value: object) -> bool | None:
    """작품 단위 자막 사용 — boolean 또는 생략(None = 저장값 유지).

    문자열을 참·거짓으로 접지 않는다(소스 토글과 같은 이유 — `"false"`가 참으로 읽혀 위키 원천 작품이
    자막 원천 판정을 타기 시작한다). 생략을 거짓으로 접지도 않는다: 등록은 전체 덮어쓰기라 이 인자를
    모르는 호출자의 재등록이 켜 둔 값을 끄게 된다 — 유지의 정본은 SQL 함수의 COALESCE와 같다.
    """
    if value is None:
        return None
    if not isinstance(value, bool):
        msg = f"자막 사용 여부는 boolean이다: {value!r}"
        raise ContractEnumError(msg)
    return value


class SubtitleBasis(NamedTuple):
    """회차 지정 정규형 — 자막으로 줄거리를 만들 회차(오름차순·중복 없음)와 「N화 이후」 시작점."""

    ordinals: tuple[int, ...]
    from_ordinal: int | None


_SUBTITLE_BASIS_KEYS: Final = frozenset({"ordinals", "from"})
_INT4_MAX: Final = 2_147_483_647


def _is_episode_ordinal(value: object) -> bool:
    return isinstance(value, int) and not isinstance(value, bool) and 1 <= value <= _INT4_MAX


def _subtitle_basis_violation(value: object) -> str:
    return f"회차 지정 형태 위반(= {{'ordinals': [1 이상 정수, ...], 'from': 1 이상 정수 | None}}): {value!r}"


def validate_subtitle_basis(value: object) -> SubtitleBasis | None:
    """회차 지정 `{"ordinals": [통산 회차, ...], "from": 통산 회차 | None}` → 정규형. 생략(None)은 None
    (= 저장값 유지).

    두 키가 다 있어야 한다 — 객체가 두 칸을 통째로 바꾸므로 키가 빠지면 그 칸이 「유지」인지 「지움」인지
    가를 수 없다. SQL 계약 함수와 **같은 규칙**이다(1 이상·int4 범위 정수, 목록은 접어 저장).
    """
    if value is None:
        return None
    if not isinstance(value, dict) or set(value) != _SUBTITLE_BASIS_KEYS:
        raise ContractEnumError(_subtitle_basis_violation(value))
    ordinals = value["ordinals"]
    start = value["from"]
    if (
        not isinstance(ordinals, (list, tuple))
        or not all(_is_episode_ordinal(o) for o in ordinals)
        or not (start is None or _is_episode_ordinal(start))
    ):
        raise ContractEnumError(_subtitle_basis_violation(value))
    return SubtitleBasis(ordinals=tuple(sorted(set(ordinals))), from_ordinal=start)


def validate_tmdb_series_id(value: object) -> int | None:
    """TMDB 시리즈 id — 선택 항목(없으면 한국어 회차 제목을 수집하지 않는다). 있으면 양의 정수다."""
    if value is None:
        return None
    if not isinstance(value, int) or isinstance(value, bool) or value < 1:
        msg = f"TMDB 시리즈 id는 양의 정수다: {value!r}"
        raise ContractEnumError(msg)
    return value
