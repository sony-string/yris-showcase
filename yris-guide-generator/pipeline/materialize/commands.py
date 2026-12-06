"""재생성·교정 명령 소화기 3종 — `block_regen`·`retranslate`·`delta_correct`.

세 유형은 **대상이 뷰 4튜플**(`{anime_id, boundary_n, lang, block_type}`)이라 소유가 물질화다.
적재(쓰기 계약 ②)는 이미 완비였고 없던 것은 소화 쪽이다 — 등록이 없으면 어드민이 적재한 명령이
영구 미소화로 남아 그 작품의 잡마다 실패 마커만 쌓인다.

## 소화가 하는 일(공통 규율)

소화기는 **표식·상태 변경까지**다. 실제 재생성·재번역은 그 잡의 물질화 단계가 한다 — 소화 시점은
노드 루프 **앞**이라, 여기서 남긴 표식이 같은 잡의 물질화에 그대로 실린다. 소화기가 직접 LLM을
부르지 않는 이유는 그렇게 하면 명령 소화가 잡 예산·격리·재시도 밖에서 도는 두 번째 실행 경로가
되기 때문이다.

## 재물질화 트리거 축과 만나는 지점

재물질화 판별은 2단계다 — ① 후보 산술(장부의 트리거) ② 후보별 무LLM 프리픽스 해시 비교. 세 유형이
이 축과 만나는 방식이 서로 다르다:

- `delta_correct`의 **근원 사실 교정**은 입력이 실제로 바뀐다. 교정판 delta 버전을 append하면 활성
  포인터가 넘어가고 입력 해시 성분(활성 delta 버전)이 달라져 ②가 자연히 통과한다. 트리거는 append
  경로가 이미 장부에 남긴다(추가 배선 없음).
- `delta_correct`의 **뷰 직접 교정**은 이 축을 아예 타지 않는다. 게시본 payload를 그 자리에서 고쳐
  새 판으로 적재하므로 재물질화가 필요 없고, 입력 해시도 그대로라 ②가 이 뷰를 후보로 세우지도
  않는다. **다른 이유로** 그 뷰가 다시 만들어져 산출이 달라져도 교정본이 대표 자리에 남고 새 산출은
  판으로만 쌓인다 — 대표로 올리는 것은 검수자다(`materialized_view.admin_edited`가 판 축의 표시).
- `block_regen`·`retranslate`는 **입력이 그대로**다(같은 delta·같은 글로서리·같은 정책). 해시가 같아
  ②가 스킵하고 러너 2단 검증(`exists`)도 스킵하므로, 두 판정이 함께 읽는 단 하나의 값
  (`stored_input_hash`)을 그 뷰에 한해 **미상**으로 만든다 — 저장 슬롯의 재생성 예약이 그것이다.
  예약된 뷰는 ②에서 「저장 해시 없음 = 재생성」으로 갈리고 `exists`도 False가 돼 러너가 실제로
  다시 태운다. 예약은 그 뷰가 다시 쓰이는 순간(`write_view`) 풀린다.

후보 산술(①)은 장부의 전 뷰 sweep을 쓴다. 뷰 4튜플을 그대로 담는 축이 장부에 없기 때문이다 —
정확한 반경은 저장 슬롯의 예약이 들고 있고 ②가 그것을 읽으므로, 넓게 낸 후보는 ②에서 예약된 뷰
하나로 좁혀진다(과포함 = 안전 방향이고 ②가 비용을 흡수한다는 기존 규율 그대로).

## 승계

`block_regen`·`retranslate`가 낳는 새 산출은 **사람이 아직 보지 않은 기계 산출**이다. 어드민이 승인한
것은 「다시 뽑아라」는 요청이지 그 결과가 아니다. 그래서 두 유형은 전면 재물질화와 같은 축
(승계 불가)으로 선언한다 — 재생성본은 승인 대기로 올라가 사람이 다시 본다. `delta_correct`는
반대다: 내용 자체가 사람이 쓴 값이라 `corrected` provenance가 사람 해소분으로 잡힌다. 뷰 직접 교정의
원인은 그 교정 판 하나에만 붙는다(잡 원인이 아니다 — `is_view_patch`).

## 수리 지침의 접점

재생성형 명령의 수리 지침(`review_command.instruction` — 감사 사유와 분리된 값)은 소화기가 예약과
함께 저장 슬롯에 싣고(`RegenRequest.instruction`), 같은 잡의 물질화가 그 뷰를 다시 만들 때 읽는다.
번역 뷰는 번역 프롬프트의 지정 슬롯에 실려 그 뷰의 문자열 전부를 지침대로 다시 옮기고(공유 캐시는
읽지도 쓰지도 않는다 — 지침이 다른 뷰의 번역으로 새지 않게), 원어 뷰는 수리 루프의 절 재작성기에
사람 지적 포맷으로 들어가 프로즈 절을 고쳐 쓴 뒤 심판이 그 판을 본다. 수명은 예약과 같다 — 재산출이
착지하면 함께 풀리고 산출의 재사용 해시 축에는 각인되지 않는다(그 재생성 1회에만 적용).
"""

from __future__ import annotations

from collections.abc import Mapping  # 런타임 형태 검증에 쓴다(TYPE_CHECKING 전용 아님).
from dataclasses import dataclass
from dataclasses import replace as dc_replace
from typing import TYPE_CHECKING, Any

from contracts.enums import LANGS, ContractEnumError, validate_delta_correction
from contracts.succession import COMMAND_CAUSE_PREFIX
from observability.trace import MarkerKind

from pipeline.extract.delta import DeltaFact
from pipeline.materialize import fact_item
from pipeline.materialize.field_rule import check_correction
from pipeline.materialize.fold import _identity_of
from pipeline.materialize.gates import count_mask_tokens
from pipeline.materialize.localize import translation_namespace
from pipeline.materialize.models import LANG_EN, RegenRequest, ViewKey, base_fold_key
from pipeline.materialize.recipe import recipe_origin
from pipeline.materialize.view_patch import PatchPathMissing, apply_fields, patch_payload

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence
    from uuid import UUID

    from orchestration.nodes import NodeContext
    from orchestration.store import ReviewCommand

    from pipeline.extract.store import DeltaStore
    from pipeline.extract.vocab import Block
    from pipeline.materialize.localize import TranslationCacheStore
    from pipeline.materialize.ports import MaterializeRepository

# review_command 유형 중 이 슬라이스가 소화하는 것(신설 3종 — 전부 대상이 뷰 4튜플).
BLOCK_REGEN = "block_regen"
RETRANSLATE = "retranslate"
DELTA_CORRECT = "delta_correct"

# 재물질화 장부에 남기는 전 뷰 sweep 사유·승계 불가 사유(관측 문자열 — 원인 어휘가 아니다).
BLOCK_REGEN_COMMAND = "block-regen-command"
RETRANSLATE_COMMAND = "retranslate-command"

# 교정판 delta의 provenance(계약 어휘 — 사람 해소분).
CORRECTED_PROVENANCE = "corrected"

