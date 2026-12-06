"""운영 프로파일(`config/pipeline.prod.toml`) — 배포까지 따라가는 **커밋된** 설정의 적합성.

이 파일이 따로 테스트를 갖는 이유는 발견 시점 때문이다. 로컬 `config/pipeline.toml`은 gitignore·
dockerignore 대상이라 이미지에 실리지 않고, 컨테이너 배치는 여기 있는 값을 읽는다. 그런데 이 파일은
개발 중 아무도 안 열어보는 자리라, 새 필수 절이 생기면 **배포해서 잡이 거부될 때** 처음 드러난다
(조립 거부는 의도된 방어지만, 그 방어를 배포에서 만나는 것은 값이 다르다).

그래서 로더 전량을 실제로 태운다 — 절 하나가 늘면 여기서 먼저 빨개진다.
"""

from __future__ import annotations

import pathlib
import tomllib

from llm.config import load_llm_config
from orchestration.config import REQUIRED_MODEL_ROLES, SUPPORTED_PROVIDERS, build_snapshot
from pipeline.materialize.config import load_materialize_config
from pipeline.process.config import load_process_config
from pipeline.process.song_config import load_song_link_config
from pipeline.production import load_forward_vocab
from pipeline.subtitle.config import load_subtitle_config

_PROD = pathlib.Path(__file__).resolve().parents[1] / "config" / "pipeline.prod.toml"
# 예시 config도 같은 발견 시점 규율을 받는다 — 팀원의 로컬 시작점이라, 로더 거부·사고 표 구멍이
# prod에서만 걸리면 예시를 복사한 로컬 첫 실행이 배포와 다른 자리에서 죽는다(실측: 예시 sc1이
# 회차 가산 예산 결손으로 로더 거부, 사고 표 구멍 3종이 기본 0으로 낙하).
_EXAMPLE = pathlib.Path(__file__).resolve().parents[1] / "config" / "pipeline.example.toml"
# 태스크 정의(`YRIS_PIPELINE_PROFILE`)가 고르는 이름. 여기가 바뀌면 인프라 tfvars도 함께 바뀌어야 한다.
_PROFILE = "default"
# OpenAI 대체 프로파일 — 채점 칸만 Anthropic. 잡마다 YRIS_PIPELINE_PROFILE로 고른다.
_FALLBACK = "claude_fallback"


def _doc() -> dict:
    return tomllib.loads(_PROD.read_text(encoding="utf-8"))


def test_the_committed_operational_profile_exists_and_ships() -> None:
    """이미지에 실릴 파일이 실재한다 — dockerignore가 빼는 이름이면 배포가 빈손으로 뜬다."""
    assert _PROD.is_file()
    ignored = (_PROD.parents[1] / ".dockerignore").read_text(encoding="utf-8")
    assert f"config/{_PROD.name}" not in ignored


def test_every_loader_accepts_the_operational_profile() -> None:
    """로더 7종 전량 — 절 하나가 늘면 배포가 아니라 여기서 먼저 걸린다."""
    doc = _doc()
    build_snapshot(doc, _PROFILE)
    load_llm_config(doc, _PROFILE)
    load_process_config(doc, _PROFILE)
    load_song_link_config(doc, _PROFILE)
    load_materialize_config(doc, _PROFILE)
    load_subtitle_config(str(_PROD), _PROFILE)
    load_forward_vocab(doc, _PROFILE)


