"""공백 집합의 수직 탭(0218) — PostgreSQL 16은 E-문자열의 `\\v`를 수직 탭이 아니라 글자 v로 읽는다.

운영 RDS(16)에서 쓰기 함수가 값 앞뒤의 소문자 v를 공백으로 잘라 저장했다(수기 곡 제목 「vivid vice」 →
「ivid vice」). 17부터는 `\\v`가 수직 탭이라 고치기 전에도 값이 맞게 나온다 — 회귀를 실제로 보려면
`YRIS_TEST_PG_DSN`을 PG16에 대고 `-m pg`로 돌린다. 어느 버전이든 설치된 함수 본문에 `\\f\\v`가 남지
않았는지는 본다.
"""

from __future__ import annotations

import os
import pathlib

import pytest

from tests.support.recall_views import reset_and_apply

_MIGRATIONS = pathlib.Path(__file__).resolve().parents[2] / "migrations"
_DSN = os.environ.get("YRIS_TEST_PG_DSN")
# 옛 표기를 담은 채 적용된 파일 — 0218이 설치된 함수와 제약을 고친다. 0218은 고칠 표기를 본문에 적는다.
_KNOWN_BACKSLASH_V = frozenset(
    {
        "0047_collect_anime_song.sql",
        "0050_publish_contract_song_surface.sql",
        "0069_publish_contract_registration_surface.sql",
        "0082_publish_contract_song_promotion.sql",
        "0088_publish_contract_withdrawal_surface.sql",
        "0092_collect_anime_song_description.sql",
        "0096_publish_contract_actor_name.sql",
        "0107_process_song_description_translation.sql",
        "0128_publish_register_wiki_entrypoint_normalize.sql",
        "0130_subtitle_manual_file_url.sql",
        "0133_publish_register_music_source_episode_infobox.sql",
        "0166_publish_register_multi_media_per_season.sql",
        "0188_publish_register_use_subtitle.sql",
        "0206_publish_register_subtitle_basis.sql",
        "0218_publish_vertical_tab_whitespace.sql",
    }
)
A = 9001


def test_new_migrations_spell_the_vertical_tab_as_a_hex_escape() -> None:
    # 옛 함수 본문을 복사해 다시 정의하면 `\v`가 되살아난다 — 새 파일은 `\x0b`로 적는다.
    offenders = sorted(
        path.name
        for path in _MIGRATIONS.glob("*.sql")
        if "\\v" in path.read_text(encoding="utf-8") and path.name not in _KNOWN_BACKSLASH_V
    )

    assert offenders == []


@pytest.fixture
def cur():
    if not _DSN:
        pytest.skip("YRIS_TEST_PG_DSN 미설정 — 실 PG 적합성 skip")
    psycopg = pytest.importorskip("psycopg")
    conn = psycopg.connect(_DSN, autocommit=True)
    with conn.cursor() as c:
        reset_and_apply(c)
        c.execute("INSERT INTO onboarding_config (anime_id) VALUES (%s)", (A,))
        yield c
    conn.close()


def _song(cur, title: str, artist: str) -> tuple[str, str]:
    cur.execute(
        "SELECT contract.register_song(%s, %s, %s, 'OP', '1-12', '김검수')", (A, title, artist)
    )
    cur.execute("SELECT title, artist FROM anime_song WHERE anime_id = %s", (A,))
    return cur.fetchone()


@pytest.mark.pg
def test_no_installed_function_keeps_the_backslash_v(cur) -> None:
    cur.execute(r"SELECT p.oid::regprocedure::text FROM pg_proc p WHERE strpos(p.prosrc, '\f\v') > 0")

    assert cur.fetchall() == []


@pytest.mark.pg
def test_manual_song_keeps_its_leading_and_trailing_v(cur) -> None:
    assert _song(cur, " vivid vice ", "Who-ya Extended v") == ("vivid vice", "Who-ya Extended v")


@pytest.mark.pg
def test_a_song_titled_only_v_passes_the_function_and_the_title_check(cur) -> None:
    # 16에서는 함수가 「곡명이 비었다」로 거절했고, 제약도 같은 집합이라 막았다.
    assert _song(cur, "v", "Eve") == ("v", "Eve")


@pytest.mark.pg
def test_manual_song_still_trims_real_whitespace_including_the_vertical_tab(cur) -> None:
    assert _song(cur, "\x0b　Gurenge\t", "LiSA ") == ("Gurenge", "LiSA")
