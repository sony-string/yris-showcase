package com.yris.admin.crossdb.guidegen.repository;

/**
 * 계약 뷰를 읽는 네이티브 조회의 <strong>공용 조각</strong>.
 *
 * <p>여기 사는 것은 두 종류다 — 어드민 여러 화면이 같은 답을 말해야 하는 <strong>산식</strong>(표시명), 그리고 잡 발주가 목록과 검증에서
 * <strong>같은 사실</strong>을 읽게 만드는 <strong>조회 본문</strong>이다. 산식을 복제하면 목록·검색·정렬이 같은 작품을 다른 이름으로 부르고,
 * 조회 본문을 복제하면 화면이 실행 가능하다고 그린 작품이 서버 검증에서 거절된다.
 *
 * <p>조각이 조립 함수가 아니라 문자열 상수인 것은 {@code @Query}의 값이 컴파일 시점 상수여야 하기 때문이다. 대가로 별칭이 규약이 된다: 모수 relation은
 * {@code r}, {@code contract.v_anime_meta}는 {@code m}, {@code contract.v_anime_job_progress}는
 * {@code p}, 작품별 검수 대기 수 집계는 {@code q}다.
 */
public final class ContractViewSql {

  /**
   * 작품 표시명 조립식 — 한국어 → 로마자 → 영문 → 원제 → 식별자 문자열 순으로 처음 확보된 값을 고른다.
   *
   * <p>한국어 축에만 {@code NULLIF(TRIM(...))}이 걸린 것은 정본 문서의 식 그대로다 — 빈 문자열로 저장된 한국어 제목을 «미확보»로 취급해 다음
   * 축으로 넘긴다. 마지막 폴백이 식별자 문자열이라 <strong>빈 이름이 나오는 행이 없다</strong>.
   *
   * <p>대시보드·검색 등 후속 조회가 이 상수를 그대로 재사용한다. 별칭 규약({@code m} = 메타 뷰, {@code r} = 모수 relation)을 지키는 것이
   * 재사용 조건이다.
   */
  public static final String DISPLAY_TITLE_EXPRESSION =
      "COALESCE(NULLIF(TRIM(m.title_ko), ''), m.title_romaji, m.title_english,"
          + " m.title_native, r.anime_id::text)";

  /** 필수 재료 결손 — 위키 진입점이 비었다. 계약이 공백 문자열을 막지만 판정은 그것까지 «비었다»로 본다. */
  public static final String WIKI_ENTRYPOINT_MISSING =
      "(r.wiki_entrypoint IS NULL OR btrim(r.wiki_entrypoint) = '')";

  /** 필수 재료 결손 — 만들 블록을 하나도 고르지 않았다. */
  public static final String BLOCK_SELECTION_EMPTY =
      "(COALESCE(cardinality(r.block_selection), 0) = 0)";

  /** 정적 부적격 — 철회됐거나 필수 재료가 결손이다. 활성 잡 보유는 여기 들어가지 않는다(무리를 가르지 않는다). */
  public static final String NOT_EXECUTABLE =
      "(r.is_withdrawn OR " + WIKI_ENTRYPOINT_MISSING + " OR " + BLOCK_SELECTION_EMPTY + ")";

  /**
   * 등록 작품 한 행 — 목록 표시 재료와 발주 검증 재료가 <strong>같은 조회</strong>에서 나온다.
   *
   * <p>모수는 등록 이력이 있는 작품 전량이다({@code v_onboarding_registration}) — 철회는 행 삭제가 아니라 표시라 철회분도 실린다. 잡 진행은
   * {@code LEFT JOIN}이라 <strong>행이 없으면 실행 이력이 없다</strong>는 뜻이고, 메타는 대표 행({@code episode_ordinal IS
   * NULL})만 붙인다 — 회차 행까지 붙이면 작품 하나가 회차 수만큼 늘어난다.
   *
   * <p>별칭은 {@code snake_case}다. 인터페이스 프로젝션이 카멜 속성명을 밑줄 이름으로 되돌려 찾으므로, 카멜 별칭을 쓰면 PostgreSQL이 소문자로 접어
   * 매칭이 깨진다.
   */
  public static final String REGISTERED_ANIME_SELECT =
      "SELECT r.anime_id AS anime_id,\n"
          + "       "
          + DISPLAY_TITLE_EXPRESSION
          + " AS display_title,\n"
          + "       r.is_withdrawn AS withdrawn,\n"
          + "       "
          + WIKI_ENTRYPOINT_MISSING
          + " AS wiki_entrypoint_missing,\n"
          + "       "
          + BLOCK_SELECTION_EMPTY
          + " AS block_selection_empty,\n"
          + "       (COALESCE(p.active_job_count, 0) > 0) AS has_active_job,\n"
          + "       p.progressed_through AS progressed_through,\n"
          + "       p.requested_start_min AS requested_start,\n"
          + "       p.requested_end_max AS requested_end\n"
          + "  FROM contract.v_onboarding_registration r\n"
          + "  LEFT JOIN contract.v_anime_job_progress p ON p.anime_id = r.anime_id\n"
          + "  LEFT JOIN contract.v_anime_meta m\n"
          + "         ON m.anime_id = r.anime_id AND m.episode_ordinal IS NULL\n";

  /**
   * 정렬 — 실행 가능 작품 먼저, 그 안에서 표시명, 동률은 식별자.
   *
   * <p>서버가 정렬을 확정하는 것은 화면이 «무엇부터 고를 것인가»를 다시 정하지 않게 하려는 것이다. 식별자 동률 규칙이 있어야 같은 표시명 두 작품의 순서가 실행마다
   * 흔들리지 않는다.
   */
  public static final String REGISTERED_ANIME_ORDER =
      " ORDER BY CASE WHEN "
          + NOT_EXECUTABLE
          + " THEN 1 ELSE 0 END,\n"
          + "          "
          + DISPLAY_TITLE_EXPRESSION
          + ",\n"
          + "          r.anime_id";

  /** 검색 자동완성이 한 번에 제안하는 최대 건수. 화면이 더 받아도 그리지 않으므로 서버에서 자른다. */
  public static final int SEARCH_RESULT_LIMIT = 10;

  /**
   * 검수 대기 판정 — 사람 승인 판정을 <strong>아직 거치지 않은</strong> 두 상태.
   *
   * <p>승인·게시·숨김은 이미 끝난 일이라 대기 수치가 아니다. 반대로 {@code draft}만 세면 자동 검증까지 통과해 사람 승인을 기다리는 판이 빠져, 화면이 «손댈
   * 것이 없다»고 말하는 동안 대기가 쌓인다.
   */
  public static final String PENDING_REVIEW_STATUSES = "('draft', 'validated')";

  /**
   * 작품별 검수 대기 뷰 수 — <strong>요약 타일과 목록 행이 같은 이 조각을 쓴다</strong>.
   *
   * <p>타일 값이 전 페이지 행의 합과 같아야 한다는 것이 화면 내부 정합의 요구인데, 두 조회가 각자 집계를 쓰면 조건이 한 글자만 갈려도 그 합이 어긋난다. 조각 하나를
   * 양쪽에 심어 그 어긋남이 표현 불가능하게 만든다.
   *
   * <p><strong>검수 큐가 아니라 판 목록 표면에서 센다.</strong> 두 표면의 활성 판 행은 같다 — 검수 큐가 활성 판에 덧붙이는 조인은 전부 행 수를 바꾸지
   * 않는 부가 열이다. 그런데 검수 큐는 행마다 채점 지적을 찾는 하위 조회 둘을 달고 있고, 데이터베이스는 «한 행만 고른다»를 유일성 증명으로 받지 않아 세기만 하는
   * 조회에서도 그 둘을 떼어 내지 못한다. 그 조회가 대기 뷰 수의 한 배 반만큼 돌아 운영 규모에서 한 번 세는 데 십수 초가 걸렸다.
   *
   * <p>판 목록 표면은 지나간 판까지 싣는 전량이라 활성 판 조건이 이 조각의 일부다. 빠지면 되돌리기 전후의 판이나 덮인 옛 판의 대기 상태까지 세어진다.
   */
  public static final String PENDING_REVIEW_COUNT_BY_ANIME =
      "(SELECT vv.anime_id AS anime_id, count(*)::bigint AS pending_review_view_count\n"
          + "     FROM contract.v_view_versions vv\n"
          + "    WHERE vv.is_active AND vv.status IN "
          + PENDING_REVIEW_STATUSES
          + "\n"
          + "    GROUP BY vv.anime_id)";

  /**
   * 대시보드 요약 4수치 — <strong>쿼리 하나</strong>다.
   *
   * <p>넷을 따로 세면 타일끼리 다른 시점을 말할 수 있고, 그 어긋남은 «숫자가 잠깐 안 맞는다»로만 보여 원인을 되짚을 수 없다. 모수는 등록 표면 전량이며 철회분도
   * 그대로 든다 — 철회는 새 생성을 막는 표시일 뿐, 그 작품에서 돌던 잡이나 남은 검수 대기가 사라지는 것이 아니다.
   *
   * <p>실행·실패를 잡이 아니라 <strong>작품</strong> 단위로 센다. 실패를 잡 누적으로 세면 재시도로 이미 해소된 실패가 영원히 남아 타일이 «지금 손봐야 할
   * 것»을 말하지 못한다.
   *
   * <p>등록이 0건이면 집계 함수가 도는 행이 없어 개수는 0이고 합은 비는데, 합만 {@code COALESCE}로 접는다 — 화면이 «없음»과 «0»을 가릴 이유가 없는
   * 자리다.
   */
  public static final String DASHBOARD_SUMMARY =
      "SELECT count(*)::bigint AS anime_count,\n"
          + "       count(*) FILTER (WHERE COALESCE(p.active_job_count, 0) > 0)::bigint\n"
          + "           AS running_anime_count,\n"
          + "       count(*) FILTER (WHERE p.latest_status = 'failed')::bigint\n"
          + "           AS failed_anime_count,\n"
          + "       COALESCE(sum(q.pending_review_view_count), 0)::bigint\n"
          + "           AS pending_review_view_count\n"
          + "  FROM contract.v_onboarding_registration r\n"
          + "  LEFT JOIN contract.v_anime_job_progress p ON p.anime_id = r.anime_id\n"
          + "  LEFT JOIN "
          + PENDING_REVIEW_COUNT_BY_ANIME
          + " q ON q.anime_id = r.anime_id";

  /**
   * 목록 전체 건수 — 페이징 조회의 짝이 되는 count 쿼리다.
   *
   * <p>모수가 등록 표면이라 페이지 본문과 <strong>같은 relation</strong>을 센다. 본문이 붙이는 조인들은 전부 {@code LEFT JOIN}이라 행
   * 수를 늘리지 않으므로, 세는 쪽이 그것을 다시 붙일 이유가 없다.
   */
  public static final String REGISTERED_ANIME_COUNT =
      "SELECT count(*)::bigint FROM contract.v_onboarding_registration r";

  /**
   * 작품 워크스페이스 한 행 — 대시보드 목록이 그리는 값 전부.
   *
   * <p>잡 진행을 {@code LEFT JOIN}으로 붙이는 것이 핵심이다. 그 표면에는 <strong>잡을 한 번이라도 돌린 작품만</strong> 행이 있으므로, 행이
   * 없다는 사실이 곧 «실행 이력 없음»이다 — 그것을 0이나 빈 문자열로 접으면 «한 번도 안 돌린 작품»과 «돌렸는데 아무것도 못 만든 작품»이 같아 보인다. 그래서 최근
   * 잡 상태와 누적 요청 구간은 비는 채로 나르고, 이력 건수만 0으로 접는다(그쪽은 셈이라 «없음»이 곧 0이다).
   */
  public static final String ANIME_WORKSPACE_SELECT =
      "SELECT r.anime_id AS anime_id,\n"
          + "       "
          + DISPLAY_TITLE_EXPRESSION
          + " AS display_title,\n"
          + "       p.latest_status AS latest_job_status,\n"
          + "       COALESCE(p.job_count, 0) AS job_count,\n"
          + "       p.requested_start_min AS requested_start,\n"
          + "       p.requested_end_max AS requested_end,\n"
          + "       COALESCE(q.pending_review_view_count, 0)::bigint\n"
          + "           AS pending_review_view_count,\n"
          + "       r.is_withdrawn AS withdrawn\n"
          + "  FROM contract.v_onboarding_registration r\n"
          + "  LEFT JOIN contract.v_anime_job_progress p ON p.anime_id = r.anime_id\n"
          + "  LEFT JOIN contract.v_anime_meta m\n"
          + "         ON m.anime_id = r.anime_id AND m.episode_ordinal IS NULL\n"
          + "  LEFT JOIN "
          + PENDING_REVIEW_COUNT_BY_ANIME
          + " q ON q.anime_id = r.anime_id\n";

