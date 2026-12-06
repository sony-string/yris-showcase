package com.yris.admin.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * 실패 응답의 카탈로그 — 슬러그가 그대로 ProblemDetail의 {@code type}이 된다.
 *
 * <p>슬러그는 클라이언트의 분기 기준이다. 표시 문구는 여기서 정하지 않는다 — 서버가 내리는 {@code detail}은 진단용 영문이고, 사람이 읽을 한국어는 어드민 웹이
 * 이 슬러그로 매핑해 그린다.
 *
 * <p><strong>403이 없는 것이 계약이다.</strong> 어드민에는 권한 등급이 없어 "인증은 됐으나 권한이 없다"는 상태가 존재하지 않는다. 인가 실패 슬러그를
 * 찾는 후속 스토리는 여기 없다는 사실을 답으로 삼는다.
 */
@RequiredArgsConstructor
public enum ErrorCode {

  /** 요청 바디 스키마 위반. Spring이 자체 처리하는 4xx(메서드 불일치·미디어 타입 불일치)도 이 슬러그로 덮는다. */
  INVALID_REQUEST("invalid-request", HttpStatus.BAD_REQUEST, false),

  /**
   * 로그인 실패 — 아이디 부재와 비밀번호 불일치를 구분하지 않는다.
   *
   * <p>두 분기가 상태코드·슬러그·{@code detail}까지 문자 단위로 같아야 응답이 아이디의 실존 여부를 나르지 않는다.
   *
   * <p>세션을 지우지 않는다 — 로그인 시도가 실패했다고 이미 들고 있던 세션까지 끊을 이유가 없다.
   */
  INVALID_CREDENTIALS("invalid-credentials", HttpStatus.UNAUTHORIZED, false),

  /** 세션 없음·만료·미상 식별자 — 보호 엔드포인트 공통. */
  UNAUTHENTICATED("unauthenticated", HttpStatus.UNAUTHORIZED, true),

  /**
   * 필수 항목 누락. 어느 항목인지는 {@code detail}에 담는다 — 화면이 그 항목 옆에 사유를 붙인다.
   *
   * <p>이 슬러그가 {@code @Valid}가 아니라 service에서 나오는 이유: {@link GlobalExceptionHandler}가 Spring이 만든 4xx의
   * {@code type}을 {@link #INVALID_REQUEST}로 일괄로 덮는다. 검증을 애노테이션에 맡기면 이 카탈로그의 슬러그가 응답에 나오지 않는다.
   */
  MISSING_REQUIRED_FIELD("missing-required-field", HttpStatus.BAD_REQUEST, false),

  /** 위키 진입점에 스킴·경로·공백이 섞였다 — 호스트 단독만 받는다. */
  INVALID_WIKI_ENTRYPOINT("invalid-wiki-entrypoint", HttpStatus.BAD_REQUEST, false),

  /**
   * 조회 파라미터가 형식·허용 범위를 벗어났다 — 페이지 번호·페이지 크기·검색어가 여기로 접힌다.
   *
   * <p>셋을 한 슬러그로 두는 것은 화면이 셋 다 같은 방식으로 다루기 때문이다. 페이지와 크기는 사람이 손으로 고칠 수 있는 값이 아니라 화면이 만들어 보내는 값이고,
   * 검색어 위반은 입력란 옆에 사유를 붙이면 끝난다 — 어긋난 것이 무엇인지는 {@code detail}이 말한다.
   */
  INVALID_QUERY("invalid-query", HttpStatus.BAD_REQUEST, false),

  /** AniList 목록의 원소 형태 위반 또는 같은 (시즌, 미디어 id) 쌍 중복. */
  INVALID_ANILIST_MEDIA_IDS("invalid-anilist-media-ids", HttpStatus.BAD_REQUEST, false),

  /** 삽입곡 원천이 {@code none}인데 삽입곡 블록을 골랐다. */
  MUSIC_SOURCE_BLOCK_CONFLICT("music-source-block-conflict", HttpStatus.BAD_REQUEST, false),

  /** 자막으로 줄거리를 만들기(자막 보충)를 켰는데 자막 수집을 껐다 — 자막이 없으면 그 회차들이 빈 채로 남는다. */
  SUBTITLE_BASIS_REQUIRES_SUBS("subtitle-basis-requires-subs", HttpStatus.BAD_REQUEST, false),

  /** 회차 지정의 회차 번호나 「N화 이후」 시작점이 1 이상 통산 회차가 아니다. */
  INVALID_SUBTITLE_BASIS("invalid-subtitle-basis", HttpStatus.BAD_REQUEST, false),

  /** 그 작품이 없다. */
  ANIME_NOT_FOUND("anime-not-found", HttpStatus.NOT_FOUND, false),

  /**
   * 지목한 대상이 그 목록에 없다 — 잡 발주에서는 «등록 목록에 없는 작품»이다.
   *
   * <p>{@link #ANIME_NOT_FOUND}와 나란히 두는 것은 두 슬러그의 소유자가 다르기 때문이다. 작품 쓰기 계약은 «작품 행이 없다»를 말하고, 잡 발주
   * 계약은 어드민 공통 부재 슬러그를 쓰기로 선확정돼 있다 — 계약이 정한 문자열이 클라이언트 분기 기준이므로 한쪽으로 통합하면 그 분기가 깨진다.
   */
  NOT_FOUND("not-found", HttpStatus.NOT_FOUND, false),

  /**
   * 회차 구간이 역순·비정수·비양수이거나 <strong>시작이 상한을 넘었다</strong>.
   *
   * <p>상한은 «만들어 둔 마지막 회차 + 1»이다. 형식 위반과 상한 초과를 한 슬러그로 두는 것은 화면이 둘을 같은 자리(회차 입력)에 같은 방식으로 표시하기 때문이다
   * — 어긋난 값이 무엇인지는 {@code detail}이 말한다.
   */
  INVALID_EPISODE_RANGE("invalid-episode-range", HttpStatus.BAD_REQUEST, false),

  /**
   * 그 작품으로는 잡을 태울 수 없다 — 철회됐거나 필수 재료(위키 진입점·블록 선택)가 결손이다.
   *
   * <p>정적 부적격만 이 코드다. 활성 잡 보유는 «지금은 안 된다»라 {@link #ACTIVE_JOB_EXISTS}로 갈린다 — 화면이 안내할 다음 행동이 하나는
   * «설정을 고쳐라»이고 하나는 «기다려라»여서 한 슬러그로 뭉치면 그 안내를 만들 수 없다.
   */
  ANIME_INELIGIBLE("anime-ineligible", HttpStatus.CONFLICT, false),

