"""물질화 소유 저장소의 PostgreSQL 어댑터 — 뷰 영속(`materialized_view`) + 번역 캐시.

## 뷰 영속(`PostgresViewStore` — DDL 정본 = migrations/0016·0032·0039·0109)

인메모리 슬롯(`store_bridge.InMemoryViewStore`)은 프로세스 수명이라 잡이 끝나면 뷰가 사라진다 —
어드민 검수·게시 승격이 읽을 것이 남지 않는다. 이 어댑터가 그 슬롯의 프로덕션 구현이고, 의미론은
인메모리 슬롯과 같다: **판 얹기**(이미 산출된 뷰에 쓰면 새 판이 쌓이고 포인터가 전진한다 — 활성 판이
사람 교정본이면 명령 없는 재조립은 판만 쌓고 포인터는 교정본에 남는다).

덮어쓰기가 아닌 이유는 재생성이 어드민 명령이 됐기 때문이다 — 산출을 덮으면 마음에 들지 않는
재생성 결과를 되돌릴 판이 남지 않는다. 읽기 표면 셋(`get_view`·`stored_input_hash`·`markers`)은
전부 활성 판을 답하므로, 판이 쌓여도 파이프라인이 보는 것은 종전과 같다.

## 번역 캐시(DDL 정본 = migrations/0037)

`InMemoryTranslationCacheStore`는 프로세스 수명이라 **런을 넘는 재사용이 없다**(그 docstring이
"잡 간 amortize는 아직 성립하지 않는다 — 그 승격은 PG 어댑터 몫"이라고 남겼다). 이 어댑터가 그
승격이다: 같은 네임스페이스(대상 언어·번역 세대)의 번역은 잡을 넘어 재사용된다(행이 출처를 기억한다).

**쓰기 통과(write-through) + 읽기 캐시**: `Localizer`가 잡는 것은 `TranslationCache` 인스턴스이고
그 계약은 `get`/`put`이다. 그래서 네임스페이스 진입 시 전량을 한 번 읽어 메모리에 두고(`entries`),
`put`만 DB로 통과시킨다 — 문자열마다 왕복하면 뷰 하나에 수백 쿼리가 된다.

⚠️ **실패 문자열은 애초에 여기 오지 않는다**(`Localizer`가 실패분을 캐시에 넣지 않는다).
이 어댑터가 그 규율을 다시 강제하지는 않는다: 규율의 소유는 번역기이고, 저장소가 값의 품질을
판정하기 시작하면 판정 축이 둘로 갈린다.
"""

from __future__ import annotations

import hashlib
import threading
from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING, Any

from observability.trace import current_run_trace

from pipeline.cast import CastGateEntity, CastGateOutcome
from pipeline.materialize.card_target import targets_of, targets_payload
from pipeline.materialize.localize import TranslationCache
from pipeline.materialize.models import (
    STACK_REFRESH_FIELDS,
    STACKED,
    MaterializedView,
    NameRevealPendingRow,
    RebuildPendingRow,
    RebuildRecordGuardFailed,
    RegenRequest,
    StackedWrite,
    ViewKey,
    join_regen_instructions,
    stacked_status,
    stacks_over_edit,
)
from pipeline.store_pg_base import PgDatabase, json_value

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping, Sequence

# 물질화가 값을 들고 오는 컬럼(0016 + 0032 + 0039 + 0041). 목록이 갈리면 컬럼 하나가 조용히
# 기본값으로 남는다(어느 입력의 산출인지 말할 수 없는 행).
_MATERIALIZE_COLUMNS: tuple[str, ...] = (
    "anime_id",
    "boundary_n",
    "lang",
    "block_type",
    "status",
    "input_hash",
    "prose_input_hash",
    "payload",
    "signal_forward_bleed",
    "signal_harness",
    "signal_enriched_auto",
    "signal_name_auto",
    "signal_masking_fallback",
    "signal_isolation",
    "gate1_passed",
    "gate2_passed",
    "isolation_marker",
    "mask_token_count",
    "masked_surfaces",
    "card_target",
    "prefix_grounded_entities",
    "prefix_grounded_surfaces",
    "prose_hash_epoch",
    "compaction_body_digest",
    "prefix_pass1_digest",
    "harness_repair_rounds",
    "harness_stop_reason",
    "source_snapshot",
    "build_recipe",
    "judge_input_digest",
    "repair_memo",
    "generated_trace_id",
    # 이 판이 사람 직접 교정본인가 — **물질화가 들고 오는 값**이라 산출 컬럼 쪽이다(승계 아님).
    # 물질화가 쓰는 새 판은 거짓이다 — 교정본 위에서는 대표 자리 밖에 쌓이고, 명시 재생성이 교정을
    # 대체하면 그 판이 대표가 되며 표시가 함께 꺼진다.
    "admin_edited",
)

# PK 앞 4열(뷰의 키 — 판의 키는 여기에 판 번호가 붙는다).
_VIEW_KEY_COLUMNS: tuple[str, ...] = ("anime_id", "boundary_n", "lang", "block_type")

# 게시 소유 컬럼 — 새 판이 직전 활성 판에서 **승계**한다(판 축이 서기 전 upsert가 그 행에 그대로
# 남겨 두던 값들이다). 물질화는 자기 산출(해시·payload·신호·gate·격리·trace)만 들고 오고 상태는
# draft로 내려간다: 내용이 바뀐 뷰는 재검토 대상이라는 강등 규칙의 보수 방향이고, 승인·게시·검역
# 확인 이력은 감사 기록이라 물질화가 지울 권한이 없다.
#
# ⚠️ 판 축 게시 스탬프(`version_published_at`)는 목록에 없다 — 승계하면 안 되기 때문이다. 그 값은
#    「이 판이 나간 적 있다」이고 되돌리기 자격이 그 위에 서므로, 승계하면 한 번도 나간 적 없는 새 판이
#    되돌리기 대상 자격을 얻는다(승인 절차를 우회하는 게시 경로).
_PUBLISH_OWNED_COLUMNS: tuple[str, ...] = (
    "approved_at",
    "published_at",
    "is_succession",
    "succession_from_source",  # 승계 유래 표식은 is_succession과 짝으로 움직인다(감사 축)
    "released_by",
    "released_at",
    "quarantine_confirmed_by",
    "quarantine_confirmed_at",
)

# 행 매핑(get_view)이 읽는 순서 — 물질화 산출 + 승계분.
_VIEW_COLUMNS: tuple[str, ...] = _MATERIALIZE_COLUMNS + _PUBLISH_OWNED_COLUMNS

# 「같은 산출」 판정 축 — 게시·검수가 보는 값(본문·신호·게이트·가림 건수·카드 대응·사람 교정 표시)이다.
# 이 값이 활성 판과 같으면 새 판을 쌓지 않는다: 판이 쌓이면 승계 판정이 다시 돌고 대표 판이 바뀌어,
# 아무것도 달라지지 않은 뷰를 어드민이 다시 승인해야 한다(10-13 체인소 맨 실측 — 번역 재조립 102장 중
# 85장이 본문·해시 전부 그대로인데 새 판).
_OUTPUT_COLUMNS: tuple[str, ...] = (
    "payload",
    "signal_forward_bleed",
    "signal_harness",
    "signal_enriched_auto",
    "signal_name_auto",
    "signal_masking_fallback",
    "signal_isolation",
    "gate1_passed",
    "gate2_passed",
    "isolation_marker",
    "mask_token_count",
    "card_target",
)

# 같은 산출일 때 활성 판에 **제자리로** 갱신하는 축 — 무엇으로 만들었는가(입력 해시·지문·제조 기록·
# 심판 입력·가림 표면·trace). 갱신하지 않으면 다음 잡의 판별이 같은 불일치를 보고 같은 뷰를 매번 다시
# 조립한다. 가림 표면은 「왜 가렸나」의 기록이라 본문·토큰 수가 같으면 게시본이 같다 — 판정 축에 두면
# 한국어 가림 표기만 바뀐 재조립(가림 풀림 판정)이 같은 본문으로 새 판을 쌓는다.
_REFRESH_COLUMNS: tuple[str, ...] = (
    "input_hash",
    "prose_input_hash",
    "prefix_grounded_entities",
    "prefix_grounded_surfaces",
    "prose_hash_epoch",
    "compaction_body_digest",
    "prefix_pass1_digest",
    "harness_repair_rounds",
    "harness_stop_reason",
    "source_snapshot",
    "build_recipe",
    "judge_input_digest",
    "repair_memo",
    "masked_surfaces",
    "generated_trace_id",
)