# `delta_correct` correction의 허용 키 전량(문면 `{corrected_fields…}`의 `…`가 나머지 셋이다).
CORRECTION_FOLD_KEY = "fold_key"
CORRECTION_FIELDS = "corrected_fields"
CORRECTION_EPISODE = "episode_ordinal"
# 사실 payload 안에서 고칠 자리. 접기 키는 **사실 하나**까지만 좁히는데, 사실 하나가 카드 여러
# 장을 싣는 블록이 있다(회차 요약은 사실 하나가 요약 카드 네댓 장을 통째로 들고, 추론 보드는 대상
# 한 명의 네 열 전부가 사실 하나다). 그 블록에서 키만으로 지목하면 고칠 수 있는 단위가 배열 통째뿐이라,
# 어드민이 안 고칠 카드까지 다시 적어 보내야 한다 — 그 재입력이 곧 오기 경로다.
# 생략하면 종전대로 payload 최상위를 덮는다(기존 호출 형태 보존).
CORRECTION_FACT_PATH = "fact_path"
# **뷰 직접 교정 축**. 이 키가 오면 근원 사실이 아니라 그 뷰의 게시본 payload를 직접 고친다 —
# 어드민이 이미 답을 알고 있는 문장 하나에 재물질화(번역·심판 LLM)를 치르지 않겠다는 경로다.
# 값은 뷰 payload 안 경로(`v_review_card_target`의 `view_path`가 그대로 온다).
CORRECTION_VIEW_PATH = "view_path"
# **근원 사실 삭제 축**. `{fold_key, remove: true}` — 교정판 = 활성 사실 전량 − 대상 fold 키.
# 값을 고치는 게 아니라 카드 자체가 틀렸을 때(주제 오등재·중복 카드)의 경로라, 고칠 값이 없는데
# corrected_fields를 지어내게 하지 않는다. 근원 사실 기전 전용이다 — 뷰 한 장에서만 카드를 지우면
# 다른 경계·반대 언어 뷰에 그 카드가 남아 화면마다 다른 말을 한다. 회차(`episode_ordinal`)가 오면 그 회차
# 사실 하나만, 회차·경로·항목 지문이 오면 그 사실의 항목 하나만 뺀다.
CORRECTION_REMOVE = "remove"
# 항목 지문 — 적재 시점 그 경로 항목 값의 지문(`fact_item.item_digest`). 앞 항목이 지워져 번호가 당겨져도
# 같은 값의 원소를 다시 찾는다.
CORRECTION_ITEM_DIGEST = "item_digest"


class CommandShapeRejected(ValueError):
    """명령의 대상·교정 형태가 소화 계약을 못 맞춤 — **명시 거부**(조용한 무시 금지).

    `ValueError` 계열이라 소화기 표면의 비차단 래퍼가 False(그 명령만 미소화 잔존) + 관측 마커로
    환산한다. 마커에는 원문이 아니라 **예외 종류만** 실리므로, 거부 사유별로 하위 종류를 나눠
    어드민이 무엇을 고쳐야 하는지가 마커 이름에 남게 한다.
    """


class CorrectionShapeInvalid(CommandShapeRejected):
    """`delta_correct` correction 형태 위반(미지 키·필수 키 결손·빈 교정)."""


class CorrectionTargetUnresolved(CommandShapeRejected):
    """교정 대상 delta 사실을 그 블록의 활성 버전에서 찾지 못함(잘못된 fold 키·경계 밖)."""


class CorrectionTargetAmbiguous(CommandShapeRejected):
    """같은 fold 키가 여러 회차 체인에 살아 있는데 회차 지정이 없음(어느 것을 고칠지 미상)."""


class ItemRemovalBelowBound(CommandShapeRejected):
    """주 항목 배열의 마지막 원소 삭제 — 키만 남은 빈 사실이 된다(회차 사실 삭제로 지운다)."""


class CorrectionItemStale(CommandShapeRejected):
    """항목 지문의 원소가 지금 사실에 없고 이미 반영된 재전달도 아니다(그 사이 다른 명령이 바꿨다)."""


class FieldNotEditable(CommandShapeRejected):
    """규칙 표가 고치지 못하게 한 필드(참조·코드 소유)·잘못된 JSON 타입·닫힌 값 목록 밖 값."""


class RegenTargetMissing(CommandShapeRejected):
    """재생성 대상 뷰가 아직 산출된 적 없음 — 재생성할 산출물이 없다."""


class RetranslateSourceLang(CommandShapeRejected):
    """원어(en) 뷰에는 무효화할 번역이 없다 — 재번역 대상이 아니다."""


def build_view_command_digesters(
    *,
    repo: MaterializeRepository,
    ledger: Any,
    delta_store: DeltaStore,
    blocks: Sequence[Block],
    cache_store: TranslationCacheStore | None,
    localize_model: str,
    localize_prompt_version: str,
) -> dict[str, Any]:
    """뷰 4튜플 대상 3종의 소화기 묶음(조립 진입점 — 자막 묶음과 같은 관례).

    묶어서 내는 이유는 세 유형이 **같은 대상 어휘**를 쓰기 때문이다: 하나만 등록하면 나머지 둘이
    영구 미소화로 남고, 그 사실이 조립부 한 줄에서 드러나지 않는다.

    비차단 래핑(`nonblocking_digester`)은 조립부가 입힌다 — 이 모듈은 명시 거부를 예외로 올리고,
    그 예외를 「그 명령만 미소화 잔존 + 관측 마커」로 환산하는 규율은 조립 표면의 소관이다.
    """
    return {
        BLOCK_REGEN: make_block_regen_digester(repo, ledger),
        RETRANSLATE: make_retranslate_digester(
            repo,
            ledger,
            cache_store=cache_store,
            model=localize_model,
            prompt_version=localize_prompt_version,
        ),
        DELTA_CORRECT: make_delta_correct_digester(
            delta_store, repo=repo, ledger=ledger, blocks=blocks
        ),
    }


def is_view_patch(command: ReviewCommand) -> bool:
    """뷰 직접 교정 명령인가 — 그 원인은 교정한 뷰 한 장에만 붙고 잡 원인으로 남기지 않는다.

    형태 판정은 소화와 같은 자리를 본다(`_parse_correction` — 뷰 경로 키가 있으면 뷰 직접 교정). 근원 사실
    교정은 같은 사실이 실린 여러 경계·두 언어 뷰를 함께 바꾸므로 종전대로 잡 원인이다.
    """
    correction = command.correction
    return (
        command.command_type == DELTA_CORRECT
        and isinstance(correction, Mapping)
        and CORRECTION_VIEW_PATH in correction
    )


# ── 대상 뷰 키 파싱 ──────────────────────────────────────────────────
def view_key_of(command: ReviewCommand, ctx: NodeContext) -> ViewKey:
    """명령의 target_key 4튜플 → 뷰 키. 형태·작품 불일치는 명시 거부.

    작품을 대조하는 이유는 소화 디스패치가 **그 잡의 작품** 미소화 명령만 읽기 때문이다 — 다른
    작품 키가 실려 있으면 그 잡이 만들 수 없는 뷰를 예약하게 되고, 예약은 영영 풀리지 않는다.
    """
    target = command.target_key or {}
    missing = [f for f in ("anime_id", "boundary_n", "lang", "block_type") if f not in target]
    if missing:
        msg = f"{command.command_type} target_key 뷰 4튜플 결손: {missing}"
        raise CommandShapeRejected(msg)
    try:
        key = ViewKey(
            anime_id=int(target["anime_id"]),
            boundary_n=int(target["boundary_n"]),
            lang=str(target["lang"]),
            block_type=str(target["block_type"]),
        )
    except (TypeError, ValueError) as exc:
        msg = f"{command.command_type} target_key 값 형태 무효"
        raise CommandShapeRejected(msg) from exc
    if key.anime_id != ctx.job.anime_id:
        msg = (
            f"{command.command_type} target_key 작품 불일치(명령 {key.anime_id} · "
            f"잡 {ctx.job.anime_id})"
        )
        raise CommandShapeRejected(msg)
    return key


