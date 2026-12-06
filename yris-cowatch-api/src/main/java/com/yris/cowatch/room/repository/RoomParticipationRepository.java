package com.yris.cowatch.room.repository;

import com.yris.cowatch.room.entity.RoomParticipation;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoomParticipationRepository extends JpaRepository<RoomParticipation, Long> {

  List<RoomParticipation> findByRoomId(Long roomId);
}
