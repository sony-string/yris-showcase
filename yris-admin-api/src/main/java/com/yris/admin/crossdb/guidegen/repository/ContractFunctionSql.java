package com.yris.admin.crossdb.guidegen.repository;

import java.util.List;

/**
 * 파이프라인 계약의 <strong>쓰기 함수</strong> 호출문과 그 거부 문면.
 *
 * <p>읽기는 뷰에 붙인 읽기 전용 엔티티지만 쓰기 계약은 함수라 엔티티로 표현되지 않는다 — 호출은 {@code guideGenJdbcClient}가 하고, 그 SQL
 * 문자열은 계약 표면 이름을 담으므로 여기, 즉 크로스 DB 접근 축 안에 산다. 호출하는 쪽이 아는 것은 이 상수의 이름뿐이라, 파이프라인이 함수를 개명해도 고칠 자리가 이
 * 파일 하나다.
 *
 * <p><strong>거부 문면을 함께 두는 이유</strong>: 두 함수는 대상 부재와 상태 위반을 서로 다른 예외로 갈라 던지는데, 그 갈래를 코드가 읽으려면 문면 접두를
 * 알아야 한다. 상태코드로 옮기는 판단은 부르는 쪽이 하되 <strong>문면 자체는 계약의 것</strong>이므로 함수 호출문 옆에 둔다 — 두 자리에 흩어지면 계약이
 * 문면을 고칠 때 한쪽만 낡는다.
 *
 * <p>문면 대조는 <strong>경합 폴백 전용</strong>이다. 정상 경로에서는 부르기 전에 상태를 읽어 4xx로 선차단하고, 여기 매칭이 하는 일은 판정과 호출 사이의
 * 짧은 창에서 상태가 바뀐 경우를 5xx가 아닌 제 사유로 돌려주는 것뿐이다.
 */
public final class ContractFunctionSql {

  /**
   * 실행 중 잡의 취소 요청 적재 — <strong>강제 종료가 아니라 요청</strong>이다.
   *
   * <p>러너가 단위 경계에서 이 요청을 읽고 스스로 멈춘다. 잡 상태 열은 함수가 손대지 않으므로, 접수 직후에도 상태는 여전히 실행 중이다.
   *
   * <p>재요청은 실패가 아니라 성공이다 — 최초 스탬프를 유지한 채 참을 돌려준다(멱등).
   *
   * <p>사유 자리에 타입을 명시하는 것은 그 값이 선택이기 때문이다. 값이 없는 파라미터는 드라이버가 타입 없이 보내고, 그러면 서버가 인자 타입을 정하지 못해 «사유를
   * 적지 않은 정상 취소»가 오류로 끝난다.
   */
  public static final String REQUEST_JOB_CANCEL =
      "SELECT contract.request_job_cancel(:jobId, :actorName, CAST(:reason AS text))";

  /**
   * 미소화 명령의 회수 — 물리 삭제가 아니라 취소 스탬프다.
   *
   * <p>잘못 적재했다는 판단 자체가 감사 대상이라 행은 남고 취소자·시각·사유만 붙는다. 이미 소화된 명령에는 이 통로가 닫힌다 — 그때 회수는 반대 방향 명령을 새로
   * 적재하는 일이다.
   */
  public static final String CANCEL_REVIEW_COMMAND =
      "SELECT contract.cancel_review_command(:commandId, :reason, :actorName)";

  /**
   * 제목 한 칸의 수기 교정 — <strong>즉시 반영</strong>이고 잡을 띄우지 않는다.
   *
   * <p>고친 값에 수기 유래 표지가 찍혀 이후 재수집이 덮지 못한다. 파급(로스터 재유도·재물질화)은 이 호출이 남긴 교정 시각을 다음 증분 잡이 보고 판단한다.
   *
   * <p>회차 번호 자리에 타입을 명시하는 것은 그 값이 작품 제목 교정에서 비기 때문이다 — 값이 없는 파라미터는 드라이버가 타입 없이 보내고, 그러면 서버가 인자 타입을
   * 정하지 못해 정상 호출이 오류로 끝난다({@link #REQUEST_JOB_CANCEL}의 사유 자리와 같은 함정).
   */
  public static final String CORRECT_ANIME_META =
      "SELECT contract.correct_anime_meta("
          + ":animeId, :field, :value, CAST(:episodeOrdinal AS integer), :actorName)";

