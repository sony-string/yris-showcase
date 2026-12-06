package com.yris.core.common.observability;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 이 서버가 남기는 이용 사건의 종류 — 상수 하나가 사건 하나다.
 *
 * <p>사건마다 실을 수 있는 칸과 그 형식을 여기서 못 박는다. 사건 줄은 13개월 보관되고 다른 서버의 같은 사건과 한 표로 합쳐 세므로, 칸 이름과 형식이 어긋나면 집계
 * 표의 열이 깨진다. 선언에 없는 칸은 기록기가 버린다.
 *
 * <p>칸 이름에 회원 번호·IP·User-Agent·검색어·자유 글을 담는 이름({@link #FORBIDDEN_FIELDS})을 쓰지 않는다.
 */
public enum UsageEventType {
  ACCOUNT_SIGN_UP("account", "sign_up", declare(string("provider"))),
  ACCOUNT_LOGIN("account", "login", declare(string("provider"))),
  ACCOUNT_RECONSENT("account", "reconsent", declare()),
  ACCOUNT_SESSION_REFRESH("account", "session_refresh", declare(string("outcome"))),
  ACCOUNT_LOGOUT("account", "logout", declare()),
  ACCOUNT_DELETE("account", "delete", declare()),
  HOME_VIEW("home", "view", declare()),
  LANDING_VIEW("landing", "view", declare(string("lang"))),
  ANIME_LIST_VIEW("anime_list", "view", declare(number("result_count"), string("lang"))),
  ANIME_LIST_SEARCH("anime_list", "search", declare(number("result_count"), string("lang"))),
  EPISODE_PICKER_OPEN("episode_picker", "open", declare(number("anime_id"), string("open_from"))),
  GUIDE_VIEW(
      "guide",
      "view",
      declare(
          number("anime_id"),
          number("season"),
          number("episode"),
          string("outcome"),
          string("entry"))),
  GUIDE_REQUEST("guide", "request", declare(number("anime_id"))),
  GUIDE_REQUEST_CANCEL("guide", "request_cancel", declare(number("anime_id"))),
  ANIME_LIKE("anime", "like", declare(number("anime_id"))),
  ANIME_UNLIKE("anime", "unlike", declare(number("anime_id"))),
  GUIDE_PROGRESS_DECLARE(
      "guide",
      "progress_declare",
      declare(number("anime_id"), number("season"), number("episode"))),
  INQUIRY_SUBMIT("inquiry", "submit", declare(string("category_slug"), string("submitter_type")));

  /** 어느 사건도 선언할 수 없는 칸 이름 — 회원 번호·IP·User-Agent·검색어·글 본문·제목·이메일을 담는 이름이다. */
  public static final Set<String> FORBIDDEN_FIELDS =
      Set.of(
          "user_id",
          "userId",
          "uid",
          "member_id",
          "ip",
          "client_ip",
          "clientIp",
          "user_agent",
          "q",
          "query",
          "search_term",
          "text",
          "body",
          "content",
          "title",
          "email");

  /** 사건별 칸의 형식 — 집계 표의 열 형식과 같다. */
  public enum FieldFormat {
    /** {@link Integer}·{@link Long}만 받는다. */
    NUMBER,
    /** {@link String}·{@link Enum}(소문자 이름)만 받는다. */
    STRING
  }

  private final String action;
  private final String category;
  private final Map<String, FieldFormat> fields;

  UsageEventType(String action, String category, Map<String, FieldFormat> fields) {
    this.action = action;
    this.category = category;
    this.fields = fields;
  }

  public String action() {
    return action;
  }

  public String category() {
    return category;
  }

  /** 사건 줄의 {@code message} 값 — 세 서버가 같은 값을 쓴다. */
  public String message() {
    return action + "." + category;
  }

  /** 이 사건이 싣는 칸과 형식 — 선언 순서대로다. */
  public Map<String, FieldFormat> fields() {
    return fields;
  }

  private static Map<String, FieldFormat> declare(Field... declared) {
    Map<String, FieldFormat> byName = new LinkedHashMap<>();
    for (Field field : declared) {
      byName.put(field.name(), field.format());
    }
    return Collections.unmodifiableMap(byName);
  }

  private static Field number(String name) {
    return new Field(name, FieldFormat.NUMBER);
  }

  private static Field string(String name) {
    return new Field(name, FieldFormat.STRING);
  }

  private record Field(String name, FieldFormat format) {}
}
