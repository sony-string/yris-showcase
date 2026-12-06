"""collect 운영 설정 — 빈-plot 비율 임계(위치·초기 보수값만, 값은 운영 튜닝 🔴).

: 빈-plot 비율 임계는 **잡 설정/설정 테이블**에 위치하고 초기 보수값만 코드가 정한다(최종값은
운영 튜닝 — `[미정 — 운영 데이터로 튜닝]`, PRD). SPEC은 위치·초기 정책만 고정하고
값을 못 박지 않는다(publish의 격리율 임계와 동일 처리).

⚠️ `JobConfigSnapshot`은 이 슬라이스가 재정의·수정할 수 없는 공통 기반이라 빈-plot 임계를
담지 않는다 — 그래서 collect가 자기 설정 표면(`CollectSettings`)으로 주입점을 노출한다. 프로덕션
배선(pipeline.assembly)이 잡 설정/설정 테이블에서 읽어 주입하고, 코드는 초기 보수값만 제공한다.
"코드 기본값 금지"는 **모델 배정** 규칙이라 이 운영 임계의 초기 보수값에는 적용되지 않는다
(스펙이 "초기 보수값"을 명시 허용).
"""

from __future__ import annotations

from dataclasses import dataclass

from pipeline.collect.thin_skip import THIN_PLOT_SKIP_CHARS

# 초기 보수값("예: 20%"). 운영 튜닝 전까지의 보수적 기본 — 값 자체는 🔴 미확정.
INITIAL_EMPTY_PLOT_RATIO = 0.2


@dataclass(frozen=True)
class CollectSettings:
    """collect 노드 운영 설정 — 배선 시 잡 설정/설정 테이블에서 주입(값은 운영 튜닝 🔴).

    `empty_plot_ratio_threshold`: 빈-plot 비율이 이 값을 **초과**하면 수집 종료 조건 미달(런 실패 —
    프로파일 오학습 의심 경보, 케이스 19).
    """

    empty_plot_ratio_threshold: float = INITIAL_EMPTY_PLOT_RATIO
    # 곡 원천 선언(등록 설정 유래). 수집이 어느 채널을 탈지 가른다 — 작품 음악 표는 프로파일 설정이
    # 짝이고, 회차 인포박스는 선행 설정이 없다. 미주입은 `none`(수집 스킵)이다.
    music_source: str = ""
    # 위키 줄거리 부실 기준(영어 글자 수, 이 값 미만이 부실). 요청 구간에서 처음 부실한 회차부터 끝까지를
    # 이번 잡에서 뺀다(`thin_skip`). 0 이하는 규칙을 끈다 — 줄거리가 짧은 합성 픽스처로 다른 축을 보는
    # 테스트만 끈다. 기본값이 켜짐인 이유: 꺼진 채 배선되면 예고문이 줄거리로 추출돼 정상 산출로 남는다.
    thin_plot_skip_chars: int = THIN_PLOT_SKIP_CHARS
    # 작품 단위 자막 사용(등록 설정 유래). 켜진 작품만 회차마다 위키 줄거리 분량으로 줄거리 원천을
    # 판정해 고정한다(`plot_basis`). 미주입은 꺼짐 — 판정 없이 전 회차가 위키 원천이다.
    use_subtitle: bool = False
    # 사람이 자막 원천으로 지정한 회차(등록 설정 유래, 통산 회차) — 위키 분량과 무관하게 자막 원천으로
    # 판정한다. 목록과 「N화 이후」 시작점(이 회차 이상 전부) 두 갈래다. 자막 사용 작품에서만, 판정이 없고
    # 이미 추출되지 않은 회차에만 건다. 미주입은 지정 없음(분량 규칙만).
    force_subtitle_ordinals: frozenset[int] = frozenset()
    force_subtitle_from: int | None = None
    # 자막 줄거리 단계가 조립됐는가. 아직 없다 — 그 단계를 세우는 조립이 켠다. 꺼진 동안 실효 범위에
    # 자막 원천 회차가 있으면 수집이 잡을 세운다: 추출은 그 회차를 격리하지만 격리율이 임계 아래면 잡이
    # 계속 가서, 그 회차 내용이 빠진 경계 뷰가 정상 판으로 만들어진다(반쪽 산출). 판정은 이미 남은
    # 뒤라 무엇이 자막 원천인지는 verdict 상세로 보인다.
    subtitle_synopsis_stage: bool = False
    # 등록된 AniList 항목의 시즌 번호(등록 설정 유래, 등록 순서). 위키 축이 등록보다 뒤 시즌을
    # 담는지(한 위키에 앞 부가 함께 사는 작품) 질의 없이 가르는 재료다. 미주입은 빈 튜플(판정 안 함).
    registered_seasons: tuple[int, ...] = ()