  /**
   * 그 작품에 이미 큐 대기·실행 중인 잡이 있다.
   *
   * <p>작품당 활성 잡 1의 최종 권위는 파이프라인이고 이 거절은 그 앞에 둔 선차단이다. 검증 통과 직후의 경합은 방어하지 않는다 — 늦은 태스크가 파이프라인 불변식에
   * 걸려 스스로 종료된다.
   */
  ACTIVE_JOB_EXISTS("active-job-exists", HttpStatus.CONFLICT, false),

  /**
   * 이미 끝난 잡(성공·실패·취소)에 취소를 걸었다.
   *
   * <p>늦었다는 사실을 그 자리에서 말해 줘야 다음 행동이 안내된다. 끝난 잡에 요청 스탬프를 남기면 아무도 읽지 않는 값이 남고, 화면에는 «취소 요청함»이 영영 반영되지
   * 않은 채로 뜬다.
   */
  JOB_TERMINAL("job-terminal", HttpStatus.CONFLICT, false),

  /**
   * 이미 소화된 명령에 취소를 걸었다.
   *
   * <p>취소는 «아직 집어 가지 않은 명령의 회수»라 소화분에는 통로가 없다. 화면은 이 슬러그로 «되돌리려면 반대 방향 명령을 새로 적재하라»를 안내한다 — 취소와 롤백을
   * 같은 말로 접으면 그 안내를 만들 수 없다.
   */
  COMMAND_CONSUMED("command-consumed", HttpStatus.CONFLICT, false),

  /**
   * 미소화 교정 명령이 걸린 등재에 교정을 다시 적재했다.
   *
   * <p>{@link #COMMAND_CONSUMED}와 반대 자리다 — 저쪽은 «회수할 명령이 없다»이고 이쪽은 «이미 있다»이며, 화면이 안내할 다음 행동도 하나는
   * 재적재이고 하나는 회수다. 덮어쓰기로 접으면 어드민이 앞서 적재해 둔 값이 예고 없이 사라진다.
   */
  CORRECTION_PENDING("correction-pending", HttpStatus.CONFLICT, false),

  /**
   * 미소화 판정 명령이 걸린 자리(곡×플랫폼)에 판정을 다시 적재했다.
   *
   * <p>{@link #CORRECTION_PENDING}과 같은 갈래(«이미 있다 → 다음 행동은 회수»)이되 슬러그가 다른 것은 계약이 정한 문자열이 클라이언트 분기
   * 기준이기 때문이다 — 삽입곡 링크 화면의 안내(자리 잠금·회수 유도)는 이 슬러그로 분기한다(ARCH-FDH-141 §5).
   */
  JUDGMENT_PENDING("judgment-pending", HttpStatus.CONFLICT, false),

  /**
   * 미소화 판정 명령이 걸린 보강 후보에 판정을 다시 적재했다.
   *
   * <p>{@link #CORRECTION_PENDING}·{@link #JUDGMENT_PENDING}과 같은 갈래(«이미 있다 → 다음 행동은 회수»)이되 슬러그를 나눈다
   * — 계약이 정한 문자열이 클라이언트의 분기 기준이라 탭마다 제 슬러그로 분기한다. 보강 후보 카드의 안내(판정 버튼 비활성·취소 유도)가 이 값으로 갈린다.
   *
   * <p>한 후보의 미소화 판정 명령을 하나로 묶는 것은 계약이 아니라 이 서버다. 그 불변식이 있어야 «후보를 지목하는 취소»가 무엇을 거두는지 한 건으로 정해진다.
   *
   * <p>등장인물 결정도 같은 슬러그다 — 같은 대상·같은 계열(묶음·출연 지정·나누기·초상)의 반영 대기 결정이 있으면 이쪽은 <strong>계약</strong>이
   * 거절하고, 그 명령 번호를 확장 속성 {@code pendingCommandId}로 싣는다. 화면은 그 줄을 찾아 취소를 안내한다.
   */
  DECISION_PENDING("decision-pending", HttpStatus.CONFLICT, false),

  /** 외부 작품 식별자가 기존 작품과 겹친다 — 겹친 식별자와 그것을 쓰는 작품을 {@code detail}에 담는다. */
  EXTERNAL_ID_CONFLICT("external-id-conflict", HttpStatus.CONFLICT, false),

  /** 잡 실행 이력이 있어 삭제할 수 없다. */
  ANIME_DELETE_BLOCKED("anime-delete-blocked", HttpStatus.CONFLICT, false),

  /**
   * 그 회차가 없거나 요청한 작품에 속하지 않는다.
   *
   * <p>둘을 한 슬러그로 접는 것은 응답이 «남의 작품의 회차 번호»를 실존 신호로 나르지 않게 하기 위해서다. 화면이 붙일 문면도 하나다 — 그 작품에서 그 회차를 찾을
   * 수 없다.
   */
  EPISODE_NOT_FOUND("episode-not-found", HttpStatus.NOT_FOUND, false),

  /** 작품은 있는데 그 시즌 번호의 시즌이 서빙 축에 없다 — 시즌 시작 번호 저장(SPEC-FDH-371-api). */
  SEASON_NOT_FOUND("season-not-found", HttpStatus.NOT_FOUND, false),

  /**
   * 아직 생성되지 않은 블록을 노출 구성에 넣으려 했다.
   *
   * <p>화면이 미생성 블록을 잠그지만 그것은 표시일 뿐이라, 잠금을 실제로 지는 것은 이 거절이다. 거부된 블록 종류를 확장 필드로 함께 내린다 — 어느 블록이 걸렸는지를
   * {@code detail} 문자열에서 파싱하게 만들지 않는다.
   *
   * <p>{@link #INVALID_REQUEST}와 갈리는 이유: 어휘 밖 블록 종류는 <strong>언제 보내도 틀린</strong> 요청이고, 미생성 블록은
   * 파이프라인이 그것을 만들고 나면 <strong>같은 요청이 통과한다</strong>. 화면이 안내할 다음 행동이 «고쳐라»와 «기다려라»로 갈린다.
   */
  BLOCK_NOT_GENERATED("block-not-generated", HttpStatus.CONFLICT, false),

  /**
   * 서버 선검증을 통과했는데 등록 계약이 <strong>검증 사유로</strong> 거부했다.
   *
   * <p>재시도가 무의미한 실패다 — 서버와 계약의 검증 규칙이 갈렸다는 뜻이다. 확장 필드 {@code animeId}에 발급된 작품 식별자를 실어 화면이 그 미완성 등록을
   * 회수하게 한다. 5xx인 것은 이것이 <strong>사용자 입력의 잘못이 아니라 두 벌로 갈린 규칙의 잘못</strong>이기 때문이다.
   */
  REGISTRATION_CONTRACT_REJECTED(
      "registration-contract-rejected", HttpStatus.INTERNAL_SERVER_ERROR, false),