  /**
   * 검수 명령 적재 — 소스 매핑 확정·표기 교정·곡 링크 판정·블록 검수 명령이 전부 이 한 통로다.
   *
   * <p>즉시 집행이 아니다. 적재된 명령을 다음 증분 잡이 명령 소화 모드로 읽어 처리한다.
   *
   * <p>여섯째 자리가 수리 지침이다 — 블록 재생성·재번역만 값을 실을 수 있고, 값 교정 계열에 실으면 계약이 적재를 거부한다. 지침을 쓰지 않는 호출부는 그 자리에
   * {@code null}을 넣는다. 사유·지침 자리에 타입을 명시하는 것은 두 값이 선택이기 때문이다({@link #REQUEST_JOB_CANCEL}의 사유 자리와 같은
   * 함정).
   */
  public static final String ENQUEUE_REVIEW_COMMAND =
      "SELECT contract.enqueue_review_command("
          + ":commandType, CAST(:targetKey AS jsonb), CAST(:correction AS jsonb),"
          + " CAST(:reason AS text), :actorName, CAST(:instruction AS text))";

  /**
   * 글로서리 등재 철회 — <strong>즉시 반영</strong>이고 명령 큐를 거치지 않는다.
   *
   * <p>행을 지우지 않고 철회 스탬프만 찍는다. 지우면 파이프라인의 완결도 판정이 그 엔티티를 미달로 보고 같은 표기를 다시 산출해, 물린 표기가 매 잡 되살아난다. 기계
   * 재산출은 철회를 풀지 못하고 해제는 표기 교정(= 재등재) 하나뿐이다.
   *
   * <p>재철회는 실패가 아니라 성공이다 — 최초 스탬프를 유지한 채 참을 돌려준다(멱등).
   *
   * <p>사유 자리에 타입을 명시하는 것은 그 값이 선택이기 때문이다 — 근거는 {@link #REQUEST_JOB_CANCEL}의 사유 자리와 같다.
   */
  public static final String WITHDRAW_GLOSSARY_ENTRY =
      "SELECT contract.withdraw_glossary_entry("
          + ":animeId, :entityId, :actorName, CAST(:reason AS text))";

  /**
   * 비인물 수기 사전 등재·교정 — <strong>즉시 반영</strong>이다.
   *
   * <p>저장 키가 (작품, 정규화 표면)이라 신규 등재·교정·철회 해제가 <strong>모두 이 한 호출</strong>이다. 대상이 있는지로 갈리는 분기를 두지 않는 것이
   * 계약의 설계이므로, 부르는 쪽도 «없으면 오류»를 만들지 않는다.
   */
  public static final String REGISTER_MANUAL_TERM =
      "SELECT contract.register_manual_term(:animeId, :surfaceEn, :displayKo, :actorName)";

  /**
   * 수기 사전 등재 철회 — 사전이 그 표면을 아예 다루지 않게 한다.
   *
   * <p>표기를 고치는 문제가 아니라 등재 자체가 잘못인 갈래다. 행은 남고 누가 언제 왜 물렀나가 붙으며, 해제는 같은 표면의 재등재({@link
   * #REGISTER_MANUAL_TERM}) 하나뿐이다.
   *
   * <p>미등재 표면은 계약이 거부한다 — 없는 등재에 「철회했다」를 돌려주면 어드민이 오타로 친 표면에도 성공을 받는다.
   */
  public static final String WITHDRAW_MANUAL_TERM =
      "SELECT contract.withdraw_manual_term("
          + ":animeId, :surfaceEn, :actorName, CAST(:reason AS text))";