# 활성 판 조인 — 읽기 표면 전부가 이 술어를 통과한다(포인터가 가리키는 판 하나).
_ACTIVE_JOIN = """
    JOIN materialized_view_active ap
      ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
     AND ap.lang = mv.lang AND ap.block_type = mv.block_type
     AND ap.active_version = mv.version
"""


# 카드 출처 곁표 얹기 꼬리 — 앞 CTE가 `av`(활성 판 번호)·`incoming`(카드 행)을 준다. 대상 뷰 키는
# 마지막 네 인자다. 값이 같으면 다시 쓰지 않는다(스킵 뷰마다 불리는 경로).
_CARD_SOURCE_UPSERT = """
INSERT INTO materialized_view_card_source AS cs (
    anime_id, boundary_n, lang, block_type, view_path, view_version, fold_key, fact_path,
    episode_ordinal, sources, updated_at
)
SELECT %s, %s, %s, %s, i.view_path, av.v, i.fold_key, i.fact_path, i.episode_ordinal, i.sources, now()
  FROM incoming i CROSS JOIN av
ON CONFLICT (anime_id, boundary_n, lang, block_type, view_path) DO UPDATE SET
    view_version = EXCLUDED.view_version, fold_key = EXCLUDED.fold_key, fact_path = EXCLUDED.fact_path,
    episode_ordinal = EXCLUDED.episode_ordinal, sources = EXCLUDED.sources, updated_at = now()
WHERE (cs.view_version, cs.fold_key, cs.fact_path, cs.episode_ordinal, cs.sources)
      IS DISTINCT FROM
      (EXCLUDED.view_version, EXCLUDED.fold_key, EXCLUDED.fact_path, EXCLUDED.episode_ordinal,
       EXCLUDED.sources)
"""


