"""RunTask 파라미터 파싱·형식 검증 — 계약의 실행부(경계).

wire 형식은 argv/env라 전부 문자열이며, 여기서 **파싱 후 의미 타입·필수 여부·형식**을 검증한다.
계약(무엇을·어떤 형식으로)은 정본 — 재서술하지 않고 그 규칙을 집행한다.

실패 기록의 형태를 가르는 축:
  - anime_id 자체가 무효·누락(비정수 등) → `ParameterInvalid(anime_id_valid=False)` → 행 없이
    경보+비0 종료(v_job_status.anime_id NOT NULL 정합).
  - anime_id는 유효인데 그 외 검증 실패(job_type 누락/무효·episode_range 형식 등) →
    `ParameterInvalid(anime_id_valid=True)` → `pipeline_job` failed 행+사유(v_job_status 가시).

의미(DB 근거) 검증 — 미온보딩 거부·증분 시작점 산출·config 로드 — 는 여기가 아니라 lifecycle.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import TYPE_CHECKING
from uuid import UUID

from orchestration.errors import ParameterInvalid
from orchestration.job import EpisodeRange, JobType

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

# 작품 축 env 이름 — 파이프라인 조립도 같은 이름을 읽는다(두 채널이 갈리면 라이프사이클이 거부).
ANIME_ID_ENV = "YRIS_ANIME_ID"

_ENV_KEYS = {
    "job_type": "YRIS_JOB_TYPE",
    "anime_id": ANIME_ID_ENV,
    "episode_range": "YRIS_EPISODE_RANGE",
    "source_toggles": "YRIS_SOURCE_TOGGLES",
    "command_scope": "YRIS_COMMAND_SCOPE",
    "requested_by": "YRIS_REQUESTED_BY",
}



@dataclass(frozen=True)
class ParsedRequest:
    """파싱·형식 검증을 통과한 요청. `episode_range=None`은 '미지정'(전체/자동 산출은 lifecycle)."""

    job_type: JobType
    anime_id: int
    episode_range: EpisodeRange | None
    source_toggles: dict[str, bool] = field(default_factory=dict)
    command_scope: tuple[UUID, ...] | None = None
    requested_by: str | None = None  # 발주자(어드민 이름). 미지정·공백 = None


def parse_request(argv: Sequence[str], env: Mapping[str, str]) -> ParsedRequest:
    """argv(`--key value`) + env 폴백을 파싱·형식 검증한다. argv 우선.

    실패 시 ParameterInvalid에 파싱된 컨텍스트(anime_id·job_type)를 붙여 lifecycle이 failed
    행을 기록할 수 있게 한다(anime_id 유효 시 failed 행+사유).
    """
    raw = _collect(argv, env)

    anime_id = _parse_anime_id(raw.get("anime_id"))  # 먼저 — 이후 실패는 anime_id_valid=True
    # 발주자는 검증 실패 기록에도 실린다 — 거부된 제출을 익명으로 남기면 감사에 「아무도 안 낸
    # 실패」가 쌓인다. 파싱 순서상 여기서 한 번만 접어 두고 이후 실패 경로가 그 값을 들고 간다.
    requested_by = _parse_requested_by(raw.get("requested_by"))
    try:
        job_type = _parse_job_type(raw.get("job_type"))
    except ParameterInvalid as exc:
        exc.anime_id = anime_id
        exc.requested_by = requested_by
        raise
    try:
        episode_range = _parse_episode_range(raw.get("episode_range"))
        source_toggles = _parse_source_toggles(raw.get("source_toggles"))
        command_scope = _parse_command_scope(raw.get("command_scope"))
    except ParameterInvalid as exc:
        exc.anime_id = anime_id
        exc.job_type = job_type
        exc.requested_by = requested_by
        raise

    return ParsedRequest(
        job_type=job_type,
        anime_id=anime_id,
        episode_range=episode_range,
        source_toggles=source_toggles,
        command_scope=command_scope,
        requested_by=requested_by,
    )


def param_env_overlay(argv: Sequence[str], env: Mapping[str, str]) -> dict[str, str]:
    """argv 우선 병합값을 env 이름으로 되비춘 **파라미터만의** 사전 — 프로세스 환경 승격 재료.

    프로덕션 조립은 작품 축 같은 필수 재료를 환경변수에서 읽는데, 그 읽기가 지연 레지스트리
    경로에서는 `os.environ` **직독**이다(`pipeline.assembly`의 provider 호출) — 병합 뷰를 함수
    인자로 전달하는 방식은 그 경로에 닿지 않는다. cli가 이 사전으로 `os.environ`을 갱신해
    파라미터가 어느 채널(argv·env)로 와도 조립과 파서가 같은 것을 보게 한다.

    argv 형식 오류는 여기서 판정하지 않는다 — 빈 사전을 돌려주고, 거부와 기록은
    파서·라이프사이클의 기존 경로가 소유한다(같은 오류에 두 판정 지점을 만들지 않는다).
    """
    try:
        raw = _collect(argv, env)
    except ParameterInvalid:
        return {}
    return {_ENV_KEYS[key]: value for key, value in raw.items()}


def merged_env_view(argv: Sequence[str], env: Mapping[str, str]) -> dict[str, str]:
    """`param_env_overlay`를 env 위에 겹친 병합 사본 — 읽기 전용 소비처용."""
    return {**env, **param_env_overlay(argv, env)}


def _collect(argv: Sequence[str], env: Mapping[str, str]) -> dict[str, str]:
    """`--job-type v --anime-id v ...` argv + env 폴백 병합(argv 우선)."""
    out: dict[str, str] = {}
    for key, env_key in _ENV_KEYS.items():
        if env_key in env and env[env_key] != "":
            out[key] = env[env_key]
    i = 0
    while i < len(argv):
        token = argv[i]
        if not token.startswith("--"):
            raise ParameterInvalid(f"인식 불가 인자: {token!r}", anime_id_valid=False)
        key = token[2:].replace("-", "_")
        if key not in _ENV_KEYS:
            raise ParameterInvalid(f"알 수 없는 파라미터: {token!r}", anime_id_valid=False)
        if i + 1 >= len(argv):
            raise ParameterInvalid(f"파라미터 값 누락: {token!r}", anime_id_valid=False)
        out[key] = argv[i + 1]
        i += 2
    return out


def _parse_anime_id(value: str | None) -> int:
    if value is None or value.strip() == "":
        raise ParameterInvalid("anime_id 누락", anime_id_valid=False)
    try:
        parsed = int(value)
    except ValueError as exc:
        raise ParameterInvalid(f"anime_id 비정수: {value!r}", anime_id_valid=False) from exc
    if parsed <= 0:
        raise ParameterInvalid(f"anime_id 비양수: {parsed}", anime_id_valid=False)
    return parsed


def _parse_job_type(value: str | None) -> JobType:
    if value is None or value.strip() == "":
        raise ParameterInvalid("job_type 누락(필수)", anime_id_valid=True)
    try:
        return JobType(value)
    except ValueError as exc:
        raise ParameterInvalid(f"job_type 무효: {value!r}", anime_id_valid=True) from exc


def _parse_episode_range(value: str | None) -> EpisodeRange | None:
    if value is None or value.strip() == "":
        return None  # 미지정 — 전체(온보딩)/자동 산출(증분)은 lifecycle 몫.
    text = value.strip()
    if "-" not in text:
        raise ParameterInvalid(f"episode_range 형식 오류(INT-INT): {value!r}", anime_id_valid=True)
    lo_s, _, hi_s = text.partition("-")
    try:
        lo, hi = int(lo_s), int(hi_s)
    except ValueError as exc:
        raise ParameterInvalid(
            f"episode_range 비정수: {value!r}", anime_id_valid=True
        ) from exc
    if lo <= 0 or hi <= 0:
        raise ParameterInvalid(f"episode_range 비양수: {value!r}", anime_id_valid=True)
    if lo > hi:
        raise ParameterInvalid(f"episode_range 역순: {value!r}", anime_id_valid=True)
    return EpisodeRange(start=lo, end=hi)


def _parse_source_toggles(value: str | None) -> dict[str, bool]:
    """잡 단위 소스 토글 덮어쓰기는 **폐지됐다** — 지정 자체를 명시 거부한다(등록 설정이 정본).

    조립(생성자 토글·이미지 스토어 선택)은 등록 설정을 직접 읽는데 잡 파라미터는 노드 런타임에만
    닿아서, 덮어쓰기를 허용하면 같은 토글이 조립과 노드에서 다른 값을 보게 된다 — 등록은 이미지
    off라 로컬 대체 스토어를 골랐는데 잡이 on을 덮으면 실체 없는 이미지 키가 자산 행에 남는 식이다
    (조립 가드 우회). 받아서 무시하는 쪽은 더 나쁘다 — 「껐다고 믿는 채로 켜져 있는」 상태가
    어디에도 드러나지 않는다. 빈 값은 미지정과 같다(태스크 정의가 env를 빈 값으로 상시 싣는 형태
    호환). 토글 변경은 등록 설정 수정으로 한다.
    """
    if value is None or value.strip() == "":
        return {}
    raise ParameterInvalid(
        f"source_toggles 잡 단위 덮어쓰기는 폐지됐다(등록 설정이 정본 — 등록 수정으로 변경): "
        f"{value!r}",
        anime_id_valid=True,
    )


def _parse_requested_by(value: str | None) -> str | None:
    """발주자 이름 — 공백만 남는 값은 미지정으로 접는다(빈 이름은 기록 없음과 구분되지 않는다).

    형식 검증은 여기까지다: 이름은 자유 서식이고, 어드민 계정 체계가 서기 전까지 이 값을 대조할
    명부가 없다. 필수로 세우지 않는 이유는 지금 발주 경로가 명령줄이라 신원 통로가 아직 없어서다 —
    이관 후 어드민 서버가 실 이름을 실으면 그때 필수가 될 자리다.
    """
    if value is None:
        return None
    text = value.strip()
    return text or None


def _parse_command_scope(value: str | None) -> tuple[UUID, ...] | None:
    if value is None or value.strip() == "":
        return None  # 미지정 = 작품 미소화 전부 — lifecycle에서 해석.
    ids: list[UUID] = []
    for item in value.split(","):
        token = item.strip()
        if token == "":
            continue
        try:
            ids.append(UUID(token))
        except ValueError as exc:
            raise ParameterInvalid(
                f"command_scope UUID 오류: {item!r}", anime_id_valid=True
            ) from exc
    return tuple(ids)