# ── block_regen ──────────────────────────────────────────────────────
def make_block_regen_digester(repo: MaterializeRepository, ledger: Any):
    """`block_regen` 소화 — **원어 뷰부터** 재생성 예약 + 번역 뷰 동반 예약 + 후보 진입 + 승계 불가.

    반경은 **그 좌표(경계 × 블록)의 원어 뷰와 번역 뷰 전부**다 — 명령이 어느 언어 뷰를 지목했든
    같다. 뷰의 내용은 원어 조립이 확정하고 번역 뷰는 그 원천 스냅샷을 옮길 뿐이라(EN-first), 한국어
    뷰만 다시 만들면 같은 원문을 다시 옮기는 재추첨이고 원어 뷰만 다시 만들면 원문이 바뀌었을 때만
    번역이 따라온다. 「다시 뽑아라」의 실질은 원어 재생성(수리 지침은 여기에 실린다) → 번역 재생성
    순이다. 그 대가로 지목하지 않은 언어의 게시본도 승인 대기로 돌아온다(사용자 확정 2026-09-08) —
    다만 산출이 활성 판과 같은 뷰는 새 판이 없어 상태도 그대로다(같은 산출 무판).

    수리 지침은 **원어 뷰 예약에만** 싣는다. 번역 뷰는 고쳐 쓴 원문을 그대로 옮기는 것이 이 구조의
    뜻이라 지침을 또 받지 않는다 — 한국어 표현 자체를 고치는 지시는 재번역 명령의 몫이다.

    **재추출로 내려가지 않는다.** 대상이 뷰 좌표(경계 × 언어 × 블록)인데 재추출의 좌표는
    (회차 × 블록)이고, 한 회차를 다시 뽑으면 그 회차 이상 **전 경계**의 delta가 갈린다 — 어드민이
    지목한 반경보다 훨씬 넓다. 뷰층 재생성은 fold·resolve·게이트·번역·조립·심판을 전부 다시 태우므로
    「다시 뽑아라」의 실질을 이미 갖춘다.

    멱등: 예약은 집합이라 재전달이 같은 값을 다시 넣을 뿐이고(no-op True), 예약이 이미 풀린 뒤의
    재전달은 그 뷰를 한 번 더 재생성한다 — 명령은 소화 마킹으로 닫히므로 그 재전달은 잡 크래시로
    마킹이 유실된 창에서만 온다(at-least-once 계약의 정상 동작).
    """

    def _digest(command: ReviewCommand, ctx: NodeContext) -> bool:
        key = view_key_of(command, ctx)
        source = _source_key(key)
        _reserve_regen(
            repo,
            ledger,
            source,
            reason=BLOCK_REGEN_COMMAND,
            instruction=command.instruction,
            explicit=True,
        )
        # 번역 뷰 동반 예약 — 산출된 적 있는 언어만(없는 언어는 요청 구간 plan의 몫이지 예약 대상이
        # 아니다). 지침은 싣지 않는다(위 docstring). 원어 노드가 번역 노드보다 앞이라 같은 잡에서
        # 새 원문을 옮긴다.
        followed = sum(
            1
            for lang in LANGS
            if lang != LANG_EN
            and repo.request_view_regen(RegenRequest(key=dc_replace(source, lang=lang), explicit=True))
        )
        ctx.observer.mark(
            MarkerKind.ISOLATION,
            subject=_subject(source),
            detail=(
                f"block_regen — 원어 뷰 재생성 예약(그 잡 물질화가 재산출) + 번역 뷰 {followed}장 동반"
                + _instruction_tail(command)
            ),
            # 경보 아님: 정상 소화의 진단 흔적이다. 경보 채널에 올리면 진짜 미소화 명령이 묻힌다.
            alerting=False,
        )
        return True

    return _digest


# ── retranslate ──────────────────────────────────────────────────────
def make_retranslate_digester(
    repo: MaterializeRepository,
    ledger: Any,
    *,
    cache_store: TranslationCacheStore | None,
    model: str,
    prompt_version: str,
):
    """`retranslate` 소화 — 그 뷰의 번역 무효화 + 재생성 예약(재생성 없이는 무효화가 뷰에 안 닿는다).

    번역 캐시의 **키는 원문 문자열**이고 무효화 축은 네임스페이스(언어·번역 세대)다 — 뷰
    축이 없다. 그래서 네임스페이스를 통째로 비우면 그 언어의 전 문자열이 재번역된다(비용 폭발이자
    어드민이 지목하지 않은 뷰의 번역까지 바뀐다). 반경을 그 뷰로 좁히는 방법은 **그 뷰에 실린
    문자열만** 캐시에서 걷어내는 것이다: 대상 언어 뷰의 프로즈(= 캐시의 번역값 쪽)와 같은 좌표
    원어 뷰의 프로즈(= 캐시의 원문 키 쪽)를 양방향으로 대조해 걷는다. 한 축만 보면 게이트②의
    결정적 표기 교체를 거친 문자열이 걸러지지 않거나(번역값 축) 조립이 재배치한 문자열을 놓친다
    (원문 축).

    캐시가 공유 자산이라 걷어낸 문자열은 다른 뷰가 다음에 물질화될 때 함께 새로 번역된다. 그것이
    맞는 방향이다 — 같은 원문에 두 벌의 번역이 서는 것이 표기 일관성 규율 위반이다. 다만 "다음에
    물질화될 때"가 저절로 오지는 않으므로, 축출에 걸린 뷰들을 여기서 함께 재생성 예약한다(아래
    `_reserve_cache_sharers`).
    """

    def _digest(command: ReviewCommand, ctx: NodeContext) -> bool:
        key = view_key_of(command, ctx)
        if key.lang == LANG_EN:
            msg = f"retranslate 대상이 원어 뷰다(lang={key.lang}) — 무효화할 번역이 없다"
            raise RetranslateSourceLang(msg)
        evicted = _evict_view_translations(repo, key, cache_store, model, prompt_version)
        _reserve_regen(
            repo, ledger, key, reason=RETRANSLATE_COMMAND, instruction=command.instruction, explicit=True
        )
        shared = _reserve_cache_sharers(repo, key, evicted)
        ctx.observer.mark(
            MarkerKind.ISOLATION,
            subject=_subject(key),
            detail=(
                f"retranslate — 번역 캐시 {len(evicted)}건 무효화 + 뷰 재생성 예약"
                f"(같은 원문을 쓰던 뷰 {shared}장 동반 재생성)" + _instruction_tail(command)
            ),
            alerting=False,
        )
        return True

    return _digest


def _evict_view_translations(
    repo: MaterializeRepository,
    key: ViewKey,
    cache_store: TranslationCacheStore | None,
    model: str,
    prompt_version: str,
) -> dict[str, str]:
    """그 뷰의 문자열에 걸린 캐시 항목만 제거하고 **제거한 (원문, 번역값) 쌍**을 돌려준다.

    건수가 아니라 쌍을 돌려주는 이유는 호출부가 「이 축출에 걸린 다른 뷰가 어디인가」를 그 문자열로
    물어야 하기 때문이다. 캐시 저장소가 미주입이면 조립마다 새 캐시라 재사용 자체가 없다 —
    걷어낼 것이 없고 재생성이 곧 재번역이다.
    """
    if cache_store is None:
        return {}
    cache = cache_store.cache_for(
        translation_namespace(lang=key.lang), recipe=recipe_origin(model, prompt_version)
    )
    surfaces = _view_surfaces(repo, key) | _view_surfaces(repo, ViewKey(
        anime_id=key.anime_id,
        boundary_n=key.boundary_n,
        lang=LANG_EN,
        block_type=key.block_type,
    ))
    if not surfaces:
        return {}
    # 영속 캐시는 같은 표면에서 DB 행까지 지운다(무효화가 잡을 넘는다) — 호출부는 한 벌이다.
    evicted = {
        src: translated
        for src, translated in cache.entries.items()
        if src in surfaces or translated in surfaces
    }
    cache.evict(list(evicted))
    return evicted


def _reserve_cache_sharers(
    repo: MaterializeRepository, key: ViewKey, evicted: Mapping[str, str]
) -> int:
    """축출된 원문을 함께 쓰던 **같은 언어의 다른 뷰**를 재생성 예약하고 그 장수를 돌려준다.

    번역 캐시는 뷰를 가로지르는 공유 자산이라 한 뷰의 무효화가 남의 게시본까지 정한다. 축출 전에는
    그 뷰들이 캐시 적중으로 같은 번역을 싣고 있었고, 축출 뒤 처음 물질화되는 순간 **새 번역**이
    실린다 — 즉 지금 게시본과 다음 게시본이 갈리는데 그 사실이 어느 해시에도 없다. 재물질화 판별의
    성분이 번역 프롬프트 주입 맵을 담지 않는 근거가 「캐시가 적중하는 한 게시본이 안 바뀐다」이고,
    그 근거는 **캐시 축출이 자기 트리거를 갖는다**는 조건 위에 선다. 이 함수가 그 조건이다.

    예약으로 푸는 이유는 후보 승격만으로는 부족해서다: 그 뷰들의 입력 해시는 한 바이트도 안 움직여
    ②판별이 그대로 스킵한다. 예약은 저장 해시를 없는 값으로 만들어 판별과 러너 2단 검증을 함께
    연다.

    모수를 **같은 언어**로 좁히는 것이 정확한 반경이다 — 캐시 네임스페이스가 언어별이라 다른 언어
    뷰는 이 축출에 애초에 걸리지 않는다. 원어(en) 뷰도 제외된다(번역을 태우지 않는다).
    판정 축은 축출 판정과 같은 양방향 대조다: 그 뷰의 문자열이 캐시의 원문 쪽이든 번역값 쪽이든
    걸리면 그 뷰는 이 축출의 영향권이다.
    """
    if not evicted:
        return 0
    strings = set(evicted) | set(evicted.values())
    reserved = 0
    for marker in sorted(repo.view_markers()):
        anime_id, boundary_n, lang, block = marker
        if anime_id != key.anime_id or lang != key.lang:
            continue
        other = ViewKey(anime_id=anime_id, boundary_n=boundary_n, lang=lang, block_type=block)
        if other == key:
            continue  # 대상 뷰는 호출부가 이미 예약했다(승계 불가 선언까지 함께).
        source = ViewKey(
            anime_id=anime_id, boundary_n=boundary_n, lang=LANG_EN, block_type=block
        )
        if not (strings & (_view_surfaces(repo, other) | _view_surfaces(repo, source))):
            continue
        if repo.request_view_regen(RegenRequest(key=other)):
            reserved += 1
    return reserved


