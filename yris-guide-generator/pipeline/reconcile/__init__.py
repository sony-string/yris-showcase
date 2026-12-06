"""정합(reconcile) 슬라이스분 — 결정적 보수 병합·이름 reveal 하향·의심 surface(FR-6).

비결정 재추출로 흔들린 같은 인물 중복/오배선(coref)을 **보수적으로**(단일 후보일 때만) 수렴하고,
자막 derive 사실로 이름 reveal을 교정한다. **독립 실행 노드**(추출 러너 꼬리 결합 금지 — 선행 =
자막 derive 완료). 내부 순서 고정: **정리(coref) → 이름 reveal 하향(lower-only)**. 순서가 반대면
일시적 오배선이 영구 조기 reveal로 고착한다(리뷰 confirmed). 정합 = 결정적 코드(LLM 무관여).
"""
