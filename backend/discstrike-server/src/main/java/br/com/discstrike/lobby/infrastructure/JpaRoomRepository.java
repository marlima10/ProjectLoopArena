package br.com.discstrike.lobby.infrastructure;

import br.com.discstrike.lobby.application.RoomPage;
import br.com.discstrike.lobby.application.RoomRepository;
import br.com.discstrike.lobby.domain.Room;
import br.com.discstrike.lobby.domain.RoomRefusal;
import br.com.discstrike.lobby.domain.RoomRefusedException;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;

@Repository
class JpaRoomRepository implements RoomRepository {

    private static final String ONE_ROOM_PER_PLAYER = "room_member_player_key";

    private final RoomJpaRepository rooms;

    JpaRoomRepository(RoomJpaRepository rooms) {
        this.rooms = rooms;
    }

    @Override
    public RoomPage findAvailable(int page, int size) {
        Page<RoomPage.Item> found = rooms.findAvailable(Room.CAPACITY, PageRequest.of(page, size));
        return new RoomPage(found.getContent(), found.getTotalElements());
    }

    @Override
    public Optional<Room> findById(UUID id) {
        return rooms.findById(id).map(RoomEntity::toDomain);
    }

    @Override
    public Optional<Room> findForUpdate(UUID id) {
        return rooms.findForUpdate(id).map(RoomEntity::toDomain);
    }

    @Override
    public Optional<UUID> findRoomIdOf(UUID playerId) {
        return rooms.findRoomIdOf(playerId);
    }

    @Override
    public Room save(Room room) {
        RoomEntity entity = rooms.findById(room.id()).orElse(null);
        if (entity == null) {
            entity = new RoomEntity(room);
        } else {
            entity.update(room);
        }
        try {
            return rooms.saveAndFlush(entity).toDomain();
        } catch (DataIntegrityViolationException exception) {
            if (exception.getCause() instanceof ConstraintViolationException violation
                    && ONE_ROOM_PER_PLAYER.equals(violation.getConstraintName())) {
                throw new RoomRefusedException(RoomRefusal.PLAYER_IN_ANOTHER_ROOM);
            }
            throw exception;
        }
    }
}
