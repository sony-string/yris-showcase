package com.yris.cowatch.room.controller.external;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.profile.GuestArrivals;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.security.AuthenticatedUser;
import com.yris.cowatch.common.security.GuestRequester;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.room.dto.api.external.request.CreateRoomRequest;
import com.yris.cowatch.room.dto.api.external.request.JoinRoomRequest;
import com.yris.cowatch.room.dto.api.external.request.KickRequest;
import com.yris.cowatch.room.dto.api.external.response.ParticipationsResponse;
import com.yris.cowatch.room.dto.api.external.response.RoomResponse;
import com.yris.cowatch.room.dto.interdomain.command.CreateRoomCommand;
import com.yris.cowatch.room.service.GuestJoin;
import com.yris.cowatch.room.service.KickService;
import com.yris.cowatch.room.service.RoomCommandService;
import com.yris.cowatch.room.service.RoomQueryService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 방 생성·입장·강퇴·단건·내 참여 — 모두 토큰이 필요하다. 방 생성만 회원 전용이고 나머지는 비회원도 쓴다. */
@RestController
public class RoomController {

  private final RoomCommandService commands;
  private final RoomQueryService queries;
  private final KickService kicks;
  private final GuestArrivals guestArrivals;

  public RoomController(
      RoomCommandService commands,
      RoomQueryService queries,
      KickService kicks,
      GuestArrivals guestArrivals) {
    this.commands = commands;
    this.queries = queries;
    this.kicks = kicks;
    this.guestArrivals = guestArrivals;
  }

  /**
   * 공개방을 만든다 — 생성자가 방장이자 참여자다. 비회원은 403 {@code member-required}다. {@code usage}는 요청 헤더에서 읽은 이용 사건
   * 기록 문맥이다.
   */
  @PostMapping("/v1/rooms")
  public RoomResponse create(
      @AuthenticatedUser(guestAllowed = false) UUID userId,
      @Valid @RequestBody CreateRoomRequest request,
      UsageContext usage) {
    return RoomResponse.of(
        commands.create(
            new CreateRoomCommand(
                userId,
                request.title(),
                RoomVisibility.valueOf(request.visibility()),
                request.cowatchTitleId(),
                request.episodeRange().startCowatchEpisodeId(),
                request.episodeRange().endCowatchEpisodeId(),
                request.joinCode(),
                usage,
                request.scheduleSlotId(),
                OttProvider.orNetflix(request.provider()))));
  }

  /**
   * 입장 — 이미 참여자면 그대로 통과한다(멱등). 비번방 비참여자는 입장 코드가 필요하다.
   *
   * <p>비회원이면 판정 전에 이름을 명부에 남기고 운영 기록 한 줄을 쓰며, 입장 코드 시도는 사용자에 더해 접속 IP로도 센다 — 비회원 번호는 새로 받기 쉬워 번호만
   * 세면 한도를 우회한다. 들어오면 그 방 이름을 정한다 — 이름의 언어는 이 요청의 {@code Accept-Language}를 따른다.
   */
  @PostMapping("/v1/rooms/{roomId}/join")
  public RoomResponse join(
      @AuthenticatedUser UUID userId,
      @PathVariable String roomId,
      @RequestBody(required = false) JoinRoomRequest request,
      @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage,
      UsageContext usage,
      GuestRequester guest) {
    if (guest != null) {
      guestArrivals.joining(guest.name(), roomId, guest.clientIp(), guest.userAgent());
    }
    return RoomResponse.of(
        commands.join(
            roomId,
            userId,
            request == null ? null : request.joinCode(),
            usage,
            guest == null ? null : new GuestJoin(guest.name(), guest.clientIp(), acceptLanguage)));
  }

  /** 강퇴 — 방장만. 200 빈 바디이고, 이미 강퇴된 대상이면 회수만 다시 한다. */
  @PostMapping("/v1/rooms/{roomId}/kick")
  public void kick(
      @AuthenticatedUser UUID userId,
      @PathVariable String roomId,
      @Valid @RequestBody KickRequest request) {
    kicks.kick(roomId, userId, request.userId());
  }

  /** 방 단건 — 끝난 방은 종료 후 24시간 동안 {@code ENDED}로 답한다. */
  @GetMapping("/v1/rooms/{roomId}")
  public RoomResponse get(@AuthenticatedUser UUID userId, @PathVariable String roomId) {
    return RoomResponse.of(queries.get(roomId, userId));
  }

  /** 내가 참여 중인 열린 방. */
  @GetMapping("/v1/participations")
  public ParticipationsResponse participations(@AuthenticatedUser UUID userId) {
    return new ParticipationsResponse(
        queries.participations(userId).stream().map(RoomResponse::of).toList());
  }
}