def test_defaulted_tuning_keys_are_still_declared_in_the_operational_profile() -> None:
    """코드 기본값을 가진 🔴 튜닝 키도 운영 프로파일에 **명시**돼 있어야 한다.

    기본값 관용은 로컬·팀원 프로파일의 마이그레이션 부담을 줄이는 장치지, 운영 값을 코드에 숨기는
    장치가 아니다 — 리베이스·머지로 키가 사라지면 로더는 통과하고 잡은 조용히 기본값으로 돌아,
    「어떤 상한으로 돌았는가」를 설정 파일로 감사할 수 없게 된다.
    """
    subtitle = _doc()["profiles"][_PROFILE]["subtitle"]
    cap = subtitle.get("score_future_evidence_cap")
    assert isinstance(cap, int) and not isinstance(cap, bool) and cap > 0
    # 산출량 미달 재호출도 같은 규율 — 기본값(끔)에 기대면 「운영이 미달마다 몇 번 더 불렀나」가 파일에서
    # 안 보인다(파싱 실패 K를 빌려 쓰던 동안 그 값이 어디에도 드러나지 않았다).
    recall_retry = subtitle.get("derive_recall_retry_k")
    assert isinstance(recall_retry, int) and not isinstance(recall_retry, bool) and recall_retry >= 0
    # forward-vocab도 같은 규율 — 결손 완충은 로컬용이고, 운영은 「어떤 어휘로 돌았는가」가 파일에
    # 명시돼야 한다(빈 배열 명시 = 어휘 미배선이라는 운영 선언).
    gates = _doc()["profiles"][_PROFILE].get("gates")
    assert isinstance(gates, dict) and isinstance(gates.get("forward_vocab"), list)


def test_forward_vocab_loader_defaults_on_absence_and_rejects_invalid_shapes() -> None:
    """forward-vocab 로더 — 절 결손은 공집합 완충(구 프로파일 호환), 형식 위반은 명시 거부.

    조용히 빈 값으로 접으면 어휘를 채웠다고 믿는 운영과 실제 주입값이 갈린다 — 결손(의도 가능)과
    무효(오타·형식 실수)는 다른 사건이다.
    """
    import pytest
    from pipeline.assembly import AssemblyIncomplete
    from pipeline.production import load_forward_vocab

    assert load_forward_vocab({"profiles": {"p": {}}}, "p") == ()  # 절 결손 = 완충
    doc = {"profiles": {"p": {"gates": {"forward_vocab": ["훗날", "spoiler"]}}}}
    assert load_forward_vocab(doc, "p") == ("훗날", "spoiler")
    with pytest.raises(AssemblyIncomplete):
        load_forward_vocab({"profiles": {"p": {"gates": "oops"}}}, "p")
    with pytest.raises(AssemblyIncomplete):
        load_forward_vocab({"profiles": {"p": {"gates": {"forward_vocab": ["", "훗날"]}}}}, "p")


def test_forward_vocab_loader_rejects_terms_the_scan_can_never_match() -> None:
    """소비 스캔은 어절 토큰 단위 완전 일치다 — 다어절 구·공백 부착·숫자 포함 항목은 실려도 영구
    미매칭이라 명시 거부한다(「어휘를 채웠는데 신호 0」은 진단 표면이 없는 실패다)."""
    import pytest
    from pipeline.assembly import AssemblyIncomplete
    from pipeline.production import load_forward_vocab

    for bad in (["later revealed"], ["훗날 "], [" 훗날"], ["ep2훗날"]):
        doc = {"profiles": {"p": {"gates": {"forward_vocab": bad}}}}
        with pytest.raises(AssemblyIncomplete, match="소비 불가"):
            load_forward_vocab(doc, "p")


def test_the_operational_profile_assigns_a_supported_provider_to_every_role() -> None:
    """provider는 모델 이름으로 추측되지 않는다 — 배정이 빠지면 잡이 거부된다(코드 기본값 없음)."""
    snapshot = build_snapshot(_doc(), _PROFILE)

    assert set(snapshot.providers) == set(snapshot.models)
    assert set(REQUIRED_MODEL_ROLES) <= set(snapshot.providers)
    assert set(snapshot.providers.values()) <= set(SUPPORTED_PROVIDERS)
    # 한 모델이 두 provider로 갈리면 라우팅 키(모델 이름)가 어디를 가리킬지 설정에 없다.
    by_model: dict[str, str] = {}
    for role, provider in snapshot.providers.items():
        assert by_model.setdefault(snapshot.models[role], provider) == provider