def _view_surfaces(repo: MaterializeRepository, key: ViewKey) -> set[str]:
    """그 뷰 payload의 문자열 전수(중첩 포함). 뷰가 없으면 공집합."""
    view = repo.get_view(key)
    if view is None:
        return set()
    found: set[str] = set()
    _walk_strings(dict(view.payload), found)
    return found


def _walk_strings(value: Any, out: set[str]) -> None:
    if isinstance(value, str):
        if value:
            out.add(value)
    elif isinstance(value, dict):
        for sub in value.values():
            _walk_strings(sub, out)
    elif isinstance(value, (list, tuple)):
        for item in value:
            _walk_strings(item, out)


# ── delta_correct ────────────────────────────────────────────────────
@dataclass(frozen=True)
class _DeltaCorrection:
    """근원 사실 교정 — 접기 키로 사실을, 사실 경로(와 항목 지문)로 그 안의 카드를 지목한다."""

    fold_key: str
    fields: dict[str, Any]
    episode: int | None
    fact_path: str
    item_digest: str | None = None


@dataclass(frozen=True)
class _ViewCorrection:
    """뷰 직접 교정 — 게시본 payload의 그 자리를 사람이 쓴 값으로 덮는다."""

    view_path: str
    fields: dict[str, Any]


@dataclass(frozen=True)
class _DeltaRemoval:
    """근원 사실 삭제 — 대상 전체(경계 이하 전 체인), 회차 사실(그 체인), 항목(그 사실의 원소 하나)."""

    fold_key: str
    episode: int | None = None
    fact_path: str = ""
    item_digest: str | None = None


def make_delta_correct_digester(
    delta_store: DeltaStore, *, repo: MaterializeRepository, ledger: Any, blocks: Sequence[Block]
):
    """`delta_correct` 소화 — correction 형태로 **두 기전**을 가른다.

    ## 두 기전

    - `fold_key`가 오면 **근원 사실 교정**: 교정판 delta 버전을 append하고(물리 수정 아님) 뷰는
      다음 물질화가 다시 접는다. 같은 사실이 실린 전 경계·양 언어 뷰가 한 번에 바로잡히는 대신
      뷰가 다시 만들어지므로 번역·심판이 다시 돈다. `remove: true`가 함께 오면 값 교정이 아니라
      **카드 삭제**다 — 교정판이 그 fold 키의 사실을 아예 싣지 않는다(아래 절).
    - `view_path`가 오면 **뷰 직접 교정**: 그 뷰의 게시본 payload에 사람이 쓴 값을 그대로 얹고
      새 판으로 적재한다. LLM이 돌지 않고 값이 즉시 게시본에 앉는 대신, 반경이 지목한 뷰 한 장이라
      근원은 그대로고 다른 경계·반대 언어·다음 회차 뷰에는 옛 값이 남는다.

    둘을 한 유형 안에 둔 이유는 어드민이 화면에서 하는 일이 같기 때문이다 — 카드를 고른 뒤 값을
    고친다. 무엇을 고치는가(사실이냐 이 판의 문장이냐)는 correction이 말한다. 두 키가 함께 오거나
    둘 다 없으면 어느 기전을 의도했는지 알 수 없으므로 명시 거부다.

    ## 카드 삭제(근원 사실 기전의 갈래)

    카드의 값이 아니라 카드 자체가 틀렸을 때(주제 오등재·중복 카드)의 경로다. 회차가 없는 삭제의 단위는
    **키 전량**이지 체인 하나가 아니다 — 누적 블록의 카드 한 장은 여러 회차 체인의 같은 키 사실이 접힌
    것이라, 최신 체인에서만 빼면 카드가 이전 회차 내용으로 되살아난다. 그래서 키를 실은 경계 이하
    전 체인에 그 키를 뺀 교정판을 append한다. 경계 밖(> N) 체인은 손대지 않는다 — 어드민이 보지 않은
    사실은 삭제 반경 밖이다. 회차가 오면 그 회차 사실 하나만, 회차·경로·항목 지문이 오면 그 사실의 항목
    하나만 뺀다(틀린 것이 그 회차 사실·그 항목일 때 — 뒤 회차 카드는 남은 사실로 다시 접힌다). 나머지는
    값 교정과 같다 — append-only·활성 포인터 전환·`corrected` provenance·입력 해시 변화로 뷰 재물질화,
    원본 사실은 감사용으로 체인에 남는다.
    근원 기전 전용인 이유는 뷰 한 장에서만 카드를 지우면 다른 경계·반대 언어 뷰에 같은 카드가 남아
    화면마다 다른 말을 하기 때문이다. 재전달 멱등은 먼저 판에 남긴 명령 번호로 판별한다 — 대상 체인에 그
    명령이 쌓은 판이 있으면 찾지 않고 무변화 성공이다. 번호가 없는 옛 판만 이력으로 판별한다 — 과거 버전에는
    있었는데 활성에 없는 키는 이미 삭제된 것(no-op)이고, 어느 버전에도 없던 키는 오기이므로 명시 거부다.

    ## 근원 사실 교정(종전)

    delta는 추가 전용이고 과거 버전은 불변이라, 교정은 기존 사실을 고쳐 쓰는 것이 아니라 그 체인에
    새 버전을 얹는 것이다. 새 버전은 활성 버전의 사실 전량을 그대로 싣되 대상 fold 키의 payload만
    교정값으로 덮은 것이고, provenance는 `corrected`(사람 해소분)다. 활성 포인터가 새 버전으로
    넘어가므로 이후 물질화의 fold는 교정판을 읽는다 — **교정판이 원본을 이기는 규율이 곧 활성
    포인터**이고, 원본은 감사용으로 체인에 남는다.

    대상 특정: 명령의 target_key는 뷰 4튜플이라 「어느 사실인가」를 담지 못한다(한 뷰는 여러 delta가
    접힌 결과다). 그래서 correction이 fold 키를 함께 싣고, 그 키가 사는 회차는 **그 뷰가 실제로 접은
    회차**로 잡는다(경계 이하 최신 — fold와 같은 규칙). 어드민이 화면에서 보고 고치라는 카드가 곧
    그것이라, 다른 회차를 고르면 화면의 카드는 그대로 남고 보이지 않는 사실이 바뀐다.

    ## 뷰 직접 교정(신규)

    **교정은 그 판에서만 산다.** 이후 재물질화가 사람이 쓴 값을 새 산출 위에 되얹지 않는다 — 되얹는
    쪽은 반대 함정을 만든다: 근원이 개선돼도(정합이 사실을 고치거나 표기가 확정돼도) 그 자리만 옛 교정이
    계속 덮어써서 개선이 영영 보이지 않는다. 대신 **다른 이유로**(표기 교정·이름 노출 정책 변경·새 회차
    편입·초상 교체) 그 뷰가 다시 만들어져 산출이 달라지면, 그 산출은 새 판으로만 쌓이고 대표 자리는
    교정본에 남는다 — 사람 문장이 기계 문장으로 조용히 바뀌면 고친 내용이 사라진 것을 검수자가 알 수
    없고, 그 기계 판이 승인을 이어받아 게시될 수 있다. 쌓인 판을 대표로 올리는 것은 검수자이고(판 선택,
    게시 중이면 블록 재생성), 어드민이 그 뷰에 직접 건 재생성·재번역은 교정을 대체한다. 교정 전/후는
    판 축이 들고 있다(`materialized_view.admin_edited`). 뷰 패치 자체는 입력 해시를 바꾸지 않아 재물질화를
    부르지 않는다.

    **게이트·FE 계약 검증은 걸지 않는다**(사용자 확정). 어드민이 쓴 값이 그대로 나가는 것이 이
    경로의 목적이라, 미공개 이름 마스킹도 계약 검증도 지나지 않는다. 대신 지목한 자리가 payload에
    없으면 명시 거부다 — 그건 계약 검증이 아니라 형태 검증이고, 조용히 성공으로 닫으면 화면에는
    교정이 반영된 것처럼 보인다.

    멱등: 두 기전 모두 결정적 병합이라 재전달이 새 판·새 버전을 쌓지 않는다(no-op True). 뷰 패치는
    **표시까지** 같아야 no-op이다 — 산출이 우연히 같은 문자열을 냈을 뿐인 판에 교정을 얹는 것은
    「사람이 이 값을 확인했다」를 남기는 일이라, 내용이 같아도 표시가 없으면 새 판을 쌓는다.
    """

    def _digest(command: ReviewCommand, ctx: NodeContext) -> bool:
        key = view_key_of(command, ctx)
        block = _block_of(key.block_type, blocks)
        correction = _parse_correction(command.correction)
        if isinstance(correction, _ViewCorrection):
            return _digest_view_patch(repo, ledger, key, correction, ctx)
        if isinstance(correction, _DeltaRemoval):
            if correction.episode is not None:
                # 회차·항목 단위는 고른 저장 키 하나만 — 병합 무리로 넓히면 같은 회차 다른 사실까지 지운다.
                return _digest_scoped_removal(
                    delta_store,
                    key,
                    block,
                    correction,
                    ctx,
                    ordinal=correction.episode,
                    command_id=command.command_id,
                )
            return _digest_delta_removal(
                delta_store,
                key,
                block,
                correction,
                ctx,
                group=_merged_keys(repo, key, correction),
                command_id=command.command_id,
            )
        check_correction(block, correction.fact_path, correction.fields)
        return _digest_delta(delta_store, key, block, correction, ctx, command_id=command.command_id)

    return _digest