@dataclass
class PostgresViewStore:
    """`ViewStore` 포트의 PostgreSQL 구현 — 잡을 넘어 남는 뷰(어드민 검수·게시 승격의 원천)."""

    db: PgDatabase
    # 재생성 예약(어드민 명령 소화) — **행에 남기지 않는다**. 예약의 수명이 잡 하나이기 때문이다:
    # 명령 소화는 노드 루프 앞이고 재산출은 같은 잡 같은 프로세스라 예약이 서고 풀리는 구간이 한
    # 실행 안에 있고, 잡이 중간에 끊기면 명령이 미소화로 남아 다음 잡이 다시 예약한다. 열로 영속하면
    # 반대로 **풀 사람이 없는 예약**(잡이 죽은 뒤 남은 행)이 그 뷰를 매 잡 재생성시킨다.
    _regen_reserved: set[tuple[int, int, str, str]] = field(default_factory=set, repr=False)
    # 예약에 실린 수리 지침(뷰 키 → 지침) — 예약과 같은 수명·같은 이유로 행에 남기지 않는다.
    _regen_instructions: dict[tuple[int, int, str, str], str] = field(
        default_factory=dict, repr=False
    )
    # 명령이 직접 지목한 예약(`RegenRequest.explicit`) — 예약과 같은 수명. 이 뷰는 교정본 유지(②)를
    # 타지 않는다.
    _regen_explicit: set[tuple[int, int, str, str]] = field(default_factory=set, repr=False)

    def write_view(self, view: MaterializedView, *, force_new: bool = False) -> bool | StackedWrite:
        """새 판 적재 — 판 번호·포인터 전진은 표가 지고, 게시 이력 승계·draft 강등은 여기가 진다.

        upsert가 아니라 INSERT다: 산출을 덮으면 직전 판이 사라져 되돌릴 것이 남지 않는다(재생성
        명령이 게시본을 소실시키던 형태). 판 번호를 어댑터가 계산하지 않는 이유는 뷰 행을 쓰는 경로가
        하나가 아니라서다 — 배정 주체가 여럿이면 그중 하나가 빠지는 순간 포인터 없는 판이 생긴다.

        승계 값은 **직전 활성 판**에서 한 문장 안에 읽는다(별도 조회 → 삽입으로 나누면 그 사이에
        다른 판이 끼어들 수 있다). 직전이 없으면 전부 NULL이고 상태는 레코드가 들고 온 값 그대로다.

        **같은 산출이면 새 판을 쌓지 않는다**(반환 False — 승계 판정도 부르지 않게 하는 신호):
          ① 산출 축(`_OUTPUT_COLUMNS`)이 활성 판과 같으면 제조 축(`_REFRESH_COLUMNS`)만 제자리 갱신.
          ② 활성 판이 사람 직접 교정본이고, 이번 산출이 그 교정이 딛고 선 산출 판(교정 직전의 마지막
             비교정 판)과 같으면 교정본을 그대로 둔다 — 원천이 그대로인 재조립이 사람 문장을 덮지
             않는다(체인소 맨 5화 타임라인 실측: 교정판 위에 같은 잡 번역 단계가 옛 문장을 다시 씀).
        명령이 직접 지목한 뷰는 ②를 타지 않는다. `force_new`는 ①만 건너뛰어 같은 산출이어도 새 판을 쌓는다
        (승계 데코레이터가 원어 형제 상태 때문에 번역 판의 승계 판정을 다시 받아야 할 때) — ②는 그대로라
        사람 교정본은 기계 문장으로 덮이지 않는다.

        **활성 판이 사람 교정본인데 명령 없는 재조립이 다른 산출을 내면** 새 판으로만 쌓고 포인터는 교정본에
        둔다(반환 `STACKED` — `_stack_over_edit`). 원천이 바뀔 때마다 사람 문장이 기계 문장으로 조용히
        바뀌면 고친 내용이 사라진 것을 검수자가 알 수 없고, 그 기계 판이 승인을 이어받아 게시될 수 있다.
        그 밖에 산출이 달라지면 종전대로 새 판이 활성이 된다.
        """
        # 예약은 **재산출이 실제로 착지할 때** 풀린다(예약 수명 = 재생성 1회).
        self._regen_reserved.discard(_marker(view.key))
        self._regen_instructions.pop(_marker(view.key), None)
        explicit = _marker(view.key) in self._regen_explicit
        self._regen_explicit.discard(_marker(view.key))
        # 쓰기 지점이 런 채널을 읽어 trace를 찍는다 — 산출 로직은 관측 id를 모른다.
        trace_id = current_run_trace()
        stamped = replace(view, generated_trace_id=trace_id) if trace_id else view
        if self._refresh_if_same_output(stamped, explicit=explicit, skip_same_active=force_new):
            return False
        if not explicit and not stamped.admin_edited and self._stack_over_edit(stamped):
            return STACKED
        produced = ",".join(
            # 직전 판이 있으면 강등이 우선한다(내용이 바뀐 뷰는 재검토 대상).
            "CASE WHEN prev.version IS NULL THEN %s ELSE 'draft' END" if col == "status" else "%s"
            for col in _MATERIALIZE_COLUMNS
        )
        inherited = ",".join(
            # 첫 판은 승계가 아니라 신규라 레코드가 들고 온 값을 그대로 쓴다(판 축이 서기 전
            # INSERT 경로와 같다). 직전이 있으면 그 값이 이긴다 — 물질화는 게시 이력을 지우지 않는다.
            f"CASE WHEN prev.version IS NULL THEN %s ELSE prev.{col} END"
            for col in _PUBLISH_OWNED_COLUMNS
        )
        self.db.execute(
            f"""
            INSERT INTO materialized_view ({",".join(_VIEW_COLUMNS)})
            SELECT {produced},{inherited}
              FROM (VALUES (1)) AS anchor(n)
              LEFT JOIN (
                  SELECT mv.* FROM materialized_view mv {_ACTIVE_JOIN}
                   WHERE mv.anime_id = %s AND mv.boundary_n = %s
                     AND mv.lang = %s AND mv.block_type = %s
              ) prev ON true
            """,
            (*_view_values(stamped), *_marker(view.key)),
        )
        return True

    def _refresh_if_same_output(
        self, view: MaterializedView, *, explicit: bool = False, skip_same_active: bool = False
    ) -> bool:
        """같은 산출이면 활성 판의 제조 축만 제자리 갱신하고 True — 새 판을 쌓지 않는 두 갈래(①·②).

        검역 신호는 사람이 해제한 판에 한해 같은 입력이면 같은 산출로 본다. 해제는 활성 판의 신호를
        내리지만(`promote_views`) 재조립은 같은 검역 delta에서 신호를 다시 켠다 — 그대로 비교하면 해제한
        뷰가 재조립될 때마다 새 판·draft로 다시 묶인다. 입력 해시가 같으면 검역 delta도 같으므로(해시
        성분) 사람이 본 바로 그 검역이다. 새 검역 delta가 끼면 해시가 달라 종전처럼 묶인다.
        """
        values = dict(zip(_VIEW_COLUMNS, _view_values(view), strict=True))
        output_args = tuple(values[col] for col in _OUTPUT_COLUMNS)
        release_args = (view.signal_forward_bleed, view.input_hash)
        incoming = "ROW(" + ",".join(_output_placeholders()) + ")"
        # ① 활성 판과 같은 산출(사람 교정 표시까지 같아야 한다 — 교정본 위 기계 산출은 ①이 아니다).
        same_active = not skip_same_active and self.db.execute(
            f"""
            UPDATE materialized_view mv SET {_refresh_assignments(keep_edit=False)}
              FROM materialized_view_active ap
             WHERE ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
               AND ap.lang = mv.lang AND ap.block_type = mv.block_type
               AND ap.active_version = mv.version
               AND mv.anime_id = %s AND mv.boundary_n = %s AND mv.lang = %s AND mv.block_type = %s
               AND mv.admin_edited = %s
               -- 내린 뷰에 어드민이 직접 건 재생성은 새 판으로 착지한다(억제 해제 뒤 재게시 동선 —
               -- hidden에서 나가는 전이는 새 판의 draft 착지뿐이다).
               AND NOT (%s::boolean AND mv.status = 'hidden')
               AND {_output_row("mv")} IS NOT DISTINCT FROM {incoming}
            """,
            (
                *_refresh_args(values),
                *_marker(view.key),
                view.admin_edited,
                explicit,
                *release_args,
                *output_args,
            ),
        )
        if same_active:
            return True
        if view.admin_edited or explicit:
            return False
        # ② 활성 판이 교정본이고 이번 산출이 그 교정의 바탕 판(교정 직전 마지막 비교정 판)과 같다.
        kept_edit = self.db.execute(
            f"""
            UPDATE materialized_view mv SET {_refresh_assignments(keep_edit=True)}
              FROM materialized_view_active ap
             WHERE ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
               AND ap.lang = mv.lang AND ap.block_type = mv.block_type
               AND ap.active_version = mv.version
               AND mv.anime_id = %s AND mv.boundary_n = %s AND mv.lang = %s AND mv.block_type = %s
               AND mv.admin_edited
               -- 교정본이 검역 해제된 판이면, 다시 켜진 검역은 같은 입력일 때만 같은 검역이다(①과 같은 가드).
               AND NOT (mv.released_by IS NOT NULL AND NOT mv.signal_forward_bleed
                        AND %s::boolean AND mv.input_hash IS DISTINCT FROM %s::text)
               AND EXISTS (
                   SELECT 1 FROM materialized_view b
                    WHERE b.anime_id = mv.anime_id AND b.boundary_n = mv.boundary_n
                      AND b.lang = mv.lang AND b.block_type = mv.block_type
                      AND b.version = (
                          SELECT max(b2.version) FROM materialized_view b2
                           WHERE b2.anime_id = mv.anime_id AND b2.boundary_n = mv.boundary_n
                             AND b2.lang = mv.lang AND b2.block_type = mv.block_type
                             AND b2.version < mv.version AND NOT b2.admin_edited
                      )
                      AND {_output_row("b")} IS NOT DISTINCT FROM {incoming}
               )
            """,
            (
                *_refresh_args(values),
                *_marker(view.key),
                *release_args,
                *release_args,
                *output_args,
            ),
        )
        return bool(kept_edit)

    def _stack_over_edit(self, view: MaterializedView) -> bool:
        """활성 판이 사람 교정본이면 이번 기계 산출을 **비활성 새 판**으로 쌓고 True — 아니면 손대지 않는다.

        한 트랜잭션이다: 포인터 행을 잠그고 → 같은 산출의 판이 대표 판 위에 이미 있으면 쌓지 않고 → 없으면
        INSERT 뒤 포인터를 교정본으로 되돌린다. 포인터 전진은 표의 트리거가 지므로(앞으로만 움직인다) 새 판을
        넣는 순간 포인터가 따라가고, 같은 트랜잭션에서 되돌려야 밖에서는 교정본이 활성인 상태만 보인다.

        쌓인 판의 상태는 승인 대기 또는 draft다(`stacked_status`) — 대표 판의 승인·게시 상태는 사람이 쓴
        문장에 내려진 것이라 옮겨 오지 않는다. 게시 이력·검역 감사 같은 뷰 축 사실은 종전 새 판과 같이
        승계한다(승계 표식만 거짓 — 이 판은 승계로 선 것이 아니다).

        교정본에는 재조립 판별이 읽는 제조 축만 이번 입력으로 맞춘다(`STACK_REFRESH_FIELDS`) — 맞추지 않으면
        교정본의 옛 입력 해시 때문에 잡마다 같은 입력을 다시 조립하고 심판까지 다시 돈다. 격리 산출이면
        맞추지 않는다(실패한 재조립은 다음 잡이 다시 시도해야 한다).
        """
        with self.db.transaction():
            # 교정본이 아닌 활성 판은 행을 끌어오지 않는다 — 새 판을 쓰는 뷰마다 지나는 자리다.
            row = self.db.fetchone(
                f"""
                SELECT {",".join("mv." + col for col in _VIEW_COLUMNS)}, mv.version AS active_no
                  FROM materialized_view mv {_ACTIVE_JOIN}
                 WHERE mv.anime_id = %s AND mv.boundary_n = %s
                   AND mv.lang = %s AND mv.block_type = %s
                   AND mv.admin_edited
                   FOR UPDATE OF ap
                """,
                _marker(view.key),
            )
            if row is None:
                return False
            edit = _view_of(row)
            if not stacks_over_edit(edit, view, explicit=False):
                return False
            active_no = int(row["active_no"])
            values = dict(zip(_VIEW_COLUMNS, _view_values(view), strict=True))
            already = self.db.fetchone(
                f"""
                SELECT 1 AS present FROM materialized_view b
                 WHERE b.anime_id = %s AND b.boundary_n = %s AND b.lang = %s AND b.block_type = %s
                   AND b.version > %s AND NOT b.admin_edited
                   AND {_output_row("b")} IS NOT DISTINCT FROM ROW({",".join(_output_placeholders())})
                 LIMIT 1
                """,
                (
                    *_marker(view.key),
                    active_no,
                    view.signal_forward_bleed,
                    view.input_hash,
                    *(values[col] for col in _OUTPUT_COLUMNS),
                ),
            )
            if already is None:
                stacked = replace(
                    view,
                    status=stacked_status(edit, view),
                    approved_at=edit.approved_at,
                    published_at=edit.published_at,
                    is_succession=False,
                    succession_from_source=False,
                    released_by=edit.released_by,
                    released_at=edit.released_at,
                    quarantine_confirmed_by=edit.quarantine_confirmed_by,
                    quarantine_confirmed_at=edit.quarantine_confirmed_at,
                )
                self.db.execute(
                    f"""
                    INSERT INTO materialized_view ({",".join(_VIEW_COLUMNS)})
                    VALUES ({",".join(["%s"] * len(_VIEW_COLUMNS))})
                    """,
                    _view_values(stacked),
                )
                self.db.execute(
                    """
                    UPDATE materialized_view_active SET active_version = %s, updated_at = now()
                     WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s
                       AND active_version <> %s
                    """,
                    (active_no, *_marker(view.key), active_no),
                )
            if not view.is_isolated:
                self.db.execute(
                    f"""
                    UPDATE materialized_view mv SET {_stack_refresh_assignments()}
                     WHERE mv.anime_id = %s AND mv.boundary_n = %s AND mv.lang = %s
                       AND mv.block_type = %s AND mv.version = %s
                    """,
                    (*(values[col] for col in STACK_REFRESH_FIELDS), *_marker(view.key), active_no),
                )
        return True

    def get_view(self, key: ViewKey) -> MaterializedView | None:
        row = self.db.fetchone(
            f"""
            SELECT {",".join("mv." + col for col in _VIEW_COLUMNS)}
              FROM materialized_view mv {_ACTIVE_JOIN}
             WHERE mv.anime_id = %s AND mv.boundary_n = %s
               AND mv.lang = %s AND mv.block_type = %s
            """,
            (key.anime_id, key.boundary_n, key.lang, key.block_type),
        )
        return _view_of(row) if row is not None else None

    def active_version(self, key: ViewKey) -> int | None:
        """지금 유효한 판 번호(산출된 적 없으면 None) — 포인터 표를 그대로 읽는다."""
        row = self.db.fetchone(
            """
            SELECT active_version FROM materialized_view_active
             WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s
            """,
            (key.anime_id, key.boundary_n, key.lang, key.block_type),
        )
        return None if row is None else int(row["active_version"])

    def stored_input_hash(self, key: ViewKey) -> str | None:
        """재물질화 판별 ②의 비교 대상 — 행 전체를 끌어오지 않는다(뷰당 1값).

        재생성 예약분은 None이다: 입력이 그대로인 재생성은 해시가 같아 판별 ②도 러너 2단 검증도
        스킵하는데, 두 판정이 함께 읽는 값이 이것 하나다.
        """
        if _marker(key) in self._regen_reserved:
            return None
        row = self.db.fetchone(
            f"""
            SELECT mv.input_hash FROM materialized_view mv {_ACTIVE_JOIN}
             WHERE mv.anime_id = %s AND mv.boundary_n = %s
               AND mv.lang = %s AND mv.block_type = %s
            """,
            (key.anime_id, key.boundary_n, key.lang, key.block_type),
        )
        return None if row is None else str(row["input_hash"])

    def request_regen(self, request: RegenRequest) -> bool:
        """재생성 예약 — 뷰가 실재할 때만 선다(산출된 적 없는 뷰는 재생성 대상이 아니다)."""
        row = self.db.fetchone(
            """
            SELECT 1 AS present FROM materialized_view_active
             WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s
            """,
            (
                request.key.anime_id,
                request.key.boundary_n,
                request.key.lang,
                request.key.block_type,
            ),
        )
        if row is None:
            return False
        self._regen_reserved.add(_marker(request.key))
        if request.explicit:
            self._regen_explicit.add(_marker(request.key))
        merged = join_regen_instructions(
            self._regen_instructions.get(_marker(request.key)), request.instruction
        )
        if merged:
            self._regen_instructions[_marker(request.key)] = merged
        return True

    def regen_instruction(self, key: ViewKey) -> str | None:
        return self._regen_instructions.get(_marker(key))

    def markers(self) -> list[tuple[int, int, str, str]]:
        """저장된 뷰 키 4튜플 전량(재물질화 후보 모수) — payload는 읽지 않는다.

        판이 아니라 **뷰**를 센다: 포인터 표가 곧 산출된 뷰의 목록이라, 판이 쌓인 뷰가 후보 모수에
        판 수만큼 중복으로 들어오지 않는다.
        """
        rows = self.db.fetchall(
            """
            SELECT anime_id, boundary_n, lang, block_type FROM materialized_view_active
             ORDER BY anime_id, boundary_n, lang, block_type
            """
        )
        return [
            (int(r["anime_id"]), int(r["boundary_n"]), str(r["lang"]), str(r["block_type"]))
            for r in rows
        ]

    def pass1_digests(self, anime_id: int) -> dict[tuple[int, int, str, str], str]:
        """활성 판의 뷰 키 → 판별 ② 1패스 지문(빈 값 행은 SQL이 이미 거른다).

        빈 값을 담지 않는 것이 계약이다 — 옛 정의로 기록된 판은 비교할 기준이 없고, 없는 것을
        「같다」로 읽으면 그 뷰가 core 조립 없이 스킵된다(무증상 스테일).
        """
        rows = self.db.fetchall(
            f"""
            SELECT mv.anime_id, mv.boundary_n, mv.lang, mv.block_type, mv.prefix_pass1_digest
              FROM materialized_view mv {_ACTIVE_JOIN}
             WHERE mv.anime_id = %s AND mv.prefix_pass1_digest <> ''
             ORDER BY mv.anime_id, mv.boundary_n, mv.lang, mv.block_type
            """,
            (anime_id,),
        )
        return {
            (int(r["anime_id"]), int(r["boundary_n"]), str(r["lang"]), str(r["block_type"])): str(
                r["prefix_pass1_digest"]
            )
            for r in rows
        }

    def cast_gate_outcome(self, anime_id: int) -> CastGateOutcome | None:
        """직전 게이트 관측 행 — 전이 관측·히스테리시스의 직전 상태 원천(없으면 None)."""
        row = self.db.fetchone(
            "SELECT active, match_ratio, confident_total, matched, dropped, unmatched,"
            " registry_digest FROM cast_gate_outcome WHERE anime_id = %s",
            (anime_id,),
        )
        if row is None:
            return None
        return CastGateOutcome(
            anime_id=anime_id,
            active=bool(row["active"]),
            match_ratio=float(row["match_ratio"]),
            confident_total=int(row["confident_total"]),
            matched=int(row["matched"]),
            dropped=tuple(row["dropped"] or ()),
            unmatched=tuple(row["unmatched"] or ()),
            registry_digest=row.get("registry_digest"),
        )

    def put_cast_gate_outcome(self, outcome: CastGateOutcome) -> None:
        """게이트 관측 1행 upsert(작품 축) — 같은 입력의 결정적 산출이라 경합 덮어쓰기 무해."""
        self.db.execute(
            """
            INSERT INTO cast_gate_outcome (
                anime_id, active, match_ratio, confident_total, matched, dropped, unmatched,
                registry_digest, updated_at
            ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s, now())
            ON CONFLICT (anime_id) DO UPDATE SET
                active = EXCLUDED.active, match_ratio = EXCLUDED.match_ratio,
                confident_total = EXCLUDED.confident_total, matched = EXCLUDED.matched,
                dropped = EXCLUDED.dropped, unmatched = EXCLUDED.unmatched,
                registry_digest = EXCLUDED.registry_digest, updated_at = now()
            """,
            (
                outcome.anime_id,
                outcome.active,
                outcome.match_ratio,
                outcome.confident_total,
                outcome.matched,
                json_value(list(outcome.dropped)),
                json_value(list(outcome.unmatched)),
                outcome.registry_digest,
            ),
        )

    def replace_cast_gate_entities(self, anime_id: int, rows: Sequence[CastGateEntity]) -> None:
        """인물별 대조 결과·신호를 작품 단위로 지우고 다시 넣는다(한 트랜잭션 — 읽는 쪽이 반쯤 바뀐 표를
        보지 않는다). 다시 만든 뷰가 아니라 작품 전체 기준 산출이라 통째 교체가 맞다(FDH-355)."""
        with self.db.transaction():
            self.db.execute("DELETE FROM cast_gate_entity WHERE anime_id = %s", (anime_id,))
            for row in rows:
                self.db.execute(
                    """
                    INSERT INTO cast_gate_entity (
                        anime_id, entity_id, cast_match, match_kind, candidates, unmatched, dropped,
                        portrait_cast, portrait_reveal, portrait_gap, observed_at
                    ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s, now())
                    """,
                    (
                        anime_id,
                        row.entity_id,
                        row.cast_match,
                        row.match_kind,
                        json_value(list(row.candidates)),
                        row.unmatched,
                        row.dropped,
                        row.portrait_cast,
                        row.portrait_reveal,
                        row.portrait_gap,
                    ),
                )

    def put_card_sources(self, key: ViewKey, rows: Sequence[Mapping[str, Any]]) -> None:
        """카드 출처 곁표를 이 뷰(작품·경계·언어·블록)의 **활성 판** 카드 집합으로 맞춘다.

        판 번호는 쓰는 순간의 활성 포인터에서 읽는다 — 호출자는 판을 쓴 뒤이거나 같은 입력이라 건너뛴
        자리라, 그 판이 곧 이 출처를 계산한 내용이다. 활성 판이 없으면 아무것도 쓰지 않는다. 한 문장
        안에서 지우고 얹는다: 이번 집합에 없는 카드 자리는 지우고, 있는 자리는 값이 다를 때만 고친다
        (스킵 뷰마다 불리는 경로라 같은 값을 매번 다시 쓰지 않는다).
        """
        view = (key.anime_id, key.boundary_n, key.lang, key.block_type)
        self.db.execute(
            """
            WITH av AS (
                SELECT active_version AS v FROM materialized_view_active
                 WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s
            ), incoming AS (
                SELECT * FROM jsonb_to_recordset(%s::jsonb) AS r(
                    view_path TEXT, fold_key TEXT, fact_path TEXT, episode_ordinal INTEGER, sources JSONB
                )
            ), gone AS (
                DELETE FROM materialized_view_card_source cs
                 WHERE cs.anime_id = %s AND cs.boundary_n = %s AND cs.lang = %s AND cs.block_type = %s
                   AND EXISTS (SELECT 1 FROM av)
                   AND NOT EXISTS (SELECT 1 FROM incoming i WHERE i.view_path = cs.view_path)
            )
            """
            + _CARD_SOURCE_UPSERT,
            (*view, json_value([dict(r) for r in rows]), *view, *view),
        )

    def copy_card_sources(self, source: ViewKey, target: ViewKey) -> None:
        """원어 뷰의 출처를 번역 뷰로 옮겨 싣는다 — 원어 **활성 판**에 묶인 행만, 번역 활성 판에 묶어서.

        호출자는 번역 판이 그 원어 판에서 만들어졌거나 같은 입력임을 확인한 자리다. 원어 활성 판에 묶인
        행이 없으면(그 판의 출처를 아직 못 실었다) 번역 행을 그대로 둔다 — 번역 행은 자기 판에 묶여
        있어 그 판에는 여전히 맞다.
        """
        src = (source.anime_id, source.boundary_n, source.lang, source.block_type)
        dst = (target.anime_id, target.boundary_n, target.lang, target.block_type)
        self.db.execute(
            """
            WITH sv AS (
                SELECT active_version AS v FROM materialized_view_active
                 WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s
            ), av AS (
                SELECT active_version AS v FROM materialized_view_active
                 WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s
            ), incoming AS (
                SELECT c.view_path, c.fold_key, c.fact_path, c.episode_ordinal, c.sources
                  FROM materialized_view_card_source c JOIN sv ON c.view_version = sv.v
                 WHERE c.anime_id = %s AND c.boundary_n = %s AND c.lang = %s AND c.block_type = %s
            ), gone AS (
                DELETE FROM materialized_view_card_source cs
                 WHERE cs.anime_id = %s AND cs.boundary_n = %s AND cs.lang = %s AND cs.block_type = %s
                   AND EXISTS (SELECT 1 FROM av) AND EXISTS (SELECT 1 FROM incoming)
                   AND NOT EXISTS (SELECT 1 FROM incoming i WHERE i.view_path = cs.view_path)
            )
            """
            + _CARD_SOURCE_UPSERT,
            (*src, *dst, *src, *dst, *dst),
        )

    def rebuild_pending(self, anime_id: int) -> list[RebuildPendingRow]:
        """그 작품의 다시 만들어질 뷰 기록(뷰 4튜플 오름차순)."""
        rows = self.db.fetchall(
            """
            SELECT anime_id, boundary_n, lang, block_type, cause, expected_input_hash,
                   recorded_job_id, recorded_at
              FROM view_rebuild_pending WHERE anime_id = %s
             ORDER BY boundary_n, lang, block_type
            """,
            (anime_id,),
        )
        return [
            RebuildPendingRow(
                key=ViewKey(
                    anime_id=int(r["anime_id"]),
                    boundary_n=int(r["boundary_n"]),
                    lang=r["lang"],
                    block_type=r["block_type"],
                ),
                cause=r["cause"],
                expected_input_hash=r["expected_input_hash"],
                recorded_job_id=r["recorded_job_id"],
                recorded_at=r["recorded_at"],
            )
            for r in rows
        ]

    def replace_rebuild_pending(
        self, anime_id: int, rows: Sequence[RebuildPendingRow], *, job_id: Any, at: Any
    ) -> None:
        """작품 기록을 지우고 얹기 — 한 트랜잭션. 기록 잡 행이 `running`이 아니면 예외로 되돌린다.

        가드를 같은 트랜잭션 안에서 보는 이유: 치유로 failed가 된 옛 잡이 늦게 이 자리에 오면, 새 잡이 쓴
        기록을 낡은 비교 결과로 덮는다. 잡 행을 잠가 그 사이 전이도 막는다.
        """
        with self.db.transaction():
            guard = self.db.fetchone(
                "SELECT 1 AS ok FROM pipeline_job WHERE job_id = %s AND status = 'running' FOR UPDATE",
                (str(job_id),),
            )
            if guard is None:
                msg = f"다시 만들어질 뷰 기록 교체 거부 — 잡 {job_id}가 실행 중이 아니다"
                raise RebuildRecordGuardFailed(msg)
            self.db.execute("DELETE FROM view_rebuild_pending WHERE anime_id = %s", (anime_id,))
            if rows:
                self.db.executemany(
                    """
                    INSERT INTO view_rebuild_pending (
                        anime_id, boundary_n, lang, block_type, cause, expected_input_hash,
                        recorded_job_id, recorded_at
                    ) VALUES (%s,%s,%s,%s,%s,%s,%s,%s)
                    """,
                    [
                        (
                            row.key.anime_id,
                            row.key.boundary_n,
                            row.key.lang,
                            row.key.block_type,
                            row.cause,
                            row.expected_input_hash,
                            str(job_id),
                            at,
                        )
                        for row in rows
                    ],
                )

    def resolve_rebuild_pending(self, key: ViewKey) -> None:
        self.db.execute(
            "DELETE FROM view_rebuild_pending"
            " WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s",
            (key.anime_id, key.boundary_n, key.lang, key.block_type),
        )

    def resolve_rebuild_pending_translation(self, key: ViewKey) -> None:
        self.db.execute(
            """
            DELETE FROM view_rebuild_pending p
             WHERE p.anime_id = %s AND p.boundary_n = %s AND p.lang = %s AND p.block_type = %s
               AND NOT EXISTS (
                   SELECT 1 FROM view_rebuild_pending s
                    WHERE s.anime_id = p.anime_id AND s.boundary_n = p.boundary_n
                      AND s.block_type = p.block_type AND s.lang = 'en')
            """,
            (key.anime_id, key.boundary_n, key.lang, key.block_type),
        )

    def name_reveal_pending(self, anime_id: int) -> list[NameRevealPendingRow]:
        """그 작품의 반영 대기 공개 회차 기록 행(뷰 4튜플·이름 키 오름차순) — 붙든 행은 빼고."""
        return self._name_reveal_rows(anime_id, held=False)

    def name_reveal_holds(self, anime_id: int) -> list[NameRevealPendingRow]:
        """그 작품의 사람 확인 대기로 붙든 기록 행(뷰 4튜플·이름 키 오름차순) — 검증·진단 읽기."""
        return self._name_reveal_rows(anime_id, held=True)

    def _name_reveal_rows(self, anime_id: int, *, held: bool) -> list[NameRevealPendingRow]:
        rows = self.db.fetchall(
            """
            SELECT anime_id, boundary_n, lang, block_type, name_key, direction, baseline_reveal_start,
                   surface_hit, change_id, recorded_at, held_version, held_at
              FROM name_reveal_rebuild_pending
             WHERE anime_id = %s AND (held_version IS NOT NULL) = %s
             ORDER BY boundary_n, lang, block_type, name_key
            """,
            (anime_id, held),
        )
        return [
            NameRevealPendingRow(
                key=ViewKey(
                    anime_id=int(r["anime_id"]),
                    boundary_n=int(r["boundary_n"]),
                    lang=r["lang"],
                    block_type=r["block_type"],
                ),
                name_key=r["name_key"],
                direction=r["direction"],
                baseline_reveal_start=r["baseline_reveal_start"],
                surface_hit=bool(r["surface_hit"]),
                change_id=r["change_id"],
                recorded_at=r["recorded_at"],
                held_version=r["held_version"],
                held_at=r["held_at"],
            )
            for r in rows
        ]

    def resolve_name_reveal_pending(self, key: ViewKey, rows: Sequence[NameRevealPendingRow]) -> None:
        """읽은 행을 정리한다 — 기록 시각이 다르면(읽은 뒤 다시 저장) 그 행은 손대지 않는다.

        대표 판이 사람 수정본이고 글자 일치 행이면 지우지 않고 그 대표 판 번호로 붙든다: 잡은 새 판을 이력에만
        쌓았거나(같은 기계 판이 이미 쌓여 있어 새 판이 없었거나) 같음으로 판정했을 뿐 대표 판의 이름은
        그대로라, 지우면 사람이 고칠 자리의 신호가 사라진다. 나머지 읽은 행은 지운다.

        정리 전에 그 행들을 이름 키 바이트 순으로 잠근다 — 어드민 저장이 정책 줄을 같은 순서로 잠근 뒤 기록
        행을 쓰므로, 한 뷰의 여러 이름 행을 순서 없이 다루면 저장과 서로를 기다리는 교착이 날 수 있다.
        """
        if not rows:
            return
        params = (
            [row.name_key for row in rows],
            [row.recorded_at for row in rows],
            key.anime_id,
            key.boundary_n,
            key.lang,
            key.block_type,
        )
        with self.db.transaction():
            self.db.fetchall(
                """
                SELECT 1 AS locked
                  FROM name_reveal_rebuild_pending p
                  JOIN unnest(%s::text[], %s::timestamptz[]) AS r(name_key, recorded_at)
                    ON p.name_key = r.name_key AND p.recorded_at = r.recorded_at
                 WHERE p.anime_id = %s AND p.boundary_n = %s AND p.lang = %s AND p.block_type = %s
                 ORDER BY p.name_key COLLATE "C"
                   FOR UPDATE OF p
                """,
                params,
            )
            self.db.execute(
                """
                UPDATE name_reveal_rebuild_pending p
                   SET held_version = ap.active_version, held_at = now()
                  FROM unnest(%s::text[], %s::timestamptz[]) AS r(name_key, recorded_at),
                       materialized_view_active ap
                  JOIN materialized_view mv
                    ON mv.anime_id = ap.anime_id AND mv.boundary_n = ap.boundary_n
                   AND mv.lang = ap.lang AND mv.block_type = ap.block_type
                   AND mv.version = ap.active_version
                 WHERE p.name_key = r.name_key AND p.recorded_at = r.recorded_at
                   AND p.anime_id = %s AND p.boundary_n = %s AND p.lang = %s AND p.block_type = %s
                   AND p.held_version IS NULL AND p.surface_hit AND mv.admin_edited
                   AND ap.anime_id = p.anime_id AND ap.boundary_n = p.boundary_n
                   AND ap.lang = p.lang AND ap.block_type = p.block_type
                """,
                params,
            )
            self.db.execute(
                """
                DELETE FROM name_reveal_rebuild_pending p
                 USING unnest(%s::text[], %s::timestamptz[]) AS r(name_key, recorded_at)
                 WHERE p.name_key = r.name_key AND p.recorded_at = r.recorded_at
                   AND p.anime_id = %s AND p.boundary_n = %s AND p.lang = %s AND p.block_type = %s
                   AND p.held_version IS NULL
                """,
                params,
            )

    def prune_stale_name_reveal_holds(self, anime_id: int) -> None:
        """붙든 대표 판이 더 이상 대표가 아닌 붙듦 행을 지운다(재교정·판 선택·축 정리 — 이미 꺼진 표시)."""
        self.db.execute(
            """
            DELETE FROM name_reveal_rebuild_pending p
             WHERE p.anime_id = %s AND p.held_version IS NOT NULL
               AND NOT EXISTS (
                   SELECT 1 FROM materialized_view_active ap
                    WHERE ap.anime_id = p.anime_id AND ap.boundary_n = p.boundary_n
                      AND ap.lang = p.lang AND ap.block_type = p.block_type
                      AND ap.active_version = p.held_version)
            """,
            (anime_id,),
        )

    def record_name_reveal_drift(self, rows: Sequence[NameRevealPendingRow]) -> None:
        """잡 끝 대조가 찾은 뷰 × 이름을 기록한다(있으면 덮어쓴다 — 기준값은 이번 잡이 그 판을 만든 값이다).

        변경 번호는 그 이름의 마지막 변경 기록이다(공개 회차를 옮긴 그 저장). 기록 시각은 지금이라, 이번 잡이
        계획 때 읽은 행과 갈려 이번 잡의 정리에 걸리지 않는다. 사람 확인 대기로 붙든 행이면 붙듦을 풀어 다시
        반영 대기로 둔다.
        """
        if not rows:
            return
        self.db.executemany(
            """
            INSERT INTO name_reveal_rebuild_pending AS q (
                anime_id, boundary_n, lang, block_type, name_key, direction, baseline_reveal_start,
                surface_hit, change_id, recorded_at
            )
            VALUES (
                %s, %s, %s, %s, %s, %s, %s, %s,
                COALESCE((SELECT max(c.change_id) FROM name_reveal_change c
                           WHERE c.anime_id = %s AND c.name_key = %s), 0),
                now()
            )
            ON CONFLICT ON CONSTRAINT name_reveal_rebuild_pending_pkey DO UPDATE SET
                direction             = EXCLUDED.direction,
                baseline_reveal_start = EXCLUDED.baseline_reveal_start,
                surface_hit           = EXCLUDED.surface_hit,
                change_id             = EXCLUDED.change_id,
                recorded_at           = EXCLUDED.recorded_at,
                held_version          = NULL,
                held_at               = NULL
            """,
            [
                (
                    row.key.anime_id,
                    row.key.boundary_n,
                    row.key.lang,
                    row.key.block_type,
                    row.name_key,
                    row.direction,
                    row.baseline_reveal_start,
                    row.surface_hit,
                    row.key.anime_id,
                    row.name_key,
                )
                for row in rows
            ],
        )

    def card_sources(self, key: ViewKey) -> list[dict[str, Any]]:
        """곁표 행(카드 자리 오름차순, 묶인 판 번호 포함) — 검증·진단 읽기."""
        return self.db.fetchall(
            """
            SELECT view_path, view_version, fold_key, fact_path, episode_ordinal, sources
              FROM materialized_view_card_source
             WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s
             ORDER BY view_path
            """,
            (key.anime_id, key.boundary_n, key.lang, key.block_type),
        )

    def compaction_digests(self, anime_id: int) -> dict[tuple[int, int, str, str], str]:
        """카드를 실은 활성 판의 뷰 키 → 카드 본문 지문(빈 값 행은 SQL이 이미 거른다).

        `markers`와 같은 규율로 payload를 읽지 않는다 — 컬럼 다섯이 전부다.
        """
        rows = self.db.fetchall(
            f"""
            SELECT mv.anime_id, mv.boundary_n, mv.lang, mv.block_type, mv.compaction_body_digest
              FROM materialized_view mv {_ACTIVE_JOIN}
             WHERE mv.anime_id = %s AND mv.compaction_body_digest <> ''
             ORDER BY mv.anime_id, mv.boundary_n, mv.lang, mv.block_type
            """,
            (anime_id,),
        )
        return {
            (int(r["anime_id"]), int(r["boundary_n"]), str(r["lang"]), str(r["block_type"])): str(
                r["compaction_body_digest"]
            )
            for r in rows
        }