def test_the_operational_profile_assigns_the_synopsis_models_and_section() -> None:
    """자막 줄거리는 새 용도로 배정한다 — 자막 derive 칸은 그대로, 검증은 줄거리와 다른 회사.

    자막 사용 작품의 조립은 두 배정과 절을 요구하므로 운영 프로파일에 셋 다 있어야 첫 자막 작품이 배포에서
    거부되지 않는다. 사고 강도는 줄거리·재작성 low(OpenAI 등급), 검증 medium(Anthropic 적응형 등급)이다.
    검증이 구글을 떠난 것은 경량 티어 전체가 Anthropic으로 옮겨서다(줄거리와 회사가 갈리는 조건은 그대로).
    """
    from pipeline.subtitle.synopsis.config import build_synopsis_config, missing_synopsis_assignment

    doc = _doc()
    for profile in (_PROFILE, "sc1_onboarding_lock", _FALLBACK):
        snapshot, llm = build_snapshot(doc, profile), load_llm_config(doc, profile)
        assert snapshot.models["subtitle_derive"] == "gpt-6.1-terra"
        assert (snapshot.models["subtitle_synopsis"], snapshot.providers["subtitle_synopsis"]) == (
            "gpt-6.1-sol",
            "openai",
        )
        assert (snapshot.models["subtitle_verify"], snapshot.providers["subtitle_verify"]) == (
            "claude-haiku-5-5",
            "anthropic",
        )
        assert snapshot.providers["subtitle_verify"] != snapshot.providers["subtitle_synopsis"]
        assert llm.thinking_for("subtitle:synopsis") == "low"
        assert llm.thinking_for("subtitle:synopsis-rewrite") == "low"
        assert llm.thinking_for("subtitle:synopsis-verify") == "medium"
        config = build_synopsis_config(doc, profile)
        assert config is not None
        assert (config.min_sentences, config.drop_signal_ratio) == (5, 0.3)
        assert missing_synopsis_assignment(snapshot.models, config) == []


def test_optional_synopsis_roles_leave_the_view_recipe_and_card_salt_alone() -> None:
    """선택 용도를 더해도 물질화 제조법·옛 카드 소금이 그대로다 — 운영 프로파일에 배정을 얹는 것이
    전 작품 뷰의 재물질화가 되면 안 된다(둘 다 역할 이름으로 모델을 골라 쓴다)."""
    from pipeline.materialize.node import RenderPrompts, current_recipe, summary_version_salt

    snapshot = build_snapshot(_doc(), _PROFILE)
    full = tuple(sorted(snapshot.models.items()))
    bare = tuple(sorted((r, m) for r, m in snapshot.models.items() if r in REQUIRED_MODEL_ROLES))
    assert full != bare
    prompts = RenderPrompts(localize="loc", compaction=("cmp",), judge="rubric")
    assert current_recipe(render_prompts=prompts, model_identity=full) == current_recipe(
        render_prompts=prompts, model_identity=bare
    )
    assert summary_version_salt(("cmp",), full) == summary_version_salt(("cmp",), bare)


def test_every_upper_tier_purpose_has_a_grade_not_a_token_budget() -> None:
    """상위 티어로 가는 용도는 등급 문자열이어야 한다 — 정수는 그 provider가 거부한다.

    표에서 빠지면 `default`(정수)가 먹어 그 호출만 실행 중에 죽는다. 어느 용도가 상위 티어인지는
    모델 배정이 정하므로, 배정이 바뀌면 이 표도 함께 바뀌어야 한다.
    """
    doc = _doc()
    snapshot, llm = build_snapshot(doc, _PROFILE), load_llm_config(doc, _PROFILE)
    grade_only = {
        role for role, provider in snapshot.providers.items() if provider == "openai"
    }
    if not grade_only:  # 전부 한 provider면 이 축이 성립하지 않는다.
        return
    # 채점·자막 derive 모델을 쓰는 용도 전량(호출부가 넘기는 purpose 문자열 그대로).
    upper_tier = (
        "harness:judge",
        "subtitle:score",
        "subtitle:score-recheck",
        "subtitle:derive",
        "materialize:semantic",
        "enrich:score",
        "enrich:structure",
        "enrich:restructure",
        "glossary:judge",
    )
    for purpose in upper_tier:
        assert isinstance(llm.thinking_for(purpose), str), purpose