  /**
   * 등록 계약 호출이 <strong>장애로</strong>(연결·타임아웃) 실패했다.
   *
   * <p>{@code PUT …/registration}에서만 쓴다. {@code POST /v1/anime}는 최소 레코드가 이미 커밋돼 있어 이 코드로 가지 않고
   * {@code 200 + registrationPersisted: false}로 간다.
   */
  REGISTRATION_CONTRACT_UNAVAILABLE(
      "registration-contract-unavailable", HttpStatus.BAD_GATEWAY, false),

  /**
   * 커버 파일이 허용 형식(JPEG·PNG·WebP)이 아니거나 크기 상한을 넘는다.
   *
   * <p>파일 파트 자체가 없으면 이 코드가 아니라 {@link #MISSING_REQUIRED_FIELD}다 — «안 골랐다»와 «고른 것이 못 쓰는 파일이다»는 화면이
   * 붙일 문면이 다르다.
   */
  INVALID_COVER_FILE("invalid-cover-file", HttpStatus.BAD_REQUEST, false),

  /**
   * 커버 업로드 실패.
   *
   * <p><strong>다른 설정 저장을 되돌리지 않는다</strong> — 커버가 등록 설정과 다른 엔드포인트라 애초에 이 실패에 걸리지 않는다. 키도 갱신하지 않으므로
   * 이전 커버가 그대로 살아 있다(PRD NFR-2).
   */
  COVER_UPLOAD_FAILED("cover-upload-failed", HttpStatus.BAD_GATEWAY, false),

  /**
   * 큐레이션 슬러그가 다른 섹션과 겹친다 — 생성과 보관 중 슬러그 변경 양쪽에서 난다.
   *
   * <p>{@link #INVALID_REQUEST}가 아니라 별도 슬러그인 것은 다음 행동이 다르기 때문이다 — 형식 위반은 «고쳐 써라»이고 이것은 «다른 값을
   * 골라라»다. 화면이 슬러그 입력란 옆에 그 안내를 붙인다.
   */
  SLUG_CONFLICT("slug-conflict", HttpStatus.CONFLICT, false),

  /**
   * 게시 중이라 불가한 조작 — 섹션 삭제와 슬러그 변경이 여기로 접힌다.
   *
   * <p>게시 중 키는 불변이어야 소비 측 조회·캐시 키가 흔들리지 않는다. 화면은 이 슬러그로 «보관으로 돌린 뒤 가능하다»를 안내한다.
   */
  SECTION_PUBLISHED("section-published", HttpStatus.CONFLICT, false),

  /**
   * 파이프라인 계약이 <strong>검증 사유로</strong> 거부했다 — 축 밖 회차, 큐에 없는 키 따위다.
   *
   * <p>재시도가 영영 실패하는 갈래라 화면이 «다시 시도»를 권하지 않는다. {@link #UPSTREAM_UNAVAILABLE}과 갈리는 축이 그것 하나다 — 저쪽은
   * «지금 안 된다»라 재시도가 곧 복구다. 둘을 한 슬러그로 두면 어드민이 원인을 모른 채 무한 재시도한다.
   *
   * <p>{@link #REGISTRATION_CONTRACT_REJECTED}와 나란히 두는 것은 그쪽이 5xx이기 때문이다. 등록 경로의 거부는 서버 선검증을 통과하고도
   * 계약이 막은 <strong>두 벌로 갈린 규칙</strong>의 잘못이지만, 이 슬러그는 어드민이 화면에서 고를 수 있는 값(회차 번호·소스 키)이 어긋난 경우라
   * 4xx다.
   */
  CONTRACT_REJECTED("contract-rejected", HttpStatus.CONFLICT, false),

  /**
   * 메타 게시 전이라 서빙 축에 회차 행이 하나도 없다 — 수집분 반영을 열 수 없다.
   *
   * <p>화면은 실행 수단을 아예 내지 않으므로 이 응답이 나오는 자리는 둘뿐이다: 화면을 우회한 호출과, 조회 뒤 상태가 바뀐 경우.
   */
  METADATA_NOT_PUBLISHED("metadata-not-published", HttpStatus.CONFLICT, false),

  /**
   * 계약 호출이나 서빙 DB 접근이 <strong>장애로</strong> 실패했다 — 재시도가 복구다.
   *
   * <p>제목 이중 쓰기의 뒤 단계가 실패한 경우도 여기로 온다. 그때는 앞 단계(파이프라인)가 이미 반영된 뒤라 그 사실을 {@code detail}에 싣는다 — 싣지
   * 않으면 어드민은 아무것도 저장되지 않은 줄 알고, 다시 조회했을 때 값이 갈려 보이는 이유를 알 수 없다.
   */
  UPSTREAM_UNAVAILABLE("upstream-unavailable", HttpStatus.SERVICE_UNAVAILABLE, false),

  /**
   * 메타 게시 전인 작품의 블록 게시 — {@code anime.meta_published_at}이 비어 있다(FR-8 · SC-2).
   *
   * <p>순서가 계약이라 이 검사가 승격 큐 조회보다 <strong>먼저</strong> 온다. 뒤에 두면 대기가 0건인 미적재 작품이 {@link
   * #NOTHING_TO_PUBLISH}로 답해, 화면이 «올릴 게 없다»와 «아직 올릴 수 없다»를 가리지 못한다.
   *
   * <p><strong>{@link #METADATA_NOT_PUBLISHED}와 슬러그가 다르다.</strong> 저쪽은 회차 메타 교정(FDH-139)이 «서빙 축에 회차
   * 행이 하나도 없다»를 말하는 값이고 이쪽은 게시 축이 «적재 시각이 안 찍혔다»를 말하는 값이라, 판정 재료도 화면이 안내할 다음 행동도 다르다. 두 슬러그를 한쪽으로
   * 합치면 그 안내가 섞이므로, 계약이 정한 문자열(ARCH-FDH-146 §5.1)을 그대로 둔다.
   */
  META_NOT_PUBLISHED("meta-not-published", HttpStatus.CONFLICT, false),

  /**
   * 그 경계에 올릴 것이 하나도 없다 — 승격 큐가 0건이다(FR-9).
   *
   * <p>«아직 승인 안 됨»·«전부 이미 나감»·«전부 격리»가 전부 여기로 접힌다. 화면이 그 셋을 가릴 재료는 같은 응답의 게시 표가 이미 갖고 있으므로, 사유를 서버가
   * 다시 나누지 않는다.
   */
  NOTHING_TO_PUBLISH("nothing-to-publish", HttpStatus.CONFLICT, false),

  /**
   * 시즌 정합 검사가 걸렸다 — 통산 회차를 시즌 좌표로 환산할 수 없다(D-3).
   *
   * <p><strong>작품 통째로 거부한다.</strong> 절반만 넣으면 「1~700화만 들어간 작품」이 정상 상태로 존재하는데 화면엔 시각 하나뿐이라 «어디까지 갔나»를
   * 보여 줄 수단이 없다. 걸린 검사 번호와 그 시즌을 {@code detail}에 싣는다 — 시즌을 확보하지 못한 묶음이면 그 자리가 {@code null}이다.
   */
  SEASON_AXIS_UNRESOLVED("season-axis-unresolved", HttpStatus.CONFLICT, false),