  /**
   * 정렬 — 최근 발주순, 실행 이력이 없는 작품은 그 뒤 이름순, 동률은 식별자.
   *
   * <p>이력 없는 무리를 뒤로 미는 것을 발주 시각의 {@code NULL} 위치에 맡기지 않고 앞선 키로 명시한다 — 정렬 방향이 바뀌면 {@code NULL}이 어느
   * 쪽에 서는지도 함께 뒤집혀, 무리 배치가 «내림차순이라서»라는 우연에 얹히게 된다.
   *
   * <p>동률 규칙이 마지막에 있는 이유는 페이징이다. 순서가 실행마다 흔들리면 페이지를 넘길 때 같은 행이 두 번 나오거나 통째로 빠진다.
   */
  public static final String ANIME_WORKSPACE_ORDER =
      " ORDER BY CASE WHEN p.latest_queued_at IS NULL THEN 1 ELSE 0 END,\n"
          + "          p.latest_queued_at DESC,\n"
          + "          "
          + DISPLAY_TITLE_EXPRESSION
          + ",\n"
          + "          r.anime_id\n";

  /**
   * 목록 한 페이지 작품의 시즌별 회차 수 — 등록·생성·게시·숨김(SPEC-FDH-338 §1).
   *
   * <p>회차 축에서 출발해 회차마다 {@code EXISTS}로 판정한다. 그래야 {@code is_active}·{@code status} 조건이 판 테이블의 키 색인으로
   * 내려간다. 목록 본문에 붙이지 않고 페이지 작품 ID로 따로 묻는 것은, 본문이 정렬 때문에 작품 전량을 계산하기 때문이다.
   *
   * <p>생성은 회차별 요약({@code episode-summary}) 활성 판이 있는 회차다 — 다른 블록만 있는 회차는 아직 생성된 것으로 보지 않는다. 게시·숨김은
   * 블록을 가리지 않는다. 회차별 요약 없이 다른 블록만 게시된 회차는 없다고 가정하므로 게시는 생성을 넘지 않는다(SPEC-FDH-338 §1).
   *
   * <p>숨김은 같은 뷰(회차·언어·블록)에 {@code hidden} 판이 있고 {@code published} 판이 없는 경우다 — 숨긴 뒤 새 판으로 다시 게시한 뷰는
   * 빠진다.
   */
  public static final String ANIME_EPISODE_SEASONS =
      "SELECT ea.anime_id AS anime_id,\n"
          + "       ea.season AS season,\n"
          + "       count(*)::int AS registered_count,\n"
          + "       count(*) FILTER (WHERE EXISTS (\n"
          + "           SELECT 1 FROM contract.v_view_versions g\n"
          + "            WHERE g.anime_id = ea.anime_id AND g.boundary_n = ea.episode_ordinal\n"
          + "              AND g.block_type = 'episode-summary' AND g.is_active))::int AS generated_count,\n"
          + "       count(*) FILTER (WHERE EXISTS (\n"
          + "           SELECT 1 FROM contract.v_view_versions pv\n"
          + "            WHERE pv.anime_id = ea.anime_id AND pv.boundary_n = ea.episode_ordinal\n"
          + "              AND pv.status = 'published'))::int AS published_count,\n"
          + "       count(*) FILTER (WHERE EXISTS (\n"
          + "           SELECT 1 FROM contract.v_view_versions h\n"
          + "            WHERE h.anime_id = ea.anime_id AND h.boundary_n = ea.episode_ordinal\n"
          + "              AND h.status = 'hidden'\n"
          + "              AND NOT EXISTS (\n"
          + "                  SELECT 1 FROM contract.v_view_versions rp\n"
          + "                   WHERE rp.anime_id = h.anime_id AND rp.boundary_n = h.boundary_n\n"
          + "                     AND rp.lang = h.lang AND rp.block_type = h.block_type\n"
          + "                     AND rp.status = 'published')))::int AS hidden_count\n"
          + "  FROM contract.v_episode_plot_basis ea\n"
          + " WHERE ea.anime_id IN (:animeIds)\n"
          + " GROUP BY ea.anime_id, ea.season\n"
          + " ORDER BY ea.anime_id, ea.season";

  /**
   * 목록 한 페이지 작품의 마지막 검수 — 사람이 일으킨 가장 최근 상태 전이(SPEC-FDH-338 §1).
   *
   * <p>{@code actor}가 {@code pipeline}이 아니면 어드민 이름이다(계약 정의). 같은 시각의 전이는 한 트랜잭션에서 난 것이라 선후를 {@code
   * transition_id}만 말한다. 전이 색인({@code anime_id, occurred_at DESC, transition_id DESC})을 최신부터 읽다가 첫
   * 사람 전이에서 멈춘다. 사람 전이가 없는 작품은 행이 없다.
   */
  public static final String ANIME_LAST_REVIEWS =
      "SELECT r.anime_id AS anime_id, t.actor AS actor_name, t.occurred_at AS occurred_at\n"
          + "  FROM contract.v_onboarding_registration r\n"
          + "  JOIN LATERAL (\n"
          + "       SELECT vt.actor, vt.occurred_at FROM contract.v_view_transition vt\n"
          + "        WHERE vt.anime_id = r.anime_id AND vt.actor <> 'pipeline'\n"
          + "        ORDER BY vt.occurred_at DESC, vt.transition_id DESC\n"
          + "        LIMIT 1) t ON true\n"
          + " WHERE r.anime_id IN (:animeIds)";

  /**
   * 작품 검색 — 제목 네 축의 부분일치와 식별자 정확 일치를 <strong>동시에</strong> 훑는다.
   *
   * <p>축 사이에 우선순위도 단계적 폴백도 두지 않는다. 한국어 제목이 「스파이 패밀리」인 작품을 {@code spy}로 못 찾으면 검색으로 전 작품에 도달한다는 성질이
   * 깨지고, 그 실패는 «검색해도 안 나온다»로만 보인다.
   *
   * <p>식별자 축을 문자열로 받아 캐스팅하는 것은 <strong>«숫자가 아니다»를 표현하기 위해서</strong>다. 검색어가 숫자가 아니면 빈 문자열이 오고,
   * {@code NULLIF}가 그것을 비운 뒤 캐스팅이 비어 있는 값을 그대로 통과시켜 이 조건만 꺼진다 — 숫자 축을 끄려고 «있을 리 없는 식별자» 같은 값을 지어낼
   * 필요가 없다.
   *
   * <p>와일드카드는 이스케이프해 리터럴로 취급한다. {@code 100%}로 찾는 사람은 그 문자열이 든 제목을 찾는 것이지 아무 제목이나 찾는 것이 아니다.
   */
  public static final String ANIME_SEARCH =
      "SELECT r.anime_id AS anime_id,\n"
          + "       "
          + DISPLAY_TITLE_EXPRESSION
          + " AS display_title\n"
          + "  FROM contract.v_onboarding_registration r\n"
          + "  LEFT JOIN contract.v_anime_meta m\n"
          + "         ON m.anime_id = r.anime_id AND m.episode_ordinal IS NULL\n"
          + " WHERE LOWER(COALESCE(m.title_ko, '')) LIKE :titlePattern ESCAPE '\\'\n"
          + "    OR LOWER(COALESCE(m.title_romaji, '')) LIKE :titlePattern ESCAPE '\\'\n"
          + "    OR LOWER(COALESCE(m.title_english, '')) LIKE :titlePattern ESCAPE '\\'\n"
          + "    OR LOWER(COALESCE(m.title_native, '')) LIKE :titlePattern ESCAPE '\\'\n"
          + "    OR r.anime_id = CAST(NULLIF(:identifierText, '') AS bigint)\n"
          + " ORDER BY "
          + DISPLAY_TITLE_EXPRESSION
          + ", r.anime_id\n"
          + " LIMIT "
          + SEARCH_RESULT_LIMIT;

  /**
   * 자막 매핑의 <strong>미해소</strong> 갈래 — 차단 신호로 세는 쪽이다.
   *
   * <p>이 표면은 붙은 매핑까지 함께 싣는 전량 표면이라, 갈래를 걸지 않고 세면 «처리할 일»이 아니라 자막 파일 수가 나온다. 처리해야 할 일이라는 의미는 이 값에만
   * 붙는다.
   */
  public static final String SUBTITLE_MAPPING_UNRESOLVED = "review_required";

  /**
   * 개요 히어로 한 줄 — 표시명·진행 축·최근 실행이 <strong>한 조회</strong>에서 나온다.
   *
   * <p>모수는 등록 표면이다. 작품 메타는 대표 행({@code episode_ordinal IS NULL})만 붙이고, 잡 진행과 최근 잡은 {@code LEFT
   * JOIN}이라 <strong>행이 없으면 실행 이력이 없다</strong>는 뜻이 그대로 응답에 실린다 — 이력 건수만 0으로 접고 나머지는 비는 채로 나른다(그쪽은
   * 셈이라 «없음»이 곧 0이다).
   *
   * <p>최근 잡을 잡 목록에서 다시 고르지 않고 진행 요약이 지목한 식별자로 잇는다. 「최근」의 산식이 두 벌이 되면 히어로와 실행 이력 첫 행이 서로 다른 잡을 말할 수
   * 있다.
   */
  public static final String ANIME_PROGRESS_SELECT =
      "SELECT "
          + DISPLAY_TITLE_EXPRESSION
          + " AS display_title,\n"
          + "       COALESCE(p.job_count, 0) AS job_count,\n"
          + "       p.progressed_through AS progressed_through,\n"
          + "       p.latest_job_type AS latest_job_type,\n"
          + "       p.latest_status AS latest_status,\n"
          + "       j.trace_id AS latest_trace_id\n"
          + "  FROM contract.v_onboarding_registration r\n"
          + "  LEFT JOIN contract.v_anime_meta m\n"
          + "         ON m.anime_id = r.anime_id AND m.episode_ordinal IS NULL\n"
          + "  LEFT JOIN contract.v_anime_job_progress p ON p.anime_id = r.anime_id\n"
          + "  LEFT JOIN contract.v_job_status j ON j.job_id = p.latest_job_id\n"
          + " WHERE r.anime_id = :animeId";

  /**
   * 잡 취소의 판정 재료이자 응답 재료.
   *
   * <p>판정과 접수 스탬프를 <strong>한 조회</strong>가 낸다. 취소는 «읽고 → 계약 함수를 부르고 → 다시 읽어» 응답을 만드는데, 두 읽기가 서로 다른
   * 조회면 그 사이에 판정 기준과 응답 값이 갈릴 수 있다.
   */
  public static final String JOB_CANCEL_STATE_SELECT =
      "SELECT j.status AS status,\n"
          + "       j.cancel_requested_at AS cancel_requested_at,\n"
          + "       j.cancel_requested_by AS cancel_requested_by\n"
          + "  FROM contract.v_job_status j\n"
          + " WHERE j.job_id = :jobId";

  /**
   * 미소화 명령 한 줄 — 대상 라벨의 재료까지 함께 낸다.
   *
   * <p>대상 키는 <strong>원문 그대로</strong> 싣는다. 담기는 키 구성이 유형마다 다르고 계약이 유형을 늘릴 수 있어, SQL이 키를 하나씩 꺼내면 유형이 늘
   * 때마다 이 문자열이 함께 자란다.
   *
   * <p>이름 조인 둘은 «식별자만으로는 화면에서 풀 수 없는» 대상을 위한 것이다. 표기 교정의 대상은 엔티티 식별자이고 삽입곡 링크 명령의 대상은 링크 식별자라, 서버가
   * 이름을 붙여 주지 않으면 사람은 무엇에 대한 명령인지 읽을 수 없다. 둘 다 {@code LEFT JOIN}이라 대상이 사라진 뒤에도 행은 살아남는다 — 라벨 때문에
   * 목록이 죽지 않는다는 것이 이 조회의 규율이다.
   *
   * <p>두 조인 모두 상대 표면에서 유일한 키를 짚으므로 행이 불어나지 않는다(등재는 작품과 엔티티 조합이, 링크는 링크 식별자가 유일하다).
   */
  public static final String PENDING_COMMAND_SELECT =
      "SELECT a.command_id AS command_id,\n"
          + "       a.command_type AS command_type,\n"
          + "       a.target_key::text AS target_key,\n"
          + "       a.correction::text AS correction,\n"
          + "       a.created_at AS created_at,\n"
          + "       a.actor_name AS actor_name,\n"
          + "       a.last_digest_failure AS last_digest_failure,\n"
          + "       a.last_digest_failed_at AS last_digest_failed_at,\n"
          + "       g.display_ko AS glossary_display_ko,\n"
          + "       g.surface_en AS glossary_surface_en,\n"
          + "       s.platform AS song_platform\n"
          + "  FROM contract.v_admin_activity a\n"
          + "  LEFT JOIN contract.v_glossary g\n"
          + "         ON g.anime_id = a.anime_id\n"
          + "        AND g.entity_id = a.target_key->>'entity_id'\n"
          + "  LEFT JOIN contract.v_song_link s\n"
          + "         ON s.anime_id = a.anime_id\n"
          + "        AND s.link_id::text = a.target_key->>'link_id'\n"
          + " WHERE a.anime_id = :animeId\n"
          + "   AND a.activity_state = 'open'\n";

