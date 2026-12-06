"""파이프라인 스테이징 스토어의 PG 공통 기반 — 커넥션 공유·행 매핑·JSON 어댑터.

관례는 잡 스토어 선례(`orchestration.store_pg`)를 그대로 상속한다: raw SQL(마이그레이션 DDL이
정본)·psycopg3 **지연 import**(optional extra `pg`)·닫힌 커넥션 재연결. 다른 점 둘:

  ① **커넥션은 스레드당 1개고 그 하나를 슬롯 7개가 공유**한다. 슬롯마다 커넥션을 열면 잡 하나가
     8세션(잡 스토어 + 7)을 잡는데, 온디맨드 배치라 세션 수가 곧 동시 잡 상한이 된다. 슬롯 간
     트랜잭션 결합은 없다 — 쓰기 단위는 각 메서드다. 스레드 축으로 가르는 이유는 psycopg3 커넥션이
     동시 사용을 직렬화하기 때문이다: 러너가 유닛을 병렬 디스패치하면 공유 커넥션 하나가 전 워커의
     병목이 되고, 명시 트랜잭션(`transaction`)은 남의 스레드 문장까지 같은 블록에 말려든다.
     세션 수 상한은 그래서 **이 홀더를 만지는 스레드 수**(러너 유닛 워커 + 메인 = 워커 수 + 1)다.
  ② **autocommit=True + 명시 트랜잭션**. 읽기가 압도적으로 잦은 저장소라 암묵 트랜잭션이 열린 채
     남으면 idle-in-transaction이 런 전체 길이가 된다(잡 스토어는 쓰기 위주라 반대 선택이 맞다).
     여러 문장이 한 단위인 곳(delta 버전 append + 포인터 전환, 사실 버전 전환)만
     `with db.transaction:`으로 묶는다 — 원자성이 필요한 지점이 코드에 보이게.

⚠️ 이 모듈은 **인메모리 어댑터를 대체**하는 자리다. 어느 메서드도 결손을 빈 값으로 위장하지
않는다(조용한 성공 금지): 없는 행은 `None`·빈 목록이고, 제약 위반은 psycopg 예외 그대로 올라간다.
"""

from __future__ import annotations

import threading
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from collections.abc import Sequence


@dataclass
class PgDatabase:
    """스테이징 DB 커넥션 홀더 — 스레드당 커넥션 1개를 파이프라인 저장소 7슬롯이 공유한다.

    DSN은 잡 스토어와 **같은 논리 DB**(`YRIS_GUIDE_GEN_DSN`)다. 잡 상태와
    파이프라인 산출이 한 DB에 있는 것이 재개·감사의 전제다(단계 행과 산출이 갈리면 재개가 무엇을
    건너뛸지 판단할 근거가 둘로 쪼개진다).

    커넥션은 **스레드-로컬**이다(모듈 docstring ①). 열린 커넥션은 별도 목록에도 담아 `close`가
    스레드를 가리지 않고 전부 닫게 한다 — 워커가 연 세션이 남으면 유계 논리가 무너진다.
    """

    dsn: str
    _local: Any = field(default_factory=threading.local, repr=False)
    _open: list[Any] = field(default_factory=list, repr=False)
    _lock: Any = field(default_factory=threading.Lock, repr=False)

    def connection(self) -> Any:
        # ⚠️ psycopg3의 `with conn:` 은 블록 종료 시 커넥션을 **닫는다**(psycopg2와 다름). 커넥션을
        # 캐시·재사용하므로 커서·트랜잭션만 with로 쓴다. 닫힘/None이면 재연결한다.
        conn = getattr(self._local, "conn", None)
        if conn is None or getattr(conn, "closed", False):
            import psycopg  # 지연 import — optional extra `pg`.

            conn = psycopg.connect(self.dsn, autocommit=True)
            self._local.conn = conn
            with self._lock:
                self._open.append(conn)
        return conn

    def transaction(self) -> Any:
        """명시 트랜잭션 블록(여러 문장이 한 쓰기 단위일 때만)."""
        return self.connection().transaction()

    def execute(self, sql: str, args: Sequence[Any] = ()) -> int:
        with self.connection().cursor() as cur:
            cur.execute(sql, _params(args))
            return cur.rowcount

    def fetchone(self, sql: str, args: Sequence[Any] = ()) -> dict[str, Any] | None:
        rows = self.fetchall(sql, args)
        return rows[0] if rows else None

    def fetchall(self, sql: str, args: Sequence[Any] = ()) -> list[dict[str, Any]]:
        with self.connection().cursor() as cur:
            cur.execute(sql, _params(args))
            cols = [d.name for d in cur.description] if cur.description else []
            return [dict(zip(cols, row, strict=True)) for row in cur.fetchall()]

    def executemany(self, sql: str, rows: Sequence[Sequence[Any]]) -> None:
        if not rows:
            return
        with self.connection().cursor() as cur:
            cur.executemany(sql, [_params(r) for r in rows])

    def close(self) -> None:
        """열린 세션 전량 종료(스레드 무관). 닫힌 커넥션은 다음 사용 시 그 스레드가 재연결한다."""
        with self._lock:
            open_conns, self._open = self._open, []
        for conn in open_conns:
            conn.close()


def strip_nul(value: Any) -> Any:
    """문자열 리프의 NUL(U+0000)을 뗀다 — PostgreSQL은 text·jsonb 어디에도 NUL을 못 싣는다.

    LLM 산출에 NUL이 섞이면 psycopg가 `UntranslatableCharacter`로 거부해 그 단위가 통째로 실패한다
    (실측: 진격거 84화 추론 보드 추출 1건). 값의 뜻은 바뀌지 않는다 — NUL은 어떤 텍스트에도 내용이
    아니다. 컨테이너는 재귀로 걷고 그 밖의 타입은 그대로다.
    """
    if isinstance(value, str):
        return value.replace("\x00", "") if "\x00" in value else value
    if isinstance(value, dict):
        return {k: strip_nul(v) for k, v in value.items()}
    if isinstance(value, list):
        return [strip_nul(v) for v in value]
    if isinstance(value, tuple):
        return tuple(strip_nul(v) for v in value)
    return value


def _params(args: Sequence[Any]) -> tuple[Any, ...]:
    """쿼리 인자 — 문자열 리프의 NUL을 뗀다(`strip_nul`).

    LLM 산출이 TEXT 열로 가는 길은 JSONB(`json_value`)만이 아니다. 시즌 요약 본문 한 줄에 섞인 NUL이
    요약 교체 트랜잭션 전체를 롤백시킨 뒤로, 어느 쓰기 경로든 같은 자리에서 막는다. `Jsonb` 같은
    어댑터 객체는 문자열이 아니라 그대로 지나간다.
    """
    return tuple(strip_nul(arg) for arg in args)


def json_value(value: Any) -> Any:
    """psycopg Jsonb 래핑(지연 import) — None은 SQL NULL 그대로. NUL은 벗겨 싣는다(`strip_nul`)."""
    if value is None:
        return None
    from psycopg.types.json import Jsonb

    return Jsonb(strip_nul(value))


def as_float(value: Any) -> float | None:
    """NUMERIC → float(psycopg는 Decimal을 준다). None은 그대로."""
    return None if value is None else float(value)