  /**
   * 삽입곡 수기 등재·교정 — <strong>즉시 반영</strong>이고 명령 큐를 거치지 않는다.
   *
   * <p>저장 키가 (작품, 곡명)이라 등록 실패 항목 수정·기존 곡 교정·직접 등록이 <strong>모두 이 한 호출</strong>이다. 회차 범위 문자열의 형태 검증은
   * 이 함수가 진다 — 파이썬 파서와 동일 결과를 강제하는 계약 SQL이 최종 검증이고, 부르는 쪽이 형태 규칙을 옮겨 적으면 두 벌이 되어 조용히
   * 갈린다(ARCH-FDH-141 §6 LD-4).
   */
  public static final String REGISTER_SONG =
      "SELECT contract.register_song("
          + ":animeId, :title, :artist, :kind, :episodeRange, :actorName)";

  /**
   * 곡 링크 수동 재확인 기록 — <strong>즉시 반영</strong>이고 명령 큐를 거치지 않는다(재확인은 소화할 파급이 없다 — ARCH-FDH-141 §6
   * LD-6).
   *
   * <p>재설정 일수는 부르는 쪽이 링크의 플랫폼으로 정해 넘긴다 — 플랫폼별 임계의 정본은 파이프라인 잡 설정이고, 계약은 약관 상한(1~30일, FDH-9 장부
   * SD-6)만 거부한다.
   */
  public static final String RECORD_SONG_LINK_VERIFICATION =
      "SELECT contract.record_song_link_verification(:linkId, :verifyDays, :actorName)";

  /**
   * 자막 파일 주소 직접 매핑 — <strong>즉시 쓰기</strong>이고 명령 큐를 거치지 않는다.
   *
   * <p>업서트 키는 (작품, 소스, 소스 키)다. 소스 키 자리에 타입을 명시하지 않는 것은 게이트웨이가 <strong>항상 회차 고정 값</strong>을 채우기
   * 때문이다(ARCH §6 D-8) — 생략하면 주소 자체가 키가 되어 같은 회차의 재매핑이 행을 갈아 끼우지 못하고 매번 새 행이 쌓인다.
   *
   * <p>주소 자리에 타입을 명시하는 것은 그 값이 화면 입력이라 빌 수 있기 때문이다 — 값이 없는 파라미터는 드라이버가 타입 없이 보내고, 그러면 서버가 인자 타입을
   * 정하지 못해 계약의 «주소가 비었다» 거부 대신 타입 오류가 난다({@link #REQUEST_JOB_CANCEL}의 사유 자리와 같은 함정).
   *
   * <p>성공 시 그 회차의 <strong>미확정</strong> 부재 후보가 함께 걷힌다. 사람이 확정한 부재는 건드리지 않는다 — 계약이 의도적으로 안 걷는다.
   */
  public static final String MAP_SUBTITLE_FILE =
      "SELECT contract.map_subtitle_file("
          + ":animeId, :episodeOrdinal, CAST(:fileUrl AS text), :sourceKey, :actorName)";

  /**
   * 뷰 상태 전이 — 작품 게시가 부르는 갈래는 {@code published} 하나다.
   *
   * <p>전이 대상을 <strong>JSON 배열</strong>로 받는다. 게시 실행은 그 배열에 키를 <strong>하나만</strong> 담아 아이템마다 따로 부른다 —
   * 실패 경계가 아이템과 1:1이 되어 어느 아이템이 왜 안 됐는지가 정확해지기 때문이다(SPEC §8 5항). 배열로 한 번에 불러도 결과는 같다: 전량 롤백이 {@code
   * approved} 갈래에만 걸리고 {@code published} 갈래는 전이한 것만 돌려주므로, 부분 성공이 어느 쪽이든 성립한다.
   *
   * <p><strong>반환이 빈 집합인 것이 실패다.</strong> 함수는 활성 판 ∧ {@code approved} ∧ 억제 없음을 다시 확인하고 그 조건을 통과한 키만
   * 돌려준다 — 큐를 읽은 뒤 내림이나 판 교체가 끼어들면 여기서 0행이 된다. 예외가 아니라 «아무것도 안 했다»로 오므로, 부르는 쪽이 행 수를 세지 않으면 실패가 조용히
   * 성공으로 기록된다.
   *
   * <p>사유 자리에 타입을 명시하는 것은 그 값이 선택이기 때문이다({@link #REQUEST_JOB_CANCEL}의 사유 자리와 같은 함정 — 값이 없는 파라미터는
   * 드라이버가 타입 없이 보내고, 그러면 서버가 인자 타입을 정하지 못해 정상 호출이 오류로 끝난다).
   */
  public static final String PROMOTE_VIEWS =
      "SELECT count(*) FROM contract.promote_views("
          + "CAST(:viewKeys AS jsonb), :targetStatus, :actorName, CAST(:reason AS text))";

