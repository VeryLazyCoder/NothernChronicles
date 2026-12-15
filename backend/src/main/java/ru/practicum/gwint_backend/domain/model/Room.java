package ru.practicum.gwint_backend.domain.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public record Room(RoomId id,
                   String code,
                   PlayerId ownerId,
                   List<RoomParticipant> players,
                   RoomStatus status,
                   MatchId matchId,
                   Instant createdAt,
                   Instant expiresAt) {

    public Room{
        Objects.requireNonNull(id, "Room ID cannot be null");
        Objects.requireNonNull(players, "Players cannot be null");
        Objects.requireNonNull(status, "Status cannot be null");
        Objects.requireNonNull(createdAt, "CreatedAt cannot be null");
        Objects.requireNonNull(expiresAt, "Expires cannot be null");
        Objects.requireNonNull(code, "Code cannot be null");
        Objects.requireNonNull(ownerId, "OwnerId cannot be null");
        code = code.toUpperCase(Locale.ROOT);

        if (!code.matches("^[A-Z0-9]{4,12}$"))
            throw new IllegalArgumentException("Invalid Room Code");

        if (!expiresAt.isAfter(createdAt))
            throw new IllegalArgumentException("Invalid Room Expires Time");

        players = List.copyOf(players);
        if (players.size() > 2 || players.isEmpty())
            throw new IllegalArgumentException("Room has more than 2 players or empty");
        if (!players.getFirst().playerId().equals(ownerId))
            throw new IllegalArgumentException("Room owner does not exist");
        if (players.size() == 2 && players.get(0).playerId().equals(players.get(1).playerId()))
            throw new IllegalArgumentException("Room has two same players");

        if (status == RoomStatus.PLAYING){
            if (players.size() != 2)
                throw new IllegalArgumentException("Room must have 2 players in this state");
            if (matchId == null)
                throw new IllegalArgumentException("Match ID cannot be null in playing state");
        }

        if (status == RoomStatus.WAITING){
            if (players.size() != 1)
                throw new IllegalArgumentException("Room must have only one waiting player");
            if (matchId != null)
                throw new IllegalArgumentException("Match ID must be null in waiting state");
        }
    }

    public boolean hasParticipant(PlayerId playerId) {
        return players.stream().anyMatch(p -> p.playerId().equals(playerId));
    }

    public boolean isExpired(Instant now){
        Objects.requireNonNull(now, "Instant cannot be null");
        return !expiresAt.isAfter(now) && status == RoomStatus.WAITING;
    }

    public Room startWithSecondPlayer(RoomParticipant second, MatchId newMatchId){
        if (status != RoomStatus.WAITING)
            throw new IllegalStateException("Room status must be WAITING");

        Objects.requireNonNull(second, "PlayerId cannot be null");
        Objects.requireNonNull(newMatchId, "MatchId cannot be null");

        var newPlayers = new ArrayList<>(players);
        newPlayers.add(second);
        return new Room(id, code, ownerId,  newPlayers, RoomStatus.PLAYING, newMatchId, createdAt, expiresAt);
    }

    public Room close(){
        return new Room(id, code, ownerId, players, RoomStatus.CLOSED, matchId, createdAt, expiresAt);
    }
}