  /**
   * 카드 대응이 그 원천 사실 명령의 사실을 싣는가 — 카드의 접기 키나 카드 출처(회차별 사실)의 접기 키가 명령의 접기 키와 같은 원 키다.
   *
   * <p>별칭 {@code a}는 활동 표면, {@code ct}는 카드 대응이다. 다시 맞붙은 교전 카드는 카드·출처 모두 접미가 붙은 키({@code 원키#2})를 싣지만
   * 원천 사실 명령은 저장 키(원 키)를 싣는다 — 그대로 견주면 그 카드를 실은 뷰의 승인 차단이 빠진다. 그래서 양쪽 다 첫 {@code #} 앞만 견준다. 접미 키
   * 명령이 같은 원 키의 다른 교전 카드까지 막는 것은 과잉 차단이라 안전한 쪽이다. 출처 원소는 펼쳐 견준다 — 포함 연산으로는 원소 값을 가공할 수 없고, 키 존재
   * 연산자는 JDBC 자리 표시와 겹친다.
   */
  public static final String CARD_CARRIES_SOURCE_KEY =
      "(split_part(ct.fold_key, '#', 1) = split_part(a.correction->>'fold_key', '#', 1)"
          + " OR EXISTS (SELECT 1 FROM jsonb_array_elements(CASE WHEN jsonb_typeof(ct.sources) = 'array'"
          + " THEN ct.sources ELSE '[]'::jsonb END) AS src"
          + " WHERE split_part(src->>'fold_key', '#', 1) = split_part(a.correction->>'fold_key', '#', 1)))";

  /**
   * 원천 사실 명령의 회차가 그 카드 대응의 경계 이하인가 — 승인 차단을 그 사실이 실리는 경계로 한정하는 조각.
   *
   * <p>별칭 {@code a}는 활동 표면, {@code ct}는 카드 대응이다. 회차가 없거나 숫자가 아닌 명령(대상 전체 삭제·회차 없는 옛 고치기·원시 값)은 0으로
   * 읽어 모든 경계를 막는다 — 닿는 회차를 모르면 막는 쪽이 안전하다. 숫자로 캐스팅하기 전에 형을 보므로 이상한 값이 조회를 깨뜨리지 않는다. 목록 배지·상세 대기
   * 수·대상 뷰 좁히기·승인 사전 판정이 이 조각 하나를 쓴다.
   */
  public static final String SOURCE_COMMAND_WITHIN_BOUNDARY =
      "COALESCE(CASE WHEN jsonb_typeof(a.correction->'episode_ordinal') = 'number'"
          + " THEN (a.correction->>'episode_ordinal')::numeric END, 0) <= ct.boundary_n";

  /**
   * 대상 뷰 좁히기 — 그 뷰에 걸린 명령만 남긴다. 걸리는 길은 둘이다.
   *
   * <p>하나는 대상 키의 네 값이 <strong>전부</strong> 맞는 명령이다. 대상 키에서 값을 문자열로 꺼내 비교한다. 뷰 4튜플을 대상으로 갖지 않는 유형은 그
   * 키가 없어 비교가 성립하지 않고 자연히 빠지는데, 그것이 «그 뷰의 명령»을 묻는 좁히기의 정답이다.
   *
   * <p>다른 하나는 근원 사실을 고치거나 지우는 값 교정이다. 그 명령은 대상 키가 원어·한 경계를 가리켜도 다음 잡에서 그 사실을 실은 경계·두 언어 뷰를 다시 만든다.
   * 그래서 그 접기 키가 이 뷰의 카드 대응에 들어 있으면 — 카드의 접기 키이거나 카드 출처(회차별 사실)의 접기 키이면 — 이 뷰의 명령으로 본다. 원천 사실 고치기는
   * 고른 회차 사실의 저장 키를 싣는데, 그 키가 카드의 대표 키와 다를 수 있다. 지적한 뷰도 그 사실의 카드를 싣고 있으므로 여기에 든다. 단 명령의 회차가 이 뷰
   * 경계보다 뒤면 들지 않는다({@link #SOURCE_COMMAND_WITHIN_BOUNDARY}) — 그 회차의 사실은 이 경계의 뷰에 실리지 않으므로, 같은 키라는
   * 이유로 앞 경계 뷰의 승인을 막으면 고칠 일이 없는 뷰가 묶인다.
   */
  public static final String PENDING_COMMAND_VIEW_KEY_FILTER =
      "   AND a.target_key->>'anime_id' = :viewAnimeId\n"
          + "   AND a.target_key->>'block_type' = :viewBlockType\n"
          + "   AND ((a.target_key->>'boundary_n' = :viewBoundary\n"
          + "         AND a.target_key->>'lang' = :viewLang)\n"
          + "        OR (a.command_type = 'delta_correct'\n"
          + "            AND a.correction->>'fold_key' IS NOT NULL\n"
          + "            AND EXISTS (SELECT 1 FROM contract.v_review_card_target ct\n"
          + "                         WHERE ct.anime_id = a.anime_id\n"
          + "                           AND ct.boundary_n::text = :viewBoundary\n"
          + "                           AND ct.lang = :viewLang\n"
          + "                           AND ct.block_type = :viewBlockType\n"
          + "                           AND "
          + SOURCE_COMMAND_WITHIN_BOUNDARY
          + "\n"
          + "                           AND "
          + CARD_CARRIES_SOURCE_KEY
          + ")))\n";

  /** 정렬 — 최근 적재순, 동시각은 식별자로 끊는다(순서가 폴링마다 흔들리지 않게 한다). */
  public static final String PENDING_COMMAND_ORDER = " ORDER BY a.created_at DESC, a.command_id\n";

  /**
   * 소스 매핑의 <strong>미해소</strong> 갈래 — 회차 제목이 비는 원인으로 세는 쪽이다.
   *
   * <p>문자열이 자막 축({@link #SUBTITLE_MAPPING_UNRESOLVED})과 같은 것은 <strong>계약이 두 표면에 같은 어휘를 쓰기로
   * 했기</strong> 때문이고, 그럼에도 상수를 나누는 것은 두 표면이 서로 다른 계약 소유물이라 한쪽만 어휘를 바꿀 수 있기 때문이다 — 하나로 합치면 그 갈림이 조용한
   * 오판이 된다.
   */
  public static final String SOURCE_MAPPING_REVIEW_REQUIRED = "review_required";

  /**
   * 아직 소화되지 않은 <strong>소스 매핑 확정</strong> 명령 — 소스 매핑 목록의 대기 표시 재료다.
   *
   * <p>대상 키에서 소스와 소스측 키를 꺼내는 것은 그 두 값이 목록 행과 명령을 잇는 유일한 축이기 때문이다(개요 탭의 미소화 카드가 키를 원문으로 싣는 것과 다른 선택
   * — 저쪽은 라벨을 조립하고 이쪽은 <strong>행을 짝짓는다</strong>).
   *
   * <p>교정값의 통산 회차도 함께 낸다. 어드민이 «몇 화로 확정해 뒀는가»를 보지 못하면 대기 표시가 재확정을 막는 근거가 되지 못한다.
   */
  public static final String PENDING_SOURCE_MAPPING_SELECT =
      "SELECT a.target_key->>'source' AS source,\n"
          + "       a.target_key->>'source_key' AS source_key,\n"
          + "       (a.correction->>'ordinal')::int AS pending_ordinal\n"
          + "  FROM contract.v_admin_activity a\n"
          + " WHERE a.anime_id = :animeId\n"
          + "   AND a.command_type = 'source_mapping_correct'\n"
          + "   AND a.activity_state = 'open'\n";

  /**
   * 아직 소화되지 않은 <strong>곡 링크 판정</strong> 명령 — 자리(곡×플랫폼)당 1건 방어와 회수의 재료다.
   *
   * <p>자리를 SQL이 해소한다. 대상 키가 두 갈래인데({@code {link_id}} · {@code {anime_id, song_key, platform}}) 앞
   * 형태는 링크 행을 지나야 자리가 나온다 — {@code LEFT JOIN} + {@code COALESCE}로 두 갈래를 한 좌표로 접어, 부르는 쪽이 갈래를 다시 풀지
   * 않게 한다. 링크 행이 사라진 명령은 자리 값이 비는 채로 실린다 — 그 한 건 때문에 조회가 죽지 않는다.
   *
   * <p>수기 신규의 교정값 URL도 함께 낸다. 「무엇을 적재해 뒀는가」가 없으면 소화 대기 표시가 재적재를 막는 근거가 되지 못한다.
   */
  public static final String PENDING_SONG_JUDGMENT_SELECT =
      "SELECT a.command_id AS command_id,\n"
          + "       a.command_type AS command_type,\n"
          + "       COALESCE(s.song_key, a.target_key->>'song_key') AS song_key,\n"
          + "       COALESCE(s.platform, a.target_key->>'platform') AS platform,\n"
          + "       a.correction->>'url' AS manual_url,\n"
          + "       a.created_at AS created_at\n"
          + "  FROM contract.v_admin_activity a\n"
          + "  LEFT JOIN contract.v_song_link s\n"
          + "         ON s.link_id::text = a.target_key->>'link_id'\n"
          + " WHERE a.anime_id = :animeId\n"
          + "   AND a.activity_state = 'open'\n"
          + "   AND a.command_type IN ('"
          + ContractFunctionSql.SONG_LINK_CONFIRM
          + "', '"
          + ContractFunctionSql.SONG_LINK_REJECT
          + "')\n";

  /**
   * 작품의 시즌 구간 전량 — 통산 회차를 시즌 좌표로 환산하는 유일한 재료다(ARCH-FDH-146 §6 D-3).
   *
   * <p><strong>엔티티로 매핑하지 않는다.</strong> {@code season}이 {@code NULL}일 수 있어 {@code @Id} 가정이 성립하지 않기
   * 때문이다. 그 {@code NULL} 묶음이야말로 정합 검사 ①이 봐야 하는 행이라 버릴 수도 없다 — 빼면 시즌 합이 회차 합과 어긋나는데 그 차이를 볼 자리가
   * 사라진다.
   *
   * <p>{@code NULLS LAST}로 정렬해도 그 행은 <strong>목록에 남는다</strong>. 순서만 정하는 것이지 거르는 것이 아니다.
   *
   * <p>이 표면의 등급은 「참고」다 — 회차별 시즌 배정을 보장하지 않는다. 그래서 환산 결과를 그대로 믿지 않고 검사 5종을 통과한 작품만 적재한다.
   */
  public static final String ANIME_SEASON_AXIS_SELECT =
      "SELECT sa.season AS season,\n"
          + "       sa.episode_count AS episode_count,\n"
          + "       sa.first_in_season_no AS first_in_season_no,\n"
          + "       sa.last_in_season_no AS last_in_season_no,\n"
          + "       sa.first_ordinal AS first_ordinal,\n"
          + "       sa.last_ordinal AS last_ordinal,\n"
          + "       sa.season_fallback_count AS season_fallback_count\n"
          + "  FROM contract.v_anime_season_axis sa\n"
          + " WHERE sa.anime_id = :animeId\n"
          + " ORDER BY sa.season NULLS LAST";

