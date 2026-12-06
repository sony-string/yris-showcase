"""params.merged_env_view — argv 단일 발주 채널을 env만 읽는 조립 seam에 잇는 뷰.

실측 사고의 회귀 고정: 어드민 발주(argv 단일)로 온 작품 축이 조립에 닿지 않아
`AssemblyIncomplete: YRIS_ANIME_ID 미설정`으로 태스크가 즉사했다.
"""

from orchestration.params import merged_env_view


def test_argv_parameters_land_under_their_env_names():
    view = merged_env_view(["--job-type", "onboarding", "--anime-id", "42"], {})
    assert view["YRIS_JOB_TYPE"] == "onboarding"
    assert view["YRIS_ANIME_ID"] == "42"


def test_argv_wins_over_env_for_the_same_parameter():
    view = merged_env_view(["--anime-id", "42"], {"YRIS_ANIME_ID": "7"})
    assert view["YRIS_ANIME_ID"] == "42"


def test_unrelated_env_entries_pass_through_untouched():
    env = {"YRIS_GUIDE_GEN_DSN": "postgresql://x", "YRIS_APPLY_MIGRATIONS": "1"}
    view = merged_env_view(["--anime-id", "42"], env)
    assert view["YRIS_GUIDE_GEN_DSN"] == "postgresql://x"
    assert view["YRIS_APPLY_MIGRATIONS"] == "1"
    assert env == {"YRIS_GUIDE_GEN_DSN": "postgresql://x", "YRIS_APPLY_MIGRATIONS": "1"}  # 원본 불변


def test_malformed_argv_returns_env_unchanged_for_the_parser_to_reject():
    """형식 오류의 거부·기록은 파서·라이프사이클 소유 — 뷰는 관여하지 않고 물러난다."""
    env = {"YRIS_ANIME_ID": "7"}
    view = merged_env_view(["--unknown-flag", "x"], env)
    assert view == env
    assert view is not env  # 사본 — 호출측이 변조해도 원본은 안전


def test_param_env_overlay_contains_only_parameters():
    from orchestration.params import param_env_overlay

    overlay = param_env_overlay(["--anime-id", "42"], {"YRIS_GUIDE_GEN_DSN": "postgresql://x"})
    assert overlay == {"YRIS_ANIME_ID": "42"}  # 파라미터만 — 무관 env는 승격 재료가 아니다


def test_param_env_overlay_is_empty_for_malformed_argv():
    from orchestration.params import param_env_overlay

    assert param_env_overlay(["--unknown-flag", "x"], {"YRIS_ANIME_ID": "7"}) == {}
