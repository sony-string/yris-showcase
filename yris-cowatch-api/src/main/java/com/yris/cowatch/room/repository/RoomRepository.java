package com.yris.cowatch.room.repository;

import com.yris.cowatch.room.entity.Room;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RoomRepository extends JpaRepository<Room, Long> {

  Optional<Room> findByRoomUid(UUID roomUid);
}