  /**
   * 검수 상세 한 줄 — 판정 재료 전부를 <strong>한 조회</strong>로 낸다.
   *
   * <p>본문과 JSONB 사유 열을 공용 엔티티에 얹지 않고 여기서만 읽는다. 작품 게시 탭이 같은 표면을 경계 단위 전량으로 끌어 쓰므로, 엔티티에 본문을 얹으면 그
   * 조회가 행마다 수백 KB를 들어 올린다. 상세는 한 행이라 무거워도 된다.
   *
   * <p>JSONB·배열 열은 <strong>문자열</strong>로 캐스팅해 낸다. 네이티브 프로젝션이 그 타입을 자바 값으로 되돌리는 규칙이 드라이버·매핑 계층마다
   * 갈리고, 어느 쪽이든 형태를 자바 타입으로 굳히는 순간 계약이 키를 하나 더하면 조용히 사라진다 — 원문을 받아 소비하는 쪽이 필요한 키만 읽는다.
   *
   * <p>원어(EN) 형제의 상태와 미소화 명령 수를 같은 조회가 낸다. 두 값이 승인 가드의 재료라 상세와 시점이 어긋나면 화면은 «승인해도 된다»와 «막힌다»를 같은
   * 순간에 다르게 말한다. 원어 상태 자리는 번역 행에서만 채우고 원어 행에서는 비운다. 미소화 명령 대조는 개요 탭의 좁히기 조각({@link
   * #PENDING_COMMAND_VIEW_KEY_FILTER})을 그대로 심는다 — 자격 판정식과 상세가 같은 대조여야 하고, 복제하면 한쪽만 고쳐진다. 그래서 이 조회는
   * 뷰 4튜플을 두 번 받는다(조회 조건은 타입 값으로, 대상 키 대조는 문자열로).
   */
  public static final String REVIEW_DETAIL_SELECT =
      """
      SELECT q.status AS status,
             q.payload_preview::text AS payload,
             q.payload_len AS payload_len,
             q.mask_token_count AS mask_token_count,
             array_to_json(q.masked_surfaces)::text AS masked_surfaces,
             q.admin_edited AS admin_edited,
             q.signal_forward_bleed AS signal_forward_bleed,
             q.signal_harness AS signal_harness,
             q.signal_enriched_auto AS signal_enriched_auto,
             q.signal_name_auto AS signal_name_auto,
             q.signal_masking_fallback AS signal_masking_fallback,
             q.signal_isolation AS signal_isolation,
             q.released_by AS released_by,
             q.released_at AS released_at,
             q.quarantine_confirmed_by AS quarantine_confirmed_by,
             q.quarantine_confirmed_at AS quarantine_confirmed_at,
             q.quality_decision AS quality_decision,
             q.quality_stop_reason AS quality_stop_reason,
             q.quality_findings::text AS quality_findings,
             q.harness_reason_code AS harness_reason_code,
             q.harness_reason_detail::text AS harness_reason_detail,
             q.forward_bleed_reason_code AS forward_bleed_reason_code,
             q.forward_bleed_reason_detail::text AS forward_bleed_reason_detail,
             q.forward_bleed_evidence_facts::text AS forward_bleed_evidence_facts,
             q.isolation_reason_code AS isolation_reason_code,
             q.isolation_reason_detail::text AS isolation_reason_detail,
             q.source_quality_decision AS source_quality_decision,
             q.source_quality_stop_reason AS source_quality_stop_reason,
             q.source_quality_findings::text AS source_quality_findings,
             q.advisory_score_reason_code AS advisory_score_reason_code,
             q.advisory_score_reason_detail::text AS advisory_score_reason_detail,
             q.generated_trace_id AS generated_trace_id,
             q.rebuild_pending AS rebuild_pending,
             q.rebuild_pending_at AS rebuild_pending_at,
             (SELECT s.status
                FROM contract.v_review_queue s
               WHERE q.lang <> 'en'
                 AND s.anime_id = q.anime_id AND s.boundary_n = q.boundary_n
                 AND s.block_type = q.block_type AND s.lang = 'en') AS source_status,
             (SELECT count(*)::bigint
                FROM contract.v_admin_activity a
               WHERE a.anime_id = :animeId
                 AND a.activity_state = 'open'
      """
          + PENDING_COMMAND_VIEW_KEY_FILTER
          + """
             ) AS pending_command_count
        FROM contract.v_review_queue q
       WHERE q.anime_id = :animeId AND q.boundary_n = :boundaryN
         AND q.lang = :lang AND q.block_type = :blockType
      """;

  /**
   * 한 경계의 뷰별 미소화 명령 수 — 목록의 행별 대조를 <strong>집계 한 번</strong>으로 끝낸다.
   *
   * <p>행마다 명령 목록을 따로 묻지 않는다. 한 경계에 최대 스무 행이지만 그 수만큼 왕복하면 목록 응답의 시점이 행마다 갈리고, 자격 판정이 «어느 행은 방금 값, 어느
   * 행은 조금 전 값»으로 섞인다. 명령 유형은 가리지 않는다 — 내림 계열까지 «아직 소화되지 않은 판정»이라 승인 자격을 막는다.
   *
   * <p>개요 탭의 좁히기와 같은 대조다({@link #PENDING_COMMAND_VIEW_KEY_FILTER}) — 대상 키가 그 경계를 가리키는 명령과, 접기 키가 그
   * 경계 뷰의 카드 대응(카드 접기 키 또는 카드 출처의 접기 키)에 들어 있고 회차가 그 경계 이하인 근원 값 교정을 함께 센다({@link
   * #SOURCE_COMMAND_WITHIN_BOUNDARY}). 한 명령이 두 길로 같은 뷰에 걸려도 한 번만 센다.
   */
  public static final String OPEN_COMMAND_COUNT_BY_VIEW =
      """
      SELECT t.lang AS lang,
             t.block_type AS block_type,
             count(DISTINCT t.command_id)::bigint AS open_count
        FROM (SELECT a.command_id AS command_id,
                     a.target_key->>'lang' AS lang,
                     a.target_key->>'block_type' AS block_type
                FROM contract.v_admin_activity a
               WHERE a.anime_id = :animeId
                 AND a.activity_state = 'open'
                 AND a.target_key->>'anime_id' = :viewAnimeId
                 AND a.target_key->>'boundary_n' = :viewBoundary
              UNION ALL
              SELECT a.command_id, ct.lang, ct.block_type
                FROM contract.v_admin_activity a
                JOIN contract.v_review_card_target ct
                  ON ct.anime_id = a.anime_id
                 AND ct.block_type = a.target_key->>'block_type'
      """
          + "                 AND "
          + CARD_CARRIES_SOURCE_KEY
          + "\n"
          + """
               WHERE a.anime_id = :animeId
                 AND a.activity_state = 'open'
                 AND a.command_type = 'delta_correct'
                 AND a.target_key->>'anime_id' = :viewAnimeId
                 AND ct.boundary_n::text = :viewBoundary
      """
          + "           AND "
          + SOURCE_COMMAND_WITHIN_BOUNDARY
          + "\n"
          + """
             ) t
       GROUP BY t.lang, t.block_type
      """;

  /**
   * 활동 기록 — 명령 한 줄의 <strong>뷰 컬럼 16종</strong>(소화 실패 두 칸을 뺀 전부 — 그 두 칸은 미소화 카드와 사실 목록이 읽는다)과 대상 라벨
   * 재료 둘.
   *
   * <p>이름 조인 둘은 미소화 카드({@link #PENDING_COMMAND_SELECT})와 같은 형이다 — 표기 교정의 대상은 엔티티 식별자, 링크 명령의 대상은 링크
   * 식별자라 서버가 이름을 붙여야 사람이 읽는다. 둘 다 {@code LEFT JOIN}이라 대상이 사라진 뒤에도 행은 살아남고, 상대 표면의 유일 키를 짚으므로 행이
   * 불어나지 않는다. 한국어 표기는 읽지 않는다 — 활동 기록의 후 값 열이 이미 교정된 한국어 표기라, 라벨은 영어 원 표면으로 선다.
   *
   * <p>{@code jsonb} 세 칸은 원문 그대로 싣는다. 담기는 키 구성이 유형마다 다르고 계약이 유형을 늘릴 수 있어, SQL이 키를 하나씩 꺼내면 유형이 늘 때마다
   * 이 문자열이 함께 자란다.
   */
  public static final String ACTIVITY_COMMAND_SELECT =
      "SELECT a.command_id AS command_id,\n"
          + "       a.anime_id AS anime_id,\n"
          + "       a.command_type AS command_type,\n"
          + "       a.target_key::text AS target_key,\n"
          + "       a.correction::text AS correction,\n"
          + "       a.prior::text AS prior,\n"
          + "       a.instruction AS instruction,\n"
          + "       a.reason AS reason,\n"
          + "       a.actor_name AS actor_name,\n"
          + "       a.created_at AS created_at,\n"
          + "       a.fulfilled AS fulfilled,\n"
          + "       a.fulfilled_at AS fulfilled_at,\n"
          + "       a.canceled_at AS canceled_at,\n"
          + "       a.canceled_by AS canceled_by,\n"
          + "       a.cancel_reason AS cancel_reason,\n"
          + "       a.activity_state AS activity_state,\n"
          + "       g.surface_en AS glossary_surface_en,\n"
          + "       s.platform AS song_platform\n"
          + "  FROM contract.v_admin_activity a\n"
          + "  LEFT JOIN contract.v_glossary g\n"
          + "         ON g.anime_id = a.anime_id\n"
          + "        AND g.entity_id = a.target_key->>'entity_id'\n"
          + "  LEFT JOIN contract.v_song_link s\n"
          + "         ON s.anime_id = a.anime_id\n"
          + "        AND s.link_id::text = a.target_key->>'link_id'\n";

  /**
   * 활동 기록의 필터 3축 — 페이지 본문과 건수가 <strong>같은 조각</strong>을 쓴다.
   *
   * <p>선택 축을 «값이 없으면 조건이 꺼진다»로 표현하되 {@code NULL} 파라미터를 쓰지 않는다. 네이티브 조회에 {@code NULL}을 바인딩하면 드라이버가
   * 인자 타입을 정하지 못해 «could not determine data type of parameter»로 끝나는 자리가 있다. 대신 갈래는 빈 문자열(= 안 건다)과
   * 쉼표로 이은 유형 목록으로, 적재자는 «전부 매치» 패턴으로, 기간은 열린 경계값으로 넘긴다 — 값의 접기는 게이트웨이가 한다.
   *
   * <p>적재자 대조는 소문자 부분 일치다 — 어드민이 이름을 검색하는 것이다. 취소자 열은 보지 않는다(기준은 적재자 — PRD FR-4). 와일드카드는 부르는 쪽이
   * 이스케이프한다.
   *
   * <p>기간은 시작 포함·끝 미포함이다 — 하루의 마지막 순간이 두 날짜에 겹쳐 세이지 않는다.
   */
  public static final String ACTIVITY_COMMAND_FILTER =
      " WHERE a.anime_id = :animeId\n"
          + "   AND (:commandTypes = ''\n"
          + "        OR a.command_type = ANY(string_to_array(:commandTypes, ',')))\n"
          + "   AND LOWER(a.actor_name) LIKE :actorPattern ESCAPE '\\'\n"
          + "   AND a.created_at >= :createdFrom\n"
          + "   AND a.created_at < :createdBefore\n";

  /**
   * 정렬 — 적재 시각 내림차순, 동시각은 명령 식별자 오름차순(ARCH-FDH-144 §4 불변식 ①).
   *
   * <p>동률 규칙이 있어야 페이징이 선다. 순서가 실행마다 흔들리면 같은 시각의 행들이 페이지 경계에서 두 번 나오거나 통째로 빠진다.
   */
  public static final String ACTIVITY_COMMAND_ORDER =
      " ORDER BY a.created_at DESC, a.command_id ASC\n";

  /** 필터 결과 건수 — 페이징 조회의 짝이 되는 count 쿼리다. 라벨 조인은 행 수를 늘리지 않으므로 세는 쪽이 붙일 이유가 없다. */
  public static final String ACTIVITY_COMMAND_COUNT =
      "SELECT count(*)::bigint FROM contract.v_admin_activity a\n";

  /**
   * 활동 기록 요약 셋 — <strong>작품 전체</strong> 기준이고 필터를 보지 않는다(ARCH-FDH-144 §5).
   *
   * <p>쿼리 하나로 센다. 셋을 따로 세면 배지끼리 다른 시점을 말할 수 있고, 그 어긋남은 «숫자가 잠깐 안 맞는다»로만 보여 원인을 되짚을 수 없다.
   */
  public static final String ACTIVITY_COMMAND_SUMMARY =
      "SELECT count(*)::bigint AS total_count,\n"
          + "       count(*) FILTER (WHERE a.activity_state = 'open')::bigint AS open_count,\n"
          + "       count(*) FILTER (WHERE a.activity_state = 'canceled')::bigint\n"
          + "           AS canceled_count\n"
          + "  FROM contract.v_admin_activity a\n"
          + " WHERE a.anime_id = :animeId";

  /**
   * 상태 전이 페이지 — {@code v_view_transition} 컬럼 12종 그대로(SPEC-FDH-144-transitions §3). 라벨 조인이 없다 — 뷰 좌표
   * 넷이 곧 화면 재료다.
   */
  public static final String VIEW_TRANSITION_SELECT =
      "SELECT t.transition_id,\n"
          + "       t.anime_id,\n"
          + "       t.boundary_n,\n"
          + "       t.lang,\n"
          + "       t.block_type,\n"
          + "       t.version,\n"
          + "       t.from_status,\n"
          + "       t.to_status,\n"
          + "       t.actor,\n"
          + "       t.cause,\n"
          + "       t.reason,\n"
          + "       t.occurred_at\n"
          + "  FROM contract.v_view_transition t\n";

  /**
   * 상태 전이의 필터 3축 — 명령 기록과 같은 «NULL 없는 접기»다(값의 접기는 게이트웨이가 한다).
   *
   * <p>갈래는 두 조각으로 온다: 행위자 종류({@code ''}·{@code human}·{@code pipeline})와 원인 코드({@code ''}이면 안 건다).
   * 「사람 판정만」과 「파이프라인 자동」은 행위자 열이 {@code pipeline}인지로 가르고, 「게시」·「롤백만」은 원인 코드로 가른다(ARCH-FDH-144 §4
   * 표). 원인을 신고하지 않은 전이도 행위자 열에 따라 어느 한쪽에 든다.
   *
   * <p>적재자 검색은 사람 이름만 대상이다 — 패턴이 오면 {@code actor <> 'pipeline'}을 함께 건다. 파이프라인 전이는 칩이 담당하므로 두 축이 겹치지
   * 않는다(ARCH §5).
   */
  public static final String VIEW_TRANSITION_FILTER =
      " WHERE t.anime_id = :animeId\n"
          + "   AND (:actorKind = ''\n"
          + "        OR (:actorKind = 'human' AND t.actor <> 'pipeline')\n"
          + "        OR (:actorKind = 'pipeline' AND t.actor = 'pipeline'))\n"
          + "   AND (:cause = '' OR t.cause = :cause)\n"
          + "   AND (:actorPattern = '%'\n"
          + "        OR (t.actor <> 'pipeline'\n"
          + "            AND LOWER(t.actor) LIKE :actorPattern ESCAPE '\\'))\n"
          + "   AND t.occurred_at >= :occurredFrom\n"
          + "   AND t.occurred_at < :occurredBefore\n";