def _marker(key: ViewKey) -> tuple[int, int, str, str]:
    return (key.anime_id, key.boundary_n, key.lang, key.block_type)


# 산출 축 비교의 자리표시자 타입 — NULL 바인딩이 섞이면 행 비교가 타입을 못 정하므로 명시한다.
_OUTPUT_CASTS: dict[str, str] = {
    "payload": "jsonb",
    "signal_forward_bleed": "boolean",
    "signal_harness": "boolean",
    "signal_enriched_auto": "boolean",
    "signal_name_auto": "boolean",
    "signal_masking_fallback": "boolean",
    "signal_isolation": "boolean",
    "gate1_passed": "boolean",
    "gate2_passed": "boolean",
    "isolation_marker": "text",
    "mask_token_count": "integer",
    "card_target": "jsonb",
}


def _output_placeholders() -> list[str]:
    return [f"%s::{_OUTPUT_CASTS[col]}" for col in _OUTPUT_COLUMNS]


def _output_row(alias: str) -> str:
    """저장 판의 산출 축 ROW — 검역 신호만 해제 존중으로 읽는다(인자 2개: 들어온 신호·입력 해시).

    사람이 해제한 판(해제 행위자 있음·신호 내려감)에 같은 입력 해시로 신호가 켜진 산출이 오면 저장 신호를
    켜진 것으로 읽어 같은 산출이 되게 한다 — 제자리 갱신은 신호를 건드리지 않으므로 해제 상태가 남는다.
    """
    cols = []
    for col in _OUTPUT_COLUMNS:
        if col == "signal_forward_bleed":
            cols.append(
                f"(CASE WHEN {alias}.released_by IS NOT NULL AND NOT {alias}.signal_forward_bleed"
                f" AND %s::boolean AND {alias}.input_hash = %s::text"
                f" THEN true ELSE {alias}.signal_forward_bleed END)"
            )
        else:
            cols.append(f"{alias}.{col}")
    return "ROW(" + ",".join(cols) + ")"