  /**
   * 검역 유지 확인 — 상태를 옮기지 않고 확인자·시각 스탬프만 찍는다.
   *
   * <p>재확인은 실패가 아니라 덮어쓰기다 — 마지막 확인이 곧 유효한 확인이고, 계약은 최초 스탬프를 지키지 않는다. 대상은 활성 판이면서 전방 누출 검역 신호가 선
   * 행뿐이라, 검역이 없거나 그사이 풀린 뷰는 예외가 아니라 <strong>0행</strong>으로 빠진다 — 부르는 쪽이 행 수를 세어야 «확인했다»가 거짓으로 기록되지
   * 않는다.
   *
   * <p>사유 자리가 없다. 계약 함수의 인자가 둘뿐이다.
   */
  public static final String CONFIRM_QUARANTINE_HOLD =
      "SELECT count(*) FROM contract.confirm_quarantine_hold(CAST(:viewKeys AS jsonb), :actorName)";

  /**
   * 검수 판 선택 — 활성 포인터만 옮기고 어느 판의 상태도 바꾸지 않는다.
   *
   * <p>되돌리기와 갈라 둔 통로다. 게시를 거친 적 없는 판도 고를 수 있는 대신, 활성 판이 게시 중인 뷰에서는 거절된다 — 포인터를 떼는 순간 사용자에게 열려 있던
   * 회차가 닫히기 때문이다. 거절은 전부 예외 문면이고 0행 거부가 없다. 문면 접두는 아래 상수로 대조한다.
   *
   * <p>사유 자리에 타입을 명시하는 것은 그 값이 선택이기 때문이다({@link #REQUEST_JOB_CANCEL}의 사유 자리와 같은 함정).
   */
  public static final String SELECT_VIEW_VERSION =
      "SELECT contract.select_view_version("
          + "CAST(:viewKey AS jsonb), :targetVersion, :actorName, CAST(:reason AS text))";

  /**
   * 공개 회차 미리보기 — 저장과 같은 검사·같은 대상 뷰 계산을 돌리고 아무것도 쓰지 않는다.
   *
   * <p>결과는 JSONB 하나다. 열을 문자열로 받아 부르는 쪽이 트리로 푼다 — JSONB 결과를 드라이버 타입으로 받는 선례가 없고, 문자열이면 계약이 키를 더해도 받는
   * 쪽이 깨지지 않는다.
   */
  public static final String PREVIEW_NAME_REVEAL =
      "SELECT contract.preview_name_reveal(:animeId, :groupKey, CAST(:rows AS jsonb))::text";

  /**
   * 공개 회차 저장 — 묶음 줄을 잠그고, 열 때 본 값과 비교하고, 바꿀 줄과 변경 기록·다시 만들 뷰 기록을 한 번에 쓴다.
   *
   * <p>행위자·사유 자리에 타입을 명시하는 것은 계약 함수가 그 둘을 기본값 있는 인자로 두기 때문이다 — 타입 없이 보내면 서버가 인자 타입을 정하지 못한다({@link
   * #REQUEST_JOB_CANCEL}의 사유 자리와 같은 함정).
   */
  public static final String SAVE_NAME_REVEAL =
      "SELECT contract.save_name_reveal("
          + ":animeId, :groupKey, CAST(:rows AS jsonb),"
          + " CAST(:actorName AS text), CAST(:reason AS text))::text";

