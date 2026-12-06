package com.yris.cowatch.room.controller.external;

import com.yris.cowatch.room.dto.api.external.request.VisitorRoomsRequest;
import com.yris.cowatch.room.dto.api.external.response.LobbyRoomResponse;
import com.yris.cowatch.room.dto.api.external.response.VisitorRoomsResponse;
import com.yris.cowatch.room.dto.interdomain.query.LobbyPageQuery;
import com.yris.cowatch.room.dto.interdomain.result.LobbyPageResult;
import com.yris.cowatch.room.dto.interdomain.result.LobbyRoomResult;
import com.yris.cowatch.room.service.LobbyProperties;
import com.yris.cowatch.room.service.LobbyService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ExtendedServletRequestDataBinder;

/**
 * 비회원 로비 목록 — 인증이 없다. {@code Authorization} 헤더가 와도 보지 않는다.
 *
 * <p>200 응답은 CDN·브라우저가 짧게 재사용해도 되는 공개 목록이라 {@code max-age}를 싣는다. 오류 응답의 {@code no-store}는 공통 예외
 * 처리기가 싣는다.
 *
 * <p>요청 값은 쿼리 파라미터에서만 받는다. 레코드 바인딩은 같은 이름의 요청 헤더({@code Title}·{@code Cursor} 등)까지 읽는데, 그러면 쿼리 없는
 * URL의 응답이 헤더 값으로 걸러진 채 공개 캐시에 남는다.
 */
@RestController
public class VisitorRoomController {

  private final LobbyService lobby;
  private final CacheControl cacheControl;

  public VisitorRoomController(LobbyService lobby, LobbyProperties properties) {
    this.lobby = lobby;
    this.cacheControl = CacheControl.maxAge(properties.cacheMaxAge()).cachePublic();
  }

  /** 요청 헤더를 바인딩 대상에서 뺀다. */
  @InitBinder
  void ignoreHeaders(WebDataBinder binder) {
    if (binder instanceof ExtendedServletRequestDataBinder servletBinder) {
      servletBinder.setHeaderPredicate(name -> false);
    }
  }

  /** 고른 필터·정렬에서 커서 다음 한 페이지와 작품 후보. */
  @GetMapping("/v1/visitors/rooms")
  public ResponseEntity<VisitorRoomsResponse> list(@Valid VisitorRoomsRequest request) {
    LobbyPageResult page =
        lobby.page(
            new LobbyPageQuery(
                request.sort(),
                request.visibility(),
                request.cowatchTitleId(),
                request.title(),
                request.cursor()));
    return ResponseEntity.ok().cacheControl(cacheControl).body(toResponse(page));
  }

  private static VisitorRoomsResponse toResponse(LobbyPageResult page) {
    return new VisitorRoomsResponse(
        page.items().stream().map(VisitorRoomController::toResponse).toList(),
        new VisitorRoomsResponse.Facets(
            page.animes().stream()
                .map(
                    a ->
                        new VisitorRoomsResponse.Anime(
                            a.cowatchTitleId(), a.animeId(), a.title(), a.roomCount()))
                .toList()),
        page.nextCursor(),
        page.total());
  }

  private static LobbyRoomResponse toResponse(LobbyRoomResult room) {
    return new LobbyRoomResponse(
        room.roomId(),
        room.title(),
        room.status().name(),
        room.visibility().name(),
        room.anime(),
        room.episodeRange(),
        room.nowEpisode(),
        room.host(),
        room.viewerCount(),
        room.createdAt(),
        room.endedAt(),
        room.scheduledStartsAt(),
        room.provider().name());
  }
}