def _digest_delta(
    delta_store: DeltaStore,
    key: ViewKey,
    block: Block,
    correction: _DeltaCorrection,
    ctx: NodeContext,
    *,
    command_id: UUID | None = None,
) -> bool:
    """근원 사실 교정 — 교정판 delta 버전 append. 뷰는 다음 물질화가 다시 접는다.

    재소화 판정이 찾기보다 먼저다 — 이 명령이 쌓은 판이 대상 체인에 이미 있으면 무변화 성공이다. 값으로
    찾으면 같은 값의 사본(첫 사본을 고친 뒤 남은 사본)을 다시 고치거나, 부모를 고친 뒤 바뀐 지문 때문에 자식
    고치기가 낡은 지문으로 실패한다. 값 기반 판정은 명령 번호를 싣기 전 판의 재전달에만 남는다.
    """
    # 재개전 카드의 접미 키(`원키#2`)는 fold 산출 전용이다 — 저장소 사실은 전부 원 키라 벗기고
    # 조회한다. 같은 원 키의 옛/새 교전은 카드 지목의 회차 축이 가른다(회차가 곧 대상 체인이다).
    fold_key, fields = base_fold_key(correction.fold_key), correction.fields
    if correction.episode is not None and correction.episode > key.boundary_n:
        msg = f"delta_correct 지정 회차가 경계 밖이다(n={correction.episode} > 경계 {key.boundary_n})"
        raise CorrectionShapeInvalid(msg)
    candidates = (
        [correction.episode]
        if correction.episode is not None
        else [n for n in _ordinals_upto(delta_store, key) if n <= key.boundary_n]
    )
    applied = _chains_holding(delta_store, key.anime_id, block, candidates, command_id)
    if applied:
        for ordinal in applied:
            _ledger_touch(delta_store, key.anime_id, ordinal, block)
        return True
    ordinal = _locate_chain(delta_store, key, block, fold_key, correction.episode)
    active = delta_store.active_version(key.anime_id, ordinal, block)
    if active is None:  # `_locate_chain`이 활성 버전에서 찾은 회차라 도달 불가.
        msg = f"delta_correct 대상 체인 활성 버전 소실(n={ordinal}, block={block.value})"
        raise CorrectionTargetUnresolved(msg)
    fact_path = correction.fact_path
    if correction.item_digest is not None:
        fact = next(f for f in active.facts if f.fold_key == fold_key)
        history = _history_payloads(delta_store, key.anime_id, ordinal, block, fold_key, active.version)
        found = fact_item.locate(fact.payload, fact_path, correction.item_digest, history)
        if found is None:
            if fact_item.correction_already_applied(
                fact.payload, fact_path, correction.item_digest, fields, history
            ):
                _ledger_touch(delta_store, key.anime_id, ordinal, block)
                return True  # 이미 반영된 재전달.
            msg = (
                f"delta_correct 항목 지문의 원소가 지금 없다(n={ordinal}, block={block.value}, "
                f"경로 {fact_path!r})"
            )
            raise CorrectionItemStale(msg)
        fact_path = found.path
    corrected, changed = _merge_facts(active.facts, fold_key, fields, fact_path)
    if not changed:
        # 이미 그 값 — 재전달 no-op(같은 본문의 새 버전을 쌓지 않는다). 체인은 장부에 남긴다: 앞 잡이 쌓고
        # 끊겼으면 그 묶음으로 다시 만들 뷰를 이 잡이 알아야 한다.
        _ledger_touch(delta_store, key.anime_id, ordinal, block)
        return True
    delta_store.append_version(
        anime_id=key.anime_id,
        episode_ordinal=ordinal,
        block=block,
        lane=active.lane,
        filler_arc_id=active.filler_arc_id,
        facts=corrected,
        reasoning_citations=active.reasoning_citations,
        provenance=CORRECTED_PROVENANCE,
        source_ref=active.source_ref,
        source_command_id=command_id,
    )
    ctx.observer.mark(
        MarkerKind.ISOLATION,
        subject=_subject(key),
        # 원문 금지 — 좌표와 건수만(교정값은 명령 장부가 감사 원천이다).
        detail=f"delta_correct — 교정판 delta append(n={ordinal}, 필드 {len(fields)}건)",
        alerting=False,
    )
    return True


def _merged_keys(repo: Any, key: ViewKey, removal: _DeltaRemoval) -> frozenset[str]:
    """삭제 키와 같은 사람으로 병합된 엔티티 키 전부 — 카드는 무리의 사실이 한 장으로 접힌 것이다.

    레지스트리 병합 지도가 정본이다(이름 행이 없는 구성원도 무리에 든다). 그 표면이 없는 저장소는 이름 행
    표면(`entity_names` — 물리 id → 대표 id)으로, 그것도 없으면 키 하나만.
    """
    registry = getattr(repo, "registry", None)
    if registry is not None and hasattr(registry, "identity"):
        identity = registry.identity(key.anime_id)
        root = identity.canonical(removal.fold_key)
        return frozenset({removal.fold_key, *identity.members(root)})
    reader = getattr(repo, "entity_names", None)
    if reader is None:
        return frozenset({removal.fold_key})
    owners = {row.owner_id: row.entity_id for row in reader(key.anime_id, LANG_EN)}
    root = owners.get(removal.fold_key, removal.fold_key)
    return frozenset({removal.fold_key, root, *(o for o, r in owners.items() if r == root)})