  /** 정렬 — 전이 번호 내림차순 한 축(ARCH-FDH-144 §4 불변식 ②). 한 트랜잭션의 전이들은 시각이 같아 시각으로는 선후가 갈리지 않는다. */
  public static final String VIEW_TRANSITION_ORDER = " ORDER BY t.transition_id DESC\n";

  /** 필터 결과 건수 — 페이징 조회의 짝 count 쿼리. */
  public static final String VIEW_TRANSITION_COUNT =
      "SELECT count(*)::bigint FROM contract.v_view_transition t\n";

  /** 작품 전체 전이 건수 — 필터를 보지 않는다(서브 탭 건수 배지의 원천). */
  public static final String VIEW_TRANSITION_SUMMARY =
      "SELECT count(*)::bigint FROM contract.v_view_transition t WHERE t.anime_id = :animeId";

  /**
   * 보강 후보 한 줄 — 뷰 컬럼 <strong>18종 전부</strong>를 읽기 전용 엔티티로 되돌린다.
   *
   * <p>인터페이스 프로젝션이 아니라 엔티티 조회인 것은 이 표면의 컬럼이 카드 재료 전량이라 프로젝션에 다시 적으면 이름이 두 벌이 되기 때문이다. {@code
   * jsonb}·배열 컬럼도 엔티티가 이미 매핑을 들고 있다.
   */
  public static final String ENRICHMENT_QUEUE_SELECT =
      "SELECT q.candidate_id, q.anime_id, q.episode_n, q.block_type, q.confidence_score,\n"
          + "       q.condition_line_cite, q.condition_confidence, q.condition_no_forward_bleed,\n"
          + "       q.condition_harness, q.condition_no_new_entity, q.candidate_content,\n"
          + "       q.candidate_payload, q.citation_lines, q.entity_refs, q.threshold_t,\n"
          + "       q.harness_stop_reason, q.harness_findings, q.target_label\n"
          + "  FROM contract.v_enrichment_queue q\n";

  /** 필터 결과 건수 — 페이징 조회의 짝 count 쿼리. 좁히기 조각을 본문과 <strong>같은 문자열</strong>로 나눠 쓴다. */
  public static final String ENRICHMENT_QUEUE_COUNT =
      "SELECT count(*)::bigint FROM contract.v_enrichment_queue q\n";

  /**
   * 보강 후보의 좁히기 4축 — 회차 구간(열린 구간 허용) · 블록 종류 · 미통과 조건 한 값.
   *
   * <p>선택 축의 「안 건다」를 {@code NULL}로 표현하고 자리마다 타입을 명시한다. 값이 없는 파라미터는 드라이버가 타입 없이 보내고, 그러면 서버가 인자 타입을
   * 정하지 못해 <strong>좁히기를 걸지 않은 정상 조회</strong>가 오류로 끝난다.
   *
   * <p>블록 종류를 닫힌 목록으로 검증하지 않는 것과 짝을 이뤄 여기서도 값을 그대로 비교한다 — 계약이 종류를 하나 더해도 필터가 선다. 대가는 오타가 400이 아니라
   * 0건으로 도착하는 것이고, 화면이 드롭다운으로 값을 내므로 손으로 칠 자리가 없다는 것이 그 대가를 감당하는 근거다.
   *
   * <p><strong>미통과 조건의 슬러그 리터럴이 이 문자열의 유일한 위험이다.</strong> 어휘의 정본은 도메인 enum이고, 그것과 여기가 갈리면 필터가 400이
   * 아니라 조용히 0건을 낸다 — 다섯 값을 전량 도는 케이스가 그 실패의 유일한 방벽이다.
   */
  public static final String ENRICHMENT_QUEUE_FILTER =
      " WHERE q.anime_id = :animeId\n"
          + "   AND (CAST(:episodeFrom AS integer) IS NULL\n"
          + "        OR q.episode_n >= CAST(:episodeFrom AS integer))\n"
          + "   AND (CAST(:episodeTo AS integer) IS NULL\n"
          + "        OR q.episode_n <= CAST(:episodeTo AS integer))\n"
          + "   AND (CAST(:blockType AS text) IS NULL\n"
          + "        OR q.block_type = CAST(:blockType AS text))\n"
          + "   AND (CAST(:failedCondition AS text) IS NULL\n"
          + "        OR (CAST(:failedCondition AS text) = 'line-cite'\n"
          + "            AND NOT q.condition_line_cite)\n"
          + "        OR (CAST(:failedCondition AS text) = 'confidence'\n"
          + "            AND NOT q.condition_confidence)\n"
          + "        OR (CAST(:failedCondition AS text) = 'no-forward-bleed'\n"
          + "            AND NOT q.condition_no_forward_bleed)\n"
          + "        OR (CAST(:failedCondition AS text) = 'harness'\n"
          + "            AND NOT q.condition_harness)\n"
          + "        OR (CAST(:failedCondition AS text) = 'no-new-entity'\n"
          + "            AND NOT q.condition_no_new_entity))\n";

  /**
   * 정렬 — 회차 오름차순, 동률은 후보 식별자 오름차순.
   *
   * <p>뷰에 {@code ORDER BY}가 없어 동률 규칙을 두지 않으면 쪽을 넘길 때 같은 행이 두 번 나오거나 통째로 빠진다.
   */
  public static final String ENRICHMENT_QUEUE_ORDER =
      " ORDER BY q.episode_n ASC, q.candidate_id ASC\n";

  /**
   * 보강 판정 명령 — 한 작품의 승격·반려 명령을 <strong>한 번에</strong> 읽는다.
   *
   * <p>세 자리가 이 한 조회를 인자만 바꿔 쓴다: 목록의 판정 축(작품·상태 {@code open}) · 적재의 재판정 방어(작품·후보·{@code open}) · 회수의
   * 세 갈래 판정(작품·후보·상태 무관). 행마다 조회하면 쪽 하나가 조회 수십 번이 된다.
   *
   * <p>후보 식별자를 대상 키에서 꺼내 싣는 것은 그 값이 후보 행과 명령을 잇는 유일한 축이기 때문이다 — 계약이 이 두 유형의 대상 키 형태를 강제하므로 값은 늘
   * 실린다.
   *
   * <p>선택 인자의 널 가드에 타입을 명시하는 근거는 {@link #ENRICHMENT_QUEUE_FILTER}와 같다.
   */
  public static final String ENRICHMENT_DECISION_SELECT =
      "SELECT a.command_id AS command_id,\n"
          + "       a.command_type AS command_type,\n"
          + "       a.target_key->>'candidate_id' AS candidate_id,\n"
          + "       a.activity_state AS activity_state,\n"
          + "       a.created_at AS created_at\n"
          + "  FROM contract.v_admin_activity a\n"
          + " WHERE a.anime_id = :animeId\n"
          + "   AND a.command_type IN ('"
          + ContractFunctionSql.ENRICH_PROMOTE
          + "', '"
          + ContractFunctionSql.ENRICH_REJECT
          + "')\n"
          + "   AND (CAST(:candidateId AS text) IS NULL\n"
          + "        OR a.target_key->>'candidate_id' = CAST(:candidateId AS text))\n"
          + "   AND (CAST(:activityState AS text) IS NULL\n"
          + "        OR a.activity_state = CAST(:activityState AS text))\n";

  /**
   * 정렬 — 최근 적재순, 동시각은 명령 식별자로 끊는다.
   *
   * <p>동률 규칙이 있어야 「최신 1건」이 실행마다 흔들리지 않는다. 회수의 세 갈래가 그 1건의 상태로 갈리므로, 순서가 흔들리면 같은 후보가 실행마다 다른 답을 받는다.
   */
  public static final String ENRICHMENT_DECISION_ORDER =
      " ORDER BY a.created_at DESC, a.command_id ASC\n";

  /**
   * 작품 관리 목록 — <strong>이미 자른 식별자 묶음</strong>의 등록 재료와 표시명(SPEC-FDH-135-list-api §2 · ARCH-FDH-135 §6
   * D-8).
   *
   * <p>식별자 조건을 {@code WHERE}뿐 아니라 메타 뷰 조인의 {@code ON}에도 건다. 메타 뷰는 대표 행 모수(작품 축 ∪ 회차 축)를 합집합으로 만드는
   * 뷰라, 조인 조건만으로는 그 합집합이 전 작품·전 회차에 대해 먼저 만들어진다 — {@code ON}의 상수 조건은 뷰 안쪽 두 갈래까지 내려가 기본키 인덱스로
   * 끝난다(운영 덤프 실행 계획으로 확인).
   *
   * <p>등록 설정이 없는 작품(미완성 등록)은 행이 없다. 그 판정은 부르는 쪽이 «돌아오지 않은 식별자»로 한다.
   */
  public static final String ANIME_MANAGE_FACTS_SELECT =
      "SELECT r.anime_id AS anime_id,\n"
          + "       "
          + DISPLAY_TITLE_EXPRESSION
          + " AS display_title,\n"
          + "       r.is_withdrawn AS withdrawn,\n"
          + "       "
          + WIKI_ENTRYPOINT_MISSING
          + " AS wiki_entrypoint_missing,\n"
          + "       "
          + BLOCK_SELECTION_EMPTY
          + " AS block_selection_empty\n"
          + "  FROM contract.v_onboarding_registration r\n"
          + "  LEFT JOIN contract.v_anime_meta m\n"
          + "         ON m.anime_id = r.anime_id AND m.episode_ordinal IS NULL"
          + " AND m.anime_id IN (:animeIds)\n"
          + " WHERE r.anime_id IN (:animeIds)";

  /**
   * 작품 관리 검색 — 커서 아래에서 제목 네 축 중 하나라도 부분일치하는 작품 식별자를 내림차순으로 {@code :limit}개까지.
   *
   * <p>한 묶음 크기만큼만 돌려준다. 맞는 식별자를 전부 모아 core로 넘기면 바인드 상한(65,535)에서 검색이 실패한다(작품 10만 개 실측). 부분일치에 쓸
   * 인덱스는 없어 맞는 작품이 드물수록 메타 뷰를 끝까지 훑는다(SD-16 대가). 식별자 축은 부르는 쪽이 검색어가 숫자일 때 직접 더한다.
   */
  public static final String ANIME_MANAGE_TITLE_MATCH =
      "SELECT m.anime_id\n"
          + "  FROM contract.v_anime_meta m\n"
          + " WHERE m.episode_ordinal IS NULL\n"
          + "   AND (LOWER(COALESCE(m.title_ko, '')) LIKE :titlePattern ESCAPE '\\'\n"
          + "    OR LOWER(COALESCE(m.title_romaji, '')) LIKE :titlePattern ESCAPE '\\'\n"
          + "    OR LOWER(COALESCE(m.title_english, '')) LIKE :titlePattern ESCAPE '\\'\n"
          + "    OR LOWER(COALESCE(m.title_native, '')) LIKE :titlePattern ESCAPE '\\')\n"
          + "   AND m.anime_id < :cursor\n"
          + " ORDER BY m.anime_id DESC\n"
          + " LIMIT :limit";

  // ─────────────── 원천 사실 목록 ───────────────

  /**
   * 열린 원천 사실 명령 — 아직 소화되지 않은 값 교정 중 접기 키가 있는 것.
   *
   * <p><strong>사실 목록의 대기 수와 「사실만 반영」 발주 검사가 이 조각 하나를 쓴다.</strong> 두 자리가 조건을 따로 들면 화면이 «대기 3건»이라 그린
   * 작품의 발주가 «대기 0건»으로 거절되는 어긋남이 생긴다. 소화가 실패한 명령도 열려 있는 한 센다 — 파이프라인이 다음 잡에서 다시 시도한다. 별칭 {@code a}는
   * 명령 생애 뷰다.
   */
  public static final String OPEN_SOURCE_FACT_COMMAND_CONDITION =
      "a.anime_id = :animeId\n"
          + "   AND a.activity_state = 'open'\n"
          + "   AND a.command_type = '"
          + ContractFunctionSql.DELTA_CORRECT
          + "'\n"
          + "   AND a.correction->>'fold_key' IS NOT NULL\n";

  /** 열린 원천 사실 명령 수 — 발주 검사의 재료. */
  public static final String OPEN_SOURCE_FACT_COMMAND_COUNT =
      "SELECT count(*)::bigint FROM contract.v_admin_activity a WHERE "
          + OPEN_SOURCE_FACT_COMMAND_CONDITION;