  /**
   * 이미 적재된 회차의 통산 번호가 지금 수집분과 어긋난다(D-4).
   *
   * <p>어긋난 채로 더하면 게시본 키의 {@code N}과 서빙 회차가 갈려 <strong>사용자가 다른 회차를 본다</strong>. 서버가 스스로 고치지 않는 이유도
   * 같다 — 기존 행을 밀면 이미 나가 있는 게시본이 통째로 다른 회차를 가리킨다.
   *
   * <p>{@code detail}에 어긋난 회차를 싣지만 해소 경로는 이 스토리가 답하지 않는다. 회차 축 재정렬이 필요하고 그것은 여기 밖이다(ARCH §7).
   */
  ABSOLUTE_NUMBER_CONFLICT("absolute-number-conflict", HttpStatus.CONFLICT, false),

  /**
   * 검수 상태 전이(승인·일괄 승인·검역 해제·승인 취소)의 조건이 안 맞는다 — 일괄은 전량 무효다.
   *
   * <p>걸린 뷰와 조건은 확장 속성 {@code conflicts}({@code [{viewKey, condition}]})에 싣는다. {@code detail}은 사람이
   * 읽는 요약이고, 화면은 슬러그와 확장 속성으로 문구를 가른다 — «원어가 먼저 검증돼야 한다»와 «그사이 상태가 바뀌었다»는 같은 409지만 안내가 다르다.
   *
   * <p>승인 취소에서 «게시본이 이미 나갔다»도 여기로 접힌다. 계약이 게시 중 뷰의 강등 통로를 두지 않아 그 조작은 내림 갈래로 가야 하고, 화면은 조건 {@code
   * published}로 그 안내를 만든다.
   */
  TRANSITION_CONFLICT("transition-conflict", HttpStatus.CONFLICT, false),

  /**
   * 검역이 걸려 있지 않은 뷰에 검역 유지 확인을 걸었다 — 사전 판정과 계약 호출 0행 양쪽이 이 코드다.
   *
   * <p>사전 판정 뒤 그사이 해제된 경합도 같은 사실(«지금은 검역이 없다»)이라 슬러그를 나누지 않는다. 화면은 상세를 다시 받아 최신 신호로 그린다.
   */
  NO_QUARANTINE("no-quarantine", HttpStatus.CONFLICT, false),

  /**
   * 대표 판을 바꿀 수 없다 — 게시 중이거나, 억제 중이거나, 이미 그 판이 대표다.
   *
   * <p>사유 세 갈래는 확장 속성 {@code reason}({@code published}·{@code suppressed}·{@code already-active})으로
   * 가른다. 억제 중은 계약 뷰에 원천 열이 없어 서버가 미리 가리지 못하고 계약 함수의 거절 문면에서 접는다.
   */
  VERSION_SELECT_CONFLICT("version-select-conflict", HttpStatus.CONFLICT, false),

  /**
   * 고치거나 지우려는 원천 사실(또는 그 안의 항목)이 지금 그 자리에 없다 — 사이에 교정·보강으로 바뀌었거나 이미 사라졌다.
   *
   * <p>{@link #NOT_FOUND}와 슬러그를 나누는 것은 화면의 다음 행동이 다르기 때문이다 — 이 응답을 받으면 사실 목록을 다시 받아 지금 값에서 다시 고친다.
   * 고친 항목의 지문이 지금 원소와 다를 때도 여기로 온다(엉뚱한 원소를 고치지 않는다).
   */
  FACT_NOT_FOUND("fact-not-found", HttpStatus.NOT_FOUND, false),

  /**
   * 같은 회차·블록에 같은 접기 키의 사실이 둘 이상이라 어느 것을 고칠지 정할 수 없다.
   *
   * <p>파이프라인 소화기도 이 상태의 회차·항목 단위 명령을 모호로 거절한다 — 적재해 봐야 소화 실패로 남는다. 대상 전체 삭제는 키 전부를 지우므로 열려 있다.
   */
  FACT_AMBIGUOUS("fact-ambiguous", HttpStatus.CONFLICT, false),

  /**
   * 그 필드는 사실 목록에서 고칠 수 없다 — 읽기 전용 사실이거나, 필드 규칙에 없는 필드이거나, 참조·코드 소유 칸이거나, 허용 값 밖의 값이다.
   *
   * <p>형식 위반({@link #INVALID_REQUEST})과 나누는 것은 화면이 그 필드의 폼을 닫아야 하기 때문이다 — 같은 값을 다시 보내도 같은 답이 온다.
   */
  FIELD_NOT_EDITABLE("field-not-editable", HttpStatus.BAD_REQUEST, false),

  /**
   * 지우면 그 배열에 남는 항목이 하한 아래로 내려간다 — 주 항목 배열의 마지막 원소를 항목 단위로 지우려 했다.
   *
   * <p>하한 아래의 사실은 블록 계약을 깨므로 파이프라인이 소화 때 거절한다. 화면은 이 응답으로 «회차 사실 삭제로 지우라»를 안내한다.
   */
  ITEM_REMOVAL_BELOW_BOUND("item-removal-below-bound", HttpStatus.CONFLICT, false),

  /**
   * 「사실만 반영」을 태울 거리가 없다 — 소화를 기다리는 원천 사실 명령이 0건이거나, 성공한 잡이 한 번도 없다.
   *
   * <p>성공 이력이 없으면 사실도 없어 원천 사실 명령이 있을 수 없으므로 두 경우를 한 슬러그로 둔다.
   */
  NO_PENDING_FACT_COMMANDS("no-pending-fact-commands", HttpStatus.CONFLICT, false),

  /**
   * 그 문의가 없다.
   *
   * <p>{@link #NOT_FOUND}를 재사용하지 않는 것은 화면이 슬러그로 문구를 고르기 때문이다 — 문의 상세에서 «작품을 찾을 수 없다»가 뜨면 안내가 어긋난다.
   */
  INQUIRY_NOT_FOUND("inquiry-not-found", HttpStatus.NOT_FOUND, false),

  /**
   * 허용되지 않는 상태 전환 — 다른 어드민이 먼저 잡았거나, 순서를 건너뛰었거나, 남의 담당 문의를 종결하려 했다.
   *
   * <p>확장 필드로 현재 상태와 담당자를 함께 내린다. 화면이 «누가 처리 중인지»를 그 자리에서 보여 주지 못하면 어드민은 목록을 다시 받아 비교해야 한다.
   */
  INQUIRY_STATUS_CONFLICT("inquiry-status-conflict", HttpStatus.CONFLICT, false),