  /**
   * 자동값 되돌리기 — 고른 고정 줄의 근거만 비운다(값은 그대로, 다시 만들 뷰 기록도 그대로). 타입 명시의 근거는 {@link #SAVE_NAME_REVEAL}과 같다.
   */
  public static final String REVERT_NAME_REVEAL =
      "SELECT contract.revert_name_reveal("
          + ":animeId, :groupKey, CAST(:rows AS jsonb),"
          + " CAST(:actorName AS text), CAST(:reason AS text))::text";

  /** 공개 회차 거절 머리말 — 입력 형식·사유·행위자 빈칸·같은 줄 두 번·바꿀 줄 없음. */
  public static final String REVEAL_INVALID_MESSAGE = "reveal-invalid:";

  /** 공개 회차 거절 머리말 — 바꿀 줄이 그 묶음 안에 있는데 고칠 수 없는 이름이다. */
  public static final String REVEAL_NOT_EDITABLE_MESSAGE = "reveal-not-editable:";

  /** 공개 회차 거절 머리말 — 묶음의 지금 줄 집합이나 줄 값이 열 때 본 것과 다르다. */
  public static final String REVEAL_CONFLICT_MESSAGE = "reveal-conflict:";

  /** 공개 회차 거절 머리말 — 되돌릴 줄이 사람이 고정한 값이 아니다. */
  public static final String REVEAL_NOT_PINNED_MESSAGE = "reveal-not-pinned:";

  /** 전이 목표 — 게시 마킹. 작품 게시가 일으키는 유일한 상태 전이다. */
  public static final String STATUS_PUBLISHED = "published";

  /** 전이 목표 — 승인(일괄 포함). 계약이 전량 원자로 묶는 유일한 갈래다. */
  public static final String STATUS_APPROVED = "approved";

  /** 전이 목표 — 검역 해제. 게이트 통과 재확인은 계약 함수 몫이다. */
  public static final String STATUS_VALIDATED = "validated";

  /** 전이 목표 — 반려 강등(승인 취소). */
  public static final String STATUS_DRAFT = "draft";

  /** 블록 재생성 명령의 유형 슬러그 — 수리 지침을 실을 수 있다. */
  public static final String BLOCK_REGEN = "block_regen";

  /** 값 교정 명령의 유형 슬러그 — 교정값이 필수이고 수리 지침은 금지다. */
  public static final String DELTA_CORRECT = "delta_correct";

  /** 재번역 명령의 유형 슬러그 — 수리 지침을 실을 수 있다. */
  public static final String RETRANSLATE = "retranslate";

  /** 소스 매핑 확정 명령의 유형 슬러그 — 자막 축(엔트리·파일 2값)과 다른 유형이다. */
  public static final String SOURCE_MAPPING_CORRECT = "source_mapping_correct";

  /**
   * 곡 링크 승인·수기 입력 명령의 유형 슬러그.
   *
   * <p>대상 키가 두 갈래다 — 후보 승인은 {@code {link_id}}(교정값 금지), 수기 신규는 {@code {anime_id, song_key,
   * platform}}(교정값 {@code {url}} 필수). 형태 강제는 계약 적재 함수가 진다.
   */
  public static final String SONG_LINK_CONFIRM = "song_link_confirm";

  /** 곡 링크 기각 명령의 유형 슬러그 — 대상 키는 {@code {link_id}} 하나뿐이고 교정값이 없다. */
  public static final String SONG_LINK_REJECT = "song_link_reject";

  /** 표기 교정 명령의 유형 슬러그 — 이 명령만 즉시 반영이 아니라 다음 증분 잡이 소화한다. */
  public static final String GLOSSARY_CORRECT = "glossary_correct";

  /**
   * 보강 후보 승격 명령의 유형 슬러그 — 대상 키는 {@code {candidate_id}} 하나뿐이다.
   *
   * <p>교정값을 갖지 않는다(계약이 {@code NULL}을 강제한다) — 후보 내용은 이미 후보 행에 있고 명령은 채택 판정만 담는다. 수리 지침도 재생성형 전용이라 이
   * 유형에는 자리가 없다. 그래서 부르는 쪽이 그 두 값을 받을 칸을 만들면 <strong>거부될 값을 받는 통로</strong>가 된다.
   */
  public static final String ENRICH_PROMOTE = "enrich_promote";