  /**
   * 열린 원천 사실 명령 전량 — 적재 시각순, 동시각은 식별자로 끊는다.
   *
   * <p>쓰기의 교체 판정이 읽는다(사실 목록은 대표 키를 더 붙인 {@link #OPEN_SOURCE_FACT_COMMAND_LIST_SELECT}). 교체는 이 순서로
   * 겹침을 모아 한 번씩 취소하므로 순서가 실행마다 흔들리지 않아야 한다. 대상 키·교정값은 원문 그대로 싣는다 — 범위 판정은 공용 파서가 한다.
   */
  public static final String OPEN_SOURCE_FACT_COMMAND_SELECT =
      "SELECT a.command_id AS command_id,\n"
          + "       a.actor_name AS actor_name,\n"
          + "       a.created_at AS created_at,\n"
          + "       a.target_key::text AS target_key,\n"
          + "       a.correction::text AS correction,\n"
          + "       a.last_digest_failure AS last_digest_failure,\n"
          + "       a.last_digest_failed_at AS last_digest_failed_at\n"
          + "  FROM contract.v_admin_activity a\n"
          + " WHERE "
          + OPEN_SOURCE_FACT_COMMAND_CONDITION
          + " ORDER BY a.created_at, a.command_id\n";

  /**
   * 사실 목록 쪽의 대기 명령 — 열린 원천 사실 명령 전량에 그 명령 접기 키의 대표 키를 붙인다.
   *
   * <p>대상 전체 삭제는 «같은 대표 묶음»에 붙으므로 명령의 저장 키를 대표 키로 풀어야 한다. 작품 전체 사실을 읽어 지도를 만들지 않고 명령마다 같은 블록·저장 키의
   * 활성 사실 하나에서 대표 키를 읽는다 — 대표 키는 블록·저장 키로 정해져 어느 행이든 같다. 읽기 전용 사실도 본다(대표 키 산출과 무관하다). 그 키를 쓰는 활성
   * 사실이 없으면 {@code NULL}이고 부르는 쪽이 저장 키 자신을 대표 키로 본다. 조건 조각은 {@link
   * #OPEN_SOURCE_FACT_COMMAND_COUNT}와 같아 요약 수가 발주 검사와 어긋나지 않는다.
   */
  public static final String OPEN_SOURCE_FACT_COMMAND_LIST_SELECT =
      "SELECT a.command_id AS command_id,\n"
          + "       a.actor_name AS actor_name,\n"
          + "       a.created_at AS created_at,\n"
          + "       a.target_key::text AS target_key,\n"
          + "       a.correction::text AS correction,\n"
          + "       a.last_digest_failure AS last_digest_failure,\n"
          + "       a.last_digest_failed_at AS last_digest_failed_at,\n"
          + "       c.canonical_fold_key AS canonical_fold_key\n"
          + "  FROM contract.v_admin_activity a\n"
          + "  LEFT JOIN LATERAL (\n"
          + "       SELECT f.canonical_fold_key\n"
          + "         FROM contract.v_delta_fact f\n"
          + "        WHERE f.anime_id = a.anime_id\n"
          + "          AND f.block = a.target_key->>'block_type'\n"
          + "          AND f.fold_key = a.correction->>'fold_key'\n"
          + "        LIMIT 1) c ON true\n"
          + " WHERE "
          + OPEN_SOURCE_FACT_COMMAND_CONDITION
          + " ORDER BY a.created_at, a.command_id\n";

  /**
   * 사실 목록의 거름 세 축 — 회차·블록·위험. 대상 쪽·읽기 전용 수·쪽 상세가 <strong>같은 조각</strong>을 쓴다.
   *
   * <p>조회가 조건을 따로 들면 대상 쪽으로 고른 대상에 상세가 비는 사실이 생긴다. 선택 축의 «안 건다»는 {@code NULL}이고 자리마다 타입을 명시한다 — 근거는
   * {@link #ENRICHMENT_QUEUE_FILTER}와 같다. 위험 {@code flagged}는 미래 누출·환각·채점 미완 셋 중 하나이고, 그 밖의 값은 같은
   * 이름의 열 또는 위험 상태와 맞춘다. 별칭 {@code f}는 사실 뷰다.
   */
  public static final String FACT_FILTER =
      "   AND (CAST(:episode AS integer) IS NULL OR f.episode_ordinal = CAST(:episode AS integer))\n"
          + "   AND (CAST(:block AS text) IS NULL OR f.block = CAST(:block AS text))\n"
          + "   AND (CAST(:risk AS text) IS NULL\n"
          + "        OR (CAST(:risk AS text) = 'flagged'\n"
          + "            AND (f.forward_bleed OR f.hallucination\n"
          + "                 OR f.risk_state = 'scoring_incomplete'))\n"
          + "        OR (CAST(:risk AS text) = 'forward_bleed' AND f.forward_bleed)\n"
          + "        OR (CAST(:risk AS text) = 'hallucination' AND f.hallucination)\n"
          + "        OR f.risk_state = CAST(:risk AS text))\n";

  /** 사실 블록의 순서 자리 — 계약 순서 배열의 0부터 센 자리, 어휘 밖이면 어휘 수(목록 탭과 같은 순서). */
  private static final String FACT_BLOCK_RANK =
      "COALESCE(array_position(CAST(:blockOrder AS text[]), f.block) - 1,"
          + " cardinality(CAST(:blockOrder AS text[])))";

  /** 커서 블록의 순서 자리 — 사실 블록과 같은 산식. */
  private static final String CURSOR_BLOCK_RANK =
      "COALESCE(array_position(CAST(:blockOrder AS text[]), CAST(:afterBlock AS text)) - 1,"
          + " cardinality(CAST(:blockOrder AS text[])))";

  /**
   * 사실 목록의 <strong>대상 쪽</strong> — 사실을 거르고 대상(블록 × 대표 키)으로 묶어 정렬한 뒤 커서 다음부터 한 쪽(+1)만 낸다.
   *
   * <p>작품 전체 사실을 서버로 가져오지 않으려고 묶기·정렬·쪽 끊기를 여기서 한다. 본문·항목 지문·출처처럼 무거운 열은 고르지 않는다 — 사실 뷰는 그런 열을 행마다
   * 하위 조회로 계산하므로, 고르지 않으면 계산되지 않는다.
   *
   * <p>순서는 위험 있음(0/1) → 첫 회차 → 블록 자리 → 블록 슬러그 → 대표 키다. 문자열은 바이트 순({@code COLLATE "C"})으로 비교한다 —
   * 데이터베이스 기본 정렬 규칙은 로캘을 따라 자바 문자열 비교와 갈릴 수 있고, 갈리면 커서가 다른 자리에서 이어진다. 이름표는 (회차, 저장 키, 순번) 첫 행의 것이다.
   * 대상 고르기({@code subjects})는 묶은 뒤에 건다 — 대표 키가 묶은 저장 키 전부를 함께 남겨야 한다. 커서 네 칸은 함께 비거나 함께 찬다.
   */
  public static final String FACT_SUBJECT_PAGE_SELECT =
      "SELECT s.block AS block,\n"
          + "       s.canonical_fold_key AS canonical_fold_key,\n"
          + "       s.risk_tier AS risk_tier,\n"
          + "       s.first_episode AS first_episode,\n"
          + "       s.subject_label AS subject_label,\n"
          + "       s.fold_keys AS fold_keys\n"
          + "  FROM (SELECT f.block AS block,\n"
          + "               f.canonical_fold_key AS canonical_fold_key,\n"
          + "               CASE WHEN bool_or(f.forward_bleed OR f.hallucination\n"
          + "                                 OR f.risk_state = 'scoring_incomplete')\n"
          + "                    THEN 0 ELSE 1 END AS risk_tier,\n"
          + "               min(f.episode_ordinal) AS first_episode,\n"
          + "               "
          + FACT_BLOCK_RANK
          + " AS block_rank,\n"
          + "               (array_agg(f.subject_label\n"
          + "                          ORDER BY f.episode_ordinal, f.fold_key COLLATE \"C\","
          + " f.fact_ordinal))[1]\n"
          + "                 AS subject_label,\n"
          + "               array_to_json(array_agg(DISTINCT f.fold_key))::text AS fold_keys\n"
          + "          FROM contract.v_delta_fact f\n"
          + "         WHERE f.anime_id = :animeId\n"
          + "           AND NOT f.read_only\n"
          + FACT_FILTER
          + "         GROUP BY f.block, f.canonical_fold_key\n"
          + "        HAVING CAST(:subjects AS text[]) IS NULL\n"
          + "            OR f.canonical_fold_key = ANY(CAST(:subjects AS text[]))\n"
          + "            OR bool_or(f.fold_key = ANY(CAST(:subjects AS text[])))) s\n"
          + " WHERE CAST(:afterKey AS text) IS NULL\n"
          + "    OR (s.risk_tier, s.first_episode, s.block_rank)\n"
          + "       > (CAST(:afterRisk AS integer), CAST(:afterEpisode AS integer), "
          + CURSOR_BLOCK_RANK
          + ")\n"
          + "    OR ((s.risk_tier, s.first_episode, s.block_rank)\n"
          + "        = (CAST(:afterRisk AS integer), CAST(:afterEpisode AS integer), "
          + CURSOR_BLOCK_RANK
          + ")\n"
          + "        AND (s.block COLLATE \"C\" > CAST(:afterBlock AS text)\n"
          + "             OR (s.block = CAST(:afterBlock AS text)\n"
          + "                 AND s.canonical_fold_key COLLATE \"C\" > CAST(:afterKey AS text))))\n"
          + " ORDER BY s.risk_tier, s.first_episode, s.block_rank, s.block COLLATE \"C\",\n"
          + "          s.canonical_fold_key COLLATE \"C\"\n"
          + " LIMIT :limit";

  /**
   * 거른 사실 중 읽기 전용 사실 수 — 집계 한 행.
   *
   * <p>대상 고르기는 걸지 않는다 — 화면은 «거름이 숨긴 읽기 전용 사실»을 알리고, 대상 고르기는 그 수와 무관한 보기 좁히기다.
   */
  public static final String FACT_READ_ONLY_COUNT =
      "SELECT count(*) FILTER (WHERE f.read_only)::bigint\n"
          + "  FROM contract.v_delta_fact f\n"
          + " WHERE f.anime_id = :animeId\n"
          + FACT_FILTER;

  /**
   * 사실 목록의 <strong>쪽 상세</strong> — 쪽에 고른 대상(블록 × 대표 키 짝)의 사실만, 조립이 쓰는 열만 읽는다.
   *
   * <p>대상 짝 조건이 같은 저장 키를 쓰는 다른 블록의 행을 SQL에서 뺀다. 저장 키 조건을 함께 거는 것은 접기 키 색인을 타기 위해서다 — 대표 키는 하위 조회로
   * 계산되는 열이라 그것만으로는 작품 전체 사실의 대표 키를 계산한다. 짝은 같은 길이의 두 배열로 받아 {@code unnest}로 맞춘다(길이와 무관하게 문장 하나다).
   * JSONB 열은 문자열 원문으로 낸다 — 근거는 {@link #REVIEW_DETAIL_SELECT}와 같다.
   */
  public static final String FACT_DETAIL_SELECT =
      "SELECT f.episode_ordinal AS episode_ordinal,\n"
          + "       f.block AS block,\n"
          + "       f.lane AS lane,\n"
          + "       f.filler_arc_id AS filler_arc_id,\n"
          + "       f.fold_key AS fold_key,\n"
          + "       f.canonical_fold_key AS canonical_fold_key,\n"
          + "       f.fact_ordinal AS fact_ordinal,\n"
          + "       f.same_key_count AS same_key_count,\n"
          + "       f.kind AS kind,\n"
          + "       f.payload::text AS payload,\n"
          + "       f.item_digests::text AS item_digests,\n"
          + "       f.fact_origin AS fact_origin,\n"
          + "       f.origin_version AS origin_version,\n"
          + "       f.extracted_at AS extracted_at,\n"
          + "       f.risk_state AS risk_state,\n"
          + "       f.forward_bleed AS forward_bleed,\n"
          + "       f.hallucination AS hallucination,\n"
          + "       f.hallucination_claims::text AS hallucination_claims\n"
          + "  FROM contract.v_delta_fact f\n"
          + " WHERE f.anime_id = :animeId\n"
          + "   AND f.fold_key = ANY(CAST(:foldKeys AS text[]))\n"
          + "   AND (f.block, f.canonical_fold_key) IN (\n"
          + "       SELECT p.block, p.canonical_fold_key\n"
          + "         FROM unnest(CAST(:subjectBlocks AS text[]), CAST(:subjectKeys AS text[]))\n"
          + "              AS p(block, canonical_fold_key))\n"
          + "   AND NOT f.read_only\n"
          + FACT_FILTER;

  /**
   * 쪽에 든 사실들의 사용처 요약 — (블록·저장 키·회차)마다 쓰인 뷰 수·첫 경계·쓰임 종류.
   *
   * <p>사용처는 회차·저장 키 단위라 같은 키의 사실은 같은 사용처를 나눠 갖는다. 출처를 알 수 없는 뷰는 사실 좌표가 없어 여기 들지 않고 따로 센다({@link
   * #FACT_UNKNOWN_USE_VIEW_SELECT}).
   */
  public static final String FACT_USAGE_SUMMARY_SELECT =
      "SELECT u.block AS block,\n"
          + "       u.fold_key AS fold_key,\n"
          + "       u.episode_ordinal AS episode_ordinal,\n"
          + "       count(DISTINCT (u.boundary_n, u.lang))::bigint AS view_count,\n"
          + "       min(u.boundary_n) AS first_boundary,\n"
          + "       array_to_json(array_agg(DISTINCT u.use_kind))::text AS use_kinds\n"
          + "  FROM contract.v_delta_fact_view_use u\n"
          + " WHERE u.anime_id = :animeId\n"
          + "   AND u.fold_key = ANY(CAST(:foldKeys AS text[]))\n"
          + "   AND u.use_kind <> 'unknown'\n"
          + " GROUP BY u.block, u.fold_key, u.episode_ordinal";