  /**
   * 계약 표면 조회·호출이 <strong>장애로</strong> 실패했다 — 재시도가 복구다.
   *
   * <p>{@link #REGISTRATION_CONTRACT_UNAVAILABLE}을 재사용하지 않는다. 그 슬러그는 문자열 자체가 등록 전용이라, 게시 실패에 붙이면
   * 화면이 «등록이 안 됐다»고 안내한다 — 클라이언트의 분기 기준이 슬러그이므로 뜻이 다른 실패에 같은 문자열을 쓸 수 없다.
   *
   * <p>4xx로 새지 않게 하는 것이 이 코드의 존재 이유이기도 하다. 계약 장애를 그대로 흘리면 전역 어드바이스가 Spring 4xx를 {@link
   * #INVALID_REQUEST}로 덮는 경로에 걸려, 서버 쪽 장애가 «요청이 틀렸다»로 나간다.
   */
  CONTRACT_UNAVAILABLE("contract-unavailable", HttpStatus.BAD_GATEWAY, false),

  // ─────────────── 같이보기 작품·회차 수집(FDH-230, ARCH-FDH-230 §5.1) ───────────────

  /** 없는 같이보기 작품이거나 지운 작품. 지운 작품을 따로 알리지 않는다 — 어드민이 할 수 있는 일이 같다(FR-9). */
  COWATCH_TITLE_NOT_FOUND("cowatch-title-not-found", HttpStatus.NOT_FOUND, false),

  /** 경로의 회차가 그 작품 회차가 아니다 — 남의 작품 회차와 없는 회차를 가르지 않는다. */
  COWATCH_EPISODE_NOT_FOUND("cowatch-episode-not-found", HttpStatus.NOT_FOUND, false),

  /** 같은 TMDB 작품이 이미 있다. 확장 필드 {@code cowatchTitleId}로 화면이 그 작품으로 안내한다. */
  COWATCH_TITLE_EXISTS("cowatch-title-exists", HttpStatus.CONFLICT, false),

  /** 공개 중인 작품은 지울 수 없다(SD-11) — 비공개로 먼저 내리라는 안내다. */
  COWATCH_TITLE_PUBLISHED("cowatch-title-published", HttpStatus.CONFLICT, false),

  /** 다른 회차가 이미 쓰는 넷플릭스 회차, 또는 직접 넣을 칸이 이미 찼다. 어드민이 떼고 넣는다. */
  NETFLIX_EPISODE_IN_USE("netflix-episode-in-use", HttpStatus.CONFLICT, false),

  /** 요청 안에 같은 회차가 두 번이거나, 다른 같이보기 작품이 이미 쓴 우리 회차다(US-4.3·SD-5). */
  EPISODE_LINK_CONFLICT("episode-link-conflict", HttpStatus.CONFLICT, false),

  /** 이 작품에 이미 붙은 넷플릭스 작품을 다시 붙였다. */
  NETFLIX_TITLE_ALREADY_ATTACHED("netflix-title-already-attached", HttpStatus.CONFLICT, false),

  /** 떼려는 넷플릭스 작품이 이 작품에 붙어 있지 않다(SD-26). */
  NETFLIX_TITLE_NOT_ATTACHED("netflix-title-not-attached", HttpStatus.NOT_FOUND, false),

  /**
   * 넷플릭스 입력을 받을 수 없다 — 영화·없는 ID·제공 안 됨·다른 작품의 회차 등. 확장 필드 {@code reason}이 갈래를 가른다(US-3.3·US-3.5).
   *
   * <p>서버가 HTTP로 내는 것은 직접 넣기의 {@code OTHER_TITLE}·{@code NO_ATTACHED_TITLE}뿐이다. 나머지 사유는 어드민 확장이
   * 판정하고, 다시 수집이면 #23의 {@code code}·{@code reason}으로 온다.
   */
  NETFLIX_INPUT_REJECTED("netflix-input-rejected", HttpStatus.UNPROCESSABLE_CONTENT, false),

  // ─────────────── 같이보기 TVING 수집(FDH-409, SPEC-FDH-409-admin §3.4) ───────────────

  /** 다른 회차가 이미 쓰는 TVING 회차, 또는 직접 넣을 칸이 이미 찼다. TVING 쓰기의 링크 표 유일 위반도 여기다. */
  TVING_EPISODE_IN_USE("tving-episode-in-use", HttpStatus.CONFLICT, false),

  /** 이 작품에 이미 붙은 TVING 작품을 다시 붙였다. 확장 필드 {@code tvingTitleId}. */
  TVING_TITLE_ALREADY_ATTACHED("tving-title-already-attached", HttpStatus.CONFLICT, false),

  /** 떼려는 TVING 작품이 이 작품에 붙어 있지 않다. */
  TVING_TITLE_NOT_ATTACHED("tving-title-not-attached", HttpStatus.NOT_FOUND, false),

  /** 붙은 TVING 작품의 판과 다른 판이다(SD-13) — 잠근 뒤에도 본다. 확장 필드 {@code version}은 붙은 판이다. */
  TVING_VERSION_CONFLICT("tving-version-conflict", HttpStatus.CONFLICT, false),

  /**
   * TVING 입력을 받을 수 없다 — 영화, 직접 넣기의 다른 작품 회차·붙은 작품 없음. 확장 필드 {@code reason}·{@code tvingTitleId}.
   *
   * <p>{@code NOT_FOUND}·{@code NOT_EPISODE}는 어드민 확장이 판정하고, 다시 수집이면 T5의 {@code code}·{@code
   * reason}으로 온다.
   */
  TVING_INPUT_REJECTED("tving-input-rejected", HttpStatus.UNPROCESSABLE_CONTENT, false),

  /**
   * TVING 차단·네트워크 실패. 서버는 TVING을 부르지 않으므로 HTTP로 내지 않고 T5의 {@code code}·{@code lastError.code} 값으로만
   * 쓴다.
   */
  TVING_UNAVAILABLE("tving-unavailable", HttpStatus.BAD_GATEWAY, false),

  /** TVING 응답 모양이 바뀌었다. {@link #TVING_UNAVAILABLE}처럼 HTTP로 내지 않는다. */
  TVING_CHANGED("tving-changed", HttpStatus.BAD_GATEWAY, false),

  // ─────────────── 같이보기 쿠팡플레이 수집(cowatch-extension#66, TVING 갈래와 같은 꼴) ───────────────

  /** 다른 회차가 이미 쓰는 쿠팡플레이 회차, 또는 직접 넣을 칸이 이미 찼다. 쿠팡플레이 쓰기의 링크 표 유일 위반도 여기다. */
  COUPANG_PLAY_EPISODE_IN_USE("coupang-play-episode-in-use", HttpStatus.CONFLICT, false),

  /** 이 작품에 이미 붙은 쿠팡플레이 작품을 다시 붙였다. 확장 필드 {@code coupangPlayTitleId}. */
  COUPANG_PLAY_TITLE_ALREADY_ATTACHED(
      "coupang-play-title-already-attached", HttpStatus.CONFLICT, false),

