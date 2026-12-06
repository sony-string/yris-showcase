package com.yris.cowatch.guest.service;

import com.yris.cowatch.block.dto.interdomain.command.ForgetBlocksCommand;
import com.yris.cowatch.block.dto.interdomain.result.ForgottenBlocksResult;
import com.yris.cowatch.block.service.BlockService;
import com.yris.cowatch.chat.dto.interdomain.command.ForgetChatRecordsCommand;
import com.yris.cowatch.chat.dto.interdomain.result.ForgottenChatRecordsResult;
import com.yris.cowatch.chat.service.ChatUserRecordService;
import com.yris.cowatch.guest.config.GuestPurgeProperties;
import com.yris.cowatch.guest.repository.GuestRepository;
import com.yris.cowatch.room.dto.interdomain.command.ForgetRoomRecordsCommand;
import com.yris.cowatch.room.dto.interdomain.result.ForgottenRoomRecordsResult;
import com.yris.cowatch.room.service.RoomUserRecordService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 비회원 기록 정리 한 회차 — 보관 기간이 지난 접속 기록을 지우고, 마지막 이용부터 보관 기간이 지난 비회원의 같이보기 기록을 지운 뒤 비회원 행을 지운다.
 *
 * <p>지우는 것은 그 사람의 기록(참여·클린챗 설정·차단)이고, 신고는 행을 두고 번호만 익명 번호로 끊는다(각 도메인 저장소 설명 참고). 방장·강퇴·위임 기록은 다루지
 * 않는다 — 비회원은 방장이 되지도, 내보내지도 못한다.
 *
 * <p>대상은 비회원 표에 있는 번호뿐이다 — 회원·시스템 계정은 그 표에 들어오지 않으므로 회원 기록은 건드리지 않는다. 다른 도메인의 기록은 그 도메인의 서비스가 지운다(방
 * → 채팅 → 차단).
 *
 * <p>비회원 묶음 하나는 한 트랜잭션이다 — 묶음의 비회원 행을 먼저 잠그고({@code FOR UPDATE SKIP LOCKED}) 세 도메인의 기록과 비회원 행을 지운 뒤
 * 커밋한다. 잠근 동안 같은 비회원이 다시 오면 마지막 이용 올리기가 커밋을 기다렸다가 새 행으로 들어온다. 묶음이 실패하면 통째로 되돌려 다음 회차가 같은 번호를 다시
 * 고른다.
 *
 * <p>채팅 메시지(DynamoDB)는 여기서 지우지 않는다 — 비회원 메시지는 저장 때 만료 시각을 실어 저장소가 지운다.
 */
@Service
public class GuestPurgeService {

  private final GuestRepository guests;
  private final RoomUserRecordService rooms;
  private final ChatUserRecordService chats;
  private final BlockService blocks;
  private final GuestPurgeProperties properties;
  private final TransactionTemplate batchTransaction;

  public GuestPurgeService(
      GuestRepository guests,
      RoomUserRecordService rooms,
      ChatUserRecordService chats,
      BlockService blocks,
      GuestPurgeProperties properties,
      PlatformTransactionManager transactionManager) {
    this.guests = guests;
    this.rooms = rooms;
    this.chats = chats;
    this.blocks = blocks;
    this.properties = properties;
    this.batchTransaction = new TransactionTemplate(transactionManager);
  }

  /**
   * 기준 시각 {@code now}로 한 회차를 돈다.
   *
   * @return 한 일의 수
   */
  public GuestPurgeResult purge(Instant now) {
    int batch = properties.batchSize();
    Instant accessCutoff = now.minus(properties.accessRetention());
    int accesses = 0;
    int deleted;
    do {
      deleted = guests.deleteAccessBefore(accessCutoff, batch);
      accesses += deleted;
    } while (deleted == batch);

    GuestPurgeResult result = GuestPurgeResult.accessesOnly(accesses);
    Instant guestCutoff = now.minus(properties.guestRetention());
    while (true) {
      Batch done = batchTransaction.execute(status -> purgeBatch(guestCutoff, batch));
      if (done == null || done.selected() == 0) {
        break;
      }
      result = result.plus(done.guestRows(), done.rooms(), done.chats(), done.blocks());
      if (done.selected() < batch || done.guestRows() == 0) {
        break;
      }
    }
    return result;
  }

  private Batch purgeBatch(Instant cutoff, int limit) {
    List<UUID> inactive = guests.lockInactive(cutoff, limit);
    if (inactive.isEmpty()) {
      return Batch.EMPTY;
    }
    ForgottenRoomRecordsResult roomRecords = rooms.forget(new ForgetRoomRecordsCommand(inactive));
    ForgottenChatRecordsResult chatRecords = chats.forget(new ForgetChatRecordsCommand(inactive));
    ForgottenBlocksResult blockRecords = blocks.forget(new ForgetBlocksCommand(inactive));
    int guestRows = guests.deleteInactive(inactive, cutoff);
    return new Batch(inactive.size(), guestRows, roomRecords, chatRecords, blockRecords);
  }

  /** 비회원 묶음 하나의 결과. */
  private record Batch(
      int selected,
      int guestRows,
      ForgottenRoomRecordsResult rooms,
      ForgottenChatRecordsResult chats,
      ForgottenBlocksResult blocks) {

    static final Batch EMPTY = new Batch(0, 0, null, null, null);
  }
}