  /** 보강 후보 반려 명령의 유형 슬러그 — 대상 키·교정값 규칙은 {@link #ENRICH_PROMOTE}와 같다. */
  public static final String ENRICH_REJECT = "enrich_reject";

  /** 등장인물 결정 — 묶기. 대상 키 {@code {entity_id}}, 교정값 {@code {into}}. */
  public static final String ENTITY_MERGE = "entity_merge";

  /** 등장인물 결정 — 묶음 풀기. 대상 키 {@code {entity_id}}, 교정값 없음. */
  public static final String ENTITY_UNMERGE = "entity_unmerge";

  /** 등장인물 결정 — 출연 목록 지정. 대상 키 {@code {entity_id}}, 교정값 {@code {cast_id}}(번호 또는 {@code none}). */
  public static final String CAST_DESIGNATE = "cast_designate";

  /** 등장인물 결정 — 출연 목록 지정 해제. 대상 키 {@code {entity_id}}, 교정값 없음. */
  public static final String CAST_DESIGNATE_CLEAR = "cast_designate_clear";

  /**
   * 등장인물 결정 — 회차 기준 나누기. 대상 키 {@code {entity_id}}(나눌 엔티티), 교정값 {@code {from_episode}}(2 이상 정수 — 이
   * 회차부터 그 엔티티 이름이 새 인물로 간다).
   */
  public static final String ENTITY_SPLIT = "entity_split";

  /** 등장인물 결정 — 나누기 해제. 대상 키 {@code {entity_id}}(나뉜 엔티티), 교정값 없음. */
  public static final String ENTITY_SPLIT_CLEAR = "entity_split_clear";

  /**
   * 등장인물 결정 — 초상 공개 회차. 대상 키 {@code {anime_id, cast_id}}, 교정값 {@code {reveal_from}} 또는 {@code
   * {hidden: true}} 중 하나.
   */
  public static final String PORTRAIT_REVEAL = "portrait_reveal";

  /** 등장인물 결정 — 초상 공개 회차 해제. 대상 키 {@code {anime_id, cast_id}}, 교정값 없음. */
  public static final String PORTRAIT_REVEAL_CLEAR = "portrait_reveal_clear";

  /**
   * 등장인물 결정 8종 — 이 유형들만 적재·취소가 사유를 요구하고, 거절 문면이 아래 머리말 셋으로 시작한다.
   *
   * <p>앞 여섯은 대상이 인물 엔티티이고 뒤 둘은 출연 목록의 AniList 캐릭터 번호다.
   */
  public static final List<String> CHARACTER_DECISION_TYPES =
      List.of(
          ENTITY_MERGE,
          ENTITY_UNMERGE,
          CAST_DESIGNATE,
          CAST_DESIGNATE_CLEAR,
          ENTITY_SPLIT,
          ENTITY_SPLIT_CLEAR,
          PORTRAIT_REVEAL,
          PORTRAIT_REVEAL_CLEAR);

  /** 등장인물 결정 거절 머리말 — 키·값·사유의 형태가 틀렸다. 고쳐 보내면 되는 요청이다. */
  public static final String CHARACTER_SHAPE_VIOLATION_MESSAGE = "등장인물 결정 형태 위반: ";

  /** 등장인물 결정 거절 머리말 — 같은 대상·같은 계열의 반영 대기 결정이 있다. 머리말 뒤가 그 명령 번호다. */
  public static final String CHARACTER_DECISION_PENDING_MESSAGE = "등장인물 결정 대기 중: ";

  /** 등장인물 결정 거절 머리말 — 지금 상태로는 할 수 없다(순환·가면↔본명·대표 아님·지정 없는 해제·이미 나뉜 엔티티·이미 반영된 결정의 취소 등). */
  public static final String CHARACTER_DECISION_REJECTED_MESSAGE = "등장인물 결정 거부: ";

  /**
   * 표기 교정이 지목하는 언어 — 한국어 고정이다.
   *
   * <p>계약의 대상 키가 언어를 받지만 이 화면의 매칭 방향이 영어 표기에서 한국어 표기 한 방향이라 고를 값이 없다. 화면이 보내게 두면 계약이 허용하는 다른 값이 실릴
   * 수 있고, 그 명령은 소화될 자리가 없다.
   */
  public static final String LANG_KO = "ko";