def test_every_thinking_value_is_one_the_anthropic_models_accept() -> None:
    """Anthropic으로 가는 모델은 표의 모든 값을 받을 수 있어야 한다 — 거부는 실행 중에야 난다.

    로더는 용도→provider 대응을 모르므로(값 형태만 본다) 토큰 상한(양의 정수)이나 그 모델이 끌 수
    없는 「끔」이 남아 있으면 배포 뒤 그 용도의 콜이 전부 거부되고, 그 실패는 격리율 차단으로
    위장된다. 구글 배정이 하나도 없으면 토큰 상한을 받는 경로가 아예 없다.
    """
    from llm.anthropic import thinking_fields

    doc = _doc()
    for profile in (_PROFILE, "sc1_onboarding_lock", _FALLBACK):
        snapshot, llm = build_snapshot(doc, profile), load_llm_config(doc, profile)
        values = [llm.thinking_default, *llm.thinking_budgets.values()]
        if "google" not in snapshot.providers.values():
            assert not [v for v in values if isinstance(v, int) and v > 0], profile
        claude_models = {
            snapshot.models[role] for role, p in snapshot.providers.items() if p == "anthropic"
        }
        for model in claude_models:
            for value in values:
                thinking_fields(model, value)  # 거부면 UnsupportedThinkingValue
        if claude_models:
            assert llm.max_output_tokens is not None and llm.max_output_tokens > 0, profile
        # 실측으로 정한 강도(2026-10-09 눈가림 A/B) — 추출 접두는 블록·재시도 전부를 덮는다.
        assert llm.thinking_for("extract:battle-record:retry") == "medium", profile
        assert llm.thinking_for("materialize:localize") == "low", profile


# 생성 콜이 아니라서 사고 강도 축이 없는 식별자 — 임베딩·HTTP 어댑터·판정 실패 사유가 같은
# 모양(`갈래:이름`)을 쓴다. 이 목록에 넣는 것은 「사고를 안 준다」가 아니라 「그 표의 대상이
# 아니다」라는 뜻이다.
_NOT_A_GENERATION_CALL = frozenset(
    {"embedding:predict", "youtube:videos", "process:song-link", "skip:empty_input"}
)

# 사고를 **주지 않기로 정한** 생성 용도. 비워 둔 채 지나간 것과 정하고 비운 것을 가르려고 적는다.
_DELIBERATELY_NO_THINKING = frozenset(
    {
        "glossary:term",  # 등재 표기 후보 — 결정적 계층이 먼저 답하고 모델은 잔량만 받는다.
        "glossary:transliterate",  # 음차 — 규칙 변환에 가깝다.
        "materialize:ability-compress",  # 능력표 압축 — 있는 문장을 줄인다.
        "summary:roll",  # 회차 요약 굴리기.
        "summary:reintegrate",  # 요약 재통합.
        "summary:compact",  # 압축.
        "summary:compact_cards",  # 카드 압축.
    }
)