def _digest_delta_removal(
    delta_store: DeltaStore,
    key: ViewKey,
    block: Block,
    removal: _DeltaRemoval,
    ctx: NodeContext,
    *,
    group: frozenset[str] = frozenset(),
    command_id: UUID | None = None,
) -> bool:
    """카드 삭제 — 키를 실은 경계 이하 전 체인에 그 키를 뺀 교정판을 append한다.

    한 체인이 아니라 전 체인인 이유: 누적 블록의 카드 한 장은 여러 회차 체인의 같은 키 사실이
    접힌 것이라, 최신 체인에서만 빼면 다음 물질화에서 카드가 이전 회차 내용으로 되살아난다.
    한 버전 안에 같은 키가 여럿이면(값 교정은 모호 거부) 전부 뺀다 — 어느 쪽이든 지울 카드다.
    같은 이유로 병합 무리의 다른 키(`group`)로 적힌 사실도 뺀다 — 남기면 카드가 그 구성원의 내용으로
    되살아난다.

    이 명령이 이미 판을 쌓은 체인은 건너뛰고 장부에만 남긴다 — 앞 소화가 체인 일부만 쌓고 끊겼으면 남은
    체인만 쌓고, 쌓인 체인의 뷰는 이 잡이 다시 만든다.
    """
    fold_key = removal.fold_key
    keys = group | {fold_key}
    ordinals = [n for n in _ordinals_upto(delta_store, key) if n <= key.boundary_n]
    applied = set(_chains_holding(delta_store, key.anime_id, block, ordinals, command_id))
    for ordinal in sorted(applied):
        _ledger_touch(delta_store, key.anime_id, ordinal, block)
    touched = 0
    for ordinal in (n for n in ordinals if n not in applied):
        active = delta_store.active_version(key.anime_id, ordinal, block)
        if active is None:
            continue
        remaining = [f for f in active.facts if f.fold_key not in keys]
        if len(remaining) == len(active.facts):
            continue
        delta_store.append_version(
            anime_id=key.anime_id,
            episode_ordinal=ordinal,
            block=block,
            lane=active.lane,
            filler_arc_id=active.filler_arc_id,
            facts=remaining,
            reasoning_citations=active.reasoning_citations,
            provenance=CORRECTED_PROVENANCE,
            source_ref=active.source_ref,
            source_command_id=command_id,
        )
        touched += 1
    if not touched and applied:
        return True
    if not touched:
        # 활성에 없는 키가 곧 오기는 아니다 — 과거 버전에 있었으면 이미 삭제된 것의 재전달이다
        # (no-op). 어느 버전에도 없던 키만 오기로 거부한다.
        chains = sorted({n for k in keys for n in _removed_from_history(delta_store, key, block, k)})
        if chains:
            for ordinal in chains:
                _ledger_touch(delta_store, key.anime_id, ordinal, block)
            return True
        msg = (
            f"delta_correct 삭제 대상 사실 부재(anime={key.anime_id}, 경계 {key.boundary_n}, "
            f"block={block.value}, fold={fold_key!r})"
        )
        raise CorrectionTargetUnresolved(msg)
    ctx.observer.mark(
        MarkerKind.ISOLATION,
        subject=_subject(key),
        # 원문 금지 — 좌표와 건수만(삭제 대상은 명령 장부가 감사 원천이다).
        detail=f"delta_correct — 카드 삭제판 delta append(fold 키 1건, 체인 {touched}건)",
        alerting=False,
    )
    return True


def _removed_from_history(
    delta_store: DeltaStore, key: ViewKey, block: Block, fold_key: str
) -> list[int]:
    """삭제 재전달 판별 — 과거 버전에는 있었는데 활성에 없는 키는 이미 삭제된 것이다. 반환 = 그 체인들.

    호출 전제: 경계 이하 전 체인의 활성 버전에 이 키가 없다. 그러므로 어느 체인이든 과거 버전에서
    키가 보이면 「있다가 없어진」 상태이고, 그 없어짐이 곧 앞선 삭제의 집행분이다.
    """
    return [
        ordinal
        for ordinal in _ordinals_upto(delta_store, key)
        if ordinal <= key.boundary_n
        and any(
            fact.fold_key == fold_key
            for version in delta_store.all_versions(key.anime_id, ordinal, block)
            for fact in version.facts
        )
    ]


def _digest_scoped_removal(
    delta_store: DeltaStore,
    key: ViewKey,
    block: Block,
    removal: _DeltaRemoval,
    ctx: NodeContext,
    *,
    ordinal: int,
    command_id: UUID | None = None,
) -> bool:
    """회차 사실·항목 삭제 — 그 회차 체인의 고른 저장 키 사실 하나(또는 그 원소 하나)만 뺀 교정판.

    대상 전체 삭제와 달리 병합 무리로 넓히지 않는다(같은 회차 다른 저장 키 사실은 남는다). 같은 키가 그
    묶음에 둘 이상이면 어느 쪽인지 정할 수 없어 거부한다. 접기 키는 저장 값이 정본이다 — 첫 항목을 지워도
    키를 다시 짓지 않는다.

    이 명령이 쌓은 판이 그 체인에 이미 있으면 찾기·하한·모호 판정 전에 무변화 성공이다 — 값으로 찾으면 같은
    값의 사본을 하나 더 지우거나, 같은 정체의 다른 원소 때문에 «이미 지웠다»를 판정하지 못한다.
    """
    if ordinal > key.boundary_n:
        msg = f"delta_correct 삭제 지정 회차가 경계 밖이다(n={ordinal} > 경계 {key.boundary_n})"
        raise CorrectionShapeInvalid(msg)
    if _chains_holding(delta_store, key.anime_id, block, [ordinal], command_id):
        _ledger_touch(delta_store, key.anime_id, ordinal, block)
        return True
    fold_key = removal.fold_key
    active = delta_store.active_version(key.anime_id, ordinal, block)
    matches = [f for f in active.facts if f.fold_key == fold_key] if active is not None else []
    if len(matches) > 1:
        msg = (
            f"delta_correct 삭제 대상 모호(n={ordinal}, block={block.value}, fold={fold_key!r} 사실 "
            f"{len(matches)}건이 한 버전에 있다)"
        )
        raise CorrectionTargetAmbiguous(msg)
    history = _history_payloads(
        delta_store, key.anime_id, ordinal, block, fold_key, active.version if active else None
    )
    if not matches:
        return _scoped_removal_redelivery(delta_store, key, block, removal, history, ordinal=ordinal)
    fact = matches[0]
    if removal.item_digest is None:
        facts = [f for f in active.facts if f is not fact]
        unit = "회차 사실"
    else:
        found = fact_item.locate(fact.payload, removal.fact_path, removal.item_digest, history)
        if found is None:
            if fact_item.removal_already_applied(
                fact.payload, removal.fact_path, removal.item_digest, history, _identity_of
            ):
                _ledger_touch(delta_store, key.anime_id, ordinal, block)
                return True
            msg = (
                f"delta_correct 삭제 항목 지문의 원소가 지금 없다(n={ordinal}, block={block.value}, "
                f"경로 {removal.fact_path!r})"
            )
            raise CorrectionItemStale(msg)
        if fact_item.is_primary_last(fact.payload, found.path):
            msg = (
                f"delta_correct 항목 삭제가 주 항목 배열의 마지막 원소다(n={ordinal}, "
                f"경로 {found.path!r}) — 회차 사실 삭제로 지운다"
            )
            raise ItemRemovalBelowBound(msg)
        trimmed = dc_replace(fact, payload=fact_item.remove_at(fact.payload, found.path))
        facts = [trimmed if f is fact else f for f in active.facts]
        unit = "항목"
    delta_store.append_version(
        anime_id=key.anime_id,
        episode_ordinal=ordinal,
        block=block,
        lane=active.lane,
        filler_arc_id=active.filler_arc_id,
        facts=facts,
        reasoning_citations=active.reasoning_citations,
        provenance=CORRECTED_PROVENANCE,
        source_ref=active.source_ref,
        source_command_id=command_id,
    )
    ctx.observer.mark(
        MarkerKind.ISOLATION,
        subject=_subject(key),
        # 원문 금지 — 좌표만(삭제 대상은 명령 장부가 감사 원천이다).
        detail=f"delta_correct — {unit} 삭제판 delta append(n={ordinal})",
        alerting=False,
    )
    return True


