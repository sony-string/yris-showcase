"""이름 마스킹 매처 — **정본은 `gates.name_exposure`**(마커 #7 단일화 완료). 위임 재수출 shim.

이 모듈에 있던 접힘-인식 마스킹(`mask_text`·`_fold_with_map`·`contains_surface`)은 이름 노출 정책
union의 정본 `gates.name_exposure`로 이관됐다(소유 — gate 실행은 소관). materialize는
로컬 중복 구현을 폐지하고 정본을 **위임 소비**한다 — 검출/치환 쌍둥이 이중 구현 소멸. 두 축은 한
매처를 쓰되 분리자 반경이 달라 **검출 ⊇ 치환**이다(동치 아님. 역방향 = 치환은 잡는데 검출이 놓침은
C-1이라 금지). 기존 import 경로(`pipeline.materialize.name_matching`) 보존용 재수출.
"""

from __future__ import annotations

from gates.name_exposure import MASK_TOKEN, contains_surface, mask_exact, mask_text

__all__ = ["MASK_TOKEN", "contains_surface", "mask_exact", "mask_text"]