def test_no_call_purpose_slips_past_the_thinking_table_undecided() -> None:
    """코드가 쓰는 용도 문자열은 표에 있거나 면제 목록에 있어야 한다 — 둘 다 아니면 실패.

    강도를 정하라는 검사가 아니라 **결정을 기록하지 않고 지나가는 것**을 막는 검사다. 실측 사고:
    수리 재작성 용도가 어느 프로파일 표에도 없어 기본값 0을 받았고, 그 경로가 정수를 거부하지
    않는 provider라 호출이 죽지도 않아 사고가 꺼진 채 한 런을 통째로 돌았다. 번역 계열은 사고를
    켜 두고 그 수리만 꺼져 있었다는 사실이 런 뒤 트레이스를 뒤져서야 드러났다.
    """
    import re

    root = _PROD.parents[1]
    seen: set[str] = set()
    for folder in ("pipeline", "llm", "harness", "evalset"):
        for path in (root / folder).rglob("*.py"):
            seen |= set(re.findall(r'"([a-z][a-z0-9-]*:[a-z][a-z0-9_-]*)"', path.read_text("utf-8")))

    doc = _doc()
    for profile in (_PROFILE, "sc1_onboarding_lock", _FALLBACK):
        table = doc["profiles"][profile]["llm"]["thinking"]
        undecided = seen - _NOT_A_GENERATION_CALL - _DELIBERATELY_NO_THINKING - set(table)
        assert not undecided, f"{profile}: 사고 강도가 정해지지 않은 용도 {sorted(undecided)}"


def test_every_loader_accepts_the_sc1_lock_profile() -> None:
    """SC-1 잠금 프로파일도 로더 전량을 통과한다 — 태스크 정의가 이 이름을 고르는 순간 처음
    열리는 자리라, 절 결손이면 잠금 온보딩 잡이 배포에서 거부된다(default와 같은 발견 시점 규율)."""
    doc = _doc()
    profile = "sc1_onboarding_lock"
    build_snapshot(doc, profile)
    load_llm_config(doc, profile)
    load_process_config(doc, profile)
    load_song_link_config(doc, profile)
    load_materialize_config(doc, profile)
    load_subtitle_config(str(_PROD), profile)
    load_forward_vocab(doc, profile)


def test_the_sc1_lock_profile_differs_from_default_only_by_the_promote_threshold() -> None:
    """잠금 프로파일 = default + enrich_threshold_t 1.0(자동 promote 0) — 그 외 전 절 동치.

    복사본이라 default 튜닝이 여기 반영되지 않으면 잠금 온보딩이 낡은 값으로 돈다 — 동치 단정이
    그 드리프트를 배포 전에 잡는다(값이 갈라야 하는 유일한 축은 자동화 잠금 임계뿐이다).
    """
    profiles = _doc()["profiles"]
    lock = profiles["sc1_onboarding_lock"]
    default = profiles["default"]
    assert lock["thresholds"]["enrich_threshold_t"] == 1.0
    lock_rest = {
        section: (
            {k: v for k, v in body.items() if k != "enrich_threshold_t"}
            if section == "thresholds"
            else body
        )
        for section, body in lock.items()
    }
    default_rest = {
        section: (
            {k: v for k, v in body.items() if k != "enrich_threshold_t"}
            if section == "thresholds"
            else body
        )
        for section, body in default.items()
    }
    assert lock_rest == default_rest


def test_every_loader_accepts_the_example_profiles() -> None:
    """예시 config의 두 프로파일도 로더 전량을 통과한다 — 예시는 팀원의 로컬 시작점이다."""
    doc = tomllib.loads(_EXAMPLE.read_text(encoding="utf-8"))
    for profile in (_PROFILE, "sc1_onboarding_lock"):
        build_snapshot(doc, profile)
        load_llm_config(doc, profile)
        load_process_config(doc, profile)
        load_song_link_config(doc, profile)
        load_materialize_config(doc, profile)
        load_subtitle_config(str(_EXAMPLE), profile)
        load_forward_vocab(doc, profile)


def test_no_call_purpose_slips_past_the_example_thinking_table_either() -> None:
    """사고 강도 표의 「표에도 면제에도 없으면 실패」 가드를 예시 config에도 건다."""
    import re

    root = _EXAMPLE.parents[1]
    seen: set[str] = set()
    for folder in ("pipeline", "llm", "harness", "evalset"):
        for path in (root / folder).rglob("*.py"):
            seen |= set(re.findall(r'"([a-z][a-z0-9-]*:[a-z][a-z0-9_-]*)"', path.read_text("utf-8")))

    doc = tomllib.loads(_EXAMPLE.read_text(encoding="utf-8"))
    for profile in (_PROFILE, "sc1_onboarding_lock"):
        table = doc["profiles"][profile]["llm"]["thinking"]
        undecided = seen - _NOT_A_GENERATION_CALL - _DELIBERATELY_NO_THINKING - set(table)
        assert not undecided, f"example {profile}: 사고 강도 미결정 용도 {sorted(undecided)}"


