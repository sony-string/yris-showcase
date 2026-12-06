"""자막 트랙 슬라이스 — derive(②′)·score(③′ 검역 judge)·enrich(③″ 조건부 자동 promote).

이 패키지는 4개 DAG 노드(`mapping_validate`·`subtitle_derive`·`score`·`enrich`)와 그 도메인
저장소(`subtitle_fact`·`reliability_score`·`enrichment_candidate`·`subtitle_mapping_issue`)를
소유한다. 러너·영속·멱등 스킵·디스패치는 오케스트레이션 몫(노드는 nodes.Node만 구현).

⚠️ 안전 최전선: score의 forward-bleed 플래그는 게시 검역(게이팅 회귀 KPI 최우선). 과소검출 = 누출 방향이라
코드는 검역을 **해제하지 않는다**(해제는 사람만 — fail-safe).
"""