def _scoped_removal_redelivery(
    delta_store: DeltaStore,
    key: ViewKey,
    block: Block,
    removal: _DeltaRemoval,
    history: Sequence[Mapping[str, Any]],
    *,
    ordinal: int,
) -> bool:
    """지금 그 회차에 고른 키 사실이 없을 때 — 과거에 있었으면 이미 반영된 재전달(무변화 성공)이다.

    항목 삭제는 과거에 그 지문의 원소가 있었어야 한다(사실이 통째로 빠졌으면 같은 정체의 원소도 없다).
    """
    seen = bool(history)
    if removal.item_digest is not None:
        seen = fact_item.removal_already_applied(
            {}, removal.fact_path, removal.item_digest, history, _identity_of
        )
        if not seen:
            msg = (
                f"delta_correct 삭제 항목 지문의 원소가 지금 없다(n={ordinal}, block={block.value}, "
                f"경로 {removal.fact_path!r})"
            )
            raise CorrectionItemStale(msg)
    if not seen:
        msg = (
            f"delta_correct 삭제 대상 사실 부재(anime={key.anime_id}, n={ordinal}, block={block.value}, "
            f"fold={removal.fold_key!r})"
        )
        raise CorrectionTargetUnresolved(msg)
    _ledger_touch(delta_store, key.anime_id, ordinal, block)
    return True


def _chains_holding(
    delta_store: DeltaStore,
    anime_id: int,
    block: Block,
    ordinals: Sequence[int],
    command_id: UUID | None,
) -> list[int]:
    """이 명령이 이미 판을 쌓은 체인 — 재소화가 값으로 찾기 전에 본다. 명령 번호가 없으면(옛 경로) 없다."""
    if command_id is None:
        return []
    return [
        ordinal
        for ordinal in ordinals
        if any(
            version.source_command_id == command_id
            for version in delta_store.all_versions(anime_id, ordinal, block)
        )
    ]


def _history_payloads(
    delta_store: DeltaStore,
    anime_id: int,
    ordinal: int,
    block: Block,
    fold_key: str,
    active_version: int | None,
) -> list[Mapping[str, Any]]:
    """그 체인 과거 판(활성 아래, 최신부터)의 그 저장 키 사실 payload."""
    versions = [
        v
        for v in delta_store.all_versions(anime_id, ordinal, block)
        if active_version is None or v.version < active_version
    ]
    return [
        f.payload
        for v in sorted(versions, key=lambda v: v.version, reverse=True)
        for f in v.facts
        if f.fold_key == fold_key
    ]


def _ledger_touch(delta_store: DeltaStore, anime_id: int, ordinal: int, block: Block) -> None:
    """무변화 재소화의 체인을 재물질화 장부에 남긴다(장부를 잇는 저장소일 때만)."""
    touch = getattr(delta_store, "ledger_touch", None)
    if callable(touch):
        touch(anime_id, ordinal, block)


def _digest_view_patch(
    repo: MaterializeRepository,
    ledger: Any,
    key: ViewKey,
    correction: _ViewCorrection,
    ctx: NodeContext,
) -> bool:
    """뷰 직접 교정 — 게시본 payload의 그 자리를 사람이 쓴 값으로 덮고 새 판으로 적재(LLM 0).

    **원인 귀속이 쓰기보다 먼저다.** 이 소화기는 뷰를 자기가 직접 쓰는 유일한 유형이라, 소화 성공
    뒤에 원인을 남기는 공통 래퍼로는 늦는다 — 쓰기 시점에 원인이 없으면 승계 판정이 그 판을
    「원인 미귀속」으로 보고 승인을 닫는다(관대하지 않은 쪽이 기본값이다). 그 결과 어드민은 자기가
    방금 쓴 문장을 다시 승인해야 하는데, 그건 이 경로가 없애려던 부담 그 자체다.

    원인은 **이 뷰에만** 붙인다(잡 원인이 아니다). 잡 원인으로 넓히면 같은 잡에서 다른 이유로 다시
    만들어진 뷰까지 이 교정 하나로 「전부 사람 해소분」이 되어, 사람이 본 적 없는 산출이 승인을 잇는다.
    공통 래퍼도 이 형태는 잡 원인으로 남기지 않는다.

    교정본에는 **사람 수정본 표시**를 찍는다. 그 표시가 없으면 판 목록에서 산출과 교정본이 구별되지
    않아, 「지금 보는 문장이 파이프라인이 쓴 것인가 사람이 고쳐 넣은 것인가」에 답할 축이 사라진다.
    표시는 승계되지 않는다(물질화가 쓰는 판은 거짓) — 명령 없는 재조립은 교정본을 대표에 두고 새 판만
    쌓고, 어드민이 그 뷰에 건 재생성·재번역만 교정을 대체한다.
    """
    view = repo.get_view(key)
    if view is None:
        msg = f"delta_correct 대상 뷰가 없다({_subject(key)}) — 산출된 적 없는 뷰는 교정 대상이 아니다"
        raise CorrectionTargetUnresolved(msg)

    try:
        patched = patch_payload(view.payload, correction.view_path, correction.fields)
    except PatchPathMissing as exc:
        msg = f"delta_correct correction.{CORRECTION_VIEW_PATH} 경로가 뷰에 없다: {exc.args[0]!r}"
        raise CorrectionShapeInvalid(msg) from exc

    if patched == dict(view.payload) and view.admin_edited:
        return True  # 이미 그 값의 교정본 — 같은 본문의 새 판을 쌓지 않는다(재전달 no-op).
    ledger.record_view_cause(key, f"{COMMAND_CAUSE_PREFIX}{DELTA_CORRECT}")
    repo.write_view(
        dc_replace(
            view,
            payload=patched,
            admin_edited=True,
            # 게시본에 남은 마스킹 토큰 수는 **실측 스탬프**라 사람이 지운 만큼 따라 내려가야 한다.
            # 표면 목록은 게이트가 무엇을 가렸는지의 기록이라 그대로 두되, 토큰이 하나도 안 남으면
            # 함께 비운다 — 「가려진 것 0건인데 가린 이유가 N건」인 자기모순 행을 만들지 않는다.
            mask_token_count=count_mask_tokens(patched),
            masked_surfaces=view.masked_surfaces if count_mask_tokens(patched) else (),
        )
    )
    ctx.observer.mark(
        MarkerKind.ISOLATION,
        subject=_subject(key),
        # 원문 금지 — 좌표와 건수만(교정값은 명령 장부가 감사 원천이다).
        detail=(
            f"delta_correct — 뷰 직접 교정(경로 {correction.view_path!r}, "
            f"필드 {len(correction.fields)}건)"
        ),
        alerting=False,
    )
    return True


def _parse_correction(
    correction: Mapping[str, Any] | None,
) -> _DeltaCorrection | _DeltaRemoval | _ViewCorrection:
    """correction 형태 검증 → 세 기전(근원 사실 교정·근원 사실 삭제·뷰 직접 교정) 중 하나.

    형태 판정표는 적재 계약과 **하나**다(`contracts.enums.validate_delta_correction` — SQL 적재 함수가 같은
    표를 거울로 든다). 적재 때 걸러졌어도 여기서 다시 보는 이유: 이 판정표 이전에 적재된 대기 명령이 있다.
    미지 키까지 거부하는 이유는 오타 키(`corrected_field`)가 조용히 무시되면 어드민에게는 교정이 반영된
    것처럼 보이기 때문이다.
    """
    try:
        validate_delta_correction(dict(correction) if isinstance(correction, Mapping) else correction)
    except ContractEnumError as exc:
        raise CorrectionShapeInvalid(str(exc)) from exc
    assert isinstance(correction, Mapping)  # 판정표가 매핑만 통과시킨다.
    if CORRECTION_VIEW_PATH in correction:
        return _ViewCorrection(
            view_path=correction[CORRECTION_VIEW_PATH].strip(),
            fields=dict(correction[CORRECTION_FIELDS]),
        )
    fold_key = correction[CORRECTION_FOLD_KEY].strip()
    episode = correction.get(CORRECTION_EPISODE)
    fact_path = correction.get(CORRECTION_FACT_PATH, "").strip()
    digest = correction.get(CORRECTION_ITEM_DIGEST)
    if CORRECTION_REMOVE in correction:
        return _DeltaRemoval(fold_key=fold_key, episode=episode, fact_path=fact_path, item_digest=digest)
    return _DeltaCorrection(
        fold_key=fold_key,
        fields=dict(correction[CORRECTION_FIELDS]),
        episode=episode,
        fact_path=fact_path,
        item_digest=digest,
    )


