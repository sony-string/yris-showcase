"""process(④ 가공) 슬라이스 — 임베딩·글로서리 KO 표기·요약·이름 노출 정책.

④ 가공의 결정적 코드(청킹·as-of-N 게이트·3단 매칭·역로마자화·롤링·compaction·이름정책 union)를
구현한다 — 실 LLM·실 임베딩은 경계 Protocol 뒤(테스트는 고정 픽스처, 실 호출 0).

소유 테이블: `embedding`·`glossary_entry`·`name_exposure_policy`·`reading_summary`(migrations 0011~0015).
러너↔노드 계약은 `orchestration.nodes.Node` — 노드 본체는 `pipeline.process.node`.
"""
