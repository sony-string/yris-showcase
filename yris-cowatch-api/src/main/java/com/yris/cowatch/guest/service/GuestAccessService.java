package com.yris.cowatch.guest.service;

import com.yris.cowatch.common.profile.GuestAccessLedger;
import com.yris.cowatch.guest.repository.GuestAccessMarkRepository;
import com.yris.cowatch.guest.repository.GuestAccessRow;
import com.yris.cowatch.guest.repository.GuestRepository;
import java.time.Duration;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 비회원 접속 기록부 구현 — 비회원 행의 마지막 이용 시각을 올리고 접속 한 행을 남긴다. 둘은 한 트랜잭션이다.
 *
 * <p>같은 접속(비회원·종류·방·IP)은 {@link #DEDUP_WINDOW} 안에 한 번만 기록한다 — 마지막 이용 시각도 같은 기준으로 올린다. 입장·연결에 빈도 제한이
 * 없어 토큰 하나로 되풀이하면 기록이 끝없이 늘기 때문이다. 표지(Redis)를 걸지 못하면 기록하는 쪽으로 넘어간다 — 접속 기록이 빠지는 쪽보다 낫다. 표지를 건 뒤 기록을
 * 쓰지 못하면 표지를 지운다 — 남겨 두면 창 동안 다시 쓸 기회가 막혀, 한 번만 왔다 간 비회원은 비회원 행이 끝내 생기지 않고 마지막 이용 90일 뒤 정리에서도 빠진다.
 *
 * <p>방 ID는 꼴이 맞을 때만 싣는다. 입장 경로의 방 ID는 클라이언트가 보낸 글이라, 꼴이 틀린 값까지 실으면 칸 길이를 넘거나 기록에 아무 글이나 남는다.
 */
@Slf4j
@Service
public class GuestAccessService implements GuestAccessLedger {

  /** 같은 접속을 한 번으로 치는 창. */
  static final Duration DEDUP_WINDOW = Duration.ofMinutes(5);

  private static final Pattern ROOM_ID = Pattern.compile("r_[0-9a-f]{32}");
  private static final int CLIENT_IP_MAX = 64;
  private static final int USER_AGENT_MAX = 256;

  private final GuestRepository guests;
  private final GuestAccessMarkRepository marks;
  private final TransactionTemplate writeTransaction;

  public GuestAccessService(
      GuestRepository guests,
      GuestAccessMarkRepository marks,
      PlatformTransactionManager transactionManager) {
    this.guests = guests;
    this.marks = marks;
    this.writeTransaction = new TransactionTemplate(transactionManager);
  }

  @Override
  public void record(GuestAccess access) {
    String roomId =
        access.roomId() != null && ROOM_ID.matcher(access.roomId()).matches()
            ? access.roomId()
            : null;
    String clientIp = cut(access.clientIp(), CLIENT_IP_MAX);
    if (!firstWithinWindow(access, roomId, clientIp)) {
      return;
    }
    GuestAccessRow row =
        new GuestAccessRow(
            access.guestId(),
            access.kind().name(),
            roomId,
            clientIp,
            cut(access.userAgent(), USER_AGENT_MAX),
            access.at());
    try {
      writeTransaction.executeWithoutResult(
          status -> {
            guests.touch(access.guestId(), access.at());
            guests.insertAccess(row);
          });
    } catch (RuntimeException e) {
      clearMark(access, roomId, clientIp);
      throw e;
    }
  }

  private void clearMark(GuestAccess access, String roomId, String clientIp) {
    try {
      marks.clear(access.guestId(), access.kind().name(), roomId, clientIp);
    } catch (RuntimeException e) {
      log.warn(
          "guest access mark not cleared — next access within window is skipped cause={}",
          e.getClass().getName());
    }
  }

  private boolean firstWithinWindow(GuestAccess access, String roomId, String clientIp) {
    try {
      return marks.markFirst(
          access.guestId(), access.kind().name(), roomId, clientIp, DEDUP_WINDOW);
    } catch (RuntimeException e) {
      log.warn("guest access mark unavailable — recording anyway cause={}", e.getClass().getName());
      return true;
    }
  }

  private static String cut(String value, int max) {
    return value == null || value.length() <= max ? value : value.substring(0, max);
  }
}
