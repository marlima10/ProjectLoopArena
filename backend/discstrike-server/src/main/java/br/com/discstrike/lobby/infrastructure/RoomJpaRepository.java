package br.com.discstrike.lobby.infrastructure;

import br.com.discstrike.lobby.application.RoomPage;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface RoomJpaRepository extends JpaRepository<RoomEntity, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RoomEntity r where r.id = :id")
    Optional<RoomEntity> findForUpdate(UUID id);

    @Query("select r.id from RoomEntity r join r.members m where m.playerId = :playerId")
    Optional<UUID> findRoomIdOf(UUID playerId);

    @Query("""
            select new br.com.discstrike.lobby.application.RoomPage$Item(r.id, r.name, r.ownerPlayerId, r.createdAt)
            from RoomEntity r
            where r.status = br.com.discstrike.lobby.domain.RoomStatus.OPEN
                and r.visibility = br.com.discstrike.lobby.domain.RoomVisibility.PUBLIC
                and size(r.members) < :capacity
            order by r.createdAt desc, r.id""")
    Page<RoomPage.Item> findAvailable(int capacity, Pageable page);
}