def _block_of(block_type: str, blocks: Sequence[Block]) -> Block:
    """뷰 키의 블록 값 → 이 조립이 고른 블록 어휘. 선택 집합 밖이면 명시 거부."""
    for block in blocks:
        if block.value == block_type:
            return block
    allowed = sorted(b.value for b in blocks)
    msg = f"대상 블록이 이 작품의 선택 집합 밖이다: {block_type!r} (선택 {allowed})"
    raise CommandShapeRejected(msg)


def _locate_chain(
    delta_store: DeltaStore,
    key: ViewKey,
    block: Block,
    fold_key: str,
    episode: int | None,
) -> int:
    """교정 대상 사실이 사는 체인의 회차 — **그 뷰가 실제로 접은 회차**를 고른다.

    fold는 fold 키별로 `max_episode_touched ≤ N` 중 **최신**을 취한다. 어드민이 뷰에서 보고 고치라는
    카드는 그 최신 사실이므로, 경계 이하 회차들 중 그 키가 살아 있는 **가장 높은 회차**가 곧 대상이다.
    낮은 회차의 같은 키를 고치면 어드민이 보지 않은 사실이 바뀌고, 정작 화면의 카드는 그대로 남는다.

    `episode_ordinal`은 그 규칙의 명시 우회다(옛 회차 사실을 일부러 고치는 경우) — 경계 밖은 거부한다.
    """
    if episode is not None and episode > key.boundary_n:
        msg = f"delta_correct 지정 회차가 경계 밖이다(n={episode} > 경계 {key.boundary_n})"
        raise CorrectionShapeInvalid(msg)
    ordinals = (
        [episode]
        if episode is not None
        else sorted((n for n in _ordinals_upto(delta_store, key) if n <= key.boundary_n), reverse=True)
    )
    for ordinal in ordinals:
        version = delta_store.active_version(key.anime_id, ordinal, block)
        matches = [f for f in version.facts if f.fold_key == fold_key] if version else []
        if not matches:
            continue
        if len(matches) > 1:
            # 한 버전 안에 같은 fold 키가 둘 — fold가 한 쪽을 버리는 상태다(추출 계약 위반).
            # 교정이 어느 쪽을 고칠지 정할 근거가 없다: 둘 다 고치면 버려지는 쪽까지 사람 값이 되고,
            # 하나만 고르면 화면의 카드가 안 바뀔 수 있다.
            msg = (
                f"delta_correct 교정 대상 모호(n={ordinal}, block={block.value}, "
                f"fold={fold_key!r} 사실 {len(matches)}건이 한 버전에 있다)"
            )
            raise CorrectionTargetAmbiguous(msg)
        return ordinal
    msg = (
        f"delta_correct 교정 대상 사실 부재(anime={key.anime_id}, 경계 {key.boundary_n}, "
        f"block={block.value}, fold={fold_key!r})"
    )
    raise CorrectionTargetUnresolved(msg)


def _ordinals_upto(delta_store: DeltaStore, key: ViewKey) -> Sequence[int]:
    """탐색 대상 회차 축. 저장소 포트에 체인 열거 표면이 없어 회차축을 그대로 훑는다."""
    ordinals = getattr(delta_store, "ordinals", None)
    if callable(ordinals):  # 브리지가 축을 들고 있는 조합(주입 seam).
        return [int(n) for n in ordinals(key.anime_id)]
    return range(1, key.boundary_n + 1)


def _merge_facts(
    facts: Iterable[DeltaFact], fold_key: str, fields: Mapping[str, Any], fact_path: str = ""
) -> tuple[list[DeltaFact], bool]:
    """대상 사실의 payload만 교정값으로 얕게 덮은 사실 목록 + 실제 변경 여부.

    얕은 덮어쓰기인 이유는 어드민이 화면에서 고치는 단위가 필드이기 때문이다. 값 전체 교체를 쓰면
    한 필드를 고치려고 나머지 필드를 그대로 다시 적어 보내야 하고, 그 재입력이 곧 오기 경로다.

    `fact_path`가 있으면 그 경로의 항목을 덮는다 — 사실 하나가 카드 여럿을 싣는 블록에서 카드 한
    장만 고치는 자리다. 없으면 종전대로 payload 최상위를 덮는다.
    """
    out: list[DeltaFact] = []
    changed = False
    for fact in facts:
        if fact.fold_key != fold_key:
            out.append(fact)
            continue
        merged = _apply_fields(dict(fact.payload), fields, fact_path)
        if merged == dict(fact.payload):
            out.append(fact)
            continue
        changed = True
        # 인용 앵커·인용 문장 지문은 원본 사실의 근거 그대로다 — 교정은 표현을 고치는 것이지 근거를
        # 새로 만드는 것이 아니다(사람 교정에 라인 앵커를 붙일 원천이 없다).
        out.append(dc_replace(fact, payload=merged))
    return out, changed


def _apply_fields(
    payload: dict[str, Any], fields: Mapping[str, Any], fact_path: str
) -> dict[str, Any]:
    """사실 payload의 지정 경로에 얕은 병합. 경로가 없으면 **명시 거부**한다.

    없는 경로를 조용히 무시하면 소화가 성공으로 끝나고 어드민 화면에는 교정이 반영된 것처럼
    보인다(미지 키를 거부하는 것과 같은 이유). 경로가 낡는 경우가 실제로 있다 — 표면이 준 경로를
    들고 있는 사이 재추출이 그 사실의 항목 수를 바꾸면 그 인덱스는 다른 카드를 가리킨다.

    걷기 자체는 뷰 패치와 **한 구현**을 쓴다(`view_patch.apply_fields`) — 어드민 표면이 사실 경로와
    뷰 경로를 같은 표기로 내므로 규칙이 두 벌이면 한쪽에서만 맞는다. 여기서는 그 실패를 이 명령의
    어휘로 옮겨 적기만 한다.
    """
    try:
        return apply_fields(payload, fields, fact_path)
    except PatchPathMissing as exc:
        msg = f"delta_correct correction.{CORRECTION_FACT_PATH} 경로가 사실에 없다: {exc.args[0]!r}"
        raise CorrectionShapeInvalid(msg) from exc


# ── 공통 ─────────────────────────────────────────────────────────────
def _reserve_regen(
    repo: MaterializeRepository,
    ledger: Any,
    key: ViewKey,
    *,
    reason: str,
    instruction: str | None = None,
    explicit: bool = False,
) -> None:
    """재생성 예약 + 후보 진입 + 승계 불가 선언(재생성형 2종 공통).

    셋이 한 자리에 있는 이유는 하나라도 빠지면 무증상이기 때문이다: 예약만 하면 후보에 안 잡혀
    영영 안 돌고, 후보만 넣으면 ②가 해시 동일로 스킵하며, 승계를 안 막으면 사람이 보지 않은 새
    산출이 승인 상태를 물려받는다. 수리 지침은 예약과 한 몸으로 슬롯에 싣는다(모듈 docstring).
    """
    if not repo.request_view_regen(RegenRequest(key=key, instruction=instruction, explicit=explicit)):
        msg = f"재생성 대상 뷰가 없다({_subject(key)}) — 산출된 적 없는 뷰는 재생성 대상이 아니다"
        raise RegenTargetMissing(msg)
    ledger.request_full_sweep(reason)
    ledger.request_full_reprocess(reason)


def _subject(key: ViewKey) -> str:
    return f"{key.anime_id}:{key.boundary_n}:{key.lang}:{key.block_type}"


def _source_key(key: ViewKey) -> ViewKey:
    """같은 좌표의 원어 뷰 키 — 재생성의 출발점(EN-first)."""
    return dc_replace(key, lang=LANG_EN)


def _instruction_tail(command: ReviewCommand) -> str:
    """관측 문면의 꼬리 — 지침 유무만 적는다(지침 원문은 어드민 저작 텍스트라 마커에 싣지 않는다)."""
    return " · 수리 지침 첨부" if (command.instruction or "").strip() else ""