def _refresh_assignments(*, keep_edit: bool) -> str:
    """제조 축 SET 절. 교정본을 남기는 갈래(②)는 가림 표면을 교정본에 토큰이 남아 있을 때만 갱신한다 —
    사람이 토큰을 다 지운 본문에 기계의 가림 이유를 얹으면 「가린 것 0건인데 이유 N건」 행이 된다."""
    parts = []
    for col in _REFRESH_COLUMNS:
        if keep_edit and col == "masked_surfaces":
            parts.append(f"{col} = CASE WHEN mv.mask_token_count > 0 THEN %s::text[] ELSE mv.{col} END")
        elif col == "generated_trace_id":
            # 런 채널 밖 쓰기(trace 없음)가 기존 스탬프를 NULL로 지우지 않게 한다.
            parts.append(f"{col} = COALESCE(%s, mv.{col})")
        else:
            parts.append(f"{col} = %s")
    return ",".join(parts)


def _refresh_args(values: dict[str, Any]) -> tuple[Any, ...]:
    return tuple(values[col] for col in _REFRESH_COLUMNS)


def _stack_refresh_assignments() -> str:
    """교정본 위에 판을 쌓을 때 교정본에 맞추는 제조 축 SET 절(인자 = `STACK_REFRESH_FIELDS` 순서).

    가림 표면은 ②와 같은 규칙으로 교정본에 토큰이 남아 있을 때만 갱신한다."""
    parts = []
    for col in STACK_REFRESH_FIELDS:
        if col == "masked_surfaces":
            parts.append(f"{col} = CASE WHEN mv.mask_token_count > 0 THEN %s::text[] ELSE mv.{col} END")
        else:
            parts.append(f"{col} = %s")
    return ",".join(parts)


