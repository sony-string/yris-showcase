"""물질화(materialize) 슬라이스 — ⑤ 스파인의 마루.

각 (작품×경계 N×언어×블록)을 fold(2레인)→관련도→resolve→gate①→localize→gate②→semantic으로
조립해 FE view 계약(`contracts/fe-view/`)으로 프로젝션한 완성 뷰(`materialized_view`)를 산출한다.
안전 권위는 전부 결정적 코드(fold ≤N·gate·resolve·입력 해시) — LLM은 localize·semantic 2곳뿐.

상태 전이는 **draft 산출까지**다 — validated 이후는 publish 소관.
"""
