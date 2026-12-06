"""0179 DDL 정적 단정 — 확인된 이름 조각 표(DSN 없이도 지켜져야 하는 속성).

대상: `migrations/0179_subtitle_name_fragment.sql`. 회차 통째 교체가 되려면 키가 (작품·회차·조각·인물)이어야
하고, 원문 비저장 규율상 조각 문자열·참조·회차 말고는 담지 않아야 하며, 재적용이 멱등이어야 한다.
"""

from __future__ import annotations

import pathlib
import re

_SQL = (
    pathlib.Path(__file__).resolve().parents[1] / "migrations" / "0179_subtitle_name_fragment.sql"
).read_text(encoding="utf-8")
_FLAT = re.sub(r"\s+", " ", re.sub(r"--[^\n]*", "", _SQL))


def test_name_fragment_table_is_created_idempotently() -> None:
    assert "CREATE TABLE IF NOT EXISTS subtitle_name_fragment" in _FLAT


def test_name_fragment_key_is_anime_episode_surface_and_reference() -> None:
    """회차 단위로 지우고 다시 넣는다 — 같은 회차의 같은 조각·인물은 한 행이다."""
    assert "PRIMARY KEY (anime_id, episode_ordinal, surface, entity_ref)" in _FLAT


def test_name_fragment_table_holds_no_subtitle_text_column() -> None:
    """원문 비저장 — 조각 문자열·인물 참조·회차·시각 말고는 열이 없다."""
    body = _FLAT[_FLAT.index("(") + 1 : _FLAT.rindex("PRIMARY KEY")]
    columns = {part.strip().split(" ")[0] for part in body.split(",") if part.strip()}
    assert columns == {"anime_id", "episode_ordinal", "surface", "entity_ref", "created_at"}
