"""검역 엔티티 대조·증거 선별이 쓰는 표시명 축 — 자막이 실제로 부르는 표기가 실리는가.

레지스트리 표시명은 로마자(`Satoru Gojo`)인데 자막 사실 본문은 한자와 한글이 섞인 문장
(`五条가 현장에 온다`)이다. 로마자로 한자를 찾으니 적중이 0이었고, 그 결과 둘이 함께 죽었다 —
검역의 인용 엔티티 대조가 통째로 면제로 빠져 어떤 번호든 통과했고, 미래 증거 선별의 delta별
라운드로빈이 그룹을 못 만들어 40칸 중 27칸이 균등 표집으로 넘어갔다(어느 delta에도 필요 없어서가
아니라 순서상 밀려서 잘리므로, 진짜 누출의 핵심 증거가 잘릴 수 있다).
"""

from __future__ import annotations

from dataclasses import dataclass

from pipeline.store_bridge import RegistryExistencePort, _romanization_key


@dataclass(frozen=True)
class _Name:
    entity_id: str
    display_name: str
    reveal_episode: int = 1


@dataclass(frozen=True)
class _Registry:
    names: tuple[_Name, ...]

    def all_names(self, anime_id: int):
        del anime_id
        return list(self.names)


@dataclass(frozen=True)
class _CharacterName:
    name_full: str
    name_native: str


@dataclass(frozen=True)
class _Collect:
    rows: tuple[_CharacterName, ...]

    def get_character_names(self, anime_id: int):
        del anime_id
        return list(self.rows)


@dataclass(frozen=True)
class _Entry:
    entity_id: str
    display_ko: str


@dataclass(frozen=True)
class _Process:
    entries: tuple[_Entry, ...]

    def glossary_entries(self, anime_id: int):
        del anime_id
        return list(self.entries)


_REGISTRY = _Registry((_Name("113415:character:satoru-gojo", "Satoru Gojo"),))
_COLLECT = _Collect((_CharacterName("Satoru Gojou", "五条悟"),))
_PROCESS = _Process((_Entry("113415:character:satoru-gojo", "고죠 사토루"),))


def test_the_romanization_key_bridges_the_two_name_tables():
    """두 표가 서로 다른 로마자 규칙으로 채워져 있다 — 장음만 접어 잇는다."""
    assert _romanization_key("Satoru Gojou") == _romanization_key("Satoru Gojo")
    assert _romanization_key("Yuuji Itadori") == _romanization_key("Yuji Itadori")
    # 그 이상 뭉개지 않는다 — 서로 다른 인물이 한 키로 붙으면 안 된다.
    assert _romanization_key("Megumi Fushiguro") != _romanization_key("Satoru Gojo")


def test_entity_listing_carries_the_surfaces_the_subtitles_actually_use():
    """원어 표기와 한국어 등재 표기가 같은 엔티티에 붙는다. 성만도 함께 — 자막이 훨씬 자주 쓴다."""
    port = RegistryExistencePort(_REGISTRY, collect=_COLLECT, process=_PROCESS)

    surfaces = {s for e, s in port.entity_listing(113415, reveal_ordinal=3)}

    assert surfaces == {"Satoru Gojo", "五条悟", "五条", "고죠 사토루"}


def test_entity_listing_degrades_to_the_registry_alone_when_sources_are_absent():
    """수집·가공이 미배선인 구간은 종전 거동 그대로다(축이 없다고 판정이 조여지지 않는다)."""
    port = RegistryExistencePort(_REGISTRY)

    assert port.entity_listing(113415, reveal_ordinal=3) == [
        ("113415:character:satoru-gojo", "Satoru Gojo")
    ]


def test_a_future_episode_name_stays_out_of_the_listing():
    """미래 이름은 reveal 필터가 거른다 — 표기를 더 실었다고 그 게이트가 느슨해지지 않는다."""
    registry = _Registry((_Name("113415:character:nanami", "Kento Nanami", reveal_episode=9),))
    port = RegistryExistencePort(registry, collect=_COLLECT, process=_PROCESS)

    assert port.entity_listing(113415, reveal_ordinal=3) == []