  /** 출처를 알 수 없는 뷰 전량 — 사실마다 «같은 블록·경계 ≥ 그 회차» 뷰 수를 부르는 쪽이 센다. */
  public static final String FACT_UNKNOWN_USE_VIEW_SELECT =
      "SELECT DISTINCT u.view_block_type AS view_block_type,\n"
          + "       u.boundary_n AS boundary_n,\n"
          + "       u.lang AS lang,\n"
          + "       u.view_status AS view_status\n"
          + "  FROM contract.v_delta_fact_view_use u\n"
          + " WHERE u.anime_id = :animeId\n"
          + "   AND u.use_kind = 'unknown'";

  /** 쪽 대상 블록의 출처를 알 수 없는 뷰 — 다른 블록의 뷰는 쪽 사실에 닿지 않는다. */
  public static final String FACT_UNKNOWN_USE_VIEW_IN_BLOCKS_SELECT =
      FACT_UNKNOWN_USE_VIEW_SELECT + "\n   AND u.view_block_type = ANY(CAST(:blocks AS text[]))";

  /** 사실 하나(회차·블록·저장 키)의 사용처 전량 — 출처를 알 수 없는 뷰는 따로 읽는다. */
  public static final String FACT_USAGE_SELECT =
      "SELECT u.boundary_n AS boundary_n,\n"
          + "       u.lang AS lang,\n"
          + "       u.view_block_type AS view_block_type,\n"
          + "       u.view_status AS view_status,\n"
          + "       u.admin_edited AS admin_edited,\n"
          + "       u.use_kind AS use_kind,\n"
          + "       u.fact_path AS fact_path\n"
          + "  FROM contract.v_delta_fact_view_use u\n"
          + " WHERE u.anime_id = :animeId\n"
          + "   AND u.block = :block\n"
          + "   AND u.fold_key = :foldKey\n"
          + "   AND u.episode_ordinal = :episode\n"
          + "   AND u.use_kind <> 'unknown'";

  /**
   * 대상 이름 — 대표 키와 본문 안 참조 값을 배열 하나로 묶어 읽는다.
   *
   * <p>등재 표면은 행마다 첫 등장 집계를 도는 무거운 뷰라 열 셋만 고르고 작품·식별자로 좁힌다. 식별자 수와 무관하게 문장은 하나다.
   */
  public static final String FACT_ENTITY_NAME_SELECT =
      "SELECT g.entity_id AS entity_id,\n"
          + "       g.surface_en AS surface_en,\n"
          + "       g.display_ko AS display_ko\n"
          + "  FROM contract.v_glossary g\n"
          + " WHERE g.anime_id = :animeId\n"
          + "   AND g.entity_id = ANY(CAST(:entityIds AS text[]))";

  /**
   * 필수 블록의 쪽 회차별 활성 사실 — (회차·블록·저장 키·대표 키)마다 사실 수.
   *
   * <p>회차·블록 단위 합이 «남은 사실 수»이고, 저장 키·대표 키 축은 그중 삭제가 걸린 사실을 열린 명령과 맞춰 세는 재료다. 쪽의 거름과 무관하게 그 회차·블록의
   * 사실 전부를 센다 — 거른 목록만 세면 지우고 나서 남는 수가 실제보다 적게 보인다.
   */
  public static final String REQUIRED_BLOCK_FACT_COUNT_SELECT =
      "SELECT f.episode_ordinal AS episode_ordinal,\n"
          + "       f.block AS block,\n"
          + "       f.fold_key AS fold_key,\n"
          + "       f.canonical_fold_key AS canonical_fold_key,\n"
          + "       count(*)::bigint AS fact_count\n"
          + "  FROM contract.v_delta_fact f\n"
          + " WHERE f.anime_id = :animeId\n"
          + "   AND f.block = ANY(CAST(:blocks AS text[]))\n"
          + "   AND f.episode_ordinal = ANY(CAST(:episodes AS integer[]))\n"
          + "   AND NOT f.read_only\n"
          + " GROUP BY f.episode_ordinal, f.block, f.fold_key, f.canonical_fold_key";

  /**
   * 사실 하나의 근거 — 근거 종류·판정·인용 줄·위키 주소 재료·보강 근거.
   *
   * <p>사실 다섯 좌표(작품·회차·블록·저장 키·순번)로 한 행이다. JSONB 두 칸은 원문 문자열로 낸다.
   */
  public static final String FACT_EVIDENCE_SELECT =
      "SELECT e.evidence_kind AS evidence_kind,\n"
          + "       e.plot_basis AS plot_basis,\n"
          + "       e.lines::text AS lines,\n"
          + "       e.evidence_state AS evidence_state,\n"
          + "       e.pre_correction AS pre_correction,\n"
          + "       e.wiki_page_title AS wiki_page_title,\n"
          + "       e.wiki_revision_recorded AS wiki_revision_recorded,\n"
          + "       e.wiki_revision_current AS wiki_revision_current,\n"
          + "       e.candidate_content AS candidate_content,\n"
          + "       e.ref_facts::text AS ref_facts\n"
          + "  FROM contract.v_delta_fact_evidence e\n"
          + " WHERE e.anime_id = :animeId\n"
          + "   AND e.episode_ordinal = :episode\n"
          + "   AND e.block = :block\n"
          + "   AND e.fold_key = :foldKey\n"
          + "   AND e.fact_ordinal = :ordinal";

  /**
   * 다음 증분 잡에서 다시 만들어질 뷰 수 — 상태별·사람 수정본, 집계 한 문장.
   *
   * <p>상태 셋(승인·게시 중·숨김)과 그 밖은 합이 전체가 되도록 부르는 쪽이 «그 밖»을 뺄셈으로 만든다. 사람 수정본은 상태와 겹쳐 센다. 기록 뷰가 사라진 행은
   * 상태가 비어 «그 밖»에 든다.
   */
  public static final String REBUILD_PENDING_SUMMARY_SELECT =
      "SELECT count(*)::bigint AS total,\n"
          + "       count(*) FILTER (WHERE r.view_status = 'approved')::bigint AS approved,\n"
          + "       count(*) FILTER (WHERE r.view_status = 'published')::bigint AS published,\n"
          + "       count(*) FILTER (WHERE r.view_status = 'hidden')::bigint AS hidden,\n"
          + "       count(*) FILTER (WHERE r.admin_edited)::bigint AS admin_edited,\n"
          + "       max(r.recorded_at) AS latest_recorded_at\n"
          + "  FROM contract.v_view_rebuild_pending r\n"
          + " WHERE r.anime_id = :animeId";

  /**
   * 쓰기가 다시 읽는 사실 — 회차·블록·저장 키로 좁힌 활성 사실(순번은 부르는 쪽이 고른다).
   *
   * <p>순번까지 넣지 않는 것은 블록 뷰의 원천 사실 고치기가 같은 조회를 쓰기 때문이다 — 그쪽은 순번을 모르고, 같은 키가 둘이면 모호로 거절해야 한다. 쓰기 트랜잭션
   * 안에서 읽으므로 엔티티가 아니라 프로젝션이다(영속성 컨텍스트의 낡은 값을 피한다).
   */
  public static final String FACT_TARGET_SELECT =
      "SELECT f.episode_ordinal AS episode_ordinal,\n"
          + "       f.block AS block,\n"
          + "       f.fold_key AS fold_key,\n"
          + "       f.canonical_fold_key AS canonical_fold_key,\n"
          + "       f.subject_label AS subject_label,\n"
          + "       f.fact_ordinal AS fact_ordinal,\n"
          + "       f.same_key_count AS same_key_count,\n"
          + "       f.payload::text AS payload,\n"
          + "       f.item_digests::text AS item_digests,\n"
          + "       f.read_only AS read_only\n"
          + "  FROM contract.v_delta_fact f\n"
          + " WHERE f.anime_id = :animeId\n"
          + "   AND f.episode_ordinal = :episode\n"
          + "   AND f.block = :block\n"
          + "   AND f.fold_key = :foldKey\n"
          + " ORDER BY f.fact_ordinal";

  /** 대상 전체 — 같은 블록·대표 키의 활성 사실 전부(대상 전체 삭제의 경계와 읽기 전용 판정 재료). */
  public static final String SUBJECT_FACT_SELECT =
      "SELECT f.episode_ordinal AS episode_ordinal,\n"
          + "       f.fold_key AS fold_key,\n"
          + "       f.read_only AS read_only\n"
          + "  FROM contract.v_delta_fact f\n"
          + " WHERE f.anime_id = :animeId\n"
          + "   AND f.block = :block\n"
          + "   AND f.canonical_fold_key = :canonical";

  /**
   * 다시 만들어질 뷰 기록 — 한 경계의 뷰마다 기록 시각(두 기록 중 이른 쪽)·까닭(사실 교정·공개 회차·둘 다)·대표 판이 사람 수정본인가. 기록이 없는 뷰는 행이
   * 없다.
   *
   * <p>공용 엔티티에 얹지 않는다. 그 엔티티는 대시보드·게시·승인 경로가 함께 쓰므로 표시용 열 때문에 그 경로들의 조회 모양을 바꾸지 않는다.
   */
  private static final String REBUILD_PENDING_ORIGIN_SELECT =
      "SELECT r.lang AS lang,\n"
          + "       r.block_type AS block_type,\n"
          + "       r.recorded_at AS recorded_at,\n"
          + "       r.origin AS origin,\n"
          + "       r.admin_edited AS admin_edited\n"
          + "  FROM contract.v_view_rebuild_pending r\n"
          + " WHERE r.anime_id = :animeId AND r.boundary_n = :boundaryN";

  /** 블록 뷰 목록의 다시 만들어질 뷰 표시 — 한 경계 전부. */
  public static final String REBUILD_PENDING_BY_BOUNDARY_SELECT = REBUILD_PENDING_ORIGIN_SELECT;

  /** 블록 뷰 상세의 다시 만들어질 뷰 표시 — 목록과 같은 조회를 뷰 하나로 좁힌다. */
  public static final String REBUILD_PENDING_BY_VIEW_SELECT =
      REBUILD_PENDING_ORIGIN_SELECT + "\n   AND r.lang = :lang AND r.block_type = :blockType";

  /**
   * 사람 확인 대기로 붙든 공개 회차 기록 — 한 경계의 뷰마다 붙든 대표 판 번호와 지금 대표 판 번호·그 판이 사람 수정본인가. 붙든 기록이 없는 뷰는 행이 없고, 대표
   * 판이 옮겨 간 낡은 붙듦은 다음 잡이 지우기 전까지 다른 판 번호로 남는다(그래서 한 뷰에 행이 여럿일 수 있다).
   */
  private static final String NAME_REVEAL_HOLD_SELECT =
      "SELECT h.lang AS lang,\n"
          + "       h.block_type AS block_type,\n"
          + "       h.held_version AS held_version,\n"
          + "       h.active_version AS active_version,\n"
          + "       h.admin_edited AS admin_edited\n"
          + "  FROM contract.v_name_reveal_hold h\n"
          + " WHERE h.anime_id = :animeId AND h.boundary_n = :boundaryN";

  /** 블록 뷰 목록의 다시 볼 뷰 재료 — 한 경계 전부의 붙든 기록. */
  public static final String NAME_REVEAL_HOLD_BY_BOUNDARY_SELECT = NAME_REVEAL_HOLD_SELECT;

  /** 블록 뷰 상세의 다시 볼 뷰 재료 — 목록과 같은 조회를 뷰 하나로 좁힌다. */
  public static final String NAME_REVEAL_HOLD_BY_VIEW_SELECT =
      NAME_REVEAL_HOLD_SELECT + "\n   AND h.lang = :lang AND h.block_type = :blockType";

  /**
   * 공개 회차 줄의 상세 순서 — 역할(레지스트리 → 로스터 → 별칭 → 자막 → 수기, 모르는 역할은 맨 뒤) → 이름 키 바이트 순. 별칭 {@code n}은 이름 줄
   * 뷰다.
   *
   * <p>목록의 대표 값(종류·공개 회차)도 이 순서의 첫 줄에서 고른다 — 화면이 목록과 상세에서 같은 줄을 대표로 본다.
   */
  private static final String NAME_REVEAL_ROW_ORDER =
      "COALESCE(array_position("
          + "ARRAY['registry', 'roster', 'alias', 'subtitle', 'manual']::text[], n.name_role), 6),"
          + " n.name_key COLLATE \"C\"";