  /** 떼려는 쿠팡플레이 작품이 이 작품에 붙어 있지 않다. */
  COUPANG_PLAY_TITLE_NOT_ATTACHED("coupang-play-title-not-attached", HttpStatus.NOT_FOUND, false),

  /**
   * 쿠팡플레이 입력을 받을 수 없다 — 영화, 직접 넣기의 다른 작품 회차·붙은 작품 없음. 확장 필드 {@code reason}·{@code
   * coupangPlayTitleId}.
   *
   * <p>{@code NOT_FOUND}·{@code NOT_EPISODE}는 어드민 확장이 판정하고, 다시 수집이면 실패 보고의 {@code code}·{@code
   * reason}으로 온다.
   */
  COUPANG_PLAY_INPUT_REJECTED(
      "coupang-play-input-rejected", HttpStatus.UNPROCESSABLE_CONTENT, false),

  /**
   * 쿠팡플레이 차단·네트워크 실패. 서버는 쿠팡플레이를 부르지 않으므로 HTTP로 내지 않고 실패 보고의 {@code code}·{@code lastError.code}
   * 값으로만 쓴다.
   */
  COUPANG_PLAY_UNAVAILABLE("coupang-play-unavailable", HttpStatus.BAD_GATEWAY, false),

  /** 쿠팡플레이 응답 모양이 바뀌었다. {@link #COUPANG_PLAY_UNAVAILABLE}처럼 HTTP로 내지 않는다. */
  COUPANG_PLAY_CHANGED("coupang-play-changed", HttpStatus.BAD_GATEWAY, false),

  /** TMDB 호출 실패. 다시 받기 때 TMDB에서 작품이 없어진 경우도 여기다(US-1.5·US-2.5). */
  TMDB_UNAVAILABLE("tmdb-unavailable", HttpStatus.BAD_GATEWAY, false),

  /**
   * 넷플릭스 차단·네트워크 실패 — 다시 누르면 될 수 있다.
   *
   * <p>서버는 넷플릭스를 부르지 않으므로 HTTP로 내지 않는다. 어드민 확장이 이 코드로 실패하면 화면이 다시 수집 실패 보고(#23)로 올리고, {@code
   * lastError.code} 값으로 남는다(SD-8). 지우지 않는다.
   */
  NETFLIX_UNAVAILABLE("netflix-unavailable", HttpStatus.BAD_GATEWAY, false),

  /**
   * 넷플릭스 페이지 구조가 바뀌었거나 등록 쿼리 ID가 만료됐다(LD-4).
   *
   * <p>{@link #NETFLIX_UNAVAILABLE}과 슬러그를 나누는 것은 다음 행동이 다르기 때문이다 — 저쪽은 「다시 눌러라」, 이쪽은 「운영자가 설정을 바꾸거나
   * 코드를 고쳐야 한다」. 저쪽처럼 HTTP로 내지 않고 #23의 {@code code}·{@code lastError.code} 값으로만 쓴다.
   */
  NETFLIX_CHANGED("netflix-changed", HttpStatus.BAD_GATEWAY, false),

  /**
   * 요청 마감(45초) 초과(LD-1). ALB 유휴 제한(60초)보다 먼저 끊어 「화면은 실패, DB는 저장」을 막는다. HTTP로는 TMDB·Wikidata를 부르는
   * 요청만 내고, 어드민 확장의 수집 시간 초과는 #23의 {@code code}로 온다.
   */
  COLLECT_TIMEOUT("collect-timeout", HttpStatus.GATEWAY_TIMEOUT, false),

  /**
   * 정해질 같이보기 번호가 지우지 않은 다른 회차 번호와 겹친다 — 다시 받기·그룹 정하기·번호 고치기·회차 추가(SD-38). 아무것도 쓰지 않고 {@code
   * last_error}도 남기지 않는다.
   *
   * <p>겹친 번호와 그 번호를 갖거나 받을 회차를 확장 필드 {@code conflicts}에 싣는다 — 화면이 겹친 회차 목록을 그 자리에서 그린다. 어느 쪽이 이기게
   * 하든 어드민이 정한 번호나 TMDB의 새 회차가 조용히 바뀌므로 서버가 풀지 않는다.
   */
  COWATCH_EPISODE_NUMBER_CONFLICT("cowatch-episode-number-conflict", HttpStatus.CONFLICT, false),

  /** 영화 작품에 그룹·번호 고치기·회차 추가·지우기를 걸었다 — 영화는 시즌 1·1화인 회차 하나다(SD-32). */
  COWATCH_TITLE_IS_MOVIE("cowatch-title-is-movie", HttpStatus.CONFLICT, false),

  /** TMDB 회차를 지우려 했다 — 지우기는 직접 추가한 회차만 된다(SD-37). TMDB에서 빠진 회차는 표시만 한다. */
  COWATCH_EPISODE_NOT_DELETABLE("cowatch-episode-not-deletable", HttpStatus.CONFLICT, false),

  /** 고른 그룹이 그 작품의 TMDB 에피소드 그룹이 아니다 — TMDB에 없거나 다른 작품의 그룹이다(LD-19). */
  TMDB_EPISODE_GROUP_NOT_FOUND("tmdb-episode-group-not-found", HttpStatus.NOT_FOUND, false),

  /**
   * 고른 그룹으로 번호를 매길 수 없다 — 특별편과 본편이 섞인 묶음·두 묶음에 든 회차·본편 묶음 없음(LD-18). 확장 필드 {@code reason}이 갈래를 가른다.
   * 다시 받기가 저장된 그룹에서 이걸 만나면 {@code last_error}에도 같은 코드를 남긴다(LD-19).
   */
  TMDB_EPISODE_GROUP_UNUSABLE(
      "tmdb-episode-group-unusable", HttpStatus.UNPROCESSABLE_CONTENT, false),

  // ─────────────── 약관·처리방침 관리(FDH-290, ARCH-FDH-289 §5) ───────────────

  /**
   * 작품을 공개하려는데 한국어·영어 작품 제목 중 비어 있는 것이 있다. 비어 있는 언어는 확장 필드 {@code missingLanguages}에 싣는다.
   *
   * <p>사용자 사이트 작품 목록은 공개 작품의 요청 언어 제목이 비면 목록 전체를 실패시킨다 — 그 원인인 「제목 빈 작품 공개」를 여기서 막는다(작품 게시 스토리 결정
   * SD-14).
   */
  ANIME_TITLE_MISSING("anime-title-missing", HttpStatus.CONFLICT, false),

  /** 그 번호의 작성 중·시행 버전이 모두 없다. 지운 작성본도 여기다 — 화면은 최신 상태를 다시 받는다. */
  POLICY_VERSION_NOT_FOUND("policy-version-not-found", HttpStatus.NOT_FOUND, false),