  /** 교정 대상 칸 — 작품 한국어 제목. 계약이 제목 교정으로 받는 작품 축 값은 이것 하나뿐이다. */
  public static final String FIELD_TITLE_KO = "title_ko";

  /** 교정 대상 칸 — 회차 한국어 제목. */
  public static final String FIELD_EPISODE_TITLE_KO = "episode_title_ko";

  /** 교정 대상 칸 — 회차 영어 제목. */
  public static final String FIELD_EPISODE_TITLE_EN = "episode_title_en";

  /** 거부 문면 — 그 번호의 잡이 없다. */
  public static final String JOB_MISSING_MESSAGE = "취소 요청 대상 잡이 없다";

  /** 거부 문면 — 이미 끝난 잡이라 요청을 남겨도 아무도 읽지 않는다. */
  public static final String JOB_TERMINAL_MESSAGE = "종단 잡은 취소 대상이 아니다";

  /** 거부 문면 — 그 번호의 명령이 없다. */
  public static final String COMMAND_MISSING_MESSAGE = "취소 대상 명령이 없다";

  /** 거부 문면 — 이미 소화된 명령이라 회수는 역방향 적재의 몫이다. */
  public static final String COMMAND_CONSUMED_MESSAGE = "이미 소화된 명령은 취소 대상이 아니다";

  /** 거부 문면 — 번역 뷰 승인에서 원어(EN) 형제가 승인 가능 계열이 아니다. 문면 끝에 걸린 키({@code 작품:경계:블록})가 쉼표로 이어진다. */
  public static final String COMPANION_APPROVAL_BLOCKED_MESSAGE = "동반 승인 불가";

  /** 거부 문면 — 판을 고를 뷰가 산출된 적 없다. */
  public static final String VIEW_MISSING_MESSAGE = "판을 고를 뷰가 없다";

  /** 거부 문면 — 그 번호의 판이 없다. */
  public static final String VERSION_MISSING_MESSAGE = "그런 판이 없다";

  /** 거부 문면 — 활성 판이 게시 중이라 포인터를 뗄 수 없다. */
  public static final String VIEW_PUBLISHED_MESSAGE = "게시 중인 뷰는";

  /** 거부 문면 — 억제 중인 뷰라 포인터를 옮길 수 없다. 억제 여부는 계약 뷰에 열이 없어 이 문면이 유일한 판정 재료다. */
  public static final String VIEW_SUPPRESSED_MESSAGE = "억제 중인 뷰는";

  /** 거부 문면 — 이미 활성인 판을 다시 골랐다. */
  public static final String VERSION_ALREADY_ACTIVE_MESSAGE = "이미 활성인 판은";

  /** 거부 문면 조각 — 대상 키의 언어·블록 종류가 계약 어휘 밖이다. 문면 앞머리는 함수마다 달라 조각으로 대조한다. */
  public static final String ENUM_VIOLATION_MESSAGE = "enum 위반";

  /** 거부 문면 조각 — 대상 키·교정값의 필수 항목이 비었다. */
  public static final String REQUIRED_FIELD_MESSAGE = " 필수";

  /** 거부 문면 — 명령 유형이 계약 어휘 밖이다. */
  public static final String COMMAND_TYPE_INVALID_MESSAGE = "command_type 무효";

  /** 거부 문면 — 원천 사실 교정값의 키 모양이 계약 형태 검사에 걸렸다(모르는 키·삭제 단위 조합·지문 모양·재개전 접미 키 등). */
  public static final String DELTA_SHAPE_VIOLATION_MESSAGE = "delta_correct 형태 위반:";

  /** 거부 문면 — 행위자 이름이 비었다. 행위자는 인증 컨텍스트가 보장하므로 이 거절은 서버 결함이다. */
  public static final String ACTOR_REQUIRED_MESSAGE = "행위자 이름은 필수다";

  private ContractFunctionSql() {}
}