def _view_values(view: MaterializedView) -> Sequence[Any]:
    """모델 → 컬럼 값(`_VIEW_COLUMNS` 순서). payload만 JSONB 래핑.

    게시 소유 컬럼도 담는다 — 직전 판이 **없을 때만** 쓰이는 값이다(첫 판은 승계가 아니다).
    """
    return (
        view.key.anime_id,
        view.key.boundary_n,
        view.key.lang,
        view.key.block_type,
        view.status,
        view.input_hash,
        view.prose_input_hash,
        json_value(dict(view.payload)),
        view.signal_forward_bleed,
        view.signal_harness,
        view.signal_enriched_auto,
        view.signal_name_auto,
        view.signal_masking_fallback,
        view.signal_isolation,
        view.gate1_passed,
        view.gate2_passed,
        view.isolation_marker,
        view.mask_token_count,
        list(view.masked_surfaces),  # TEXT[] — 어댑터가 시퀀스를 배열로 바인딩(튜플 아님)
        json_value(targets_payload(view.card_targets)),
        list(view.prefix_grounded_entities),  # TEXT[] — 어댑터가 시퀀스를 배열로 바인딩
        list(view.prefix_grounded_surfaces),
        view.prose_hash_epoch,
        view.compaction_body_digest,
        view.prefix_pass1_digest,
        view.harness_repair_rounds,
        view.harness_stop_reason,
        json_value(dict(view.source_snapshot)),
        json_value(dict(view.build_recipe)),
        view.judge_input_digest,
        json_value(dict(view.repair_memo)),
        view.generated_trace_id,
        view.admin_edited,
        view.approved_at,
        view.published_at,
        view.is_succession,
        view.succession_from_source,
        view.released_by,
        view.released_at,
        view.quarantine_confirmed_by,
        view.quarantine_confirmed_at,
    )