  /** 그 정책에 작성 중 버전이 이미 있는데 「새 버전」을 눌렀다(SD-3). 화면은 그 작성 중으로 안내한다. */
  POLICY_DRAFT_EXISTS("policy-draft-exists", HttpStatus.CONFLICT, false),

  /**
   * 시행된 번호에 저장·삭제·시행을 걸었다 — 시행된 본문은 잠긴다(SD-1).
   *
   * <p>시행에서는 core 본문과 같은 열린 작성본을 닫은 뒤 이 코드다 — 다시 눌러도 안전한 이유다(LD-2). 확장 필드는 싣지 않는다: 화면은 슬러그로만 가른다.
   */
  POLICY_VERSION_PUBLISHED("policy-version-published", HttpStatus.CONFLICT, false),

  /** 작성본 번호가 core 에 다른 본문으로 이미 있다(LD-2). 작성본은 그대로 남고 화면으로 풀 수 없다 — 운영 SQL 몫이다(SPEC §8). */
  POLICY_VERSION_CONFLICT("policy-version-conflict", HttpStatus.CONFLICT, false),

  /** 저장된 한·영 본문 중 하나가 비어 시행할 수 없다(FR-7). 공백뿐인 본문은 비어 있지 않다. */
  POLICY_BODY_MISSING("policy-body-missing", HttpStatus.CONFLICT, false),

  // ─────────────── 회원 관리(FDH-296, ARCH-FDH-294 §5) ───────────────

  /** 그 {@code uid}의 회원이 없다. 정식 UUID 표기가 아닌 {@code uid}도 여기다 — 화면은 목록 링크만 보인다. */
  MEMBER_NOT_FOUND("member-not-found", HttpStatus.NOT_FOUND, false),

  /** 탈퇴 표시({@code users.deleted_at})가 있는 회원이다(SD-9). 상세·변경 공통이고 열람 기록을 남기지 않는다. */
  MEMBER_WITHDRAWN("member-withdrawn", HttpStatus.NOT_FOUND, false),

  /** 잠근 행의 닉네임·코드가 화면이 본 값과 다르다(SD-8 · LD-3). 같은 요청을 두 번 보내도 둘째는 여기다 — 화면은 다시 불러온다. */
  MEMBER_NICKNAME_CHANGED("member-nickname-changed", HttpStatus.CONFLICT, false),

  /** 새 닉네임이 회원 경로와 같은 형식 규칙을 어겼다(SD-4, PRD-FDH-128 FR-20). 화면은 닉네임 칸 옆에 사유를 붙인다. */
  NICKNAME_INVALID_FORMAT("nickname-invalid-format", HttpStatus.BAD_REQUEST, false),

  // ─────────────── 같이보기 시계 봇(FDH-320, ARCH-FDH-307 §5 ①) ───────────────

  /** 봇 서버(감독)가 그 봇을 모른다 — 지웠거나 봇 서버가 재시작했다. */
  COWATCH_BOT_NOT_FOUND("cowatch-bot-not-found", HttpStatus.NOT_FOUND, false),

  /** 그 계정으로 이미 봇이 있다(SD-3). 봇 추가에서 core 를 부르기 전에 낸다. */
  COWATCH_BOT_ACCOUNT_IN_USE("cowatch-bot-account-in-use", HttpStatus.CONFLICT, false),

  /** 돌고 있는 봇에 실행·지우기를 보냈다(SD-9). */
  COWATCH_BOT_RUNNING("cowatch-bot-running", HttpStatus.CONFLICT, false),

  /** 설정 검사 실패. 확장 칸 {@code field}·{@code reason}이 처음 어긋난 하나를 말한다(SPEC-FDH-307-admin-be §3.2). */
  COWATCH_BOT_SETTINGS_INVALID(
      "cowatch-bot-settings-invalid", HttpStatus.UNPROCESSABLE_CONTENT, false),

  /**
   * 명령 중 봇 서버(감독)를 쓸 수 없다 — 연결 실패·시간 초과·5xx·약속과 다른 응답(LD-4). 조회 셋은 이 오류 대신 200 + {@code
   * botServer.reachable=false}다.
   */
  BOT_SERVER_UNAVAILABLE("bot-server-unavailable", HttpStatus.SERVICE_UNAVAILABLE, false),

  // ─────────────── 닉네임 검토(회원 관리 후속) ───────────────

  /**
   * 그 회원의 닉네임 판정 행이 없거나 회원이 탈퇴했다. 정식 UUID 표기가 아닌 {@code uid}도 여기다.
   *
   * <p>없음과 탈퇴를 가르지 않는다({@link #MEMBER_WITHDRAWN}과 다른 점) — 검토 화면에서 둘 다 «목록에서 사라질 행»이고 어드민이 할 일이 같다.
   */
  NICKNAME_REVIEW_NOT_FOUND("nickname-review-not-found", HttpStatus.NOT_FOUND, false),

  /** 판정 행의 닉네임이 화면이 본 점수 닉네임과 다르다 — 그 사이 회원이 바꿔 다시 판정됐다. 화면은 목록을 다시 받는다. */
  NICKNAME_REVIEW_STALE("nickname-review-stale", HttpStatus.CONFLICT, false),

  // ─────────────── 봇 시스템 계정(FDH-341, ARCH-FDH-336 §5 ①) ───────────────

  /** 그 {@code uid}의 시스템 계정이 없다 — 회원 계정도 여기다. 계정 API 는 지운 계정도 여기다. */
  COWATCH_BOT_ACCOUNT_NOT_FOUND("cowatch-bot-account-not-found", HttpStatus.NOT_FOUND, false),

  /** 지우기: 그 계정을 쓰는 봇이 {@code OPENING}·{@code RUNNING}이다 — 봇을 먼저 중지해야 한다. */
  COWATCH_BOT_ACCOUNT_RUNNING("cowatch-bot-account-running", HttpStatus.CONFLICT, false),

  /**
   * 봇 추가·실행: 지운 시스템 계정이다(US-2.3·US-3.3). 읽은 뒤 지워져 core 첫 RT 가 404 {@code system-account-not-found}인
   * 때도 여기다.
   */
  COWATCH_BOT_ACCOUNT_DELETED(
      "cowatch-bot-account-deleted", HttpStatus.UNPROCESSABLE_CONTENT, false),

  // ─────────────── 같이보기 운영 편성(편성표 계약 v2 「admin-api가 따를 것」) ───────────────

  /** 넣기: 시작 시각이 30분 단위가 아니거나, 지금부터 편성 마감(5분)을 넘게 남지 않았거나, 이번 주(KST 월 00:00~) 밖이다. */
  COWATCH_SCHEDULE_START_INVALID(
      "cowatch-schedule-start-invalid", HttpStatus.UNPROCESSABLE_CONTENT, false),