  /**
   * 공개 회차 이름 줄의 표기 — 줄 표기 뒤에 한국어 표기 한 칸을 이어 펼친다(한국어 표기가 없으면 그 칸은 {@code NULL}). 종류 칸별 수가 뷰 위에서 바로
   * 쓰고, 묶음 요약은 확정한 줄 위에서 같은 모양으로 펼친다.
   *
   * <p>펼친 행이 검색·표기 수·영어 이름의 공통 재료다. 한국어 칸은 순번이 줄 표기 수보다 크다 — 영어 이름은 줄 표기 칸만 본다. 줄 표기는 비지 않으므로(계약 뷰가
   * 대표 표면으로 채운다) 펼쳐도 줄이 사라지지 않는다.
   */
  private static final String NAME_REVEAL_SURFACES =
      "  FROM contract.v_name_reveal n\n"
          + " CROSS JOIN LATERAL unnest(n.surfaces || ARRAY[n.display_ko])\n"
          + "       WITH ORDINALITY AS s(surface, ordinal)\n"
          + " WHERE n.anime_id = :animeId\n";

  /** 검색 — 표기 하나라도 대소문자 무시로 포함한다. 패턴의 와일드카드는 부르는 쪽이 이스케이프하고, 거름이 없으면 {@code %}다. */
  private static final String NAME_REVEAL_MATCH = "s.surface ILIKE :pattern ESCAPE '\\'";

  /**
   * 공개 회차 묶음 요약의 재료 — 작품 조건 아래 이름 줄을 한 번씩 확정해 둔다(뒤에 줄 조건과 {@link #NAME_REVEAL_GROUP_AGGREGATE}를
   * 잇는다).
   *
   * <p>첫 등장 회차는 계약 뷰가 줄마다 병합 무리를 거슬러 활성 사실을 찾는 산식이라 무겁다. 뷰를 바로 펼쳐 집계하면 표기를 펼친 만큼 줄이 불어나고 집계가 그 열을
   * 여러 자리에서 읽어 같은 산식이 줄마다 여러 번 돈다 — 진격의 거인 규모에서 목록 한 쪽이 그 반복에 시간 대부분을 썼다. 그래서 줄을 먼저 확정하고({@code
   * MATERIALIZED}) 그 위에서 펼친다. 별칭 {@code r}은 이름 줄 뷰, {@code n}은 확정한 줄이다.
   */
  private static final String NAME_REVEAL_ROWS_CTE =
      "WITH n AS MATERIALIZED (\n"
          + "  SELECT r.group_key, r.name_key, r.kind, r.name_role, r.surface, r.surfaces,\n"
          + "         r.display_ko, r.reveal_start, r.pinned, r.last_human_actor, r.last_human_at,\n"
          + "         r.recheck, r.recheck_surfaces, r.recheck_released_reveal_start,\n"
          + "         r.first_appearance_ordinal, r.group_masked_count, r.mask_pending\n"
          + "    FROM contract.v_name_reveal r\n"
          + "   WHERE r.anime_id = :animeId\n";

  /**
   * 공개 회차 묶음 요약 — 확정한 이름 줄을 묶음 키로 모은 한 행. 목록 쪽과 상세 머리가 <strong>같은 조각</strong>을 쓴다(뒤에 {@code GROUP
   * BY}를 잇는다).
   *
   * <ul>
   *   <li>한국어 이름: 레지스트리 줄의 한국어 표기 → 로스터 줄의 표기. 영어 이름: 레지스트리 줄의 표기 → 줄 표기 중 라틴 글자로 시작하는 첫 표기(이름 키
   *       순).
   *   <li>가린 곳 수: 묶음 안 서로 다른 (판, 표기) 쌍의 수 — 묶음 모든 줄에 같은 값이다. 줄별 수를 더하면 로스터 표시명 줄과 레지스트리 줄이 나눠 가진
   *       표기를 한 판에서 두 번 센다.
   *   <li>종류·공개 회차: 상세 순서의 첫 줄 값. 공개 회차 균일 여부는 따로 싣는다.
   *   <li>사람 기록: 가장 늦은 기록의 행위자·시각. 다시 확인: 다시 확인 줄 가운데 이름 키 순 첫 줄의 늘어난 표기·풀린 값.
   * </ul>
   */
  private static final String NAME_REVEAL_GROUP_AGGREGATE =
      ")\n"
          + "SELECT n.group_key AS group_key,\n"
          + "       (array_agg(n.kind ORDER BY "
          + NAME_REVEAL_ROW_ORDER
          + "))[1] AS kind,\n"
          + "       COALESCE((array_agg(n.display_ko ORDER BY n.name_key COLLATE \"C\")\n"
          + "                   FILTER (WHERE n.name_role = 'registry'"
          + " AND n.display_ko IS NOT NULL))[1],\n"
          + "                (array_agg(n.surface ORDER BY n.name_key COLLATE \"C\")\n"
          + "                   FILTER (WHERE n.name_role = 'roster'))[1]) AS name_ko,\n"
          + "       COALESCE((array_agg(n.surface ORDER BY n.name_key COLLATE \"C\")\n"
          + "                   FILTER (WHERE n.name_role = 'registry'))[1],\n"
          + "                (array_agg(s.surface ORDER BY n.name_key COLLATE \"C\", s.ordinal)\n"
          + "                   FILTER (WHERE s.ordinal <= cardinality(n.surfaces)\n"
          + "                             AND s.surface ~ '^[A-Za-z]'))[1]) AS name_en,\n"
          + "       count(DISTINCT s.surface) AS surface_count,\n"
          + "       max(n.group_masked_count) AS masked_count,\n"
          + "       max(n.first_appearance_ordinal) AS first_appearance,\n"
          + "       (array_agg(n.reveal_start ORDER BY "
          + NAME_REVEAL_ROW_ORDER
          + "))[1] AS reveal_start,\n"
          + "       count(DISTINCT COALESCE(n.reveal_start, -1)) = 1 AS reveal_uniform,\n"
          + "       bool_or(n.first_appearance_ordinal IS NOT NULL\n"
          + "               AND (n.reveal_start IS NULL"
          + " OR n.reveal_start > n.first_appearance_ordinal)) AS later_than_first,\n"
          + "       bool_or(n.pinned) AS pinned,\n"
          + "       (array_agg(n.last_human_actor\n"
          + "                  ORDER BY n.last_human_at DESC NULLS LAST,"
          + " n.name_key COLLATE \"C\"))[1] AS last_human_actor,\n"
          + "       max(n.last_human_at) AS last_human_at,\n"
          + "       bool_or(n.recheck) AS recheck,\n"
          + "       (array_agg(array_to_json(n.recheck_surfaces)::text"
          + " ORDER BY n.name_key COLLATE \"C\")\n"
          + "          FILTER (WHERE n.recheck))[1] AS recheck_surfaces,\n"
          + "       (array_agg(n.recheck_released_reveal_start ORDER BY n.name_key COLLATE \"C\")\n"
          + "          FILTER (WHERE n.recheck))[1] AS recheck_released_reveal_start,\n"
          + "       bool_or(n.mask_pending) AS mask_pending\n"
          + "  FROM n\n"
          + " CROSS JOIN LATERAL unnest(n.surfaces || ARRAY[n.display_ko])\n"
          + "       WITH ORDINALITY AS s(surface, ordinal)\n";

  /**
   * 공개 회차 목록 한 쪽 — 줄을 종류로 거르고, 묶음 키로 모으고, 검색어로 묶음을 거른 뒤 고정 순서로 한 쪽만 낸다.
   *
   * <p>순서는 가린 곳이 있는 묶음(가린 곳 수 내림) → 첫 등장보다 늦은 묶음 → 나머지이고, 같은 순위는 정렬 이름(한국어 이름 → 영어 이름 → 묶음 키)의 한국어
   * 정렬 → 묶음 키 바이트 순이다. 종류 거름은 줄 단위다 — 인물 줄과 능력 줄이 한 묶음에 섞이면 고른 종류의 줄만으로 묶음을 세운다.
   *
   * @see #NAME_REVEAL_KIND_COUNT_SELECT
   */
  public static final String NAME_REVEAL_GROUP_PAGE_SELECT =
      "SELECT g.*\n"
          + "  FROM ("
          + NAME_REVEAL_ROWS_CTE
          + "     AND r.kind = ANY(CAST(:kinds AS text[]))\n"
          + NAME_REVEAL_GROUP_AGGREGATE
          + " GROUP BY n.group_key\n"
          + "HAVING bool_or("
          + NAME_REVEAL_MATCH
          + ")) g\n"
          + " ORDER BY (g.masked_count > 0) DESC, g.masked_count DESC, g.later_than_first DESC,\n"
          + "          COALESCE(g.name_ko, g.name_en, g.group_key) COLLATE \"ko-x-icu\",\n"
          + "          g.group_key COLLATE \"C\"\n"
          + " LIMIT :limit OFFSET :offset";

  /**
   * 공개 회차 종류별 묶음 수 — 종류 칸(인물·능력·전투)마다 한 문장에서 센다.
   *
   * <p>목록 쪽과 같은 판정이다. 묶음이 그 종류 칸에 드는 것은 그 종류의 줄 가운데 검색어가 맞는 줄이 있을 때다 — 쪽이 종류로 줄을 거른 뒤 검색어로 묶음을 거르는
   * 것과 같은 답이 된다.
   */
  public static final String NAME_REVEAL_KIND_COUNT_SELECT =
      "SELECT count(*) FILTER (WHERE c.person)::bigint AS person,\n"
          + "       count(*) FILTER (WHERE c.ability_battle)::bigint AS ability_battle\n"
          + "  FROM (SELECT bool_or(n.kind = ANY(CAST(:personKinds AS text[])) AND "
          + NAME_REVEAL_MATCH
          + ") AS person,\n"
          + "               bool_or(n.kind = ANY(CAST(:abilityBattleKinds AS text[])) AND "
          + NAME_REVEAL_MATCH
          + ") AS ability_battle\n"
          + NAME_REVEAL_SURFACES
          + "         GROUP BY n.group_key) c";

  /** 공개 회차 묶음 하나의 요약 — 목록 쪽과 같은 조각을 종류·검색어 없이 묶음 키로 좁힌다. */
  public static final String NAME_REVEAL_GROUP_SUMMARY_SELECT =
      NAME_REVEAL_ROWS_CTE
          + "     AND r.group_key = :groupKey\n"
          + NAME_REVEAL_GROUP_AGGREGATE
          + " GROUP BY n.group_key";

  /** 공개 회차 묶음 하나의 줄 전부 — 상세 순서. 배열 열은 JSON 원문이다. */
  public static final String NAME_REVEAL_GROUP_ROWS_SELECT =
      "SELECT n.name_key AS name_key,\n"
          + "       n.kind AS kind,\n"
          + "       n.name_role AS role,\n"
          + "       n.source AS source,\n"
          + "       array_to_json(n.surfaces)::text AS surfaces,\n"
          + "       n.display_ko AS display_ko,\n"
          + "       n.reveal_start AS reveal_start,\n"
          + "       n.reveal_basis AS basis,\n"
          + "       n.pinned AS pinned,\n"
          + "       n.last_human_actor AS last_human_actor,\n"
          + "       n.last_human_at AS last_human_at,\n"
          + "       n.recheck AS recheck,\n"
          + "       array_to_json(n.recheck_surfaces)::text AS recheck_surfaces,\n"
          + "       n.recheck_released_reveal_start AS recheck_released_reveal_start,\n"
          + "       n.masked_count AS masked_count,\n"
          + "       n.mask_pending AS mask_pending\n"
          + "  FROM contract.v_name_reveal n\n"
          + " WHERE n.anime_id = :animeId AND n.group_key = :groupKey\n"
          + " ORDER BY "
          + NAME_REVEAL_ROW_ORDER;

  /** 공개 회차 변경 기록 한 쪽 — 시각 내림 → 변경 번호 내림. 배열 열은 JSON 원문, 잡 번호는 문자열이다. */
  public static final String NAME_REVEAL_CHANGE_SELECT =
      "SELECT c.change_id AS change_id,\n"
          + "       c.name_key AS name_key,\n"
          + "       c.group_key AS group_key,\n"
          + "       c.kind AS kind,\n"
          + "       c.surface AS surface,\n"
          + "       c.change_kind AS change_kind,\n"
          + "       c.before_reveal_start AS before_reveal_start,\n"
          + "       c.after_reveal_start AS after_reveal_start,\n"
          + "       c.before_basis AS before_basis,\n"
          + "       c.after_basis AS after_basis,\n"
          + "       array_to_json(c.added_surfaces)::text AS added_surfaces,\n"
          + "       c.actor_name AS actor_name,\n"
          + "       c.reason AS reason,\n"
          + "       c.job_id::text AS job_id,\n"
          + "       c.created_at AS created_at\n"
          + "  FROM contract.v_name_reveal_change c\n"
          + " WHERE c.anime_id = :animeId\n"
          + " ORDER BY c.created_at DESC, c.change_id DESC\n";

  /** 공개 회차 변경 기록 수 — 쪽 조회의 짝이 되는 count 쿼리다. */
  public static final String NAME_REVEAL_CHANGE_COUNT =
      "SELECT count(*)::bigint FROM contract.v_name_reveal_change c WHERE c.anime_id = :animeId";

  private ContractViewSql() {}
}
