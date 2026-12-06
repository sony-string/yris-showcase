"""contract 스키마 — 어드민 연동 계약 표면(소유).

이 패키지는 게시 상태 머신·승인 승계·계약 뷰 6종+쓰기 계약 2종·게시 승격의 **구현**이다.
계약의 형태·소유권은 아키텍처가, 컬럼·타입·시그니처는
publish 스펙이 계약으로 **고정**한다 — 이 코드는 그 계약을 집행하고 병렬 소비자(29·30)에
표면을 노출한다.

테스트 기판(선례 동형):
  - `store_memory.InMemoryContractStore` : SQL 가드(조건부 UPDATE WHERE·전체 원자 트랜잭션)를
    파이썬으로 충실 재현하는 결정적 테스트 기판. 기본 `uv run pytest`가 23케이스 검증(실 PG 0).
  - `store_pg.PostgresContractStore`      : 프로덕션 psycopg 어댑터. 전이 가드·형태 검증은 이 코드가
    아니라 `contract` 스키마 함수가 집행하고(마이그레이션 DDL이 정본), 읽기도 계약 뷰를 그대로 읽는다
    — 어드민 직접 호출과 판정이 갈릴 수 없다. 승계 판정만 파이썬 정본(`succession`)이 소유한다.
    라이브 적합성은 `-m pg`(`tests/contract/test_pg_contract_store.py`).

실 SQL DDL(뷰 6종·함수 2종·GRANT·review_command)의 정본 = `migrations/0022~0023_publish_*.sql`.
"""