  /** 넣기: 작품이 없거나 지웠거나 같이보기 비공개다. */
  COWATCH_SCHEDULE_ANIME_UNAVAILABLE(
      "cowatch-schedule-anime-unavailable", HttpStatus.UNPROCESSABLE_CONTENT, false),

  /**
   * 넣기: 회차가 그 작품의 지우지 않은 회차가 아니거나, (시즌, 화) 순으로 시작이 끝보다 뒤거나, 범위 안 회차에 넷플릭스 링크·러닝타임이 없거나, 러닝타임 합이
   * 3시간을 넘는다.
   */
  COWATCH_SCHEDULE_EPISODE_INVALID(
      "cowatch-schedule-episode-invalid", HttpStatus.UNPROCESSABLE_CONTENT, false),

  /** 넣기: 취소 안 된 다른 편성과 시간이 겹친다(표의 배제 제약 23P01). */
  COWATCH_SCHEDULE_SLOT_OVERLAP("cowatch-schedule-slot-overlap", HttpStatus.CONFLICT, false),

  /** 취소: 그런 편성이 없거나 이미 취소됐다. {@code slotId}가 UUID 꼴이 아닌 때도 여기다. */
  COWATCH_SCHEDULE_SLOT_NOT_FOUND("cowatch-schedule-slot-not-found", HttpStatus.NOT_FOUND, false),

  /** 취소: 회원 편성이다 — 어드민은 운영 편성만 취소한다. */
  COWATCH_SCHEDULE_SLOT_NOT_OPERATOR(
      "cowatch-schedule-slot-not-operator", HttpStatus.CONFLICT, false),

  /** 취소: 이미 방이 이어졌거나(끝난 방 포함) 지금이 시작 − 1시간 이후다. 같은 순간 봇이 방을 이어 진 때도 여기다. */
  COWATCH_SCHEDULE_SLOT_OPENED("cowatch-schedule-slot-opened", HttpStatus.CONFLICT, false),

  // ─────────────── 챗봇 기록 조회(FDH-356, ARCH-FDH-356 §5) ───────────────

  /**
   * 챗봇 DB 질의가 연결 실패·3초 초과·SQL 오류(스키마 어긋남 포함)로 끝났다 — 재시도가 복구다.
   *
   * <p>{@link #UPSTREAM_UNAVAILABLE}과 슬러그를 나누는 것은 화면이 그 자리에 «챗봇 기록을 지금 불러올 수 없어요»를 그리기 때문이다. 작품 제목을
   * 붙이는 {@code yris_core} 실패는 여기로 오지 않는다 — 변환은 챗봇 DB를 읽는 repository 한 곳에만 있다.
   */
  CHATBOT_UNAVAILABLE("chatbot-unavailable", HttpStatus.SERVICE_UNAVAILABLE, false),

  // ─────────────── 온라인 애니 티어표 어드민(FDH-398) ───────────────

  /** 작품 풀 항목이 없거나 DELETED다. 삭제는 되돌리지 않으므로 DELETED는 없는 항목과 같다. */
  TIER_ITEM_NOT_FOUND("tier-item-not-found", HttpStatus.NOT_FOUND, false),

  /** 티어표 댓글·답글이 없다 — cowatch-api 사용자 경로와 같은 문자열이다. 지운 댓글은 여기가 아니다(목록에 남고 다시 지우면 200). */
  TIER_COMMENT_NOT_FOUND("tier-comment-not-found", HttpStatus.NOT_FOUND, false),

  /** 티어표가 없다 — cowatch-api 사용자 경로와 같은 문자열이다. */
  TIER_BOARD_NOT_FOUND("tier-board-not-found", HttpStatus.NOT_FOUND, false),

  /** 그 메시지의 채팅 신고가 하나도 없다. 이미 처리한 메시지는 여기가 아니다(다시 처리하면 200). */
  TIER_CHAT_REPORT_NOT_FOUND("tier-chat-report-not-found", HttpStatus.NOT_FOUND, false),

  /**
   * 순서 저장의 작품 목록이 지금 DELETED 아닌 작품 집합과 다르다 — 빠짐·더함·중복.
   *
   * <p>그사이 다른 어드민이 작품을 넣거나 지운 경우다. 화면은 목록을 다시 받아 그 위에서 다시 옮긴다 — 서버가 남은 작품을 어림해 끼우면 어드민이 본 적 없는 순서가
   * 저장된다.
   */
  ORDER_MISMATCH("order-mismatch", HttpStatus.CONFLICT, false),

  // ─────────────── 메인 공지 배너(FDH-391, SPEC-FDH-391 §4) ───────────────

  /** 같이보기 1위 방 배너({@code COWATCH_TOP})는 고치거나 지울 수 없다 — 칸에 넣고 빼기만 한다(SD-1). */
  BANNER_NOT_EDITABLE("banner-not-editable", HttpStatus.CONFLICT, false),

  // ─────────────── 설문 공지 스낵바(core-web #237) ───────────────

  /** 켜려는데 저장된 문구나 이동 주소가 비어 있다 — 켜도 사용자 화면에 보일 것이 없다. 문구·주소를 먼저 저장해야 한다. 끄기는 언제나 된다. */
  NOTICE_SNACKBAR_EMPTY("notice-snackbar-empty", HttpStatus.CONFLICT, false),

  // ─────────────── 공개 회차 ───────────────

  /**
   * 묶음의 지금 줄 집합이나 줄 값(공개 회차·근거)이 화면이 열 때 본 것과 다르다 — 그사이 다른 저장·잡이 끼었다.
   *
   * <p>확장 속성 {@code rows}에 지금 줄을 싣는다. 화면은 수정 칸을 지키고 그 줄로 다시 맞춰 보여 준다 — 상세를 다시 받는 왕복이 없다.
   */
  REVEAL_CONFLICT("reveal-conflict", HttpStatus.CONFLICT, false),

  /** 바꿀 줄이 그 묶음 안에 있지만 공개 회차를 고칠 수 없는 이름이다 — 같은 요청을 다시 보내도 같은 답이다. */
  REVEAL_NOT_EDITABLE("reveal-not-editable", HttpStatus.BAD_REQUEST, false),

  /** 되돌릴 줄이 사람이 고정한 값이 아니다 — 자동값으로 돌아갈 것이 없다. */
  REVEAL_NOT_PINNED("reveal-not-pinned", HttpStatus.CONFLICT, false);

  @Getter private final String slug;

  @Getter private final HttpStatus status;

  private final boolean clearsSession;

  /**
   * 이 실패가 세션 삭제 쿠키를 동반하는가.
   *
   * <p>판단을 카탈로그에 두는 것은 의도다. 응답을 조립하는 쪽에 코드별 분기를 쌓으면 새 코드를 더하는 사람이 그 분기의 존재를 모르고 지나가, 세션을 거부하면서
   * 브라우저에는 죽은 식별자를 남기는 응답이 생긴다.
   */
  public boolean clearsSession() {
    return clearsSession;
  }
}