def test_every_loader_accepts_the_claude_fallback_profile() -> None:
    """OpenAI 대체 프로파일도 로더 전량을 통과한다 — 비상시 처음 고르는 순간 절 결손으로 거부되면 늦다."""
    doc = _doc()
    build_snapshot(doc, _FALLBACK)
    load_llm_config(doc, _FALLBACK)
    load_process_config(doc, _FALLBACK)
    load_song_link_config(doc, _FALLBACK)
    load_materialize_config(doc, _FALLBACK)
    load_subtitle_config(str(_PROD), _FALLBACK)
    load_forward_vocab(doc, _FALLBACK)


def test_the_claude_fallback_profile_differs_from_default_only_by_the_scoring_assignment() -> None:
    """대체 프로파일 = default + 채점 칸 claude-sonnet-5(Anthropic) + 검수 전용 — 그 외 전 절 동치.

    복사본이라 default 튜닝이 여기 반영되지 않으면 비상 잡이 낡은 값으로 돈다 — 동치 단정이 그 드리프트를
    배포 전에 잡는다. claude-sonnet-5-5는 수리 재번역을 안전 분류기로 전량 거절해(실측) 쓰지 않는다.
    """
    profiles = _doc()["profiles"]
    fallback, default = profiles[_FALLBACK], profiles[_PROFILE]
    assert fallback["models"]["scoring"] == "claude-sonnet-5"
    assert fallback["providers"]["scoring"] == "anthropic"

    assert fallback["runner"]["review_only"] is True  # 검수 전용 — 온보딩·새 회차 거부
    assert fallback["runner"]["defer_embedding"] is False  # 임베딩은 돈다 — 원천 사실 교정이 소화된다

    # 심판은 Sonnet 5에 맞춘 사고 등급(medium)과 응답 대기 상한을 따로 둔다 — 실측으로 정한 차이다.
    assert fallback["llm"]["thinking"]["harness:judge"] == "medium"
    assert fallback["llm"]["timeout_seconds_by_purpose"]["harness:judge"] == 300

    def without_fallback_keys(profile: dict) -> dict:
        # 거절 대체는 이 프로파일에 없다 — 채점 모델(Sonnet 5)과 같은 모델로는 대체할 수 없다.
        dropped = {
            "models": {"scoring", "generation_refusal_fallback"},
            "providers": {"scoring", "generation_refusal_fallback"},
            "runner": {"review_only", "defer_embedding"},
        }
        body = {
            section: {k: v for k, v in content.items() if k not in dropped.get(section, set())}
            for section, content in profile.items()
        }
        llm = body["llm"]
        for table in ("thinking", "timeout_seconds_by_purpose"):
            llm[table] = {k: v for k, v in llm[table].items() if k != "harness:judge"}
        return body

    assert without_fallback_keys(fallback) == without_fallback_keys(default)


def test_the_claude_fallback_profile_keeps_the_openai_only_roles_on_openai() -> None:
    """자막 derive·줄거리·임베딩은 대체하지 않는다 — 새 작품·새 회차용이고 임베딩은 벡터 공간이 같아야 한다.
    """
    snapshot = build_snapshot(_doc(), _FALLBACK)
    assert snapshot.providers["scoring"] == "anthropic"
    assert snapshot.providers["generation"] == "anthropic"
    for role in ("subtitle_derive", "subtitle_synopsis", "embedding"):
        assert snapshot.providers[role] == "openai", role


