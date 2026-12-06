package com.yris.core.common.web;

/**
 * 이 서버가 정의한 요청 헤더 이름.
 *
 * <p>common 에 두는 것은 CORS 허용 목록(공용 설정)과 그 헤더를 읽는 도메인 컨트롤러가 같은 이름을 봐야 하기 때문이다 — 공용 설정은 도메인 패키지를 참조할 수
 * 없다.
 */
public final class YrisHeaders {

  /**
   * 방문자 번호 — 요청 헤더로는 쿠키가 지워진 브라우저가 저장해 둔 번호를 되살리고, 응답 헤더로는 {@link VisitorIdFilter}가 정한 번호를 알린다
   * (ARCH-FDH-12 §5.6).
   *
   * <p>{@code /auth/*}에서는 사건 기록용으로만 읽는다 — 그 경로에는 방문자 번호 쿠키가 실리지 않아(쿠키 경로가 {@code /v1}) 이 헤더가 계정 사건의
   * 번호 출처다. 인증 판단에는 쓰지 않는다.
   */
  public static final String VISITOR_ID = "X-Yris-Visitor-Id";

  /**
   * 사용자가 가이드에 들어온 경로(목록에서 고름·회차 찾기·이전·다음 등), 또는 작품 목록을 부른 화면(랜딩 포스터·문의 양식의 작품 검색). 이용 사건 기록에만 쓴다 —
   * 응답·캐시 키·권한 판단에 쓰지 않는다.
   */
  public static final String ENTRY = "X-Yris-Entry";

  /** 회차 고르기 모달을 연 화면. 이용 사건 기록에만 쓴다. */
  public static final String OPEN_FROM = "X-Yris-Open-From";

  /**
   * 기록 거부 표시 — 값이 {@code 1}이면 이용 사건에 방문자 번호를 싣지 않는다. 웹·확장이 유럽 경제 지역·영국·스위스 시간대에서 싣는다. 브라우저 표준 신호
   * {@code Sec-GPC: 1}도 같게 다룬다.
   */
  public static final String NO_TRACK = "X-Yris-No-Track";

  /**
   * 화면 표시 언어({@code ko}·{@code en}) — 웹이 사용자가 고른 표시 언어를 싣는다. 요청 언어 판정({@link
   * com.yris.core.common.web.language.RequestLanguage})에서 {@code Accept-Language}가 없거나 깨졌을 때의 다음
   * 단계다.
   */
  public static final String DISPLAY_LANGUAGE = "X-Yris-Display-Language";

  /**
   * {@link VisitorIdFilter}가 정한 방문자 번호({@link java.util.UUID})가 담기는 요청 속성 키. 컨트롤러는
   * {@code @RequestAttribute}로 받는다.
   */
  public static final String VISITOR_ID_ATTRIBUTE =
      "com.yris.core.common.web.VisitorIdFilter.visitorId";

  /**
   * 쿠키가 있는데 요청 헤더에 다른 번호가 실려 오면 그 헤더 번호({@link java.util.UUID})가 담기는 요청 속성 키 — 없으면 속성도 없다. 쿠키가 생기기
   * 전에 FE 저장소가 들고 있던 번호(쿠키 발급 전의 비회원 요청 · 쿠키만 지워진 브라우저)이고, 가이드 요청 컨트롤러가 그 번호의 요청을 지금 번호로 넘겨받는다.
   */
  public static final String PREVIOUS_VISITOR_ID_ATTRIBUTE =
      "com.yris.core.common.web.VisitorIdFilter.previousVisitorId";

  /** {@link VisitorIdFilter}가 번호를 얻은 곳({@link VisitorIdSource})이 담기는 요청 속성 키 — 번호 속성과 늘 함께 있다. */
  public static final String VISITOR_SOURCE_ATTRIBUTE =
      "com.yris.core.common.web.VisitorIdFilter.visitorSource";

  private YrisHeaders() {}
}