def _view_of(row: dict[str, Any]) -> MaterializedView:
    return MaterializedView(
        key=ViewKey(
            anime_id=int(row["anime_id"]),
            boundary_n=int(row["boundary_n"]),
            lang=str(row["lang"]),
            block_type=str(row["block_type"]),
        ),
        status=row["status"],
        input_hash=row["input_hash"],
        prose_input_hash=row["prose_input_hash"],
        payload=row["payload"] or {},
        signal_forward_bleed=row["signal_forward_bleed"],
        signal_harness=row["signal_harness"],
        signal_enriched_auto=row["signal_enriched_auto"],
        signal_name_auto=row["signal_name_auto"],
        signal_masking_fallback=row["signal_masking_fallback"],
        signal_isolation=row["signal_isolation"],
        gate1_passed=row["gate1_passed"],
        gate2_passed=row["gate2_passed"],
        isolation_marker=row["isolation_marker"],
        mask_token_count=int(row["mask_token_count"]),
        masked_surfaces=tuple(row["masked_surfaces"] or ()),
        card_targets=targets_of(row.get("card_target")),
        prefix_grounded_entities=tuple(row.get("prefix_grounded_entities") or ()),
        prefix_grounded_surfaces=tuple(row.get("prefix_grounded_surfaces") or ()),
        prose_hash_epoch=int(row.get("prose_hash_epoch") or 0),
        compaction_body_digest=str(row.get("compaction_body_digest") or ""),
        prefix_pass1_digest=str(row.get("prefix_pass1_digest") or ""),
        harness_repair_rounds=int(row["harness_repair_rounds"] or 0),
        harness_stop_reason=str(row.get("harness_stop_reason") or ""),
        source_snapshot=row.get("source_snapshot") or {},
        build_recipe=row.get("build_recipe") or {},
        judge_input_digest=str(row.get("judge_input_digest") or ""),
        repair_memo=row.get("repair_memo") or {},
        generated_trace_id=row["generated_trace_id"],
        admin_edited=bool(row["admin_edited"]),
        approved_at=row["approved_at"],
        published_at=row["published_at"],
        is_succession=row["is_succession"],
        succession_from_source=row["succession_from_source"],
        released_by=row["released_by"],
        released_at=row["released_at"],
        quarantine_confirmed_by=row["quarantine_confirmed_by"],
        quarantine_confirmed_at=row["quarantine_confirmed_at"],
    )


def source_hash(source: str) -> str:
    """캐시 키 해시 — 원문 길이가 btree 엔트리 상한을 넘어도 키가 성립하게(0037 주석)."""
    return hashlib.sha256(source.encode("utf-8")).hexdigest()


@dataclass
class PgTranslationCache(TranslationCache):
    """네임스페이스 하나의 캐시 — 읽기는 메모리, 쓰기는 DB 통과.

    `TranslationCache`를 상속하는 이유는 `Localizer`가 그 타입을 인자로 받기 때문이다(계약 표면
    변경 없이 영속만 얹는다).
    """

    db: PgDatabase | None = None
    namespace: str = ""
    entries: dict[str, str] = field(default_factory=dict)

    def put(self, source: str, translated: str) -> None:
        super().put(source, translated)
        if self.db is None:  # pragma: no cover - 조립 실수 방어
            return
        # 출처도 함께 덮는다 — 같은 원문을 새 제조법으로 다시 옮겼으면 그 행은 이제 새 제조법의 번역이다.
        self.db.execute(
            """
            INSERT INTO translation_cache (namespace, source_hash, source_text, translated_text, origin)
            VALUES (%s,%s,%s,%s,%s)
            ON CONFLICT (namespace, source_hash) DO UPDATE SET
                translated_text = EXCLUDED.translated_text,
                origin = EXCLUDED.origin
            """,
            (self.namespace, source_hash(source), source, translated, self.recipe),
        )

    def evict(self, sources: Iterable[str]) -> int:
        """무효화도 쓰기 통과다 — 메모리에서만 지우면 다음 프로세스가 DB에서 옛 번역을 되읽는다.

        재번역 명령의 무효화는 「이 번역이 틀렸다」는 사람 판정이라 잡 수명으로 두면 안 된다(예약은
        그 잡 안에서 완결되지만, 캐시는 잡을 넘는 자산이다).
        """
        targets = [s for s in sources if s in self.entries]
        removed = super().evict(targets)
        if removed and self.db is not None:
            self.db.execute(
                "DELETE FROM translation_cache WHERE namespace = %s AND source_hash = ANY(%s)",
                (self.namespace, [source_hash(s) for s in targets]),
            )
        return removed