def test_the_claude_fallback_profile_routes_scoring_to_anthropic_and_the_rest_unchanged() -> None:
    """대체 프로파일로 조립하면 채점 모델은 Anthropic 클라이언트로, 자막 derive·임베딩은 OpenAI로 간다."""
    from llm.anthropic import AnthropicClient
    from llm.observation import CollectingLlmObserver
    from llm.openai import OpenAiClient, OpenAiEmbeddingClient
    from llm.transport import LlmCallBudget
    from pipeline.production import _llm_clients

    doc = _doc()
    snapshot, llm = build_snapshot(doc, _FALLBACK), load_llm_config(doc, _FALLBACK)
    env = {"ANTHROPIC_API_KEY": "a", "OPENAI_API_KEY": "o"}
    routed, embedding = _llm_clients(env, snapshot, llm, LlmCallBudget(budget=10), CollectingLlmObserver())

    assert isinstance(routed.client_by_model["claude-sonnet-5"], AnthropicClient)
    assert isinstance(routed.client_by_model["claude-haiku-5-5"], AnthropicClient)
    assert isinstance(routed.client_by_model["gpt-6.1-terra"], OpenAiClient)  # 자막 derive
    assert isinstance(embedding, OpenAiEmbeddingClient)


def test_the_claude_fallback_scoring_purposes_keep_their_thinking_grade() -> None:
    """대체 프로파일의 채점 용도는 전부 등급으로 나간다 — 심판만 medium, 나머지는 low.

    표에서 빠지면 Sonnet 5는 기본값 0을 받아 사고 없이 돈다.

    OpenAI 배정만 보는 등급 검사(위)는 채점 칸이 Anthropic으로 옮긴 이 프로파일을 보지 못한다.
    """
    from llm.anthropic import thinking_fields

    doc = _doc()
    snapshot, llm = build_snapshot(doc, _FALLBACK), load_llm_config(doc, _FALLBACK)
    model = snapshot.models["scoring"]
    assert model != "claude-sonnet-5-5"  # 수리 재번역을 안전 분류기로 전량 거절한다(실측)
    for purpose in (
        "harness:judge",
        "materialize:semantic",
        "materialize:repair-localize",
        "subtitle:score",
        "subtitle:score-recheck",
        "enrich:score",
        "enrich:structure",
        "enrich:restructure",
        "glossary:judge",
    ):
        fields = thinking_fields(model, llm.thinking_for(purpose), purpose)
        grade = "medium" if purpose == "harness:judge" else "low"
        assert fields == ({"type": "adaptive"}, grade), purpose
    assert llm.timeout_for("harness:judge") == 300  # 심판 긴 꼬리(최장 137초)가 시간 초과로 재호출되지 않게


def test_the_operational_profile_routes_generation_refusals_to_sonnet_5_only() -> None:
    """운영 default는 만드는 모델(Haiku)의 거절만 Sonnet 5로 다시 보낸다 — 대체 프로파일은 채점이 Sonnet 5라
    대체가 없다(만드는 쪽과 판정하는 쪽이 같은 모델이 된다)."""
    from llm.anthropic import AnthropicClient
    from llm.observation import CollectingLlmObserver
    from llm.transport import LlmCallBudget
    from pipeline.production import _llm_clients

    doc = _doc()
    env = {"ANTHROPIC_API_KEY": "a", "OPENAI_API_KEY": "o"}
    for profile, expected in (
        (_PROFILE, {"claude-haiku-5-5": "claude-sonnet-5"}),
        ("sc1_onboarding_lock", {"claude-haiku-5-5": "claude-sonnet-5"}),
        (_FALLBACK, {}),
    ):
        snapshot, llm = build_snapshot(doc, profile), load_llm_config(doc, profile)
        routed, _ = _llm_clients(env, snapshot, llm, LlmCallBudget(budget=10), CollectingLlmObserver())
        assert dict(routed.refusal_fallback) == expected, profile
        for fallback in expected.values():
            assert isinstance(routed.client_by_model[fallback], AnthropicClient)