@dataclass
class PostgresTranslationCacheStore:
    """`TranslationCacheStore` 포트의 PostgreSQL 구현 — 잡을 넘는 번역 재사용."""

    db: PgDatabase
    _caches: dict[str, PgTranslationCache] = field(default_factory=dict, repr=False)
    _lock: Any = field(default_factory=threading.Lock, repr=False, compare=False)

    def cache_for(self, namespace: str, *, recipe: str = "") -> TranslationCache:
        """같은 네임스페이스면 **같은 인스턴스**를 돌려준다(쓰기 공유 — 포트 계약).

        조회·적재·등록을 한 락 구간에 둔다 — 병렬 물질화 워커가 콜드 스타트에 동시 진입하면
        check-then-act가 갈라져 워커마다 다른 인스턴스를 쥐고(쓰기 공유 무효) 같은 원문을 워커
        수만큼 재번역한다("신규 문자열만 LLM" 위반). 네임스페이스 전량 SELECT는 런당 1회라
        락 아래 두어도 병목이 아니다.
        """
        with self._lock:
            cached = self._caches.get(namespace)
            if cached is not None:
                if recipe:
                    cached.recipe = recipe
                return cached
            rows = self.db.fetchall(
                """
                SELECT source_text, translated_text, origin FROM translation_cache WHERE namespace = %s
                """,
                (namespace,),
            )
            cache = PgTranslationCache(
                db=self.db,
                namespace=namespace,
                entries={r["source_text"]: r["translated_text"] for r in rows},
                recipe=recipe,
                origins={r["source_text"]: r["origin"] for r in rows if r.get("origin")},
            )
            self._caches[namespace] = cache
            return cache

    @property
    def cached_strings(self) -> int:
        """진단 축 — 이 프로세스가 붙잡은 네임스페이스들의 누적 문자열 수."""
        return sum(len(cache.entries) for cache in self._caches.values())


@dataclass
class PostgresViewReviewReasonSink:
    """`ViewReviewReasonSink`의 PostgreSQL 구현 — 뷰 검수 사유 적재(DDL 정본 0101·0119).

    **뷰 4튜플 단위 전량 교체**가 계약이다(뷰 행과 같은 수명): 지운 뒤 다시 넣는다. upsert만 하면
    이번 재물질화에서 사라진 사유가 행으로 남아, 꺼진 신호를 설명하는 사유가 화면에 계속 뜬다.

    쓰는 행마다 **그 사유가 설명하는 판 번호**를 함께 찍는다. 교체 계약만으로는 부족하다는 것이
    실측이었다 — 새 판을 쓰고 이 적재까지 오지 못한 경로가 하나만 있어도 옛 판의 사유가 남고,
    남은 뒤에는 낡았다는 사실 자체가 데이터에 없어 표면이 그것을 걸러낼 수 없다. 판 번호는 방금
    쓴 판을 가리키는 활성 포인터에서 한 문장 안에 읽는다(호출 순서가 뷰 쓰기 → 사유 적재다).
    포인터가 없으면 그 4튜플에 뷰 행이 없다는 뜻이라 NULL이다 — 노출 표면이 걸러 낸다.

    **비차단**: 이 어댑터도 뷰 상태·게시 컬럼을 건드리지 않는다(사유 ≠ 게이팅).
    """

    db: PgDatabase

    def record_reasons(self, key: Any, reasons: Sequence[Any]) -> None:
        marker = (key.anime_id, key.boundary_n, key.lang, key.block_type)
        with self.db.transaction():
            self.db.execute(
                """
                DELETE FROM view_review_reason
                WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s
                """,
                marker,
            )
            if not reasons:
                return
            self.db.executemany(
                """
                INSERT INTO view_review_reason (
                    anime_id, boundary_n, lang, block_type, reason_kind, reason_code, detail,
                    view_version
                ) VALUES (
                    %s, %s, %s, %s, %s, %s, %s,
                    (SELECT ap.active_version
                       FROM materialized_view_active ap
                      WHERE ap.anime_id = %s AND ap.boundary_n = %s
                        AND ap.lang = %s AND ap.block_type = %s)
                )
                """,
                [
                    (*marker, r.kind, r.code, json_value(dict(r.detail)), *marker)
                    for r in reasons
                ],
            )

    def reasons_for(self, key: Any) -> list[dict[str, Any]]:
        """그 뷰의 사유 행(어드민 표면·왕복 검증 축) — 종류 오름차순.

        판 번호를 함께 낸다: 사유가 어느 판을 설명하는지가 곧 그 사유의 유효 여부다.
        """
        return [
            dict(row)
            for row in self.db.fetchall(
                """
                SELECT reason_kind, reason_code, detail, view_version
                FROM view_review_reason
                WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s
                ORDER BY reason_kind
                """,
                (key.anime_id, key.boundary_n, key.lang, key.block_type),
            )
        ]


@dataclass
class PostgresSemanticReviewSink:
    """`SemanticReviewSink`의 PostgreSQL 구현 — 의미 누수 자문 기록(DDL 정본 0053).

    **비차단 계약**을 저장 계층에서도 지킨다: 판정 값이 무엇이든 이 어댑터는 뷰 상태·게시 컬럼을
    건드리지 않는다(자문 ≠ 게이팅). 멱등 축은 자문 식별 키(뷰 4튜플·프로즈 해시·프롬프트
    버전)이고 같은 키 재자문은 덮어쓴다.
    """

    db: PgDatabase

    def record(self, reviews: Sequence[Any]) -> None:
        rows = [
            (
                r.key.anime_id,
                r.key.boundary_n,
                r.key.lang,
                r.key.block_type,
                r.prose_hash,
                r.prompt_version,
                r.leak_suspected,
                r.note,
                r.failed,
                getattr(r, "severity", "none"),
                json_value(r.evidence_json() if hasattr(r, "evidence_json") else []),
            )
            for r in reviews
        ]
        self.db.executemany(
            """
            INSERT INTO semantic_review (
                anime_id, boundary_n, lang, block_type, prose_hash, prompt_version,
                leak_suspected, note, failed, severity, evidence
            ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s)
            ON CONFLICT (anime_id, boundary_n, lang, block_type, prose_hash, prompt_version)
            DO UPDATE SET
                leak_suspected = EXCLUDED.leak_suspected,
                note = EXCLUDED.note,
                failed = EXCLUDED.failed,
                severity = EXCLUDED.severity,
                evidence = EXCLUDED.evidence,
                created_at = now()
            """,
            rows,
        )

    def rekey(self, key: Any, old_prose_hash: str, new_prose_hash: str, prompt_version: str) -> None:
        """같은 게시본의 자문을 새 프로즈 해시로 옮긴다(자문 시각은 그대로).

        새 키에 이미 행이 있으면 옮기지 않는다 — 새 자문을 옛 판정으로 덮지 않는다.
        """
        self.db.execute(
            """
            UPDATE semantic_review SET prose_hash = %s
            WHERE anime_id = %s AND boundary_n = %s AND lang = %s AND block_type = %s
              AND prose_hash = %s AND prompt_version = %s
              AND NOT EXISTS (
                  SELECT 1 FROM semantic_review n
                  WHERE n.anime_id = %s AND n.boundary_n = %s AND n.lang = %s
                    AND n.block_type = %s AND n.prose_hash = %s AND n.prompt_version = %s
              )
            """,
            (
                new_prose_hash,
                key.anime_id, key.boundary_n, key.lang, key.block_type,
                old_prose_hash, prompt_version,
                key.anime_id, key.boundary_n, key.lang, key.block_type,
                new_prose_hash, prompt_version,
            ),
        )

    def reviewed_keys(self, anime_id: int) -> set[tuple[int, int, str, str, str, str]]:
        """이미 자문한 식별 키(배치 승계 축 — 프로즈 불변 재물질화는 LLM 콜 0)."""
        rows = self.db.fetchall(
            """
            SELECT anime_id, boundary_n, lang, block_type, prose_hash, prompt_version
            FROM semantic_review WHERE anime_id = %s
            """,
            (anime_id,),
        )
        return {
            (
                r["anime_id"],
                r["boundary_n"],
                r["lang"],
                r["block_type"],
                r["prose_hash"],
                r["prompt_version"],
            )
            for r in rows
        }
